package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.bukkit.Location;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** The rights per flag (0.6.0): the table, the owner's three rules, parent and child, and every kind of write. */
class SetRightsTest {
    /**
     * A player as Bukkit's PermissibleBase sees him: the defaults of the declared nodes (true, or op), then the set nodes
     * in order with their children (a later entry wins), {@code isPermissionSet} true for both, ops true for the rest.
     */
    static Player bukkit(boolean op, Map<String, Boolean> set) {
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getName()).thenReturn(op ? "Op" : "Manager");
        when(p.isOp()).thenReturn(op);
        when(p.getLocation()).thenReturn(new Location(Fakes.WORLD, 0.5, 64, 0.5));
        when(p.getWorld()).thenReturn(Fakes.WORLD);
        Map<String, Boolean> eff = new HashMap<>();
        for (SetRights.Node n : SetRights.leaves()) if (!n.adminGrade() || op) eff.put(n.node(), true);
        if (op) { eff.put(ProtectPlugin.ADMIN, true); eff.put(ProtectPlugin.BYPASS, true); }
        set.forEach((k, v) -> apply(eff, k, v));
        when(p.hasPermission(anyString())).thenAnswer(i -> eff.getOrDefault((String) i.getArgument(0), op));
        when(p.isPermissionSet(anyString())).thenAnswer(i -> eff.containsKey((String) i.getArgument(0)));
        return p;
    }

    private static void apply(Map<String, Boolean> eff, String node, boolean value) {
        eff.put(node, value);
        List<String> children = SetRights.parents().get(node);
        if (children != null) for (String c : children) apply(eff, c, value);
    }

    static Player manager() { return bukkit(false, Map.of()); }

    static Map<String, Boolean> set(Object... pairs) {
        Map<String, Boolean> m = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) m.put((String) pairs[i], (Boolean) pairs[i + 1]);
        return m;
    }

    static final String PVP = SetRights.node(Flag.PVP), FLIGHT = SetRights.node(Flag.FLIGHT), GAME_MODE = SetRights.node(Rule.GAME_MODE);

    // ---- the table ----------------------------------------------------------------------------------------------------

    @Test void everyFlagHasANodeAndExactlyOneCategory() {
        Map<String, List<String>> parents = SetRights.parents();
        for (Flag f : Flag.values()) {
            String node = SetRights.node(f);
            assertEquals("vystormprotect.flag.set." + f.key, node);
            List<String> in = new ArrayList<>();
            for (var e : parents.entrySet()) if (e.getKey().startsWith(SetRights.CATEGORY) && e.getValue().contains(node)) in.add(e.getKey());
            String want = SetRights.adminGrade(node) ? SetRights.ADMIN_CATEGORY : SetRights.CATEGORY + f.group.key();
            assertEquals(List.of(want), in, f.key);
        }
        assertEquals(Flag.values().length + Rule.values().length + ListRule.values().length + SetRights.Edit.values().length, SetRights.leaves().size());
        for (Rule r : Rule.values()) assertTrue(parents.get(SetRights.VALUE_ALL).contains(SetRights.node(r)), r.key);
        for (ListRule r : ListRule.values()) assertTrue(parents.get(SetRights.LIST_ALL).contains(SetRights.node(r)), r.key);
        // 0.7.0: the public region is not part of "every area edit" (who held area.edit.all gains no world-wide rule)
        for (SetRights.Edit e : SetRights.Edit.values()) assertEquals(e != SetRights.Edit.PUBLIC, parents.get(SetRights.EDIT_ALL).contains(e.node()), e.key);
        List<String> all = parents.get(SetRights.FLAG_ALL);
        for (Flag.Group g : Flag.Group.values()) assertTrue(all.contains(SetRights.CATEGORY + g.key()), g.key());
        assertFalse(all.contains(SetRights.ADMIN_CATEGORY), "all flags: not the admin values, lists and edits");
        for (Flag f : List.of(Flag.FLIGHT, Flag.INVINCIBLE, Flag.KEEP_INVENTORY, Flag.KEEP_XP)) assertTrue(all.contains(SetRights.node(f)), f.key);
    }

    @Test void theAdminGradeGroupIsExactlyTheOwnersList() {
        Set<String> want = new TreeSet<>();
        for (String f : List.of("invincible", "keep-inventory", "keep-xp", "flight")) want.add("vystormprotect.flag.set." + f);
        for (String v : List.of("game-mode", "heal-amount", "heal-every", "heal-min", "heal-max", "feed-amount", "feed-every", "feed-min", "feed-max",
                "time-lock", "weather-lock", "walk-speed", "respawn-location", "entry-target")) want.add("vystormprotect.value.set." + v);
        for (String l : List.of("effects", "commands-blocked", "commands-allowed")) want.add("vystormprotect.list.set." + l);
        // 0.7.0: the public region (owner 2026-11-28: admin-grade, it acts on the whole world outside the areas)
        for (String e : List.of("centre", "world", "radius-over-cap", "public")) want.add("vystormprotect.area.edit." + e);
        assertEquals(want, new TreeSet<>(SetRights.ADMIN_GRADE.keySet()));
        assertEquals(want, new TreeSet<>(SetRights.parents().get(SetRights.ADMIN_CATEGORY)));
        for (String r : SetRights.ADMIN_GRADE.values()) assertFalse(r.isBlank());
        // what stays default true: the messages, the other lists and area parts
        for (String n : List.of(SetRights.node(Rule.GREETING), SetRights.node(Rule.FAREWELL), SetRights.node(Rule.MESSAGE_WHERE),
                SetRights.node(ListRule.BLOCK_BREAK), SetRights.node(ListRule.SPAWN_TYPES), SetRights.Edit.RADIUS.node(), SetRights.Edit.PEOPLE.node(), PVP))
            assertTrue(SetRights.defaultTrue(n), n);
        for (String n : want) assertFalse(SetRights.defaultTrue(n), n);
    }

    // ---- the owner's rules ----------------------------------------------------------------------------------------------

    @Test void rule1AnOpWithNothingSetMayChangeEverything() {
        Player op = bukkit(true, Map.of());
        for (SetRights.Node n : SetRights.leaves()) assertTrue(SetRights.may(op, n.node()), n.node());
    }

    @Test void rule2ASetNodeDecidesAlsoForAnOp() {
        assertTrue(SetRights.may(bukkit(true, set(FLIGHT, true)), FLIGHT), "granted");
        assertFalse(SetRights.may(bukkit(true, set(FLIGHT, false)), FLIGHT), "negated on the op");
        assertTrue(SetRights.may(bukkit(true, set(FLIGHT, false)), PVP), "only that node");
        Player noMobs = bukkit(true, set(SetRights.CATEGORY + "mobs", false));
        assertFalse(SetRights.may(noMobs, SetRights.node(Flag.MONSTER_SPAWN)), "a negated category negates its flags");
        assertTrue(SetRights.may(noMobs, PVP));
        // a node on the flag itself after its category wins
        assertTrue(SetRights.may(bukkit(false, set(SetRights.CATEGORY + "mobs", false, SetRights.node(Flag.RAIDS), true)), SetRights.node(Flag.RAIDS)));
    }

    @Test void rule3WhatManagersHadStaysUntilItIsNegated() {
        Player m = manager();
        assertTrue(SetRights.may(m, PVP));
        assertTrue(SetRights.may(m, SetRights.node(Rule.GREETING)));
        assertTrue(SetRights.may(m, SetRights.Edit.SHAPE.node()));
        assertFalse(SetRights.may(m, FLIGHT), "admin-grade: op only");
        assertFalse(SetRights.may(m, GAME_MODE));
        assertFalse(SetRights.may(m, SetRights.Edit.CENTRE.node()));
        assertFalse(SetRights.may(bukkit(false, set(PVP, false)), PVP), "negated for a player");
        Player lead = bukkit(false, set(SetRights.ADMIN_CATEGORY, true));
        assertTrue(SetRights.may(lead, FLIGHT), "the admin category gives them back");
        assertTrue(SetRights.may(lead, GAME_MODE));
        assertTrue(SetRights.may(lead, SetRights.Edit.WORLD.node()));
        assertTrue(SetRights.may(bukkit(false, set(SetRights.FLAG_ALL, true)), FLIGHT), "all flags means all");
        assertFalse(SetRights.may(bukkit(false, set(SetRights.FLAG_ALL, true)), GAME_MODE), "flags only");
    }

    @Test void adminsAndTheConsoleAreNotLimitedUnlessANodeIsNegated() {
        CommandSender console = mock(CommandSender.class);
        for (SetRights.Node n : SetRights.leaves()) assertTrue(SetRights.may(console, n.node()), n.node());
        Player admin = bukkit(false, set(ProtectPlugin.ADMIN, true));
        assertTrue(SetRights.may(admin, FLIGHT), "an admin who is not op gets the admin-grade nodes too");
        assertTrue(SetRights.may(admin, SetRights.Edit.RADIUS_OVER_CAP.node()));
        assertFalse(SetRights.may(bukkit(false, set(ProtectPlugin.ADMIN, true, FLIGHT, false)), FLIGHT));
        // Fakes' admin (as the older menu tests use him)
        assertTrue(SetRights.may(Fakes.player(0, 64, 0, ProtectPlugin.ADMIN), GAME_MODE));
        assertFalse(SetRights.may(Fakes.player(0, 64, 0), GAME_MODE));
        assertTrue(SetRights.may(Fakes.player(0, 64, 0), PVP));
    }

    // ---- parent and child -----------------------------------------------------------------------------------------------

    @Test void aParentNeedsEveryChildThatFollowsIt() {
        Player m = bukkit(false, set(SetRights.node(Flag.SPAWN_EGGS), false));
        Area a = Fakes.spawn();
        assertEquals(FlagState.INHERIT, a.own(Flag.SPAWN_EGGS), "the spawn preset leaves spawn-eggs to use-items");
        SetRights.Denial d = SetRights.check(m, a, a.withFlag(Flag.USE_ITEMS, FlagState.ALLOW), Map.of(), 0);
        assertNotNull(d);
        assertEquals(SetRights.Kind.FLAG, d.kind());
        assertEquals("use-items", d.key());
        assertEquals("spawn-eggs", d.child());
        assertEquals(SetRights.node(Flag.SPAWN_EGGS), d.node());
        // the menu shows the same lock on the parent row, naming the child
        SetRights.Denial lock = SetRights.flagLock(m, Flag.USE_ITEMS, a.flags());
        assertNotNull(lock);
        assertEquals("spawn-eggs", lock.child());
        // a child set on its own does not follow, so the parent is free
        Area own = a.withFlag(Flag.SPAWN_EGGS, FlagState.DENY);
        assertNull(SetRights.check(m, own, own.withFlag(Flag.USE_ITEMS, FlagState.ALLOW), Map.of(), 0));
        assertNull(SetRights.flagLock(m, Flag.USE_ITEMS, own.flags()));
        // a grandchild through a child that inherits (build > ... ) and the child row itself
        assertNotNull(SetRights.flagLock(m, Flag.SPAWN_EGGS, a.flags()));
        Player noAnvil = bukkit(false, set(SetRights.node(Flag.ANVIL), false));
        SetRights.Denial deep = SetRights.flagLock(noAnvil, Flag.INTERACT_CONTAINERS, Map.of());
        assertNotNull(deep, "anvil follows workstations which follows interact-containers");
        assertEquals("anvil", deep.child());
    }

    // ---- every write ------------------------------------------------------------------------------------------------------

    record Write(String name, UnaryOperator<Area> change) {}

    static final UUID ALEX = UUID.nameUUIDFromBytes("alex".getBytes()), BEA = UUID.nameUUIDFromBytes("bea".getBytes()), BOB = UUID.nameUUIDFromBytes("bob".getBytes());

    /** A spawn area with a height range, a manager and an own group, so that every mutator changes something. */
    static Area base() {
        return Fakes.spawn().withHeight(50, 90).withMember(new Member(BEA, "Bea", Member.Role.MANAGER)).withGroup(Group.create("spawn", "shop", "visitor"));
    }

    /** Every way an area can change, one per mutator of {@link Area} (and both sides of the ones with a choice). */
    static List<Write> writes() {
        return List.of(
                new Write("withShape", a -> a.withShape(Shape.SQUARE)),
                new Write("withRadius", a -> a.withRadius(a.radius() + 1)),
                new Write("withCentre", a -> a.withCentre(a.world(), a.x() + 5, a.z())),
                new Write("withCentre:world", a -> a.withCentre("world_nether", a.x(), a.z())),
                new Write("withHeight", a -> a.withHeight(10, 20)),
                new Write("withoutHeight", a -> a.withoutHeight()),
                new Write("withKind", a -> a.withKind("safe")),
                new Write("withPriority", a -> a.withPriority(5)),
                new Write("withYieldTo", a -> a.withYieldTo(List.of())),
                new Write("withDifficulty", a -> a.withDifficulty("peaceful-zone")),
                new Write("withFlags", a -> a.withFlags(Presets.of("arena"))),
                new Write("withFlag", a -> a.withFlag(Flag.PVP, FlagState.ALLOW)),
                new Write("withSubjectFlag", a -> a.withSubjectFlag(Subject.MEMBERS, Flag.PVP, FlagState.ALLOW)),
                new Write("withSubjectFlag:non-members", a -> a.withSubjectFlag(Subject.NON_MEMBERS, Flag.ENTRY, FlagState.DENY)),
                new Write("withPlayerFlag", a -> a.withPlayerFlag(ALEX, "Alex", Flag.BUILD, FlagState.ALLOW)),
                new Write("withValue", a -> a.withValue(Rule.GREETING, "Hi")),
                new Write("withList", a -> a.withList(ListRule.BLOCK_BREAK, a.list(ListRule.BLOCK_BREAK).with("STONE"))),
                new Write("withGroup", a -> a.withGroup(Group.create(a.name(), "cafe", "visitor"))),
                new Write("withGroup:rights", a -> a.withGroup(a.group(Group.BUILDER).withRight(Flag.PVP, FlagState.ALLOW))),
                new Write("withoutGroup", a -> a.withoutGroup("shop")),
                new Write("withAttached", a -> a.withAttached(List.of("staff"))),
                new Write("withMember", a -> a.withMember(new Member(ALEX, "Alex", Member.Role.BUILDER))),
                new Write("withMembers", a -> a.withMembers(Map.of(ALEX, new Member(ALEX, "Alex", Member.Role.MANAGER)))),
                new Write("withoutMember", a -> a.withoutMember(BEA)),
                new Write("withoutExpired", a -> a.withGroup(a.group(Group.BUILDER).withPlayer(ALEX, "Alex", 100).withPlayer(BOB, "Bob", 0)).withoutExpired(200)),
                new Write("withExtra", a -> a.withExtra(new Area.Extra(null, null, Map.of(Flag.FIRE, FlagState.DENY), null, null, null, null))),
                new Write("withName", a -> a.withName("other")),
                new Write("withCreated", a -> a.withCreated(a.created() + 7)));
    }

    /** Area's own mutators, by name: a new one must be added to {@link #writes()} (and so to the check). */
    @Test void theListOfWritesCoversEveryMutatorOfArea() {
        Set<String> mutators = new TreeSet<>();
        for (var m : Area.class.getDeclaredMethods())
            if ((m.getName().startsWith("with") || m.getName().startsWith("without")) && m.getReturnType() == Area.class && !m.isSynthetic()) mutators.add(m.getName());
        Set<String> covered = new TreeSet<>();
        for (Write w : writes()) covered.add(w.name().contains(":") ? w.name().substring(0, w.name().indexOf(':')) : w.name());
        assertEquals(mutators, covered);
    }

    /** A player for whom every right and the admin node are negated. */
    static Player nobody() {
        Map<String, Boolean> all = new LinkedHashMap<>();
        for (SetRights.Node n : SetRights.leaves()) all.put(n.node(), false);
        all.put(ProtectPlugin.ADMIN, false);
        return bukkit(true, all);
    }

    @Test void everyWriteIsCheckedNoneSlipsThrough() {
        Area base = base();
        Map<String, Group> globals = Map.of("staff", Group.create("staff", "builder"));
        Player nobody = nobody();
        for (Write w : writes()) {
            Area next = w.change().apply(base);
            assertNotEquals(base, next, w.name() + " changes something");
            if (w.name().equals("withName")) {
                // a rename removes one name and adds another: admins only
                assertEquals(SetRights.Kind.ADMIN, SetRights.check(nobody, Map.of("spawn", base), Map.of("other", next), Map.of(), Map.of(), 0).kind(), w.name());
                continue;
            }
            assertFalse(SetRights.needs(base, next, globals, 64).isEmpty(), w.name());
            assertNotNull(SetRights.check(nobody, base, next, globals, 64), w.name() + " must be refused for a player with every right negated");
        }
    }

    @Test void whatAManagerMayDoByDefaultAndWhatNot() {
        Area base = base();
        Map<String, Group> globals = Map.of("staff", Group.create("staff", "builder"), "vip", Group.create("vip", "visitor"));
        Player m = manager();
        Set<String> refused = new TreeSet<>(), allowed = new TreeSet<>();
        for (Write w : writes()) {
            if (w.name().equals("withName")) continue;
            Area next = w.change().apply(base);
            (SetRights.check(m, base, next, globals, 64) == null ? allowed : refused).add(w.name());
        }
        assertEquals(new TreeSet<>(List.of("withCentre", "withCentre:world", "withKind", "withPriority", "withAttached", "withCreated")), refused,
                "centre and world are admin-grade, kind, priority and the age stay with admins, the staff group (builder preset) carries flight");
        assertTrue(allowed.containsAll(List.of("withShape", "withRadius", "withFlag", "withValue", "withList", "withMember", "withGroup", "withPlayerFlag")), allowed.toString());
        // admin-grade values and lists, radius over the cap, a group preset that sets flight
        assertNotNull(SetRights.check(m, base, base.withValue(Rule.GAME_MODE, "creative"), globals, 64));
        assertNotNull(SetRights.check(m, base, base.withList(ListRule.EFFECTS, ListRule.Value.EMPTY.with("speed:1")), globals, 64));
        assertNotNull(SetRights.check(m, base, base.withList(ListRule.COMMANDS_ALLOWED, ListRule.Value.EMPTY.with("spawn")), globals, 64));
        assertNotNull(SetRights.check(m, base, base.withFlag(Flag.INVINCIBLE, FlagState.ALLOW), globals, 64));
        assertNotNull(SetRights.check(m, base, base.withSubjectFlag(Subject.MEMBERS, Flag.KEEP_INVENTORY, FlagState.ALLOW), globals, 64), "every rule set");
        assertNotNull(SetRights.check(m, base, base.withPlayerFlag(ALEX, "Alex", Flag.FLIGHT, FlagState.ALLOW), globals, 64));
        assertNotNull(SetRights.check(m, base, base.withGroup(Group.create("spawn", "shop", "builder")), globals, 64), "a builder group sets flight");
        SetRights.Denial cap = SetRights.check(m, base, base.withRadius(65), globals, 64);
        assertNotNull(cap);
        assertEquals(64, cap.cap());
        assertNull(SetRights.check(m, base, base.withRadius(64), globals, 64), "up to the cap");
        Area big = base.withRadius(200);
        assertNull(SetRights.check(m, big, big.withRadius(150), globals, 64), "smaller is always fine");
        assertNotNull(SetRights.check(m, big, big.withRadius(201), globals, 64), "but not bigger above the cap");
        assertNull(SetRights.check(m, base, base.withAttached(List.of("vip")), globals, 64), "a group with ordinary rights may be attached");
        assertNull(SetRights.check(manager(), base, base.withValue(Rule.GREETING, "Hello"), globals, 64));
    }

    @Test void madeRemovedRenamedAreasAndGlobalGroupsAreForAdmins() {
        Area a = Fakes.spawn();
        Player m = manager();
        assertEquals(SetRights.Kind.ADMIN, SetRights.check(m, Map.of(), Map.of("spawn", a), Map.of(), Map.of(), 0).kind());
        assertEquals(SetRights.Kind.ADMIN, SetRights.check(m, Map.of("spawn", a), Map.of(), Map.of(), Map.of(), 0).kind());
        Group g = Group.create("staff", "visitor");
        assertEquals(SetRights.Kind.ADMIN, SetRights.check(m, Map.of(), Map.of(), Map.of(), Map.of("staff", g), 0).kind());
        Player admin = bukkit(true, Map.of());
        assertNull(SetRights.check(admin, Map.of(), Map.of("spawn", a), Map.of(), Map.of("staff", g), 0));
        // an op with flight negated cannot give a global group flight
        Player noFlight = bukkit(true, set(FLIGHT, false));
        SetRights.Denial d = SetRights.check(noFlight, Map.of(), Map.of(), Map.of("staff", g), Map.of("staff", g.withRight(Flag.FLIGHT, FlagState.ALLOW)), 0);
        assertNotNull(d);
        assertEquals("flight", d.key());
        assertNull(SetRights.check(mock(CommandSender.class), Map.of("spawn", a), Map.of(), Map.of(), Map.of(), 0), "the console");
    }

    @Test void radiusMaxFollowsTheCap() {
        Area a = Fakes.spawn();
        assertEquals(128, SetRights.radiusMax(a, 4096, Limits.radiusCap(manager(), 4096, 128)));
        assertEquals(4096, SetRights.radiusMax(a, 4096, Limits.radiusCap(bukkit(true, Map.of()), 4096, 128)));
        assertEquals(300, SetRights.radiusMax(a.withRadius(300), 4096, Limits.radiusCap(manager(), 4096, 128)), "never below the radius it has");
        assertEquals(4096, SetRights.radiusMax(a, 4096, 0), "no cap");
    }

    @Test void textsNameTheReasonAndOnlyAdminsSeeTheNode() {
        var lang = Fakes.lang();
        Player m = manager();
        SetRights.Denial d = SetRights.flagLock(m, Flag.FLIGHT, Map.of());
        String reason = SetRights.reason(lang, m, d);
        assertFalse(reason.contains("rights."), reason);
        assertNull(SetRights.nodeLine(lang, m, d), "a manager gets the reason only");
        Player op = bukkit(true, set(FLIGHT, false));
        assertTrue(SetRights.nodeLine(lang, op, SetRights.flagLock(op, Flag.FLIGHT, Map.of())).contains(FLIGHT));
        for (SetRights.Edit e : SetRights.Edit.values()) assertFalse(SetRights.reason(lang, m, new SetRights.Denial(SetRights.Kind.EDIT, e.key, e.node(), null, 0)).contains("rights."), e.key);
        assertTrue(SetRights.reason(lang, m, new SetRights.Denial(SetRights.Kind.EDIT, "radius-over-cap", SetRights.Edit.RADIUS_OVER_CAP.node(), null, 128)).contains("128"));
    }
    @Test void reviewFixesGroupNodesManageAndProxiedSenders() {
        Area base = base();
        Player m = manager();
        // a new node on a group hands its rights to whoever holds it: the built-in manager group carries flight
        Area everyone = base.withGroup(base.group(Group.MANAGER).withPermission("vystormprotect.group.spawn.manager"));
        SetRights.Denial d = SetRights.check(m, base, everyone, Map.of(), 0);
        assertNotNull(d, "the manager group's node would make players managers with flight");
        // an own visitor group may get another node of the group family, not a foreign one
        assertNull(SetRights.check(m, base, base.withGroup(base.group("shop").withPermission("vystormprotect.group.spawn.vip")), Map.of(), 0));
        assertEquals(SetRights.Kind.ADMIN, SetRights.check(m, base, base.withGroup(base.group("shop").withPermission("bukkit.command.help")), Map.of(), 0).kind());
        assertEquals(SetRights.Kind.ADMIN, SetRights.check(m, base, base.withGroup(Group.create("spawn", "cafe", "visitor").withPermission("group.moderator")), Map.of(), 0).kind());
        assertNull(SetRights.check(bukkit(true, Map.of()), base, base.withGroup(base.group("shop").withPermission("group.moderator")), Map.of(), 0), "admins may");
        // the menu right on a group: people, and the group's rights as if set now
        Player noPeople = bukkit(false, set(SetRights.Edit.PEOPLE.node(), false));
        assertNotNull(SetRights.check(noPeople, base, base.withGroup(base.group("shop").withManage(true)), Map.of(), 0));
        Area managing = base.withGroup(base.group("shop").withManage(true));
        assertNotNull(SetRights.check(noPeople, managing, managing.withGroup(managing.group("shop").withPlayer(ALEX, "Alex")), Map.of(), 0),
                "players of a group with the menu right are people");
        assertNull(SetRights.check(noPeople, base, base.withGroup(base.group("shop").withPlayer(ALEX, "Alex")), Map.of(), 0));
        // /execute as: the caller decides
        org.bukkit.command.ProxiedCommandSender proxied = mock(org.bukkit.command.ProxiedCommandSender.class);
        when(proxied.getCaller()).thenReturn(m);
        assertFalse(SetRights.may(proxied, FLIGHT));
        assertNotNull(SetRights.check(proxied, base, base.withFlag(Flag.FLIGHT, FlagState.ALLOW), Map.of(), 0));
    }
}
