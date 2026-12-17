package at.esoren.vystormprotect;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Pure lookups of {@link ProtectPlugin}: the next end of a membership, the spawn area of a world, enum and list checks. No Bukkit, no plugin state; any thread. */
final class ProtectLookups {
    private ProtectLookups() {}

    static long nextEnd(Collection<Area> all, Collection<Group> globals, long now) {
        long next = 0;
        for (Area a : all) { long t = a.nextEnd(now); if (t > 0 && (next == 0 || t < next)) next = t; }
        for (Group g : globals) { long t = g.nextEnd(now); if (t > 0 && (next == 0 || t < next)) next = t; }
        return next;
    }

    /** The spawn area of a world: the first area of kind spawn there, or null. */
    static Area spawnIn(Collection<Area> all, String world) {
        for (Area a : AreaIndex.of(all).areas()) if (a.kind().equals("spawn") && a.world().equals(world)) return a;
        return null;
    }

    /** By name, so that names of other server versions are only refused, never a link error. */
    static boolean enumHas(Class<? extends Enum<?>> type, String name) {
        for (Enum<?> e : type.getEnumConstants()) if (e.name().equals(name)) return true;
        return false;
    }

    /**
     * {@code protect public on [world] [confirm]}: a player is asked once (by {@code confirm}) when the region would
     * block building or using things everywhere outside the areas; the console switches at once.
     */
    static List<String> blocking(PublicRegion region, PluginRules flags) {
        List<String> result = new ArrayList<>(region.blocking());
        if (flags == null) return result;
        PluginRules.Scope scope = flags.scope(PluginRules.publicScope(region.world()));
        for (String subject : scope.subjects()) scope.of(subject).forEach((key, state) -> {
            if (state == FlagState.DENY) result.add(key + " (" + subject + ")");
        });
        return result;
    }

    static String namesOrDash(List<String> names) { return names.isEmpty() ? "-" : String.join(", ", names); }

}
