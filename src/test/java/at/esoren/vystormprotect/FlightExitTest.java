package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

/**
 * The owner's report of 2026-11-28 on 0.6.0 build 5bd76605: members of the spawn (groups builder and manager with
 * flight allow, flight not set for everyone, radius 120) still fly after leaving it. The player is {@link PlayerModel};
 * {@code later} tasks wait for {@link #tick}, like the server's next tick.
 */
class FlightExitTest {
    final UUID builderId = UUID.randomUUID(), managerId = UUID.randomUUID();
    Area spawn = owners();
    final boolean[] on = {true};
    Guard guard = Fakes.guard(List.of(spawn), on, null);
    final List<Runnable> queued = new ArrayList<>();
    final List<String> log = new ArrayList<>();

    Area owners() {
        Area a = Area.create("spawn", "world", Shape.CIRCLE, 0, 0, 120, "spawn", Presets.of("spawn"));
        a = a.withGroup(a.group(Group.BUILDER).withRight(Flag.FLIGHT, FlagState.ALLOW).withPlayer(builderId, "Builder"));
        return a.withGroup(a.group(Group.MANAGER).withRight(Flag.FLIGHT, FlagState.ALLOW).withPlayer(managerId, "Manager"));
    }

    PlayerRules server() {
        return new PlayerRules(new PlayerRules.Host() {
            @Override public Guard guard() { return guard; }
            @Override public Area area(String name) { return spawn; }
            @Override public void later(Runnable task) { queued.add(task); }
            @Override public void later(long ticks, Runnable task) { queued.add(task); }
            @Override public void message(Player p, String key, Object... placeholders) { }
            @Override public void raw(Player p, String text, String where) { }
            @Override public boolean messagesOn() { return false; }
            @Override public Location place(String stored) { return null; }
            @Override public void log(String line) { log.add(line); }
            @Override public PlayerRules.Effects effects() { return PlayerModel.EFFECTS; }
            @Override public boolean assumeAreaGrant() { return assume; }
            @Override public long now() { return clock[0]; }
        });
    }

    boolean assume = true;
    final long[] clock = {1_000_000L};

    void tick() { List<Runnable> now = new ArrayList<>(queued); queued.clear(); now.forEach(Runnable::run); }

    /** A player file written by the old build after a quit or restart inside the spawn: flight on, no marker. */
    static PlayerModel legacy(UUID id, String name, int x, int z) {
        PlayerModel m = new PlayerModel(id, name, x, 64, z);
        m.allowFlight = true;
        return m;
    }

    /** Walking out: Core's tracker fires the leave from the move event, the player already stands at the new block. */
    static void walkOut(PlayerRules rules, PlayerModel m, Area a) {
        m.moveTo(130, 64, 0);
        rules.left(m.player, a);
    }

    // ---- A: the legacy flag of a member inside the spawn -------------------------------------------------------

    @Test void ownersCaseLegacyMemberInsideSpawnWalksOutAndCannotFly() {
        PlayerRules rules = server();
        PlayerModel m = legacy(builderId, "Builder", 5, 5);
        rules.join(m.player);
        tick();
        assertTrue(m.allowFlight, "inside the spawn the builder may fly");
        walkOut(rules, m, spawn);
        tick();
        assertFalse(m.allowFlight, "left the spawn: flight is gone (the report)");
        assertFalse(m.flying);
    }

    @Test void legacyManagerFlyingOutStopsFlying() {
        PlayerRules rules = server();
        PlayerModel m = legacy(managerId, "Manager", 0, 0);
        m.flying = true;
        rules.join(m.player);
        tick();
        walkOut(rules, m, spawn);
        tick();
        assertFalse(m.allowFlight);
        assertFalse(m.flying);
    }

