package es.mrdino.trafficlights;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

final class TrafficModel {
    private static final Pattern GROUP = Pattern.compile("[A-Za-z0-9_-]{1,20}");

    enum Support {
        POST, MAST, MAST_LEFT, PORTAL, PORTAL_LEFT, WALL;

        boolean overhead() { return this != POST && this != WALL; }
        int direction() { return this == MAST_LEFT || this == PORTAL_LEFT ? -1 : 1; }
    }

    enum Kind {
        VEHICLE, ARROW_LEFT, ARROW_RIGHT, ARROW_STRAIGHT, PEDESTRIAN, COUNTDOWN,
        BICYCLE, TRANSIT, TWO_ASPECT, BEACON;

        boolean pedestrian() {
            return this == PEDESTRIAN || this == COUNTDOWN;
        }

        boolean roadSignal() {
            return !pedestrian() && this != BEACON;
        }
    }

    enum Mode { AUTO, MAINTENANCE, FAULT, OFF, ALL_RED }

    enum Routing { NEW_AUTOMATIC, AUTOMATIC, MANUAL }

    enum Aspect {
        RED, RED_AMBER, AMBER, GREEN, FLASH_RED, FLASH_AMBER, FLASH_GREEN, WALK, FLASH_STOP, DARK;

        boolean permitsMovement() {
            return this == GREEN || this == WALK || this == FLASH_GREEN;
        }

        boolean shows(String color, boolean pulse) {
            return switch (color) {
                case "red" -> this == RED || this == RED_AMBER || pulse && (this == FLASH_RED || this == FLASH_STOP);
                case "amber" -> this == AMBER || this == RED_AMBER || pulse && this == FLASH_AMBER;
                case "green" -> this == GREEN || this == WALK || pulse && this == FLASH_GREEN;
                default -> false;
            };
        }
    }

    record Anchor(UUID world, double x, double y, double z, double yaw) {
        Anchor {
            Objects.requireNonNull(world);
            range(x, -30_000_000, 30_000_000, "X");
            range(y, -2048, 2048, "Y");
            range(z, -30_000_000, 30_000_000, "Z");
            range(yaw, -360, 360, "Yaw");
        }
    }

    record Head(String id, Kind kind, String group, double x, double y, double z,
                double yaw, double pitch, double roll) {
        Head {
            TrafficModel.group(id, "Head ID");
            Objects.requireNonNull(kind);
            TrafficModel.group(group, "Group");
            range(x, -24, 24, "Head X");
            range(y, -4, 18, "Head Y");
            range(z, -12, 12, "Head Z");
            range(yaw, -360, 360, "Head yaw");
            range(pitch, -180, 180, "Head pitch");
            range(roll, -180, 180, "Head roll");
        }

        double worldYaw(Anchor anchor, Layout layout) {
            return anchor.yaw() + layout.yaw() + yaw;
        }

        Head at(double x, double y, double z) {
            return new Head(id, kind, group, x, y, z, yaw, pitch, roll);
        }

        Head withGroup(String group) {
            return new Head(id, kind, group, x, y, z, yaw, pitch, roll);
        }
    }

    record Layout(Support support, double height, double span, double yaw, List<Head> heads) {
        Layout {
            Objects.requireNonNull(support);
            range(height, 1, 16, "Support height");
            range(span, 1, 24, "Arm span");
            range(yaw, -360, 360, "Support yaw");
            heads = List.copyOf(heads);
            if (heads.size() > 16 || heads.stream().map(Head::id).distinct().count() != heads.size()) {
                throw new IllegalArgumentException("Use up to 16 heads with distinct IDs.");
            }
        }

