package com.company.vapt.common.database;

import org.postgresql.PGConnection;
import org.postgresql.copy.CopyIn;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.List;
import java.util.function.Function;

/** Sends bounded batches of validated rows through the transaction's PostgreSQL connection. */
public final class PostgresBulkCopy {
    private PostgresBulkCopy() { }

    /** The table and columns are supplied by repository code, never by the uploaded file. */
    public static <T> void write(JdbcTemplate jdbc, String tableAndColumns, List<T> rows,
                                 Function<T, Object[]> values) {
        if (rows.isEmpty()) return;
        jdbc.execute((ConnectionCallback<Void>) connection -> {
            CopyIn copy = connection.unwrap(PGConnection.class).getCopyAPI()
                    .copyIn("copy " + tableAndColumns + " from stdin");
            try {
                StringBuilder buffer = new StringBuilder(64 * 1024);
                for (T row : rows) {
                    Object[] fields = values.apply(row);
                    for (int i = 0; i < fields.length; i++) {
                        if (i > 0) buffer.append('\t');
                        appendField(buffer, fields[i]);
                    }
                    buffer.append('\n');
                    if (buffer.length() >= 64 * 1024) flush(copy, buffer);
                }
                if (!buffer.isEmpty()) flush(copy, buffer);
                long inserted = copy.endCopy();
                if (inserted != rows.size()) throw new SQLException("COPY returned an unexpected row count");
            } catch (SQLException | RuntimeException failure) {
                try {
                    if (copy.isActive()) copy.cancelCopy();
                } catch (SQLException cleanupFailure) {
                    failure.addSuppressed(cleanupFailure);
                }
                throw failure;
            }
            return null;
        });
    }

    private static void flush(CopyIn copy, StringBuilder buffer) throws SQLException {
        byte[] bytes = buffer.toString().getBytes(StandardCharsets.UTF_8);
        copy.writeToCopy(bytes, 0, bytes.length);
        buffer.setLength(0);
    }

    private static void appendField(StringBuilder buffer, Object value) {
        if (value == null) {
            buffer.append("\\N");
            return;
        }
        // Timestamp.toString() omits the offset and depends on the JVM default zone.
        String text = value instanceof java.sql.Timestamp ts ? ts.toInstant().toString() : value.toString();
        for (int i = 0; i < text.length(); i++) {
            switch (text.charAt(i)) {
                case '\\' -> buffer.append("\\\\");
                case '\t' -> buffer.append("\\t");
                case '\n' -> buffer.append("\\n");
                case '\r' -> buffer.append("\\r");
                default -> buffer.append(text.charAt(i));
            }
        }
    }
}
