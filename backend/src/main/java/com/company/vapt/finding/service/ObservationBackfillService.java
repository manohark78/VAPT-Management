package com.company.vapt.finding.service;

import com.company.vapt.finding.repository.ObservationTableRegistry;
import com.company.vapt.report.domain.ReportSectionId;
import com.company.vapt.common.logging.SanitizedLogException;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** Operator-invoked bounded copy and row-level parity scan. No method is called by Flyway/startup. */
@Service
public class ObservationBackfillService {
    private static final Logger log = LoggerFactory.getLogger(ObservationBackfillService.class);
    private static final int DEFAULT_CHUNK_SIZE = 250;
    private static final String COLUMNS = "id, finding_id, import_batch_id, report_section_id, report_import_record_id, "
            + "classification, previous_state_classification, identity_issue, observed_at, source_values, risk_rating, "
            + "risk_score, compliance_status, severity, finding_type, port, results, targets, display_name, app_tag, "
            + "ip_address, application_name, environment, owned_by, application_id, remediation_date, sla_due_at, "
            + "headcount_email, cm4, cm5, cm6, plan_application_owner_1, plan_application_owner_2, asset, public_facing_application, enrichment_run_id";
    private static final List<String> PARITY_COLUMNS = List.of(COLUMNS.replace(" ", "").split(","));

    private final EntityManager em;
    private final ObservationTableRegistry registry;
    private final TransactionTemplate transactions;

