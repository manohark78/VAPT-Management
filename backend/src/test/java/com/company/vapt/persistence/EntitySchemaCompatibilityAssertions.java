package com.company.vapt.persistence;

import jakarta.persistence.Column;
import jakarta.persistence.EntityManagerFactory;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import org.hibernate.Length;
import org.junit.jupiter.api.Assertions;

import javax.sql.DataSource;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** Cross-checks runtime JPA field mappings against the schema produced by Flyway. */
public final class EntitySchemaCompatibilityAssertions {
    private EntitySchemaCompatibilityAssertions() { }

    public static void assertEntityMappings(DataSource dataSource, EntityManagerFactory entityManagerFactory)
            throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            DatabaseMetaData metadata = connection.getMetaData();
            Map<String, String> tables = tableNames(metadata, connection);
            for (var entity : entityManagerFactory.getMetamodel().getEntities()) {
                Class<?> javaType = entity.getJavaType();
                Table tableMapping = javaType.getAnnotation(Table.class);
                String table = tableMapping == null || tableMapping.name().isBlank()
                        ? snake(javaType.getSimpleName()) : tableMapping.name();
                String actualTable = tables.get(table.toLowerCase(Locale.ROOT));
                Assertions.assertNotNull(actualTable, "Missing table for entity " + javaType.getName() + ": " + table);
                Map<String, ColumnInfo> columns = columns(metadata, connection, actualTable);
                for (Field field : mappedFields(javaType)) {
                    Column column = field.getAnnotation(Column.class);
                    JoinColumn join = field.getAnnotation(JoinColumn.class);
                    ManyToOne manyToOne = field.getAnnotation(ManyToOne.class);
                    if (column == null && join == null && !field.isAnnotationPresent(Id.class)) continue;
                    String name = column != null && !column.name().isBlank() ? column.name()
                            : join != null && !join.name().isBlank() ? join.name()
                            : snake(field.getName());
                    ColumnInfo actual = columns.get(name.toLowerCase(Locale.ROOT));
                    String context = javaType.getSimpleName() + "." + field.getName() + " -> " + table + "." + name;
                    Assertions.assertNotNull(actual, "Missing mapped column: " + context);
                    assertType(field.getType(), column, actual, context);
                    if (field.isAnnotationPresent(Id.class)
                            || (column != null && !column.nullable())
                            || (join != null && (!join.nullable() || (manyToOne != null && !manyToOne.optional())))) {
                        Assertions.assertEquals(DatabaseMetaData.columnNoNulls, actual.nullability,
                                "Mapping requires NOT NULL: " + context);
                    }
                    GeneratedValue generated = field.getAnnotation(GeneratedValue.class);
                    if (generated != null && generated.strategy() == GenerationType.IDENTITY) {
                        Assertions.assertEquals("YES", actual.autoIncrement,
                                "IDENTITY key must be backed by an identity column: " + context);
                    }
                    if (column != null && field.getType() == String.class && column.length() < Length.LONG32
                            && !isUnboundedText(actual.typeName)) {
                        Assertions.assertTrue(actual.size >= column.length(),
                                "Schema column is shorter than JPA mapping: " + context + " (" + actual.size
                                        + " < " + column.length() + ")");
                    }
                }
            }

            assertDefault(metadata, connection, tables, "import_batch", "complete_snapshot", "false");
            assertDefault(metadata, connection, tables, "finding", "lifecycle_version", "0");
            assertDefault(metadata, connection, tables, "finding_reconciliation_run", "baseline_findings", "0");

