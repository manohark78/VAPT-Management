package com.company.vapt.finding.service;

import com.company.vapt.audit.service.AuditService;
import com.company.vapt.common.logging.CorrelationIdFilter;
import com.company.vapt.common.observability.PerformanceTimer;
import com.company.vapt.common.time.TimezoneUtils;
import com.company.vapt.finding.service.ExecutiveSnapshotService.*;
import static com.company.vapt.finding.service.ExecutiveSnapshotService.*;
import com.company.vapt.report.domain.ReportSectionRegistry;
import com.company.vapt.report.domain.ReportType;
import org.apache.poi.sl.usermodel.ShapeType;
import org.apache.poi.sl.usermodel.TextParagraph;
import org.apache.poi.xddf.usermodel.chart.*;
import org.apache.poi.xslf.usermodel.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

import java.awt.*;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDate;
import java.time.Instant;
import java.util.List;
import java.util.Map;

@Service
public class PowerPointExportService {
    private static final Logger log = LoggerFactory.getLogger(PowerPointExportService.class);

    // Executive template palette (matches the 12-slide reference deck)
    private static final Color BG_LIGHT = new Color(248, 250, 252);
    private static final Color CARD_BG = Color.WHITE;
    private static final Color CARD_BORDER = new Color(203, 213, 225);
    private static final Color SLATE_DARK = new Color(30, 41, 59);
    private static final Color MUTED = new Color(100, 116, 139);
    private static final Color TEAL = new Color(27, 154, 170);
    private static final Color ROW_ALT = new Color(241, 247, 248);
    private static final Color GREEN = new Color(46, 125, 50);
    private static final Color AMBER = new Color(180, 83, 9);
    private static final Color RED = new Color(185, 28, 28);
    private static final String FONT_FAMILY = "Calibri";

    private final FindingWorkspaceService workspace;
    private final ExecutiveSnapshotService snapshots;
    private final AuditService audit;
    private final String template;
    private final PerformanceTimer timer;
    private final ReportSectionRegistry sections;

    public PowerPointExportService(FindingWorkspaceService workspace, AuditService audit, PerformanceTimer timer,
            ReportSectionRegistry sections, ExecutiveSnapshotService snapshots, @Value("${vapt.export.pptx-template:}") String template) {
        this.workspace = workspace;
        this.snapshots = snapshots;
        this.audit = audit;
        this.timer = timer;
        this.sections = sections;
        this.template = template;
    }

    public Overview overview(LocalDate from,LocalDate to) {
        return snapshots.overview(from,to);
    }

    public void write(String sectionId, Authentication auth, ReportExportService.Filters filters, OutputStream output) throws IOException {
        write(sectionId,auth,filters,null,null,output);
    }

    public void write(String sectionId, Authentication auth, ReportExportService.Filters filters,
                      LocalDate fromDate, LocalDate toDate, OutputStream output) throws IOException {
        render(sections.resolve(sectionId),auth,filters,fromDate,toDate,null,output);
    }

    public void writeExecutiveDeck(Authentication auth, OutputStream output) throws IOException {
        writeExecutiveDeck(auth,null,null,output);
    }

    public void writeExecutiveDeck(Authentication auth, LocalDate fromDate, LocalDate toDate, OutputStream output) throws IOException {
        writeExecutiveDeck(auth,fromDate,toDate,null,output);
    }

    public void writeExecutiveDeck(Authentication auth, LocalDate fromDate, LocalDate toDate,
                                   Instant snapshotAt, OutputStream output) throws IOException {
        render(null,auth,null,fromDate,toDate,snapshotAt,output);
    }

