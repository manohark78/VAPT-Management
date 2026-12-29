package com.company.vapt.cmdb.service;

import com.company.vapt.common.database.PostgresBulkCopy;
import com.company.vapt.enrichment.service.CmdbVersionSnapshot;
import com.company.vapt.enrichment.service.ReportToCmdbEnrichmentService;
import com.company.vapt.ingestion.entity.ImportBatch;
import com.company.vapt.report.domain.ReportType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.stream.Collectors;

/** Resolve each different input once. Only changed open findings get an audit row or a write. */
@Repository
public class MappingDeltaStore {
    private static final Map<String,String> FIELDS = new LinkedHashMap<>();
    static {
        FIELDS.put("owner_email","ownerEmailMapping,Email");
        for(String level:List.of("CM4","CM5","CM6")) FIELDS.put(level.toLowerCase(Locale.ROOT),"ownerEmailMapping,"+level);
        FIELDS.put("application_name","server,Tu_AppName");
        FIELDS.put("application_id","server,Application ID");
        FIELDS.put("owned_by","server,OwnedBy");
        FIELDS.put("environment","server,Environment");
        FIELDS.put("ip_address","server,IP Address");
        FIELDS.put("public_facing_application","server,Public Facing Application");
        FIELDS.put("asset","asset");
        for(int i=1;i<=2;i++) FIELDS.put("plan_application_owner_"+i,"applicationInventory,Plan Application Owner "+i);
    }
    private final JdbcTemplate db;
    private final ReportToCmdbEnrichmentService resolver;
    public MappingDeltaStore(JdbcTemplate db, ReportToCmdbEnrichmentService resolver) {
        this.db=db; this.resolver=resolver;
    }
    private List<String> fields(ReportType type) {
        return type==ReportType.appsec_findings_pt ? List.of("owner_email","cm4","cm5","cm6") : List.copyOf(FIELDS.keySet());
    }
    private String tuple(List<String> names,String alias) {
        return names.stream().map(n->alias+"."+n).collect(Collectors.joining(","));
    }
    private String object(List<String> names,String alias) {
        return "jsonb_build_object("+names.stream().map(n->"'"+n+"',"+alias+"."+n).collect(Collectors.joining(","))+")";
    }

    @Transactional
    public void prepare(long job, ReportType type, ImportBatch batch, CmdbVersionSnapshot snapshot,
                        BiConsumer<Integer,Integer> progress) {
        String table=type.name()+"_finding";
        String key=type==ReportType.appsec_findings_pt?"primary_owner":"targets";
        db.execute("create temp table refresh_keys on commit drop as select row_number() over () as n,k from "+
                "(select distinct "+key+" k from "+table+" where lifecycle_state='OPEN' and nullif(trim("+key+"),'') is not null) keys");
        db.execute("create unique index on refresh_keys(n)");
        db.execute("create temp table refresh_results(k text, enriched jsonb) on commit drop");
        int total=db.queryForObject("select count(*) from refresh_keys",Integer.class);
        progress.accept(0,total);
        if(total==0)return;
        var resolve=resolver.mappingResolver(batch,snapshot);
        for(int start=0;start<total;start+=2000) {
            var keys=db.queryForList("select k from refresh_keys where n>? and n<=? order by n",String.class,start,start+2000);
            var enriched=resolve.apply(keys);
            if(enriched.size()!=keys.size())throw new IllegalStateException("Incomplete CMDB resolution");
            List<Object[]> rows=new ArrayList<>(keys.size());
            for(int i=0;i<keys.size();i++)rows.add(new Object[]{keys.get(i),enriched.get(i)});
            PostgresBulkCopy.write(db,"refresh_results(k,enriched)",rows,a->a);
            progress.accept(start+keys.size(),total);
        }
        List<String> names=fields(type);
        String columns=names.stream().map(n->"enriched #>> '{"+FIELDS.get(n)+"}' as "+n).collect(Collectors.joining(","));
        // Materialize the projection once per key, including explicit nulls for lost matches.
        db.execute("create temp table refresh_mapping on commit drop as select k,"+columns+" from refresh_results");
        db.execute("analyze refresh_mapping");
        db.update("insert into cmdb_mapping_delta(job_id,section,finding_id,before_values,after_values) "+
                "select ?,?,f.id,"+object(names,"f")+","+object(names,"m")+" from "+table+" f "+
                "join refresh_mapping m on m.k=f."+key+" where f.lifecycle_state='OPEN' and ("+tuple(names,"f")+
                ") is distinct from ("+tuple(names,"m")+")",job,type.name());
    }

    public int publish(long job,ReportType type,boolean undo) {
        List<String> names=fields(type);
        String target=undo?"before_values":"after_values";
        String expected=undo?"after_values":"before_values";
        String set=names.stream().map(n->n+"=d."+target+"->>'"+n+"'").collect(Collectors.joining(","));
        return db.update("update "+type.name()+"_finding f set "+set+" from cmdb_mapping_delta d "+
                "where d.job_id=? and d.section=? and f.id=d.finding_id and f.lifecycle_state='OPEN' "+
                "and "+object(names,"f")+"=d."+expected,job,type.name());
    }
}
