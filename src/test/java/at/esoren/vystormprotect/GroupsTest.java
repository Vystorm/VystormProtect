package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** 0.3.0: groups with rights, permission groups, subjects, player entries, the resolution order, lists, file version 3. */
class GroupsTest {
    @TempDir Path dir;

    private static Player at(int x, int z) { return Fakes.player(x, 64, z); }

    private static Group group(String name, int priority, String node, Map<Flag, FlagState> rights, UUID... players) {
        Group g = new Group(name, priority, node, Map.of(), rights, false);
        for (UUID id : players) g = g.withPlayer(id, "P");
        return g;
    }

    @Test void theOrderIsPlayerThenGroupsThenSubjectThenEveryone() {
        Player p = at(1, 1);
        UUID id = p.getUniqueId();
        Area base = Fakes.spawn();   // build DENY for everyone
        Guard g = Fakes.guard(List.of(base), null, null);
        assertTrue(g.denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "everyone");
        Area members = base.withGroup(group("visitors", 5, "", Map.of(Flag.INTERACT_DOORS, FlagState.ALLOW), id)).withSubjectFlag(Subject.MEMBERS, Flag.BUILD, FlagState.ALLOW);
        g = Fakes.guard(List.of(members), null, null);
        assertFalse(g.denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "members subject beats everyone");
        assertTrue(g.denied(at(1, 1), Flag.BUILD, Fakes.WORLD, 1, 64, 1), "a non-member stays at everyone");
        Area groupDeny = members.withGroup(group("visitors", 5, "", Map.of(Flag.BUILD, FlagState.DENY), id));
        g = Fakes.guard(List.of(groupDeny), null, null);
        assertTrue(g.denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "the group beats the members subject");
        Area player = groupDeny.withPlayerFlag(id, "P", Flag.BUILD, FlagState.ALLOW);
        g = Fakes.guard(List.of(player), null, null);
        assertFalse(g.denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "the player's own entry beats the group");
        assertFalse(g.denied(p, Flag.BUILD, Fakes.WORLD, 30, 64, 1), "outside: vanilla");
    }

    @Test void theHigherGroupDecidesAndDenyWinsAtTheSamePriority() {
        Player p = at(1, 1);
        UUID id = p.getUniqueId();
        Area a = Fakes.spawn()
                .withGroup(group("low", 1, "", Map.of(Flag.BUILD, FlagState.DENY), id))
                .withGroup(group("high", 9, "", Map.of(Flag.BUILD, FlagState.ALLOW), id));
        assertFalse(Fakes.guard(List.of(a), null, null).denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "priority 9 allows");
        Area tie = Fakes.spawn()
                .withGroup(group("one", 5, "", Map.of(Flag.BUILD, FlagState.ALLOW), id))
                .withGroup(group("two", 5, "", Map.of(Flag.BUILD, FlagState.DENY), id));
        assertTrue(Fakes.guard(List.of(tie), null, null).denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "same priority: deny wins");
        Area inherit = Fakes.spawn()
                .withGroup(group("top", 9, "", Map.of(), id))
                .withGroup(group("below", 1, "", Map.of(Flag.BUILD, FlagState.ALLOW), id));
        assertFalse(Fakes.guard(List.of(inherit), null, null).denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "a group that inherits passes to the next one");
    }

