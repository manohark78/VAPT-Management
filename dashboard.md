# VAPT Dashboard Specification

## 1. Purpose and scope

Implement a consistent dashboard experience for each independent report section. Each section must display analytics only for its own report dataset and its own uploaded report-version history. Do not combine findings from different report sections into one dashboard.

The dashboard has two report layouts:

- **VA/PT vulnerability reports:** eight graph cards for Internal VA Brinqa, and seven graph cards for GCP VA, WIZ VA, Verizon Network PT, and Verizon GCP PT.
- **AppSec Findings PT:** only two graph cards — Report Reconciliation and Severity Donut.

The dashboard must consume the extracted and CMDB-enriched report data described below. Do not reimplement or change the extraction and CMDB mapping rules as part of dashboard work.

## 2. Report data sources and mapping context

### 2.1 VA/PT reports

The general VA/PT reports provide these relevant fields:

- `UID`
- `Risk Rating`
- `Compliance Status`
- `First found (UTC)`
- `Environment`
- `Tu_AppName`
- `Public Facing Application`
- `AppTags` (or `AppTags/Findings` for Internal VA)
- `Asset` (Internal VA only)

The dashboard must use the enriched values produced by the existing mapping process:

| Report section | Inventory enrichment source | Asset Type graph |
|---|---|---|
| Internal VA Brinqa | SERVER + Network + GCP inventories independently | Yes — use the `Asset` field |
| GCP VA | GCP Inventory only | No |
| WIZ VA | GCP Inventory only | No |
| Verizon Network PT | Network Inventory only | No |
| Verizon GCP PT | GCP Inventory only | No |

Internal VA `Asset` values are:

- SERVER Inventory match → `Server`
- Network Inventory match → `Network`
- GCP Inventory match → `GCP/Cloud`
- No matching inventory → `Unidentified`

For the other report sections, the designated inventory type is already known from the report section. Do not add or derive an `Asset` column or display an Asset Type graph for those sections.

Use `Environment`, `Public Facing Application`, `Tu_AppName`, and the relevant AppTags field for their corresponding charts. Do not substitute raw or unmapped source columns when the enriched field is available.

### 2.2 AppSec Findings PT

Use:

- `Finding ID` as the primary stable identifier for report comparison.
- `Record Id` as an additional reference/display value, not as the primary comparison key.
- `Severity` as the source for the Severity Donut.

AppSec uses the existing `Primary Owner` → TuHeadCount `Preferred Name` mapping for employee information. It does not use asset inventory or application-owner lookups for the dashboard.

## 3. Dashboard graph lineup and layout

### 3.1 Internal VA Brinqa — eight graph cards

1. Report Reconciliation
2. SLA Status
3. Risk Rating
4. Asset Type
5. System Environment
6. Public Facing
7. Application
8. Findings by Application Tag

### 3.2 GCP VA, WIZ VA, Verizon Network PT, Verizon GCP PT — seven graph cards each

1. Report Reconciliation
2. SLA Status
3. Risk Rating
4. System Environment
5. Public Facing
6. Application
7. Findings by Application Tag

Do not show Asset Type for these four sections.

### 3.3 AppSec Findings PT — two graph cards only

1. Report Reconciliation
2. Severity Donut

Do not show the VA/PT graphs (SLA Status, Risk Rating, Asset Type, System Environment, Public Facing, Application, or Application Tag) in AppSec.

### 3.4 Recommended visual arrangement

Use the same card styling, spacing, title placement, filter placement, and responsive behaviour across all independent report sections.

**Internal VA layout:**

- First row: Report Reconciliation, full width.
- Second row: SLA Status and Risk Rating.
- Third row: Asset Type and System Environment.
- Fourth row: Public Facing and Application.
- Fifth row: Findings by Application Tag, full width or aligned to the same card grid.

**Other VA/PT layout:**

- First row: Report Reconciliation, full width.
- Second row: SLA Status and Risk Rating.
- Third row: System Environment and Public Facing.
- Fourth row: Application and Findings by Application Tag.

**AppSec layout:**

- First row: Report Reconciliation, full width.
- Second row: Severity Donut.

On narrow screens, stack cards vertically without clipping chart labels, filters, legends, or values.

## 4. Report Reconciliation graph card

This is the first and widest card in every report dashboard.

### 4.1 Comparison summary

Show four summary metrics:

- New Findings
- Repeated Findings
- Resolved Findings
- Returned Findings

The values must be calculated from actual report-version data. Do not use placeholder or sample counts in production.

### 4.2 Historical trend

Show a line chart of total findings across the **four most recent report versions** for the current independent report section, in chronological order.

