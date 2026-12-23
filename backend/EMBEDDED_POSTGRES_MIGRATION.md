# Embedded PostgreSQL 18.7 Migration Guide

## Overview

Development and automated tests use Embedded PostgreSQL 18.7. Production uses the configured PostgreSQL service.

## Why PostgreSQL Instead of H2?

- **Better Performance**: Significantly improved enrichment and reconciliation process performance
- **Production Parity**: Same PostgreSQL engine as UAT/Prod environments
- **Zero Migration Effort**: No code changes needed when deploying to UAT/Prod
- **Single Migration Path**: Maintain only PostgreSQL migrations, not H2 + PostgreSQL

## Prerequisites

- Java 21
- Maven 3.8+
- Microsoft Visual C++ 2013 Redistributable (usually pre-installed on enterprise Windows laptops)

## Starting the Application

```bash
mvn -Pdev spring-boot:run -Dspring-boot.run.profiles=dev
```

Or using your IDE with the `dev` profile active.

**Startup Logs:**
```
============================================================
Starting Embedded PostgreSQL 18.7...
============================================================
✓ Embedded PostgreSQL 18.7 started successfully on port 5432
✓ Connection URL: jdbc:postgresql://localhost:5432/postgres
✓ Username: postgres | Password: postgres
✓ External tools (pgAdmin/DBVisualizer) can connect while app is running
============================================================
```

## Database Connection Details

### For Development (Embedded PostgreSQL)

- **Host**: `localhost`
- **Port**: `5432`
- **Database**: `postgres`
- **Username**: `postgres`
- **Password**: `postgres`

### External Tools (pgAdmin/DBVisualizer)

You can connect to the embedded PostgreSQL while the application is running:

1. Start the Spring Boot application
2. Open pgAdmin or DBVisualizer
3. Create new connection with the credentials above
4. You can now browse tables, execute queries, and inspect the schema

**Note:** The PostgreSQL server only runs while the application is running. Its database files persist in the configured data directory after shutdown.

## Data Persistence

**Important:** Development data persists across application restarts in `./data/embedded-postgres-data`. Automated tests use `./target/test-embedded-postgres-data`.

**Workflow:**
1. Start the application
2. Flyway migrations run automatically and create the schema
3. Manually upload test data via the UI/API
4. Perform testing and development
5. Stop the application; PostgreSQL shuts down cleanly
6. Next startup reuses the data directory and existing schema

This approach ensures:
- Clean state for each testing session
- No data corruption or conflicts
- Realistic testing scenarios (similar to UAT database refresh)

## Troubleshooting

### Port 5432 Already in Use

**Problem:** Another PostgreSQL instance is running on port 5432.

**Solution:**
1. Stop any running PostgreSQL services
2. Or change the port in `EmbeddedPostgresConfiguration.java`:
   ```java
   .setPort(5433) // Change to different port
   ```
3. Update `application-dev.yml` datasource URL to match the new port

### Application Fails to Start - PostgreSQL Error

**Problem:** Embedded PostgreSQL fails to start with native library errors.

**Solution:**
- Ensure Microsoft Visual C++ 2013 Redistributable is installed (usually pre-installed)
- Check application logs for specific error messages
- Verify `./data/embedded-postgres-data` directory is accessible and has write permissions

### Slow First Startup

**Expected Behavior:** First startup extracts PostgreSQL binaries (~30-40MB) to `./data/embedded-postgres-data`.

**Subsequent Startups:** Much faster as binaries are already extracted.

### Cannot Connect with pgAdmin/DBVisualizer

**Problem:** Connection refused or timeout.

**Solutions:**
1. Ensure the Spring Boot application is running (embedded PostgreSQL only runs with the app)
2. Verify port 5432 is correct
3. Check firewall settings if using remote desktop or VPN
4. Try connecting to `127.0.0.1` instead of `localhost`

### Tests Failing with SQL Syntax Errors

**Problem:** Some tests still reference H2-specific syntax.

**Solution:**
- All test configurations have been updated to use PostgreSQL
- If you encounter H2 references, update the test to use embedded PostgreSQL connection:
  ```java
  DriverManagerDataSource dataSource = new DriverManagerDataSource(
      "jdbc:postgresql://localhost:5432/postgres", "postgres", "postgres");
  ```

## Migration Summary

### What Changed

