package me.jaime.emsilens.connection;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import me.jaime.emsilens.storage.StoredConnection;

public final class ConnectionChangeDetector {
    public List<ConnectionChange> sincePrevious(
        final StoredConnection previous,
        final ConnectionProfile current
    ) {
        final List<ConnectionChange> changes = new ArrayList<>();
        addChange(changes, "platform", previous.platform().name(), current.classification().platform().name());
        addChange(changes, "client", previous.clientFamily(), current.classification().clientFamily());
        addChange(changes, "brand", previous.clientBrand(), current.clientBrand());
        addChange(changes, "loader", previous.loader(), current.classification().loader());
        addModChanges(changes, previous.detectedMods(), current.detectedMods());
        return List.copyOf(changes);
    }

    public List<ConnectionChange> compare(final StoredConnection older, final StoredConnection newer) {
        final List<ConnectionChange> changes = new ArrayList<>();
        addChange(changes, "platform", older.platform().name(), newer.platform().name());
        addChange(changes, "client", older.clientFamily(), newer.clientFamily());
        addChange(changes, "brand", older.clientBrand(), newer.clientBrand());
        addChange(changes, "loader", older.loader(), newer.loader());
        addChange(changes, "protocol", Integer.toString(older.protocolVersion()), Integer.toString(newer.protocolVersion()));
        addChange(changes, "launcher", launcherDescription(older), launcherDescription(newer));
        addModChanges(changes, older.detectedMods(), newer.detectedMods());
        return List.copyOf(changes);
    }

    private static void addModChanges(
        final List<ConnectionChange> changes,
        final List<String> previous,
        final List<String> current
    ) {
        final Set<String> added = new LinkedHashSet<>(current);
        added.removeAll(previous);
        if (!added.isEmpty()) changes.add(ConnectionChange.collection("mods-added", String.join(", ", added)));

        final Set<String> removed = new LinkedHashSet<>(previous);
        removed.removeAll(current);
        if (!removed.isEmpty()) changes.add(ConnectionChange.collection("mods-removed", String.join(", ", removed)));
    }

    private static void addChange(
        final List<ConnectionChange> changes,
        final String key,
        final String previous,
        final String current
    ) {
        if (!Objects.equals(previous, current)) {
            changes.add(ConnectionChange.value(key, previous, current));
        }
    }

    private static String launcherDescription(final StoredConnection connection) {
        if (!connection.launcherId().isBlank()) return connection.launcherId();
        return connection.verificationStatus().name();
    }
}
