package es.mrdino.trafficlights;

import static es.mrdino.trafficlights.TrafficModel.*;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput.OptionEntry;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.ShadowColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Vector;

final class TrafficEditor {
    private static final ClickCallback.Options CLICK = ClickCallback.Options.builder().lifetime(Duration.ofMinutes(15)).build();
    private static final long RENEW_ACTIONS_AFTER = Duration.ofMinutes(10).toNanos();
    private static final Key UI_FONT = Key.key("traffic_lights:ui");
    private static final Key DIALOG_FONT = Key.key("traffic_lights:dialog");
    private static final Key HEAD_PICKER_FONT = Key.key("traffic_lights:head_picker");
    // Action glyphs use fixed indexes in the resource pack. Empty slots are retired artwork.
    private static final List<String> ILLUSTRATED_ACTIONS = List.of("linked-signals", "available-signals", "cycle", "operating-mode",
        "requests", "close", "catalog-previous", "catalog-next", "catalog-use", "back", "cancel", "preview-rotate", "fail-safe",
        "preview-world", "mount-adjust", "heads", "place", "save-signal", "save-phase", "set-aspects", "phase-options",
        "back-to-preview", "change-head-type", "position-orientation", "", "", "head-gallery-use",
        "head-gallery-browse", "head-family-road", "head-family-arrows", "head-family-crossings", "head-family-transit", "head-family-warning",
        "head-move-world");
    private static final TextColor INK = TextColor.color(0xe8f1ef);
    private static final TextColor MUTED = TextColor.color(0xb8c9c5);
    private static final TextColor MINT = TextColor.color(0x8ce6c8);
    private static final TextColor AMBER = TextColor.color(0xffcc79);
    private static final TextColor RED = TextColor.color(0xff8583);
    private static final int PAGE_SIZE = 6;
    private static final int BODY_WIDTH = 288;
    private static final int CONTROL_WIDTH = 288;
    private static final int BUTTON_WIDTH = 142;
    private static final int HEAD_GRID_WIDTH = 94;
    private static final int HEAD_GRID_PAGE_SIZE = 9;
    private static final int LIST_WIDTH = 246;
    private static final int GALLERY_PREVIEW_SIZE = 56;
    private static final List<Kind> HEAD_TYPES = Arrays.stream(HeadFamily.values()).flatMap(family -> family.types.stream()).toList();
    private static final int NUMBER_LENGTH = 24;
    private static final List<Aspect> FALLBACKS = List.of(Aspect.FLASH_AMBER, Aspect.FLASH_RED, Aspect.RED, Aspect.DARK);
    private static final double MIN_HEAD_REACH = 1.25;
    private static final double MAX_HEAD_REACH = 30;

    private enum AdjustAxis {
        YAW("grab-yaw"), PITCH("grab-pitch"), ROLL("grab-roll"), DISTANCE("grab-distance");

        final String key;

        AdjustAxis(String key) { this.key = key; }

        AdjustAxis next() { return values()[(ordinal() + 1) % values().length]; }
    }

    private enum Icon {
        TRAFFIC(0xe100), CABINET(0xe101), SIGNAL(0xe102), PROGRAM(0xe103), LINK(0xe104), PREVIEW(0xe105),
        MODE(0xe106), ADD(0xe107), BACK(0xe108), SAVE(0xe109), INFO(0xe10a), PLACE(0xe10b), MOUNT(0xe10c),
        STOP(0xe10d), CAUTION(0xe10e), GO(0xe10f), NEXT(0xe112);

        private final String glyph;
        Icon(int codePoint) { glyph = Character.toString(codePoint); }
    }

    private enum HeadFamily {
        ROAD("head-family-road", Kind.VEHICLE, Kind.TWO_ASPECT),
        ARROWS("head-family-arrows", Kind.ARROW_LEFT, Kind.ARROW_RIGHT, Kind.ARROW_STRAIGHT),
        CROSSINGS("head-family-crossings", Kind.PEDESTRIAN, Kind.COUNTDOWN),
        TRANSIT("head-family-transit", Kind.BICYCLE, Kind.TRANSIT),
        WARNING("head-family-warning", Kind.BEACON);

        final String key;
        final List<Kind> types;

        HeadFamily(String key, Kind... types) {
            this.key = key;
            this.types = List.of(types);
        }

        static HeadFamily of(Kind type) {
            return Arrays.stream(values()).filter(family -> family.types.contains(type)).findFirst().orElseThrow();
        }
    }

    private static final class Draft {
        final Anchor anchor;
        final Pole original;
        final UUID box;
        final int returnPage;
        Layout layout;
        String name;
        boolean cabinet;
        int catalogIndex;
        int catalogAngle;

        Draft(Anchor anchor, Pole original, UUID box, int returnPage, Layout layout, String name) {
            this.anchor = anchor;
            this.original = original;
            this.box = box;
            this.returnPage = returnPage;
            this.layout = layout;
            this.name = name;
        }
    }

    private static final class HeldHead {
        final Draft draft;
        final Layout before;
        final int index;
        final Head initial;
        final Vector pickupOffset;
        Head pose;
        AdjustAxis axis = AdjustAxis.YAW;
        double reach;
        double yaw;
        double pitch;
        double roll;

        HeldHead(Draft draft, int index, Head initial, Vector pickupOffset, double reach) {
            this.draft = draft;
            before = draft.layout;
            this.index = index;
            this.initial = initial;
            this.pickupOffset = pickupOffset;
            this.reach = reach;
            yaw = initial.yaw();
            pitch = initial.pitch();
            roll = initial.roll();
            pose = initial;
        }
    }

    private static final class PhaseDraft {
        final Box box;
        final int index;
        final Map<String, Aspect> groups;
        int position;
        String name;
        double seconds;
        String demand;

        PhaseDraft(Box box, int index, Stage stage) {
            this.box = box;
            this.index = index;
            position = index;
            name = stage.name();
            seconds = stage.seconds();
            groups = new LinkedHashMap<>(stage.groups());
            demand = stage.demand();
        }

        boolean isNew() { return index == box.plan().stages().size(); }
    }

    private record Button(Component title, Component tooltip, Consumer<DialogResponseView> action, String key) {
        Button(Component title, Component tooltip, Consumer<DialogResponseView> action) {
            this(title, tooltip, action, null);
        }
    }
    private record ModelPreview(String model, int size, int descriptionWidth) {}
    private record Screen(Component title, List<Component> body, List<DialogInput> inputs, List<Button> buttons,
                          Button footer, ModelPreview preview, int columns) {}
    private record PlacementChoice(String title, String help, String model, Layout layout, boolean cabinet) {}
    private record HeadGallery(Draft draft, int index, Head initial, boolean inPreview) {}

    private static final class DesignTool {
        final PlacementChoice support;
        final Kind head;
        double rotation;
        boolean mirror;
        Layout mirroredLayout;

        DesignTool(PlacementChoice support, Kind head) {
            this.support = support;
            this.head = head;
        }

        boolean overhead() { return support != null && !support.cabinet() && support.layout().support().overhead(); }

        boolean removesHead() { return support == null && head == null; }

        Layout layout() {
            Layout layout = support.layout();
            if (!mirror) return layout;
            if (mirroredLayout == null) {
                Support other = switch (layout.support()) {
                    case MAST -> Support.MAST_LEFT;
                    case MAST_LEFT -> Support.MAST;
                    case PORTAL -> Support.PORTAL_LEFT;
                    case PORTAL_LEFT -> Support.PORTAL;
                    default -> layout.support();
                };
                mirroredLayout = layout.remount(other, layout.height(), layout.span(), layout.yaw());
            }
            return mirroredLayout;
        }
    }

    private static final class DesignPalette {
        final Map<String, DesignTool> tools = new HashMap<>();
        DesignTool displayed;
        DesignAim.ExistingHead removalTarget;
        boolean styled;
        int hintTick;
    }

    private static final class ActiveScreen {
        final Screen screen;
        final UUID watchedBox;
        final Component error;
        final boolean styled;
        DialogType actions;
        List<Component> shown;
        long actionsBoundAt;

        ActiveScreen(Screen screen, UUID watchedBox, Component error, boolean styled) {
            this.screen = screen;
            this.watchedBox = watchedBox;
            this.error = error;
            this.styled = styled;
        }
    }

    private final JavaPlugin plugin;
    private final TrafficService service;
    private final TrafficDisplays displays;
    private final Messages messages;
    private final TrafficPack pack;
    private final PoleCollision collision;
    private final DesignHand designHand;
    private final Map<UUID, Draft> drafts = new HashMap<>();
    private final Map<UUID, ActiveScreen> screens = new HashMap<>();
    private final Map<UUID, HeldHead> heldHeads = new HashMap<>();
    private final Map<UUID, DesignPalette> designPalettes = new HashMap<>();

