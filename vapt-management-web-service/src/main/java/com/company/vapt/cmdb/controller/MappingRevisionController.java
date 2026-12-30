package com.company.vapt.cmdb.controller;

import com.company.vapt.common.response.ApiResponse;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import java.util.Map;

/** Only an opaque publication revision is needed on owner and executive screens. */
@RestController
public class MappingRevisionController {
    private final JdbcTemplate db;
    public MappingRevisionController(JdbcTemplate db){this.db=db;}
    @GetMapping("/api/mapping-revision")
    @PreAuthorize("isAuthenticated()")
    public ApiResponse<Map<String,Object>> revision(){
        var rows=db.queryForList("select id,revision,status from cmdb_refresh where finished_at is not null order by id desc limit 1");
        return ApiResponse.ok(rows.isEmpty()?Map.of("id",-1,"revision",0,"status","COMPLETED"):rows.getFirst(),"mapping-revision");
    }
}
