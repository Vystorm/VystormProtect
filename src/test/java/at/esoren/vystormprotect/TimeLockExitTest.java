package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.junit.jupiter.api.Test;

/**
 * T-386: a player left an area with {@code time-lock 18000} by teleport and the player time stayed at night. The
 * video bot had made the area around itself while standing still, so Core's region tracker never saw it inside and
 * sent no leave event at the teleport. Every way out must give the time back: teleport, walking without a region event,
 * world change, death and respawn, the value removed or the area deleted while inside, protection off, plugin stop,
 * quit and rejoin; and every way in must lock it again.
 */
class TimeLockExitTest {
    Area zone = Fakes.spawn().withValue(Rule.TIME_LOCK, "18000");   // circle, radius 10 around 0 0 in "world"
    final boolean[] on = {true};
    final Guard guard = Fakes.guard(List.of(zone), on, null);
    final List<Runnable> queued = new ArrayList<>();
    final PlayerRules rules = new PlayerRules(new PlayerRules.Host() {
        @Override public Guard guard() { return guard; }
        @Override public Area area(String name) { return zone; }
        @Override public void later(Runnable task) { queued.add(task); }
        @Override public void later(long ticks, Runnable task) { queued.add(task); }
        @Override public void message(Player p, String key, Object... placeholders) { }
        @Override public void raw(Player p, String text, String where) { }
        @Override public boolean messagesOn() { return false; }
        @Override public Location place(String stored) { return null; }
        @Override public PlayerRules.Effects effects() { return PlayerModel.EFFECTS; }
    });
    final PlayerModel m = new PlayerModel(0, 64, 0);

    void tick() { List<Runnable> now = new ArrayList<>(queued); queued.clear(); now.forEach(Runnable::run); }

    boolean night() { return !m.timeRelative && Long.valueOf(18000).equals(m.time); }

    boolean ownTime() { return m.timeRelative && (m.time == null || m.time == 0L); }

    /** Standing inside with the lock on: the area was made around the player (no Core enter, the plugin refreshes). */
    void lockedInside() {
        rules.join(m.player);
        tick();
        assertTrue(night(), "inside the time-lock area: night");
    }

    /** A teleport as the server runs it: the event (both stages of this plugin), then the move. No Core leave. */
    void teleport(World world, int x, int z) {
        Location from = m.player.getLocation();
        Location to = new Location(world, x + 0.5, 64, z + 0.5);
        PlayerTeleportEvent e = new PlayerTeleportEvent(m.player, from, to, PlayerTeleportEvent.TeleportCause.COMMAND);
        rules.teleport(e);
        rules.teleported(e);
        m.at = to;
    }

    @Test void teleportOut_withoutCoreLeave_givesTheTimeBack() {
        lockedInside();
        teleport(Fakes.WORLD, 200, 200);
        tick();
        assertTrue(ownTime(), "out by teleport: the player's own time again (the video case)");
    }

    @Test void teleportIn_withoutCoreEnter_locksAgain() {
        m.moveTo(200, 64, 200);
        rules.join(m.player);
        tick();
        assertTrue(ownTime());
        teleport(Fakes.WORLD, 1, 1);
        tick();
        assertTrue(night(), "in by teleport: locked even when Core's tracker sends no enter (after a respawn)");
    }

    @Test void walkingOut_withoutAnyEvent_theSecondNetGivesItBack() {
        lockedInside();
        m.moveTo(50, 64, 0);
        rules.second(List.of(m.player));
        assertTrue(ownTime(), "within a second, whatever moved the player");
        m.moveTo(2, 64, 2);
        rules.second(List.of(m.player));
        assertTrue(night(), "and back in: locked again");
    }

    @Test void standingInside_theNetDoesNotSendTheTimeAgainAndAgain() {
        lockedInside();
        for (int i = 0; i < 5; i++) rules.second(List.of(m.player));
        verify(m.player, times(1)).setPlayerTime(anyLong(), anyBoolean());
    }

    @Test void worldChange_givesTheTimeBack() {
        lockedInside();
        World nether = Fakes.world("world_nether");
        teleport(nether, 0, 0);
        rules.worldChanged(new PlayerChangedWorldEvent(m.player, Fakes.WORLD));
        tick();
        assertTrue(ownTime(), "same x z in another world is not inside");
    }

