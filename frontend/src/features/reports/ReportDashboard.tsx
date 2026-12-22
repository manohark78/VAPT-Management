import React, { lazy, Suspense, useCallback, useEffect, useRef, useState } from 'react';
import { formatApplicationTimestamp } from '../../shared/formatApplicationTimestamp';
const ReactECharts = lazy(() => import('./ReactECharts'));
import { ApiResponse, request } from '../../api/httpClient';
import { ReportSection } from './ReportSectionPage';
import { reportApiPath } from './reportApi';
import type { ImportProgress } from './useImportProgress';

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
const CHART_PALETTE = ['#007aa3', '#0a2240', '#00a6ca', '#fcd800', '#0d9488', '#334e68', '#d97706', '#5c7089'];
const chartBase = {
  color: CHART_PALETTE,
  grid: { left: 180, right: 50, top: 18, bottom: 38, containLabel: false },
  tooltip: { trigger: 'axis', backgroundColor: '#0a2240', borderWidth: 0, textStyle: { color: '#ffffff', fontSize: 12 } },
  xAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#eef2f6' } }, axisLabel: { color: '#5c7089' } },
  yAxis: { type: 'category', inverse: true, axisLine: { lineStyle: { color: '#dce4ee' } }, axisLabel: { width: 160, overflow: 'truncate', ellipsis: '...', color: '#0f2537' } }
};

function CountsBar({ title, values, filter, onFilter, filterLabel, secondaryFilter, onSecondaryFilter, secondaryFilterLabel, secondaryValues }: { title: string; values: Record<string, number>;
  filter?: string; onFilter?: (value: string) => void; filterLabel?: string;
  secondaryFilter?: string; onSecondaryFilter?: (value: string) => void; secondaryFilterLabel?: string; secondaryValues?: Record<string, number> }) {
  const names = Object.keys(values).sort((a, b) => values[b] - values[a]);
  const option = { ...chartBase, yAxis: { ...chartBase.yAxis, data: names },
    series: [{ type: 'bar', data: names.map(name => values[name]), barMaxWidth: 26, itemStyle: { borderRadius: [0, 4, 4, 0], color: '#007aa3' }, label: { show: true, position: 'right', color: '#0a2240', fontWeight: 600 } }] };
  return <article className="report-card dashboard-card"><header className="dashboard-card-header"><h3>{title}</h3>
    {onFilter && <label className="dashboard-filter">Filter by {filterLabel}<select value={filter || ''} onChange={event => onFilter(event.target.value)}>
      <option value="">All</option>{names.map(name => <option key={name} value={name}>{name || 'Unspecified'}</option>)}
    </select></label>}{onSecondaryFilter && <label className="dashboard-filter">Filter by {secondaryFilterLabel}<select value={secondaryFilter || ''} onChange={event => onSecondaryFilter(event.target.value)}>
      <option value="">All</option>{Object.keys(secondaryValues || {}).map(name => <option key={name} value={name}>{name || 'Unspecified'}</option>)}
    </select></label>}</header>
    {names.length ? <Suspense fallback={<p className="muted">Loading chart…</p>}><ReactECharts option={option} notMerge style={{ height: Math.max(210, names.length * 34 + 65) }} opts={{ renderer: 'canvas' }} /></Suspense> : <p className="muted">No matching report data.</p>}
  </article>;
}

function Donut({ title, values, description, onClick, activeFilter }: { title: string; values: Record<string, number>; description?: string; onClick?: (name: string) => void; activeFilter?: string }) {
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
    color: CHART_PALETTE,
    tooltip: { trigger: 'item', formatter: '{b}: {c} ({d}%)', backgroundColor: '#0a2240', borderWidth: 0, textStyle: { color: '#ffffff', fontSize: 12 } },
    legend: { bottom: 0, textStyle: { color: '#334e68', fontSize: 12 } },
    series: [{ type: 'pie', radius: ['48%', '72%'], itemStyle: { borderColor: '#ffffff', borderWidth: 2 }, data: [...chartValues].map(([name, value]) => ({ name, value })) }],
    graphic: [{ type: 'text', left: 'center', top: '42%', style: { text: `${displayTotal.toLocaleString()}\n${displayLabel}`, textAlign: 'center', fill: '#0a2240', fontSize: 14, fontWeight: 700 } }]
  }} /></Suspense></article>;
}

