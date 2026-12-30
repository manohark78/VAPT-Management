package com.company.vapt.ingestion;

import com.company.vapt.ingestion.storage.LocalDiskFileStorageService;
import com.company.vapt.ingestion.storage.StorageProperties;
import com.company.vapt.report.domain.ReportType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class UploadMediaTypeDetectionTest {
    @TempDir Path root;

    @Test
    void derivesApiMediaTypeFromBytesInsteadOfMultipartHeader() {
        StorageProperties properties = new StorageProperties();
        properties.setRootDir(root.toString());
        LocalDiskFileStorageService storage = new LocalDiskFileStorageService(properties);

        var uploaded = storage.store(ReportType.internal_va,
                new ByteArrayInputStream(new byte[]{'P', 'K', 3, 4, 0, 1, 2, 3}),
                "report.csv", "text/plain", "test-user");

        assertThat(uploaded.contentType())
                .isEqualTo("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    }
}
