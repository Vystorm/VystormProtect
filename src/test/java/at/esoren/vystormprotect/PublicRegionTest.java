package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core.blocks.EditAsk;
import Vystorm.vystorm_core.blocks.EditVerdict;
import Vystorm.vystorm_core.commands.CommandRegistration;
import Vystorm.vystorm_core.commands.CommandTesting;
import Vystorm.vystorm_core.panel.PanelTesting;
import Vystorm.vystorm_core.region.RegionService;
import com.google.gson.JsonObject;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The public region (0.7.0, owner 2026-11-28): the normal world outside all areas, per world, blocking nothing until it
 * is switched on; areas on top decide first, a flag they leave on inherit falls through to it, then vanilla.
 */
class PublicRegionTest {
    static final long NOW = 1_800_000_000L;
    @TempDir Path dir;

    private static Guard guard(List<Area> areas, Map<String, Group> groups, Map<String, PublicRegion> publics) {
        Guard g = new Guard(() -> true, (w, x, y, z, kinds) -> false);
        g.index(AreaIndex.of(areas, groups, NOW, publics));
        return g;
    }

    private static PublicRegion region(String world, boolean on, Object... flagStates) {
        Map<Flag, FlagState> m = new LinkedHashMap<>();
        for (int i = 0; i < flagStates.length; i += 2) m.put((Flag) flagStates[i], (FlagState) flagStates[i + 1]);
        return new PublicRegion(world, on, m, null, null);
    }

    private static final World NETHER = Fakes.world("world_nether");

    // ---- resolution order -------------------------------------------------------------------------------------------

    @Test void anAreaDecidesFirstInheritFallsThroughAndUnsetIsVanilla() {
        Area arena = Area.create("arena", "world", Shape.CIRCLE, 0, 0, 20, "safe", Map.of(Flag.PVP, FlagState.ALLOW));
        Area garden = Area.create("garden", "world", Shape.CIRCLE, 100, 0, 20, "safe", Map.of(Flag.FIRE, FlagState.DENY));   // pvp on inherit
        Guard g = guard(List.of(arena, garden), Map.of(), Map.of("world", region("world", true, Flag.PVP, FlagState.DENY)));
        assertTrue(g.denied(null, Flag.PVP, Fakes.WORLD, 500, 64, 500), "outside all areas: the public region denies");
        assertFalse(g.denied(null, Flag.PVP, Fakes.WORLD, 0, 64, 0), "an area with pvp allow still allows inside");
        assertTrue(g.denied(null, Flag.PVP, Fakes.WORLD, 100, 64, 0), "an area with pvp on inherit falls through to the public region");
        assertSame(g.index().publicEntry("world").area(), g.denier(null, Flag.PVP, Fakes.WORLD, 100, 64, 0));
        assertFalse(g.denied(null, Flag.FIRE, Fakes.WORLD, 500, 64, 500), "a flag the public region leaves unset is vanilla");
        assertTrue(g.denied(null, Flag.FIRE, Fakes.WORLD, 100, 64, 0), "the area's own deny");
        assertEquals(FlagState.DENY, g.state(null, Flag.PVP, Fakes.WORLD, 100, 64, 0));
        assertEquals(FlagState.INHERIT, g.state(null, Flag.HUNGER, Fakes.WORLD, 500, 64, 500));
    }

    @Test void aChildFollowsItsParentInThePublicRegionAndAnAreaChildWins() {
        // build deny world-wide: bucket-empty (a child of build) follows it
        Guard g = guard(List.of(Area.create("farm", "world", Shape.SQUARE, 0, 0, 10, "safe", Map.of(Flag.BUCKET_EMPTY, FlagState.ALLOW))), Map.of(),
                Map.of("world", region("world", true, Flag.BUILD, FlagState.DENY)));
        Player p = Fakes.player(500, 64, 500);
        assertTrue(g.denied(p, Flag.BUCKET_EMPTY, Fakes.WORLD, 500, 64, 500));
        assertFalse(g.denied(p, Flag.BUCKET_EMPTY, Fakes.WORLD, 0, 64, 0), "the area sets the child: it wins");
        assertTrue(g.denied(p, Flag.BUILD, Fakes.WORLD, 0, 64, 0), "the area leaves build on inherit: the public region");
    }

    @Test void eachWorldHasItsOwnRegion() {
        Guard g = guard(List.of(), Map.of(), Map.of("world", region("world", true, Flag.PVP, FlagState.DENY),
                "world_nether", region("world_nether", false, Flag.PVP, FlagState.DENY)));
        assertTrue(g.denied(null, Flag.PVP, Fakes.WORLD, 0, 64, 0));
        assertFalse(g.denied(null, Flag.PVP, NETHER, 0, 64, 0), "the nether's region is off");
        assertFalse(g.denied(null, Flag.PVP, Fakes.world("world_the_end"), 0, 64, 0), "a world without a region: vanilla");
    }

    @Test void theMasterSwitchDecidesAndSettingsStayWhileItIsOff() {
        PublicRegion r = region("world", false, Flag.PVP, FlagState.DENY, Flag.CREEPER_BLOCKS, FlagState.DENY);
        Guard off = guard(List.of(), Map.of(), Map.of("world", r));
        assertFalse(off.index().anyPublic, "a region that is off is not in the lookup");
        assertNull(off.index().publicEntry("world"));
        assertFalse(off.denied(null, Flag.PVP, Fakes.WORLD, 0, 64, 0));
        Guard on = guard(List.of(), Map.of(), Map.of("world", r.withActive(true)));
        assertTrue(on.denied(null, Flag.PVP, Fakes.WORLD, 0, 64, 0));
        assertTrue(on.denied(null, Flag.CREEPER_BLOCKS, Fakes.WORLD, 0, 64, 0));
        assertFalse(guard(List.of(), Map.of(), Map.of("world", PublicRegion.empty("world").withActive(true))).index().anyPublic,
                "switched on with nothing set: still nothing to ask");
        // the protection switch of the plugin also stops the public region
        Guard stopped = new Guard(() -> false, (w, x, y, z, k) -> false);
        stopped.index(on.index());
        assertFalse(stopped.denied(null, Flag.PVP, Fakes.WORLD, 0, 64, 0));
    }