interface ReconciliationEntry { identity: string; present: boolean[]; classifications: (string | null)[]; changedFields: string[]; fieldHistory: Record<string, (string | null)[]> }
interface ReconciliationData { versions: { id: string; completedAt: string; label: string; completeSnapshot: boolean }[];
  trend: { id: string; label: string; openFindings: number; closedFindings: number; newFindings: number; reopenedFindings: number; carriedForwardFindings: number }[];
  comparison: { newFindings: number; carriedFindings: number; resolvedFindings: number | null; pendingReview: number | null; returnedFindings: number; reopenedFindings: number; identityField: string } | null;
  entries: ReconciliationEntry[]; totalIdentities: number; page: number; totalPages: number; requiredSnapshots: number }
function Reconciliation({ sectionId, initialData }: { sectionId: string; initialData: ReconciliationData | null }) {
  const [data, setData] = useState<ReconciliationData>({ versions: [], trend: [], comparison: null, entries: [], totalIdentities: 0, page: 0, totalPages: 0, requiredSnapshots: 4 });
  const [selected, setSelected] = useState(['', '', '', '']); const [error, setError] = useState(''); const [page, setPage] = useState(0);
  const selectedRef = useRef<string[]>([]);
  const requestController = useRef<AbortController | null>(null);
  const load = useCallback(async (ids: string[], nextPage = 0) => {
    requestController.current?.abort();
    const controller = new AbortController();
    requestController.current = controller;
    try {
      const params = new URLSearchParams(); ids.forEach(id => { if (id) params.append('snapshots', id); });
      params.set('page', String(nextPage)); params.set('size', '25');
      const response = await request<ApiResponse<ReconciliationData>>(`${reportApiPath(sectionId, 'dashboard/reconciliation')}?${params}`, { signal: controller.signal });
      const next = response.data || { versions: [], trend: [], comparison: null, entries: [], totalIdentities: 0, page: 0, totalPages: 0, requiredSnapshots: 4 }; setData(next); setError('');
    } catch { if (!controller.signal.aborted) setError('Report reconciliation data is unavailable.'); }
  }, [sectionId]);
  useEffect(() => () => requestController.current?.abort(), [sectionId]);
  useEffect(() => {
    requestController.current?.abort();
    if (!initialData) return;
    const validIds = initialData.versions.filter(version => version.completeSnapshot).map(version => version.id);
    const previous = selectedRef.current.filter(id => validIds.includes(id));
    const ids = previous.length >= 2 ? previous : validIds.slice(-4);
    selectedRef.current = ids;
    setData({ ...initialData, trend: initialData.trend.filter(point => ids.includes(point.id)), comparison: null, entries: [], totalIdentities: 0, page: 0, totalPages: 0 });
    setSelected(ids);
    setPage(0);
    setError('');
    if (ids.length === 4) void load(ids, 0);
  }, [initialData, load]);
  const changeSnapshot = (index: number, id: string) => {
    const slots = [selected[0] || '', selected[1] || '', selected[2] || '', selected[3] || ''];
    slots[index] = id;
    const next = slots.filter(Boolean)
      .filter((value, idx, arr) => arr.indexOf(value) === idx)
      .sort((a, b) => data.versions.findIndex(version => version.id === a) - data.versions.findIndex(version => version.id === b));
    selectedRef.current = next;
    setSelected(next); setPage(0);
    if (next.length >= 2) void load(next, 0);
    else setData(current => ({ ...current, trend: [], comparison: null, entries: [], totalIdentities: 0, page: 0, totalPages: 0 }));
  };
  const option = {
    color: CHART_PALETTE,
    legend: { top: 0, type: 'scroll', textStyle: { color: '#5c7089', fontSize: 12 } },
    grid: { left: 48, right: 24, top: 44, bottom: 72, containLabel: true },
    tooltip: { trigger: 'axis', backgroundColor: '#0a2240', borderWidth: 0, textStyle: { color: '#ffffff', fontSize: 12 } },
    xAxis: { type: 'category', data: data.trend.map(value => value.label), axisLine: { lineStyle: { color: '#dce4ee' } }, axisLabel: { rotate: 20, interval: 0, color: '#5c7089' } },
    yAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#eef2f6' } }, axisLabel: { color: '#5c7089' } },
    series: [
      ...([['Open', 'openFindings'], ['Closed', 'closedFindings'], ['New', 'newFindings'],
        ['Reopened', 'reopenedFindings'], ['Carried forward', 'carriedForwardFindings']] as const)
        .map(([name, key], index) => ({ type: 'bar', name, barMaxWidth: 22,
          itemStyle: { color: CHART_PALETTE[index], borderRadius: [3, 3, 0, 0] },
          data: data.trend.map(value => value[key]) })),
      { type: 'line', name: 'Total findings', smooth: true, symbolSize: 7, z: 5,
        lineStyle: { width: 3, color: '#0a2240' }, itemStyle: { color: '#0a2240' },
        data: data.trend.map(value => value.openFindings + value.closedFindings), label: { show: false } }
    ]
  };
  return <article className="report-card dashboard-card dashboard-card-full"><header className="dashboard-card-header"><div><h3>Report comparison</h3><p className="muted">Select two reports for lifecycle totals, or four reports for identity-level comparison.</p></div><div className="dashboard-version-selectors">
    {[0, 1, 2, 3].map(index => {
      const completeVersions = data.versions.filter(version => version.completeSnapshot);
      const currentVal = selected[index] || '';
      return <label key={index}>Snapshot {index + 1}<select value={currentVal} onChange={event => changeSnapshot(index, event.target.value)}>
        <option value="">None</option>
        {completeVersions.filter(version => version.id === currentVal || !selected.includes(version.id)).map(version => <option key={version.id} value={version.id}>{version.label}</option>)}
      </select></label>;
    })}
  </div></header>{error && <div role="alert" className="inline-error">{error}</div>}
    {data.comparison && <><h4>Four-snapshot identity comparison</h4><p className="muted">Classification totals and identity details cover the four selected complete reports.</p><div className="dashboard-recon-metrics">{[['New', data.comparison.newFindings], ['Carried', data.comparison.carriedFindings], ['Resolved', data.comparison.resolvedFindings], ['Returned', data.comparison.returnedFindings], ['Reopened', data.comparison.reopenedFindings]].map(([label, value]) => <div key={String(label)}><span>{label}</span><strong>{value === null ? '—' : Number(value).toLocaleString()}</strong></div>)}</div></>}
    {selected.length === 2 && data.trend.length === 2 && <div className="comparison-table-wrap"><h4>Two-report side-by-side comparison</h4><table className="history-table"><thead><tr><th>Metric</th><th>{data.trend[0].label}</th><th>{data.trend[1].label}</th><th>Difference</th></tr></thead><tbody>{([['Open', 'openFindings'], ['Closed', 'closedFindings'], ['New', 'newFindings'], ['Reopened', 'reopenedFindings'], ['Carried forward', 'carriedForwardFindings']] as const).map(([label, key]) => { const first = data.trend[0][key], second = data.trend[1][key]; return <tr key={key}><th>{label}</th><td>{first.toLocaleString()}</td><td>{second.toLocaleString()}</td><td>{(second - first > 0 ? '+' : '') + (second - first).toLocaleString()}</td></tr>; })}</tbody></table></div>}
    {data.trend.length > 0 ? <><h4>Finding lifecycle per report date</h4><p className="muted">Counts are based on persisted finding classifications for each committed report. Partial uploads are combined into the completed report date.</p><Suspense fallback={<p className="muted">Loading chart…</p>}><ReactECharts option={option} style={{ height: 300 }} notMerge /></Suspense></> : <p className="muted">No committed report versions are available.</p>}
    {data.comparison && <div className="comparison-table-wrap"><table className="history-table"><thead><tr><th>{data.comparison.identityField}</th><th>Presence</th><th>Changed fields</th></tr></thead><tbody>{data.entries.map(entry => <tr key={entry.identity}><td>{entry.identity}</td><td>{entry.present.map((exists, index) => `W${index + 1}: ${exists ? 'present' : 'absent'}`).join(' · ')}</td><td>{entry.changedFields.length ? entry.changedFields.map(field => <details key={field}><summary>{field}</summary><ol>{entry.fieldHistory[field]?.map((value, index) => <li key={index}>Snapshot {index + 1}: {value || '—'}</li>)}</ol></details>) : 'No field changes'}</td></tr>)}</tbody></table>
      <div className="dashboard-version-selectors"><button disabled={page <= 0} onClick={() => { const next = page - 1; setPage(next); void load(selected, next); }}>Previous</button><span>Page {page + 1} of {Math.max(1, data.totalPages)} · {data.totalIdentities} identities</span><button disabled={page + 1 >= data.totalPages} onClick={() => { const next = page + 1; setPage(next); void load(selected, next); }}>Next</button></div></div>}
  </article>;
}

