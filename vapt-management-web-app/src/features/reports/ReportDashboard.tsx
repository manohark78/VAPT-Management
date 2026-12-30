import React, { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react';
import { formatApplicationTimestamp } from '../../shared/formatApplicationTimestamp';
const ReactECharts = lazy(() => import('./ReactECharts'));
import { ApiResponse, request } from '../../api/httpClient';
import { ReportSection } from './ReportSectionPage';
import { reportApiPath } from './reportApi';
import { DateCoverage } from './DateCoverage';
import type { ImportProgress } from './useImportProgress';
import { useTheme } from '../../styles/Theme';

interface DashboardSummary {
  reportSectionId: string; asOf: string; openFindings: number; closedFindings: number;
  newFindings: number | null; carriedFindings: number | null; reopenedFindings: number | null;
  riskRating: Record<string, number>; complianceStatus: Record<string, number>;
  applications: Record<string, number>; appTags: Record<string, number>; environments: Record<string, number>;
  riskScores: Record<string, number>; severities: Record<string, number>; remediation: Record<string, number>;
  assets: Record<string, number>; publicFacingApplications: Record<string, number>;
}
interface Filters { risk: string; environment: string; asset: string; publicFacing: string; application: string; compliance: string }
const EMPTY_FILTERS: Filters = { risk: '', environment: '', asset: '', publicFacing: '', application: '', compliance: '' };
const UNSPECIFIED_FILTER = '__UNSPECIFIED__';
const chartColors = {
  light: {
    palette: ['#007aa3', '#4264a1', '#008cab', '#af6b1b', '#147e70', '#7864a5', '#a84371', '#5c7089'],
    text: '#0f2537', muted: '#5c7089', border: '#dce4ee', surface: '#ffffff',
  },
  dark: {
    palette: ['#6dd1ee', '#9bb1f0', '#5fc5b4', '#f1be69', '#9dca78', '#bea7ea', '#e99bbf', '#a6b7cb'],
    text: '#e4edf8', muted: '#a6b7cb', border: '#35475e', surface: '#172435',
  },
};

function useChartColors() {
  const { theme } = useTheme();
  return chartColors[theme];
}

// Keep full values on the bars and in tooltips, shorten only the tick labels.
const compactCount = new Intl.NumberFormat('en-US', { notation: 'compact', maximumFractionDigits: 1 });
const baseChartOptions = (colors: typeof chartColors.light) => ({
  color: colors.palette,
  grid: { left: 145, right: 58, top: 18, bottom: 38, containLabel: false },
  tooltip: { renderMode: 'richText', trigger: 'axis', backgroundColor: '#0a2240', borderWidth: 0, textStyle: { color: '#ffffff', fontSize: 12 } },
  xAxis: { type: 'value', minInterval: 1, splitNumber: 4, splitLine: { lineStyle: { color: colors.border } },
    axisLabel: { color: colors.muted, hideOverlap: true, formatter: (n:number) => compactCount.format(n) } },
  yAxis: { type: 'category', inverse: true, axisLine: { lineStyle: { color: colors.border } }, axisLabel: { width: 130, overflow: 'truncate', ellipsis: '...', color: colors.text } }
});

function CountsBar({ title, values, filter, onFilter, filterLabel, secondaryFilter, onSecondaryFilter, secondaryFilterLabel, secondaryValues }: { title: string; values: Record<string, number>;
  filter?: string; onFilter?: (value: string) => void; filterLabel?: string;
  secondaryFilter?: string; onSecondaryFilter?: (value: string) => void; secondaryFilterLabel?: string; secondaryValues?: Record<string, number> }) {
  const colors = useChartColors();
  const chartBase = baseChartOptions(colors);
  const allNames = Object.keys(values).sort((a, b) => values[b] - values[a]);
  const [page,setPage]=useState(0);
  const current=Math.min(page,Math.max(0,Math.ceil(allNames.length/8)-1));
  const names=allNames.slice(current*8,current*8+8);
  const option = { ...chartBase, media: [{ query: { maxWidth: 410 },
    option: { grid: { left: 102 }, yAxis: { axisLabel: { width: 90 } }, xAxis: { splitNumber: 2 } } }],
    yAxis: { ...chartBase.yAxis, data: names },
    series: [{ type: 'bar', data: names.map(name => values[name]), barMaxWidth: 26, itemStyle: { borderRadius: [0, 4, 4, 0], color: colors.palette[0] }, label: { show: true, position: 'right', color: colors.text, fontWeight: 600 } }] };
  return <article className="report-card dashboard-card"><header className="dashboard-card-header"><h3>{title}</h3>
    {onFilter && <label className="dashboard-filter">Filter by {filterLabel}<select value={filter || ''} onChange={event => onFilter(event.target.value)}>
      <option value="">All</option>{allNames.map(name => <option key={name} value={name}>{name || 'Unspecified'}</option>)}
    </select></label>}{onSecondaryFilter && <label className="dashboard-filter">Filter by {secondaryFilterLabel}<select value={secondaryFilter || ''} onChange={event => onSecondaryFilter(event.target.value)}>
      <option value="">All</option>{Object.keys(secondaryValues || {}).map(name => <option key={name} value={name}>{name || 'Unspecified'}</option>)}
    </select></label>}</header>
    {allNames.length>8 && <div><button disabled={current===0} onClick={()=>setPage(current-1)}>Previous</button> {current*8+1}–{current*8+names.length} of {allNames.length} <button disabled={(current+1)*8>=allNames.length} onClick={()=>setPage(current+1)}>Next</button></div>}
    {names.length ? <Suspense fallback={<p className="muted">Loading chart…</p>}><ReactECharts option={option} notMerge style={{ height: Math.max(210, names.length * 34 + 65) }} opts={{ renderer: 'canvas' }} /></Suspense> : <p className="muted">No matching report data.</p>}
  </article>;
}

function Donut({ title, values, description, onClick, activeFilter }: { title: string; values: Record<string, number>; description?: string; onClick?: (name: string) => void; activeFilter?: string }) {
  const colors = useChartColors();
  const entries = Object.entries(values); 
  const total = entries.reduce((sum, [, count]) => sum + count, 0);
  const displayTotal = activeFilter === UNSPECIFIED_FILTER
    ? ((values.UNSPECIFIED || 0) + (values[''] || 0))
    : activeFilter ? (values[activeFilter] || 0) : total;
  const displayLabel = activeFilter === UNSPECIFIED_FILTER ? 'Unspecified' : activeFilter || 'Total';
  const chartValues = new Map<string, number>();
  entries.forEach(([name, count]) => {
    const label = !name || name === 'UNSPECIFIED' ? 'Unspecified' : name;
    chartValues.set(label, (chartValues.get(label) || 0) + count);
  });
  
  const onEvents = onClick ? {
    click: (params: any) => {
      if (params.componentType === 'series') {
        onClick(params.name === 'Unspecified' ? UNSPECIFIED_FILTER : params.name);
      }
    }
  } : undefined;
  
  return <article className="report-card dashboard-card"><h3>{title}</h3>{description && <p className="muted">{description}</p>}<Suspense fallback={<p className="muted">Loading chart…</p>}><ReactECharts style={{ height: 265 }} opts={{ renderer: 'canvas' }} onEvents={onEvents} option={{
    color: colors.palette,
    tooltip: { renderMode: 'richText', trigger: 'item', formatter: '{b}: {c} ({d}%)', backgroundColor: '#0a2240', borderWidth: 0, textStyle: { color: '#ffffff', fontSize: 12 } },
    legend: { bottom: 0, textStyle: { color: colors.muted, fontSize: 12 } },
    series: [{ type: 'pie', radius: ['48%', '72%'], itemStyle: { borderColor: colors.surface, borderWidth: 2 }, data: [...chartValues].map(([name, value]) => ({ name, value })) }],
    graphic: [{ type: 'text', left: 'center', top: '42%', style: { text: `${displayTotal.toLocaleString()}\n${displayLabel}`, textAlign: 'center', fill: colors.text, fontSize: 14, fontWeight: 700 } }]
  }} /></Suspense></article>;
}

interface ReconciliationData { versions: { id: string; completedAt: string; label: string; completeSnapshot: boolean }[];
  trend: { id: string; label: string; openFindings: number; closedFindings: number; newFindings: number; reopenedFindings: number; carriedForwardFindings: number }[];
}

function ReportComparison({sectionId,data}:{sectionId:string;data:ReconciliationData}) {
  const versions=data.versions.filter(v=>v.completeSnapshot);
  const [selection,setSelection]=useState<string[]>([]);
  const ids=selection.length===2 && selection.every(id=>versions.some(v=>v.id===id))
    ? selection : versions.slice(-2).map(v=>v.id);
  const [older,newer]=ids;
  const local=data.trend.filter(p=>ids.includes(p.id));
  const [remote,setRemote]=useState<{key:string;points:ReconciliationData['trend'];error?:string}>();
  const key=[sectionId,older,newer].join('/');
  const needsFetch=ids.length===2 && local.length!==2;
  useEffect(()=>{
    if(!needsFetch)return;
    const controller=new AbortController();
    const params=new URLSearchParams();
    params.append('snapshots',older);
    params.append('snapshots',newer);
    void request<ApiResponse<ReconciliationData>>(reportApiPath(sectionId,'dashboard/reconciliation')+'?'+params,{signal:controller.signal})
      .then(result=>{
        if(controller.signal.aborted)return;
        const points=result.data?.trend||[];
        if(points.length!==2 || points[0].id!==older || points[1].id!==newer)throw new Error('Missing report');
        setRemote({key,points});
      }).catch(()=>{if(!controller.signal.aborted)setRemote({key,points:[],error:'Could not load this comparison.'});});
    return ()=>controller.abort();
  },[sectionId,older,newer,needsFetch,key]);
  const points=needsFetch ? (remote?.key===key ? remote.points : []) : local;
  const metrics=[['Open','openFindings'],['Closed','closedFindings'],['New','newFindings'],
    ['Reopened','reopenedFindings'],['Carried forward','carriedForwardFindings']] as const;
  return <article className="report-card dashboard-card-full report-comparison">
    <h3>Compare two reports</h3>
    {versions.length<2 ? <p className="muted">Publish two complete reports to compare them.</p> : <>
      <p className="muted">Choose any two complete reports. The difference is the later count minus the earlier count.</p>
      <div className="dashboard-version-selectors">
        {ids.map((id,index)=><label key={index}>{index===0?'Earlier report':'Later report'}
          <select value={id} onChange={event=>{
            const pair=[event.target.value,ids[1-index]];
            setSelection(versions.filter(v=>pair.includes(v.id)).map(v=>v.id));
          }}>
            {versions.map(v=><option key={v.id} value={v.id} disabled={v.id===ids[1-index]}>{v.label}</option>)}
          </select></label>)}
      </div>
      {points.length===2 ? <div className="comparison-table-wrap"><table className="history-table">
        <thead><tr><th>Metric</th><th>{points[0].label}</th><th>{points[1].label}</th><th>Difference</th></tr></thead>
        <tbody>{metrics.map(([label,metric])=>{
          const a=points[0][metric],b=points[1][metric];
          return <tr key={metric}><th>{label}</th><td>{a.toLocaleString()}</td><td>{b.toLocaleString()}</td>
            <td>{b>a?'+':''}{(b-a).toLocaleString()}</td></tr>;
        })}</tbody></table></div>
        : remote?.key===key && remote.error ? <p role="alert">{remote.error}</p> : <p role="status">Loading comparison…</p>}
    </>}
  </article>;
}

function Reconciliation({ sectionId, initialData }: { sectionId: string; initialData: ReconciliationData | null }) {
  const colors=useChartColors();
  const data=initialData ?? {trend:[]};
  const chartRef=useRef<{resize:()=>void;isDisposed:()=>boolean}|null>(null);
  const chartWrap=useRef<HTMLDivElement>(null);
  const [plotWidth,setPlotWidth]=useState(0);
  useEffect(()=>{
    const el=chartWrap.current;
    if(!el)return;
    const observer=new ResizeObserver(()=>{setPlotWidth(el.clientWidth);if(chartRef.current && !chartRef.current.isDisposed())chartRef.current.resize();});
    observer.observe(el);
    return ()=>observer.disconnect();
  },[data.trend.length]);
  const option = {
    animation: false,
    color: colors.palette,
    legend: { top: 6, left: 0, right: 0, itemWidth: 12, itemHeight: 10, itemGap: 10, type: 'plain', textStyle: { color: colors.muted, fontSize: 12 } },
    grid: { left: 4, right: 10, top: plotWidth<360?100:plotWidth<540?74:48, bottom: 10, containLabel: true },
    tooltip: { renderMode: 'richText', trigger: 'axis', backgroundColor: '#0a2240', borderWidth: 0, textStyle: { color: '#ffffff', fontSize: 12 } },
    xAxis: { type: 'category', boundaryGap: true, data: data.trend.map(value => value.label), axisLine: { lineStyle: { color: colors.border } }, axisLabel: { interval: 0, fontSize: plotWidth<360?10:12, rotate: plotWidth<640 && data.trend.length>3?60:0, margin: 12, color: colors.muted, formatter: (v:string)=>v.slice(8)+'/'+v.slice(5,7)+'/'+v.slice(2,4) } },
    yAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: colors.border } }, axisLabel: { color: colors.muted } },
    series: [
      ...([['Open', 'openFindings'], ['Closed', 'closedFindings'], ['New', 'newFindings'],
        ['Reopened', 'reopenedFindings'], ['Carried forward', 'carriedForwardFindings']] as const)
        .map(([name, key], index) => ({ type: 'bar', name, barMaxWidth: 26, barCategoryGap: '25%',
          itemStyle: { color: colors.palette[index], borderRadius: [3, 3, 0, 0] },
          data: data.trend.map(value => value[key]) })),
      { type: 'line', name: 'Total findings', smooth: false, symbolSize: 7, z: 5,
        lineStyle: { width: 3, color: colors.text }, itemStyle: { color: colors.text },
        data: data.trend.map(value => value.openFindings + value.closedFindings), label: { show: false } }
    ]
  };
  if(!initialData)return null;
  return <>
    <ReportComparison key={sectionId} sectionId={sectionId} data={initialData}/>
    <article className="report-card dashboard-card-full report-comparison">
      <h3>Monthly reconciliation</h3>
      <p className="muted">Finding lifecycle by report date for the latest eight published reports. Partial files count with their completed report.</p>
      {data.trend.length>0 ? <div className="trend-scroll"><div className="trend-plot" ref={chartWrap}>
        <Suspense fallback={<p className="muted">Loading chart…</p>}>
          <ReactECharts onChartReady={chart=>{chartRef.current=chart;}} option={option}
            style={{height:plotWidth>=640?390:360,width:'100%',minHeight:360}} notMerge />
        </Suspense>
      </div></div> : <p className="muted">No committed report versions are available.</p>}
    </article>
  </>;
}

