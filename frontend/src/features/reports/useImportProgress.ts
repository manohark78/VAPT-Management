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
          const isObservedBatch = activeBatchId.current === next.batchId;
          const isNewUnobservedCompletion = hasPolled.current && activeBatchId.current === null
            && lastFinishedBatchId.current !== next.batchId;
          if (isObservedBatch || isNewUnobservedCompletion) setCompletionRevision(value => value + 1);
          lastFinishedBatchId.current = next.batchId;
          activeBatchId.current = null;
          setProgress(null);
        } else {
          if (next) activeBatchId.current = next.batchId;
          else activeBatchId.current = null;
          setProgress(next);
        }
        hasPolled.current = true;
        setPollRevision(value => value + 1);
      } catch {
        // Polling is opportunistic; a transient failure should not hide the last known status.
      } finally {
        if (!stopped) timer = window.setTimeout(poll, POLL_INTERVAL_MS);
      }
    };

    void poll();
    return () => {
      stopped = true;
      if (timer !== undefined) window.clearTimeout(timer);
      controller?.abort();
    };
  }, [enabled, reportType]);

  return { progress, pollRevision, completionRevision };
}
