package com.company.vapt.cmdb.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Serializes creation of CMDB upload drafts per dataset, including the first upload. */
@Repository
public class CmdbDatasetUploadLockRepository {
    private final JdbcTemplate jdbc;

    public CmdbDatasetUploadLockRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void lock(String datasetKey) {
        jdbc.queryForObject("select dataset_key from cmdb_dataset_upload_lock where dataset_key=? for update",
                String.class, datasetKey);
    }
}
