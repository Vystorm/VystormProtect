package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.junit.jupiter.api.Test;

/** Limits by permission: vystormprotect.limit.radius.<n> and vystormprotect.limit.areas.<n> (owner 2026-11-27). */
class LimitsTest {
    /** A Bukkit-like player (SetRightsTest.bukkit) whose effective permissions also list the given limit nodes. */
    static Player with(boolean op, Map<String, Boolean> set) {
        Player p = SetRightsTest.bukkit(op, set);
        Set<PermissionAttachmentInfo> eff = new HashSet<>();
        set.forEach((k, v) -> eff.add(new PermissionAttachmentInfo(p, k, null, v)));
        when(p.getEffectivePermissions()).thenReturn(eff);
        return p;
    }

    static Map<String, Boolean> nodes(Object... pairs) { return SetRightsTest.set(pairs); }

    static Limits.Limit r(Player p) { return Limits.radius(p, 4096, 128); }

    @Test void radiusResolutionTable() {
        assertEquals(new Limits.Limit(128, null), r(with(false, Map.of())), "no node: the config cap");
        assertEquals(new Limits.Limit(300, "vystormprotect.limit.radius.300"), r(with(false, nodes("vystormprotect.limit.radius.50", true, "vystormprotect.limit.radius.300", true))), "the highest wins");
        assertEquals(20, r(with(false, nodes("vystormprotect.limit.radius.20", true))).value(), "a node also lowers the default");
        assertEquals(4096, r(with(false, nodes("vystormprotect.limit.radius.99999", true))).value(), "never above max-radius");
        assertTrue(r(with(false, nodes("vystormprotect.limit.radius.unlimited", true))).unlimited());
        assertEquals(128, r(with(false, nodes("vystormprotect.limit.radius.500", false))).value(), "a negated node is ignored");
        assertEquals(128, r(with(false, nodes("vystormprotect.limit.radius.big", true))).value(), "not a number");
        assertTrue(r(with(true, Map.of())).unlimited(), "an op with no node: no limit");
        assertEquals(50, r(with(true, nodes("vystormprotect.limit.radius.50", true))).value(), "a node decides also for an op");
        assertTrue(r(with(false, nodes(SetRights.Edit.RADIUS_OVER_CAP.node(), true))).unlimited(), "radius-over-cap is the alias of unlimited");
        assertTrue(r(with(false, nodes(ProtectPlugin.ADMIN, true))).unlimited(), "an admin without a node");
        assertTrue(Limits.radius(mock(CommandSender.class), 4096, 128).unlimited(), "the console");
        assertEquals(0, Limits.radiusCap(with(true, Map.of()), 4096, 128), "no cap");
        assertEquals(128, Limits.radiusCap(with(false, Map.of()), 4096, 128));
    }

    @Test void theRightsCheckUsesTheResolvedCap() {
        Area a = Fakes.spawn();
        Player op50 = with(true, nodes("vystormprotect.limit.radius.50", true));
        int cap = Limits.radiusCap(op50, 4096, 128);
        SetRights.Denial d = SetRights.check(op50, a, a.withRadius(60), Map.of(), cap);
        assertNotNull(d, "an op with a radius node is held to it");
        assertEquals(50, d.cap());
        assertNull(SetRights.check(op50, a, a.withRadius(50), Map.of(), cap));
        Player m300 = with(false, nodes("vystormprotect.limit.radius.300", true));
        assertNull(SetRights.check(m300, a, a.withRadius(300), Map.of(), Limits.radiusCap(m300, 4096, 128)), "a granted number above the config cap");
        assertNotNull(SetRights.check(m300, a, a.withRadius(301), Map.of(), Limits.radiusCap(m300, 4096, 128)));
    }

    @Test void areasAPlayerMayManage() {
        UUID alex = UUID.nameUUIDFromBytes("alex".getBytes());
        Area a1 = OverlapOrderTest.circle("a1", 0, 5, 1).withMember(new Member(alex, "Alex", Member.Role.MANAGER));
        Area a2 = OverlapOrderTest.circle("a2", 100, 5, 2).withMember(new Member(alex, "Alex", Member.Role.MANAGER));
        Area a3 = OverlapOrderTest.circle("a3", 200, 5, 3);
        Map<String, Area> before = map(a1, a2, a3);
        Map<String, Area> after = map(a1, a2, a3.withMember(new Member(alex, "Alex", Member.Role.MANAGER)));
        long now = 1000;
        Limits.Limit two = new Limits.Limit(2, "vystormprotect.limit.areas.2");
        Limits.Over over = Limits.overLimit(before, after, id -> two, now);
        assertNotNull(over, "a third area for a limit of 2");
        assertEquals("Alex", over.name());
        assertNull(Limits.overLimit(before, after, id -> new Limits.Limit(3, "x"), now));
        assertNull(Limits.overLimit(before, after, id -> null, now), "no limit known: allowed");
        assertNull(Limits.overLimit(before, after, id -> new Limits.Limit(Limits.UNLIMITED, null), now));
        // as builder he does not count
        assertNull(Limits.overLimit(before, map(a1, a2, a3.withMember(new Member(alex, "Alex", Member.Role.BUILDER))), id -> two, now));
        // existing assignments stay: already over the limit, an unrelated change passes
        Limits.Limit one = new Limits.Limit(1, "vystormprotect.limit.areas.1");
        assertNull(Limits.overLimit(before, map(a1.withRadius(9), a2, a3), id -> one, now));
        // a group with the menu right counts
        Group shop = Group.create("a3", "shop", "visitor").withManage(true).withPlayer(alex, "Alex");
        assertNotNull(Limits.overLimit(before, map(a1, a2, a3.withGroup(shop)), id -> two, now));
        assertEquals(2, Limits.managed(before.values(), alex, now));
        // the node is read from the effective permissions
        assertEquals(two.value(), Limits.areas(with(false, nodes("vystormprotect.limit.areas.2", true))).value());
        assertTrue(Limits.areas(with(true, Map.of())).unlimited(), "no node: no limit, also for ops");
        assertTrue(Limits.areas(with(false, nodes("vystormprotect.limit.areas.unlimited", true, "vystormprotect.limit.areas.1", true))).unlimited());
    }

    static Map<String, Area> map(Area... all) {
        Map<String, Area> m = new LinkedHashMap<>();
        for (Area a : all) m.put(a.name(), a);
        return m;
    }

}
