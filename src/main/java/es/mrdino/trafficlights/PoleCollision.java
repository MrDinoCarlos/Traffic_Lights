package es.mrdino.trafficlights;

import static es.mrdino.trafficlights.TrafficModel.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.util.TriState;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Shulker;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

final class PoleCollision implements Listener {
    private static final int PLAYER_RANGE = 16;

    private record ChunkKey(UUID world, int x, int z) {
        static ChunkKey of(Chunk chunk) {
            return new ChunkKey(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ());
        }
    }

    private record Cell(ChunkKey chunk, int position) {}

    private final JavaPlugin plugin;
    private final NamespacedKey marker;
    private final NamespacedKey collider;
    private final boolean enabled;
    private final Map<ChunkKey, Map<Integer, Set<UUID>>> columns = new HashMap<>();
    private final Map<ChunkKey, Map<Integer, Shulker>> loaded = new HashMap<>();
    private int ticks;

    PoleCollision(JavaPlugin plugin, TrafficService service) {
        this.plugin = plugin;
        marker = new NamespacedKey(plugin, "pole_barriers");
        collider = new NamespacedKey(plugin, "pole_collider");
        enabled = plugin.getConfig().getBoolean("collision.poles", true);
        if (enabled) {
            for (Pole pole : service.poles()) {
                for (Cell cell : footprint(pole)) add(cell, pole.id());
            }
            service.onPoleChange(this::update);
        }
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        for (World world : plugin.getServer().getWorlds()) {
            for (Chunk chunk : world.getLoadedChunks()) reconcile(chunk);
        }
    }

    boolean owns(Block block) {
        if (block.getType() != Material.BARRIER) return false;
        int position = position(block.getX(), block.getY(), block.getZ());
        int[] stored = block.getChunk().getPersistentDataContainer().get(marker, PersistentDataType.INTEGER_ARRAY);
        if (stored == null) return false;
        for (int entry : stored) {
            if (entry == position) return true;
        }
        return false;
    }

    UUID owner(Block block) {
        if (!owns(block)) return null;
        return owner(ChunkKey.of(block.getChunk()), position(block.getX(), block.getY(), block.getZ()));
    }

    UUID owner(Entity entity) {
        if (!(entity instanceof Shulker)) return null;
        Integer position = entity.getPersistentDataContainer().get(collider, PersistentDataType.INTEGER);
        return position == null ? null : owner(ChunkKey.of(entity.getChunk()), position);
    }

    private UUID owner(ChunkKey chunk, int position) {
        var cells = columns.get(chunk);
        if (cells == null) return null;
        var owners = cells.get(position);
        return owners == null ? null : owners.iterator().next();
    }