            // V17's six tables share FindingObservation's JPA shape while the entity remains mapped to legacy.
            Class<?> observation = entityManagerFactory.getMetamodel().entity(
                    com.company.vapt.finding.entity.FindingObservation.class).getJavaType();
            for (String table : new String[] {"internal_va_observation", "gcp_va_observation", "wiz_va_observation",
                    "appsec_findings_observation", "verizon_network_pt_observation", "verizon_gcp_pt_observation"}) {
                String actualTable = tables.get(table);
                Assertions.assertNotNull(actualTable, "Missing section observation table " + table);
                Map<String, ColumnInfo> actualColumns = columns(metadata, connection, actualTable);
                for (Field field : mappedFields(observation)) {
                    if (field.isAnnotationPresent(Transient.class)) continue;
                    Column column = field.getAnnotation(Column.class);
                    JoinColumn join = field.getAnnotation(JoinColumn.class);
                    if (column == null && join == null && !field.isAnnotationPresent(Id.class)) continue;
                    String name = column != null && !column.name().isBlank() ? column.name()
                            : join != null && !join.name().isBlank() ? join.name() : snake(field.getName());
                    Assertions.assertTrue(actualColumns.containsKey(name.toLowerCase(Locale.ROOT)),
                            "Section observation shape missing " + table + "." + name);
                }
            }
        }
    }

    private static void assertType(Class<?> javaType, Column mapping, ColumnInfo actual, String context) {
        String type = actual.typeName.toLowerCase(Locale.ROOT);
        if (javaType == UUID.class) {
            Assertions.assertTrue(type.contains("uuid"), "UUID mapping has non-UUID SQL type " + actual.typeName + ": " + context);
        } else if (javaType == Instant.class) {
            Assertions.assertTrue(type.contains("timestamptz") || (type.contains("timestamp") && type.contains("time zone")),
                    "Instant requires timestamp with time zone, found " + actual.typeName + ": " + context);
        } else if (javaType == LocalDate.class) {
            Assertions.assertEquals(Types.DATE, actual.jdbcType, "LocalDate requires DATE: " + context);
        } else if (javaType == boolean.class || javaType == Boolean.class) {
            Assertions.assertTrue(actual.jdbcType == Types.BOOLEAN || actual.jdbcType == Types.BIT,
                    "Boolean has incompatible SQL type " + actual.typeName + ": " + context);
        } else if (javaType == long.class || javaType == Long.class) {
            Assertions.assertEquals(Types.BIGINT, actual.jdbcType, "Long requires BIGINT: " + context);
        } else if (javaType == int.class || javaType == Integer.class) {
            Assertions.assertTrue(actual.jdbcType == Types.INTEGER || actual.jdbcType == Types.SMALLINT,
                    "Integer has incompatible SQL type " + actual.typeName + ": " + context);
        } else if (javaType.isEnum()) {
            Assertions.assertTrue(actual.jdbcType == Types.VARCHAR || actual.jdbcType == Types.CHAR
                            || actual.jdbcType == Types.LONGVARCHAR,
                    "String enum requires a character SQL type: " + context + " -> " + actual.typeName);
        } else if (javaType == String.class && mapping != null && mapping.length() >= Length.LONG32) {
            Assertions.assertTrue(isUnboundedText(type), "Large String requires CLOB/TEXT: " + context + " -> " + actual.typeName);
        }
    }

    private static boolean isUnboundedText(String typeName) {
        String type = typeName.toLowerCase(Locale.ROOT);
        return type.contains("text") || type.contains("clob") || type.contains("longvarchar");
    }

    private static Map<String, String> tableNames(DatabaseMetaData metadata, Connection connection) throws SQLException {
        Map<String, String> result = new HashMap<>();
        try (ResultSet rows = metadata.getTables(connection.getCatalog(), null, "%", new String[] {"TABLE"})) {
            while (rows.next()) {
                String name = rows.getString("TABLE_NAME");
                result.put(name.toLowerCase(Locale.ROOT), name);
            }
        }
        return result;
    }

    private static Map<String, ColumnInfo> columns(DatabaseMetaData metadata, Connection connection, String table)
            throws SQLException {
        Map<String, ColumnInfo> result = new HashMap<>();
        try (ResultSet rows = metadata.getColumns(connection.getCatalog(), null, table, "%")) {
            while (rows.next()) {
                String name = rows.getString("COLUMN_NAME");
                result.put(name.toLowerCase(Locale.ROOT), new ColumnInfo(rows.getInt("DATA_TYPE"),
                        rows.getString("TYPE_NAME"), rows.getInt("COLUMN_SIZE"), rows.getInt("NULLABLE"),
                        rows.getString("COLUMN_DEF"), rows.getString("IS_AUTOINCREMENT")));
            }
        }
        return result;
    }

    private static Field[] mappedFields(Class<?> type) {
        return java.util.Arrays.stream(type.getDeclaredFields())
                .filter(field -> !Modifier.isStatic(field.getModifiers()) && !field.isSynthetic())
                .toArray(Field[]::new);
    }

    private static void assertDefault(DatabaseMetaData metadata, Connection connection, Map<String, String> tables,
            String table, String column, String expected) throws SQLException {
        String actualTable = tables.get(table);
        Assertions.assertNotNull(actualTable, "Missing table for database default check: " + table);
        ColumnInfo actual = columns(metadata, connection, actualTable).get(column);
        Assertions.assertNotNull(actual, "Missing column for database default check: " + table + "." + column);
        String normalized = actual.defaultValue == null ? "" : actual.defaultValue.toLowerCase(Locale.ROOT)
                .replace("::boolean", "").replace("::integer", "").replace("(", "").replace(")", "")
                .replace("'", "").trim();
        Assertions.assertTrue(normalized.equals(expected) || normalized.equals(expected + "::boolean"),
                "Unexpected database default for " + table + "." + column + ": " + actual.defaultValue);
    }

    private static String snake(String name) {
        return name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }

    private record ColumnInfo(int jdbcType, String typeName, int size, int nullability, String defaultValue,
            String autoIncrement) { }
}
