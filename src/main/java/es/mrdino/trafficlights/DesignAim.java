package es.mrdino.trafficlights;

import static es.mrdino.trafficlights.TrafficModel.*;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

final class DesignAim {
    private static final double REACH = 16;
    private static final double AIM_RADIUS = .42;
    private static final double MOUNT_DEPTH = .42;
    private static final double SNAP = .25;
    private static final double[] NEARBY_OFFSETS = {0, SNAP, -SNAP, 2 * SNAP, -2 * SNAP, 3 * SNAP, -3 * SNAP};
    private static final BoundingBox THREE_LIGHTS = headBox(.2035, -.5805, .585);
    private static final BoundingBox TWO_LIGHTS = headBox(.2035, -.3855, .39);
    private static final BoundingBox PEDESTRIAN = headBox(.1945, -.3705, .375);
    private static final BoundingBox COUNTDOWN = headBox(.335, -.3705, .375);
    private static final BoundingBox BICYCLE = headBox(.2035, -.468, .4725);
    private static final BoundingBox BEACON = headBox(.2035, -.1905, .195);

    record HeadTarget(Pole pole, Head head) {}
    record ExistingHead(Pole pole, int index) {}

    private enum Mount { SHAFT, BEAM, WALL }

    private record Segment(Mount mount, Vector start, Vector axis, double length) {}

    private record Hit(double along, double score) {}

    private DesignAim() {}

    static ExistingHead existingHead(Player player, Collection<Pole> poles, PoleCollision collision) {
        if (poles.isEmpty()) return null;
        Location eye = player.getEyeLocation();
        World world = eye.getWorld();
        UUID worldId = world.getUID();
        Vector direction = eye.getDirection();
        ExistingHead target = null;
        double nearest = REACH;
        // The layout allows a head to sit outside its support's span.
        double maxAnchorDistance = REACH + Math.hypot(24, 12) + 1;
        for (Pole pole : poles) {
            Anchor anchor = pole.anchor();
            List<Head> heads = pole.layout().heads();
            if (heads.isEmpty() || !worldId.equals(anchor.world())) continue;
            double dx = eye.getX() - anchor.x(), dz = eye.getZ() - anchor.z();
            if (dx * dx + dz * dz > maxAnchorDistance * maxAnchorDistance
                || !world.isChunkLoaded((int) Math.floor(anchor.x()) >> 4, (int) Math.floor(anchor.z()) >> 4)) continue;

            double yaw = Math.toRadians(anchor.yaw() + pole.layout().yaw());
            Vector localEye = new Vector(dx, eye.getY() - anchor.y(), dz).rotateAroundY(-yaw);
            Vector localDirection = direction.clone().rotateAroundY(-yaw);
            for (int index = 0; index < heads.size(); index++) {
                Head head = heads.get(index);
                Vector offset = new Vector(localEye.getX() - head.x(), localEye.getY() - head.y(), localEye.getZ() - head.z());
                double along = -offset.dot(localDirection);
                // Every casing fits within a one-block radius of its origin.
                if (along < -1 || along > nearest + 1 || offset.lengthSquared() - along * along > 1) continue;
                Vector origin = relativeToHead(offset, head);
                Vector ray = relativeToHead(localDirection.clone(), head);
                BoundingBox bounds = switch (head.kind()) {
                    case PEDESTRIAN -> PEDESTRIAN;
                    case COUNTDOWN -> COUNTDOWN;
                    case BICYCLE -> BICYCLE;
                    case TWO_ASPECT -> TWO_LIGHTS;
                    case BEACON -> BEACON;
                    default -> THREE_LIGHTS;
                };
                var hit = bounds.rayTrace(origin, ray, nearest);
                if (hit != null) {
                    double distance = origin.distance(hit.getHitPosition());
                    if (target == null || distance < nearest) {
                        target = new ExistingHead(pole, index);
                        nearest = distance;
                    }
                }
            }
        }
        if (target == null) return null;
        // Check occlusion only once, after identifying the frontmost model.
        var block = TrafficRay.blocks(eye, nearest, true, collision);
        return block == null ? target : null;
    }

