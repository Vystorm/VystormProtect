package at.esoren.vystormprotect;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The flags other plugins offer through Core (0.8.0): stored apart from the areas, decided in the same order as the
 * own flags (own entry, groups by priority, members or non-members, everyone; areas first, then the public region).
 */
class PluginFlagsTest {
    static final long NOW = 1_800_000_000L;
    static final String BOOST = "vystormrails.boost-rails", FARES = "vystormrails.fares";
    @TempDir Path dir;

    private static Guard guard(List<Area> areas, Map<String, Group> globals, Map<String, PublicRegion> publics, boolean[] on) {
        Guard g = new Guard(() -> on[0], (w, x, y, z, kinds) -> false);
        g.index(AreaIndex.of(areas, globals, NOW, publics));
        return g;
    }

    private static PluginFlagGuard flags(Guard g, PluginRules rules) {
        PluginFlagGuard f = new PluginFlagGuard(g);
        f.rules(rules);
        return f;
    }

    private static Group group(String name, int priority, String node, UUID... players) {
        Group g = new Group(name, priority, node, Map.of(), Map.of(), false);
        for (UUID id : players) g = g.withPlayer(id, "P");
        return g;
    }

    // ---- the rules as data -------------------------------------------------------------------------------------------

    @Test void rulesSetRemoveRenameAndDrop() {
        PluginRules r = PluginRules.EMPTY.with("spawn", Subject.EVERYONE, BOOST, FlagState.DENY).with("spawn", Subject.MEMBERS, FARES, FlagState.ALLOW);
        assertEquals(FlagState.DENY, r.get("spawn", Subject.EVERYONE, BOOST));
        assertEquals(FlagState.INHERIT, r.get("spawn", Subject.EVERYONE, FARES));
        assertEquals(FlagState.INHERIT, r.get("other", Subject.EVERYONE, BOOST));
        assertSame(r, r.with("spawn", Subject.EVERYONE, BOOST, FlagState.DENY), "no change, no copy");
        PluginRules renamed = r.renamed("spawn", "hub");
        assertEquals(Set.of("hub"), renamed.scopes());
        assertEquals(FlagState.ALLOW, renamed.get("hub", Subject.MEMBERS, FARES));
        assertTrue(renamed.without("hub").isEmpty());
        PluginRules cleared = r.with("spawn", Subject.EVERYONE, BOOST, FlagState.INHERIT).with("spawn", Subject.MEMBERS, FARES, null);
        assertTrue(cleared.isEmpty(), "a scope without entries is not kept");
        assertEquals(PluginRules.EMPTY, cleared);
    }

    @Test void brokenNamesAreDropped() {
        Map<String, Map<String, Map<String, FlagState>>> raw = Map.of("spawn", Map.of(
                Subject.EVERYONE, Map.of(BOOST, FlagState.DENY, "No Key", FlagState.DENY, "nodot", FlagState.DENY, FARES, FlagState.INHERIT),
                "somebody", Map.of(BOOST, FlagState.DENY)));
        PluginRules r = PluginRules.of(raw);
        assertEquals(Map.of(BOOST, FlagState.DENY), r.scope("spawn").of(Subject.EVERYONE));
        assertEquals(Set.of(Subject.EVERYONE), r.scope("spawn").subjects());
        assertTrue(PluginRules.validKey("vystorm_core.x-1"));
        assertFalse(PluginRules.validKey(".x"));
        assertFalse(PluginRules.validKey("x."));
    }