    @Test void permissionGroupsOfThePublicRegion() {
        Group miners = PublicRegion.newGroup("miners").withRight(Flag.BUILD, FlagState.ALLOW);
        assertEquals("vystormprotect.public.miners", miners.permission());
        PublicRegion r = new PublicRegion("world", true, Map.of(Flag.BUILD, FlagState.DENY), Map.of("miners", miners), null);
        Guard g = guard(List.of(), Map.of(), Map.of("world", r));
        Player miner = Fakes.player(0, 64, 0), guest = Fakes.player(0, 64, 0);
        g.view(miner.getUniqueId(), new PlayerView(java.util.Set.of("vystormprotect.public.miners"), null));
        g.view(guest.getUniqueId(), PlayerView.NONE);
        assertFalse(g.denied(miner, Flag.BUILD, Fakes.WORLD, 300, 64, 300), "holders of the node may build in the wilderness");
        assertTrue(g.denied(guest, Flag.BUILD, Fakes.WORLD, 300, 64, 300));
        // a group keeps no players and no menu right
        Group stuffed = new Group("x", 0, "n", Map.of(UUID.randomUUID(), "A"), Map.of(Flag.ENTRY, FlagState.DENY, Flag.PVP, FlagState.DENY), true);
        Group kept = PublicRegion.group(stuffed);
        assertTrue(kept.players().isEmpty());
        assertFalse(kept.manage());
        assertEquals(Map.of(Flag.PVP, FlagState.DENY), kept.rights(), "flags that need a border are dropped");
    }

    @Test void listsFallThroughToThePublicRegion() {
        PublicRegion r = PublicRegion.empty("world").withActive(true).withList(ListRule.BLOCK_PLACE, new ListRule.Value(false, List.of("TNT")))
                .withList(ListRule.COMMANDS_BLOCKED, new ListRule.Value(false, List.of("home")));
        assertFalse(r.lists().containsKey(ListRule.COMMANDS_BLOCKED), "command lists are not offered world-wide");
        Area shop = Area.create("shop", "world", Shape.SQUARE, 0, 0, 10, "safe", Map.of()).withList(ListRule.BLOCK_PLACE, new ListRule.Value(false, List.of("SAND")));
        Guard g = guard(List.of(shop), Map.of(), Map.of("world", r));
        Player p = Fakes.player(200, 64, 200);
        assertEquals(Boolean.TRUE, g.list(p, ListRule.BLOCK_PLACE, "TNT", Fakes.WORLD, 200, 64, 200));
        assertNull(g.list(p, ListRule.BLOCK_PLACE, "TNT", Fakes.WORLD, 0, 64, 0), "the area sets its own list: it decides");
        assertNull(g.list(p, ListRule.BLOCK_PLACE, "STONE", Fakes.WORLD, 200, 64, 200));
    }

    // ---- hidden flags -------------------------------------------------------------------------------------------------

    @Test void flagsThatNeedABorderAreHiddenAndNeverStored() {
        List<Flag> hidden = List.of(Flag.ENTRY, Flag.EXIT, Flag.ENTRY_VEHICLE, Flag.EXIT_VEHICLE, Flag.ENTRY_TELEPORT, Flag.EXIT_TELEPORT, Flag.ENTRY_MESSAGES,
                Flag.FLIGHT, Flag.FLUID_INFLOW, Flag.PISTONS_CROSS, Flag.DISPENSE_IN, Flag.HOPPER_OUT, Flag.FALLING_BLOCKS_IN, Flag.GROWTH_IN, Flag.SPONGES_IN, Flag.WINTER);
        assertEquals(new java.util.TreeSet<>(hidden), new java.util.TreeSet<>(PublicRegion.HIDDEN));
        Map<Flag, FlagState> all = new LinkedHashMap<>();
        for (Flag f : Flag.values()) all.put(f, FlagState.DENY);
        PublicRegion r = new PublicRegion("world", true, all, null, null);
        for (Flag f : hidden) assertEquals(FlagState.INHERIT, r.own(f), f.key);
        for (Flag.Group g : Flag.Group.values()) for (Flag f : PublicRegion.flags(g)) assertFalse(hidden.contains(f), f.key);
        Guard guard = guard(List.of(), Map.of(), Map.of("world", r));
        Player p = Fakes.player(0, 64, 0);
        assertNull(guard.denier(p, Flag.ENTRY, Fakes.WORLD, 0, 64, 0), "never pushes anyone back at a border it does not have");
        assertNull(guard.denier(p, Flag.EXIT, Fakes.WORLD, 0, 64, 0));
        assertFalse(guard.crosses(Flag.FLUID_INFLOW, Fakes.WORLD, 0, 64, 0, 1, 64, 0));
        assertEquals(FlagState.INHERIT, guard.state(p, Flag.FLIGHT, Fakes.WORLD, 0, 64, 0), "never gives or takes flight");
        // a hand-edited file with a hidden flag is a named problem, writes stay refused
        YamlConfiguration y = new YamlConfiguration();
        y.set("public.world.active", true);
        y.set("public.world.flags.entry", "deny");
        y.set("public.world.groups.g.permission", "x");
        y.set("public.world.groups.g.players.11111111-2222-3333-4444-555555555555", "A");
        y.set("public.world.lists.effects.items", List.of("speed:1"));
        List<String> problems = new ArrayList<>();
        assertEquals(Map.of(), AreaStore.publics(y.getConfigurationSection("public"), problems));
        assertEquals(3, problems.size(), problems.toString());
    }