        Layout remount(Support replacement, double newHeight, double newSpan, double newYaw) {
            boolean moveToArm = replacement.overhead() && !support.overhead();
            boolean moveToWall = replacement == Support.WALL && support != replacement;
            var shaftHeads = heads.stream().filter(head -> needsShaftMount(replacement, head)).toList();
            var armHeads = moveToArm ? heads.stream().filter(head -> !head.kind().pedestrian()).toList() : List.<Head>of();
            var adjusted = new ArrayList<Head>();
            for (Head head : heads) {
                int shaftIndex = shaftHeads.indexOf(head);
                int armIndex = armHeads.indexOf(head);
                if (moveToWall) {
                    int index = adjusted.size();
                    double x = heads.size() == 1 ? 0 : index % 2 == 0 ? -.36 : .36;
                    double y = newHeight + (heads.size() > 2 ? (index / 2 % 2 == 0 ? -.27 : .27) : 0);
                    adjusted.add(head.at(x, y, .15));
                } else if (shaftIndex >= 0) {
                    double top = Math.max(.50, newHeight - .50);
                    double bottom = Math.min(top, .80);
                    double step = Math.min(1.2, (top - bottom) / Math.max(1, shaftHeads.size() - 1));
                    double y = shaftHeads.size() == 1 ? Math.clamp(head.y(), bottom, top) : top - shaftIndex * step;
                    double angle = Math.toRadians(head.yaw());
                    adjusted.add(head.at(.38 * Math.sin(angle), y, .38 * Math.cos(angle)));
                } else if (armIndex >= 0) {
                    double fraction = armHeads.size() == 1 ? .63 : .52 + .38 * armIndex / (armHeads.size() - 1);
                    adjusted.add(head.at(replacement.direction() * newSpan * fraction, newHeight - .66, .31));
                } else {
                    boolean arm = replacement.overhead() && support.overhead() && !head.kind().pedestrian()
                        && Math.abs(head.x()) > .5;
                    double x = arm ? head.x() * newSpan / span * replacement.direction() / support.direction() : head.x();
                    double y = head.kind().pedestrian() && replacement != Support.WALL ? head.y() : head.y() + newHeight - height;
                    adjusted.add(head.at(x, y, head.z()));
                }
            }
            return new Layout(replacement, newHeight, newSpan, newYaw, adjusted);
        }

        private boolean needsShaftMount(Support replacement, Head head) {
            if (replacement != Support.POST) return false;
            if (support == Support.WALL) return true;
            return Math.hypot(head.x(), head.z()) > 1.15
                || support.overhead() && !head.kind().pedestrian() && Math.abs(head.x()) > .5;
        }

        static Layout preset(Support support, Kind kind) {
            double height = switch (support) {
                case POST -> kind.pedestrian() ? 3.25 : 4.95;
                case MAST, MAST_LEFT, PORTAL, PORTAL_LEFT -> 6;
                case WALL -> 3;
            };
            String group = kind.pedestrian() ? "P" : "A";
            var heads = new ArrayList<Head>();
            boolean overhead = support.overhead();
            double y = kind.pedestrian() ? 2.57 : overhead ? height - .66 : support == Support.POST ? 3.93 : height;
            heads.add(new Head("main", kind, group, overhead && !kind.pedestrian() ? support.direction() * 3.18 : 0,
                y, overhead ? .31 : .38, 0, 0, 0));
            if (overhead && !kind.pedestrian()) {
                heads.add(new Head("lane2", kind, group, support.direction() * 6.48, y, .31, 0, 0, 0));
            }
            return new Layout(support, height, 9.3, 0, heads);
        }

        static Layout corner() {
            Layout road = preset(Support.POST, Kind.VEHICLE);
            return new Layout(Support.POST, road.height(), road.span(), 0, List.of(road.heads().getFirst(),
                new Head("crosswalk", Kind.PEDESTRIAN, "P", .38, 2.57, 0, 90, 0, 0)));
        }
    }

    record Stage(String name, double seconds, Map<String, Aspect> groups, String demand) {
        Stage {
            label(name);
            range(seconds, 0.1, 600, "Stage duration");
            groups = Map.copyOf(groups);
            if (groups.size() > 32) throw new IllegalArgumentException("Use up to 32 groups per stage.");
            groups.keySet().forEach(key -> group(key, "Group"));
            if (demand != null && !demand.isEmpty()) group(demand, "Demand group");
        }

        int ticks() {
            return (int) Math.round(seconds * 20);
        }
    }

    record Conflict(String first, String second) {
        Conflict {
            group(first, "First conflicting group");
            group(second, "Second conflicting group");
            if (first.equals(second)) throw new IllegalArgumentException("Conflict groups must be different.");
        }
    }