    @Test void deathInside_respawnOutside_givesTheTimeBack() {
        lockedInside();
        m.moveTo(300, 64, 300);   // the respawn point
        PlayerRespawnEvent respawn = mock(PlayerRespawnEvent.class);
        when(respawn.getPlayer()).thenReturn(m.player);
        rules.respawn(respawn);
        tick();
        assertTrue(ownTime());
    }

    @Test void valueRemovedWhileInside_givesTheTimeBack_evenWithoutTheRefreshOfTheEdit() {
        lockedInside();
        guard.index(AreaIndex.of(List.of(zone.withValue(Rule.TIME_LOCK, ""))));
        rules.second(List.of(m.player));
        assertTrue(ownTime());
        guard.index(AreaIndex.of(List.of(zone.withValue(Rule.TIME_LOCK, "6000"))));
        rules.second(List.of(m.player));
        assertEquals(6000L, m.time, "a value set again while inside: locked again by the net");
        assertFalse(m.timeRelative);
    }

    @Test void whatThePlayerChangesInside_isNotUndoneEverySecond() {
        lockedInside();
        m.player.setPlayerTime(1000L, true);   // another plugin's personal time while inside
        rules.second(List.of(m.player));
        assertTrue(m.timeRelative, "the net only looks at whether the spot wants a lock, as before");
        assertEquals(1000L, m.time);
        teleport(Fakes.WORLD, 200, 200);
        tick();
        assertTrue(ownTime(), "leaving still gives back the time from before the area");
    }

    @Test void areaDeletedWhileInside_givesTheTimeBack() {
        lockedInside();
        guard.index(AreaIndex.of(List.of()));
        rules.refresh(m.player);   // what the plugin does after every edit
        assertTrue(ownTime());
        guard.index(AreaIndex.of(List.of(zone)));
        rules.refresh(m.player);
        assertTrue(night());
        guard.index(AreaIndex.of(List.of()));
        rules.second(List.of(m.player));   // and the net, should an edit path miss the refresh
        assertTrue(ownTime());
    }

    @Test void protectionSwitchedOff_givesTheTimeBack() {
        lockedInside();
        on[0] = false;
        rules.second(List.of(m.player));
        assertTrue(ownTime());
    }

    @Test void pluginStop_andQuit_giveTheTimeBack_rejoinLocksOnlyInside() {
        lockedInside();
        rules.restore(m.player);   // plugin disable
        assertTrue(ownTime());
        rules.refresh(m.player);
        assertTrue(night());
        rules.quit(m.player);
        assertTrue(ownTime(), "quit inside: given back before the player leaves");
        PlayerModel back = new PlayerModel(m.id, m.name, 200, 64, 200);   // rejoin outside: player time is not saved
        rules.join(back.player);
        tick();
        assertTrue(back.timeRelative);
        rules.quit(back.player);
        PlayerModel inside = new PlayerModel(m.id, m.name, 1, 64, 1);
        rules.join(inside.player);
        tick();
        assertFalse(inside.timeRelative, "rejoin inside: locked");
        assertEquals(18000L, inside.time);
    }

    @Test void gameModeWeatherAndSpeed_endTooWithoutAnEvent_aGameModeCommandInsideIsLeftAlone() {
        zone = zone.withValue(Rule.GAME_MODE, "adventure").withValue(Rule.WEATHER_LOCK, "rain").withValue(Rule.WALK_SPEED, "0.4");
        guard.index(AreaIndex.of(List.of(zone)));
        lockedInside();
        assertEquals(org.bukkit.GameMode.ADVENTURE, m.mode);
        assertEquals(org.bukkit.WeatherType.DOWNFALL, m.weather);
        assertEquals(0.4f, m.walkSpeed, 1e-6);
        m.gameMode(org.bukkit.GameMode.CREATIVE);   // an admin's /gamemode inside
        rules.second(List.of(m.player));
        assertEquals(org.bukkit.GameMode.CREATIVE, m.mode, "not switched back every second");
        m.moveTo(60, 64, 0);
        rules.second(List.of(m.player));
        assertEquals(org.bukkit.GameMode.SURVIVAL, m.mode, "out: the game mode from before the area");
        assertEquals(null, m.weather);
        assertEquals(0.2f, m.walkSpeed, 1e-6);
        assertTrue(ownTime());
    }

    @Test void theTimeBeforeTheArea_isWhatComesBack() {
        m.time = 6000L;
        m.timeRelative = false;   // another plugin had fixed the player's time
        lockedInside();
        teleport(Fakes.WORLD, 200, 200);
        tick();
        assertFalse(m.timeRelative);
        assertEquals(6000L, m.time);
    }
}
