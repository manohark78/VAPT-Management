import { RcaQueue } from './RcaQueue';
import React, {DragEvent, Suspense, lazy, useCallback, useEffect, useRef, useState} from 'react';
import {ApiResponse, request, upload} from '../../api/httpClient';
const ReportDashboard = lazy(() => import('./ReportDashboard').then(module => ({default: module.ReportDashboard})));
import {buildReportRouteParams, parseReportRoute} from './reportRouteState';
import {snapshotDates} from './snapshotDates';
import {canSaveRemediation, remediationActionsForRole} from './remediationActions';
import type {CommentRoute, ReportFilters, ReportTab} from './reportRouteState';
import {reportColumnsForSection} from './reportColumns';
import {type ReportSection} from './reportTypes';
import {reportApiPath} from './reportApi';
import {useImportProgress} from './useImportProgress';
import {formatApplicationTimestamp} from '../../shared/formatApplicationTimestamp';
import {Downloads} from './Downloads';
import {UploadProgressSection} from './UploadProgressSection';

export type {ReportSection} from './reportTypes';

interface Page<T> {
    content: T[];
    pageNumber: number;
    totalPages: number;
    totalElements: number;
    last: boolean;
}

interface ImportBatch {
    id: string;
    originalFilename: string;
    status: string;
    active: boolean;
    totalRows: number;
    acceptedRows: number;
    rejectedRows: number;
    errorMessage: string | null;
    createdAt: string;
    reportDate?: string | null;
    completeSnapshot?: boolean;
    multiPart?: boolean;
    rollbackAvailable?: boolean;
    snapshotReview?: {previousOpenFindings:number; candidateRows:number; proposedClosures:number; additions:number; reopened:number; ambiguous:number; identityConflicts?:number; firstConflictRow?:number};
}

interface ImportBatchDetail extends ImportBatch {
    fileSizeBytes: number;
    contentType: string;
    fileExtension: string;
    sha256Checksum: string;
    rowsDone: number;
    errorDetails: string | null;
    diagnostics: string | null;
    startedAt: string | null;
    completedAt: string | null;
    stages: {
        stage: string;
        status: string;
        durationMs: number;
        startedAt: string | null;
        completedAt: string | null;
        details: string | null
    }[];
}

interface Finding {
    findingId: string | null;
    sourceUid: string | null;
    classification: string;
    lifecycleState: string;
    observedAt: string;
    type: string;
    port: string;
    riskScore: string;
    riskRating: string;
    complianceStatus: string;
    severity: string;
    results: string;
    targets: string;
    displayName: string;
    appTag: string;
    ipAddress: string;
    applicationName: string;
    environment: string;
    ownedBy: string;
    applicationId: string;
    ownerEmail: string;
    cm4: string;
    cm5: string;
    cm6: string;
    planApplicationOwner1: string;
    planApplicationOwner2: string;
    asset: string;
    publicFacingApplication: string;
    remediationAction: string | null;
    remediationDate: string | null;
    latestCommentText: string | null;
    latestCommentActorDisplayName: string | null;
    latestCommentCreatedAt: string | null;
    sourceValues: Record<string, string>;
}

interface IpGroup {
    ipAddress: string;
    findingCount: number;
}

interface CommentIpSummary {
    totalIps: number;
    totalRecords: number;
}

interface ApplicationGroup {
    applicationName: string;
    findingCount: number;
}

interface Group {
    ipAddress: string;
    applicationName: string;
    appTag: string;
    critical: number;
    high: number;
    medium: number;
    low: number;
    findingCount: number;
    commentCount: number;
    latestCommentPreview: string | null;
    latestCommentActorDisplayName?: string | null;
    latestCommentCreatedAt?: string | null;
    remediationSummary?: string | null;
    latestCommentCarriedForward?: boolean;
    bulkRemediationAvailableByRisk?: Record<string, boolean>;
}

interface Comment {
    id: string;
    findingId: string | null;
    text: string;
    actorUserId: string;
    actorDisplayName?: string | null;
    createdAt: string;
    updatedAt?: string | null;
    deleted?: boolean;
    carriedForward?: boolean;
    version: number;
    canEdit: boolean;
    canDelete: boolean;
}

interface CommentRevision {
    id: string;
    revisionNumber: number;
    eventType: string;
    text: string;
    actorUserId: string;
    actorDisplayName?: string | null;
    createdAt: string;
}

interface HistoryItem {
    kind: string;
    action: string;
    actorUserId: string | null;
    actorDisplayName?: string | null;
    detail: string | null;
    referenceId: string | null;
    at: string;
    status: string | null;
}

interface DataFilterOptions {
    applications: string[];
    appTags: string[];
    riskRatings: string[];
    complianceStatuses: string[];
}

interface Props {
    section: ReportSection;
    role: string;
    email?: string;
}

function message(error: unknown): string {
    if (typeof error === 'object' && error !== null && 'error' in error) return (error as {
        error?: { message?: string }
    }).error?.message || 'Request failed.';
    return error instanceof Error ? error.message : 'The request failed. Try again or contact an administrator.';
}

const localDateInputValue = (date = new Date()) => {
    const parts = new Intl.DateTimeFormat('en-CA', {
        timeZone: 'Asia/Kolkata', year: 'numeric', month: '2-digit', day: '2-digit'
    }).formatToParts(date);
    const value = (type: string) => parts.find(part => part.type === type)?.value || '';
    return `${value('year')}-${value('month')}-${value('day')}`;
};
const qs = (values: Record<string, string | number | undefined>) => new URLSearchParams(Object.entries(values).filter(([, v]) => v !== undefined && v !== '').map(([k, v]) => [k, String(v)])).toString();
const SORTABLE_FIELDS: Record<string, string> = {
    'Risk Rating': 'riskRating',
    Severity: 'severity',
    AppTags: 'appTag',
    'AppTags/Findings': 'appTag',
    'IP Address': 'ipAddress',
    Environment: 'environment',
    Tu_AppName: 'applicationName'
};

function outputValue(finding: Finding, column: string): string {
    const source = finding.sourceValues || {};
    const values: Record<string, string | null> = {
        'Display name': finding.displayName,
        Type: finding.type,
        'Risk Score': finding.riskScore,
        'Risk Rating': finding.riskRating,
        'Compliance Status': finding.complianceStatus,
        Targets: finding.targets,
        'IP Address': finding.ipAddress,
        Results: finding.results,
        UID: source.UID || finding.sourceUid,
        Asset: finding.asset,
        Environment: finding.environment,
        Tu_AppName: finding.applicationName,
        AppTags: finding.appTag,
        'AppTags/Findings': finding.appTag,
        OwnedBy: finding.ownedBy,
        Email: finding.ownerEmail,
        CM4: finding.cm4,
        CM5: finding.cm5,
        CM6: finding.cm6,
        'Public Facing Application': finding.publicFacingApplication,
        'Application ID': finding.applicationId,
        'Plan Application Owner 1': finding.planApplicationOwner1,
        'Plan Application Owner 2': finding.planApplicationOwner2,
        'Record Id': source['Record Id'] || finding.sourceUid,
        'Primary Owner': source['Primary Owner'] || finding.ownedBy,
        Title: source.Title || finding.displayName,
        Severity: source.Severity || finding.severity,
        'Detailed Finding Description': source['Detailed Finding Description'],
        'Date Created (UTC)': source['Date Created (UTC)'],
        'Due date (UTC)': source['Due date (UTC)'] ?? source['Due Date (UTC)'] ?? source['Due Date'],
        'First found (UTC)': source['First found (UTC)'],
        'Last found (UTC)': source['Last found (UTC)'],
        'Reintroduced date': source['Reintroduced date'],
    };
    const value = values[column];
    return value == null ? '' : value;
}