export const ReportDashboard: React.FC<{ section: ReportSection; refreshKey?: number; importProgress?: ImportProgress | null; onOpenHistory?: () => void }> = ({ section, refreshKey = 0, importProgress = null, onOpenHistory }) => {
  const [summary, setSummary] = useState<DashboardSummary | null>(null); const [error, setError] = useState('');
  const [reconciliation, setReconciliation] = useState<ReconciliationData | null>(null);
  const [filters, setFilters] = useState<Filters>(EMPTY_FILTERS);
  const load = useCallback(async (next: Filters, signal: AbortSignal) => {
    const params = new URLSearchParams();
    if (next.risk) params.set('riskRating', next.risk);
    if (next.environment) params.set('environment', next.environment);
    if (next.asset) params.set('asset', next.asset);
    if (next.publicFacing) params.set('publicFacing', next.publicFacing);
    if (next.application) params.set('application', next.application);
    if (next.compliance) params.set('compliance', next.compliance);
    const summaryTask = request<ApiResponse<DashboardSummary>>(`${reportApiPath(section.id, 'dashboard/summary')}?${params}`, { signal })
      .then(response => {
        if (!signal.aborted) {
          setSummary(response.data || null);
          setError(response.data ? '' : 'Dashboard summary is unavailable.');
        }
      });
    const reconciliationTask = request<ApiResponse<ReconciliationData>>(`${reportApiPath(section.id, 'dashboard/reconciliation')}?page=0&size=25`, { signal })
      .then(response => {
        if (signal.aborted) return;
        const data = response.data || null;
        setReconciliation(data);
        const latest = data?.trend[data.trend.length - 1];
        if (latest) setSummary(current => current ? ({ ...current, newFindings: latest.newFindings,
          carriedFindings: latest.carriedForwardFindings, reopenedFindings: latest.reopenedFindings }) : current);
      });
    const results = await Promise.allSettled([summaryTask, reconciliationTask]);
    if (!signal.aborted && results.some(result => result.status === 'rejected')) {
      setError(results.every(result => result.status === 'rejected')
        ? 'Dashboard data could not be loaded.' : 'Some dashboard details could not be loaded.');
    }
  }, [section.id]);
  useEffect(() => {
    const controller = new AbortController();
    void load(filters, controller.signal);
    return () => controller.abort();
  }, [load, filters, refreshKey]);
  const update = (key: keyof Filters, value: string) => setFilters(current => ({ ...current, [key]: value }));
  const appSec = section.id === 'appsec-findings-pt'; const internal = section.id === 'internal-va';
  return <div className="report-dashboard">{importProgress && <section className={`import-progress-banner${importProgress.processing ? ' is-processing' : ' is-paused'}`} role="status" aria-live="polite">
      <div className="import-progress-heading"><div><strong>{importProgress.processing ? `Report import · ${importProgress.currentStage.toLowerCase()}` : 'Reconciliation paused'}</strong><span>{importProgress.message}</span></div>
        {onOpenHistory && <button type="button" className="secondary-button" onClick={onOpenHistory}>Import history</button>}</div>
      <progress max="100" value={importProgress.stagePercent ?? undefined} aria-label="Report import progress" />
      <div className="import-progress-meta"><span>{importProgress.originalFilename} · Report date {importProgress.reportDate || '—'}</span>
        {importProgress.rowsTotal > 0 && <span>{importProgress.rowsProcessed.toLocaleString()} / {importProgress.rowsTotal.toLocaleString()} rows</span>}
        {importProgress.resolvedFindings > 0 && <span>{importProgress.resolvedFindings.toLocaleString()} findings resolved</span>}</div>
    </section>}{error && <div role="alert" className="inline-error">{error}</div>}
    {summary && <div className="metric-grid"><div><span>Open findings</span><strong>{summary.openFindings.toLocaleString()}</strong></div><div><span>Closed findings</span><strong>{summary.closedFindings.toLocaleString()}</strong></div><div><span>New findings</span><strong>{summary.newFindings?.toLocaleString() ?? '—'}</strong></div><div><span>Carried forward</span><strong>{summary.carriedFindings?.toLocaleString() ?? '—'}</strong></div><div><span>Reopened findings</span><strong>{summary.reopenedFindings?.toLocaleString() ?? '—'}</strong></div><div><span>Snapshot as of (UTC)</span><strong>{formatApplicationTimestamp(summary.asOf)}</strong></div></div>}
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