    private void render(ReportType type,Authentication auth,ReportExportService.Filters filters,
                        LocalDate from, LocalDate to,Instant pinned,OutputStream output) throws IOException {
        String section=type==null?"executive":type.name();
        String role=auth.getAuthorities().stream().anyMatch(a->"ROLE_ADMIN".equals(a.getAuthority()))?"ADMIN":"EXECUTIVE";
        String actor=workspace.context(auth).actorId();
        long started=System.nanoTime();
        String result="FAILURE";
        try(XMLSlideShow deck=openTemplate()) {
            deck.setPageSize(new Dimension(960,540));
            Snapshot snapshot=snapshots.read(from,to,type,filters,pinned);
            Map<ReportType,Report> reports=snapshot.reports();
            String cutoff=TimezoneUtils.convertUtcToIst(snapshot.overview().asOf());
            if(type!=null) {
                Report report=reports.get(type);
                summary(deck,report,type.getDisplayName(),null,cutoff);
                gaps(deck,snapshot.overview());
            } else {
                accountability(deck,snapshot.overview());
                Report internal=reports.get(ReportType.internal_va);
                internalOverview(deck,internal,cutoff);
                for(String group:ASSETS) asset(deck,internal,group,cutoff);
                for(ReportType t:List.of(ReportType.wiz_va,ReportType.gcp_va,ReportType.verizon_network_pt,ReportType.verizon_gcp_pt))
                    summary(deck,reports.get(t),t.getDisplayName(),null,cutoff);
                for(String group:List.of("Internal","External"))
                    summary(deck,reports.get(ReportType.appsec_findings_pt),"AppSec PT · "+group,group,cutoff);
                gaps(deck,snapshot.overview());
            }
            deck.write(output);
            output.flush();
            String batches=reports.values().stream().filter(r->r.batch!=null).map(r->r.type+"="+r.batch.id()).collect(java.util.stream.Collectors.joining(","));
            audit.record(actor,role,"REPORT_EXPORT_PPTX","REPORT_SECTION",section,
                    "slides="+deck.getSlides().size()+";asOf="+cutoff+";from="+from+";batches="+batches);
            result="SUCCESS";
        } catch(IOException | RuntimeException failure) {
            try { audit.record(actor,role,"REPORT_EXPORT_PPTX_FAILED","REPORT_SECTION",section,"failureType="+failure.getClass().getSimpleName()); }
            catch(RuntimeException ex) { log.error("PPTX audit failure correlationId={}",correlationId(),ex); }
            throw failure;
        } finally {
            timer.recordDuration("export.pptx.total",section,result,Duration.ofNanos(System.nanoTime()-started));
        }
    }

    private String rate(long part,long whole) { return whole==0?"—":String.format(java.util.Locale.ROOT,"%.1f%%",100.0*part/whole); }
    private String asOf(Overview o) {
        long count=o.sections().stream().filter(s->s.batch()!=null).count();
        return TimezoneUtils.convertUtcToIst(o.asOf())+"   ·   "+count+" of "+o.sections().size()+" reports published"+
                (count<o.sections().size()?"   ·   INCOMPLETE":"");
    }
    private String date(Batch b) {
        return b==null?"Unavailable":String.valueOf(b.reportDate()!=null?b.reportDate():b.publishedAt().atZone(IST).toLocalDate());
    }
    private String subtitle(Report r,String cutoff) {
        return "As of "+cutoff+"    ·    Scan "+date(r.batch)+"    ·    Baseline scan "+date(r.baseline);
    }
    private void unavailable(XSLFSlide slide) {
        text(slide,36,138,860,60,"No report was published by the selected cutoff. Figures are unavailable.",15,true,AMBER);
    }

