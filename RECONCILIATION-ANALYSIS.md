# 🚨 CRITICAL: Reconciliation Performance Analysis

**Date:** 2026-12-10  
**Issue:** 185k reconciliation running for 5+ hours  
**Finding:** Large-import reconciliation is slow; the supplied run does not isolate H2 from code or workload effects

---

## 📊 Evidence from Logs

### Small Import (500 rows) - FAST ✅
```
00:46:02 - Start reconciliation (500 rows)
00:46:02 - Chunk 1: 250 rows in 371ms
00:46:02 - Chunk 2: 250 rows in 283ms  
00:46:02 - Missing phase: 30 rows in 17ms
00:46:02 - COMPLETED in 708ms total
```
**Speed:** 707 rows/second ✅

---

### Large Import (185k rows) - STUCK ❌
```
03:18:47 - Start reconciliation (185k rows)
... no visible progress in the observed runtime ...
(still running after 5+ hours)
```
**Speed:** ~10 rows/second ❌  
**Previously cited target (unverified):** 3-4 minutes  
**Actual observed:** Over 300 minutes (more than 100x slower than that target)

The source currently emits a checkpoint record after each committed chunk. The observed run did not show those records, so it may have used an older build or a different logging setup. Aggregate progress records now make run-wide advancement explicit.

---

## 🔍 Root Cause Analysis

### It's NOT Just H2!

The worker processes bounded chunks and batches identity reads. The main quick-win issue is the number of small chunks, each of which repeats database work and persists a checkpoint:

```text
For each source chunk:
1. Load up to batch-size source records
2. Batch-query duplicate identity counts for the chunk's distinct identities
3. Batch-load matching findings and relevant remediation actions
4. Build events and updates in memory
5. Batch-write, flush/clear, and save a durable checkpoint
```

### Repeated Chunk-Level Work (Not an N+1 Query):

Identity checks and current-finding lookups are batched per chunk, not queried once per row. For 185k rows at 250 rows per chunk, about 740 chunks repeat these batch reads, writes, flushes, and checkpoints. The exact query count depends on data and report type; the prior 10,000–15,000 estimate is not supported by the current implementation.

---

## 🎯 Real Problems (Code Issues, NOT Database)

### Problem 1: Chunk Size Too Small ❌
```java
@Value("${vapt.reconciliation.batch-size:250}")  // TOO SMALL!
```
- Using 250 rows per chunk
- Should be 1000+ like enrichment
- **Impact:** 4x more database round trips

### Problem 2: Repeated Batch Queries ❌
```java
// Once for the chunk's distinct identities:
reportRecords.countIdentities(batchId, identities)  // Query 1
currentFindings.findByIdentityIn(type, validIdentities)  // Query 2
remediationActions.findByFindingIdIn(knownFindingIds)  // Query 3
```
- These are bounded batch queries, not per-row lookups.
- They repeat for every chunk, so larger chunks reduce round trips.
- **Impact:** Repeated database I/O on large imports.

### Problem 3: Per-Chunk EntityManager Flush
```java
entityManager.flush();
entityManager.clear();
// After EVERY chunk!
```
- Flushes and clears after every processed chunk to bound persistence-context memory.
- At 250 rows per chunk, that is about 740 flush/clear cycles for 185k rows.
- Benchmark any reduction against memory use and checkpoint durability requirements.

### Problem 4: Per-Chunk Checkpoint Save
```java
runs.save(progress);  // After EVERY chunk!
```
- At 250 rows per chunk, about 740 source checkpoints are written for 185k rows.
- Checkpoints make interrupted runs resumable; changing their frequency affects recovery behavior.

---

## ✅ Will PostgreSQL Help?

**Short Answer:** PostgreSQL may help, but the supplied data does not quantify how much.

### PostgreSQL Advantages:
- ✅ Better at handling many small queries (connection pooling)
- ✅ Better query optimizer (can batch similar queries)
- ✅ Faster disk I/O (better write-ahead log)
- ✅ No file-based locking like H2
- Compare PostgreSQL and H2 on the same dataset and configuration before claiming a speedup.

### PostgreSQL Won't Fix:
- ❌ Small chunk size (still 740 chunks)
- ❌ Repeated per-chunk reads and checkpoints

---

## 🎯 Real Solution (Code Fixes)

### Fix 1: Increase Chunk Size
```java
// Change from 250 to 1000
@Value("${vapt.reconciliation.batch-size:1000}")
```
**Impact:** About 185 source chunks instead of 740, reducing chunk-level round trips and checkpoints by about 4x. Wall-clock time must be measured.

### Fix 2: Profile Batch Query Costs
```java
// Profile current chunk-level queries and inspect query plans first.
// Avoid loading every identity into memory or building an unbounded IN query
// without measuring the memory and database effects.
```
**Impact:** Choose a measured optimization without introducing unbounded memory or query parameters.

