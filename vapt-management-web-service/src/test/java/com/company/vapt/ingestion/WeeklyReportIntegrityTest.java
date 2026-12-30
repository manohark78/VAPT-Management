package com.company.vapt.ingestion;

import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.finding.repository.ReportFindingRepository;
import com.company.vapt.ingestion.domain.ImportStatus;
import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.ingestion.service.ImportBatchService;
import com.company.vapt.ingestion.service.ReportIngestionService;
import com.company.vapt.ingestion.storage.FileStorageService;
import com.company.vapt.report.domain.ReportType;
import java.time.LocalDate;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;
import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class WeeklyReportIntegrityTest {
    @Autowired ImportBatchService batches;
    @Autowired FileStorageService storage;
    @Autowired ReportIngestionService ingestion;
    @Autowired ReportFindingRepository findings;
    @Autowired JdbcTemplate jdbc;

    private SourceFile file() {
        UUID id = UUID.randomUUID();
        return new SourceFile(id, "report.csv", "uploads/" + id, 42L, "text/csv", ".csv",
                "d".repeat(64), "tester@transunion.com");
    }

    @Test void duplicateIsScopedToOneSectionAndReportDate() {
        LocalDate date = LocalDate.now().minusWeeks(1);
        var partial = batches.createBatch(ReportType.wiz_va, file(), date, false);
        UUID id = partial.getId();
        batches.transitionTo(id, ImportStatus.VALIDATING);
        batches.completeStage(id, "VALIDATING", ImportStatus.STAGING, 1L, "Validated");
        batches.completeStage(id, "STAGING", ImportStatus.STAGED_PARTIAL, 1L, "Partial");
        assertNotNull(batches.createBatch(ReportType.gcp_va, file(), date, false));
        var failure = assertThrows(ValidationException.class,
                () -> batches.createBatch(ReportType.wiz_va, file(), date, false));
        assertTrue(failure.getMessage().contains("identical content"));
    }

    @Test void unchangedWeeklyScanCanBeReceived() {
        LocalDate date = LocalDate.now().minusWeeks(1);
        var first = batches.createBatch(ReportType.wiz_va, file(), date, true);
        jdbc.update("update import_wiz_va_batch set status='COMMITTED', completed_at=now() where id=?", first.getId());
        var second = batches.createBatch(ReportType.wiz_va, file(), date.plusWeeks(1), true);
        assertNotEquals(first.getId(), second.getId());
    }

    @Test void missingCursorIgnoresStampedAndAmbiguousFindingsInAllSections() {
        for (var section : ReportType.values()) {
            UUID batch = batches.createBatch(section, file(), LocalDate.now(), true).getId();
            for (int i = 1; i <= 5; i++) {
                jdbc.update("insert into candidate_" + section.name() + "_finding "
                        + "(id," + section.getIdentityColumn() + ",lifecycle_state,last_seen_batch_id,created_at,updated_at)"
                        + " values(?,?,?,?,now(),now())", new UUID(0,i), "F"+i, i==5 ? "CLOSED" : "OPEN",
                        i==1 ? batch : UUID.randomUUID());
            }
            for (int i = 1; i <= 2; i++) {
                jdbc.update("insert into " + section.name() + "_stage (id,batch_id,source_row_number,"
                        + section.getStageIdentityColumn() + ") values(?,?,?,'F2')", UUID.randomUUID(), batch, i);
            }
            var first = findings.findOpenMissingFromBatch(section, batch, null, 1);
            assertEquals(new UUID(0,3), first.getFirst().getId());
            var second = findings.findOpenMissingFromBatch(section, batch, first.getFirst().getId(), 10);
            assertEquals(1, second.size());
            assertEquals(new UUID(0,4), second.getFirst().getId());
            assertTrue(findings.findOpenMissingFromBatch(section, batch, second.getFirst().getId(), 10).isEmpty());
        }
    }

    @Test void changedTargetAndOverriddenPartAreCountedWithoutInflatingAdditions() {
        var type = ReportType.internal_va;
        LocalDate date = LocalDate.now();
        UUID partial = batches.createBatch(type, file(), date, false).getId();
        jdbc.update("update import_internal_va_batch set status='STAGED_PARTIAL' where id=?", partial);
        var finalFile = new SourceFile(UUID.randomUUID(), "final.csv", "uploads/final", 20L, "text/csv",
                ".csv", "a".repeat(64), "tester@transunion.com");
        UUID complete = batches.createBatch(type, finalFile, date, true).getId();
        jdbc.update("insert into internal_va_finding (id,uid,targets,lifecycle_state,created_at,updated_at) "
                + "values(?,'A','original','OPEN',now(),now())", UUID.randomUUID());
        String insert = "insert into internal_va_stage (id,batch_id,source_row_number,source_uid,targets) values(?,?,?,?,?)";
        jdbc.update(insert, UUID.randomUUID(), partial, 2, "B", "staged");
        jdbc.update(insert, UUID.randomUUID(), complete, 3, "A", "other");
        jdbc.update(insert, UUID.randomUUID(), complete, 4, "B", "final");
        var impact = findings.impact(type, complete, java.util.List.of(partial));
        assertEquals(2, impact.identityConflicts());
        assertEquals(3, impact.firstConflictRow());
        assertEquals(1, impact.additions());
        assertEquals(0, impact.ambiguous());
        assertEquals(0, impact.closures());
        jdbc.update("update internal_va_stage set targets='  Original ' where batch_id=? and source_uid='A'", complete);
        assertEquals(0, findings.impact(type, complete).identityConflicts());
    }

    @Test void invalidIncomingIdentitiesCannotCloseThePublishedSnapshot() {
        jdbc.update("insert into gcp_va_finding (id,uid,targets,lifecycle_state,created_at,updated_at) "
                + "values(?,'LIVE','original','OPEN',now(),now())", UUID.randomUUID());
        String csv = "UID,Targets,Display Name,Risk Rating\n,original,Sample,High\n";
        var stored = storage.store(ReportType.gcp_va, new java.io.ByteArrayInputStream(
                csv.getBytes(java.nio.charset.StandardCharsets.UTF_8)), "invalid.csv", "text/csv", "tester@transunion.com");
        try {
            var batch = batches.createBatch(ReportType.gcp_va, stored.toEntity(), LocalDate.now(), true);
            var result = ingestion.process(batch, stored);
            assertEquals(ImportStatus.FAILED, result.getStatus());
            assertTrue(result.getErrorDetails().contains("NO_RELIABLE_IDENTITIES"));
            assertEquals(1L, findings.countCurrentOpen(ReportType.gcp_va));
        } finally {
            if (storage.exists(stored.storagePath())) storage.delete(stored.storagePath());
        }
    }
}
