package at.esoren.vystormprotect;

import java.util.Set;

/**
 * What the guard knows about one online player without asking the permission system: the group permission nodes the
 * player holds and the flags whose bypass node ({@code vystormprotect.bypass.<flag>}) the player holds. Built on join,
 * on a short timer and after every change of the groups; block events only read it. Immutable.
 */
record PlayerView(Set<String> nodes, boolean[] bypass) {
    static final PlayerView NONE = new PlayerView(Set.of(), new boolean[Flag.values().length]);

    PlayerView {
        nodes = Set.copyOf(nodes);
        bypass = bypass == null || bypass.length != Flag.values().length ? new boolean[Flag.values().length] : bypass.clone();
    }

    boolean holds(String node) { return !node.isEmpty() && nodes.contains(node); }

    boolean bypasses(Flag f) { return bypass[f.ordinal()]; }

    static String bypassNode(Flag f) { return "vystormprotect.bypass." + f.key; }

    @Override public boolean equals(Object o) { return o instanceof PlayerView v && v.nodes.equals(nodes) && java.util.Arrays.equals(v.bypass, bypass); }
    @Override public int hashCode() { return nodes.hashCode() * 31 + java.util.Arrays.hashCode(bypass); }
}
