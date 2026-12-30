package com.company.vapt.performance;

import com.company.vapt.report.domain.ReportType;

import java.nio.charset.StandardCharsets;
import java.util.Random;

/**
 * Generates realistic synthetic CSV datasets for all 6 canonical report types
 * and matching CMDB inventories for performance and regression testing.
 */
public final class UniversalTestDataGenerator {

    private UniversalTestDataGenerator() {}

    public static byte[] generateReportCsv(ReportType type, int rowCount) {
        Random random = new Random(42L + type.ordinal());
        StringBuilder sb = new StringBuilder(Math.max(1024, rowCount * 110));
        if (type == ReportType.appsec_findings_pt) {
            sb.append("Record Id,Primary Owner,Title,Severity,Detailed Finding Description\n");
            String[] severities = {"Critical", "High", "Medium", "Low"};
            for (int i = 0; i < rowCount; i++) {
                sb.append("REC-").append(i).append(',')
                        .append("Owner ").append(i % 50).append(',')
                        .append("AppSec Finding ").append(i).append(',')
                        .append(severities[random.nextInt(severities.length)]).append(',')
                        .append("Synthetic AppSec description for row ").append(i).append('\n');
            }
        } else {
            sb.append("UID,Targets,Display Name,Risk Rating,Compliance Status,Severity,AppTag\n");
            String[] ratings = {"Critical", "High", "Medium", "Low"};
            String[] compliance = {"Within SLA", "Out of SLA"};
            String[] tags = {"CVE", "Microsoft", "Others"};
            for (int i = 0; i < rowCount; i++) {
                String ip = "10.20." + ((i / 250) % 250) + "." + ((i % 250) + 1);
                sb.append(type.name().toUpperCase()).append('-').append(i).append(',')
                        .append(ip).append(',')
                        .append("Synthetic Finding ").append(i).append(',')
                        .append(ratings[random.nextInt(ratings.length)]).append(',')
                        .append(compliance[random.nextInt(compliance.length)]).append(',')
                        .append(ratings[random.nextInt(ratings.length)]).append(',')
                        .append(tags[random.nextInt(tags.length)]).append('\n');
            }
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] generateAssetCmdbCsv(String prefix, int hostCount) {
        StringBuilder sb = new StringBuilder(Math.max(512, hostCount * 80));
        sb.append("Hostname,IP Address,FQDN,Tu_AppName,Environment,OwnedBy,Application ID,Public Facing Application\n");
        for (int i = 0; i < hostCount; i++) {
            String ip = "10.20." + ((i / 250) % 250) + "." + ((i % 250) + 1);
            sb.append(prefix).append('-').append(i).append(',')
                    .append(ip).append(',')
                    .append(prefix).append('-').append(i).append(".example.test,")
                    .append("App-").append(i % 20).append(',')
                    .append(i % 2 == 0 ? "Production" : "UAT").append(',')
                    .append("Owner ").append(i % 50).append(',')
                    .append("APP-").append(i % 20).append(',')
                    .append(i % 3 == 0 ? "External" : "Internal").append('\n');
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] generateOwnerEmailCsv(int ownerCount) {
        StringBuilder sb = new StringBuilder("Preferred Name,Email,CM4,CM5,CM6\n");
        for (int i = 0; i < ownerCount; i++) {
            sb.append("Owner ").append(i).append(',')
                    .append("owner").append(i).append("@example.test,Org4,Org5,Org6\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    public static byte[] generateAppInventoryCsv(int appCount) {
        StringBuilder sb = new StringBuilder("ApplicationId,Plan Application Owner 1,Plan Application Owner 2\n");
        for (int i = 0; i < appCount; i++) {
            sb.append("APP-").append(i).append(",Plan Owner 1,Plan Owner 2\n");
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }
}