    record Plan(List<Stage> stages, List<Conflict> conflicts, Aspect maintenance, Aspect fault, double flashSeconds,
                boolean redstoneFault) {
        Plan {
            stages = List.copyOf(stages);
            conflicts = List.copyOf(conflicts);
            if (stages.isEmpty() || stages.size() > 64 || stages.getFirst().demand() != null && !stages.getFirst().demand().isEmpty()) {
                throw new IllegalArgumentException("Use 1–64 stages starting with an unconditional stage.");
            }
            if (conflicts.size() > 128) throw new IllegalArgumentException("Use up to 128 conflict pairs.");
            for (Stage stage : stages) {
                for (Conflict conflict : conflicts) {
                    if (stage.groups().getOrDefault(conflict.first(), Aspect.RED).permitsMovement()
                        && stage.groups().getOrDefault(conflict.second(), Aspect.RED).permitsMovement()) {
                        throw new IllegalArgumentException("Conflicting groups in stage " + stage.name() + ".");
                    }
                }
            }
            requireFallback(maintenance);
            requireFallback(fault);
            range(flashSeconds, 0.2, 5, "Flash interval");
        }

        static Plan standard() {
            var stages = new ArrayList<Stage>();
            addRoad(stages, "A", true, null);
            addRoad(stages, "B", true, null);
            addCrossing(stages, "P", true);
            return new Plan(stages, junctionConflicts(Set.of("P")), Aspect.FLASH_AMBER, Aspect.FLASH_AMBER, 0.5, false);
        }

        Plan automaticJunction(Set<String> roads, Set<String> crossings, boolean onDemand) {
            var stages = new ArrayList<Stage>();
            for (String road : List.of("A", "B")) {
                if (!roads.contains(road)) continue;
                boolean needsClearance = roads.size() == 2 || !crossings.isEmpty();
                String demand = onDemand && roads.size() == 1 && needsClearance ? "P" : null;
                addRoad(stages, road, needsClearance, demand);
                String crossing = "P" + road;
                if (crossings.contains(crossing)) addCrossing(stages, crossing, onDemand);
            }
            if (stages.isEmpty()) stages.add(new Stage("All red", 1, Map.of(), null));
            if (crossings.contains("P")) addCrossing(stages, "P", onDemand);
            return new Plan(stages, junctionConflicts(crossings), maintenance, fault, flashSeconds, redstoneFault);
        }

        private static void addRoad(List<Stage> stages, String road, boolean clearance, String demand) {
            stages.add(new Stage(road + " green", 20, Map.of(road, Aspect.GREEN), null));
            if (clearance) {
                stages.add(new Stage(road + " amber", 3, Map.of(road, Aspect.AMBER), demand));
                stages.add(new Stage("All red", 1, Map.of(), demand));
            }
        }

        private static void addCrossing(List<Stage> stages, String group, boolean onDemand) {
            String demand = onDemand ? group : null;
            stages.add(new Stage("Walk", 7, Map.of(group, Aspect.WALK), demand));
            stages.add(new Stage("Pedestrian clearance", 6, Map.of(group, Aspect.FLASH_STOP), demand));
            stages.add(new Stage("All red", 1, Map.of(), demand));
        }

        private static List<Conflict> junctionConflicts(Set<String> crossings) {
            var conflicts = new ArrayList<>(List.of(new Conflict("A", "B")));
            for (String crossing : List.of("P", "PA", "PB")) {
                if (!crossings.contains(crossing)) continue;
                conflicts.add(new Conflict("A", crossing));
                conflicts.add(new Conflict("B", crossing));
            }
            return conflicts;
        }
    }

    record Pole(UUID id, String name, Anchor anchor, UUID box, Layout layout) {
        Pole {
            Objects.requireNonNull(id);
            label(name);
            Objects.requireNonNull(anchor);
            Objects.requireNonNull(layout);
        }
    }

    record Box(UUID id, String name, Anchor anchor, Mode mode, Plan plan, long revision, Routing routing,
               boolean crossingOnDemand) {
        Box {
            Objects.requireNonNull(id);
            label(name);
            Objects.requireNonNull(anchor);
            Objects.requireNonNull(mode);
            Objects.requireNonNull(plan);
            if (routing == null) routing = Routing.MANUAL;
        }

        boolean automaticRouting() {
            return routing != Routing.MANUAL;
        }
    }

    static void group(String value, String name) {
        if (value == null || !GROUP.matcher(value).matches()) {
            throw new IllegalArgumentException(name + " must use 1–20 letters, digits, hyphens or underscores.");
        }
    }

    private static void label(String value) {
        if (value == null || value.isBlank() || value.length() > 64 || value.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException("Names must contain 1–64 printable characters.");
        }
    }

    private static void range(double value, double min, double max, String label) {
        if (!Double.isFinite(value) || value < min || value > max) {
            throw new IllegalArgumentException(label + " must be between " + min + " and " + max + ".");
        }
    }

    private static void requireFallback(Aspect aspect) {
        if (aspect != Aspect.FLASH_AMBER && aspect != Aspect.FLASH_RED && aspect != Aspect.RED && aspect != Aspect.DARK) {
            throw new IllegalArgumentException("Maintenance and fault require a stop, flashing or dark aspect.");
        }
    }
}
