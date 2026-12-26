package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.commands.CommandRegistration;
import Vystorm.vystorm_core.commands.CommandTesting;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 0.4.0: access for a time, the file version 4, places as values, and suggestions of hidden subcommands. */
class Access4Test {
    @TempDir Path dir;
    private static final long NOW = 1_800_000_000L;

    private static Area withTemporary(UUID id, long until) {
        return Fakes.spawn().withMember(new Member(id, "Alex", Member.Role.BUILDER, until));
    }

    @Test void anEndedPlaceIsIgnoredWhenTheLookupIsBuilt() {
        UUID id = UUID.randomUUID();
        Area a = withTemporary(id, NOW + 60);
        Rights before = Rights.of(a, Map.of(), NOW);
        assertEquals(FlagState.ALLOW, before.resolve(id, null, Flag.BUILD), "still running");
        Rights after = Rights.of(a, Map.of(), NOW + 61);
        assertEquals(FlagState.DENY, after.resolve(id, null, Flag.BUILD), "ended: everyone's rules again");
        assertFalse(after.member(id, null));
        assertEquals(NOW + 60, a.nextEnd(NOW));
        assertEquals(0, a.nextEnd(NOW + 61));
        assertEquals(FlagState.ALLOW, Rights.of(withTemporary(id, 0), Map.of(), NOW + 1_000_000).resolve(id, null, Flag.BUILD), "0: until removed");
    }