    @EventHandler
    public void chunkLoaded(ChunkLoadEvent event) {
        reconcile(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void chunkUnloaded(ChunkUnloadEvent event) {
        var entities = loaded.remove(ChunkKey.of(event.getChunk()));
        if (entities != null) entities.values().forEach(Entity::remove);
    }

    @EventHandler(ignoreCancelled = true)
    public void damage(EntityDamageEvent event) {
        if (owner(event.getEntity()) != null) event.setCancelled(true);
    }

    void close() {
        loaded.values().forEach(entities -> entities.values().forEach(Entity::remove));
        loaded.clear();
    }

    void tick() {
        if (!enabled || ++ticks % 5 != 0 || columns.isEmpty()) return;
        for (World world : plugin.getServer().getWorlds()) {
            if (world.getPlayers().isEmpty() && loaded.isEmpty()) continue;
            var players = world.getPlayers().stream().map(player -> player.getLocation()).toList();
            var nearbyChunks = new HashSet<ChunkKey>();
            UUID id = world.getUID();
            for (Location player : players) {
                int minX = (player.getBlockX() - PLAYER_RANGE) >> 4;
                int maxX = (player.getBlockX() + PLAYER_RANGE) >> 4;
                int minZ = (player.getBlockZ() - PLAYER_RANGE) >> 4;
                int maxZ = (player.getBlockZ() + PLAYER_RANGE) >> 4;
                for (int x = minX; x <= maxX; x++) {
                    for (int z = minZ; z <= maxZ; z++) {
                        ChunkKey key = new ChunkKey(id, x, z);
                        if (columns.containsKey(key)) nearbyChunks.add(key);
                    }
                }
            }
            for (ChunkKey key : List.copyOf(loaded.keySet())) {
                if (key.world().equals(id) && !nearbyChunks.contains(key)) {
                    loaded.remove(key).values().forEach(Entity::remove);
                }
            }
            for (ChunkKey key : nearbyChunks) {
                if (world.isChunkLoaded(key.x(), key.z())) reconcile(world.getChunkAt(key.x(), key.z()), players);
            }
        }
    }

    private void update(Pole before, Pole after) {
        Set<Cell> oldCells = footprint(before);
        Set<Cell> newCells = footprint(after);
        if (oldCells.equals(newCells)) return;
        Set<ChunkKey> changed = new HashSet<>();
        for (Cell cell : oldCells) {
            if (newCells.contains(cell)) continue;
            remove(cell, before.id());
            changed.add(cell.chunk());
        }
        for (Cell cell : newCells) {
            if (oldCells.contains(cell)) continue;
            add(cell, after.id());
            changed.add(cell.chunk());
        }
        for (ChunkKey chunk : changed) {
            World world = plugin.getServer().getWorld(chunk.world());
            if (world != null && world.isChunkLoaded(chunk.x(), chunk.z())) {
                reconcile(world.getChunkAt(chunk.x(), chunk.z()));
            }
        }
    }

    private void add(Cell cell, UUID owner) {
        columns.computeIfAbsent(cell.chunk(), ignored -> new HashMap<>())
            .computeIfAbsent(cell.position(), ignored -> new LinkedHashSet<>()).add(owner);
    }

    private void remove(Cell cell, UUID owner) {
        var cells = columns.get(cell.chunk());
        var owners = cells.get(cell.position());
        owners.remove(owner);
        if (owners.isEmpty()) cells.remove(cell.position());
        if (cells.isEmpty()) columns.remove(cell.chunk());
    }

    private void reconcile(Chunk chunk) {
        List<Location> players = columns.containsKey(ChunkKey.of(chunk))
            ? chunk.getWorld().getPlayers().stream().map(player -> player.getLocation()).toList() : List.of();
        reconcile(chunk, players);
    }

    private void reconcile(Chunk chunk, List<Location> players) {
        var data = chunk.getPersistentDataContainer();
        int[] stored = data.get(marker, PersistentDataType.INTEGER_ARRAY);
        if (stored != null) {
            for (int position : stored) {
                Block block = block(chunk, position);
                if (block != null && block.getType() == Material.BARRIER) block.setType(Material.AIR, false);
            }
            data.remove(marker);
        }
        ChunkKey key = ChunkKey.of(chunk);
        var expected = columns.get(key);
        if (expected == null || players.isEmpty()) {
            var expired = loaded.remove(key);
            if (expired != null) expired.values().forEach(Entity::remove);
            return;
        }
        var entities = loaded.computeIfAbsent(key, ignored -> new HashMap<>());
        entities.entrySet().removeIf(entry -> {
            Block block = block(chunk, entry.getKey());
            if (entry.getValue().isValid() && expected.containsKey(entry.getKey()) && block != null
                && block.getType().isAir() && nearby(block, players)) {
                return false;
            }
            entry.getValue().remove();
            return true;
        });
        for (int position : expected.keySet()) {
            if (entities.containsKey(position)) continue;
            Block block = block(chunk, position);
            if (block == null || !block.getType().isAir() || !nearby(block, players)) continue;
            entities.put(position, spawn(block, position));
        }
    }

    private static boolean nearby(Block block, List<Location> players) {
        for (Location player : players) {
            double dx = block.getX() + .5 - player.getX();
            double dy = block.getY() + .5 - player.getY();
            double dz = block.getZ() + .5 - player.getZ();
            if (dx * dx + dy * dy + dz * dz <= PLAYER_RANGE * PLAYER_RANGE) return true;
        }
        return false;
    }

    private Shulker spawn(Block block, int position) {
        var at = new Location(block.getWorld(), block.getX() + .5, block.getY(), block.getZ() + .5);
        // A closed shulker supplies vanilla client and server collision for a full cube.
        return block.getWorld().spawn(at, Shulker.class, entity -> {
            entity.setAI(false);
            entity.setAware(false);
            entity.setInvisible(true);
            entity.setInvulnerable(true);
            entity.setSilent(true);
            entity.setGravity(false);
            entity.setCollidable(true);
            entity.setPersistent(false);
            entity.setRemoveWhenFarAway(false);
            entity.setDespawnInPeacefulOverride(TriState.FALSE);
            entity.setPeek(0);
            entity.getPersistentDataContainer().set(collider, PersistentDataType.INTEGER, position);
        });
    }

    private static Block block(Chunk chunk, int position) {
        int y = position >> 8;
        if (y < chunk.getWorld().getMinHeight() || y >= chunk.getWorld().getMaxHeight()) return null;
        return chunk.getBlock(position & 15, y, (position >> 4) & 15);
    }

    private static Set<Cell> footprint(Pole pole) {
        if (pole == null || pole.layout().support() == Support.WALL) return Set.of();
        Layout layout = pole.layout();
        Support support = layout.support();
        boolean portal = support == Support.PORTAL || support == Support.PORTAL_LEFT;
        double height = portal ? layout.height() + .19 : layout.height();
        if (support.overhead() && !portal) height -= TrafficDisplays.mastBendRadius(layout);
        Set<Cell> cells = new HashSet<>();
        Anchor anchor = pole.anchor();
        addColumn(cells, anchor, anchor.x(), anchor.z(), height);
        if (portal) {
            double yaw = Math.toRadians(anchor.yaw() + layout.yaw());
            double end = support.direction() * layout.span();
            addColumn(cells, anchor, anchor.x() + end * Math.cos(yaw), anchor.z() - end * Math.sin(yaw), height);
        }
        return cells;
    }

    private static void addColumn(Set<Cell> cells, Anchor anchor, double x, double z, double height) {
        int bx = (int) Math.floor(x);
        int bz = (int) Math.floor(z);
        ChunkKey chunk = new ChunkKey(anchor.world(), bx >> 4, bz >> 4);
        for (int y = (int) Math.floor(anchor.y()); y < Math.ceil(anchor.y() + height); y++) {
            cells.add(new Cell(chunk, position(bx, y, bz)));
        }
    }

    private static int position(int x, int y, int z) {
        return (y << 8) | ((z & 15) << 4) | (x & 15);
    }
}
