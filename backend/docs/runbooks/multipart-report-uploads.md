# Multi-part report uploads

## Operator workflow

1. Select the report date in the report upload dialog.
2. Upload each partial extract with **Mark as Complete Report** unchecked. These uploads are parsed and staged as `STAGED_PARTIAL`; they do not run enrichment, reconciliation, or change dashboard findings.
3. Upload the final extract for the same date with **Mark as Complete Report** checked. The service assembles accepted rows from all staged partial uploads for that report type and date with the final file, then runs the regular enrichment and reconciliation pipeline once.
4. Review the committed complete batch in Import history. It is marked **Complete** or **Complete (Multi-part)**. Source partials are marked `MERGED` and include the final batch ID in their diagnostic details.

The final file takes precedence for an identity it contains. Otherwise, the earliest partial upload containing that identity wins. Duplicate identities within one source file remain present so the existing duplicate-UID reconciliation behavior is preserved. Rows without an identity are retained as separate source rows. Findings absent from the combined complete snapshot are closed by the existing reconciliation logic.

Only one upload may be processing per report section at a time. A partial upload cannot be submitted after a complete report exists for that date, and a second complete report for the same date is rejected. Dates older than the latest committed report remain blocked because historical replay is not supported. Failed complete processing leaves partial uploads staged so an administrator can submit a replacement complete file. Reconciliation failures can be resumed from Import history; successful resume also consumes the staged partials.

## Troubleshooting

- **A partial is stuck in `STAGED_PARTIAL`:** this is expected until the final report is uploaded. Confirm the report date and report type, then submit the final file with the checkbox enabled.
- **The final upload says another upload is in progress:** wait for the current upload to finish before retrying.
- **A date is already complete:** submit a new report date. The application permits only one committed complete snapshot per report type and date.
- **The final report fails before reconciliation:** the final upload is marked failed; staged partial rows remain available. Fix the file/problem and upload another complete report for the same date.
- **Reconciliation is paused:** use Resume reconciliation in Import history. Once committed, the associated partials move to `MERGED`.

## Data and chart behavior

The final complete batch owns the combined stage rows, enrichment lineage, presence records, and reconciliation metrics. Its diagnostics list the partial batch IDs and the number of partial rows appended. This keeps existing single-batch reconciliation semantics and makes one committed complete batch the single timeline point for a report date. Partial uploads are excluded from committed-version comparisons until they are merged.
