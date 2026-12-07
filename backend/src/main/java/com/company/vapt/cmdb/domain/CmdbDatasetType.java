package com.company.vapt.cmdb.domain;

import java.util.List;

/** Canonical CMDB datasets. Server, Network and GCP rows share asset_inventory storage. */
public enum CmdbDatasetType {
    SERVER("Server", List.of("Hostname", "IP Address", "Name", "Tu_AppName", "Environment", "OwnedBy", "Public Facing Application", "Application ID"), "Hostname"),
    NETWORK("Network", List.of("Hostname", "IP Address", "Name", "Tu_AppName", "Environment", "OwnedBy", "Public Facing Application", "Application ID"), "Hostname"),
    GCP("GCP", List.of("Hostname", "IP Address", "Name", "Tu_AppName", "Environment", "OwnedBy", "Public Facing Application", "Application ID"), "Hostname"),
    APPLICATION_INVENTORY("Application Inventory", List.of("ApplicationId", "Plan Application Owner 1", "Plan Application Owner 2"), "ApplicationId"),
    OWNER_EMAIL_MAPPING("Owner Email Mapping", List.of("Preferred Name", "Email", "CM4", "CM5", "CM6"), "Preferred Name");

    private final String displayName;
    private final List<String> fields;
    private final String keyField;
    CmdbDatasetType(String displayName, List<String> fields, String keyField) {
        this.displayName = displayName;
        this.fields = fields;
        this.keyField = keyField;
    }
    public String displayName() { return displayName; }
    public List<String> fields() { return fields; }
    public String keyField() { return keyField; }
    public boolean required(String field) {
        return switch (this) {
            case SERVER, NETWORK, GCP -> field.equals("Hostname");
            case APPLICATION_INVENTORY -> field.equals("ApplicationId");
            case OWNER_EMAIL_MAPPING -> field.equals("Preferred Name");
        };
    }
}

