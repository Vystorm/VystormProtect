package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.junit.jupiter.api.Test;

/** The one menu as the client would get it (Core's schema check), its states, and the chest fallback's layouts. */
class MenusTest {
    /** Every action the 0.1.0 menus had (list page "areas" and area page "area"), by element id. */
    static final List<String> OLD_ACTIONS = List.of("hint-spawn", "hint-choose", "hint-later", "bypass",
            "shape", "radius", "radius-exact", "centre", "height", "min-y", "max-y", "kind", "priority", "yield-estate", "difficulty",
            "preset", "preset-apply", "tp", "show", "delete");
    /** 0.1.0 "create" (name field plus button) is now "new" (Core prompt); "back" is gone: there is no second page. */
    static final List<String> NEW_ACTIONS = List.of("areas", "new", "spawn", "page", "rename", "add-name", "switch.protection", "switch.messages", "switch.border");

    private final List<Player> online = new ArrayList<>();

    private ProtectPlugin plugin(List<Area> areas, boolean hint) {
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        when(plugin.lang()).thenReturn(Fakes.lang());
        when(plugin.areas()).thenReturn(areas);
        when(plugin.names()).thenReturn(areas.stream().map(Area::name).toList());
        when(plugin.area(anyString())).thenAnswer(i -> areas.stream().filter(a -> a.name().equals(i.getArgument(0))).findFirst().orElse(null));
        when(plugin.hintFor(any())).thenReturn(hint);
        when(plugin.guard()).thenReturn(Fakes.guard(areas, null, null));
        when(plugin.maxRadius()).thenReturn(Area.MAX_RADIUS);
        when(plugin.on(any())).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.online()).thenReturn(online);
        return plugin;
    }

    private static Player admin() { return Fakes.player(0, 64, 0, ProtectPlugin.ADMIN, ProtectPlugin.BYPASS); }

    private static JsonObject render(ProtectPanels panels, ProtectPlugin plugin, Player viewer) {
        return PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
    }

    @Test void staffWithOnlyBypassSeeOnlyTheirToggle() {
        var plugin = plugin(List.of(Fakes.spawn()), true);
        var panels = new ProtectPanels(plugin, null);
        var doc = render(panels, plugin, Fakes.player(0, 64, 0, ProtectPlugin.BYPASS));
        assertNotNull(PanelTesting.find(doc, "bypass"));
        for (String id : List.of("areas", "new", "switch.protection", "flight-repair"))
            assertNull(PanelTesting.find(doc, id), id);
    }

    @Test void theListStateShowsTheAreasTheBannerAndThePluginPart() {
        ProtectPlugin plugin = plugin(List.of(), true);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        JsonObject doc = render(panels, plugin, admin());
        List<String> ids = PanelTesting.ids(doc);
        assertTrue(ids.containsAll(List.of("hint-spawn", "hint-choose", "hint-later", "areas", "new", "bypass",
                "switch.protection", "switch.messages", "switch.border", "flight-repair", "navigation")), ids.toString());
        assertNull(PanelTesting.find(doc, "page"), "nothing to select: no area part");
        assertTrue(doc.toString().contains("menu.pick-new"));
        assertNull(PanelTesting.find(doc, "spawn"), "0.12.0: the offer is the one way in while it is shown");
    }

    @Test void theAreaTheAdminStandsInIsSelectedAndMarked() {
        Area market = AreaTest.circle("market", 500, 500, 5);
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn(), market), false);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        JsonObject doc = render(panels, plugin, admin());
        JsonObject list = PanelTesting.find(doc, "areas");
        assertEquals("spawn", list.get("selected").getAsString(), list.toString());
        assertTrue(list.toString().contains("menu.name-here"), "the area the viewer stands in is marked");
        assertNull(PanelTesting.find(doc, "spawn"), "this world has a spawn area: no 'Protect the spawn'");
        assertNull(PanelTesting.find(doc, "hint-spawn"));
        assertEquals("spawn", PanelTesting.find(doc, "kind").get("value").getAsString());
    }

    @Test void theSelectedAreaStateHasEveryOldActionInOnePanel() {
        Area spawn = Fakes.spawn().withHeight(50, 90);
        ProtectPlugin plugin = plugin(List.of(spawn), true);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().select(viewer.getUniqueId(), "spawn");
        // the hint banner is shown in the list state; for the enumeration render once with and once without it
        List<String> ids = new ArrayList<>(PanelTesting.ids(render(panels, plugin, viewer)));
        ids.addAll(PanelTesting.ids(render(new ProtectPanels(plugin(List.of(), false), null), plugin(List.of(), false), viewer))); // 0.12.0: the spawn button once the offer is gone
        ids.addAll(PanelTesting.ids(render(new ProtectPanels(plugin(List.of(), true), null), plugin(List.of(), true), viewer)));
        for (String id : OLD_ACTIONS) assertTrue(ids.contains(id), "old action " + id + " reachable in " + ids);
        for (String id : NEW_ACTIONS) assertTrue(ids.contains(id), "new action " + id);
        for (Flag f : Flag.values()) assertTrue(ids.contains("flag." + f.key), f.key);
        JsonObject doc = render(panels, plugin, viewer);
        for (Flag f : Flag.values()) assertEquals(spawn.own(f).key(), PanelTesting.find(doc, "flag." + f.key).get("value").getAsString(), f.key);
        assertTrue(doc.toString().contains("\"list\""), "settings sections use Core's list layout");
        JsonObject tabs = PanelTesting.find(doc, "page");
        assertEquals(5, tabs.getAsJsonArray("tabs").size(), tabs.toString());
    }

    @Test void theTabAndTheAreaStayWhereThePlayerLeftThem() {
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn(), AreaTest.circle("market", 500, 500, 5)), false);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().select(viewer.getUniqueId(), "market");
        panels.state().page(viewer.getUniqueId(), MenuState.Page.PEOPLE);
        JsonObject doc = render(panels, plugin, viewer);
        assertEquals("market", PanelTesting.find(doc, "areas").get("selected").getAsString());
        assertEquals("people", PanelTesting.find(doc, "page").get("selected").getAsString());
    }

    @Test void thePeoplePartListsMembersWithRolesAndOnlinePlayersToAdd() {
        UUID bob = UUID.randomUUID();
        Area spawn = Fakes.spawn().withMember(new Member(bob, "Bob", Member.Role.MANAGER));
        ProtectPlugin plugin = plugin(List.of(spawn), false);
        Player alex = Fakes.player(5, 64, 5);
        when(alex.getName()).thenReturn("Alex");
        Player bobOnline = Fakes.player(5, 64, 5);
        when(bobOnline.getUniqueId()).thenReturn(bob);
        when(bobOnline.getName()).thenReturn("Bob");
        online.add(alex);
        online.add(bobOnline);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        JsonObject doc = render(panels, plugin, admin());
        assertEquals("manager", PanelTesting.find(doc, "role:" + bob).get("value").getAsString());
        assertNotNull(PanelTesting.find(doc, "rm:" + bob));
        assertNotNull(PanelTesting.find(doc, "add:" + alex.getUniqueId()), "Alex is online and not yet in the area");
        assertNull(PanelTesting.find(doc, "add:" + bob), "Bob is a member already");
        assertNotNull(PanelTesting.find(doc, "add-name"));
    }

    @Test void aManagerSeesOnlyTheirAreaAndNoAdminActions() {
        Player manager = Fakes.player(500, 64, 500);
        Area market = AreaTest.circle("market", 500, 500, 5).withMember(new Member(manager.getUniqueId(), "M", Member.Role.MANAGER));
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn(), market), false);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        assertTrue(panels.access(manager));
        assertFalse(panels.access(Fakes.player(0, 64, 0)), "a stranger may not open it");
        JsonObject doc = render(panels, plugin, manager);
        JsonObject list = PanelTesting.find(doc, "areas");
        assertFalse(list.toString().contains("\"spawn\""), "not the spawn: " + list);
        List<String> ids = PanelTesting.ids(doc);
        for (String id : List.of("new", "spawn", "rename", "tp", "delete", "bypass", "switch.protection"))
            assertFalse(ids.contains(id), id + " is for admins");
        assertTrue(PanelTesting.find(doc, "kind").get("disabled").getAsBoolean(), "kind shown but locked");
        assertTrue(PanelTesting.find(doc, "priority").get("disabled").getAsBoolean());
        for (String id : List.of("radius", "shape", "add-name", "preset-apply", "flag.build")) assertTrue(ids.contains(id), id);
        assertTrue(PanelAccess.allowed(manager, market, false));
        assertFalse(PanelAccess.allowed(manager, market, true), "delete, kind, priority");
        assertFalse(PanelAccess.allowed(manager, Fakes.spawn(), false), "another area");
    }

    @Test void theCreateFlowNamesSelectsAndExplainsRefusals() {
        assertEquals("area-1", ProtectInputs.nextName(List.of("spawn")));
        assertEquals("area-3", ProtectInputs.nextName(List.of("area-1", "area-2")));
        assertNull(ProtectInputs.nameProblem(" Area-3 ", List.of("area-1")));
        assertEquals("exists", ProtectInputs.nameProblem("area-1", List.of("area-1")));
        assertEquals("bad-name", ProtectInputs.nameProblem("a b", List.of()));
        // after "New area here" the plugin selects the new area and opens the menu: it shows that area's settings
        Area made = AreaTest.circle("area-1", 300, 300, ProtectPanels.NEW_RADIUS).withFlags(Presets.of("safe"));
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn(), made), false);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().select(viewer.getUniqueId(), "area-1");
        panels.state().page(viewer.getUniqueId(), MenuState.Page.SETTINGS);
        panels.state().notice(viewer.getUniqueId(), "Area names use a to z");
        JsonObject doc = render(panels, plugin, viewer);
        assertEquals("area-1", PanelTesting.find(doc, "areas").get("selected").getAsString());
        assertEquals("settings", PanelTesting.find(doc, "page").get("selected").getAsString());
        assertEquals(32, PanelTesting.find(doc, "radius-exact").get("value").getAsInt());
        assertTrue(PanelTesting.plain(PanelTesting.find(doc, "notice").get("text")).contains("Area names"), "the refusal shows in the menu");
        assertNotNull(PanelTesting.find(render(panels, plugin, viewer), "notice"), "a refresh right after still shows it");
        UUID other = UUID.randomUUID();
        panels.state().notice(other, "x", 1000);
        assertEquals("x", panels.state().notice(other, 1000 + MenuState.NOTICE_MILLIS));
        assertNull(panels.state().notice(other, 1001 + MenuState.NOTICE_MILLIS), "gone after a while");
        panels.state().notice(other, "y");
        assertEquals("y", panels.state().takeNotice(other));
        assertNull(panels.state().notice(other), "the chest sends it once");
    }

    @Test void theChestListPageHoldsTheToolsInTheBottomRow() {
        List<AreaChest.Slot> admin = AreaChest.listLayout(3, true, true, true, false);
        Set<String> actions = new HashSet<>();
        Set<Integer> slots = new HashSet<>();
        for (AreaChest.Slot s : admin) { assertTrue(slots.add(s.index()), "slot twice " + s.index()); actions.add(s.action()); }
        assertTrue(actions.containsAll(List.of("area", "new", "spawn", "bypass", "close", "switch.protection", "switch.messages", "switch.border")), actions.toString());
        List<String> hint = AreaChest.listLayout(0, true, false, true, true).stream().map(AreaChest.Slot::action).toList();
        assertTrue(hint.containsAll(List.of("hint-spawn", "hint-choose", "hint-later")));
        List<String> manager = AreaChest.listLayout(1, false, false, true, false).stream().map(AreaChest.Slot::action).toList();
        // 0.7.0: the public region is the first tile for everyone who can open the menu (read-only without the right)
        assertEquals(List.of("public", "area", "close"), manager);
    }

    @Test void theChestAreaPagesTogetherHoldEveryActionOfTheScreen() {
        Area a = Fakes.spawn().withHeight(10, 20).withMember(new Member(UUID.randomUUID(), "Bob", Member.Role.BUILDER));
        Set<String> actions = new HashSet<>();
        Set<Flag> flags = new HashSet<>();
        for (MenuState.Page page : MenuState.Page.values())
            for (Flag.Group g : Flag.Group.values()) {
                Set<Integer> slots = new HashSet<>();
                for (AreaChest.Slot s : AreaChest.areaLayout(page, a, g, true, true, List.of(UUID.randomUUID()))) {
                    assertTrue(slots.add(s.index()), page + " slot twice " + s.index());
                    assertTrue(s.index() >= 0 && s.index() < AreaChest.SIZE);
                    actions.add(s.action());
                    if (s.flag() != null) flags.add(s.flag());
                }
            }
        for (String id : OLD_ACTIONS) {
            if (id.startsWith("hint-") || id.equals("bypass")) continue;   // on the list page
            assertTrue(actions.contains(id), "chest has " + id + ": " + actions);
        }
        assertTrue(actions.containsAll(List.of("rename", "group", "member", "add", "add-name", "list", "close",
                "page.settings", "page.flags", "page.people", "page.more")), actions.toString());
        assertEquals(Set.of(Flag.values()), flags, "every flag on some group page");
        for (Flag.Group g : Flag.Group.values()) assertTrue(g.flags().size() <= 27, "a group fits below the group row");
        List<String> manager = AreaChest.areaLayout(MenuState.Page.MORE, a, Flag.Group.BUILDING, false, true, List.of()).stream().map(AreaChest.Slot::action).toList();
        assertFalse(manager.contains("delete"));
        assertFalse(manager.contains("tp"));
    }

    @Test void chestClicksCycleFlagsAndStepTheRadius() {
        assertEquals(FlagState.ALLOW, AreaChest.cycle(FlagState.DENY, ClickType.LEFT));
        assertEquals(FlagState.INHERIT, AreaChest.cycle(FlagState.DENY, ClickType.RIGHT));
        assertEquals(FlagState.DENY, AreaChest.cycle(FlagState.INHERIT, ClickType.LEFT));
        assertEquals(40, AreaChest.step(32, ClickType.LEFT, 4096));
        assertEquals(24, AreaChest.step(32, ClickType.RIGHT, 4096));
        assertEquals(0, AreaChest.step(4, ClickType.RIGHT, 4096));
        assertEquals(100, AreaChest.step(96, ClickType.LEFT, 100));
    }

    @Test void theFirstRunHintShowsOnlyWhileNothingIsProtected() {
        assertTrue(ProtectInputs.showHint(true, 0, true, false));
        assertFalse(ProtectInputs.showHint(true, 1, true, false), "an area exists");
        assertFalse(ProtectInputs.showHint(true, 0, false, false), "not an admin");
        assertFalse(ProtectInputs.showHint(true, 0, true, true), "Not now");
        assertFalse(ProtectInputs.showHint(false, 0, true, false), "switched off in config.yml");
    }

    @Test void everyTabAndRoleHasItsText() {
        var en = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(new java.io.File("src/main/resources/lang/en.yml"));
        for (MenuState.Page p : MenuState.Page.values()) assertTrue(en.isString("menu.tab." + p.key()), p.key());
        for (Member.Role r : Member.Role.values()) {
            assertTrue(en.isString("role." + r.key()), r.key());
            assertTrue(en.isString("role-desc." + r.key()), r.key());
        }
    }

    @Test void theSpawnAreaIsFoundPerWorld() {
        Area nether = Area.create("spawn-nether", "world_nether", Shape.CIRCLE, 0, 0, 10, "spawn", Presets.of("spawn"));
        assertEquals("spawn", ProtectPlugin.spawnIn(List.of(Fakes.spawn(), nether), "world").name());
        assertEquals("spawn-nether", ProtectPlugin.spawnIn(List.of(Fakes.spawn(), nether), "world_nether").name());
        assertNull(ProtectPlugin.spawnIn(List.of(AreaTest.circle("market", 0, 0, 5)), "world"), "kind safe is no spawn area");
    }

    @Test void theBorderPreviewDrawsOnlyNearTheViewer() {
        Area big = AreaTest.circle("big", 0, 0, 1000);
        List<double[]> near = BorderPreview.points(big, 1000, 70, 0, 48, 600);
        assertFalse(near.isEmpty());
        for (double[] p : near) {
            assertEquals(70, p[1]);
            assertTrue(Math.hypot(p[0] - 1000, p[2]) <= 48.001);
            assertEquals(1000.5, Math.hypot(p[0] - 0.5, p[2] - 0.5), 0.01, "on the outer edge");
        }
        assertTrue(BorderPreview.points(big, 0, 70, 0, 48, 600).isEmpty(), "the centre is far from the border");
        List<double[]> square = BorderPreview.points(AreaTest.circle("s", 0, 0, 5).withShape(Shape.SQUARE), 0, 64, 0, 48, 600);
        assertFalse(square.isEmpty());
        for (double[] p : square) assertTrue(Math.abs(p[0] - 0.5) == 5.5 || Math.abs(p[2] - 0.5) == 5.5);
        assertTrue(BorderPreview.points(AreaTest.circle("c", 0, 0, 4096), 4096, 64, 0, 48, 50).size() <= 50);
        assertEquals("near", BorderPreview.nearest(List.of(AreaTest.circle("far", 500, 500, 5), AreaTest.circle("near", 10, 10, 5)), "world", 0, 0).name());
    }
}
