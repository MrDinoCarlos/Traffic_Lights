package es.mrdino.trafficlights;

import io.papermc.paper.event.player.PlayerArmSwingEvent;
import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;

final class HeadPlacementControls implements Listener {
    private final Server server;
    private final TrafficEditor editor;
    private final TrafficDisplays displays;
    private final Map<UUID, Boolean> releases = new HashMap<>();
    private final Map<UUID, Boolean> paletteClicks = new HashMap<>();
    private final Set<UUID> rightClicks = new HashSet<>();

    HeadPlacementControls(JavaPlugin plugin, TrafficEditor editor, TrafficDisplays displays) {
        this.server = plugin.getServer();
        this.editor = editor;
        this.displays = displays;
        server.getPluginManager().registerEvents(this, plugin);
        server.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    private void tick() {
        try {
            for (Player player : server.getOnlinePlayers()) {
                Boolean removeTool = paletteClicks.get(player.getUniqueId());
                if (removeTool != null) editor.designLeftClick(player, removeTool);
                if (!editor.isHoldingHead(player)) continue;
                Boolean apply = releases.get(player.getUniqueId());
                if (apply == null || apply) editor.moveHeldHead(player);
                if (apply != null && editor.isHoldingHead(player)) editor.releaseHeldHead(player, apply);
            }
        } finally {
            releases.clear();
            paletteClicks.clear();
            rightClicks.clear();
        }
    }

    private void release(Player player) {
        // An attack or block click can also emit a swing. Consume the whole input before dropping the head.
        releases.putIfAbsent(player.getUniqueId(), !player.isSneaking());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void interact(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (editor.isDesigning(player)) {
            switch (event.getAction()) {
                case RIGHT_CLICK_AIR, RIGHT_CLICK_BLOCK -> {
                    event.setCancelled(true);
                    if (event.getHand() == EquipmentSlot.HAND && rightClicks.add(player.getUniqueId())) editor.commitDesign(player);
                }
                case LEFT_CLICK_AIR, LEFT_CLICK_BLOCK -> event.setCancelled(true);
                default -> { }
            }
            return;
        }
        if (!editor.isHoldingHead(player)) return;
        switch (event.getAction()) {
            case RIGHT_CLICK_AIR, RIGHT_CLICK_BLOCK -> {
                event.setCancelled(true);
                rightClicks.add(player.getUniqueId());
            }
            case LEFT_CLICK_BLOCK -> {
                event.setCancelled(true);
                if (event.getHand() == EquipmentSlot.HAND) release(player);
            }
            case LEFT_CLICK_AIR -> event.setCancelled(true);
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void interactEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (displays.isCrossingButton(event.getRightClicked())) {
            rightClicks.add(player.getUniqueId());
            return;
        }
        if (editor.isDesigning(player)) {
            event.setCancelled(true);
            if (event.getHand() == EquipmentSlot.HAND && rightClicks.add(player.getUniqueId())) editor.commitDesign(player);
            return;
        }
        // This click can start a grab later in the event, before its swing packet arrives.
        rightClicks.add(player.getUniqueId());
        if (!editor.isHoldingHead(player)) return;
        event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void attack(PrePlayerAttackEntityEvent event) {
        Player player = event.getPlayer();
        if (editor.isDesigning(player)) {
            event.setCancelled(true);
            paletteClicks.putIfAbsent(player.getUniqueId(), player.isSneaking());
            return;
        }
        if (!editor.isHoldingHead(player)) return;
        event.setCancelled(true);
        release(player);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void swing(PlayerArmSwingEvent event) {
        Player player = event.getPlayer();
        if (editor.isDesigning(player)) {
            event.setCancelled(true);
            if (event.getHand() == EquipmentSlot.HAND && !rightClicks.contains(player.getUniqueId())) {
                paletteClicks.putIfAbsent(player.getUniqueId(), player.isSneaking());
            }
            return;
        }
        if (!editor.isHoldingHead(player)) return;
        event.setCancelled(true);
        // A predicted right-click may swing the player's arm, even after the server denied it.
        if (event.getHand() == EquipmentSlot.HAND && !rightClicks.remove(player.getUniqueId())) release(player);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void wheel(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        if (!editor.isHoldingHead(player)) return;
        event.setCancelled(true);
        if (releases.containsKey(player.getUniqueId())) return;
        int steps = Math.floorMod(event.getNewSlot() - event.getPreviousSlot() + 4, 9) - 4;
        if (steps != 0) editor.rotateHeldHead(player, steps);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void swapHands(PlayerSwapHandItemsEvent event) {
        Player player = event.getPlayer();
        if (editor.isDesigning(player)) {
            event.setCancelled(true);
            editor.adjustDesign(player);
            return;
        }
        if (!editor.isHoldingHead(player)) return;
        event.setCancelled(true);
        if (!releases.containsKey(player.getUniqueId())) editor.cycleHeldAxis(player);
    }
}
