package dev.anchorlight.chunkbound.config;

import dev.anchorlight.stonelib.config.MultiConfigManager;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/**
 * Typed access to the split config files.
 *
 * <p>The loading, default-key merging and reloading are StoneLib's {@link MultiConfigManager}; this
 * only puts names on the files, so call sites read {@code configs.tiers()} rather than passing
 * string literals around.
 */
public final class ConfigManager {

    public static final List<String> FILES = List.of(
            "config.yml", "border.yml", "tiers.yml", "challenges.yml",
            "crates.yml", "shop.yml", "events.yml", "bosses.yml", "villages.yml");

    private final MultiConfigManager delegate;

    public ConfigManager(JavaPlugin plugin) {
        this.delegate = new MultiConfigManager(plugin, FILES);
    }

    public void loadAll() {
        delegate.reload();
    }

    public FileConfiguration main() {
        return delegate.get("config.yml");
    }

    public FileConfiguration border() {
        return delegate.get("border.yml");
    }

    /** The tier ladder: stage-one resource requirements and stage-two variants. */
    public FileConfiguration tiers() {
        return delegate.get("tiers.yml");
    }

    public FileConfiguration challenges() {
        return delegate.get("challenges.yml");
    }

    public FileConfiguration crates() {
        return delegate.get("crates.yml");
    }

    public FileConfiguration shop() {
        return delegate.get("shop.yml");
    }

    public FileConfiguration events() {
        return delegate.get("events.yml");
    }

    public FileConfiguration bosses() {
        return delegate.get("bosses.yml");
    }

    /** Adopted villages and their quests. */
    public FileConfiguration villages() {
        return delegate.get("villages.yml");
    }

    /** Summary line for the startup log, so staff can see what actually loaded. */
    public String summary() {
        return "configs=" + FILES.size()
                + " tiers=" + tiers().getMapList("tiers").size()
                + " soloChallenges=" + sectionSize(challenges(), "solo")
                + " serverGoals=" + sectionSize(challenges(), "server_wide")
                + " timedChallenges=" + sectionSize(challenges(), "timed")
                + " crateTiers=" + sectionSize(crates(), "tiers")
                + " bosses=" + sectionSize(bosses(), "bosses")
                + " shopCategories=" + sectionSize(shop(), "categories")
                + " villagePrefixes=" + villages().getStringList("naming.prefixes").size();
    }

    private static int sectionSize(FileConfiguration configuration, String path) {
        var section = configuration.getConfigurationSection(path);
        return section == null ? 0 : section.getKeys(false).size();
    }
}
