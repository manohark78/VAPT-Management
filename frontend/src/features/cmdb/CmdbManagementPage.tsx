import {formatApplicationTimestamp} from '../../shared/formatApplicationTimestamp';
import React, {useEffect, useState} from 'react';
import {ApiResponse, request, upload} from '../../api/httpClient';
import {CMDB_DATASET_ORDER} from './cmdbDatasetOrder';

type Dataset = { id: string; name: string; fields: string[]; requiredFields: string[]; activeVersion: Version | null };
type Version = {
    id: string;
    effectiveDate: string | null;
    datasetId: string;
    fileName: string;
    status: string;
    active: boolean;
    recordCount: number;
    totalRows: number;
    rejectedRows: number;
    sheetName: string | null;
    headerRow: number | null;
    createdAt: string;
    completedAt: string | null;
    diagnostics?: string | null;
    profile?: string | null;
    mapping?: string | null
};
type Candidate = {
    sheetIndex: number;
    sheetName: string;
    headerRow: number;
    headers: string[];
    suggestedMapping: Record<string, number>;
    matchedFields: number
};
type Preview = {
    candidate: Candidate;
    worksheets: { sheetIndex: number; sheetName: string }[];
    sampleRows: Record<string, string>[];
    profile: Record<string, Record<string, number>>;
    requiredFields: string[]
};
type UploadDraft = {
    id: string;
    candidates: Candidate[];
    worksheets: { sheetIndex: number; sheetName: string }[];
    ambiguous: boolean;
    status: string;
    diagnostics?: string | null
};
type PageResponse<T> = {
    content: T[];
    pageNumber: number;
    pageSize: number;
    totalElements: number;
    totalPages: number;
    last: boolean
};

interface CmdbManagementPageProps {
    focusDatasetId?: string;
}

