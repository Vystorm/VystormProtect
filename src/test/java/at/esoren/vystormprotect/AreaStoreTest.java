package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class AreaStoreTest {
    @TempDir Path dir;

    /** Core's YAML part (0.91.0): names the position of a YAML error. */
    private final Vystorm.vystorm_core.config.YamlFilesInterface yaml = org.mockito.Mockito.spy(new Vystorm.vystorm_core.config.YamlFilesInterface() {});

    private AreaStore store() { return new AreaStore(dir.resolve("areas.yml"), AtomicFilesInterface.DEFAULT::write, yaml); }

    private static Area sample() {
        return Fakes.spawn().withShape(Shape.SQUARE).withHeight(40, 90).withPriority(1200).withDifficulty("peaceful-zone")
                .withYieldTo(List.of("estate", "city")).withFlag(Flag.PVP, FlagState.INHERIT).withFlag(Flag.HUNGER, FlagState.DENY);
    }

    @Test void aMissingFileIsEmptyAndWritable() throws Exception {
        AreaStore s = store();
        assertEquals(List.of(), s.load().areas());
        s.save(List.of(sample()));
        assertTrue(Files.isRegularFile(dir.resolve("areas.yml")));
    }

    @Test void everyFieldSurvivesARoundTrip() throws Exception {
        AreaStore s = store();
        s.load();
        Area a = sample(), b = AreaTest.circle("market", -40, 77, 12).withKind("safe");
        s.save(List.of(a, b));
        AreaStore.Loaded back = store().load();
        assertEquals(List.of(), back.problems());
        assertEquals(2, back.areas().size());
        Area a2 = back.areas().stream().filter(x -> x.name().equals("spawn")).findFirst().orElseThrow();
        assertEquals(a, a2);
        assertEquals(FlagState.INHERIT, a2.state(Flag.PVP));
        assertEquals(FlagState.DENY, a2.state(Flag.HUNGER));
        assertTrue(Files.readString(dir.resolve("areas.yml")).contains("version: " + AreaStore.VERSION));
    }

    @Test void aBrokenFileIsNeverOverwritten() throws Exception {
        Path file = dir.resolve("areas.yml");
        Files.writeString(file, "version: 1\nareas:\n  spawn: [unclosed\n");
        AreaStore s = store();
        AreaStore.Loaded loaded = s.load();
        assertEquals(1, loaded.problems().size());
        assertTrue(loaded.problems().getFirst().matches("areas\\.yml has a YAML error at line \\d+, column \\d+: .+"), loaded.problems().getFirst());
        org.mockito.Mockito.verify(yaml).problemInText("version: 1\nareas:\n  spawn: [unclosed\n");
        assertThrows(AreaStore.Refused.class, () -> s.save(List.of(sample())));
        assertEquals("version: 1\nareas:\n  spawn: [unclosed\n", Files.readString(file), "byte for byte unchanged");
    }

    @Test void aNewerVersionIsNotOverwritten() throws Exception {
        Path file = dir.resolve("areas.yml");
        // 0.7.0 reads up to version 5 (a file with public regions); 6 is newer
        Files.writeString(file, "version: " + (AreaStore.PUBLIC_VERSION + 1) + "\nareas: {}\n");
        AreaStore s = store();
        assertFalse(s.load().problems().isEmpty());
        assertThrows(AreaStore.Refused.class, () -> s.save(List.of()));
    }

    @Test void aHandEditSinceTheLastReadIsNotOverwritten() throws Exception {
        AreaStore s = store();
        s.load();
        s.save(List.of(sample()));
        Path file = dir.resolve("areas.yml");
        String edited = Files.readString(file).replace("radius: 10", "radius: 20");
        Files.writeString(file, edited);
        AreaStore.Refused refused = assertThrows(AreaStore.Refused.class, () -> s.save(List.of()));
        assertTrue(refused.getMessage().contains("changed by hand"));
        assertEquals(edited, Files.readString(file));
        assertEquals(20, s.load().areas().getFirst().radius(), "after a reload the edit is used");
        s.save(List.of());
    }

    @Test void unreadableEntriesBlockWritesAndAreNamed() throws Exception {
        Path file = dir.resolve("areas.yml");
        Files.writeString(file, String.join("\n", "version: 1", "areas:",
                "  good: {world: world, shape: circle, x: 0, z: 0, radius: 5, kind: safe}",
                "  typo: {world: world, shape: circle, x: 0, z: 0, radius: 5, kind: safe, flags: {buidl: deny}}",
                "  Bad: {world: world, x: 0, z: 0, radius: 5}",
                "  huge: {world: world, x: 0, z: 0, radius: 99999}", ""), StandardCharsets.UTF_8);
        AreaStore s = store();
        AreaStore.Loaded loaded = s.load();
        assertEquals(List.of("good"), loaded.areas().stream().map(Area::name).toList());
        assertEquals(3, loaded.problems().size(), loaded.problems().toString());
        assertTrue(loaded.problems().stream().anyMatch(p -> p.contains("buidl")));
        assertThrows(AreaStore.Refused.class, () -> s.save(loaded.areas()));
    }

    @Test void anUnchangedSetWritesNothing() throws Exception {
        AreaStore s = store();
        s.load();
        s.save(List.of(sample()));
        Path file = dir.resolve("areas.yml");
        long before = Files.getLastModifiedTime(file).toMillis();
        Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(before - 10_000));
        s.save(List.of(sample()));
        assertEquals(before - 10_000, Files.getLastModifiedTime(file).toMillis());
    }
}