- Each point represents one uploaded version of the same report section.
- Display the report/version label and total finding count.
- If fewer than four versions exist, show only the available versions; do not fabricate missing points.
- Do not mix versions from different report sections.

### 4.3 Direct comparison selectors

Allow the user to select any two available report versions for direct comparison:

- Previous/older report
- Current/newer report

Default to the two most recent available versions. The selected pair drives the four comparison summary metrics. Validate that the older and newer selections are distinct and ordered chronologically.

### 4.4 Finding identity and comparison definitions

For VA/PT reports, use `UID` as the finding comparison identifier.

For AppSec Findings PT:

- Use `Finding ID` as the primary comparison identifier.
- Retain/show `Record Id` as an additional reference.
- Do not use host UID reconciliation for AppSec.

Classify findings using the selected report pair and the available report history:

- **New:** Present in the newer report and never present in an earlier available report version.
- **Repeated:** Present in both the selected older and newer reports.
- **Resolved:** Present in the selected older report and absent from the newer report, only when the newer report is confirmed complete.
- **Returned:** Present in the newer report, absent from the selected older report, and previously observed/resolved in an earlier report version.

A finding must not be marked Resolved merely because it is absent from an incomplete, partial, failed, or otherwise unconfirmed report. If report completeness cannot be established, do not count missing findings as Resolved.

Do not silently merge different findings because their titles, hostnames, or descriptions look similar. Use the specified stable identifier.

## 5. SLA Status Donut

Show three statuses:

- Out of SLA
- Nearing SLA
- Within SLA

Use a donut chart with:

- A clear centre total.
- A separate legend showing each status, count, and percentage.
- No long labels placed inside the donut segments.
- Enough spacing so segments, labels, and legend do not overlap or hide one another.
- Consistent, distinguishable status colours: red for Out of SLA, amber for Nearing SLA, and green for Within SLA.
- Keep all three status categories represented even when a category has zero findings.

### 5.1 Source status and derived Nearing SLA status

The report's `Compliance Status` supplies the existing Out of SLA and Within SLA status. Nearing SLA is an application-derived status using the risk-rating-specific SLA table below.

The Nearing SLA rules are:

| Risk Rating | Total SLA TAT | Nearing SLA begins after elapsed time | Time remaining at the threshold |
|---|---:|---:|---:|
| Breach Potential | 2 days (48 hours) | Approximately 38 hours | Less than 10 hours |
| Emerging Threat | 7 days | 5.5 days | Less than 1.5 days |
| Critical | 15 days | 12 days | 3 days |
| High | 30 days | 24 days | 6 days |
| Medium | 60 days | 48 days | 12 days |
| Low | 120 days | 96 days | 24 days |

Interpretation:

- The Nearing SLA window begins when elapsed time reaches the threshold shown for that risk rating (equivalently, when remaining time is at or below the listed warning interval).
- `Breach Potential` is included in the supplied SLA rule table even though the initially requested Risk Rating chart categories were Emerging Threat, Critical, High, Medium, and Low. If Breach Potential exists in the source data, the SLA logic must support it.
- Use the source `Compliance Status` value `Out of SLA` as Out of SLA.
- A finding must also become Out of SLA once its elapsed time reaches or exceeds its total SLA TAT, even if the source status has not yet refreshed.
- If the finding has not reached the Nearing SLA threshold and the source status is Within SLA, classify it as Within SLA.
- Do not classify missing or unrecognized risk ratings/timestamps as Within SLA by default. Keep such records unclassified for SLA calculations rather than inventing a status.

**SLA clock anchor:** The current extracted schema includes `First found (UTC)`, `Date Created (UTC)`, and `Last found (UTC)`, but the supplied SLA note does not explicitly name the start-date field. Use `First found (UTC)` as the proposed elapsed-time anchor unless the application already has an approved SLA-start timestamp. Do not silently substitute `Date Created`, `Last found`, or report-upload time. Confirm the business-approved anchor before finalizing the SLA calculation.

Calculate elapsed time consistently in UTC. Nearing SLA is time-dependent and must be able to progress to Out of SLA as the applicable total SLA TAT is reached.

## 6. Risk Rating graph

- Chart type: horizontal bar chart.
- Source: `Risk Rating`.
- Requested categories: Emerging Threat, Critical, High, Medium, Low. Also handle any additional actual source category without dropping its records.
- Show finding counts clearly and keep category labels readable.

Filters inside the card:

- Risk Rating.
- System Environment.
- Asset Type only for Internal VA, using the `Asset` field.

Do not show an Asset Type filter in the other report sections because those sections do not have an Asset field and their inventory source already determines the asset category.

## 7. Asset Type graph — Internal VA only