| Aspect | Before (H2) | After (PostgreSQL 18.7) |
|--------|-------------|-------------------------|
| **Database Engine** | H2 (in-memory/file) | Embedded PostgreSQL 18.7 |
| **Connection URL** | `jdbc:h2:file:./data/vaptdb` | `jdbc:postgresql://localhost:5432/postgres` |
| **Driver** | `org.h2.Driver` | `org.postgresql.Driver` |
| **Flyway Migrations** | `db/migration/h2` | `db/migration/postgresql` |
| **Console** | H2 Console (`/h2-console`) | pgAdmin/DBVisualizer (external) |
| **Data Persistence** | File-based, persists | Fresh on each restart |
| **Performance** | Slower for large datasets | Optimized for PostgreSQL |

### What Stayed the Same

- ✅ All Java code (entities, repositories, services, controllers) - **zero code changes**
- ✅ JPA and JDBC usage patterns
- ✅ Application configuration structure (Spring Boot profiles)
- ✅ PostgreSQL migration files (already existed, no changes needed)
- ✅ Production deployment approach (uses real PostgreSQL, same migrations)
- ✅ Maven build process

## Performance Validation

### Enrichment Process

**Before (H2):** Performance issues reported with large datasets
**After (PostgreSQL 18.7):** Expected to match production PostgreSQL performance

**How to Test:**
1. Upload a sample VAPT findings report (e.g., 1000+ findings)
2. Run enrichment process
3. Check application logs for execution time
4. Compare with historical H2 performance if baseline available

### Reconciliation Process

**Before (H2):** Performance degradation with complex reconciliation logic
**After (PostgreSQL 18.7):** Optimized batch processing with PostgreSQL features

**How to Test:**
1. Upload multiple snapshots of the same report type
2. Run reconciliation
3. Monitor execution time and database query performance

## Development Workflow

### Daily Development

1. **Start Application:**
   ```bash
   mvn -Pdev spring-boot:run -Dspring-boot.run.profiles=dev
   ```

2. **Upload Test Data:**
   - Navigate to the VAPT Management UI
   - Upload sample VAPT reports (CSV/Excel)
   - Or use API endpoints to import data

3. **Development and Testing:**
   - Make code changes
   - Test enrichment/reconciliation processes
   - Verify results via UI or database queries (pgAdmin)

4. **Stop Application:**
   - Application stops, embedded PostgreSQL stops
   - Development data remains in `./data/embedded-postgres-data`

### Running Tests

```bash
mvn test
```

Tests use embedded PostgreSQL with an isolated directory under `target/`.

**Note:** Some tests create temporary tables with unique names to avoid conflicts during parallel test execution.

## Migration from H2 - What Was Removed

### Removed Dependencies
- `com.h2database:h2`
- `org.springframework.boot:spring-boot-h2console`

### Removed Configuration
- `spring.h2.console.*` properties in all profiles
- H2-specific performance tuning properties
- `db/migration/h2` directory and all H2 migration files

### Removed Test Files
- `H2ConsoleDevSecurityIntegrationTest.java`
- `H2ConsoleProductionDisabledTest.java`
- `application-h2-compatibility-test.yml`

## Production Deployment

**No Changes Required!**

Production environments continue to use real PostgreSQL as configured in `application-prod.yml` and `application-postgresql.yml`.

The embedded PostgreSQL is active in the `dev` and `test` profiles and does not affect production deployments.

## Support and Issues

### Common Questions

**Q: Can I use H2 again if needed?**
A: H2 has been completely removed. If you need H2, you can revert the git commits that removed it.

**Q: Can I persist data across restarts?**
A: Yes. The development data directory is persistent. Back it up and treat the files as sensitive application data.

**Q: Does this affect production?**
A: No. Embedded PostgreSQL only runs in `dev` profile. Production uses real PostgreSQL as before.

**Q: Can I use a different PostgreSQL version?**
A: Yes. Update the `embedded-postgres-binaries-bom` version in `pom.xml` to use a different PostgreSQL version.

## Version Information

- **Embedded PostgreSQL**: 18.7
- **Zonky Library**: 2.2.2
- **Support Until**: November 14, 2030 (PostgreSQL 18 official support timeline)

## References

- [PostgreSQL Official Documentation](https://www.postgresql.org/docs/18/)
- [Zonky Embedded PostgreSQL GitHub](https://github.com/zonkyio/embedded-postgres)
- [Spring Boot Data Access](https://docs.spring.io/spring-boot/reference/data/sql.html)

---

**Last Updated:** December 2026
**Migration Version:** 1.0
