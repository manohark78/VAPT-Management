package com.company.vapt.cmdb.entity;

import java.util.UUID;

/** In-process inventory row projection; durable rows live in the typed inventory tables. */
public class CmdbRecord {
    private UUID id;
    private UUID versionId;
    private int sourceRowNumber;
    private String recordKey;
    private String valuesJson;

    protected CmdbRecord() {
    }

    public CmdbRecord(UUID versionId, int row, String key, String values) {
        this(UUID.randomUUID(), versionId, row, key, values);
    }

    public CmdbRecord(UUID id, UUID versionId, int row, String key, String values) {
        this.id = id;
        this.versionId = versionId;
        this.sourceRowNumber = row;
        this.recordKey = key;
        this.valuesJson = values;
    }

    public UUID getId() {
        return id;
    }

    public UUID getVersionId() {
        return versionId;
    }

    public String getRecordKey() {
        return recordKey;
    }

    public String getValuesJson() {
        return valuesJson;
    }

    public int getSourceRowNumber() {
        return sourceRowNumber;
    }
}

