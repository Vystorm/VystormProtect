package at.esoren.vystormprotect;

/**
 * The border rules on plain coordinates. "Crosses" means: the area that decides the flag at the target denies it and
 * does not contain the source. Movement inside one area and movement out of it stay vanilla.
 */
final class Rules {
    /** Use as {@code toX} when the destination has no location (a hopper minecart that left, a virtual inventory). */
    static final int NOWHERE = Integer.MIN_VALUE;

    private Rules() {}

    /** Fluids, dispensers: the target is in a denying area that does not contain the source. */
    static boolean crosses(AreaIndex index, Flag flag, String world, int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
        Area decider = index.decider(world, toX, toY, toZ, flag);
        return decider != null && decider.state(flag) == FlagState.DENY && !decider.contains(fromX, fromY, fromZ);
    }

    /** Hoppers: the source is in a denying area that does not contain the destination (no destination = outside). */
    static boolean leaves(AreaIndex index, Flag flag, String world, int fromX, int fromY, int fromZ, int toX, int toY, int toZ) {
        Area decider = index.decider(world, fromX, fromY, fromZ, flag);
        if (decider == null || decider.state(flag) != FlagState.DENY) return false;
        return toX == NOWHERE || !decider.contains(toX, toY, toZ);
    }

    /**
     * Pistons: denied when any moved block, any block's new place or the piston head's place lies in an area that
     * denies pistons-cross and does not contain the piston base. {@code dx, dy, dz} is the direction the blocks move.
     */
    static boolean piston(AreaIndex index, String world, int baseX, int baseY, int baseZ, int[][] moved, int dx, int dy, int dz) {
        if (crosses(index, Flag.PISTONS_CROSS, world, baseX, baseY, baseZ, baseX + dx, baseY + dy, baseZ + dz)) return true;
        for (int[] b : moved) {
            if (crosses(index, Flag.PISTONS_CROSS, world, baseX, baseY, baseZ, b[0], b[1], b[2])) return true;
            if (crosses(index, Flag.PISTONS_CROSS, world, baseX, baseY, baseZ, b[0] + dx, b[1] + dy, b[2] + dz)) return true;
        }
        return false;
    }
}
