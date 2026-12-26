package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.bukkit.command.Command;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.junit.jupiter.api.Test;

/** A blocked command is blocked under every name the server knows it by; the chat filter reads no locations. */
class CommandAliasesTest {
    private static Command command(String name, String... aliases) {
        Command c = mock(Command.class);
        when(c.getName()).thenReturn(name);
        when(c.getLabel()).thenReturn(name);
        when(c.getAliases()).thenReturn(List.of(aliases));
        return c;
    }

    private static boolean refused(PlayerRules rules, Player p, String line) {
        PlayerCommandPreprocessEvent e = new PlayerCommandPreprocessEvent(p, line, new HashSet<>());
        rules.command(e);
        return e.isCancelled();
    }

    @Test void givenTpBlocked_whenTypedAsAliasOrNamespacedOrVanillaLongForm_thenRefusedEverywhere() {
        Area area = Fakes.spawn().withList(ListRule.COMMANDS_BLOCKED, new ListRule.Value(false, List.of("tp")));
        PlayerRules.Host host = mock(PlayerRules.Host.class);
        when(host.guard()).thenReturn(Fakes.guard(List.of(area), null, null));
        Command essentialsTp = command("tp", "tele", "teleport", "etp");
        when(host.command("teleport")).thenReturn(essentialsTp);
        when(host.command("essentials:tele")).thenReturn(essentialsTp);
        Command spawn = command("spawn"), vanillaTeleport = command("teleport");
        when(host.command("spawn")).thenReturn(spawn);
        PlayerRules rules = new PlayerRules(host);
        Player p = Fakes.player(0, 64, 0);

        assertTrue(refused(rules, p, "/tp Bob"));
        assertTrue(refused(rules, p, "/teleport Bob"), "alias of the blocked command");
        assertTrue(refused(rules, p, "/essentials:tele Bob"), "namespaced alias");
        assertFalse(refused(rules, p, "/spawn"));

        // without Essentials: vanilla's teleport and its short form tp are two commands on the server
        when(host.command("teleport")).thenReturn(vanillaTeleport);
        assertTrue(refused(rules, p, "/minecraft:teleport Bob"));
        assertTrue(refused(rules, p, "/teleport Bob"));
        assertFalse(refused(rules, Fakes.player(400, 64, 400), "/teleport Bob"), "outside the area");
    }

    @Test void givenAnAllowList_whenTheAllowedCommandIsTypedByAnAlias_thenItWorks() {
        Area area = Fakes.spawn().withList(ListRule.COMMANDS_ALLOWED, new ListRule.Value(false, List.of("home")));
        PlayerRules.Host host = mock(PlayerRules.Host.class);
        when(host.guard()).thenReturn(Fakes.guard(List.of(area), null, null));
        Command home = command("home", "homes", "ehome");
        when(host.command("homes")).thenReturn(home);
        PlayerRules rules = new PlayerRules(host);
        Player p = Fakes.player(0, 64, 0);
        assertFalse(refused(rules, p, "/homes"));
        assertTrue(refused(rules, p, "/warp shop"));
        assertFalse(refused(rules, p, "/vprotect"), "the menu always works");
    }

    @Test void commandNamesCoverLabelAliasesAndVanillaShortForms() {
        assertEquals(Set.of("tele", "tp", "teleport", "etp"), PlayerRules.commandNames("tele", command("tp", "tele", "teleport", "etp")));
        assertEquals(Set.of("xp", "experience"), PlayerRules.commandNames("xp", null));
        assertEquals(Set.of("w", "msg", "tell"), PlayerRules.commandNames("w", command("w")));
    }

    @Test void givenChatReceiveDenied_whenSomebodyChats_thenRemembredSpotsDecideWithoutReadingLocations() {
        Area area = Fakes.spawn().withFlag(Flag.CHAT_RECEIVE, FlagState.DENY);
        PlayerRules.Host host = mock(PlayerRules.Host.class);
        when(host.guard()).thenReturn(Fakes.guard(List.of(area), null, null));
        PlayerRules rules = new PlayerRules(host);
        Player sender = Fakes.player(400, 64, 400), inside = Fakes.player(0, 64, 0), outside = Fakes.player(300, 64, 300), unseen = Fakes.player(1, 64, 1);
        for (Player p : List.of(sender, inside, outside)) rules.remember(p, p.getLocation());
        for (Player p : List.of(sender, inside, outside, unseen)) clearInvocations(p);
        Set<Player> recipients = new HashSet<>(List.of(sender, inside, outside, unseen));
        AsyncPlayerChatEvent chat = new AsyncPlayerChatEvent(true, sender, "hi", recipients);
        rules.chat(chat);
        assertFalse(chat.isCancelled());
        assertEquals(Set.of(sender, outside, unseen), chat.getRecipients(), "inside the area nobody hears; a player not noted yet keeps hearing");
        for (Player p : List.of(sender, inside, outside, unseen)) verify(p, never()).getLocation();
    }
}
