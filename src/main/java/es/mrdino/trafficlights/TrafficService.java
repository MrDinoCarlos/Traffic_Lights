package es.mrdino.trafficlights;

import static es.mrdino.trafficlights.TrafficModel.*;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;

final class TrafficService {
    static final Gson JSON = new GsonBuilder().setPrettyPrinting().serializeNulls().create();

    private record Data(List<Box> boxes, List<Pole> poles) {}

    private record Junction(double axis, boolean twoRoads, Plan plan) {}

    private static final class PoleFaces {
        final Pole pole;
        final Junction junction;
        final String[] groups;
        List<SignalCycle.Face> faces;

        PoleFaces(Pole pole, Junction junction) {
            this.pole = pole;
            this.junction = junction;
            var heads = pole.layout().heads();
            groups = new String[heads.size()];
            for (int i = 0; i < heads.size(); i++) groups[i] = effectiveGroup(pole, heads.get(i), junction);
            faces = java.util.Collections.nCopies(heads.size(), SignalCycle.Face.DARK);
        }
    }

    private final Path path;
    private final Map<UUID, SignalCycle> cycles = new HashMap<>();
    private final Map<UUID, Junction> junctions = new HashMap<>();
    private final Map<UUID, PoleFaces> poleFaces = new HashMap<>();
    private final Map<UUID, Box> boxes = new LinkedHashMap<>();
    private final Map<UUID, Pole> poles = new LinkedHashMap<>();
    private long tick;
    private BiConsumer<Pole, Pole> poleChange = (before, after) -> {};

    TrafficService(Path path) throws IOException {
        this.path = path;
        if (!Files.exists(path)) return;
        try (var source = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            Data data = Objects.requireNonNull(JSON.fromJson(source, Data.class), "Empty traffic data");
            for (Box box : data.boxes()) {
                if (boxes.putIfAbsent(box.id(), box) != null) throw new IOException("Duplicate controller " + box.id());
                cycles.put(box.id(), new SignalCycle(tick));
            }
            for (Pole pole : data.poles()) {
                if (poles.putIfAbsent(pole.id(), pole) != null || boxes.containsKey(pole.id())) {
                    throw new IOException("Duplicate placement " + pole.id());
                }
                if (pole.box() != null) {
                    Box box = boxes.get(pole.box());
                    if (box == null || !box.anchor().world().equals(pole.anchor().world())) {
                        throw new IOException("Invalid link for " + pole.name());
                    }
                }
            }
            boxes.values().forEach(this::refreshJunction);
        }
    }

    Collection<Box> boxes() { return boxes.values(); }
    Collection<Pole> poles() { return poles.values(); }
    Box box(UUID id) { return boxes.get(id); }
    Pole pole(UUID id) { return poles.get(id); }

    void onPoleChange(BiConsumer<Pole, Pole> listener) {
        poleChange = listener;
    }

    void tick() {
        tick++;
        for (Box box : boxes.values()) cycles.get(box.id()).advance(box, activePlan(box), tick);
    }

    void powerFault(UUID id, boolean powered) {
        cycles.get(id).powerFault(powered, tick);
    }

    Box placeBox(Anchor anchor, String name) {
        checkPlacement(anchor);
        Box box = new Box(UUID.randomUUID(), name, anchor, Mode.AUTO, Plan.standard(), 0, Routing.NEW_AUTOMATIC, false);
        var next = new LinkedHashMap<>(boxes);
        next.put(box.id(), box);
        save(next, poles);
        boxes.put(box.id(), box);
        cycles.put(box.id(), new SignalCycle(tick));
        refreshJunction(box);
        return box;
    }

    Pole placePole(Anchor anchor, String name, Layout layout, UUID linkedBox) {
        checkPlacement(anchor);
        if (linkedBox != null) checkWorld(requireBox(linkedBox), anchor);
        Pole pole = new Pole(UUID.randomUUID(), name, anchor, linkedBox, layout);
        putPole(pole);
        return pole;
    }

    Box updateBox(UUID boxId, long expectedRevision, Mode mode, Plan plan) {
        Box previous = requireRevision(boxId, expectedRevision);
        return updateBox(previous, mode, plan, previous.routing(), previous.crossingOnDemand());
    }

