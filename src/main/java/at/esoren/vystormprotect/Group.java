package at.esoren.vystormprotect;

import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * A group with rights: players added by hand and/or everyone who holds {@link #permission()} (empty: nobody by
 * permission). {@link #rights()} are ALLOW or DENY per flag for the group's players inside an area; missing = INHERIT.
 * {@link #manage()}: the group's players may also change the area (like the built-in manager group). A group is either
 * an area's own group or a global one that areas attach. {@link #until()}: players whose place in the group ends, as
 * epoch seconds (a player without an entry stays until removed). Immutable.
 */
record Group(String name, int priority, String permission, Map<UUID, String> players, Map<Flag, FlagState> rights, boolean manage,
             Map<UUID, Long> until) {
    static final int MAX_PRIORITY = 1000, MAX_PLAYERS = 512;
    /** The built-in groups of every area (the roles of 0.2.0). */
    static final String BUILDER = "builder", MANAGER = "manager";
    static final List<String> PRESETS = List.of("builder", "visitor", "manager", "build-only");

    Group {
        if (!Area.validName(name)) throw new IllegalArgumentException("group name must match [a-z0-9_-]{1,32}: " + name);
        priority = Math.clamp(priority, 0, MAX_PRIORITY);
        permission = permission == null ? "" : permission.trim();
        players = players == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(players));
        EnumMap<Flag, FlagState> copy = new EnumMap<>(Flag.class);
        if (rights != null) rights.forEach((f, s) -> { if (f != null && s != null && s != FlagState.INHERIT) copy.put(f, s); });
        rights = Collections.unmodifiableMap(copy);
        Map<UUID, Long> ends = new LinkedHashMap<>();
        if (until != null) for (var e : until.entrySet()) if (e.getValue() != null && e.getValue() > 0 && players.containsKey(e.getKey())) ends.put(e.getKey(), e.getValue());
        until = Collections.unmodifiableMap(ends);
    }

    Group(String name, int priority, String permission, Map<UUID, String> players, Map<Flag, FlagState> rights, boolean manage) {
        this(name, priority, permission, players, rights, manage, Map.of());
    }

    static String defaultPermission(String name) { return defaultPermission(null, name); }

    /**
     * The default node of a group: {@code vystormprotect.group.<name>} for a global group,
     * {@code vystormprotect.group.<area>.<name>} for an area's own group. Group names have no dots, so an area's group
     * never shares its node with a global group or with the same-named group of another area.
     */
    static String defaultPermission(String area, String name) {
        String g = name.toLowerCase(Locale.ROOT);
        return "vystormprotect.group." + (area == null || area.isEmpty() ? g : area.toLowerCase(Locale.ROOT) + "." + g);
    }

    /** A new global group with a preset's rights and the default permission node. */
    static Group create(String name, String preset) { return create(null, name, preset); }

    /** A new group with a preset's rights and the default node; {@code area} null for a global group. */
    static Group create(String area, String name, String preset) {
        return new Group(name, 0, defaultPermission(area, name), Map.of(), presetRights(preset), "manager".equals(preset));
    }

    /** What "Set the rights to" shows for rights that equal no preset. */
    static final String CUSTOM = "custom";

    /**
     * The preset the group's rights equal (a child that follows its parent counts as the parent's state; the menu right
     * tells builder from manager), {@link #CUSTOM} for other rights, null when no right is set.
     */
    String preset() {
        if (rights.isEmpty() && !manage) return null;
        FlagState[] mine = Flag.table(rights);
        for (String p : PRESETS)
            if (manage == "manager".equals(p) && java.util.Arrays.equals(mine, Flag.table(presetRights(p)))) return p;
        return CUSTOM;
    }

    /** The built-in group of a role, without players and without a permission node. */
    static Group builtIn(String name) {
        return new Group(name, MANAGER.equals(name) ? 20 : 10, "", Map.of(), presetRights(MANAGER.equals(name) ? "manager" : "builder"), MANAGER.equals(name));
    }

    static boolean builtIn(Group g) { return g != null && (BUILDER.equals(g.name()) || MANAGER.equals(g.name())); }

    /**
     * Builder: every player flag allowed (building, using, moving: what the bypass toggle lifts). Visitor: doors and
     * buttons only. Manager: as builder. Null for an unknown preset.
     */
    static Map<Flag, FlagState> presetRights(String preset) {
        Map<Flag, FlagState> m = new EnumMap<>(Flag.class);
        switch (preset == null ? "" : preset) {
            case "builder", "manager" -> { for (Flag f : Flag.values()) if (f.player) m.put(f, FlagState.ALLOW); }
            case "build-only" -> {
                for (Flag flag : List.of(Flag.BUILD, Flag.INTERACT_DOORS, Flag.INTERACT_BUTTONS, Flag.INTERACT_CONTAINERS,
                        Flag.INTERACT_REDSTONE, Flag.USE_ITEMS)) m.put(flag, FlagState.ALLOW);
            }
            case "visitor" -> { m.put(Flag.INTERACT_DOORS, FlagState.ALLOW); m.put(Flag.INTERACT_BUTTONS, FlagState.ALLOW); }
            default -> { return null; }
        }
        return m;
    }

    FlagState right(Flag f) { return rights.getOrDefault(f, FlagState.INHERIT); }

    /** The end of the player's place in the group (epoch seconds), 0 for none. */
    long until(UUID id) { Long t = until.get(id); return t == null ? 0 : t; }

    /** Whether the player's place has ended at {@code now} (epoch seconds). */
    boolean expired(UUID id, long now) { long t = until(id); return t > 0 && t <= now; }

    /** The players whose place has not ended at {@code now}. */
    boolean holds(UUID id, long now) { return players.containsKey(id) && !expired(id, now); }

    Group withPriority(int p) { return new Group(name, p, permission, players, rights, manage, until); }
    Group withPermission(String node) { return new Group(name, priority, node, players, rights, manage, until); }
    Group withManage(boolean on) { return new Group(name, priority, permission, players, rights, on, until); }
    Group withRights(Map<Flag, FlagState> all) { return new Group(name, priority, permission, players, all, manage, until); }

    Group withRight(Flag f, FlagState s) {
        EnumMap<Flag, FlagState> next = new EnumMap<>(Flag.class);
        next.putAll(rights);
        if (s == null || s == FlagState.INHERIT) next.remove(f); else next.put(f, s);
        return withRights(next);
    }

    /** The preset's rights; the manager preset also gives the menu right. */
    Group withPreset(String preset) {
        Map<Flag, FlagState> r = presetRights(preset);
        return r == null ? this : new Group(name, priority, permission, players, r, "manager".equals(preset), until);
    }

    /** Adds the player (or renames them) and keeps the end their place had. */
    Group withPlayer(UUID id, String player) { return withPlayer(id, player, until(id)); }

    /** Adds the player with an end ({@code endsAt} epoch seconds; 0: until removed). */
    Group withPlayer(UUID id, String player, long endsAt) {
        Map<UUID, String> next = new LinkedHashMap<>(players);
        next.put(id, player == null || player.isBlank() ? id.toString().substring(0, 8) : player);
        Map<UUID, Long> ends = new LinkedHashMap<>(until);
        if (endsAt > 0) ends.put(id, endsAt); else ends.remove(id);
        return new Group(name, priority, permission, next, rights, manage, ends);
    }

    Group withoutPlayer(UUID id) {
        if (!players.containsKey(id)) return this;
        Map<UUID, String> next = new LinkedHashMap<>(players);
        next.remove(id);
        Map<UUID, Long> ends = new LinkedHashMap<>(until);
        ends.remove(id);
        return new Group(name, priority, permission, next, rights, manage, ends);
    }

    /** Without the players whose place has ended at {@code now}; the same group when nobody's has. */
    Group withoutExpired(long now) {
        Group out = this;
        for (var e : until.entrySet()) if (e.getValue() <= now) out = out.withoutPlayer(e.getKey());
        return out;
    }

    /** The earliest end after {@code now}, or 0. */
    long nextEnd(long now) {
        long next = 0;
        for (long t : until.values()) if (t > now && (next == 0 || t < next)) next = t;
        return next;
    }
}
