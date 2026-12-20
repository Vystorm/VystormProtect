package at.esoren.vystormprotect;

import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.IntFunction;
import java.util.function.UnaryOperator;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

/**
 * The chest fallback of the one menu, for players who get no screen. The same places as the screen in one 54-slot
 * inventory: the list page (areas, "New area here", "Protect the spawn", bypass and switches) and, for the selected
 * area, the pages Settings, Flags (one flag group at a time, chosen in the top row), People and More, switched in the
 * bottom row. What the player chose lives in {@link MenuState}, so the screen and the chest agree. Numbers and names
 * are typed in Core's prompt.
 */
final class AreaChest implements InventoryHolder {
    /** One button: {@code action} names what it does; {@code flag}, {@code group} or {@code member} say on what. */
    record Slot(int index, String action, Flag flag, Flag.Group group, UUID member, String key) {
        Slot(int index, String action) { this(index, action, null, null, null, null); }
        Slot(int index, String action, Flag flag, Flag.Group group, UUID member) { this(index, action, flag, group, member, null); }
    }

    static final int SIZE = 54, NAV = 45, MAX_AREAS = 36, FIRST_FLAG = 18, MAX_MEMBERS_SHOWN = 18, FIRST_ONLINE = 27, FIRST_GROUP = 18;

    private final Map<Integer, BiConsumer<Player, ClickType>> actions = new HashMap<>();
    private Inventory inventory;

    @Override public Inventory getInventory() { return inventory; }

    // ---- layouts as data (tested without a server) -----------------------------------------------------------------

    /** The list page: the public region (0.7.0) in the first slot, then the areas, then the tools in the bottom row. */
    static List<Slot> listLayout(int areas, boolean admin, boolean bypass, boolean spawnMissing, boolean hint) {
        List<Slot> out = new ArrayList<>();
        out.add(new Slot(0, "public"));
        for (int i = 0; i < Math.min(areas, MAX_AREAS - 1); i++) out.add(new Slot(i + 1, "area", null, null, null, String.valueOf(i)));
        boolean offer = hint && areas == 0;
        if (offer) {
            out.add(new Slot(20, "hint-spawn"));
            out.add(new Slot(22, "hint-choose"));
            out.add(new Slot(24, "hint-later"));
        }
        if (bypass) out.add(new Slot(45, "bypass"));
        if (admin) {
            int s = 46;
            for (Feature f : Feature.values()) out.add(new Slot(s++, "switch." + f.id()));
            out.add(new Slot(49, "new"));
            if (spawnMissing && !offer) out.add(new Slot(50, "spawn")); // 0.12.0: the offer above already covers it
        }
        out.add(new Slot(53, "close"));
        return out;
    }

    /** One page of the selected area. {@code online}: players who can be added (People). */
    static List<Slot> areaLayout(MenuState.Page page, Area a, Flag.Group group, boolean admin, boolean border, List<UUID> online) {
        return areaLayout(page, a, group, admin, border, online, List.of());
    }

    /** {@code globals}: the global groups attached to the area that exist (People). */
    static List<Slot> areaLayout(MenuState.Page page, Area a, Flag.Group group, boolean admin, boolean border, List<UUID> online, List<String> globals) {
        return areaLayout(page, a, group, admin, border, online, globals, false, null);
    }

    /**
     * {@code plugins}: other plugins offer flags (0.8.0), so the group row gets a "Plugins" tile; {@code pluginKeys}:
     * the flag keys of the plugin chosen there (they replace the group's flags), or null for the group.
     */
    static List<Slot> areaLayout(MenuState.Page page, Area a, Flag.Group group, boolean admin, boolean border, List<UUID> online, List<String> globals,
                                 boolean plugins, List<String> pluginKeys) {
        return areaLayout(page, a, group, admin, border, online, globals, plugins, pluginKeys, new ChestPage(), new ChestPage());
    }

    static List<Slot> areaLayout(MenuState.Page page, Area a, Flag.Group group, boolean admin, boolean border,
                                 List<UUID> online, List<String> globals, boolean plugins, List<String> pluginKeys,
                                 ChestPage members, ChestPage groupPage) {
        List<Slot> out = new ArrayList<>();
        switch (page) {
            case SETTINGS -> {
                if (admin) out.add(new Slot(0, "rename"));
                String[] row = {"shape", "radius", "radius-exact", "centre", "height"};
                for (int i = 0; i < row.length; i++) out.add(new Slot(1 + i, row[i]));
                if (a.heightLimited()) { out.add(new Slot(6, "min-y")); out.add(new Slot(7, "max-y")); }
                if (admin) { out.add(new Slot(9, "kind")); out.add(new Slot(10, "priority")); }
                out.add(new Slot(11, "yield-estate"));
                out.add(new Slot(12, "difficulty"));
            }
            case FLAGS -> {
                int s = 0;
                for (Flag.Group g : Flag.Group.values()) { if (s == 8) s++; out.add(new Slot(s++, "group", null, g, null)); }
                out.add(new Slot(8, "subject"));
                if (plugins) out.add(new Slot(s, "plugins"));
                s = FIRST_FLAG;
                if (pluginKeys != null) { for (String k : pluginKeys) { if (s >= NAV) break; out.add(new Slot(s++, "plugin-flag", null, null, null, k)); } }
                else for (Flag f : group.ordered()) out.add(new Slot(s++, "flag", f, group, null));
            }
            case PEOPLE -> {
                int s = 0;
                for (Member m : members.slice(ProtectPanels.members(a), MAX_MEMBERS_SHOWN, Member::name))
                    out.add(new Slot(s++, "member", null, null, m.id()));
                List<Slot> choices = new ArrayList<>();
                for (Group g : a.groups()) choices.add(new Slot(0, "own-group", null, null, null, g.name()));
                for (String g : globals) choices.add(new Slot(0, "global-group", null, null, null, g));
                s = FIRST_GROUP;
                for (Slot row : groupPage.slice(choices, FIRST_ONLINE - FIRST_GROUP, Slot::key))
                    out.add(new Slot(s++, row.action(), null, null, null, row.key()));
                s = FIRST_ONLINE;
                for (UUID id : online) { if (s >= 36) break; out.add(new Slot(s++, "add", null, null, id)); }
                out.add(new Slot(36, "add-name"));
                out.add(new Slot(37, "group-new"));
            }
            case RULES -> {
                int s = 0;
                for (Rule r : Rule.values()) out.add(new Slot(s++, "rule", null, null, null, r.key));
                s = 27;
                for (ListRule r : ListRule.values()) out.add(new Slot(s++, "list-rule", null, null, null, r.key));
            }
            case MORE -> {
                out.add(new Slot(0, "preset"));
                out.add(new Slot(1, "preset-apply"));
                if (border) out.add(new Slot(3, "show"));
                if (admin) { out.add(new Slot(4, "tp")); out.add(new Slot(8, "delete")); }
            }
        }
        out.add(new Slot(NAV, "list"));
        int s = 47;
        for (MenuState.Page p : MenuState.Page.values()) out.add(new Slot(s++, "page." + p.key()));
        out.add(new Slot(53, "close"));
        return out;
    }

    /**
     * Shift-click on a member in the chest: until removed, then 1 hour, 1 day, 7 days, then until removed again
     * (the step is read from what is left now).
     */
    static long nextUntil(long until, long now) {
        long left = until == 0 ? 0 : until - now;
        long next;
        if (until == 0) next = Member.DURATIONS[1];
        else if (left <= Member.DURATIONS[1]) next = Member.DURATIONS[2];
        else if (left <= Member.DURATIONS[2]) next = Member.DURATIONS[3];
        else return 0;
        return now + next;
    }

    static Material wool(FlagState state) {
        return switch (state) { case DENY -> Material.RED_WOOL; case ALLOW -> Material.LIME_WOOL; case INHERIT -> Material.GRAY_WOOL; };
    }

    /** Left click forward (DENY, ALLOW, INHERIT), right click back. */
    static FlagState cycle(FlagState state, ClickType click) { return click != null && click.isRightClick() ? state.previous() : state.next(); }

    /** Radius button: left +8, right -8, never below 0 or above the limit. */
    static int step(int radius, ClickType click, int max) {
        int next = radius + (click != null && click.isRightClick() ? -ProtectPanels.SLIDER_STEP : ProtectPanels.SLIDER_STEP);
        return Math.clamp(next, 0, max);
    }

    // ---- drawing ------------------------------------------------------------------------------------------------------

    private static ItemStack item(ProtectPlugin plugin, Material material, Component name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        var platform = plugin.core().compat().platform();
        platform.editMeta(item, meta -> {
            platform.displayName(meta, name.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
            if (lore != null) platform.lore(meta, lore.stream().limit(8).map(l -> l.decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE)).toList());
        });
        return item;
    }

    private void put(int slot, ItemStack item, BiConsumer<Player, ClickType> action) {
        inventory.setItem(slot, item);
        if (action != null) actions.put(slot, action);
    }

    /** Next tick on the viewer's own thread (Folia: his region; else the main thread). */
    private static void later(ProtectPlugin plugin, Player viewer, Runnable task) { plugin.tasks().entityLater(viewer, 1, task); }

