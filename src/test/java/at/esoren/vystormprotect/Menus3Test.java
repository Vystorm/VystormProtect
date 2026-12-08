package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.commands.CommandRegistration;
import Vystorm.vystorm_core.commands.CommandTesting;
import Vystorm.vystorm_core.panel.PanelTesting;
import com.google.gson.JsonObject;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** 0.3.0 in the one menu (subjects, values and lists, groups) and on the console. */
class Menus3Test {
    private ProtectPlugin plugin(List<Area> areas, Map<String, Group> groups) {
        var lang = Fakes.lang();
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        when(plugin.lang()).thenReturn(lang);
        when(plugin.areas()).thenReturn(areas);
        when(plugin.groups()).thenReturn(groups);
        when(plugin.names()).thenReturn(areas.stream().map(Area::name).toList());
        when(plugin.area(anyString())).thenAnswer(i -> areas.stream().filter(a -> a.name().equals(i.getArgument(0))).findFirst().orElse(null));
        when(plugin.guard()).thenReturn(Fakes.guard(areas, null, null));
        when(plugin.maxRadius()).thenReturn(Area.MAX_RADIUS);
        when(plugin.on(any())).thenReturn(true);
        when(plugin.isEnabled()).thenReturn(true);
        return plugin;
    }

    private static Player admin() { return Fakes.player(0, 64, 0, ProtectPlugin.ADMIN, ProtectPlugin.BYPASS); }

    @Test void theFlagsTabShowsTheChosenSubject() {
        UUID bob = UUID.randomUUID();
        Group staff = new Group("staff", 5, "group.staff", Map.of(), Map.of(Flag.BUILD, FlagState.ALLOW), false);
        Area spawn = Fakes.spawn().withMember(new Member(bob, "Bob", Member.Role.BUILDER)).withAttached(List.of("staff"))
                .withSubjectFlag(Subject.NON_MEMBERS, Flag.ENTRY, FlagState.DENY).withGroup(Group.create("shop", "visitor"));
        ProtectPlugin plugin = plugin(List.of(spawn), Map.of("staff", staff));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        panels.state().select(viewer.getUniqueId(), "spawn");
        JsonObject doc = PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
        String subjects = PanelTesting.find(doc, "subject").toString();
        for (String s : List.of("everyone", "members", "non-members", "g.builder", "g.manager", "g.shop", "w.staff", "p." + bob))
            assertTrue(subjects.contains("\"" + s + "\""), s + " in " + subjects);
        assertEquals("allow", PanelTesting.find(doc, "flag.entry").get("value").getAsString(), "everyone: the spawn preset");
        panels.state().subject(viewer.getUniqueId(), Subject.NON_MEMBERS);
        doc = PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
        assertEquals("deny", PanelTesting.find(doc, "flag.entry").get("value").getAsString(), "non-members");
        panels.state().subject(viewer.getUniqueId(), Subject.global("staff"));
        doc = PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
        assertEquals("allow", PanelTesting.find(doc, "flag.build").get("value").getAsString(), "the global group's right");
        panels.state().subject(viewer.getUniqueId(), Subject.EVERYONE);
        panels.state().filter(viewer.getUniqueId(), "chat");
        doc = PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
        assertNotNull(PanelTesting.find(doc, "flag.chat-send"));
        assertNull(PanelTesting.find(doc, "flag.build"), "filtered out");
    }

    @Test void valuesListsAndGroupsAreInTheSameMenu() {
        Area spawn = Fakes.spawn().withList(ListRule.COMMANDS_BLOCKED, new ListRule.Value(false, List.of("home"))).withValue(Rule.HEAL_AMOUNT, "2");
        ProtectPlugin plugin = plugin(List.of(spawn), Map.of("staff", Group.create("staff", "builder")));
        ProtectPanels panels = new ProtectPanels(plugin, null);
        Player viewer = admin();
        JsonObject doc = PanelTesting.render(panels.spec(plugin.lang()), viewer, null);
        List<String> ids = PanelTesting.ids(doc);
        for (Rule r : Rule.values()) assertTrue(ids.contains("rule." + r.key), r.key);
        for (ListRule r : ListRule.values()) assertTrue(ids.contains("add." + r.key), r.key);
        assertTrue(ids.contains("mode.block-place") && !ids.contains("mode.effects"), "only block lists have a mode");
        assertTrue(ids.contains("rm.commands-blocked.home"));
        assertEquals("2", PanelTesting.find(doc, "rule.heal-amount").get("value").getAsString());
        for (String id : List.of("gprio:builder", "gperm:manager", "gpreset:builder", "gadd:builder", "gnew", "attach:staff",
                "gg-new", "ggprio:staff", "ggperm:staff", "ggadd:staff", "ggdel:staff", "areas/spawn/add"))
            assertTrue(ids.contains(id), id + " in " + ids);
        assertFalse(ids.contains("gdel:builder"), "built-in groups cannot be deleted");
    }

    @Test void theChestHasTheSamePlaces() {
        Area a = Fakes.spawn().withGroup(Group.create("shop", "visitor"));
        Set<String> actions = new HashSet<>();
        for (MenuState.Page page : MenuState.Page.values())
            for (AreaChest.Slot s : AreaChest.areaLayout(page, a, Flag.Group.MOVEMENT, true, true, List.of(), List.of("staff"))) actions.add(s.action());
        assertTrue(actions.containsAll(List.of("subject", "rule", "list-rule", "own-group", "global-group", "group-new", "page.rules")), actions.toString());
        Set<Integer> slots = new HashSet<>();
        for (AreaChest.Slot s : AreaChest.areaLayout(MenuState.Page.RULES, a, Flag.Group.BUILDING, true, true, List.of(), List.of()))
            assertTrue(slots.add(s.index()), "slot twice " + s.index());
        for (Flag.Group g : Flag.Group.values()) assertTrue(g.flags().size() <= 27, g.key());
    }

    @Test void theConsoleReachesGroupsValuesListsAndSubjects() {
        ProtectPlugin plugin = mock(ProtectPlugin.class);
        var lang = Fakes.lang();
        when(plugin.lang()).thenReturn(lang);
        when(plugin.names()).thenReturn(List.of("spawn"));
        when(plugin.on(any())).thenReturn(true);
        Plugin owner = mock(Plugin.class);
        when(owner.isEnabled()).thenReturn(true);
        when(owner.getName()).thenReturn("VystormProtect");
        CommandRegistration r = CommandTesting.detached(owner, lang, ProtectCommands.spec(plugin));
        ConsoleCommandSender c = mock(ConsoleCommandSender.class);
        when(c.hasPermission(anyString())).thenReturn(true);
        r.execute(c, "protect", new String[]{"flag", "spawn", "entry", "deny", "-s", "non-members"});
        verify(plugin).flag(c, "spawn", "entry", "deny", "-s", "non-members");
        r.execute(c, "protect", new String[]{"group", "staff", "create", "builder"});
        verify(plugin).group(c, "staff", "create", "builder", null);
        r.execute(c, "protect", new String[]{"group", "staff", "attach", "spawn"});
        verify(plugin).group(c, "staff", "attach", "spawn", null);
        r.execute(c, "protect", new String[]{"value", "spawn", "greeting", "Welcome", "home"});
        verify(plugin).value(c, "spawn", "greeting", "Welcome home");
        r.execute(c, "protect", new String[]{"lists", "spawn", "block-break", "add", "stone"});
        verify(plugin).list(c, "spawn", "block-break", "add", "stone");
    }
}
