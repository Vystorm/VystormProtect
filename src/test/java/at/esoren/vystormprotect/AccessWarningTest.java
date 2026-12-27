package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** A timed place warns its member once, about ten minutes before it ends ({@code access-left}). */
class AccessWarningTest {
    private static final long NOW = 1_800_000_000L;

    private static List<Area> areas(UUID id, long until) {
        return List.of(Fakes.spawn().withMember(new Member(id, "Alex", Member.Role.BUILDER, until)));
    }

    @Test void aPlaceEndingWithinTenMinutesWarnsOnceAndOnlyOnce() {
        UUID id = UUID.randomUUID();
        AccessWarnings warnings = new AccessWarnings();
        List<Area> all = areas(id, NOW + 3600);
        assertEquals(List.of(), warnings.due(id, all, Area::groups, NOW), "an hour left: no warning yet");
        assertEquals(List.of(), warnings.due(id, all, Area::groups, NOW + 3600 - 601));
        List<AccessWarnings.Due> due = warnings.due(id, all, Area::groups, NOW + 3600 - 600);
        assertEquals(1, due.size(), "ten minutes left: warned");
        assertEquals("spawn", due.getFirst().area().name());
        assertEquals(NOW + 3600, due.getFirst().until());
        assertEquals(List.of(), warnings.due(id, all, Area::groups, NOW + 3600 - 595), "the next 5-second check says nothing");
        assertEquals(List.of(), warnings.due(id, all, Area::groups, NOW + 3600 - 60));
    }

    @Test void aNewEndWarnsAgainAndOthersAndEndlessPlacesAreNotWarned() {
        UUID id = UUID.randomUUID(), other = UUID.randomUUID();
        AccessWarnings warnings = new AccessWarnings();
        assertEquals(1, warnings.due(id, areas(id, NOW + 300), Area::groups, NOW).size());
        assertEquals(1, warnings.due(id, areas(id, NOW + 900), Area::groups, NOW + 400).size(), "extended: a new end, a new warning");
        assertEquals(List.of(), warnings.due(other, areas(id, NOW + 300), Area::groups, NOW), "only the member is warned");
        assertEquals(List.of(), warnings.due(id, areas(id, 0), Area::groups, NOW), "0: until removed, nothing ends");
        assertEquals(List.of(), warnings.due(id, areas(id, NOW - 1), Area::groups, NOW), "already ended");
    }

    @Test void endedWarningsAreForgottenSoTheSetDoesNotGrow() {
        UUID id = UUID.randomUUID();
        AccessWarnings warnings = new AccessWarnings();
        warnings.due(id, areas(id, NOW + 300), Area::groups, NOW);
        assertEquals(1, warnings.size());
        warnings.prune(NOW + 299);
        assertEquals(1, warnings.size());
        warnings.prune(NOW + 300);
        assertEquals(0, warnings.size());
    }
}