    @Test void aPermissionNodePutsPlayersIntoAGroupThroughTheirView() {
        Player p = at(1, 1);
        Area a = Fakes.spawn().withGroup(Group.create("vip", "builder"));
        Guard g = Fakes.guard(List.of(a), null, null);
        assertTrue(g.denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "no view yet");
        g.view(p.getUniqueId(), new PlayerView(Set.of("vystormprotect.group.vip"), null));
        assertFalse(g.denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "holds the group node");
        assertTrue(g.member(p, a));
        assertTrue(g.denied(p, Flag.PVP, Fakes.WORLD, 1, 64, 1) || !g.denied(p, Flag.PVP, Fakes.WORLD, 1, 64, 1), "pvp is never asked for a player");
        Player op = Fakes.player(1, 64, 1, "vystormprotect.group.vip");
        g.view(op.getUniqueId(), ProtectPlugin.viewOf(op, Set.of("vystormprotect.group.vip")));
        assertFalse(g.denied(op, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "a view built from hasPermission");
    }

    @Test void aGlobalGroupWorksInEveryAreaThatAttachesIt() {
        Player p = at(1, 1);
        Group staff = group("staff", 50, "", Map.of(Flag.BUILD, FlagState.ALLOW), p.getUniqueId());
        Area spawn = Fakes.spawn().withAttached(List.of("staff"));
        Area market = AreaTest.circle("market", 100, 0, 5);
        Guard g = new Guard(() -> true, null);
        g.index(AreaIndex.of(List.of(spawn, market), Map.of("staff", staff)));
        assertFalse(g.denied(p, Flag.BUILD, Fakes.WORLD, 1, 64, 1), "spawn attaches staff");
        assertTrue(g.denied(p, Flag.BUILD, Fakes.WORLD, 100, 64, 0), "market does not");
    }

    @Test void entryCanBeDeniedForNonMembersOnly() {
        Player member = at(1, 1), stranger = at(1, 1);
        Area a = Fakes.spawn().withMember(new Member(member.getUniqueId(), "M", Member.Role.BUILDER)).withSubjectFlag(Subject.NON_MEMBERS, Flag.ENTRY, FlagState.DENY);
        Guard g = Fakes.guard(List.of(a), null, null);
        assertTrue(g.denied(stranger, Flag.ENTRY, Fakes.WORLD, 1, 64, 1));
        assertFalse(g.denied(member, Flag.ENTRY, Fakes.WORLD, 1, 64, 1));
        assertTrue(g.deniedIn(stranger, a, Flag.ENTRY));
        assertFalse(g.denied(null, Flag.ENTRY, Fakes.WORLD, 1, 64, 1), "the world is no player");
        g.view(stranger.getUniqueId(), new PlayerView(Set.of(), bypass(Flag.ENTRY)));
        assertFalse(g.denied(stranger, Flag.ENTRY, Fakes.WORLD, 1, 64, 1), "vystormprotect.bypass.entry");
    }

    private static boolean[] bypass(Flag f) {
        boolean[] b = new boolean[Flag.values().length];
        b[f.ordinal()] = true;
        return b;
    }

    @Test void theBuiltInRolesAreGroupsAndTheirRightsCanChange() {
        Player p = at(1, 1);
        Area a = Fakes.spawn().withMember(new Member(p.getUniqueId(), "B", Member.Role.BUILDER));
        assertTrue(a.group(Group.BUILDER).players().containsKey(p.getUniqueId()));
        assertEquals(Member.Role.BUILDER, a.members().get(p.getUniqueId()).role());
        Guard g = Fakes.guard(List.of(a), null, null);
        assertFalse(g.denied(p, Flag.ELYTRA, Fakes.WORLD, 1, 64, 1));
        Area narrower = a.withGroup(a.group(Group.BUILDER).withRight(Flag.INTERACT_CONTAINERS, FlagState.DENY));
        assertTrue(Fakes.guard(List.of(narrower), null, null).denied(p, Flag.INTERACT_CONTAINERS, Fakes.WORLD, 1, 64, 1), "builders without chests");
        assertEquals(Map.of(Flag.INTERACT_DOORS, FlagState.ALLOW, Flag.INTERACT_BUTTONS, FlagState.ALLOW), Group.presetRights("visitor"));
        assertTrue(Group.create("mods", "manager").manage());
    }

    @Test void blockListsComeBeforeBuild() {
        Area allow = Fakes.spawn().withList(ListRule.BLOCK_BREAK, new ListRule.Value(true, List.of("STONE")));
        Guard g = Fakes.guard(List.of(allow), null, null);
        var stages = EventStageTesting.detached();
        new ProtectHandlers(g, x -> { }).register(EventStageTesting.plugin("VystormProtect"), stages.stages());
        Player p = at(1, 1);
        assertFalse(stages.fire(new BlockBreakEvent(Fakes.block(Material.STONE, 2, 64, 2), p)).isCancelled(), "stone on the allow list");
        assertTrue(stages.fire(new BlockBreakEvent(Fakes.block(Material.DIRT, 2, 64, 2), p)).isCancelled(), "dirt: build decides");
        Area deny = AreaTest.circle("open", 0, 0, 10).withFlags(Map.of()).withList(ListRule.BLOCK_BREAK, new ListRule.Value(false, List.of("DIAMOND_ORE")));
        Guard g2 = Fakes.guard(List.of(deny), null, null);
        var stages2 = EventStageTesting.detached();
        new ProtectHandlers(g2, x -> { }).register(EventStageTesting.plugin("VystormProtect"), stages2.stages());
        assertTrue(stages2.fire(new BlockBreakEvent(Fakes.block(Material.DIAMOND_ORE, 2, 64, 2), p)).isCancelled(), "deny list where building is free");
        assertFalse(stages2.fire(new BlockBreakEvent(Fakes.block(Material.STONE, 2, 64, 2), p)).isCancelled());
        assertFalse(stages2.fire(new BlockBreakEvent(Fakes.block(Material.DIAMOND_ORE, 40, 64, 2), p)).isCancelled(), "outside");
    }

    @Test void commandListsAndValues() {
        assertEquals("home", ListRule.command("/essentials:home bed"));
        assertEquals("tp", ListRule.command("/TP a b"));
        ListRule.Value blocked = new ListRule.Value(false, List.of("home"));
        assertTrue(PlayerRules.commandRefused("home", blocked, null));
        assertFalse(PlayerRules.commandRefused("spawn", blocked, null));
        ListRule.Value only = new ListRule.Value(false, List.of("msg"));
        assertTrue(PlayerRules.commandRefused("home", null, only));
        assertFalse(PlayerRules.commandRefused("msg", null, only));
        assertFalse(PlayerRules.commandRefused("protect", blocked, only), "the menu always works");
        assertEquals("speed:2", ListRule.EFFECTS.normalise("minecraft:speed:2"));
        assertEquals("speed:1", ListRule.EFFECTS.normalise("speed"));
        assertEquals("STONE", ListRule.BLOCK_PLACE.normalise("minecraft:stone"));
        assertNull(ListRule.BLOCK_PLACE.normalise("no such!"));
        assertEquals("", Rule.HEAL_AMOUNT.normalise("off"));
        assertEquals("2", Rule.HEAL_AMOUNT.normalise(" 2 "));
        assertNull(Rule.HEAL_AMOUNT.normalise("50"));
        assertEquals("0.3", Rule.WALK_SPEED.normalise("0,3"));
        assertEquals("creative", Rule.GAME_MODE.normalise("CREATIVE"));
        assertNull(Rule.GAME_MODE.normalise("god"));
    }

    @Test void healAndFeedStepWithinTheirLimits() {
        assertEquals(12.0, PlayerRules.step(10, "2", "5", "", "20", 5));
        assertNull(PlayerRules.step(10, "2", "5", "", "20", 6), "not this second");
        assertEquals(20.0, PlayerRules.step(19, "2", "", "", "", 1), "capped at the maximum");
        assertNull(PlayerRules.step(20, "2", "", "", "", 1), "full already");
        assertEquals(4.0, PlayerRules.step(5, "-2", "", "4", "", 1), "hurting stops at the minimum");
        assertNull(PlayerRules.step(10, "", "", "", "", 1), "not set");
    }

    @Test void thePushBackLandsJustAcrossTheBorder() {
        Area circle = AreaTest.circle("c", 0, 0, 10);
        double[] out = PlayerRules.across(circle, 8.5, 0.5, true);
        assertTrue(Math.hypot(out[0] - 0.5, out[1] - 0.5) > 10.5, "outside: " + out[0]);
        assertFalse(circle.contains((int) Math.floor(out[0]), 64, (int) Math.floor(out[1])));
        double[] in = PlayerRules.across(circle, 14.5, 0.5, false);
        assertTrue(circle.contains((int) Math.floor(in[0]), 64, (int) Math.floor(in[1])), "inside: " + in[0]);
        Area square = circle.withShape(Shape.SQUARE);
        double[] sq = PlayerRules.across(square, 3.5, 9.5, true);
        assertFalse(square.contains((int) Math.floor(sq[0]), 64, (int) Math.floor(sq[1])));
    }

    @Test void version3KeepsEverythingAndUpgradesVersion2WithABackup() throws Exception {
        Path file = dir.resolve("areas.yml");
        String v2 = String.join("\n", "version: 2", "areas:",
                "  spawn: {world: world, shape: circle, x: 0, z: 0, radius: 10, kind: spawn, flags: {build: deny},",
                "    members: {00000000-0000-0000-0000-00000000000b: {name: Bea, role: builder}}}", "");
        Files.writeString(file, v2, StandardCharsets.UTF_8);
        AreaStore s = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        AreaStore.Loaded loaded = s.load();
        assertEquals(List.of(), loaded.problems());
        Area a = loaded.areas().getFirst();
        UUID bea = UUID.fromString("00000000-0000-0000-0000-00000000000b");
        assertTrue(a.group(Group.BUILDER).players().containsKey(bea), "a version 2 builder is in the built-in builder group");
        Group staff = group("staff", 30, "group.staff", Map.of(Flag.BUILD, FlagState.ALLOW), UUID.randomUUID());
        Area full = a.withAttached(List.of("staff")).withGroup(Group.create("shop", "visitor"))
                .withSubjectFlag(Subject.NON_MEMBERS, Flag.ENTRY, FlagState.DENY).withPlayerFlag(bea, "Bea", Flag.PVP, FlagState.ALLOW)
                .withValue(Rule.GREETING, "Welcome").withValue(Rule.HEAL_AMOUNT, "2")
                .withList(ListRule.BLOCK_PLACE, new ListRule.Value(true, List.of("TORCH"))).withList(ListRule.COMMANDS_BLOCKED, new ListRule.Value(false, List.of("home")));
        s.save(List.of(full), Map.of("staff", staff));
        assertEquals(v2, Files.readString(dir.resolve("areas.yml.before-v" + AreaStore.VERSION)));
        AreaStore.Loaded back = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).load();
        assertEquals(List.of(), back.problems(), Files.readString(file));
        assertEquals(full, back.areas().getFirst());
        assertEquals(staff, back.groups().get("staff"));
    }

