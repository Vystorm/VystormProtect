package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/**
 * 0.6.0: what an area grants (flight, game mode, walk speed, effects) is saved with the player by the server, so it must
 * be given back before every save (quit, stop) and, after a crash, from the marker at the next join. Up to 0.6.0
 * candidate 1e45024 (and in the released 0.4.1) a quit or restart inside the area left it on the player for good.
 * The player is {@link PlayerModel}: the player file keeps abilities, game mode, effects and the persistent data.
 */
class StickyGrantsTest {
    static final String SPEED = "speed";
    static final String REGEN = "regeneration";

    /** Spawn at 0 0 radius 10 (flight for everyone), arena at 100 0 radius 10 (adventure, walk speed, effects). */
    final boolean[] on = {true};
    Area spawn = Fakes.spawn().withFlag(Flag.FLIGHT, FlagState.ALLOW);
    Area arena = Area.create("arena", "world", Shape.CIRCLE, 100, 0, 10, "safe", Map.of())
            .withValue(Rule.GAME_MODE, "adventure").withValue(Rule.WALK_SPEED, "0.3")
            .withList(ListRule.EFFECTS, new ListRule.Value(false, List.of("speed:2", "regeneration:1")));
    Guard guard = Fakes.guard(List.of(spawn, arena), on, null);
    final List<String> log = new ArrayList<>();
    final List<Runnable> delayed = new ArrayList<>();
    boolean repair, assume = true;

    /** A server run of the plugin: its own rules (memory) over the same areas. */
    PlayerRules server() {
        return new PlayerRules(new PlayerRules.Host() {
            @Override public Guard guard() { return guard; }
            @Override public Area area(String name) { return name.equals("arena") ? arena : spawn; }
            @Override public void later(Runnable task) { task.run(); }
            @Override public void later(long ticks, Runnable task) { delayed.add(task); }
            @Override public void message(Player p, String key, Object... placeholders) { }
            @Override public void raw(Player p, String text, String where) { }
            @Override public boolean messagesOn() { return false; }
            @Override public Location place(String stored) { return null; }
            @Override public void log(String line) { log.add(line); }
            @Override public boolean repairFlightOnJoin() { return repair; }
            @Override public boolean assumeAreaGrant() { return assume; }
            @Override public PlayerRules.Effects effects() { return PlayerModel.EFFECTS; }
        });
    }

    void runDelayed() { List<Runnable> now = new ArrayList<>(delayed); delayed.clear(); now.forEach(Runnable::run); }

    static PlayerModel at(PlayerModel.Saved s, int x, int z) { return PlayerModel.load(s, x, 64, z); }

    // ---- flight -----------------------------------------------------------------------------------------------------

