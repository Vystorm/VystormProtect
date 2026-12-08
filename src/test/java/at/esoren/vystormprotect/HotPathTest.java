package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/**
 * The guard's lookups with groups and subjects allocate nothing. Runs in its own JVM (Gradle task {@code hotPath}):
 * once Mockito's inline mock maker has changed classes for other tests, plain calls on them allocate too.
 */
class HotPathTest {
    private static Player at(int x, int z) { return Fakes.player(x, 64, z); }

    /** Plain stand-ins (Mockito records every call, which allocates): a player with a fixed UUID, a world with a name. */
    @SuppressWarnings("unchecked")
    private static <T> T plain(Class<T> type, Object answer) {
        return (T) java.lang.reflect.Proxy.newProxyInstance(GroupsTest.class.getClassLoader(), new Class<?>[]{type},
                (proxy, m, args) -> switch (m.getName()) {
                    case "getUniqueId", "getName" -> answer;
                    case "hasPermission" -> false;
                    case "hashCode" -> answer.hashCode();
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
    }

    /** Outside every area a lookup must not allocate and must be fast (numbers in the report). */
    @Test void theHotPathAllocatesNothing() {
        Player p = plain(Player.class, UUID.randomUUID()), inside = plain(Player.class, UUID.randomUUID());
        org.bukkit.World world = plain(org.bukkit.World.class, "world");
        Area a = Fakes.spawn().withGroup(Group.create("vip", "builder")).withSubjectFlag(Subject.MEMBERS, Flag.BUILD, FlagState.ALLOW);
        Guard g = Fakes.guard(List.of(a, AreaTest.circle("m", 200, 200, 30)), null, null);
        g.view(inside.getUniqueId(), new PlayerView(Set.of("x"), null));
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        boolean sink = false;
        for (int i = 0; i < 200_000; i++) { sink ^= g.denied(p, Flag.BUILD, world, 5000 + (i & 7), 64, 5000); sink ^= g.denied(inside, Flag.BUILD, world, 1, 64, 1); }
        long t = Thread.currentThread().threadId();
        long before = mx.getThreadAllocatedBytes(t);
        long start = System.nanoTime();
        int n = 1_000_000;
        for (int i = 0; i < n; i++) sink ^= g.denied(p, Flag.BUILD, world, 5000 + (i & 7), 64, 5000);
        long outside = System.nanoTime() - start;
        start = System.nanoTime();
        for (int i = 0; i < n; i++) sink ^= g.denied(inside, Flag.BUILD, world, 1 + (i & 3), 64, 1);
        long in = System.nanoTime() - start;
        long allocated = mx.getThreadAllocatedBytes(t) - before;
        System.out.println("hot path: outside " + (outside / (double) n) + " ns, inside with groups " + (in / (double) n) + " ns, allocated " + allocated + " bytes for " + (2 * n) + " lookups " + sink);
        // the guard itself, without the stand-ins (a real CraftPlayer returns its UUID from a field)
        AreaIndex index = g.index();
        UUID id = inside.getUniqueId();
        PlayerView view = g.view(id);
        int states = 0;
        long own = Long.MAX_VALUE;
        for (int round = 0; round < 3; round++) {   // the first round may still run in the interpreter
            long b2 = mx.getThreadAllocatedBytes(t);
            for (int i = 0; i < n; i++) {
                AreaIndex.Entry[] list = index.entries("world", 1 + (i & 3), 1);
                if (list != null) for (AreaIndex.Entry e : list) if (e.area().contains(1 + (i & 3), 64, 1)) { states += e.rights().resolve(id, view, Flag.BUILD).ordinal(); break; }
                if (index.entries("world", 5000 + (i & 7), 5000) != null) states++;
            }
            own = Math.min(own, mx.getThreadAllocatedBytes(t) - b2);
        }
        long b3 = mx.getThreadAllocatedBytes(t);
        for (int i = 0; i < n; i++) if (index.entries("world", 1 + (i & 3), 1) != null) states++;
        long onlyEntries = mx.getThreadAllocatedBytes(t) - b3;
        AreaIndex.Entry first = index.entries("world", 1, 1)[0];
        long b4 = mx.getThreadAllocatedBytes(t);
        for (int i = 0; i < n; i++) states += first.rights().resolve(id, view, Flag.BUILD).ordinal();
        long onlyResolve = mx.getThreadAllocatedBytes(t) - b4;
        long b5 = mx.getThreadAllocatedBytes(t);
        for (int i = 0; i < n; i++) if (first.area().contains(1 + (i & 3), 64, 1)) states++;
        long onlyContains = mx.getThreadAllocatedBytes(t) - b5;
        System.out.println("split: entries " + onlyEntries + " resolve " + onlyResolve + " contains " + onlyContains);
        System.out.println("index and rights alone: allocated " + own + " bytes for " + (2 * n) + " lookups " + states);
        assertTrue(own < 64_000, "allocated " + own + " bytes");
    }

    /** Nanoseconds per call (best of three rounds) and bytes allocated in the best round. */
    private static double[] measure(java.util.function.IntPredicate call) {
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long t = Thread.currentThread().threadId();
        boolean sink = false;
        for (int i = 0; i < 300_000; i++) sink ^= call.test(i);
        int n = 1_000_000;
        long best = Long.MAX_VALUE, bytes = 0;
        for (int round = 0; round < 3; round++) {
            long b = mx.getThreadAllocatedBytes(t), start = System.nanoTime();
            for (int i = 0; i < n; i++) sink ^= call.test(i);
            long took = System.nanoTime() - start;
            if (took < best) { best = took; bytes = mx.getThreadAllocatedBytes(t) - b; }
        }
        if (sink && n < 0) System.out.println(sink);
        return new double[]{best / (double) n, bytes};
    }

    /** The same lookup n times: outside the areas (x 5000..5007) or inside the spawn (x 1..4); returns how many were denied. */
    private static int loop(Guard g, Player actor, org.bukkit.World world, Flag flag, boolean inside, int n) {
        int denied = 0;
        if (inside) { for (int i = 0; i < n; i++) if (g.denied(actor, flag, world, 1 + (i & 3), 64, 1)) denied++; }
        else for (int i = 0; i < n; i++) if (g.denied(actor, flag, world, 5000 + (i & 7), 64, 5000)) denied++;
        return denied;
    }

    /**
     * 0.7.0: the public region while it is off costs one boolean on the lookups; while it is on it allocates nothing.
     * The busiest checks: building (block break and place), PvP (asked twice per hit by Core's combat policy) and
     * damage. Protect has no move handler (entry and exit come from Core's region events), so there is no move lookup.
     */
    @Test void thePublicRegionCostsOneBooleanWhileOffAndAllocatesNothingWhileOn() {
        Player p = plain(Player.class, UUID.randomUUID());
        org.bukkit.World world = plain(org.bukkit.World.class, "world");
        List<Area> areas = List.of(Fakes.spawn(), AreaTest.circle("m", 200, 200, 30));
        PublicRegion prepared = new PublicRegion("world", false, java.util.Map.of(Flag.BUILD, FlagState.DENY, Flag.PVP, FlagState.DENY, Flag.DAMAGE, FlagState.DENY), null, null);
        Guard none = new Guard(() -> true, (w, x, y, z, k) -> false), off = new Guard(() -> true, (w, x, y, z, k) -> false), on = new Guard(() -> true, (w, x, y, z, k) -> false);
        long now = System.currentTimeMillis() / 1000;
        none.index(AreaIndex.of(areas, java.util.Map.of(), now));
        off.index(AreaIndex.of(areas, java.util.Map.of(), now, java.util.Map.of("world", prepared)));
        on.index(AreaIndex.of(areas, java.util.Map.of(), now, java.util.Map.of("world", prepared.withActive(true))));
        assertFalse(off.index().anyPublic);
        assertTrue(on.index().anyPublic);
        on.view(p.getUniqueId(), PlayerView.NONE);
        StringBuilder report = new StringBuilder("public region hot path (ns per lookup, best of 5 interleaved rounds; bytes per 1M lookups):");
        // one plain loop for all three guards (no lambdas: the call sites stay the same, so no guard is measured on a
        // slower, megamorphic path than another), rounds interleaved so that load on the machine hits all alike
        Guard[] guards = {none, off, on};
        Flag[] flags = {Flag.BUILD, Flag.PVP, Flag.DAMAGE, Flag.HUNGER};
        double[][] best = new double[3][4];
        long[][] bytes = new long[3][4];
        for (double[] row : best) java.util.Arrays.fill(row, Double.MAX_VALUE);
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long t = Thread.currentThread().threadId();
        int n = 1_000_000, sink = 0;
        for (int round = 0; round < 6; round++)
            for (int gi = 0; gi < 3; gi++)
                for (int fi = 0; fi < 4; fi++) {
                    Player actor = fi == 1 || fi == 2 ? null : p;
                    boolean inside = fi == 3;
                    long b = mx.getThreadAllocatedBytes(t), start = System.nanoTime();
                    sink += loop(guards[gi], actor, world, flags[fi], inside, n);
                    double ns = (System.nanoTime() - start) / (double) n;
                    long used = mx.getThreadAllocatedBytes(t) - b;
                    if (round > 0 && ns < best[gi][fi]) { best[gi][fi] = ns; bytes[gi][fi] = used; }   // round 0 warms up
                }
        String[] names = {"0.6.0 index (no public region)", "off (flags prepared)", "on"};
        String[] what = {"build outside", "pvp outside", "damage outside", "inside the spawn, flag on inherit"};
        long worst = 0;
        for (int gi = 0; gi < 3; gi++) {
            report.append("\n  ").append(names[gi]).append(':');
            for (int fi = 0; fi < 4; fi++) {
                report.append(' ').append(what[fi]).append(' ').append(String.format(java.util.Locale.ROOT, "%.2f", best[gi][fi])).append(" ns (").append(bytes[gi][fi]).append(" B);");
                worst = Math.max(worst, bytes[gi][fi]);
            }
        }
        report.append(" sink ").append(sink);
        assertTrue(on.denied(p, Flag.BUILD, world, 5000, 64, 5000));
        assertFalse(off.denied(p, Flag.BUILD, world, 5000, 64, 5000));
        assertFalse(none.denied(p, Flag.BUILD, world, 5000, 64, 5000));
        // the same through Core's stage dispatcher: one block break outside the areas
        org.bukkit.block.Block block = (org.bukkit.block.Block) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{org.bukkit.block.Block.class}, (proxy, m, args) -> switch (m.getName()) {
                    case "getWorld" -> world;
                    case "getX", "getZ" -> 5000;
                    case "getY" -> 64;
                    case "getType" -> org.bukkit.Material.STONE;
                    case "hashCode" -> 1;
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
        for (Guard g : List.of(none, off, on)) {
            var stages = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.detached();
            new ProtectHandlers(g, x -> { }).register(Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.plugin("VystormProtect"), stages.stages());
            org.bukkit.event.block.BlockBreakEvent e = new org.bukkit.event.block.BlockBreakEvent(block, p);
            double[] fired = measure(i -> { e.setCancelled(false); stages.fire(e); return e.isCancelled(); });
            report.append("\n  block break through the dispatcher, ").append(g == none ? "0.6.0 index" : g == off ? "off" : "on").append(": ")
                    .append(fired[0]).append(" ns (").append((long) fired[1]).append(" B, the dispatcher's own)");
            assertEquals(g == on, e.isCancelled());
        }
        System.out.println(report);
        assertTrue(worst < 64_000, "the lookups allocate nothing: " + worst + " bytes");
    }

    /** 0.4.1: the cell test of Core's edit ask for a player allocates nothing per cell (it may run off the server thread). */
    @Test void theEditCellTestAllocatesNothing() {
        UUID id = UUID.randomUUID();
        org.bukkit.World world = (org.bukkit.World) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{org.bukkit.World.class}, (proxy, m, args) -> switch (m.getName()) {
                    case "getName" -> "world";
                    case "getUID" -> new UUID(1, 2);
                    case "hashCode" -> 1;
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
        Area town = Area.create("town", "world", Shape.SQUARE, 0, 0, 40, "safe", java.util.Map.of(Flag.BUILD, FlagState.DENY))
                .withGroup(Group.create("vip", "builder"));
        Area plot = AreaTest.circle("plot", 8, 8, 5).withFlags(java.util.Map.of(Flag.BUILD, FlagState.ALLOW)).withPriority(2000);
        Guard g = Fakes.guard(List.of(town, plot), null, null);
        g.view(id, new PlayerView(Set.of("x"), null));
        Player online = plain(Player.class, id);
        ProtectEditGuard edits = new ProtectEditGuard(g, u -> online, Vystorm.vystorm_core.region.RegionService.get(), "VystormProtect");
        org.bukkit.plugin.Plugin source = (org.bukkit.plugin.Plugin) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{org.bukkit.plugin.Plugin.class},
                (proxy, m, args) -> "getName".equals(m.getName()) ? "Probe" : "hashCode".equals(m.getName()) ? 1 : null);
        var verdict = edits.ask(new Vystorm.vystorm_core.blocks.EditAsk(source, id, world, 0, 0, 0, 255));
        var test = ((Vystorm.vystorm_core.blocks.EditVerdict.Partial) verdict).allowed();
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long t = Thread.currentThread().threadId();
        int open = 0;
        for (int i = 0; i < 300_000; i++) if (test.allowed(i & 15, (i >> 8) & 255, (i >> 4) & 15)) open++;
        int n = 1_000_000;
        long best = Long.MAX_VALUE, bytes = Long.MAX_VALUE;
        for (int round = 0; round < 3; round++) {
            long b = mx.getThreadAllocatedBytes(t), start = System.nanoTime();
            for (int i = 0; i < n; i++) if (test.allowed(i & 15, (i >> 8) & 255, (i >> 4) & 15)) open++;
            best = Math.min(best, System.nanoTime() - start);
            bytes = Math.min(bytes, mx.getThreadAllocatedBytes(t) - b);
        }
        System.out.println("edit cell test: " + (best / (double) n) + " ns per cell, allocated " + bytes + " bytes for " + n + " cells (" + open + ")");
        assertTrue(bytes < 64_000, "allocated " + bytes + " bytes");
    }

    /**
     * 0.4.0: what one world event costs this plugin outside every area, through Core's stage dispatcher (the measure
     * for leaving BlockRedstoneEvent out: it would cost the same per redstone change, and those come in thousands).
     */
    @Test void aWorldEventOutsideAreasThroughTheDispatcher() {
        org.bukkit.World world = plain(org.bukkit.World.class, "world");
        org.bukkit.block.Block block = (org.bukkit.block.Block) java.lang.reflect.Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{org.bukkit.block.Block.class}, (proxy, m, args) -> switch (m.getName()) {
                    case "getWorld" -> world;
                    case "getX" -> 5000;
                    case "getY" -> 64;
                    case "getZ" -> 5000;
                    case "getType" -> org.bukkit.Material.WHEAT;
                    case "hashCode" -> 1;
                    case "equals" -> proxy == args[0];
                    default -> null;
                });
        Guard g = Fakes.guard(List.of(Fakes.spawn()), null, null);
        var stages = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.detached();
        new ProtectHandlers(g, p -> { }).register(Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.plugin("VystormProtect"), stages.stages());
        org.bukkit.event.block.BlockGrowEvent event = new org.bukkit.event.block.BlockGrowEvent(block, null);
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long t = Thread.currentThread().threadId();
        for (int i = 0; i < 200_000; i++) stages.fire(event);
        int n = 1_000_000;
        long best = Long.MAX_VALUE, bytes = 0;
        for (int round = 0; round < 3; round++) {
            long b = mx.getThreadAllocatedBytes(t), start = System.nanoTime();
            for (int i = 0; i < n; i++) stages.fire(event);
            long took = System.nanoTime() - start;
            if (took < best) { best = took; bytes = mx.getThreadAllocatedBytes(t) - b; }
        }
        long start = System.nanoTime();
        boolean sink = false;
        for (int i = 0; i < n; i++) sink ^= g.denied(null, Flag.CROP_GROWTH, world, 5000, 64, 5000);
        long lookup = System.nanoTime() - start;
        System.out.println("world event outside areas: dispatcher and handler " + (best / (double) n) + " ns (" + bytes + " bytes for " + n
                + " events), the lookup alone " + (lookup / (double) n) + " ns " + sink + event.isCancelled());
    }
}