    private void accountability(XMLSlideShow deck,Overview o) {
        XSLFSlide slide=newStyledSlide(deck,"Accountability across reports",asOf(o));
        drawCard(slide,30,90,442,378);
        drawCard(slide,486,90,444,378);
        text(slide,42,104,410,22,"Owner response on open findings",13,true,SLATE_DARK);
        String[][] rows=o.sections().stream().map(s->s.batch()==null?new String[]{s.name(),"—","—","—"}:
                new String[]{s.name(),formatNum(s.open()),formatNum(s.unanswered()),rate(s.open()-s.unanswered(),s.open())}).toArray(String[][]::new);
        drawTable(slide,42,145,418,271,new String[]{"Report","Open","No response","Response"},rows);
        text(slide,498,104,417,22,"Owners with outstanding updates",13,true,SLATE_DARK);
        String[][] gaps=o.owners().stream().map(a->new String[]{truncate(a.name(),24),formatNum(a.unanswered()),
                formatNum(a.reportsWithoutResponse()),formatNum(a.missed())}).toArray(String[][]::new);
        if(gaps.length>0) drawTable(slide,498,145,419,240,new String[]{"Owner","No response","Reports","Missed"},gaps);
        else text(slide,498,145,400,28,"No mapped owner gaps in the published data.",10,false,MUTED);
        text(slide,497,415,408,38,"Reports counts sections with at least one unanswered finding. Missed counts open findings past the promised date.",9,false,MUTED);
        text(slide,34,483,895,37,"A response is a date, validation request or false-positive action since the latest reopening. Missing mappings appear on the final slide.",10,false,MUTED);
    }

    private void gaps(XMLSlideShow deck,Overview o) {
        XSLFSlide slide=newStyledSlide(deck,"Unidentified mappings on open findings",asOf(o));
        drawCard(slide,30,92,900,365);
        String[][] rows=o.sections().stream().map(s->s.batch()==null?new String[]{s.name(),"—","—","—","—","—","—"}:
                new String[]{s.name(),date(s.batch()),formatNum(s.unidentified()),formatNum(s.missingOwner()),
                        formatNum(s.missingCm5()),formatNum(s.missingCm6()),formatNum(s.missingApplication())}).toArray(String[][]::new);
        drawTable(slide,45,120,870,Math.min(300,42*(rows.length+1)),
                new String[]{"Report","Scan date","Any gap","Owner email","CM5","CM6","Application"},rows);
        text(slide,42,462,872,52,"Any gap counts each open finding once. Other columns overlap. AppSec uses the primary owner's email mapping. A dash means no published scan.",11,false,MUTED);
    }

    private void internalOverview(XMLSlideShow deck,Report r,String cutoff) {
        XSLFSlide slide=newStyledSlide(deck,"Internal VA by asset and SLA",subtitle(r,cutoff));
        if(r.batch==null) { unavailable(slide);return; }
        Counts c=r.current;
        drawKpiCard(slide,30,90,288,100,"OPEN",formatNum(c.open),formatNum(c.unknownSla())+" without SLA classification",SLATE_DARK);
        drawKpiCard(slide,335,90,288,100,"WITHIN SLA",formatNum(c.within),rate(c.within,c.open)+" of open findings",GREEN);
        drawKpiCard(slide,640,90,288,100,"OUT OF SLA",formatNum(c.out),rate(c.out,c.open)+" of open findings",RED);
        for(int i=0;i<ASSETS.size();i++) {
            String group=ASSETS.get(i);
            Counts a=r.groups.getOrDefault(group,new Counts()),b=r.priorGroups.getOrDefault(group,new Counts());
            int x=30+i*229;
            drawCard(slide,x,214,211,240);
            text(slide,x+10,227,190,24,group,13,true,SLATE_DARK);
            text(slide,x+10,260,190,26,formatNum(a.open)+" open",14,true,TEAL);
            text(slide,x+10,298,190,22,"Within SLA   "+pair(r,b.within,a.within),10,false,SLATE_DARK);
            text(slide,x+10,322,190,22,"Out of SLA   "+pair(r,b.out,a.out),10,false,SLATE_DARK);
            text(slide,x+10,346,190,22,"Unknown SLA   "+pair(r,b.unknownSla(),a.unknownSla()),10,false,MUTED);
            text(slide,x+10,383,190,57,"Severity   "+a.severity.entrySet().stream().limit(4)
                    .map(e->e.getKey()+" "+formatNum(e.getValue())).collect(java.util.stream.Collectors.joining(" · ")),9,false,MUTED);
        }
        text(slide,30,475,900,38,"Baseline → selected scan. Unclassified assets   "+formatNum(r.groups.getOrDefault(UNKNOWN,new Counts()).open)+
                ". Unknown SLA includes rows without explicit SLA evidence.",10,false,MUTED);
    }

