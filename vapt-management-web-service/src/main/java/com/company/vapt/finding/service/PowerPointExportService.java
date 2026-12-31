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

    public void writeExecutiveDeck(Authentication auth, OutputStream output) throws IOException {
        writeExecutiveDeck(auth,null,null,output);
    }

    public void writeExecutiveDeck(Authentication auth, LocalDate fromDate, LocalDate toDate, OutputStream output) throws IOException {
        writeExecutiveDeck(auth,fromDate,toDate,null,output);
    }

    public void writeExecutiveDeck(Authentication auth, LocalDate fromDate, LocalDate toDate,
                                   Instant snapshotAt, OutputStream output) throws IOException {
        render(auth,fromDate,toDate,snapshotAt,output);
    }

    private void render(Authentication auth,
                        LocalDate from, LocalDate to,Instant pinned,OutputStream output) throws IOException {
        String section="executive";
        String role=auth.getAuthorities().stream().anyMatch(a->"ROLE_ADMIN".equals(a.getAuthority()))?"ADMIN":"EXECUTIVE";
        String actor=workspace.context(auth).actorId();
        long started=System.nanoTime();
        String result="FAILURE";
        try(XMLSlideShow deck=openTemplate()) {
            deck.setPageSize(new Dimension(960,540));
            Snapshot snapshot=snapshots.read(from,to,null,null,pinned);
            Map<ReportType,Report> reports=snapshot.reports();
            String cutoff=TimezoneUtils.convertUtcToIst(snapshot.overview().asOf());
            lifecycle(deck,snapshot.overview());
            accountability(deck,snapshot);
            Report internal=reports.get(ReportType.internal_va);
            internalOverview(deck,internal,cutoff);
            for(String group:ASSETS) asset(deck,internal,group,cutoff);
            if(internal.groups.containsKey(UNKNOWN)||internal.priorGroups.containsKey(UNKNOWN))asset(deck,internal,UNKNOWN,cutoff);
            summary(deck,internal,"Internal VA",cutoff);
            for(ReportType t:List.of(ReportType.wiz_va,ReportType.gcp_va,ReportType.verizon_network_pt,ReportType.verizon_gcp_pt))
                summary(deck,reports.get(t),t.getDisplayName(),cutoff);
            summary(deck,reports.get(ReportType.appsec_findings_pt),"AppSec PT",cutoff);
            for(Report r:reports.values()) if(r.type!=ReportType.appsec_findings_pt) details(deck,r,cutoff);
            gaps(deck,snapshot);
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

    private String rate(long part,long whole) {
        if (whole == 0) return "—";
        double pct = 100.0 * part / whole;
        if (part > 0 && pct < 0.05) return "<0.1%";
        if (part < whole && pct >= 99.95) return ">99.9%";
        return String.format(java.util.Locale.ROOT,"%.1f%%",pct);
    }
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

    private void lifecycle(XMLSlideShow deck, Overview overview) {
        XSLFSlide slide=newStyledSlide(deck,"Executive snapshot",asOf(overview));
        String[] columns={"Report","Scan date","Open","Closed","Answered","No reply","Past due"};
        List<String[]> rows=new java.util.ArrayList<>();
        long open=0,closed=0,unanswered=0,missed=0;
        for(Section s:overview.sections()) {
            if(s.batch()==null) {
                rows.add(new String[]{s.name(),"—","—","—","—","—","—"});
                continue;
            }
            open+=s.open(); closed+=s.closed(); unanswered+=s.unanswered(); missed+=s.missed();
            rows.add(new String[]{s.name(),date(s.batch()),formatNum(s.open()),formatNum(s.closed()),
                    formatNum(s.open()-s.unanswered()),formatNum(s.unanswered()),formatNum(s.missed())});
        }
        rows.add(new String[]{"Published totals","",formatNum(open),formatNum(closed),formatNum(open-unanswered),
                formatNum(unanswered),formatNum(missed)});
        drawTable(slide,30,100,900,336,columns,rows.toArray(String[][]::new));
        text(slide,30,453,900,54,"Closed is the total closed at the cutoff. Answered and No reply split the open findings. Past due counts missed target dates. A dash indicates no published scan.",11,false,MUTED);
    }

    private void details(XMLSlideShow deck, Report report, String cutoff) {
        if(report.batch==null)return;
        Counts c=report.current;
        List<String[]> rows=new java.util.ArrayList<>();
        for(Owner o:c.allOwners()) rows.add(new String[]{displayOwner(o),formatNum(o.open()),formatNum(o.open()-o.unanswered()),
                formatNum(o.unanswered()),formatNum(o.missed()),formatNum(o.out())});
        if(c.missingOwner>0) rows.add(new String[]{"Unidentified",formatNum(c.missingOwner),
                formatNum(c.missingOwner-c.unmappedUnanswered),formatNum(c.unmappedUnanswered),formatNum(c.unmappedMissed),formatNum(c.unmappedOut)});
        for(int offset=0;offset<rows.size();offset+=10) {
            int end=Math.min(rows.size(),offset+10);
            XSLFSlide slide=newStyledSlide(deck,report.type.getDisplayName()+" · Findings by owner",subtitle(report,cutoff));
            drawTable(slide,30,95,900,35*(end-offset+1),new String[]{"Owner","Open","Answered","No reply","Past due","Out of SLA"},
                    rows.subList(offset,end).toArray(String[][]::new));
            text(slide,30,488,900,27,"Rows "+(offset+1)+"–"+end+" of "+rows.size()+"     ·     "+formatNum(c.open)+" open across this report",10,true,SLATE_DARK);
        }
    }

    private void accountability(XMLSlideShow deck,Snapshot snapshot) {
        Overview o=snapshot.overview();
        XSLFSlide slide=newStyledSlide(deck,"Accountability across reports",asOf(o));
        drawCard(slide,30,90,442,378);
        drawCard(slide,486,90,444,378);
        text(slide,42,104,410,22,"Owner response on open findings",13,true,SLATE_DARK);
        String[][] rows=o.sections().stream().map(s->s.batch()==null?new String[]{s.name(),"—","—","—"}:
                new String[]{s.name(),formatNum(s.open()),formatNum(s.unanswered()),rate(s.open()-s.unanswered(),s.open())}).toArray(String[][]::new);
        drawTable(slide,42,145,418,271,new String[]{"Report","Open","No response","Response"},rows);
        text(slide,498,104,417,22,"Top five owners with outstanding updates",13,true,SLATE_DARK);
        String[][] gaps=o.owners().stream().map(a->new String[]{truncate(snapshot.displayName(a),24),formatNum(a.unanswered()),
                formatNum(a.reportsWithoutResponse()),formatNum(a.missed())}).toArray(String[][]::new);
        if(gaps.length>0) drawTable(slide,498,145,419,240,new String[]{"Owner","No response","Reports","Missed"},gaps);
        else text(slide,498,145,400,28,"No mapped owner gaps in the published data.",10,false,MUTED);
        text(slide,497,415,408,38,"Reports counts sections with at least one unanswered finding. Missed counts open findings past the promised date.",9,false,MUTED);
        text(slide,34,483,895,37,"A response is a date, validation request or false-positive action since the latest reopening. Missing mappings appear on the final slide.",10,false,MUTED);
    }

    private static String displayOwner(Owner owner) {
        return owner.name().contains("@") ? "Name unavailable" : owner.name();
    }

    private void gaps(XMLSlideShow deck,Snapshot snapshot) {
        List<String[]> rows=new java.util.ArrayList<>();
        long total=0;
        for (Report report:snapshot.reports().values()) {
            if(report.batch==null) continue;
            long mapped=report.gaps.values().stream().mapToLong(Long::longValue).sum();
            if(mapped!=report.current.unidentified) throw new IllegalStateException("Mapping breakdown does not balance");
            total+=mapped;
            report.gaps.forEach((gap,count)->rows.add(new String[]{report.type.getDisplayName(),
                    gap.application(),gap.owner(),gap.cm5(),gap.cm6(),formatNum(count)}));
        }
        int perPage=8;
        int pages=Math.max(1,(rows.size()+perPage-1)/perPage);
        for(int page=0;page<pages;page++) {
            XSLFSlide slide=newStyledSlide(deck,"Unidentified mappings on open findings",asOf(snapshot.overview()));
            if(rows.isEmpty()) {
                text(slide,40,150,880,80,snapshot.reports().values().stream().noneMatch(r->r.batch!=null)
                        ? "No published reports at this cutoff." : "No gaps in the published reports.",15,true,SLATE_DARK);
                return;
            }
            int start=page*perPage,end=Math.min(rows.size(),start+perPage);
            drawTable(slide,30,95,900,39*(end-start+1),
                    new String[]{"Report","Application","Owner","CM5","CM6","Open findings"},
                    rows.subList(start,end).toArray(String[][]::new));
            text(slide,36,461,888,46,formatNum(total)+" open findings with missing mappings across published reports. "
                    +"Each row groups findings with the same mapping. AppSec uses Primary Owner.   "
                    +(page+1)+" / "+pages,10,true,SLATE_DARK);
        }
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
            int x=30+i*230;
            drawCard(slide,x,214,210,240);
            text(slide,x+10,227,190,24,group,13,true,SLATE_DARK);
            text(slide,x+10,260,190,26,formatNum(a.open)+" open",14,true,TEAL);
            text(slide,x+10,298,190,22,"Within SLA   "+pair(r,b.within,a.within),10,false,SLATE_DARK);
            text(slide,x+10,322,190,22,"Out of SLA   "+pair(r,b.out,a.out),10,false,SLATE_DARK);
            text(slide,x+10,346,190,22,"Unknown SLA   "+pair(r,b.unknownSla(),a.unknownSla()),10,false,MUTED);
            text(slide,x+10,383,190,57,"Severity   "+a.severity.entrySet().stream()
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

    private void summary(XMLSlideShow deck,Report report,String name,String cutoff) {
        XSLFSlide slide=newStyledSlide(deck,name+" · Remediation",subtitle(report,cutoff));
        if(report.batch==null) { unavailable(slide); return; }
        Counts c=report.current;
        boolean compare=report.baseline!=null;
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
        text(slide,648,210,271,24,"Top five owners by open findings",11,true,SLATE_DARK);
        addBarChart(slide,40,241,271,187,"severity",c.severity);
        addBarChart(slide,344,241,271,187,"response",c.status);
        String[][] ownerRows=c.leaders().stream().map(o->new String[]{truncate(displayOwner(o),22),formatNum(o.open()),formatNum(o.out()),formatNum(o.unanswered())}).toArray(String[][]::new);
        if(ownerRows.length==0) text(slide,648,253,271,44,"No mapped owners.",10,false,MUTED);
        else drawTable(slide,647,243,274,175,new String[]{"Owner","Open","Out","No reply"},ownerRows);
        String extra=formatNum(c.missed)+" missed dates.";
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
        card.setShapeType(ShapeType.RECT);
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
        if (java.util.Arrays.stream(rows).anyMatch(row->row.length!=headers.length)) throw new IllegalArgumentException("Mismatched slide columns");
        XSLFTable table = slide.createTable(rows.length + 1, headers.length);
        table.setAnchor(new Rectangle2D.Double(x, y, w, h));
        double first = "Owner".equals(headers[0]) ? (w<300?0.42:0.39)*w : "Report".equals(headers[0]) ? (w<500?0.39:0.265)*w : 0.23*w;
        double colW = (w-first)/(headers.length-1);
        boolean mappingTable=headers.length==6 && "Application".equals(headers[1]);
        for(int r=0;r<=rows.length;r++) table.setRowHeight(r,h/(rows.length+1));
        for (int c = 0; c < headers.length; c++) {
            table.setColumnWidth(c,mappingTable ? new double[]{155,185,170,145,145,100}[c] : (c==0?first:colW));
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
        cell.setVerticalAlignment(org.apache.poi.sl.usermodel.VerticalAlignment.MIDDLE);
        cell.setLeftInset(4); cell.setRightInset(4); cell.setTopInset(1); cell.setBottomInset(1);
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
        // Native shapes keep counts visible even when PowerPoint drops a chart's cached series.
        if (values.isEmpty()) {
            text(slide,x,y,width,height,"No data for " + title,10,false,MUTED);
            return;
        }
        var rows = values.entrySet().stream().sorted(Map.Entry.<String,Long>comparingByValue().reversed()).toList();
        long max = Math.max(1L,rows.getFirst().getValue());
        double step = Math.min(43,height / Math.min(7,rows.size()));
        for (int i=0; i<Math.min(7,rows.size()); i++) {
            boolean rest = i==6 && rows.size()>7;
            String name = rest ? "Other ("+(rows.size()-6)+" categories)" : rows.get(i).getKey();
            long count = rest ? rows.stream().skip(6).mapToLong(Map.Entry::getValue).sum() : rows.get(i).getValue();
            if (i==0 && rows.size()>7) max=Math.max(max,rows.stream().skip(6).mapToLong(Map.Entry::getValue).sum());
            double top = y+i*step;
            text(slide,x,top,width-75,16,name.length()>32?name.substring(0,31)+"…":name,10,false,SLATE_DARK);
            text(slide,x+width-72,top,72,16,formatNum(count),10,true,SLATE_DARK);
            bar(slide,x,top+18,width,ROW_ALT);
            if(count>0) bar(slide,x,top+18,Math.max(1,width*count/max),TEAL);
        }
    }

    private void bar(XSLFSlide slide,double x,double y,double width,Color color) {
        var shape=slide.createAutoShape();
        shape.setShapeType(ShapeType.RECT);
        shape.setAnchor(new Rectangle2D.Double(x,y,width,5));
        shape.setFillColor(color);
        shape.setLineColor(null);
    }

    private void text(XSLFSlide slide, double x, double y, double width, double height,
            String value, double fontSize, boolean bold, Color color) {
        XSLFTextBox box = slide.createTextBox();
        box.setAnchor(new Rectangle2D.Double(x, y, width, height));
        box.setLeftInset(0); box.setRightInset(0); box.setTopInset(0); box.setBottomInset(0);
        box.setVerticalAlignment(org.apache.poi.sl.usermodel.VerticalAlignment.MIDDLE);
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
        return String.format(java.util.Locale.US,"%,d", n);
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
