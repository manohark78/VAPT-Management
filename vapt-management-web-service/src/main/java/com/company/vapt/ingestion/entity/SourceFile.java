package com.company.vapt.ingestion.entity;

import java.time.Instant;
import java.util.UUID;

/**
 * JPA entity representing metadata for an immutable uploaded source file.
 * The physical file contents are kept strictly on local disk outside the web root.
 */
public class SourceFile {

    private UUID id;

    private String originalFilename;

    private String storagePath;

    private long fileSizeBytes;

    private String contentType;

    private String fileExtension;

    private String sha256Checksum;

    private String uploadedBy;

    private Instant uploadedAt;

    protected SourceFile() {
        // Required by JPA
    }

    public SourceFile(
            UUID id,
            String originalFilename,
            String storagePath,
            long fileSizeBytes,
            String contentType,
            String fileExtension,
            String sha256Checksum,
            String uploadedBy
    ) {
        this.id = id != null ? id : UUID.randomUUID();
        this.originalFilename = originalFilename;
        this.storagePath = storagePath;
        this.fileSizeBytes = fileSizeBytes;
        this.contentType = contentType;
        this.fileExtension = fileExtension;
        this.sha256Checksum = sha256Checksum;
        this.uploadedBy = uploadedBy;
        this.uploadedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getOriginalFilename() {
        return originalFilename;
    }

    public String getStoragePath() {
        return storagePath;
    }

    public long getFileSizeBytes() {
        return fileSizeBytes;
    }

    public String getContentType() {
        return contentType;
    }

    public String getFileExtension() {
        return fileExtension;
    }

    public String getSha256Checksum() {
        return sha256Checksum;
    }

    public String getUploadedBy() {
        return uploadedBy;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }
}

