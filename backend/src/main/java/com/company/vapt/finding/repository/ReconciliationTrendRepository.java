package com.company.vapt.finding.repository;

import com.company.vapt.report.domain.ReportType;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

import java.util.*;

/** One grouped read of persisted per-batch finding classifications for the dashboard trend. */
@Repository
public class ReconciliationTrendRepository {
    private final NamedParameterJdbcTemplate jdbc;

    public ReconciliationTrendRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Map<UUID, TrendCounts> findByBatches(ReportType type, Collection<UUID> batchIds) {
        if (batchIds == null || batchIds.isEmpty()) return Map.of();
        String table = type.name() + "_batch_presence_all";
        String sql = "select batch_id, "
                + "count(*) filter (where classification in ('BASELINE','NEW','CARRIED','RETURNED_UNRESOLVED','REOPENED')) as open_count, "
                + "count(*) filter (where classification in ('MISSING_FROM_COMPLETE_SNAPSHOT','RESOLVED')) as closed_count, "
                + "count(*) filter (where classification in ('BASELINE','NEW')) as new_count, "
                + "count(*) filter (where classification='REOPENED') as reopened_count, "
                + "count(*) filter (where classification in ('CARRIED','RETURNED_UNRESOLVED')) as carried_count "
                + "from " + table + " where batch_id in (:batchIds) group by batch_id";
        Map<UUID, TrendCounts> result = new HashMap<>();
        jdbc.query(sql, new MapSqlParameterSource("batchIds", batchIds), rs -> {
            result.put(rs.getObject("batch_id", UUID.class), new TrendCounts(rs.getLong("open_count"),
                    rs.getLong("closed_count"), rs.getLong("new_count"), rs.getLong("reopened_count"),
                    rs.getLong("carried_count")));
        });
        return Map.copyOf(result);
    }

    public record TrendCounts(long openFindings, long closedFindings, long newFindings,
            long reopenedFindings, long carriedForwardFindings) {
        public static final TrendCounts ZERO = new TrendCounts(0, 0, 0, 0, 0);
    }
}