    /** Reopens the one menu (the screen if the client can show it now, else this chest). */
    private static void again(ProtectPlugin plugin, Player p) { later(plugin, p, () -> plugin.panels().open(p)); }

    /** The one menu as a chest: the selected area's page, or the list when nothing is selected. */
    static void open(ProtectPlugin plugin, Player p) {
        MenuState state = plugin.panels().state();
        String chosen = state.selected(p.getUniqueId());
        if (!plugin.panels().access(p)) {
            if (plugin.isEnabled() && p.hasPermission(ProtectPlugin.BYPASS)) openList(plugin, p);
            return;
        }
        if (ProtectPanels.PUBLIC_KEY.equals(chosen) && plugin.panels().access(p)) { openPublic(plugin, p); return; }
        Area a = chosen == null ? null : plugin.area(chosen);
        if (a != null && PanelAccess.allowed(p, a, false)) openArea(plugin, p, a);
        else { state.select(p.getUniqueId(), null); openList(plugin, p); }
    }

    private static AreaChest create(ProtectPlugin plugin, Component title) {
        AreaChest chest = new AreaChest();
        chest.inventory = plugin.core().compat().platform().createInventory(chest, SIZE, title);
        return chest;
    }

    private void notice(ProtectPlugin plugin, Player p) {
        String text = plugin.panels().state().takeNotice(p.getUniqueId());
        if (text != null) plugin.core().compat().platform().sendMessage(p, Component.text(text));
    }

    static void openList(ProtectPlugin plugin, Player p) {
        Lang lang = plugin.lang();
        MenuState state = plugin.panels().state();
        boolean admin = PanelAccess.admin(p);
        List<Area> visible = PanelAccess.visible(plugin.areas(), p);
        Area here = PanelAccess.standing(visible, p);
        boolean spawnMissing = ProtectPlugin.spawnIn(plugin.areas(), p.getWorld().getName()) == null;
        AreaChest chest = create(plugin, lang.component(p, "menu.title"));
        chest.notice(plugin, p);
        boolean bypassOnly = !admin && visible.isEmpty();
        ChestPage areas = state.chestPage(p.getUniqueId(), "areas");
        List<Area> shown = areas.slice(visible, MAX_AREAS - 1, Area::name);
        if (!bypassOnly) chest.pageControls(plugin, p, areas, 36, "menu.areas", () -> openList(plugin, p));
        if (admin) {
            chest.button(plugin, p, 51, Material.FEATHER, "qol.flight", () -> flightPicker(plugin, p));
            chest.button(plugin, p, 52, Material.BLUE_BANNER, "menu.groups-global", () -> groups(plugin, p, null));
        }
        if (!bypassOnly) chest.button(plugin, p, 44, Material.COMPASS, "qol.hub", () -> { p.closeInventory(); p.performCommand("vmenu"); });
        for (Slot s : listLayout(shown.size(), admin, p.hasPermission(ProtectPlugin.BYPASS), spawnMissing, admin && visible.isEmpty() && plugin.hintFor(p))) {
            if (bypassOnly && !s.action().equals("bypass") && !s.action().equals("close")) continue;
            switch (s.action()) {
                case "public" -> {
                    PublicRegion r = plugin.panels().pub(plugin.panels().publicWorldFor(p));
                    List<Component> lore = new ArrayList<>();
                    lore.add(Component.text(r.active() ? lang.plain(p, "menu.public.badge-on", "count", r.setCount())
                            : lang.plain(p, r.anything() ? "menu.public.badge-ready" : "menu.public.badge-off", "count", r.setCount())));
                    lore.add(lang.component(p, "menu.public.line"));
                    lore.add(lang.component(p, "menu.click-open"));
                    chest.put(s.index(), item(plugin, r.active() ? Material.LIME_BANNER : Material.WHITE_BANNER, lang.component(p, "menu.public.row"), lore),
                            (v, c) -> { state.select(v.getUniqueId(), ProtectPanels.PUBLIC_KEY); again(plugin, v); });
                }
                case "area" -> {
                    Area a = shown.get(Integer.parseInt(s.key()));
                    List<Component> lore = new ArrayList<>();
                    lore.add(lang.component(p, "menu.area-line", "shape", lang.plain(p, "shape." + a.shape().key()), "radius", a.radius(),
                            "world", a.world(), "x", a.x(), "z", a.z(), "kind", a.kind()));
                    if (a == here) lore.add(lang.component(p, "menu.here"));
                    lore.add(lang.component(p, "menu.people", "count", a.members().size()));
                    for (AreaIndex.Overlap o : AreaIndex.overlaps(a, plugin.areas()).stream().limit(3).toList())
                        lore.add(lang.component(p, o.wins() ? "menu.overlap-wins" : "menu.overlap-loses", "area", o.other().name(),
                                "reason", ProtectPlugin.overlapReason(lang, p, a, o)));
                    lore.add(lang.component(p, "menu.click-open"));
                    chest.put(s.index(), item(plugin, a.kind().equals("spawn") ? Material.BEACON : Material.SHIELD, Component.text(a.name()), lore),
                            (v, c) -> { state.select(v.getUniqueId(), a.name()); again(plugin, v); });
                }
                case "hint-spawn" -> chest.put(s.index(), item(plugin, Material.BEACON, lang.component(p, "menu.hint-spawn", "radius", plugin.defaultRadius()), List.of(lang.component(p, "hint.spawn-hover"))),
                        (v, c) -> { if (PanelAccess.admin(v)) { plugin.protectSpawn(v, plugin.defaultRadius()); state.select(v.getUniqueId(), plugin.spawnName(v.getWorld().getName())); } again(plugin, v); });
                case "hint-choose" -> chest.put(s.index(), item(plugin, Material.COMPASS, lang.component(p, "menu.hint-choose"), List.of(lang.component(p, "hint.choose-hover"))),
                        (v, c) -> later(plugin, v, () -> { v.closeInventory(); if (PanelAccess.admin(v)) plugin.askSpawnRadius(v); }));
                case "hint-later" -> chest.put(s.index(), item(plugin, Material.GRAY_DYE, lang.component(p, "menu.hint-later"), List.of(lang.component(p, "hint.later-hover"))),
                        (v, c) -> { plugin.dismissHint(v); again(plugin, v); });
                case "bypass" -> {
                    boolean on = plugin.guard().bypassOn(p.getUniqueId());
                    chest.put(s.index(), item(plugin, on ? Material.LIME_DYE : Material.GRAY_DYE, lang.component(p, "menu.bypass"),
                            List.of(lang.component(p, on ? "menu.is-on" : "menu.is-off"), lang.component(p, "menu.bypass-desc"))),
                            (v, c) -> { plugin.bypass(v); again(plugin, v); });
                }
                case "new" -> chest.put(s.index(), item(plugin, Material.NAME_TAG, lang.component(p, "menu.new"), List.of(lang.component(p, "menu.new-desc", "radius", plugin.defaultRadius()))),
                        (v, c) -> later(plugin, v, () -> { v.closeInventory(); plugin.newAreaHere(v); }));
                case "spawn" -> chest.put(s.index(), item(plugin, Material.BEACON, lang.component(p, "menu.spawn"), List.of(lang.component(p, "hint.spawn-hover"))),
                        (v, c) -> { if (PanelAccess.admin(v)) { plugin.protectSpawn(v, plugin.defaultRadius()); state.select(v.getUniqueId(), plugin.spawnName(v.getWorld().getName())); } again(plugin, v); });
                case "close" -> chest.put(s.index(), item(plugin, Material.BARRIER, lang.component(p, "menu.close"), null), (v, c) -> later(plugin, v, v::closeInventory));
                default -> {
                    if (s.action().startsWith("switch.")) {
                        Feature f = Feature.valueOf(s.action().substring(7).toUpperCase(java.util.Locale.ROOT));
                        boolean on = plugin.saved(f);
                        chest.put(s.index(), item(plugin, on ? Material.LIME_DYE : Material.GRAY_DYE, lang.component(p, f.label()),
                                List.of(lang.component(p, on ? "menu.is-on" : "menu.is-off"), lang.component(p, f != Feature.PROTECTION && !plugin.on(Feature.PROTECTION) ? "qol.requires-protection" : f.description()))),
                                (v, c) -> later(plugin, v, () -> plugin.menuFeature(v, f, !on)));
                    }
                }
            }
        }
        p.openInventory(chest.inventory);
    }

    private void button(ProtectPlugin plugin, Player p, int slot, Material icon, String label, Runnable run) {
        put(slot, item(plugin, icon, plugin.lang().component(p, label), null), (v, click) -> later(plugin, v, run));
    }