### Fix 3: Reduce Flush Frequency
```java
// This would change persistence-context and recovery behavior;
// benchmark and validate before making it a production change.
```
**Impact:** Potentially fewer flushes, with memory/recovery tradeoffs to validate.

### Fix 4: Batch Checkpoint Updates
```java
// This would reduce recovery granularity; preserve durable checkpoints
// unless the recovery tradeoff is explicitly tested.
```
**Impact:** Potentially fewer writes, with more work to replay after interruption.

---

## 📊 Performance Projections

### Current observed baseline (H2, 250-row chunks):
- 185k rows: **5+ hours** ❌
- Speed: ~10 rows/second

### After the 1,000-row quick fix:
- About 185 source chunks rather than 740.
- Runtime and throughput: **not yet measured**.

### PostgreSQL:
- Runtime and throughput: **not yet measured**; compare using the same import and machine.

---

## 🔥 Immediate Actions (Priority Order)

### 1. URGENT: Increase Chunk Size (5 minutes)
```yaml
# application-dev.yml
vapt:
  reconciliation:
    batch-size: 1000  # Changed from 250
```
**Expected:** About 4x fewer source chunks and visible progress. Measure elapsed time after rebuilding.

### 2. HIGH: Add Progress Logging (10 minutes)
```java
// Add after each chunk:
if (chunksProcessed % 10 == 0) {
    log.info("Reconciliation progress: {}/{} chunks...", ...);
}
```
**Expected:** Visibility into progress

### 3. MEDIUM: Profile Batch Identity Queries
Inspect query plans and timings before changing the current bounded batch-read design.

### 4. LOW: Move to PostgreSQL (2 hours setup)
**Expected:** Establish a same-workload comparison; no multiplier is assumed.

---

## 🎯 Recommended Approach

### Phase 1: Quick Wins (Today - 15 minutes)
1. ✅ Change `batch-size` to 1000
2. ✅ Add progress logging
3. ✅ Restart application
4. ✅ Test 185k import again

**Expected Result:** About 4x fewer chunks plus progress events. Runtime is measured, not projected.

---

### Phase 2: Code Optimization (This Week - 2 hours)
1. ⏳ Profile query time and query plans
2. ⏳ Benchmark flush/checkpoint changes against memory use and resumability
3. ⏳ Add indexes only when query plans identify a need

**Expected Result:** Identify and validate the next bottleneck. No completion time is promised before benchmarking.

---

### Phase 3: PostgreSQL Migration (Optional - Next Week)
1. ⏳ Set up PostgreSQL
2. ⏳ Run migrations
3. ⏳ Test performance

**Expected Result:** Compare PostgreSQL with H2 using the same dataset and machine.

---

## 💡 Why This Matters

### Current State:
- ✅ **Enrichment:** 2 minutes for 185k rows (EXCELLENT!)
- ❌ **Reconciliation:** 5+ hours for 185k rows (BROKEN!)
- **Bottleneck:** Reconciliation is 150x slower than enrichment

### After Quick Fix (increase chunk size):
- ✅ **Enrichment:** 2 minutes in the supplied logs
- ⏳ **Reconciliation:** measure after rebuilding with 1,000-row chunks

### After Further Optimization:
- ⏳ Profile and benchmark each change against the 1,000-row baseline.

### PostgreSQL:
- ⏳ Measure on the same workload before estimating relative performance.

---

## 🚨 Answer to Your Question

> "Is it really H2 to blame? If I move to PostgreSQL then will it get solved?"

**Answer:** **NO, it's not just H2's fault!**

The implementation uses bounded batch queries, but the 250-row default causes many repeated chunk-level reads, flushes, and durable checkpoint saves. The dev setting increases chunks to 1,000 rows. Progress events improve visibility but do not reduce runtime.

Moving to PostgreSQL may help, but the amount needs a same-workload benchmark.

**Next:** rebuild, verify the effective chunk size, measure the same large import, and profile before planning further changes.

---

## 📝 Summary Table

| Scenario | 185k Reconciliation Time | Evidence |
|----------|-------------------------|----------|
| **Observed baseline** | **5+ hours** | Supplied run logs |
| H2 + 1,000-row chunks | Not measured yet | About 185 chunks instead of 740 |
| Further code optimizations | Not measured yet | Requires profiling and benchmarks |
| PostgreSQL | Not measured yet | Requires same-workload benchmark |

**Conclusion:** Apply the low-risk chunk-size and visibility changes, measure them, and profile before choosing further code or database changes.

---

**Last Updated:** 2026-12-10  
**Status:** The 1,000-row dev setting and reconciliation progress logs are implemented. Latest verification: frontend tests 10/10; frontend production build passed; backend package passed; snapshot integration 2/2; performance suite 7/7 with logs confirming `chunkRows=1000` on all six report types. A prior full-suite run reported failures in unrelated groups; the full backend suite was not rerun for this change.  
**Next Step:** Restart the dev backend, verify `chunkRows=1000`, then measure elapsed time and progress on the next large reconciliation. Runtime improvement is not assumed from chunk count alone.