    // ---- rule 3: nothing changes by default --------------------------------------------------------------------------

    /** Every flag, list and spot: the outcome of the 0.6.0 lookup (no public regions) against this one. */
    private static List<String> differences(Guard before, Guard after, List<Player> players, List<int[]> spots) {
        List<String> out = new ArrayList<>();
        List<Player> actors = new ArrayList<>(players);
        actors.add(null);
        for (World w : List.of(Fakes.WORLD, NETHER))
            for (int[] s : spots)
                for (Player p : actors) {
                    for (Flag f : Flag.values()) {
                        if (before.denied(p, f, w, s[0], s[1], s[2]) != after.denied(p, f, w, s[0], s[1], s[2])) out.add("denied " + f.key + " " + w.getName() + " " + s[0]);
                        if (before.state(p, f, w, s[0], s[1], s[2]) != after.state(p, f, w, s[0], s[1], s[2])) out.add("state " + f.key + " " + w.getName() + " " + s[0]);
                    }
                    for (ListRule r : ListRule.values())
                        for (String item : List.of("TNT", "STONE", "home", "ZOMBIE", "NATURAL", "speed:1"))
                            if (!java.util.Objects.equals(before.list(p, r, item, w, s[0], s[1], s[2]), after.list(p, r, item, w, s[0], s[1], s[2]))) out.add("list " + r.key + " " + s[0]);
                }
        return out;
    }

    private static final List<int[]> SPOTS = List.of(new int[]{0, 64, 0}, new int[]{5, 70, 5}, new int[]{100, 64, -50}, new int[]{110, 80, -40},
            new int[]{0, 64, 25}, new int[]{5000, 64, 5000}, new int[]{-3000, -40, 12}, new int[]{29_000_000, 300, -29_000_000});

    @Test void aFreshInstallAndAnUpgradeChangeNoOutcomeForAnyFlagAnywhere() throws Exception {
        // fresh install: no areas, no public regions; the 0.6.0 lookup and this one agree everywhere
        List<Player> players = List.of(Fakes.player(0, 64, 0), Fakes.player(5000, 64, 5000));
        assertEquals(List.of(), differences(guard0(List.of(), Map.of()), guard(List.of(), Map.of(), Map.of()), players, SPOTS));
        // upgrade: the areas.yml of 0.6.0, loaded by this version
        Path file = dir.resolve("areas.yml");
        golden(file);
        byte[] before = Files.readAllBytes(file);
        AreaStore store = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        AreaStore.Loaded loaded = store.load();
        assertEquals(List.of(), loaded.problems());
        assertEquals(Map.of(), loaded.publics(), "no public region until an admin sets one");
        assertEquals(3, loaded.areas().size());
        Guard old = guard0(loaded.areas(), loaded.groups()), now = guard(loaded.areas(), loaded.groups(), loaded.publics());
        assertFalse(now.index().anyPublic);
        assertEquals(List.of(), differences(old, now, players, SPOTS));
        // and an admin who prepares flags without switching on changes nothing either
        Map<String, PublicRegion> prepared = Map.of("world", region("world", false, Flag.PVP, FlagState.DENY, Flag.BUILD, FlagState.DENY, Flag.FIRE, FlagState.DENY));
        assertEquals(List.of(), differences(old, guard(loaded.areas(), loaded.groups(), prepared), players, SPOTS));
        assertArrayEquals(before, Files.readAllBytes(file), "loading wrote nothing");
    }

    /**
     * The areas.yml Protect 0.6.0 wrote (generated by AreaStore.write of commit 2ebeca8), with the line ends it wrote (LF):
     * a checkout may have turned them into CRLF.
     */
    private static void golden(Path file) throws java.io.IOException {
        String text = Files.readString(Path.of("src/test/resources/upgrade/areas-0.6.0.yml"), StandardCharsets.UTF_8).replace("\r\n", "\n");
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    /** The lookup exactly as 0.6.0 built it (no public regions at all). */
    private static Guard guard0(List<Area> areas, Map<String, Group> groups) {
        Guard g = new Guard(() -> true, (w, x, y, z, kinds) -> false);
        g.index(AreaIndex.of(areas, groups, NOW));
        return g;
    }

    @Test void theFileOf060StaysByteIdenticalUntilAPublicRegionIsSetAndComesBackWhenItIsReset() throws Exception {
        Path file = dir.resolve("areas.yml");
        golden(file);
        byte[] golden = Files.readAllBytes(file);
        AreaStore store = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        AreaStore.Loaded loaded = store.load();
        store.save(loaded.areas(), loaded.groups(), List.of());
        assertArrayEquals(golden, Files.readAllBytes(file), "saving the same areas writes the same bytes as 0.6.0");
        store.save(loaded.areas(), loaded.groups(), List.of(PublicRegion.empty("world")));
        assertArrayEquals(golden, Files.readAllBytes(file), "a region that is off and empty is not stored");
        PublicRegion pvp = region("world", false, Flag.PVP, FlagState.DENY);
        store.save(loaded.areas(), loaded.groups(), List.of(pvp));
        String text = Files.readString(file);
        assertTrue(text.contains("version: 5"), "a file with public regions is version 5 (0.6.0 refuses to overwrite it)");
        assertTrue(text.contains("public:") && text.contains("active: false") && text.contains("pvp: deny"));
        assertArrayEquals(golden, Files.readAllBytes(dir.resolve("areas.yml.before-v5")), "the file as 0.6.0 knew it is kept once");
        AreaStore.Loaded back = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).load();
        assertEquals(List.of(), back.problems());
        assertEquals(pvp, back.publics().get("world"));
        store.save(loaded.areas(), loaded.groups(), List.of());
        assertArrayEquals(golden, Files.readAllBytes(file), "reset: the file is the 0.6.0 file again");
    }