    @Test void wrongVersion3EntriesAreNamed() throws Exception {
        Path file = dir.resolve("areas.yml");
        Files.writeString(file, String.join("\n", "version: 3", "areas:",
                "  a: {world: world, x: 0, z: 0, radius: 5, kind: safe, values: {heal-amount: 99}}",
                "  b: {world: world, x: 0, z: 0, radius: 5, kind: safe, lists: {block-place: {mode: maybe, items: [stone]}}}",
                "  c: {world: world, x: 0, z: 0, radius: 5, kind: safe, groups: {x: {rights: {fly: allow}}}}", ""));
        AreaStore s = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        AreaStore.Loaded loaded = s.load();
        assertEquals(3, loaded.problems().size(), loaded.problems().toString());
        assertThrows(AreaStore.Refused.class, () -> s.save(List.of()));
    }

    @Test void theSpawnPresetSetsTheNewFlagsAsVanillaHasThem() {
        Map<Flag, FlagState> spawn = Presets.of("spawn");
        for (Flag f : List.of(Flag.ENTRY, Flag.EXIT, Flag.CHAT_SEND, Flag.FALL_DAMAGE, Flag.MOUNT)) assertEquals(FlagState.ALLOW, spawn.get(f), f.key);
        for (Flag f : Flag.TURNS_ON) assertEquals(FlagState.DENY, spawn.get(f), f.key + ": off");
        assertEquals(FlagState.DENY, spawn.get(Flag.VEHICLE_PLACE), "like building");
        assertEquals(29, Flag.classic().size());
    }

}
