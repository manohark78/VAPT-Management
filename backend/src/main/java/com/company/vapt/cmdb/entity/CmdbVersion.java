package com.company.vapt.cmdb.entity;

import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

@Entity
@Table(name="cmdb_import_batch", indexes = {
        @Index(name = "idx_cmdb_batch_dataset_time", columnList = "dataset_key, created_at"),
        @Index(name = "idx_cmdb_batch_status", columnList = "status")
})
public class CmdbVersion {
    @Id private UUID id;
    @Column(name="dataset_key", nullable=false, length=40) private String datasetKey;
    @Column(name="file_name", nullable=false) private String originalFilename;
    @Column(name="stored_path", nullable=false, length=500) private String storagePath;
    @Column(name="file_hash", nullable=false, length=64) private String checksum;
    @Column(name="hash_lock", unique=true, length=64) private String hashLock;
    @Column(name="file_size", nullable=false) private long fileSize;
    @Column(name="uploaded_by", nullable=false) private String uploadedBy;
    @Column(nullable=false, length=24) private String status;
    @Column(name="heartbeat_at") private Instant heartbeatAt;
    @Column(name="stage", length=50) private String stage;
    @Column(name="rows_done", nullable=false) private long processedRows;
    @Column(name="total_rows", nullable=false) private long totalRows;
    @Column(name="rejected_rows", nullable=false) private long rejectedRows;
    @Column(name="sheet_index") private Integer sheetIndex;
    @Column(name="sheet_name") private String sheetName;
    @Column(name="header_row") private Integer headerRow;
    @JdbcTypeCode(SqlTypes.VARCHAR) @Column(name="mapping_text") private String mappingJson;
    @JdbcTypeCode(SqlTypes.VARCHAR) @Column(name="inspection_text") private String inspectionJson;
    @JdbcTypeCode(SqlTypes.VARCHAR) @Column(name="profile_text") private String profileJson;
    @JdbcTypeCode(SqlTypes.VARCHAR) @Column(name="diagnostics") private String diagnosticsJson;
    @Column(name="created_at", nullable=false) private Instant createdAt;
    @Column(name="completed_at") private Instant completedAt;
    @Column(name="effective_date") private LocalDate effectiveDate;
    protected CmdbVersion() { }
    public CmdbVersion(UUID id, String datasetKey, String filename, String storagePath, String checksum, long sizeBytes, String user) {
        this(id, datasetKey, filename, storagePath, checksum, sizeBytes, user, LocalDate.now());
    }
    public CmdbVersion(UUID id, String datasetKey, String filename, String storagePath, String checksum, long sizeBytes, String user, LocalDate effectiveDate) {
        this.id=id; this.datasetKey=datasetKey; this.originalFilename=filename; this.storagePath=storagePath;
        this.checksum=checksum; this.fileSize=sizeBytes; this.hashLock=scopedHashLock(datasetKey, checksum); this.uploadedBy=user; this.status="INSPECTING"; this.createdAt=Instant.now(); this.effectiveDate=effectiveDate;
    }
    public static String scopedHashLock(String datasetKey, String checksum) {
        if (checksum == null) return null;
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] bytes = digest.digest((datasetKey + ":" + checksum).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(bytes);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
    public void complete(int sheet, String name, int header, String mapping, String profile, long total, long processed) {
        sheetIndex=sheet; sheetName=name; headerRow=header; mappingJson=mapping; profileJson=profile;
        totalRows=total; processedRows=processed; rejectedRows=Math.max(0,total-processed); status="READY"; stage="READY"; completedAt=Instant.now();
    }
    public void fail(String diagnostics) { status="FAILED"; stage="FAILED"; hashLock=null; diagnosticsJson=diagnostics; completedAt=Instant.now(); }
    public void setInspection(String inspection) { inspectionJson=inspection; }
    public void cancel() {
        if (!"INSPECTING".equals(status) && !"PROCESSING".equals(status))
            throw new com.company.vapt.common.exception.ValidationException("Only pending versions can be cancelled");
        status="CANCELLED"; stage=status; hashLock=null; completedAt=Instant.now();
        diagnosticsJson="{\"code\":\"CANCELLED\"}";
    }
    public void markProcessing() { if(!"INSPECTING".equals(status)) throw new IllegalStateException("Upload is not awaiting confirmation"); status="PROCESSING"; stage="PROCESSING"; heartbeatAt=Instant.now(); }
    public void recordChunk(int count) { processedRows += count; heartbeatAt=Instant.now(); }
    public Instant getHeartbeatAt() { return heartbeatAt; }
    public void setCounts(long total,long processed,long rejected) { totalRows=total; processedRows=processed; rejectedRows=rejected; }
    public String getInspectionJson(){return inspectionJson;}
    public void activate() { if (!"READY".equals(status)) throw new IllegalStateException("Only ready versions can be activated"); stage="ACTIVE"; }
    public void deactivate() { if ("ACTIVE".equals(stage)) stage="READY"; }
    public UUID getId(){return id;} public String getDatasetKey(){return datasetKey;} public String getOriginalFilename(){return originalFilename;}
    public String getStoragePath(){return storagePath;} public String getChecksum(){return checksum;} public String getUploadedBy(){return uploadedBy;}
    public String getStatus(){return status;} public boolean isActive(){return "ACTIVE".equals(stage);} public long getFileSize(){return fileSize;} public String getHashLock(){return hashLock;} public long getTotalRows(){return totalRows;}
    public long getProcessedRows(){return processedRows;} public long getRejectedRows(){return rejectedRows;} public Integer getSheetIndex(){return sheetIndex;}
    public String getSheetName(){return sheetName;} public Integer getHeaderRow(){return headerRow;} public String getMappingJson(){return mappingJson;}
    public String getProfileJson(){return profileJson;} public String getDiagnosticsJson(){return diagnosticsJson;} public Instant getCreatedAt(){return createdAt;}
    public Instant getCompletedAt(){return completedAt;}
    public LocalDate getEffectiveDate(){return effectiveDate;}
}

