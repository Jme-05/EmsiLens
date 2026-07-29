package me.jaime.emsilens.connection;

public record ConnectionChange(String key, String before, String after) {
    public static ConnectionChange value(final String key, final String before, final String after) {
        return new ConnectionChange(key, before, after);
    }

    public static ConnectionChange collection(final String key, final String value) {
        return new ConnectionChange(key, "", value);
    }
}