    @Test void anEndedPlaceIsRemovedOnTheNextWriteAndAFileWithEndsIsVersion4() throws Exception {
        UUID running = UUID.randomUUID(), ended = UUID.randomUUID();
        Area a = withTemporary(running, NOW + 3600).withMember(new Member(ended, "Old", Member.Role.BUILDER, NOW - 1));
        Area pruned = a.withoutExpired(NOW);
        assertTrue(pruned.isMember(running));
        assertFalse(pruned.isMember(ended));
        AreaStore s = new AreaStore(dir.resolve("areas.yml"), AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        s.load();
        s.save(List.of(pruned));
        String text = Files.readString(dir.resolve("areas.yml"));
        assertTrue(text.contains("version: 4"), text);
        assertTrue(text.contains("until: " + (NOW + 3600)), text);
        Area back = new AreaStore(dir.resolve("areas.yml"), AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).load().areas().getFirst();
        assertEquals(pruned, back);
        assertEquals(NOW + 3600, back.members().get(running).until());
    }

    @Test void aVersion3BuilderGroupKeepsBuildingWithTheNewFlagsAndIsBackedUp() throws Exception {
        Path file = dir.resolve("areas.yml");
        StringBuilder rights = new StringBuilder();
        for (Flag f : Flag.values()) if (f.player && f.since < 4) rights.append(f.key).append(": allow, ");
        String v3 = "version: 3\nareas:\n  spawn: {world: world, x: 0, z: 0, radius: 10, kind: spawn, flags: {bed: deny},"
                + " groups: {builder: {priority: 10, permission: '', players: {00000000-0000-0000-0000-00000000a1e5: Alex}, rights: {"
                + rights.substring(0, rights.length() - 2) + "}}, visitors: {priority: 1, permission: '', players: {}, rights: {interact-doors: allow}}}}\n";
        Files.writeString(file, v3);
        AreaStore s = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        AreaStore.Loaded loaded = s.load();
        assertEquals(List.of(), loaded.problems());
        Area a = loaded.areas().getFirst();
        assertEquals(FlagState.ALLOW, a.group("builder").right(Flag.BED), "the builder preset of 0.3.0 gets the new player flags");
        assertEquals(FlagState.INHERIT, a.group("visitors").right(Flag.BED), "other groups are left as they were");
        UUID alex = UUID.fromString("00000000-0000-0000-0000-00000000a1e5");
        assertEquals(FlagState.ALLOW, Rights.of(a, Map.of()).resolve(alex, null, Flag.BED));
        s.save(List.of(a));
        assertEquals(v3, Files.readString(dir.resolve("areas.yml.before-v4")), "the old file is kept byte for byte");
    }

    @Test void theChestCyclesTheLengths() {
        assertEquals(NOW + 3600, AreaChest.nextUntil(0, NOW));
        assertEquals(NOW + 86_400, AreaChest.nextUntil(NOW + 3600, NOW));
        assertEquals(NOW + 7 * 86_400, AreaChest.nextUntil(NOW + 86_400, NOW));
        assertEquals(0, AreaChest.nextUntil(NOW + 7 * 86_400, NOW));
        assertEquals(3600, ProtectInputs.length("1h"));
        assertEquals(7 * 86_400, ProtectInputs.length("7d"));
        assertEquals(0, ProtectInputs.length("forever"));
        assertEquals(-1, ProtectInputs.length("2y"));
    }

    @Test void placesAreStoredAsWorldCoordinatesAndView() {
        assertEquals("world 1.5 64 -3.25 90 0", Rule.RESPAWN.normalise("world 1.5 64 -3.25 90 0"));
        assertEquals("world 10 70 10 0 0", Rule.ENTRY_TARGET.normalise("world 10 70 10"));
        assertNull(Rule.RESPAWN.normalise("world ten 70 10"));
        assertNull(Rule.RESPAWN.normalise("here"), "here needs a player: the plugin fills it in");
        assertEquals("", Rule.RESPAWN.normalise("off"));
        assertEquals("world 10 70 -4", Rule.Place.parse("world 10.7 70 -3.2 0 0").shortText());
    }

    @Test void theEntryTargetPausesSoTwoAreasCannotThrowAPlayerBackAndForth() {
        PlayerRules rules = new PlayerRules(mock(PlayerRules.Host.class));
        UUID id = UUID.randomUUID();
        assertTrue(rules.sendOnEntry(id, 10_000));
        assertFalse(rules.sendOnEntry(id, 10_000 + PlayerRules.ENTRY_TARGET_PAUSE_MILLIS - 1));
        assertTrue(rules.sendOnEntry(id, 10_000 + PlayerRules.ENTRY_TARGET_PAUSE_MILLIS + 1));
    }

    @Test void respawnInsideTheAreaGoesToItsPointUnlessABedWaits() {
        Guard guard = Fakes.guard(List.of(Fakes.spawn().withValue(Rule.RESPAWN, "world 3 70 3 0 0")), null, null);
        PlayerRules.Host host = mock(PlayerRules.Host.class);
        when(host.guard()).thenReturn(guard);
        org.bukkit.Location point = new org.bukkit.Location(Fakes.WORLD, 3, 70, 3);
        when(host.place(any())).thenReturn(point);
        PlayerRules rules = new PlayerRules(host);
        Player p = Fakes.player(0, 64, 0);
        when(p.getLastDeathLocation()).thenReturn(new org.bukkit.Location(Fakes.WORLD, 2, 64, 2));
        org.bukkit.Location worldSpawn = new org.bukkit.Location(Fakes.WORLD, 100, 64, 100);
        var e = new org.bukkit.event.player.PlayerRespawnEvent(p, worldSpawn, false, false);
        rules.respawn(e);
        assertEquals(point, e.getRespawnLocation());
        var bed = new org.bukkit.event.player.PlayerRespawnEvent(p, worldSpawn, true, false);
        rules.respawn(bed);
        assertEquals(worldSpawn, bed.getRespawnLocation(), "the bed wins");
        Player far = Fakes.player(40, 64, 0);
        when(far.getLastDeathLocation()).thenReturn(new org.bukkit.Location(Fakes.WORLD, 40, 64, 0));
        var outside = new org.bukkit.event.player.PlayerRespawnEvent(far, worldSpawn, false, false);
        rules.respawn(outside);
        assertEquals(worldSpawn, outside.getRespawnLocation(), "died outside: vanilla");
    }

    @Test void argumentsOfHiddenSubcommandsAreNotSuggestedToPlayers() {
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("VystormProtect");
        var lang = Fakes.lang();
        when(plugin.lang()).thenReturn(lang);
        when(plugin.names()).thenReturn(List.of("spawn"));
        when(plugin.on(any())).thenReturn(true);
        CommandRegistration r = CommandTesting.detached(owner, Fakes.lang(), ProtectCommands.spec(plugin));
        Player admin = Fakes.player(0, 64, 0, ProtectPlugin.ADMIN);
        when(admin.locale()).thenReturn(Locale.US);
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        when(console.hasPermission(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        for (String[] typed : List.of(new String[]{"shape", "spawn", ""}, new String[]{"flag", "spawn", "pvp", ""}, new String[]{"kind", "spawn", ""},
                new String[]{"preset", "spawn", ""}, new String[]{"member", "spawn", ""}, new String[]{"member", "spawn", "add", "Alex", ""},
                new String[]{"member", "spawn", "add", "Alex", "builder", ""}, new String[]{"lists", "spawn", "effects", ""},
                new String[]{"group", "staff", ""}, new String[]{"delete", "spawn", ""})) {
            assertEquals(List.of(), r.suggest(admin, "protect", typed), String.join(" ", typed));
            assertFalse(r.suggest(console, "protect", typed).isEmpty(), "the console still gets them: " + String.join(" ", typed));
        }
    }
}
