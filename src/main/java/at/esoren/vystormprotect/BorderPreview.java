package at.esoren.vystormprotect;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.visual.Point3;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * The border of an area as particles for one viewer: a ring at the viewer's height, redrawn twice a second for a few
 * seconds. Only the part of the border within {@link #REACH} blocks of the viewer is drawn.
 */
final class BorderPreview {
    static final int REACH = 48, MAX_POINTS = 600;

    private final Plugin plugin;
    private final API core;
    private final Map<UUID, BukkitTask> running = new ConcurrentHashMap<>();
    private Particle particle;

    BorderPreview(Plugin plugin, API core) {
        this.plugin = plugin;
        this.core = core;
    }

    /** Points on the outer edge of the area's blocks at height {@code y}, near the viewer, at most {@code max}. */
    static List<double[]> points(Area a, double px, double y, double pz, int reach, int max) {
        List<double[]> out = new ArrayList<>();
        double r = a.radius() + 0.5, cx = a.x() + 0.5, cz = a.z() + 0.5;
        if (a.heightLimited()) y = Math.clamp(y, a.minY(), a.maxY());
        double reach2 = (double) reach * reach;
        if (a.shape() == Shape.CIRCLE) {
            int steps = Math.max(16, (int) Math.ceil(2 * Math.PI * r));
            for (int i = 0; i < steps && out.size() < max; i++) {
                double angle = 2 * Math.PI * i / steps, x = cx + r * Math.cos(angle), z = cz + r * Math.sin(angle);
                if ((x - px) * (x - px) + (z - pz) * (z - pz) <= reach2) out.add(new double[]{x, y, z});
            }
            return out;
        }
        double minX = cx - r, maxX = cx + r, minZ = cz - r, maxZ = cz + r;
        int side = (int) Math.ceil(2 * r);
        for (int i = 0; i <= side && out.size() < max; i++) {
            double t = Math.min(2 * r, i);
            for (double[] p : new double[][]{{minX + t, minZ}, {minX + t, maxZ}, {minX, minZ + t}, {maxX, minZ + t}})
                if (out.size() < max && (p[0] - px) * (p[0] - px) + (p[1] - pz) * (p[1] - pz) <= reach2) out.add(new double[]{p[0], y, p[1]});
        }
        return out;
    }

    static double[] nearestEdge(Area a, org.bukkit.Location l) {
        double cx = a.x() + 0.5, cz = a.z() + 0.5, r = a.radius() + 0.5;
        double dx = l.getX() - cx, dz = l.getZ() - cz;
        double x, z;
        if (a.shape() == Shape.CIRCLE) {
            double length = Math.hypot(dx, dz);
            x = cx + (length == 0 ? r : dx * r / length);
            z = cz + (length == 0 ? 0 : dz * r / length);
        } else {
            x = cx + Math.clamp(dx, -r, r);
            z = cz + Math.clamp(dz, -r, r);
            if (Math.abs(dx) >= Math.abs(dz)) x = cx + Math.copySign(r, dx);
            else z = cz + Math.copySign(r, dz);
        }
        double y = a.heightLimited() ? Math.clamp(l.getY(), a.minY(), a.maxY()) : l.getY();
        return new double[]{x, y, z};
    }

    /** The area of the world whose centre is closest, or null. */
    static Area nearest(Collection<Area> areas, String world, int x, int z) {
        Area best = null;
        long bestDistance = Long.MAX_VALUE;
        for (Area a : areas) {
            if (!a.world().equals(world)) continue;
            long dx = (long) a.x() - x, dz = (long) a.z() - z, d = dx * dx + dz * dz;
            if (d < bestDistance) { bestDistance = d; best = a; }
        }
        return best;
    }

    private Particle particle() {
        if (particle != null) return particle;
        for (String name : List.of("END_ROD", "FLAME")) {
            try { return particle = Particle.valueOf(name); } catch (IllegalArgumentException missing) { /* next */ }
        }
        return particle = Particle.values()[0];
    }

    void start(Player viewer, Area area, int seconds) {
        stop(viewer.getUniqueId());
        int[] left = {seconds * 2};
        UUID id = viewer.getUniqueId();
        // on the viewer's own thread (Folia: his region), as the particles follow him
        BukkitTask task = core.tasks().of(plugin, "border-" + id).entityTimer(viewer, 1, 10, () -> {
            Player p = Bukkit.getPlayer(id);
            if (p == null || left[0]-- <= 0 || !p.getWorld().getName().equals(area.world())) { stop(id); return; }
            var l = p.getLocation();
            List<Point3> points = new ArrayList<>();
            for (double[] pt : points(area, l.getX(), l.getY() + 1.0, l.getZ(), REACH, MAX_POINTS)) points.add(new Point3(pt[0], pt[1], pt[2]));
            if (!points.isEmpty()) core.particle().visuals().particles(p, particle(), points, null);
        });
        running.put(id, task);
    }

    void stop(UUID id) {
        BukkitTask task = running.remove(id);
        if (task != null) task.cancel();
    }

    void stopAll() { for (UUID id : List.copyOf(running.keySet())) stop(id); }
}
