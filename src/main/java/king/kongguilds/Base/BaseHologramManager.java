package king.kongguilds.Base;

import king.kongguilds.Config.GuildConfig;
import king.kongguilds.Main;
import king.kongguilds.Manager.GuildManager;
import king.kongguilds.Model.Guild;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.TextDisplay;

import java.util.*;

/** Native Bukkit holograms; all entity operations run on the server thread. */
public class BaseHologramManager {
    private static final String TAG = "kongguilds_hologram";
    private static final Map<String, TextDisplay> holograms = new HashMap<>();
    private static final Map<String, HologramSpec> specs = new HashMap<>();

    private record HologramSpec(Location location, String text) {}

    public static Map<String, TextDisplay> getHolograms() {
        return new HashMap<>(holograms);
    }

    private static void putDisplay(String id, Location location, List<String> lines) {
        if (location == null || location.getWorld() == null) return;
        specs.put(id, new HologramSpec(location.clone(), String.join("\n", lines)));
        refreshDisplay(id);
    }

    private static void refreshDisplay(String id) {
        HologramSpec spec = specs.get(id);
        if (spec == null) return;
        Location loc = spec.location();
        World world = loc.getWorld();
        if (world == null || !world.isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
            return;
        }

        TextDisplay display = holograms.get(id);
        if (display != null && display.isValid()) {
            if (!display.getWorld().equals(world) || display.getLocation().distanceSquared(loc) > 0.0001) {
                display.remove();
                holograms.remove(id);
            } else {
                if (!Objects.equals(display.getText(), spec.text())) display.setText(spec.text());
                return;
            }
        }

        display = world.spawn(loc, TextDisplay.class, entity -> {
            entity.addScoreboardTag(TAG);
            entity.setPersistent(false);
            entity.setGravity(false);
            entity.setInvulnerable(true);
            entity.setBillboard(Display.Billboard.CENTER);
            entity.setAlignment(TextDisplay.TextAlignment.CENTER);
            entity.setShadowed(true);
            entity.setSeeThrough(false);
            entity.setDefaultBackground(false);
            entity.setBackgroundColor(Color.fromARGB(0, 0, 0, 0));
            entity.setLineWidth(500);
            entity.setViewRange(1.0f);
            entity.setText(spec.text());
        });
        holograms.put(id, display);
    }

    /** Recreate unloaded displays when their chunks become available again. */
    public static void refreshDisplays() {
        holograms.entrySet().removeIf(entry -> !entry.getValue().isValid());
        for (String id : new ArrayList<>(specs.keySet())) refreshDisplay(id);
    }

    private static void removeDisplay(String id) {
        specs.remove(id);
        TextDisplay display = holograms.remove(id);
        if (display != null) display.remove();
    }

    public static void createUnclaimedBaseHologram(String baseId, Location location) {
        removeHologram(baseId);
        putDisplay("base_" + baseId, location, List.of(
                "§6§lBASE AREA",
                "§eDùng lệnh §b/g base claim §eđể chiếm base này"
        ));
    }

    private static List<String> claimedLines(String baseId, Guild guild) {
        int level = guild.getLevel();
        return List.of(
                "§6§l=== BASE ===",
                "§eGuild: §f" + guild.getName(),
                "§eLevel: §6" + level,
                "§eEXP: §b" + guild.getExp() + "§7 / §b" + GuildConfig.getExpForLevel(level + 1),
                "§7ID: " + baseId
        );
    }

    public static void createClaimedBaseHologram(String baseId, Location location, Guild guild) {
        if (guild == null) return;
        putDisplay("base_" + baseId, location, claimedLines(baseId, guild));
    }

    public static void removeHologram(String baseId) {
        removeDisplay("base_" + baseId);
        removeDisplay("chest_" + baseId);
    }

    public static void removeAllOrphans(Set<String> existingBaseIds) {
        for (String id : new ArrayList<>(specs.keySet())) {
            String rawId = id.substring(id.indexOf('_') + 1);
            if (!existingBaseIds.contains(id) && !existingBaseIds.contains(rawId)) removeDisplay(id);
        }
    }

    public static void removeOrphanHolograms(Set<String> validBaseIds) {
        removeAllOrphans(validBaseIds);
    }

    public static void clearAll() {
        for (TextDisplay display : holograms.values()) display.remove();
        holograms.clear();
        specs.clear();
    }

    public static void cleanupOrphanHolograms() {
        removeAllOrphans(BaseData.loadBases().keySet());
        // Only remove entities owned by this plugin, never unrelated displays.
        for (World world : Bukkit.getWorlds()) {
            for (TextDisplay display : world.getEntitiesByClass(TextDisplay.class)) {
                if (display.getScoreboardTags().contains(TAG) && !holograms.containsValue(display)) {
                    display.remove();
                }
            }
        }
    }

    public static void updateBaseHologram(String baseId, Guild guild) {
        if (!Bukkit.isPrimaryThread()) {
            Main plugin = Main.getInstance();
            if (plugin != null && plugin.isEnabled()) {
                Bukkit.getScheduler().runTask(plugin, () -> updateBaseHologram(baseId, guild));
            }
            return;
        }
        BaseData.BaseClaim base = BaseData.getBaseClaim(baseId);
        if (base == null || !base.isClaimed() || guild == null) return;
        String id = "base_" + baseId;
        HologramSpec current = specs.get(id);
        Location location = current != null ? current.location() : base.getHologramLocation();
        putDisplay(id, location, claimedLines(baseId, guild));
    }

    public static void loadAllBaseHolograms() {
        clearAll();
        for (Map.Entry<String, BaseData.BaseClaim> entry : BaseData.loadBases().entrySet()) {
            String id = entry.getKey();
            BaseData.BaseClaim base = entry.getValue();
            Location location = base.getHologramLocation();
            if (location == null || location.getWorld() == null) continue;

            if (base.isClaimed()) {
                Guild guild = GuildManager.getInstance().getGuildByName(base.getGuildName());
                if (guild != null) createClaimedBaseHologram(id, location, guild);
            } else {
                createUnclaimedBaseHologram(id, location);
            }
        }
        Bukkit.getLogger().info("[BaseHologram] Đã load TextDisplay cho base.");
    }

    public static void createChestHologram(String baseId, String title) {
        BaseData.BaseClaim base = BaseData.getBaseClaim(baseId);
        if (base == null || !base.isClaimed()) return;
        Location chest = GuildManager.getFirstChestInBase(base);
        if (chest == null) {
            removeDisplay("chest_" + baseId);
            return;
        }
        putDisplay("chest_" + baseId, chest.clone().add(0.5, 2.5, 0.5), List.of(
                "§a§l" + title,
                "§7Click để mở",
                "§a/g donate §7 để donate cho Guild"
        ));
    }

    public static void loadAllChestHolograms() {
        for (Map.Entry<String, BaseData.BaseClaim> entry : BaseData.loadBases().entrySet()) {
            if (entry.getValue().isClaimed()) createChestHologram(entry.getKey(), "Kho Guild");
        }
        Bukkit.getLogger().info("[BaseHologram] Đã load TextDisplay cho kho Guild.");
    }
}
