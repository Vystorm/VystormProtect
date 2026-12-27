package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** 0.12.0 menu polish: no repeated lines, short captions, the everyday actions first, reload as a button. */
class MenuPolishTest {
    private ProtectPlugin plugin(List<Area> areas, boolean hint, boolean picker) {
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
        when(plugin.online()).thenReturn(new ArrayList<>());
        when(plugin.picker()).thenReturn(picker);
        return plugin;
    }

    private static Player admin() { return Fakes.player(0, 64, 0, ProtectPlugin.ADMIN, ProtectPlugin.BYPASS); }

    private static JsonObject render(ProtectPanels panels, ProtectPlugin plugin, Player viewer) {
        return PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
    }

    @Test void theStartOfferDoesNotRepeatItsHeadingAndHasNoBrackets() {
        ProtectPlugin plugin = plugin(List.of(), true, false);
        JsonObject doc = render(new ProtectPanels(plugin, null), plugin, admin());
        String text = doc.toString();
        assertTrue(text.contains("hint.title"), "the heading stays");
        assertFalse(text.contains("hint.text"), "the chat line 'Vystorm Protect: nothing is protected yet.' is not repeated");
        assertTrue(PanelTesting.find(doc, "hint-spawn").toString().contains("menu.hint-spawn"));
        assertTrue(PanelTesting.find(doc, "hint-choose").toString().contains("menu.hint-choose"));
        assertTrue(PanelTesting.find(doc, "hint-later").toString().contains("menu.hint-later"));
    }

    @Test void whileTheOfferIsShownThereIsOnlyOneWayToProtectTheSpawn() {
        ProtectPlugin offered = plugin(List.of(), true, false);
        JsonObject doc = render(new ProtectPanels(offered, null), offered, admin());
        assertNotNull(PanelTesting.find(doc, "hint-spawn"), "the offer is there");
        assertNull(PanelTesting.find(doc, "spawn"), "no second 'Protect the spawn' in the tools");
        ProtectPlugin dismissed = plugin(List.of(), false, false);
        JsonObject after = render(new ProtectPanels(dismissed, null), dismissed, admin());
        assertNull(PanelTesting.find(after, "hint-spawn"));
        assertNotNull(PanelTesting.find(after, "spawn"), "once the offer is gone the tool button is back");
        List<String> chest = AreaChest.listLayout(0, true, false, true, true).stream().map(AreaChest.Slot::action).toList();
        assertTrue(chest.contains("hint-spawn") && !chest.contains("spawn"), chest.toString());
        List<String> chestAfter = AreaChest.listLayout(0, true, false, true, false).stream().map(AreaChest.Slot::action).toList();
        assertTrue(chestAfter.contains("spawn") && !chestAfter.contains("hint-spawn"), chestAfter.toString());
    }

    @Test void theTopTabsHaveShortCaptions() {
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()), false, false);
        String tabs = PanelTesting.find(render(new ProtectPanels(plugin, null), plugin, admin()), "navigation").toString();
        assertTrue(tabs.contains("menu.areas"), tabs);
        assertTrue(tabs.contains("menu.tab.hub"), tabs);
        assertFalse(tabs.contains("qol.hub"), tabs);
    }

    @Test void reloadIsAButtonForAdminsOnly() {
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()), false, false);
        assertNotNull(PanelTesting.find(render(new ProtectPanels(plugin, null), plugin, admin()), "reload"));
        JsonObject staff = render(new ProtectPanels(plugin, null), plugin, Fakes.player(0, 64, 0, ProtectPlugin.BYPASS));
        assertNull(PanelTesting.find(staff, "reload"));
    }

    @Test void theOverlapRuleIsOnlyShownWhereAreasOverlap() {
        ProtectPlugin alone = plugin(List.of(Fakes.spawn()), false, false);
        JsonObject doc = render(new ProtectPanels(alone, null), alone, admin());
        assertNotNull(PanelTesting.find(doc, "overlap-none"));
        assertNull(PanelTesting.find(doc, "overlap-rule"));
        ProtectPlugin both = plugin(List.of(Fakes.spawn(), AreaTest.circle("market", 0, 0, 5)), false, false);
        ProtectPanels panels = new ProtectPanels(both, null);
        Player viewer = admin();
        panels.state().select(viewer.getUniqueId(), "spawn");
        assertNotNull(PanelTesting.find(render(panels, both, viewer), "overlap-rule"));
    }

    @Test void borderAndTeleportComeBeforeThePresetAndDeleteIsLast() {
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()), false, false);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().page(viewer.getUniqueId(), MenuState.Page.MORE);
        List<String> ids = PanelTesting.ids(render(panels, plugin, viewer));
        int show = ids.indexOf("show"), tp = ids.indexOf("tp"), preset = ids.indexOf("preset"), apply = ids.indexOf("preset-apply"), delete = ids.indexOf("delete");
        assertTrue(show >= 0 && show < tp && tp < preset && preset < apply && apply < delete, ids.toString());
    }

    @Test void withThePickerAddPlayerOpensThePeopleTab() {
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()), false, true);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().page(viewer.getUniqueId(), MenuState.Page.PEOPLE);
        JsonObject doc = render(panels, plugin, viewer);
        assertNotNull(PanelTesting.find(doc, "add-pick"));
        assertFalse(doc.toString().contains("\"menu.add\""), "no own section around the one button");
        List<String> ids = PanelTesting.ids(doc);
        assertTrue(ids.indexOf("add-pick") < ids.indexOf("gnew"), ids.toString());
    }

    @Test void theNewKeysExistInEveryLanguage() throws Exception {
        for (String code : List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el")) {
            YamlConfiguration c = new YamlConfiguration();
            try (var in = getClass().getResourceAsStream("/lang/" + code + ".yml")) {
                c.loadFromString(new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            }
            for (String k : List.of("menu.hint-spawn", "menu.hint-choose", "menu.hint-later", "menu.reload", "menu.reload-desc", "menu.tab.hub", "menu.tab.rules")) {
                String v = c.getString(k);
                assertNotNull(v, code + " " + k);
                assertFalse(v.startsWith("["), code + " " + k + " has no brackets");
            }
            assertTrue(c.getString("menu.hint-spawn").contains("{radius}"), code);
            assertTrue(c.getString("menu.tab.hub").length() <= 10, code + " short hub tab");
            assertTrue(c.getString("menu.tab.rules").length() <= 10, code + " short rules tab");
        }
    }
}
