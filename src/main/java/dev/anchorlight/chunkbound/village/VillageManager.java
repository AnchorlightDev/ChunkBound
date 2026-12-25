package dev.anchorlight.chunkbound.village;

import dev.anchorlight.chunkbound.ChunkBoundPlugin;
import dev.anchorlight.chunkbound.crate.CrateManager;
import dev.anchorlight.chunkbound.world.StructureGuarantee;
import dev.anchorlight.stonelib.sound.Sounds;
import dev.anchorlight.stonelib.world.Terrain;
import dev.anchorlight.stonelib.yaml.YamlStore;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.generator.structure.Structure;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.StructureSearchResult;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Villages, and the quests in them.
 *
 * <h2>Adopted, not built</h2>
 *
 * <p>RuinRun builds its villages from scratch, and has to: a superflat map is empty, so if the
 * plugin does not construct a destination there is no destination. ChunkBound runs on a normal
 * world where villages generate on their own, so building more would put a village inside a
 * village. Instead this <em>finds</em> the ones already there, gives them a name and a questgiver,
 * and leaves the buildings alone.
 *
 * <p>That inversion is what makes villages the reward for expanding. A tier opening does not just
 * widen the ring - it brings real villages into reach, each arriving with something to do. Nothing
 * is discovered outside the border, so the content genuinely unlocks with the border rather than
 * merely being revealed.
 *
 * <p>Quests are a race: the first player to finish one takes the reward and it closes. They never
 * expire, so a village found on the first evening still has something to offer on the last.
 */
public final class VillageManager {

    /** Tag marking a villager as a questgiver. */
    private static final String GIVER_KEY = "questgiver";

    private static final String KEY_VILLAGES = "villages";

    private final ChunkBoundPlugin plugin;
    private final YamlStore store;
    private final VillageNames names;
    private final NamespacedKey giverKey;

    /** villageId -> village. */
    private final Map<String, Village> villages = new LinkedHashMap<>();
    /** villageId -> its quests. */
    private final Map<String, List<Quest>> quests = new LinkedHashMap<>();

    /** Quest progress has moved since the last save. */
    private boolean dirty;

    public VillageManager(ChunkBoundPlugin plugin, YamlStore store) {
        this.plugin = plugin;
        this.store = store;
        this.names = new VillageNames(plugin.configs());
        this.giverKey = new NamespacedKey(plugin, GIVER_KEY);
    }

    public NamespacedKey giverKey() {
        return giverKey;
    }

    private boolean enabled() {
        return plugin.configs().villages().getBoolean("enabled", true);
    }

    // ------------------------------------------------------------ persistence

    public void load() {
        villages.clear();
        quests.clear();
        World world = plugin.overworld();
        if (world == null) {
            return;
        }
        for (String id : store.keys(KEY_VILLAGES)) {
            String path = KEY_VILLAGES + "." + id;
            int x = store.getInt(path + ".x", 0);
            int z = store.getInt(path + ".z", 0);
            int y = store.getInt(path + ".y", 64);

            Village village = new Village(id, names.village(x, z),
                    new Location(world, x, y, z), names.person(x, z));
            String giver = store.getString(path + ".questgiver", null);
            if (giver != null) {
                try {
                    village.setQuestgiver(UUID.fromString(giver));
                } catch (IllegalArgumentException ignored) {
                    // A malformed id costs this village its giver, not the whole file.
                }
            }
            villages.put(id, village);
            quests.put(id, loadQuests(path));
        }
        if (!villages.isEmpty()) {
            plugin.getLogger().info("Villages restored: " + villages.size() + " adopted, "
                    + quests.values().stream().mapToInt(List::size).sum() + " quest(s).");
        }
    }

    private List<Quest> loadQuests(String villagePath) {
        List<Quest> out = new ArrayList<>();
        for (String index : store.keys(villagePath + ".quests")) {
            String path = villagePath + ".quests." + index;
            Quest.Type type = Quest.Type.parse(store.getString(path + ".type", null),
                    Quest.Type.FETCH);
            Material material = Material.matchMaterial(
                    store.getString(path + ".material", "AIR"));
            EntityType mob = entityType(store.getString(path + ".mob", null));

            Quest quest = new Quest(type, material,
                    store.getInt(path + ".amount", 1), mob,
                    store.getString(path + ".destination", null),
                    store.getInt(path + ".points", 10),
                    store.getBoolean(path + ".shard", false));

            UUID by = null;
            String raw = store.getString(path + ".completed_by", null);
            if (raw != null) {
                try {
                    by = UUID.fromString(raw);
                } catch (IllegalArgumentException ignored) {
                    // Completion still stands; we just lose who did it.
                }
            }
            quest.restore(store.getInt(path + ".progress", 0),
                    store.getBoolean(path + ".complete", false), by);
            out.add(quest);
        }
        return out;
    }

