package com.company.vapt.cmdb.entity;

import java.util.UUID;

/** In-process search projection for one nonblank field value in an immutable CMDB version. */
public class CmdbRecordLookup {
    private UUID id;
    private UUID versionId;
    private UUID recordId;
    private int sourceRowNumber;
    private String fieldName;
    private String valueHash;
    private String normalizedValue;

    protected CmdbRecordLookup() { }

    public CmdbRecordLookup(UUID versionId, UUID recordId, int sourceRowNumber,
                            String fieldName, String valueHash, String normalizedValue) {
        this.id = UUID.randomUUID();
        this.versionId = versionId;
        this.recordId = recordId;
        this.sourceRowNumber = sourceRowNumber;
        this.fieldName = fieldName;
        this.valueHash = valueHash;
        this.normalizedValue = normalizedValue;
    }

    public UUID getId() { return id; }
    public UUID getVersionId() { return versionId; }
    public UUID getRecordId() { return recordId; }
    public int getSourceRowNumber() { return sourceRowNumber; }
    public String getFieldName() { return fieldName; }
    public String getValueHash() { return valueHash; }
    public String getNormalizedValue() { return normalizedValue; }
}