    @Test void everyPartSurvivesARoundTripAlsoForOddWorldNames() throws Exception {
        Group g = PublicRegion.newGroup("miners").withRight(Flag.BUILD, FlagState.ALLOW).withPriority(5);
        PublicRegion a = new PublicRegion("world", true, Map.of(Flag.PVP, FlagState.DENY, Flag.CREEPER_BLOCKS, FlagState.DENY), Map.of("miners", g),
                Map.of(ListRule.BLOCK_BREAK, new ListRule.Value(true, List.of("STONE")), ListRule.SPAWN_TYPES, new ListRule.Value(false, List.of("PHANTOM"))));
        PublicRegion b = region("My World.2", false, Flag.FIRE, FlagState.DENY);
        AreaStore store = new AreaStore(dir.resolve("areas.yml"), AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        store.load();
        store.save(List.of(Fakes.spawn()), Map.of(), List.of(a, b));
        AreaStore.Loaded back = new AreaStore(dir.resolve("areas.yml"), AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).load();
        assertEquals(List.of(), back.problems());
        assertEquals(a, back.publics().get("world"));
        assertEquals(b, back.publics().get("My World.2"));
    }

    // ---- rights -------------------------------------------------------------------------------------------------------

    @Test void editingIsAdminGradeAndEveryFlagNeedsItsNode() {
        String pub = SetRights.Edit.PUBLIC.node();
        assertEquals("vystormprotect.area.edit.public", pub);
        assertTrue(SetRights.adminGrade(pub));
        Map<String, PublicRegion> before = Map.of(), afterPvp = Map.of("world", region("world", false, Flag.PVP, FlagState.DENY)),
                afterFire = Map.of("world", region("world", false, Flag.FIRE, FlagState.DENY));
        Map<String, PublicRegion> switched = Map.of("world", PublicRegion.empty("world").withActive(true));
        Player op = SetRightsTest.bukkit(true, Map.of()), manager = SetRightsTest.manager();
        assertNull(SetRights.checkPublic(op, before, afterPvp), "ops may");
        assertNotNull(SetRights.checkPublic(manager, before, afterPvp), "a manager without the node may not");
        assertEquals(pub, SetRights.checkPublic(manager, before, switched).node(), "not even the switch");
        Player lead = SetRightsTest.bukkit(false, SetRightsTest.set(pub, true));
        assertNull(SetRights.checkPublic(lead, before, afterPvp), "a granted node decides (default true flag nodes)");
        Player noPublic = SetRightsTest.bukkit(true, SetRightsTest.set(pub, false));
        assertEquals(pub, SetRights.checkPublic(noPublic, before, afterPvp).node(), "a negated node decides for an op too");
        Player noPvp = SetRightsTest.bukkit(true, SetRightsTest.set(SetRightsTest.PVP, false));
        assertEquals(SetRightsTest.PVP, SetRights.checkPublic(noPvp, before, afterPvp).node(), "the flag's own node, also for an op");
        assertNull(SetRights.checkPublic(noPvp, before, afterFire), "other flags stay free");
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        assertNull(SetRights.checkPublic(console, before, afterPvp), "the console may always");
        // a group's node outside the plugin's families needs the admin node
        Map<String, PublicRegion> foreign = Map.of("world", PublicRegion.empty("world").withGroup(PublicRegion.newGroup("g").withPermission("essentials.fly")));
        Player leadAdminless = SetRightsTest.bukkit(false, SetRightsTest.set(pub, true));
        assertEquals(ProtectPlugin.ADMIN, SetRights.checkPublic(leadAdminless, before, foreign).node());
        assertNull(SetRights.checkPublic(op, before, foreign));
        // a list needs its list node
        Map<String, PublicRegion> list = Map.of("world", PublicRegion.empty("world").withList(ListRule.BLOCK_PLACE, new ListRule.Value(false, List.of("TNT"))));
        Player noList = SetRightsTest.bukkit(true, SetRightsTest.set(SetRights.node(ListRule.BLOCK_PLACE), false));
        assertEquals(SetRights.node(ListRule.BLOCK_PLACE), SetRights.checkPublic(noList, before, list).node());
    }

    @Test void adminsAreNeverLockedOutTheBypassRuleOfAreasApplies() {
        Map<Flag, FlagState> all = new LinkedHashMap<>();
        for (Flag f : Flag.values()) all.put(f, FlagState.DENY);
        Guard g = guard(List.of(), Map.of(), Map.of("world", new PublicRegion("world", true, all, null, null)));
        Player admin = Fakes.player(0, 64, 0, Guard.BYPASS, ProtectPlugin.ADMIN);
        g.view(admin.getUniqueId(), PlayerView.NONE);
        assertTrue(g.denied(admin, Flag.BUILD, Fakes.WORLD, 0, 64, 0), "like in an area: denied until the bypass is toggled");
        g.toggleBypass(admin.getUniqueId());
        for (Flag f : Flag.values()) if (f.player) assertFalse(g.denied(admin, f, Fakes.WORLD, 0, 64, 0), f.key + " lifted by the bypass toggle");
        // a per-flag bypass node lifts the flag too
        Player staff = Fakes.player(0, 64, 0);
        boolean[] nodes = new boolean[Flag.values().length];
        nodes[Flag.CHAT_SEND.ordinal()] = true;
        g.view(staff.getUniqueId(), new PlayerView(java.util.Set.of(), nodes));
        assertFalse(g.denied(staff, Flag.CHAT_SEND, Fakes.WORLD, 0, 64, 0));
        // commands are never refused by the public region (it offers no command list), so /protect public off always works
        assertNull(g.index().list("world", 0, 64, 0, ListRule.COMMANDS_BLOCKED));
        assertNull(g.index().list("world", 0, 64, 0, ListRule.COMMANDS_ALLOWED));
    }

    // ---- the safety confirm -------------------------------------------------------------------------------------------

    @Test void switchingOnWhatBlocksPlayersIsAskedOnce() {
        assertEquals(List.of(), region("world", false, Flag.PVP, FlagState.DENY, Flag.CREEPER_BLOCKS, FlagState.DENY, Flag.FIRE, FlagState.DENY).blocking(),
                "world rules and PvP block no player's own action: no question");
        PublicRegion r = region("world", false, Flag.BUILD, FlagState.DENY, Flag.INTERACT_CONTAINERS, FlagState.DENY)
                .withList(ListRule.BLOCK_PLACE, new ListRule.Value(false, List.of("TNT")));
        List<String> b = r.blocking();
        assertTrue(b.containsAll(List.of("build", "bucket-fill", "bucket-empty", "interact-containers", "workstations", "block-place")), b.toString());
        PublicRegion groupOnly = PublicRegion.empty("world").withGroup(PublicRegion.newGroup("guests").withRight(Flag.USE_ITEMS, FlagState.DENY));
        assertTrue(groupOnly.blocking().contains("use-items"), "a group's deny counts too");
        assertNotEquals(r.blockingStamp(), r.withFlag(Flag.MOUNT, FlagState.DENY).blockingStamp(), "a changed list gets another stamp");
        assertEquals(r.blockingStamp(), r.withFlag(Flag.FIRE, FlagState.DENY).blockingStamp());
    }

    private ProtectPlugin menuPlugin(Map<String, PublicRegion> publics) {
        var lang = Fakes.lang();
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        when(plugin.lang()).thenReturn(lang);
        List<Area> areas = List.of(Fakes.spawn());
        when(plugin.areas()).thenReturn(areas);
        when(plugin.groups()).thenReturn(Map.of());
        when(plugin.names()).thenReturn(List.of("spawn"));
        when(plugin.area(anyString())).thenAnswer(i -> areas.stream().filter(a -> a.name().equals(i.getArgument(0))).findFirst().orElse(null));
        Guard g = new Guard(() -> true, (w, x, y, z, k) -> false);
        g.index(AreaIndex.of(areas, Map.of(), NOW, publics));
        when(plugin.guard()).thenReturn(g);
        when(plugin.maxRadius()).thenReturn(Area.MAX_RADIUS);
        when(plugin.on(any())).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.publicWorlds()).thenReturn(List.of("world", "world_nether"));
        return plugin;
    }

