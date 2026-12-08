package at.esoren.vystormprotect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * The public region of one world (0.7.0): the rules for every block of that world that no area covers, the normal world.
 * Owner rule 2026-11-28: it blocks nothing until it is explicitly switched on. Out of the box every flag is unset and the
 * switch {@link #active()} is off; while it is off (or nothing is set) the region is not in the lookup at all.
 *
 * <p>Order at a block: the areas that cover it decide first (priority, then the older one); a flag every one of them
 * leaves on inherit goes on to this region, and when the region does not set it either, to vanilla. That is what
 * "inherit" always meant ("the area below, in the end vanilla"); the public region is the last thing below every area.
 *
 * <p>What it holds: flags for everyone, permission groups (players who hold the group's node) with their own flags, and
 * the lists that make sense world-wide. It has no people, no roles, no managers and no geometry. Flags that need a
 * border ({@link #HIDDEN}) and the value flags are not offered. Immutable.
 */
final class PublicRegion {
    /** The name of the compiled area; never a valid area name, so it cannot meet a real area. */
    static final String NAME = "@public";
    /** The node of a public group by default: the same name means the same node in every world. */
    static final String NODE = "vystormprotect.public.";

    /**
     * Flags that need a border or only act through Core's published regions, so they mean nothing world-wide: walking
     * in and out (entry, exit and their vehicle and teleport forms, the entry messages), flight (given and taken when a
     * player crosses a border), the "-in"/"-out" flags of things crossing a border (fluids, pistons, dispensers, hoppers,
     * falling blocks, growing trees, sponges) and winter (read by the Winter plugin from the published region).
     */
    static final Set<Flag> HIDDEN = Collections.unmodifiableSet(EnumSet.of(
            Flag.ENTRY, Flag.EXIT, Flag.ENTRY_VEHICLE, Flag.EXIT_VEHICLE, Flag.ENTRY_TELEPORT, Flag.EXIT_TELEPORT, Flag.ENTRY_MESSAGES,
            Flag.FLIGHT, Flag.FLUID_INFLOW, Flag.PISTONS_CROSS, Flag.DISPENSE_IN, Flag.HOPPER_OUT, Flag.FALLING_BLOCKS_IN,
            Flag.GROWTH_IN, Flag.SPONGES_IN, Flag.WINTER));

    /**
     * The lists offered world-wide: blocks that may not be placed or broken, items that may not be used, mob types and
     * spawn reasons. Effects (given on entry) need a border; command lists are left out on purpose: a world-wide command
     * block is the job of a permission plugin and could take other plugins' admin commands away from everyone.
     */
    static final Set<ListRule> LISTS = Collections.unmodifiableSet(EnumSet.of(
            ListRule.BLOCK_PLACE, ListRule.BLOCK_BREAK, ListRule.ITEM_USE, ListRule.SPAWN_TYPES, ListRule.SPAWN_REASONS));

    static boolean offered(Flag f) { return f != null && !HIDDEN.contains(f); }
    static boolean offered(ListRule r) { return r != null && LISTS.contains(r); }

    /** The flags of the menu and the commands, in menu order. */
    static List<Flag> flags(Flag.Group g) {
        List<Flag> out = new ArrayList<>();
        for (Flag f : g.ordered()) if (offered(f)) out.add(f);
        return out;
    }

    private final String world;
    private final boolean active;
    private final Map<Flag, FlagState> flags;
    private final Map<String, Group> groups;
    private final Map<ListRule, ListRule.Value> lists;
    private final Area area;

    PublicRegion(String world, boolean active, Map<Flag, FlagState> flags, Map<String, Group> groups, Map<ListRule, ListRule.Value> lists) {
        this.world = Objects.requireNonNull(world, "world");
        this.active = active;
        this.flags = clean(flags);
        Map<String, Group> g = new LinkedHashMap<>();
        if (groups != null) groups.forEach((k, v) -> { if (v != null && !Group.builtIn(v)) g.put(v.name(), group(v)); });
        this.groups = Collections.unmodifiableMap(g);
        EnumMap<ListRule, ListRule.Value> l = new EnumMap<>(ListRule.class);
        // deny lists only: an allow list here would let listed blocks or mobs through the deny of every area that sets
        // no list of its own, and areas must decide first (review 2026-11-28)
        if (lists != null) lists.forEach((k, v) -> { if (offered(k) && v != null && !v.items().isEmpty()) l.put(k, v.allow() ? v.withAllow(false) : v); });
        this.lists = Collections.unmodifiableMap(l);
        this.area = Area.wide(world, this.flags, this.groups, this.lists);
    }

    /** Nothing set, switched off: what every world has until an admin touches it. */
    static PublicRegion empty(String world) { return new PublicRegion(world, false, null, null, null); }

    /** Only offered flags, never inherit. */
    private static Map<Flag, FlagState> clean(Map<Flag, FlagState> m) {
        EnumMap<Flag, FlagState> copy = new EnumMap<>(Flag.class);
        if (m != null) m.forEach((f, s) -> { if (offered(f) && s != null && s != FlagState.INHERIT) copy.put(f, s); });
        return Collections.unmodifiableMap(copy);
    }

    /** A group as the public region keeps it: by permission only (no players, no end times), never the menu right. */
    static Group group(Group g) { return new Group(g.name(), g.priority(), g.permission(), Map.of(), clean(g.rights()), false, Map.of()); }

    /** A new public group with the default node {@code vystormprotect.public.<name>} and no rights yet. */
    static Group newGroup(String name) { return new Group(name, 0, NODE + name, Map.of(), Map.of(), false, Map.of()); }

    String world() { return world; }
    /** The master switch: only while it is on does anything set here act. */
    boolean active() { return active; }
    Map<Flag, FlagState> flags() { return flags; }
    Map<String, Group> groups() { return groups; }
    Map<ListRule, ListRule.Value> lists() { return lists; }
    /** The compiled form for the lookups (everyone, the groups, the lists). */
    Area area() { return area; }

    FlagState own(Flag f) { return flags.getOrDefault(f, FlagState.INHERIT); }
    ListRule.Value list(ListRule r) { return lists.getOrDefault(r, ListRule.Value.EMPTY); }

    /** Whether anything is set (flags, a group, a list). */
    boolean anything() { return !flags.isEmpty() || !groups.isEmpty() || !lists.isEmpty(); }

    /** Whether it changes anything right now: switched on and something set. Only then is it in the lookup. */
    boolean acts() { return active && anything(); }

    /** What is stored: nothing for a region that is off and empty (the default). */
    boolean isDefault() { return !active && !anything(); }

    /** Flags set for everyone plus rights set in groups plus lists: the "n set" of the menu badge. */
    int setCount() {
        int n = flags.size() + lists.size();
        for (Group g : groups.values()) n += g.rights().size();
        return n;
    }

    PublicRegion withActive(boolean on) { return new PublicRegion(world, on, flags, groups, lists); }

    PublicRegion withFlag(Flag f, FlagState s) {
        EnumMap<Flag, FlagState> next = new EnumMap<>(Flag.class);
        next.putAll(flags);
        if (s == null || s == FlagState.INHERIT) next.remove(f); else next.put(f, s);
        return new PublicRegion(world, active, next, groups, lists);
    }

    PublicRegion withFlags(Map<Flag, FlagState> all) { return new PublicRegion(world, active, all, groups, lists); }

    PublicRegion withGroup(Group g) {
        Map<String, Group> next = new LinkedHashMap<>(groups);
        next.put(g.name(), g);
        return new PublicRegion(world, active, flags, next, lists);
    }

    PublicRegion withoutGroup(String name) {
        Map<String, Group> next = new LinkedHashMap<>(groups);
        next.remove(name);
        return new PublicRegion(world, active, flags, next, lists);
    }

    PublicRegion withList(ListRule r, ListRule.Value v) {
        EnumMap<ListRule, ListRule.Value> next = new EnumMap<>(ListRule.class);
        next.putAll(lists);
        if (v == null) next.remove(r); else next.put(r, v);
        return new PublicRegion(world, active, flags, groups, next);
    }

    /** The same settings for another world; that world keeps its own switch (copying never switches a region on). */
    PublicRegion copyTo(String other, boolean otherActive) { return new PublicRegion(other, otherActive, flags, groups, lists); }

    /**
     * What switching this region on would block for players everywhere outside the areas: the player flags (building,
     * using, moving: {@link Flag#player}) that everyone or a group is denied, and the deny lists with entries. The menu
     * shows them and asks once before it switches on. Flags that only refuse world events (fire, explosions, spawns)
     * and PvP are not listed: they block no player's own action.
     */
    List<String> blocking() {
        List<String> out = new ArrayList<>();
        for (Flag f : Flag.values()) {
            // chat-receive is no player flag (the bypass toggle does not lift it) but silences players: asked too
            if (!(f.player || f == Flag.CHAT_RECEIVE) || HIDDEN.contains(f)) continue;
            boolean denied = area.state(f) == FlagState.DENY;
            if (!denied) for (Group g : groups.values()) if (Flag.table(g.rights())[f.ordinal()] == FlagState.DENY) { denied = true; break; }
            if (denied) out.add(f.key);
        }
        for (ListRule r : List.of(ListRule.BLOCK_PLACE, ListRule.BLOCK_BREAK, ListRule.ITEM_USE)) {
            ListRule.Value v = lists.get(r);
            if (v != null && !v.allow() && !v.items().isEmpty()) out.add(r.key);
        }
        return out;
    }

    /** The flags that act for everyone right now (after parents), for {@code /protect info} and the menu. */
    List<String> activeFlags() {
        List<String> out = new ArrayList<>();
        if (!acts()) return out;
        for (Flag f : Flag.values()) {
            FlagState s = area.state(f);
            if (s != FlagState.INHERIT && !HIDDEN.contains(f)) out.add(f.key + "=" + s.key());
        }
        return out;
    }

    /**
     * The flags the area leaves on inherit for everyone that this region sets while it acts: there they fall through to
     * the public region (unless an area below sets them). Empty while the region is off or belongs to another world.
     */
    List<String> fallThrough(Area a) {
        List<String> out = new ArrayList<>();
        if (!acts() || a == null || !a.world().equals(world)) return out;
        for (Flag f : Flag.values()) {
            FlagState mine = area.state(f);
            if (a.state(f) == FlagState.INHERIT && mine != FlagState.INHERIT && offered(f)) out.add(f.key + "=" + mine.key());
        }
        return out;
    }

    /** A short hash of {@link #blocking()}: a switch-on click that was shown another list is refused. */
    String blockingStamp() { return Integer.toHexString(String.join(",", blocking()).hashCode()); }

    @Override public boolean equals(Object o) {
        return o instanceof PublicRegion p && p.world.equals(world) && p.active == active && p.flags.equals(flags) && p.groups.equals(groups) && p.lists.equals(lists);
    }

    @Override public int hashCode() { return Objects.hash(world, active, flags, groups, lists); }

    @Override public String toString() { return "PublicRegion[" + world + (active ? " on " : " off ") + flags + "]"; }
}
