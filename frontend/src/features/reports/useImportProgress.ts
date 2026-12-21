import { useEffect, useRef, useState } from 'react';
import { ApiResponse, request } from '../../api/httpClient';
import { reportApiPath } from './reportApi';

export interface ImportProgress {
  batchId: string;
  originalFilename: string;
  reportDate: string | null;
  status: string;
  currentStage: string;
  processing: boolean;
  message: string;
  rowsProcessed: number;
  rowsTotal: number;
  resolvedFindings: number;
  stagePercent: number | null;
  startedAt: string | null;
  completedAt: string | null;
}

const POLL_INTERVAL_MS = 1500;

export function useImportProgress(reportType: string, enabled: boolean) {
  const [progress, setProgress] = useState<ImportProgress | null>(null);
  const [pollRevision, setPollRevision] = useState(0);
  const [completionRevision, setCompletionRevision] = useState(0);
  const activeBatchId = useRef<string | null>(null);
  const lastFinishedBatchId = useRef<string | null>(null);
  const hasPolled = useRef(false);
  const refreshRef = useRef<() => void>(() => undefined);

  useEffect(() => {
    setProgress(null);
    activeBatchId.current = null;
    lastFinishedBatchId.current = null;
    hasPolled.current = false;
    if (!enabled) return;
    let stopped = false;
    let timer: number | undefined;
    let controller: AbortController | undefined;
    const poll = async () => {
      controller = new AbortController();
      try {
        const response = await request<ApiResponse<ImportProgress | null>>(
          reportApiPath(reportType, 'imports/progress'), { signal: controller.signal });
        if (stopped) return;
        const next = response.data || null;
        const finished = next && ['COMMITTED', 'FAILED', 'CANCELLED'].includes(next.status);
        if (finished) {
          if (window.localStorage.getItem('vapt:active-import-report') === reportType)
            window.localStorage.removeItem('vapt:active-import-report');
          const isObservedBatch = activeBatchId.current === next.batchId;
          const isNewUnobservedCompletion = hasPolled.current && activeBatchId.current === null
            && lastFinishedBatchId.current !== next.batchId;
          if (isObservedBatch || isNewUnobservedCompletion) setCompletionRevision(value => value + 1);
          lastFinishedBatchId.current = next.batchId;
          activeBatchId.current = null;
          setProgress(null);
        } else {
          if (next) activeBatchId.current = next.batchId;
          else if (activeBatchId.current !== 'pending') activeBatchId.current = null;
          setProgress(next);
        }
        hasPolled.current = true;
        setPollRevision(value => value + 1);
      } catch {
        // Polling is opportunistic; a transient failure should not hide the last known status.
      } finally {
        if (!stopped && progressShouldPoll()) timer = window.setTimeout(poll, POLL_INTERVAL_MS);
      }
    };

    const progressShouldPoll = () => activeBatchId.current !== null;
    refreshRef.current = () => { if (!stopped) void poll(); };
    const onImportStarted = (event: Event) => {
      const startedFor = (event as CustomEvent<{ reportType?: string }>).detail?.reportType;
      if (startedFor !== reportType) return;
      activeBatchId.current = 'pending';
      void poll();
    };
    const onImportFinished = (event: Event) => {
      const finishedFor = (event as CustomEvent<{ reportType?: string }>).detail?.reportType;
      if (finishedFor !== reportType) return;
      const committed = (event as CustomEvent<{ committed?: boolean }>).detail?.committed === true;
      activeBatchId.current = null;
      setProgress(null);
      if (window.localStorage.getItem('vapt:active-import-report') === reportType)
        window.localStorage.removeItem('vapt:active-import-report');
      if (timer !== undefined) window.clearTimeout(timer);
      if (committed) setCompletionRevision(value => value + 1);
    };
    window.addEventListener('vapt:import-started', onImportStarted);
    window.addEventListener('vapt:import-finished', onImportFinished);

    void poll();
    return () => {
      stopped = true;
      window.removeEventListener('vapt:import-started', onImportStarted);
      window.removeEventListener('vapt:import-finished', onImportFinished);
      if (timer !== undefined) window.clearTimeout(timer);
      controller?.abort();
    };
  }, [enabled, reportType]);

  return { progress, pollRevision, completionRevision, refresh: () => refreshRef.current() };
}
