package dev.anchorlight.chunkbound.support;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.config.ConfigManager;
import dev.anchorlight.chunkbound.tier.DimensionState;
import dev.anchorlight.chunkbound.tier.Dimension;
import dev.anchorlight.chunkbound.village.VillageManager;
import dev.anchorlight.stonelib.message.MessageService;
import dev.anchorlight.stonelib.scaling.PopulationWindow;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.nio.file.Path;
import java.util.EnumSet;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * A mocked plugin, wired up enough to drive the managers under test.
 *
 * <p>The managers reach everything through the plugin, so mocking it is what makes them testable
 * without standing up a server. What is <em>not</em> mocked matters as much as what is: the config
 * objects are real {@link YamlConfiguration}s and the stores are real {@link YamlStore}s writing to
 * a real temporary directory, so anything these tests prove about persistence is proven against
 * the same serialisation the server uses.
 */
public final class PluginHarness {

    public final ChunkBoundPlugin plugin = mock(ChunkBoundPlugin.class);
    public final ConfigManager configs = mock(ConfigManager.class);
    public final MessageService messages = mock(MessageService.class);
    /** Stubbed by default so anything that opens a tier works; override to use a real one. */
    public final VillageManager villages = mock(VillageManager.class);

    public final YamlConfiguration tiersConfig = new YamlConfiguration();
    public final YamlConfiguration mainConfig = new YamlConfiguration();
    public final YamlConfiguration borderConfig = new YamlConfiguration();
    public final YamlConfiguration challengesConfig = new YamlConfiguration();
    public final YamlConfiguration shopConfig = new YamlConfiguration();
    public final YamlConfiguration eventsConfig = new YamlConfiguration();
    public final YamlConfiguration villagesConfig = new YamlConfiguration();

    public final Path dataFolder;
    public final DimensionState dimensions;
    public final YamlStore stateStore;

    /** How many players the population window reports. Mutable per test. */
    public int online = 1;

    private final Logger logger = Logger.getLogger("ChunkBoundTest");

    public PluginHarness(Path dataFolder) {
        this.dataFolder = dataFolder;
        // Quiet: these tests deliberately drive error paths, and their warnings are expected.
        logger.setLevel(Level.OFF);

        this.stateStore = new YamlStore(dataFolder.resolve("state.yml").toFile(), logger, 1);
        this.stateStore.load();
        this.dimensions = new DimensionState(stateStore, logger);
        this.dimensions.load();

        // The scheduler refuses work from a plugin that reports itself disabled, and a bare mock
        // reports exactly that. Several parts of the pipeline hand their continuation to
        // runTaskLater, so without this the gate appears to simply stop after opening a tier.
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getName()).thenReturn("ChunkBound");
        // NamespacedKey(Plugin, String) reads Plugin.namespace() on modern Paper, not getName().
        // Without this, every plugin-scoped key builds with a null namespace and throws.
        when(plugin.namespace()).thenReturn("chunkbound");

        when(plugin.getLogger()).thenReturn(logger);
        when(plugin.configs()).thenReturn(configs);
        when(plugin.messages()).thenReturn(messages);
        when(plugin.dimensions()).thenReturn(dimensions);
        when(plugin.villages()).thenReturn(villages);
        when(plugin.population()).thenReturn(new PopulationWindow(() -> online,
                java.time.Duration.ofMinutes(30)));

        when(configs.tiers()).thenReturn(tiersConfig);
        when(configs.main()).thenReturn(mainConfig);
        when(configs.border()).thenReturn(borderConfig);
        when(configs.challenges()).thenReturn(challengesConfig);
        when(configs.shop()).thenReturn(shopConfig);
        when(configs.events()).thenReturn(eventsConfig);
        when(configs.villages()).thenReturn(villagesConfig);

        // MessageService is a no-op here; what a manager says is not what these tests are about.
        when(messages.raw(anyString())).thenReturn("");
        doNothing().when(messages).sendNamed(any(), anyString(), any(Object[].class));
        doNothing().when(messages).sendNamedActionBar(any(), anyString(), any(Object[].class));
    }

    /** Marks dimensions as reached, so a tier locking now may draw from them. */
    public void reach(Dimension... reached) {
        for (Dimension dimension : reached) {
            switch (dimension) {
                case NETHER -> dimensions.reachNether();
                case END -> dimensions.reachEnd();
                case OVERWORLD -> { /* always reachable */ }
            }
        }
    }

    public Set<Dimension> reachable() {
        return EnumSet.copyOf(dimensions.reachable());
    }

    /** A fresh store over the same file, as a restart would produce. */
    public YamlStore reopenState() {
        YamlStore reopened = new YamlStore(dataFolder.resolve("state.yml").toFile(), logger, 1);
        reopened.load();
        return reopened;
    }

    public File file(String name) {
        return dataFolder.resolve(name).toFile();
    }

    public FileConfiguration tiers() {
        return tiersConfig;
    }
}
