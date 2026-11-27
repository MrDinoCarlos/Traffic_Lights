package es.mrdino.trafficlights;

import static es.mrdino.trafficlights.TrafficModel.*;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;

final class TrafficCommands implements BasicCommand, Listener {
    static final String ADMIN = "trafficlights.admin";
    private static final List<String> ACTIONS = List.of("design", "resume", "inspect", "box", "signal", "edit", "select", "link", "unlink", "mode", "remove", "id");
    private final TrafficService service;
    private final TrafficDisplays displays;
    private final TrafficEditor editor;
    private final Messages messages;
    private final PoleCollision collision;
    private final Map<UUID, UUID> selected = new HashMap<>();

    TrafficCommands(TrafficService service, TrafficDisplays displays, TrafficEditor editor, Messages messages, PoleCollision collision) {
        this.service = service;
        this.displays = displays;
        this.editor = editor;
        this.messages = messages;
        this.collision = collision;
    }

    @Override
    public String permission() { return ADMIN; }

    @Override
    public Collection<String> suggest(CommandSourceStack source, String[] args) {
        List<String> options = switch (args.length) {
            case 0, 1 -> ACTIONS;
            case 2 -> switch (args[0].toLowerCase(Locale.ROOT)) {
                case "design" -> List.of("wall", "clear", "remove");
                case "signal" -> Arrays.stream(Support.values()).map(Enum::name).toList();
                case "mode" -> Arrays.stream(Mode.values()).map(Enum::name).toList();
                default -> List.of();
            };
            case 3 -> args[0].equalsIgnoreCase("signal") ? Arrays.stream(Kind.values()).map(Enum::name).toList() : List.of();
            default -> List.of();
        };
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }

