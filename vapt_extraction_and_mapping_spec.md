# VAPT Data Extraction and Mapping Specification

## 1. Purpose

This document defines the source columns to extract, the CMDB datasets to use for enrichment, the matching and normalization rules, and the final output columns for each VAPT report dataset.

Implement the rules in this document while preserving the existing application structure and report-specific processing. Do not change original uploaded source files. Mapping results must be saved in the processed dataset.

---

## 2. Source Datasets and Columns to Extract

### 2.1 Vulnerability report datasets

Extract the following columns from each report. **Do not extract or include the `Severity` column from these five datasets**, even if it is available in the source report.

| Dataset | Columns to extract |
|---|---|
| Internal VA Brinqa | `Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `UID`, `Results`, `Targets` |
| GCP VA | `Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `UID`, `Results`, `Targets` |
| WIZ VA | `Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `UID`, `Results`, `Targets` |
| Verizon Network PT | `Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `UID`, `Results`, `Targets` |
| Verizon GCP PT | `Display name`, `Type`, `Risk Score`, `Risk Rating`, `Compliance Status`, `Date Created (UTC)`, `First found (UTC)`, `Last found (UTC)`, `Reintroduced date`, `UID`, `Results`, `Targets` |

### 2.2 AppSec Findings PT

Extract:

- `Finding ID`
- `Record Id`
- `Primary Owner`
- `Title`
- `Severity`
- `Detailed Finding Description`

### 2.3 CMDB and reference datasets

| Dataset | Columns to extract |
|---|---|
| TuHeadCount EE & CWR | `Preferred Name`, `Associated's Email`, `CM4`, `CM5`, `CM6` |
| JAS Inventory | `Name`, `Hostname`, `IP Address`, `Environment`, `Tu_AppName`, `OwnedBy`, `Public Facing Application`, `Application ID` |
| GCP Inventory | `Name`, `Hostname`, `IP Address`, `Environment`, `Tu_AppName`, `OwnedBy`, `Public Facing Application`, `Application ID` |
| Network Inventory | `Name`, `Hostname`, `IP Address`, `Environment`, `Tu_AppName`, `OwnedBy`, `Public Facing Application`, `Application ID` |
| Application Inventory | `ApplicationId`, `Plan Application Owner 1`, `Plan Application Owner 2` |

`Name` and `Hostname` from an inventory are lookup/source fields. They are not included in the final output columns unless separately requested below.

---

## 3. General Mapping Rules

1. Perform mapping using the extracted report data and the relevant reference datasets listed for that report.
2. Each mapping stage is independent. A failed match in one field or stage must not erase successful values from another stage.
3. A value that cannot be mapped must be saved as the literal value `Unidentified` in that output field. Do not leave failed mappings blank or null.
4. Do not require every field to map successfully. Retain every successful mapping and use `Unidentified` only for the field(s) that could not be mapped.
5. Do not silently choose an arbitrary record when a lookup is ambiguous or returns conflicting matches. Treat that mapping as `Unidentified` unless a deterministic rule is defined for that case.
6. Do not modify the original extracted/source values when creating normalized lookup keys. Use normalized values only for matching.
7. Do not add an `Asset` classification column to datasets where it is not listed in the final output schema.

---

## 4. Hostname Normalization and Matching

Hostname normalization is required before comparing a report's `Targets` value with an inventory's `Hostname` value.

### 4.1 Supported hostname formats

Both of the following formats must be supported:

- Short hostname: `server01`
- Fully Qualified Domain Name (FQDN): `server01.company.com`

### 4.2 Normalization steps

Apply these steps to hostname values used for lookup:

1. Trim leading and trailing whitespace.
2. Convert the value to lowercase for case-insensitive matching.
3. Remove a trailing DNS dot, if present. Example: `server01.company.com.` becomes `server01.company.com`.
4. Preserve the original source value separately; do not overwrite it with the normalized value.
5. Do not apply hostname normalization to IP addresses or unrelated target formats.

### 4.3 Matching rules

