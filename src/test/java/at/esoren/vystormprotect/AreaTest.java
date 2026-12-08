package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AreaTest {
    static Area circle(String name, int x, int z, int r) {
        return Area.create(name, "world", Shape.CIRCLE, x, z, r, "safe", Presets.of("spawn"));
    }

    @Test void circleContainsTheSameCellsAsCoresCylinder() {
        Area a = circle("a", 10, -20, 5);
        assertTrue(a.contains(10, 64, -20));
        assertTrue(a.contains(15, 64, -20), "edge on the axis");
        assertTrue(a.contains(10, 64, -25));
        assertFalse(a.contains(16, 64, -20));
        assertTrue(a.contains(13, 0, -16), "3*3 + 4*4 = 25 is inside");
        assertFalse(a.contains(14, 0, -16), "4*4 + 4*4 = 32 is outside");
        assertFalse(a.contains(15, 0, -15), "the corner of the bounding box is outside");
        var cylinder = new Vystorm.vystorm_core.region.RegionShape.Cylinder(null, 10, -20, 5, -64, 320);
        for (int x = 0; x <= 20; x++) for (int z = -30; z <= -10; z++)
            assertEquals(cylinder.containsColumn(x, z), a.contains(x, 0, z), x + " " + z);
    }

    @Test void squareIncludesItsCornersAndEdges() {
        Area a = circle("a", 0, 0, 3).withShape(Shape.SQUARE);
        assertTrue(a.contains(3, 0, 3));
        assertTrue(a.contains(-3, 0, -3));
        assertFalse(a.contains(4, 0, 0));
        assertFalse(a.contains(0, 0, -4));
    }

    @Test void radiusZeroIsOneColumnAndTheCapHolds() {
        Area a = circle("a", 5, 5, 0);
        assertTrue(a.contains(5, 0, 5));
        assertFalse(a.contains(6, 0, 5));
        assertEquals(Area.MAX_RADIUS, circle("b", 0, 0, 999_999).radius());
        assertEquals(0, circle("c", 0, 0, -3).radius());
    }

    @Test void heightLimitsAreInclusive() {
        Area a = circle("a", 0, 0, 4).withHeight(60, 80);
        assertTrue(a.contains(0, 60, 0));
        assertTrue(a.contains(0, 80, 0));
        assertFalse(a.contains(0, 59, 0));
        assertFalse(a.contains(0, 81, 0));
        Area swapped = circle("b", 0, 0, 4).withHeight(80, 60);
        assertEquals(60, swapped.minY());
        assertEquals(80, swapped.maxY());
        Area open = a.withoutHeight();
        assertTrue(open.contains(0, -64, 0));
        assertTrue(open.contains(0, 2000, 0));
    }

    @Test void namesFollowOneRule() {
        assertTrue(Area.validName("spawn"));
        assertTrue(Area.validName("market_2-north"));
        assertFalse(Area.validName("Spawn"));
        assertFalse(Area.validName("a b"));
        assertFalse(Area.validName(""));
        assertFalse(Area.validName("x".repeat(33)));
        assertThrows(IllegalArgumentException.class, () -> circle("Bad Name", 0, 0, 1));
    }

    @Test void unsetFlagsInheritAndCopiesDoNotShareState() {
        Map<Flag, FlagState> flags = new EnumMap<>(Flag.class);
        flags.put(Flag.BUILD, FlagState.DENY);
        Area a = Area.create("a", "world", Shape.CIRCLE, 0, 0, 3, "safe", flags);
        flags.put(Flag.PVP, FlagState.DENY);
        assertEquals(FlagState.INHERIT, a.state(Flag.PVP), "the area copied its flags");
        Area b = a.withFlag(Flag.PVP, FlagState.ALLOW);
        assertEquals(FlagState.INHERIT, a.state(Flag.PVP));
        assertEquals(FlagState.ALLOW, b.state(Flag.PVP));
        assertEquals(FlagState.INHERIT, b.withFlag(Flag.PVP, FlagState.INHERIT).state(Flag.PVP));
        assertFalse(b.withFlag(Flag.PVP, FlagState.INHERIT).flags().containsKey(Flag.PVP));
    }

    @Test void kindDecidesTheDefaultPriority() {
        assertEquals(1000, Area.create("s", "world", Shape.CIRCLE, 0, 0, 3, "spawn", Map.of()).priority());
        assertEquals(950, Area.create("s", "world", Shape.CIRCLE, 0, 0, 3, "safe", Map.of()).priority());
        assertThrows(IllegalArgumentException.class, () -> Area.create("s", "world", Shape.CIRCLE, 0, 0, 3, "city", Map.of()));
        Area a = circle("a", 0, 0, 3).withPriority(20_000);
        assertEquals(Area.MAX_PRIORITY, a.priority());
        assertEquals(List.of("estate"), a.yieldTo(), "plots of Vystorm Estates decide inside by default");
    }

    @Test void footprintOrdersSmallerAreasFirst() {
        assertTrue(circle("a", 0, 0, 3).footprint() < circle("b", 0, 0, 4).footprint());
        assertTrue(circle("a", 0, 0, 3).footprint() < circle("a", 0, 0, 3).withShape(Shape.SQUARE).footprint());
        assertTrue(circle("a", 0, 0, 10).withHeight(60, 70).footprint() < circle("a", 0, 0, 10).footprint());
    }

    @Test void flagCyclesDenyAllowInherit() {
        assertEquals(FlagState.ALLOW, FlagState.DENY.next());
        assertEquals(FlagState.INHERIT, FlagState.ALLOW.next());
        assertEquals(FlagState.DENY, FlagState.INHERIT.next());
        assertEquals(FlagState.INHERIT, FlagState.DENY.previous());
        assertEquals(FlagState.DENY, FlagState.parse("deny"));
        assertEquals(FlagState.ALLOW, FlagState.parse("Allow"));
        assertEquals(FlagState.INHERIT, FlagState.parse("inherit"));
        assertNull(FlagState.parse("maybe"));
        assertEquals(Flag.EXPLOSIONS_BLOCKS, Flag.byKey("explosions-blocks"));
        assertNull(Flag.byKey("nothing"));
    }
}
