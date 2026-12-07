package com.company.vapt.enrichment.repository;

import com.company.vapt.enrichment.entity.EnrichmentRun;
import com.company.vapt.enrichment.entity.ReportRecordEnrichment;
import com.company.vapt.ingestion.entity.ReportImportRecord;
import com.company.vapt.report.domain.ReportType;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Per-record enrichment API data in the report-specific lineage table. */
@Repository
public class ReportRecordEnrichmentRepository {
    private final NamedParameterJdbcTemplate jdbc;
    private final EnrichmentRunRepository runs;
    public ReportRecordEnrichmentRepository(NamedParameterJdbcTemplate jdbc, EnrichmentRunRepository runs) {
        this.jdbc = jdbc; this.runs = runs;
    }

    public void saveAll(Collection<ReportRecordEnrichment> results) {
        for (ReportRecordEnrichment result : results) {
            EnrichmentRun run = result.getEnrichmentRun();
            String table = table(run);
            MapSqlParameterSource p = new MapSqlParameterSource()
                    .addValue("id", result.getId()).addValue("batch", run.getImportBatch().getId())
                    .addValue("run", run.getId()).addValue("finding", null)
                    .addValue("row", result.getSourceRowNumber()).addValue("ordinal", result.getTargetOrdinal())
                    .addValue("target", result.getOriginalTarget()).addValue("type", result.getTargetType())
                    .addValue("status", result.getTargetMatchStatus()).addValue("reason", result.getMatchReason())
                    .addValue("method", result.getMatchMethod()).addValue("display", result.getApplicationDisplay())
                    .addValue("appStatus", result.getApplicationNameStatus()).addValue("ownerStatus", result.getOwnerResolutionStatus())
                    .addValue("applicationStatus", result.getApplicationResolutionStatus())
                    .addValue("enriched", result.getEnrichedValuesJson()).addValue("candidates", result.getCandidateDetailsJson())
                    .addValue("versions", versions(run)).addValue("created", Timestamp.from(result.getCreatedAt()));
            jdbc.update("insert into " + table + " (id,batch_id,run_id,finding_id,source_row_number,target_ordinal,original_target,target_type,target_match_status,match_reason,match_method,application_display,application_name_status,owner_resolution_status,application_resolution_status,enriched_values,candidate_details,cmdb_versions_used,created_at) "
                    + "values (:id,:batch,:run,:finding,:row,:ordinal,:target,:type,:status,:reason,:method,:display,:appStatus,:ownerStatus,:applicationStatus,:enriched,:candidates,:versions,:created)", p);
        }
    }

    public long count() {
        long total=0;
        for(ReportType type:ReportType.values())
            total+=jdbc.getJdbcTemplate().queryForObject("select count(*) from "+type.name()+"_enrichment_lineage",Long.class);
        return total;
    }

    public Page<ReportRecordEnrichment> findByEnrichmentRunIdOrderBySourceRowNumberAsc(UUID runId, Pageable page) { return page(runId,null,page); }
    public Page<ReportRecordEnrichment> findByEnrichmentRunIdAndTargetMatchStatusOrderBySourceRowNumberAsc(UUID runId,String status,Pageable page) { return page(runId,status,page); }

    public List<ReportRecordEnrichment> findByEnrichmentRunIdAndSourceRowNumberIn(UUID runId, Collection<Integer> rowNumbers) {
        if (rowNumbers.isEmpty()) return List.of();
        EnrichmentRun run=runs.findById(runId).orElseThrow();
        MapSqlParameterSource p=new MapSqlParameterSource().addValue("run",runId).addValue("rows",rowNumbers);
        return jdbc.query("select * from "+table(run)+" where run_id=:run and source_row_number in (:rows) order by source_row_number,target_ordinal",p,(rs,n)->map(rs,run));
    }

    /** Compatibility method for callers that still hold source-record IDs. */
    public List<ReportRecordEnrichment> findByEnrichmentRunIdAndSourceRecordIdIn(UUID runId, Collection<UUID> sourceIds) {
        if(sourceIds.isEmpty())return List.of();
        return findByEnrichmentRunIdOrderBySourceRowNumberAsc(runId,Pageable.unpaged()).getContent().stream()
                .filter(row->sourceIds.contains(row.getSourceRecord().getId())).toList();
    }

    private Page<ReportRecordEnrichment> page(UUID runId,String status,Pageable page) {
        EnrichmentRun run=runs.findById(runId).orElseThrow();
        String filter=status==null?"":" and target_match_status=:status";
        MapSqlParameterSource p=new MapSqlParameterSource().addValue("run",runId);
        if(status!=null)p.addValue("status",status);
        String base="select * from "+table(run)+" where run_id=:run"+filter;
        List<ReportRecordEnrichment> items;
        if(page.isUnpaged())items=jdbc.query(base+" order by source_row_number,target_ordinal",p,(rs,n)->map(rs,run));
        else {p.addValue("limit",page.getPageSize()).addValue("offset",page.getOffset());items=jdbc.query(base+" order by source_row_number,target_ordinal limit :limit offset :offset",p,(rs,n)->map(rs,run));}
        Long total=jdbc.queryForObject("select count(*) from "+table(run)+" where run_id=:run"+filter,p,Long.class);
        return new PageImpl<>(items,page,total==null?0:total);
    }

    private ReportRecordEnrichment map(ResultSet rs,EnrichmentRun run)throws SQLException {
        int row=rs.getInt("source_row_number");
        UUID sourceId=ReportImportRecord.sourceId(run.getImportBatch().getId(),row);
        ReportImportRecord source=ReportImportRecord.restore(sourceId,run.getImportBatch(),row);
        Timestamp created=rs.getTimestamp("created_at");
        return ReportRecordEnrichment.restore(rs.getObject("id",UUID.class),run,source,row,rs.getInt("target_ordinal"),
                rs.getString("original_target"),rs.getString("target_type"),rs.getString("target_match_status"),
                rs.getString("match_reason"),rs.getString("match_method"),rs.getString("application_display"),
                rs.getString("application_name_status"),rs.getString("owner_resolution_status"),rs.getString("application_resolution_status"),
                rs.getString("enriched_values"),rs.getString("candidate_details"),created==null?Instant.EPOCH:created.toInstant());
    }

    private static String table(EnrichmentRun run){return run.getReportType()+"_enrichment_lineage";}
    private String versions(EnrichmentRun r){
        try {return tools.jackson.databind.json.JsonMapper.builder().build().writeValueAsString(Map.of(
                "server",value(r.getServerVersionId()),"network",value(r.getNetworkVersionId()),"gcp",value(r.getGcpVersionId()),
                "ownerEmailMapping",value(r.getOwnerEmailMappingVersionId()),"applicationInventory",value(r.getApplicationInventoryVersionId())));}
        catch(Exception e){throw new IllegalStateException("Could not serialize CMDB lineage versions",e);}
    }
    private static String value(UUID id){return id==null?"":id.toString();}
}
