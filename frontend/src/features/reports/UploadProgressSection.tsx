import type { ImportProgress } from './useImportProgress';

export function UploadProgressSection({ progress }: { progress: ImportProgress | null }) {
  if (!progress) return null;
  const percent = progress.stagePercent ?? (progress.rowsTotal > 0
    ? Math.min(100, Math.round(progress.rowsProcessed * 100 / progress.rowsTotal)) : null);
  return <section className="upload-progress-section" aria-label="Report import progress">
    <div className="upload-progress-heading"><div><strong>{progress.originalFilename}</strong><span>{progress.currentStage.replace(/_/g, ' ')} · {progress.status}</span></div></div>
    <p>{progress.message}</p>{percent !== null && <progress max={100} value={percent} aria-label={`${percent}% complete`} />}
      <div className="upload-progress-meta">{progress.rowsTotal > 0 && <span>{progress.rowsProcessed.toLocaleString()} / {progress.rowsTotal.toLocaleString()} rows</span>}
        {progress.resolvedFindings > 0 && <span>{progress.resolvedFindings.toLocaleString()} findings resolved</span>}
        {percent !== null && <span>{percent}%</span>}</div>
  </section>;
}
