# Checkpoint 2 – Finding-level comments

## Added
- Finding-level comment editing.
- Append-only comment revision history with revision number and CREATED / EDITED / DELETED events.
- Soft deletion; active comments exclude deleted rows while revision history remains available.
- Authorization checks reuse finding access and report/IP/application scope validation.
- Legacy group-level comments remain separate and are not reassigned to findings.
- Integration test assertions for comment create/edit/history/delete flow.

## Database
- Flyway migration: `V14__finding_comment_revision_history.sql`.
- New `finding_comment_revision` table.
- `finding_comment.updated_at` and `finding_comment.deleted` columns.
- New revision text column uses SQL `TEXT` for H2/PostgreSQL compatibility.

## Validation
- 13 frontend TypeScript/TSX files transpiled with zero syntax diagnostics.
- Full TypeScript type-check and Vite build not run: npm dependencies are unavailable.
- Backend compile, migration execution and tests not run: Maven/Maven wrapper is unavailable.

## Remediation editor update
- Replaced separate action/date controls with a single per-finding remediation editor.
- The editor captures action, optional manually entered remediation owner, and date when the action is `REMEDIATION_DATE`.
- Added `remediation_owner` through Flyway V15 and exposed it in row/API/history data.
- Authenticated actor remains server-derived and stored independently from the manually entered owner.

## Comments pivot, actor names and Data grid update
- AppTag pivot now shows the number of finding-level comments and the latest saved comment preview.
- Comment and revision APIs resolve actor IDs to readable account full names (email/ID fallback) in a batched lookup.
- Data table now uses field-specific widths, wrapped content, sticky headers, keyboard-focusable horizontal scrolling and consistent row spacing.
- The table continues to render all final columns; it does not silently hide columns.

## Validation status
- Frontend TS/TSX syntax transpilation: 13 files, zero syntax diagnostics.
- Type-check/Vite production build and backend Maven tests remain blocked by unavailable dependencies/tooling.