    TrafficEditor(JavaPlugin plugin, TrafficService service, TrafficDisplays displays, Messages messages, TrafficPack pack,
                  PoleCollision collision) {
        this.plugin = plugin;
        this.service = service;
        this.displays = displays;
        this.messages = messages;
        this.pack = pack;
        this.collision = collision;
        designHand = new DesignHand(plugin);
        new HeadPlacementControls(plugin, this, displays);
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::refreshDashboards, 20L, 20L);
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            if (designPalettes.isEmpty()) return;
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                DesignPalette palette = designPalettes.get(player.getUniqueId());
                if (palette != null) updateDesign(player, palette);
            }
        }, 2L, 3L);
    }

    void design(Player player, boolean wall) {
        resetEditor(player);
        if (wall) {
            equipDesign(player, preset("preset-wall", "wall", Support.WALL, Kind.VEHICLE), null);
            return;
        }
        Location location = player.getLocation();
        Anchor anchor = new Anchor(location.getWorld().getUID(), location.getX(), location.getY(), location.getZ(), 0);
        Draft draft = new Draft(anchor, null, null, 0, Layout.preset(Support.POST, Kind.VEHICLE), label("signal"));
        drafts.put(player.getUniqueId(), draft);
        catalog(player, draft);
    }

    void resume(Player player) {
        if (drafts.get(player.getUniqueId()) == null && designPalettes.containsKey(player.getUniqueId())) {
            design(player, false);
            return;
        }
        Draft draft = drafts.get(player.getUniqueId());
        if (draft == null) { player.sendMessage(c("no-draft")); return; }
        if (isHoldingHead(player)) releaseHeldHead(player, false);
        review(player, draft);
    }

    void quit(Player player) {
        stopDesign(player);
        resetEditor(player);
    }

    private void resetEditor(Player player) {
        var palette = designPalettes.get(player.getUniqueId());
        if (palette != null) clearDesignOverlay(player, palette);
        heldHeads.remove(player.getUniqueId());
        drafts.remove(player.getUniqueId());
        screens.remove(player.getUniqueId());
        displays.clearPreview(player);
    }

    void close() {
        for (Player player : plugin.getServer().getOnlinePlayers()) quit(player);
        designHand.close();
    }

    boolean inspect(Player player, Entity entity) {
        if (isHoldingHead(player)) return true;
        Integer index = displays.previewHead(player, entity);
        boolean setup = displays.previewSetup(player, entity);
        Draft draft = drafts.get(player.getUniqueId());
        if (draft == null || !setup && (index == null || index >= draft.layout.heads().size())) return false;
        if (!canEdit(player)) return true;
        if (draft.box != null && service.box(draft.box) == null) {
            resetEditor(player);
            player.sendMessage(c("missing-box").color(RED));
        } else if (setup) {
            review(player, draft);
        } else if (player.isSneaking()) {
            try { grabHead(player, draft, index, draft.layout.heads().get(index), true); }
            catch (IllegalArgumentException error) { player.sendMessage(Component.text(error.getMessage(), RED)); }
        } else {
            head(player, draft, index, draft.layout.heads().get(index), true);
        }
        return true;
    }

    void open(Player player, UUID id) {
        resetEditor(player);
        controller(player, id);
    }

    void openSignal(Player player, Pole pole) {
        resetEditor(player);
        Draft draft = new Draft(pole.anchor(), pole, pole.box(), 0, pole.layout(), pole.name());
        drafts.put(player.getUniqueId(), draft);
        review(player, draft);
    }

    private void controller(Player player, UUID id) {
        Box box = requireBox(id);
        var actions = new ArrayList<>(List.of(
            button(player, "linked-signals", Icon.LINK, ignored -> signals(player, id, true, 0)),
            button(player, "available-signals", Icon.ADD, ignored -> signals(player, id, false, 0)),
            button(player, "cycle", Icon.PROGRAM, ignored -> program(player, id, 0)),
            button(player, "operating-mode", Icon.MODE, ignored -> operation(player, id)),
            button(player, "signal-routing", Icon.MOUNT, ignored -> routing(player, id))));
        if (!box.automaticRouting() || box.crossingOnDemand()) {
            actions.add(button(player, "requests", Icon.ADD, ignored -> calls(player, id, 0)));
        }
        var screen = new Screen(screenTitle(player, shorten(box.name(), 30)), List.of(), List.of(), actions,
            button(player, "close", Icon.BACK, ignored -> closeEditor(player)), null, 2);
        openScreen(player, screen, id, null);
    }

    private void refreshDashboards() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            ActiveScreen active = screens.get(player.getUniqueId());
            if (active == null || active.watchedBox == null) continue;
            Box box = service.box(active.watchedBox);
            if (box == null || !canEdit(player)) closeEditor(player);
            else if (active.styled != pack.hasPack(player)) controller(player, box.id());
            else updateDashboard(player, active, box);
        }
    }

    private void updateDashboard(Player player, ActiveScreen active, Box box) {
        Mode mode = service.mode(box.id());
        int stage = service.currentStage(box.id());
        int seconds = service.secondsRemaining(box.id());
        List<Pole> poles = service.signalsFor(box.id());
        long linked = poles.stream().filter(pole -> box.id().equals(pole.box())).count();
        Component operating = c("mode").color(MUTED).append(Component.text("  " + label(mode.name()), modeColor(mode))
            .decorate(TextDecoration.BOLD));
        Plan plan = service.activePlan(box);
        Component phase;
        if (stage >= 0) {
            Stage running = plan.stages().get(stage);
            phase = c("dashboard-phase", Map.of("phase", shorten(phaseName(box, running), 32), "seconds", Integer.toString(seconds))).color(INK);
        } else {
            phase = info(mode == Mode.AUTO ? "starting-cycle" : "cycle-paused");
        }
        Component counts = c("links-count", Map.of("linked", String.valueOf(linked), "available", String.valueOf(poles.size() - linked))).color(MUTED);
        var body = new ArrayList<>(List.of(operating, phase, counts, routingMode(box)));
        if (pack.hasPack(player)) {
            int completed = stage < 0 ? 0 : 10 - (int) Math.ceil(10.0 * seconds / Math.ceil(plan.stages().get(stage).seconds()));
            body.add(Component.text("\ue343".repeat(completed) + "\ue344".repeat(10 - completed)).font(DIALOG_FONT));
        }
        boolean renewActions = System.nanoTime() - active.actionsBoundAt >= RENEW_ACTIONS_AFTER;
        if (renewActions) active.actions = actions(player, active);
        if (!renewActions && body.equals(active.shown)) return;
        active.shown = body;
        draw(player, active, body);
    }

    private ArrayList<Component> dashboardStatus(Box box, Mode mode, int active) {
        var status = new ArrayList<Component>();
        status.add(Component.text(label("mode") + "  ", MUTED).append(Component.text(label(mode.name()), modeColor(mode))));
        if (active >= 0) status.add(Component.text(label("now-running") + "  ", MUTED)
            .append(Component.text(phaseName(box, service.activePlan(box).stages().get(active)), INK)));
        else if (mode == Mode.AUTO) status.add(c("starting-cycle").color(AMBER));
        return status;
    }

    private void calls(Player player, UUID id, int page) {
        Box box = requireBox(id);
        if (box.automaticRouting() && !box.crossingOnDemand()) {
            routing(player, id);
            return;
        }
        List<String> groups = requestGroups(box);
        if (groups.isEmpty()) {
            boolean automatic = box.automaticRouting();
            show(player, Icon.ADD, label("requests"), List.of(info(automatic ? "no-auto-requests" : "no-requests")), List.of(),
                List.of(automatic ? button(player, "available-signals", Icon.ADD, ignored -> signals(player, id, false, 0))
                    : button(player, "cycle", Icon.PROGRAM, ignored -> program(player, id, 0))),
                back(player, ignored -> controller(player, id)), null);
            return;
        }
        int current = page(groups.size(), page);
        var buttons = new ArrayList<Button>();
        for (String group : pageOf(groups, current)) {
            boolean pending = service.isPendingCall(id, group);
            String key = box.automaticRouting() ? (pending ? "crossing-queued" : "request-crossing")
                : (pending ? "request-queued" : "request-group");
            buttons.add(new Button(c(key, Map.of("group", groupName(box, group))).color(pending ? AMBER : MINT),
                c("requests-short-help"), ignored -> {
                    if (!service.call(id, group) && !service.isPendingCall(id, group)) {
                        throw new IllegalArgumentException(label("request-unavailable"));
                    }
                    calls(player, id, current);
                }));
        }
        pages(player, buttons, groups.size(), current, target -> calls(player, id, target));
        show(player, Icon.ADD, label("requests"), List.of(info("requests-help")), List.of(), buttons,
            back(player, ignored -> controller(player, id)), null);
    }

    private List<String> requestGroups(Box box) {
        return service.activePlan(box).stages().stream().map(Stage::demand)
            .filter(value -> value != null && !value.isEmpty()).distinct().sorted().toList();
    }

    private void catalog(Player player, Draft draft) {
        checkDraft(player, draft);
        var choices = List.of(
            preset("preset-street", "street", Support.POST, Kind.VEHICLE),
            new PlacementChoice("preset-corner", "preset-corner-help", "corner", Layout.corner(), false),
            preset("preset-pedestrian", "crosswalk", Support.POST, Kind.COUNTDOWN),
            preset("preset-arm", "mast", Support.MAST, Kind.VEHICLE),
            preset("preset-gantry", "gantry", Support.PORTAL, Kind.VEHICLE),
            preset("preset-wall", "wall", Support.WALL, Kind.VEHICLE),
            new PlacementChoice("controller", "preset-cabinet-help", "cabinet", draft.layout, true));
        PlacementChoice choice = choices.get(draft.catalogIndex);
        var body = List.of(c(choice.title()).color(INK).decorate(TextDecoration.BOLD), info(choice.help()), info("design-palette-help"),
            c("catalog-position", Map.of("index", Integer.toString(draft.catalogIndex + 1), "total", Integer.toString(choices.size()))).color(MINT));
        var actions = new ArrayList<Button>();
        actions.add(button(player, "catalog-previous", Icon.BACK, ignored -> changeDesign(player, draft, -1, choices.size())));
        actions.add(button(player, "catalog-next", Icon.NEXT, ignored -> changeDesign(player, draft, 1, choices.size())));
        if (pack.hasPack(player)) {
            actions.add(button(player, "preview-rotate", Icon.PREVIEW, ignored -> {
                draft.catalogAngle = (draft.catalogAngle + 1) % 4;
                catalog(player, draft);
            }));
        }
        actions.add(button(player, "design-take", Icon.PLACE, ignored -> equipDesign(player, choice, null)));
        if (!choice.cabinet()) actions.add(button(player, "design-take-support", Icon.MOUNT, ignored -> {
            Layout layout = choice.layout();
            var bare = new Layout(layout.support(), layout.height(), layout.span(), layout.yaw(), List.of());
            equipDesign(player, new PlacementChoice(choice.title(), choice.help(), choice.model(), bare, false), null);
        }));
        actions.add(button(player, "design-take-head", Icon.SIGNAL, ignored -> designHeads(player, draft, 0)));
        actions.add(button(player, "design-take-remover", Icon.STOP, ignored -> equipHeadRemover(player)));
        present(player, new Screen(screenTitle(player, label("catalog")), body, List.of(), actions,
            button(player, "cancel", Icon.BACK, ignored -> cancelPlacement(player)),
            new ModelPreview("preview/" + choice.model() + "_" + draft.catalogAngle, GALLERY_PREVIEW_SIZE, 162), 2), null);
    }

    private void changeDesign(Player player, Draft draft, int direction, int count) {
        draft.catalogIndex = Math.floorMod(draft.catalogIndex + direction, count);
        draft.catalogAngle = 0;
        catalog(player, draft);
    }

    private static PlacementChoice preset(String key, String model, Support support, Kind kind) {
        return new PlacementChoice(key, key + "-help", model, Layout.preset(support, kind), false);
    }

    private void cancelPlacement(Player player) {
        resetEditor(player);
        closeEditor(player);
    }

    private void designHeads(Player player, Draft draft, int page) {
        checkDraft(player, draft);
        int start = page * HEAD_GRID_PAGE_SIZE;
        var buttons = new ArrayList<Button>();
        for (Kind kind : HEAD_TYPES.subList(start, Math.min(start + HEAD_GRID_PAGE_SIZE, HEAD_TYPES.size()))) {
            Component name = c("design-head-short." + kind.name()).color(INK);
            Component caption = pack.hasPack(player)
                ? Component.text(Character.toString(0xe120 + kind.ordinal()), TextColor.color(0xffffff))
                    .font(HEAD_PICKER_FONT).shadowColor(ShadowColor.none()).append(Component.space()).append(name)
                : name;
            Component tooltip = c(kind.name()).color(INK).append(Component.newline()).append(info("head-type-help." + kind.name()));
            buttons.add(new Button(caption, tooltip, ignored -> {
                checkDraft(player, draft);
                equipDesign(player, null, kind);
            }));
        }
        if (page > 0) buttons.add(button(player, "catalog-previous", Icon.BACK, ignored -> designHeads(player, draft, page - 1)));
        if (start + HEAD_GRID_PAGE_SIZE < HEAD_TYPES.size()) {
            buttons.add(button(player, "catalog-next", Icon.NEXT, ignored -> designHeads(player, draft, page + 1)));
        }
        var details = List.of(info("design-head-help"), c("page-status", Map.of("page", Integer.toString(page + 1),
            "total", Integer.toString(Math.ceilDiv(HEAD_TYPES.size(), HEAD_GRID_PAGE_SIZE)))).color(MUTED));
        present(player, new Screen(heading(player, Icon.SIGNAL, label("design-take-head")), details, List.of(), buttons,
            back(player, ignored -> catalog(player, draft)), null, 3), null);
    }

    private void equipDesign(Player player, PlacementChoice support, Kind head) {
        String model = head == null ? supportItem(support)
            : "palette/head/" + head.name().toLowerCase(Locale.ROOT);
        String name = head == null ? support.title() : head.name();
        // Vehicle and pedestrian presets can share the same bare support item.
        String key = head != null || !model.startsWith("palette/support/") ? model : model + "/" + support.title();
        equipTool(player, key, model, name, new DesignTool(support, head));
    }

    void equipHeadRemover(Player player) {
        equipTool(player, "tool/remove-head", "ui_mount", "design-take-remover", new DesignTool(null, null));
        if (!pack.hasPack(player)) player.sendMessage(c("design-remove-help").color(MUTED));
    }

    private void equipTool(Player player, String key, String model, String name, DesignTool tool) {
        if (!designHand.equip(player, key, model, c(name))) throw new IllegalArgumentException(label("design-hotbar-full"));
        resetEditor(player);
        DesignPalette palette = designPalettes.computeIfAbsent(player.getUniqueId(), ignored -> new DesignPalette());
        palette.tools.putIfAbsent(key, tool);
        closeEditor(player);
        updateDesign(player, palette);
    }

    private static String supportItem(PlacementChoice choice) {
        return choice.cabinet() || !choice.layout().heads().isEmpty() ? "palette/" + choice.model()
            : "palette/support/" + choice.layout().support().name().toLowerCase(Locale.ROOT);
    }

    boolean isDesigning(Player player) {
        return selectedTool(player, designPalettes.get(player.getUniqueId())) != null;
    }

    private DesignTool selectedTool(Player player, DesignPalette palette) {
        if (palette == null || isHoldingHead(player) || displays.isPreviewing(player)
            || !canEdit(player) || player.isDead()) return null;
        return palette.tools.get(designHand.selected(player));
    }

    private void stopDesign(Player player) {
        DesignPalette palette = designPalettes.remove(player.getUniqueId());
        if (palette != null) clearDesignOverlay(player, palette);
        designHand.clear(player);
    }

    void clearDesign(Player player) {
        stopDesign(player);
        player.sendMessage(c("design-palette-cleared").color(MUTED));
    }

    void designLeftClick(Player player, boolean remove) {
        if (!isDesigning(player)) return;
        if (!remove) {
            design(player, false);
            return;
        }
        String key = designHand.selected(player);
        DesignPalette palette = designPalettes.get(player.getUniqueId());
        if (key != null && designHand.remove(player, key)) {
            palette.tools.remove(key);
            clearDesignOverlay(player, palette);
            if (palette.tools.isEmpty()) stopDesign(player);
            player.sendMessage(c("design-tool-removed").color(MUTED));
        }
    }

    void adjustDesign(Player player) {
        DesignPalette palette = designPalettes.get(player.getUniqueId());
        DesignTool tool = selectedTool(player, palette);
        if (tool == null || tool.removesHead()) return;
        if (player.isSneaking() && tool.overhead()) tool.mirror = !tool.mirror;
        else tool.rotation = Math.IEEEremainder(tool.rotation + (player.isSneaking() ? 5 : 15), 360);
        updateDesign(player, palette);
    }

    private void updateDesign(Player player, DesignPalette palette) {
        if (!canEdit(player) || player.isDead() || !designHand.hasTools(player)) {
            stopDesign(player);
            return;
        }
        DesignTool tool = selectedTool(player, palette);
        if (tool == null) {
            clearDesignOverlay(player, palette);
            return;
        }
        palette.removalTarget = null;
        if (tool.removesHead()) {
            DesignAim.ExistingHead target = DesignAim.existingHead(player, service.poles(), collision);
            if (target != null) {
                Pole pole = target.pole();
                displays.designPreview(player, pole.anchor(), withoutHead(pole.layout(), target.index()), pole.id());
                palette.removalTarget = target;
                showDesignHint(player, palette, tool);
                return;
            }
        } else if (tool.head != null) {
            DesignAim.HeadTarget target = DesignAim.head(player, service.poles(), tool.head, tool.rotation, collision);
            if (target != null) {
                Pole pole = target.pole();
                displays.designPreview(player, pole.anchor(), layoutWithHead(pole.layout(), pole.layout().heads().size(), target.head()), pole.id());
                showDesignHint(player, palette, tool);
                return;
            }
        } else {
            Anchor anchor = designAnchor(player, tool);
            if (anchor != null && !service.occupied(anchor)) {
                displays.designPreview(player, anchor, tool.support.cabinet() ? null : tool.layout(), null);
                showDesignHint(player, palette, tool);
                return;
            }
        }
        displays.clearDesignPreview(player);
        showDesignHint(player, palette, tool);
    }

    private void showDesignHint(Player player, DesignPalette palette, DesignTool tool) {
        int tick = Bukkit.getCurrentTick();
        boolean styled = pack.hasPack(player);
        if (palette.displayed == tool && palette.styled == styled && tick - palette.hintTick < 20) return;
        palette.displayed = tool;
        boolean wasStyled = palette.styled;
        palette.styled = styled;
        palette.hintTick = tick;
        if (styled) player.sendActionBar(tool.removesHead() ? DesignHint.removeHead(messages.isSpanish())
            : DesignHint.controls(messages.isSpanish(), tool.overhead()));
        else if (wasStyled) player.sendActionBar(Component.empty());
    }

    private void clearDesignOverlay(Player player, DesignPalette palette) {
        if (palette.displayed == null) return;
        palette.displayed = null;
        palette.removalTarget = null;
        displays.clearDesignPreview(player);
        if (palette.styled && !displays.isPreviewing(player)) player.sendActionBar(Component.empty());
        palette.styled = false;
    }

    void commitDesign(Player player) {
        DesignPalette palette = designPalettes.get(player.getUniqueId());
        DesignTool tool = selectedTool(player, palette);
        if (tool == null) return;
        try {
            UUID id;
            if (tool.removesHead()) {
                DesignAim.ExistingHead target = DesignAim.existingHead(player, service.poles(), collision);
                if (target == null || !target.equals(palette.removalTarget)) {
                    updateDesign(player, palette);
                    return;
                }
                Pole pole = target.pole();
                saveMountedLayout(pole, withoutHead(pole.layout(), target.index()));
                palette.removalTarget = null;
                id = pole.id();
            } else if (tool.head != null) {
                DesignAim.HeadTarget target = DesignAim.head(player, service.poles(), tool.head, tool.rotation, collision);
                if (target == null) return;
                Pole pole = target.pole();
                saveMountedLayout(pole, layoutWithHead(pole.layout(), pole.layout().heads().size(), target.head()));
                id = pole.id();
            } else {
                Anchor anchor = designAnchor(player, tool);
                if (anchor == null || service.occupied(anchor)) return;
                String name = label(tool.support.title());
                id = tool.support.cabinet() ? service.placeBox(anchor, name).id()
                    : service.placePole(anchor, name, tool.layout(), null).id();
            }
            displays.clearDesignPreview(player);
            displays.refresh(id);
        } catch (IllegalArgumentException error) {
            player.sendMessage(Component.text(error.getMessage(), RED));
        } catch (UncheckedIOException error) {
            player.sendMessage(c("save-error").color(RED));
        }
    }

    private static Layout withoutHead(Layout layout, int index) {
        var heads = new ArrayList<>(layout.heads());
        heads.remove(index);
        return new Layout(layout.support(), layout.height(), layout.span(), layout.yaw(), heads);
    }

    private void saveMountedLayout(Pole pole, Layout layout) {
        if (pole.box() == null) service.editUnlinkedPole(pole, layout);
        else service.updatePole(pole.box(), pole.id(), pole.box(), pole.layout(), layout, true);
    }

    private Anchor designAnchor(Player player, DesignTool tool) {
        var hit = TrafficRay.blocks(player, 12, collision);
        if (hit == null || hit.getHitBlock() == null || hit.getHitBlockFace() == null) return null;
        var face = hit.getHitBlockFace();
        boolean wall = !tool.support.cabinet() && tool.support.layout().support() == Support.WALL;
        if (wall) {
            if (face.getModY() != 0) return null;
            var point = hit.getHitPosition();
            double x = face.getModX() == 0 ? Math.round(point.getX() * 8) / 8.0 : point.getX() + face.getModX() * .43;
            double z = face.getModZ() == 0 ? Math.round(point.getZ() * 8) / 8.0 : point.getZ() + face.getModZ() * .43;
            double y = Math.round(point.getY() * 8) / 8.0;
            double yaw = Math.toDegrees(Math.atan2(face.getModX(), face.getModZ()));
            return new Anchor(player.getWorld().getUID(), x, y - tool.support.layout().height(), z, yaw);
        }
        if (face.getModY() != 1) return null;
        var block = hit.getHitBlock();
        double yaw = Math.round((180 - player.getYaw()) / 90.0) * 90 + tool.rotation;
        return new Anchor(player.getWorld().getUID(), block.getX() + .5, hit.getHitPosition().getY(), block.getZ() + .5,
            Math.IEEEremainder(yaw, 360));
    }

    private void signals(Player player, UUID boxId, boolean linked, int page) {
        Box box = requireBox(boxId);
        var location = player.getLocation();
        List<Pole> candidates = service.signalsFor(boxId);
        List<Pole> entries = candidates.stream().filter(pole -> linked == boxId.equals(pole.box()))
            .sorted(Comparator.comparingDouble((Pole pole) -> distance(pole.anchor(), location))
                .thenComparing(Pole::name, String.CASE_INSENSITIVE_ORDER)).toList();
        int current = page(entries.size(), page);
        var buttons = new ArrayList<Button>();
        for (Pole pole : pageOf(entries, current)) {
            String position = blockPosition(pole.anchor());
            List<String> directions = pole.layout().heads().stream()
                .map(head -> facing(head.worldYaw(pole.anchor(), pole.layout()))).distinct().toList();
            String identity = directions.size() == 1 ? directions.getFirst() + " · " + position : position;
            Component title = Component.text(shorten(signalName(pole), Math.min(20, 36 - identity.length())), INK)
                .append(Component.text(" · " + identity, MUTED));
            Component tooltip = Component.join(JoinConfiguration.newlines(), List.of(Component.text(pole.name(), INK),
                signalPosition(pole.anchor()), summary(pole.layout()).color(MUTED), signalDirections(box, pole, linked)));
            buttons.add(new Button(title, tooltip, ignored -> {
                if (!linked) {
                    connect(player, box, pole, current);
                    return;
                }
                resetEditor(player);
                Draft draft = new Draft(pole.anchor(), pole, boxId, current, pole.layout(), pole.name());
                drafts.put(player.getUniqueId(), draft);
                review(player, draft);
            }));
        }
        if (linked || candidates.size() > entries.size()) {
            buttons.add(button(player, linked ? "available-signals" : "linked-signals", Icon.LINK,
                ignored -> signals(player, boxId, !linked, 0)));
        }
        pages(player, buttons, entries.size(), current, target -> signals(player, boxId, linked, target));
        showList(player, Icon.LINK, label(linked ? "linked-signals" : "available-signals"),
            List.of(Component.text(box.name(), INK).decorate(TextDecoration.BOLD),
                info(linked ? "linked-signals-help" : "available-signals-help"),
                entries.isEmpty() ? info(linked ? "no-linked" : "no-available") : pageLabel(entries.size(), current)),
            List.of(), buttons, back(player, ignored -> controller(player, boxId)));
    }

    private void connect(Player player, Box box, Pole pole, int page) {
        var details = new ArrayList<>(List.of(Component.text(signalName(pole), INK).decorate(TextDecoration.BOLD),
            signalPosition(pole.anchor()), summary(pole.layout()).color(MUTED),
            signalDirections(box, pole, false),
            c("connect-summary", Map.of("name", box.name())).color(MUTED)));
        if (box.automaticRouting()) details.add(info("connect-auto-help"));
        show(player, Icon.LINK, label("connect-to-controller"), details, List.of(),
            List.of(button(player, "connect-to-controller", Icon.SAVE, ignored -> linkSignal(player, box, pole))),
            back(player, ignored -> signals(player, box.id(), false, page)), null);
    }

    private static String blockPosition(Anchor anchor) {
        return (int) Math.floor(anchor.x()) + ", " + (int) Math.floor(anchor.y()) + ", " + (int) Math.floor(anchor.z());
    }

    private String signalName(Pole pole) {
        if (!"Traffic signal".equals(pole.name()) && !"Semáforo".equals(pole.name())) return pole.name();
        List<Kind> types = pole.layout().heads().stream().map(Head::kind).distinct().toList();
        List<HeadFamily> families = types.stream().map(HeadFamily::of).distinct().toList();
        if (families.size() != 1) return label(families.isEmpty() ? "signal" : "signal-mixed");
        HeadFamily family = families.getFirst();
        return switch (family) {
            case ROAD -> label("routing-road");
            case CROSSINGS -> label("routing-crossing");
            default -> label(types.size() == 1 ? types.getFirst().name() : family.key);
        };
    }

    private Component signalPosition(Anchor anchor) {
        String position = String.join(", ", decimal(Math.round(anchor.x() * 100) / 100.0),
            decimal(Math.round(anchor.y() * 100) / 100.0), decimal(Math.round(anchor.z() * 100) / 100.0));
        return c("signal-position", Map.of("position", position)).color(MUTED);
    }

    private void linkSignal(Player player, Box box, Pole pole) {
        checkDistance(player, pole.anchor());
        service.updatePole(box.id(), pole.id(), pole.box(), pole.layout(), pole.layout(), true);
        displays.refresh(pole.id());
        player.sendMessage(c("link-saved").color(MINT));
        signals(player, box.id(), true, 0);
    }

    private Component signalDirections(Box box, Pole pole, boolean linked) {
        List<String> directions = pole.layout().heads().stream().map(head -> {
            String direction = facing(head.worldYaw(pole.anchor(), pole.layout()));
            if (!linked) return direction;
            String group = service.effectiveGroup(pole, head);
            return direction + " · " + groupName(box, group);
        }).distinct().toList();
        if (directions.isEmpty()) return Component.empty();
        return c("signal-directions", Map.of("directions", String.join(" / ", directions))).color(MUTED);
    }

    private void routing(Player player, UUID id) {
        Box box = requireBox(id);
        boolean automatic = box.automaticRouting();
        var details = new ArrayList<>(List.of(routingMode(box), info(automatic ? "routing-auto-help" : "routing-manual-help")));
        var actions = new ArrayList<Button>();
        if (automatic) {
            boolean onDemand = box.crossingOnDemand();
            details.add(info(onDemand ? "crossing-demand-help" : "crossing-auto-help"));
            actions.add(button(player, onDemand ? "crossing-use-auto" : "crossing-use-demand", Icon.SAVE, ignored -> {
                service.setCrossingOnDemand(box, !onDemand);
                routing(player, id);
            }));
            var counts = new LinkedHashMap<String, Integer>();
            for (Pole pole : service.signalsFor(id)) {
                if (!id.equals(pole.box())) continue;
                for (Head head : pole.layout().heads()) counts.merge(service.effectiveGroup(pole, head), 1, Integer::sum);
            }
            for (String group : List.of("A", "B", "PA", "PB", "P")) {
                int count = counts.getOrDefault(group, 0);
                if (count > 0) {
                    details.add(c("routing-count", Map.of("route", groupName(box, group), "count", Integer.toString(count))).color(INK));
                }
            }
            if (counts.containsKey(null)) {
                details.add(c("routing-unassigned", Map.of("count", counts.get(null).toString())).color(AMBER));
            }
            if (counts.isEmpty()) details.add(info("no-linked"));
        }
        actions.add(button(player, automatic ? "routing-use-manual" : "routing-use-auto", Icon.SAVE, ignored -> {
            service.setAutomaticRouting(box, !automatic);
            routing(player, id);
        }));
        actions.add(button(player, "cycle", Icon.PROGRAM, ignored -> program(player, id, 0)));
        showList(player, Icon.MOUNT, label("signal-routing"), details, List.of(), actions, back(player, ignored -> controller(player, id)));
    }

    private Component routingMode(Box box) {
        return c(box.automaticRouting() ? "routing-auto" : "routing-manual").color(box.automaticRouting() ? MINT : MUTED);
    }

    private String groupName(Box box, String group) {
        if (group == null) return label("routing-no-route");
        if (!box.automaticRouting()) return group;
        return switch (group) {
            case "P" -> label("routing-crossing");
            case "PA", "PB" -> messages.text("editor.routing-crossing-axis", Map.of("axis", axisName(box, group.substring(1))));
            default -> axisName(box, group);
        };
    }

    private String axisName(Box box, String road) {
        double yaw = service.roadAxis(box, road);
        if (!Double.isFinite(yaw)) return label("routing-road");
        String axis = switch (Math.floorMod(Math.round(yaw / 45), 4)) {
            case 0 -> "NS";
            case 1 -> "NW-SE";
            case 2 -> "EW";
            default -> "NE-SW";
        };
        return label("axis-" + axis);
    }

    private String facing(double yaw) {
        String direction = switch (Math.floorMod(Math.round(yaw / 45), 8)) {
            case 0 -> "S";
            case 1 -> "SE";
            case 2 -> "E";
            case 3 -> "NE";
            case 4 -> "N";
            case 5 -> "NW";
            case 6 -> "W";
            default -> "SW";
        };
        return label("facing-" + direction);
    }
    private void review(Player player, Draft draft) {
        checkDraft(player, draft);
        boolean existing = draft.original != null;
        boolean linked = existing && draft.original.box() != null;
        var details = new ArrayList<Component>();
        if (existing) {
            details.add(Component.text(draft.name, INK).decorate(TextDecoration.BOLD));
            details.add(signalPosition(draft.anchor));
        }
        if (!draft.cabinet) {
            details.add(summary(draft.layout).color(INK));
            details.add(dimensions(draft.layout));
        }
        if (existing && draft.box != null) {
            details.add(c(linked ? "wired-to" : "ready-to-link", Map.of("name", requireBox(draft.box).name()))
                .color(linked ? MINT : AMBER));
        } else if (existing) details.add(info("signal-unlinked"));
        else details.add(info(draft.cabinet ? "cabinet-review-help" : "review-help"));

        var buttons = new ArrayList<Button>();
        String commit = existing ? linked || draft.box == null ? "save-signal" : "link-save" : "place";
        buttons.add(button(player, "preview-world", Icon.PREVIEW, response -> {
            readDraftName(player, draft, response);
            preview(player, draft);
        }));
        buttons.add(button(player, commit, Icon.SAVE, response -> {
            readDraftName(player, draft, response);
            save(player, draft);
        }));
        if (!draft.cabinet) {
            buttons.add(button(player, "mount-adjust", Icon.MOUNT, response -> {
                readDraftName(player, draft, response);
                mount(player, draft);
            }));
            buttons.add(button(player, "heads", Icon.SIGNAL, response -> {
                readDraftName(player, draft, response);
                heads(player, draft, 0);
            }));
        }
        if (linked) buttons.add(button(player, "disconnect", Icon.STOP, ignored -> disconnect(player, draft)));
        show(player, draft.cabinet ? Icon.CABINET : Icon.SIGNAL, label(existing ? "signal-setup" : "review-placement"),
            details, existing ? List.of() : List.of(input("name", "name", draft.name, 64)), buttons, back(player, ignored -> {
                if (existing) {
                    resetEditor(player);
                    if (draft.box == null) closeEditor(player);
                    else signals(player, draft.box, linked, draft.returnPage);
                } else catalog(player, draft);
            }), installationModel(draft));
    }

    private Component summary(Layout layout) {
        return c("signal-summary", Map.of("support", label(layout.support().name()),
            "count", String.valueOf(layout.heads().size())));
    }

    private Component dimensions(Layout layout) {
        String key = layout.support().overhead() ? "placement-size-arm" : "placement-size";
        return c(key, Map.of("height", decimal(layout.height()), "span", decimal(layout.span()),
            "rotation", decimal(layout.yaw()))).color(MUTED);
    }

    private static String installationModel(Draft draft) {
        if (draft.cabinet) return "cabinet";
        return switch (draft.layout.support()) {
            case POST -> {
                long pedestrian = draft.layout.heads().stream().filter(head -> head.kind().pedestrian()).count();
                if (pedestrian == 0) yield "ui_roadside";
                yield pedestrian == draft.layout.heads().size() ? "ui_crossing" : "ui_corner";
            }
            case MAST, MAST_LEFT -> "ui_arm";
            case PORTAL, PORTAL_LEFT -> "ui_gantry";
            case WALL -> "ui_wall";
        };
    }

    private void readDraftName(Player player, Draft draft, DialogResponseView response) {
        checkDraft(player, draft);
        if (draft.original != null) return;
        String name = text(response, "name");
        if (name.isBlank() || name.length() > 64 || name.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(label("required-name"));
        }
        draft.name = name;
    }

    private void mount(Player player, Draft draft) {
        Layout current = draft.layout;
        var fields = new ArrayList<DialogInput>();
        fields.add(options("support", "support", current.support().name(), names(Support.values())));
        fields.add(numberInput("height", "height-blocks", current.height()));
        fields.add(numberInput("span", "span-blocks", current.span()));
        fields.add(numberInput("rotation", "rotation-deg", current.yaw()));
        show(player, Icon.MOUNT, label("mount-adjust"), List.of(info("mount-help"), info("mount-span-help")), fields,
            List.of(button(player, "apply", Icon.SAVE, response -> {
                checkDraft(player, draft);
                Support support = Support.valueOf(text(response, "support"));
                double yaw = number(response, "rotation", "rotation-deg");
                double height = number(response, "height", "height-blocks");
                double span = support.overhead() ? number(response, "span", "span-blocks") : current.span();
                draft.layout = current.remount(support, height, span, yaw);
                if (displays.isPreviewing(player)) renderPreview(player, draft);
                review(player, draft);
            })), back(player, ignored -> review(player, draft)), null);
    }

    private void heads(Player player, Draft draft, int page) {
        List<Head> all = draft.layout.heads();
        boolean showGroup = draft.box != null && !requireBox(draft.box).automaticRouting();
        int current = page(all.size(), page);
        var buttons = new ArrayList<Button>();
        int index = current * PAGE_SIZE;
        for (Head head : pageOf(all, current)) {
            int selected = index++;
            String direction = facing(head.worldYaw(draft.anchor, draft.layout));
            Component title = Component.text((selected + 1) + "  ", MUTED)
                .append(Component.text(label(head.kind().name()), INK))
                .append(Component.text(" · " + direction, MUTED));
            if (showGroup) title = title.append(Component.text(" · " + shorten(head.group(), 16), MINT));
            buttons.add(new Button(title, headLocation(head), ignored -> head(player, draft, selected, head, false)));
        }
        if (all.size() < 16) buttons.add(button(player, "add-head", Icon.ADD,
            ignored -> headType(player, draft, all.size(), newHead(draft), false)));
        pages(player, buttons, all.size(), current, target -> heads(player, draft, target));
        showList(player, Icon.SIGNAL, label("heads"), List.of(summary(draft.layout).color(MUTED), pageLabel(all.size(), current)),
            List.of(), buttons, back(player, ignored -> review(player, draft)));
    }

    private void head(Player player, Draft draft, int index, Head initial, boolean inPreview) {
        checkDraft(player, draft);
        boolean adding = index == draft.layout.heads().size();
        boolean automatic = draft.box != null && requireBox(draft.box).automaticRouting();
        List<DialogInput> fields = automatic ? List.of() : List.of(input("group", "manual-group", initial.group(), 20));
        var buttons = new ArrayList<Button>();
        buttons.add(button(player, adding ? "add-head" : "apply", Icon.SAVE, values ->
            saveHead(player, draft, index, readHead(values, initial), inPreview)));
        buttons.add(button(player, "change-head-type", Icon.SIGNAL, values ->
            headType(player, draft, index, readHead(values, initial), inPreview)));
        buttons.add(button(player, "head-move-world", Icon.PREVIEW, values ->
            grabHead(player, draft, index, readHead(values, initial), false)));
        buttons.add(button(player, "position-orientation", Icon.MOUNT, values ->
            headPosition(player, draft, index, readHead(values, initial), inPreview)));
        if (!adding) buttons.add(button(player, "remove-head", Icon.STOP, ignored ->
            confirm(player, "remove-head", "remove-head-confirm", () -> {
                checkDraft(player, draft);
                var changed = new ArrayList<>(draft.layout.heads());
                changed.remove(index);
                replaceHeads(draft, changed);
                finishHeadEdit(player, draft, index, inPreview);
            }, () -> head(player, draft, index, initial, inPreview))));
        Button cancel = inPreview ? button(player, "back-to-preview", Icon.BACK, ignored -> returnToPreview(player, draft, false))
            : back(player, ignored -> heads(player, draft, index / PAGE_SIZE));
        String direction = facing(initial.worldYaw(draft.anchor, draft.layout));
        String help = automatic ? (HeadFamily.of(initial.kind()) == HeadFamily.ARROWS ? "arrow-routing-help" : "head-routing-help")
            : "head-group-help";
        show(player, Icon.SIGNAL, adding ? label("add-head") : label("head") + " " + (index + 1),
            List.of(c(initial.kind().name()).color(INK).decorate(TextDecoration.BOLD), headLocation(initial),
                c("signal-directions", Map.of("directions", direction)).color(MUTED), info(help)),
            fields, buttons, cancel, "world/head/" + initial.kind().name().toLowerCase(java.util.Locale.ROOT));
    }

    private Component headLocation(Head head) {
        return c("head-location", Map.of("x", decimal(head.x()), "y", decimal(head.y()), "z", decimal(head.z()))).color(MUTED);
    }

    private void headType(Player player, Draft draft, int index, Head initial, boolean inPreview) {
        headGallery(player, new HeadGallery(draft, index, initial, inPreview), initial.kind(), 0);
    }

    private void headGallery(Player player, HeadGallery gallery, Kind kind, int angle) {
        checkDraft(player, gallery.draft());
        int index = HEAD_TYPES.indexOf(kind);
        Kind current = gallery.initial().kind();
        List<Component> details = List.of(
            c(kind.name()).color(INK).decorate(TextDecoration.BOLD),
            info("head-type-help." + kind.name()),
            c("head-gallery-position", Map.of("category", label(HeadFamily.of(kind).key),
                "index", Integer.toString(index + 1), "total", Integer.toString(HEAD_TYPES.size()))).color(MINT),
            (kind == current ? c("head-gallery-selected")
                : c("head-gallery-current", Map.of("type", label(current.name())))).color(MUTED));

        var actions = new ArrayList<Button>();
        actions.add(button(player, "catalog-previous", Icon.BACK, ignored ->
            headGallery(player, gallery, HEAD_TYPES.get(Math.floorMod(index - 1, HEAD_TYPES.size())), 0)));
        actions.add(button(player, "catalog-next", Icon.NEXT, ignored ->
            headGallery(player, gallery, HEAD_TYPES.get((index + 1) % HEAD_TYPES.size()), 0)));
        boolean withModel = pack.hasPack(player);
        Button browse = button(player, "head-gallery-browse", Icon.SIGNAL, ignored -> browseHeadTypes(player, gallery, kind, angle));
        actions.add(withModel ? button(player, "preview-rotate", Icon.PREVIEW, ignored -> headGallery(player, gallery, kind, (angle + 1) % 4))
            : browse);
        actions.add(button(player, "head-gallery-use", Icon.SAVE, ignored -> {
            Draft draft = gallery.draft();
            boolean adding = gallery.index() == draft.layout.heads().size();
            Head choice = changedHeadType(draft.layout, gallery.initial(), kind, adding);
            if (adding) grabHead(player, draft, gallery.index(), choice, false);
            else head(player, draft, gallery.index(), choice, gallery.inPreview());
        }));
        if (withModel) actions.add(browse);

        String model = "preview/head/" + kind.name().toLowerCase(java.util.Locale.ROOT) + "_" + angle;
        present(player, new Screen(screenTitle(player, label("head-gallery-heading")), details, List.of(), actions,
            back(player, ignored -> head(player, gallery.draft(), gallery.index(), gallery.initial(), gallery.inPreview())),
            new ModelPreview(model, GALLERY_PREVIEW_SIZE, 208), 2), null);
    }

    private void browseHeadTypes(Player player, HeadGallery gallery, Kind selected, int angle) {
        var actions = Arrays.stream(HeadFamily.values()).map(family -> button(player, family.key, Icon.SIGNAL, ignored ->
            headGallery(player, gallery, family.types.contains(selected) ? selected : family.types.getFirst(), 0))).toList();
        show(player, Icon.SIGNAL, label("head-gallery-browse"), List.of(info("head-gallery-browse-help")), List.of(), actions,
            back(player, ignored -> headGallery(player, gallery, selected, angle)), null);
    }

    private static Head changedHeadType(Layout layout, Head initial, Kind kind, boolean adding) {
        if (kind == initial.kind()) return initial;
        if (adding && kind.pedestrian() != initial.kind().pedestrian()) {
            boolean pedestrian = kind.pedestrian();
            String previousDefault = initial.kind().pedestrian() ? "P" : "A";
            String newDefault = pedestrian ? "P" : "A";
            String group = initial.group().equals(previousDefault) ? newDefault : initial.group();
            double x = pedestrian || !layout.support().overhead() ? 0 : layout.support().direction() * layout.span() * .63;
            return new Head(initial.id(), kind, group, x, pedestrian ? 2.57 : layout.height() - .64,
                initial.z(), initial.yaw(), initial.pitch(), initial.roll());
        }
        return new Head(initial.id(), kind, initial.group(), initial.x(), initial.y(), initial.z(),
            initial.yaw(), initial.pitch(), initial.roll());
    }

    private void headPosition(Player player, Draft draft, int index, Head initial, boolean inPreview) {
        show(player, Icon.MOUNT, label("head-position"), List.of(c(initial.kind().name()).color(INK), info("head-help")),
            List.of(numberInput("x", "offset-x", initial.x()), numberInput("y", "offset-y", initial.y()),
                numberInput("z", "offset-z", initial.z())),
            List.of(button(player, "apply", Icon.SAVE, values ->
                    saveHead(player, draft, index, readPosition(values, initial), inPreview)),
                button(player, "head-orientation", Icon.MOUNT, values ->
                    headOrientation(player, draft, index, readPosition(values, initial), inPreview))),
            back(player, ignored -> head(player, draft, index, initial, inPreview)), null);
    }

    private void headOrientation(Player player, Draft draft, int index, Head initial, boolean inPreview) {
        show(player, Icon.MOUNT, label("head-orientation"), List.of(c(initial.kind().name()).color(INK), info("head-orientation-help")),
            List.of(numberInput("yaw", "yaw", initial.yaw()), numberInput("pitch", "pitch", initial.pitch()),
                numberInput("roll", "roll", initial.roll())),
            List.of(button(player, "apply", Icon.SAVE, values ->
                    saveHead(player, draft, index, readOrientation(values, initial), inPreview)),
                button(player, "head-position", Icon.MOUNT, values ->
                    headPosition(player, draft, index, readOrientation(values, initial), inPreview))),
            back(player, ignored -> head(player, draft, index, initial, inPreview)), null);
    }

    private Head readPosition(DialogResponseView values, Head initial) {
        return new Head(initial.id(), initial.kind(), initial.group(),
            number(values, "x", "offset-x"), number(values, "y", "offset-y"), number(values, "z", "offset-z"),
            initial.yaw(), initial.pitch(), initial.roll());
    }

    private Head readOrientation(DialogResponseView values, Head initial) {
        return new Head(initial.id(), initial.kind(), initial.group(), initial.x(), initial.y(), initial.z(),
            number(values, "yaw", "yaw"), number(values, "pitch", "pitch"), number(values, "roll", "roll"));
    }

    private static Head newHead(Draft draft) {
        int serial = 1;
        List<String> ids = draft.layout.heads().stream().map(Head::id).toList();
        while (ids.contains("head" + serial)) serial++;
        Support support = draft.layout.support();
        double x = support.overhead() ? support.direction() * draft.layout.span() * .63 : 0;
        return new Head("head" + serial, Kind.VEHICLE, "A", x, draft.layout.height() - .64, .30, 0, 0, 0);
    }

    private static Head readHead(DialogResponseView values, Head initial) {
        String group = values.getText("group");
        return new Head(initial.id(), initial.kind(), group == null ? initial.group() : group.strip(),
            initial.x(), initial.y(), initial.z(), initial.yaw(), initial.pitch(), initial.roll());
    }

    private void saveHead(Player player, Draft draft, int index, Head head, boolean inPreview) {
        checkDraft(player, draft);
        draft.layout = layoutWithHead(draft.layout, index, head);
        finishHeadEdit(player, draft, index, inPreview);
    }

    private void finishHeadEdit(Player player, Draft draft, int index, boolean inPreview) {
        if (inPreview) returnToPreview(player, draft, true);
        else {
            if (displays.isPreviewing(player)) renderPreview(player, draft);
            heads(player, draft, index / PAGE_SIZE);
        }
    }

    private static void replaceHeads(Draft draft, List<Head> heads) {
        Layout source = draft.layout;
        draft.layout = new Layout(source.support(), source.height(), source.span(), source.yaw(), heads);
    }

    private static Layout layoutWithHead(Layout layout, int index, Head head) {
        var heads = new ArrayList<>(layout.heads());
        if (index == heads.size()) heads.add(head);
        else heads.set(index, head);
        return new Layout(layout.support(), layout.height(), layout.span(), layout.yaw(), heads);
    }

    private void grabHead(Player player, Draft draft, int index, Head initial, boolean fromTarget) {
        checkDraft(player, draft);
        checkDistance(player, draft.anchor);
        Layout staged = layoutWithHead(draft.layout, index, initial);
        if (!displays.isPreviewing(player) || !staged.equals(draft.layout)) renderPreview(player, draft, staged);

        Location eye = player.getEyeLocation();
        Vector direction = eye.getDirection();
        Vector delta = new Vector(initial.x(), initial.y(), initial.z()).rotateAroundY(mountYaw(draft, staged))
            .add(anchorPosition(draft.anchor)).subtract(eye.toVector());
        double reach = Math.clamp(fromTarget ? delta.dot(direction) : delta.length(), MIN_HEAD_REACH, MAX_HEAD_REACH);
        Vector offset = fromTarget ? delta.subtract(direction.multiply(reach)) : new Vector();
        var held = new HeldHead(draft, index, initial, offset, reach);
        heldHeads.put(player.getUniqueId(), held);
        closeEditor(player);
        showGrabHint(player, held);
        player.sendMessage(c("head-grab-help").color(INK));
        player.sendMessage(c("head-grab-controls").color(MUTED));
    }

    boolean isHoldingHead(Player player) { return heldHeads.containsKey(player.getUniqueId()); }

    void moveHeldHead(Player player) {
        HeldHead held = heldHeads.get(player.getUniqueId());
        if (held == null) return;
        if (!validHold(player, held)) {
            endUnavailableHold(player);
            return;
        }
        Location eye = player.getEyeLocation();
        Vector point = eye.getDirection().multiply(held.reach).add(eye.toVector()).add(held.pickupOffset)
            .subtract(anchorPosition(held.draft.anchor)).rotateAroundY(-mountYaw(held.draft, held.before));
        double step = player.isSneaking() ? .03125 : .125;
        Head previous = held.initial;
        Head aimed = new Head(previous.id(), previous.kind(), previous.group(),
            snapped(point.getX(), previous.x(), step, -24, 24),
            snapped(point.getY(), previous.y(), step, -4, 18),
            snapped(point.getZ(), previous.z(), step, -12, 12), held.yaw, held.pitch, held.roll);
        if (aimed.equals(held.pose)) return;
        if (displays.movePreviewHead(player, held.index, aimed)) held.pose = aimed;
        else endUnavailableHold(player);
    }

    void rotateHeldHead(Player player, int steps) {
        HeldHead held = heldHeads.get(player.getUniqueId());
        if (held == null) return;
        boolean fine = player.isSneaking();
        double turn = steps * (fine ? 5.0 : 15.0);
        switch (held.axis) {
            case YAW -> held.yaw = Math.IEEEremainder(held.yaw + turn, 360);
            case PITCH -> held.pitch = Math.IEEEremainder(held.pitch + turn, 360);
            case ROLL -> held.roll = Math.IEEEremainder(held.roll + turn, 360);
            case DISTANCE -> held.reach = Math.clamp(held.reach + steps * (fine ? .125 : .5), MIN_HEAD_REACH, MAX_HEAD_REACH);
        }
        moveHeldHead(player);
        if (isHoldingHead(player)) showGrabHint(player, held);
    }

    void cycleHeldAxis(Player player) {
        HeldHead held = heldHeads.get(player.getUniqueId());
        if (held == null) return;
        held.axis = held.axis.next();
        showGrabHint(player, held);
    }

    void releaseHeldHead(Player player, boolean apply) {
        HeldHead held = heldHeads.remove(player.getUniqueId());
        if (held == null) return;
        if (!validHold(player, held)) {
            endUnavailableHold(player);
            return;
        }
        Layout result = apply ? layoutWithHead(held.before, held.index, held.pose) : held.before;
        try {
            renderPreview(player, held.draft, result);
            if (apply) held.draft.layout = result;
            player.sendMessage(c(apply ? "head-grab-placed" : "head-grab-canceled").color(MINT).append(Component.space())
                .append(heading(player, Icon.BACK, label("resume-editor")).clickEvent(ClickEvent.runCommand("/traffic resume"))));
        } catch (IllegalArgumentException error) {
            player.sendMessage(Component.text(error.getMessage(), RED));
        }
    }

    private boolean validHold(Player player, HeldHead held) {
        Draft draft = held.draft;
        return canEdit(player) && !player.isDead() && drafts.get(player.getUniqueId()) == draft && draft.layout == held.before
            && (draft.box == null || service.box(draft.box) != null)
            && distance(draft.anchor, player.getLocation()) <= 1600 && displays.isPreviewing(player);
    }

    private void endUnavailableHold(Player player) {
        heldHeads.remove(player.getUniqueId());
        displays.clearPreview(player);
        if (canEdit(player)) player.sendMessage(c("head-grab-ended").color(AMBER));
    }

    private void showGrabHint(Player player, HeldHead held) {
        double value = switch (held.axis) {
            case YAW -> held.yaw;
            case PITCH -> held.pitch;
            case ROLL -> held.roll;
            case DISTANCE -> Math.round(held.reach * 100) / 100.0;
        };
        String unit = held.axis == AdjustAxis.DISTANCE ? " m" : "°";
        displays.setPreviewHint(player, c("head-grab-hud", Map.of("axis", label(held.axis.key),
            "value", decimal(value) + unit)).color(MINT));
    }

    private static Vector anchorPosition(Anchor anchor) { return new Vector(anchor.x(), anchor.y(), anchor.z()); }
    private static double mountYaw(Draft draft, Layout layout) { return Math.toRadians(draft.anchor.yaw() + layout.yaw()); }

    private static double snapped(double value, double origin, double step, double minimum, double maximum) {
        return Math.clamp(origin + Math.round((value - origin) / step) * step, minimum, maximum);
    }

    private void preview(Player player, Draft draft) {
        returnToPreview(player, draft, true);
        player.sendMessage(c("preview-running").color(MUTED).append(Component.space())
            .append(heading(player, Icon.BACK, label("resume-editor")).clickEvent(ClickEvent.runCommand("/traffic resume"))));
    }

    private void returnToPreview(Player player, Draft draft, boolean refresh) {
        if (refresh || !displays.isPreviewing(player)) renderPreview(player, draft);
        closeEditor(player);
    }

    private void renderPreview(Player player, Draft draft) {
        renderPreview(player, draft, draft.layout);
    }

    private void renderPreview(Player player, Draft draft, Layout layout) {
        checkDraft(player, draft);
        checkDistance(player, draft.anchor);
        String hint = draft.cabinet ? "preview-cabinet-hint"
            : layout.support() == Support.WALL ? "preview-wall-hint" : "preview-edit-hint";
        displays.preview(player, draft.anchor, draft.cabinet ? null : layout,
            draft.original == null ? null : draft.original.id(), draft.box, c(hint).color(MINT));
    }

    private void save(Player player, Draft draft) {
        checkDraft(player, draft);
        checkDistance(player, draft.anchor);
        boolean connecting = draft.original != null && draft.original.box() == null && draft.box != null;
        UUID id;
        if (draft.original != null) {
            Pole old = draft.original;
            id = draft.box == null ? service.editUnlinkedPole(old, draft.layout).id()
                : service.updatePole(draft.box, old.id(), old.box(), old.layout(), draft.layout, true).id();
        } else if (draft.cabinet) id = service.placeBox(draft.anchor, draft.name).id();
        else id = service.placePole(draft.anchor, draft.name, draft.layout, null).id();
        resetEditor(player);
        displays.refresh(id);
        String notice = draft.original == null ? "placement-saved" : connecting ? "link-saved" : "signal-saved";
        player.sendMessage(c(notice).color(MINT));
        if (draft.box != null) signals(player, draft.box, true, draft.returnPage);
        else closeEditor(player);
    }

    private void disconnect(Player player, Draft draft) {
        confirm(player, "disconnect", "disconnect-confirm", () -> {
            checkDraft(player, draft);
            checkDistance(player, draft.anchor);
            Pole old = draft.original;
            service.updatePole(draft.box, old.id(), old.box(), old.layout(), old.layout(), false);
            resetEditor(player);
            displays.refresh(old.id());
            player.sendMessage(c("signal-disconnected").color(MINT));
            signals(player, draft.box, true, draft.returnPage);
        }, () -> review(player, draft));
    }

    private void operation(Player player, UUID id) {
        Box box = requireBox(id);
        Mode effective = service.mode(id);
        var summary = dashboardStatus(box, effective, service.currentStage(id));
        if (box.mode() != effective) summary.add(c("redstone-active").color(AMBER));
        var modes = new ArrayList<Button>();
        for (Mode mode : Mode.values()) {
            Component caption = mode == box.mode() ? c("configured-mode", Map.of("mode", label(mode.name()))) : c(mode.name());
            modes.add(new Button(caption.color(modeColor(mode)), c("mode-help-" + mode.name()), ignored -> {
                if (mode != box.mode()) service.updateBox(id, box.revision(), mode, box.plan());
                controller(player, id);
            }));
        }
        modes.add(button(player, "fail-safe", Icon.MOUNT, ignored -> failSafe(player, id)));
        show(player, Icon.MODE, label("operating-mode"), summary, List.of(), modes,
            back(player, ignored -> controller(player, id)), null);
    }

    private void failSafe(Player player, UUID id) {
        Box box = requireBox(id);
        Plan plan = box.plan();
        List<String> allowed = names(FALLBACKS.toArray(Aspect[]::new));
        List<DialogInput> fields = List.of(options("maintenance", "maintenance-aspect", plan.maintenance().name(), allowed),
            options("fault", "fault-aspect", plan.fault().name(), allowed),
            numberInput("flash", "flash-interval", plan.flashSeconds()),
            DialogInput.bool("redstone", c("redstone-fault").color(MUTED), plan.redstoneFault(), "true", "false"));
        show(player, Icon.MOUNT, label("fail-safe"), List.of(info("fail-safe-help")), fields,
            List.of(button(player, "apply", Icon.SAVE, response -> {
                Plan updated = new Plan(plan.stages(), plan.conflicts(), Aspect.valueOf(text(response, "maintenance")),
                    Aspect.valueOf(text(response, "fault")), number(response, "flash", "flash-interval"), Boolean.TRUE.equals(response.getBoolean("redstone")));
                service.updateBox(id, box.revision(), box.mode(), updated);
                operation(player, id);
            })), back(player, ignored -> operation(player, id)), null);
    }
    private void program(Player player, UUID id, int page) {
        program(player, id, page, Component.empty());
    }

    private void program(Player player, UUID id, int page, Component notice) {
        Box box = requireBox(id);
        if (box.automaticRouting()) {
            automaticProgram(player, box, page);
            return;
        }
        Plan plan = box.plan();
        int current = page(plan.stages().size(), page);
        int running = service.currentStage(id);
        List<String> linked = connectedPhaseGroups(box);
        List<String> visibleGroups = linked.isEmpty() ? groups(box, List.of()) : linked;
        var buttons = new ArrayList<Button>();
        buttons.add(button(player, "signal-routing", Icon.MOUNT, ignored -> routing(player, id)));
        int index = current * PAGE_SIZE;
        for (Stage stage : pageOf(plan.stages(), current)) {
            int selected = index++;
            TextColor color = selected == running ? MINT : INK;
            Component title = Component.text((selected + 1) + "  ", selected == running ? MINT : MUTED)
                .append(Component.text(shorten(phaseName(stage), 17), color))
                .append(Component.text(" · " + shorten(decimal(stage.seconds()), 7) + " s", MUTED))
                .append(phaseSignals(visibleGroups, stage));
            Map<String, Aspect> effective = new LinkedHashMap<>(stage.groups());
            visibleGroups.forEach(group -> effective.putIfAbsent(group, Aspect.RED));
            Component tooltip = Component.text(phaseName(stage), INK).append(Component.newline())
                .append(effective.isEmpty() ? c("ALL_RED").color(RED) : aspects(player, effective));
            if (stage.demand() != null && !stage.demand().isEmpty()) tooltip = tooltip.append(Component.newline())
                .append(c("demand-active", Map.of("group", stage.demand())).color(AMBER));
            buttons.add(new Button(title, tooltip, ignored -> phase(player, new PhaseDraft(box, selected, stage))));
        }
        if (plan.stages().size() < 64) buttons.add(button(player, "add-stage", Icon.ADD, ignored ->
            phase(player, new PhaseDraft(box, plan.stages().size(), new Stage(label("new-phase"), 5, Map.of(), null)))));
        buttons.add(button(player, "conflicts", Icon.STOP, ignored -> conflicts(player, id, 0)));
        pages(player, buttons, plan.stages().size(), current, target -> program(player, id, target));
        var details = new ArrayList<Component>();
        details.add(notice);
        if (running >= 0 && running < plan.stages().size()) {
            details.add(c("cycle-active", Map.of("phase", phaseName(plan.stages().get(running)))).color(MINT));
        }
        details.add(linked.isEmpty() ? info("cycle-no-connected-groups")
            : c("cycle-linked-groups", Map.of("groups", shorten(String.join(" · ", linked), 36))).color(MUTED));
        details.add(info("cycle-help"));
        details.add(pageLabel(plan.stages().size(), current));
        showList(player, Icon.PROGRAM, label("cycle"), details,
            List.of(), buttons, back(player, ignored -> controller(player, id)));
    }

    private void automaticProgram(Player player, Box box, int page) {
        var details = new ArrayList<>(List.of(routingMode(box), info("cycle-auto-help")));
        int running = service.currentStage(box.id());
        List<Stage> stages = service.activePlan(box).stages();
        int current = page(stages.size(), page);
        int index = current * PAGE_SIZE;
        for (Stage stage : pageOf(stages, current)) {
            boolean active = index++ == running;
            String key = stage.demand() == null || stage.demand().isEmpty() ? "routing-phase" : "routing-phase-demand";
            Component row = c(key, Map.of("phase", phaseName(box, stage), "seconds", decimal(stage.seconds())))
                .color(active ? MINT : INK);
            details.add(active ? row.decorate(TextDecoration.BOLD) : row);
        }
        if (stages.size() > PAGE_SIZE) details.add(pageLabel(stages.size(), current));
        var actions = new ArrayList<Button>();
        pages(player, actions, stages.size(), current, target -> program(player, box.id(), target));
        actions.add(button(player, "signal-routing", Icon.MOUNT, ignored -> routing(player, box.id())));
        showList(player, Icon.PROGRAM, label("cycle"), details, List.of(), actions,
            back(player, ignored -> controller(player, box.id())));
    }

    private List<String> connectedPhaseGroups(Box box) {
        return service.signalsFor(box.id()).stream().filter(pole -> box.id().equals(pole.box()))
            .flatMap(pole -> pole.layout().heads().stream()).map(Head::group).distinct().sorted().toList();
    }

    private Component phaseSignals(List<String> groups, Stage stage) {
        var result = Component.text();
        for (String group : groups.stream().limit(3).toList()) {
            Aspect aspect = stage.groups().getOrDefault(group, Aspect.RED);
            TextColor color = aspect.permitsMovement() ? MINT : switch (aspect) {
                case AMBER, FLASH_AMBER, RED_AMBER -> AMBER;
                case DARK -> MUTED;
                default -> RED;
            };
            String indicator = switch (aspect) {
                case FLASH_AMBER, FLASH_RED, FLASH_GREEN, FLASH_STOP -> "◈";
                case DARK -> "○";
                default -> "●";
            };
            result.append(Component.text("  " + shorten(group, 4) + " ", MUTED)).append(Component.text(indicator, color));
        }
        if (groups.size() > 3) result.append(Component.text(" +" + (groups.size() - 3), MUTED));
        return result.build();
    }

    private void phase(Player player, PhaseDraft draft) {
        Component trigger = draft.demand == null || draft.demand.isEmpty() ? info("every-cycle")
            : c("demand-active", Map.of("group", draft.demand)).color(AMBER);
        List<String> mainGroups = connectedPhaseGroups(draft.box);
        if (mainGroups.isEmpty()) mainGroups = groups(draft.box, draft.groups.keySet());
        var buttons = new ArrayList<Button>();
        buttons.add(button(player, "save-phase", Icon.SAVE, response -> {
            capturePhaseFields(draft, response);
            savePhase(player, draft);
        }));
        buttons.add(button(player, "phase-options", Icon.MODE, response -> {
            capturePhaseFields(draft, response);
            phaseOptions(player, draft);
        }));
        for (String group : mainGroups.stream().limit(4).toList()) {
            Aspect aspect = draft.groups.getOrDefault(group, Aspect.RED);
            Component caption = aspectLabel(player, shorten(group, 9), aspect);
            buttons.add(new Button(caption, aspectLabel(player, group, aspect), response -> {
                capturePhaseFields(draft, response);
                groupAspect(player, draft, group, 0, false, true);
            }));
        }
        buttons.add(button(player, "phase-more-groups", Icon.SIGNAL, response -> {
            capturePhaseFields(draft, response);
            aspects(player, draft, 0);
        }));
        show(player, Icon.PROGRAM, label(draft.isNew() ? "new-phase" : "stage") + " " + (draft.position + 1),
            List.of(trigger, info("phase-draft-note")),
            List.of(input("name", "name", phaseName(draft.name), 64), numberInput("seconds", "duration", draft.seconds)), buttons,
            back(player, ignored -> program(player, draft.box.id(), draft.index / PAGE_SIZE)), null);
    }

    private void capturePhaseFields(PhaseDraft draft, DialogResponseView response) {
        String entered = text(response, "name");
        String name = entered.equals(phaseName(draft.name)) ? draft.name : entered;
        Stage check = new Stage(name, number(response, "seconds", "duration"), draft.groups, draft.demand);
        draft.name = check.name();
        draft.seconds = check.seconds();
    }

    private void phaseOptions(Player player, PhaseDraft draft) {
        var buttons = new ArrayList<Button>();
        buttons.add(button(player, "demand-options", Icon.ADD, ignored -> demand(player, draft, 0)));
        int positions = draft.box.plan().stages().size() + (draft.isNew() ? 1 : 0);
        if (draft.position > 0) buttons.add(button(player, "move-phase-earlier", Icon.BACK, ignored -> {
            draft.position--;
            phaseOptions(player, draft);
        }));
        if (draft.position + 1 < positions) buttons.add(button(player, "move-phase-later", Icon.NEXT, ignored -> {
            draft.position++;
            phaseOptions(player, draft);
        }));
        if (positions > 1) buttons.add(button(player, "move-phase", Icon.PROGRAM, ignored -> movePhase(player, draft, positions)));
        if (!draft.isNew() && draft.box.plan().stages().size() > 1) {
            buttons.add(button(player, "remove-phase", Icon.STOP, ignored ->
                confirm(player, "remove-phase", "remove-phase-confirm", () -> {
                    var stages = new ArrayList<>(draft.box.plan().stages());
                    stages.remove(draft.index);
                    updateStages(player, draft.box, stages, draft.index / PAGE_SIZE);
                }, () -> phaseOptions(player, draft))));
        }
        show(player, Icon.MODE, label("phase-options"),
            List.of(c("phase-position", Map.of("position", String.valueOf(draft.position + 1))).color(MINT), info("phase-draft-note")),
            List.of(), buttons, button(player, "back-to-phase", Icon.BACK, ignored -> phase(player, draft)), null);
    }

    private void movePhase(Player player, PhaseDraft draft, int positions) {
        var parameters = Map.of("last", String.valueOf(positions));
        show(player, Icon.PROGRAM, label("move-phase"), List.of(c("phase-position-help", parameters).color(MUTED)),
            List.of(input("position", "position-in-cycle", String.valueOf(draft.position + 1), 2)),
            List.of(button(player, "apply", Icon.SAVE, response -> {
                String value = text(response, "position");
                int position;
                try { position = Integer.parseInt(value); }
                catch (NumberFormatException error) { throw new IllegalArgumentException(messages.text("editor.invalid-phase-position", parameters)); }
                if (position < 1 || position > positions) {
                    throw new IllegalArgumentException(messages.text("editor.invalid-phase-position", parameters));
                }
                draft.position = position - 1;
                phase(player, draft);
            })), back(player, ignored -> phaseOptions(player, draft)), null);
    }

    private void demand(Player player, PhaseDraft draft, int page) {
        List<String> groups = groups(draft.box, draft.groups.keySet());
        int current = page(groups.size(), page);
        var buttons = new ArrayList<Button>();
        buttons.add(button(player, "every-cycle", Icon.PROGRAM, ignored -> setDemand(player, draft, null)));
        for (String group : pageOf(groups, current)) {
            buttons.add(new Button(c("request-group", Map.of("group", group)).color(group.equals(draft.demand) ? MINT : INK), null,
                ignored -> setDemand(player, draft, group)));
        }
        buttons.add(button(player, "custom-group", Icon.ADD, ignored ->
            show(player, Icon.ADD, label("custom-group"), List.of(info("group-name-help")),
                List.of(input("group", "group", "", 20)),
                List.of(button(player, "apply", Icon.SAVE, response -> setDemand(player, draft, text(response, "group")))),
                back(player, response -> demand(player, draft, current)), null)));
        pages(player, buttons, groups.size(), current, target -> demand(player, draft, target));
        show(player, Icon.ADD, label("demand-options"), List.of(info("demand-help")), List.of(), buttons,
            back(player, ignored -> phaseOptions(player, draft)), null);
    }

    private void setDemand(Player player, PhaseDraft draft, String group) {
        if (group != null) group(group, label("group"));
        draft.demand = group;
        phase(player, draft);
    }

    private void aspects(Player player, PhaseDraft draft, int page) {
        List<String> groups = groups(draft.box, draft.groups.keySet());
        int current = page(groups.size(), page);
        var buttons = new ArrayList<Button>();
        for (String group : pageOf(groups, current)) {
            Component title = aspectLabel(player, group, draft.groups.getOrDefault(group, Aspect.RED));
            buttons.add(new Button(title, null, ignored -> groupAspect(player, draft, group, current, false, false)));
        }
        buttons.add(button(player, "custom-group", Icon.ADD, ignored -> customAspect(player, draft, current)));
        pages(player, buttons, groups.size(), current, target -> aspects(player, draft, target));
        showList(player, Icon.SIGNAL, label("set-aspects"), List.of(info("group-states-help"), pageLabel(groups.size(), current)),
            List.of(), buttons, button(player, "back-to-phase", Icon.BACK, ignored -> phase(player, draft)));
    }

    private void customAspect(Player player, PhaseDraft draft, int page) {
        show(player, Icon.ADD, label("custom-group"), List.of(info("group-name-help")),
            List.of(input("group", "group", "", 20)),
            List.of(button(player, "continue", Icon.NEXT, response -> {
                String name = text(response, "group");
                group(name, label("group"));
                groupAspect(player, draft, name, page, !groups(draft.box, draft.groups.keySet()).contains(name), false);
            })), back(player, ignored -> aspects(player, draft, page)), null);
    }

    private void groupAspect(Player player, PhaseDraft draft, String group, int page, boolean custom, boolean direct) {
        Aspect selected = draft.groups.getOrDefault(group, Aspect.RED);
        var buttons = new ArrayList<Button>();
        for (Aspect aspect : List.of(Aspect.RED, Aspect.GREEN, Aspect.AMBER, Aspect.RED_AMBER, Aspect.FLASH_RED,
            Aspect.FLASH_AMBER, Aspect.FLASH_GREEN, Aspect.DARK, Aspect.WALK, Aspect.FLASH_STOP)) {
            buttons.add(new Button(aspectChoice(player, aspect), null, ignored -> {
                if (aspect == Aspect.RED && !custom && selected != Aspect.RED) draft.groups.remove(group);
                else if (aspect != Aspect.RED || custom) {
                    if (draft.groups.size() >= 32 && !draft.groups.containsKey(group)) {
                        throw new IllegalArgumentException(label("max-aspects"));
                    }
                    draft.groups.put(group, aspect);
                }
                if (direct) phase(player, draft);
                else {
                    int groupIndex = groups(draft.box, draft.groups.keySet()).indexOf(group);
                    aspects(player, draft, groupIndex < 0 ? page : groupIndex / PAGE_SIZE);
                }
            }));
        }
        Component state = c("aspect-current").color(MUTED).append(Component.text("  ")).append(aspectChoice(player, selected));
        show(player, Icon.SIGNAL, messages.text("editor.aspect-group", Map.of("group", group)), List.of(state, info("phase-draft-note")),
            List.of(), buttons, back(player, ignored -> {
                if (direct) phase(player, draft);
                else aspects(player, draft, page);
            }), null);
    }

    private void savePhase(Player player, PhaseDraft draft) {
        var stages = new ArrayList<>(draft.box.plan().stages());
        if (!draft.isNew()) stages.remove(draft.index);
        stages.add(draft.position, new Stage(draft.name, draft.seconds, draft.groups, draft.demand));
        updateStages(player, draft.box, stages, draft.position / PAGE_SIZE);
    }

    private void updateStages(Player player, Box box, List<Stage> stages, int page) {
        String firstDemand = stages.getFirst().demand();
        if (firstDemand != null && !firstDemand.isEmpty()) throw new IllegalArgumentException(label("first-phase-required"));
        Plan plan = box.plan();
        service.updateBox(box.id(), box.revision(), box.mode(), new Plan(stages, plan.conflicts(), plan.maintenance(),
            plan.fault(), plan.flashSeconds(), plan.redstoneFault()));
        program(player, box.id(), page, c("phase-changes-saved").color(MINT));
    }

    private void conflicts(Player player, UUID id, int page) {
        Box box = requireBox(id);
        List<Conflict> pairs = box.plan().conflicts();
        int current = page(pairs.size(), page);
        var buttons = new ArrayList<Button>();
        for (Conflict pair : pageOf(pairs, current)) {
            Component caption = Component.text(pair.first() + "  ×  " + pair.second(), AMBER);
            buttons.add(new Button(caption, c("remove-conflict-help"), ignored ->
                show(player, Icon.STOP, label("remove-conflict"), List.of(caption, info("remove-conflict-confirm")),
                    List.of(), List.of(new Button(c("remove-conflict").color(RED), null, response -> {
                        var changed = new ArrayList<>(pairs);
                        changed.remove(pair);
                        saveConflicts(player, box, changed, current);
                    })), back(player, response -> conflicts(player, id, current)), null)));
        }
        if (pairs.size() < 128) buttons.add(button(player, "add-conflict", Icon.ADD, ignored -> newConflict(player, box, current, false)));
        pages(player, buttons, pairs.size(), current, target -> conflicts(player, id, target));
        showList(player, Icon.STOP, label("conflicts"), List.of(info("conflicts-description"), pageLabel(pairs.size(), current)),
            List.of(), buttons, back(player, ignored -> program(player, id, 0)));
    }

    private void newConflict(Player player, Box box, int page, boolean custom) {
        if (!custom && groups(box, List.of()).size() >= 2) {
            pickConflictGroup(player, box, page, null, 0);
            return;
        }
        show(player, Icon.STOP, label("add-conflict"), List.of(info("conflicts-description")),
            List.of(input("first", "first-group", "", 20), input("second", "second-group", "", 20)),
            List.of(button(player, "add-conflict", Icon.SAVE, response ->
                addConflict(player, box, new Conflict(text(response, "first"), text(response, "second")), page))),
            back(player, ignored -> conflicts(player, box.id(), page)), null);
    }

    private void pickConflictGroup(Player player, Box box, int returnPage, String first, int page) {
        List<String> choices = groups(box, List.of()).stream().filter(value -> !value.equals(first)).toList();
        int current = page(choices.size(), page);
        var buttons = new ArrayList<Button>();
        for (String group : pageOf(choices, current)) {
            buttons.add(new Button(Component.text(group, INK), null, ignored -> {
                if (first == null) pickConflictGroup(player, box, returnPage, group, 0);
                else reviewConflict(player, box, new Conflict(first, group), returnPage, current);
            }));
        }
        if (first == null) buttons.add(button(player, "custom-groups", Icon.ADD, ignored -> newConflict(player, box, returnPage, true)));
        pages(player, buttons, choices.size(), current, target -> pickConflictGroup(player, box, returnPage, first, target));
        Component context = first == null ? info("conflicts-description")
            : c("conflict-first-picked", Map.of("group", first)).color(AMBER);
        showList(player, Icon.STOP, label(first == null ? "first-group" : "second-group"),
            List.of(context, pageLabel(choices.size(), current)), List.of(), buttons, back(player, ignored -> {
                if (first == null) conflicts(player, box.id(), returnPage);
                else pickConflictGroup(player, box, returnPage, null, 0);
            }));
    }

    private void reviewConflict(Player player, Box box, Conflict pair, int returnPage, int page) {
        show(player, Icon.STOP, label("add-conflict"), List.of(Component.text(pair.first() + "  ×  " + pair.second(), AMBER),
            info("conflicts-description")), List.of(), List.of(button(player, "add-conflict", Icon.SAVE, ignored ->
                addConflict(player, box, pair, returnPage))),
            back(player, ignored -> pickConflictGroup(player, box, returnPage, pair.first(), page)), null);
    }

    private void addConflict(Player player, Box box, Conflict pair, int page) {
        var changed = new ArrayList<>(box.plan().conflicts());
        if (changed.stream().anyMatch(saved -> saved.equals(pair)
            || saved.first().equals(pair.second()) && saved.second().equals(pair.first()))) {
            throw new IllegalArgumentException(label("existing-conflict"));
        }
        changed.add(pair);
        saveConflicts(player, box, changed, page);
    }

    private void saveConflicts(Player player, Box box, List<Conflict> changed, int page) {
        Plan plan = box.plan();
        service.updateBox(box.id(), box.revision(), box.mode(), new Plan(plan.stages(), changed, plan.maintenance(),
            plan.fault(), plan.flashSeconds(), plan.redstoneFault()));
        conflicts(player, box.id(), page);
    }

    private List<String> groups(Box box, Iterable<String> extra) {
        var groups = new TreeSet<String>();
        for (Stage stage : box.plan().stages()) {
            groups.addAll(stage.groups().keySet());
            if (stage.demand() != null && !stage.demand().isEmpty()) groups.add(stage.demand());
        }
        box.plan().conflicts().forEach(pair -> {
            groups.add(pair.first());
            groups.add(pair.second());
        });
        groups.addAll(connectedPhaseGroups(box));
        extra.forEach(groups::add);
        return List.copyOf(groups);
    }
    private void confirm(Player player, String title, String detail, Runnable apply, Runnable back) {
        show(player, Icon.STOP, label(title), List.of(c(detail).color(AMBER)), List.of(),
            List.of(new Button(c(title).color(RED), null, ignored -> apply.run())),
            back(player, ignored -> back.run()), null);
    }

    private Component screenTitle(Player player, String title) {
        Component name = Component.text(title, INK).decorate(TextDecoration.BOLD);
        if (!pack.hasPack(player)) return name;
        return Component.text("\ue341", TextColor.color(0xffffff)).font(DIALOG_FONT).shadowColor(ShadowColor.none())
            .append(Component.space().font(Key.key("minecraft:default"))).append(name.font(Key.key("minecraft:default")));
    }

    private void closeEditor(Player player) {
        screens.remove(player.getUniqueId());
        player.closeDialog();
    }

    private Button button(Player player, String key, Icon icon, Consumer<DialogResponseView> handler) {
        TextColor color = icon == Icon.SAVE || icon == Icon.PREVIEW ? MINT : icon == Icon.BACK ? MUTED : INK;
        return new Button(mark(player, icon, color).append(c(key).color(color)), null, handler, key);
    }

    private Button back(Player player, Consumer<DialogResponseView> handler) {
        return button(player, "back", Icon.BACK, handler);
    }

    private void show(Player player, Icon icon, String title, List<Component> descriptions, List<DialogInput> inputs,
                      List<Button> actions, Button footer, String model) {
        var preview = model == null ? null : new ModelPreview(model, 28, 0);
        present(player, new Screen(heading(player, icon, title), descriptions, inputs, actions, footer, preview, 2), null);
    }

    private void showList(Player player, Icon icon, String title, List<Component> descriptions, List<DialogInput> inputs,
                          List<Button> actions, Button footer) {
        present(player, new Screen(heading(player, icon, title), descriptions, inputs, actions, footer, null, 1), null);
    }

    private void present(Player player, Screen screen, Component error) {
        openScreen(player, screen, null, error);
    }

    private void openScreen(Player player, Screen screen, UUID watchedBox, Component error) {
        var active = new ActiveScreen(screen, watchedBox, error, pack.hasPack(player));
        active.actions = actions(player, active);
        screens.put(player.getUniqueId(), active);
        if (watchedBox == null) draw(player, active, screen.body());
        else updateDashboard(player, active, requireBox(watchedBox));
    }

    private void draw(Player player, ActiveScreen active, List<Component> descriptions) {
        Screen screen = active.screen;
        var body = new ArrayList<DialogBody>();
        int bodyWidth = screen.columns() == 1 ? LIST_WIDTH : BODY_WIDTH;
        if (active.error != null) {
            body.add(DialogBody.plainMessage(active.error.color(RED).decorate(TextDecoration.BOLD), bodyWidth));
        }
        var lines = descriptions.stream().filter(line -> !line.equals(Component.empty())).toList();
        Component text = Component.join(JoinConfiguration.newlines(), lines);
        ModelPreview preview = screen.preview();
        if (preview != null && pack.hasPack(player)) {
            ItemStack icon = ItemStack.of(Material.PAPER);
            icon.editMeta(meta -> meta.setItemModel(new NamespacedKey("traffic_lights", preview.model())));
            var item = DialogBody.item(icon).width(preview.size()).height(preview.size()).showTooltip(false).showDecorations(false);
            if (preview.descriptionWidth() > 0) {
                item.description(DialogBody.plainMessage(text, preview.descriptionWidth()));
                text = Component.empty();
            }
            body.add(item.build());
        }
        if (!text.equals(Component.empty())) body.add(DialogBody.plainMessage(text, bodyWidth));
        player.showDialog(Dialog.create(factory -> factory.empty()
            .base(DialogBase.builder(screen.title()).pause(false).afterAction(DialogBase.DialogAfterAction.NONE)
                .body(body).inputs(screen.inputs()).build())
            .type(active.actions)));
    }

    private DialogType actions(Player player, ActiveScreen active) {
        Screen screen = active.screen;
        active.actionsBoundAt = System.nanoTime();
        int actionWidth = switch (screen.columns()) {
            case 1 -> LIST_WIDTH;
            case 3 -> HEAD_GRID_WIDTH;
            default -> BUTTON_WIDTH;
        };
        var actions = screen.buttons().stream().map(button -> bind(player, active, button, actionWidth)).toList();
        ActionButton footer = bind(player, active, screen.footer(), BUTTON_WIDTH);
        return actions.isEmpty() ? DialogType.notice(footer)
            : DialogType.multiAction(actions, footer, Math.min(actions.size(), screen.columns()));
    }

    private ActionButton bind(Player owner, ActiveScreen active, Button button, int width) {
        UUID playerId = owner.getUniqueId();
        Component caption = button.title();
        Component tooltip = button.tooltip();
        int design = button.key() == null ? -1 : ILLUSTRATED_ACTIONS.indexOf(button.key());
        if (design >= 0 && width == BUTTON_WIDTH && pack.hasPack(owner)
            && messages.usesBundledCaption("editor." + button.key())) {
            int index = 2 * design + (messages.isSpanish() ? 1 : 0);
            caption = Component.text(Character.toString(0xe400 + index) + "\ue340" + (char) (0xe380 + index) + "\ue340",
                TextColor.color(0xffffff)).font(DIALOG_FONT).shadowColor(ShadowColor.none());
            if (tooltip == null) tooltip = c(button.key());
        }
        return ActionButton.create(caption, tooltip, width, DialogAction.customClick((response, audience) -> {
            if (!(audience instanceof Player player) || !playerId.equals(player.getUniqueId())) return;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!canEdit(player) || screens.get(playerId) != active) return;
                try { button.action().accept(response); }
                catch (IllegalArgumentException error) { restore(player, active, response, Component.text(error.getMessage())); }
                catch (UncheckedIOException error) { restore(player, active, response, c("save-error")); }
            });
        }, CLICK));
    }

    private void restore(Player player, ActiveScreen active, DialogResponseView response, Component error) {
        Screen screen = active.screen;
        var inputs = screen.inputs().stream().map(input -> filled(input, response)).toList();
        openScreen(player, new Screen(screen.title(), screen.body(), inputs, screen.buttons(), screen.footer(), screen.preview(),
            screen.columns()), active.watchedBox, error);
    }

    private static DialogInput filled(DialogInput input, DialogResponseView response) {
        if (input instanceof TextDialogInput text && response.getText(input.key()) != null) {
            String value = response.getText(input.key());
            return DialogInput.text(text.key(), text.width(), text.label(), text.labelVisible(),
                value.substring(0, Math.min(value.length(), text.maxLength())), text.maxLength(), text.multiline());
        }
        if (input instanceof SingleOptionDialogInput select) {
            String chosen = response.getText(input.key());
            if (select.entries().stream().anyMatch(entry -> entry.id().equals(chosen))) {
                return DialogInput.singleOption(select.key(), select.width(), select.entries().stream()
                    .map(entry -> OptionEntry.create(entry.id(), entry.display(), entry.id().equals(chosen))).toList(),
                    select.label(), select.labelVisible());
            }
        }
        return input;
    }

    private DialogInput input(String key, String label, String value, int length) {
        return DialogInput.text(key, CONTROL_WIDTH, c(label).color(MUTED), true, value, length, null);
    }

    private DialogInput numberInput(String key, String label, double value) {
        return input(key, label, decimal(value), NUMBER_LENGTH);
    }

    private DialogInput options(String key, String label, String selected, List<String> options) {
        return DialogInput.singleOption(key, CONTROL_WIDTH, options.stream()
            .map(value -> OptionEntry.create(value, c(value).color(INK), value.equals(selected))).toList(), c(label).color(MUTED), true);
    }

    private void pages(Player player, List<Button> buttons, int count, int page, Consumer<Integer> open) {
        if (page > 0) buttons.add(button(player, "previous", Icon.BACK, ignored -> open.accept(page - 1)));
        if ((page + 1) * PAGE_SIZE < count) buttons.add(button(player, "next", Icon.NEXT, ignored -> open.accept(page + 1)));
    }

    private static int page(int count, int requested) {
        return Math.max(0, Math.min(requested, (count - 1) / PAGE_SIZE));
    }

    private static <T> List<T> pageOf(List<T> list, int page) {
        int start = page * PAGE_SIZE;
        return list.subList(start, Math.min(start + PAGE_SIZE, list.size()));
    }

    private Component pageLabel(int count, int page) {
        if (count <= PAGE_SIZE) return Component.empty();
        return c("page-status", Map.of("page", String.valueOf(page + 1),
            "total", String.valueOf((count + PAGE_SIZE - 1) / PAGE_SIZE))).color(MUTED);
    }

    private Component aspects(Player player, Map<String, Aspect> groups) {
        var result = Component.text();
        for (var entry : groups.entrySet().stream().sorted(Map.Entry.comparingByKey()).toList()) {
            if (!result.children().isEmpty()) result.append(Component.text("  ·  ", MUTED));
            result.append(aspectLabel(player, entry.getKey(), entry.getValue()));
        }
        return result.build();
    }

    private Component aspectLabel(Player player, String group, Aspect aspect) {
        return Component.text(group + "  ", INK).append(aspectChoice(player, aspect));
    }

    private Component aspectChoice(Player player, Aspect aspect) {
        Icon icon = aspect.permitsMovement() ? Icon.GO : switch (aspect) {
            case AMBER, FLASH_AMBER, RED_AMBER -> Icon.CAUTION;
            case DARK -> Icon.INFO;
            default -> Icon.STOP;
        };
        TextColor color = icon == Icon.GO ? MINT : icon == Icon.CAUTION ? AMBER : icon == Icon.STOP ? RED : MUTED;
        return mark(player, icon, color).append(c(aspect.name()).color(color));
    }

    private String phaseName(Stage stage) {
        return phaseName(stage.name());
    }

    private String phaseName(Box box, Stage stage) {
        if (box.automaticRouting()) {
            for (String road : List.of("A", "B")) {
                Aspect aspect = stage.groups().get(road);
                if (aspect != null) return groupName(box, road) + " · " + label(aspect.name());
            }
            for (String group : List.of("PA", "PB")) {
                Aspect aspect = stage.groups().get(group);
                if (aspect == Aspect.WALK || aspect == Aspect.FLASH_STOP) {
                    String key = aspect == Aspect.WALK ? "crossing-phase-walk" : "crossing-phase-clearance";
                    return messages.text("editor." + key, Map.of("axis", axisName(box, group.substring(1))));
                }
            }
        }
        return phaseName(stage);
    }

    private String phaseName(String name) {
        return switch (name) {
            case "A green" -> label("standard-a-green");
            case "A amber" -> label("standard-a-amber");
            case "B green" -> label("standard-b-green");
            case "B amber" -> label("standard-b-amber");
            case "All red" -> label("ALL_RED");
            case "Walk" -> label("standard-walk");
            case "Pedestrian clearance" -> label("standard-clearance");
            default -> name;
        };
    }

    private Component heading(Player player, Icon icon, String title) {
        return mark(player, icon, MINT).append(Component.text(title, INK).decorate(TextDecoration.BOLD));
    }

    private Component mark(Player player, Icon icon, TextColor color) {
        if (!pack.hasPack(player)) return Component.empty();
        return Component.empty().append(Component.text(icon.glyph, color).font(UI_FONT)).append(Component.space());
    }

    private static TextColor modeColor(Mode mode) {
        return switch (mode) {
            case AUTO -> MINT;
            case MAINTENANCE -> AMBER;
            case FAULT, ALL_RED -> RED;
            case OFF -> MUTED;
        };
    }

    private String label(String key) { return messages.text("editor." + key, Map.of()); }
    private Component c(String key) { return Component.text(label(key)); }
    private Component c(String key, Map<String, String> parameters) { return Component.text(messages.text("editor." + key, parameters)); }
    private Component info(String key) { return c(key).color(MUTED); }
    private static List<String> names(Enum<?>[] values) { return Arrays.stream(values).map(Enum::name).toList(); }
    private static String decimal(double number) {
        var value = java.math.BigDecimal.valueOf(number).stripTrailingZeros();
        String plain = value.toPlainString();
        return plain.length() <= NUMBER_LENGTH ? plain : value.toString();
    }
    private static String shorten(String text, int length) {
        if (text.codePointCount(0, text.length()) <= length) return text;
        return text.substring(0, text.offsetByCodePoints(0, length - 1)) + "…";
    }

    private static String text(DialogResponseView response, String key) {
        String value = response.getText(key);
        return value == null ? "" : value.strip();
    }

    private double number(DialogResponseView response, String key, String label) {
        try {
            double value = Double.parseDouble(text(response, key).replace(',', '.'));
            if (Double.isFinite(value)) return value;
        } catch (NumberFormatException ignored) { }
        throw new IllegalArgumentException(messages.text("editor.invalid-number", Map.of("field", label(label))));
    }

    private Box requireBox(UUID id) {
        Box box = service.box(id);
        if (box == null) throw new IllegalArgumentException(label("missing-box"));
        return box;
    }

    private void checkDraft(Player player, Draft draft) {
        if (drafts.get(player.getUniqueId()) != draft) throw new IllegalArgumentException(label("no-draft"));
    }

    private static boolean canEdit(Player player) { return player.isOnline() && player.hasPermission(TrafficCommands.ADMIN); }

    private void checkDistance(Player player, Anchor anchor) {
        if (distance(anchor, player.getLocation()) > 40 * 40) throw new IllegalArgumentException(label("return-site"));
    }

    private static double distance(Anchor anchor, Location location) {
        if (!location.getWorld().getUID().equals(anchor.world())) return Double.POSITIVE_INFINITY;
        return location.distanceSquared(new Location(location.getWorld(), anchor.x(), anchor.y(), anchor.z()));
    }
}