    private String pair(Report r,long previous,long now) {
        return (r.baseline==null?"":formatNum(previous)+" → ")+formatNum(now);
    }

    private void asset(XMLSlideShow deck,Report r,String group,String cutoff) {
        XSLFSlide slide=newStyledSlide(deck,"Internal VA · "+group+" assets",subtitle(r,cutoff));
        if(r.batch==null) { unavailable(slide);return; }
        Counts a=r.groups.getOrDefault(group,new Counts()),b=r.priorGroups.getOrDefault(group,new Counts());
        breakdown(slide,87,"Environment",r,b.byEnvironment,a.byEnvironment);
        breakdown(slide,300,"Severity",r,b.bySeverity,a.bySeverity);
    }
    private void breakdown(XSLFSlide slide,int y,String label,Report report,Map<String,long[]> before,Map<String,long[]> after) {
        drawCard(slide,30,y,900,207);
        java.util.Set<String> keys=new java.util.TreeSet<>(before.keySet());
        keys.addAll(after.keySet());
        if(keys.isEmpty()) { text(slide,44,y+24,855,28,"No open findings by "+label.toLowerCase()+".",11,false,MUTED);return; }
        List<String[]> rows=new java.util.ArrayList<>();
        long[] sum=new long[6];
        for(String key:keys) {
            long[] a=before.getOrDefault(key,new long[3]),b=after.getOrDefault(key,new long[3]);
            if(rows.size()>=5 && keys.size()>6) {
                for(int i=0;i<3;i++) { sum[i]+=a[i]; sum[i+3]+=b[i]; }
            } else rows.add(breakdownRow(key,report,a,b));
        }
        if(keys.size()>6) rows.add(breakdownRow("Other",report,sum,java.util.Arrays.copyOfRange(sum,3,6)));
        drawTable(slide,45,y+10,870,186,new String[]{label,"Prior within","Prior out","Prior unknown","Now within","Now out","Now unknown"},rows.toArray(String[][]::new));
    }
    private String[] breakdownRow(String key,Report r,long[] a,long[] b) {
        return new String[]{truncate(key,20),r.baseline==null?"—":formatNum(a[0]),r.baseline==null?"—":formatNum(a[1]),
                r.baseline==null?"—":formatNum(a[2]),formatNum(b[0]),formatNum(b[1]),formatNum(b[2])};
    }

    private void summary(XMLSlideShow deck,Report report,String name,String group,String cutoff) {
        XSLFSlide slide=newStyledSlide(deck,name+" · Remediation",subtitle(report,cutoff));
        if(report.batch==null) { unavailable(slide); return; }
        Counts c=group==null?report.current:report.groups.getOrDefault(group,new Counts());
        boolean compare=group==null && report.baseline!=null;
        if(compare) {
            long baseline=report.previous.open, closed=baseline-c.remaining;
            drawKpiCard(slide,30,88,213,98,"BASELINE OPEN",formatNum(baseline),date(report.baseline),SLATE_DARK);
            drawKpiCard(slide,259,88,213,98,"BASELINE CLOSED",formatNum(closed),rate(closed,baseline)+" of baseline",GREEN);
            drawKpiCard(slide,488,88,213,98,"BASELINE STILL OPEN",formatNum(c.remaining),rate(c.remaining,baseline)+" of baseline",AMBER);
        } else {
            drawKpiCard(slide,30,88,213,98,"OPEN",formatNum(c.open),formatNum(c.unknownSla())+" with unknown SLA",SLATE_DARK);
            drawKpiCard(slide,259,88,213,98,"OUT OF SLA",formatNum(c.out),rate(c.out,c.open)+" of open findings",RED);
            drawKpiCard(slide,488,88,213,98,"WITHIN SLA",formatNum(c.within),rate(c.within,c.open)+" of open findings",GREEN);
        }
        drawKpiCard(slide,717,88,213,98,"NO RESPONSE",formatNum(c.unanswered),rate(c.unanswered,c.open)+" of current open",RED);
        for(int i=0;i<3;i++) drawCard(slide,30+304*i,200,292,240);
        text(slide,40,210,271,24,"Open by severity",11,true,SLATE_DARK);
        text(slide,344,210,271,24,"Open by response",11,true,SLATE_DARK);
        text(slide,648,210,271,24,"Owners with most open findings",11,true,SLATE_DARK);
        addBarChart(slide,40,241,271,187,"severity",c.severity);
        addBarChart(slide,344,241,271,187,"response",c.status);
        String[][] ownerRows=c.leaders().stream().map(o->new String[]{truncate(o.name(),22),formatNum(o.open()),formatNum(o.out()),formatNum(o.unanswered())}).toArray(String[][]::new);
        if(ownerRows.length==0) text(slide,648,253,271,44,"No mapped owners.",10,false,MUTED);
        else drawTable(slide,647,243,274,175,new String[]{"Owner","Open","Out","No reply"},ownerRows);
        String extra=group==null ? formatNum(c.missed)+" missed dates." :
                formatNum(report.groups.getOrDefault(UNKNOWN,new Counts()).open)+" with unknown exposure excluded from both AppSec groups.";
        text(slide,32,462,896,50,formatNum(c.open)+" open at cutoff. "+formatNum(c.missingOwner)+" have no owner email. "+extra,11,true,SLATE_DARK);
    }