1. Attempt exact matching using the normalized full value first.
2. Support a short-hostname-to-FQDN match when one side is a short hostname and the other is an FQDN. Compare the short hostname with the first label of the FQDN.
3. Allow this short-name match only when it is unambiguous in the relevant inventory.
4. Do not match two different FQDNs solely because they share the same first hostname label. For example, `server01.company-a.com` must not automatically match `server01.company-b.com`.
5. If the lookup is ambiguous, do not select a record arbitrarily; save the affected mapped values as `Unidentified`.

Examples:

| Report `Targets` | Inventory `Hostname` | Expected result |
|---|---|---|
| `SERVER01` | `server01.company.com` | Match, if unambiguous |
| `server02.company.com` | `SERVER02` | Match, if unambiguous |
| `server03.company.com.` | `server03.company.com` | Exact normalized match |
| `server01.company-a.com` | `server01.company-b.com` | No match |

---

## 5. Internal VA Brinqa Mapping

Internal VA is the only report in this specification that uses **all three asset inventories** and produces an `Asset` classification column.

### 5.1 Independent inventory lookups

Normalize `Targets` and compare it independently against the `Hostname` column in each of these inventories:

| Inventory | `Asset` classification when matched |
|---|---|
| JAS Inventory | `Server` |
| Network Inventory | `Network` |
| GCP Inventory | `GCP/Cloud` |
| No match in any of the three inventories | `Unidentified` |

These are three different asset categories, not a priority/fallback sequence. Do not implement JAS → Network → GCP as a priority order. Use all three inventory sources for Internal VA classification.

### 5.2 Asset details retrieved from the matched inventory

For each successful inventory match, retrieve the following fields from the matched inventory record:

- `IP Address`
- `Environment`
- `Tu_AppName`
- `OwnedBy`
- `Public Facing Application`
- `Application ID`

Use the inventory match to assign the `Asset` value according to the table in section 5.1.

If no inventory match is found, save `Unidentified` in `Asset` and in the inventory-derived output fields that cannot be populated (`IP Address`, `Environment`, `Tu_AppName`, `OwnedBy`, `Public Facing Application`, and `Application ID`). Do not discard the original vulnerability report fields.

If an inventory record is found but an individual field is missing or cannot be mapped, save `Unidentified` only for that field and retain the other successfully retrieved fields.

### 5.3 Employee/owner mapping

After retrieving `OwnedBy` from the matched asset inventory:

1. Compare `OwnedBy` with `Preferred Name` in TuHeadCount EE & CWR.
2. On a valid match, retrieve:
   - `Associated's Email` → output column `Email`
   - `CM4` → output column `CM4`
   - `CM5` → output column `CM5`
   - `CM6` → output column `CM6`
3. If `OwnedBy` is unavailable or no valid employee match is found, save `Unidentified` in `Email`, `CM4`, `CM5`, and `CM6`. Retain the original `OwnedBy` value if it was successfully retrieved.

### 5.4 Application-owner mapping

After retrieving `Application ID` from the matched asset inventory:

1. Compare `Application ID` with `ApplicationId` in Application Inventory.
2. On a valid match, retrieve:
   - `Plan Application Owner 1`
   - `Plan Application Owner 2`
3. If the Application ID is unavailable or no valid application match is found, save `Unidentified` in both application-owner output fields.

Employee mapping and application-owner mapping are independent. Failure in one must not prevent the other from succeeding.

---

## 6. Mapping for Other Vulnerability Reports

These datasets use their corresponding single inventory source for the inventory enrichment fields. They do **not** use the three-inventory Internal VA asset classification process and do **not** have an `Asset` output column.

| Report dataset | Inventory source for hostname lookup |
|---|---|
| Verizon Network PT | Network Inventory |
| Verizon GCP PT | GCP Inventory |
| WIZ VA | GCP Inventory |
| GCP VA | GCP Inventory* |

For each report:

1. Normalize `Targets` using section 4.
2. Match the normalized target against `Hostname` in the specified inventory.
3. Retrieve `IP Address`, `Environment`, `Tu_AppName`, `OwnedBy`, `Public Facing Application`, and `Application ID` from the matched inventory record.
4. Map `OwnedBy` to `Preferred Name` in TuHeadCount EE & CWR to retrieve `Email`, `CM4`, `CM5`, and `CM6`.
5. Map `Application ID` to `ApplicationId` in Application Inventory to retrieve `Plan Application Owner 1` and `Plan Application Owner 2`.
6. If any individual lookup or field cannot be resolved, save `Unidentified` in the affected output field(s), while retaining all other successful mappings and the original report fields.

These reports do not require an `Asset` field such as `Server`, `Network`, or `GCP/Cloud`.

* **GCP VA inventory assumption:** GCP Inventory is specified here based on the GCP dataset type and the stated single-inventory approach. Confirm this source if GCP VA is intended to use a different inventory.

---

## 7. AppSec Findings PT Mapping

AppSec Findings PT uses a separate owner-based mapping. It does not use hostname/Targets matching or asset inventory mapping.

1. Take `Primary Owner` from AppSec Findings PT.
2. Match it against `Preferred Name` in TuHeadCount EE & CWR.
3. On a valid match, retrieve:
   - `Associated's Email` → output column `Email`
   - `CM4` → output column `CM4`
   - `CM5` → output column `CM5`
   - `CM6` → output column `CM6`
4. If `Primary Owner` is blank, unmatched, or ambiguous, save `Unidentified` in `Email`, `CM4`, `CM5`, and `CM6`.
5. Retain the original `Primary Owner` value.

No asset inventory or Application Inventory lookup is defined for AppSec Findings PT.

---

## 8. AppTags / Findings Name Derivation

For the vulnerability report datasets, derive the `AppTags`/findings label from the `Display name` value. The original Excel formula uses `A2` as the current row's `Display name` cell; it is not a fixed value.

### 8.1 Original Excel formula

```excel
=IF(ISERROR(SEARCH(":",A2)),
TEXTBEFORE(A2," ",3),
IF(LEFT(A2,4)="CVE-",
TEXTBEFORE(TEXTAFTER(A2,":")," ",3),
IF(ISNUMBER(SEARCH("Microsoft CVE-",A2)),
"Microsoft",
IF(ISNUMBER(SEARCH("CVE",A2)),
TEXTBEFORE(A2,":"),
"Others"
)
)
)
)
```

### 8.2 Formula decision order

Implement the decision order represented by the supplied formula:

1. If `Display name` does not contain `:`, return the text before the third space (the first three words, where available).
2. Otherwise, if the value starts with `CVE-`, return the text after `:` up to the third space (the first three words, where available).
3. Otherwise, if the value contains `Microsoft CVE-`, return `Microsoft`.
4. Otherwise, if the value contains `CVE`, return the text before `:`.
5. Otherwise, return `Others`.

Handle null/empty values and strings containing fewer than three spaces safely; do not allow text extraction errors to fail processing. Preserve the same decision order as the supplied formula unless the business rule is explicitly changed.

The final output column is named `AppTags` for GCP VA, WIZ VA, Verizon Network PT, and Verizon GCP PT. For Internal VA, use the final column label `AppTags/Findings` as specified below.

---

## 9. Final Output Column Order by Dataset

The processed datasets must contain the following columns in the stated order. Do not add the vulnerability-report `Severity` field to the first five datasets.

### 9.1 Internal VA Brinqa

1. `Display name`
2. `Type`
3. `Risk Score`
4. `Risk Rating`
5. `Compliance Status`
6. `Date Created (UTC)`
7. `Targets`
8. `IP Address`
9. `Results`
10. `UID`
11. `Asset`
12. `Environment`
13. `Tu_AppName`
14. `AppTags/Findings`
15. `OwnedBy`
16. `Email`
17. `CM4`
18. `CM5`
19. `CM6`
20. `First found (UTC)`
21. `Last found (UTC)`
22. `Reintroduced date`
23. `Public Facing Application`
24. `Application ID`
25. `Plan Application Owner 1`
26. `Plan Application Owner 2`

### 9.2 GCP VA

