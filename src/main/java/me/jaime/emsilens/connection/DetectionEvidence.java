package me.jaime.emsilens.connection;

public record DetectionEvidence(String key, String value) {
    public DetectionEvidence(final String key) {
        this(key, "");
    }
}
