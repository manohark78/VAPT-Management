import { useEffect, useState } from 'react';
import { ApiResponse, request } from '../../api/httpClient';
import { reportApiPath } from './reportApi';

interface Coverage {
  email: string | null;
  owner: string;
  application: string;
  applicable: number;
  pending: number;
  overdue: number;
  pendingApproval: number;
  critical: number;
  high: number;
  medium: number;
  low: number;
  open: number;
  stale: number;
  outstandingRca: number;
  lastResponse: string | null;
}

interface Finding {
  identityKey: string;
  risk: string;
  promised: string | null;
  responded: string | null;
  tasks: number;
}

const labels = {
  pending: 'Missing date',
  stale: 'No update in 7 days',
  overdue: 'Missed date',
  pendingApproval: 'Awaiting false-positive review',
  outstandingRca: 'Outstanding RCA',
  open: 'Open findings',
};
type Metric = keyof typeof labels;
const metrics = Object.keys(labels) as Metric[];
const stamp = new Intl.DateTimeFormat('en-IN', {dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Kolkata'});
const displayTime = (value: string | null) => value ? stamp.format(new Date(value)) + ' IST' : 'None';
const total = (rows: Coverage[], key: Metric | 'applicable') => rows.reduce((sum, row) => sum + row[key], 0);

function FindingList({ section, query, row, metric }: {section: string; query: string; row: Coverage; metric: Metric}) {
  const [page, setPage] = useState(0);
  const [findings, setFindings] = useState<Finding[]>();
  const [error, setError] = useState(false);
  useEffect(() => {
    const params = new URLSearchParams(query);
    if (row.email) params.set('email',row.email);
    params.set('app',row.application);
    params.set('owner',row.owner);
    params.set('metric',metric);
    params.set('page',String(page));
    const controller = new AbortController();
    setFindings(undefined);
    setError(false);
    request<ApiResponse<Finding[]>>(reportApiPath(section, 'dashboard/date-coverage/findings') + '?' + params,
      {signal: controller.signal}).then(res => {
        if (!controller.signal.aborted) setFindings(res.data ?? []);
      }).catch(() => { if (!controller.signal.aborted) setError(true); });
    return () => controller.abort();
  }, [section, query, page, row, metric]);
  if (error) return <p role="alert">Finding details are unavailable.</p>;
  if (!findings) return <p role="status">Loading findings…</p>;
  return <section>
    <h4>{row.application} · {labels[metric]}</h4>
    <div className="history-table-wrap"><table className="history-table">
      <thead><tr><th>{section === 'appsec-findings-pt' ? 'Record ID' : 'UID'}</th><th>Risk</th><th>Promised date</th><th>Last response</th><th>Outstanding RCA</th></tr></thead>
      <tbody>{findings.slice(0,25).map(f => <tr key={f.identityKey}>
        <td>{f.identityKey}</td><td>{f.risk || '—'}</td><td>{f.promised || '—'}</td><td>{displayTime(f.responded)}</td><td>{f.tasks}</td>
      </tr>)}</tbody>
    </table></div>
    {findings.length === 0 && <p>No current matches. The report may have changed.</p>}
    {(page > 0 || findings.length > 25) && <div className="report-actions">
      <button type="button" disabled={!page} onClick={() => setPage(page - 1)}>Previous</button>
      <span>Page {page + 1}</span>
      <button type="button" disabled={findings.length <= 25} onClick={() => setPage(page + 1)}>Next</button>
    </div>}
  </section>;
}

export function DateCoverage({ section, query, canDrill = false }: { section: string; query: string; canDrill?: boolean }) {
  const [metric, setMetric] = useState<Metric>('pending');
  const [selected, setSelected] = useState<Coverage>();
  const [rows, setRows] = useState<Coverage[]>([]);
  const [status, setStatus] = useState('Loading remediation dates…');
  const [search, setSearch] = useState('');
  useEffect(() => {
    const controller = new AbortController();
    request<ApiResponse<Coverage[]>>(reportApiPath(section, 'dashboard/date-coverage') + '?' + query,
      { signal: controller.signal }).then(result => {
        if (!result.data) throw new Error();
        if (!controller.signal.aborted) {
          setRows(result.data);
          setStatus('');
        }
      }).catch(() => {
        if (!controller.signal.aborted) setStatus('Remediation dates are unavailable.');
      });
    return () => controller.abort();
  }, [section, query]);

  const pending = total(rows, 'pending');
  const applicable = total(rows, 'applicable');
  const missingOwner = total(rows.filter(row => !row.email), 'pending');
  const groups = new Map<string, Coverage[]>();
  const term = search.trim().toLowerCase();
  for (const row of rows) {
    if (!row[metric] || ![row.email, row.owner, row.application].some(v => v?.toLowerCase().includes(term))) continue;
    const key = row.email || 'owner:' + row.owner;
    if (!groups.has(key)) groups.set(key, []);
    groups.get(key)!.push(row);
  }
  const owners = [...groups.values()].sort((a, b) => total(b, metric) - total(a, metric));
  return <article className="report-card dashboard-card-full date-coverage">
    <h3>Weekly remediation accountability</h3>
    {status ? <p role="status">{status}</p> : <>
      <div className="coverage-stats">
        <span><strong>{pending.toLocaleString()}</strong> pending dates out of {applicable.toLocaleString()} eligible
          {applicable > 0 && ' (' + (pending < applicable && pending / applicable >= 0.9995 ? '>99.9' : pending > 0 && pending / applicable < 0.0005 ? '<0.1' : (100 * pending / applicable).toFixed(1)) + '%)'}</span>
        <span>{missingOwner.toLocaleString()} pending without a SPOC email</span>
        <span>{total(rows, 'stale').toLocaleString()} without an update in 7 days</span>
        <span>{total(rows, 'overdue').toLocaleString()} past their date</span>
        <span>{total(rows, 'pendingApproval').toLocaleString()} awaiting false-positive review</span>
        <span>{total(rows, 'outstandingRca').toLocaleString()} outstanding RCA tasks</span>
      </div>
      <p className="muted">A response means a date, validation request or false-positive request since the latest reopening. Weekly gaps include open findings with no response yet. Missed dates use IST. Counts can overlap. Each unapproved reopening counts once, including closed findings.</p>
      <details>
        <summary>View by SPOC and application</summary>
        <div className="report-actions">
          <label>Measure <select value={metric} onChange={e => {setMetric(e.target.value as Metric); setSelected(undefined);}}>
            {metrics.map(m => <option key={m} value={m}>{labels[m]} ({total(rows,m).toLocaleString()})</option>)}
          </select></label>
          <input type="search" aria-label="Filter by SPOC or application" placeholder="Search name, email or application" value={search} onChange={e => setSearch(e.target.value)} />
        </div>
        {owners.length === 0 && <p>No matching owners or applications.</p>}
        {owners.map(apps => <details key={apps[0].email || 'owner:' + apps[0].owner} className="coverage-owner" open={term ? true : undefined}>
          <summary>{apps[0].owner} {apps[0].email && apps[0].owner !== apps[0].email && '(' + apps[0].email + ')'} · {labels[metric]} · {total(apps, metric).toLocaleString()} across {apps.length} {apps.length === 1 ? 'application' : 'applications'}</summary>
          <div className="history-table-wrap"><table className="history-table">
            <thead><tr><th>Application</th><th>{labels[metric]}</th><th>Open</th><th>Latest response</th>
              {metric === 'pending' && <><th>Eligible</th><th>Critical</th><th>High</th><th>Medium</th><th>Low</th><th>Other</th></>}
            </tr></thead>
            <tbody>{apps.map(a => <tr key={a.application}><td>{a.application}</td>
              <td>{canDrill ? <button className="text-button" aria-expanded={selected === a} onClick={() => setSelected(selected === a ? undefined : a)}>{a[metric]} · {selected === a ? 'Hide' : 'View'}</button> : a[metric]}</td>
              <td>{a.open}</td><td>{displayTime(a.lastResponse)}</td>
              {metric === 'pending' && <><td>{a.applicable}</td><td>{a.critical}</td><td>{a.high}</td><td>{a.medium}</td><td>{a.low}</td><td>{a.pending - a.critical - a.high - a.medium - a.low}</td></>}
            </tr>)}</tbody>
          </table></div>
          {canDrill && selected && apps.includes(selected) && <FindingList key={selected.application} section={section} query={query} row={selected} metric={metric}/>}
        </details>)}
      </details>
    </>}
  </article>;
}
