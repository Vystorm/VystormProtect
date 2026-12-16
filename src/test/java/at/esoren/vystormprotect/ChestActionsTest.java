package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import Vystorm.vystorm_core.API;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedConstruction;

class ChestActionsTest {
    private final ProtectPlugin plugin = mock(ProtectPlugin.class);
    private final API api = mock(API.class, RETURNS_DEEP_STUBS);
    private final Player player = Fakes.player(0, 64, 0, ProtectPlugin.ADMIN, ProtectPlugin.BYPASS);
    private final ProtectPanels panels = new ProtectPanels(plugin, null);
    private Inventory current;
    private MockedConstruction<ItemStack> items;

    @BeforeEach void setup() {
        var lang = Fakes.lang();
        when(plugin.lang()).thenReturn(lang);
        when(plugin.core()).thenReturn(api);
        when(plugin.panels()).thenReturn(panels);
        when(plugin.isEnabled()).thenReturn(true);
        var guard = Fakes.guard(List.of(), null, null);
        when(plugin.guard()).thenReturn(guard);
        var region = PublicRegion.empty("world");
        when(plugin.publicRegion("world")).thenReturn(region);
        items = mockConstruction(ItemStack.class);
        when(api.compat().platform().createInventory(any(InventoryHolder.class), eq(54), any(Component.class))).thenAnswer(i -> {
            InventoryHolder holder = i.getArgument(0);
            current = mock(Inventory.class);
            when(current.getHolder()).thenReturn(holder);
            return current;
        });
        // menu clicks run on the clicking player's thread next tick (entity task); here at once
        var tasks = mock(Vystorm.vystorm_core.schedule.TaskGroup.class);
        when(plugin.tasks()).thenReturn(tasks);
        doAnswer(i -> { i.<Runnable>getArgument(2).run(); return null; })
                .when(tasks).entityLater(any(org.bukkit.entity.Entity.class), eq(1L), any(Runnable.class));
    }

    @AfterEach void closeItems() { if (items != null) items.close(); }

    private void click(int slot) {
        InventoryClickEvent e = mock(InventoryClickEvent.class);
        when(e.getInventory()).thenReturn(current);
        when(e.getWhoClicked()).thenReturn(player);
        when(e.getRawSlot()).thenReturn(slot);
        when(e.getClick()).thenReturn(ClickType.LEFT);
        new AreaChest.Clicks().click(e);
        verify(e).setCancelled(true);
    }

    @Test void areaSearchAndBackRememberTheViewedPage() {
        var areas = IntStream.range(0, 40).mapToObj(i -> Fakes.spawn().withName("area-" + (100 + i))).toList();
        when(plugin.areas()).thenReturn(areas);
        when(plugin.area(anyString())).thenAnswer(i -> areas.stream().filter(a -> a.name().equals(i.getArgument(0))).findFirst().orElse(null));
        AreaChest.openList(plugin, player);
        click(38);
        click(1);
        var state = panels.state();
        assertEquals(ProtectPanels.visible(areas, player).get(35).name(), state.selected(player.getUniqueId()));
        click(45);
        assertEquals(1, state.chestPage(player.getUniqueId(), "areas").index);
        click(37);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<java.util.function.Consumer<String>> apply = ArgumentCaptor.forClass(java.util.function.Consumer.class);
        verify(api.dialogs()).prompt(isNull(), eq(player), anyString(), anyString(), eq(""), apply.capture(), any(), any());
        apply.getValue().accept("AREA-138");
        click(1);
        assertEquals("area-138", state.selected(player.getUniqueId()));
    }

    @Test void switchAndBulkRepairWaitForTheDialog() {
        when(plugin.saved(Feature.PROTECTION)).thenReturn(true);
        doCallRealMethod().when(plugin).menuFeature(player, Feature.PROTECTION, false);
        AreaChest.openList(plugin, player);
        click(46);
        var confirm = ArgumentCaptor.forClass(Runnable.class);
        verify(api.dialogs()).confirm(isNull(), eq(player), anyString(), anyString(), confirm.capture(), any(), any());
        verify(plugin, never()).setFeature(any(), any(), anyBoolean());
        confirm.getValue().run();
        verify(plugin).setFeature(player, Feature.PROTECTION, false);
        clearInvocations(api.dialogs());
        when(plugin.flightPreview(player, "all-online")).thenReturn("Alex");
        doCallRealMethod().when(plugin).askFlight(player, "all-online");
        click(51);
        click(53);
        verify(api.dialogs()).confirm(isNull(), eq(player), anyString(), eq("Alex"), confirm.capture(), any(), any());
        verify(plugin, never()).fixFlight(any(), any());
        confirm.getValue().run();
        verify(plugin).fixFlight(player, "all-online");
    }

