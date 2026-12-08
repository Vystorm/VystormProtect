package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.picker.PickedPlayer;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/** "Add player" of the People part through Core's player picker (0.5.0), and the old rows when Core has none. */
class PeoplePickerTest {
    private final List<Player> online = new ArrayList<>();

    private ProtectPlugin plugin(List<Area> areas, boolean picker) {
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        when(plugin.lang()).thenReturn(Fakes.lang());
        when(plugin.areas()).thenReturn(areas);
        when(plugin.names()).thenReturn(areas.stream().map(Area::name).toList());
        when(plugin.area(anyString())).thenAnswer(i -> areas.stream().filter(a -> a.name().equals(i.getArgument(0))).findFirst().orElse(null));
        when(plugin.guard()).thenReturn(Fakes.guard(areas, null, null));
        when(plugin.maxRadius()).thenReturn(Area.MAX_RADIUS);
        when(plugin.on(any())).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.online()).thenReturn(online);
        when(plugin.picker()).thenReturn(picker);
        return plugin;
    }

    private static Player admin() { return Fakes.player(0, 64, 0, ProtectPlugin.ADMIN, ProtectPlugin.BYPASS); }

    @Test void withThePickerThePeoplePartHasOneAddButtonInsteadOfTheOnlineRowsAndTheTypedName() {
        Player alex = Fakes.player(5, 64, 5);
        when(alex.getName()).thenReturn("Alex");
        online.add(alex);
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()), true);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().select(viewer.getUniqueId(), "spawn");
        panels.state().page(viewer.getUniqueId(), MenuState.Page.PEOPLE);
        JsonObject doc = PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
        assertNotNull(PanelTesting.find(doc, "add-pick"));
        assertNull(PanelTesting.find(doc, "add:" + alex.getUniqueId()), "no own online rows");
        assertNull(PanelTesting.find(doc, "add-name"), "no typed name");
        assertNotNull(PanelTesting.find(doc, "gnew"), "the groups stay below");
        assertEquals("people", PanelTesting.find(doc, "page").get("selected").getAsString());
    }

    @Test void withoutThePickerThePeoplePartIsAsBefore() {
        Player alex = Fakes.player(5, 64, 5);
        when(alex.getName()).thenReturn("Alex");
        online.add(alex);
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()), false);
        JsonObject doc = PanelTesting.render(new ProtectPanels(plugin, null).spec(plugin.lang()), admin(), null);
        assertNull(PanelTesting.find(doc, "add-pick"));
        assertNotNull(PanelTesting.find(doc, "add:" + alex.getUniqueId()));
        assertNotNull(PanelTesting.find(doc, "add-name"));
    }

    @Test void thePickedPlayersBecomeBuildersAndTheMenuComesBackToThePeopleTabOfThatArea() {
        Area market = AreaTest.circle("market", 500, 500, 5);
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn(), market), true);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        when(plugin.panels()).thenReturn(panels);
        when(plugin.addMember(any(), anyString(), any(), anyString(), any())).thenReturn(true);
        Player viewer = admin();
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Result one = PeoplePicker.add(plugin, viewer, "market", List.of(new PickedPlayer(a, "Alex", true, 0)));
        assertTrue(one.success());
        assertTrue(one.message().contains("Alex") && one.message().contains("market"), one.message());
        verify(plugin).addMember(viewer, "market", a, "Alex", Member.Role.BUILDER);
        assertEquals("market", panels.state().selected(viewer.getUniqueId()));
        assertEquals(MenuState.Page.PEOPLE, panels.state().page(viewer.getUniqueId()));
        Result two = PeoplePicker.add(plugin, viewer, "market", List.of(new PickedPlayer(a, "Alex", true, 0), new PickedPlayer(b, "Bea", false, 0)));
        assertTrue(two.message().contains("2"), two.message());
    }

    @Test void aStrangerOrAGoneAreaAddsNobody() {
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()), true);
        when(plugin.panels()).thenReturn(new ProtectPanels(plugin, null));
        UUID a = UUID.randomUUID();
        List<PickedPlayer> pick = List.of(new PickedPlayer(a, "Alex", true, 0));
        assertTrue(PeoplePicker.add(plugin, Fakes.player(0, 64, 0), "spawn", pick).success(), "back to the menu with the reason");
        assertTrue(PeoplePicker.add(plugin, admin(), "gone", pick).success());
        verify(plugin, never()).addMember(any(), anyString(), eq(a), anyString(), any());
    }

    @Test void onePickTicksAtMostTheRoomLeftInTheArea() {
        Area a = Fakes.spawn();
        assertEquals(PeoplePicker.MAX_PICK, PeoplePicker.room(a));
        for (int i = 0; i < Area.MAX_MEMBERS - 3; i++) a = a.withMember(new Member(UUID.randomUUID(), "p" + i, Member.Role.BUILDER));
        assertEquals(3, PeoplePicker.room(a));
    }

    @Test void theNewTextsAreInEveryLanguageAndTheButtonFitsAScreenTile() {
        for (String code : Fakes.LANGUAGES) {
            YamlConfiguration c = YamlConfiguration.loadConfiguration(new java.io.File("src/main/resources/lang/" + code + ".yml"));
            for (String k : List.of("menu.add-pick", "menu.add-pick-confirm")) {
                String v = c.getString(k);
                assertNotNull(v, code + " " + k);
                assertTrue(v.codePointCount(0, v.length()) <= 14, code + " " + k + ": " + v);
            }
            for (String k : List.of("menu.add-pick-desc", "menu.add-pick-title", "menu.add-pick-sub")) assertNotNull(c.getString(k), code + " " + k);
            assertTrue(c.getString("members-added").contains("{count}"), code);
        }
    }
}
