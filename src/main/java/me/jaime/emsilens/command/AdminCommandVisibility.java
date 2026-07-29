package me.jaime.emsilens.command;

import java.util.Locale;
import java.util.Set;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandSendEvent;

public final class AdminCommandVisibility implements Listener {
    private static final Set<String> HIDDEN = Set.of(
        "emsilens",
        "elens",
        "emsilens:emsilens",
        "emsilens:elens"
    );

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onCommandsSent(final PlayerCommandSendEvent event) {
        if (event.getPlayer().isOp()) return;
        event.getCommands().removeIf(
            command -> HIDDEN.contains(command.toLowerCase(Locale.ROOT))
        );
    }
}