    @Test void hubAndGlobalGroupActionsUseExistingRoutes() {
        AreaChest.openList(plugin, player);
        click(44);
        verify(player).performCommand("vmenu");
        click(52);
        click(53);
        verify(plugin).askGroupName(player, null);

        var area = Fakes.spawn();
        when(plugin.area("spawn")).thenReturn(area);
        when(plugin.groups()).thenReturn(Map.of("staff", Group.create("staff", "builder")));
        panels.open(player, "spawn", MenuState.Page.PEOPLE);
        click(44);
        click(0);
        verify(plugin).group(player, "staff", "attach", "spawn", null);
        when(plugin.area("spawn")).thenReturn(area.withAttached(List.of("staff")));
        AreaChest.open(plugin, player);
        click(44);
        click(0);
        verify(plugin).group(player, "staff", "detach", "spawn", null);
    }

    @Test void selectingAnEntryOnPageTwoRemovesItFromTheSelectedRule() {
        var rule = ListRule.BLOCK_PLACE;
        var entries = java.util.Arrays.stream(org.bukkit.Material.values()).limit(50).map(Enum::name).toList();
        var value = new ListRule.Value(false, entries);
        var area = Fakes.spawn().withList(rule, value);
        when(plugin.area("spawn")).thenReturn(area);
        panels.open(player, "spawn", MenuState.Page.RULES);
        click(27 + rule.ordinal());
        click(50);
        click(0);
        verify(plugin).list(player, "spawn", rule.key, "remove", entries.get(45));
        click(45);
        click(27 + rule.ordinal());
        click(1);
        verify(plugin).list(player, "spawn", rule.key, "remove", entries.get(46));

        when(plugin.publicRegion("world")).thenReturn(PublicRegion.empty("world").withList(rule, value));
        panels.state().publicPage(player.getUniqueId(), MenuState.Page.RULES);
        panels.open(player, ProtectPanels.PUBLIC_KEY, MenuState.Page.RULES);
        int slot = AreaChest.publicLayout(MenuState.Page.RULES, Flag.Group.BUILDING, plugin.publicRegion("world")).stream()
                .filter(row -> rule.key.equals(row.key())).findFirst().orElseThrow().index();
        click(slot);
        click(50);
        click(0);
        verify(plugin).publicList(player, rule.key, "remove", entries.get(45), "world");
    }

    @Test void publicPluginFlagsUseTheSelectedWorldAndSubjectOnLaterPages() {
        String world = "other";
        var group = PublicRegion.newGroup("staff");
        var region = PublicRegion.empty(world).withGroup(group);
        var flags = IntStream.range(0, 47).mapToObj(i -> new PluginFlagGuard.Offered("Rail", "rail.f" + i, "f" + i, i != 0, "Flag " + i, "")).toList();
        when(plugin.publicRegion(world)).thenReturn(region);
        when(plugin.publicWorlds()).thenReturn(List.of(world));
        when(plugin.offeredFlags()).thenReturn(flags);
        when(plugin.pluginRules()).thenReturn(PluginRules.EMPTY);
        plugin.guard().index(AreaIndex.of(List.of(), Map.of(), 0, Map.of(world, region)));
        String who = ProtectPanels.publicSubjects(region).getLast();
        panels.state().publicWorld(player.getUniqueId(), world);
        panels.state().subject(player.getUniqueId(), who);
        panels.open(player, ProtectPanels.PUBLIC_KEY, MenuState.Page.FLAGS);
        click(52);
        click(0);
        click(50);
        click(0);
        verify(plugin).setPluginFlag(player, PluginRules.publicScope(world), who, "rail.f46", FlagState.INHERIT.next());
    }
}
