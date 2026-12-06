package com.railgo.entity;

public enum QuotaCode {
    GENERAL("GN", "General Quota"),
    TATKAL("TQ", "Tatkal Quota (Simulated)"),
    LADIES("LD", "Ladies Quota");

    private final String shortCode;
    private final String displayName;

    QuotaCode(String shortCode, String displayName) {
        this.shortCode = shortCode;
        this.displayName = displayName;
    }

    public String getShortCode() {
        return shortCode;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static QuotaCode fromInput(String raw) {
        if (raw == null || raw.isBlank()) {
            return GENERAL;
        }
        String trimmed = raw.trim();
        for (QuotaCode qc : values()) {
            if (qc.name().equalsIgnoreCase(trimmed) || qc.shortCode.equalsIgnoreCase(trimmed)) {
                return qc;
            }
        }
        return GENERAL;
    }
}
