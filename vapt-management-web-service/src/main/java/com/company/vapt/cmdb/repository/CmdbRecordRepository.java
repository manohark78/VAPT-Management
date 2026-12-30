package com.company.vapt.cmdb.repository;

import com.company.vapt.cmdb.domain.CmdbDatasetType;
import com.company.vapt.cmdb.entity.CmdbRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Stores and reads typed CMDB rows from the three approved inventory tables. */
@Repository
public class CmdbRecordRepository {
    private static final List<String> TABLES = List.of("asset_inventory", "application_inventory", "owner_email_mapping");
    private final JdbcTemplate jdbc;
    private final ObjectMapper json = JsonMapper.builder().build();

    public CmdbRecordRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void saveChunk(UUID versionId, List<CmdbRecord> records) {
        if (records.isEmpty()) return;
        String dataset = datasetKey(versionId);
        if (List.of("SERVER", "NETWORK", "GCP").contains(dataset)) saveAssets(dataset, versionId, records);
        else if ("APPLICATION_INVENTORY".equals(dataset)) saveApplications(versionId, records);
        else if ("OWNER_EMAIL_MAPPING".equals(dataset)) saveOwners(versionId, records);
        else throw new IllegalArgumentException("Unknown CMDB dataset");
    }

    public int deleteVersionRows(UUID versionId) {
        int total = 0;
        for (String table : TABLES) total += jdbc.update("delete from " + table + " where version_id=?", versionId);
        return total;
    }

    public long countVersionRows(UUID versionId) {
        String dataset = datasetKey(versionId);
        return jdbc.queryForObject("select count(*) from " + table(dataset) + " where version_id=?", Long.class, versionId);
    }

    public long countDistinctKeys(UUID versionId) {
        String dataset = datasetKey(versionId);
        String column = switch (dataset) {
            case "SERVER", "NETWORK", "GCP" -> "hostname";
            case "APPLICATION_INVENTORY" -> "application_id";
            case "OWNER_EMAIL_MAPPING" -> "preferred_name";
            default -> throw new IllegalArgumentException("Unknown CMDB dataset");
        };
        return jdbc.queryForObject("select count(distinct " + column + ") from " + table(dataset) + " where version_id=?", Long.class, versionId);
    }

    public List<CmdbRecord> findByVersionIdOrderBySourceRowNumber(UUID versionId) {
        String dataset = datasetKey(versionId);
        return jdbc.query(selectRows(table(dataset)) + " where version_id=? order by source_row_number", ROW, versionId);
    }

    public List<CmdbRecord> findByVersionIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(
            UUID versionId, int sourceRowNumber, org.springframework.data.domain.Pageable pageable) {
        String dataset = datasetKey(versionId);
        return jdbc.query(selectRows(table(dataset)) + " where version_id=? and source_row_number>? order by source_row_number limit ?",
                ROW, versionId, sourceRowNumber, pageable.getPageSize());
    }

    public List<CmdbRecord> findAllById(Iterable<UUID> ids) {
        List<UUID> keys = new ArrayList<>(); ids.forEach(keys::add);
        if (keys.isEmpty()) return List.of();
        String placeholders = String.join(",", java.util.Collections.nCopies(keys.size(), "?"));
        List<CmdbRecord> result = new ArrayList<>();
        for (String table : TABLES) result.addAll(jdbc.query(selectRows(table) + " where id in (" + placeholders + ")", ROW, keys.toArray()));
        return result;
    }