    private void pageControls(ProtectPlugin plugin, Player p, ChestPage page, int slot, String label, Runnable draw) {
        if (page.index > 0) button(plugin, p, slot, Material.ARROW, "qol.previous", () -> { page.index--; draw.run(); });
        Component title = plugin.lang().component(p, "qol.search", "list", plugin.lang().plain(p, label));
        put(slot + 1, item(plugin, Material.SPYGLASS, title, List.of(Component.text((page.index + 1) + "/" + page.pages + " " + page.search))),
                (v, click) -> later(plugin, v, () -> plugin.core().dialogs().prompt(plugin.owner, v, plugin.lang().ref(label), plugin.lang().ref("menu.filter-hint"), page.search,
                        value -> { page.search(value); draw.run(); }, draw, Player::isOnline)));
        if (page.index + 1 < page.pages) button(plugin, p, slot + 2, Material.ARROW, "qol.next", () -> { page.index++; draw.run(); });
    }

    private record Choice(String name, Material icon, Runnable pick) {}

    private static void choose(ProtectPlugin plugin, Player p, String id, String label, List<Choice> choices,
                               Runnable draw, Runnable back, String addLabel, Runnable add) {
        AreaChest chest = create(plugin, plugin.lang().component(p, label));
        ChestPage page = plugin.panels().state().chestPage(p.getUniqueId(), id);
        int slot = 0;
        for (Choice row : page.slice(choices, NAV, Choice::name))
            chest.put(slot++, item(plugin, row.icon(), Component.text(row.name()), null), (v, c) -> later(plugin, v, row.pick()));
        chest.pageControls(plugin, p, page, 48, label, draw);
        chest.button(plugin, p, NAV, Material.ARROW, "qol.back", back);
        if (add != null) chest.button(plugin, p, 53, Material.EMERALD, addLabel, add);
        p.openInventory(chest.inventory);
    }

    static void flightPicker(ProtectPlugin plugin, Player p) {
        if (!PanelAccess.admin(p)) return;
        List<Choice> choices = plugin.online().stream().map(Player::getName).sorted().map(name ->
                new Choice(name, Material.PLAYER_HEAD, () -> plugin.askFlight(p, name))).toList();
        choose(plugin, p, "flight", "qol.flight", choices, () -> flightPicker(plugin, p), () -> plugin.panels().open(p),
                "qol.all-online", () -> plugin.askFlight(p, "all-online"));
    }

    private static boolean groupsAllowed(ProtectPlugin plugin, Player p, String area) {
        return area == null ? PanelAccess.admin(p) : PanelAccess.allowed(p, plugin.area(area), false)
                && SetRights.editLock(p, SetRights.Edit.GROUPS) == null;
    }

    private static void groups(ProtectPlugin plugin, Player p, String area) {
        if (!groupsAllowed(plugin, p, area)) { plugin.lang().send(p, "no-permission"); return; }
        Runnable draw = () -> groups(plugin, p, area);
        List<Choice> choices = new ArrayList<>();
        for (String name : plugin.groups().keySet().stream().sorted().toList()) {
            boolean attached = area != null && plugin.area(area).extra().attached().contains(name);
            String label = area == null ? name : plugin.lang().plain(p, "menu.attach", "group", name)
                    + " (" + plugin.lang().plain(p, attached ? "menu.is-on" : "menu.is-off") + ")";
            choices.add(new Choice(label, attached ? Material.LIME_BANNER : Material.BLUE_BANNER, () -> {
                if (!groupsAllowed(plugin, p, area) || !plugin.groups().containsKey(name)) return;
                if (area == null) plugin.askGroupPlayer(p, null, name);
                else { plugin.group(p, name, attached ? "detach" : "attach", area, null); draw.run(); }
            }));
        }
        choose(plugin, p, "attachments/" + area, "menu.groups-global", choices, draw, () -> open(plugin, p),
                "menu.group-new", area == null ? () -> { if (PanelAccess.admin(p)) plugin.askGroupName(p, null); } : null);
    }

    static boolean listAllowed(ProtectPlugin plugin, Player p, String scope, boolean pub, ListRule rule) {
        return (pub ? plugin.panels().access(p) && SetRights.publicLock(p) == null : PanelAccess.allowed(p, plugin.area(scope), false))
                && SetRights.listLock(p, rule) == null;
    }

    private static void entries(ProtectPlugin plugin, Player p, String scope, boolean pub, ListRule rule) {
        if (!listAllowed(plugin, p, scope, pub, rule)) { plugin.lang().send(p, "no-permission"); return; }
        ListRule.Value value = pub ? plugin.publicRegion(scope).list(rule) : plugin.area(scope).list(rule);
        Runnable draw = () -> entries(plugin, p, scope, pub, rule);
        BiConsumer<String, String> edit = (action, entry) -> {
            if (!listAllowed(plugin, p, scope, pub, rule)) return;
            if (pub) plugin.publicList(p, rule.key, action, entry, scope);
            else plugin.list(p, scope, rule.key, action, entry);
            draw.run();
        };
        List<Choice> choices = new ArrayList<>(value.items().stream().map(entry -> new Choice(plugin.lang().plain(p, "menu.list-remove", "item", entry),
                Material.PAPER, () -> edit.accept("remove", entry))).toList());
        Runnable typed = () -> plugin.core().dialogs().prompt(plugin.owner, p, plugin.lang().ref("list." + rule.key),
                plugin.lang().ref("menu.list-add"), "", text -> edit.accept("add", text), draw, viewer -> listAllowed(plugin, viewer, scope, pub, rule));
        if (plugin.picker() && registryChoices(rule))
            choices.add(new Choice(plugin.lang().plain(p, "qol.search", "list", plugin.lang().plain(p, "list." + rule.key)), Material.COMPASS, () -> {
                try { RegistryPickerLink.open(plugin, p, scope, pub, rule, draw); }
                catch (LinkageError | RuntimeException unavailable) { typed.run(); }
            }));
        choose(plugin, p, "entries/" + pub + "/" + scope + "/" + rule.key, "list." + rule.key, choices, draw, () -> open(plugin, p),
                "menu.list-add", typed);
    }

    static boolean registryChoices(ListRule rule) {
        return rule.kind == ListRule.Kind.MATERIAL || rule.kind == ListRule.Kind.ENTITY || rule.kind == ListRule.Kind.EFFECT;
    }

    private static void publicPlugins(ProtectPlugin plugin, Player p, String world, String who, String selected) {
        if (!plugin.panels().access(p) || !ProtectPanels.publicSubjects(plugin.publicRegion(world)).contains(who)) return;
        List<PluginFlagGuard.Offered> offered = plugin.offeredFlags().stream().filter(f -> f.player() || who.equals(Subject.EVERYONE)).toList();
        Runnable draw = () -> publicPlugins(plugin, p, world, who, selected);
        List<Choice> choices = new ArrayList<>();
        if (selected == null) {
            for (String name : offered.stream().map(PluginFlagGuard.Offered::plugin).distinct().sorted().toList())
                choices.add(new Choice(name, Material.BOOK, () -> publicPlugins(plugin, p, world, who, name)));
        } else {
            String scope = PluginRules.publicScope(world);
            for (var flag : offered) if (flag.plugin().equals(selected)) {
                FlagState current = plugin.pluginRules().get(scope, who, flag.key());
                choices.add(new Choice(plugin.resolveText(p, flag.label()) + " (" + plugin.lang().plain(p, "state." + current.key()) + ")", wool(current), () -> {
                    if (!plugin.panels().access(p) || SetRights.publicLock(p) != null || !SetRights.may(p, ProtectPlugin.PLUGIN_FLAGS)
                            || !ProtectPanels.publicSubjects(plugin.publicRegion(world)).contains(who)) { plugin.lang().send(p, "menu.plugins-locked"); return; }
                    plugin.setPluginFlag(p, scope, who, flag.key(), plugin.pluginRules().get(scope, who, flag.key()).next());
                    draw.run();
                }));
            }
        }
        choose(plugin, p, "plugins/" + world + "/" + who + "/" + selected, "menu.plugins-tile", choices, draw,
                selected == null ? () -> open(plugin, p) : () -> publicPlugins(plugin, p, world, who, null), null, null);
    }

    private static void prompt(ProtectPlugin plugin, Player p, String name, String questionKey, String current, java.util.function.Function<String, String> apply) {
        plugin.core().dialogs().prompt(plugin.owner, p, plugin.lang().ref("menu.title"), plugin.lang().ref(questionKey), current, text -> {
            String problem = apply.apply(text);
            if (problem != null) plugin.panels().state().notice(p.getUniqueId(), problem);
            again(plugin, p);
        }, () -> again(plugin, p), viewer -> PanelAccess.allowed(viewer, plugin.area(name), false));
    }

    private static void promptNumber(ProtectPlugin plugin, Player p, String name, String questionKey, int current, int min, int max, IntFunction<UnaryOperator<Area>> change) {
        prompt(plugin, p, name, questionKey, String.valueOf(current), text -> {
            Integer v = ProtectInputs.number(text);
            if (v == null) return plugin.lang().plain(p, "not-a-number");
            if (v < min || v > max) return plugin.lang().plain(p, "number-range", "min", min, "max", max);
            plugin.change(p, name, change.apply(v));
            return null;
        });
    }

