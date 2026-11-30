import React, { useCallback, useEffect, useState } from 'react';
import ReactECharts from 'echarts-for-react';
import { ApiResponse, request } from '../../api/httpClient';
import { ReportSection } from './ReportSectionPage';

interface DashboardSummary {
  reportSectionId: string; asOf: string; openFindings: number; closedFindings: number;
  riskRating: Record<string, number>; complianceStatus: Record<string, number>;
  applications: Record<string, number>; appTags: Record<string, number>; environments: Record<string, number>;
  riskScores: Record<string, number>; severities: Record<string, number>; remediation: Record<string, number>;
  assets: Record<string, number>; publicFacingApplications: Record<string, number>;
}
interface Filters { risk: string; environment: string; asset: string; publicFacing: string; application: string }
const EMPTY_FILTERS: Filters = { risk: '', environment: '', asset: '', publicFacing: '', application: '' };
const CHART_PALETTE = ['#007aa3', '#0a2240', '#00a6ca', '#fcd800', '#0d9488', '#334e68', '#d97706', '#5c7089'];
const chartBase = {
  color: CHART_PALETTE,
  grid: { left: 150, right: 36, top: 18, bottom: 38, containLabel: false },
  tooltip: { trigger: 'axis', backgroundColor: '#0a2240', borderWidth: 0, textStyle: { color: '#ffffff', fontSize: 12 } },
  xAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#eef2f6' } }, axisLabel: { color: '#5c7089' } },
  yAxis: { type: 'category', inverse: true, axisLine: { lineStyle: { color: '#dce4ee' } }, axisLabel: { width: 140, overflow: 'break', lineHeight: 16, color: '#0f2537' } }
};

function CountsBar({ title, values, filter, onFilter, filterLabel }: { title: string; values: Record<string, number>;
  filter?: string; onFilter?: (value: string) => void; filterLabel?: string }) {
  const names = Object.keys(values).sort((a, b) => values[b] - values[a]);
  const option = { ...chartBase, yAxis: { ...chartBase.yAxis, data: names },
    series: [{ type: 'bar', data: names.map(name => values[name]), barMaxWidth: 26, itemStyle: { borderRadius: [0, 4, 4, 0], color: '#007aa3' }, label: { show: true, position: 'right', color: '#0a2240', fontWeight: 600 } }] };
  return <article className="report-card dashboard-card"><header className="dashboard-card-header"><h3>{title}</h3>
    {onFilter && <label className="dashboard-filter">Filter by {filterLabel}<select value={filter || ''} onChange={event => onFilter(event.target.value)}>
      <option value="">All</option>{names.map(name => <option key={name} value={name}>{name || 'Unspecified'}</option>)}
    </select></label>}</header>
    {names.length ? <ReactECharts option={option} notMerge style={{ height: Math.max(210, names.length * 34 + 65) }} opts={{ renderer: 'canvas' }} /> : <p className="muted">No matching report data.</p>}
  </article>;
}

function Donut({ title, values }: { title: string; values: Record<string, number> }) {
  const entries = Object.entries(values); const total = entries.reduce((sum, [, count]) => sum + count, 0);
  return <article className="report-card dashboard-card"><h3>{title}</h3><ReactECharts style={{ height: 265 }} opts={{ renderer: 'canvas' }} option={{
    color: CHART_PALETTE,
    tooltip: { trigger: 'item', formatter: '{b}: {c} ({d}%)', backgroundColor: '#0a2240', borderWidth: 0, textStyle: { color: '#ffffff', fontSize: 12 } },
    legend: { bottom: 0, textStyle: { color: '#334e68', fontSize: 12 } },
    series: [{ type: 'pie', radius: ['48%', '72%'], itemStyle: { borderColor: '#ffffff', borderWidth: 2 }, data: entries.map(([name, value]) => ({ name: name || 'Unspecified', value })) }],
    graphic: [{ type: 'text', left: 'center', top: '42%', style: { text: `${total.toLocaleString()}\nTotal`, textAlign: 'center', fill: '#0a2240', fontSize: 16, fontWeight: 700 } }]
  }} /></article>;
}

interface ReconciliationEntry { identity: string; present: boolean[]; classifications: (string | null)[]; changedFields: string[]; fieldHistory: Record<string, (string | null)[]> }
interface ReconciliationData { versions: { id: string; completedAt: string; label: string; completeSnapshot: boolean }[];
  trend: { id: string; label: string; acceptedRows: number }[];
  comparison: { newFindings: number; carriedFindings: number; resolvedFindings: number | null; pendingReview: number | null; returnedFindings: number; reopenedFindings: number; identityField: string } | null;
  entries: ReconciliationEntry[]; totalIdentities: number; page: number; totalPages: number; requiredSnapshots: number }
