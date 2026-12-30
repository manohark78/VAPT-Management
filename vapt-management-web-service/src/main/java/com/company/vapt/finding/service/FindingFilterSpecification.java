package com.company.vapt.finding.service;

/** Canonical dashboard filters and authorization scope shared by all dashboard aggregations. */
public record FindingFilterSpecification(String reportType, boolean admin, Long userId,
        String application, String appTag, String riskRating, String compliance, String environment,
        String asset, String publicFacing) {

    public static Builder builder() { return new Builder(); }

    /** Produces the normalized filter values bound to the shared JDBC aggregation predicates. */
    public SqlSpecification toSpecification() {
        return new SqlSpecification(reportType, admin, userId, application, appTag, riskRating,
                compliance, environment, asset, publicFacing);
    }

    public record SqlSpecification(String reportType, boolean admin, Long userId,
            String application, String appTag, String riskRating, String compliance,
            String environment, String asset, String publicFacing) { }

    public static final class Builder {
        private String reportType;
        private boolean admin;
        private Long userId;
        private String application, appTag, riskRating, compliance, environment, asset, publicFacing;
        public Builder reportType(String value) { reportType=value; return this; }
        public Builder scope(boolean isAdmin, Long id) { admin=isAdmin; userId=id; return this; }
        public Builder application(String value) { application=value; return this; }
        public Builder appTag(String value) { appTag=value; return this; }
        public Builder riskRating(String value) { riskRating=value; return this; }
        public Builder compliance(String value) { compliance=value; return this; }
        public Builder environment(String value) { environment=value; return this; }
        public Builder asset(String value) { asset=value; return this; }
        public Builder publicFacing(String value) { publicFacing=value; return this; }
        public FindingFilterSpecification build() {
            return new FindingFilterSpecification(normalize(reportType), admin, userId,
                    normalize(application), normalize(appTag), normalize(riskRating), normalize(compliance),
                    normalize(environment), normalize(asset), normalize(publicFacing));
        }
        private static String normalize(String value) { return value == null || value.isBlank() ? null : value.trim(); }
    }
}