    Box setAutomaticRouting(Box expected, boolean automatic) {
        Box previous = requireRevision(expected.id(), expected.revision());
        if (previous.automaticRouting() == automatic) return previous;
        return updateBox(previous, previous.mode(), previous.plan(), automatic ? Routing.AUTOMATIC : Routing.MANUAL,
            previous.crossingOnDemand());
    }

    Box setCrossingOnDemand(Box expected, boolean onDemand) {
        Box previous = requireRevision(expected.id(), expected.revision());
        return updateBox(previous, previous.mode(), previous.plan(), previous.routing(), onDemand);
    }

    private Box updateBox(Box previous, Mode mode, Plan plan, Routing routing, boolean crossingOnDemand) {
        if (previous.mode() == mode && previous.plan().equals(plan) && previous.routing() == routing
            && previous.crossingOnDemand() == crossingOnDemand) return previous;
        UUID boxId = previous.id();
        Box changed = new Box(boxId, previous.name(), previous.anchor(), mode, plan, previous.revision() + 1, routing, crossingOnDemand);
        var next = new LinkedHashMap<>(boxes);
        next.put(boxId, changed);
        if (previous.routing() == Routing.NEW_AUTOMATIC && routing == Routing.MANUAL) {
            var nextPoles = new LinkedHashMap<>(poles);
            nextPoles.replaceAll((id, pole) -> boxId.equals(pole.box()) ? seedManualGroups(pole) : pole);
            save(next, nextPoles);
            poles.putAll(nextPoles);
        } else {
            save(next, poles);
        }
        boxes.put(boxId, changed);
        refreshJunction(changed);
        SignalCycle cycle = cycles.get(boxId);
        if (!previous.plan().equals(plan) || previous.routing() != routing
            || previous.crossingOnDemand() != crossingOnDemand) cycle.clearCalls();
        cycle.reset(tick);
        return changed;
    }

    private Pole seedManualGroups(Pole pole) {
        Layout layout = pole.layout();
        List<Head> heads = layout.heads().stream().map(head -> {
            if (head.kind().pedestrian() || !head.group().equals("A")) return head;
            String group = Objects.requireNonNullElse(effectiveGroup(pole, head), "unassigned");
            return group.equals(head.group()) ? head : head.withGroup(group);
        }).toList();
        Layout seeded = new Layout(layout.support(), layout.height(), layout.span(), layout.yaw(), heads);
        return new Pole(pole.id(), pole.name(), pole.anchor(), pole.box(), seeded);
    }

    Pole updatePole(UUID boxId, UUID poleId, UUID originalBox, Layout original, Layout layout, boolean link) {
        Box box = requireBox(boxId);
        Pole pole = requirePole(poleId);
        checkWorld(box, pole.anchor());
        if (pole.box() != null && !boxId.equals(pole.box())) throw new IllegalArgumentException("This signal belongs to another controller.");
        if (!pole.layout().equals(original) || !Objects.equals(pole.box(), originalBox)) {
            throw new IllegalArgumentException("Signal changed. Reload it before saving.");
        }
        if (!link && pole.box() == null) throw new IllegalArgumentException("Link this signal before editing it from the controller.");
        Pole changed = new Pole(pole.id(), pole.name(), pole.anchor(), link ? boxId : null, layout);
        return changed.equals(pole) ? pole : putPole(changed);
    }

    Pole unlink(UUID id) {
        Pole pole = requirePole(id);
        return pole.box() == null ? pole : putPole(new Pole(id, pole.name(), pole.anchor(), null, pole.layout()));
    }

    Pole editUnlinkedPole(Pole expected, Layout layout) {
        Pole pole = requirePole(expected.id());
        if (!pole.equals(expected) || pole.box() != null) {
            throw new IllegalArgumentException("Signal changed. Reload it before saving.");
        }
        return pole.layout().equals(layout) ? pole : putPole(new Pole(pole.id(), pole.name(), pole.anchor(), null, layout));
    }

    void remove(UUID id) {
        var nextBoxes = new LinkedHashMap<>(boxes);
        var nextPoles = new LinkedHashMap<>(poles);
        Pole previous = poles.get(id);
        if (nextBoxes.remove(id) != null) {
            nextPoles.replaceAll((key, pole) -> id.equals(pole.box())
                ? new Pole(pole.id(), pole.name(), pole.anchor(), null, pole.layout()) : pole);
        } else if (nextPoles.remove(id) == null) {
            throw new IllegalArgumentException("Placement not found.");
        }
        save(nextBoxes, nextPoles);
        boxes.remove(id);
        cycles.remove(id);
        junctions.remove(id);
        poles.clear();
        poles.putAll(nextPoles);
        if (previous != null) {
            poleFaces.remove(id);
            junctionChanged(previous.box());
            poleChange.accept(previous, null);
        }
    }