function Reconciliation({ sectionId }: { sectionId: string }) {
  const [data, setData] = useState<ReconciliationData>({ versions: [], trend: [], comparison: null, entries: [], totalIdentities: 0, page: 0, totalPages: 0, requiredSnapshots: 4 });
  const [selected, setSelected] = useState(['', '', '', '']); const [error, setError] = useState(''); const [page, setPage] = useState(0);
  const load = useCallback(async (ids: string[], nextPage = 0) => {
    try {
      const params = new URLSearchParams(); ids.forEach((id, index) => { if (id) params.set(`snapshot${index + 1}`, id); });
      params.set('page', String(nextPage)); params.set('size', '25');
      const response = await request<ApiResponse<ReconciliationData>>(`/api/reports/sections/${sectionId}/dashboard/reconciliation?${params}`);
      const next = response.data || { versions: [], trend: [], comparison: null, entries: [], totalIdentities: 0, page: 0, totalPages: 0, requiredSnapshots: 4 }; setData(next); setError('');
    } catch { setError('Report reconciliation data is unavailable.'); }
  }, [sectionId]);
  useEffect(() => { let cancelled = false; void (async () => {
    try {
      const response = await request<ApiResponse<ReconciliationData>>(`/api/reports/sections/${sectionId}/dashboard/reconciliation`);
      const initial = response.data || { versions: [], trend: [], comparison: null, entries: [], totalIdentities: 0, page: 0, totalPages: 0, requiredSnapshots: 4 };
      if (cancelled) return;
      setData(initial);
      if (initial.versions.length >= 4) {
        const ids = initial.versions.slice(-4).map(version => version.id); setSelected(ids); await load(ids);
      }
    } catch { if (!cancelled) setError('Report reconciliation data is unavailable.'); }
  })(); return () => { cancelled = true; }; }, [sectionId, load]);
  const changeSnapshot = (index: number, value: string) => {
    const next = [...selected]; next[index] = value; setSelected(next); setPage(0);
    if (next.every(Boolean) && new Set(next).size === 4) void load(next, 0);
    else setData(current => ({ ...current, comparison: null, entries: [], totalIdentities: 0, page: 0, totalPages: 0 }));
  };
  const option = {
    color: CHART_PALETTE,
    grid: { left: 40, right: 20, top: 24, bottom: 70, containLabel: true },
    tooltip: { trigger: 'axis', backgroundColor: '#0a2240', borderWidth: 0, textStyle: { color: '#ffffff', fontSize: 12 } },
    xAxis: { type: 'category', data: data.trend.map(value => value.label), axisLine: { lineStyle: { color: '#dce4ee' } }, axisLabel: { rotate: 20, interval: 0, color: '#5c7089' } },
    yAxis: { type: 'value', minInterval: 1, splitLine: { lineStyle: { color: '#eef2f6' } }, axisLabel: { color: '#5c7089' } },
    series: [{ type: 'line', smooth: true, symbolSize: 8, lineStyle: { width: 3, color: '#007aa3' }, itemStyle: { color: '#007aa3' }, areaStyle: { color: 'rgba(0, 122, 163, 0.08)' }, data: data.trend.map(value => value.acceptedRows), label: { show: true, color: '#0a2240', fontWeight: 600 } }]
  };
  return <article className="report-card dashboard-card dashboard-card-full"><header className="dashboard-card-header"><h3>Four-snapshot report comparison</h3><div className="dashboard-version-selectors">
    {selected.map((id, index) => <label key={index}>Snapshot {index + 1}<select value={id} onChange={event => changeSnapshot(index, event.target.value)}><option value="">Select committed version</option>{data.versions.filter(version => {
      const position = data.versions.findIndex(item => item.id === version.id);
      const before = selected.slice(0, index).filter(Boolean).every(value => position > data.versions.findIndex(item => item.id === value));
      const after = selected.slice(index + 1).filter(Boolean).every(value => position < data.versions.findIndex(item => item.id === value));
      return before && after && (!selected.some((other, otherIndex) => otherIndex !== index && other === version.id));
    }).map(version => <option key={version.id} value={version.id}>{version.label}</option>)}</select></label>)}
  </div></header>{error && <div role="alert" className="inline-error">{error}</div>}
    {data.comparison && <div className="dashboard-recon-metrics">{[['New', data.comparison.newFindings], ['Carried', data.comparison.carriedFindings], ['Resolved (approved)', data.comparison.resolvedFindings], ['Awaiting review', data.comparison.pendingReview], ['Returned', data.comparison.returnedFindings], ['Reopened', data.comparison.reopenedFindings]].map(([label, value]) => <div key={String(label)}><span>{label}</span><strong>{value === null ? '—' : Number(value).toLocaleString()}</strong></div>)}</div>}
    {data.trend.length > 0 ? <><h4>Accepted report rows by snapshot</h4><ReactECharts option={option} style={{ height: 270 }} notMerge /></> : <p className="muted">No committed report versions are available.</p>}
    {data.comparison?.resolvedFindings === null && <p className="muted">A partial fourth snapshot cannot resolve findings.</p>}
    {data.comparison && <div className="comparison-table-wrap"><table className="history-table"><thead><tr><th>{data.comparison.identityField}</th><th>Presence</th><th>Changed fields</th></tr></thead><tbody>{data.entries.map(entry => <tr key={entry.identity}><td>{entry.identity}</td><td>{entry.present.map((exists, index) => `W${index + 1}: ${exists ? 'present' : 'absent'}`).join(' · ')}</td><td>{entry.changedFields.length ? entry.changedFields.map(field => <details key={field}><summary>{field}</summary><ol>{entry.fieldHistory[field]?.map((value, index) => <li key={index}>Snapshot {index + 1}: {value || '—'}</li>)}</ol></details>) : 'No field changes'}</td></tr>)}</tbody></table>
      <div className="dashboard-version-selectors"><button disabled={page <= 0} onClick={() => { const next = page - 1; setPage(next); void load(selected, next); }}>Previous</button><span>Page {page + 1} of {Math.max(1, data.totalPages)} · {data.totalIdentities} identities</span><button disabled={page + 1 >= data.totalPages} onClick={() => { const next = page + 1; setPage(next); void load(selected, next); }}>Next</button></div></div>}
  </article>;
}