    @Test void fileRoundTripKeepsScopesWithDotsAndPublicRegions() throws Exception {
        UUID id = UUID.randomUUID();
        PluginRules r = PluginRules.EMPTY
                .with("spawn", Subject.EVERYONE, BOOST, FlagState.DENY)
                .with("spawn", Subject.player(id), FARES, FlagState.ALLOW)
                .with("spawn", Subject.own("builder"), FARES, FlagState.DENY)
                .with(PluginRules.GLOBAL, Subject.global("staff"), FARES, FlagState.ALLOW)
                .with(PluginRules.publicScope("world_nether"), Subject.EVERYONE, BOOST, FlagState.DENY);
        assertEquals(r, PluginRuleStore.parse(PluginRuleStore.write(r)));
        PluginRuleStore store = new PluginRuleStore(dir.resolve("plugin-flags.yml"), AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        assertEquals(PluginRules.EMPTY, store.load(), "no file, no rules");
        store.save(PluginRules.EMPTY);
        assertFalse(Files.exists(store.file()), "nothing set writes no file");
        store.save(r);
        assertEquals(r, store.load());
        Files.writeString(store.file(), "rules:\n  spawn: [broken\n");
        assertEquals(PluginRules.EMPTY, store.load());
        assertNotNull(store.blocked());
        assertThrows(java.io.IOException.class, () -> store.save(r), "a broken file is never overwritten");
    }

    // ---- the answer --------------------------------------------------------------------------------------------------

    @Test void noRulesNoAnswerAndTheMasterSwitch() {
        boolean[] on = {true};
        Guard g = guard(List.of(Fakes.spawn()), Map.of(), Map.of(), on);
        PluginFlagGuard f = flags(g, PluginRules.EMPTY);
        assertNull(f.answer(BOOST, false, null, "world", 0, 64, 0));
        f.rules(PluginRules.EMPTY.with("spawn", Subject.EVERYONE, BOOST, FlagState.DENY));
        assertEquals(Boolean.FALSE, f.answer(BOOST, false, null, "world", 0, 64, 0));
        assertNull(f.answer(BOOST, false, null, "world", 500, 64, 0), "outside the area");
        assertNull(f.answer(BOOST, false, null, "world_nether", 0, 64, 0), "another world");
        assertNull(f.answer(FARES, false, null, "world", 0, 64, 0), "another flag");
        on[0] = false;
        assertNull(f.answer(BOOST, false, null, "world", 0, 64, 0), "protection switched off: no say");
    }

    @Test void playerOrderOwnEntryGroupsMembersEveryone() {
        Player owner = Fakes.player(0, 64, 0), builder = Fakes.player(0, 64, 0), guest = Fakes.player(0, 64, 0), friend = Fakes.player(0, 64, 0);
        Area spawn = Fakes.spawn()
                .withGroup(group("crew", 5, "", builder.getUniqueId(), owner.getUniqueId()))
                .withPlayerFlag(friend.getUniqueId(), "Friend", Flag.BUILD, FlagState.ALLOW);
        Guard g = guard(List.of(spawn), Map.of(), Map.of(), new boolean[]{true});
        PluginRules r = PluginRules.EMPTY
                .with("spawn", Subject.EVERYONE, FARES, FlagState.DENY)
                .with("spawn", Subject.own("crew"), FARES, FlagState.ALLOW)
                .with("spawn", Subject.player(owner.getUniqueId()), FARES, FlagState.DENY);
        PluginFlagGuard f = flags(g, r);
        assertEquals(Boolean.FALSE, f.answer(FARES, true, guest, "world", 0, 64, 0), "everyone");
        assertEquals(Boolean.TRUE, f.answer(FARES, true, builder, "world", 0, 64, 0), "the group comes before everyone");
        assertEquals(Boolean.FALSE, f.answer(FARES, true, owner, "world", 0, 64, 0), "the own entry comes before the group");
        assertEquals(Boolean.FALSE, f.answer(FARES, false, builder, "world", 0, 64, 0), "a world flag ignores the player");
        f.rules(r.with("spawn", Subject.MEMBERS, FARES, FlagState.ALLOW).with("spawn", Subject.own("crew"), FARES, FlagState.INHERIT));
        assertEquals(Boolean.TRUE, f.answer(FARES, true, builder, "world", 0, 64, 0), "members");
        assertEquals(Boolean.TRUE, f.answer(FARES, true, friend, "world", 0, 64, 0), "an own entry in the area makes a member");
        assertEquals(Boolean.FALSE, f.answer(FARES, true, guest, "world", 0, 64, 0));
        f.rules(f.rules().with("spawn", Subject.NON_MEMBERS, FARES, FlagState.ALLOW));
        assertEquals(Boolean.TRUE, f.answer(FARES, true, guest, "world", 0, 64, 0), "non-members before everyone");
    }

    @Test void groupPriorityDenyWinsWithinOnePriorityAndGlobalGroups() {
        Player p = Fakes.player(0, 64, 0), staff = Fakes.player(0, 64, 0);
        Area spawn = Fakes.spawn()
                .withGroup(group("one", 5, "", p.getUniqueId()))
                .withGroup(group("two", 5, "", p.getUniqueId()))
                .withGroup(group("low", 1, "", p.getUniqueId()))
                .withAttached(List.of("staff"));
        Map<String, Group> globals = Map.of("staff", group("staff", 9, "vystormprotect.group.staff"));
        Guard g = guard(List.of(spawn), globals, Map.of(), new boolean[]{true});
        g.view(staff.getUniqueId(), new PlayerView(Set.of("vystormprotect.group.staff"), null));
        PluginRules r = PluginRules.EMPTY
                .with("spawn", Subject.own("low"), FARES, FlagState.DENY)
                .with("spawn", Subject.own("one"), FARES, FlagState.ALLOW);
        PluginFlagGuard f = flags(g, r);
        assertEquals(Boolean.TRUE, f.answer(FARES, true, p, "world", 0, 64, 0), "the higher priority decides");
        f.rules(r.with("spawn", Subject.own("two"), FARES, FlagState.DENY));
        assertEquals(Boolean.FALSE, f.answer(FARES, true, p, "world", 0, 64, 0), "deny wins within one priority");
        f.rules(PluginRules.EMPTY.with("spawn", Subject.EVERYONE, FARES, FlagState.DENY).with(PluginRules.GLOBAL, Subject.global("staff"), FARES, FlagState.ALLOW));
        assertEquals(Boolean.TRUE, f.answer(FARES, true, staff, "world", 0, 64, 0), "a global group's rule is read from the global scope");
        assertEquals(Boolean.FALSE, f.answer(FARES, true, p, "world", 0, 64, 0));
    }

    @Test void areasFirstThenThePublicRegionWhileItIsOn() {
        Player miner = Fakes.player(300, 64, 300), guest = Fakes.player(300, 64, 300);
        Group miners = PublicRegion.newGroup("miners");
        PublicRegion on = new PublicRegion("world", true, Map.of(), Map.of("miners", miners), null);
        PublicRegion off = new PublicRegion("world", false, Map.of(), Map.of("miners", miners), null);
        PluginRules r = PluginRules.EMPTY
                .with(PluginRules.publicScope("world"), Subject.EVERYONE, FARES, FlagState.DENY)
                .with(PluginRules.publicScope("world"), Subject.own("miners"), FARES, FlagState.ALLOW)
                .with("spawn", Subject.EVERYONE, FARES, FlagState.ALLOW);
        Guard g = guard(List.of(Fakes.spawn()), Map.of(), Map.of("world", on), new boolean[]{true});
        g.view(miner.getUniqueId(), new PlayerView(Set.of("vystormprotect.public.miners"), null));
        PluginFlagGuard f = flags(g, r);
        assertEquals(Boolean.FALSE, f.answer(FARES, true, guest, "world", 300, 64, 300), "the wilderness follows the public region");
        assertEquals(Boolean.TRUE, f.answer(FARES, true, miner, "world", 300, 64, 300), "its permission groups too");
        assertEquals(Boolean.TRUE, f.answer(FARES, true, guest, "world", 0, 64, 0), "an area that sets the flag decides first");
        f.rules(r.with("spawn", Subject.EVERYONE, FARES, FlagState.INHERIT));
        assertEquals(Boolean.FALSE, f.answer(FARES, true, guest, "world", 0, 64, 0), "an area that leaves it unset falls through");
        g.index(AreaIndex.of(List.of(Fakes.spawn()), Map.of(), NOW, Map.of("world", off)));
        assertNull(f.answer(FARES, true, guest, "world", 300, 64, 300), "a public region that is switched off says nothing");
    }

    @Test void bypassLiftsADenyOfAPlayerFlagOnly() {
        Player admin = Fakes.player(0, 64, 0, Guard.BYPASS);
        Guard g = guard(List.of(Fakes.spawn()), Map.of(), Map.of(), new boolean[]{true});
        PluginFlagGuard f = flags(g, PluginRules.EMPTY.with("spawn", Subject.EVERYONE, FARES, FlagState.DENY));
        assertEquals(Boolean.FALSE, f.answer(FARES, true, admin, "world", 0, 64, 0));
        g.toggleBypass(admin.getUniqueId());
        assertNull(f.answer(FARES, true, admin, "world", 0, 64, 0), "bypass on: the deny is lifted");
        assertEquals(Boolean.FALSE, f.answer(FARES, false, admin, "world", 0, 64, 0), "a world flag is not about the player");
    }

    // ---- the menu ----------------------------------------------------------------------------------------------------

    private static ProtectPlugin plugin(List<Area> areas, PluginRules rules) {
        ProtectPlugin plugin = org.mockito.Mockito.mock(ProtectPlugin.class);
        org.mockito.Mockito.when(plugin.lang()).thenReturn(Fakes.lang());
        org.mockito.Mockito.when(plugin.areas()).thenReturn(areas);
        org.mockito.Mockito.when(plugin.names()).thenReturn(areas.stream().map(Area::name).toList());
        org.mockito.Mockito.when(plugin.area(org.mockito.ArgumentMatchers.anyString())).thenAnswer(i -> areas.stream().filter(a -> a.name().equals(i.getArgument(0))).findFirst().orElse(null));
        org.mockito.Mockito.when(plugin.guard()).thenReturn(Fakes.guard(areas, null, null));
        org.mockito.Mockito.when(plugin.maxRadius()).thenReturn(Area.MAX_RADIUS);
        org.mockito.Mockito.when(plugin.managerRadius()).thenReturn(128);
        org.mockito.Mockito.when(plugin.on(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        org.mockito.Mockito.when(plugin.isEnabled()).thenReturn(true);
        org.mockito.Mockito.when(plugin.online()).thenReturn(List.of());
        org.mockito.Mockito.when(plugin.pluginRules()).thenReturn(rules);
        org.mockito.Mockito.when(plugin.resolveText(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.anyString())).thenAnswer(i -> i.getArgument(1));
        org.mockito.Mockito.when(plugin.offeredFlags()).thenReturn(List.of(
                new PluginFlagGuard.Offered("VystormRails", BOOST, "boost-rails", false, "Boost rails", "Boost rails push carts."),
                new PluginFlagGuard.Offered("VystormRails", FARES, "fares", true, "Station fares", ""),
                new PluginFlagGuard.Offered("VystormVeins", "vystormveins.vein-mining", "vein-mining", true, "Vein mining", "Break a whole vein.")));
        return plugin;
    }

    private static com.google.gson.JsonObject render(ProtectPanels panels, ProtectPlugin plugin, Player viewer) {
        return Vystorm.vystorm_core.panel.PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
    }

    private static com.google.gson.JsonObject find(com.google.gson.JsonObject doc, String id) { return Vystorm.vystorm_core.panel.PanelTesting.find(doc, id); }

    @Test void theFlagsPageListsTheFlagsOfOtherPluginsPerPlugin() {
        Player op = SetRightsTest.bukkit(true, SetRightsTest.set());
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()), PluginRules.EMPTY.with("spawn", Subject.EVERYONE, BOOST, FlagState.DENY));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        panels.state().select(op.getUniqueId(), "spawn");
        com.google.gson.JsonObject doc = render(panels, plugin, op);
        assertEquals("deny", find(doc, "pflag." + BOOST).get("value").getAsString());
        assertEquals("inherit", find(doc, "pflag." + FARES).get("value").getAsString());
        assertNotNull(find(doc, "pflag.vystormveins.vein-mining"));
        assertFalse(find(doc, "pflag." + BOOST).has("disabled") && find(doc, "pflag." + BOOST).get("disabled").getAsBoolean());
        assertTrue(doc.toString().contains("menu.plugins-section"), "one section per plugin");
        // for members only the flags about a player: a world effect has one answer per place
        panels.state().subject(op.getUniqueId(), Subject.MEMBERS);
        doc = render(panels, plugin, op);
        assertNull(find(doc, "pflag." + BOOST));
        assertNotNull(find(doc, "pflag." + FARES));
        // the filter also finds a plugin by its name
        panels.state().subject(op.getUniqueId(), Subject.EVERYONE);
        panels.state().filter(op.getUniqueId(), "veins");
        doc = render(panels, plugin, op);
        assertNull(find(doc, "pflag." + FARES));
        assertNotNull(find(doc, "pflag.vystormveins.vein-mining"));
    }

    @Test void aNegatedNodeLocksThePluginFlags() {
        Player op = SetRightsTest.bukkit(true, SetRightsTest.set(ProtectPlugin.PLUGIN_FLAGS, false));
        ProtectPlugin plugin = plugin(List.of(Fakes.spawn()), PluginRules.EMPTY);
        ProtectPanels panels = new ProtectPanels(plugin, null);
        panels.state().select(op.getUniqueId(), "spawn");
        com.google.gson.JsonObject doc = render(panels, plugin, op);
        assertTrue(find(doc, "pflag." + FARES).get("disabled").getAsBoolean());
        assertFalse(find(doc, "flag.pvp").has("disabled") && find(doc, "flag.pvp").get("disabled").getAsBoolean(), "the own flags stay free");
    }

    @Test void theChestHasAPluginsTileAndShowsOnePluginAtATime() {
        Area spawn = Fakes.spawn();
        List<AreaChest.Slot> plain = AreaChest.areaLayout(MenuState.Page.FLAGS, spawn, Flag.Group.BUILDING, true, true, List.of(), List.of());
        assertTrue(plain.stream().noneMatch(x -> x.action().equals("plugins")), "no plugin offers flags: no tile");
        List<AreaChest.Slot> group = AreaChest.areaLayout(MenuState.Page.FLAGS, spawn, Flag.Group.BUILDING, true, true, List.of(), List.of(), true, null);
        assertEquals(12, group.stream().filter(x -> x.action().equals("plugins")).findFirst().orElseThrow().index(), "after the eleven groups");
        assertTrue(group.stream().anyMatch(x -> x.action().equals("flag")), "the group's flags while no plugin is chosen");
        List<AreaChest.Slot> rails = AreaChest.areaLayout(MenuState.Page.FLAGS, spawn, Flag.Group.BUILDING, true, true, List.of(), List.of(), true, List.of(BOOST, FARES));
        assertTrue(rails.stream().noneMatch(x -> x.action().equals("flag")));
        List<AreaChest.Slot> rows = rails.stream().filter(x -> x.action().equals("plugin-flag")).toList();
        assertEquals(List.of(BOOST, FARES), rows.stream().map(AreaChest.Slot::key).toList());
        assertEquals(AreaChest.FIRST_FLAG, rows.getFirst().index());
        MenuState st = new MenuState();
        UUID me = UUID.randomUUID();
        st.pluginGroup(me, "VystormRails");
        st.group(me, Flag.Group.MOBS);
        assertNull(st.pluginGroup(me), "choosing a flag group leaves the plugin");
    }
}