export const CmdbManagementPage: React.FC<CmdbManagementPageProps> = ({focusDatasetId}) => {
    const [datasets, setDatasets] = useState<Dataset[]>([]);
    const [histories, setHistories] = useState<Record<string, Version[]>>({});
    const [drafts, setDrafts] = useState<Record<string, UploadDraft>>({});
    const [previews, setPreviews] = useState<Record<string, Preview | null>>({});
    const [mappings, setMappings] = useState<Record<string, Record<string, number>>>({});
    const [selected, setSelected] = useState<Record<string, string>>({});
    const [historyMeta, setHistoryMeta] = useState<Record<string, { page: number; totalPages: number }>>({});
    const [busy, setBusy] = useState<Record<string, boolean>>({});
    const [cmdbDates, setCmdbDates] = useState<Record<string, string>>({});
    const [error, setError] = useState<string | null>(null);
    const [notice, setNotice] = useState<string | null>(null);
    const load = async () => {
        try {
            const r = await request<ApiResponse<Dataset[]>>('/api/admin/cmdb/datasets');
            const items = r.data || [];
            setDatasets(items);
            setCmdbDates(current => {
                const next = {...current};
                items.forEach(item => {
                    next[item.id] = next[item.id] || today();
                });
                return next;
            });
            const h: Record<string, Version[]> = {};
            const meta: Record<string, { page: number; totalPages: number }> = {};
            await Promise.all(items.map(async d => {
                const p = await request<ApiResponse<PageResponse<Version>>>(`/api/admin/cmdb/datasets/${d.id}/versions?page=0&size=20`);
                h[d.id] = p.data?.content || [];
                meta[d.id] = {page: 0, totalPages: p.data?.totalPages || 0};
            }));
            setHistories(h);
            setHistoryMeta(meta);
        } catch (e) {
            setError(readError(e));
        }
    };
    useEffect(() => {
        void load();
    }, []);
    useEffect(() => {
        if (!focusDatasetId || datasets.length === 0) return;
        document.getElementById(`cmdb-dataset-${focusDatasetId}`)?.scrollIntoView({behavior: 'smooth', block: 'start'});
    }, [datasets, focusDatasetId]);
    const today = () => new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 10);
    const onUpload = async (dataset: Dataset, file: File) => {
        const effectiveDate = cmdbDates[dataset.id];
        if (!effectiveDate) {
            setError('Effective date is required.');
            return;
        }
        if (effectiveDate > today()) {
            setError('Effective date cannot be in the future.');
            return;
        }
        setError(null);
        setNotice(null);
        setBusy(x => ({...x, [dataset.id]: true}));
        try {
            const response = await upload<ApiResponse<UploadDraft>>(`/api/admin/cmdb/datasets/${dataset.id}/uploads`, file, () => {
            }, {effectiveDate});
            const draft = response.data!;
            setDrafts(x => ({...x, [dataset.id]: draft}));
            const candidate = draft.candidates?.[0];
            if (candidate) {
                setSelected(x => ({...x, [dataset.id]: `${candidate.sheetIndex}:${candidate.headerRow}`}));
                setMappings(x => ({...x, [dataset.id]: candidate.suggestedMapping || {}}));
                await showPreview(dataset.id, draft.id, candidate);
            }
        } catch (e) {
            setError(readError(e));
        } finally {
            setBusy(x => ({...x, [dataset.id]: false}));
        }
    };
    const showPreview = async (datasetId: string, id: string, candidate: Candidate) => {
        try {
            const r = await request<ApiResponse<Preview>>(`/api/admin/cmdb/uploads/${id}/preview?sheetIndex=${candidate.sheetIndex}&headerRow=${candidate.headerRow}`);
            setPreviews(x => ({...x, [datasetId]: r.data || null}));
        } catch (e) {
            setError(readError(e));
        }
    };
    const refreshProfile = async (datasetId: string) => {
        const draft = drafts[datasetId];
        const [sheetIndex, headerRow] = selected[datasetId].split(':').map(Number);
        try {
            const r = await request<ApiResponse<Preview>>(`/api/admin/cmdb/uploads/${draft.id}/preview`, {
                method: 'POST',
                body: JSON.stringify({sheetIndex, headerRow, mapping: mappings[datasetId] || {}})
            });
            setPreviews(x => ({...x, [datasetId]: r.data || null}));
        } catch (e) {
            setError(readError(e));
        }
    };
    const goHistory = async (datasetId: string, page: number) => {
        try {
            const p = await request<ApiResponse<PageResponse<Version>>>(`/api/admin/cmdb/datasets/${datasetId}/versions?page=${page}&size=20`);
            setHistories(x => ({...x, [datasetId]: p.data?.content || []}));
            setHistoryMeta(x => ({...x, [datasetId]: {page, totalPages: p.data?.totalPages || 0}}));
        } catch (e) {
            setError(readError(e));
        }
    };
    const chooseCandidate = async (datasetId: string, draft: UploadDraft, value: string) => {
        setSelected(x => ({...x, [datasetId]: value}));
        const c = draft.candidates.find(c => `${c.sheetIndex}:${c.headerRow}` === value);
        if (c) {
            setMappings(x => ({...x, [datasetId]: c.suggestedMapping || {}}));
            await showPreview(datasetId, draft.id, c);
        }
    };
    const confirm = async (dataset: Dataset) => {
        const draft = drafts[dataset.id];
        if (!draft) return;
        const [sheetIndex, headerRow] = selected[dataset.id].split(':').map(Number);
        setBusy(x => ({...x, [dataset.id]: true}));
        setError(null);
        try {
            const r = await request<ApiResponse<Version>>(`/api/admin/cmdb/uploads/${draft.id}/confirm`, {
                method: 'POST',
                body: JSON.stringify({sheetIndex, headerRow, mapping: mappings[dataset.id] || {}})
            });
            if (r.data?.status === 'READY') {
                setNotice(`${dataset.name} version imported and activated (${r.data.recordCount} records).`);
                setDrafts(x => ({...x, [dataset.id]: undefined as unknown as UploadDraft}));
                setPreviews(x => ({...x, [dataset.id]: null}));
                await load();
            } else {
                setError(`${dataset.name} import did not activate: ${r.data?.diagnostics || `status ${r.data?.status}`}`);
                await load();
            }
        } catch (e) {
            setError(readError(e));
        } finally {
            setBusy(x => ({...x, [dataset.id]: false}));
        }
    };
    const activate = async (dataset: Dataset, version: Version) => {
        setBusy(x => ({...x, [dataset.id]: true}));
        try {
            await request(`/api/admin/cmdb/datasets/${dataset.id}/versions/${version.id}/activate`, {method: 'PUT'});
            setNotice(`${version.fileName} is now active for ${dataset.name}.`);
            await load();
        } catch (e) {
            setError(readError(e));
        } finally {
            setBusy(x => ({...x, [dataset.id]: false}));
        }
    };
    return <section className="report-page">
        <div className="report-page-heading">
            <div>
                <div className="eyebrow">ASSET INVENTORY</div>
                <h2>CMDB Management</h2>
                <p>Upload and version the five independent CMDB datasets. New versions become active only after
                    validation and persistence complete.</p>
            </div>
            <span className="format-pill">CSV · XLS · XLSX</span>
        </div>
        {error && <div role="alert" className="inline-error">{error}</div>}{notice &&
        <div role="status" className="inline-success">{notice}</div>}
        <div className="cmdb-grid">
            {CMDB_DATASET_ORDER.flatMap(id => datasets.filter(dataset => dataset.id === id)).map(d => {
                const draft = drafts[d.id];
                const preview = previews[d.id];
                const versions = histories[d.id] || [];
                return <article id={`cmdb-dataset-${d.id}`} key={d.id} className="report-card cmdb-card">
                    <h3>{d.name}</h3>
                    <div><strong>Active
                        version:</strong> {d.activeVersion ? `${d.activeVersion.fileName} · ${d.activeVersion.recordCount} records` : 'None'}
                    </div>
                    {d.activeVersion && <small className="muted">Last successful
                        upload {formatApplicationTimestamp(d.activeVersion.completedAt || d.activeVersion.createdAt)} ·
                        status {d.activeVersion.status}</small>}
                    <div><label style={{
                        display: 'grid',
                        gap: '0.35rem',
                        fontWeight: 600,
                        fontSize: 'var(--text-sm)',
                        color: 'var(--color-text-secondary)'
                    }}>Effective date (required)<input type="date" required max={today()} value={cmdbDates[d.id] || ''}
                                                       onChange={e => setCmdbDates(x => ({
                                                           ...x,
                                                           [d.id]: e.target.value
                                                       }))}/></label><label>Upload CSV, XLS or XLSX<input type="file"
                                                                                                          accept=".csv,.xls,.xlsx"
                                                                                                          style={{maxWidth: '100%'}}
                                                                                                          disabled={busy[d.id] || !cmdbDates[d.id] || cmdbDates[d.id] > today()}
                                                                                                          onChange={e => {
                                                                                                              const f = e.target.files?.[0];
                                                                                                              if (f) void onUpload(d, f);
                                                                                                              e.currentTarget.value = '';
                                                                                                          }}/></label>
                    </div>
                    {busy[d.id] && <p className="muted">Processing…</p>}
                    {draft && !preview && <p role="status" className="muted">Upload
                        status: {draft.status}. {draft.diagnostics || 'Select a detected worksheet/header candidate to continue.'}</p>}
                    {draft && preview && <div style={{
                        borderTop: '1px solid var(--color-border)',
                        paddingTop: '.85rem',
                        display: 'grid',
                        gap: '.7rem'
                    }}>
                        <h4>Review worksheet and mapping</h4>
                        <p className="muted">Worksheets
                            found: {draft.worksheets?.map(s => s.sheetName).join(', ') || 'CSV'}</p>
                        <label style={{
                            display: 'grid',
                            gap: '0.25rem',
                            fontSize: 'var(--text-xs)',
                            fontWeight: 600,
                            color: 'var(--color-text-secondary)'
                        }}>Worksheet and header row<select className="cmdb-select" value={selected[d.id]}
                                                           onChange={e => void chooseCandidate(d.id, draft, e.target.value)}>{draft.candidates.map(c =>
                            <option key={`${c.sheetIndex}:${c.headerRow}`}
                                    value={`${c.sheetIndex}:${c.headerRow}`}>{c.sheetName},
                                row {c.headerRow + 1} ({c.matchedFields} suggested)</option>)}</select></label>
                        <p className="muted">Required: {d.requiredFields.join(', ')}.</p>
                        <div className="cmdb-mapping-grid">{d.fields.map(field => <label key={field}><span
                            style={{overflowWrap: 'anywhere'}}>{field}{d.requiredFields.includes(field) ? ' *' : ''}</span><select
                            value={mappings[d.id]?.[field] ?? ''} onChange={e => setMappings(x => {
                            const fields = {...(x[d.id] || {})};
                            if (e.target.value === '') delete fields[field]; else fields[field] = Number(e.target.value);
                            return {...x, [d.id]: fields};
                        })}>
                            <option value="">Not mapped</option>
                            {preview.candidate.headers.map((h, i) => <option key={i}
                                                                             value={i}>{h || `Column ${i + 1}`}</option>)}
                        </select></label>)}</div>
                        <div className="report-actions" style={{justifyContent: 'flex-start'}}>
                            <button type="button" className="secondary-button"
                                    onClick={() => void refreshProfile(d.id)}>Refresh preview and profiling
                            </button>
                            <button type="button" className="primary-button" disabled={busy[d.id]}
                                    onClick={() => void confirm(d)}>Confirm and activate
                            </button>
                        </div>
                        <details>
                            <summary style={{
                                cursor: 'pointer',
                                fontSize: 'var(--text-sm)',
                                fontWeight: 600,
                                color: 'var(--color-primary)'
                            }}>Preview {preview.sampleRows.length} rows and profile
                            </summary>
                            <pre className="cmdb-pre">{JSON.stringify({
                                sampleRows: preview.sampleRows,
                                profile: preview.profile
                            }, null, 2)}</pre>
                        </details>
                    </div>}
                    <h4>Version history</h4>{versions.length === 0 ? <p className="muted">No uploaded versions.</p> : <>
                    <ul className="cmdb-version-list">{versions.map(v => <li key={v.id}>
                        <strong>{v.status}</strong>{v.active ? ' · Active' : ''} — {v.fileName};
                        effective {v.effectiveDate || '—'}; {v.recordCount}/{v.totalRows} records{v.rejectedRows ? `; ${v.rejectedRows} rejected` : ''}{v.status === 'READY' && !v.active &&
                        <button type="button" className="text-button" onClick={() => void activate(d, v)}
                                disabled={busy[d.id]} style={{marginLeft: '.5rem'}}>Activate</button>}
                        <details>
                            <summary style={{
                                cursor: 'pointer',
                                fontSize: 'var(--text-xs)',
                                color: 'var(--color-primary)'
                            }}>Profile, mapping and diagnostics
                            </summary>
                            <pre className="cmdb-pre">{JSON.stringify({
                                profile: v.profile,
                                mapping: v.mapping,
                                diagnostics: v.diagnostics
                            }, null, 2)}</pre>
                        </details>
                    </li>)}</ul>
                    <div className="pagination-row">
                        <span>Page {(historyMeta[d.id]?.page || 0) + 1} of {Math.max(1, historyMeta[d.id]?.totalPages || 1)}</span>
                        <div>
                            <button disabled={(historyMeta[d.id]?.page || 0) <= 0}
                                    onClick={() => void goHistory(d.id, (historyMeta[d.id]?.page || 0) - 1)}>Newer
                            </button>
                            <button
                                disabled={(historyMeta[d.id]?.page || 0) + 1 >= (historyMeta[d.id]?.totalPages || 0)}
                                onClick={() => void goHistory(d.id, (historyMeta[d.id]?.page || 0) + 1)}>Older
                            </button>
                        </div>
                    </div>
                </>}
                </article>;
            })}
        </div>
    </section>;
};

function readError(e: unknown) {
    if (e && typeof e === 'object' && 'error' in e) {
        const x = (e as { error?: { message?: string } }).error;
        return x?.message || 'Request failed.';
    }
    return e instanceof Error ? e.message : 'Request failed.';
}