    boolean call(UUID boxId, String group) {
        group(group, "Group");
        Box box = requireBox(boxId);
        SignalCycle cycle = cycles.get(boxId);
        return cycle.mode(box) == Mode.AUTO && cycle.call(activePlan(box), group);
    }

    List<SignalCycle.Face> faces(Pole pole) {
        Box box = boxes.get(pole.box());
        if (box == null) return java.util.Collections.nCopies(pole.layout().heads().size(), SignalCycle.Face.DARK);
        SignalCycle cycle = cycles.get(box.id());
        Plan plan = activePlan(box);
        Junction junction = junctions.get(box.id());
        var heads = pole.layout().heads();
        if (poles.get(pole.id()) != pole) {
            return heads.stream().map(head -> cycle.face(box, plan, head, effectiveGroup(pole, head, junction), tick, null)).toList();
        }
        PoleFaces cached = poleFaces.get(pole.id());
        if (cached == null || cached.pole != pole || cached.junction != junction) {
            cached = new PoleFaces(pole, junction);
            poleFaces.put(pole.id(), cached);
        }
        List<SignalCycle.Face> updated = null;
        for (int i = 0; i < heads.size(); i++) {
            var before = cached.faces.get(i);
            var after = cycle.face(box, plan, heads.get(i), cached.groups[i], tick, before);
            if (after == before) continue;
            if (updated == null) updated = new ArrayList<>(cached.faces);
            updated.set(i, after);
        }
        if (updated != null) cached.faces = List.copyOf(updated);
        return cached.faces;
    }

    Plan activePlan(Box box) {
        Junction junction = junctions.get(box.id());
        return junction == null ? box.plan() : junction.plan();
    }

    String effectiveGroup(Pole pole, Head head) {
        if (pole.box() == null) return null;
        return effectiveGroup(pole, head, junctions.get(pole.box()));
    }

    private static String effectiveGroup(Pole pole, Head head, Junction junction) {
        return junction == null ? head.group() : automaticGroup(pole, head, junction.axis(), junction.twoRoads());
    }

    double roadAxis(Box box, String group) {
        Junction junction = junctions.get(box.id());
        if (junction == null || !("A".equals(group) || "B".equals(group))) return Double.NaN;
        return "A".equals(group) ? junction.axis() : (junction.axis() + 90) % 180;
    }

    private void refreshJunction(Box box) {
        if (!box.automaticRouting()) {
            junctions.remove(box.id());
            return;
        }
        List<Pole> linked = poles.values().stream().filter(pole -> box.id().equals(pole.box())).toList();
        double axis = Double.NaN;
        for (Pole pole : linked) {
            axis = pole.layout().heads().stream().filter(TrafficService::hasRoadAxis)
                .mapToDouble(head -> head.worldYaw(pole.anchor(), pole.layout()))
                .findFirst().orElse(Double.NaN);
            if (Double.isFinite(axis)) break;
        }
        double reference = (axis % 180 + 180) % 180;
        Set<String> roads = new HashSet<>();
        Set<String> crossings = new HashSet<>();
        for (Pole pole : linked) {
            for (Head head : pole.layout().heads()) {
                if (!hasRoadAxis(head)) continue;
                String group = axisGroup(head.worldYaw(pole.anchor(), pole.layout()), reference);
                if (group != null) roads.add(group);
            }
        }
        boolean twoRoads = roads.size() == 2;
        for (Pole pole : linked) {
            for (Head head : pole.layout().heads()) {
                if (head.kind().pedestrian()) crossings.add(automaticGroup(pole, head, reference, twoRoads));
            }
        }
        junctions.put(box.id(), new Junction(reference, twoRoads,
            box.plan().automaticJunction(roads, crossings, box.crossingOnDemand())));
    }

    private static String automaticGroup(Pole pole, Head head, double reference, boolean twoRoads) {
        double yaw = head.worldYaw(pole.anchor(), pole.layout());
        if (head.kind().pedestrian()) {
            String crossedRoad = twoRoads && Math.abs(head.pitch()) != 90 ? axisGroup(yaw + 90, reference) : null;
            return crossedRoad == null ? "P" : "P" + crossedRoad;
        }
        return hasRoadAxis(head) ? axisGroup(yaw, reference) : null;
    }

