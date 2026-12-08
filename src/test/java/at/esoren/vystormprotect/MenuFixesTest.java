package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** The menu findings of the first client look at 0.4.1: radius slider, child flag texts, group rights, group nodes. */
class MenuFixesTest {
    private ProtectPlugin plugin(List<Area> areas, Map<String, Group> groups) {
        var lang = Fakes.lang();
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        when(plugin.lang()).thenReturn(lang);
        when(plugin.areas()).thenReturn(areas);
        when(plugin.groups()).thenReturn(groups);
        when(plugin.names()).thenReturn(areas.stream().map(Area::name).toList());
        when(plugin.area(anyString())).thenAnswer(i -> areas.stream().filter(a -> a.name().equals(i.getArgument(0))).findFirst().orElse(null));
        when(plugin.guard()).thenReturn(Fakes.guard(areas, null, null));
        when(plugin.maxRadius()).thenReturn(Area.MAX_RADIUS);
        when(plugin.on(any())).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true);
        return plugin;
    }

    private static Player admin() { return Fakes.player(0, 64, 0, ProtectPlugin.ADMIN, ProtectPlugin.BYPASS); }

    private static JsonObject render(ProtectPlugin plugin, ProtectPanels panels, Player viewer) {
        return PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
    }

    /** Core's check of a slider value (ActionCheck.onGrid): inside the range and on the grid from min. */
    private static boolean onGrid(double v, double min, double max, double step) {
        if (v < min || v > max) return false;
        double steps = (v - min) / step;
        return Math.abs(steps - Math.rint(steps)) <= 1e-6;
    }

    // ---- 1: the radius slider ----------------------------------------------------------------------------------------

    @Test void theSliderShowsTheStoredRadiusAndStepsOnItsGrid() {
        Area farm = Area.create("farm", "world", Shape.SQUARE, 0, 0, 14, "safe", Presets.of("safe"));
        ProtectPlugin plugin = plugin(List.of(farm), Map.of());
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().select(viewer.getUniqueId(), "farm");
        JsonObject doc = render(plugin, panels, viewer);
        JsonObject slider = PanelTesting.find(doc, "radius"), exact = PanelTesting.find(doc, "radius-exact");
        assertEquals(14, slider.get("value").getAsDouble(), "the slider row shows the stored radius, not 16");
        assertEquals(exact.get("value").getAsDouble(), slider.get("value").getAsDouble(), "both rows agree");
        double min = slider.get("min").getAsDouble(), max = slider.get("max").getAsDouble(), step = slider.get("step").getAsDouble();
        assertEquals(ProtectPanels.SLIDER_STEP, step);
        assertTrue(onGrid(14, min, max, step), "Core accepts the shown value");
        assertTrue(onGrid(22, min, max, step) && onGrid(6, min, max, step), "one step up and down are accepted and move by 8");
    }

    @Test void theSliderRangeHoldsEveryRadius() {
        for (int max : new int[]{1, 7, 100, 512, 4096})
            for (int r = 0; r <= Math.max(max, 600); r++) {
                int[] range = ProtectPanels.radiusRange(r, max);
                assertTrue(onGrid(r, range[0], range[1], ProtectPanels.SLIDER_STEP), "radius " + r + " max " + max + " range " + range[0] + ".." + range[1]);
                assertTrue(range[1] <= Math.max(r, Math.min(ProtectPanels.SLIDER_MAX, max)), "never above the limit unless the radius already is");
                assertTrue(range[0] >= 0 && range[0] < ProtectPanels.SLIDER_STEP);
            }
        assertArrayEquals(new int[]{0, 512}, ProtectPanels.radiusRange(32, 4096), "radii on the grid keep the old slider");
    }

    // ---- 2: child flag texts ------------------------------------------------------------------------------------------

    @Test void aChildSaysItFollowsItsParentOnlyWhileItIsNotSet() {
        Area spawn = Fakes.spawn();
        assertEquals(FlagState.INHERIT, spawn.own(Flag.BUCKET_FILL), "the spawn preset leaves bucket-fill to build");
        ProtectPlugin plugin = plugin(List.of(spawn), Map.of());
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().select(viewer.getUniqueId(), "spawn");
        panels.state().page(viewer.getUniqueId(), MenuState.Page.FLAGS);
        JsonObject notSet = PanelTesting.find(render(plugin, panels, viewer), "flag.bucket-fill");
        assertEquals("[\"menu.desc-follows\"]", notSet.get("tooltip").toString(), "not set: description and follows");
        var lang = Fakes.lang();
        org.bukkit.command.CommandSender none = null;
        String desc = lang.plain(none, "flag-desc.bucket-fill");
        String joined = lang.plain(none, "menu.desc-follows", "desc", withoutStop(desc), "follows", lang.plain(none, "menu.follows", "parent", lang.plain(none, "flag.build")));
        assertEquals(withoutStop(desc) + ". Not set: follows Build and break.", joined, "own sentence with a full stop");

        Area set = spawn.withFlags(withOne(spawn, Flag.BUCKET_FILL, FlagState.ALLOW));
        plugin = plugin(List.of(set), Map.of());
        panels = new ProtectPanels(plugin, null);
        panels.state().select(viewer.getUniqueId(), "spawn");
        JsonObject row = PanelTesting.find(render(plugin, panels, viewer), "flag.bucket-fill");
        assertEquals("allow", row.get("value").getAsString());
        assertEquals("[\"flag-desc.bucket-fill\"]", row.get("tooltip").toString(), "a child that is set shows only its description: " + row);
    }

    private static Map<Flag, FlagState> withOne(Area a, Flag f, FlagState s) {
        Map<Flag, FlagState> m = new java.util.EnumMap<>(Flag.class);
        for (Flag x : Flag.values()) m.put(x, a.own(x));
        m.put(f, s);
        return m;
    }

    private static String withoutStop(String s) { return ProtectPanels.withoutStop(s); }

    @Test void everyLanguageJoinsDescriptionAndFollowsAsTwoSentences() {
        for (String code : Fakes.LANGUAGES) {
            YamlConfiguration y = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            String join = y.getString("menu.desc-follows");
            assertNotNull(join, code);
            assertTrue(join.contains("{desc}") && join.contains("{follows}"), code);
            String between = join.substring(join.indexOf("{desc}") + 6, join.indexOf("{follows}"));
            assertTrue(between.contains(".") || between.contains("。"), code + ": a full stop between: '" + between + "'");
            for (String k : List.of("member-added-for", "menu.add-quick-label", "menu.group-one", "menu.group-builtin-one", "menu.group-custom",
                    "menu.chest-group-one", "menu.chest-global-one"))
                assertTrue(y.isString(k), code + ": " + k);
        }
        assertEquals("Fills buckets", ProtectPanels.withoutStop("Fills buckets."));
        assertEquals("装满桶", ProtectPanels.withoutStop("装满桶。"));
    }

    // ---- 3: what "Set the rights to" shows ------------------------------------------------------------------------------

    @Test void aGroupKnowsWhichPresetItsRightsAre() {
        assertEquals("builder", Group.create("helpers", "builder").preset());
        assertEquals("visitor", Group.create("spawn", "shop", "visitor").preset());
        assertEquals("manager", Group.create("staff", "manager").preset());
        assertEquals("builder", Group.builtIn(Group.BUILDER).preset());
        assertEquals("manager", Group.builtIn(Group.MANAGER).preset());
        Group builder = Group.create("helpers", "builder");
        assertEquals("builder", builder.withRight(Flag.BUCKET_FILL, FlagState.INHERIT).preset(), "a child that follows its allowed parent is still the preset");
        assertEquals(Group.CUSTOM, builder.withRight(Flag.BUILD, FlagState.DENY).preset());
        assertEquals(Group.CUSTOM, builder.withManage(true).withRight(Flag.PVP, FlagState.DENY).preset());
        assertNull(new Group("empty", 0, "", Map.of(), Map.of(), false).preset(), "not set only without any right");
    }

    @Test void theGroupRowsShowThePresetTheRightsAre() {
        Group helpers = Group.create("helpers", "builder");
        Group odd = Group.create("odd", "visitor").withRight(Flag.PVP, FlagState.DENY);
        Area spawn = Fakes.spawn().withGroup(Group.create("spawn", "shop", "visitor"))
                .withGroup(new Group("empty", 0, "", Map.of(UUID.randomUUID(), "Bob"), Map.of(), false));
        ProtectPlugin plugin = plugin(List.of(spawn), Map.of("helpers", helpers, "odd", odd));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().select(viewer.getUniqueId(), "spawn");
        JsonObject doc = render(plugin, panels, viewer);
        assertEquals("builder", PanelTesting.find(doc, "gpreset:builder").get("value").getAsString());
        assertEquals("manager", PanelTesting.find(doc, "gpreset:manager").get("value").getAsString());
        assertEquals("visitor", PanelTesting.find(doc, "gpreset:shop").get("value").getAsString());
        assertEquals("-", PanelTesting.find(doc, "gpreset:empty").get("value").getAsString());
        assertEquals("builder", PanelTesting.find(doc, "ggpreset:helpers").get("value").getAsString());
        JsonObject custom = PanelTesting.find(doc, "ggpreset:odd");
        assertEquals(Group.CUSTOM, custom.get("value").getAsString());
        assertTrue(custom.toString().contains("\"custom\""), custom.toString());
        assertFalse(PanelTesting.find(doc, "gpreset:shop").toString().contains("\"-\""), "no 'not set' choice while rights are set");
        String all = doc.toString();
        assertTrue(all.contains("menu.group-one"), "singular for one player");
        assertEquals("Group empty (1 player)", Fakes.lang().plain((org.bukkit.command.CommandSender) null, "menu.group-one", "group", "empty"));
    }

    // ---- 5: group permission nodes --------------------------------------------------------------------------------------

    @Test void anAreaGroupGetsItsOwnNode() {
        assertEquals("vystormprotect.group.shop", Group.create("shop", "visitor").permission(), "global groups keep the node");
        assertEquals("vystormprotect.group.spawn.shop", Group.create("spawn", "shop", "visitor").permission());
        assertNotEquals(Group.defaultPermission("spawn", "shop"), Group.defaultPermission("market", "shop"));
        assertNotEquals(Group.defaultPermission("shop"), Group.defaultPermission("spawn", "shop"));
        // no global group name can produce an area group's node: group names have no dots
        assertFalse(Area.validName("spawn.shop"));
    }

    @Test void aPlayerWithTheAreaNodeIsNotInTheGlobalGroup() {
        Group global = Group.create("shop", "builder");
        Group own = Group.create("spawn", "shop", "visitor");
        Area spawn = Fakes.spawn().withGroup(own).withAttached(List.of("shop"));
        Player p = Fakes.player(0, 64, 0, own.permission());
        java.util.Set<String> nodes = ProtectPlugin.viewOf(p, java.util.Set.of(global.permission(), own.permission())).nodes();
        assertTrue(nodes.contains(own.permission()));
        assertFalse(nodes.contains(global.permission()), "the area node does not put the player into the global group");
        assertNotNull(spawn.group("shop"));
    }

    @Test void renamingAnAreaMovesTheDefaultNodesOfItsGroups() {
        Area spawn = Fakes.spawn().withGroup(Group.create("spawn", "shop", "visitor")).withGroup(Group.create("spawn", "vip", "visitor").withPermission("rank.vip"));
        Area hub = spawn.withName("hub");
        assertEquals("vystormprotect.group.hub.shop", hub.group("shop").permission());
        assertEquals("rank.vip", hub.group("vip").permission(), "a node typed by hand stays");
    }

    // ---- 4: small ones --------------------------------------------------------------------------------------------------

    @Test void timedAccessNamesItsLength() {
        assertEquals("day", Member.durationKey(ProtectPlugin.length("1d")));
        assertEquals("hour", Member.durationKey(ProtectPlugin.length("1h")));
        assertEquals("week", Member.durationKey(ProtectPlugin.length("7d")));
        assertEquals("for 1 day", Fakes.lang().plain((org.bukkit.command.CommandSender) null, "access." + Member.durationKey(86_400)));
    }

    @Test void theQuickAddButtonHasALabel() {
        Area spawn = Fakes.spawn();
        ProtectPlugin plugin = plugin(List.of(spawn), Map.of());
        ProtectPanels panels = new ProtectPanels(plugin, null);
        JsonObject add = PanelTesting.find(render(plugin, panels, admin()), "areas/spawn/add");
        assertNotNull(add);
        assertEquals("menu.add-quick-label", add.get("label").getAsString(), add.toString());
        assertEquals("+", Fakes.lang().plain((org.bukkit.command.CommandSender) null, "menu.add-quick-label"));
    }

}