    public void save() {
        store.set(KEY_VILLAGES, null);
        villages.forEach((id, village) -> {
            String path = KEY_VILLAGES + "." + id;
            store.set(path + ".x", village.centre().getBlockX());
            store.set(path + ".y", village.centre().getBlockY());
            store.set(path + ".z", village.centre().getBlockZ());
            store.set(path + ".questgiver",
                    village.questgiver() == null ? null : village.questgiver().toString());

            List<Quest> list = quests.getOrDefault(id, List.of());
            for (int i = 0; i < list.size(); i++) {
                Quest quest = list.get(i);
                String questPath = path + ".quests." + i;
                store.set(questPath + ".type", quest.type().name());
                store.set(questPath + ".material",
                        quest.material() == null ? null : quest.material().name());
                store.set(questPath + ".amount", quest.amount());
                store.set(questPath + ".mob", quest.mob() == null ? null : quest.mob().name());
                store.set(questPath + ".destination", quest.destinationVillage());
                store.set(questPath + ".points", quest.pointsReward());
                store.set(questPath + ".shard", quest.shardReward());
                store.set(questPath + ".progress", quest.progress());
                store.set(questPath + ".complete", quest.complete());
                store.set(questPath + ".completed_by",
                        quest.completedBy() == null ? null : quest.completedBy().toString());
            }
        });
        dirty = !store.save();
    }

    /** Kill progress is the only thing here that changes without saving itself. */
    public void saveIfDirty() {
        if (dirty) {
            save();
        }
    }

    // -------------------------------------------------------------- discovery

    /**
     * Looks for natural villages that have come inside the border and adopts any that are new.
     *
     * <p>Called when a tier opens, which is exactly when new ground becomes reachable. The
     * structure lookup can generate chunks, so it is not on a timer.
     *
     * @return how many were newly adopted
     */
    public int discoverInsideBorder() {
        if (!enabled()) {
            return 0;
        }
        World world = plugin.overworld();
        if (world == null) {
            return 0;
        }
        Location hub = plugin.hubLocation();
        if (hub == null) {
            hub = world.getSpawnLocation();
        }
        double radius = plugin.border().currentDiameter() / 2.0;
        if (radius <= 0) {
            return 0;
        }
        int cap = Math.max(1, plugin.configs().villages().getInt("max_villages", 12));
        int adopted = 0;

        for (Structure structure : villageStructures()) {
            if (villages.size() >= cap) {
                break;
            }
            StructureSearchResult result;
            try {
                result = world.locateNearestStructure(hub, structure,
                        StructureGuarantee.searchRadiusChunks(radius), false);
            } catch (RuntimeException ex) {
                continue;
            }
            if (result == null) {
                continue;
            }
            Location at = result.getLocation();
            // Only what is actually inside the ring. A village the search can see but players
            // cannot reach is not content, it is a tease.
            if (horizontal(hub, at) > radius) {
                continue;
            }
            if (adopt(at) != null) {
                adopted++;
            }
        }
        if (adopted > 0) {
            save();
        }
        return adopted;
    }

    private List<Structure> villageStructures() {
        return List.of(Structure.VILLAGE_PLAINS, Structure.VILLAGE_DESERT,
                Structure.VILLAGE_SAVANNA, Structure.VILLAGE_SNOWY, Structure.VILLAGE_TAIGA);
    }

