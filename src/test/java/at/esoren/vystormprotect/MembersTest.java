package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** People of an area: builders and managers against strangers, per flag group, and areas.yml version 2. */
class MembersTest {
    @TempDir Path dir;

    private static Player at(int x, int z) { return Fakes.player(x, 64, z); }

    @Test void buildersAreFreeOfThePlayerFlagsButNotOfTheWorldFlags() {
        Player builder = at(1, 1), stranger = at(1, 1);
        Area spawn = Fakes.spawn().withMember(new Member(builder.getUniqueId(), "Bob", Member.Role.BUILDER));
        Guard g = Fakes.guard(List.of(spawn), null, null);
        for (Flag f : Flag.values()) {
            boolean strangerDenied = g.denied(stranger, f, Fakes.WORLD, 1, 64, 1);
            boolean builderDenied = g.denied(builder, f, Fakes.WORLD, 1, 64, 1);
            assertEquals(spawn.state(f) == FlagState.DENY, strangerDenied, "stranger " + f.key);
            if (f.yields || f.player) assertFalse(builderDenied, "builder flag lifted: " + f.key);
            else assertEquals(strangerDenied, builderDenied, "world or movement flag stays: " + f.key);
        }
        assertFalse(g.denied(builder, Flag.BUILD, Fakes.WORLD, 1, 64, 1));
        assertTrue(g.denied(builder, Flag.EXPLOSIONS_BLOCKS, Fakes.WORLD, 1, 64, 1), "explosions still denied around a builder");
        assertTrue(g.denied(builder, Flag.PVP, Fakes.WORLD, 1, 64, 1), "pvp is not a builder flag");
    }

    @Test void membershipOfAnInnerAreaLiftsTheOuterSpawnOnlyThere() {
        Player shopkeeper = at(0, 0);
        Area spawn = Fakes.spawn().withRadius(50);
        Area shop = AreaTest.circle("shop", 20, 0, 4).withFlags(Presets.of("safe")).withPriority(1100)
                .withMember(new Member(shopkeeper.getUniqueId(), "Sam", Member.Role.BUILDER));
        Guard g = Fakes.guard(List.of(spawn, shop), null, null);
        assertFalse(g.denied(shopkeeper, Flag.BUILD, Fakes.WORLD, 20, 64, 0), "inside the shop");
        assertTrue(g.denied(shopkeeper, Flag.BUILD, Fakes.WORLD, 30, 64, 0), "the rest of the spawn");
        assertTrue(g.denied(at(20, 0), Flag.BUILD, Fakes.WORLD, 20, 64, 0), "a stranger in the shop");
    }

    @Test void aMemberOfALowerAreaDoesNotBeatAHigherAreaThatDenies() {
        Player p = at(0, 0);
        Area big = AreaTest.circle("big", 0, 0, 40).withFlags(Presets.of("spawn")).withPriority(100)
                .withMember(new Member(p.getUniqueId(), "P", Member.Role.MANAGER));
        Area top = AreaTest.circle("top", 0, 0, 5).withFlags(Presets.of("spawn")).withPriority(2000);
        Guard g = Fakes.guard(List.of(big, top), null, null);
        assertTrue(g.denied(p, Flag.BUILD, Fakes.WORLD, 0, 64, 0), "top decides first");
        assertFalse(g.denied(p, Flag.BUILD, Fakes.WORLD, 20, 64, 0), "only big here");
    }

    @Test void managersAreMembersWithTheMenuRight() {
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        Area x = Fakes.spawn().withMember(new Member(a, "A", Member.Role.MANAGER)).withMember(new Member(b, "B", Member.Role.BUILDER));
        assertTrue(x.managedBy(a));
        assertFalse(x.managedBy(b));
        assertTrue(x.isMember(b));
        assertFalse(x.withoutMember(b).isMember(b));
        assertEquals(Member.Role.MANAGER, x.withMember(new Member(b, "B", Member.Role.MANAGER)).members().get(b).role());
        assertEquals("other", x.withName("other").name());
        assertEquals(x.members(), x.withName("other").members());
        assertThrows(UnsupportedOperationException.class, () -> x.members().clear(), "immutable for the guard");
    }

    @Test void membersSurviveTheFileAndAVersionOneFileIsUpgradedWithABackup() throws Exception {
        Path file = dir.resolve("areas.yml");
        String v1 = String.join("\n", "version: 1", "areas:",
                "  spawn: {world: world, shape: circle, x: 0, z: 0, radius: 10, kind: spawn, flags: {build: deny}}", "");
        Files.writeString(file, v1, StandardCharsets.UTF_8);
        AreaStore s = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        AreaStore.Loaded loaded = s.load();
        assertEquals(List.of(), loaded.problems());
        UUID id = UUID.fromString("00000000-0000-0000-0000-00000000000a");
        Area changed = loaded.areas().getFirst().withMember(new Member(id, "Alex", Member.Role.MANAGER));
        s.save(List.of(changed));
        assertEquals(v1, Files.readString(dir.resolve("areas.yml.before-v" + AreaStore.VERSION)), "the old file is kept byte for byte");
        String written = Files.readString(file);
        assertTrue(written.contains("version: " + AreaStore.VERSION), written);
        assertTrue(written.contains("manager:") && written.contains("Alex"), written);
        Area back = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).load().areas().getFirst();
        assertEquals(changed, back);
        assertEquals("Alex", back.members().get(id).name());
        Files.writeString(dir.resolve("areas.yml.before-v" + AreaStore.VERSION), "kept");
        s.save(List.of(changed.withRadius(12)));
        assertEquals("kept", Files.readString(dir.resolve("areas.yml.before-v" + AreaStore.VERSION)), "the backup is written once");
    }

    @Test void wrongMemberEntriesAreNamedAndBlockWrites() throws Exception {
        Path file = dir.resolve("areas.yml");
        Files.writeString(file, String.join("\n", "version: 2", "areas:",
                "  a: {world: world, x: 0, z: 0, radius: 5, kind: safe, members: {not-a-uuid: {name: x, role: builder}}}",
                "  b: {world: world, x: 0, z: 0, radius: 5, kind: safe, members: {00000000-0000-0000-0000-000000000001: {name: y, role: boss}}}", ""));
        AreaStore s = new AreaStore(file, AtomicFilesInterface.DEFAULT::write, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        AreaStore.Loaded loaded = s.load();
        assertEquals(2, loaded.problems().size(), loaded.problems().toString());
        assertThrows(AreaStore.Refused.class, () -> s.save(List.of()));
    }
}