    private String truncate(String value, int maxLen) {
        if (value == null) return "";
        String trimmed = value.trim();
        return trimmed.length() <= maxLen ? trimmed : trimmed.substring(0, maxLen - 1) + "…";
    }

    private XSLFSlide newStyledSlide(XMLSlideShow deck, String title, String subtitle) {
        XSLFSlide slide = deck.createSlide();
        slide.getBackground().setFillColor(BG_LIGHT);
        text(slide, 30, 18, 900, 36, title, 20, true, SLATE_DARK);
        if (subtitle != null && !subtitle.isBlank()) {
            text(slide, 30, 54, 900, 22, subtitle, 10.5, false, MUTED);
        }
        return slide;
    }

    private void drawCard(XSLFSlide slide, double x, double y, double w, double h) {
        XSLFAutoShape card = slide.createAutoShape();
        card.setShapeType(ShapeType.ROUND_RECT);
        card.setAnchor(new Rectangle2D.Double(x, y, w, h));
        card.setFillColor(CARD_BG);
        card.setLineColor(CARD_BORDER);
        card.setLineWidth(0.75);
    }

    private void drawKpiCard(XSLFSlide slide, double x, double y, double w, double h,
            String label, String value, String caption, Color valueColor) {
        drawCard(slide, x, y, w, h);
        text(slide, x + 16, y + 12, w - 32, 18, label, 8.5, true, MUTED);
        text(slide, x + 16, y + 32, w - 32, 34, value, 24, true, valueColor);
        text(slide, x + 16, y + 68, w - 32, 18, caption, 8.5, false, MUTED);
    }

    private void drawTable(XSLFSlide slide, double x, double y, double w, double h, String[] headers, String[][] rows) {
        XSLFTable table = slide.createTable(rows.length + 1, headers.length);
        table.setAnchor(new Rectangle2D.Double(x, y, w, h));
        double first = "Owner".equals(headers[0]) ? 0.42*w : 1.22*w/headers.length;
        double colW = (w-first)/(headers.length-1);
        for(int r=0;r<=rows.length;r++) table.setRowHeight(r,h/(rows.length+1));
        for (int c = 0; c < headers.length; c++) {
            table.setColumnWidth(c,c==0?first:colW);
            XSLFTableCell cell = table.getCell(0, c);
            cell.setFillColor(TEAL);
            setCellText(cell, headers[c], w<300?7:9, true, Color.WHITE, c == 0 ? TextParagraph.TextAlign.LEFT : TextParagraph.TextAlign.CENTER);
        }
        for (int r = 0; r < rows.length; r++) {
            Color bg = (r % 2 == 1) ? ROW_ALT : Color.WHITE;
            for (int c = 0; c < headers.length; c++) {
                XSLFTableCell cell = table.getCell(r + 1, c);
                cell.setFillColor(bg);
                setCellText(cell, rows[r][c], w<300?7.5:9, c == 0, SLATE_DARK, c == 0 ? TextParagraph.TextAlign.LEFT : TextParagraph.TextAlign.CENTER);
            }
        }
    }