function dashboardQuery(next: Filters) {
    const params = new URLSearchParams();
    if (next.risk) params.set('riskRating', next.risk);
    if (next.environment) params.set('environment', next.environment);
    if (next.asset) params.set('asset', next.asset);
    if (next.publicFacing) params.set('publicFacing', next.publicFacing);
    if (next.application) params.set('application', next.application);
    if (next.compliance) params.set('compliance', next.compliance);
    return params.toString();
}

export const ReportDashboard: React.FC<{ section: ReportSection; canDrill?: boolean; refreshKey?: number; importProgress?: ImportProgress | null; onOpenHistory?: () => void }> = ({ section, canDrill = false, refreshKey = 0, importProgress = null, onOpenHistory }) => {
  const [refresh, setRefresh] = useState(0);
  useEffect(()=>{
    const onFocus=()=>setRefresh(n=>n+1);
    window.addEventListener('focus',onFocus);
    return ()=>window.removeEventListener('focus',onFocus);
  },[]);
  const [summary, setSummary] = useState<DashboardSummary | null>(null); const [error, setError] = useState('');
  const [reconciliation, setReconciliation] = useState<ReconciliationData | null>(null);
  const [filters, setFilters] = useState<Filters>(EMPTY_FILTERS);
  const load = useCallback(async (next: Filters, signal: AbortSignal) => {
    const params = dashboardQuery(next);
    const summaryTask = request<ApiResponse<DashboardSummary>>(`${reportApiPath(section.id, 'dashboard/summary')}?${params}`, { signal })
      .then(response => {
        if (!signal.aborted) {
          setSummary(response.data || null);
          setError(response.data ? '' : 'Dashboard summary is unavailable.');
        }
      });
    await summaryTask.catch(()=>{if(!signal.aborted){setSummary(null);setError('Dashboard summary is unavailable.');}});
  }, [section.id]);
  useEffect(()=>{
    const controller=new AbortController();
    void request<ApiResponse<ReconciliationData>>(reportApiPath(section.id,'dashboard/reconciliation')+'?page=0&size=25',{signal:controller.signal})
      .then(response=>{if(!controller.signal.aborted)setReconciliation(response.data??null);})
      .catch(()=>{if(!controller.signal.aborted){setReconciliation(null);setError('Reconciliation is unavailable.');}});
    return ()=>controller.abort();
  },[section.id,refreshKey]);
  useEffect(() => {
    const controller = new AbortController();
    void load(filters, controller.signal);
    return () => controller.abort();
  }, [load, filters, refreshKey, refresh]);
  const update = (key: keyof Filters, value: string) => setFilters(current => ({ ...current, [key]: value }));
  const latest = reconciliation?.trend[reconciliation.trend.length - 1];
  const query = dashboardQuery(filters);
  const appSec = section.id === 'appsec-findings-pt'; const internal = section.id === 'internal-va';
  return <div className="report-dashboard">{importProgress && <section className={`import-progress-banner${importProgress.processing ? ' is-processing' : ' is-paused'}`} role="status" aria-live="polite">
      <div className="import-progress-heading"><div><strong>{importProgress.processing ? `Report import · ${importProgress.currentStage.toLowerCase()}` : 'Reconciliation paused'}</strong><span>{importProgress.message}</span></div>
        {onOpenHistory && <button type="button" className="secondary-button" onClick={onOpenHistory}>Import history</button>}</div>
      <progress max="100" value={importProgress.stagePercent ?? undefined} aria-label="Report import progress" />
      <div className="import-progress-meta"><span>{importProgress.originalFilename} · Report date {importProgress.reportDate || '—'}</span>
        {importProgress.rowsTotal > 0 && <span>{importProgress.rowsProcessed.toLocaleString()} / {importProgress.rowsTotal.toLocaleString()} rows</span>}
        {importProgress.resolvedFindings > 0 && <span>{importProgress.resolvedFindings.toLocaleString()} findings closed</span>}</div>
    </section>}{error && <div role="alert" className="inline-error">{error}</div>}
    <div><button className="secondary-button" onClick={()=>setRefresh(n=>n+1)}>Refresh dashboard</button></div>
    {summary && <div className="metric-grid"><div><span>Open findings</span><strong>{summary.openFindings.toLocaleString()}</strong></div><div><span>Closed findings</span><strong>{summary.closedFindings.toLocaleString()}</strong></div><div><span>New findings</span><strong>{(latest?.newFindings ?? summary.newFindings)?.toLocaleString() ?? '—'}</strong></div><div><span>Carried forward</span><strong>{(latest?.carriedForwardFindings ?? summary.carriedFindings)?.toLocaleString() ?? '—'}</strong></div><div><span>Reopened findings</span><strong>{(latest?.reopenedFindings ?? summary.reopenedFindings)?.toLocaleString() ?? '—'}</strong></div><div><span>Snapshot as of</span><strong>{formatApplicationTimestamp(summary.asOf)}</strong></div></div>}
    <DateCoverage canDrill={canDrill} key={section.id + query + refreshKey + ':' + refresh} section={section.id} query={query} />
    <Reconciliation sectionId={section.id} initialData={reconciliation} />
    {appSec ? <>
      <Donut title="Severity" values={summary?.severities || {}} />
      <CountsBar title="Remediation" values={summary?.remediation || {}} />
    </> : <>
      <Donut title="Source compliance status" values={summary?.complianceStatus || {}}
        description="Latest imported Compliance Status values for open findings; this chart does not calculate SLA due dates."
        onClick={(name) => update('compliance', filters.compliance === name ? '' : name)}
        activeFilter={filters.compliance} />
      <CountsBar title="Risk Rating" values={summary?.riskRating || {}} filter={filters.risk} filterLabel="risk rating" onFilter={value => update('risk', value)} />
      <CountsBar title="System Environment" values={summary?.environments || {}} filter={filters.environment} filterLabel="environment" onFilter={value => update('environment', value)} secondaryFilter={internal ? filters.asset : undefined} secondaryFilterLabel={internal ? 'asset type' : undefined} secondaryValues={internal ? summary?.assets : undefined} onSecondaryFilter={internal ? value => update('asset', value) : undefined} />
      <CountsBar title="Application" values={summary?.applications || {}} filter={filters.application} filterLabel="application" onFilter={value => update('application', value)} />
      <CountsBar title="Findings by Application Tag" values={summary?.appTags || {}} />
      {internal && <CountsBar title="Asset Type" values={summary?.assets || {}} filter={filters.asset} filterLabel="asset" onFilter={value => update('asset', value)} />}
      <CountsBar title="Public Facing" values={summary?.publicFacingApplications || {}} filter={filters.publicFacing} filterLabel="public facing" onFilter={value => update('publicFacing', value)} />
      <CountsBar title="Remediation" values={summary?.remediation || {}} />
    </>}
  </div>;
};
