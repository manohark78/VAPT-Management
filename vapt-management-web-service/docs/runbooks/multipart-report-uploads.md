# Multi-part report uploads

## Operator workflow

1. Select the report date in the report upload dialog.
2. Upload each partial extract with **Mark as Complete Report** unchecked. These uploads are parsed and staged as `STAGED_PARTIAL`; they do not run enrichment, reconciliation, or change dashboard findings.
3. Upload the final extract for the same date with **Mark as Complete Report** checked. The service assembles accepted rows from all staged partial uploads for that report type and date with the final file, then runs the regular enrichment and reconciliation pipeline once.
4. If every file was already uploaded unchecked, use **History → Finalize date** on a staged file. The earliest retained file becomes the complete batch. Check all staged files first and remove incorrect parts. Finalizing a single file also works.
5. If the status is REVIEW_REQUIRED, inspect proposed closures, additions, reopens and ambiguous identities. Check the source coverage before deciding. By default any closure for fewer than 100 open findings, a drop of at least 30%, at least 50 proposed closures or an ambiguous identity triggers review.
6. Verify the committed date and row counts. The other source files become MERGED. Processing continues in the background when the dialog is closed.

The checked final file takes precedence for identities it contains. Otherwise the earliest partial wins. Duplicates in the same source are treated as ambiguous. Review them before publication. A checked final snapshot can close identities missing from the combined report.

Only one upload may be processing per report section at a time. A partial upload cannot be submitted after a complete report exists for that date, and a second complete report for the same date is rejected. Dates older than the latest committed report remain blocked because historical replay is not supported. Failed complete processing leaves partial uploads staged so an administrator can submit a replacement complete file. Reconciliation failures can be resumed from Import history; successful resume also consumes the staged partials.

## Cancel or recover

- During transfer, use **Cancel upload**. After acceptance use **Cancel import** in History. Cancellation stops unpublished work at a transaction boundary. If a job has already committed, check the active date and the rollback option.
- To correct staged inputs, cancel any running finalization first and choose **Remove partial** for the incorrect file. If the earliest partial was converted to a complete batch and then cancelled or failed, upload that source again if still needed.
- For an incorrect publication, choose **Roll back** on the active report and record the reason. One recovery point is available per section for reports published with V14. Rolling back the first publication leaves no active version. To replace a rolled-back multipart report, submit all needed files again. Check any comments and remediation updates made since publication separately.
- For CMDB, cancel a draft or processing job from the dataset history. A stalled job can be cancelled after a restart. For an incorrect active dataset, activate a previous READY version. Existing report lineage continues to reference its original mapping.

## Troubleshooting

- **A partial is stuck in `STAGED_PARTIAL`:** this is expected until the final report is uploaded. Confirm the report date and report type, then submit a final file or select Finalize date.
- **The final upload says another upload is in progress:** wait for the current upload to finish before retrying.
- **A date is already complete:** submit a new report date. The application permits only one committed complete snapshot per report type and date.
- **The final report fails before reconciliation:** the final upload is marked failed; staged partial rows remain available. Fix the file/problem and upload another complete report for the same date.
- **Reconciliation is paused:** use Resume reconciliation in Import history. Once committed, the associated partials move to `MERGED`.

## Data and chart behavior

The final complete batch owns the combined stage rows, enrichment lineage, presence records, and reconciliation metrics. Its diagnostics list the partial batch IDs and the number of partial rows appended. This keeps existing single-batch reconciliation semantics and makes one committed complete batch the single timeline point for a report date. Partial uploads are excluded from committed-version comparisons until they are merged.