    /**
     * Adopts a village at a location, if one is not already known nearby.
     *
     * @return the newly adopted village, or null when one was already registered close by
     */
    public Village adopt(Location at) {
        if (at == null || at.getWorld() == null) {
            return null;
        }
        double minimumGap = plugin.configs().villages().getDouble("minimum_gap", 96.0);
        for (Village existing : villages.values()) {
            if (existing.distanceTo(at) < minimumGap) {
                return null;
            }
        }
        Location centre = Terrain.nearestStandable(at.getWorld(), at.getBlockX(), at.getBlockZ(), 16);
        if (centre == null) {
            centre = at.clone();
        }
        String id = Village.idFor(centre.getBlockX(), centre.getBlockZ());
        if (villages.containsKey(id)) {
            return null;
        }
        Village village = new Village(id,
                names.village(centre.getBlockX(), centre.getBlockZ()), centre,
                names.person(centre.getBlockX(), centre.getBlockZ()));
        villages.put(id, village);
        quests.put(id, generateQuests(village));

        plugin.getLogger().info("Adopted village " + village.name() + " at "
                + Terrain.describe(centre) + " with " + quests.get(id).size() + " quest(s).");
        plugin.messages().sendNamed(Bukkit.getServer(), "village.discovered",
                "village", village.name(),
                "x", centre.getBlockX(), "z", centre.getBlockZ());
        return village;
    }

    // ------------------------------------------------------------ questgivers

    /**
     * Finds a villager to act as questgiver, if one has not been claimed already.
     *
     * <p>Deliberately lazy: it runs when a player is actually near the village, because a villager
     * only exists once its chunk is loaded. Adopting a village from a structure lookup does not
     * load it, so claiming eagerly would find nobody and mark the village as giverless forever.
     */
    public Villager ensureQuestgiver(Village village) {
        if (village == null) {
            return null;
        }
        if (village.hasQuestgiver()) {
            Entity existing = Bukkit.getEntity(village.questgiver());
            if (existing instanceof Villager villager && !villager.isDead()) {
                return villager;
            }
            // Dead, or only not loaded - the two look the same from here. The search below prefers
            // a villager already wearing this village's tag, so one who was merely away is taken
            // back rather than joined by a second.
            village.setQuestgiver(null);
        }
        Location centre = village.centre();
        World world = centre.getWorld();
        if (world == null || !world.isChunkLoaded(centre.getBlockX() >> 4, centre.getBlockZ() >> 4)) {
            return null;
        }
        double radius = plugin.configs().villages().getDouble("questgiver_search_radius", 48.0);
        Villager best = pickQuestgiver(village,
                world.getNearbyEntities(centre, radius, radius, radius));
        if (best == null) {
            return null;
        }
        best.getPersistentDataContainer().set(giverKey, PersistentDataType.STRING, village.id());
        best.customName(dev.anchorlight.stonelib.message.MiniMessages.parse(
                plugin.messages().raw("village.questgiver_name"),
                "person", village.questgiverName(), "village", village.name()));
        best.setCustomNameVisible(true);
        best.setRemoveWhenFarAway(false);
        best.setPersistent(true);
        village.setQuestgiver(best.getUniqueId());
        save();
        return best;
    }