    private static Vector relativeToHead(Vector local, Head head) {
        // Invert the renderer's Y-X-Z matrix by applying its rotations in reverse.
        return local.rotateAroundY(-Math.toRadians(head.yaw())).rotateAroundX(-Math.toRadians(head.pitch()))
            .rotateAroundZ(-Math.toRadians(head.roll()));
    }

    private static BoundingBox headBox(double halfWidth, double bottom, double top) {
        // Bounds of the rendered casing, with a small tolerance for aiming.
        double tolerance = .03;
        return new BoundingBox(-halfWidth - tolerance, bottom - tolerance, -.374 - tolerance,
            halfWidth + tolerance, top + tolerance, .414 + tolerance);
    }

    static HeadTarget head(Player player, Collection<Pole> poles, Kind kind, double rotation, PoleCollision collision) {
        if (poles.isEmpty()) return null;
        Location eye = player.getEyeLocation();
        World world = player.getWorld();
        UUID worldId = world.getUID();
        Vector direction = eye.getDirection();
        Vector end = eye.toVector().add(direction.clone().multiply(REACH));
        double minX = Math.min(eye.getX(), end.getX()) - AIM_RADIUS;
        double maxX = Math.max(eye.getX(), end.getX()) + AIM_RADIUS;
        double minY = Math.min(eye.getY(), end.getY()) - AIM_RADIUS;
        double maxY = Math.max(eye.getY(), end.getY()) + AIM_RADIUS;
        double minZ = Math.min(eye.getZ(), end.getZ()) - AIM_RADIUS;
        double maxZ = Math.max(eye.getZ(), end.getZ()) + AIM_RADIUS;
        double reach = -1;
        HeadTarget target = null;
        double best = Double.POSITIVE_INFINITY;
        for (Pole pole : poles) {
            Anchor anchor = pole.anchor();
            Layout layout = pole.layout();
            if (!worldId.equals(anchor.world()) || layout.heads().size() >= 16) continue;
            double span = layout.support().overhead() ? layout.span() : layout.support() == Support.WALL ? .4 : 0;
            // Cull mounts outside the ray's box before checking chunks or transforming coordinates.
            if (anchor.x() + span < minX || anchor.x() - span > maxX || anchor.z() + span < minZ || anchor.z() - span > maxZ
                || anchor.y() + layout.height() + .45 < minY || anchor.y() > maxY) continue;
            if (!world.isChunkLoaded((int) Math.floor(anchor.x()) >> 4, (int) Math.floor(anchor.z()) >> 4)) continue;
            if (reach < 0) {
                var block = TrafficRay.blocks(eye, REACH, true, collision);
                reach = block == null ? REACH : Math.min(REACH, eye.toVector().distance(block.getHitPosition()) + .06);
            }
            double yaw = Math.toRadians(anchor.yaw() + layout.yaw());
            Vector localEye = new Vector(eye.getX() - anchor.x(), eye.getY() - anchor.y(), eye.getZ() - anchor.z()).rotateAroundY(-yaw);
            Vector localDirection = direction.clone().rotateAroundY(-yaw);
            for (Segment segment : segments(layout)) {
                Hit hit = trace(localEye, localDirection, reach, segment);
                if (hit == null || hit.score() >= best) continue;
                Head head = mountedHead(layout, kind, rotation, localEye, segment, hit.along());
                if (head != null) {
                    target = new HeadTarget(pole, head);
                    best = hit.score();
                }
            }
        }
        return target;
    }

    private static List<Segment> segments(Layout layout) {
        double height = layout.height();
        Support support = layout.support();
        if (support == Support.WALL) {
            return List.of(new Segment(Mount.WALL, new Vector(0, height - .45, -.40), new Vector(0, 1, 0), .9));
        }
        var segments = new ArrayList<Segment>();
        boolean portal = support == Support.PORTAL || support == Support.PORTAL_LEFT;
        double bend = support.overhead() && !portal ? TrafficDisplays.mastBendRadius(layout) : 0;
        double shaftHeight = portal ? height + .19 : height - bend;
        segments.add(new Segment(Mount.SHAFT, new Vector(), new Vector(0, 1, 0), shaftHeight));
        if (support.overhead()) {
            double direction = support.direction();
            segments.add(new Segment(Mount.BEAM, new Vector(direction * bend, height, 0),
                new Vector(direction, 0, 0), layout.span() - bend));
            if (portal) {
                segments.add(new Segment(Mount.SHAFT, new Vector(direction * layout.span(), 0, 0),
                    new Vector(0, 1, 0), shaftHeight));
            }
        }
        return segments;
    }

