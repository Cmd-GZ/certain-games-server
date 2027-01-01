package com.disaster.loot;

import com.disaster.DisasterArena;
import com.disaster.DisasterPlugin;
import com.disaster.util.EntityTag;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 对局中周期性在存活玩家附近空投补给，过期或结算时清掉。 */
public final class LootService {

    private final DisasterPlugin plugin;
    private final DisasterArena arena;
    private final LootTable table;
    private final Map<UUID, Long> drops = new LinkedHashMap<>();
    private int timer;

    public LootService(DisasterPlugin plugin, DisasterArena arena) {
        this.plugin = plugin;
        this.arena = arena;
        this.table = LootTable.fromConfig(plugin);
    }

    public void start() {
        timer = 0;
        drops.clear();
    }

    public void tick() {
        if (!plugin.getConfig().getBoolean("loot.enabled", true) || table.isEmpty()) {
            return;
        }
        timer++;
        expire();
        int interval = Math.max(3, plugin.getConfig().getInt("loot.interval-seconds", 12));
        if (timer % interval != 0) {
            return;
        }
        int perSpawn = Math.max(1, plugin.getConfig().getInt("loot.per-spawn", 2));
        int dropped = 0;
        for (Player player : shuffledAlive()) {
            if (dropped >= perSpawn) {
                break;
            }
            ItemStack item = table.roll(arena.getRandom());
            Location loc = spawnSpot(player);
            if (item == null || loc == null) {
                continue;
            }
            Item entity = loc.getWorld().dropItem(loc, item);
            entity.setPickupDelay(0);
            entity.setGlowing(true);
            EntityTag.tag(entity, EntityTag.ARENA, arena.getRoomId());
            EntityTag.tag(entity, EntityTag.LOOT, "1");
            drops.put(entity.getUniqueId(), System.currentTimeMillis()
                    + Math.max(5, plugin.getConfig().getInt("loot.despawn-seconds", 45)) * 1000L);
            dropped++;
        }
    }

    private List<Player> shuffledAlive() {
        List<Player> players = new ArrayList<>(arena.alivePlayers());
        java.util.Collections.shuffle(players, arena.getRandom());
        return players;
    }

    private Location spawnSpot(Player player) {
        World world = arena.getWorld();
        if (world == null) {
            return null;
        }
        double radius = Math.max(2, plugin.getConfig().getInt("loot.radius", 12));
        for (int attempt = 0; attempt < 8; attempt++) {
            double dx = arena.getRandom().nextDouble(-radius, radius);
            double dz = arena.getRandom().nextDouble(-radius, radius);
            Location base = player.getLocation().clone().add(dx, 0.0, dz);
            if (!arena.isInside(base)) {
                continue;
            }
            for (int y = (int) base.getY() + 3; y >= arena.getMinY(); y--) {
                if (!world.getBlockAt(base.getBlockX(), y, base.getBlockZ()).getType().isAir()) {
                    return new Location(world, base.getBlockX() + 0.5, y + 1.0, base.getBlockZ() + 0.5);
                }
            }
        }
        return player.getLocation();
    }

    private void expire() {
        long now = System.currentTimeMillis();
        List<UUID> remove = new ArrayList<>();
        for (Map.Entry<UUID, Long> entry : drops.entrySet()) {
            Entity entity = Bukkit.getEntity(entry.getKey());
            if (entity == null || !entity.isValid() || now >= entry.getValue()) {
                if (entity != null) {
                    entity.remove();
                }
                remove.add(entry.getKey());
            }
        }
        for (UUID id : remove) {
            drops.remove(id);
        }
    }

    public void clear() {
        for (UUID id : new ArrayList<>(drops.keySet())) {
            Entity entity = Bukkit.getEntity(id);
            if (entity != null) {
                entity.remove();
            }
        }
        drops.clear();
    }
}
