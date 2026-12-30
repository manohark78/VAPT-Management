package com.company.vapt.cmdb.repository;

import com.company.vapt.cmdb.entity.CmdbRecord;
import com.company.vapt.cmdb.entity.CmdbRecordLookup;
import com.company.vapt.enrichment.service.CmdbLookupProjection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Repository;
import java.util.*;

/** Persisted lookup projection; inventory versions are never retained in application memory. */
@Repository
public class CmdbRecordLookupRepository {
    private static final Logger log=LoggerFactory.getLogger(CmdbRecordLookupRepository.class);
    private final CmdbRecordRepository records;
    private final CmdbLookupProjection projection;
    private final JdbcTemplate jdbc;
    public CmdbRecordLookupRepository(CmdbRecordRepository records, CmdbLookupProjection projection, JdbcTemplate jdbc) {
        this.records=records; this.projection=projection; this.jdbc=jdbc;
    }
    public void indexVersion(UUID versionId) {
        long started=System.nanoTime();
        String dataset=records.datasetKey(versionId);
        long existing=jdbc.queryForObject("select count(*) from cmdb_normalized_lookup where version_id=?",Long.class,versionId);
        if(existing>0) {
            log.info("operation=cmdb.lookup_index event=completed status=ALREADY_INDEXED versionId={} dataset={} rows={} durationMs={}",
                    versionId,dataset,existing,elapsedMillis(started));
            return;
        }
        int after=0; long indexed=0;
        while(true) {
            var page=records.findByVersionIdAndSourceRowNumberGreaterThanOrderBySourceRowNumberAsc(versionId,after,
                    org.springframework.data.domain.PageRequest.of(0,500));
            if(page.isEmpty()) break;
            List<Object[]> rows=new ArrayList<>();
            for(CmdbRecord record:page) for(CmdbRecordLookup key:projection.fromRecord(record,dataset))
                rows.add(new Object[]{key.getId(),versionId,dataset,key.getFieldName(),key.getValueHash(),key.getNormalizedValue(),key.getRecordId(),key.getSourceRowNumber()});
            if(!rows.isEmpty()) {
                jdbc.batchUpdate("insert into cmdb_normalized_lookup(id,version_id,dataset_key,field_name,value_hash,normalized_value,record_id,source_row_number) values(?,?,?,?,?,?,?,?)",rows);
                indexed+=rows.size();
            }
            after=page.getLast().getSourceRowNumber();
        }
        log.info("operation=cmdb.lookup_index event=completed status=SUCCESS versionId={} dataset={} rows={} durationMs={}",
                versionId,dataset,indexed,elapsedMillis(started));
    }
    public List<Object[]> countByHashes(UUID versionId,String fieldName,Collection<String> hashes) {
        if(hashes==null||hashes.isEmpty()) return List.of();
        String marks=String.join(",",Collections.nCopies(hashes.size(),"?")); List<Object> args=new ArrayList<>();args.add(versionId);args.add(fieldName);args.addAll(hashes);
        return jdbc.query("select value_hash,count(*) from cmdb_normalized_lookup where version_id=? and field_name=? and value_hash in ("+marks+") group by value_hash",(rs,n)->new Object[]{rs.getString(1),rs.getLong(2)},args.toArray());
    }
    public List<Object[]> candidateSamples(UUID versionId,String fieldName,Collection<String> hashes,int limit) {
        if(hashes==null||hashes.isEmpty()||limit<=0)return List.of();
        String marks=String.join(",",Collections.nCopies(hashes.size(),"?"));List<Object> args=new ArrayList<>();args.add(versionId);args.add(fieldName);args.addAll(hashes);args.add(limit);
        return jdbc.query("select id,record_id,value_hash,source_row_number,normalized_value from (select id,record_id,value_hash,source_row_number,normalized_value,row_number() over(partition by value_hash order by source_row_number) rn from cmdb_normalized_lookup where version_id=? and field_name=? and value_hash in ("+marks+")) q where rn<=?",(rs,n)->new Object[]{rs.getObject(1),rs.getObject(2),rs.getString(3),rs.getInt(4),rs.getString(5)},args.toArray());
    }
    public long countByVersionId(UUID versionId){return jdbc.queryForObject("select count(*) from cmdb_normalized_lookup where version_id=?",Long.class,versionId);}
    public void evict(UUID versionId){jdbc.update("delete from cmdb_normalized_lookup where version_id=?",versionId);}
    private static long elapsedMillis(long started){return Math.max(0,(System.nanoTime()-started)/1_000_000L);}
}