    private static Hit trace(Vector eye, Vector direction, double reach, Segment segment) {
        Vector relative = eye.clone().subtract(segment.start());
        double parallel = direction.dot(segment.axis());
        double projection = direction.dot(relative);
        double along = segment.axis().dot(relative);
        double denominator = 1 - parallel * parallel;
        // Minimize distance between the viewing ray and the finite mounting segment.
        double mount = denominator > 1e-8 ? (along - parallel * projection) / denominator : along;
        mount = Math.clamp(mount, 0, segment.length());
        double ray = Math.clamp(parallel * mount - projection, 0, reach);
        if (ray < .05) return null;
        mount = Math.clamp(along + parallel * ray, 0, segment.length());
        if (parallel * mount - projection > reach + 1e-8) return null;
        double dx = relative.getX() + direction.getX() * ray - segment.axis().getX() * mount;
        double dy = relative.getY() + direction.getY() * ray - segment.axis().getY() * mount;
        double dz = relative.getZ() + direction.getZ() * ray - segment.axis().getZ() * mount;
        double gapSquared = dx * dx + dy * dy + dz * dz;
        return gapSquared <= AIM_RADIUS * AIM_RADIUS ? new Hit(mount, Math.sqrt(gapSquared) + ray * .025) : null;
    }

    private static Head mountedHead(Layout layout, Kind kind, double rotation, Vector eye, Segment segment, double aimed) {
        double aimedX = segment.start().getX() + segment.axis().getX() * aimed;
        double facing = switch (segment.mount()) {
            case SHAFT -> 90 * Math.round(Math.toDegrees(Math.atan2(eye.getX() - segment.start().getX(), eye.getZ())) / 90);
            case WALL -> 0;
            case BEAM -> layout.heads().stream().filter(head -> Math.abs(head.y() - layout.height()) <= 1.4)
                .min(Comparator.comparingDouble(head -> Math.abs(head.x() - aimedX)))
                .map(Head::yaw).orElse(0.0);
        };
        double yaw = Math.IEEEremainder(facing + rotation, 360);
        double angle = Math.toRadians(yaw);
        double offsetX = MOUNT_DEPTH * Math.sin(angle);
        double offsetZ = MOUNT_DEPTH * Math.cos(angle);
        double min = segment.mount() == Mount.BEAM ? .10 : .5;
        double max = segment.length() - min;
        double near = min <= max ? Math.clamp(Math.round(aimed / SNAP) * SNAP, min, max) : segment.length() / 2;
        if (min > max) min = max = near;
        String group = kind.pedestrian() ? "P" : "A";
        for (double offset : NEARBY_OFFSETS) {
            double position = Math.clamp(near + offset, min, max);
            double x = Math.clamp(segment.start().getX() + segment.axis().getX() * position + offsetX, -24, 24);
            double y = segment.start().getY() + segment.axis().getY() * position;
            double z = segment.start().getZ() + segment.axis().getZ() * position + offsetZ;
            if (segment.mount() == Mount.BEAM) y -= .66;
            if (segment.mount() == Mount.WALL) {
                x = Math.clamp(offset, -.70, .70);
                y = layout.height();
                z = .15;
            }
            if (!overlaps(layout.heads(), kind, x, y, z)) {
                return new Head(nextHeadId(layout.heads()), kind, group, x, y, z, yaw, 0, 0);
            }
        }
        return null;
    }

    private static String nextHeadId(List<Head> heads) {
        int index = 1;
        List<String> ids = heads.stream().map(Head::id).toList();
        while (ids.contains("head" + index)) index++;
        return "head" + index;
    }

    private static boolean overlaps(List<Head> heads, Kind kind, double x, double y, double z) {
        double height = kind.pedestrian() ? .84 : 1.18;
        for (Head head : heads) {
            double dx = head.x() - x;
            double dz = head.z() - z;
            double combinedHalfHeight = (height + (head.kind().pedestrian() ? .84 : 1.18)) / 2;
            if (dx * dx + dz * dz < .67 * .67 && Math.abs(head.y() - y) < combinedHalfHeight) return true;
        }
        return false;
    }
}