    private static String axisGroup(double yaw, double reference) {
        double angle = Math.abs(Math.IEEEremainder(yaw - reference, 180));
        // Leave oblique approaches stopped until their heading is corrected or routed manually.
        if (angle <= 35) return "A";
        if (angle >= 55) return "B";
        return null;
    }

    private static boolean hasRoadAxis(Head head) {
        return head.kind().roadSignal() && Math.abs(head.pitch()) != 90;
    }

    private void junctionChanged(UUID boxId) {
        Box box = boxes.get(boxId);
        if (box == null || !box.automaticRouting()) return;
        refreshJunction(box);
        cycles.get(boxId).restart(activePlan(box), tick);
    }

    List<Pole> signalsFor(UUID boxId) {
        Box box = requireBox(boxId);
        var visible = new ArrayList<Pole>();
        for (Pole pole : poles.values()) {
            if (pole.anchor().world().equals(box.anchor().world()) && (pole.box() == null || boxId.equals(pole.box()))) {
                visible.add(pole);
            }
        }
        return visible;
    }

    Mode mode(UUID boxId) { return cycles.get(boxId).mode(requireBox(boxId)); }

    int currentStage(UUID boxId) {
        return mode(boxId) == Mode.AUTO ? cycles.get(boxId).stage() : -1;
    }

    int secondsRemaining(UUID boxId) {
        Box box = requireBox(boxId);
        SignalCycle cycle = cycles.get(boxId);
        return cycle.mode(box) == Mode.AUTO ? cycle.secondsRemaining(activePlan(box), tick) : -1;
    }

    boolean isPendingCall(UUID boxId, String group) {
        return mode(boxId) == Mode.AUTO && cycles.get(boxId).isPendingCall(group);
    }

    private Pole putPole(Pole pole) {
        var next = new LinkedHashMap<>(poles);
        Pole previous = next.put(pole.id(), pole);
        save(boxes, next);
        poles.put(pole.id(), pole);
        poleFaces.remove(pole.id());
        junctionChanged(pole.box());
        if (previous != null && !Objects.equals(previous.box(), pole.box())) junctionChanged(previous.box());
        poleChange.accept(previous, pole);
        return pole;
    }

    private Box requireBox(UUID id) {
        Box value = boxes.get(id);
        if (value == null) throw new IllegalArgumentException("Controller not found.");
        return value;
    }

    private Box requireRevision(UUID id, long revision) {
        Box box = requireBox(id);
        if (box.revision() != revision) throw new IllegalArgumentException("Controller changed. Reload it before saving.");
        return box;
    }

    private Pole requirePole(UUID id) {
        Pole value = poles.get(id);
        if (value == null) throw new IllegalArgumentException("Signal not found.");
        return value;
    }

    private void checkPlacement(Anchor target) {
        if (occupied(target)) {
            throw new IllegalArgumentException("A signal or controller is already at this point.");
        }
    }

    boolean occupied(Anchor target) {
        return boxes.values().stream().anyMatch(box -> samePoint(box.anchor(), target))
            || poles.values().stream().anyMatch(pole -> samePoint(pole.anchor(), target));
    }

    private static boolean samePoint(Anchor a, Anchor b) {
        return a.world().equals(b.world()) && a.x() == b.x() && a.y() == b.y() && a.z() == b.z();
    }

    private static void checkWorld(Box box, Anchor other) {
        if (!box.anchor().world().equals(other.world())) throw new IllegalArgumentException("The signal must be in the controller's world.");
    }

    private void save(Map<UUID, Box> newBoxes, Map<UUID, Pole> newPoles) {
        try {
            Files.createDirectories(path.getParent());
            Path temp = Files.createTempFile(path.getParent(), "traffic-", ".tmp");
            try {
                Files.writeString(temp, JSON.toJson(new Data(List.copyOf(newBoxes.values()), List.copyOf(newPoles.values()))), StandardCharsets.UTF_8);
                try {
                    Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                } catch (AtomicMoveNotSupportedException exception) {
                    Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
                }
            } finally {
                Files.deleteIfExists(temp);
            }
        } catch (IOException exception) {
            throw new UncheckedIOException("Could not save traffic data", exception);
        }
    }
}
