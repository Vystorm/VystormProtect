package at.esoren.vystormprotect;

import static at.esoren.vystormprotect.AreaTest.circle;
import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class RulesTest {
    final Area spawn = circle("spawn", 0, 0, 10);
    final AreaIndex index = AreaIndex.of(List.of(spawn));

    @Test void fluidFromOutsideIntoTheAreaIsDeniedInsideFlowsFreely() {
        assertTrue(Rules.crosses(index, Flag.FLUID_INFLOW, "world", 11, 64, 0, 10, 64, 0), "outside -> inside");
        assertFalse(Rules.crosses(index, Flag.FLUID_INFLOW, "world", 9, 64, 0, 10, 64, 0), "inside -> inside");
        assertFalse(Rules.crosses(index, Flag.FLUID_INFLOW, "world", 10, 64, 0, 11, 64, 0), "inside -> outside");
        assertFalse(Rules.crosses(index, Flag.FLUID_INFLOW, "world", 30, 64, 0, 31, 64, 0), "outside -> outside");
    }

    @Test void fluidBetweenTwoDenyingAreasIsDenied() {
        Area east = circle("east", 21, 0, 10);
        AreaIndex two = AreaIndex.of(List.of(spawn, east));
        assertTrue(Rules.crosses(two, Flag.FLUID_INFLOW, "world", 11, 64, 0, 10, 64, 0));
        assertTrue(Rules.crosses(two, Flag.FLUID_INFLOW, "world", 10, 64, 0, 11, 64, 0));
    }

    @Test void anAreaThatAllowsInflowLetsItIn() {
        AreaIndex open = AreaIndex.of(List.of(spawn.withFlag(Flag.FLUID_INFLOW, FlagState.ALLOW)));
        assertFalse(Rules.crosses(open, Flag.FLUID_INFLOW, "world", 11, 64, 0, 10, 64, 0));
    }

    @Test void pistonOutsidePushingInIsDeniedPistonInsideMayPushOut() {
        // piston base at x 12 facing west, one block at 11 moves to 10 (inside)
        assertTrue(Rules.piston(index, "world", 12, 64, 0, new int[][]{{11, 64, 0}}, -1, 0, 0));
        // the head of an extending piston with no blocks reaches 11 from 12: outside, nothing to deny
        assertFalse(Rules.piston(index, "world", 12, 64, 0, new int[][]{}, -1, 0, 0));
        // base inside at 9 pushing east: block 10 -> 11 leaves the area, allowed
        assertFalse(Rules.piston(index, "world", 9, 64, 0, new int[][]{{10, 64, 0}}, 1, 0, 0));
        // base outside pulling a block that sits inside (retract): the block itself is inside
        assertTrue(Rules.piston(index, "world", 12, 64, 0, new int[][]{{10, 64, 0}}, 1, 0, 0));
        // the head itself enters the area
        assertTrue(Rules.piston(index, "world", 11, 64, 0, new int[][]{}, -1, 0, 0));
    }

    @Test void dispenserOutsideFacingInIsDenied() {
        assertTrue(Rules.crosses(index, Flag.DISPENSE_IN, "world", 11, 64, 0, 10, 64, 0));
        assertFalse(Rules.crosses(index, Flag.DISPENSE_IN, "world", 10, 64, 0, 9, 64, 0));
    }

    @Test void hopperTakingFromInsideToOutsideIsDenied() {
        assertTrue(Rules.leaves(index, Flag.HOPPER_OUT, "world", 10, 64, 0, 11, 64, 0));
        assertFalse(Rules.leaves(index, Flag.HOPPER_OUT, "world", 10, 64, 0, 9, 64, 0));
        assertFalse(Rules.leaves(index, Flag.HOPPER_OUT, "world", 20, 64, 0, 21, 64, 0));
        assertTrue(Rules.leaves(index, Flag.HOPPER_OUT, "world", 10, 64, 0, Integer.MIN_VALUE, 0, 0), "no destination location counts as outside");
    }

    @Test void explosionListKeepsOnlyOutsideBlocks() {
        List<int[]> blocks = new ArrayList<>();
        for (int x = 6; x <= 14; x++) blocks.add(new int[]{x, 64, 0});
        blocks.removeIf(b -> index.denies("world", b[0], b[1], b[2], Flag.EXPLOSIONS_BLOCKS));
        assertEquals(List.of(11, 12, 13, 14), blocks.stream().map(b -> b[0]).toList());
    }
}
