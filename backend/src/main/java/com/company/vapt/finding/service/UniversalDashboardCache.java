package com.company.vapt.finding.service;

import com.company.vapt.finding.dto.response.DashboardDto;
import com.company.vapt.report.domain.ReportSectionRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Value;

import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Bounded 60-second TTL cache for report dashboard queries across all 6 report types.
 * Cache keys include the authenticated user's scope identity so user-scoped results are never shared across users.
 */
@Service
public class UniversalDashboardCache {

    private static final Logger log = LoggerFactory.getLogger(UniversalDashboardCache.class);
    private static final long TTL_MILLIS = 60_000L;
    private static final int MAX_ENTRIES = 1000;

    private final FindingWorkspaceService workspaceService;
    private final ReportSectionRegistry registry;
    @Value("${vapt.dashboard.cache.enabled:true}")
    private boolean cacheEnabled;
    private final ConcurrentHashMap<String, CacheEntry> cache = new ConcurrentHashMap<>();

    private final org.springframework.jdbc.core.JdbcTemplate db;
    public UniversalDashboardCache(FindingWorkspaceService workspaceService, ReportSectionRegistry registry,
                                   org.springframework.jdbc.core.JdbcTemplate db) {
        this.db=db;
        this.workspaceService = workspaceService;
        this.registry = registry;
    }

    public DashboardDto getDashboard(
            String reportType,
            String application,
            String appTag,
            String riskRating,
            String compliance,
            String environment,
            String asset,
            String publicFacing,
            Authentication auth) {
        String canonical = registry.resolve(reportType).name();
        FindingWorkspaceService.UserContext user = workspaceService.context(auth);
        if (!cacheEnabled) {
            return workspaceService.dashboard(canonical, auth, application, appTag, riskRating, compliance,
                    environment, asset, publicFacing);
        }
        // A response computed across publication can only populate the earlier revision's key.
        String revision=db.queryForObject("select coalesce((select id::text||':'||(reversed_at is not null)::text "+
                "from cmdb_refresh where finished_at is not null order by id desc limit 1),'0')",String.class);
        String key = revision+"|" + buildKey(canonical, user, application, appTag, riskRating, compliance, environment, asset, publicFacing);

        long now = System.currentTimeMillis();
        CacheEntry existing = cache.get(key);
        if (existing != null && !existing.isExpired(now)) {
            log.debug("Dashboard cache HIT for reportType={} user={}", canonical, user.userId());
            return existing.dto();
        }

        log.debug("Dashboard cache MISS for reportType={} user={} - calculating", canonical, user.userId());
        DashboardDto computed = workspaceService.dashboard(
                canonical, auth, application, appTag, riskRating, compliance, environment, asset, publicFacing);
        if (computed != null) {
            if (cache.size() >= MAX_ENTRIES) {
                evictStaleCache();
                if (cache.size() >= MAX_ENTRIES) {
                    cache.clear();
                }
            }
            cache.put(key, new CacheEntry(canonical, computed, now + TTL_MILLIS));
        }
        return computed;
    }

    @Scheduled(fixedRate = 60_000L)
    public void evictStaleCache() {
        long now = System.currentTimeMillis();
        cache.entrySet().removeIf(entry -> entry.getValue().isExpired(now));
    }

    public void invalidate(String reportType) {
        if (reportType == null || reportType.isBlank()) {
            cache.clear();
            return;
        }
        String canonical;
        try {
            canonical = registry.resolve(reportType).name();
        } catch (Exception ignored) {
            canonical = reportType;
        }
        String target = canonical;
        cache.entrySet().removeIf(entry -> target.equals(entry.getValue().reportType()));
        log.info("Invalidated dashboard cache for {}", target);
    }

    public void invalidateAll() {
        cache.clear();
    }

    private static String buildKey(
            String reportType,
            FindingWorkspaceService.UserContext user,
            String application,
            String appTag,
            String riskRating,
            String compliance,
            String environment,
            String asset,
            String publicFacing) {
        return String.join("|",
                reportType,
                user.admin() ? "ADMIN" : "USER:" + user.userId(),
                Objects.toString(application, ""),
                Objects.toString(appTag, ""),
                Objects.toString(riskRating, ""),
                Objects.toString(compliance, ""),
                Objects.toString(environment, ""),
                Objects.toString(asset, ""),
                Objects.toString(publicFacing, ""));
    }

    private record CacheEntry(String reportType, DashboardDto dto, long expiresAtMillis) {
        boolean isExpired(long nowMillis) {
            return nowMillis >= expiresAtMillis;
        }
    }
}
