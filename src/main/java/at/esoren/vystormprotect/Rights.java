package at.esoren.vystormprotect;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * The flags of one area for one player, compiled once per change (with the global groups the area attaches) so that a
 * lookup allocates nothing. Order (the first one that is not INHERIT decides inside this area):
 * <ol>
 *   <li>the player's own entry,</li>
 *   <li>the player's groups, highest group priority first; within one priority DENY wins over ALLOW,</li>
 *   <li>{@code members} (in any group of the area or with an own entry) or {@code non-members},</li>
 *   <li>{@code everyone}: the area's own flags.</li>
 * </ol>
 * INHERIT then goes on to the next area at the block, in the end to vanilla.
 */
final class Rights {
    /** {@code subject}: the group as {@link Subject} names it ({@code g.x} own, {@code w.x} global), for rules kept outside the area. */
    private record Compiled(int priority, Set<UUID> players, String permission, FlagState[] rights, boolean manage, String subject, boolean global) {}

    private final FlagState[] everyone, members, nonMembers;
    private final Map<UUID, FlagState[]> players;
    private final Compiled[] groups;

    private Rights(FlagState[] everyone, FlagState[] members, FlagState[] nonMembers, Map<UUID, FlagState[]> players, Compiled[] groups) {
        this.everyone = everyone;
        this.members = members;
        this.nonMembers = nonMembers;
        this.players = players;
        this.groups = groups;
    }

    /** One rule set by ordinal; a child that is not set takes its parent's state from the same rule set. */
    private static FlagState[] table(Map<Flag, FlagState> m) { return Flag.table(m); }

    /** The own groups of the area plus the attached global groups that exist. */
    static List<Group> groupsOf(Area a, Map<String, Group> globals) {
        List<Group> all = new ArrayList<>(a.groups());
        for (String name : a.extra().attached()) {
            Group g = globals == null ? null : globals.get(name);
            if (g != null) all.add(g);
        }
        return all;
    }

    static Rights of(Area a, Map<String, Group> globals) { return of(a, globals, System.currentTimeMillis() / 1000); }

    /** Players whose place in a group has ended at {@code now} (epoch seconds) are left out. */
    static Rights of(Area a, Map<String, Group> globals, long now) {
        List<Group> all = groupsOf(a, globals);
        int own = a.groups().size();
        List<Compiled> list = new ArrayList<>();
        for (int i = 0; i < all.size(); i++) {
            Group g = all.get(i);
            Set<UUID> in = new java.util.HashSet<>();
            for (UUID id : g.players().keySet()) if (!g.expired(id, now)) in.add(id);
            boolean global = i >= own;
            list.add(new Compiled(g.priority(), Set.copyOf(in), g.permission(), table(g.rights()), g.manage(), global ? Subject.global(g.name()) : Subject.own(g.name()), global));
        }
        list.sort(Comparator.comparingInt(Compiled::priority).reversed());
        Compiled[] compiled = list.toArray(Compiled[]::new);
        Map<UUID, FlagState[]> players = new HashMap<>();
        a.extra().players().forEach((id, e) -> players.put(id, table(e.flags())));
        return new Rights(table(a.flags()), table(a.extra().members()), table(a.extra().nonMembers()), Map.copyOf(players), compiled);
    }

    private static boolean in(Compiled g, UUID id, PlayerView view) {
        return g.players.contains(id) || view != null && view.holds(g.permission);
    }

    /** The decision of this area for the player; INHERIT when nothing here decides. Allocates nothing. */
    FlagState resolve(UUID id, PlayerView view, Flag flag) {
        int i = flag.ordinal();
        if (id == null) return everyone[i];
        FlagState[] own = players.get(id);
        if (own != null && own[i] != FlagState.INHERIT) return own[i];
        boolean member = own != null;
        FlagState level = FlagState.INHERIT;
        int levelPriority = Integer.MIN_VALUE;
        for (Compiled g : groups) {
            if (level != FlagState.INHERIT && g.priority != levelPriority) break;
            if (!in(g, id, view)) continue;
            member = true;
            FlagState r = g.rights[i];
            if (r == FlagState.DENY) { level = FlagState.DENY; levelPriority = g.priority; }
            else if (r == FlagState.ALLOW && level != FlagState.DENY) { level = FlagState.ALLOW; levelPriority = g.priority; }
        }
        if (level != FlagState.INHERIT) return level;
        FlagState subject = member ? members[i] : nonMembers[i];
        if (subject != FlagState.INHERIT) return subject;
        return everyone[i];
    }

    /**
     * The same order for a flag another plugin offers ({@link PluginRules}): the player's own entry, the groups by
     * priority (DENY before ALLOW within one priority), members or non-members, everyone. {@code own} holds the rule
     * sets of this area, {@code globals} those of the global groups. A null player asks the rules for everyone.
     */
    FlagState resolve(UUID id, PlayerView view, PluginRules.Scope own, PluginRules.Scope globals, String key) {
        if (id == null) return own.get(Subject.EVERYONE, key);
        FlagState mine = own.get(Subject.player(id), key);
        if (mine != FlagState.INHERIT) return mine;
        boolean member = players.containsKey(id);
        FlagState level = FlagState.INHERIT;
        int levelPriority = Integer.MIN_VALUE;
        for (Compiled g : groups) {
            if (level != FlagState.INHERIT && g.priority != levelPriority) break;
            if (!in(g, id, view)) continue;
            member = true;
            FlagState r = (g.global ? globals : own).get(g.subject, key);
            if (r == FlagState.DENY) { level = FlagState.DENY; levelPriority = g.priority; }
            else if (r == FlagState.ALLOW && level != FlagState.DENY) { level = FlagState.ALLOW; levelPriority = g.priority; }
        }
        if (level != FlagState.INHERIT) return level;
        FlagState subject = own.get(member ? Subject.MEMBERS : Subject.NON_MEMBERS, key);
        if (subject != FlagState.INHERIT) return subject;
        return own.get(Subject.EVERYONE, key);
    }

    /** In any group of the area or with an own entry. */
    boolean member(UUID id, PlayerView view) {
        if (id == null) return false;
        if (players.containsKey(id)) return true;
        for (Compiled g : groups) if (in(g, id, view)) return true;
        return false;
    }

    /** In a group of the area with the menu right (the built-in manager group or a group with manage on). */
    boolean manages(UUID id, PlayerView view) {
        if (id == null) return false;
        for (Compiled g : groups) if (g.manage && in(g, id, view)) return true;
        return false;
    }
}
