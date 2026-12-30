import {snapshotDates} from './snapshotDates';
import {useEffect, useState, type FormEvent} from 'react';
import {request, type ApiResponse} from '../../api/httpClient';
import {reportApiPath} from './reportApi';

interface Task {
    findingId: string;
    identityKey: string;
    application?: string;
    cm5?: string;
    reopenEventId: string;
    reopenedAt: string;
    id?: string;
    status: 'REQUIRED' | 'PENDING' | 'REJECTED';
    narrative?: string;
    reviewNote?: string;
    canReview: boolean;
    overrideRequired: boolean;
}

const date = new Intl.DateTimeFormat('en-IN', {timeZone: 'Asia/Kolkata', dateStyle: 'medium', timeStyle: 'short'});

function TaskForm({task, reload}: {task: Task; reload: () => void}) {
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');
    const pending = task.status === 'PENDING';
    const endpoint = '/api/findings/' + task.findingId + '/rca';

    async function save(event: FormEvent<HTMLFormElement>) {
        event.preventDefault();
        const values = new FormData(event.currentTarget);
        const approve = values.get('decision') === 'approve';
        const note = String(values.get('note') || '').trim();
        if (pending && (!approve || task.overrideRequired) && !note) {
            setError('Please explain the rejection or administrator override.');
            return;
        }
        const payload = pending ? {approve, note} : {
            reopenEventId: task.reopenEventId, cause: values.get('cause'),
            correction: values.get('correction'), prevention: values.get('prevention'), targetDate: values.get('targetDate')
        };
        setBusy(true);
        setError('');
        try {
            await request(pending ? endpoint + '/' + task.id + '/review' : endpoint,
                {method: 'POST', body: JSON.stringify(payload)});
            reload();
        } catch (e) {
            setError(e instanceof Error ? e.message : 'Unable to save the RCA. Refresh and try again.');
        } finally {
            setBusy(false);
        }
    }

    return <details className="report-card">
        <summary>{task.identityKey} · {task.application || 'Unidentified'} · Reopened {date.format(new Date(task.reopenedAt))} IST · {task.status}</summary>
        <p>CM5 · {task.cm5 || 'Unidentified'}</p>
        {task.narrative && <p style={{whiteSpace: 'pre-wrap', overflowWrap: 'anywhere'}}>{task.narrative}</p>}
        {task.reviewNote && <p>Review note · {task.reviewNote}</p>}
        {pending && !task.canReview ? <p>Waiting for independent CM5 review.</p> :
            <form onSubmit={save}>
                <fieldset disabled={busy} style={{border: 0, display: 'grid', gap: 12, padding: 0}}>
                    {pending ? <>
                        {task.overrideRequired && <strong>Administrator override requires a reason.</strong>}
                        <label>Decision <select name="decision" required defaultValue="">
                            <option value="" disabled>Choose a decision</option>
                            <option value="approve">Approve</option><option value="reject">Return for correction</option>
                        </select></label>
                        <label>Review note<textarea name="note" maxLength={1000} required={task.overrideRequired}/></label>
                    </> : <>
                        <label>Root cause<textarea name="cause" maxLength={3900} required/></label>
                        <label>Corrective action<textarea name="correction" maxLength={2900} required/></label>
                        <label>How will you prevent another recurrence?<textarea name="prevention" maxLength={2900} required/></label>
                        <label>Target date <input type="date" name="targetDate" required min={snapshotDates("", "").today}/></label>
                    </>}
                    {error && <p role="alert">{error}</p>}
                    <button className="primary-button">{busy ? 'Saving…' : pending ? 'Record decision' : 'Submit RCA for CM5 review'}</button>
                </fieldset>
            </form>}
    </details>;
}

export function RcaQueue({section}: {section: string}) {
    return <SectionQueue key={section} section={section}/>;
}

function SectionQueue({section}: {section: string}) {
    const [open, setOpen] = useState(false);
    const [reviewOnly, setReviewOnly] = useState(false);
    const [page, setPage] = useState(0);
    const [revision, setRevision] = useState(0);
    const [tasks, setTasks] = useState<Task[]>();
    const [error, setError] = useState('');
    const reload = () => setRevision(n => n + 1);
    useEffect(() => {
        if (!open) return;
        const controller = new AbortController();
        setTasks(undefined);
        setError('');
        const url = reportApiPath(section, 'rca-queue') + '?page=' + page + '&reviewOnly=' + reviewOnly;
        request<ApiResponse<Task[]>>(url, {signal: controller.signal})
            .then(res => {
                if (!controller.signal.aborted) {
                    if (!res.data?.length && page > 0) setPage(page - 1);
                    else setTasks(res.data ?? []);
                }
            })
            .catch(e => {if (!controller.signal.aborted) setError(e.message || 'Unable to load RCAs.');});
        return () => controller.abort();
    }, [open, page, revision, section, reviewOnly]);
    return <details className="report-card" onToggle={e => setOpen(e.currentTarget.open)}>
        <summary>Required RCA and CM5 reviews</summary>
        <p>Each repeat finding needs its own approved root cause analysis, even after closure.</p>
        <div className="report-actions">
            <label><input type="checkbox" checked={reviewOnly} onChange={e => {setReviewOnly(e.target.checked); setPage(0);}}/> Awaiting my CM5 review</label>
            <button type="button" className="secondary-button" onClick={reload}>Refresh</button>
        </div>
        {error ? <p role="alert">{error}</p> : !tasks ? <p>Loading…</p> : tasks.length === 0 ?
            <p>No outstanding tasks in this view.</p> :
            tasks.slice(0, 25).map(task => <TaskForm key={task.reopenEventId} task={task} reload={reload}/>)}
        {tasks && (tasks.length > 25 || page > 0) && <div className="report-actions">
            <button type="button" disabled={!page} onClick={() => setPage(page - 1)}>Previous</button>
            <span>Page {page + 1}</span>
            <button type="button" disabled={tasks.length <= 25} onClick={() => setPage(page + 1)}>Next</button>
        </div>}
    </details>;
}
