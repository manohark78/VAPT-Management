package com.company.vapt.ingestion.storage;

import com.company.vapt.common.exception.ValidationException;
import com.company.vapt.report.domain.ReportType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;

/**
 * Production implementation of FileStorageService storing source files on local disk
 * outside the application web root with streaming SHA-256 calculation and immutability guarantees.
 */
@Service
public class LocalDiskFileStorageService implements FileStorageService {

    private static final Logger log = LoggerFactory.getLogger(LocalDiskFileStorageService.class);
    private static final int BUFFER_SIZE = 8192; // 8 KB bounded buffer

    private final StorageProperties properties;

    public LocalDiskFileStorageService(StorageProperties properties) {
        this.properties = properties;
        initStorageDirectory();
    }

    private void initStorageDirectory() {
        try {
            Path root = properties.getRootPath();
            if (!Files.exists(root)) {
                Files.createDirectories(root);
                log.info("Initialized secure storage root directory at: {}", root);
            }
        } catch (IOException e) {
            throw new StorageException("Failed to initialize storage root directory", e);
        }
    }

    @Override
    public StoredFile store(
            ReportType sectionId,
            InputStream inputStream,
            String originalFilename,
            String declaredContentType,
            String uploadedBy
    ) {
        if (sectionId == null) {
            throw new ValidationException("Report section ID must not be null");
        }
        if (inputStream == null) {
            throw new ValidationException("Input stream must not be null");
        }
        if (originalFilename == null || originalFilename.trim().isEmpty()) {
            throw new ValidationException("Original filename must not be empty");
        }

        // 1. Validate original filename and detect path traversal attempts
        validateFilenameSafety(originalFilename);
        String extension = extractAndValidateExtension(originalFilename);

        // 2. Generate UUID storage identifier and relative path
        UUID fileId = UUID.randomUUID();
        String relativeStoragePath = sectionId.name() + "/" + fileId + ".dat";
        Path targetPath = resolvePath(relativeStoragePath);

        // 3. Ensure section subdirectory exists safely
        try {
            Files.createDirectories(targetPath.getParent());
        } catch (IOException e) {
            throw new StorageException("Failed to create section directory for " + sectionId.name(), e);
        }

        // 4. Stream data to disk using bounded 8KB buffer with concurrent SHA-256 hashing
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new StorageException("SHA-256 algorithm not available in JVM", e);
        }

        long totalBytesWritten = 0;
        try (DigestInputStream dis = new DigestInputStream(inputStream, digest);
             OutputStream out = Files.newOutputStream(targetPath, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {

            byte[] buffer = new byte[BUFFER_SIZE];
            int bytesRead;

            while ((bytesRead = dis.read(buffer)) != -1) {
                totalBytesWritten += bytesRead;

                if (totalBytesWritten > properties.getMaxFileSizeBytes()) {
                    throw new ValidationException(String.format("File size exceeds maximum permitted limit (%d MB)", properties.getMaxFileSizeBytes() / (1024 * 1024)));
                }

                out.write(buffer, 0, bytesRead);
            }

            out.flush();
        } catch (Exception ex) {
            // Delete partial file on failure
            deleteQuietly(targetPath);
            if (ex instanceof ValidationException ve) {
                throw ve;
            }
            throw new StorageException("Failed to write uploaded file to disk", ex);
        }

        // 5. Validate non-empty file
        if (totalBytesWritten == 0) {
            deleteQuietly(targetPath);
            throw new ValidationException("Uploaded file is empty");
        }

        // Detect the actual supported format from stored bytes. The suffix is retained
        // for API compatibility but does not control parsing or media type.
        String detectedFormat;
        try {
            detectedFormat = com.company.vapt.workbook.WorkbookReader.detectFormat(targetPath);
        } catch (IllegalArgumentException unsupported) {
            deleteQuietly(targetPath);
            throw new ValidationException("File content is not a readable CSV, XLS, or XLSX workbook");
        }

        String sha256Hex = HexFormat.of().formatHex(digest.digest());
        // The response media type is derived from the stored bytes. Multipart headers and
        // filename suffixes are caller-controlled and are not used as the detection source.
        String contentType = determineDefaultContentType(detectedFormat);

        log.info("Stored source file: section={}, fileId={}, size={} bytes, sha256={}",
                sectionId.name(), fileId, totalBytesWritten, sha256Hex);

        return new StoredFile(
                fileId,
                originalFilename.trim(),
                relativeStoragePath,
                totalBytesWritten,
                contentType,
                extension,
                sha256Hex,
                (uploadedBy != null && !uploadedBy.trim().isEmpty()) ? uploadedBy.trim() : "SYSTEM",
                Instant.now()
        );
    }

    @Override
    public InputStream openStream(String storagePath) {
        Path path = resolvePath(storagePath);
        if (!Files.exists(path)) {
            throw new StorageException("Stored file not found: " + storagePath);
        }
        try {
            return Files.newInputStream(path, StandardOpenOption.READ);
        } catch (IOException e) {
            throw new StorageException("Failed to open stream for stored file: " + storagePath, e);
        }
    }

    @Override
    public boolean exists(String storagePath) {
        if (storagePath == null || storagePath.trim().isEmpty()) {
            return false;
        }
        try {
            Path path = resolvePath(storagePath);
            return Files.exists(path) && Files.isRegularFile(path);
        } catch (Exception e) {
            return false;
        }
    }

    @Override
    public void delete(String storagePath) {
        Path path = resolvePath(storagePath);
        try {
            Files.deleteIfExists(path);
        } catch (IOException e) {
            throw new StorageException("Failed to delete stored file: " + storagePath, e);
        }
    }

    @Override
    public Path resolvePath(String storagePath) {
        if (storagePath == null || storagePath.trim().isEmpty()) {
            throw new ValidationException("Storage path must not be empty");
        }

        Path root = properties.getRootPath();
        Path resolved = root.resolve(storagePath).normalize();

        // Enforce path traversal protection: resolved path must be within storage root
        if (!resolved.startsWith(root)) {
            throw new ValidationException("Path traversal attempt detected in storage path: " + storagePath);
        }

        return resolved;
    }

    private void validateFilenameSafety(String filename) {
        if (filename.contains("..") || filename.contains("/") || filename.contains("\\")) {
            throw new ValidationException("Path traversal or illegal path characters detected in filename: " + filename);
        }
    }

    private String extractAndValidateExtension(String filename) {
        int dotIndex = filename.lastIndexOf('.');
        if (dotIndex == -1 || dotIndex == filename.length() - 1) {
            throw new ValidationException("File must have a valid extension (.csv, .xlsx, or .xls)");
        }

        String extension = filename.substring(dotIndex).toLowerCase();
        if (!properties.getAllowedExtensions().contains(extension)) {
            throw new ValidationException("Unsupported file extension: " + extension + ". Allowed: " + properties.getAllowedExtensions());
        }

        return extension;
    }

    private String determineDefaultContentType(String extension) {
        return switch (extension) {
            case ".csv" -> "text/csv";
            case ".xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case ".xls" -> "application/vnd.ms-excel";
            default -> "application/octet-stream";
        };
    }

    private void deleteQuietly(Path path) {
        if (path != null) {
            try {
                Files.deleteIfExists(path);
            } catch (IOException ignored) {
                // Best effort cleanup
            }
        }
    }
}

