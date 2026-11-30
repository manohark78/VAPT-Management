package com.company.vapt.cmdb.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "cmdb_lookup_index_progress")
public class CmdbLookupIndexProgress {
    @Id
    @Column(name = "version_id", nullable = false, updatable = false)
    private UUID versionId;

    @Column(name = "last_source_row_number", nullable = false)
    private int lastSourceRowNumber;

    @Column(name = "indexed_record_count", nullable = false)
    private long indexedRecordCount;

    @Column(name = "started_at", nullable = false)
    private Instant startedAt;

    protected CmdbLookupIndexProgress() { }

    public CmdbLookupIndexProgress(UUID versionId) {
        this.versionId = versionId;
        this.startedAt = Instant.now();
    }

    public void checkpoint(int lastRow, long records) {
        lastSourceRowNumber = lastRow;
        indexedRecordCount += records;
    }

    public UUID getVersionId() { return versionId; }
    public int getLastSourceRowNumber() { return lastSourceRowNumber; }
    public long getIndexedRecordCount() { return indexedRecordCount; }
}
