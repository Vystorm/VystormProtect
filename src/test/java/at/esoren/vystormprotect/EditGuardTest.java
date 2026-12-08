package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core.blocks.CellTest;
import Vystorm.vystorm_core.blocks.EditAsk;
import Vystorm.vystorm_core.blocks.EditVerdict;
import Vystorm.vystorm_core.blocks.internal.EditGuardRegistry;
import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionService;
import Vystorm.vystorm_core.region.RegionShape;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 0.4.1: Core's edit ask (bulk edits, BUILD picks) answers for a player exactly as building by hand does. Every
 * verdict is compared cell by cell with {@link Guard#denied} for {@link Flag#BUILD}.
 */
class EditGuardTest {
    private static final long NOW = 1_800_000_000L;
    private final World world = Fakes.WORLD;
    private final Plugin source = plugin("VystormBuild"), protect = plugin("VystormProtect"), estates = plugin("VystormEstates");
    private final RegionService regions = RegionService.get();
    private final Map<UUID, Player> online = new HashMap<>();
    private final boolean[] on = {true};
    private final Guard guard = new Guard(() -> on[0], (w, x, y, z, kinds) -> {
        for (Region r : regions.at(w.getUID(), x, y, z)) if (kinds.contains(r.kind()) && RegionPublisher.areaOf(r) == null) return true;
        return false;
    });
    private final ProtectEditGuard edits = new ProtectEditGuard(guard, online::get, regions, "VystormProtect");

    private static Plugin plugin(String name) {
        Plugin p = mock(Plugin.class);
        when(p.getName()).thenReturn(name);
        return p;
    }

    @AfterEach void cleanUp() {
        regions.unregisterOwner(protect);
        regions.unregisterOwner(estates);
    }

    /** A square from -40 to 40 with building denied for everyone (chunk 0/0 lies inside, chunk 2/0 across its edge). */
    private static Area town() {
        return Area.create("town", "world", Shape.SQUARE, 0, 0, 40, "safe", Map.of(Flag.BUILD, FlagState.DENY));
    }

    private void areas(long now, Area... all) {
        guard.index(AreaIndex.of(List.of(all), Map.of(), now));
        for (Area a : all) regions.register(protect, RegionPublisher.region(a, world.getUID()));
    }

    private void areas(Area... all) { areas(NOW, all); }

    private Player player(String... permissions) {
        Player p = Fakes.player(0, 64, 0, permissions);
        online.put(p.getUniqueId(), p);
        return p;
    }

    private EditVerdict ask(UUID actor, int cx, int cz, int minY, int maxY) {
        return edits.ask(new EditAsk(source, actor, world, cx, cz, minY, maxY));
    }

    private static boolean allowed(EditVerdict v, int x, int y, int z) {
        if (v instanceof EditVerdict.Allow) return true;
        if (v instanceof EditVerdict.Deny) return false;
        return ((EditVerdict.Partial) v).allowed().allowed(x, y, z);
    }

    /** The verdict for the chunk and height range, checked against the hand check at every column and some heights. */
    private EditVerdict sameAsByHand(Player p, int cx, int cz, int minY, int maxY) {
        EditVerdict v = ask(p.getUniqueId(), cx, cz, minY, maxY);
        int step = Math.max(1, (maxY - minY) / 7);
        for (int x = cx << 4; x < (cx << 4) + 16; x++)
            for (int z = cz << 4; z < (cz << 4) + 16; z++)
                for (int y = minY; y <= maxY; y += step)
                    assertEquals(!guard.denied(p, Flag.BUILD, world, x, y, z), allowed(v, x, y, z), "cell " + x + " " + y + " " + z + " " + v);
        return v;
    }

    // ---- roles ---------------------------------------------------------------------------------------------------

    @Test void aNonMemberIsRefusedInsideAndFreeOutside() {
        areas(town());
        Player stranger = player();
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(stranger, 0, 0, 0, 100));
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(stranger, 10, 10, 0, 100), "outside every area");
    }

    @Test void aBuilderAndAManagerMayEditTheWholeArea() {
        Player builder = player(), manager = player();
        areas(town().withMember(new Member(builder.getUniqueId(), "B", Member.Role.BUILDER))
                .withMember(new Member(manager.getUniqueId(), "M", Member.Role.MANAGER)));
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(builder, 0, 0, -64, 320));
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(manager, 0, 0, -64, 320));
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(builder, 2, 0, -64, 320), "across the edge too");
    }

    @Test void theBypassToggleCountsOnlyWithItsPermission() {
        areas(town());
        Player admin = player(Guard.BYPASS), demoted = player();
        guard.toggleBypass(admin.getUniqueId());
        guard.toggleBypass(demoted.getUniqueId());
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(admin, 0, 0, 0, 100));
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(demoted, 0, 0, 0, 100), "toggled on but the permission is gone");
        guard.toggleBypass(admin.getUniqueId());
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(admin, 0, 0, 0, 100), "toggled off");
    }

    @Test void theBypassNodeOfBuildLiftsIt() {
        areas(town());
        Player p = player();
        boolean[] bypass = new boolean[Flag.values().length];
        bypass[Flag.BUILD.ordinal()] = true;
        guard.view(p.getUniqueId(), new PlayerView(java.util.Set.of(), bypass));
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(p, 0, 0, 0, 100));
    }

    @Test void anOfflinePlayerWithTheToggleOnGetsNoBypass() {
        areas(town());
        Player admin = player(Guard.BYPASS);
        guard.toggleBypass(admin.getUniqueId());
        online.clear();
        assertInstanceOf(EditVerdict.Deny.class, ask(admin.getUniqueId(), 0, 0, 0, 100), "the permission cannot be checked");
    }

    /** Review finding: an edit that outlives its player must not lose the denies of permission groups. */
    @Test void anOfflinePlayerIsRefusedWhereAnAreaLiesEvenWhenEveryoneMayBuild() {
        Group jailed = new Group("jailed", 60, "x.jailed", Map.of(), Map.of(Flag.BUILD, FlagState.DENY), false);
        areas(Area.create("open", "world", Shape.SQUARE, 0, 0, 40, "safe", Map.of(Flag.BUILD, FlagState.ALLOW)).withGroup(jailed));
        Player p = player("x.jailed");
        guard.view(p.getUniqueId(), new PlayerView(java.util.Set.of("x.jailed"), null));
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(p, 0, 0, 0, 100), "online: the group denies");
        online.remove(p.getUniqueId());
        guard.forget(p.getUniqueId());
        assertInstanceOf(EditVerdict.Deny.class, ask(p.getUniqueId(), 0, 0, 0, 100), "offline: refused, the group cannot be read");
        assertInstanceOf(EditVerdict.Allow.class, ask(p.getUniqueId(), 10, 10, 0, 100), "offline, outside every area");
    }

    @Test void timeLimitedAccessCountsWhileItRunsAndEndsWithTheRebuiltLookup() {
        Player p = player();
        Area a = town().withMember(new Member(p.getUniqueId(), "T", Member.Role.BUILDER, NOW + 60));
        areas(NOW, a);
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(p, 0, 0, 0, 100), "still running");
        areas(NOW + 61, a);
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(p, 0, 0, 0, 100), "ended");
    }

    @Test void aGroupDenyWinsOverTheMembersAllow() {
        Player p = player();
        Group visitors = new Group("visitors", 5, "", Map.of(), Map.of(Flag.BUILD, FlagState.DENY), false).withPlayer(p.getUniqueId(), "P");
        areas(town().withSubjectFlag(Subject.MEMBERS, Flag.BUILD, FlagState.ALLOW).withGroup(visitors));
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(p, 0, 0, 0, 100));
        Player member = player();
        areas(town().withSubjectFlag(Subject.MEMBERS, Flag.BUILD, FlagState.ALLOW).withGroup(visitors)
                .withMember(new Member(member.getUniqueId(), "M", Member.Role.BUILDER)));
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(member, 0, 0, 0, 100), "a member without the deny group");
    }

    @Test void aPermissionGroupCountsThroughThePlayersView() {
        Player p = player();
        Group staff = new Group("staff", 5, "rank.staff", Map.of(), Map.of(Flag.BUILD, FlagState.ALLOW), false);
        areas(town().withGroup(staff));
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(p, 0, 0, 0, 100), "no view yet");
        guard.view(p.getUniqueId(), new PlayerView(java.util.Set.of("rank.staff"), null));
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(p, 0, 0, 0, 100));
    }

    // ---- shapes, heights, overlaps ---------------------------------------------------------------------------------

    @Test void aSquareEdgeGivesAPartialChunk() {
        areas(town());
        Player stranger = player();
        EditVerdict v = sameAsByHand(stranger, 2, 0, 0, 100);   // x 32..47, the square ends at 40
        assertInstanceOf(EditVerdict.Partial.class, v);
        assertFalse(allowed(v, 40, 50, 5));
        assertTrue(allowed(v, 41, 50, 5));
    }

    @Test void aCircleEdgeGivesAPartialChunk() {
        areas(Area.create("ring", "world", Shape.CIRCLE, 100, 100, 20, "safe", Map.of(Flag.BUILD, FlagState.DENY)));
        Player stranger = player();
        for (int cx = 4; cx <= 7; cx++)
            for (int cz = 4; cz <= 7; cz++) sameAsByHand(stranger, cx, cz, 0, 100);
        assertInstanceOf(EditVerdict.Partial.class, ask(stranger.getUniqueId(), 7, 7, 0, 100), "112..127 holds the rim");
        assertInstanceOf(EditVerdict.Deny.class, ask(stranger.getUniqueId(), 6, 6, 0, 100), "96..111 lies inside");
    }

    @Test void aHeightRangeDecidesTheAnswerPerLayer() {
        areas(town().withHeight(60, 80));
        Player stranger = player();
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(stranger, 0, 0, 0, 59));
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(stranger, 0, 0, 60, 80));
        EditVerdict v = sameAsByHand(stranger, 0, 0, 50, 90);
        assertInstanceOf(EditVerdict.Partial.class, v);
        assertTrue(allowed(v, 5, 59, 5));
        assertFalse(allowed(v, 5, 60, 5));
        assertTrue(allowed(v, 5, 81, 5));
    }

    @Test void aHigherAreaThatAllowsOpensItsPartForEveryone() {
        Area plot = Area.create("plot", "world", Shape.CIRCLE, 8, 8, 5, "safe", Map.of(Flag.BUILD, FlagState.ALLOW)).withPriority(2000);
        areas(town(), plot);
        Player stranger = player();
        EditVerdict v = sameAsByHand(stranger, 0, 0, 0, 100);
        assertInstanceOf(EditVerdict.Partial.class, v);
        assertTrue(allowed(v, 8, 64, 8));
        assertFalse(allowed(v, 0, 64, 0));
    }

    @Test void aHigherAreaDecidesBeforeTheAreaBelow() {
        Player builder = player();
        Area plot = Area.create("plot", "world", Shape.SQUARE, 8, 8, 20, "safe", Map.of()).withPriority(2000)
                .withSubjectFlag(Subject.NON_MEMBERS, Flag.BUILD, FlagState.DENY);
        areas(town().withMember(new Member(builder.getUniqueId(), "B", Member.Role.BUILDER)), plot);
        // the plot denies non-members: the town's builder is not a member of the plot
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(builder, 0, 0, 0, 100));
        Player stranger = player();
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(stranger, 0, 0, 0, 100));
    }

    // ---- yield-to, the master switch, lists ------------------------------------------------------------------------

    @Test void yieldToLetsAnEstatesPlotDecideInside() {
        areas(town().withYieldTo(List.of("estate")));
        regions.register(estates, Region.of("estate", "plot-1", new RegionShape.Box(world.getUID(), 0, -64, 0, 7, 320, 7)));
        Player stranger = player();
        EditVerdict v = sameAsByHand(stranger, 0, 0, 0, 100);
        assertInstanceOf(EditVerdict.Partial.class, v);
        assertTrue(allowed(v, 3, 64, 3), "inside the plot the deny is lifted");
        assertFalse(allowed(v, 12, 64, 12));
        assertInstanceOf(EditVerdict.Deny.class, sameAsByHand(stranger, 1, 1, 0, 100), "no plot in that chunk");
    }

    @Test void withTheProtectionSwitchedOffEverythingIsFree() {
        areas(town());
        on[0] = false;
        assertInstanceOf(EditVerdict.Allow.class, sameAsByHand(player(), 0, 0, 0, 100));
    }

    @Test void aDenyListWithEntriesRefusesTheCellsItCoversEvenForBuilders() {
        Player builder = player();
        Area a = town().withMember(new Member(builder.getUniqueId(), "B", Member.Role.BUILDER));
        areas(a.withList(ListRule.BLOCK_PLACE, new ListRule.Value(false, List.of("TNT"))));
        EditVerdict v = ask(builder.getUniqueId(), 0, 0, 0, 100);
        assertFalse(allowed(v, 5, 64, 5), "the edit could place TNT");
        areas(a.withList(ListRule.BLOCK_BREAK, new ListRule.Value(false, List.of())));
        assertInstanceOf(EditVerdict.Allow.class, ask(builder.getUniqueId(), 0, 0, 0, 100), "an empty list names nothing");
        Player stranger = player();
        areas(town().withList(ListRule.BLOCK_BREAK, new ListRule.Value(true, List.of("STONE"))));
        assertFalse(allowed(ask(stranger.getUniqueId(), 0, 0, 0, 100), 5, 64, 5), "an allow list frees nothing: the material is unknown");
        Player admin = player(Guard.BYPASS);
        guard.toggleBypass(admin.getUniqueId());
        areas(a.withList(ListRule.BLOCK_PLACE, new ListRule.Value(false, List.of("TNT"))));
        assertInstanceOf(EditVerdict.Allow.class, ask(admin.getUniqueId(), 0, 0, 0, 100), "the toggle lifts lists, as by hand");
    }

    // ---- without a player ---------------------------------------------------------------------------------------

    @Test void withoutAPlayerTheAnswerIsThePublishedFlag() {
        Player builder = player();
        Area plot = Area.create("plot", "world", Shape.CIRCLE, 8, 8, 5, "safe", Map.of(Flag.BUILD, FlagState.ALLOW)).withPriority(2000);
        areas(town().withMember(new Member(builder.getUniqueId(), "B", Member.Role.BUILDER)), plot);
        assertInstanceOf(EditVerdict.Deny.class, ask(null, 1, 1, 0, 100), "members do not count without a player");
        EditVerdict v = ask(null, 0, 0, 0, 100);
        assertInstanceOf(EditVerdict.Partial.class, v);
        for (int x = 0; x < 16; x++)
            for (int z = 0; z < 16; z++)
                assertEquals(regions.flag(new org.bukkit.Location(world, x, 64, z), "build", true), allowed(v, x, 64, z), x + " " + z);
        assertInstanceOf(EditVerdict.Allow.class, ask(null, 10, 10, 0, 100));
        on[0] = false;
        assertInstanceOf(EditVerdict.Deny.class, ask(null, 1, 1, 0, 100), "the published flag stays while the switch is off");
    }

    @Test void withoutAPlayerOtherPluginsRegionsAreNotAnswered() {
        regions.register(estates, Region.of("estate", "plot-1", new RegionShape.Box(world.getUID(), 0, -64, 0, 100, 320, 100))
                .withFlags(Map.of("build", false)));
        assertInstanceOf(EditVerdict.Allow.class, ask(null, 0, 0, 0, 100), "Core answers for that region itself");
    }

    // ---- through Core's registry ----------------------------------------------------------------------------------

    @Test void throughCoresRegistryTheOwnGuardDecidesAndClosingItBringsTheFlagBack() throws Exception {
        Player builder = player(), stranger = player();
        areas(town().withMember(new Member(builder.getUniqueId(), "B", Member.Role.BUILDER)));
        EditGuardRegistry registry = new EditGuardRegistry(regions, (m, f) -> { });
        EditAsk asBuilder = new EditAsk(source, builder.getUniqueId(), world, 0, 0, 0, 100);
        assertInstanceOf(EditVerdict.Deny.class, registry.ask(asBuilder), "before: only the published flag");
        AutoCloseable handle = registry.registerOwnRegions(protect, edits);
        assertInstanceOf(EditVerdict.Allow.class, registry.ask(asBuilder));
        assertInstanceOf(EditVerdict.Deny.class, registry.ask(new EditAsk(source, stranger.getUniqueId(), world, 0, 0, 0, 100)));
        assertInstanceOf(EditVerdict.Deny.class, registry.ask(new EditAsk(source, null, world, 0, 0, 0, 100)));
        regions.register(estates, Region.of("estate", "lot", new RegionShape.Box(world.getUID(), 0, -64, 0, 3, 320, 3)).withFlags(Map.of("build", false)));
        EditVerdict.Partial both = assertInstanceOf(EditVerdict.Partial.class, registry.ask(asBuilder), "another plugin's deny still counts");
        assertFalse(both.allowed().allowed(1, 64, 1));
        assertTrue(both.allowed().allowed(9, 64, 9));
        handle.close();
        assertInstanceOf(EditVerdict.Deny.class, registry.ask(asBuilder), "closed: the published flag counts again");
        registry.registerOwnRegions(protect, edits);
        registry.release(protect);
        assertInstanceOf(EditVerdict.Deny.class, registry.ask(asBuilder), "released (plugin disabled): the flag counts again");
    }

    // ---- the cell test off the server thread -----------------------------------------------------------------------

    @Test void theCellTestGivesTheSameAnswersOnAnotherThreadAfterTheAreasChanged() throws Exception {
        Area plot = Area.create("plot", "world", Shape.CIRCLE, 8, 8, 5, "safe", Map.of(Flag.BUILD, FlagState.ALLOW)).withPriority(2000);
        areas(town(), plot);
        Player stranger = player();
        CellTest test = ((EditVerdict.Partial) ask(stranger.getUniqueId(), 0, 0, 0, 100)).allowed();
        List<Boolean> here = new ArrayList<>();
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) here.add(test.allowed(x, 64, z));
        areas(Area.create("other", "world", Shape.SQUARE, 500, 500, 3, "safe", Map.of()));   // index replaced meanwhile
        guard.view(stranger.getUniqueId(), new PlayerView(java.util.Set.of("x"), null));
        AtomicReference<List<Boolean>> there = new AtomicReference<>();
        Thread t = new Thread(() -> {
            List<Boolean> out = new ArrayList<>();
            for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++) out.add(test.allowed(x, 64, z));
            there.set(out);
        });
        t.start();
        t.join();
        assertEquals(here, there.get(), "the test holds what it was asked with");
    }
}
