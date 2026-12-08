package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** The menu with rights per flag: what a manager may not change is shown, locked, with the reason; the chest agrees. */
class RightsMenuTest {
    private ProtectPlugin plugin(List<Area> areas) {
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        when(plugin.lang()).thenReturn(Fakes.lang());
        when(plugin.areas()).thenReturn(areas);
        when(plugin.names()).thenReturn(areas.stream().map(Area::name).toList());
        when(plugin.area(anyString())).thenAnswer(i -> areas.stream().filter(a -> a.name().equals(i.getArgument(0))).findFirst().orElse(null));
        when(plugin.guard()).thenReturn(Fakes.guard(areas, null, null));
        when(plugin.maxRadius()).thenReturn(Area.MAX_RADIUS);
        when(plugin.managerRadius()).thenReturn(128);
        when(plugin.on(any())).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.online()).thenReturn(List.of());
        return plugin;
    }

    private static JsonObject render(ProtectPanels panels, ProtectPlugin plugin, Player viewer) {
        return PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
    }

    private static boolean disabled(JsonObject doc, String id) {
        JsonObject e = PanelTesting.find(doc, id);
        assertNotNull(e, id);
        return e.has("disabled") && e.get("disabled").getAsBoolean();
    }

    private static String tooltip(JsonObject doc, String id) { return String.valueOf(PanelTesting.find(doc, id).get("tooltip")); }

    @Test void aManagerSeesTheAdminGradeSettingsLockedWithTheReason() {
        Player m = SetRightsTest.manager();
        Area spawn = Fakes.spawn().withMember(new Member(m.getUniqueId(), "Manager", Member.Role.MANAGER));
        ProtectPlugin plugin = plugin(List.of(spawn));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        panels.state().select(m.getUniqueId(), "spawn");
        JsonObject doc = render(panels, plugin, m);
        for (String id : List.of("flag.flight", "flag.invincible", "flag.keep-inventory", "flag.keep-xp", "rule.game-mode", "rule.walk-speed",
                "rule.heal-amount", "rule.time-lock", "here.respawn-location", "here.entry-target", "add.effects", "add.commands-allowed", "add.commands-blocked", "centre"))
            assertTrue(disabled(doc, id), id + " locked");
        for (String id : List.of("flag.pvp", "flag.build", "flag.use-items", "rule.greeting", "rule.message-where", "add.block-break", "shape", "radius",
                "radius-exact", "height", "add-name", "gnew", "preset-apply"))
            assertFalse(disabled(doc, id), id + " free");
        assertTrue(tooltip(doc, "flag.flight").contains("You may not change the flag Flying here"), tooltip(doc, "flag.flight"));
        assertFalse(tooltip(doc, "flag.flight").contains("vystormprotect.flag.set.flight"), "the node is for admins");
        assertTrue(PanelTesting.find(doc, "lock.effects") != null, "a locked list says so in its section");
        assertEquals(128, PanelTesting.find(doc, "radius-exact").get("max").getAsInt(), "managers grow up to the cap");
        assertTrue(PanelTesting.find(doc, "radius-cap").toString().contains("menu.radius-cap"), "the menu says where the cap comes from");
    }

    @Test void anOpWithANegatedNodeSeesTheLockAndTheNode() {
        Player op = SetRightsTest.bukkit(true, SetRightsTest.set(SetRightsTest.PVP, false, SetRights.node(Flag.SPAWN_EGGS), false));
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        panels.state().select(op.getUniqueId(), "spawn");
        JsonObject doc = render(panels, plugin, op);
        assertTrue(disabled(doc, "flag.pvp"));
        assertTrue(tooltip(doc, "flag.pvp").contains("vystormprotect.flag.set.pvp"), tooltip(doc, "flag.pvp"));
        assertFalse(disabled(doc, "flag.flight"), "nothing set for flight: an op may");
        assertFalse(disabled(doc, "rule.game-mode"));
        assertEquals(Area.MAX_RADIUS, PanelTesting.find(doc, "radius-exact").get("max").getAsInt());
        // the parent row names the child that blocks it
        assertTrue(disabled(doc, "flag.use-items"));
        assertTrue(tooltip(doc, "flag.use-items").contains("Spawn eggs"), tooltip(doc, "flag.use-items"));
    }

    @Test void theAdminSeesNothingLocked() {
        Player admin = Fakes.player(0, 64, 0, ProtectPlugin.ADMIN);
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        JsonObject doc = render(panels, plugin, admin);
        for (String id : List.of("flag.flight", "rule.game-mode", "add.effects", "centre", "flag.pvp")) assertFalse(disabled(doc, id), id);
    }

    @Test void peopleAndGroupsFollowTheirNodes() {
        Player m = SetRightsTest.bukkit(false, SetRightsTest.set(SetRights.Edit.PEOPLE.node(), false));
        Area spawn = Fakes.spawn().withMember(new Member(m.getUniqueId(), "Manager", Member.Role.MANAGER));
        ProtectPlugin plugin = plugin(List.of(spawn));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        panels.state().select(m.getUniqueId(), "spawn");
        JsonObject doc = render(panels, plugin, m);
        assertTrue(disabled(doc, "add-name"));
        assertTrue(disabled(doc, "role:" + m.getUniqueId()));
        assertNotNull(PanelTesting.find(doc, "lock.people"));
        assertFalse(disabled(doc, "gnew"), "groups are their own node");
    }

    @Test void theChestShowsTheSameLocks() {
        Player m = SetRightsTest.manager();
        Area spawn = Fakes.spawn().withMember(new Member(m.getUniqueId(), "Manager", Member.Role.MANAGER));
        ProtectPlugin plugin = plugin(List.of(spawn));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        when(plugin.panels()).thenReturn(panels);
        assertNotNull(AreaChest.lockOf(plugin, m, spawn, Subject.EVERYONE, new AreaChest.Slot(18, "flag", Flag.FLIGHT, Flag.Group.MOVEMENT, null)));
        assertNull(AreaChest.lockOf(plugin, m, spawn, Subject.EVERYONE, new AreaChest.Slot(18, "flag", Flag.PVP, Flag.Group.COMBAT, null)));
        assertNotNull(AreaChest.lockOf(plugin, m, spawn, Subject.EVERYONE, new AreaChest.Slot(3, "rule", null, null, null, "game-mode")));
        assertNull(AreaChest.lockOf(plugin, m, spawn, Subject.EVERYONE, new AreaChest.Slot(0, "rule", null, null, null, "greeting")));
        assertNotNull(AreaChest.lockOf(plugin, m, spawn, Subject.EVERYONE, new AreaChest.Slot(30, "list-rule", null, null, null, "effects")));
        assertNotNull(AreaChest.lockOf(plugin, m, spawn, Subject.EVERYONE, new AreaChest.Slot(4, "centre")));
        assertNull(AreaChest.lockOf(plugin, m, spawn, Subject.EVERYONE, new AreaChest.Slot(1, "shape")));
        assertNull(AreaChest.lockOf(plugin, m, spawn, Subject.EVERYONE, new AreaChest.Slot(45, "list")), "navigation is never locked");
        // the lock lines come right after the state line, so the cut at 8 lore lines keeps them
        List<Component> lines = AreaChest.lockLines(plugin, m, SetRights.flagLock(m, Flag.FLIGHT, Map.of()));
        assertEquals(1, lines.size(), "a manager gets the reason, not the node");
        List<Component> lore = AreaChest.withLock(List.of(Component.text("state"), Component.text("a"), Component.text("b")), lines);
        assertEquals(Component.text("state"), lore.get(0));
        assertEquals(lines.get(0), lore.get(1));
        assertEquals(4, lore.size());
    }
}
