package es.mrdino.trafficlights;

import java.util.function.Predicate;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.RayTraceResult;

final class TrafficRay {
    private TrafficRay() {}

    static RayTraceResult blocks(Player player, double reach, PoleCollision collision) {
        return blocks(player.getEyeLocation(), reach, true, collision);
    }

    static RayTraceResult blocks(Location eye, double reach, boolean ignorePassable, PoleCollision collision) {
        return eye.getWorld().rayTraceBlocks(eye, eye.getDirection(), reach, FluidCollisionMode.NEVER,
            ignorePassable, block -> blocksSight(block, collision));
    }

    static Entity entity(Player player, double reach, double radius, PoleCollision collision, Predicate<Entity> filter) {
        Location eye = player.getEyeLocation();
        RayTraceResult hit = eye.getWorld().rayTrace(eye, eye.getDirection(), reach, FluidCollisionMode.NEVER,
            true, radius, filter, block -> blocksSight(block, collision));
        return hit == null ? null : hit.getHitEntity();
    }

    private static boolean blocksSight(Block block, PoleCollision collision) {
        return block.getType() != Material.BARRIER || !collision.owns(block);
    }
}