    public ObservationBackfillService(EntityManager em, ObservationTableRegistry registry,
            PlatformTransactionManager transactionManager) {
        this.em = em;
        this.registry = registry;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    /** Copies one section by UUID keyset, committing cursor and rows in the same short transaction. */
    public long backfillSection(ReportSectionId sectionId, int chunkSize) {
        int limit = boundedSize(chunkSize);
        String table = registry.dedicatedTableFor(sectionId);
        ensureProgress(sectionId);
        transactions.executeWithoutResult(s -> em.createNativeQuery(
                "update observation_backfill_progress set copy_cursor=case when copy_status='COMPLETE' then null else copy_cursor end, copy_attempts=copy_attempts+1, copy_status='RUNNING', copy_completed_at=null, verification_status='PENDING', verification_cursor=null, verified_rows=0, missing_rows=0, mismatched_rows=0, extra_rows=0, last_failure_code=null where report_section_id=:section")
                .setParameter("section", sectionId.name()).executeUpdate());
        long copiedThisCall = 0;
        try {
            while (true) {
                long chunkStarted = System.nanoTime();
                Chunk chunk = transactions.execute(s -> copyChunk(sectionId, table, limit));
                if (chunk == null || chunk.done()) return copiedThisCall;
                copiedThisCall += chunk.inserted();
                log.info("operation=observation.backfill event=chunk_completed status=SUCCESS reportType={} targetTable={} rowsScanned={} rowsCopied={} cumulativeCopied={} durationMs={}",
                        sectionId, table, chunk.selected(), chunk.inserted(), copiedThisCall,
                        Math.max(0, (System.nanoTime() - chunkStarted) / 1_000_000L));
            }
        } catch (RuntimeException failure) {
            markFailure(sectionId, "COPY_CHUNK_FAILED", true);
            log.error("operation=observation.backfill event=chunk_failed status=RETRYABLE reportType={} targetTable={} failureCode=COPY_CHUNK_FAILED errorType={}",
                    sectionId, table, failure.getClass().getSimpleName(), SanitizedLogException.from(failure));
            throw failure;
        }
    }

    private Chunk copyChunk(ReportSectionId section, String table, int limit) {
        Object cursorValue = em.createNativeQuery("select copy_cursor from observation_backfill_progress where report_section_id=:section for update")
                .setParameter("section", section.name()).getSingleResult();
        UUID cursor = uuid(cursorValue);
        String keyset = cursor == null ? "" : " and o.id > :cursor";
        var query = em.createNativeQuery("select o.id from finding_observation o where o.report_section_id=:section" + keyset
                + " and not exists (select 1 from " + table + " t where t.id=o.id) order by o.id asc");
        query.setParameter("section", section.name());
        if (cursor != null) query.setParameter("cursor", cursor);
        @SuppressWarnings("unchecked")
        List<Object> idsRaw = query.setMaxResults(limit).getResultList();
        if (idsRaw.isEmpty()) {
            em.createNativeQuery("update observation_backfill_progress set copy_status='COMPLETE', copy_completed_at=current_timestamp, copy_updated_at=current_timestamp where report_section_id=:section")
                    .setParameter("section", section.name()).executeUpdate();
            return new Chunk(0, 0, true);
        }
        List<UUID> ids = idsRaw.stream().map(ObservationBackfillService::uuid).toList();
        int inserted = em.createNativeQuery("insert into " + table + " (" + COLUMNS + ") select " + COLUMNS
                + " from finding_observation o where o.id in (:ids) and not exists (select 1 from " + table + " t where t.id=o.id)")
                .setParameter("ids", ids).executeUpdate();
        UUID last = ids.get(ids.size() - 1);
        em.createNativeQuery("update observation_backfill_progress set copy_cursor=:cursor, copied_rows=copied_rows+:inserted, copy_status='RUNNING', copy_updated_at=current_timestamp where report_section_id=:section")
                .setParameter("cursor", last).setParameter("inserted", inserted).setParameter("section", section.name()).executeUpdate();
        return new Chunk(ids.size(), inserted, false);
    }

    /** Verifies every report column in bounded pages. FAILED scans resume from the last committed cursor. */
    public List<SectionParity> verifyParity(int chunkSize) {
        int limit = boundedSize(chunkSize);
        List<SectionParity> results = new ArrayList<>();
        for (var entry : registry.allTables().entrySet()) {
            ReportSectionId section = entry.getKey();
            String table = entry.getValue();
            ensureProgress(section);
            beginVerification(section);
            try {
                while (true) {
                    long chunkStarted = System.nanoTime();
                    Chunk chunk = transactions.execute(s -> verifyChunk(section, table, limit));
                    if (chunk == null || chunk.done()) break;
                    log.info("operation=observation.parity event=chunk_completed status=RUNNING reportType={} targetTable={} rowsVerified={} durationMs={}",
                            section, table, chunk.selected(), Math.max(0, (System.nanoTime() - chunkStarted) / 1_000_000L));
                }
            } catch (RuntimeException failure) {
                markFailure(section, "PARITY_CHUNK_FAILED", false);
                log.error("operation=observation.parity event=chunk_failed status=RETRYABLE reportType={} targetTable={} failureCode=PARITY_CHUNK_FAILED errorType={}",
                        section, table, failure.getClass().getSimpleName(), SanitizedLogException.from(failure));
                throw failure;
            }
            results.add(readParity(section, table));
        }
        return List.copyOf(results);
    }

    private void beginVerification(ReportSectionId section) {
        transactions.executeWithoutResult(s -> {
            Object[] state = (Object[]) em.createNativeQuery("select copy_status, verification_status from observation_backfill_progress where report_section_id=:section for update")
                    .setParameter("section", section.name()).getSingleResult();
            if (!"COMPLETE".equals(state[0])) throw new IllegalStateException("Copy must be COMPLETE before parity verification: " + section);
            if (!"FAILED".equals(state[1])) {
                em.createNativeQuery("update observation_backfill_progress set verification_cursor=null, verified_rows=0, missing_rows=0, mismatched_rows=0, extra_rows=0 where report_section_id=:section")
                        .setParameter("section", section.name()).executeUpdate();
            }
            em.createNativeQuery("update observation_backfill_progress set verification_status='RUNNING', verification_attempts=verification_attempts+1, verification_updated_at=current_timestamp, last_failure_code=null where report_section_id=:section")
                    .setParameter("section", section.name()).executeUpdate();
        });
    }

    private Chunk verifyChunk(ReportSectionId section, String table, int limit) {
        Object cursorValue = em.createNativeQuery("select verification_cursor from observation_backfill_progress where report_section_id=:section for update")
                .setParameter("section", section.name()).getSingleResult();
        UUID cursor = uuid(cursorValue);
        String keyset = cursor == null ? "" : " and o.id > :cursor";
        var query = em.createNativeQuery("select o.id from finding_observation o where o.report_section_id=:section" + keyset + " order by o.id asc");
        query.setParameter("section", section.name());
        if (cursor != null) query.setParameter("cursor", cursor);
        @SuppressWarnings("unchecked")
        List<Object> idsRaw = query.setMaxResults(limit).getResultList();
        if (idsRaw.isEmpty()) {
            long extra = ((Number) em.createNativeQuery("select count(*) from " + table + " t where t.report_section_id=:section and not exists (select 1 from finding_observation o where o.id=t.id)")
                    .setParameter("section", section.name()).getSingleResult()).longValue();
            em.createNativeQuery("update observation_backfill_progress set extra_rows=:extra, verification_status=case when missing_rows=0 and mismatched_rows=0 and :extra=0 then 'VERIFIED' else 'MISMATCH' end, verification_completed_at=current_timestamp, verification_updated_at=current_timestamp where report_section_id=:section")
                    .setParameter("extra", extra).setParameter("section", section.name()).executeUpdate();
            return new Chunk(0, 0, true);
        }
        List<UUID> ids = idsRaw.stream().map(ObservationBackfillService::uuid).toList();
        String differences = PARITY_COLUMNS.stream().map(c -> "t." + c + " is distinct from o." + c)
                .reduce((a, b) -> a + " or " + b).orElse("false");
        long missing = ((Number) em.createNativeQuery("select count(*) from finding_observation o where o.id in (:ids) and not exists (select 1 from " + table + " t where t.id=o.id)")
                .setParameter("ids", ids).getSingleResult()).longValue();
        long mismatched = ((Number) em.createNativeQuery("select count(*) from finding_observation o join " + table + " t on t.id=o.id where o.id in (:ids) and (" + differences + ")")
                .setParameter("ids", ids).getSingleResult()).longValue();
        em.createNativeQuery("update observation_backfill_progress set verification_cursor=:cursor, verified_rows=verified_rows+:checked, missing_rows=missing_rows+:missing, mismatched_rows=mismatched_rows+:mismatched, verification_updated_at=current_timestamp where report_section_id=:section")
                .setParameter("cursor", ids.get(ids.size() - 1)).setParameter("checked", ids.size()).setParameter("missing", missing)
                .setParameter("mismatched", mismatched).setParameter("section", section.name()).executeUpdate();
        return new Chunk(ids.size(), 0, false);
    }

    private SectionParity readParity(ReportSectionId section, String table) {
        Object[] counts = (Object[]) em.createNativeQuery("select (select count(*) from finding_observation where report_section_id=:section), (select count(*) from " + table + " where report_section_id=:section), copy_status, verification_status, verified_rows, missing_rows, mismatched_rows, extra_rows from observation_backfill_progress where report_section_id=:section")
                .setParameter("section", section.name()).getSingleResult();
        return new SectionParity(section.name(), table, number(counts[0]), number(counts[1]), (String) counts[2],
                (String) counts[3], number(counts[4]), number(counts[5]), number(counts[6]), number(counts[7]));
    }

    private void ensureProgress(ReportSectionId section) {
        transactions.executeWithoutResult(s -> em.createNativeQuery("insert into observation_backfill_progress(report_section_id) select :section where not exists (select 1 from observation_backfill_progress where report_section_id=:section)")
                .setParameter("section", section.name()).executeUpdate());
    }

    private void markFailure(ReportSectionId section, String code, boolean copy) {
        try {
            transactions.executeWithoutResult(s -> em.createNativeQuery("update observation_backfill_progress set "
                    + (copy ? "copy_status='FAILED', copy_updated_at=current_timestamp" : "verification_status='FAILED', verification_updated_at=current_timestamp")
                    + ", last_failure_code=:code where report_section_id=:section")
                    .setParameter("code", code).setParameter("section", section.name()).executeUpdate());
        } catch (RuntimeException ignored) {
            // Preserve the original chunk failure; the preceding transaction still rolled back atomically.
        }
    }

    private static int boundedSize(int requested) { return Math.max(1, Math.min(1000, requested <= 0 ? DEFAULT_CHUNK_SIZE : requested)); }
    private static UUID uuid(Object value) { return value == null ? null : value instanceof UUID id ? id : UUID.fromString(value.toString()); }
    private static long number(Object value) { return ((Number) value).longValue(); }
    private record Chunk(int selected, int inserted, boolean done) { }

    public record SectionParity(String sectionId, String tableName, long legacyRows, long dedicatedRows,
            String copyStatus, String verificationStatus, long verifiedRows, long missingRows,
            long mismatchedRows, long extraRows) {
        public boolean paritySatisfied() {
            return "COMPLETE".equals(copyStatus) && "VERIFIED".equals(verificationStatus)
                    && legacyRows == dedicatedRows && missingRows == 0 && mismatchedRows == 0 && extraRows == 0;
        }
    }
}
