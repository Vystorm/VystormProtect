package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ChestPageTest {
    @Test void separateListsRememberTheirPageAndClampAfterRemoval() {
        var state = new MenuState();
        var id = UUID.randomUUID();
        var page = state.chestPage(id, "members/spawn");
        var names = List.of("Alice", "Ana", "Charles");
        page.index = 1;
        assertEquals(List.of("Charles"), page.slice(names, 2, n -> n));
        assertEquals(1, state.chestPage(id, "members/spawn").index);
        assertEquals(0, state.chestPage(id, "areas").index);
        assertEquals(List.of("Alice", "Ana"), page.slice(names.subList(0, 2), 2, n -> n));
        page.search("AN");
        assertEquals(List.of("Ana"), page.slice(names, 2, n -> n));
        state.forget(id);
        assertEquals("", state.chestPage(id, "members/spawn").search);
    }

    @Test void laterPeoplePagesKeepTheirMemberAndGroupTargets() {
        Area area = Fakes.spawn();
        for (int i = 0; i < 21; i++) area = area.withMember(new Member(new UUID(0, i), "player" + (100 + i), Member.Role.BUILDER));
        List<String> globals = java.util.stream.IntStream.range(0, 12).mapToObj(i -> "group" + i).toList();
        var people = new ChestPage();
        var groups = new ChestPage();
        people.index = groups.index = 1;
        var tiles = AreaChest.areaLayout(MenuState.Page.PEOPLE, area, Flag.Group.BUILDING, true, true, List.of(), globals,
                false, null, people, groups);
        assertEquals(new UUID(0, 18), tiles.stream().filter(s -> s.index() == 0).findFirst().orElseThrow().member());
        assertTrue(tiles.stream().anyMatch(s -> s.action().equals("global-group") && s.key().equals("group11")));
        groups.search("group11");
        people.search("PLAYER120");
        tiles = AreaChest.areaLayout(MenuState.Page.PEOPLE, area, Flag.Group.BUILDING, true, true, List.of(), globals,
                false, null, people, groups);
        assertEquals(List.of(new UUID(0, 20)), tiles.stream().filter(s -> s.action().equals("member")).map(AreaChest.Slot::member).toList());
        assertEquals(List.of("group11"), tiles.stream().filter(s -> s.action().equals("global-group")).map(AreaChest.Slot::key).toList());
    }

    @Test void savedChoicesSurviveProtectionBeingOff() {
        var switches = Feature.Switches.without(Feature.PROTECTION, Feature.BORDER);
        assertTrue(switches.saved(Feature.MESSAGES));
        assertFalse(switches.on(Feature.MESSAGES));
        assertFalse(switches.saved(Feature.BORDER));
    }
}