    @Test void theMenuShowsThePublicRegionFirstWithItsStateAndAsksBeforeItBlocks() {
        PublicRegion r = region("world", false, Flag.BUILD, FlagState.DENY, Flag.PVP, FlagState.DENY);
        ProtectPlugin plugin = menuPlugin(Map.of("world", r));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player admin = Fakes.player(0, 64, 0, ProtectPlugin.ADMIN, ProtectPlugin.BYPASS, SetRights.Edit.PUBLIC.node());
        JsonObject doc = PanelTesting.render(panels.spec(plugin.lang()), admin, null);
        String list = PanelTesting.find(doc, "areas").toString();
        assertEquals(ProtectPanels.PUBLIC_KEY, PanelTesting.find(doc, "areas").getAsJsonArray("rows").get(0).getAsJsonObject().get("key").getAsString(), "the public region is the first row");
        assertTrue(list.contains("menu.public.badge-ready"), "off, with what is prepared");
        panels.state().select(admin.getUniqueId(), ProtectPanels.PUBLIC_KEY);
        doc = PanelTesting.render(panels.spec(plugin.lang()), admin, null);
        JsonObject on = PanelTesting.find(doc, "public-on");
        assertNotNull(on);
        assertTrue(on.toString().contains("menu.public.confirm"), "build is denied: the button asks first " + on);
        assertNotNull(PanelTesting.find(doc, "public-line"), "the line that says where it applies");
        assertNotNull(PanelTesting.find(doc, "public-world"), "a world choice");
        assertNotNull(PanelTesting.find(doc, "flag.pvp"));
        assertNull(PanelTesting.find(doc, "flag.entry"), "hidden: needs a border");
        assertNull(PanelTesting.find(doc, "flag.flight"));
        assertNotNull(PanelTesting.find(doc, "public-hidden"));
        // nothing that blocks players: no question
        ProtectPlugin quiet = menuPlugin(Map.of("world", region("world", false, Flag.PVP, FlagState.DENY)));
        ProtectPanels qp = new ProtectPanels(quiet, null);
        qp.state().select(admin.getUniqueId(), ProtectPanels.PUBLIC_KEY);
        assertFalse(PanelTesting.find(PanelTesting.render(qp.spec(quiet.lang()), admin, null), "public-on").toString().contains("menu.public.confirm"));
    }

