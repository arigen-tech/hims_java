package com.hims.m2.source;

import java.util.Map;

/** "LAB-884" <-> (LAB, 884). A purely numeric reference is a legacy OPD visit id. */
public final class CareContextRef {

    private CareContextRef() {}

    public record Ref(String source, Long id) {}

    private static final Map<String, String> HI_TYPE = Map.of(
            "OPD", "OPConsultation",
            "LAB", "DiagnosticReport",
            "RADIO", "DiagnosticReport",
            "OP_PHAR", "Prescription",
            "IP_PHAR", "Prescription",
            "IP_DIS", "DischargeSummary");

    public static String of(String source, String sourceId) {
        if (source == null || sourceId == null) return null;
        return source.trim().toUpperCase() + "-" + sourceId.trim();
    }

    public static String hiTypeOf(String source) {
        return source == null ? null : HI_TYPE.get(source.trim().toUpperCase());
    }

    /** @return null when the text is not a care context reference */
    public static Ref parse(String ref) {
        if (ref == null) return null;
        String t = ref.trim();
        try {
            if (t.matches("\\d+")) return new Ref("OPD", Long.valueOf(t));
            int i = t.indexOf('-');
            if (i <= 0) return null;
            return new Ref(t.substring(0, i).toUpperCase(), Long.valueOf(t.substring(i + 1)));
        } catch (NumberFormatException e) {
            return null;
        }
    }
}