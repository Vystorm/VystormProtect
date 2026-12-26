package at.esoren.vystormprotect;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.nio.file.Files;
import java.nio.file.Path;
import org.bukkit.configuration.InvalidConfigurationException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;

class AnnoyanceTest {
    @TempDir Path dir;

    @Test void externalFlagEditsSurviveInGameWrites() throws Exception {
        Path path = dir.resolve("plugin-flags.yml");
        PluginRuleStore store = new PluginRuleStore(path, AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        store.load();
        Files.writeString(path, "# edited\nversion: 1\n");
        assertThrows(java.io.IOException.class, () -> store.save(PluginRules.EMPTY));
        assertEquals("# edited\nversion: 1\n", Files.readString(path));
    }

    @Test void malformedFlagFilesAreRejected() {
        for (String yaml : java.util.List.of("version: 2", "rules: []", "rules: {spawn: 3}",
                "rules: {spawn: {everyone: {example.jump: typo}}}"))
            assertThrows(InvalidConfigurationException.class, () -> PluginRuleStore.parse(yaml), yaml);
    }

    @Test void commandEntriesCannotSilentlyBroaden() {
        assertNull(ListRule.COMMANDS_BLOCKED.normalise("/home bed"));
        assertEquals("home", ListRule.command("/home bed"));
    }

    @Test void changingKindKeepsCustomPriority() {
        assertEquals(47, Fakes.spawn().withPriority(47).withKind("safe").priority());
    }

    @Test void worldNamesAndDisplayNamesRoundTrip() throws Exception {
        String world = "My World 2";
        String stored = Rule.Place.of(world, 1, 64, 4, 20, -5);
        assertEquals(world, Rule.Place.parse(stored).world());
        assertEquals(stored, Rule.RESPAWN.normalise(stored));
        Area named = Fakes.spawn().withValue(Rule.DISPLAY_NAME, "Plaza Central");
        AreaStore store = new AreaStore(dir.resolve("areas.yml"), Files::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        store.save(List.of(named));
        Area loaded = store.load().areas().getFirst();
        assertEquals("Plaza Central", loaded.displayName());
        assertEquals("spawn", loaded.name());
    }

    @Test void oversizedListsIdentifyTheListAndExcess() throws Exception {
        String commands = String.join(", ", java.util.stream.IntStream.range(0, 66).mapToObj(i -> "cmd" + i).toList());
        Path file = dir.resolve("areas.yml");
        Files.writeString(file, "areas:\n  town:\n    world: world\n    x: 0\n    z: 0\n    radius: 5\n    lists:\n      commands-blocked:\n        items: [" + commands + "]\n");
        AreaStore store = new AreaStore(file, Files::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        assertTrue(store.load().problems().stream().anyMatch(x -> x.contains("commands-blocked") && x.contains("by 2")));
        assertThrows(AreaStore.Refused.class, () -> store.save(List.of()));
    }

    @Test void publicCopiesAndGroupRemovalAreScoped() {
        String key = "test.jump", subject = Subject.own("crew");
        PluginRules rules = PluginRules.EMPTY.with("src", subject, key, FlagState.DENY)
                .with("dst", Subject.EVERYONE, key, FlagState.ALLOW);
        PluginRules copy = rules.copied("src", "dst");
        assertEquals(FlagState.INHERIT, copy.get("dst", Subject.EVERYONE, key));
        assertEquals(FlagState.DENY, copy.get("dst", subject, key));
        assertEquals(FlagState.DENY, copy.withoutSubject("dst", subject).get("src", subject, key));
        assertTrue(copy.copied("empty", "dst").scope("dst").isEmpty());
    }

    @Test void damageAndDeathRespectMasterSwitch() {
        Area area = Fakes.spawn().withFlag(Flag.INVINCIBLE, FlagState.ALLOW)
                .withFlag(Flag.KEEP_INVENTORY, FlagState.ALLOW).withFlag(Flag.KEEP_XP, FlagState.ALLOW);
        boolean[] enabled = {true};
        PlayerRules.Host host = mock(PlayerRules.Host.class);
        when(host.guard()).thenReturn(Fakes.guard(List.of(area), enabled, null));
        PlayerRules rules = new PlayerRules(host);
        Player player = Fakes.player(0, 64, 0);
        for (boolean active : List.of(true, false)) {
            enabled[0] = active;
            EntityDamageEvent damage = mock(EntityDamageEvent.class);
            when(damage.getEntity()).thenReturn(player);
            when(damage.getCause()).thenReturn(EntityDamageEvent.DamageCause.CONTACT);
            PlayerDeathEvent death = mock(PlayerDeathEvent.class);
            when(death.getEntity()).thenReturn(player);
            rules.damage(damage);
            rules.death(death);
            verify(damage, times(active ? 1 : 0)).setCancelled(true);
            verify(death, times(active ? 1 : 0)).setKeepInventory(true);
            verify(death, times(active ? 1 : 0)).setKeepLevel(true);
        }
    }

    @Test void oneTeleportChainCanUseDifferentAreas() {
        PlayerRules rules = new PlayerRules(mock(PlayerRules.Host.class));
        UUID id = UUID.randomUUID();
        assertTrue(rules.sendOnEntry(id, "a", 100));
        assertTrue(rules.sendOnEntry(id, "b", 101));
        assertFalse(rules.sendOnEntry(id, "a", 102));
        assertTrue(rules.sendOnEntry(id, "a", 3100));
    }

    @Test void borderCoordinatesRespectShapeAndHeight() {
        Area area = Fakes.spawn().withShape(Shape.SQUARE).withHeight(10, 20);
        assertArrayEquals(new double[]{11, 20, 1}, BorderPreview.nearestEdge(area, new Location(Fakes.WORLD, 9, 64, 1)));
        for (double[] point : BorderPreview.points(area, 9, 64, 1, 48, 10)) assertEquals(20, point[1]);
    }

    @Test void durationAcceptsWeekendPassesAndRejectsJunk() {
        assertEquals(2 * 86400, ProtectInputs.length("2d"));
        assertEquals(1800, ProtectInputs.length("30m"));
        assertEquals(0, ProtectInputs.length("forever"));
        assertEquals(-1, ProtectInputs.length("-3d"));
    }

    @Test void newPresetsLeaveFlightAndGrowthToUnderlyingRules() {
        assertEquals(FlagState.ALLOW, Group.presetRights("build-only").get(Flag.BUILD));
        assertNull(Group.presetRights("build-only").get(Flag.FLIGHT));
        assertEquals(FlagState.ALLOW, Group.presetRights("builder").get(Flag.FLIGHT));
        assertFalse(Presets.of(Presets.LIVING).containsKey(Flag.CROP_GROWTH));
        assertEquals(FlagState.DENY, Presets.of("safe").get(Flag.CROP_GROWTH));
        assertEquals(FlagState.DENY, Presets.of(Presets.LIVING).get(Flag.PVP));
    }

    @Test void publicActivationListsPluginAndAffectedGroup() {
        String world = "world", key = "test.jump";
        PluginRules rules = PluginRules.EMPTY.with(PluginRules.publicScope(world), Subject.own("crew"), key, FlagState.DENY);
        assertEquals(List.of("test.jump (g.crew)"), ProtectPlugin.blocking(PublicRegion.empty(world), rules));
    }

    @Test void rollbackRestoresFlagFileIncludingCommentsAndMissingFile() throws Exception {
        Path file = dir.resolve("plugin-flags.yml");
        PluginRuleStore store = new PluginRuleStore(file, AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        PluginRules rules = PluginRules.EMPTY.with("hub", Subject.EVERYONE, "test.jump", FlagState.DENY);
        store.load();
        String missing = store.snapshot();
        store.save(rules);
        store.restore(missing);
        assertFalse(Files.exists(file));
        Files.writeString(file, "# owner notes\nversion: 1\n");
        store.load();
        String text = store.snapshot();
        store.save(rules);
        store.restore(text);
        assertEquals("# owner notes\nversion: 1\n", Files.readString(file));
    }

    @Test void personalViewAndPotionsSurviveAVisit() {
        Area area = Fakes.spawn().withValue(Rule.TIME_LOCK, "6000").withValue(Rule.WEATHER_LOCK, "rain")
                .withList(ListRule.EFFECTS, new ListRule.Value(false, List.of("speed:2")));
        PlayerRules.Host host = mock(PlayerRules.Host.class);
        when(host.guard()).thenReturn(Fakes.guard(List.of(area), null, null));
        when(host.effects()).thenReturn(PlayerModel.EFFECTS);
        PlayerRules rules = new PlayerRules(host);
        PlayerModel m = new PlayerModel(0, 64, 0);
        when(m.player.isPlayerTimeRelative()).thenReturn(true);
        when(m.player.getPlayerTimeOffset()).thenReturn(123L);
        when(m.player.getPlayerWeather()).thenReturn(org.bukkit.WeatherType.CLEAR);
        m.effects.put("speed", false);
        rules.refresh(m.player);
        m.moveTo(20, 64, 0);
        rules.refresh(m.player);
        assertEquals(Boolean.FALSE, m.effects.get("speed"));
        verify(m.player).setPlayerTime(123L, true);
        verify(m.player).setPlayerWeather(org.bukkit.WeatherType.CLEAR);
        m.effects.clear();
        m.moveTo(0, 64, 0);
        rules.refresh(m.player);
        assertEquals(Boolean.TRUE, m.effects.get("speed"));
        m.effects.put("speed", false);
        m.moveTo(20, 64, 0);
        rules.refresh(m.player);
        assertEquals(Boolean.FALSE, m.effects.get("speed"));
    }

    @Test void healsToReducedMaximum() {
        Area area = Fakes.spawn().withValue(Rule.HEAL_AMOUNT, "3");
        PlayerRules.Host host = mock(PlayerRules.Host.class);
        when(host.guard()).thenReturn(Fakes.guard(List.of(area), null, null));
        Player player = Fakes.player(1, 64, 1);
        when(player.getHealth()).thenReturn(8.5);
        when(player.getMaxHealth()).thenReturn(10.0);
        new PlayerRules(host).second(List.of(player));
        verify(player).setHealth(10.0);
    }

    @Test void pickupUsesTheDecidingAreaAndAction() {
        Guard guard = Fakes.guard(List.of(Fakes.spawn().withFlag(Flag.ITEM_PICKUP, FlagState.DENY)), null, null);
        ProtectHandlers.Notice notice = mock(ProtectHandlers.Notice.class);
        Player player = Fakes.player(0, 64, 0);
        var event = mock(org.bukkit.event.entity.EntityPickupItemEvent.class);
        var item = Fakes.entity(org.bukkit.entity.Item.class, 1, 64, 1);
        when(event.getEntity()).thenReturn(player);
        when(event.getItem()).thenReturn(item);
        new ProtectHandlers(guard, notice).pickup(event);
        verify(notice).denied(player, Flag.ITEM_PICKUP, "spawn");
        verify(event).setCancelled(true);
    }

    @Test void aBadReloadKeepsTheWholeWorkingSnapshot() throws Exception {
        var owner = mock(org.bukkit.plugin.java.JavaPlugin.class);
        when(owner.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        ProtectPlugin plugin = spy(new ProtectPlugin(owner));
        doNothing().when(plugin).apply();
        Path areas = dir.resolve("areas.yml");
        var store = new AreaStore(areas, Files::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        field(plugin, "store", store);
        field(plugin, "pluginStore", new PluginRuleStore(dir.resolve("plugin-flags.yml"), AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT));
        field(plugin, "pluginFlags", new PluginFlagGuard(Fakes.guard(List.of(), null, null)));
        Area spawn = Fakes.spawn().withCreated(1);
        store.save(List.of(spawn));
        plugin.loadAreas(null);
        Files.writeString(areas, Files.readString(areas) + "\nextra: bad\n");
        Files.writeString(areas, Files.readString(areas).replace("pvp:", "pvvvp:"));
        plugin.loadAreas(null);
        assertEquals(spawn, plugin.area("spawn"));
        assertTrue(store.blocked().contains("pvvvp"));
    }

    @Test void renameRejectsEitherChangedFileThenMovesBothTogether() throws Exception {
        var owner = mock(org.bukkit.plugin.java.JavaPlugin.class);
        when(owner.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        when(owner.getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
        ProtectPlugin plugin = spy(new ProtectPlugin(owner));
        doNothing().when(plugin).apply();
        Path areas = dir.resolve("areas.yml"), flags = dir.resolve("plugin-flags.yml");
        AreaStore store = new AreaStore(areas, Files::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        PluginRuleStore pluginStore = new PluginRuleStore(flags, AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        field(plugin, "store", store);
        field(plugin, "pluginStore", pluginStore);
        field(plugin, "pluginFlags", new PluginFlagGuard(Fakes.guard(List.of(), null, null)));
        field(plugin, "lang", mock(Vystorm.vystorm_core.lang.Lang.class));
        Area spawn = Fakes.spawn().withCreated(1);
        store.save(List.of(spawn));
        PluginRules rules = PluginRules.EMPTY.with("spawn", Subject.EVERYONE, "test.jump", FlagState.DENY);
        Files.writeString(flags, "# preserve this comment\n" + PluginRuleStore.write(rules));
        plugin.loadAreas(null);
        var console = mock(org.bukkit.command.ConsoleCommandSender.class);
        when(console.getName()).thenReturn("console");
        String beforeAreas = Files.readString(areas);
        String beforeFlags = Files.readString(flags);
        Files.writeString(flags, beforeFlags + "# external\n");
        assertFalse(plugin.rename(console, "spawn", "hub"));
        assertEquals(beforeAreas, Files.readString(areas));
        Files.writeString(flags, beforeFlags);
        Files.writeString(areas, beforeAreas + "# external\n");
        assertFalse(plugin.rename(console, "spawn", "hub"));
        assertEquals(beforeFlags, Files.readString(flags));
        assertEquals(rules, plugin.pluginRules());
        Files.writeString(areas, beforeAreas);
        assertTrue(plugin.rename(console, "spawn", "hub"));
        assertEquals("hub", store.load().areas().getFirst().name());
        assertEquals(FlagState.DENY, pluginStore.load().get("hub", Subject.EVERYONE, "test.jump"));
    }

    @Test void spawnAllocationSkipsSafeAreasAndNameCollisions() {
        ProtectPlugin plugin = new ProtectPlugin(null);
        try {
            var f = ProtectPlugin.class.getDeclaredField("areas");
            f.setAccessible(true);
            // the live map is a read-only snapshot: the test puts a map of its own in place
            var map = new java.util.LinkedHashMap<String, Area>();
            f.set(plugin, map);
            map.put("spawn", Fakes.spawn().withKind("safe"));
            map.put("spawn-world", Fakes.spawn().withKind("safe").withName("spawn-world"));
            assertEquals("spawn-world-2", plugin.spawnName("world"));
            map.put("hub", Fakes.spawn().withName("hub"));
            assertEquals("hub", plugin.spawnName("world"));
        } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
    }

    @Test void publicOperationsKeepEachWorldConsistentOnDiskAndInMemory() throws Exception {
        var owner = mock(org.bukkit.plugin.java.JavaPlugin.class);
        when(owner.getLogger()).thenReturn(java.util.logging.Logger.getAnonymousLogger());
        when(owner.getConfig()).thenReturn(new org.bukkit.configuration.file.YamlConfiguration());
        var plugin = spy(new ProtectPlugin(owner));
        doNothing().when(plugin).apply();
        doReturn(List.of("src", "dst", "active")).when(plugin).publicWorlds();
        AreaStore store = new AreaStore(dir.resolve("areas.yml"), Files::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        PluginRuleStore pluginStore = new PluginRuleStore(dir.resolve("plugin-flags.yml"), AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        field(plugin, "store", store);
        field(plugin, "pluginStore", pluginStore);
        field(plugin, "pluginFlags", new PluginFlagGuard(Fakes.guard(List.of(), null, null)));
        field(plugin, "lang", mock(Vystorm.vystorm_core.lang.Lang.class));
        String src = PluginRules.publicScope("src"), dst = PluginRules.publicScope("dst"), active = PluginRules.publicScope("active");
        String key = "test.jump";
        pluginStore.save(PluginRules.EMPTY.with(src, Subject.EVERYONE, key, FlagState.DENY)
                .with(active, Subject.EVERYONE, key, FlagState.ALLOW));
        store.save(List.of(), java.util.Map.of(), List.of(PublicRegion.empty("src").withFlag(Flag.BUILD, FlagState.DENY),
                PublicRegion.empty("active").withActive(true)));
        plugin.loadAreas(null);
        var console = mock(org.bukkit.command.ConsoleCommandSender.class);
        when(console.getName()).thenReturn("console");
        assertTrue(plugin.copyPublic(console, "src"));
        assertEquals(FlagState.DENY, pluginStore.load().get(dst, Subject.EVERYONE, key));
        assertEquals(FlagState.ALLOW, pluginStore.load().get(active, Subject.EVERYONE, key));
        assertEquals(FlagState.DENY, store.load().publics().get("dst").flags().get(Flag.BUILD));
        assertTrue(plugin.resetPublic(console, "dst"));
        assertFalse(store.load().publics().containsKey("dst"));
        assertTrue(pluginStore.load().scope(dst).isEmpty());
        assertEquals(FlagState.DENY, plugin.pluginRules().get(src, Subject.EVERYONE, key));
    }

    @Test void offlineLimitSurvivesNewPluginInstance() throws Exception {
        var owner = mock(org.bukkit.plugin.java.JavaPlugin.class);
        when(owner.getDataFolder()).thenReturn(dir.toFile());
        var id = UUID.randomUUID();
        Files.writeString(dir.resolve("area-limits.yml"), id + ":\n  value: 3\n  node: vystormprotect.limit.areas.3\n  verified: '2026-01-02T03:04:05Z'\n");
        ProtectPlugin plugin = new ProtectPlugin(owner);
        var load = ProtectPlugin.class.getDeclaredMethod("loadLimits");
        load.setAccessible(true);
        load.invoke(plugin);
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            assertEquals(new Limits.Limit(3, "vystormprotect.limit.areas.3"), plugin.areaLimit(id));
        }
    }

    @Test void lowerServerCapAppliesToDefaultRadius() {
        var owner = mock(org.bukkit.plugin.java.JavaPlugin.class);
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        when(owner.getConfig()).thenReturn(config);
        var plugin = new ProtectPlugin(owner);
        assertEquals(32, plugin.defaultRadius());
        config.set("limits.max-radius", 7);
        assertEquals(7, plugin.defaultRadius());
    }

    @Test void longFallsStayProtectedUntilFirstLanding() {
        var fixture = new FlightExitTest();
        PlayerRules rules = fixture.server();
        var m = new PlayerModel(fixture.builderId, "Builder", 0, 64, 0);
        rules.join(m.player);
        fixture.tick();
        m.flying = true;
        FlightExitTest.walkOut(rules, m, fixture.spawn);
        fixture.tick();
        when(m.player.getFallDistance()).thenReturn(30.0f);
        for (int i = 0; i < 10; i++) {
            fixture.clock[0] += 1000;
            rules.second(List.of(m.player));
        }
        var first = FlightExitTest.fall(m.player);
        rules.damage(first);
        verify(first).setCancelled(true);
        var next = FlightExitTest.fall(m.player);
        rules.damage(next);
        verify(next, never()).setCancelled(true);
    }

    private static void field(ProtectPlugin plugin, String name, Object value) throws Exception {
        var field = ProtectPlugin.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(plugin, value);
    }
}