    @Test void nonAdminsSeeItReadOnly() {
        ProtectPlugin plugin = menuPlugin(Map.of("world", region("world", true, Flag.PVP, FlagState.DENY)));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Area mine = Fakes.spawn();
        Player manager = Fakes.player(0, 64, 0, ProtectPlugin.manageNode(mine.name()));
        panels.state().select(manager.getUniqueId(), ProtectPanels.PUBLIC_KEY);
        JsonObject doc = PanelTesting.render(panels.spec(plugin.lang()), manager, null);
        assertNotNull(PanelTesting.find(doc, "lock.public"), "the reason is shown");
        for (String id : List.of("public-off", "public-copy", "public-reset", "flag.pvp", "pg-new"))
            assertTrue(PanelTesting.find(doc, id).get("disabled").getAsBoolean(), id + " " + PanelTesting.find(doc, id));
    }

    @Test void theOverlapsOfAnAreaNameWhatFallsThrough() {
        Area spawn = Fakes.spawn();   // the spawn preset sets pvp itself
        PublicRegion r = region("world", true, Flag.CREEPER_BLOCKS, FlagState.DENY, Flag.PVP, FlagState.ALLOW);
        assertTrue(r.fallThrough(spawn).stream().noneMatch(s -> s.startsWith("pvp")), "the spawn sets pvp itself");
        assertTrue(r.fallThrough(Area.create("x", "world", Shape.CIRCLE, 0, 0, 5, "safe", Map.of())).contains("pvp=allow"));
        assertEquals(List.of(), r.withActive(false).fallThrough(Area.create("x", "world", Shape.CIRCLE, 0, 0, 5, "safe", Map.of())), "off: nothing falls through");
        assertEquals(List.of(), r.fallThrough(Area.create("x", "world_nether", Shape.CIRCLE, 0, 0, 5, "safe", Map.of())), "another world");
    }

    @Test void theChestPageHoldsEveryPartOfTheScreen() {
        PublicRegion r = PublicRegion.empty("world").withGroup(PublicRegion.newGroup("miners"));
        java.util.Set<String> actions = new java.util.HashSet<>();
        for (MenuState.Page page : List.of(MenuState.Page.FLAGS, MenuState.Page.RULES, MenuState.Page.PEOPLE))
            for (Flag.Group g : Flag.Group.values()) {
                java.util.Set<Integer> slots = new java.util.HashSet<>();
                List<AreaChest.Slot> layout = AreaChest.publicLayout(page, g, r);
                for (AreaChest.Slot s : layout) { assertTrue(slots.add(s.index()), "slot twice " + s.index() + " " + page + " " + g); assertTrue(s.index() >= 0 && s.index() < 54); actions.add(s.action()); }
                if (page == MenuState.Page.FLAGS) assertEquals(PublicRegion.flags(g).size(), layout.stream().filter(s -> s.action().equals("pflag")).count(), g.key() + ": every flag fits");
            }
        assertTrue(actions.containsAll(List.of("pworld", "pswitch", "pcopy", "pclear", "pinfo", "ppage", "psubject", "pflags", "pflag", "plist", "pgroup", "pgroup-new", "list", "close")), actions.toString());
        assertEquals("public", AreaChest.listLayout(0, true, false, false, false).getFirst().action());
    }

    // ---- languages ----------------------------------------------------------------------------------------------------

