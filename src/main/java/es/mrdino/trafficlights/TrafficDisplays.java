package es.mrdino.trafficlights;

import static es.mrdino.trafficlights.TrafficModel.*;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.InputStreamReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.block.data.BlockData;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class TrafficDisplays implements Listener {
    private static final double POST_DIAMETER = .192;
    private static final double PORTAL_DIAMETER = .34;
    private static final double PORTAL_BEAM_DIAMETER = .236;
    private static final long PREVIEW_IDLE_NANOS = 90_000_000_000L;
    private static final int STYLE_REFRESHES_PER_TICK = 4;
    private static final double DETAIL_HYSTERESIS = 2;
    private static final double DEFAULT_COMPACT_DISTANCE = 20;
    private static final double DEFAULT_DISTANT_DISTANCE = 48;

    private enum Detail {
        FULL(""), COMPACT("lod/"), DISTANT("lod/distant/");

        final String prefix;

        Detail(String prefix) { this.prefix = prefix; }
    }

    private enum Style {
        FALLBACK(true, false), PACKED(false, true), BOTH(true, true);

        final boolean fallback;
        final boolean packed;

        Style(boolean fallback, boolean packed) {
            this.fallback = fallback;
            this.packed = packed;
        }
    }
    private enum TubeProfile {
        STRAIGHT("mast_section", 1), SHAFT("mast_taper", .69), ARM("mast_arm", .60);

        final String model;
        final double tipRatio;

        TubeProfile(String model, double tipRatio) {
            this.model = model;
            this.tipRatio = tipRatio;
        }

        double diameterAt(double diameter, double fraction) {
            return diameter * (1 - (1 - tipRatio) * fraction);
        }
    }
    private record ClampLocation(long x, long y) {}
    private record MeshBounds(float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        private static final MeshBounds BLOCK = new MeshBounds(0, 0, 0, 1, 1, 1);
        private static final MeshBounds TUBE = new MeshBounds(-.51f, -.51f, -.51f, .51f, .51f, .51f);
        private static final MeshBounds HEAD = new MeshBounds(-.34f, -.61f, -.42f, .34f, .61f, .42f);
        private static final MeshBounds LAMP = new MeshBounds(-.34f, -.61f, .17f, .34f, .61f, .21f);
        private static final MeshBounds COUNTDOWN_TEXT = new MeshBounds(-1, -1, -.05f, 1, 1, .05f);

        static MeshBounds packed(String path) {
            path = path.replace("lod/distant/", "lod/");
            if (path.startsWith("head/") || path.startsWith("lod/signal/")) return HEAD;
            if (path.startsWith("lamp/")) return LAMP;
            return switch (path) {
                case "mast_arm", "mast_section", "mast_taper" -> TUBE;
                case "mast_base" -> new MeshBounds(-.86f, 0, -.86f, .86f, .45f, .86f);
                case "mast_cap" -> new MeshBounds(-.53f, -.05f, -.53f, .53f, .16f, .53f);
                case "mast_clamp" -> new MeshBounds(-.59f, -.18f, -.58f, .59f, .18f, .62f);
                case "mast_elbow" -> new MeshBounds(-.14f, -.02f, -.14f, 1.02f, 1.12f, .14f);
                case "mast_hatch" -> new MeshBounds(-.25f, -.44f, -.06f, .25f, .44f, .07f);
                case "cabinet" -> new MeshBounds(-.32f, 0, -.28f, .32f, 1.34f, .28f);
                case "wall_bracket" -> new MeshBounds(-.14f, -.41f, -.01f, .14f, .41f, .07f);
                case "lod/assembly/mast" -> new MeshBounds(-.05f, 0, -.05f, .90f, .63f, .05f);
                case "lod/assembly/portal" -> new MeshBounds(-.04f, 0, -.04f, .93f, .64f, .04f);
                case "lod/assembly/post" -> new MeshBounds(-.03f, 0, -.03f, .03f, .51f, .03f);
                default -> null;
            };
        }

        void cull(Display entity, Matrix4f frame) {
            var min = new Vector3f();
            var max = new Vector3f();
            frame.transformAab(minX, minY, minZ, maxX, maxY, maxZ, min, max);
            // Paper's culling box begins at the entity origin. Keep that origin for
            // light sampling and tracking, and leave below-origin parts uncullable.
            if (min.y < -1e-5f) return;
            float radius = Math.max(Math.max(-min.x, max.x), Math.max(-min.z, max.z));
            entity.setDisplayWidth(2 * radius + .25f);
            entity.setDisplayHeight(Math.max(.125f, max.y + .125f));
        }
    }

    private record ChunkKey(UUID world, int x, int z) {
        static ChunkKey of(Anchor anchor) {
            return new ChunkKey(anchor.world(), chunk(anchor.x()), chunk(anchor.z()));
        }
    }

    private static final Display.Brightness LIT = new Display.Brightness(15, 15);
    private static final Map<String, Material> MATERIALS = Map.of(
        "base", Material.SMOOTH_STONE, "metal", Material.IRON_BLOCK, "housing", Material.GRAY_CONCRETE,
        "bezel", Material.BLACK_CONCRETE, "cabinet", Material.LIGHT_GRAY_CONCRETE, "door", Material.LIGHT_GRAY_CONCRETE,
        "trim", Material.SMOOTH_STONE, "label", Material.YELLOW_CONCRETE);
    private static final Map<String, Material> COLORS = Map.of("red", Material.RED_CONCRETE,
        "amber", Material.ORANGE_CONCRETE, "green", Material.LIME_CONCRETE);
    private static final Map<String, Material> UNLIT = Map.of("red", Material.BLACK_CONCRETE,
        "amber", Material.BLACK_CONCRETE, "green", Material.BLACK_CONCRETE);
    private static final Map<Material, BlockData> BLOCK_DATA = new EnumMap<>(Material.class);
    private record Lamp(String color, List<BlockDisplay> lens, List<BlockDisplay> stencil,
                        ItemDisplay packed, ItemStack on, ItemStack off) {}
    private record MovingPart(Display display, Transformation local) {
        void move(Matrix4f frame, Quaternionf rotation) {
            display.setInterpolationDuration(2);
            display.setInterpolationDelay(0);
            display.setTransformation(new Transformation(
                frame.transformPosition(new Vector3f(local.getTranslation())),
                new Quaternionf(rotation).mul(local.getLeftRotation()), local.getScale(), local.getRightRotation()));
        }
    }

    private static final class HeadMotion {
        final List<MovingPart> parts;
        Head pose;
        Interaction target;

        HeadMotion(Head pose, Matrix4f frame, List<Entity> entities) {
            this.pose = pose;
            parts = movingParts(frame, entities);
        }
    }

    private static List<MovingPart> movingParts(Matrix4f frame, List<Entity> entities) {
        var inverseFrame = new Matrix4f(frame).invertAffine();
        var inverseRotation = frame.getNormalizedRotation(new Quaternionf()).conjugate();
        return entities.stream().map(Display.class::cast).map(display -> {
            Transformation current = display.getTransformation();
            return new MovingPart(display, new Transformation(
                inverseFrame.transformPosition(new Vector3f(current.getTranslation())),
                new Quaternionf(inverseRotation).mul(current.getLeftRotation()), current.getScale(), current.getRightRotation()));
        }).toList();
    }

    private record HeadBounds(Location base, float width, float height) {}
    private static final class HeadDisplay {
        final List<Lamp> lamps = new ArrayList<>();
        final Kind kind;
        HeadMotion motion;
        TextDisplay counter;
        ItemDisplay combined;
        ItemStack[] combinedStates;
        int combinedMask;
        SignalCycle.Face last;

        HeadDisplay(Kind kind) { this.kind = kind; }

        void show(SignalCycle.Face face) {
            if (face.equals(last)) return;
            if (combined == null) showLamps(face);
            else showCombined(face);
            if (counter != null && (last == null || last.seconds() != face.seconds())) {
                counter.text(face.seconds() < 0 ? Component.empty()
                    : Component.text(face.seconds() + "", NamedTextColor.GOLD));
            }
            last = face;
        }

        private void showCombined(SignalCycle.Face face) {
            int mask = 0;
            for (int i = 0; i < lamps.size(); i++) {
                if (face.aspect().shows(lamps.get(i).color(), face.pulse())) mask |= 1 << i;
            }
            if (mask != combinedMask) {
                combined.setItemStack(combinedStates[mask]);
                combinedMask = mask;
            }
        }

        private void showLamps(SignalCycle.Face face) {
            for (Lamp lamp : lamps) {
                boolean lit = face.aspect().shows(lamp.color(), face.pulse());
                if (last != null && lit == last.aspect().shows(lamp.color(), last.pulse())) continue;
                if (lamp.packed() != null) {
                    lamp.packed().setItemStack(lit ? lamp.on() : lamp.off());
                    lamp.packed().setBrightness(lit ? LIT : null);
                }
                if (lamp.stencil().isEmpty()) {
                    Material material = (lit ? COLORS : UNLIT).get(lamp.color());
                    for (BlockDisplay piece : lamp.lens()) {
                        piece.setBlock(blockData(material));
                        piece.setBrightness(lit ? LIT : null);
                    }
                } else {
                    Material material = lit ? COLORS.get(lamp.color()) : Material.AIR;
                    for (BlockDisplay piece : lamp.stencil()) piece.setBlock(blockData(material));
                }
            }
        }
    }

    private record Rendered(Anchor anchor, List<Entity> entities, List<HeadDisplay> heads, Player viewer,
                            Set<Entity> fallback, Set<Entity> packed, Style style, Detail detail) {
        Rendered(Anchor anchor, Player viewer, Style style) {
            this(anchor, viewer, style, Detail.FULL);
        }

        Rendered(Anchor anchor, Player viewer, Style style, Detail detail) {
            this(anchor, new ArrayList<>(), new ArrayList<>(), viewer, new LinkedHashSet<>(), new LinkedHashSet<>(), style, detail);
        }

        boolean compactSupport() { return detail != Detail.FULL; }

        Rendered withDetail(Detail changed) {
            return new Rendered(anchor, entities, heads, viewer, fallback, packed, style, changed);
        }

        void remove() { entities.forEach(Entity::remove); }

        void visibility(Entity entity) {
            entity.setPersistent(false);
            if (viewer != null) entity.setVisibleByDefault(false);
        }
    }

    private static final class PreviewSession {
        final Component idleHint;
        final long started = System.nanoTime();
        long lastActivity = started;
        Component activeHint;

        PreviewSession(Component idleHint) { this.idleHint = idleHint; }

        Component hint() { return activeHint == null ? idleHint : activeHint; }
    }

    private record Preview(Rendered model, UUID replaced, Layout layout, UUID box, Map<UUID, Integer> hitTargets,
                           UUID setupTarget, Matrix4f frame, PreviewSession session) {}

    private record DesignPreview(Rendered model, UUID replaced, Layout layout, List<MovingPart> parts, boolean addition) {}

    private final TrafficService service;
    private final JavaPlugin plugin;
    private final TrafficPack pack;
    private final boolean lodEnabled;
    private final boolean distantEnabled;
    private final double compactDistance;
    private final double distantDistance;
    private final NamespacedKey marker;
    private final NamespacedKey crossingButton;
    private final JsonObject models;
    private final Map<UUID, Rendered> visible = new HashMap<>();
    private final Map<UUID, Preview> previews = new HashMap<>();
    private final Map<UUID, DesignPreview> designPreviews = new HashMap<>();
    private final Map<UUID, Style> worldStyles = new HashMap<>();
    private final LinkedHashSet<UUID> styleRefreshes = new LinkedHashSet<>();
    private final Map<String, ItemStack> items = new HashMap<>();
    private final Map<UUID, ChunkKey> placementChunks = new HashMap<>();
    private final Map<ChunkKey, Set<UUID>> placementsByChunk = new HashMap<>();
    private int supportDetailTick;

    TrafficDisplays(JavaPlugin plugin, TrafficService service, TrafficPack pack) {
        this.service = service;
        this.plugin = plugin;
        this.pack = pack;
        var config = plugin.getConfig();
        lodEnabled = config.getBoolean("rendering.lod.enabled", true);
        distantEnabled = config.getBoolean("rendering.lod.distant-enabled", false);
        compactDistance = detailDistance(config.getDouble("rendering.lod.compact-distance", DEFAULT_COMPACT_DISTANCE),
            DEFAULT_COMPACT_DISTANCE, DETAIL_HYSTERESIS + 1);
        distantDistance = detailDistance(config.getDouble("rendering.lod.distant-distance", DEFAULT_DISTANT_DISTANCE),
            DEFAULT_DISTANT_DISTANCE, compactDistance + DETAIL_HYSTERESIS);
        marker = new NamespacedKey(plugin, "placement");
        crossingButton = new NamespacedKey(plugin, "crossing_button");
        var resource = plugin.getResource("models/traffic.json");
        if (resource == null) throw new IllegalStateException("The traffic model catalog is missing.");
        try (var reader = new InputStreamReader(resource, StandardCharsets.UTF_8)) {
            models = JsonParser.parseReader(reader).getAsJsonObject();
        } catch (IOException error) {
            throw new UncheckedIOException("Could not read the traffic model catalog", error);
        }
    }

    UUID at(Entity entity) {
        String value = entity.getPersistentDataContainer().get(marker, PersistentDataType.STRING);
        return value == null ? null : UUID.fromString(value);
    }

    private static double detailDistance(double configured, double fallback, double minimum) {
        return Math.max(minimum, Double.isFinite(configured) ? configured : fallback);
    }

    boolean isCrossingButton(Entity entity) {
        return entity.getPersistentDataContainer().has(crossingButton, PersistentDataType.BYTE);
    }

    void start() {
        service.boxes().forEach(box -> refresh(box.id()));
        service.poles().forEach(pole -> refresh(pole.id()));
    }

    void close() {
        previews.values().forEach(preview -> preview.model().remove());
        previews.clear();
        designPreviews.values().forEach(preview -> preview.model().remove());
        designPreviews.clear();
        visible.values().forEach(Rendered::remove);
        visible.clear();
        worldStyles.clear();
        styleRefreshes.clear();
        placementChunks.clear();
        placementsByChunk.clear();
    }

    void refresh(UUID id) {
        styleRefreshes.remove(id);
        Rendered old = visible.remove(id);
        Box box = service.box(id);
        Pole pole = service.pole(id);
        Anchor anchor = box != null ? box.anchor() : pole == null ? null : pole.anchor();
        trackPlacement(id, anchor);
        try {
            if (anchor != null) show(id, anchor, pole == null ? null : pole.layout(), old == null ? Detail.DISTANT : old.detail());
        } catch (RuntimeException error) {
            if (old != null) visible.put(id, old);
            throw error;
        }
        if (old != null) old.remove();
    }

    private void trackPlacement(UUID id, Anchor anchor) {
        ChunkKey next = anchor == null ? null : ChunkKey.of(anchor);
        ChunkKey previous = placementChunks.get(id);
        if (Objects.equals(previous, next)) return;
        if (previous != null) {
            Set<UUID> ids = placementsByChunk.get(previous);
            ids.remove(id);
            if (ids.isEmpty()) placementsByChunk.remove(previous);
        }
        if (next == null) {
            placementChunks.remove(id);
        } else {
            placementChunks.put(id, next);
            placementsByChunk.computeIfAbsent(next, ignored -> new HashSet<>()).add(id);
        }
    }

    void tick() {
        if (lodEnabled && ++supportDetailTick >= 5) {
            supportDetailTick = 0;
            queueSupportDetailChanges();
        }
        boolean rebuiltDetail = false;
        for (int i = 0; i < STYLE_REFRESHES_PER_TICK && !styleRefreshes.isEmpty(); i++) {
            UUID id = styleRefreshes.removeFirst();
            Rendered rendered = visible.get(id);
            if (rendered == null) continue;
            Style style = worldStyles.get(rendered.anchor().world());
            if (rendered.style() != style) {
                refresh(id);
                continue;
            }
            if (!lodEnabled || style != Style.PACKED) continue;
            Pole pole = service.pole(id);
            World world = Bukkit.getWorld(rendered.anchor().world());
            if (pole == null || world == null) continue;
            Detail desired = supportDetail(world, pole.anchor(), pole.layout(), rendered.detail());
            if (rendered.detail() == desired) continue;
            if (rendered.compactSupport() && desired != Detail.FULL) {
                changeCompactDetail(id, rendered, pole.layout().support(), desired);
            } else if (rebuiltDetail) {
                styleRefreshes.add(id);
            } else {
                refresh(id);
                rebuiltDetail = true;
            }
        }
        for (var entry : visible.entrySet()) {
            Pole pole = service.pole(entry.getKey());
            if (pole != null) showFaces(entry.getValue(), pole);
        }
        long now = System.nanoTime();
        boolean renewPreviewHint = Bukkit.getCurrentTick() % 40 == 0;
        for (Preview preview : List.copyOf(previews.values())) {
            Rendered model = preview.model();
            Player viewer = model.viewer();
            if (!previewAvailable(preview, now)) {
                clearPreview(viewer);
                continue;
            }
            if (renewPreviewHint) viewer.sendActionBar(preview.session().hint());
            long seconds = (now - preview.session().started) / 1_000_000_000L;
            Pole original = service.pole(preview.replaced());
            if (original != null && preview.box() != null) {
                var faces = service.faces(new Pole(original.id(), original.name(), original.anchor(), preview.box(), preview.layout()));
                for (int i = 0; i < model.heads().size(); i++) model.heads().get(i).show(faces.get(i));
            } else {
                Aspect aspect = switch ((int) (seconds % 12)) {
                    case 0, 1, 2, 3 -> Aspect.GREEN;
                    case 4, 5 -> Aspect.AMBER;
                    default -> Aspect.RED;
                };
                for (HeadDisplay head : model.heads()) {
                    if (head.kind.pedestrian()) {
                        Aspect walk = seconds % 12 < 4 ? Aspect.WALK : seconds % 12 < 7 ? Aspect.FLASH_STOP : Aspect.RED;
                        head.show(new SignalCycle.Face(walk, now / 500_000_000L % 2 == 0,
                            walk == Aspect.RED ? -1 : (int) (7 - seconds % 12)));
                    } else if (head.kind == Kind.BEACON) {
                        head.show(new SignalCycle.Face(Aspect.FLASH_AMBER, now / 500_000_000L % 2 == 0, -1));
                    } else head.show(new SignalCycle.Face(aspect, true, -1));
                }
            }
        }
        for (DesignPreview preview : List.copyOf(designPreviews.values())) {
            Player viewer = preview.model().viewer();
            if (!viewer.isOnline() || viewer.isDead() || !viewer.getWorld().getUID().equals(preview.model().anchor().world())) {
                clearDesignPreview(viewer);
            }
        }
    }

    void designPreview(Player player, Anchor anchor, Layout layout, UUID replaced) {
        World world = player.getWorld();
        if (!world.getUID().equals(anchor.world()) || !world.isChunkLoaded(chunk(anchor.x()), chunk(anchor.z()))) {
            clearDesignPreview(player);
            return;
        }
        clearPreview(player);
        UUID viewer = player.getUniqueId();
        DesignPreview previous = designPreviews.get(viewer);
        boolean addition = isHeadAddition(layout, replaced);
        Style style = pack.hasPack(player) ? Style.PACKED : Style.FALLBACK;
        if (previous != null && previous.model().style() == style && previous.addition() == addition
            && Objects.equals(previous.replaced(), replaced)) {
            if (Objects.equals(previous.layout(), layout) && previous.model().anchor().equals(anchor)) return;
            DesignPreview moved = null;
            if (addition && previous.model().anchor().equals(anchor)) {
                moved = moveDesignHead(previous, layout, anchor);
            } else if (!addition && Objects.equals(previous.layout(), layout)) {
                moved = moveDesignPreview(previous, world, anchor);
            }
            if (moved != null) {
                designPreviews.put(viewer, moved);
                return;
            }
        }
        clearDesignPreview(player);
        var position = new Location(world, anchor.x(), anchor.y(), anchor.z());
        var render = new Rendered(anchor, player, style);
        Matrix4f root = designFrame(anchor, layout);
        try {
            if (layout == null) buildCabinet(render, position, root);
            else if (addition) showHead(render, position, root, layout.heads().getLast(), true);
            else buildSignal(render, position, root, layout, false);
            for (HeadDisplay head : render.heads()) {
                Aspect aspect = head.kind.pedestrian() ? Aspect.WALK
                    : head.kind == Kind.BEACON ? Aspect.FLASH_AMBER : Aspect.GREEN;
                head.show(new SignalCycle.Face(aspect, true, -1));
            }
            List<MovingPart> parts = addition ? List.of() : movingParts(root, render.entities());
            exposeCommon(render, player);
            syncMaterials(render, player);
            Rendered original = visible.get(replaced);
            if (original != null && !addition) hideDesignOriginal(original, player);
            designPreviews.put(viewer, new DesignPreview(render, replaced, layout, parts, addition));
        } catch (RuntimeException error) {
            render.remove();
            throw error;
        }
    }

    private boolean isHeadAddition(Layout layout, UUID replaced) {
        if (layout == null || replaced == null) return false;
        Pole pole = service.pole(replaced);
        if (pole == null) return false;
        Layout original = pole.layout();
        return original.support() == layout.support() && original.height() == layout.height()
            && original.span() == layout.span() && original.yaw() == layout.yaw()
            && original.heads().size() + 1 == layout.heads().size()
            && original.heads().equals(layout.heads().subList(0, original.heads().size()));
    }

    private static DesignPreview moveDesignHead(DesignPreview preview, Layout layout, Anchor anchor) {
        Head pose = layout.heads().getLast();
        HeadMotion motion = preview.model().heads().getFirst().motion;
        if (motion.pose.kind() != pose.kind()) return null;
        Matrix4f frame = designFrame(anchor, layout).mul(headPose(pose));
        Quaternionf rotation = frame.getNormalizedRotation(new Quaternionf());
        for (MovingPart part : motion.parts) part.move(frame, rotation);
        motion.pose = pose;
        return new DesignPreview(preview.model(), preview.replaced(), layout, preview.parts(), true);
    }

    private static DesignPreview moveDesignPreview(DesignPreview preview, World world, Anchor anchor) {
        Rendered original = preview.model();
        Anchor old = original.anchor();
        if (!old.world().equals(anchor.world())) return null;
        if (old.x() != anchor.x() || old.y() != anchor.y() || old.z() != anchor.z()) {
            var position = new Location(world, anchor.x(), anchor.y(), anchor.z());
            for (Entity entity : original.entities()) {
                if (!entity.teleport(position)) return null;
            }
        }
        if (old.yaw() != anchor.yaw()) {
            Matrix4f frame = designFrame(anchor, preview.layout());
            Quaternionf rotation = frame.getNormalizedRotation(new Quaternionf());
            for (MovingPart part : preview.parts()) part.move(frame, rotation);
        }
        var moved = new Rendered(anchor, original.entities(), original.heads(), original.viewer(), original.fallback(),
            original.packed(), original.style(), original.detail());
        return new DesignPreview(moved, preview.replaced(), preview.layout(), preview.parts(), false);
    }

    private static Matrix4f designFrame(Anchor anchor, Layout layout) {
        return new Matrix4f().rotateY(angle(anchor.yaw() + (layout == null ? 0 : layout.yaw())));
    }

    void clearDesignPreview(Player player) {
        DesignPreview preview = designPreviews.remove(player.getUniqueId());
        if (preview == null) return;
        preview.model().remove();
        Rendered original = visible.get(preview.replaced());
        if (original != null && !preview.addition() && player.isOnline()) {
            exposeCommon(original, player);
            syncMaterials(original, player);
        }
    }

    private void hideDesignOriginal(Rendered original, Player player) {
        // Keep the interaction hitbox visible to its client so clicking the preview still hits the pole.
        original.entities().stream().filter(Display.class::isInstance).forEach(entity -> player.hideEntity(plugin, entity));
    }

    void preview(Player player, Anchor anchor, Layout layout, UUID replaced, UUID box, Component hint) {
        clearDesignPreview(player);
        clearPreview(player);
        World world = player.getWorld();
        if (!world.isChunkLoaded(chunk(anchor.x()), chunk(anchor.z()))) throw new IllegalArgumentException("The placement chunk is unloaded.");
        Location position = new Location(world, anchor.x(), anchor.y(), anchor.z());
        Rendered rendered = new Rendered(anchor, player, previewStyle());
        Matrix4f root = new Matrix4f().rotateY(angle(anchor.yaw() + (layout == null ? 0 : layout.yaw())));
        Map<UUID, Integer> hits = new HashMap<>();
        try {
            if (layout == null) buildCabinet(rendered, position, root);
            else {
                buildSignal(rendered, position, root, layout, true);
                for (int i = 0; i < layout.heads().size(); i++) {
                    Head head = layout.heads().get(i);
                    HeadBounds bounds = headBounds(position, new Matrix4f(root).mul(headPose(head)), head.kind());
                    Interaction target = previewTarget(rendered, bounds.base(), bounds.width(), bounds.height());
                    rendered.heads().get(i).motion.target = target;
                    hits.put(target.getUniqueId(), i);
                }
            }
            Interaction setup = layout == null ? previewTarget(rendered, position, 1.0f, 1.4f)
                : layout.support() == Support.WALL ? null : previewTarget(rendered, position, .7f, 1.45f);
            Rendered original = visible.get(replaced);
            if (original != null) original.entities().forEach(entity -> player.hideEntity(plugin, entity));
            exposeCommon(rendered, player);
            syncMaterials(rendered, player);
            previews.put(player.getUniqueId(), new Preview(rendered, replaced, layout, box, hits,
                setup == null ? null : setup.getUniqueId(), root, new PreviewSession(hint)));
            player.sendActionBar(hint);
        } catch (RuntimeException error) {
            rendered.remove();
            throw error;
        }
    }

    private Interaction previewTarget(Rendered rendered, Location location, float width, float height) {
        Interaction hit = location.getWorld().spawn(location, Interaction.class, entity -> {
            rendered.visibility(entity);
            entity.setInteractionWidth(width);
            entity.setInteractionHeight(height);
            entity.setResponsive(true);
        });
        rendered.entities().add(hit);
        return hit;
    }

    boolean isPreviewing(Player player) { return previews.containsKey(player.getUniqueId()); }

    private static boolean previewAvailable(Preview preview, long now) {
        Player viewer = preview.model().viewer();
        Anchor anchor = preview.model().anchor();
        return viewer.isOnline() && viewer.getWorld().getUID().equals(anchor.world())
            && now - preview.session().lastActivity <= PREVIEW_IDLE_NANOS
            && viewer.getLocation().distanceSquared(new Location(viewer.getWorld(), anchor.x(), anchor.y(), anchor.z())) <= 1600;
    }

    void setPreviewHint(Player player, Component hint) {
        Preview preview = previews.get(player.getUniqueId());
        long now = System.nanoTime();
        if (preview == null || !previewAvailable(preview, now)) return;
        preview.session().activeHint = hint;
        preview.session().lastActivity = now;
        player.sendActionBar(preview.session().hint());
    }

    boolean movePreviewHead(Player player, int index, Head pose) {
        Preview preview = previews.get(player.getUniqueId());
        long now = System.nanoTime();
        if (preview == null || !previewAvailable(preview, now) || index < 0 || index >= preview.model().heads().size()) return false;
        HeadMotion motion = preview.model().heads().get(index).motion;
        if (motion == null || !motion.target.isValid() || !motion.pose.id().equals(pose.id())
            || motion.pose.kind() != pose.kind() || !motion.pose.group().equals(pose.group())) return false;
        if (!motion.pose.equals(pose)) {
            Anchor anchor = preview.model().anchor();
            World world = player.getWorld();
            Matrix4f frame = new Matrix4f(preview.frame()).mul(headPose(pose));
            HeadBounds bounds = headBounds(new Location(world, anchor.x(), anchor.y(), anchor.z()), frame, pose.kind());
            Location base = bounds.base();
            if (!world.isChunkLoaded(chunk(base.getX()), chunk(base.getZ()))) return false;
            if (!base.equals(motion.target.getLocation()) && !motion.target.teleport(base)) return false;
            motion.target.setInteractionWidth(bounds.width());
            motion.target.setInteractionHeight(bounds.height());
            Quaternionf rotation = frame.getNormalizedRotation(new Quaternionf());
            for (MovingPart part : motion.parts) part.move(frame, rotation);
            motion.pose = pose;
        }
        preview.session().lastActivity = now;
        return true;
    }

    private static HeadBounds headBounds(Location position, Matrix4f frame, Kind kind) {
        float width = .68f;
        float height = kind.pedestrian() ? .84f : 1.18f;
        Vector3f center = frame.transformPosition(new Vector3f(0, height * .5f - .45f, 0));
        float boundsX = width * (Math.abs(frame.m00()) + Math.abs(frame.m20())) + height * Math.abs(frame.m10());
        float boundsY = width * (Math.abs(frame.m01()) + Math.abs(frame.m21())) + height * Math.abs(frame.m11());
        float boundsZ = width * (Math.abs(frame.m02()) + Math.abs(frame.m22())) + height * Math.abs(frame.m12());
        return new HeadBounds(position.clone().add(center.x, center.y - boundsY * .5f, center.z), Math.max(boundsX, boundsZ), boundsY);
    }

    boolean previewSetup(Player player, Entity entity) {
        Preview preview = previews.get(player.getUniqueId());
        return preview != null && entity.getUniqueId().equals(preview.setupTarget());
    }

    Integer previewHead(Player player, Entity entity) {
        Preview preview = previews.get(player.getUniqueId());
        return preview == null ? null : preview.hitTargets().get(entity.getUniqueId());
    }

    void clearPreview(Player player) {
        Preview preview = previews.remove(player.getUniqueId());
        if (preview == null) return;
        preview.model().remove();
        Rendered original = visible.get(preview.replaced());
        if (original != null && player.isOnline()) {
            exposeCommon(original, player);
            syncMaterials(original, player);
        }
    }

    @EventHandler
    public void onWorldChanged(PlayerChangedWorldEvent event) {
        clearDesignPreview(event.getPlayer());
        updateStyle(event.getFrom());
        refreshVisibility(event.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        refreshVisibility(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        World world = event.getPlayer().getWorld();
        plugin.getServer().getScheduler().runTask(plugin, () -> updateStyle(world));
    }

    void refreshVisibility(Player player) {
        updateStyle(player.getWorld());
        Preview preview = previews.get(player.getUniqueId());
        DesignPreview design = designPreviews.get(player.getUniqueId());
        if (preview != null) syncMaterials(preview.model(), player);
        if (design != null) syncMaterials(design.model(), player);
        for (var entry : visible.entrySet()) {
            if (!entry.getValue().anchor().world().equals(player.getWorld().getUID())) continue;
            if (preview != null && entry.getKey().equals(preview.replaced())) continue;
            if (design != null && !design.addition() && entry.getKey().equals(design.replaced())) continue;
            syncMaterials(entry.getValue(), player);
        }
    }

    private Style previewStyle() { return pack.active() ? Style.BOTH : Style.FALLBACK; }

    private Style styleFor(World world) {
        if (!pack.active()) return Style.FALLBACK;
        boolean fallback = false;
        boolean packed = false;
        for (Player player : world.getPlayers()) {
            if (pack.hasPack(player)) packed = true;
            else fallback = true;
        }
        return fallback ? packed ? Style.BOTH : Style.FALLBACK : Style.PACKED;
    }

    private void updateStyle(World world) {
        Style style = styleFor(world);
        UUID id = world.getUID();
        if (worldStyles.put(id, style) == style) return;
        visible.forEach((placement, rendered) -> {
            if (rendered.anchor().world().equals(id) && rendered.style() != style) styleRefreshes.add(placement);
        });
    }

    private void queueSupportDetailChanges() {
        var cameras = new HashMap<UUID, List<Location>>();
        for (var entry : visible.entrySet()) {
            UUID id = entry.getKey();
            Rendered rendered = entry.getValue();
            if (rendered.style() != Style.PACKED || styleRefreshes.contains(id)) continue;
            Pole pole = service.pole(id);
            if (pole == null || pole.layout().support() == Support.WALL) continue;
            List<Location> positions = cameras.computeIfAbsent(rendered.anchor().world(), worldId -> {
                World world = Bukkit.getWorld(worldId);
                return world == null ? List.of() : world.getPlayers().stream().map(Player::getEyeLocation).toList();
            });
            if (rendered.detail() != supportDetail(pole.anchor(), pole.layout(), positions, rendered.detail())) {
                styleRefreshes.add(id);
            }
        }
    }

    private Detail supportDetail(World world, Anchor anchor, Layout layout, Detail previous) {
        if (!lodEnabled || layout == null || layout.support() == Support.WALL) return Detail.FULL;
        return supportDetail(anchor, layout, world.getPlayers().stream().map(Player::getEyeLocation).toList(), previous);
    }

    private Detail supportDetail(Anchor anchor, Layout layout, List<Location> viewers, Detail previous) {
        double angle = Math.toRadians(anchor.yaw() + layout.yaw());
        double cos = Math.cos(angle), sin = Math.sin(angle);
        double alongX = cos * layout.support().direction();
        double alongZ = -sin * layout.support().direction();
        double span = layout.support().overhead() ? layout.span() : 0;
        double full = previous == Detail.FULL ? compactDistance : compactDistance - DETAIL_HYSTERESIS;
        double distant = previous == Detail.DISTANT ? distantDistance - DETAIL_HYSTERESIS : distantDistance;
        double closest = Double.POSITIVE_INFINITY;
        for (Location viewer : viewers) {
            double x = viewer.getX() - anchor.x(), z = viewer.getZ() - anchor.z();
            double along = Math.clamp(x * alongX + z * alongZ, 0, span);
            double dx = x - along * alongX, dz = z - along * alongZ;
            double y = viewer.getY() - anchor.y();
            double dy = y - Math.clamp(y, 0, layout.height() + .2);
            closest = Math.min(closest, dx * dx + dy * dy + dz * dz);
            if (closest <= full * full) return Detail.FULL;
            for (Head head : layout.heads()) {
                double hx = x - (head.x() * cos + head.z() * sin);
                double hy = y - head.y();
                double hz = z - (head.z() * cos - head.x() * sin);
                closest = Math.min(closest, hx * hx + hy * hy + hz * hz);
            }
            if (closest <= full * full) return Detail.FULL;
        }
        return distantEnabled && closest > distant * distant ? Detail.DISTANT : Detail.COMPACT;
    }

    private void changeCompactDetail(UUID id, Rendered rendered, Support support, Detail detail) {
        // The compact variants share transforms and hit targets, so no entities need to be removed.
        ItemDisplay assembly = (ItemDisplay) rendered.packed().iterator().next();
        assembly.setItemStack(item(compactSupportPath(support, detail)));
        for (HeadDisplay head : rendered.heads()) {
            head.combinedStates = combinedStates(head, detail);
            head.combined.setItemStack(head.combinedStates[head.combinedMask]);
        }
        visible.put(id, rendered.withDetail(detail));
    }

    private void syncMaterials(Rendered model, Player player) {
        boolean custom = model.style().packed && pack.hasPack(player);
        for (Entity entity : model.fallback()) setVisible(player, entity, !custom);
        for (Entity entity : model.packed()) setVisible(player, entity, custom);
    }

    private void exposeCommon(Rendered model, Player player) {
        for (Entity entity : model.entities()) {
            if (!model.fallback().contains(entity) && !model.packed().contains(entity)) player.showEntity(plugin, entity);
        }
    }

    private void setVisible(Player player, Entity entity, boolean visible) {
        if (visible) player.showEntity(plugin, entity);
        else player.hideEntity(plugin, entity);
    }

    void sampleFaultInputs() {
        for (Box box : service.boxes()) {
            if (!box.plan().redstoneFault() || !visible.containsKey(box.id())) continue;
            Anchor anchor = box.anchor();
            World world = Bukkit.getWorld(anchor.world());
            if (world == null || !world.isChunkLoaded(chunk(anchor.x()), chunk(anchor.z()))) continue;
            var base = new Location(world, anchor.x(), anchor.y() - 1, anchor.z()).getBlock();
            var cabinet = base.getRelative(org.bukkit.block.BlockFace.UP);
            service.powerFault(box.id(), base.getBlockPower() > 0 || cabinet.getBlockPower() > 0);
        }
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) {
        var chunk = event.getChunk();
        for (UUID id : placementsByChunk.getOrDefault(new ChunkKey(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()), Set.of())) {
            refresh(id);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkUnload(ChunkUnloadEvent event) {
        var chunk = event.getChunk();
        for (Preview preview : List.copyOf(previews.values())) {
            if (inside(preview.model().anchor(), chunk.getWorld(), chunk.getX(), chunk.getZ())) clearPreview(preview.model().viewer());
        }
        for (DesignPreview preview : List.copyOf(designPreviews.values())) {
            if (inside(preview.model().anchor(), chunk.getWorld(), chunk.getX(), chunk.getZ())) clearDesignPreview(preview.model().viewer());
        }
        for (UUID id : placementsByChunk.getOrDefault(new ChunkKey(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()), Set.of())) {
            styleRefreshes.remove(id);
            Rendered rendered = visible.remove(id);
            if (rendered != null) rendered.remove();
        }
    }

    private void show(UUID id, Anchor anchor, Layout layout, Detail previous) {
        if (visible.containsKey(id)) return;
        World world = Bukkit.getWorld(anchor.world());
        if (world == null || !world.isChunkLoaded(chunk(anchor.x()), chunk(anchor.z()))) return;
        Location location = new Location(world, anchor.x(), anchor.y(), anchor.z());
        Style style = worldStyles.computeIfAbsent(anchor.world(), ignored -> styleFor(world));
        Detail detail = style == Style.PACKED ? supportDetail(world, anchor, layout, previous) : Detail.FULL;
        Rendered rendered = new Rendered(anchor, null, style, detail);
        Matrix4f root = new Matrix4f().rotateY(angle(anchor.yaw() + (layout == null ? 0 : layout.yaw())));
        try {
            if (layout == null) {
                buildCabinet(rendered, location, root);
            } else {
                buildSignal(rendered, location, root, layout, false);
                Pole pole = service.pole(id);
                if (pole != null) showFaces(rendered, pole);
            }
            rendered.entities().add(world.spawn(location, Interaction.class, hit -> {
                rendered.visibility(hit);
                hit.setInteractionWidth(layout == null ? 1.0f : 0.7f);
                hit.setInteractionHeight(layout == null ? 1.4f : 1.7f);
                hit.setResponsive(true);
                hit.getPersistentDataContainer().set(marker, PersistentDataType.STRING, id.toString());
            }));
            if (layout != null) {
                layout.heads().stream().filter(head -> head.kind().pedestrian()).findFirst().ifPresent(head ->
                    crossingButton(rendered, location, root, layout.support(), head, id));
            }
            visible.put(id, rendered);
            for (Player player : world.getPlayers()) {
                Preview preview = previews.get(player.getUniqueId());
                DesignPreview design = designPreviews.get(player.getUniqueId());
                if (preview != null && id.equals(preview.replaced())) {
                    rendered.entities().forEach(entity -> player.hideEntity(plugin, entity));
                } else if (design != null && !design.addition() && id.equals(design.replaced())) {
                    hideDesignOriginal(rendered, player);
                } else syncMaterials(rendered, player);
            }
        } catch (RuntimeException error) {
            rendered.remove();
            throw error;
        }
    }

    private void showFaces(Rendered rendered, Pole pole) {
        var heads = rendered.heads();
        if (heads.isEmpty()) return;
        var state = service.faces(pole);
        for (int i = 0; i < heads.size(); i++) heads.get(i).show(state.get(i));
    }

    private void buildSignal(Rendered rendered, Location location, Matrix4f root, Layout layout, boolean movable) {
        support(rendered, location, root, layout);
        layout.heads().stream().filter(head -> head.kind().pedestrian()).findFirst().ifPresent(head ->
            parts(rendered, location, buttonFrame(root, head), models.getAsJsonArray("button")));
        for (Head head : layout.heads()) showHead(rendered, location, root, head, movable);
    }

    private static Matrix4f buttonFrame(Matrix4f root, Head head) {
        return new Matrix4f(root).rotateY(angle(head.yaw()));
    }

    private void crossingButton(Rendered rendered, Location base, Matrix4f root, Support support, Head head, UUID id) {
        // Keep the click target in front of the upright's physical collision volume.
        float depth = support == Support.WALL ? .18f : .54f;
        Vector3f point = buttonFrame(root, head).transformPosition(new Vector3f(0, .82f, depth));
        Location location = base.clone().add(point.x, point.y, point.z);
        rendered.entities().add(location.getWorld().spawn(location, Interaction.class, hit -> {
            rendered.visibility(hit);
            hit.setInteractionWidth(.40f);
            hit.setInteractionHeight(.40f);
            hit.setResponsive(true);
            hit.getPersistentDataContainer().set(marker, PersistentDataType.STRING, id.toString());
            hit.getPersistentDataContainer().set(crossingButton, PersistentDataType.BYTE, (byte) 1);
        }));
    }

    private void buildCabinet(Rendered target, Location position, Matrix4f root) {
        int start = target.entities().size();
        if (target.style().fallback) parts(target, position, root, models.getAsJsonArray("cabinet"));
        packedSupport(target, position, root, start, "cabinet");
    }

    private void support(Rendered target, Location position, Matrix4f root, Layout layout) {
        if (target.compactSupport()) {
            packedCompactSupport(target, position, root, layout);
            return;
        }
        double height = layout.height();
        double span = layout.span();
        if (layout.support() == Support.WALL) {
            wallSupport(target, position, root, layout);
            return;
        }
        var clamps = new HashSet<ClampLocation>();
        if (layout.support() == Support.POST) {
            mast(target, position, root, height, POST_DIAMETER, true);
            for (Head head : layout.heads()) attachToShaft(target, position, root, head, 0, height, POST_DIAMETER, clamps);
            return;
        }
        double direction = layout.support().direction();
        double end = direction * span;
        boolean portal = layout.support() == Support.PORTAL || layout.support() == Support.PORTAL_LEFT;
        double shaftHeight;
        double shaftDiameter;
        double beamStart;
        double beamDiameter;
        TubeProfile beamProfile;
        if (portal) {
            shaftHeight = height + .19;
            shaftDiameter = PORTAL_DIAMETER;
            beamStart = 0;
            beamDiameter = PORTAL_BEAM_DIAMETER;
            beamProfile = TubeProfile.STRAIGHT;
            for (double x : new double[]{0, end}) {
                mast(target, position, new Matrix4f(root).translate((float) x, 0, 0), shaftHeight, shaftDiameter, true);
                shaftClamp(target, position, root, x, height, shaftHeight, shaftDiameter, clamps);
            }
        } else {
            beamStart = mastBendRadius(layout);
            shaftHeight = height - beamStart;
            shaftDiameter = .24 * beamStart / TubeProfile.SHAFT.tipRatio;
            beamDiameter = .19 * beamStart;
            beamProfile = TubeProfile.ARM;
            mast(target, position, root, shaftHeight, shaftDiameter, false);
            elbow(target, position, root, shaftHeight, beamStart, direction);
        }
        Vector3f start = local(direction * beamStart, height, 0);
        Vector3f tip = local(end, height, 0);
        tube(target, position, root, start, tip, beamDiameter, beamProfile);
        if (!portal) cap(target, position, tubeFrame(root, start, tip).translate(0, start.distance(tip), 0),
            beamProfile.diameterAt(beamDiameter, 1));
        for (Head head : layout.heads()) {
            Matrix4f pose = headPose(head);
            double[] mountingHeights = mountHeights(head);
            Vector3f rear = rearMount(pose, mountingHeights[1]);
            double along = rear.x * direction;
            if (along >= beamStart + .07 && along <= span - .07 && Math.abs(rear.z) <= .70
                && rear.y >= height - 1.4 && rear.y <= height + .045) {
                Vector3f beam = local(rear.x, height, 0);
                double fraction = (along - beamStart) / (span - beamStart);
                if (clamps.add(clampLocation(rear.x, height))) {
                    Matrix4f frame = tubeFrame(root, beam, local(rear.x + direction, height, 0));
                    clamp(target, position, frame, beamProfile.diameterAt(beamDiameter, fraction));
                }
                tube(target, position, root, beam, rear, .067, TubeProfile.STRAIGHT);
                tube(target, position, root, rear, rearMount(pose, mountingHeights[0]), .052, TubeProfile.STRAIGHT);
            } else {
                double upright = portal && Math.abs(head.x() - end) < Math.abs(head.x()) ? end : 0;
                attachToShaft(target, position, root, head, upright, shaftHeight, shaftDiameter, clamps);
            }
        }
    }

    private void packedCompactSupport(Rendered target, Location position, Matrix4f root, Layout layout) {
        Support support = layout.support();
        String path = compactSupportPath(support, target.detail());
        if (!support.overhead()) {
            packedItem(target, position, new Matrix4f(root).scale(10, (float) (10 * layout.height() / 4.95), 10),
                path);
            return;
        }
        var frame = new Matrix4f(root);
        if (support.direction() < 0) frame.rotateY((float) Math.PI);
        frame.scale((float) (10 * layout.span() / 8.8), (float) (10 * layout.height() / 6), 10);
        packedItem(target, position, frame, path);
    }

    private static String compactSupportPath(Support support, Detail detail) {
        return detail.prefix + "assembly/" + switch (support) {
            case MAST, MAST_LEFT -> "mast";
            case PORTAL, PORTAL_LEFT -> "portal";
            case POST, WALL -> "post";
        };
    }

    static double mastBendRadius(Layout layout) {
        return Math.min(1.28, Math.min(layout.span() * .42, layout.height() * .34));
    }

    private void mast(Rendered target, Location position, Matrix4f root, double height, double diameter, boolean capped) {
        footing(target, position, root, diameter);
        tube(target, position, root, local(0, .24 * diameter, 0), local(0, height, 0), diameter, TubeProfile.SHAFT);
        double y = Math.min(.72, height * .44);
        double radius = shaftDiameterAt(diameter, height, y) / 2;
        int start = target.entities().size();
        if (target.style().fallback) {
            part(target, position, root, -.23 * diameter, y - .39 * diameter, radius - .003,
                .46 * diameter, .78 * diameter, .041 * diameter, MATERIALS.get("trim"));
        }
        packedSupport(target, position, new Matrix4f(root).translate(0, (float) y, (float) radius).scale((float) diameter),
            start, "mast_hatch");
        if (capped) cap(target, position, new Matrix4f(root).translate(0, (float) height, 0),
            TubeProfile.SHAFT.diameterAt(diameter, 1));
    }

    private void attachToShaft(Rendered target, Location position, Matrix4f root, Head head, double x, double height,
                               double diameter, Set<ClampLocation> clamps) {
        Matrix4f pose = headPose(head);
        double[] heights = mountHeights(head);
        for (double y : heights) {
            Vector3f rear = rearMount(pose, y);
            if (rear.y < .18 || rear.y > height || Math.hypot(rear.x - x, rear.z) > .78) continue;
            shaftClamp(target, position, root, x, rear.y, height, diameter, clamps);
            double radius = shaftDiameterAt(diameter, height, rear.y) / 2;
            if (Math.hypot(rear.x - x, rear.z) > radius + .015) {
                tube(target, position, root, local(x, rear.y, 0), rear, .052, TubeProfile.STRAIGHT);
            }
        }
    }

    private void shaftClamp(Rendered target, Location position, Matrix4f root, double x, double y, double height,
                            double diameter, Set<ClampLocation> clamps) {
        if (clamps.add(clampLocation(x, y))) {
            clamp(target, position, new Matrix4f(root).translate((float) x, (float) y, 0), shaftDiameterAt(diameter, height, y));
        }
    }

    private static ClampLocation clampLocation(double x, double y) {
        return new ClampLocation(Math.round(x * 128), Math.round(y * 128));
    }

    private static double shaftDiameterAt(double diameter, double height, double y) {
        double foot = .24 * diameter;
        double fraction = Math.clamp((y - foot) / (height - foot), 0, 1);
        return TubeProfile.SHAFT.diameterAt(diameter, fraction);
    }

    private void wallSupport(Rendered target, Location position, Matrix4f root, Layout layout) {
        double height = layout.height();
        int start = target.entities().size();
        if (target.style().fallback) {
            part(target, position, root, -.13, height - .50, -.43, .26, 1, .045, MATERIALS.get("trim"));
        }
        packedSupport(target, position, new Matrix4f(root).translate(0, (float) height, -.43f).scale(1, 1.25f, 1), start, "wall_bracket");
        for (Head head : layout.heads()) {
            Matrix4f pose = headPose(head);
            for (double y : mountHeights(head)) {
                Vector3f rear = rearMount(pose, y);
                if (Math.abs(rear.x) <= .75 && Math.abs(rear.y - height) <= .66 && rear.z >= -.4 && rear.z <= .70) {
                    tube(target, position, root, local(0, Math.clamp(rear.y, height - .44, height + .44), -.397),
                        rear, .060, TubeProfile.STRAIGHT);
                }
            }
        }
    }

    private double[] mountHeights(Head head) {
        JsonArray lamps = models.getAsJsonObject("heads").getAsJsonObject(head.kind().name()).getAsJsonArray("lamps");
        double first = lamps.get(0).getAsJsonObject().get("y").getAsDouble();
        double last = lamps.get(lamps.size() - 1).getAsJsonObject().get("y").getAsDouble();
        double spacing = lamps.size() == 1 ? .385 : Math.abs(first - lamps.get(1).getAsJsonObject().get("y").getAsDouble());
        return new double[]{Math.min(first, last) - spacing * .5 + .118, Math.max(first, last) + spacing * .5 - .112};
    }

    private static Matrix4f headPose(Head head) {
        return new Matrix4f().translate((float) head.x(), (float) head.y(), (float) head.z())
            .rotateY(angle(head.yaw())).rotateX(angle(head.pitch())).rotateZ(angle(head.roll()));
    }

    private static Vector3f rearMount(Matrix4f pose, double height) {
        return pose.transformPosition(local(0, height, -.374));
    }

    private void elbow(Rendered target, Location position, Matrix4f root, double bottom, double radius, double direction) {
        int start = target.entities().size();
        if (target.style().fallback) {
            for (int i = 0; i < 8; i++) {
                double from = i / 8.0 * Math.PI / 2;
                double to = (i + 1) / 8.0 * Math.PI / 2;
                bareTube(target, position, root, direction * radius * (1 - Math.cos(from)), bottom + radius * Math.sin(from),
                    direction * radius * (1 - Math.cos(to)), bottom + radius * Math.sin(to), radius * (.24 - .05 * i / 8));
            }
        }
        var frame = new Matrix4f(root).translate(0, (float) bottom, 0).scale((float) radius);
        if (direction < 0) frame.rotateY((float) Math.PI);
        packedSupport(target, position, frame, start, "mast_elbow");
    }

    private void footing(Rendered target, Location position, Matrix4f root, double diameter) {
        int start = target.entities().size();
        if (target.style().fallback) {
            part(target, position, root, -.91 * diameter, 0, -.91 * diameter, 1.82 * diameter, .15 * diameter, 1.82 * diameter, MATERIALS.get("base"));
            part(target, position, root, -.825 * diameter, .15 * diameter, -.825 * diameter,
                1.65 * diameter, .10 * diameter, 1.65 * diameter, MATERIALS.get("metal"));
            for (double x : new double[]{-.68, .50}) for (double z : new double[]{-.68, .50}) {
                part(target, position, root, x * diameter, .25 * diameter, z * diameter,
                    .18 * diameter, .13 * diameter, .18 * diameter, MATERIALS.get("trim"));
            }
        }
        packedSupport(target, position, new Matrix4f(root).scale((float) diameter), start, "mast_base");
    }

    private void clamp(Rendered target, Location position, Matrix4f frame, double diameter) {
        int start = target.entities().size();
        if (target.style().fallback) {
            part(target, position, frame, -.54 * diameter, -.145 * diameter, -.47 * diameter,
                1.08 * diameter, .29 * diameter, .94 * diameter, MATERIALS.get("trim"));
        }
        packedSupport(target, position, new Matrix4f(frame).scale((float) diameter), start, "mast_clamp");
    }

    private void cap(Rendered target, Location position, Matrix4f frame, double diameter) {
        int start = target.entities().size();
        if (target.style().fallback) {
            part(target, position, frame, -.49 * diameter, 0, -.44 * diameter,
                .98 * diameter, .065 * diameter, .88 * diameter, MATERIALS.get("trim"));
        }
        packedSupport(target, position, new Matrix4f(frame).scale((float) diameter), start, "mast_cap");
    }

    private void packedSupport(Rendered target, Location position, Matrix4f frame, int fallbackStart, String name) {
        target.fallback().addAll(target.entities().subList(fallbackStart, target.entities().size()));
        if (target.style().packed) packedItem(target, position, frame, name);
    }

    private static Vector3f local(double x, double y, double z) {
        return new Vector3f((float) x, (float) y, (float) z);
    }

    private static Matrix4f tubeFrame(Matrix4f root, Vector3f from, Vector3f to) {
        Vector3f direction = new Vector3f(to).sub(from).normalize();
        return new Matrix4f(root).translate(from).rotate(new Quaternionf().rotationTo(0, 1, 0, direction.x, direction.y, direction.z));
    }

    private void tube(Rendered target, Location position, Matrix4f root, Vector3f from, Vector3f to,
                      double diameter, TubeProfile profile) {
        double length = from.distance(to);
        if (length <= .002) return;
        int start = target.entities().size();
        Matrix4f frame = tubeFrame(root, from, to);
        if (target.style().fallback) {
            int sections = profile == TubeProfile.STRAIGHT ? 1 : 5;
            for (int section = 0; section < sections; section++) {
                double offset = (double) section / sections;
                bareTube(target, position, frame, 0, length * offset, 0, length * (section + 1) / sections,
                    profile.diameterAt(diameter, offset));
            }
        }
        packedSupport(target, position, new Matrix4f(frame).translate(0, (float) length / 2, 0)
            .scale((float) diameter, (float) (length + .002), (float) diameter), start, profile.model);
    }

    private static void bareTube(Rendered target, Location position, Matrix4f root, double x, double y,
                                 double endX, double endY, double diameter) {
        double length = Math.hypot(endX - x, endY - y);
        Matrix4f frame = tubeFrame(root, local(x, y, 0), local(endX, endY, 0));
        double half = diameter / 2;
        double flat = diameter * .384;
        part(target, position, frame, -half, -.006, -flat, diameter, length + .012, flat * 2, MATERIALS.get("metal"));
        part(target, position, frame, -flat, -.006, -half, flat * 2, length + .012, half - flat, MATERIALS.get("metal"));
        part(target, position, frame, -flat, -.006, flat, flat * 2, length + .012, half - flat, MATERIALS.get("metal"));
    }

    private void showHead(Rendered target, Location position, Matrix4f root, Head head, boolean movable) {
        Matrix4f frame = new Matrix4f(root).mul(headPose(head));
        JsonObject model = models.getAsJsonObject("heads").getAsJsonObject(head.kind().name());
        String kindKey = head.kind().name().toLowerCase(Locale.ROOT);
        int start = target.entities().size();
        HeadDisplay display = new HeadDisplay(head.kind());
        if (target.style().fallback) parts(target, position, frame, model.getAsJsonArray("parts"));
        for (JsonElement raw : model.getAsJsonArray("lamps")) {
            JsonObject lamp = raw.getAsJsonObject();
            String color = lamp.get("color").getAsString();
            display.lamps.add(target.style().fallback
                ? fallbackLamp(target, position, frame, lamp, color)
                : new Lamp(color, List.of(), List.of(), null, null, null));
        }
        target.fallback().addAll(target.entities().subList(start, target.entities().size()));
        if (target.compactSupport()) {
            String prefix = combinedHeadPrefix(head.kind(), target.detail());
            display.combinedStates = combinedStates(display, target.detail());
            display.combined = packedItem(target, position, frame, prefix + "0");
        } else if (target.style().packed) {
            packedItem(target, position, frame, "head/" + kindKey);
            display.lamps.replaceAll(lamp -> {
                String prefix = "lamp/" + kindKey + "_" + lamp.color();
                ItemStack off = item(prefix + "_off");
                return new Lamp(lamp.color(), lamp.lens(), lamp.stencil(), packedItem(target, position, frame, prefix + "_off"),
                    item(prefix + "_on"), off);
            });
        }
        if (!model.get("counter").isJsonNull()) {
            JsonArray counter = model.getAsJsonArray("counter");
            display.counter = label(target, position, frame, value(counter, 0), value(counter, 1), value(counter, 2), .63);
            display.counter.setBrightness(LIT);
        }
        if (movable) {
            display.motion = new HeadMotion(head, frame, target.entities().subList(start, target.entities().size()));
        }
        target.heads().add(display);
    }

    private ItemStack[] combinedStates(HeadDisplay display, Detail detail) {
        String prefix = combinedHeadPrefix(display.kind, detail);
        var states = new ItemStack[1 << display.lamps.size()];
        for (int i = 0; i < states.length; i++) states[i] = item(prefix + i);
        return states;
    }

    private static String combinedHeadPrefix(Kind kind, Detail detail) {
        return detail.prefix + "signal/" + kind.name().toLowerCase(Locale.ROOT) + "_";
    }

    private Lamp fallbackLamp(Rendered target, Location position, Matrix4f frame, JsonObject lamp, String color) {
        var pieces = new ArrayList<BlockDisplay>();
        for (JsonElement rawStrip : lamp.getAsJsonArray("strips")) {
            JsonArray strip = rawStrip.getAsJsonArray();
            pieces.add(part(target, position, frame, value(strip, 0), value(strip, 1), value(strip, 2),
                value(strip, 3), value(strip, 4), value(strip, 5), UNLIT.get(color)));
        }
        List<BlockDisplay> symbol = List.of();
        if (!lamp.get("glyph").isJsonNull()) {
            double x = lamp.get("x").getAsDouble(), y = lamp.get("y").getAsDouble(), z = lamp.get("z").getAsDouble();
            symbol = stencil(target, position, frame, x, y, z + .002, lamp.get("glyph").getAsString());
        }
        return new Lamp(color, pieces, symbol, null, null, null);
    }

    private ItemStack item(String path) {
        return items.computeIfAbsent(path, key -> {
            ItemStack item = ItemStack.of(Material.PAPER);
            item.editMeta(meta -> meta.setItemModel(new NamespacedKey("traffic_lights", "world/" + key)));
            return item;
        });
    }

    private static BlockData blockData(Material material) {
        return BLOCK_DATA.computeIfAbsent(material, Material::createBlockData);
    }

    private ItemDisplay packedItem(Rendered target, Location position, Matrix4f frame, String path) {
        ItemStack item = item(path);
        MeshBounds bounds = target.viewer() == null ? MeshBounds.packed(path) : null;
        ItemDisplay entity = position.getWorld().spawn(position, ItemDisplay.class, display -> {
            target.visibility(display);
            display.setVisibleByDefault(false);
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            display.setItemStack(item);
            // The client adds a half-turn to ItemDisplay models.
            display.setTransformationMatrix(new Matrix4f(frame).rotateY((float) Math.PI));
            if (bounds != null) bounds.cull(display, frame);
        });
        target.entities().add(entity);
        target.packed().add(entity);
        return entity;
    }

    private List<BlockDisplay> stencil(Rendered target, Location position, Matrix4f frame, double x, double y, double z, String glyph) {
        JsonArray rows = models.getAsJsonObject("symbols").getAsJsonArray(glyph);
        if (rows == null) return List.of();
        boolean[][] pixels = new boolean[rows.size()][13];
        for (int row = 0; row < rows.size(); row++) {
            String data = rows.get(row).getAsString();
            int offset = (13 - data.length()) / 2;
            for (int i = 0; i < data.length(); i++) pixels[row][offset + i] = data.charAt(i) == '#';
        }
        double pixel = .014;
        List<BlockDisplay> tiles = new ArrayList<>();
        for (int row = 0; row < pixels.length; row++) {
            for (int column = 0; column < pixels[row].length; column++) {
                if (!pixels[row][column]) continue;
                int end = column + 1;
                while (end < pixels[row].length && pixels[row][end]) end++;
                int bottom = row + 1;
                while (bottom < pixels.length && filled(pixels[bottom], column, end)) bottom++;
                for (int r = row; r < bottom; r++) java.util.Arrays.fill(pixels[r], column, end, false);
                BlockDisplay tile = part(target, position, frame, x + (column - 6.5) * pixel,
                    y + (pixels.length / 2.0 - bottom) * pixel, z, (end - column) * pixel,
                    (bottom - row) * pixel, .004, Material.AIR);
                tile.setBrightness(LIT);
                tiles.add(tile);
            }
        }
        return tiles;
    }

    private static boolean filled(boolean[] row, int from, int end) {
        for (int i = from; i < end; i++) if (!row[i]) return false;
        return true;
    }

    private static TextDisplay label(Rendered target, Location position, Matrix4f root, double x, double y, double z, double scale) {
        var frame = new Matrix4f(root).translate((float) x, (float) (y - .07), (float) z).scale((float) scale);
        TextDisplay label = position.getWorld().spawn(position, TextDisplay.class, entity -> {
            target.visibility(entity);
            entity.setBackgroundColor(Color.fromARGB(0));
            entity.setDefaultBackground(false);
            entity.setTransformationMatrix(frame);
            if (target.viewer() == null) MeshBounds.COUNTDOWN_TEXT.cull(entity, frame);
        });
        target.entities().add(label);
        return label;
    }

    private static void parts(Rendered target, Location position, Matrix4f root, JsonArray parts) {
        for (JsonElement raw : parts) {
            JsonArray part = raw.getAsJsonArray();
            double x = value(part, 0), y = value(part, 1), z = value(part, 2);
            double width = value(part, 3), height = value(part, 4);
            Matrix4f frame = part.size() == 8 ? new Matrix4f(root)
                .translate((float) (x + width / 2), (float) (y + height / 2), (float) z)
                .rotateZ(angle(value(part, 7))).translate((float) -width / 2, (float) -height / 2, 0).translate((float) -x, (float) -y, (float) -z) : root;
            part(target, position, frame, x, y, z, width, height, value(part, 5), MATERIALS.get(part.get(6).getAsString()));
        }
    }

    private static BlockDisplay part(Rendered target, Location position, Matrix4f root, double x, double y, double z,
                                     double width, double height, double depth, Material material) {
        var frame = new Matrix4f(root).translate((float) x, (float) y, (float) z)
            .scale((float) width, (float) height, (float) depth);
        BlockDisplay entity = position.getWorld().spawn(position, BlockDisplay.class, block -> {
            target.visibility(block);
            block.setBlock(blockData(material));
            block.setTransformationMatrix(frame);
            if (target.viewer() == null) MeshBounds.BLOCK.cull(block, frame);
        });
        target.entities().add(entity);
        return entity;
    }

    private static boolean inside(Anchor anchor, World world, int x, int z) {
        return world.getUID().equals(anchor.world()) && chunk(anchor.x()) == x && chunk(anchor.z()) == z;
    }

    private static int chunk(double value) { return Math.floorDiv((int) Math.floor(value), 16); }
    private static float angle(double degrees) { return (float) Math.toRadians(degrees); }
    private static double value(JsonArray values, int index) { return values.get(index).getAsDouble(); }
}
