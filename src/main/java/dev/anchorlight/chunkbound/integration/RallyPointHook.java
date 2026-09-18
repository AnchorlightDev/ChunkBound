package dev.anchorlight.chunkbound.integration;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import org.bukkit.Bukkit;
import org.bukkit.Location;

/**
 * Soft integration with RallyPoint.
 *
 * <p>The RallyPoint Java API is not on the compile classpath, so the pull is issued as a
 * configurable console command template. If RallyPoint is absent the pull is skipped silently -
 * never error, never block the moment it was decorating.
 */
public final class RallyPointHook {

    private final ChunkBoundPlugin plugin;
    private boolean present;

    public RallyPointHook(ChunkBoundPlugin plugin) {
        this.plugin = plugin;
        refresh();
    }

    public void refresh() {
        present = Bukkit.getPluginManager().getPlugin("RallyPoint") != null;
    }

    public boolean present() {
        return present;
    }

    /** Pulls everyone online to the target. No-op when RallyPoint is missing or the template is blank. */
    public void pullAll(Location target, String reason) {
        if (!present || target == null || target.getWorld() == null) {
            return;
        }
        String template = plugin.configs().main().getString("rallypoint.pull_command",
                "rallypoint pullall <world> <x> <y> <z>");
        if (template == null || template.isBlank()) {
            return;
        }
        String command = template
                .replace("<world>", target.getWorld().getName())
                .replace("<x>", String.valueOf(target.getBlockX()))
                .replace("<y>", String.valueOf(target.getBlockY()))
                .replace("<z>", String.valueOf(target.getBlockZ()))
                .replace("<reason>", reason == null ? "" : reason);
        try {
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), command);
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("RallyPoint pull command failed (" + command + "): "
                    + ex.getMessage());
        }
    }
}
