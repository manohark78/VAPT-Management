# Comments Tab Pivot Summary and Data Tab Drill-Down

> **Current implementation note (2026-12-23):** This document records pivot and drill-down requirements. The current UI groups by IP → Application → AppTag for the five non-AppSec sections, with risk-rating counts, group remediation summaries/actions, and finding-level comments. Group comments are written to each selected finding. AppSec remains ADMIN-only for row workflows. The implementation has not been fully validated against every acceptance criterion below. Comment edits are author-only and version-checked; deletes are author/admin-only; repeated comment creates use an idempotency key. For current gaps, see [HANDOFF.md](HANDOFF.md).

## 1. Purpose

Implement an interactive, pivot-style summary in the existing **Comments** tab. The summary must let users click a severity count and navigate directly to the existing **Data** tab, where they can inspect the matching individual findings with all final mapped columns.

The feature must work with large datasets (including lakhs of records). Do not load the full dataset into the browser to calculate summary counts, filter records, sort records, or paginate results.

This document describes the agreed behaviour and implementation constraints. Before changing code, inspect the current application, existing routes, data model, report-import lifecycle, persistence, APIs, and handoff documents. Reuse the current architecture and naming conventions rather than creating duplicate infrastructure.

## 2. Comments Tab: Application-wise Summary Table

Keep the summary table's visual structure consistent with the supplied reference image:

| AppTag / Finding | Critical | High | Medium | Low | Comments | Remediation |
|---|---:|---:|---:|---:|---|---|
| Finding A | 2 | 1 | 3 | 0 | View / Add | Status |
| Finding B | 0 | 2 | 1 | 4 | View / Add | Status |

The values above are illustrative only. All displayed counts must come from actual persisted report data.

Requirements:

- Group findings by the existing AppTag / Finding grouping key used by the application and finalized report rules. Do not invent or derive a new AppTag rule in this feature.
- Display severity counts in the Critical, High, Medium, and Low columns.
- For VA/PT reports, use the report's mapped **Risk Rating** values for severity grouping.
- For AppSec, use its existing **Severity** field and existing AppSec grouping behaviour. Do not assume AppSec has an AppTag column if it does not exist in its finalized output.
- Keep the Comments and Remediation columns in the summary table. Preserve the current Comments View / Add interaction; detailed changes to the Comments workflow are not part of this specification and will be finalized separately.
- Do not introduce **Not Applicable** as a remediation status or option.
- A zero count should not navigate to an empty result. It may be displayed as `0` and should be non-interactive/disabled.
- Summary counts must be computed by the backend/database using aggregation queries over the correct report data and scope. Do not download all findings to React and count them in the browser.
- Avoid double counting records caused by joins or enrichment. Count at the correct finding identity/grain for the selected dataset.

## 3. Pivot-Style Drill-Down to the Existing Data Tab

Clicking a non-zero severity count must navigate to the existing Data tab and show the individual records that contributed to that count.

Example: when a user clicks the **Medium** count for **Finding A** in the VA summary, navigate to a URL conceptually like:

```text
/data?section=VA&appTag=Finding%20A&riskRating=Medium
```

The exact route and parameter names must follow the application's existing router and filter conventions. Add a report/dataset identifier when required to distinguish report types within a section. Do not create a second Data screen or a separate duplicate findings table.

### Navigation behaviour

- Navigate to the existing Data tab using the application's current routing mechanism.
- Carry enough filter context in the URL to identify the selected section/report, AppTag/Finding and severity.
- Use URL-safe encoding for parameter values (for example, spaces in AppTag values).
- On the Data tab, parse the URL parameters and initialize the visible filters from them.
- Apply the filters to the backend query, not only to the currently loaded page in React.
- Show the active filters in the existing filter UI so the user can understand why the displayed rows are limited.
- Keep the URL and filter state synchronized when the user changes or clears filters, following existing router conventions.
- Browser refresh must preserve the selected filter state. Browser Back/Forward should behave consistently with the application's existing navigation pattern.
- Preserve the report section, selected report/dataset and applicable user scope during navigation. Never broaden access because a URL parameter is absent or modified.
- If a selected filter has no matches by the time the Data tab loads, show the existing empty-state pattern rather than unrelated records.

### Severity parameter mapping

- For VA/PT records, the selected severity corresponds to the mapped `Risk Rating` field (the example uses `riskRating=Medium`).
- For AppSec, use its mapped `Severity` field and an appropriate parameter consistent with existing API conventions. Do not send a VA/PT `riskRating` filter to AppSec if its schema uses `Severity`.

## 4. Large Dataset Handling

The application may contain lakhs of findings. The browser must not receive or render all matching or unfiltered records at once.