    private static void openArea(ProtectPlugin plugin, Player p, Area area) {
        Lang lang = plugin.lang();
        MenuState state = plugin.panels().state();
        UUID me = p.getUniqueId();
        boolean admin = PanelAccess.admin(p);
        String name = area.name();
        MenuState.Page page = state.page(me);
        Flag.Group group = state.group(me);
        boolean picker = plugin.picker();
        // with Core's player picker the "add" button opens it; the online heads are left out
        List<Player> addable = picker ? List.of() : ProtectPanels.addable(plugin.online(), area);
        Map<UUID, String> onlineNames = new HashMap<>();
        for (Player o : addable) onlineNames.put(o.getUniqueId(), o.getName());
        AreaChest chest = create(plugin, lang.component(p, "menu.area-title", "area", name));
        chest.notice(plugin, p);
        Runnable refresh = () -> again(plugin, p);
        List<String> globals = area.extra().attached().stream().filter(plugin.groups()::containsKey).toList();
        String subject = state.subject(me);
        List<String> subjects = new ArrayList<>(List.of(Subject.EVERYONE, Subject.MEMBERS, Subject.NON_MEMBERS));
        for (Group g : area.groups()) subjects.add(Subject.own(g.name()));
        for (String g : globals) subjects.add(Subject.global(g));
        for (Member m : ProtectPanels.members(area)) subjects.add(Subject.player(m.id()));
        for (UUID id : area.extra().players().keySet()) if (!subjects.contains(Subject.player(id))) subjects.add(Subject.player(id));
        if (!subjects.contains(subject)) subject = Subject.EVERYONE;
        String who = subject;
        // 0.8.0: the flags other plugins offer, one plugin at a time (world effects only for everyone)
        List<PluginFlagGuard.Offered> offered = plugin.offeredFlags();
        List<String> pluginNames = offered.stream().map(PluginFlagGuard.Offered::plugin).distinct().toList();
        String chosenPlugin = state.pluginGroup(me);
        if (chosenPlugin != null && !pluginNames.contains(chosenPlugin)) chosenPlugin = null;
        String pluginNow = chosenPlugin;
        Map<String, PluginFlagGuard.Offered> pluginFlags = new java.util.LinkedHashMap<>();
        if (pluginNow != null) for (PluginFlagGuard.Offered f : offered)
            if (f.plugin().equals(pluginNow) && (f.player() || Subject.EVERYONE.equals(who))) pluginFlags.put(f.key(), f);
        String pluginScope = Subject.isGlobal(who) ? PluginRules.GLOBAL : PluginRules.area(name);
        ChestPage members = state.chestPage(me, "members/" + name);
        ChestPage groups = state.chestPage(me, "groups/" + name);
        List<Slot> tiles = areaLayout(page, area, group, admin, plugin.on(Feature.BORDER), addable.stream().map(Player::getUniqueId).toList(),
                globals, !pluginNames.isEmpty(), pluginNow == null ? null : List.copyOf(pluginFlags.keySet()), members, groups);
        if (page == MenuState.Page.PEOPLE) {
            chest.pageControls(plugin, p, members, 38, "qol.members", () -> open(plugin, p));
            chest.pageControls(plugin, p, groups, 41, "menu.groups-area", () -> open(plugin, p));
            chest.button(plugin, p, 44, Material.BLUE_BANNER, "menu.groups-global", () -> groups(plugin, p, name));
        }
        for (Slot s : tiles) {
            Area a = area;
            BiConsumer<Player, ClickType> guarded = null;
            ItemStack icon = null;
            boolean adminOnly = false;
            SetRights.Denial lock = lockOf(plugin, p, area, who, s);
            List<Component> locked = lockLines(plugin, p, lock);
            switch (s.action()) {
                case "rename" -> { adminOnly = true;
                    icon = item(plugin, Material.NAME_TAG, lang.component(p, "menu.rename"), List.of(Component.text(name), Component.text(ProtectPlugin.renameNodes(lang, p, a)), lang.component(p, "menu.click-type")));
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory();
                        prompt(plugin, v, name, "menu.rename", name, text -> {
                            String n = text == null ? "" : text.trim().toLowerCase(java.util.Locale.ROOT);
                            if (n.equals(name)) return null;
                            String problem = ProtectInputs.nameProblem(n, plugin.names());
                            if (problem != null) return lang.plain(v, problem, ProtectPlugin.AREA, n);
                            if (plugin.rename(v, name, n)) state.select(v.getUniqueId(), n);
                            return null;
                        }); }); }
                case "shape" -> { icon = item(plugin, a.shape() == Shape.CIRCLE ? Material.SNOWBALL : Material.CRAFTING_TABLE, lang.component(p, "menu.shape"),
                        withLock(List.of(lang.component(p, "shape." + a.shape().key()), lang.component(p, "menu.click-switch")), locked));
                    guarded = (v, c) -> { plugin.change(v, name, x -> x.withShape(x.shape() == Shape.CIRCLE ? Shape.SQUARE : Shape.CIRCLE)); refresh.run(); }; }
                case "radius" -> { icon = item(plugin, Material.SLIME_BALL, lang.component(p, "menu.radius"),
                        withLock(List.of(Component.text(String.valueOf(a.radius())), lang.component(p, "menu.click-step")), locked));
                    guarded = (v, c) -> { plugin.change(v, name, x -> x.withRadius(step(x.radius(), c, SetRights.radiusMax(x, plugin.maxRadius(), Limits.radiusCap(v, plugin.maxRadius(), plugin.managerRadius()))))); refresh.run(); }; }
                case "radius-exact" -> { icon = item(plugin, Material.OAK_SIGN, lang.component(p, "menu.radius-exact"),
                        withLock(List.of(Component.text(String.valueOf(a.radius())), lang.component(p, "menu.click-type")), locked));
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory();
                        promptNumber(plugin, v, name, "prompt.radius", a.radius(), 0, SetRights.radiusMax(plugin.area(name), plugin.maxRadius(), Limits.radiusCap(v, plugin.maxRadius(), plugin.managerRadius())), r -> x -> x.withRadius(r)); }); }
                case "centre" -> { icon = item(plugin, Material.COMPASS, lang.component(p, "menu.centre"), withLock(List.of(lang.component(p, "menu.centre-now", "x", a.x(), "z", a.z(), "world", a.world())), locked));
                    guarded = (v, c) -> { Location l = v.getLocation(); plugin.change(v, name, x -> x.withCentre(l.getWorld().getName(), l.getBlockX(), l.getBlockZ())); refresh.run(); }; }
                case "height" -> { icon = item(plugin, Material.LADDER, lang.component(p, "menu.height"),
                        withLock(List.of(a.heightLimited() ? Component.text(a.minY() + " .. " + a.maxY()) : lang.component(p, "height-none"), lang.component(p, "menu.click-switch")), locked));
                    guarded = (v, c) -> { int y = v.getLocation().getBlockY(); plugin.change(v, name, x -> x.heightLimited() ? x.withoutHeight() : x.withHeight(y - 8, y + 32)); refresh.run(); }; }
                case "min-y" -> { icon = item(plugin, Material.STONE_SLAB, lang.component(p, "menu.min-y"), withLock(List.of(Component.text(String.valueOf(a.minY())), lang.component(p, "menu.click-type")), locked));
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory(); promptNumber(plugin, v, name, "menu.min-y", a.minY(), -2048, 4095, y -> x -> x.withHeight(y, x.maxY())); }); }
                case "max-y" -> { icon = item(plugin, Material.SMOOTH_STONE_SLAB, lang.component(p, "menu.max-y"), withLock(List.of(Component.text(String.valueOf(a.maxY())), lang.component(p, "menu.click-type")), locked));
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory(); promptNumber(plugin, v, name, "menu.max-y", a.maxY(), -2048, 4095, y -> x -> x.withHeight(x.minY(), y)); }); }
                case "kind" -> { adminOnly = true; icon = item(plugin, Material.BEACON, lang.component(p, "menu.kind"),
                        List.of(lang.component(p, "kind." + a.kind()), lang.component(p, "menu.kind-desc"), lang.component(p, "menu.click-switch")));
                    guarded = (v, c) -> { plugin.change(v, name, x -> x.withKind(x.kind().equals("spawn") ? "safe" : "spawn")); refresh.run(); }; }
                case "priority" -> { adminOnly = true; icon = item(plugin, Material.CLOCK, lang.component(p, "menu.priority"),
                        List.of(Component.text(String.valueOf(a.priority())), lang.component(p, "menu.priority-desc"), lang.component(p, "priority-right", "priority", Area.defaultPriority(a.kind())), lang.component(p, "menu.click-type")));
                    guarded = (v, c) -> {
                        if (c != null && c.isRightClick()) {
                            plugin.change(v, name, x -> x.withPriority(Area.defaultPriority(x.kind())));
                            refresh.run();
                        } else later(plugin, v, () -> { v.closeInventory(); promptNumber(plugin, v, name, "menu.priority", a.priority(), 0, Area.MAX_PRIORITY, n -> x -> x.withPriority(n)); });
                    }; }
                case "yield-estate" -> { boolean on = a.yieldTo().contains("estate");
                    icon = item(plugin, on ? Material.LIME_DYE : Material.GRAY_DYE, lang.component(p, "menu.yield"), withLock(List.of(lang.component(p, on ? "menu.is-on" : "menu.is-off"), lang.component(p, "menu.yield-desc")), locked));
                    guarded = (v, c) -> { plugin.change(v, name, x -> {
                        List<String> kinds = new ArrayList<>(x.yieldTo());
                        if (!kinds.remove("estate")) kinds.add("estate");
                        return x.withYieldTo(kinds);
                    }); refresh.run(); }; }
                case "difficulty" -> { icon = item(plugin, Material.IRON_SWORD, lang.component(p, "menu.difficulty"),
                        withLock(List.of(Component.text(a.difficulty().isEmpty() ? "-" : a.difficulty()), lang.component(p, "menu.click-type")), locked));
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory(); prompt(plugin, v, name, "menu.difficulty-hint", a.difficulty(), text -> {
                        String d = text == null ? "" : text.trim();
                        if (d.length() > 48) return lang.plain(v, "difficulty-long");
                        plugin.change(v, name, x -> x.withDifficulty(d));
                        return null;
                    }); }); }
                case "plugins" -> {
                    icon = item(plugin, pluginNow != null ? Material.ENCHANTED_BOOK : Material.WRITABLE_BOOK, lang.component(p, "menu.plugins-tile"),
                            List.of(pluginNow == null ? lang.component(p, "menu.plugins-tile-none") : lang.component(p, "menu.plugins-section", "plugin", pluginNow),
                                    lang.component(p, "menu.click-cycle-plugin")));
                    guarded = (v, c) -> {
                        int i = pluginNow == null ? -1 : pluginNames.indexOf(pluginNow);
                        int n = pluginNames.size();
                        // left: next plugin, after the last one back to the flag groups; right: the other way round
                        int next = c != null && c.isRightClick() ? (i < 0 ? n - 1 : i - 1) : (i + 1 >= n ? -1 : i + 1);
                        state.pluginGroup(v.getUniqueId(), next < 0 ? null : pluginNames.get(next));
                        refresh.run();
                    }; }
                case "plugin-flag" -> { PluginFlagGuard.Offered f = pluginFlags.get(s.key());
                    FlagState st = plugin.pluginRules().get(pluginScope, who, f.key());
                    String desc = f.description().isBlank() ? "" : plugin.resolveText(p, f.description());
                    List<Component> lore = new ArrayList<>(List.of(lang.component(p, "state." + st.key())));
                    if (!desc.isEmpty()) lore.add(Component.text(desc));
                    boolean may = SetRights.may(p, ProtectPlugin.PLUGIN_FLAGS) && (!Subject.isGlobal(who) || PanelAccess.admin(p));
                    lore.add(may ? lang.component(p, "menu.click-cycle") : lang.component(p, "menu.plugins-locked"));
                    icon = item(plugin, wool(st), Component.text(plugin.resolveText(p, f.label())), lore);
                    guarded = (v, c) -> {
                        if (!SetRights.may(v, ProtectPlugin.PLUGIN_FLAGS) || Subject.isGlobal(who) && !PanelAccess.admin(v)) { lang.send(v, "menu.plugins-locked"); return; }
                        plugin.setPluginFlag(v, pluginScope, who, f.key(), cycle(st, c));
                        refresh.run();
                    }; }
                case "group" -> { Flag.Group g = s.group();
                    icon = item(plugin, g == group && pluginNow == null ? Material.ENCHANTED_BOOK : Material.BOOK, lang.component(p, "group." + g.key()), List.of(lang.component(p, "menu.click-open")));
                    guarded = (v, c) -> { state.group(v.getUniqueId(), g); refresh.run(); }; }
                case "subject" -> {
                    icon = item(plugin, Material.PLAYER_HEAD, lang.component(p, "menu.flags-for"), List.of(Component.text(subjectLabel(plugin, p, area, who)), lang.component(p, "menu.click-cycle-subject")));
                    guarded = (v, c) -> {
                        int i = subjects.indexOf(who);
                        int next = c != null && c.isRightClick() ? (i + subjects.size() - 1) % subjects.size() : (i + 1) % subjects.size();
                        state.subject(v.getUniqueId(), subjects.get(next));
                        refresh.run();
                    };
                }
                case "own-group", "global-group" -> {
                    boolean own = s.action().equals("own-group");
                    Group g = own ? area.group(s.key()) : plugin.groups().get(s.key());
                    if (g == null) break;
                    icon = item(plugin, own ? Material.WHITE_BANNER : Material.BLUE_BANNER, Component.text(g.name()),
                            List.of(lang.component(p, g.players().size() == 1 ? (own ? "menu.chest-group-one" : "menu.chest-global-one") : own ? "menu.chest-group" : "menu.chest-global", "count", g.players().size(), "node", g.permission().isEmpty() ? "-" : g.permission(), "priority", g.priority()),
                                    lang.component(p, own && !Group.builtIn(g) ? "menu.click-group" : "menu.click-group-fixed")));
                    String gk = g.name();
                    guarded = (v, c) -> {
                        if (c != null && c.isShiftClick() && c.isRightClick() && own && !Group.builtIn(g)) {
                            SetRights.Denial no = SetRights.editLock(v, SetRights.Edit.GROUPS);
                            if (no != null) { SetRights.tell(lang, v, no); return; }
                            later(plugin, v, () -> { v.closeInventory();
                                plugin.core().dialogs().confirm(plugin.owner, v, lang.ref("menu.group-delete"), lang.plain(v, "menu.group-delete-question", "group", gk),
                                        () -> { plugin.change(v, name, x -> x.withoutGroup(gk)); again(plugin, v); }, () -> again(plugin, v),
                                        viewer -> PanelAccess.allowed(viewer, plugin.area(name), false)); });
                            return;
                        }
                        if (c != null && c.isRightClick()) {
                            if (!own && !PanelAccess.admin(v)) return;
                            SetRights.Denial no = own ? SetRights.editLock(v, Group.builtIn(g) ? SetRights.Edit.PEOPLE : SetRights.Edit.GROUPS) : null;
                            if (no != null) { SetRights.tell(lang, v, no); return; }
                            later(plugin, v, () -> { v.closeInventory(); plugin.askGroupPlayer(v, own ? name : null, gk); });
                            return;
                        }
                        state.subject(v.getUniqueId(), own ? Subject.own(gk) : Subject.global(gk));
                        state.page(v.getUniqueId(), MenuState.Page.FLAGS);
                        refresh.run();
                    };
                }
                case "group-new" -> { icon = item(plugin, Material.LOOM, lang.component(p, "menu.group-new"), withLock(List.of(lang.component(p, "menu.group-new-desc")), locked));
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory(); plugin.askGroupName(v, name); }); }
                case "rule" -> {
                    Rule r = Rule.byKey(s.key());
                    String now = a.value(r);
                    boolean place = r.type == Rule.Type.LOCATION;
                    Rule.Place at = place ? Rule.Place.parse(now) : null;
                    icon = item(plugin, now.isEmpty() ? Material.PAPER : place ? Material.COMPASS : Material.MAP, lang.component(p, "rule." + r.key),
                            withLock(List.of(now.isEmpty() ? lang.component(p, "menu.not-set") : Component.text(at != null ? at.shortText() : now), lang.component(p, "rule-desc." + r.key),
                                    lang.component(p, place ? "menu.click-place" : "menu.click-rule")), locked));
                    guarded = (v, c) -> {
                        if (c != null && c.isRightClick()) { plugin.change(v, name, x -> x.withValue(r, "")); refresh.run(); return; }
                        if (r.type == Rule.Type.CHOICE) {
                            List<Choice> choices = r.options.stream().map(value -> new Choice(lang.plain(v, "choice." + value), Material.PAPER,
                                    () -> { plugin.change(v, name, x -> x.withValue(r, value)); refresh.run(); })).toList();
                            Runnable[] draw = new Runnable[1];
                            draw[0] = () -> choose(plugin, v, "values/" + r.key, "rule." + r.key, choices, draw[0], refresh, null, null);
                            later(plugin, v, draw[0]);
                            return;
                        }
                        if (place) { String here = ProtectPlugin.here(v); if (here == null) { lang.send(v, "location-invalid"); return; } plugin.change(v, name, x -> x.withValue(r, here)); refresh.run(); return; }
                        later(plugin, v, () -> { v.closeInventory(); prompt(plugin, v, name, "rule." + r.key, now, text -> {
                            String norm = r.normalise(text);
                            if (norm == null) return lang.plain(v, r.type == Rule.Type.TEXT ? "rule-long" : "rule-range", "rule", r.key, "allowed", r.type == Rule.Type.LOCATION ? lang.plain(v, "location-example") : r.problem());
                            plugin.change(v, name, x -> x.withValue(r, norm));
                            return null;
                        }); });
                    };
                }
                case "list-rule" -> {
                    ListRule r = ListRule.byKey(s.key());
                    ListRule.Value v0 = a.list(r);
                    List<Component> lore = new ArrayList<>();
                    if (r.moded) lore.add(lang.component(p, v0.allow() ? "menu.list-allow" : "menu.list-deny"));
                    lore.add(Component.text(v0.items().isEmpty() ? "-" : String.join(", ", v0.items().subList(0, Math.min(6, v0.items().size()))) + (v0.items().size() > 6 ? " ..." : "")));
                    lore.add(lang.component(p, "list-desc." + r.key));
                    lore.add(lang.component(p, r.moded ? "qol.list-moded" : "menu.click-open"));
                    icon = item(plugin, Material.CHEST, lang.component(p, "list." + r.key), withLock(lore, locked));
                    guarded = (v, c) -> {
                        if (c != null && c.isShiftClick() && r.moded) { plugin.change(v, name, x -> x.withList(r, x.list(r).withAllow(!x.list(r).allow()))); refresh.run(); return; }
                        later(plugin, v, () -> entries(plugin, v, name, false, r));
                    };
                }
                case "flag" -> { Flag f = s.flag(); FlagState st = plugin.panels().stateFor(area, who, f);
                    List<Component> lore = new ArrayList<>(List.of(lang.component(p, "state." + st.key()), lang.component(p, "flag-desc." + f.key)));
                    if (f.parent() != null && st == FlagState.INHERIT) lore.add(lang.component(p, "menu.follows", "parent", lang.plain(p, "flag." + f.parent().key)));
                    lore.add(lang.component(p, "menu.click-cycle"));
                    Component title = lang.component(p, "flag." + f.key);
                    if (f.depth() > 0) title = Component.text("  ".repeat(f.depth()) + "- ").append(title);
                    icon = item(plugin, wool(st), title, withLock(lore, locked));
                    guarded = (v, c) -> {
                        FlagState next = cycle(st, c);
                        if (Subject.isGlobal(who) && !PanelAccess.admin(v)) return;
                        plugin.setFlag(v, name, who, f, next, Subject.isPlayer(who) ? ProtectPanels.playerName(area, Subject.playerId(who)) : null);
                        refresh.run();
                    }; }
                case "member" -> { Member m = a.members().get(s.member());
                    long nowSec = System.currentTimeMillis() / 1000;
                    Component access = m.until() == 0 ? lang.component(p, "access.forever")
                            : lang.component(p, "menu.access-left", "time", plugin.duration(p, Math.max(0, m.until() - nowSec)));
                    icon = item(plugin, m.role() == Member.Role.MANAGER ? Material.GOLDEN_HELMET : Material.IRON_PICKAXE, Component.text(m.name()),
                            withLock(List.of(lang.component(p, "role." + m.role().key()), lang.component(p, "role-desc." + m.role().key()), access,
                                    lang.component(p, "menu.click-member"), lang.component(p, "menu.click-access")), locked));
                    UUID id = m.id();
                    guarded = (v, c) -> {
                        if (c != null && c.isShiftClick() && c.isLeftClick()) {
                            plugin.change(v, name, x -> { Member now = x.members().get(id);
                                return now == null ? null : x.withMember(now.withUntil(nextUntil(now.until(), System.currentTimeMillis() / 1000))); });
                            refresh.run();
                            return;
                        }
                        if (c != null && c.isRightClick()) {
                            later(plugin, v, () -> { v.closeInventory();
                                plugin.core().dialogs().confirm(plugin.owner, v, lang.ref("menu.remove-title"), lang.plain(v, "menu.remove-question", "player", m.name(), "area", name),
                                        () -> { plugin.change(v, name, x -> x.withoutMember(id)); again(plugin, v); }, () -> again(plugin, v),
                                        viewer -> PanelAccess.allowed(viewer, plugin.area(name), false)); });
                            return;
                        }
                        plugin.change(v, name, x -> { Member now = x.members().get(id);
                            return now == null ? null : x.withMember(now.withRole(now.role() == Member.Role.BUILDER ? Member.Role.MANAGER : Member.Role.BUILDER)); });
                        refresh.run();
                    }; }
                case "add" -> { UUID id = s.member(); String online = onlineNames.get(id);
                    icon = item(plugin, Material.PLAYER_HEAD, Component.text(online), withLock(List.of(lang.component(p, "menu.add-builder")), locked));
                    guarded = (v, c) -> { plugin.addMember(v, name, id, online, Member.Role.BUILDER); refresh.run(); }; }
                case "add-name" -> { icon = picker ? item(plugin, Material.PLAYER_HEAD, lang.component(p, "menu.add-pick"), withLock(List.of(lang.component(p, "menu.add-pick-desc")), locked))
                        : item(plugin, Material.WRITABLE_BOOK, lang.component(p, "menu.add-name"), withLock(List.of(lang.component(p, "menu.add-name-desc")), locked));
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory(); plugin.addPlayers(v, name); }); }
                case "preset" -> { String chosen = state.preset(me);
                    icon = item(plugin, Material.BOOK, lang.component(p, "menu.preset"), List.of(lang.component(p, "preset." + chosen), lang.component(p, "menu.click-switch")));
                    guarded = (v, c) -> { state.nextPreset(v.getUniqueId()); refresh.run(); }; }
                case "preset-apply" -> { String chosen = state.preset(me);
                    icon = item(plugin, Material.WRITABLE_BOOK, lang.component(p, "menu.preset-apply", "preset", lang.plain(p, "preset." + chosen)), withLock(null, locked));
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory();
                        plugin.core().dialogs().confirm(plugin.owner, v, lang.ref("menu.preset-confirm-title"),
                                ProtectPlugin.presetConfirmation(lang, v, name, chosen),
                                () -> { plugin.change(v, name, x -> x.withFlags(Presets.of(chosen))); again(plugin, v); },
                                () -> again(plugin, v), viewer -> PanelAccess.allowed(viewer, plugin.area(name), false)); }); }
                case "show" -> { icon = item(plugin, Material.GLOWSTONE_DUST, lang.component(p, "menu.show"), null);
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory(); plugin.show(v, name); }); }
                case "tp" -> { adminOnly = true; icon = item(plugin, Material.ENDER_PEARL, lang.component(p, "menu.tp"), null);
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory(); plugin.teleport(v, name); }); }
                case "delete" -> { adminOnly = true; icon = item(plugin, Material.TNT, lang.component(p, "menu.delete"), null);
                    guarded = (v, c) -> later(plugin, v, () -> { v.closeInventory();
                        plugin.core().dialogs().confirm(plugin.owner, v, lang.ref("delete.title"), lang.plain(v, "delete.question", "area", name),
                                () -> { if (plugin.remove(v, name)) state.select(v.getUniqueId(), null); again(plugin, v); },
                                () -> again(plugin, v), PanelAccess::admin); }); }
                case "list" -> { icon = item(plugin, Material.ARROW, lang.component(p, "menu.areas"), null);
                    guarded = (v, c) -> { state.select(v.getUniqueId(), null); later(plugin, v, () -> openList(plugin, v)); }; }
                case "close" -> { icon = item(plugin, Material.BARRIER, lang.component(p, "menu.close"), null);
                    guarded = (v, c) -> later(plugin, v, v::closeInventory); }
                default -> {
                    if (s.action().startsWith("page.")) {
                        MenuState.Page target = MenuState.Page.parse(s.action().substring(5));
                        icon = item(plugin, target == page ? Material.LIME_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE,
                                lang.component(p, "menu.tab." + target.key(), "count", a.members().size()), null);
                        guarded = (v, c) -> { state.page(v.getUniqueId(), target); refresh.run(); };
                    }
                }
            }
            if (icon == null) continue;
            if (s.action().equals("list") || s.action().equals("close")) { chest.put(s.index(), icon, guarded); continue; }
            // a locked tile stays visible with its state and the reason; a click only repeats the reason
            if (lock != null) { SetRights.Denial why = lock; guarded = (v, c) -> SetRights.tell(lang, v, why); }
            boolean onlyAdmins = adminOnly;
            BiConsumer<Player, ClickType> run = guarded;
            chest.put(s.index(), icon, (v, c) -> {
                if (!PanelAccess.allowed(v, plugin.area(name), onlyAdmins)) { v.closeInventory(); plugin.lang().send(v, "no-permission"); return; }
                run.accept(v, c);
            });
        }
        p.openInventory(chest.inventory);
    }

    // ---- the public region (0.7.0) ------------------------------------------------------------------------------------

    /** The first slot of the flag (or list, or group) tiles on the public page. */
    static final int PUBLIC_FIRST = 20;

    /**
     * The public region's page: top row world, switch, copy, reset, info, the parts flags / lists / groups and the
     * subject; the flag groups below it; then the tiles of the chosen part; the bottom row back to the list and close.
     */
    static List<Slot> publicLayout(MenuState.Page page, Flag.Group group, PublicRegion r) {
        List<Slot> out = new ArrayList<>();
        String[] top = {"pworld", "pswitch", "pcopy", "pclear", "pinfo"};
        for (int i = 0; i < top.length; i++) out.add(new Slot(i, top[i]));
        out.add(new Slot(5, "ppage", null, null, null, MenuState.Page.FLAGS.key()));
        out.add(new Slot(6, "ppage", null, null, null, MenuState.Page.RULES.key()));
        out.add(new Slot(7, "ppage", null, null, null, MenuState.Page.PEOPLE.key()));
        int s = PUBLIC_FIRST;
        switch (page) {
            case RULES -> { for (ListRule l : ListRule.values()) if (PublicRegion.offered(l)) out.add(new Slot(s++, "plist", null, null, null, l.key)); }
            case PEOPLE -> {
                for (Group g : r.groups().values()) { if (s >= 44) break; out.add(new Slot(s++, "pgroup", null, null, null, g.name())); }
                out.add(new Slot(44, "pgroup-new"));
            }
            default -> {
                out.add(new Slot(8, "psubject"));
                int gs = 9;
                for (Flag.Group g : Flag.Group.values()) out.add(new Slot(gs++, "pflags", null, g, null));
                for (Flag f : PublicRegion.flags(group)) { if (s >= NAV) break; out.add(new Slot(s++, "pflag", f, group, null)); }
            }
        }
        out.add(new Slot(NAV, "list"));
        out.add(new Slot(53, "close"));
        return out;
    }

    private static void openPublic(ProtectPlugin plugin, Player p) {
        Lang lang = plugin.lang();
        MenuState state = plugin.panels().state();
        UUID me = p.getUniqueId();
        String world = plugin.panels().publicWorldFor(p);
        PublicRegion r = plugin.panels().pub(world);
        MenuState.Page page = state.publicPage(me);
        Flag.Group group = state.group(me);
        List<String> subjects = ProtectPanels.publicSubjects(r);
        String who = subjects.contains(state.subject(me)) ? state.subject(me) : Subject.EVERYONE;
        SetRights.Denial lock = SetRights.publicLock(p);
        List<Component> locked = lockLines(plugin, p, lock);
        AreaChest chest = create(plugin, lang.component(p, "menu.public.title", "world", world));
        chest.notice(plugin, p);
        Runnable refresh = () -> again(plugin, p);
        if (page == MenuState.Page.FLAGS && !plugin.offeredFlags().isEmpty())
            chest.button(plugin, p, 52, Material.WRITABLE_BOOK, "menu.plugins-tile", () -> publicPlugins(plugin, p, world, who, null));
        for (Slot s : publicLayout(page, group, r)) {
            ItemStack icon = null;
            BiConsumer<Player, ClickType> run = null;
            SetRights.Denial tileLock = lock;
            switch (s.action()) {
                case "pworld" -> {
                    List<String> worlds = plugin.publicWorlds().isEmpty() ? List.of(world) : plugin.publicWorlds();
                    icon = item(plugin, Material.GRASS_BLOCK, lang.component(p, "menu.public.world"), List.of(Component.text(world), lang.component(p, "menu.click-switch")));
                    tileLock = null;
                    run = (v, c) -> {
                        int i = Math.max(0, worlds.indexOf(world));
                        int next = c != null && c.isRightClick() ? (i + worlds.size() - 1) % worlds.size() : (i + 1) % worlds.size();
                        state.publicWorld(v.getUniqueId(), worlds.get(next));
                        refresh.run();
                    };
                }
                case "pswitch" -> {
                    List<String> shown = ProtectPlugin.blocking(r, plugin.pluginRules());
                    List<Component> lore = new ArrayList<>();
                    lore.add(lang.component(p, r.active() ? "menu.public.state-on" : r.anything() ? "menu.public.state-ready" : "menu.public.state-off", "count", r.setCount(), "world", world));
                    if (!r.active() && !shown.isEmpty()) lore.add(lang.component(p, "menu.public.blocks", "flags", String.join(", ", shown)));
                    lore.add(lang.component(p, r.active() ? "menu.public.off-desc" : "menu.public.on-desc"));
                    icon = item(plugin, r.active() ? Material.LIME_DYE : Material.GRAY_DYE, lang.component(p, r.active() ? "menu.public.switch-off" : "menu.public.switch-on"), withLock(lore, locked));
                    boolean on = r.active();
                    run = (v, c) -> {
                        if (on) { plugin.changePublic(v, world, x -> x.withActive(false)); refresh.run(); return; }
                        // what blocks is read again at the click: a change since the chest opened is asked about too
                        List<String> blocking = ProtectPlugin.blocking(plugin.panels().pub(world), plugin.pluginRules());
                        String stamp = plugin.panels().pub(world).blockingStamp();
                        if (blocking.isEmpty()) { plugin.changePublic(v, world, x -> x.withActive(true)); refresh.run(); return; }
                        // asks once, with the list of what it blocks for players everywhere outside the areas
                        later(plugin, v, () -> { v.closeInventory();
                            plugin.core().dialogs().confirm(plugin.owner, v, lang.ref("menu.public.confirm-title"),
                                    lang.plain(v, "menu.public.confirm", "world", world, "flags", String.join(", ", blocking)),
                                    () -> {
                                        if (plugin.panels().pub(world).blockingStamp().equals(stamp) && ProtectPlugin.blocking(plugin.panels().pub(world), plugin.pluginRules()).equals(blocking)) plugin.changePublic(v, world, x -> x.withActive(true));
                                        else plugin.panels().state().notice(v.getUniqueId(), lang.plain(v, "menu.public.changed"));
                                        again(plugin, v);
                                    }, () -> again(plugin, v), viewer -> SetRights.may(viewer, SetRights.Edit.PUBLIC.node())); });
                    };
                }
                case "pcopy" -> {
                    icon = item(plugin, Material.MAP, lang.component(p, "menu.public.copy"), withLock(List.of(lang.component(p, "menu.public.copy-desc")), locked));
                    run = (v, c) -> later(plugin, v, () -> { v.closeInventory();
                        plugin.core().dialogs().confirm(plugin.owner, v, lang.ref("menu.public.copy"), lang.plain(v, "menu.public.copy-question", "world", world),
                                () -> { plugin.copyPublic(v, world); again(plugin, v); }, () -> again(plugin, v), viewer -> SetRights.may(viewer, SetRights.Edit.PUBLIC.node())); });
                }
                case "pclear" -> {
                    icon = item(plugin, Material.TNT, lang.component(p, "menu.public.reset"), withLock(List.of(lang.component(p, "menu.public.reset-question", "world", world)), locked));
                    run = (v, c) -> later(plugin, v, () -> { v.closeInventory();
                        plugin.core().dialogs().confirm(plugin.owner, v, lang.ref("menu.public.reset"), lang.plain(v, "menu.public.reset-question", "world", world),
                                () -> { plugin.resetPublic(v, world); again(plugin, v); }, () -> again(plugin, v),
                                viewer -> SetRights.may(viewer, SetRights.Edit.PUBLIC.node())); });
                }
                case "pinfo" -> {
                    tileLock = null;
                    icon = item(plugin, Material.BOOK, lang.component(p, "menu.public.about"), List.of(lang.component(p, "menu.public.line"),
                            lang.component(p, "menu.public.hidden-desc", "flags", String.join(", ", PublicRegion.HIDDEN.stream().map(f -> lang.plain(p, "flag." + f.key)).toList()))));
                }
                case "ppage" -> {
                    tileLock = null;
                    MenuState.Page target = MenuState.Page.parse(s.key());
                    String label = target == MenuState.Page.FLAGS ? "menu.tab.flags" : target == MenuState.Page.RULES ? "menu.public.lists" : "menu.public.groups";
                    icon = item(plugin, target == page ? Material.LIME_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE, lang.component(p, label), null);
                    run = (v, c) -> { state.publicPage(v.getUniqueId(), target); refresh.run(); };
                }
                case "psubject" -> {
                    tileLock = null;
                    icon = item(plugin, Material.PLAYER_HEAD, lang.component(p, "menu.flags-for"), List.of(
                            Component.text(Subject.EVERYONE.equals(who) ? lang.plain(p, "subject.everyone") : lang.plain(p, "subject.group", "group", Subject.group(who))),
                            lang.component(p, "menu.click-cycle-subject")));
                    run = (v, c) -> {
                        int i = subjects.indexOf(who);
                        int next = c != null && c.isRightClick() ? (i + subjects.size() - 1) % subjects.size() : (i + 1) % subjects.size();
                        state.subject(v.getUniqueId(), subjects.get(next));
                        refresh.run();
                    };
                }
                case "pflags" -> {
                    tileLock = null;
                    Flag.Group g = s.group();
                    icon = item(plugin, g == group ? Material.ENCHANTED_BOOK : Material.BOOK, lang.component(p, "group." + g.key()), List.of(lang.component(p, "menu.click-open")));
                    run = (v, c) -> { state.group(v.getUniqueId(), g); refresh.run(); };
                }
                case "pflag" -> {
                    Flag f = s.flag();
                    Map<Flag, FlagState> set = ProtectPanels.publicSet(r, who);
                    FlagState st = set.getOrDefault(f, FlagState.INHERIT);
                    if (tileLock == null) tileLock = SetRights.flagLock(p, f, set);
                    List<Component> lore = new ArrayList<>(List.of(lang.component(p, st == FlagState.INHERIT ? "menu.public.unset" : "state." + st.key()), lang.component(p, "flag-desc." + f.key)));
                    if (f.parent() != null && st == FlagState.INHERIT) lore.add(lang.component(p, "menu.follows", "parent", lang.plain(p, "flag." + f.parent().key)));
                    lore.add(lang.component(p, "menu.click-cycle"));
                    Component title = lang.component(p, "flag." + f.key);
                    if (f.depth() > 0) title = Component.text("  ".repeat(f.depth()) + "- ").append(title);
                    icon = item(plugin, wool(st), title, withLock(lore, lockLines(plugin, p, tileLock)));
                    // cycles from the state at the click, not from the one drawn
                    run = (v, c) -> { plugin.changePublic(v, world, x -> ProtectPanels.withPublicFlag(x, who, f, cycle(ProtectPanels.publicSet(x, who).getOrDefault(f, FlagState.INHERIT), c))); refresh.run(); };
                }
                case "plist" -> {
                    ListRule l = ListRule.byKey(s.key());
                    ListRule.Value v0 = r.list(l);
                    if (tileLock == null) tileLock = SetRights.listLock(p, l);
                    List<Component> lore = new ArrayList<>();
                    if (l.moded) lore.add(lang.component(p, "menu.public.deny-only"));
                    lore.add(Component.text(v0.items().isEmpty() ? "-" : String.join(", ", v0.items().subList(0, Math.min(6, v0.items().size()))) + (v0.items().size() > 6 ? " ..." : "")));
                    lore.add(lang.component(p, "list-desc." + l.key));
                    lore.add(lang.component(p, "menu.click-open"));
                    icon = item(plugin, Material.CHEST, lang.component(p, "list." + l.key), withLock(lore, lockLines(plugin, p, tileLock)));
                    run = (v, c) -> {
                        later(plugin, v, () -> entries(plugin, v, world, true, l));
                    };
                }
                case "pgroup" -> {
                    Group g = r.groups().get(s.key());
                    if (g == null) break;
                    String gk = g.name();
                    icon = item(plugin, Material.BLUE_BANNER, Component.text(gk), withLock(List.of(
                            lang.component(p, "menu.public.chest-group", "node", g.permission().isEmpty() ? "-" : g.permission(), "count", g.rights().size()),
                            lang.component(p, "menu.public.click-group")), locked));
                    run = (v, c) -> {
                        if (c != null && c.isShiftClick() && c.isRightClick()) {
                            later(plugin, v, () -> { v.closeInventory();
                                plugin.core().dialogs().confirm(plugin.owner, v, lang.ref("menu.group-delete"), lang.plain(v, "menu.group-delete-question", "group", gk),
                                        () -> { plugin.changePublic(v, world, x -> x.withoutGroup(gk)); again(plugin, v); }, () -> again(plugin, v),
                                        viewer -> SetRights.may(viewer, SetRights.Edit.PUBLIC.node())); });
                            return;
                        }
                        if (c != null && c.isRightClick()) {
                            later(plugin, v, () -> { v.closeInventory(); plugin.askPublic(v, "menu.group-permission", g.permission(), text -> {
                                String node = text == null ? "" : text.trim();
                                if (!node.isEmpty() && !node.matches("[A-Za-z0-9_.*-]{1,96}")) return lang.plain(v, "bad-node");
                                plugin.changePublic(v, world, x -> x.groups().containsKey(gk) ? x.withGroup(x.groups().get(gk).withPermission(node)) : null);
                                return null;
                            }); });
                            return;
                        }
                        state.subject(v.getUniqueId(), Subject.own(gk));
                        state.publicPage(v.getUniqueId(), MenuState.Page.FLAGS);
                        refresh.run();
                    };
                    // choosing the group's flags is reading; changing it needs the public edit right (checked by the change)
                    tileLock = null;
                }
                case "pgroup-new" -> {
                    icon = item(plugin, Material.LOOM, lang.component(p, "menu.group-new"), withLock(List.of(lang.component(p, "menu.public.groups-desc")), locked));
                    run = (v, c) -> later(plugin, v, () -> { v.closeInventory(); plugin.askPublicGroupName(v, world); });
                }
                case "list" -> { tileLock = null; icon = item(plugin, Material.ARROW, lang.component(p, "menu.areas"), null);
                    run = (v, c) -> { state.select(v.getUniqueId(), null); later(plugin, v, () -> openList(plugin, v)); }; }
                case "close" -> { tileLock = null; icon = item(plugin, Material.BARRIER, lang.component(p, "menu.close"), null);
                    run = (v, c) -> later(plugin, v, v::closeInventory); }
                default -> { }
            }
            if (icon == null) continue;
            if (run == null) { chest.put(s.index(), icon, null); continue; }
            // a locked tile stays visible with its state and the reason; a click only repeats the reason
            if (tileLock != null) { SetRights.Denial why = tileLock; run = (v, c) -> SetRights.tell(lang, v, why); }
            BiConsumer<Player, ClickType> action = run;
            chest.put(s.index(), icon, (v, c) -> {
                if (!plugin.isEnabled() || !plugin.panels().access(v)) { v.closeInventory(); plugin.lang().send(v, "no-permission"); return; }
                action.accept(v, c);
            });
        }
        p.openInventory(chest.inventory);
    }

    /**
     * The lock of a tile for the viewer: the area edit, value, list or flag it changes (a parent flag also by a child that
     * follows it), the preset it applies, or the people it adds. Null for a tile the viewer may use (and for navigation).
     */
    static SetRights.Denial lockOf(ProtectPlugin plugin, Player p, Area area, String subject, Slot s) {
        return switch (s.action()) {
            case "shape" -> SetRights.editLock(p, SetRights.Edit.SHAPE);
            case "radius", "radius-exact" -> SetRights.editLock(p, SetRights.Edit.RADIUS);
            case "centre" -> SetRights.editLock(p, SetRights.Edit.CENTRE);
            case "height", "min-y", "max-y" -> SetRights.editLock(p, SetRights.Edit.HEIGHT);
            case "yield-estate" -> SetRights.editLock(p, SetRights.Edit.YIELD);
            case "difficulty" -> SetRights.editLock(p, SetRights.Edit.DIFFICULTY);
            case "member", "add", "add-name" -> SetRights.editLock(p, SetRights.Edit.PEOPLE);
            case "group-new" -> SetRights.editLock(p, SetRights.Edit.GROUPS);
            case "rule" -> SetRights.valueLock(p, Rule.byKey(s.key()));
            case "list-rule" -> SetRights.listLock(p, ListRule.byKey(s.key()));
            case "flag" -> SetRights.flagLock(p, s.flag(), plugin.panels().setOf(area, subject));
            case "preset-apply" -> plugin.panels().presetLock(p, area, plugin.panels().state().preset(p.getUniqueId()));
            default -> null;
        };
    }

    /** The lore lines of a lock: the reason and, for admins, the node. */
    static List<Component> lockLines(ProtectPlugin plugin, Player p, SetRights.Denial lock) {
        if (lock == null) return List.of();
        List<Component> out = new ArrayList<>();
        out.add(Component.text(SetRights.reason(plugin.lang(), p, lock), net.kyori.adventure.text.format.NamedTextColor.RED));
        String node = SetRights.nodeLine(plugin.lang(), p, lock);
        if (node != null) out.add(Component.text(node, net.kyori.adventure.text.format.NamedTextColor.GRAY));
        return out;
    }

    /** The lore with the lock lines after its first line (the state or value), so the cut at 8 lines never hides them. */
    static List<Component> withLock(List<Component> lore, List<Component> lock) {
        if (lock.isEmpty()) return lore;
        List<Component> out = new ArrayList<>();
        if (lore != null && !lore.isEmpty()) out.add(lore.getFirst());
        out.addAll(lock);
        if (lore != null && lore.size() > 1) out.addAll(lore.subList(1, lore.size()));
        return out;
    }

    static String subjectLabel(ProtectPlugin plugin, Player p, Area area, String subject) {
        Lang lang = plugin.lang();
        if (Subject.EVERYONE.equals(subject)) return lang.plain(p, "subject.everyone");
        if (Subject.MEMBERS.equals(subject)) return lang.plain(p, "subject.members");
        if (Subject.NON_MEMBERS.equals(subject)) return lang.plain(p, "subject.non-members");
        if (Subject.isOwn(subject)) return lang.plain(p, "subject.group", "group", Subject.group(subject));
        if (Subject.isGlobal(subject)) return lang.plain(p, "subject.global", "group", Subject.group(subject));
        String n = ProtectPanels.playerName(area, Subject.playerId(subject));
        return lang.plain(p, "subject.player", "player", n == null ? subject.substring(2, 10) : n);
    }

    /** Clicks in the chest menu: always cancelled; the slot's action runs (each action checks the rights again). */
    static final class Clicks implements Listener {
        @EventHandler
        public void click(InventoryClickEvent e) {
            if (!(e.getInventory().getHolder() instanceof AreaChest chest)) return;
            e.setCancelled(true);
            if (!(e.getWhoClicked() instanceof Player p) || e.getRawSlot() < 0 || e.getRawSlot() >= SIZE) return;
            BiConsumer<Player, ClickType> action = chest.actions.get(e.getRawSlot());
            if (action != null) action.accept(p, e.getClick());
        }

        @EventHandler
        public void drag(InventoryDragEvent e) {
            if (e.getInventory().getHolder() instanceof AreaChest) e.setCancelled(true);
        }
    }
}
