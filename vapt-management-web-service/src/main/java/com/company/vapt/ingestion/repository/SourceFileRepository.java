package com.company.vapt.ingestion.repository;

import com.company.vapt.ingestion.entity.SourceFile;
import com.company.vapt.report.domain.ReportType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;

/** Source metadata is embedded in the report's import batch row; no shared source_file table exists. */
@Repository
public class SourceFileRepository {
    private final JdbcTemplate jdbc;
    public SourceFileRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public SourceFile save(SourceFile file) { return file; }
    public SourceFile saveAndFlush(SourceFile file) { return save(file); }
    public Optional<SourceFile> findById(UUID id) {
        for (ReportType type : ReportType.values()) {
            var rows = jdbc.query("select * from import_" + type.name() + "_batch where id=?", (rs, n) -> toFile(rs.getObject("id", UUID.class), rs.getString("file_name"), rs.getString("stored_path"), rs.getLong("file_size"), rs.getString("file_hash"), rs.getString("uploaded_by"), rs.getString("diagnostics")), id);
            if (!rows.isEmpty()) return Optional.of(rows.get(0));
        }
        return Optional.empty();
    }
    public boolean hasReportContent(ReportType section, java.time.LocalDate reportDate, String checksum) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select 1 from import_" + section.name() + "_batch where report_date=? and hash_lock=?)",
                Boolean.class, reportDate, checksum));
    }

    public Optional<SourceFile> findBySha256Checksum(String hash) {
        for (ReportType type : ReportType.values()) {
            var rows = jdbc.query("select * from import_" + type.name() + "_batch where hash_lock=? order by created_at desc", (rs, n) -> toFile(rs.getObject("id", UUID.class), rs.getString("file_name"), rs.getString("stored_path"), rs.getLong("file_size"), rs.getString("file_hash"), rs.getString("uploaded_by"), rs.getString("diagnostics")), hash);
            if (!rows.isEmpty()) return Optional.of(rows.get(0));
        }
        return Optional.empty();
    }
    public boolean existsById(UUID id) { return findById(id).isPresent(); }
    public long count() {
        long total = 0;
        for (ReportType type : ReportType.values()) total += jdbc.queryForObject("select count(*) from import_" + type.name() + "_batch", Long.class);
        return total;
    }
    public void deleteById(UUID id) { /* Batch-owned metadata is deleted with its batch. */ }
    private static SourceFile toFile(UUID id, String name, String path, long size, String hash, String owner, String diagnostics) {
        String ext = name != null && name.lastIndexOf('.') >= 0 ? name.substring(name.lastIndexOf('.') + 1) : "";
        String mime = null;
        if (diagnostics != null) {
            java.util.regex.Matcher matcher = java.util.regex.Pattern
                    .compile("\\\"detectedContentType\\\"\\s*:\\s*\\\"([A-Za-z0-9.+-]+/[A-Za-z0-9.+-]+)\\\"")
                    .matcher(diagnostics);
            if (matcher.find()) mime = matcher.group(1);
        }
        if (mime == null) mime = java.net.URLConnection.guessContentTypeFromName(name);
        return new SourceFile(id, name, path, size, mime == null ? "application/octet-stream" : mime, ext, hash, owner);
    }
}