1. `Display name`
2. `Type`
3. `Risk Score`
4. `Risk Rating`
5. `Compliance Status`
6. `Date Created (UTC)`
7. `Targets`
8. `IP Address`
9. `Results`
10. `UID`
11. `Environment`
12. `Tu_AppName`
13. `AppTags`
14. `OwnedBy`
15. `Email`
16. `CM4`
17. `CM5`
18. `CM6`
19. `First found (UTC)`
20. `Last found (UTC)`
21. `Reintroduced date`
22. `Public Facing Application`
23. `Application ID`
24. `Plan Application Owner 1`
25. `Plan Application Owner 2`

### 9.3 WIZ VA

1. `Display name`
2. `Type`
3. `Risk Score`
4. `Risk Rating`
5. `Compliance Status`
6. `Date Created (UTC)`
7. `Targets`
8. `IP Address`
9. `Results`
10. `UID`
11. `Environment`
12. `Tu_AppName`
13. `AppTags`
14. `OwnedBy`
15. `Email`
16. `CM4`
17. `CM5`
18. `CM6`
19. `First found (UTC)`
20. `Last found (UTC)`
21. `Reintroduced date`
22. `Public Facing Application`
23. `Application ID`
24. `Plan Application Owner 1`
25. `Plan Application Owner 2`

### 9.4 Verizon Network PT

1. `Display name`
2. `Type`
3. `Risk Score`
4. `Risk Rating`
5. `Compliance Status`
6. `Date Created (UTC)`
7. `Targets`
8. `IP Address`
9. `Results`
10. `UID`
11. `Environment`
12. `Tu_AppName`
13. `AppTags`
14. `OwnedBy`
15. `Email`
16. `CM4`
17. `CM5`
18. `CM6`
19. `First found (UTC)`
20. `Last found (UTC)`
21. `Reintroduced date`
22. `Public Facing Application`
23. `Application ID`
24. `Plan Application Owner 1`
25. `Plan Application Owner 2`

### 9.5 Verizon GCP PT

1. `Display name`
2. `Type`
3. `Risk Score`
4. `Risk Rating`
5. `Compliance Status`
6. `Date Created (UTC)`
7. `Targets`
8. `IP Address`
9. `Results`
10. `UID`
11. `Environment`
12. `Tu_AppName`
13. `AppTags`
14. `OwnedBy`
15. `Email`
16. `CM4`
17. `CM5`
18. `CM6`
19. `First found (UTC)`
20. `Last found (UTC)`
21. `Reintroduced date`
22. `Public Facing Application`
23. `Application ID`
24. `Plan Application Owner 1`
25. `Plan Application Owner 2`

### 9.6 AppSec Findings PT

1. `Finding ID`
2. `Record Id`
3. `Primary Owner`
4. `Email`
5. `Title`
6. `Severity`
7. `Detailed Finding Description`
8. `CM4`
9. `CM5`
10. `CM6`

---

## 10. Implementation Acceptance Checks

- [ ] Extract the specified source columns for each dataset.
- [ ] Do not extract `Severity` from Internal VA, GCP VA, WIZ VA, Verizon Network PT, or Verizon GCP PT.
- [ ] Extract `Severity` and `Detailed Finding Description` for AppSec Findings PT.
- [ ] Normalize hostnames before every `Targets` ↔ `Hostname` lookup.
- [ ] For Internal VA, perform independent lookups against JAS, Network, and GCP inventories; do not use them as a priority/fallback chain.
- [ ] For Internal VA, assign `Asset` as `Server`, `Network`, `GCP/Cloud`, or `Unidentified` according to the matching inventory.
- [ ] For the other vulnerability reports, use only the inventory specified in section 6 and do not add an `Asset` column.
- [ ] Map `OwnedBy` → `Preferred Name` for vulnerability reports and map `Primary Owner` → `Preferred Name` for AppSec.
- [ ] Map `Application ID` → `ApplicationId` wherever application-owner enrichment is specified.
- [ ] Save `Unidentified` independently for every missing or unresolved mapped field; preserve all successful mappings.
- [ ] Derive `AppTags`/`AppTags/Findings` from `Display name` using the decision order in section 8.
- [ ] Produce each final dataset with exactly the output columns and order specified in section 9.
- [ ] Do not overwrite or modify the original uploaded source files.