    @Override
    public void execute(CommandSourceStack source, String[] args) {
        CommandSender sender = source.getSender();
        if (!(sender instanceof Player player)) {
            send(sender, "players-only");
            return;
        }
        if (args.length == 0) {
            send(player, "help");
            return;
        }
        try {
            switch (args[0].toLowerCase(Locale.ROOT)) {
                case "design" -> {
                    if (args.length > 1 && args[1].equalsIgnoreCase("clear")) editor.clearDesign(player);
                    else if (args.length > 1 && args[1].equalsIgnoreCase("remove")) editor.equipHeadRemover(player);
                    else editor.design(player, args.length > 1 && args[1].equalsIgnoreCase("wall"));
                }
                case "resume" -> editor.resume(player);
                case "inspect" -> {
                    Entity hit = TrafficRay.entity(player, 30, .08, collision,
                        entity -> displays.previewHead(player, entity) != null);
                    if (hit == null || !editor.inspect(player, hit)) send(player, "target-head");
                }
                case "box" -> placed(player, service.placeBox(placement(player), name(args, 1, "Traffic controller")).id());
                case "signal" -> {
                    Support support = args.length > 1 ? value(Support.class, args[1]) : Support.POST;
                    Kind head = args.length > 2 ? value(Kind.class, args[2]) : Kind.VEHICLE;
                    placed(player, service.placePole(placement(player), name(args, 3, "Traffic signal"), Layout.preset(support, head), null).id());
                }
                case "edit" -> {
                    UUID id = target(player);
                    Pole pole = service.pole(id);
                    if (pole == null) editor.open(player, controller(id).id());
                    else editor.openSignal(player, pole);
                }
                case "select" -> {
                    Box box = controller(target(player));
                    selected.put(player.getUniqueId(), box.id());
                    send(player, "selected", Map.of("name", box.name()));
                }
                case "link" -> {
                    Box box = controller(selected.get(player.getUniqueId()));
                    Pole pole = signal(target(player));
                    service.updatePole(box.id(), pole.id(), pole.box(), pole.layout(), pole.layout(), true);
                    send(player, "linked", Map.of("name", box.name()));
                }
                case "unlink" -> {
                    service.unlink(signal(target(player)).id());
                    send(player, "unlinked");
                }
                case "mode" -> {
                    if (args.length != 2) throw new IllegalArgumentException("/traffic mode <AUTO|MAINTENANCE|FAULT|OFF|ALL_RED>");
                    Box box = controller(target(player));
                    Mode mode = value(Mode.class, args[1]);
                    service.updateBox(box.id(), box.revision(), mode, box.plan());
                    send(player, "mode", Map.of("mode", mode.name()));
                }
                case "remove" -> {
                    UUID id = target(player);
                    service.remove(id);
                    displays.refresh(id);
                    send(player, "removed");
                }
                case "id" -> {
                    String id = target(player).toString();
                    player.sendMessage(Component.text(id).clickEvent(ClickEvent.copyToClipboard(id)));
                }
                default -> send(player, "help");
            }
        } catch (IllegalArgumentException error) {
            player.sendMessage(Component.text(error.getMessage(), NamedTextColor.RED));
        } catch (UncheckedIOException error) {
            send(player, "save-error");
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void interact(PlayerInteractEntityEvent event) {
        if (event.getHand() != EquipmentSlot.HAND) return;
        Player player = event.getPlayer();
        Entity clicked = event.getRightClicked();
        if (editor.inspect(player, clicked)) {
            event.setCancelled(true);
            return;
        }
        UUID owner = collision.owner(clicked);
        if (owner != null) {
            event.setCancelled(true);
            if (!inspectThroughCollision(player)) interactWithPlacement(player, owner);
            return;
        }
        UUID id = displays.at(clicked);
        if (id != null && interactWithPlacement(player, id)) event.setCancelled(true);
    }

    @EventHandler
    public void interact(PlayerInteractEvent event) {
        if (event.getHand() != EquipmentSlot.HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK
            || event.getClickedBlock() == null) return;
        Player player = event.getPlayer();
        if (editor.isDesigning(player) || editor.isHoldingHead(player)) return;
        UUID id = collision.owner(event.getClickedBlock());
        if (id == null) return;
        if (inspectThroughCollision(player) || interactWithPlacement(player, id)) event.setCancelled(true);
    }

    private boolean inspectThroughCollision(Player player) {
        var range = player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        Entity preview = TrafficRay.entity(player, range == null ? 4.5 : range.getValue(), .08, collision,
            entity -> displays.previewHead(player, entity) != null || displays.previewSetup(player, entity));
        return preview != null && editor.inspect(player, preview);
    }

    private boolean interactWithPlacement(Player player, UUID id) {
        Box box = service.box(id);
        if (box != null && player.hasPermission(ADMIN)) {
            editor.open(player, id);
            return true;
        }
        Pole pole = service.pole(id);
        if (pole == null || pole.layout().heads().stream().noneMatch(head -> head.kind().pedestrian())) return false;
        Box controller = service.box(pole.box());
        if (controller == null) {
            crossingStatus(player, "crossing-unlinked", NamedTextColor.YELLOW);
            return true;
        }
        if (service.mode(controller.id()) != Mode.AUTO) {
            crossingStatus(player, "crossing-unavailable", NamedTextColor.YELLOW);
            return true;
        }
        if (controller.automaticRouting() && !controller.crossingOnDemand()) {
            crossingStatus(player, "crossing-automatic", NamedTextColor.AQUA);
            return true;
        }
        List<String> groups = pole.layout().heads().stream().filter(head -> head.kind().pedestrian())
            .map(head -> service.effectiveGroup(pole, head)).filter(Objects::nonNull).distinct().toList();
        boolean called = false;
        for (String group : groups) {
            called |= service.call(pole.box(), group);
        }
        if (called) crossingStatus(player, "crossing", NamedTextColor.GREEN);
        else if (groups.stream().anyMatch(group -> service.isPendingCall(controller.id(), group))) {
            crossingStatus(player, "crossing-pending", NamedTextColor.GREEN);
        } else crossingStatus(player, "crossing-unavailable", NamedTextColor.YELLOW);
        return true;
    }

    private void crossingStatus(Player player, String key, NamedTextColor color) {
        player.sendActionBar(Component.text(messages.text("command." + key, Map.of()), color));
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        selected.remove(id);
        editor.quit(event.getPlayer());
    }

    private void placed(Player player, UUID id) {
        displays.refresh(id);
        send(player, "placed");
    }

    private Anchor placement(Player player) {
        var trace = TrafficRay.blocks(player.getEyeLocation(), 12, false, collision);
        var block = trace == null ? null : trace.getHitBlock();
        if (block == null) throw new IllegalArgumentException(messages.text("command.target-block", Map.of()));
        double y = trace.getHitBlockFace() == org.bukkit.block.BlockFace.UP
            ? trace.getHitPosition().getY() : block.getBoundingBox().getMaxY();
        return new Anchor(player.getWorld().getUID(), block.getX() + .5, y, block.getZ() + .5,
            Math.IEEEremainder(180 - player.getYaw(), 360));
    }

    private UUID target(Player player) {
        Entity hit = TrafficRay.entity(player, 14, .12, collision,
            entity -> displays.at(entity) != null || collision.owner(entity) != null);
        UUID id = hit == null ? null : displays.at(hit);
        if (id == null && hit != null) id = collision.owner(hit);
        if (id == null) throw new IllegalArgumentException(messages.text("command.target-placement", Map.of()));
        return id;
    }

    private Box controller(UUID id) {
        Box box = service.box(id);
        if (box == null) throw new IllegalArgumentException(messages.text("command.target-box", Map.of()));
        return box;
    }

    private Pole signal(UUID id) {
        Pole pole = service.pole(id);
        if (pole == null) throw new IllegalArgumentException(messages.text("command.target-signal", Map.of()));
        return pole;
    }

    private void send(CommandSender sender, String key) { send(sender, key, Map.of()); }

    private void send(CommandSender sender, String key, Map<String, String> values) {
        sender.sendMessage(Component.text(messages.text("command." + key, values)));
    }

    private static String name(String[] args, int from, String fallback) {
        return args.length <= from ? fallback : String.join(" ", Arrays.copyOfRange(args, from, args.length));
    }

    private static <T extends Enum<T>> T value(Class<T> type, String argument) {
        return Enum.valueOf(type, argument.toUpperCase(Locale.ROOT));
    }
}
