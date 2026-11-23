import React, { DragEvent, useCallback, useEffect, useRef, useState } from 'react';
import { ApiResponse, request, upload } from '../../api/httpClient';
import { ReportDashboard } from './ReportDashboard';

export interface ReportSection { id: string; name: string; }
interface Page<T> { content: T[]; pageNumber: number; totalPages: number; totalElements: number; last: boolean; }
interface ImportBatch { id: string; originalFilename: string; status: string; active: boolean; totalRows: number; acceptedRows: number; rejectedRows: number; errorMessage: string | null; createdAt: string; completeSnapshot?: boolean; }
interface Finding { findingId: string | null; sourceUid: string | null; classification: string; lifecycleState: string; observedAt: string; type: string; port: string; riskScore: string; riskRating: string; complianceStatus: string; severity: string; results: string; targets: string; displayName: string; appTag: string; ipAddress: string; applicationName: string; environment: string; ownedBy: string; applicationId: string; headcountEmail: string; cm4: string; cm5: string; cm6: string; planApplicationOwner1: string; planApplicationOwner2: string; asset: string; publicFacingApplication: string; remediationAction: string | null; remediationDate: string | null; sourceValues: Record<string, string>; }
interface Group { ipAddress: string; applicationName: string; appTag: string; critical: number; high: number; medium: number; low: number; findingCount: number; }
interface Comment { id: string; text: string; actorUserId: string; createdAt: string; }
interface HistoryItem { kind: string; action: string; actorUserId: string | null; detail: string | null; referenceId: string | null; at: string; status: string | null; }
interface Props { section: ReportSection; role: string; email?: string; }
type Tab = 'Dashboard' | 'Comments' | 'Data';

function message(error: unknown): string {
  if (typeof error === 'object' && error !== null && 'error' in error) return (error as { error?: { message?: string } }).error?.message || 'Request failed.';
  return error instanceof Error ? error.message : 'The request failed. Try again or contact an administrator.';
}
const qs = (values: Record<string, string | number | undefined>) => new URLSearchParams(Object.entries(values).filter(([, v]) => v !== undefined && v !== '').map(([k, v]) => [k, String(v)])).toString();
const INTERNAL_COLUMNS = ['Display name','Type','Risk Score','Risk Rating','Compliance Status','Date Created (UTC)','Targets','IP Address','Results','UID','Asset','Environment','Tu_AppName','AppTags/Findings','OwnedBy','Email','CM4','CM5','CM6','First found (UTC)','Last found (UTC)','Reintroduced date','Public Facing Application','Application ID','Plan Application Owner 1','Plan Application Owner 2'];
const GENERAL_COLUMNS = ['Display name','Type','Risk Score','Risk Rating','Compliance Status','Date Created (UTC)','Targets','IP Address','Results','UID','Environment','Tu_AppName','AppTags','OwnedBy','Email','CM4','CM5','CM6','First found (UTC)','Last found (UTC)','Reintroduced date','Public Facing Application','Application ID','Plan Application Owner 1','Plan Application Owner 2'];
const APPSEC_COLUMNS = ['Finding ID','Record Id','Primary Owner','Email','Title','Severity','Detailed Finding Description','CM4','CM5','CM6'];
const SORTABLE_FIELDS: Record<string, string> = { 'Risk Rating':'riskRating', Severity:'severity', AppTags:'appTag', 'AppTags/Findings':'appTag', 'IP Address':'ipAddress', Environment:'environment', Tu_AppName:'applicationName' };
function outputColumns(sectionId: string): string[] { return sectionId === 'APPSEC_FINDINGS_PT' ? APPSEC_COLUMNS : sectionId === 'INTERNAL_VA_BRINQA' ? INTERNAL_COLUMNS : GENERAL_COLUMNS; }
function outputValue(finding: Finding, column: string): string {
  const source = finding.sourceValues || {};
  const values: Record<string, string | null> = {
    'Display name': finding.displayName, Type: finding.type, 'Risk Score': finding.riskScore, 'Risk Rating': finding.riskRating,
    'Compliance Status': finding.complianceStatus, Targets: finding.targets, 'IP Address': finding.ipAddress, Results: finding.results,
    UID: source.UID || finding.sourceUid, Asset: finding.asset, Environment: finding.environment, Tu_AppName: finding.applicationName,
    AppTags: finding.appTag, 'AppTags/Findings': finding.appTag, OwnedBy: finding.ownedBy, Email: finding.headcountEmail,
    CM4: finding.cm4, CM5: finding.cm5, CM6: finding.cm6, 'Public Facing Application': finding.publicFacingApplication,
    'Application ID': finding.applicationId, 'Plan Application Owner 1': finding.planApplicationOwner1,
    'Plan Application Owner 2': finding.planApplicationOwner2, 'Finding ID': source['Finding ID'] || finding.sourceUid,
    'Record Id': source['Record Id'], 'Primary Owner': source['Primary Owner'] || finding.ownedBy,
    Title: source.Title || finding.displayName, Severity: source.Severity || finding.severity,
    'Detailed Finding Description': source['Detailed Finding Description'],
    'Date Created (UTC)': source['Date Created (UTC)'], 'First found (UTC)': source['First found (UTC)'],
    'Last found (UTC)': source['Last found (UTC)'], 'Reintroduced date': source['Reintroduced date'],
  };
  const value = values[column];
  return value == null ? '' : value;
}