Implement the following flow:

1. The frontend requests a summary using the selected report and permitted scope.
2. The backend/database performs grouping and severity aggregation and returns only the grouped summary rows and counts.
3. When the user clicks a count, the frontend navigates to the Data tab with the relevant filters in the URL.
4. The Data tab requests one page of matching records from the backend.
5. The backend applies authorization/scope checks, filters, sorting and pagination in the database/query layer.
6. The frontend renders only the returned page. It requests another page only when the user navigates to it or uses the application's supported loading pattern.

### Server-side query requirements

- Filtering must happen before pagination in the backend/database.
- Sorting must happen in the backend/database for the requested page, not only against the rows currently held in the browser.
- Pagination must be applied by the backend/database. Use the application's established pagination approach. Consider cursor/keyset pagination if offset pagination becomes inefficient for deep pages and it fits the existing architecture; do not introduce a second pagination framework unnecessarily.
- Return pagination metadata, including total matching records and the current page/page size (or the equivalent metadata in the existing API contract).
- Use parameterized queries or the project's safe query-building mechanism. Never concatenate user-supplied filter values into SQL.
- Validate requested sort fields against an allowlist of supported dataset columns. Do not accept arbitrary SQL fragments from the frontend.
- Ensure count queries and record queries use the same filters, report/import selection and authorization scope so the displayed total agrees with the returned records.
- Do not perform N+1 queries for per-row enrichment or remediation status. Retrieve required values efficiently using the existing data-access patterns.
- Reuse existing persisted mapped report data. Do not create another copy of the entire dataset solely for the drill-down feature.

### Frontend rendering requirements

- Use server-side pagination so only a bounded number of records are fetched at a time.
- Use row virtualization where it is compatible with the existing table component and variable-height/wrapped content. Do not sacrifice complete value readability or create overlapping/clipped rows to force virtualization.
- Do not try to render lakhs of DOM rows simultaneously.
- Provide a loading state while a page is being fetched and a clear empty state when no records match.

## 5. Data Tab: Final Mapped Columns and Readability

The Data tab must display the complete final mapped output columns for the selected dataset, as already defined in the existing mapping specification and project implementation. Do not replace them with a reduced set of columns for drill-down.

Use the established dataset-specific column definitions:

- **Internal VA:** all 26 finalized output columns.
- **GCP VA, WIZ VA, Verizon Network PT and Verizon GCP PT:** all 25 finalized output columns for the selected report.
- **AppSec:** all 10 finalized output columns.

Before implementing or changing column definitions, inspect the current mapping specification and code. Preserve the exact finalized column names and dataset-specific differences; do not reconstruct or silently alter the definitions from this summary.

Table presentation requirements:

- Keep all finalized columns accessible; do not permanently hide columns to fit the viewport.
- Support horizontal scrolling across the full table width.
- Use sensible widths for important identifiers, dates, ratings and commonly inspected fields.
- Keep column headers clearly visible and sticky during vertical scrolling, using the existing table/layout approach.
- Wrap long cell values so users can read the complete content.
- Do not permanently truncate values with ellipses or CSS clipping. A temporary visual preview is acceptable only if the complete value remains directly accessible without losing information; prefer wrapping as agreed.
- Ensure long values and wrapped rows remain readable when scrolling horizontally and vertically.
- Keep column headers aligned with their data cells and avoid overlap when sticky positioning is applied.
- Maintain usability at normal laptop viewport sizes as well as larger screens.

## 6. Remediation Status: Persist Per Individual Finding

Remediation status must be stored for each individual finding, not for an AppTag summary row, table row index, or import row.

### Stable identity

- **VA/PT:** use the finding's stable `UID` as its primary finding identity.
- **AppSec:** current reconciliation uses `Record Id`; the proposed `Finding ID` mapping is unresolved and must not be assumed to be equivalent.
- Include the applicable tenant/user scope and report section/type in the persisted identity or lookup constraints so identical identifiers from different scopes or unrelated datasets cannot share remediation state.
- Do not key remediation by a transient database row ID, display name, AppTag, severity, row position, or import ID.

### Supported remediation values

The supported remediation statuses are:

- `False Positive Raised`
- `False Positive Approved`
- `Remediated`

`Remediation Date` is a separate date field (date picker), not a fourth status. Do not add `Not Applicable` to the UI, backend enum/options, or new records.

### Persistence and display

