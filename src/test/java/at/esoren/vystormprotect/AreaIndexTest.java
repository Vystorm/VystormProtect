package at.esoren.vystormprotect;

import static at.esoren.vystormprotect.AreaTest.circle;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AreaIndexTest {
    @Test void anAreaAcrossChunkBordersIsFoundInEveryBorderChunk() {
        // centre on a chunk corner with negative coordinates: chunks -1 and 0 on both axes
        Area a = circle("a", 0, 0, 20);
        AreaIndex index = AreaIndex.of(List.of(a));
        assertSame(a, index.top("world", -20, 64, 0));
        assertSame(a, index.top("world", 20, 64, 0));
        assertSame(a, index.top("world", 0, 64, -20));
        assertSame(a, index.top("world", -1, 64, -1));
        assertSame(a, index.top("world", 14, 64, 14), "14*14*2 = 392 <= 400");
        assertNull(index.top("world", 15, 64, 15), "inside the indexed chunk but outside the circle");
        assertNull(index.top("world", 21, 64, 0));
        assertNull(index.top("world", -33, 64, 0));
        assertNull(index.top("nether", 0, 64, 0), "other world");
        assertEquals(1, index.size());
    }

    @Test void removalIsARebuildWithoutTheArea() {
        Area a = circle("a", 100, 100, 8), b = circle("b", -100, -100, 8);
        AreaIndex both = AreaIndex.of(List.of(a, b));
        AreaIndex onlyB = AreaIndex.of(List.of(b));
        assertSame(a, both.top("world", 100, 0, 100));
        assertNull(onlyB.top("world", 100, 0, 100));
        assertSame(b, onlyB.top("world", -100, 0, -100));
        assertSame(a, both.top("world", 100, 0, 100), "the old snapshot is unchanged");
        assertEquals(0, AreaIndex.EMPTY.size());
        assertNull(AreaIndex.EMPTY.top("world", 0, 0, 0));
    }

    @Test void higherPriorityWinsThenTheOlderArea() {
        Area big = circle("big", 0, 0, 64).withFlag(Flag.BUILD, FlagState.DENY).withCreated(2);
        Area small = circle("small", 0, 0, 8).withFlag(Flag.BUILD, FlagState.ALLOW).withCreated(1);
        AreaIndex index = AreaIndex.of(List.of(big, small));
        assertSame(small, index.top("world", 0, 0, 0), "equal priority: the older area (here also the smaller)");
        assertEquals(FlagState.ALLOW, index.state("world", 0, 0, 0, Flag.BUILD));
        assertEquals(FlagState.DENY, index.state("world", 30, 0, 0, Flag.BUILD));
        Area loud = big.withPriority(2000);
        AreaIndex index2 = AreaIndex.of(List.of(loud, small));
        assertSame(loud, index2.top("world", 0, 0, 0));
        assertEquals(FlagState.DENY, index2.state("world", 0, 0, 0, Flag.BUILD));
    }

    @Test void anUnsetFlagInheritsFromTheNextAreaThenVanilla() {
        Area outer = circle("outer", 0, 0, 64).withFlags(Map.of(Flag.PVP, FlagState.DENY));
        Area inner = circle("inner", 0, 0, 8).withFlags(Map.of(Flag.BUILD, FlagState.ALLOW));
        AreaIndex index = AreaIndex.of(List.of(outer, inner));
        assertEquals(FlagState.DENY, index.state("world", 0, 0, 0, Flag.PVP), "inner inherits from outer");
        assertSame(outer, index.decider("world", 0, 0, 0, Flag.PVP));
        assertEquals(FlagState.INHERIT, index.state("world", 0, 0, 0, Flag.HUNGER), "nobody sets it: vanilla");
        assertNull(index.decider("world", 0, 0, 0, Flag.HUNGER));
        assertFalse(index.denies("world", 0, 0, 0, Flag.HUNGER));
        assertTrue(index.denies("world", 0, 0, 0, Flag.PVP));
        assertFalse(index.denies("world", 0, 0, 0, Flag.BUILD));
    }

    @Test void heightLimitedAreaLetsTheOneBelowDecide() {
        Area ground = circle("ground", 0, 0, 32).withFlag(Flag.BUILD, FlagState.DENY).withCreated(2);
        Area sky = circle("sky", 0, 0, 8).withHeight(100, 120).withFlag(Flag.BUILD, FlagState.ALLOW).withCreated(1);
        AreaIndex index = AreaIndex.of(List.of(ground, sky));
        assertEquals(FlagState.ALLOW, index.state("world", 0, 110, 0, Flag.BUILD));
        assertEquals(FlagState.DENY, index.state("world", 0, 64, 0, Flag.BUILD));
    }

    @Test void orderIsStableByNameOnFullTies() {
        Area x = circle("x", 0, 0, 8), y = circle("y", 0, 0, 8);
        assertSame(x, AreaIndex.of(List.of(y, x)).top("world", 0, 0, 0));
        assertSame(x, AreaIndex.of(List.of(x, y)).top("world", 0, 0, 0));
    }

    @Test void manyAreasInManyChunksStayFindable() {
        List<Area> areas = new java.util.ArrayList<>();
        for (int i = 0; i < 200; i++) areas.add(circle("a" + i, i * 37 - 4000, i * -53 + 3000, 5 + i % 9));
        AreaIndex index = AreaIndex.of(areas);
        for (Area a : areas) assertSame(a, index.top("world", a.x(), 64, a.z()), a.name());
        assertEquals(200, index.size());
    }

    @Test void lookupsAllocateNothing() {
        Area a = circle("a", 0, 0, 40).withFlag(Flag.BUILD, FlagState.DENY);
        AreaIndex index = AreaIndex.of(List.of(a, circle("b", 500, 500, 40)));
        var bean = (com.sun.management.ThreadMXBean) java.lang.management.ManagementFactory.getThreadMXBean();
        long id = Thread.currentThread().threadId();
        int hits = 0;
        for (int i = 0; i < 10_000; i++) if (index.denies("world", i % 80 - 40, 64, i % 70 - 35, Flag.BUILD)) hits++;   // warm up
        long before = bean.getThreadAllocatedBytes(id);
        for (int i = 0; i < 100_000; i++) if (index.denies("world", i % 80 - 40, 64, i % 70 - 35, Flag.BUILD)) hits++;
        long after = bean.getThreadAllocatedBytes(id);
        assertTrue(hits > 0);
        assertTrue(after - before < 4096, "allocated " + (after - before) + " bytes for 100000 lookups");
    }

    @Test void worldSpawnPresetDeniesTheDesignedFlags() {
        Map<Flag, FlagState> spawn = Presets.of("spawn");
        for (Flag f : List.of(Flag.BUILD, Flag.INTERACT_CONTAINERS, Flag.INTERACT_REDSTONE, Flag.USE_ITEMS, Flag.PVP,
                Flag.MONSTER_SPAWN, Flag.ENTITY_GRIEF, Flag.EXPLOSIONS_BLOCKS, Flag.FIRE, Flag.FLUID_INFLOW, Flag.PISTONS_CROSS,
                Flag.CROP_TRAMPLE, Flag.FRAMES_STANDS, Flag.ANIMALS_HURT, Flag.VEHICLES_BREAK, Flag.PORTALS_CREATE,
                Flag.DISPENSE_IN, Flag.HOPPER_OUT, Flag.WINTER))
            assertEquals(FlagState.DENY, spawn.get(f), f.key());
        for (Flag f : List.of(Flag.INTERACT_DOORS, Flag.INTERACT_BUTTONS, Flag.DAMAGE, Flag.HUNGER, Flag.LEAF_DECAY,
                Flag.ITEM_DROP, Flag.ITEM_PICKUP, Flag.ELYTRA, Flag.PEARLS, Flag.ENTRY_MESSAGES))
            assertEquals(FlagState.ALLOW, spawn.get(f), f.key());
        assertEquals(Flag.values().length, spawn.size(), "the spawn preset sets every flag");
        assertEquals(FlagState.INHERIT, Presets.of("safe").getOrDefault(Flag.BUILD, FlagState.INHERIT));
        assertEquals(FlagState.DENY, Presets.of("safe").get(Flag.PVP));
        assertEquals(FlagState.ALLOW, Presets.of("market").get(Flag.INTERACT_CONTAINERS));
        assertEquals(FlagState.ALLOW, Presets.of("arena").get(Flag.PVP));
        assertEquals(FlagState.DENY, Presets.of("arena").get(Flag.ITEM_DROP));
        assertNull(Presets.of("unknown"));
        assertEquals("spawn", Presets.kindOf("spawn"));
        assertEquals("safe", Presets.kindOf("market"));
        assertEquals(List.of("spawn", "safe", "market", "arena"), Presets.NAMES);
    }
}