    private void saveAssets(String dataset, UUID versionId, List<CmdbRecord> rows) {
        jdbc.batchUpdate("insert into asset_inventory(id,dataset_key,version_id,source_row_number,asset_type,hostname,ip_address,display_name,environment,owned_by,preferred_name,source_values,created_at) values(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                rows, rows.size(), (ps, row) -> {
                    Map<String,Object> fields = fields(row);
                    ps.setObject(1,row.getId()); ps.setString(2,dataset); ps.setObject(3,versionId);
                    ps.setInt(4,row.getSourceRowNumber()); ps.setString(5,dataset);
                    ps.setString(6,first(fields,"Hostname","Host")); ps.setString(7,string(fields.get("IP Address")));
                    ps.setString(8,first(fields,"Name","FQDN")); ps.setString(9,string(fields.get("Environment")));
                    ps.setString(10,string(fields.get("OwnedBy"))); ps.setString(11,string(fields.get("Preferred Name")));
                    ps.setString(12,row.getValuesJson()); ps.setTimestamp(13,Timestamp.from(java.time.Instant.now()));
                });
    }

    private void saveApplications(UUID versionId, List<CmdbRecord> rows) {
        jdbc.batchUpdate("insert into application_inventory(id,version_id,source_row_number,application_id,application_name,owner_email,preferred_name,source_values) values(?,?,?,?,?,?,?,?)",
                rows, rows.size(), (ps, row) -> {
                    Map<String,Object> fields = fields(row);
                    ps.setObject(1,row.getId()); ps.setObject(2,versionId); ps.setInt(3,row.getSourceRowNumber());
                    ps.setString(4,first(fields,"ApplicationId","Application ID"));
                    ps.setString(5,first(fields,"Application Name","Name")); ps.setString(6,string(fields.get("Email")));
                    ps.setString(7,string(fields.get("Preferred Name"))); ps.setString(8,row.getValuesJson());
                });
    }

    private void saveOwners(UUID versionId, List<CmdbRecord> rows) {
        jdbc.batchUpdate("insert into owner_email_mapping(id,version_id,source_row_number,email,preferred_name,source_values) values(?,?,?,?,?,?)",
                rows, rows.size(), (ps, row) -> {
                    Map<String,Object> fields = fields(row);
                    ps.setObject(1,row.getId()); ps.setObject(2,versionId); ps.setInt(3,row.getSourceRowNumber());
                    ps.setString(4,string(fields.get("Email"))); ps.setString(5,string(fields.get("Preferred Name")));
                    ps.setString(6,row.getValuesJson());
                });
    }

    @SuppressWarnings("unchecked") private Map<String,Object> fields(CmdbRecord row) {
        try { Map<String,Object> payload=json.readValue(row.getValuesJson(),json.getTypeFactory().constructMapType(Map.class,String.class,Object.class));
            Object values=payload.get("fields"); return values instanceof Map<?,?> map?(Map<String,Object>)map:Map.of();
        } catch(Exception e){throw new IllegalArgumentException("Invalid validated inventory row",e);}
    }
    public String datasetKey(UUID versionId) {
        return jdbc.queryForObject("select dataset_key from cmdb_import_batch where id=?", String.class, versionId);
    }
    private String table(String dataset) {
        if(List.of("SERVER","NETWORK","GCP").contains(dataset)) return "asset_inventory";
        if("APPLICATION_INVENTORY".equals(dataset)) return "application_inventory";
        if("OWNER_EMAIL_MAPPING".equals(dataset)) return "owner_email_mapping";
        throw new IllegalArgumentException("Unknown CMDB dataset");
    }
    private String selectRows(String table){return "select id,version_id,source_row_number,source_values from " + table;}
    private static String string(Object value){return value==null?null:value.toString();}
    private static String first(Map<String,Object> map,String first,String second){return map.get(first)!=null?string(map.get(first)):string(map.get(second));}
    private static final RowMapper<CmdbRecord> ROW=(ResultSet rs,int row)->new CmdbRecord(uuid(rs,"id"),uuid(rs,"version_id"),rs.getInt("source_row_number"),null,rs.getString("source_values"));
    private static UUID uuid(ResultSet rs,String column) throws SQLException {Object value=rs.getObject(column);return value instanceof UUID id?id:UUID.fromString(value.toString());}
}
