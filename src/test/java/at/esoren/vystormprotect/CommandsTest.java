package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.commands.CommandRegistration;
import Vystorm.vystorm_core.commands.CommandTesting;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** /protect through Core's command tree with the real language files. */
class CommandsTest {
    private final ProtectPlugin plugin = mock(ProtectPlugin.class);

    private CommandRegistration registration() {
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("VystormProtect");
        var lang = Fakes.lang();   // outside when(): loading Fakes creates mocks of its own
        when(plugin.lang()).thenReturn(lang);
        when(plugin.names()).thenReturn(List.of("spawn", "market"));
        when(plugin.on(any())).thenReturn(true);
        return CommandTesting.detached(owner, Fakes.lang(), ProtectCommands.spec(plugin));
    }

    private static Player player(Locale locale, String... permissions) {
        Player p = Fakes.player(0, 64, 0, permissions);
        when(p.locale()).thenReturn(locale);
        return p;
    }

    private static ConsoleCommandSender console() {
        ConsoleCommandSender c = mock(ConsoleCommandSender.class);
        when(c.hasPermission(anyString())).thenReturn(true);
        return c;
    }

    @Test void subcommandsReachThePlugin() {
        CommandRegistration r = registration();
        ConsoleCommandSender c = console();
        r.execute(c, "protect", new String[]{"radius", "spawn", "20"});
        verify(plugin).radius(c, "spawn", 20);
        r.execute(c, "protect", new String[]{"flag", "spawn", "pvp", "allow"});
        verify(plugin).flag(c, "spawn", "pvp", "allow");
        r.execute(c, "protect", new String[]{"spawn"});
        verify(plugin).protectSpawn(c, 32);
        r.execute(c, "protect", new String[]{"spawn", "64"});
        verify(plugin).protectSpawn(c, 64);
        r.execute(c, "protect", new String[]{"height", "spawn", "off"});
        verify(plugin).height(c, "spawn", "off", null);
        r.execute(c, "protect", new String[]{"delete", "market", "confirm"});
        verify(plugin).delete(c, "market", true);
        r.execute(c, "vprotect", new String[]{"preset", "market", "market"});
        verify(plugin).preset(c, "market", "market");
    }

    @Test void helpUsesRunnableConsoleCommandsAndActionSpecificSyntax() {
        var c = console();
        registration().execute(c, "protect", new String[0]);
        verify(c).sendMessage("/protect group <group|area:group> right <flag> <state>");
        verify(c).sendMessage("/protect public group <group> priority <number> [world]");
        verify(c).sendMessage("/protect fixflight <player|all-online> [confirm]");
        verify(c, never()).sendMessage(startsWith("/protect create"));
        var denied = mock(ConsoleCommandSender.class);
        registration().execute(denied, "protect", new String[0]);
        verify(denied, never()).sendMessage(startsWith("/protect "));
    }

    @Test void adminsGetTheMenuOthersAreRefused() {
        CommandRegistration r = registration();
        Player admin = player(Locale.US, ProtectPlugin.ADMIN);
        r.execute(admin, "protect", new String[0]);
        verify(plugin).openMenu(admin);
        Player guest = player(Locale.US);
        r.execute(guest, "protect", new String[0]);
        verify(plugin, never()).openMenu(guest);
        r.execute(guest, "protect", new String[]{"radius", "spawn", "5"});
        verify(plugin, never()).radius(any(), anyString(), anyInt());
        doNothing().when(guest).sendMessage(any(Component.class));
    }

    @Test void staffWithOnlyBypassMayToggleIt() {
        CommandRegistration r = registration();
        Player staff = player(Locale.US, ProtectPlugin.BYPASS);
        r.execute(staff, "protect", new String[]{"bypass"});
        verify(plugin).bypass(staff);
        r.execute(staff, "protect", new String[0]);
        verify(plugin).openMenu(staff);
    }

    @Test void theConsoleGetsSuggestionsPlayersOnlyTheBypassToggle() {
        CommandRegistration r = registration();
        ConsoleCommandSender c = console();
        when(plugin.groups()).thenReturn(java.util.Map.of("staff", Group.create("staff", "builder")));
        assertEquals(List.of("staff"), r.suggest(c, "protect", new String[]{"group", "st"}));
        assertTrue(r.suggest(c, "protect", new String[]{"group", "staff", "manage", ""}).containsAll(List.of("on", "off")));
        assertEquals(List.of("allow"), r.suggest(c, "protect", new String[]{"group", "staff", "right", "pvp", "a"}));
        assertTrue(r.suggest(c, "protect", new String[]{"flag", "spawn", "pvp", "deny", ""}).containsAll(List.of("-s", "-g", "-p")));
        assertEquals(List.of("staff"), r.suggest(c, "protect", new String[]{"flag", "spawn", "pvp", "deny", "-g", "st"}));
        assertEquals(List.of("spawn"), r.suggest(c, "protect", new String[]{"info", "sp"}));
        assertTrue(r.suggest(c, "protect", new String[]{"flag", "spawn", "pv"}).contains("pvp"));
        assertTrue(r.suggest(c, "protect", new String[]{""}).containsAll(List.of("spawn", "member", "rename")), "command names stay English");
        assertEquals(List.of(), r.suggest(player(Locale.US, ProtectPlugin.ADMIN), "protect", new String[]{""}), "players learn no subcommands");
        assertEquals(List.of(), r.suggest(player(Locale.GERMANY, ProtectPlugin.ADMIN), "protect", new String[]{"info", "sp"}));
        assertEquals(List.of("bypass"), r.suggest(player(Locale.US, ProtectPlugin.ADMIN, ProtectPlugin.BYPASS), "protect", new String[]{""}),
                "staff keep the quick toggle");
    }

    @Test void aPlayerWhoTypesAnOldSubcommandStillGetsItAndOneHint() {
        CommandRegistration r = registration();
        Player admin = player(Locale.US, ProtectPlugin.ADMIN);
        java.util.List<Component> said = new java.util.ArrayList<>();
        doAnswer(i -> { said.add(i.getArgument(0)); return null; }).when(admin).sendMessage(any(Component.class));
        r.execute(admin, "protect", new String[]{"radius", "spawn", "20"});
        verify(plugin).radius(admin, "spawn", 20);
        assertTrue(said.stream().map(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText()::serialize)
                .anyMatch(t -> t.contains("/protect")), said.toString());
    }

    @Test void membersAreManagedFromTheConsole() {
        CommandRegistration r = registration();
        ConsoleCommandSender c = console();
        r.execute(c, "protect", new String[]{"member", "spawn", "add", "Alex", "manager"});
        verify(plugin).member(c, "spawn", "add", "Alex", "manager");
        r.execute(c, "protect", new String[]{"member", "spawn", "list"});
        verify(plugin).member(c, "spawn", "list", null, null);
        r.execute(c, "protect", new String[]{"member", "spawn", "remove", "Alex"});
        verify(plugin).member(c, "spawn", "remove", "Alex", null);
        r.execute(c, "protect", new String[]{"rename", "spawn", "hub"});
        verify(plugin).rename(c, "spawn", "hub");
    }

    @Test void managersOpenTheMenuWithoutTheAdminPermission() {
        CommandRegistration r = registration();
        Player manager = player(Locale.US);
        when(plugin.mayOpenMenu(manager)).thenReturn(true);
        r.execute(manager, "protect", new String[0]);
        verify(plugin).openMenu(manager);
    }
}
