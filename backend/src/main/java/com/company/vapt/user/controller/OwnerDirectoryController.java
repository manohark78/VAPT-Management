package com.company.vapt.user.controller;

import com.company.vapt.report.domain.ReportType;
import com.company.vapt.common.response.ApiResponse;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/ownership")
@PreAuthorize("hasRole('ADMIN')")
public class OwnerDirectoryController {
    private final JdbcTemplate jdbc;
    public OwnerDirectoryController(JdbcTemplate jdbc) { this.jdbc=jdbc; }

    @GetMapping
    public ApiResponse<List<Map<String,Object>>> owners(@RequestParam(defaultValue="") String search,
                                                         @RequestParam(defaultValue="0") int page) {
        String sources = Stream.of(ReportType.values()).map(t ->
            "select distinct trim(owned_by) as owner,lower(trim(owner_email)) as email,ip_address,application_name,cm5,cm6,"
            + "plan_application_owner_1,plan_application_owner_2 from "+t.name()+"_finding where lifecycle_state='OPEN'")
            .collect(java.util.stream.Collectors.joining(" union all "));
        String sql = """
            with assignments as (%s), directory as (
                select coalesce(nullif(email,''),'unidentified') as email,coalesce(nullif(owner,''),'Unidentified') as owner,
                    array_agg(distinct ip_address order by ip_address) filter(where ip_address is not null) as ips,
                    array_agg(distinct application_name order by application_name) filter(where application_name is not null) as apps,
                    array_agg(distinct cm5 order by cm5) as cm5, array_agg(distinct cm6 order by cm6) as cm6,
                    array_agg(distinct plan_application_owner_1 order by plan_application_owner_1) as plan1,
                    array_agg(distinct plan_application_owner_2 order by plan_application_owner_2) as plan2
                from assignments
                group by 1,2
                having bool_or(strpos(lower(concat_ws(' ',owner,email,ip_address,application_name,cm5,cm6)),lower(?))>0)
                order by 2,1 limit 26 offset ?
            ) select * from directory order by owner,email
            """.formatted(sources);
        var rows=jdbc.query(sql,(rs,i)->{
            Map<String,Object> row=new java.util.LinkedHashMap<>();
            row.put("owner",rs.getString("owner"));
            row.put("email",rs.getString("email"));
            for(String field:List.of("ips","apps","cm5","cm6","plan1","plan2")) {
                var values=rs.getArray(field);
                row.put(field,values==null?List.of():Stream.of((String[])values.getArray()).filter(java.util.Objects::nonNull).toList());
            }
            return row;
        },search.strip(),Math.max(0L,page)*25L);
        return ApiResponse.ok(rows,org.slf4j.MDC.get("correlationId"));
    }
}
