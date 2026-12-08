package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionPriority;
import Vystorm.vystorm_core.region.RegionService;
import Vystorm.vystorm_core.region.RegionShape;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** What the other Vystorm plugins read from Core: kind, priority, id prefix, flags in their vocabulary. */
class RegionPublisherTest {
    private static final UUID WORLD = UUID.nameUUIDFromBytes("world".getBytes());

    @Test void theSpawnAreaIsASpawnRegionWithTheFamilysFlags() {
        Region r = RegionPublisher.region(Fakes.spawn(), WORLD);
        assertEquals("spawn", r.kind());
        assertEquals("vprotect.spawn", r.id());
        assertEquals("spawn:vprotect.spawn", r.key());
        assertEquals(RegionPriority.SPAWN, r.priority());
        assertTrue(r.priority() > 100, "CustomTrees avoids regions above priority 100");
        assertTrue(Set.of("arena", "arena-zone", "spawn", "safe", "market").contains(r.kind()), "BlockIntegrations traps and towers refuse this kind");
        for (String flag : List.of("build", "interact", "pvp", "monster-spawn", "mob-spawn", "explosions", "fire", "entity-grief", "winter"))
            assertEquals(Boolean.FALSE, r.flags().get(flag), flag);
        assertEquals(Boolean.TRUE, r.flags().get("monster-damage"), "damage stays vanilla in the spawn preset");
        assertEquals(Boolean.TRUE, r.flags().get("interact-doors"));
        assertEquals("VystormProtect", r.attribute("plugin").orElseThrow());
        assertEquals("spawn", r.attribute("area").orElseThrow());
        assertTrue(r.attribute("difficulty").isEmpty());
        assertInstanceOf(RegionShape.Cylinder.class, r.shape());
        assertTrue(r.shape().contains(WORLD, 10, 64, 0));
        assertFalse(r.shape().contains(WORLD, 11, 64, 0));
    }

    @Test void aSafeSquareWithHeightAndDifficulty() {
        Area a = AreaTest.circle("market", 50, 50, 4).withShape(Shape.SQUARE).withHeight(60, 80).withDifficulty("peaceful-zone")
                .withFlags(Map.of(Flag.PVP, FlagState.DENY, Flag.WINTER, FlagState.ALLOW));
        Region r = RegionPublisher.region(a, WORLD);
        assertEquals("safe", r.kind());
        assertEquals(RegionPriority.SAFE, r.priority());
        assertEquals("peaceful-zone", r.attribute("difficulty").orElseThrow());
        assertEquals(Boolean.TRUE, r.flags().get("winter"), "winter allowed: Vystorm Winter may lay snow");
        assertNull(r.flags().get("build"), "unset flags are not published");
        assertInstanceOf(RegionShape.Box.class, r.shape());
        assertTrue(r.shape().contains(WORLD, 54, 60, 54));
        assertFalse(r.shape().contains(WORLD, 54, 81, 54));
        assertFalse(r.shape().contains(WORLD, 55, 70, 50));
    }

    @Test void syncPublishesThroughCoreAndNeverTouchesAnotherPluginsRegion() {
        RegionService service = RegionService.get();
        Plugin protect = EventStageTesting.plugin("VystormProtect"), other = EventStageTesting.plugin("OtherSpawn");
        Region foreign = Region.of("spawn", "spawn", new RegionShape.Cylinder(WORLD, 0, 0, 5, -64, 320));
        service.register(other, foreign);
        try {
            List<Area> areas = List.of(Fakes.spawn(), AreaTest.circle("market", 100, 100, 8));
            for (String kind : Area.KINDS) service.sync(protect, kind, RegionPublisher.regions(areas, w -> WORLD, kind));
            assertTrue(service.get("spawn", "spawn").isPresent(), "the other plugin's spawn region stays");
            assertTrue(service.get("spawn", "vprotect.spawn").isPresent());
            assertTrue(service.get("safe", "vprotect.market").isPresent());
            assertFalse(service.flag(new org.bukkit.Location(null, 0, 64, 0) {
                @Override public org.bukkit.World getWorld() { return Fakes.WORLD; }
            }, "build", true));
            assertEquals("spawn", RegionPublisher.areaOf(service.get("spawn", "vprotect.spawn").orElseThrow()));
            assertNull(RegionPublisher.areaOf(foreign));
            // the market is removed: sync with the remaining areas drops it
            for (String kind : Area.KINDS) service.sync(protect, kind, RegionPublisher.regions(List.of(Fakes.spawn()), w -> WORLD, kind));
            assertTrue(service.get("safe", "vprotect.market").isEmpty());
            assertTrue(service.get("spawn", "spawn").isPresent());
        } finally {
            service.unregisterOwner(protect);
            service.unregisterOwner(other);
        }
    }

    @Test void areasInWorldsThatAreNotLoadedAreSkipped() {
        assertEquals(List.of(), RegionPublisher.regions(List.of(Fakes.spawn()), w -> null, "spawn"));
        assertNull(RegionPublisher.region(Fakes.spawn(), null));
    }
}