    @Test void everyNewTextIsInEveryLanguageAndTileLabelsAreShort() {
        YamlConfiguration en = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/en.yml"));
        List<String> keys = new ArrayList<>();
        for (String k : en.getConfigurationSection("menu.public").getKeys(false)) keys.add("menu.public." + k);
        for (String k : en.getConfigurationSection("public").getKeys(false)) keys.add("public." + k);
        keys.add("rights.what.public");
        List<String> labels = List.of("menu.public.row", "menu.public.world", "menu.public.switch-on", "menu.public.switch-off", "menu.public.copy",
                "menu.public.reset", "menu.public.about", "menu.public.lists", "menu.public.groups", "menu.public.group-flags");
        List<String> wrong = new ArrayList<>();
        for (String code : Fakes.LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String k : keys) if (!lang.isString(k) || lang.getString(k).isBlank()) wrong.add(code + " missing " + k);
            for (String k : labels) if (lang.isString(k) && lang.getString(k).codePointCount(0, lang.getString(k).length()) > 14) wrong.add(code + " long " + k + ": " + lang.getString(k));
            for (String c : List.of("flag", "on", "off", "reset", "copy", "lists", "group"))
                if (!lang.isString("commands.protect.sub.public.sub." + c + ".name")) wrong.add(code + " command " + c);
        }
        assertEquals(List.of(), wrong);
    }

    // ---- console commands ---------------------------------------------------------------------------------------------

    @Test void theConsoleCommandsReachThePlugin() {
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("VystormProtect");
        var lang = Fakes.lang();
        when(plugin.lang()).thenReturn(lang);
        when(plugin.publicWorlds()).thenReturn(List.of("world", "world_nether"));
        when(plugin.publicWorld(any(), any())).thenReturn("world");
        CommandRegistration r = CommandTesting.detached(owner, Fakes.lang(), ProtectCommands.spec(plugin));
        ConsoleCommandSender c = mock(ConsoleCommandSender.class);
        when(c.hasPermission(anyString())).thenReturn(true);
        r.execute(c, "protect", new String[]{"public"});
        verify(plugin).publicInfo(c, null);
        r.execute(c, "protect", new String[]{"public", "world_nether"});
        verify(plugin).publicInfo(c, "world_nether");
        r.execute(c, "protect", new String[]{"public", "flag", "pvp", "deny", "world_nether"});
        verify(plugin).publicFlag(c, "pvp", "deny", "world_nether");
        r.execute(c, "protect", new String[]{"public", "flag", "pvp", "unset"});
        verify(plugin).publicFlag(c, "pvp", "unset", null);
        r.execute(c, "protect", new String[]{"public", "on"});
        verify(plugin).publicOn(c, null, false);
        r.execute(c, "protect", new String[]{"public", "on", "confirm"});
        verify(plugin).publicOn(c, null, true);
        r.execute(c, "protect", new String[]{"public", "on", "world_nether", "confirm"});
        verify(plugin).publicOn(c, "world_nether", true);
        r.execute(c, "protect", new String[]{"public", "off", "world"});
        verify(plugin).publicOff(c, "world");
        r.execute(c, "protect", new String[]{"public", "reset"});
        verify(plugin, never()).publicReset(any(), any());
        r.execute(c, "protect", new String[]{"public", "reset", "world", "confirm"});
        verify(plugin).publicReset(c, "world");
        when(plugin.publicRegion("world_nether")).thenReturn(PublicRegion.empty("world_nether"));
        when(plugin.publicWorlds()).thenReturn(List.of("world", "world_nether", "active_world"));
        when(plugin.publicRegion("active_world")).thenReturn(PublicRegion.empty("active_world").withActive(true));
        var said = new ArrayList<String>();
        doAnswer(i -> { said.add(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(i.getArgument(0))); return null; })
                .when(c).sendMessage(any(net.kyori.adventure.text.Component.class));
        r.execute(c, "protect", new String[]{"public", "copy", "world"});
        assertTrue(said.stream().anyMatch(line -> line.contains("world_nether") && line.contains("/protect public copy world confirm") && !line.contains("active_world")), said.toString());
        verify(plugin, never()).copyPublic(any(), any());
        r.execute(c, "protect", new String[]{"public", "copy", "world", "confirm"});
        verify(plugin).copyPublic(c, "world");
        r.execute(c, "protect", new String[]{"public", "lists", "block-place", "add", "tnt", "world"});
        verify(plugin).publicList(c, "block-place", "add", "tnt", "world");
        r.execute(c, "protect", new String[]{"public", "group", "miners", "right", "build", "allow", "world"});
        verify(plugin).publicGroup(c, "miners", "right", "build", "allow", "world");
        assertTrue(r.suggest(c, "protect", new String[]{"public", "flag", "ent"}).stream().noneMatch(s -> s.equals("entry")), "hidden flags are not offered");
        assertTrue(r.suggest(c, "protect", new String[]{"public", "flag", "pv"}).contains("pvp"));
        // players are not taught the subcommands
        Player admin = Fakes.player(0, 64, 0, ProtectPlugin.ADMIN);
        when(admin.locale()).thenReturn(java.util.Locale.US);
        assertEquals(List.of(), r.suggest(admin, "protect", new String[]{"public", ""}));
    }

    // ---- Core's edit ask ----------------------------------------------------------------------------------------------

    @Test void theEditAskOfAToolFollowsThePublicRegionLikeTheHand() {
        Map<UUID, Player> online = new HashMap<>();
        Guard g = new Guard(() -> true, (w, x, y, z, k) -> false);
        ProtectEditGuard edits = new ProtectEditGuard(g, online::get, RegionService.get(), "VystormProtect");
        Plugin tool = mock(Plugin.class);
        when(tool.getName()).thenReturn("VystormBuild");
        Player p = Fakes.player(0, 64, 0);
        online.put(p.getUniqueId(), p);
        g.view(p.getUniqueId(), PlayerView.NONE);
        PublicRegion r = region("world", false, Flag.BUILD, FlagState.DENY);
        g.index(AreaIndex.of(List.of(), Map.of(), NOW, Map.of("world", r)));
        assertInstanceOf(EditVerdict.Allow.class, edits.ask(new EditAsk(tool, p.getUniqueId(), Fakes.WORLD, 40, 40, 0, 100)), "off: allowed");
        g.index(AreaIndex.of(List.of(), Map.of(), NOW, Map.of("world", r.withActive(true))));
        assertInstanceOf(EditVerdict.Deny.class, edits.ask(new EditAsk(tool, p.getUniqueId(), Fakes.WORLD, 40, 40, 0, 100)), "on: the whole chunk is refused");
        // an area that allows building on top: allowed inside, refused around it, same as by hand
        Area plot = Area.create("plot", "world", Shape.SQUARE, 8, 8, 3, "safe", Map.of(Flag.BUILD, FlagState.ALLOW));
        g.index(AreaIndex.of(List.of(plot), Map.of(), NOW, Map.of("world", r.withActive(true))));
        EditVerdict v = edits.ask(new EditAsk(tool, p.getUniqueId(), Fakes.WORLD, 0, 0, 0, 100));
        var cells = ((EditVerdict.Partial) v).allowed();
        for (int x = 0; x < 16; x++) for (int z = 0; z < 16; z++)
            assertEquals(!g.denied(p, Flag.BUILD, Fakes.WORLD, x, 64, z), cells.allowed(x, 64, z), x + " " + z);
        // offline: refused, the groups cannot be read
        assertInstanceOf(EditVerdict.Deny.class, edits.ask(new EditAsk(tool, UUID.randomUUID(), Fakes.WORLD, 40, 40, 0, 100)));
        // the bypass toggle lifts it as by hand
        Player admin = Fakes.player(0, 64, 0, Guard.BYPASS);
        online.put(admin.getUniqueId(), admin);
        g.toggleBypass(admin.getUniqueId());
        assertInstanceOf(EditVerdict.Allow.class, edits.ask(new EditAsk(tool, admin.getUniqueId(), Fakes.WORLD, 40, 40, 0, 100)));
    }

    @Test void aWorldEventOutsideTheAreasIsDeniedOnlyWhileTheRegionIsOn() {
        var stages = Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.detached();
        Guard g = new Guard(() -> true, (w, x, y, z, k) -> false);
        new ProtectHandlers(g, p -> { }).register(Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting.plugin("VystormProtect"), stages.stages());
        PublicRegion r = region("world", false, Flag.BUILD, FlagState.DENY);
        Player p = Fakes.player(300, 64, 300);
        g.view(p.getUniqueId(), PlayerView.NONE);
        org.bukkit.block.Block b = Fakes.block(org.bukkit.Material.STONE, 300, 64, 300);
        g.index(AreaIndex.of(List.of(), Map.of(), NOW, Map.of("world", r)));
        org.bukkit.event.block.BlockBreakEvent off = new org.bukkit.event.block.BlockBreakEvent(b, p);
        stages.fire(off);
        assertFalse(off.isCancelled(), "off: a stand-in can build");
        g.index(AreaIndex.of(List.of(), Map.of(), NOW, Map.of("world", r.withActive(true))));
        org.bukkit.event.block.BlockBreakEvent on = new org.bukkit.event.block.BlockBreakEvent(b, p);
        stages.fire(on);
        assertTrue(on.isCancelled());
    }

    // ---- review findings 2026-11-28 -------------------------------------------------------------------------------

    @Test void aPublicListIsAlwaysADenyListSoItNeverReachesPastAnAreasDeny() {
        PublicRegion r = PublicRegion.empty("world").withActive(true).withList(ListRule.BLOCK_PLACE, new ListRule.Value(true, List.of("TORCH")))
                .withList(ListRule.SPAWN_TYPES, new ListRule.Value(true, List.of("ZOMBIE")));
        assertFalse(r.list(ListRule.BLOCK_PLACE).allow(), "stored as a deny list");
        Guard g = guard(List.of(Fakes.spawn()), Map.of(), Map.of("world", r));
        Player p = Fakes.player(0, 64, 0);
        g.view(p.getUniqueId(), PlayerView.NONE);
        assertNotEquals(Boolean.FALSE, g.list(p, ListRule.BLOCK_PLACE, "TORCH", Fakes.WORLD, 0, 64, 0), "never 'explicitly allowed' inside the spawn");
        assertTrue(g.denied(p, Flag.BUILD, Fakes.WORLD, 0, 64, 0), "the spawn's build deny still decides");
        assertNotEquals(Boolean.FALSE, g.list(null, ListRule.SPAWN_TYPES, "ZOMBIE", Fakes.WORLD, 0, 64, 0));
    }

    @Test void switchingOnNeedsTheNodeOfEverythingThatWillAct() {
        Map<String, PublicRegion> prepared = Map.of("world", region("world", false, Flag.INVINCIBLE, FlagState.ALLOW));
        Map<String, PublicRegion> on = Map.of("world", prepared.get("world").withActive(true));
        Player lead = SetRightsTest.bukkit(false, SetRightsTest.set(SetRights.Edit.PUBLIC.node(), true));
        assertEquals(SetRights.node(Flag.INVINCIBLE), SetRights.checkPublic(lead, prepared, on).node(), "invincible is admin-grade: he may not make it act");
        assertNull(SetRights.checkPublic(SetRightsTest.bukkit(true, Map.of()), prepared, on));
        assertNull(SetRights.checkPublic(lead, on, prepared), "switching off needs only the public node");
        assertFalse(SetRights.parents().get(SetRights.EDIT_ALL).contains(SetRights.Edit.PUBLIC.node()), "area.edit.all gives no world-wide rule");
        assertTrue(SetRights.parents().get(SetRights.ADMIN_CATEGORY).contains(SetRights.Edit.PUBLIC.node()));
    }

    @Test void chatReceiveIsAskedAboutAndToolsIgnoreThePublicBlockLists() {
        assertTrue(region("world", false, Flag.CHAT_RECEIVE, FlagState.DENY).blocking().contains("chat-receive"));
        Map<UUID, Player> online = new HashMap<>();
        Guard g = new Guard(() -> true, (w, x, y, z, k) -> false);
        ProtectEditGuard edits = new ProtectEditGuard(g, online::get, RegionService.get(), "VystormProtect");
        Plugin tool = mock(Plugin.class);
        when(tool.getName()).thenReturn("VystormBuild");
        Player p = Fakes.player(0, 64, 0);
        online.put(p.getUniqueId(), p);
        PublicRegion bedrock = PublicRegion.empty("world").withActive(true).withList(ListRule.BLOCK_BREAK, new ListRule.Value(false, List.of("BEDROCK")));
        g.index(AreaIndex.of(List.of(), Map.of(), NOW, Map.of("world", bedrock)));
        assertInstanceOf(EditVerdict.Allow.class, edits.ask(new EditAsk(tool, p.getUniqueId(), Fakes.WORLD, 40, 40, 0, 100)),
                "one listed block must not refuse every edit in the world");
        assertEquals(Boolean.TRUE, g.list(p, ListRule.BLOCK_BREAK, "BEDROCK", Fakes.WORLD, 640, 64, 640), "by hand the list applies");
    }

    @Test void theAreaNameOfThePublicRegionCannotMeetARealArea() {
        assertFalse(Area.validName(PublicRegion.NAME));
        assertFalse(Area.validName(ProtectPanels.PUBLIC_KEY), "the menu key is no area name either");
        Area wide = PublicRegion.empty("world").area();
        assertTrue(wide.wide());
        assertTrue(wide.contains(29_999_999, 2000, -29_999_999) && wide.contains(-29_999_999, -2000, 29_999_999), "it holds every block of its world");
        assertFalse(Fakes.spawn().wide());
    }
}