export const ReportSectionPage: React.FC<Props> = ({section, role}) => {
    const initialParams = new URLSearchParams(window.location.search);
    const executive = role === 'EXECUTIVE';
    const canViewData = !executive;
    const canViewComments = canViewData;
    const initialRoute = parseReportRoute(initialParams, section.id, canViewComments);
    const [tab, setTab] = useState<ReportTab>(canViewData ? initialRoute.tab : 'Dashboard');
    const [result, setResult] = useState<{key:string; rows:Page<Finding> | null}>();
    const rowsRequest = useRef(0);
    const noteRequest = useRef(0);
    const [noteError,setNoteError]=useState('');
    const [groups, setGroups] = useState<Page<Group> | null>(null);
    const [commentIps, setCommentIps] = useState<Page<IpGroup> | null>(null);
    const [commentIpSummary, setCommentIpSummary] = useState<CommentIpSummary | null>(null);
    const [commentApplications, setCommentApplications] = useState<Page<ApplicationGroup> | null>(null);
    const [commentFindings, setCommentFindings] = useState<Page<Finding> | null>(null);
    const [commentIp, setCommentIp] = useState<string | null>(initialRoute.comments.ip);
    const [commentApplication, setCommentApplication] = useState<string | null>(initialRoute.comments.application);
    const [commentAppTag, setCommentAppTag] = useState<string | null>(initialRoute.comments.appTag);
    const [commentPage, setCommentPage] = useState(initialRoute.comments.page);
    const [page, setPage] = useState(0);
    const [sorting, setSorting] = useState(initialRoute.sorting);
    const [filters, setFilters] = useState<ReportFilters>(initialRoute.filters);
    const [dataFilterOptions, setDataFilterOptions] = useState<DataFilterOptions>({
        applications: [],
        appTags: [],
        riskRatings: [],
        complianceStatuses: []
    });
    const [history, setHistory] = useState<Page<ImportBatch> | null>(null);
    const [active, setActive] = useState<ImportBatch | null>(null);
    const [batchDetail, setBatchDetail] = useState<ImportBatchDetail | null>(null);
    const [modal, setModal] = useState<'upload' | 'history' | null>(null);
    const [uploadModalMinimized, setUploadModalMinimized] = useState(false);
    const [selectedCommentFinding, setSelectedCommentFinding] = useState<Finding | null>(null);
    const [comments, setComments] = useState<Page<Comment> | null>(null);
    const [commentText, setCommentText] = useState('');
    const [savingComment, setSavingComment] = useState(false);
    const [editingCommentId, setEditingCommentId] = useState<string | null>(null);
    const [commentIdempotencyKey, setCommentIdempotencyKey] = useState(() => crypto.randomUUID());
    const [commentRevisions, setCommentRevisions] = useState<CommentRevision[]>([]);
    const [revisionCommentId, setRevisionCommentId] = useState<string | null>(null);
    const [selectedFinding, setSelectedFinding] = useState<Finding | null>(null);
    const [selectedRemediationFinding, setSelectedRemediationFinding] = useState<Finding | null>(null);
    const [bulkRemediationTarget, setBulkRemediationTarget] = useState<{
        ipAddress: string;
        applicationName: string;
        appTag: string;
        riskRating: string | null;
        findingCount: number;
        revision:string;
        filter:Record<string,string|null>;
    } | null>(null);
    const [bulkRemediationAction, setBulkRemediationAction] = useState('');
    const [bulkRemediationDate, setBulkRemediationDate] = useState('');
    const [bulkRemediationComment, setBulkRemediationComment] = useState('');
    const [remediationAction, setRemediationAction] = useState('');
    const [remediationDate, setRemediationDate] = useState('');
    const [findingHistory, setFindingHistory] = useState<HistoryItem[]>([]);
    const [dashboardRevision, setDashboardRevision] = useState(0);
    const [loading, setLoading] = useState(false);
    const [error, setError] = useState<string | null>(null);
    const [notice, setNotice] = useState<string | null>(null);
    const [remediationExpectedActionId, setRemediationExpectedActionId] = useState<string | null>(null);
    const [uploading, setUploading] = useState(false);
    const transfer = useRef<AbortController|null>(null);
    const [historyPage,setHistoryPage]=useState(0);
    const [notePage,setNotePage]=useState(0);
    const [exporting,setExporting]=useState(false);
    const [mappingRevision,setMappingRevision]=useState(0);
    useEffect(()=>{
        const reload=()=>{setMappingRevision(n=>n+1);};
        window.addEventListener('vapt:mappings-updated',reload);
        return ()=>window.removeEventListener('vapt:mappings-updated',reload);
    },[]);
    const [exportRevision,setExportRevision]=useState(0);
    const [remediationNote,setRemediationNote]=useState('');
    const [appSecPage,setAppSecPage]=useState(0);
    const [resumingBatchId, setResumingBatchId] = useState<string | null>(null);
    const [progress, setProgress] = useState(0);
    const [reportDate, setReportDate] = useState(() => localDateInputValue());
    const [isCompleteReport, setIsCompleteReport] = useState(false);
    const [showCompleteReportsOnly, setShowCompleteReportsOnly] = useState(false);
    const [dragging, setDragging] = useState(false);
    const [expandedCells, setExpandedCells] = useState<Set<string>>(() => new Set());
    const fileInput = useRef<HTMLInputElement>(null);
    const admin = role === 'ADMIN';
    const supportsComments = canViewComments;
    const supportsData = canViewData;
    const appSec = section.id === 'appsec-findings-pt';
    const {progress: importProgress,pollRevision,completionRevision,track,issue}=useImportProgress(section.id,admin);
    const tagSuggestions=React.useMemo(()=>{
        const needle=filters.appTag.toLowerCase();
        const matches:string[]=[];
        for(const tag of dataFilterOptions.appTags){
            if(!needle || tag.toLowerCase().includes(needle))matches.push(tag);
            if(matches.length===100)break;
        }
        return matches;
    },[filters.appTag,dataFilterOptions.appTags]);
    const configuredDataColumns = reportColumnsForSection(section.id);
    const dataColumns = section.id === 'appsec-findings-pt'
        ? ['Record Id', 'Primary Owner', 'Email', 'CM5', 'CM6', 'Title', 'IP or URL', 'Severity', 'Pen Test Number', 'Detailed Finding', 'Description']
        : ['IP Address', 'Tu_AppName', ...configuredDataColumns.filter(column =>
            column !== 'IP Address' && column !== 'Tu_AppName')];

    const renderDataCell = (finding: Finding, rowIndex: number, column: string) => {
        const value = outputValue(finding, column);
        const columnClass = column === 'IP Address' ? 'data-col-ip-address'
            : column === 'Tu_AppName' ? 'data-col-application-name'
                : `data-col-${column.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '')}`;
        const className = `data-col ${columnClass}`;
        const canExpand = ['Display name', 'Results', 'Targets', 'Detailed Finding Description'].includes(column) && value.length > 150;
        if (!canExpand) return <td key={column} className={className}>{value}</td>;
        const cellKey = `${finding.findingId || finding.sourceUid || rowIndex}:${column}`;
        const expanded = expandedCells.has(cellKey);
        return <td key={column} className={`${className} truncatable${expanded ? ' expanded' : ''}`}>
            <div className={`truncate-text${expanded ? ' expanded' : ''}`}>{value}</div>
            <button type="button" className="expand-toggle" aria-expanded={expanded}
                    onClick={() => setExpandedCells(current => {
                        const next = new Set(current);
                        expanded ? next.delete(cellKey) : next.add(cellKey);
                        return next;
                    })}>
                {expanded ? 'Show less' : 'Show more'}
            </button>
        </td>;
    };
    const writeUrl = (nextTab: ReportTab, nextFilters = filters, mode: 'push' | 'replace' = 'replace',
                      nextCommentRoute = {
                          ip: commentIp,
                          application: commentApplication,
                          appTag: commentAppTag,
                          page: commentPage
                      }) => {
        const params = buildReportRouteParams(section.id, nextTab, nextFilters, sorting, nextCommentRoute, supportsComments);
        const url = `${window.location.pathname}?${params.toString()}`;
        window.history[mode === 'push' ? 'pushState' : 'replaceState']({section: section.id, tab: nextTab}, '', url);
    };
    const navigateComments = (next: CommentRoute, mode: 'push' | 'replace' = 'push') => {
        setCommentIp(next.ip);
        setCommentApplication(next.application);
        setCommentAppTag(next.appTag);
        setCommentPage(next.page);
        writeUrl('Comments', filters, mode, next);
    };
    const setCommentPageAndUrl: React.Dispatch<React.SetStateAction<number>> = update => {
        const next = typeof update === 'function' ? update(commentPage) : update;
        setCommentPage(next);
        writeUrl('Comments', filters, 'replace', {
            ip: commentIp,
            application: commentApplication,
            appTag: commentAppTag,
            page: next
        });
    };
    const applyFilters = (next: typeof filters, mode: 'push' | 'replace' = 'replace') => {
        setFilters(next);
        setPage(0);
        writeUrl(tab, next, mode);
    };

    // Never render the previous query during the debounce interval, even before effects run.
    const rowUrl = reportApiPath(section.id, 'data') + '?' + qs({
        ...filters, page: appSec && tab === 'Comments' ? appSecPage : page, size: 25, ...sorting
    });
    const rowKey = JSON.stringify([rowUrl,tab,mappingRevision,completionRevision]);
    const rows = result?.key === rowKey ? result.rows : null;
    const loadRows = useCallback(async (signal?:AbortSignal) => {
        if (!supportsData) return;
        const requestId=++rowsRequest.current;
        const response = await request<ApiResponse<Page<Finding>>>(rowUrl,{signal});
        if(signal?.aborted || requestId !== rowsRequest.current)return;
        setResult({key:rowKey,rows:response.data || null});
    }, [rowKey,rowUrl,supportsData]);
    useEffect(() => setExpandedCells(new Set()), [rows]);
    const loadCommentIps = useCallback(async (signal?:AbortSignal) => {
        const [response, summary] = await Promise.all([
            request<ApiResponse<Page<IpGroup>>>(`${reportApiPath(section.id, 'comments/ips')}?${qs({page: commentPage, size: 50})}`,{signal}),
            request<ApiResponse<CommentIpSummary>>(reportApiPath(section.id, 'comments/ips/summary'),{signal})
        ]);
        if(signal?.aborted)return;
        setCommentIps(response.data || null);
        setCommentIpSummary(summary.data || null);
    }, [commentPage, section.id]);
    const loadCommentApplications = useCallback(async (signal?:AbortSignal) => {
        if (!commentIp) return;
        const response = await request<ApiResponse<Page<ApplicationGroup>>>(`${reportApiPath(section.id, 'comments/applications')}?${qs({
            ip: commentIp,
            page: commentPage,
            size: 50
        })}`,{signal});
        if(signal?.aborted)return;
        setCommentApplications(response.data || null);
    }, [commentIp, commentPage, section.id]);
    const loadGroups = useCallback(async (signal?:AbortSignal) => {
        if (!commentIp || !commentApplication) return;
        const response = await request<ApiResponse<Page<Group>>>(`${reportApiPath(section.id, 'comments/groups')}?${qs({
            ip: commentIp,
            application: commentApplication,
            page: commentPage,
            size: 50
        })}`,{signal});
        if(signal?.aborted)return;
        setGroups(response.data || null);
    }, [commentIp, commentApplication, commentPage, section.id]);
    const loadCommentFindings = useCallback(async (signal?:AbortSignal) => {
        if (!commentIp || !commentApplication || !commentAppTag) return;
        const response = await request<ApiResponse<Page<Finding>>>(`${reportApiPath(section.id, 'data')}?${qs({
            ip: commentIp,
            application: commentApplication,
            appTag: commentAppTag,
            page: commentPage,
            size: 25,
            sort: 'observedAt',
            direction: 'desc'
        })}`,{signal});
        if(signal?.aborted)return;
        setCommentFindings(response.data || null);
    }, [commentIp, commentApplication, commentAppTag, commentPage, section.id]);
    const loadImports = useCallback(async () => {
        if (!admin) return;
        const [h, a] = await Promise.all([
            request<ApiResponse<Page<ImportBatch>>>(`${reportApiPath(section.id, 'imports')}?page=${historyPage}&size=10&completeOnly=${showCompleteReportsOnly}`),
            request<ApiResponse<ImportBatch | null>>(reportApiPath(section.id, 'imports/active')),
        ]);
        setHistory(h.data || null);
        setActive(a.data || null);
    }, [admin, historyPage, section.id, showCompleteReportsOnly]);
    useEffect(() => {
        if (modal !== 'history') return;
        void loadImports().catch((e: unknown) => setError(message(e)));
        if (batchDetail) {
            void request<ApiResponse<ImportBatchDetail>>(reportApiPath(section.id, `imports/${batchDetail.id}`))
                .then(response => setBatchDetail(response.data || null))
                .catch(() => undefined);
        }
    }, [modal, pollRevision, loadImports, batchDetail?.id, section.id]);
    useEffect(() => {
        if (completionRevision || mappingRevision) setDashboardRevision(n=>n+1);
    },[completionRevision,mappingRevision]);
    const reasonDialog=useRef<HTMLDialogElement>(null);
    const [reasonText,setReasonText]=useState('');
    const [reasonPrompt,setReasonPrompt]=useState('');
    const resolveReason=useRef<((reason:string|null)=>void)|null>(null);
    const askReason=(prompt:string)=>new Promise<string|null>(resolve=>{
        const dialog=reasonDialog.current;
        if(!dialog || resolveReason.current){resolve(null);return;}
        setReasonText('');
        setReasonPrompt(prompt);
        resolveReason.current=resolve;
        dialog.returnValue='';
        dialog.showModal();
        dialog.querySelector('textarea')?.focus();
    });
    const batchAction=async (id:string,action:'finalize'|'cancel'|'rollback')=>{
        const reason=action==='finalize' ? 'Finalize all staged files' : await askReason(action==='rollback'
            ? 'Restore the previous report and withdraw the current one? Enter the reason.'
            : 'Cancel this import and discard its staged data? Enter the reason.');
        if(!reason?.trim() || (action==='finalize' && !window.confirm('Finalize all staged files for this report date? Missing findings may be closed.')))return;
        try{
            setError(null);
            const result=await request<ApiResponse<ImportBatch>>(reportApiPath(section.id,'imports/'+id+'/'+action),
                {method:'POST',body:JSON.stringify({reason:reason.trim()})});
            track(result.data?.id||id);
            setNotice(action==='cancel'?'Upload cancelled.':action==='rollback'?'Report rolled back.':'Report queued for finalization.');
            await loadImports();
        }catch(e){setError(message(e));}
    };
    const retryReconciliation = async (batchId: string) => {
        setResumingBatchId(batchId);
        try {
            const response = await request<ApiResponse<ImportBatch>>(
                reportApiPath(section.id, `imports/${batchId}/reconciliation/retry`), {method: 'POST'});
            track(response.data?.id || batchId);
            setNotice('Reconciliation queued to resume.');
            await loadImports();
        } catch (e: unknown) {
            setError(message(e));
        } finally {
            setResumingBatchId(current => current === batchId ? null : current);
        }
    };
    const showBatchDetail = async (batchId: string) => {
        try {
            const response = await request<ApiResponse<ImportBatchDetail>>(reportApiPath(section.id, `imports/${batchId}`));
            setBatchDetail(response.data || null);
        } catch (e: unknown) {
            setError(message(e));
        }
    };

    useEffect(() => {
        setLoading(true);
        setError(null);
        const controller=new AbortController();
        const {signal}=controller;
        const action = tab==='Dashboard' ? null
            : tab==='Data'||appSec ? loadRows
            : !commentIp ? loadCommentIps : !commentApplication ? loadCommentApplications
            : !commentAppTag ? loadGroups : loadCommentFindings;
        if(!action){setLoading(false);return;}
        const timer=window.setTimeout(()=>{
            void action(signal).catch((e:unknown)=>{if(!signal.aborted)setError(message(e));})
                .finally(()=>{if(!signal.aborted)setLoading(false);});
        },tab==='Data' && (filters.query || filters.ip || filters.appTag) ? 220 : 0);
        return ()=>{window.clearTimeout(timer);controller.abort();};
    }, [mappingRevision, completionRevision, tab, loadRows, loadCommentIps, loadCommentApplications, loadGroups, loadCommentFindings, commentIp, commentApplication, commentAppTag]);
    useEffect(() => {
        if (tab !== 'Data' || !supportsData) return;
        let cancelled = false;
        const controller=new AbortController();
        void request<ApiResponse<DataFilterOptions>>(reportApiPath(section.id, 'data/filter-options'),{signal:controller.signal})
            .then(response => {
                if (!cancelled && response.data) setDataFilterOptions(response.data);
            })
            .catch((e: unknown) => {
                if (!cancelled) setError(message(e));
            });
        return () => {
            cancelled = true;
            controller.abort();
        };
    }, [section.id, supportsData, tab, completionRevision,mappingRevision]);
    useEffect(() => {
        const onPopState = () => {
            const params = new URLSearchParams(window.location.search);
            if (params.get('section') !== section.id) return;
            const route = parseReportRoute(params, section.id, supportsComments);
            setTab(canViewData ? route.tab : 'Dashboard');
            setFilters(route.filters);
            setSorting(route.sorting);
            setCommentIp(route.comments.ip);
            setCommentApplication(route.comments.application);
            setCommentAppTag(route.comments.appTag);
            setCommentPage(route.comments.page);
            setPage(0);
        };
        window.addEventListener('popstate', onPopState);
        return () => window.removeEventListener('popstate', onPopState);
    }, [role, section.id, supportsComments]);
    const submitFile = async (file?: File) => {
        if (!file) return;
        if (!reportDate) {
            setError('Report date is required.');
            return;
        }
        if (isCompleteReport && !window.confirm(
            'This upload is marked as a complete report. Findings missing from it will be automatically closed. Confirm that this file contains the full report for the selected date and all expected report filters.'
        )) return;
        setError(null);
        setNotice(null);
        const extension = file.name.toLowerCase().split('.').pop();
        if (!['csv', 'xls', 'xlsx'].includes(extension || '')) {
            setError('Choose a CSV, XLS, or XLSX file.');
            return;
        }
        setUploading(true);
        setProgress(0);
        transfer.current=new AbortController();
        try {
            const response = await upload<ApiResponse<ImportBatch>>(reportApiPath(section.id, 'imports'), file,
                setProgress, {reportDate, completeSnapshot: String(isCompleteReport)},transfer.current.signal);
            const batch = response.data;
            if(!batch) throw new Error('Upload returned no batch.');
            track(batch.id);
            setNotice('Upload received. Processing continues in the background.');
            setHistoryPage(0);
        } catch (e: unknown) {
            if (e instanceof DOMException && e.name === "AbortError") { setNotice("File transfer cancelled."); return; }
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
        } finally {
            transfer.current=null;
            setUploading(false);
            setModal(null);
            setUploadModalMinimized(false);
        }
    };
    const dropFile = (event: DragEvent<HTMLDivElement>) => {
        event.preventDefault();
        setDragging(false);
        void submitFile(event.dataTransfer.files[0]);
    };
    const openComments = async (finding: Finding) => {
        if (!finding.findingId) return;
        setSelectedCommentFinding(finding);
        setNotePage(0);
        setComments(null);
        setCommentText('');
        setEditingCommentId(null);

        setCommentRevisions([]);
        setRevisionCommentId(null);
        setError(null);
        await getNotes(finding.findingId,0);
    };
    const getNotes=async (id:string,pageNumber:number)=>{
        const requestId=++noteRequest.current;
        setComments(null);
        setNoteError('');
        try{
            const res=await request<ApiResponse<Page<Comment>>>('/api/findings/'+id+'/comments?page='+pageNumber+'&size=50');
            if(requestId!==noteRequest.current)return;
            if(!res.data)throw new Error('Comments unavailable.');
            setComments(res.data); setNotePage(pageNumber);
        }catch(e){if(requestId===noteRequest.current)setNoteError(message(e));}
    };
    const saveCommentEdit = async () => {
        if (savingComment || !editingCommentId || !commentText.trim()) return;
        const expectedVersion = comments?.content.find(comment => comment.id === editingCommentId)?.version;
        if (expectedVersion === undefined) {
            setError('This comment is no longer loaded. Reload the comments before editing.');
            return;
        }
        setSavingComment(true);
        try {
            await request(`/api/findings/comments/${editingCommentId}`, {
                method: 'PUT',
                body: JSON.stringify({text: commentText.trim(), version: expectedVersion})
            });
            setCommentText('');
            setEditingCommentId(null);
            if (selectedCommentFinding) {
                await openComments(selectedCommentFinding);
                if (appSec || tab==="Data") await loadRows(); else await loadCommentFindings();
            }
            setNotice('Comment updated. Previous text is retained in its revision history.');
        } catch (e: unknown) {
            setError(message(e));
        } finally {
            setSavingComment(false);
        }
    };
    const deleteComment = async (commentId: string) => {
        const expectedVersion = comments?.content.find(comment => comment.id === commentId)?.version;
        if (expectedVersion === undefined) {
            setError('This comment is no longer loaded. Reload the comments before deleting.');
            return;
        }
        if (!window.confirm('Delete this comment? It will be hidden from the active view but retained in the audit history.')) return;
        try {
            await request(`/api/findings/comments/${commentId}?version=${expectedVersion}`, {method: 'DELETE'});
            if (selectedCommentFinding) {
                await openComments(selectedCommentFinding);
                if (appSec || tab==="Data") await loadRows(); else await loadCommentFindings();
            }
            setNotice('Comment deleted from the active view.');
        } catch (e: unknown) {
            setError(message(e));
        }
    };
    const loadCommentHistory = async (commentId: string) => {
        try {
            const response = await request<ApiResponse<CommentRevision[]>>(`/api/findings/comments/${commentId}/history`);
            setCommentRevisions(response.data || []);
            setRevisionCommentId(commentId);
        } catch (e: unknown) {
            setError(message(e));
        }
    };
    const openRemediationEditor = async (finding: Finding) => {
        if (!finding.findingId) return;
        try {
            const version=await request<ApiResponse<string|null>>(`/api/findings/${finding.findingId}/remediation/version`);
            setRemediationExpectedActionId(version.data||null);
        } catch(e) { setError(message(e));return; }
        setError(null);
        setCommentIdempotencyKey(crypto.randomUUID());
        setSelectedCommentFinding(null);
        setRemediationNote('');
        setSelectedRemediationFinding(finding);
        setRemediationAction('');
        setRemediationDate(finding.remediationDate || '');
    };
    const saveRemediation = async () => {
        if(!remediationNote.trim()){setError('Enter a remediation comment.');return;}
        if (!selectedRemediationFinding?.findingId || !canSaveRemediation(remediationAction, remediationDate)) return;
        try {
            await request(`/api/findings/${selectedRemediationFinding.findingId}/remediation`, {
                method: 'POST',
                body: JSON.stringify({action: remediationAction, expectedActionId:remediationExpectedActionId,comment:remediationNote.trim(),commentKey:commentIdempotencyKey, ...(remediationAction === 'REMEDIATION_DATE' ? {selectedDate: remediationDate} : {})}),
            });
            setNotice('Remediation action saved. The authenticated user is recorded as the audit actor.');
            setSelectedRemediationFinding(null);
            setDashboardRevision(n=>n+1);
            await loadRows();
            if (tab === 'Comments' && !appSec) await loadCommentFindings();
        } catch (e: unknown) {
            setError(message(e));
        }
    };
    const saveBulkRemediation = async () => {
        const hasAction = Boolean(bulkRemediationAction);
        const hasComment = Boolean(bulkRemediationComment.trim());
        if (!bulkRemediationTarget || (!hasAction || !hasComment)
            || (hasAction && !canSaveRemediation(bulkRemediationAction, bulkRemediationDate))) return;
        try {
            const response = await request<ApiResponse<{
                updatedCount: number
            }>>(reportApiPath(section.id, 'comments/bulk-remediation'), {
                method: 'POST', body: JSON.stringify({
                    filter:bulkRemediationTarget.filter, revision:bulkRemediationTarget.revision,
                    ...(hasAction ? {action: bulkRemediationAction} : {}),
                    ...(bulkRemediationAction === 'REMEDIATION_DATE' ? {selectedDate: bulkRemediationDate} : {}),
                    ...(hasComment ? {comment: bulkRemediationComment.trim()} : {})
                }),
            });
            const operations = [hasAction ? 'remediation' : '', hasComment ? 'comment' : ''].filter(Boolean).join(' and ');
            setNotice(`Applied ${operations} to ${response.data?.updatedCount ?? 0} findings. The comment is visible in this AppTag pivot.`);
            setBulkRemediationTarget(null);
            setBulkRemediationAction('');
            setBulkRemediationDate('');
            setBulkRemediationComment('');
            setDashboardRevision(value => value + 1);
            await Promise.all([loadRows(), loadCommentFindings(), loadGroups()]);
        } catch (e: unknown) {
            setError(message(e));
        }
    };
    const showFindingHistory = async (finding: Finding) => {
        if (!finding.findingId) return;
        setSelectedFinding(finding);
        setFindingHistory([]);
        try {
            const result = await request<ApiResponse<HistoryItem[]>>(`/api/findings/${finding.findingId}/history`);
            setFindingHistory(result.data || []);
        } catch (e: unknown) {
            setError(message(e));
        }
    };
    const exportFile = async (all = false) => {
        if(exporting)return;
        setExporting(true);
        const params = all ? '' : qs({
            application: filters.application,
            appTag: filters.appTag,
            riskRating: filters.riskRating,
            severity: filters.severity,
            compliance: filters.compliance,
            environment: filters.environment,
            ipAddress: filters.ip,
            query: filters.query,
            sort: sorting.sort,
            direction: sorting.direction
        });
        try {
            const created = await request<ApiResponse<{id:string}>>(`${reportApiPath(section.id, 'exports/xlsx/jobs')}?${params}`, {method:'POST'});
            const jobId=created.data?.id;
            if(!jobId)throw new Error('Export job could not be created.');
            setNotice('');
            setExportRevision(n=>n+1);
        } catch(e) { setError(message(e)); }
        finally { setExporting(false); }
    };
    const drillDown = (group: Group, severity: string) => {
        if (!group.findingCount) return;
        const next = {
            ip: group.ipAddress,
            application: group.applicationName,
            appTag: group.appTag,
            riskRating: appSec ? '' : severity,
            severity: appSec ? severity : '',
            compliance: '',
            environment: '',
            publicFacing: '',
            asset: '',
            query: ''
        };
        setFilters(next);
        setPage(0);
        setTab('Data');
        writeUrl('Data', next, 'push');
    };
    const openTagFindings = (group: Group) => navigateComments({
        ip: group.ipAddress,
        application: group.applicationName,
        appTag: group.appTag,
        page: 0
    });
    const openBulkUpdate = async (group: Pick<Group, 'ipAddress' | 'applicationName' | 'appTag'>,
                            riskRating: string | null, findingCount: number) => {
        const filter={ip:group.ipAddress,application:group.applicationName,appTag:group.appTag,riskRating,
            ...(tab==='Data'?{severity:filters.severity,compliance:filters.compliance,environment:filters.environment,query:filters.query}:{})};
        let revision:string;
        try {
            const response=await request<ApiResponse<{count:number;revision:string}>>(reportApiPath(section.id,'comments/bulk-preview'),
                {method:'POST',body:JSON.stringify(filter)});
            if(!response.data||response.data.count!==findingCount){setError('Selection changed. Refresh before updating.');return;}
            revision=response.data.revision;
        }catch(e){setError(message(e));return;}
        setBulkRemediationTarget({
            filter, revision,
            ipAddress: group.ipAddress,
            applicationName: group.applicationName,
            appTag: group.appTag,
            riskRating,
            findingCount
        });
        setBulkRemediationAction('');
        setBulkRemediationDate('');
        setBulkRemediationComment('');
    };

    return <section className="report-page">
        {admin && <dialog ref={reasonDialog} aria-labelledby="import-reason-title" className="report-card import-reason"
            onClose={()=>{
                const done=resolveReason.current;
                resolveReason.current=null;
                done?.(reasonDialog.current?.returnValue==='confirm'?reasonText.trim():null);
            }}>
            <form method="dialog">
                <h3 id="import-reason-title">{reasonPrompt}</h3>
                <label>Reason<textarea required rows={3} maxLength={500} value={reasonText}
                    onChange={event=>setReasonText(event.target.value)}/></label>
                <button className="primary-button" value="confirm" disabled={!reasonText.trim()}>Confirm</button>
                <button type="button" className="text-button" onClick={()=>reasonDialog.current?.close()}>Cancel</button>
            </form>
        </dialog>}
        <div className="report-page-heading">
            <div>
                <div className="eyebrow">REPORT SECTION</div>
                <h2>{section.name}</h2><p>Scoped findings, lifecycle, remediation and reporting for this independent
                source.</p></div>
            <div className="report-actions">{supportsData && <>
                    <button disabled={exporting} className="secondary-button" onClick={() => exportFile(true)}>{exporting && "Preparing Excel… "}{admin ? "Export all data" : "Export my data"} (Excel)</button>
                    {Object.values(filters).some(Boolean) && <button disabled={exporting} className="secondary-button" onClick={() => exportFile()}>Export filtered data</button>}
            </>}{admin && <>
                <button className="secondary-button" onClick={() => {setHistoryPage(0);setModal('history')}}>History</button>
                <button className="primary-button"
                        disabled={uploading || importProgress?.processing === true || ['RECONCILING','REVIEW_REQUIRED'].includes(importProgress?.status||'')}
                        onClick={() => {
                            setIsCompleteReport(false);
                            setReportDate(localDateInputValue());
                            setUploadModalMinimized(false);
                            setModal('upload');
                        }}>Upload
                </button>
            </>}</div>
        </div>
        {!executive && <RcaQueue section={section.id}/>}
        {!executive && <Downloads key={mappingRevision} section={section.id} revision={exportRevision}/>}
        {issue && <p role="status">{issue}</p>}
        <UploadProgressSection progress={importProgress}/>
        {admin && importProgress?.status==='REVIEW_REQUIRED' && <button className="primary-button" onClick={()=>{setHistoryPage(0);setModal("history")}}>Review impact</button>}
        {admin && importProgress?.status==='STAGED_PARTIAL' && <button className="secondary-button" onClick={()=>void batchAction(importProgress.batchId,'finalize')}>Finalize date</button>}
        {admin && importProgress && (importProgress.processing || ['RECONCILING','STAGED_PARTIAL','REVIEW_REQUIRED'].includes(importProgress.status)) &&
            <button className="secondary-button" onClick={()=>void batchAction(importProgress.batchId,'cancel')}>Cancel import</button>}
        <nav className="report-tabs"
             aria-label="Report views">{(supportsComments ? ['Dashboard', 'Comments', 'Data'] as ReportTab[] : supportsData ? ['Dashboard', 'Data'] as ReportTab[] : ['Dashboard'] as ReportTab[]).map(name => {
            return <button key={name} className={tab === name ? 'active' : ''}
                           onClick={() => {
                               setTab(name);
                               if (name === 'Data') setPage(0);
                               writeUrl(name, filters, 'push');
                           }}>{name}</button>;
        })}</nav>
        {notice && <div className="inline-success" role="status">{notice}</div>}{error &&
        <div className="inline-error" role="alert">{error}</div>}
        {tab === 'Data' && <div className="report-filters"><label>IP Address<input value={filters.ip}
                                                                                   onChange={e => applyFilters({
                                                                                       ...filters,
                                                                                       ip: e.target.value
                                                                                   })} placeholder="Exact IP or target"/></label><label>Application<select
            value={filters.application} onChange={e => applyFilters({...filters, application: e.target.value})}>
            <option value="">All</option>
            {dataFilterOptions.applications.map(value => <option key={value}>{value}</option>)}
        </select></label><label>{appSec ? 'Record Id' : 'AppTag'}<input list="report-tags" placeholder={appSec?'All record IDs':'All tags'} value={filters.appTag}
              onChange={e=>applyFilters({...filters,appTag:e.target.value})}/>
            <datalist id="report-tags">{tagSuggestions.map(value=><option key={value} value={value}/>)}</datalist></label>{appSec ?
            <label>Severity<select value={filters.severity}
                                   onChange={e => applyFilters({...filters, severity: e.target.value})}>
                <option value="">All severities</option>
                {['Critical', 'High', 'Medium', 'Low'].map(x => <option key={x}>{x}</option>)}</select></label> :
            <label>Risk rating<select value={filters.riskRating}
                                      onChange={e => applyFilters({...filters, riskRating: e.target.value})}>
                <option value="">All ratings</option>
                {dataFilterOptions.riskRatings.map(x => <option key={x}>{x}</option>)}</select></label>}<label>Compliance<select
            value={filters.compliance} onChange={e => applyFilters({...filters, compliance: e.target.value})}>
            <option value="">All</option>
            {dataFilterOptions.complianceStatuses.map(value => <option key={value}>{value}</option>)}
        </select></label><label>Environment<input value={filters.environment} onChange={e => applyFilters({
            ...filters,
            environment: e.target.value
        })} placeholder="All environments"/></label><label className="filter-wide">Search<input value={filters.query}
                                                                                                onChange={e => applyFilters({
                                                                                                    ...filters,
                                                                                                    query: e.target.value
                                                                                                })}
                                                                                                placeholder="IP, target, application, finding text or UID"/></label>
            <button className="text-button" onClick={() => applyFilters({
                ip: '',
                application: '',
                appTag: '',
                riskRating: '',
                severity: '',
                compliance: '',
                environment: '',
                query: ''
            })}>Clear
            </button>
        </div>}
        {loading && <p className="muted">Loading {tab.toLowerCase()}…</p>}
        {tab === 'Dashboard' && <Suspense fallback={<p className="muted">Loading dashboard charts…</p>}>
            <ReportDashboard canDrill={!executive} section={section} refreshKey={dashboardRevision}/>
        </Suspense>}
        {tab === 'Comments' && supportsComments && appSec && <div className="report-card comment-workspace">
            <div className="section-heading"><div><h3>AppSec Comments</h3><p className="muted">Click a Record Id to view full finding details in the Data tab. A comment is required whenever remediation is updated.</p></div></div>
            <div className="history-table-wrap"><table className="history-table"><thead><tr><th>Record Id</th><th>IP or URL</th><th>Severity</th><th>Comment</th><th>Remediation</th></tr></thead><tbody>
                {rows?.content.length === 0 && <tr><td colSpan={5} className="muted">No AppSec findings available.</td></tr>}
                {(rows?.content || []).map((f, i) => <tr key={f.findingId || f.sourceUid || i}>
                    <td><button type="button" className="text-button" onClick={() => { const next = { ...filters, appTag: f.sourceUid || f.appTag || '' }; setFilters(next); setPage(0); setTab('Data'); writeUrl('Data', next, 'push'); }}>{f.sourceUid || f.appTag || '—'}</button></td>
                    <td>{f.sourceValues?.['IP or URL'] || f.sourceValues?.['IP or Url'] || f.ipAddress || '—'}</td>
                    <td>{f.severity || f.sourceValues?.['Severity'] || '—'}</td>
                    <td><button type="button" className="secondary-button" disabled={!f.findingId} onClick={() => void openComments(f)}>{f.latestCommentText ? 'View / Edit' : 'Add comment'}</button></td>
                    <td><button className="text-button" disabled={!f.findingId} onClick={()=>void openRemediationEditor(f)}>
                        {f.remediationAction || 'Update'} {f.remediationDate || ''}</button></td>
                </tr>)}
            </tbody></table></div>
            <Pager page={rows} current={appSecPage} setPage={setAppSecPage}/>
        </div>}
        {tab === 'Comments' && supportsComments && !appSec && <div className="report-card comment-workspace">
            <nav className="comment-breadcrumbs" aria-label="Comments navigation">
                <button className={!commentIp ? 'active' : ''}
                        onClick={() => navigateComments({ip: null, application: null, appTag: null, page: 0})}>IP
                    Addresses
                </button>
                {commentIp && <><span>›</span>
                    <button className={!commentApplication ? 'active' : ''} onClick={() => navigateComments({
                        ip: commentIp,
                        application: null,
                        appTag: null,
                        page: 0
                    })}>{commentIp}</button>
                </>}
                {commentApplication && <><span>›</span>
                    <button className={!commentAppTag ? 'active' : ''} onClick={() => navigateComments({
                        ip: commentIp,
                        application: commentApplication,
                        appTag: null,
                        page: 0
                    })}>{commentApplication}</button>
                </>}
                {commentAppTag && <><span>›</span><strong>{commentAppTag}</strong></>}
            </nav>
            {!commentIp && <><h3>IP Addresses</h3><p>Includes assigned IPs, applications and your Owner, CM5 and CM6 mappings.</p>
                <div className="history-table-wrap">
                    <table className="history-table">
                        <thead>
                        <tr>
                            <th>IP Address</th>
                            <th>Findings</th>
                            <th>Action</th>
                        </tr>
                        </thead>
                        <tbody>{commentIps?.content.map(item => <tr key={item.ipAddress}>
                            <td>{item.ipAddress}</td>
                            <td>{item.findingCount.toLocaleString()}</td>
                            <td>
                                <button className="text-button" onClick={() => navigateComments({
                                    ip: item.ipAddress,
                                    application: null,
                                    appTag: null,
                                    page: 0
                                })}>View applications
                                </button>
                            </td>
                        </tr>)}</tbody>
                    </table>
                    {commentIps?.content.length === 0 && !loading &&
                        <p className="empty-state muted">No accessible IP addresses found.</p>}</div>
                <Pager page={commentIps} current={commentPage} setPage={setCommentPageAndUrl}
                    summary={commentIpSummary ? `${commentIpSummary.totalIps.toLocaleString()} total IPs · ${commentIpSummary.totalRecords.toLocaleString()} records` : undefined}/></>}
            {commentIp && !commentApplication && <><h3>Applications for {commentIp}</h3>
                <div className="history-table-wrap">
                    <table className="history-table">
                        <thead>
                        <tr>
                            <th>Application</th>
                            <th>Findings</th>
                            <th>Action</th>
                        </tr>
                        </thead>
                        <tbody>{commentApplications?.content.map(item => <tr key={item.applicationName}>
                            <td>{item.applicationName}</td>
                            <td>{item.findingCount.toLocaleString()}</td>
                            <td>
                                <button className="text-button" onClick={() => navigateComments({
                                    ip: commentIp,
                                    application: item.applicationName,
                                    appTag: null,
                                    page: 0
                                })}>Open pivot
                                </button>
                            </td>
                        </tr>)}</tbody>
                    </table>
                    {commentApplications?.content.length === 0 && !loading &&
                        <p className="empty-state muted">No applications found for this IP.</p>}</div>
                <Pager page={commentApplications} current={commentPage} setPage={setCommentPageAndUrl}/></>}
            {commentIp && commentApplication && !commentAppTag && <><h3>{commentApplication}</h3><p>Choose an AppTag to
                inspect its individual findings. Severity counts open the matching Data view.</p>
                <div className="history-table-wrap">
                    <table className="history-table pivot-table">
                        <thead>
                        <tr>
                            <th>AppTag / Finding</th>
                            <th>Critical</th>
                            <th>High</th>
                            <th>Medium</th>
                            <th>Low</th>
                            <th>Comments</th>
                            <th>Remediation</th>
                        </tr>
                        </thead>
                        <tbody>{groups?.content.map(g => <tr key={`${g.ipAddress}|${g.applicationName}|${g.appTag}`}>
                            <td>
                                <button className="text-button"
                                        onClick={() => openTagFindings(g)}>{g.appTag || '—'}</button>
                            </td>
                            {(['Critical', 'High', 'Medium', 'Low'] as const).map(level => {
                                const count = ({
                                    Critical: g.critical,
                                    High: g.high,
                                    Medium: g.medium,
                                    Low: g.low
                                })[level];
                                return <td key={level}>
                                    <button className="pivot-count" disabled={count === 0}
                                            aria-label={`Show ${count} ${level} findings for ${g.appTag}`}
                                            onClick={() => drillDown(g, level)}>{count}</button>
                                </td>;
                            })}
                            <td>
                                <div
                                    className={`pivot-comment-preview${g.latestCommentCarriedForward ? ' comment-carried-forward' : ''}`}>{g.commentCount > 0 ? <>
                                        <span>{g.latestCommentCarriedForward &&
                                            <small className="carried-forward-badge">Carried from previous report
                                                · </small>}{g.latestCommentPreview || 'Comment saved'}</span><small>{g.commentCount} comment{g.commentCount === 1 ? '' : 's'}</small><small>{g.latestCommentActorDisplayName || 'Unknown user'} · {g.latestCommentCreatedAt ? formatApplicationTimestamp(g.latestCommentCreatedAt) : 'Time unavailable'}</small></> :
                                    <span className="muted">No comment yet</span>}
                                    <button className="text-button"
                                            onClick={() => openTagFindings(g)}>{g.commentCount > 0 ? 'View / edit' : 'Add comment'}</button>
                                </div>
                            </td>
                            <td>
                                <div className="pivot-remediation-summary">
                                    <span>{g.remediationSummary || 'Not started'}</span>
                                    <button className="text-button" onClick={() => openTagFindings(g)}>Review findings /
                                        edit
                                    </button>
                                    {g.findingCount > 1 && <button className="text-button" type="button"
                                            onClick={() => openBulkUpdate(g, null, g.findingCount)}>Bulk update · {g.findingCount.toLocaleString()}</button>}
                                </div>
                            </td>
                        </tr>)}</tbody>
                    </table>
                    {groups?.content.length === 0 && !loading &&
                        <p className="empty-state muted">No findings found for this application.</p>}</div>
                <Pager page={groups} current={commentPage} setPage={setCommentPageAndUrl}/></>}
            {commentIp && commentApplication && commentAppTag && <><h3>Individual findings · {commentAppTag}</h3>
                <p>Comments are saved against this finding identity and will appear in its AppTag pivot.</p>
                <div className="history-table-wrap">
                    <table className="history-table">
                        <thead>
                        <tr>
                            <th>UID</th>
                            <th>Finding</th>
                            <th>Risk Rating</th>
                            <th>Comments</th>
                            <th>Remediation</th>
                            <th>Actions</th>
                        </tr>
                        </thead>
                        <tbody>{commentFindings?.content.map((finding, index) => <tr
                            key={finding.findingId || finding.sourceUid || index}>
                            <td>{finding.sourceUid || '—'}</td>
                            <td>{finding.displayName || finding.type || '—'}</td>
                            <td>{finding.riskRating || '—'}</td>
                            <td>
                                <div className="finding-comment-preview">{finding.latestCommentText ? <>
                                        <p>{finding.latestCommentText}</p>
                                        <small>{finding.latestCommentActorDisplayName || 'Unknown user'} · {finding.latestCommentCreatedAt ? formatApplicationTimestamp(finding.latestCommentCreatedAt) : 'Time unavailable'}</small></> :
                                    <span className="muted">No comment yet</span>}
                                    <button className="text-button" disabled={!finding.findingId || !finding.ipAddress || !finding.applicationName || !finding.appTag}
                                            onClick={() => void openComments(finding)}>{finding.latestCommentText ? 'View / edit comments' : 'Add comment'}</button>
                                </div>
                            </td>
                            <td>{finding.remediationAction ? finding.remediationAction.replace(/_/g, ' ') : 'Not started'}{finding.remediationDate &&
                                <small
                                    className="finding-remediation-date">Date: {finding.remediationDate}</small>}</td>
                            <td>
                                <div className="row-actions">
                                    <button disabled={!finding.findingId}
                                            onClick={() => openRemediationEditor(finding)}>Edit remediation
                                    </button>
                                    <button disabled={!finding.findingId}
                                            onClick={() => void showFindingHistory(finding)}>History
                                    </button>
                                    <button onClick={() => drillDown({
                                        ipAddress: commentIp,
                                        applicationName: commentApplication,
                                        appTag: commentAppTag,
                                        findingCount: 1,
                                        critical: 0,
                                        high: 0,
                                        medium: 0,
                                        low: 0,
                                        commentCount: 0,
                                        latestCommentPreview: null
                                    }, '')}>Open Data
                                    </button>
                                </div>
                            </td>
                        </tr>)}</tbody>
                    </table>
                    {commentFindings?.content.length === 0 && !loading &&
                        <p className="empty-state muted">No individual findings found for this AppTag.</p>}</div>
                <Pager page={commentFindings} current={commentPage} setPage={setCommentPageAndUrl}/></>}
        </div>}
        {tab === 'Data' && supportsData && <div className="report-card"><h3>Final mapped finding data</h3>
            {rows && <p>{rows.totalElements.toLocaleString()} matching {rows.totalElements === 1 ? 'finding' : 'findings'} · displaying one page at a time.</p>}
            {!appSec && supportsComments && filters.ip && filters.application && filters.appTag && filters.riskRating
                && (rows?.totalElements || 0) > 1 && <div className="data-bulk-actions">
                    <span>Bulk actions for this {filters.riskRating} risk group</span>
                    <button type="button" className="secondary-button" onClick={() => openBulkUpdate({
                        ipAddress: filters.ip,
                        applicationName: filters.application,
                        appTag: filters.appTag
                    }, filters.riskRating, rows?.totalElements || 0)}>Bulk update {rows?.totalElements.toLocaleString()} findings</button>
                </div>}
            <div className="history-table-wrap mapped-table-wrap" role="region"
                 aria-label="Finding data table. Scroll horizontally to view all columns." tabIndex={0}>
                <table className="history-table mapped-findings-table">
                    <thead>
                    <tr>{dataColumns.map(column => {
                        const field = SORTABLE_FIELDS[column];
                        const columnClass = column === 'IP Address' ? 'data-col-ip-address'
                            : column === 'Tu_AppName' ? 'data-col-application-name'
                                : `data-col-${column.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '')}`;
                        return <th key={column}
                                   className={`data-col ${columnClass}`}>{field ?
                            <button className="table-sort-button" onClick={() => {
                                const direction = sorting.sort === field && sorting.direction === 'asc' ? 'desc' : 'asc';
                                const next = {sort: field, direction};
                                setSorting(next);
                                setPage(0);
                                const params = new URLSearchParams(window.location.search);
                                params.set('sort', next.sort);
                                params.set('direction', next.direction);
                                window.history.replaceState({
                                    section: section.id,
                                    tab
                                }, '', `${window.location.pathname}?${params}`);
                            }}>{column}{sorting.sort === field ? (sorting.direction === 'asc' ? ' ▲' : ' ▼') : ''}</button> : column}</th>;
                    })}
                        <th>Remediation Status</th>
                        <th>Remediation Date</th>
                        <th>Actions</th>
                    </tr>
                    </thead>
                    <tbody>{rows?.content.map((f, i) => <tr
                        key={`${f.findingId || f.sourceUid}-${i}`}>{dataColumns.map(column => renderDataCell(f, i, column))}
                        <td>{f.remediationAction ? f.remediationAction.replace(/_/g, ' ') : 'Not started'}</td>
                        <td>{f.remediationDate || '—'}</td>
                        <td>
                            <div className="row-actions">
                                {supportsComments && <button disabled={!f.findingId}
                                        onClick={() => void openComments(f)}>{f.latestCommentText ? 'View / edit comments' : 'Add comment'}</button>}
                                <button disabled={!f.findingId} onClick={() => openRemediationEditor(f)}>Edit
                                    remediation
                                </button>
                                <button onClick={() => void showFindingHistory(f)}>History &amp; source fields</button>
                            </div>
                        </td>
                    </tr>)}</tbody>
                </table>
                {rows?.content.length === 0 && !loading &&
                    <p className="empty-state muted">No findings match the selected filters.</p>}</div>
            <Pager page={rows} current={page} setPage={setPage}/></div>}

        {modal === 'upload' && uploadModalMinimized && <button type="button" className="upload-modal-restore"
            onClick={() => setUploadModalMinimized(false)}>Upload dialog · {uploading ? `${progress}% uploaded` : 'Restore'}</button>}
        {modal === 'upload' && !uploadModalMinimized && admin && <div className="modal-backdrop" role="presentation" onMouseDown={e => {
            if (e.target === e.currentTarget && !uploading) setModal(null);
        }}>
            <div className="modal-card" role="dialog" aria-modal="true" aria-labelledby="upload-title">
                <div className="modal-heading"><h3 id="upload-title">Upload {section.name}</h3>
                    <button type="button" disabled={!uploading} onClick={() => setUploadModalMinimized(true)}
                            aria-label="Minimize upload dialog" title="Minimize">−</button>
                    <button disabled={uploading} onClick={() => setModal(null)} aria-label="Close">×</button>
                </div>
                <p>Maximum file size: 1 GiB.</p><p className="muted">Upload partial files throughout the day with this
                box unchecked. Partial files are staged and do not change findings. Check “Mark as Complete Report” only
                on the final file for this report date; the system combines its findings with staged partial files, then
                reconciles and closes findings absent from the combined report. Reports must be uploaded in report-date
                order.</p>
                <div className={`drop-zone${dragging ? ' is-dragging' : ''}`} onDragEnter={e => {
                    e.preventDefault();
                    setDragging(true);
                }} onDragOver={e => e.preventDefault()} onDragLeave={e => {
                    if (!e.currentTarget.contains(e.relatedTarget as Node)) setDragging(false);
                }} onDrop={dropFile}><input ref={fileInput} type="file" accept=".csv,.xls,.xlsx" hidden
                                            disabled={uploading} onChange={e => {
                    void submitFile(e.target.files?.[0]);
                    e.target.value = '';
                }}/><label className="upload-date-field">Report date (required)<input type="date" required
                                                                                      max={localDateInputValue()}
                                                                                      value={reportDate}
                                                                                      onChange={e => setReportDate(e.target.value)}/></label><label
                    className="upload-complete-field"><input type="checkbox" checked={isCompleteReport}
                                                             disabled={uploading}
                                                             onChange={e => setIsCompleteReport(e.target.checked)}/>
                    <span><strong>Mark as Complete Report</strong><small>Check only for the final file for this date.</small></span></label><strong>Drop
                    a file here</strong><span>or</span>
                    <button className="primary-button"
                            disabled={uploading || !reportDate || reportDate > localDateInputValue()}
                            onClick={() => fileInput.current?.click()}>{uploading ? 'Uploading…' : 'Choose file'}</button>
                    {uploading && <>
                        <progress max="100" value={progress}/>
                        <span>File transfer · {progress}%</span>
                        {progress < 100 ? <button type="button" onClick={()=>{if(window.confirm('Stop this file transfer?'))transfer.current?.abort()}}>Cancel upload</button> : <span>Waiting for the batch ID…</span>}</>}
                    {importProgress && <UploadProgressSection progress={importProgress}/>}</div>
            </div>
        </div>}
        {modal === 'history' && admin && <div className="modal-backdrop" role="presentation" onMouseDown={e => {
            if (e.target === e.currentTarget) setModal(null);
        }}>
            <div className="modal-card modal-wide" role="dialog" aria-modal="true">
                {error && <p className="inline-error" role="alert">{error}</p>}<div className="modal-heading"><h3>Import history · {section.name}</h3>
                    <button onClick={() => setModal(null)} aria-label="Close">×</button>
                </div>
                {active && <p className="active-import-summary">
                    <b>Active:</b> {active.originalFilename} · {active.acceptedRows.toLocaleString()} records</p>}<label
                className="history-complete-filter"><input type="checkbox" checked={showCompleteReportsOnly}
                                                           onChange={e => {
                                                                                                                               setHistoryPage(0);
                                                                setShowCompleteReportsOnly(e.target.checked);
                                                           }}/> Show only complete reports</label>
                <div className="history-table-wrap">
                    <table className="history-table">
                        <thead>
                        <tr>
                            <th>File</th>
                            <th>Report date</th>
                            <th>Uploaded</th>
                            <th>Status</th>
                            <th>Rows</th>
                            <th>Accepted</th>
                            <th>Rejected</th>
                            <th>Report</th>
                            <th>Action</th>
                        </tr>
                        </thead>
                        <tbody>{history?.content.map(b => <React.Fragment key={b.id}>
                            <tr>
                                <td>{b.originalFilename}</td>
                                <td>{b.reportDate || '—'}</td>
                                <td>{formatApplicationTimestamp(b.createdAt)}</td>
                                <td>{b.status}</td>
                                <td>{b.totalRows}</td>
                                <td>{b.acceptedRows}</td>
                                <td>{b.rejectedRows}</td>
                                <td><span
                                    title={b.status === 'STAGED_PARTIAL' ? 'Partial upload staged. Final reconciliation is pending a complete report.' : undefined}
                                    className={`import-type-badge ${b.completeSnapshot ? 'complete' : 'partial'}`}>{b.completeSnapshot ? (b.multiPart ? 'Complete (Multi-part)' : 'Complete') : b.status === 'MERGED' ? 'Merged partial' : b.status === 'STAGED_PARTIAL' ? 'Partial' : 'Partial'}</span>
                                </td>
                                <td>
                                    <button type="button" className="text-button"
                                            onClick={() => void showBatchDetail(b.id)}>Stage details
                                    </button>
                                    {b.status==='STAGED_PARTIAL' && <button className="text-button" onClick={()=>void batchAction(b.id,'finalize')}>Finalize date</button>}
                                    {b.active && b.rollbackAvailable && !importProgress?.processing && <button className="text-button" onClick={()=>void batchAction(b.id,'rollback')}>Roll back</button>}
                                    {['RECEIVED','VALIDATING','STAGING','ENRICHING','RECONCILING','STAGED_PARTIAL'].includes(b.status) &&
                                        <button className="text-button" onClick={()=>void batchAction(b.id,'cancel')}>{b.status==='STAGED_PARTIAL'?'Remove partial':'Cancel import'}</button>}
                                    {b.status === 'RECONCILING' && b.errorMessage &&
                                        <button type='button' disabled={resumingBatchId !== null}
                                                onClick={() => void retryReconciliation(b.id)}>{resumingBatchId === b.id ? 'Resuming…' : 'Resume reconciliation'}</button>}
                                    {b.status === 'REVIEW_REQUIRED' && <>
                                        {b.snapshotReview && <div className="impact-summary">
                                            <strong>{b.snapshotReview.proposedClosures} proposed closures</strong>
                                            <span>{b.snapshotReview.previousOpenFindings} previously open · {b.snapshotReview.candidateRows} incoming rows</span>
                                            <span>{b.snapshotReview.additions} new · {b.snapshotReview.reopened} reopened · {b.snapshotReview.ambiguous} ambiguous rows</span>
                                            {!!b.snapshotReview.identityConflicts && <strong role="alert">{b.snapshotReview.identityConflicts} identity conflicts. Verify source row {b.snapshotReview.firstConflictRow} before approval.</strong>}
                                        </div>}
                                        <button type="button" className="primary-button" onClick={async () => {
                                            const reason = await askReason('Approve this snapshot and apply the reviewed changes?');
                                            if (!reason?.trim()) return;
                                            try {
                                                await request(reportApiPath(section.id, `imports/${b.id}/snapshot-review/approve`), { method: 'POST', body: JSON.stringify({ reason: reason.trim() }) });
                                                track(b.id); setNotice('Snapshot approved and queued for enrichment.');
                                                await loadImports();
                                            } catch (err: unknown) { setError(message(err)); }
                                        }}>Approve Snapshot</button>
                                        <button type="button" className="secondary-button" onClick={async () => {
                                            const reason = await askReason('Reject this snapshot and discard the staged rows?');
                                            if (!reason?.trim()) return;
                                            try {
                                                await request(reportApiPath(section.id, `imports/${b.id}/snapshot-review/reject`), { method: 'POST', body: JSON.stringify({ reason: reason.trim() }) });
                                                track(b.id); setNotice('Snapshot rejected and staged rows discarded.');
                                                await loadImports();
                                            } catch (err: unknown) { setError(message(err)); }
                                        }}>Reject Snapshot</button>
                                    </>}
                                </td>
                            </tr>
                            {batchDetail?.id === b.id && <tr>
                                <td colSpan={9}>
                                    <div className="stage-details-container">
                                        <div className="stage-details-header">
                                            <strong>{batchDetail.contentType || batchDetail.fileExtension} · {(batchDetail.fileSizeBytes / 1024).toFixed(1)} KB
                                                · {batchDetail.rowsDone} rows processed</strong>
                                            <button type="button" className="text-button"
                                                    onClick={() => setBatchDetail(null)} aria-label="Close">Close
                                            </button>
                                        </div>
                                        {batchDetail.diagnostics &&
                                            <p>{batchDetail.diagnostics}</p>}{batchDetail.errorDetails &&
                                        <p role="alert">{batchDetail.errorDetails}</p>}
                                        <div className="history-table-wrap">
                                            <table className="history-table">
                                                <thead>
                                                <tr>
                                                    <th>Stage</th>
                                                    <th>Status</th>
                                                    <th>Started</th>
                                                    <th>Completed</th>
                                                    <th>Duration</th>
                                                    <th>Details</th>
                                                    <th>Actions</th>
                                                </tr>
                                                </thead>
                                                <tbody>{batchDetail.stages.map((stage, index) => <tr
                                                    key={`${stage.stage}-${index}`}>
                                                    <td>{stage.stage}</td>
                                                    <td>{stage.status}</td>
                                                    <td>{stage.startedAt ? formatApplicationTimestamp(stage.startedAt) : '—'}</td>
                                                    <td>{stage.completedAt ? formatApplicationTimestamp(stage.completedAt) : '—'}</td>
                                                    <td>{stage.durationMs.toLocaleString()} ms</td>
                                                    <td>{stage.details || '—'}</td>
                                                    <td>{(stage.stage === 'RECONCILING' && stage.status === 'PENDING' && b.status === 'RECONCILING') &&
                                                        <button type="button" className="secondary-button"
                                                                disabled={resumingBatchId !== null}
                                                                onClick={() => void retryReconciliation(b.id)}>{resumingBatchId === b.id ? 'Continuing…' : 'Continue'}</button>}</td>
                                                </tr>)}</tbody>
                                            </table>
                                        </div>
                                    </div>
                                </td>
                            </tr>}</React.Fragment>)}</tbody>
                    </table>
                </div>
                <Pager page={history} current={historyPage} setPage={setHistoryPage}/></div>
        </div>}
        {bulkRemediationTarget && <div className="modal-backdrop" role="presentation">
            <div className="modal-card" role="dialog" aria-modal="true">
                <div className="modal-heading"><h3>Bulk update
                    · {bulkRemediationTarget.appTag}{bulkRemediationTarget.riskRating ? ` · ${bulkRemediationTarget.riskRating}` : ' · All risk ratings'}</h3>
                    <button onClick={() => setBulkRemediationTarget(null)} aria-label="Close">×</button>
                </div>
                <p>Applies to {bulkRemediationTarget.findingCount.toLocaleString()} open findings matching this IP,
                    application, and AppTag{bulkRemediationTarget.riskRating ? ` at ${bulkRemediationTarget.riskRating} risk` : ' across all risk ratings'}. Dates with comments can be applied to mixed remediation
                    states; status changes require the findings to share the same current state.</p>
                <label>Remediation action (required)<select required value={bulkRemediationAction}
                                                              onChange={e => {
                                                                  setBulkRemediationAction(e.target.value);
                                                                  setBulkRemediationDate('');
                                                              }}>
                <option value="">Choose an action</option>
                {remediationActionsForRole(admin).map(option => <option key={option.value}
                                                                        value={option.value}>{option.label}</option>)}
            </select></label>{bulkRemediationAction === 'REMEDIATION_DATE' &&
                <label>Remediation date<input type="date" required min={snapshotDates("", "").today} value={bulkRemediationDate}
                                              onChange={e => setBulkRemediationDate(e.target.value)}/></label>}<label>Comment
                (required)<textarea required rows={3} maxLength={10000} value={bulkRemediationComment}
                                    onChange={e => setBulkRemediationComment(e.target.value)}/></label>
                <div className="row-actions">
                    <button className="primary-button"
                            disabled={(!bulkRemediationAction || !bulkRemediationComment.trim())
                                || (Boolean(bulkRemediationAction) && !canSaveRemediation(bulkRemediationAction, bulkRemediationDate))}
                            onClick={() => void saveBulkRemediation()}>Apply to {bulkRemediationTarget.findingCount.toLocaleString()} findings
                    </button>
                    <button onClick={() => setBulkRemediationTarget(null)}>Cancel</button>
                </div>
            </div>
        </div>} {selectedRemediationFinding && <div className="modal-backdrop" role="presentation">
        <div className="modal-card" role="dialog" aria-modal="true">
            <div className="modal-heading"><h3>Remediation
                · {selectedRemediationFinding.sourceUid || selectedRemediationFinding.displayName || "Finding"}</h3>
                <button onClick={() => setSelectedRemediationFinding(null)} aria-label="Close">×</button>
            </div>
            {error && <p role="alert" className="inline-error">{error}</p>}
            <label>Required comment<textarea required value={remediationNote} maxLength={10000} onChange={e=>setRemediationNote(e.target.value)}/></label>
            <p>Select one action. The authenticated user and save time are recorded in the finding history.</p>
            <fieldset className="remediation-action-picker">
                <legend>Remediation action</legend>
                {remediationActionsForRole(admin).map(option => <label key={option.value}><input type="radio"
                                                                                                 name="remediation-action"
                                                                                                 value={option.value}
                                                                                                 checked={remediationAction === option.value}
                                                                                                 onChange={e => setRemediationAction(e.target.value)}/> {option.label}
                </label>)}</fieldset>
            {remediationAction === 'REMEDIATION_DATE' &&
                <label>Remediation date<input type="date" required min={snapshotDates("", "").today} value={remediationDate}
                                              onChange={e => setRemediationDate(e.target.value)}/></label>}
            <div className="row-actions">
                <button className="primary-button" disabled={!remediationNote.trim() || !canSaveRemediation(remediationAction, remediationDate)}
                        onClick={() => void saveRemediation()}>Save remediation
                </button>
                <button onClick={() => setSelectedRemediationFinding(null)}>Cancel</button>
            </div>
        </div>
    </div>}
        {selectedCommentFinding && <div className="modal-backdrop" role="presentation">
            <div className="modal-card modal-wide" role="dialog" aria-modal="true">
                <div className="modal-heading"><h3>Comments
                    · {selectedCommentFinding.sourceUid || selectedCommentFinding.displayName}</h3>
                    <button onClick={() => {
                        setSelectedCommentFinding(null);
                        setEditingCommentId(null);
                        setCommentRevisions([]);
                        setRevisionCommentId(null);
                    }} aria-label="Close">×
                    </button>
                </div>
                <p>{appSec?selectedCommentFinding.sourceUid:[selectedCommentFinding.ipAddress,selectedCommentFinding.applicationName,selectedCommentFinding.appTag].join(' · ')}</p>
                <div
                    className="comment-list">{comments?.content.filter(c => c.findingId === selectedCommentFinding.findingId).map(c =>
                    <article key={c.id}
                             className={c.carriedForward ? 'comment-carried-forward' : undefined}>{c.carriedForward &&
                        <span className="carried-forward-badge">Carried from previous report</span>}<p>{c.text}</p>
                        <small>{c.actorDisplayName || c.actorUserId} · {formatApplicationTimestamp(c.createdAt)}{c.updatedAt ? ` · Edited ${formatApplicationTimestamp(c.updatedAt)}` : ''}</small>
                        <div className="row-actions">
                            {c.canEdit && <button onClick={() => {
                                setEditingCommentId(c.id);
                                setCommentText(c.text);
                            }}>Edit</button>}
                            <button onClick={() => void loadCommentHistory(c.id)}>Revision history</button>
                            {c.canDelete && <button onClick={() => void deleteComment(c.id)}>Delete</button>}
                        </div>
                        {revisionCommentId === c.id &&
                            <div className="comment-revisions"><b>Revision history</b>{commentRevisions.map(revision =>
                                <div key={revision.id}><b>v{revision.revisionNumber} · {revision.eventType}</b>
                                    <p>{revision.text}</p>
                                    <small>{revision.actorDisplayName || revision.actorUserId} · {formatApplicationTimestamp(revision.createdAt)}</small>
                                </div>)}</div>}</article>)}</div>
                {comments && comments.totalPages>1 && <div className="pagination-row">
                    <button disabled={!notePage} onClick={()=>void getNotes(selectedCommentFinding.findingId!,notePage-1)}>Previous</button>
                    <span>{notePage+1} / {comments.totalPages}</span>
                    <button disabled={comments.last} onClick={()=>void getNotes(selectedCommentFinding.findingId!,notePage+1)}>Next</button>
                </div>}
                {!comments && (noteError ? <p role="alert">{noteError}</p> : <p role="status">Loading comments…</p>)}
                {comments && (comments.content.every(c => c.findingId !== selectedCommentFinding.findingId)) &&
                    <p className="muted">No comment yet for this finding.</p>}
                {editingCommentId && <textarea rows={4} maxLength={10000} value={commentText}
                    onChange={e => setCommentText(e.target.value)} placeholder="Edit this comment"/>}
                <div className="row-actions">
                    {editingCommentId ? <button className="primary-button" disabled={!commentText.trim() || savingComment}
                        onClick={() => void saveCommentEdit()}>{savingComment ? 'Saving...' : 'Save changes'}</button>
                        : <button className="primary-button" onClick={() => void openRemediationEditor(selectedCommentFinding)}>
                            Add comment with remediation</button>}
                    {editingCommentId && <button onClick={() => {
                        setEditingCommentId(null);
                        setCommentText('');
                    }}>Cancel edit</button>}</div>
            </div>
        </div>}
        {selectedFinding && <div className="modal-backdrop" role="presentation">
            <div className="modal-card modal-wide" role="dialog" aria-modal="true">
                <div className="modal-heading"><h3>Finding history
                    · {selectedFinding.sourceValues?.['Record Id'] || selectedFinding.sourceUid || selectedFinding.displayName}</h3>
                    <button onClick={() => setSelectedFinding(null)} aria-label="Close">×</button>
                </div>
                {selectedFinding.sourceValues && <details key={selectedFinding.findingId || selectedFinding.sourceUid}>
                    <summary>Source fields from the latest scan</summary>
                    <div className="history-table-wrap">
                        <table className="history-table">
                            <thead><tr><th>Field</th><th>Value</th></tr></thead>
                            <tbody>{Object.entries(selectedFinding.sourceValues).map(([field, value]) =>
                                <tr key={field}><th scope="row">{field}</th>
                                    <td style={{whiteSpace: 'pre-wrap', overflowWrap: 'anywhere'}}>{value || '—'}</td>
                                </tr>)}</tbody>
                        </table>
                    </div>
                </details>}
                <div className="history-timeline">{findingHistory.map((h, i) => <article key={`${h.kind}-${h.at}-${i}`}>
                    <b>{h.kind}: {h.action}</b><span>{formatApplicationTimestamp(h.at)} · {h.actorDisplayName || h.actorUserId || 'System'} {h.status ? `· ${h.status}` : ''}</span>
                    <p>{h.detail}</p></article>)}</div></div>
        </div>}
    </section>;
};

function Pager({page, current, setPage, summary}: {
    page: Page<unknown> | null;
    current: number;
    setPage: React.Dispatch<React.SetStateAction<number>>
    summary?: string
}) {
    if (!page) return null;
    const pageLabel = `Page ${page.pageNumber + 1} of ${Math.max(1, page.totalPages)}`;
    return <div className="pagination-row"><span>{summary ? `${pageLabel} · ${summary}` : `${page.totalElements.toLocaleString()} records`}</span>
        <div>
            <button disabled={current <= 0} onClick={() => setPage(p => Math.max(0, p - 1))}>Previous</button>
            {!summary && <span>{pageLabel}</span>}
            <button disabled={page.last} onClick={() => setPage(p => p + 1)}>Next</button>
        </div>
    </div>;
}