- Display only in Internal VA Brinqa.
- Chart type: horizontal bar chart.
- Source: enriched `Asset` field.
- Categories: Server, Network, GCP/Cloud, Unidentified.
- Show the count of findings in each category.
- Include an Asset Type dropdown filter.

Do not display this graph in GCP VA, WIZ, Verizon Network PT, Verizon GCP PT, or AppSec.

## 8. System Environment graph

- Chart type: horizontal bar chart.
- Source: enriched `Environment` field.
- Show finding distribution by environment.

Filters inside the card:

- System Environment.
- Asset Type only for Internal VA, using the `Asset` field.

For other VA/PT report sections, show only the System Environment filter.

## 9. Public Facing graph

- Chart type: horizontal bar chart.
- Source: enriched `Public Facing Application` field.
- Show the actual available categories from the mapped data (for example Internal, External, Intranet, Both, and any other source values).

Filters inside the card:

- Public Facing.
- Asset Type only for Internal VA, using the `Asset` field.

For other VA/PT report sections, show only the Public Facing filter.

## 10. Application graph

- Chart type: stacked horizontal bar chart.
- Group findings by enriched `Tu_AppName`.
- Show SLA status distribution for each application using Within SLA, Nearing SLA, and Out of SLA.
- Include an SLA Status dropdown filter.
- Use the same SLA classification logic as the SLA Status Donut.

## 11. Findings by Application Tag graph

- Dashboard title: **Findings by Application Tag**.
- Chart type: horizontal bar chart.
- Internal VA source field: `AppTags/Findings`.
- Other VA/PT source field: `AppTags`.
- Show finding distribution by tag.
- Include an Application dropdown filter using enriched `Tu_AppName`.

## 12. AppSec Severity Donut

AppSec has only the Report Reconciliation card and this Severity Donut.

- Chart type: donut.
- Source: AppSec `Severity`.
- Build categories from the actual Severity values in the selected AppSec report; do not invent or hardcode categories that are not present in the data.
- Show a centre total and a separate legend with category, count, and percentage.
- Keep labels and legend outside the donut segments so they do not overlap or hide one another.

## 13. Slicer and filter behaviour

Every graph card must keep its relevant slicers/filters inside the card in a consistent position and style.

- Applying a filter must update the displayed chart values and counts.
- Available filter options must not disappear simply because another filter has been applied.
- Build the option list from the available values in the current report dataset, not only from the already-filtered result set.
- Preserve the user's current selections while other filters are changed.
- Provide a clear way to reset a card's filters.
- Keep filter labels, dropdowns, and chart content aligned consistently across report sections.
- Do not add filters that are not listed for that graph.

## 14. Shared visual and responsive requirements

- Keep the Dashboard, Comments, and Data sections visually consistent across independent report sections, as already requested for the application.
- Use consistent graph-card headers, title positions, filter placement, spacing, typography, and chart styling.
- Ensure charts remain readable at desktop, tablet, and mobile widths.
- Prevent clipped axis labels, hidden legends, overlapping text, cropped chart titles, and obscured donut segments.
- Use horizontal bars where long category/application names need room.
- Keep chart legends and labels readable; allow suitable wrapping or scrolling rather than truncating important values.
- Do not change unrelated report functionality or the underlying extraction/mapping implementation as part of dashboard work.

## 15. Acceptance criteria

1. Internal VA displays exactly the eight specified graph cards.
2. GCP VA, WIZ, Verizon Network PT, and Verizon GCP PT each display exactly the seven specified graph cards and do not display Asset Type.
3. AppSec displays only Report Reconciliation and Severity Donut.
4. Every dashboard uses only its own report section's data and version history.
5. The Report Reconciliation card displays four summary metrics, a historical trend for up to the four most recent versions, and selectors for direct comparison of two versions.
6. VA/PT comparison uses `UID`; AppSec comparison uses `Finding ID`, with `Record Id` retained as an additional reference.
7. Resolved counts are never inferred from absence in an incomplete or unconfirmed report.
8. SLA statuses use the source Compliance Status plus the risk-based Nearing SLA rules above; Nearing SLA can progress to Out of SLA.
9. All graph filters update the chart while retaining the available option list and current selections.
10. Charts and filters remain readable and non-overlapping at supported screen sizes.
11. The agreed dashboard layout and styling remain consistent across independent report sections, with only the specified graph-card differences.

## 16. Items to confirm during implementation

- Confirm that `First found (UTC)` is the business-approved SLA start timestamp, or use the application's already-approved SLA-start field if one exists.
- Confirm the application's report-completeness indicator/state used to decide whether a missing finding can be counted as Resolved.
