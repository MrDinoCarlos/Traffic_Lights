package es.mrdino.trafficlights;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCreativeEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType.SlotType;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Holds one temporary copy of each design piece in the player's hotbar. */
final class DesignHand implements Listener {
    private static final int HOTBAR_SIZE = 9;

    private final JavaPlugin plugin;
    private final NamespacedKey marker;
    private final NamespacedKey instance;
    private final Map<UUID, Integer> previousSlots = new HashMap<>();
    private final Set<String> discarded = new HashSet<>();

    DesignHand(JavaPlugin plugin) {
        this.plugin = plugin;
        marker = new NamespacedKey(plugin, "design_hand");
        instance = new NamespacedKey(plugin, "design_hand_instance");
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getOnlinePlayers().forEach(this::purge);
    }

    boolean equip(Player player, String key, String itemModel, Component name) {
        PlayerInventory inventory = player.getInventory();
        int existing = find(inventory, key);
        if (existing >= 0) {
            inventory.setHeldItemSlot(existing);
            return true;
        }
        int previous = inventory.getHeldItemSlot();
        int slot = empty(inventory.getItem(previous)) ? previous : freeHotbarSlot(inventory);
        if (slot < 0) return false;

        ItemStack model = ItemStack.of(Material.PAPER);
        model.editMeta(meta -> {
            meta.displayName(name);
            meta.setItemModel(new NamespacedKey("traffic_lights", itemModel));
            meta.getPersistentDataContainer().set(marker, PersistentDataType.STRING, key);
            meta.getPersistentDataContainer().set(instance, PersistentDataType.STRING, UUID.randomUUID().toString());
        });
        previousSlots.putIfAbsent(player.getUniqueId(), previous);
        inventory.setItem(slot, model);
        inventory.setHeldItemSlot(slot);
        return true;
    }

    String selected(Player player) {
        if (!previousSlots.containsKey(player.getUniqueId())) return null;
        return key(player.getInventory().getItemInMainHand());
    }

    boolean hasTools(Player player) {
        if (!previousSlots.containsKey(player.getUniqueId())) return false;
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot < HOTBAR_SIZE; slot++) {
            if (key(inventory.getItem(slot)) != null) return true;
        }
        return false;
    }

    boolean remove(Player player, String key) {
        PlayerInventory inventory = player.getInventory();
        int slot = find(inventory, key);
        if (slot < 0) return false;
        inventory.setItem(slot, null);
        return true;
    }

    void clear(Player player) {
        PlayerInventory inventory = player.getInventory();
        Integer previous = previousSlots.remove(player.getUniqueId());
        boolean wasHoldingModel = isDesignItem(inventory.getItemInMainHand());
        purge(player);
        if (previous != null && wasHoldingModel) inventory.setHeldItemSlot(previous);
    }

    void close() {
        plugin.getServer().getOnlinePlayers().forEach(this::clear);
        previousSlots.clear();
        discarded.clear();
    }

    private void purge(Player player) {
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (isDesignItem(inventory.getItem(slot))) inventory.setItem(slot, null);
        }
        if (isDesignItem(player.getItemOnCursor())) player.setItemOnCursor(null);
    }

    private boolean isDesignItem(ItemStack item) {
        return !empty(item) && item.getPersistentDataContainer().has(marker);
    }

    private String key(ItemStack item) {
        if (empty(item)) return null;
        var tags = item.getPersistentDataContainer();
        if (!tags.has(marker, PersistentDataType.STRING)) return null;
        if (!discarded.isEmpty() && discarded.contains(token(item))) return null;
        return tags.get(marker, PersistentDataType.STRING);
    }

    private String token(ItemStack item) {
        if (empty(item)) return null;
        var tags = item.getPersistentDataContainer();
        return tags.has(instance, PersistentDataType.STRING) ? tags.get(instance, PersistentDataType.STRING) : null;
    }

    private int find(PlayerInventory inventory, String toolKey) {
        for (int i = 0; i < HOTBAR_SIZE; i++) {
            if (toolKey.equals(key(inventory.getItem(i)))) return i;
        }
        return -1;
    }

    private static int freeHotbarSlot(PlayerInventory inventory) {
        for (int i = 0; i < HOTBAR_SIZE; i++) {
            if (empty(inventory.getItem(i))) return i;
        }
        return -1;
    }

    private static boolean empty(ItemStack item) {
        return item == null || item.getType().isAir() || item.getAmount() == 0;
    }

    @EventHandler
    public void join(PlayerJoinEvent event) {
        purge(event.getPlayer());
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        clear(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void death(PlayerDeathEvent event) {
        event.getDrops().removeIf(this::isDesignItem);
        clear(event.getEntity());
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void click(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (event instanceof InventoryCreativeEvent && event.getSlotType() == SlotType.OUTSIDE
            && isDesignItem(event.getCursor())) {
            event.setCancelled(true);
            discardInstance(player, token(event.getCursor()));
            return;
        }
        InventoryAction action = event.getAction();
        if ((action == InventoryAction.DROP_ONE_SLOT || action == InventoryAction.DROP_ALL_SLOT)
            && isDesignItem(event.getCurrentItem())
            && event.getClickedInventory() instanceof PlayerInventory inventory && player.equals(inventory.getHolder())) {
            event.setCancelled(true);
            inventory.setItem(event.getSlot(), null);
            return;
        }
        if ((action == InventoryAction.DROP_ONE_CURSOR || action == InventoryAction.DROP_ALL_CURSOR)
            && isDesignItem(player.getItemOnCursor())) {
            event.setCancelled(true);
            player.setItemOnCursor(null);
            return;
        }
        int hotbar = event.getHotbarButton();
        if (event.getClick() == ClickType.NUMBER_KEY && action == InventoryAction.HOTBAR_SWAP
            && event.getClickedInventory() instanceof PlayerInventory inventory && player.equals(inventory.getHolder())
            && event.getSlot() >= 0 && event.getSlot() < HOTBAR_SIZE) return;
        if (isDesignItem(event.getCurrentItem()) || isDesignItem(event.getCursor())
            || hotbar >= 0 && isDesignItem(player.getInventory().getItem(hotbar))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drag(InventoryDragEvent event) {
        if (isDesignItem(event.getOldCursor()) || event.getNewItems().values().stream().anyMatch(this::isDesignItem)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void drop(PlayerDropItemEvent event) {
        ItemStack item = event.getItemDrop().getItemStack();
        if (!isDesignItem(item)) return;
        event.setCancelled(true);
        String token = token(item);
        if (token == null || !discarded.add(token)) return;
        Player player = event.getPlayer();
        // Paper returns a canceled drop to the inventory after notifying listeners.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            try {
                discardInstance(player, token);
            } finally {
                discarded.remove(token);
            }
        });
    }

    private void discardInstance(Player player, String token) {
        if (token == null) return;
        PlayerInventory inventory = player.getInventory();
        for (int slot = 0; slot < inventory.getSize(); slot++) {
            if (token.equals(token(inventory.getItem(slot)))) inventory.setItem(slot, null);
        }
        if (token.equals(token(player.getItemOnCursor()))) player.setItemOnCursor(null);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void swap(PlayerSwapHandItemsEvent event) {
        if (isDesignItem(event.getMainHandItem()) || isDesignItem(event.getOffHandItem())) event.setCancelled(true);
    }
}
