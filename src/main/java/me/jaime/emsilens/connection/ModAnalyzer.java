package me.jaime.emsilens.connection;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

public final class ModAnalyzer {
    private static final Set<String> INFRASTRUCTURE_NAMESPACES = Set.of(
        "minecraft", "bukkit", "paper", "bungeecord", "velocity", "emsilens"
    );

    public List<String> detect(final Collection<String> identifiers) {
        final Set<String> mods = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (String identifier : identifiers) {
            if (identifier == null || identifier.isBlank()) continue;
            final String normalized = identifier.trim().toLowerCase(Locale.ROOT);
            final int separator = normalized.indexOf(':');
            final String namespace = separator > 0 ? normalized.substring(0, separator) : normalized;
            if (!namespace.isBlank() && !INFRASTRUCTURE_NAMESPACES.contains(namespace)) {
                mods.add(namespace);
            }
        }
        return List.copyOf(mods);
    }
}
