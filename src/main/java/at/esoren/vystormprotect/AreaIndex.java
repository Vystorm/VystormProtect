package at.esoren.vystormprotect;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Immutable lookup of the areas at a block: per world an open-addressing map from chunk to the areas touching that
 * chunk, each list already in decision order ({@link #ORDER}).
 * Built once per change and swapped in as a whole; lookups allocate nothing and may run on any thread.
 */
final class AreaIndex {
    /**
     * Decision order where areas overlap (owner rule 2026-11-27, 0.6.0): the higher priority first (admins set it; the
     * kind only gives a new area its default, spawn 1000 and safe 950), at equal priority the older area (lower creation
     * number), then the name. Size and shape no longer count, so changing an area's geometry never wins precedence.
     */
    static final Comparator<Area> ORDER = Comparator.comparingInt(Area::priority).reversed()
            .thenComparingInt(AreaIndex::age).thenComparing(Area::name);

    /** The order of 0.5.0 and older (priority, then the smaller footprint): used once to number areas of old files. */
    static final Comparator<Area> OLD_ORDER = Comparator.comparingInt(Area::priority).reversed()
            .thenComparingLong(Area::footprint).thenComparing(Area::name);

    /** The creation number for sorting; an area without one counts as the newest. */
    static int age(Area a) { return a.created() > 0 ? a.created() : Integer.MAX_VALUE; }

    /**
     * Gives every area without a creation number one, after the highest number in use. Areas.yml never kept the order in
     * which areas were made (it is written sorted by name), so areas of an old file are numbered in the order that decided
     * for them until now: wherever two of them overlap, the one that won before is the older one and still wins.
     * Returns the same areas in the given order; areas that had a number are the same objects.
     */
    static List<Area> stamp(Collection<Area> all) {
        int next = 0;
        for (Area a : all) next = Math.max(next, a.created());
        List<Area> missing = new ArrayList<>();
        for (Area a : all) if (a.created() <= 0) missing.add(a);
        if (missing.isEmpty()) return List.copyOf(all);
        missing.sort(OLD_ORDER);
        Map<String, Integer> numbers = new HashMap<>();
        for (Area a : missing) numbers.put(a.name(), ++next);
        List<Area> out = new ArrayList<>();
        for (Area a : all) out.add(a.created() > 0 ? a : a.withCreated(numbers.get(a.name())));
        return out;
    }

    /** One overlap seen from an area: the other area, whether this one wins where they meet, and whether by priority. */
    record Overlap(Area other, boolean wins, boolean byPriority) {}

    /** The areas that share blocks with {@code a}, in decision order, with who wins there and why. */
    static List<Overlap> overlaps(Area a, Collection<Area> all) {
        List<Overlap> out = new ArrayList<>();
        List<Area> sorted = new ArrayList<>(all);
        sorted.sort(ORDER);
        for (Area o : sorted) {
            if (o.name().equals(a.name()) || !a.overlaps(o)) continue;
            out.add(new Overlap(o, ORDER.compare(a, o) < 0, a.priority() != o.priority()));
        }
        return out;
    }
    static final AreaIndex EMPTY = new AreaIndex(Map.of(), List.of(), Map.of(), Map.of());

    /** One area at a chunk with its compiled rights. */
    record Entry(Area area, Rights rights) {}

    private final Map<String, ChunkMap> worlds;
    private final List<Area> areas;
    private final Map<String, Group> globals;
    /** The public regions that act (switched on, something set), by world; empty while none does. */
    private final Map<String, Entry> publics;
    /**
     * Whether any public region acts. While false (the default: no region switched on) every lookup outside the areas
     * costs this one boolean more than in 0.6.0 and the public regions are never asked.
     */
    final boolean anyPublic;
    /** All stored public regions by world (also those that are off), for the menu and the info. */
    private final Map<String, PublicRegion> regions;

    private AreaIndex(Map<String, ChunkMap> worlds, List<Area> areas, Map<String, Group> globals, Map<String, PublicRegion> regions) {
        this(worlds, areas, globals, regions, System.currentTimeMillis() / 1000);
    }

    private AreaIndex(Map<String, ChunkMap> worlds, List<Area> areas, Map<String, Group> globals, Map<String, PublicRegion> regions, long now) {
        this.worlds = worlds;
        this.areas = areas;
        this.globals = globals;
        this.regions = Map.copyOf(regions);
        Map<String, Entry> acting = new HashMap<>();
        for (PublicRegion r : regions.values()) if (r.acts()) acting.put(r.world(), new Entry(r.area(), Rights.of(r.area(), Map.of(), now)));
        this.publics = Map.copyOf(acting);
        this.anyPublic = !acting.isEmpty();
    }

    static AreaIndex of(Collection<Area> all) { return of(all, Map.of()); }

    /** With the global groups the areas attach. */
    static AreaIndex of(Collection<Area> all, Map<String, Group> globals) { return of(all, globals, System.currentTimeMillis() / 1000); }

    static AreaIndex of(Collection<Area> all, Map<String, Group> globals, long now) { return of(all, globals, now, Map.of()); }

    /**
     * Players whose place in a group has ended at {@code now} (epoch seconds) are not in the compiled rights.
     * {@code regions}: the public regions by world (only those that act are asked by the lookups).
     */
    static AreaIndex of(Collection<Area> all, Map<String, Group> globals, long now, Map<String, PublicRegion> regions) {
        if (all.isEmpty()) return globals.isEmpty() && regions.isEmpty() ? EMPTY : new AreaIndex(Map.of(), List.of(), Map.copyOf(globals), regions, now);
        List<Area> sorted = new ArrayList<>(all);
        sorted.sort(ORDER);
        Map<String, Map<Long, List<Entry>>> cells = new HashMap<>();
        for (Area a : sorted) {
            Entry e = new Entry(a, Rights.of(a, globals, now));
            Map<Long, List<Entry>> world = cells.computeIfAbsent(a.world(), w -> new HashMap<>());
            for (int cx = a.minChunkX(); cx <= a.maxChunkX(); cx++)
                for (int cz = a.minChunkZ(); cz <= a.maxChunkZ(); cz++)
                    if (touches(a, cx, cz)) world.computeIfAbsent(pack(cx, cz), k -> new ArrayList<>(2)).add(e);
        }
        Map<String, ChunkMap> worlds = new HashMap<>();
        cells.forEach((w, m) -> worlds.put(w, new ChunkMap(m)));
        return new AreaIndex(Map.copyOf(worlds), List.copyOf(sorted), Map.copyOf(globals), regions, now);
    }

    /** The public region of the world while it acts, else null. One boolean while no region acts. */
    Entry publicEntry(String world) { return anyPublic ? publics.get(world) : null; }

    /** The stored public region of the world (also one that is off), or the empty default. */
    PublicRegion publicRegion(String world) {
        PublicRegion r = regions.get(world);
        return r != null ? r : PublicRegion.empty(world);
    }

    /** Every stored public region by world. */
    Map<String, PublicRegion> publicRegions() { return regions; }

    /** Whether a circle reaches into the chunk at all (squares always do inside their bounding chunks). */
    private static boolean touches(Area a, int cx, int cz) {
        if (a.shape() == Shape.SQUARE) return true;
        long minX = cx * 16L, minZ = cz * 16L;
        long nx = Math.clamp(a.x(), minX, minX + 15), nz = Math.clamp(a.z(), minZ, minZ + 15);
        long dx = nx - a.x(), dz = nz - a.z();
        return dx * dx + dz * dz <= (long) a.radius() * a.radius();
    }

    static long pack(int cx, int cz) { return ((long) cx << 32) | (cz & 0xffffffffL); }

    /** The areas touching the chunk of the block, in decision order, or null. Allocates nothing. */
    Entry[] entries(String world, int x, int z) {
        ChunkMap map = worlds.get(world);
        return map == null ? null : map.get(pack(x >> 4, z >> 4));
    }

    Map<String, Group> globals() { return globals; }

    /** Whether any area lies in the world. */
    boolean hasWorld(String world) { return worlds.containsKey(world); }

    /** The first value of the rule set by an area containing the block, or "". */
    String value(String world, int x, int y, int z, Rule rule) {
        Entry[] list = entries(world, x, z);
        if (list == null) return "";
        for (Entry e : list) {
            String v = e.area().value(rule);
            if (!v.isEmpty() && e.area().contains(x, y, z)) return v;
        }
        return "";
    }

    /**
     * The list of the first area containing the block that sets it; when no area there sets it, the list of the
     * world's public region while that acts; else null.
     */
    ListRule.Value list(String world, int x, int y, int z, ListRule rule) {
        Entry[] list = entries(world, x, z);
        ListRule.Value v = list == null ? null : list(list, x, y, z, rule);
        if (v != null || !anyPublic) return v;
        Entry pub = publics.get(world);
        return pub == null ? null : pub.area().extra().lists().get(rule);
    }

    /** As {@link #list(String, int, int, int, ListRule)} over the areas of one chunk. Allocates nothing. */
    static ListRule.Value list(Entry[] list, int x, int y, int z, ListRule rule) {
        for (Entry e : list) {
            ListRule.Value v = e.area().extra().lists().get(rule);
            if (v != null && e.area().contains(x, y, z)) return v;
        }
        return null;
    }

    /** The first area containing the block, or null. */
    Area top(String world, int x, int y, int z) {
        Entry[] list = entries(world, x, z);
        if (list == null) return null;
        for (Entry e : list) if (e.area().contains(x, y, z)) return e.area();
        return null;
    }

    /** The area that decides the flag at the block (the first containing area that sets it), or null for vanilla. */
    Area decider(String world, int x, int y, int z, Flag flag) {
        Entry[] list = entries(world, x, z);
        if (list == null) return null;
        for (Entry e : list) if (e.area().state(flag) != FlagState.INHERIT && e.area().contains(x, y, z)) return e.area();
        return null;
    }

    /** ALLOW or DENY of the deciding area; INHERIT when no area decides (vanilla). */
    FlagState state(String world, int x, int y, int z, Flag flag) {
        Area a = decider(world, x, y, z, flag);
        return a == null ? FlagState.INHERIT : a.state(flag);
    }

    boolean denies(String world, int x, int y, int z, Flag flag) {
        Area a = decider(world, x, y, z, flag);
        return a != null && a.state(flag) == FlagState.DENY;
    }

    /** Every area in decision order. */
    List<Area> areas() { return areas; }

    int size() { return areas.size(); }

    /** Open addressing long -> Entry[] (linear probing, power-of-two table, at most half full). */
    private static final class ChunkMap {
        private final long[] keys;
        private final Entry[][] values;
        private final int mask;

        ChunkMap(Map<Long, List<Entry>> source) {
            int capacity = Integer.highestOneBit(Math.max(4, source.size() * 2 - 1)) << 1;
            keys = new long[capacity];
            values = new Entry[capacity][];
            mask = capacity - 1;
            source.forEach((key, list) -> {
                int i = slot(key);
                while (values[i] != null) i = (i + 1) & mask;
                keys[i] = key;
                values[i] = list.toArray(new Entry[0]);
            });
        }

        private int slot(long key) {
            long h = key * 0x9E3779B97F4A7C15L;
            return (int) (h ^ (h >>> 32)) & mask;
        }

        Entry[] get(long key) {
            int i = slot(key);
            while (true) {
                Entry[] v = values[i];
                if (v == null) return null;
                if (keys[i] == key) return v;
                i = (i + 1) & mask;
            }
        }
    }
}