    @Test void quitInsideTheAreaSavesThePlayerWithoutTheFlight() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(0, 64, 0);
        rules.join(m.player);
        assertTrue(m.allowFlight, "the spawn grants flight");
        m.flying = true;
        rules.quit(m.player);
        PlayerModel.Saved file = m.save();
        assertFalse(file.allowFlight(), "given back before the save");
        assertFalse(file.flying());
        assertTrue(file.data().isEmpty(), "no marker left: " + file.data());
        PlayerModel back = at(file, 0, 0);
        rules.join(back.player);
        assertTrue(back.allowFlight, "inside the spawn again: granted again, recorded");
        back.moveTo(50, 64, 50);
        rules.refresh(back.player);
        assertFalse(back.allowFlight, "flight ends outside the area");
        assertTrue(back.data.isEmpty());
    }

    @Test void serverStopInsideGivesBackBeforeTheSaveAndTheNextRunGrantsAgain() {
        PlayerRules first = server();
        PlayerModel m = new PlayerModel(0, 64, 0);
        first.join(m.player);
        first.restore(m.player);           // onDisable, before saveAll
        PlayerModel.Saved file = m.save();
        assertFalse(file.allowFlight());
        assertTrue(file.data().isEmpty());
        PlayerRules second = server();     // the next start: nothing in memory
        PlayerModel back = at(file, 0, 0);
        second.join(back.player);
        assertTrue(back.allowFlight);
        back.moveTo(50, 64, 50);
        second.refresh(back.player);
        assertFalse(back.allowFlight);
    }

    @Test void killedServerTheMarkerGivesBackExactlyOnceAtTheNextJoin() {
        PlayerRules first = server();
        PlayerModel m = new PlayerModel(0, 64, 0);
        first.join(m.player);
        m.flying = true;
        PlayerModel.Saved file = m.save();   // autosave, then kill -9: no quit, no disable
        assertTrue(file.allowFlight(), "the file holds the granted flight ...");
        assertEquals("v1;flight=false;", file.data().get(PlayerRules.MARKER), "... and the marker written before it");
        // next start, the player joins inside the spawn and walks out
        PlayerRules second = server();
        PlayerModel back = at(file, 0, 0);
        second.join(back.player);
        assertTrue(back.allowFlight, "inside: granted again");
        back.moveTo(50, 64, 50);
        second.refresh(back.player);
        assertFalse(back.allowFlight, "outside: taken away although the join found flight on");
        assertFalse(back.flying);
        // the same file, joining outside: given back at once, exactly once
        PlayerRules third = server();
        PlayerModel outside = at(file, 50, 50);
        third.join(outside.player);
        assertFalse(outside.allowFlight);
        assertTrue(outside.data.isEmpty(), "marker removed");
        assertEquals(2, log.stream().filter(l -> l.contains("Gave Tester back")).count(), "one per load of the killed file: " + log);
        outside.allowFlight = true;          // another plugin gives flight later: no second restore
        third.quit(outside.player);
        PlayerModel again = at(outside.save(), 50, 50);
        server().join(again.player);
        assertTrue(again.allowFlight, "flight from elsewhere is left alone");
        assertEquals(2, log.stream().filter(l -> l.contains("Gave Tester back")).count(), "no second restore from the same marker");
    }

    @Test void joinInsideThenLeave() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(3, 64, 3);
        rules.join(m.player);
        assertTrue(m.allowFlight);
        m.moveTo(30, 64, 0);
        rules.refresh(m.player);
        assertFalse(m.allowFlight);
        assertTrue(m.data.isEmpty());
    }

    @Test void flightAPlayerHadBeforeIsNeverTakenAwayWithTheAssumeSwitchOff() {
        assume = false;
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(0, 64, 0);
        m.allowFlight = true;                // /fly of another plugin
        rules.join(m.player);
        rules.quit(m.player);
        assertTrue(m.allowFlight);
        assertTrue(m.data.isEmpty());
    }

    @Test void theOwnersCaseBuilderGroupFlightOnly() {
        PlayerModel m = new PlayerModel(0, 64, 0);
        spawn = Fakes.spawn().withGroup(Fakes.spawn().group(Group.BUILDER).withRight(Flag.FLIGHT, FlagState.ALLOW).withPlayer(m.id, "Tester"));
        guard = Fakes.guard(List.of(spawn, arena), on, null);
        PlayerRules rules = server();
        PlayerModel stranger = new PlayerModel(0, 64, 0);
        rules.join(stranger.player);
        assertFalse(stranger.allowFlight, "flight is not set for everyone");
        rules.join(m.player);
        assertTrue(m.allowFlight, "the builder may fly in the spawn");
        rules.quit(m.player);
        PlayerModel back = at(m.save(), 0, 0);
        PlayerRules next = server();
        next.join(back.player);
        back.moveTo(200, 64, 200);
        next.refresh(back.player);
        assertFalse(back.allowFlight, "after leaving the spawn: no flight (the report)");
    }

    // ---- game mode, walk speed, effects ----------------------------------------------------------------------------

    @Test void twoAreasWithDifferentGrants() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(0, 64, 0);
        rules.join(m.player);
        assertTrue(m.allowFlight);
        m.moveTo(100, 64, 0);                // straight into the arena
        rules.refresh(m.player);
        assertFalse(m.allowFlight, "the arena does not grant flight");
        assertEquals(GameMode.ADVENTURE, m.mode);
        assertEquals(0.3f, m.walkSpeed, 1e-6);
        assertTrue(m.effects.containsKey(SPEED) && m.effects.containsKey(REGEN));
        assertEquals("v1;mode=SURVIVAL;speed=0.2;effects=regeneration:1,speed:2;", m.data.get(PlayerRules.MARKER));
        rules.quit(m.player);
        PlayerModel.Saved file = m.save();
        assertEquals(GameMode.SURVIVAL, file.mode());
        assertEquals(0.2f, file.walkSpeed(), 1e-6);
        assertTrue(file.effects().isEmpty());
        assertFalse(file.allowFlight());
        assertTrue(file.data().isEmpty());
    }

    @Test void gameModeSpeedAndEffectsComeBackAfterAKill() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(100, 64, 0);
        m.walkSpeed = 0.25f;
        rules.join(m.player);
        assertEquals(GameMode.ADVENTURE, m.mode);
        PlayerModel.Saved file = m.save();   // kill -9
        assertEquals(GameMode.ADVENTURE, file.mode());
        PlayerModel back = at(file, 50, 50);
        back.effects.put(REGEN, false);   // a potion: replaced the endless one, stays
        server().join(back.player);
        assertEquals(GameMode.SURVIVAL, back.mode);
        assertEquals(0.25f, back.walkSpeed, 1e-6);
        assertFalse(back.effects.containsKey(SPEED), "the endless effect of the area is gone");
        assertTrue(back.effects.containsKey(REGEN), "a drunk potion is not the area's");
        assertTrue(back.data.isEmpty());
    }

    @Test void effectsLostByDeathAreGivenAgainInside() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(100, 64, 0);
        rules.join(m.player);
        m.effects.clear();                   // death or milk
        rules.refresh(m.player);             // respawn refresh
        assertTrue(m.effects.containsKey(SPEED), "given again");
        m.moveTo(50, 64, 50);
        rules.refresh(m.player);
        assertTrue(m.effects.isEmpty());
    }

    @Test void creativePlayersAreUntouched() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(0, 64, 0);
        m.gameMode(GameMode.CREATIVE);
        rules.join(m.player);
        assertTrue(m.data.isEmpty(), "nothing granted, nothing marked");
        m.moveTo(50, 64, 50);
        rules.refresh(m.player);
        rules.quit(m.player);
        assertTrue(m.allowFlight, "creative flies");
        assertEquals(GameMode.CREATIVE, m.mode);
        runDelayed();
        assertTrue(log.isEmpty(), log.toString());
    }

    // ---- left over from older versions ----------------------------------------------------------------------------

    /** A player file written by 0.4.1 after a restart inside the spawn: flight on, no marker. */
    static PlayerModel stuck(int x, int z) {
        PlayerModel m = new PlayerModel(UUID.randomUUID(), "Stuck", x, 64, z);
        m.allowFlight = true;
        return m;
    }

    @Test void stuckPlayersAreLoggedOnceAndFixflightTakesItAway() {
        PlayerRules rules = server();
        PlayerModel s = stuck(50, 50);
        rules.join(s.player);
        runDelayed();
        assertTrue(s.allowFlight, "no marker: never taken away silently");
        assertEquals(1, log.stream().filter(l -> l.contains("Stuck can fly") && l.contains("/protect fixflight Stuck")).count(), log.toString());
        rules.quit(s.player);
        PlayerModel s2 = at(s.save(), 50, 50);
        rules.join(s2.player);
        runDelayed();
        assertEquals(1, log.stream().filter(l -> l.contains("Stuck can fly")).count(), "once per start");

        PlayerModel inSpawn = stuck(0, 0);   // inside an area that grants flight: explained
        PlayerModel creative = stuck(50, 50);
        creative.gameMode(GameMode.CREATIVE);
        PlayerModel granted = new PlayerModel(0, 64, 0);
        rules.join(inSpawn.player);
        rules.join(creative.player);
        rules.join(granted.player);          // granted by the spawn, recorded
        granted.moveTo(1, 64, 1);
        PlayerRules.FlightFix fix = rules.fixFlight(List.of(s2.player, inSpawn.player, creative.player, granted.player));
        assertEquals(List.of("Stuck"), fix.taken());
        assertEquals(List.of(), fix.recorded(), "inSpawn was already counted as the spawn's at its join (flight.assume-area-grant)");
        assertFalse(s2.allowFlight);
        assertTrue(inSpawn.allowFlight && creative.allowFlight && granted.allowFlight);
        assertTrue(rules.fixFlight(List.of(s2.player)).nothing(), "nothing left");
    }

    @Test void theRepairSwitchTakesUnexplainedFlightAwayAtJoin() {
        repair = true;
        PlayerRules rules = server();
        PlayerModel s = stuck(50, 50);
        s.flying = true;
        PlayerModel inSpawn = stuck(0, 0);
        rules.join(s.player);
        rules.join(inSpawn.player);
        runDelayed();
        assertFalse(s.allowFlight);
        assertFalse(s.flying);
        assertTrue(inSpawn.allowFlight, "the spawn grants it");
    }

    @Test void fixflightCommandReachesThePlugin() {
        ProtectPlugin plugin = org.mockito.Mockito.mock(ProtectPlugin.class);
        var owner = org.mockito.Mockito.mock(org.bukkit.plugin.Plugin.class);
        org.mockito.Mockito.when(owner.isEnabled()).thenReturn(true);
        org.mockito.Mockito.when(owner.getName()).thenReturn("VystormProtect");
        var lang = Fakes.lang();
        org.mockito.Mockito.when(plugin.lang()).thenReturn(lang);
        org.mockito.Mockito.when(plugin.on(org.mockito.ArgumentMatchers.any())).thenReturn(true);
        var r = Vystorm.vystorm_core.commands.CommandTesting.detached(owner, Fakes.lang(), ProtectCommands.spec(plugin));
        var console = org.mockito.Mockito.mock(org.bukkit.command.ConsoleCommandSender.class);
        org.mockito.Mockito.when(console.hasPermission(org.mockito.ArgumentMatchers.anyString())).thenReturn(true);
        r.execute(console, "protect", new String[]{"fixflight", "all-online"});
        org.mockito.Mockito.verify(plugin).previewFlight(console, "all-online");
        org.mockito.Mockito.verify(plugin, org.mockito.Mockito.never()).fixFlight(console, "all-online");
        r.execute(console, "protect", new String[]{"fixflight", "all-online", "confirm"});
        org.mockito.Mockito.verify(plugin).fixFlight(console, "all-online");
        r.execute(console, "protect", new String[]{"fixflight", "Stuck"});
        org.mockito.Mockito.verify(plugin).fixFlight(console, "Stuck");
        Player nobody = Fakes.player(0, 64, 0);
        r.execute(nobody, "protect", new String[]{"fixflight", "all-online"});
        org.mockito.Mockito.verify(plugin, org.mockito.Mockito.never()).fixFlight(nobody, "all-online");
    }

    // ---- the switch ----------------------------------------------------------------------------------------------

    @Test void switchingProtectionOffGivesEverythingBack() {
        PlayerRules rules = server();
        PlayerModel flyer = new PlayerModel(0, 64, 0);
        PlayerModel player = new PlayerModel(100, 64, 0);
        rules.join(flyer.player);
        rules.join(player.player);
        on[0] = false;
        rules.refresh(flyer.player);         // loadSettings after a switch change
        rules.refresh(player.player);
        assertFalse(flyer.allowFlight);
        assertEquals(GameMode.SURVIVAL, player.mode);
        assertEquals(0.2f, player.walkSpeed, 1e-6);
        assertTrue(player.effects.isEmpty());
        assertTrue(flyer.data.isEmpty() && player.data.isEmpty());
        on[0] = true;
        rules.refresh(flyer.player);
        assertTrue(flyer.allowFlight, "on again: granted again");
    }

    @Test void markerTextRoundTrips() {
        PlayerRules.Applied a = new PlayerRules.Applied();
        assertNull(PlayerRules.markerText(a));
        a.allowFlight = false; a.mode = GameMode.SURVIVAL; a.speed = 0.2f; a.effects.add("speed:2");
        PlayerRules.Applied back = PlayerRules.parseMarker(PlayerRules.markerText(a));
        assertEquals(false, back.allowFlight);
        assertEquals(GameMode.SURVIVAL, back.mode);
        assertEquals(0.2f, back.speed, 1e-6);
        assertEquals(java.util.Set.of("speed:2"), back.effects);
        PlayerRules.Applied broken = PlayerRules.parseMarker("v1;mode=GOD;speed=x;flight=true;");
        assertNull(broken.mode);
        assertNull(broken.speed);
        assertEquals(true, broken.allowFlight);
    }
}