    @Test void nonMemberControl() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(UUID.randomUUID(), "Guest", 0, 64, 0);
        rules.join(m.player);
        tick();
        assertFalse(m.allowFlight, "flight is not set for everyone");
        walkOut(rules, m, spawn);
        tick();
        assertFalse(m.allowFlight);
        assertTrue(m.data.isEmpty());
    }

    @Test void legacyMemberKilledServerMarkerNeverRegrants() {
        PlayerRules rules = server();
        PlayerModel m = legacy(builderId, "Builder", 0, 0);
        rules.join(m.player);
        tick();
        PlayerModel.Saved file = m.save();   // kill -9 inside the spawn
        assertEquals("v1;flight=false;", file.data().get(PlayerRules.MARKER), "the marker says: before the area, no flight");
        PlayerModel back = PlayerModel.load(file, 130, 64, 0);
        server().join(back.player);
        tick();
        assertFalse(back.allowFlight, "joined outside: the marker takes the flight away");
        assertTrue(back.data.isEmpty());
    }

    // ---- B: no grant outside the circle -------------------------------------------------------------------------

    @Test void noGrantOutsideTheCircleNotEvenInTheSameChunk() {
        Player b = new PlayerModel(builderId, "Builder", 0, 64, 0).player;
        assertEquals(FlagState.ALLOW, guard.state(b, Flag.FLIGHT, Fakes.WORLD, 120, 64, 0));
        assertEquals(FlagState.INHERIT, guard.state(b, Flag.FLIGHT, Fakes.WORLD, 121, 64, 0));
        assertEquals(FlagState.ALLOW, guard.state(b, Flag.FLIGHT, Fakes.WORLD, 84, 64, 84));
        assertEquals(FlagState.INHERIT, guard.state(b, Flag.FLIGHT, Fakes.WORLD, 85, 64, 85), "same chunk as 84 84, outside the circle");
        assertEquals(FlagState.INHERIT, guard.state(b, Flag.FLIGHT, Fakes.WORLD, -121, 300, 0));
        assertEquals(FlagState.INHERIT, guard.state(b, Flag.FLIGHT, Fakes.world("world_nether"), 0, 64, 0));
        assertEquals(FlagState.INHERIT, guard.state(b, Flag.FLIGHT, Fakes.WORLD, 5000, 64, 5000));
        Player guest = new PlayerModel(UUID.randomUUID(), "Guest", 0, 64, 0).player;
        assertNotEquals(FlagState.ALLOW, guard.state(guest, Flag.FLIGHT, Fakes.WORLD, 0, 64, 0), "everyone: no flight (the spawn preset denies it)");
    }

    // ---- C: the exit order ------------------------------------------------------------------------------------

    @Test void teleportOutTakesFlightWithinOneTick() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(builderId, "Builder", 0, 64, 0);
        rules.join(m.player);
        tick();
        assertTrue(m.allowFlight);
        // Core fires the leave from PlayerTeleportEvent (MONITOR): the player still stands at the old spot
        rules.left(m.player, spawn);
        m.moveTo(2000, 64, 2000);            // the teleport happens after the event
        tick();
        assertFalse(m.allowFlight, "one tick after the teleport out: no flight");
    }

    @Test void leavingInAVehicleWithoutAnyLeaveEventEndsWithinASecond() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(builderId, "Builder", 0, 64, 0);
        rules.join(m.player);
        tick();
        m.moveTo(300, 64, 0);                // in a boat: no PlayerMoveEvent, Core fires nothing
        rules.second(List.of(m.player));
        assertFalse(m.allowFlight, "the once-a-second check catches every way out");
    }

    @Test void walkingOutStillWorks() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(builderId, "Builder", 0, 64, 0);
        rules.join(m.player);
        tick();
        walkOut(rules, m, spawn);
        assertFalse(m.allowFlight, "at once, the player already stands outside");
    }

    @Test void creativeIsNeverRecorded() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(builderId, "Builder", 0, 64, 0);
        m.gameMode(GameMode.CREATIVE);
        rules.join(m.player);
        tick();
        walkOut(rules, m, spawn);
        tick();
        assertTrue(m.allowFlight);
        assertTrue(m.data.isEmpty());
    }

    @Test void ridingOutSettlesOnTheFirstBlockOutside() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(builderId, "Builder", 119, 64, 0);
        rules.join(m.player);
        tick();
        var boat = org.mockito.Mockito.mock(org.bukkit.entity.Boat.class);
        org.mockito.Mockito.when(boat.getPassengers()).thenReturn(List.of(m.player));
        Location inside = new Location(Fakes.WORLD, 119.5, 64, 0.5), outside = new Location(Fakes.WORLD, 121.5, 64, 0.5);
        rules.vehicleMoved(new org.bukkit.event.vehicle.VehicleMoveEvent(boat, inside, inside.clone().add(0.6, 0, 0)));
        assertTrue(queued.isEmpty(), "still inside: nothing to do");
        rules.vehicleMoved(new org.bukkit.event.vehicle.VehicleMoveEvent(boat, inside, outside));
        m.moveTo(121, 64, 0);
        tick();
        assertFalse(m.allowFlight);
    }

    // ---- the fall at the border ----------------------------------------------------------------------------------

    static org.bukkit.event.entity.EntityDamageEvent fall(Player p) {
        var e = org.mockito.Mockito.mock(org.bukkit.event.entity.EntityDamageEvent.class);
        org.mockito.Mockito.when(e.getEntity()).thenReturn(p);
        org.mockito.Mockito.when(e.getCause()).thenReturn(org.bukkit.event.entity.EntityDamageEvent.DamageCause.FALL);
        return e;
    }

    @Test void flyingOutFallsWithoutDamageOnce() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(builderId, "Builder", 0, 64, 0);
        rules.join(m.player);
        tick();
        m.flying = true;
        walkOut(rules, m, spawn);
        assertFalse(m.flying, "stops flying at the border");
        assertTrue(rules.fallGrace(builderId));
        var landing = fall(m.player);
        rules.damage(landing);
        org.mockito.Mockito.verify(landing).setCancelled(true);
        var next = fall(m.player);
        rules.damage(next);
        org.mockito.Mockito.verify(next, org.mockito.Mockito.never()).setCancelled(true);
    }

    @Test void theFallGraceEnds() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(builderId, "Builder", 0, 64, 0);
        rules.join(m.player);
        tick();
        m.flying = true;
        walkOut(rules, m, spawn);
        clock[0] += 5_001;
        var late = fall(m.player);
        rules.damage(late);
        org.mockito.Mockito.verify(late, org.mockito.Mockito.never()).setCancelled(true);
    }

    // ---- the switch and fixflight ------------------------------------------------------------------------------

    @Test void foreignFlightIsKeptWithTheSwitchOff() {
        assume = false;
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(builderId, "Builder", 0, 64, 0);
        m.allowFlight = true;                // /fly of another plugin
        rules.join(m.player);
        tick();
        walkOut(rules, m, spawn);
        tick();
        assertTrue(m.allowFlight, "switch off: flight Protect did not give stays");
        assertTrue(m.data.isEmpty());
    }

    @Test void foreignFlightEndsOnLeavingWithTheSwitchOn() {
        PlayerRules rules = server();
        PlayerModel m = new PlayerModel(UUID.randomUUID(), "Guest", 300, 64, 0);
        m.allowFlight = true;                // /fly outside: no area here, left alone
        rules.join(m.player);
        tick();
        assertTrue(m.allowFlight);
        m.moveTo(300, 64, 300);
        rules.second(List.of(m.player));
        assertTrue(m.allowFlight, "no area: never assumed");
    }

    @Test void fixflightInsideTheSpawnRecordsTheGrant() {
        assume = false;                      // like build 5bd76605: the join did not record it
        PlayerRules rules = server();
        PlayerModel inside = legacy(builderId, "Builder", 0, 0);
        PlayerModel outside = legacy(managerId, "Manager", 200, 0);
        PlayerModel guest = legacy(UUID.randomUUID(), "Guest", 0, 0);
        rules.join(inside.player);
        rules.join(outside.player);
        rules.join(guest.player);
        tick();
        var preview = rules.flightReview(List.of(inside.player, outside.player, guest.player), false);
        assertTrue(outside.allowFlight && guest.allowFlight);
        PlayerRules.FlightFix fix = rules.fixFlight(List.of(inside.player, outside.player, guest.player));
        assertEquals(preview, fix);
        assertEquals(List.of("Manager", "Guest"), fix.taken(), "outside, and a guest the spawn does not grant flight");
        assertEquals(List.of("Builder"), fix.recorded());
        assertTrue(inside.allowFlight, "keeps flying inside");
        assertFalse(outside.allowFlight);
        assertFalse(guest.allowFlight);
        walkOut(rules, inside, spawn);
        tick();
        assertFalse(inside.allowFlight, "recorded: leaving takes it");
        assertTrue(rules.fixFlight(List.of(inside.player, outside.player)).nothing());
    }

    /** The owner's way on build 5bd76605: the member steps outside, then fixflight; it is exactly the old code path. */
    @Test void onTheRunningBuildStepOutsideThenFixflight() {
        assume = false;
        PlayerRules rules = server();
        PlayerModel m = legacy(builderId, "Builder", 0, 0);
        rules.join(m.player);
        tick();
        walkOut(rules, m, spawn);
        tick();
        assertTrue(m.allowFlight, "without the assume rule the stuck flight survives the walk out (the bug)");
        assertEquals(List.of("Builder"), rules.fixFlight(List.of(m.player)).taken());
        assertFalse(m.allowFlight);
        m.moveTo(0, 64, 0);
        rules.entered(m.player, spawn);
        assertTrue(m.allowFlight, "back in: granted and recorded");
        walkOut(rules, m, spawn);
        assertFalse(m.allowFlight);
    }
}