export const ReportSectionPage: React.FC<Props> = ({ section, role }) => {
  const initialParams = new URLSearchParams(window.location.search);
  const [tab, setTab] = useState<Tab>(initialParams.get('section') === section.id && initialParams.get('tab') === 'Data' ? 'Data' : initialParams.get('section') === section.id && initialParams.get('tab') === 'Comments' && section.id !== 'APPSEC_FINDINGS_PT' ? 'Comments' : 'Dashboard');
  const routeMatchesSection = initialParams.get('section') === section.id;
  const [rows, setRows] = useState<Page<Finding> | null>(null);
  const [groups, setGroups] = useState<Page<Group> | null>(null);
  const [page, setPage] = useState(0);
  const [sorting, setSorting] = useState({ sort: routeMatchesSection ? initialParams.get('sort') || 'observedAt' : 'observedAt', direction: routeMatchesSection ? initialParams.get('direction') || 'desc' : 'desc' });
  const [filters, setFilters] = useState({ ip: routeMatchesSection ? initialParams.get('ip') || '' : '', application: routeMatchesSection ? initialParams.get('application') || '' : '', appTag: routeMatchesSection ? initialParams.get('appTag') || '' : '', riskRating: routeMatchesSection ? initialParams.get('riskRating') || '' : '', severity: routeMatchesSection ? initialParams.get('severity') || '' : '', compliance: routeMatchesSection ? initialParams.get('compliance') || '' : '', environment: routeMatchesSection ? initialParams.get('environment') || '' : '', query: routeMatchesSection ? initialParams.get('query') || '' : '' });
  const [history, setHistory] = useState<Page<ImportBatch> | null>(null);
  const [active, setActive] = useState<ImportBatch | null>(null);
  const [modal, setModal] = useState<'upload' | 'history' | null>(null);
  const [selectedGroup, setSelectedGroup] = useState<Group | null>(null);
  const [comments, setComments] = useState<Page<Comment> | null>(null);
  const [commentText, setCommentText] = useState('');
  const [selectedFinding, setSelectedFinding] = useState<Finding | null>(null);
  const [findingHistory, setFindingHistory] = useState<HistoryItem[]>([]);
  const [rca, setRca] = useState('');
  const [completeSnapshot, setCompleteSnapshot] = useState(false);
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [uploading, setUploading] = useState(false);
  const [progress, setProgress] = useState(0);
  const [dragging, setDragging] = useState(false);
  const fileInput = useRef<HTMLInputElement>(null);
  const admin = role === 'ADMIN';
  const supportsComments = section.id !== 'APPSEC_FINDINGS_PT';
  const supportsData = true;
  const appSec = section.id === 'APPSEC_FINDINGS_PT';
  const writeUrl = (nextTab: Tab, nextFilters = filters, mode: 'push' | 'replace' = 'replace') => {
    const params = new URLSearchParams({ section: section.id, tab: nextTab });
    Object.entries(nextFilters).forEach(([key, value]) => { if (value) params.set(key, value); });
    params.set('sort', sorting.sort); params.set('direction', sorting.direction);
    const url = `${window.location.pathname}?${params.toString()}`;
    window.history[mode === 'push' ? 'pushState' : 'replaceState']({ section: section.id, tab: nextTab }, '', url);
  };
  const applyFilters = (next: typeof filters, mode: 'push' | 'replace' = 'replace') => { setFilters(next); setPage(0); writeUrl(tab, next, mode); };

  const loadRows = useCallback(async () => {
    if (!supportsData) return;
    const response = await request<ApiResponse<Page<Finding>>>(`/api/reports/sections/${section.id}/data?${qs({ ...filters, page, size: 25, ...sorting })}`);
    setRows(response.data || null);
  }, [filters, page, section.id, sorting, supportsData]);
  const loadGroups = useCallback(async () => {
    if (!supportsComments) return;
    const response = await request<ApiResponse<Page<Group>>>(`/api/reports/sections/${section.id}/comments/groups?${qs({ ...filters, page, size: 25 })}`);
    setGroups(response.data || null);
  }, [filters, page, section.id, supportsComments]);
  const loadImports = useCallback(async () => {
    if (!admin) return;
    const [h, a] = await Promise.all([
      request<ApiResponse<Page<ImportBatch>>>(`/api/reports/sections/${section.id}/imports?page=${page}&size=10`),
      request<ApiResponse<ImportBatch | null>>(`/api/reports/sections/${section.id}/imports/active`),
    ]);
    setHistory(h.data || null); setActive(a.data || null);
  }, [admin, page, section.id]);

  useEffect(() => {
    setLoading(true); setError(null);
    const work = tab === 'Dashboard' ? Promise.resolve() : tab === 'Data' ? loadRows() : loadGroups();
    void work.catch((e: unknown) => setError(message(e))).finally(() => setLoading(false));
  }, [tab, loadRows, loadGroups]);
  useEffect(() => {
    const onPopState = () => {
      const params = new URLSearchParams(window.location.search);
      if (params.get('section') !== section.id) return;
      setTab(params.get('tab') === 'Data' ? 'Data' : params.get('tab') === 'Comments' && supportsComments ? 'Comments' : 'Dashboard');
      setFilters({ ip: params.get('ip') || '', application: params.get('application') || '', appTag: params.get('appTag') || '', riskRating: params.get('riskRating') || '', severity: params.get('severity') || '', compliance: params.get('compliance') || '', environment: params.get('environment') || '', query: params.get('query') || '' });
      setSorting({ sort: params.get('sort') || 'observedAt', direction: params.get('direction') || 'desc' });
      setPage(0);
    };
    window.addEventListener('popstate', onPopState);
    return () => window.removeEventListener('popstate', onPopState);
  }, [section.id, supportsComments]);
  useEffect(() => { if (modal === 'history') void loadImports().catch((e: unknown) => setError(message(e))); }, [modal, loadImports]);

  const submitFile = async (file?: File) => {
    if (!file) return;
    setError(null); setNotice(null);
    const extension = file.name.toLowerCase().split('.').pop();
    if (!['csv', 'xls', 'xlsx'].includes(extension || '')) { setError('Choose a CSV, XLS, or XLSX file.'); return; }
    setUploading(true); setProgress(0);
    try {
      const response = await upload<ApiResponse<ImportBatch>>(`/api/reports/sections/${section.id}/imports`, file,
        setProgress, { completeSnapshot: String(completeSnapshot) });
      const batch = response.data;
      if (batch?.status === 'FAILED') setError(batch.errorMessage || 'The import failed.');
      else setNotice(`${batch?.acceptedRows?.toLocaleString() ?? 0} records imported. ${batch?.completeSnapshot ? 'Declared complete snapshot.' : 'Not declared complete.'}`);
      setPage(0); await loadImports();
    } catch (e: unknown) {
      const failure = typeof e === 'object' && e !== null && 'data' in e
        ? (e as { data?: ImportBatch; error?: { correlationId?: string } })
        : null;
      if (failure?.data?.status === 'FAILED') {
        const correlationId = failure.error?.correlationId;
        setError(`Import batch ${failure.data.id} failed: ${failure.data.errorMessage || 'Processing did not complete.'}${correlationId ? ` Correlation ID: ${correlationId}.` : ''}`);
        await loadImports().catch(() => undefined);
      } else {
        setError(message(e));
      }
    }
    finally { setUploading(false); setModal(null); }
  };
  const dropFile = (event: DragEvent<HTMLDivElement>) => { event.preventDefault(); setDragging(false); void submitFile(event.dataTransfer.files[0]); };
  const openComments = async (group: Group) => {
    setSelectedGroup(group); setError(null);
    try { const response = await request<ApiResponse<Page<Comment>>>(`/api/reports/sections/${section.id}/comments?${qs({ ip: group.ipAddress, application: group.applicationName, appTag: group.appTag, page: 0, size: 50 })}`); setComments(response.data || null); }
    catch (e: unknown) { setError(message(e)); }
  };
  const postComment = async () => {
    if (!selectedGroup || !commentText.trim()) return;
    try { await request(`/api/reports/sections/${section.id}/comments`, { method: 'POST', body: JSON.stringify({ ipAddress: selectedGroup.ipAddress, applicationName: selectedGroup.applicationName, appTag: selectedGroup.appTag, text: commentText }) }); setCommentText(''); await openComments(selectedGroup); }
    catch (e: unknown) { setError(message(e)); }
  };
  const chooseAction = async (finding: Finding, action: string, chosenDate?: string) => {
    if (!finding.findingId) return;
    try {
      if (action === 'REMEDIATION_DATE' && !chosenDate) return;
      await request(`/api/findings/${finding.findingId}/remediation`, { method: 'POST', body: JSON.stringify({ action, ...(chosenDate ? { selectedDate: chosenDate } : {}) }) });
      setNotice('Remediation action recorded.'); await loadRows();
    } catch (e: unknown) { setError(message(e)); }
  };
  const showFindingHistory = async (finding: Finding) => {
    if (!finding.findingId) return;
    setSelectedFinding(finding); setRca('');
    try { const result = await request<ApiResponse<HistoryItem[]>>(`/api/findings/${finding.findingId}/history`); setFindingHistory(result.data || []); }
    catch (e: unknown) { setError(message(e)); }
  };
  const reviewRca = async (rcaId: string, approve: boolean) => {
    if (!admin || !selectedFinding?.findingId) return;
    try {
      await request(`/api/admin/findings/${selectedFinding.findingId}/rca/${rcaId}/review`, {
        method: 'POST', body: JSON.stringify({ approve, note: null }),
      });
      setNotice(`RCA ${approve ? 'approved' : 'rejected'}.`);
      const result = await request<ApiResponse<HistoryItem[]>>(`/api/findings/${selectedFinding.findingId}/history`);
      setFindingHistory(result.data || []);
    } catch (e: unknown) { setError(message(e)); }
  };
  const exportFile = (kind: 'xlsx' | 'pptx') => {
    const params = qs({ application: filters.application, appTag: filters.appTag, riskRating: filters.riskRating, severity: filters.severity, compliance: filters.compliance, environment: filters.environment, ipAddress: filters.ip, query: filters.query });
    window.location.assign(`/api/reports/sections/${section.id}/exports/${kind}?${params}`);
  };
  const drillDown = (group: Group, severity: string) => {
    if (!group.findingCount) return;
    const next = { ...filters, ip: group.ipAddress, application: group.applicationName, appTag: group.appTag,
      riskRating: appSec ? '' : severity, severity: appSec ? severity : '' };
    setFilters(next); setPage(0); setTab('Data'); writeUrl('Data', next, 'push');
  };

  return <section className="report-page">
    <div className="report-page-heading"><div><div className="eyebrow">REPORT SECTION</div><h2>{section.name}</h2><p>Scoped findings, lifecycle, remediation and reporting for this independent source.</p></div>
      <div className="report-actions">{supportsData && <><button className="secondary-button" onClick={() => exportFile('xlsx')}>Export Excel</button><button className="secondary-button" onClick={() => exportFile('pptx')}>Export PowerPoint</button></>}{admin && <><button className="secondary-button" onClick={() => setModal('history')}>History</button><button className="primary-button" onClick={() => setModal('upload')}>Upload</button></>}</div>
    </div>
    <nav className="report-tabs" aria-label="Report views">{(supportsComments ? ['Dashboard','Comments','Data'] as Tab[] : ['Dashboard','Data'] as Tab[]).map(name=><button key={name} className={tab===name?'active':''} onClick={()=>{setTab(name);setPage(0);writeUrl(name);}}>{name}</button>)}</nav>
    {notice && <div className="inline-success" role="status">{notice}</div>}{error && <div className="inline-error" role="alert">{error}</div>}
    {tab !== 'Dashboard' && <div className="report-filters"><label>IP Address<input value={filters.ip} onChange={e=>applyFilters({...filters,ip:e.target.value})} placeholder="All IP addresses" /></label><label>Application<input value={filters.application} onChange={e => applyFilters({ ...filters, application: e.target.value })} placeholder="All applications" /></label><label>{appSec?'Finding ID':'AppTag'}<input value={filters.appTag} onChange={e => applyFilters({ ...filters, appTag: e.target.value })} placeholder={appSec?'All Finding IDs':'All AppTags'} /></label>{appSec ? <label>Severity<select value={filters.severity} onChange={e=>applyFilters({...filters,severity:e.target.value})}><option value="">All severities</option>{['Critical','High','Medium','Low'].map(x=><option key={x}>{x}</option>)}</select></label> : <label>Risk rating<select value={filters.riskRating} onChange={e=>applyFilters({...filters,riskRating:e.target.value})}><option value="">All ratings</option>{['Breach Potential','Emerging Threat','Critical','High','Medium','Low'].map(x=><option key={x}>{x}</option>)}</select></label>}<label>Compliance<input value={filters.compliance} onChange={e=>applyFilters({...filters,compliance:e.target.value})} placeholder="All statuses" /></label><label>Environment<input value={filters.environment} onChange={e=>applyFilters({...filters,environment:e.target.value})} placeholder="All environments" /></label><label className="filter-wide">Search<input value={filters.query} onChange={e=>applyFilters({...filters,query:e.target.value})} placeholder="Finding text or UID" /></label><button className="text-button" onClick={()=>applyFilters({ip:'',application:'',appTag:'',riskRating:'',severity:'',compliance:'',environment:'',query:''})}>Clear</button></div>}
    {loading && <p className="muted">Loading {tab.toLowerCase()}…</p>}
    {tab === 'Dashboard' && <ReportDashboard section={section}/> }
    {tab === 'Comments' && supportsComments && <div className="report-card"><h3>IP → Application → AppTag</h3><p>Counts use the active persisted import and distinct finding identities. Select a nonzero severity count to inspect its matching findings.</p><div className="history-table-wrap"><table className="history-table pivot-table"><thead><tr><th>IP Address</th><th>Application</th><th>AppTag / Finding</th><th>Critical</th><th>High</th><th>Medium</th><th>Low</th><th>Comments</th><th>Remediation</th></tr></thead><tbody>{groups?.content.map(g=><tr key={`${g.ipAddress}|${g.applicationName}|${g.appTag}`}><td>{g.ipAddress||'—'}</td><td>{g.applicationName||'—'}</td><td>{g.appTag||'—'}</td>{(['Critical','High','Medium','Low'] as const).map(level=>{const count=({Critical:g.critical,High:g.high,Medium:g.medium,Low:g.low})[level];return <td key={level}><button className="pivot-count" disabled={count===0} aria-label={`Show ${count} ${level} findings for ${g.appTag}`} onClick={()=>drillDown(g,level)}>{count}</button></td>;})}<td><button className="text-button" onClick={() => void openComments(g)}>View / Add</button></td><td><button className="text-button" onClick={() => drillDown(g,'')}>Review findings</button></td></tr>)}</tbody></table>{(!groups||groups.content.length===0)&&!loading&&<p className="empty-state muted">No findings match the selected filters.</p>}</div><Pager page={groups} current={page} setPage={setPage}/></div>}
    {tab === 'Data' && supportsData && <div className="report-card"><h3>Final mapped finding data</h3><p>{rows?.totalElements.toLocaleString() ?? 0} matching findings · displaying one server-paginated page at a time.</p><div className="history-table-wrap mapped-table-wrap"><table className="history-table mapped-findings-table"><thead><tr>{outputColumns(section.id).map(column=>{const field=SORTABLE_FIELDS[column];return <th key={column}>{field?<button className="table-sort-button" onClick={()=>{const direction=sorting.sort===field&&sorting.direction==='asc'?'desc':'asc';const next={sort:field,direction};setSorting(next);setPage(0);const params=new URLSearchParams(window.location.search);params.set('sort',next.sort);params.set('direction',next.direction);window.history.replaceState({section:section.id,tab},'',`${window.location.pathname}?${params}`);}}>{column}{sorting.sort===field?(sorting.direction==='asc'?' ▲':' ▼'):''}</button>:column}</th>;})}<th>Remediation Status</th><th>Remediation Date</th><th>Actions</th></tr></thead><tbody>{rows?.content.map((f,i)=><tr key={`${f.findingId||f.sourceUid}-${i}`}>{outputColumns(section.id).map(column=><td key={column}>{outputValue(f,column)}</td>)}<td>{f.remediationAction ? f.remediationAction.replace(/_/g,' ') : 'Not started'}</td><td><input className="remediation-date-input" type="date" aria-label={`Remediation date for ${f.sourceUid||f.displayName}`} value={f.remediationDate||''} disabled={!f.findingId} onChange={e=>void chooseAction(f,'REMEDIATION_DATE',e.target.value)} /></td><td><div className="row-actions"><select aria-label="Remediation status" value="" disabled={!f.findingId} onChange={e=>{if(e.target.value)void chooseAction(f,e.target.value);}}><option value="">Set status…</option><option value="FALSE_POSITIVE_RAISED">False Positive Raised</option>{admin&&<option value="FALSE_POSITIVE_APPROVED">False Positive Approved</option>}<option value="REMEDIATED">Remediated</option></select><button onClick={()=>void showFindingHistory(f)}>History</button>{admin&&f.classification==='MISSING_FROM_COMPLETE_SNAPSHOT'&&<button onClick={()=>{const reason=window.prompt('Reason for confirming closure?');if(reason&&f.findingId)void request(`/api/admin/findings/${f.findingId}/close`,{method:'POST',body:JSON.stringify({reason})}).then(()=>loadRows()).catch(e=>setError(message(e)));}}>Review close</button>}</div></td></tr>)}</tbody></table>{rows?.content.length===0&&!loading&&<p className="empty-state muted">No findings match the selected filters.</p>}</div><Pager page={rows} current={page} setPage={setPage}/></div>}

    {modal === 'upload' && admin && <div className="modal-backdrop" role="presentation" onMouseDown={e=>{if(e.target===e.currentTarget)setModal(null);}}><div className="modal-card" role="dialog" aria-modal="true" aria-labelledby="upload-title"><div className="modal-heading"><h3 id="upload-title">Upload {section.name}</h3><button onClick={()=>setModal(null)} aria-label="Close">×</button></div><p>Files are validated before activation. Maximum size: 50 MB.</p><label className="snapshot-option"><input type="checkbox" checked={completeSnapshot} onChange={e=>setCompleteSnapshot(e.target.checked)}/> This file is a complete snapshot for this section <small>Missing findings are marked for manual admin review; they are never closed automatically.</small></label><div className={`drop-zone${dragging?' is-dragging':''}`} onDragEnter={e=>{e.preventDefault();setDragging(true);}} onDragOver={e=>e.preventDefault()} onDragLeave={e=>{if(!e.currentTarget.contains(e.relatedTarget as Node))setDragging(false);}} onDrop={dropFile}><input ref={fileInput} type="file" accept=".csv,.xls,.xlsx" hidden onChange={e=>{void submitFile(e.target.files?.[0]);e.target.value='';}}/><strong>Drop a file here</strong><span>or</span><button className="primary-button" disabled={uploading} onClick={()=>fileInput.current?.click()}>{uploading?'Uploading…':'Choose file'}</button>{uploading&&<><progress max="100" value={progress}/><span>{progress}%</span></>}</div></div></div>}
    {modal === 'history' && admin && <div className="modal-backdrop" role="presentation" onMouseDown={e=>{if(e.target===e.currentTarget)setModal(null);}}><div className="modal-card modal-wide" role="dialog" aria-modal="true"><div className="modal-heading"><h3>Import history · {section.name}</h3><button onClick={()=>setModal(null)} aria-label="Close">×</button></div>{active&&<p className="active-import-summary"><b>Active:</b> {active.originalFilename} · {active.acceptedRows.toLocaleString()} records</p>}<div className="history-table-wrap"><table className="history-table"><thead><tr><th>File</th><th>Uploaded</th><th>Status</th><th>Rows</th><th>Accepted</th><th>Rejected</th><th>Snapshot</th></tr></thead><tbody>{history?.content.map(b=><tr key={b.id}><td>{b.originalFilename}</td><td>{new Date(b.createdAt).toLocaleString()}</td><td>{b.status}</td><td>{b.totalRows}</td><td>{b.acceptedRows}</td><td>{b.rejectedRows}</td><td>{b.completeSnapshot?'Complete':'Partial'}</td></tr>)}</tbody></table></div><Pager page={history} current={page} setPage={setPage}/></div></div>}
    {selectedGroup && <div className="modal-backdrop" role="presentation"><div className="modal-card" role="dialog" aria-modal="true"><div className="modal-heading"><h3>{selectedGroup.appTag} comments</h3><button onClick={()=>setSelectedGroup(null)} aria-label="Close">×</button></div><p>{selectedGroup.ipAddress} · {selectedGroup.applicationName}</p><div className="comment-list">{comments?.content.map(c=><article key={c.id}><p>{c.text}</p><small>{c.actorUserId} · {new Date(c.createdAt).toLocaleString()}</small></article>)}</div><textarea rows={4} value={commentText} onChange={e=>setCommentText(e.target.value)} placeholder="Add a comment for this IP, application and AppTag"/><button className="primary-button" onClick={()=>void postComment()}>Add comment</button></div></div>}
    {selectedFinding && <div className="modal-backdrop" role="presentation"><div className="modal-card modal-wide" role="dialog" aria-modal="true"><div className="modal-heading"><h3>Finding history · {selectedFinding.sourceUid || selectedFinding.displayName}</h3><button onClick={()=>setSelectedFinding(null)} aria-label="Close">×</button></div><div className="history-timeline">{findingHistory.map((h,i)=><article key={`${h.kind}-${h.at}-${i}`}><b>{h.kind}: {h.action}</b><span>{new Date(h.at).toLocaleString()} · {h.actorUserId || 'System'} {h.status ? `· ${h.status}` : ''}</span><p>{h.detail}</p>{admin && h.kind==='RCA' && h.status==='PENDING' && h.referenceId && <div className="row-actions"><button onClick={()=>void reviewRca(h.referenceId!,true)}>Approve RCA</button><button onClick={()=>void reviewRca(h.referenceId!,false)}>Reject RCA</button></div>}</article>)}</div><label>RCA for reopened finding<textarea rows={4} value={rca} onChange={e=>setRca(e.target.value)} placeholder="Describe root cause"/></label><button className="primary-button" onClick={async()=>{if(!selectedFinding.findingId||!rca.trim())return;try{await request(`/api/findings/${selectedFinding.findingId}/rca`,{method:'POST',body:JSON.stringify({narrative:rca})});setNotice('RCA submitted for administrator review.');setRca('');const result=await request<ApiResponse<HistoryItem[]>>(`/api/findings/${selectedFinding.findingId}/history`);setFindingHistory(result.data||[]);}catch(e){setError(message(e));}}}>Submit RCA</button></div></div>}
  </section>;
};

function Pager({ page, current, setPage }: { page: Page<unknown> | null; current: number; setPage: React.Dispatch<React.SetStateAction<number>> }) {
  if (!page) return null;
  return <div className="pagination-row"><span>{page.totalElements.toLocaleString()} records</span><div><button disabled={current <= 0} onClick={()=>setPage(p=>Math.max(0,p-1))}>Previous</button><span>Page {page.pageNumber+1} of {Math.max(1,page.totalPages)}</span><button disabled={page.last} onClick={()=>setPage(p=>p+1)}>Next</button></div></div>;
}
