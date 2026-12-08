package at.esoren.vystormprotect;

import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionShape;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * Builds the Core regions of the areas: kind {@code spawn} or {@code safe}, id {@code vprotect.<name>} (so another
 * plugin's region of the same kind is never replaced), the area's priority, every flag it sets under its own key and
 * under the family's name ({@link Flag#alias}), attributes {@code plugin}, {@code area}, {@code shape} and
 * {@code difficulty} (only when set).
 */
final class RegionPublisher {
    /** Y range of an area without a height limit (Core's shapes need numbers). */
    static final int LOW = -4096, HIGH = 8191;

    private RegionPublisher() {}

    /** Null when the area's world is not loaded. */
    static Region region(Area a, UUID world) {
        if (world == null) return null;
        int minY = a.heightLimited() ? a.minY() : LOW, maxY = a.heightLimited() ? a.maxY() : HIGH;
        RegionShape shape = a.shape() == Shape.SQUARE
                ? new RegionShape.Box(world, a.x() - a.radius(), minY, a.z() - a.radius(), a.x() + a.radius(), maxY, a.z() + a.radius())
                : new RegionShape.Cylinder(world, a.x(), a.z(), a.radius(), minY, maxY);
        Map<String, Boolean> flags = new LinkedHashMap<>();
        // what counts for everyone: a child that is not set is published with its parent's state
        for (Flag flag : Flag.values()) {
            FlagState state = a.state(flag);
            if (state == FlagState.INHERIT) continue;
            boolean allow = state == FlagState.ALLOW;
            flags.put(flag.key, allow);
            if (flag.alias != null) flags.put(flag.alias, allow);
        }
        Map<String, String> attributes = new LinkedHashMap<>();
        attributes.put("plugin", "VystormProtect");
        attributes.put("area", a.name());
        attributes.put("shape", a.shape().key());
        if (!a.difficulty().isEmpty()) attributes.put("difficulty", a.difficulty());
        return Region.of(a.kind(), a.regionId(), shape).withPriority(a.priority()).withFlags(flags).withAttributes(attributes);
    }

    /** The regions of one kind, for {@code RegionService.sync(owner, kind, regions)}. */
    static List<Region> regions(Collection<Area> areas, Function<String, UUID> worlds, String kind) {
        List<Region> out = new ArrayList<>();
        for (Area a : areas) {
            if (!a.kind().equals(kind)) continue;
            Region r = region(a, worlds.apply(a.world()));
            if (r != null) out.add(r);
        }
        return out;
    }

    /** Area name of one of our regions, or null for a region of another plugin. */
    static String areaOf(Region region) {
        if (region == null || !Area.KINDS.contains(region.kind()) || !region.id().startsWith("vprotect.")) return null;
        if (!"VystormProtect".equals(region.attribute("plugin").orElse(null))) return null;
        return region.id().substring("vprotect.".length());
    }
}