    /** The villager already wearing this village's tag, or failing that the most central one. */
    Villager pickQuestgiver(Village village, Collection<Entity> nearby) {
        Location centre = village.centre();
        Villager best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Entity entity : nearby) {
            if (!(entity instanceof Villager villager) || villager.isDead()) {
                continue;
            }
            if (villageOf(villager) == village) {
                return villager;
            }
            double distance = villager.getLocation().distanceSquared(centre);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = villager;
            }
        }
        return best;
    }

    /** The village a tagged villager belongs to, or null. */
    public Village villageOf(Entity entity) {
        if (entity == null) {
            return null;
        }
        String id = entity.getPersistentDataContainer()
                .get(giverKey, PersistentDataType.STRING);
        return id == null ? null : villages.get(id);
    }

    /** The nearest adopted village to a point, within a radius. */
    public Village nearest(Location location, double radius) {
        Village best = null;
        double bestDistance = radius;
        for (Village village : villages.values()) {
            double distance = village.distanceTo(location);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = village;
            }
        }
        return best;
    }

    // ----------------------------------------------------------------- quests

    private List<Quest> generateQuests(Village village) {
        List<Quest> out = new ArrayList<>();
        var config = plugin.configs().villages();
        int count = Math.max(1, config.getInt("quests_per_village", 2));
        // Seeded on the village so a regenerated village offers the same work.
        Random random = new Random(village.id().hashCode());

        for (int i = 0; i < count; i++) {
            Quest quest = generateQuest(village, random);
            if (quest != null) {
                out.add(quest);
            }
        }
        return out;
    }

    private Quest generateQuest(Village village, Random random) {
        var config = plugin.configs().villages();
        List<String> types = config.getStringList("quest_types");
        if (types.isEmpty()) {
            types = List.of("FETCH", "KILL", "DELIVERY");
        }
        Quest.Type type = Quest.Type.parse(types.get(random.nextInt(types.size())),
                Quest.Type.FETCH);

        int points = config.getInt("reward.points", 25);
        boolean shard = random.nextDouble() < config.getDouble("reward.shard_chance", 0.08);

        return switch (type) {
            case FETCH -> {
                List<String> pool = config.getStringList("fetch_materials");
                if (pool.isEmpty()) {
                    pool = List.of("IRON_INGOT", "COAL", "WHEAT", "LEATHER");
                }
                Material material = Material.matchMaterial(pool.get(random.nextInt(pool.size())));
                if (material == null) {
                    yield null;
                }
                int min = Math.max(1, config.getInt("fetch_amount_min", 8));
                int max = Math.max(min, config.getInt("fetch_amount_max", 24));
                yield new Quest(Quest.Type.FETCH, material,
                        min + random.nextInt(max - min + 1), null, null, points, shard);
            }
            case KILL -> {
                List<String> pool = config.getStringList("kill_mobs");
                if (pool.isEmpty()) {
                    pool = List.of("ZOMBIE", "SKELETON", "SPIDER");
                }
                EntityType mob = entityType(pool.get(random.nextInt(pool.size())));
                if (mob == null) {
                    yield null;
                }
                int min = Math.max(1, config.getInt("kill_amount_min", 5));
                int max = Math.max(min, config.getInt("kill_amount_max", 15));
                yield new Quest(Quest.Type.KILL, null,
                        min + random.nextInt(max - min + 1), mob, null, points, shard);
            }
            case DELIVERY -> {
                // Needs somewhere to go. Resolved lazily at hand-out time, because a second
                // village may not have been adopted yet when this one was.
                Material parcel = Material.matchMaterial(
                        config.getString("delivery_parcel", "PAPER"));
                yield new Quest(Quest.Type.DELIVERY, parcel == null ? Material.PAPER : parcel,
                        1, null, null, points, shard);
            }
        };
    }

    public List<Quest> questsAt(Village village) {
        return village == null ? List.of()
                : List.copyOf(quests.getOrDefault(village.id(), List.of()));
    }

    /** The first quest at a village that is still open, or null. */
    public Quest openQuest(Village village) {
        for (Quest quest : questsAt(village)) {
            if (!quest.complete()) {
                return quest;
            }
        }
        return null;
    }

    public List<Village> villages() {
        return List.copyOf(villages.values());
    }

    public int questCount() {
        return quests.values().stream().mapToInt(List::size).sum();
    }

    // ------------------------------------------------------------- completing

    /**
     * A player is talking to a questgiver.
     *
     * <p>Everything a quest needs happens here: offering it, taking the goods, and paying out.
     */
    public void interact(Player player, Village village) {
        Quest quest = openQuest(village);
        if (quest == null) {
            plugin.messages().sendNamed(player, "village.no_quests",
                    "person", village.questgiverName(), "village", village.name());
            return;
        }
        switch (quest.type()) {
            case FETCH -> handleFetch(player, village, quest);
            case KILL -> handleKill(player, village, quest);
            case DELIVERY -> handleDelivery(player, village, quest);
        }
    }

    private void handleFetch(Player player, Village village, Quest quest) {
        ItemStack required = new ItemStack(quest.material(), quest.amount());
        if (!player.getInventory().containsAtLeast(required, quest.amount())) {
            plugin.messages().sendNamed(player, "village.quest_fetch",
                    "person", village.questgiverName(),
                    "amount", quest.amount(),
                    "item", friendly(quest.material()),
                    "points", quest.pointsReward());
            return;
        }
        player.getInventory().removeItem(required);
        complete(player, village, quest);
    }

    private void handleKill(Player player, Village village, Quest quest) {
        if (!quest.readyToHandIn()) {
            plugin.messages().sendNamed(player, "village.quest_kill",
                    "person", village.questgiverName(),
                    "amount", quest.amount(),
                    "mob", friendly(quest.mob()),
                    "progress", quest.progress(),
                    "points", quest.pointsReward());
            return;
        }
        complete(player, village, quest);
    }

    /**
     * Delivery: hand over a parcel and name the destination, but never its coordinates.
     *
     * <p>Finding the place is the quest. The destination is resolved now rather than at
     * generation, because the village it points at may only have been adopted later.
     */
    private void handleDelivery(Player player, Village village, Quest quest) {
        ItemStack parcel = new ItemStack(quest.material(), quest.amount());
        if (!player.getInventory().containsAtLeast(parcel, quest.amount())) {
            CrateManager.give(player, parcel);
            plugin.messages().sendNamed(player, "village.quest_delivery",
                    "person", village.questgiverName(),
                    "destination", destinationFor(village),
                    "item", friendly(quest.material()),
                    "points", quest.pointsReward());
            return;
        }
        plugin.messages().sendNamed(player, "village.quest_delivery_reminder",
                "destination", destinationFor(village));
    }

    /** A different adopted village to send a delivery to, or the giver's own if it is the only one. */
    private String destinationFor(Village from) {
        for (Village candidate : villages.values()) {
            if (!candidate.id().equals(from.id())) {
                return candidate.name();
            }
        }
        return from.name();
    }

    /**
     * Called when a player carrying a parcel reaches another village.
     *
     * @return true when a delivery was completed
     */
    public boolean onArrival(Player player, Village arrivedAt) {
        for (Map.Entry<String, List<Quest>> entry : quests.entrySet()) {
            if (entry.getKey().equals(arrivedAt.id())) {
                continue;
            }
            Village from = villages.get(entry.getKey());
            for (Quest quest : entry.getValue()) {
                if (quest.complete() || quest.type() != Quest.Type.DELIVERY) {
                    continue;
                }
                if (!destinationFor(from).equals(arrivedAt.name())) {
                    continue;
                }
                ItemStack parcel = new ItemStack(quest.material(), quest.amount());
                if (!player.getInventory().containsAtLeast(parcel, quest.amount())) {
                    continue;
                }
                player.getInventory().removeItem(parcel);
                complete(player, from, quest);
                return true;
            }
        }
        return false;
    }

    /** Feeds KILL quests. Called from the challenge listener on any mob death. */
    public void onMobKilled(Player killer, EntityType type) {
        if (killer == null || type == null) {
            return;
        }
        for (List<Quest> list : quests.values()) {
            for (Quest quest : list) {
                if (!quest.complete() && quest.type() == Quest.Type.KILL && quest.mob() == type) {
                    quest.addProgress(1);
                    dirty = true;
                }
            }
        }
    }

    private void complete(Player player, Village village, Quest quest) {
        quest.completeBy(player.getUniqueId());
        save();

        if (quest.pointsReward() > 0) {
            plugin.points().add(player.getUniqueId(), quest.pointsReward());
        }
        plugin.messages().sendNamed(player, "village.quest_complete",
                "person", village.questgiverName(),
                "village", village.name(),
                "points", quest.pointsReward(),
                "balance", plugin.points().balance(player.getUniqueId()));

        if (quest.shardReward()) {
            CrateManager.give(player, plugin.shards().item());
            plugin.messages().sendNamed(Bukkit.getServer(), "village.quest_shard",
                    "player", player.getName(), "village", village.name());
        }
        Sounds.toPlayer(player, plugin.configs().villages()
                .getString("complete_sound", "entity.villager.yes"), 0.9f, 1.1f);
    }

    // ----------------------------------------------------------------- helpers

    private static double horizontal(Location a, Location b) {
        double dx = a.getX() - b.getX();
        double dz = a.getZ() - b.getZ();
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static EntityType entityType(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return EntityType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            return null;
        }
    }

    /** {@code OAK_LOG} as {@code Oak Log}. */
    static String friendly(Object value) {
        if (value == null) {
            return "something";
        }
        String raw = value instanceof Material material ? material.name()
                : value instanceof EntityType type ? type.name() : String.valueOf(value);
        String[] words = raw.toLowerCase(Locale.ROOT).split("_");
        StringBuilder out = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return out.toString();
    }

    /** Staff reset. */
    public void reset() {
        villages.clear();
        quests.clear();
        save();
    }
}