    private void setCellText(XSLFTableCell cell, String value, double size, boolean bold, Color color, TextParagraph.TextAlign align) {
        cell.clearText();
        // POI creates an empty table-cell text body without its required first child.
        var body=((org.openxmlformats.schemas.drawingml.x2006.main.CTTableCell)cell.getXmlObject()).getTxBody();
        if(body.getBodyPr()==null) body.addNewBodyPr();
        XSLFTextParagraph p = cell.addNewTextParagraph();
        p.setTextAlign(align);
        XSLFTextRun run = p.addNewTextRun();
        run.setText(value == null ? "" : value);
        run.setFontFamily(FONT_FAMILY);
        run.setFontSize(size);
        run.setBold(bold);
        run.setFontColor(color);
    }

    private void addBarChart(XSLFSlide slide, double x, double y, double width, double height, String title, Map<String, Long> values) {
        String[] labels = values.keySet().stream().limit(8).toArray(String[]::new);
        Double[] numbers = values.values().stream().limit(8).map(Long::doubleValue).toArray(Double[]::new);
        if (labels.length == 0) {
            text(slide, x, y, width, height, "No data for " + title, 10, false, MUTED);
            return;
        }
        XSLFChart chart = slide.getSlideShow().createChart();
        chart.setTitleOverlay(false);
        XDDFCategoryAxis category = chart.createCategoryAxis(AxisPosition.LEFT);
        XDDFValueAxis value = chart.createValueAxis(AxisPosition.BOTTOM);
        value.setCrosses(AxisCrosses.AUTO_ZERO);
        XDDFChartData data = chart.createData(ChartTypes.BAR, category, value);
        if (data instanceof XDDFBarChartData bar) {
            bar.setBarDirection(BarDirection.BAR);
        }
        XDDFChartData.Series series = data.addSeries(
                XDDFDataSourcesFactory.fromArray(labels),
                XDDFDataSourcesFactory.fromArray(numbers));
        series.setTitle("Count", null);
        chart.plot(data);
        slide.addChart(chart, new Rectangle2D.Double(x, y, width, height));
    }

    private void text(XSLFSlide slide, double x, double y, double width, double height,
            String value, double fontSize, boolean bold, Color color) {
        XSLFTextBox box = slide.createTextBox();
        box.setAnchor(new Rectangle2D.Double(x, y, width, height));
        box.setText(value);
        for (XSLFTextParagraph p : box.getTextParagraphs()) {
            for (XSLFTextRun r : p.getTextRuns()) {
                r.setFontFamily(FONT_FAMILY);
                r.setFontSize(fontSize);
                r.setBold(bold);
                r.setFontColor(color);
            }
        }
    }

    private String formatNum(long n) {
        return String.format("%,d", n);
    }

    private String correlationId() {
        String id = MDC.get(CorrelationIdFilter.CORRELATION_ID_MDC_KEY);
        return id == null ? "SYSTEM" : id;
    }

    private XMLSlideShow openTemplate() throws IOException {
        if (template == null || template.isBlank()) return new XMLSlideShow();
        Path path = Path.of(template).toAbsolutePath().normalize();
        if (!Files.isRegularFile(path)) throw new IllegalStateException("Configured presentation template is unavailable");
        try (InputStream in = Files.newInputStream(path)) {
            XMLSlideShow theme=new XMLSlideShow(in);
            while(!theme.getSlides().isEmpty()) theme.removeSlide(0);
            return theme;
        }
    }
}
