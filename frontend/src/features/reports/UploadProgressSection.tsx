import type { ImportProgress } from './useImportProgress';

export function UploadProgressSection({ progress }: { progress: ImportProgress | null }) {
  if (!progress) return null;
  const elapsed = progress.startedAt && progress.processing
    ? Math.max(0, Math.floor((Date.now() - Date.parse(progress.startedAt)) / 1000)) : null;
  const percent = progress.processing ? progress.stagePercent : null;
  return <section className="upload-progress-section" aria-label="Report import progress">
    <div className="upload-progress-heading"><div><strong>{progress.originalFilename}</strong><span>{progress.currentStage.replace(/_/g, ' ')}</span></div></div>
    <p>{progress.message}</p>{progress.processing && <progress max={100} value={percent ?? undefined} aria-label={progress.currentStage} />}
      <div className="upload-progress-meta">{progress.currentStage !== 'STAGING' && progress.rowsTotal > 0 && <span>{progress.rowsProcessed.toLocaleString()} / {progress.rowsTotal.toLocaleString()} rows</span>}
        {progress.currentStage === 'STAGING' && <span>{progress.rowsProcessed.toLocaleString()} rows read</span>}
        {progress.resolvedFindings > 0 && <span>{progress.resolvedFindings.toLocaleString()} findings resolved</span>}
        {percent !== null && <span>{percent}%</span>}
        {elapsed !== null && Number.isFinite(elapsed) && <span>Elapsed {Math.floor(elapsed / 60)}m {elapsed % 60}s</span>}</div>
  </section>;
}