export const ReportDashboard: React.FC<{ section: ReportSection }> = ({ section }) => {
  const [summary, setSummary] = useState<DashboardSummary | null>(null); const [error, setError] = useState('');
  const [filters, setFilters] = useState<Filters>(EMPTY_FILTERS);
  const load = useCallback(async (next: Filters) => {
    try {
      const params = new URLSearchParams();
      if (next.risk) params.set('riskRating', next.risk);
      if (next.environment) params.set('environment', next.environment);
      if (next.asset) params.set('asset', next.asset);
      if (next.publicFacing) params.set('publicFacing', next.publicFacing);
      if (next.application) params.set('application', next.application);
      const response = await request<ApiResponse<DashboardSummary>>(`/api/reports/sections/${section.id}/dashboard?${params}`);
      setSummary(response.data || null); setError('');
    } catch { setError('Dashboard data could not be loaded.'); }
  }, [section.id]);
  useEffect(() => { void load(filters); }, [load, filters]);
  const update = (key: keyof Filters, value: string) => setFilters(current => ({ ...current, [key]: value }));
  const appSec = section.id === 'APPSEC_FINDINGS_PT'; const internal = section.id === 'INTERNAL_VA_BRINQA';
  return <div className="report-dashboard">{error && <div role="alert" className="inline-error">{error}</div>}
    {summary && <div className="metric-grid"><div><span>Open findings</span><strong>{summary.openFindings.toLocaleString()}</strong></div><div><span>Closed findings</span><strong>{summary.closedFindings.toLocaleString()}</strong></div><div><span>Snapshot as of (UTC)</span><strong>{new Date(summary.asOf).toLocaleString()}</strong></div></div>}
    <Reconciliation sectionId={section.id} />
    {appSec ? <Donut title="Severity" values={summary?.severities || {}} /> : <>
      <Donut title="Compliance status" values={summary?.complianceStatus || {}} />
      <CountsBar title="Risk Rating" values={summary?.riskRating || {}} filter={filters.risk} filterLabel="risk rating" onFilter={value => update('risk', value)} />
      <CountsBar title="System Environment" values={summary?.environments || {}} filter={filters.environment} filterLabel="environment" onFilter={value => update('environment', value)} />
      <CountsBar title="Application" values={summary?.applications || {}} filter={filters.application} filterLabel="application" onFilter={value => update('application', value)} />
      <CountsBar title="Findings by Application Tag" values={summary?.appTags || {}} />
      {internal && <CountsBar title="Asset Type" values={summary?.assets || {}} filter={filters.asset} filterLabel="asset" onFilter={value => update('asset', value)} />}
      <CountsBar title="Public Facing" values={summary?.publicFacingApplications || {}} filter={filters.publicFacing} filterLabel="public facing" onFilter={value => update('publicFacing', value)} />
      <CountsBar title="Remediation" values={summary?.remediation || {}} />
    </>}
  </div>;
};