- Save and retrieve remediation state by the stable finding identity above.
- A status change made from an individual finding affects that finding only. The current Comments pivot also exposes an explicit group action that resolves to individual open findings and applies the chosen status to each finding in the group.
- Preserve remediation status across later imports when the same stable finding identity is present, following the application's existing persistence and scope rules.
- Show the saved remediation status when the finding is displayed in the Data tab.
- In the summary table, the Remediation action must not imply that one status is stored for an AppTag group. Group status updates resolve to each individual finding and are allowed only when the current remediation state is consistent. Group comment-only and remediation-date-only actions can apply when current statuses differ.
- Keep the existing audit/update conventions if available; do not bypass established backend validation or authorization.

## 7. Scope, Security and Data Consistency

- Enforce user/tenant scope and report-section access on every summary, count, filter, sort, pagination and remediation request on the backend.
- Treat URL query parameters as filter inputs only, never as authorization evidence.
- Prevent records from different report sections, report types, users or tenants from being mixed in either summary counts or drill-down results.
- Use the same report/import selection semantics for summary aggregation and drill-down. Do not silently combine historical imports unless the current product behaviour explicitly selects a historical comparison view.
- Ensure summary counts represent the same selected dataset/snapshot that the Data tab queries.
- Respect the existing import commit lifecycle. Do not expose partially committed data as a completed report snapshot.
- Keep the source report data and finalized mapped values unchanged while adding these read/query capabilities.

## 8. Implementation Guidance

Before implementation:

1. Inspect the current Comments tab and its table implementation.
2. Inspect the existing Data tab, routes, filters, table component, pagination and sorting support.
3. Inspect backend report APIs, database/query services and persistence model.
4. Inspect the finalized mapping specification and the current handoff files for exact output columns and finding identities.
5. Identify existing comments and remediation behaviour; preserve it unless a change is explicitly described above.

Then:

- Extend existing services and APIs where practical instead of creating duplicate endpoints or repositories.
- Keep summary aggregation and record retrieval consistent by sharing filter/scope construction where appropriate.
- Avoid loading all rows into memory in the backend just to group, filter or paginate them if the database can perform the operation.
- Avoid introducing new frontend frameworks or replacing the existing table/router without a clear technical need.
- Keep the implementation maintainable, tested and consistent with the project's conventions.

## 9. Tests and Acceptance Criteria

Add or update automated tests for the following behaviours.

### Summary aggregation

- Counts are grouped by the correct AppTag/Finding key and severity.
- Counts come from persisted report data and are not hardcoded or mocked.
- VA/PT uses Risk Rating; AppSec uses Severity according to its schema.
- Duplicate joins or enrichment rows do not inflate finding counts.
- Zero-count cells are non-interactive.
- Different report sections, report types and user scopes never leak into each other's counts.

### Drill-down and URL state

- Clicking a non-zero count navigates to the existing Data tab with the correct filters.
- URL values are encoded and decoded correctly, including spaces and special characters.
- The Data tab initializes filters from the URL and requests filtered data from the backend.
- Refresh and browser navigation preserve expected filter behaviour.
- AppSec uses its Severity field rather than an invalid VA/PT Risk Rating filter.
- A zero-result filter displays an empty state and does not show unrelated records.

### Large datasets and table behaviour

- Backend filtering, sorting and pagination return only the requested page.
- Total counts match the same filtered result set.
- The frontend never requests or renders all lakhs of records at once.
- Sorting/filtering operate across the full matching dataset, not just the currently loaded page.
- All finalized dataset columns remain accessible, with horizontal scrolling, sticky headers and readable wrapped values.
- Long values are not permanently truncated or clipped.

### Remediation persistence

- VA/PT remediation is persisted and retrieved by UID within the correct scope/report context.
- AppSec remediation acceptance remains unresolved: current import identity is `Record Id`, while the requested `Finding ID` mapping is an open product question. Do not claim this acceptance criterion is implemented until that mapping is approved.
- Changing one finding's status does not modify another finding in the same AppTag group.
- Supported statuses are exactly False Positive Raised, False Positive Approved and Remediated.
- Remediation Date is stored as a separate date value.
- Not Applicable is not offered or accepted as a new status.
- Existing remediation state survives re-import of the same finding identity according to the current persistence rules.

### Verification

- Run the relevant backend tests.
- Run the frontend TypeScript check and production build.
- Fix failures introduced by the implementation.
- Update the project handoff with what was actually implemented, tests/build results, known limitations and any remaining UAT requirements. Do not claim manual UAT was completed unless it was performed.

## 10. Explicitly Out of Scope for This Specification

- Redesigning the detailed Comments View / Add workflow. Keep the current interaction until its requirements are finalized separately.
- Changing the finalized AppTag extraction formula or report column mappings.
- Replacing the existing dashboard, report-import or reconciliation business rules.
- Introducing `Not Applicable` as a remediation option.
- Creating a second findings dataset or a separate duplicate Data tab for drill-down.
