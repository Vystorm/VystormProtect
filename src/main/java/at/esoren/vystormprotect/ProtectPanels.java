package at.esoren.vystormprotect;

import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.PanelsInterface;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * The one menu of the plugin as one Core panel ({@code protect}). Left: the list of areas (name, shape, radius, world, a
 * "here" badge for the area the viewer stands in), "New area here", "Protect the spawn" while this world has no spawn
 * area, and the plugin part (bypass, the three switches). Right: the selected area with four tabs, Settings, Flags,
 * People and More. The selected area and tab live in {@link MenuState} per player, so a refresh, the chest fallback
 * ({@link AreaChest}) and the next {@code /protect} show the same place. Managers of an area (no admin permission) see
 * only the areas they manage, without kind, priority, rename, teleport, delete and the plugin part.
 */
final class ProtectPanels {
    static final String PANEL = "protect";
    static final int SLIDER_MAX = 512, SLIDER_STEP = 8, NEW_RADIUS = 32, MAX_ONLINE = 18;

    private final ProtectPlugin plugin;
    private final Panels panels;
    private final MenuState state = new MenuState();

    ProtectPanels(ProtectPlugin plugin, PanelsInterface part) {
        this.plugin = plugin;
        this.panels = part == null ? null : part.of(plugin.owner);
    }

    MenuState state() { return state; }

    void register() { panels.register(PANEL, spec(plugin.lang())); }

    PanelSpec spec(Lang lang) {
        return PanelSpec.builder(lang.ref("menu.title"))
                .access(p -> access(p) || plugin.isEnabled() && p.hasPermission(ProtectPlugin.BYPASS))
                .menu(MenuCategory.ADMIN, Material.SHIELD, lang.ref("menu.entry"))
                .dialogFallback(true)
                .fallback(p -> AreaChest.open(plugin, p))
                .render(this::render).build();
    }

    static boolean admin(Player p) { return p != null && p.hasPermission(ProtectPlugin.ADMIN); }

    /** Admins, and managers of at least one area. */
    boolean access(Player p) { return plugin.isEnabled() && (admin(p) || managesAny(plugin.areas(), p)); }

    static boolean managesAny(Collection<Area> areas, Player p) {
        if (p == null) return false;
        for (Area a : areas) if (manager(p, a)) return true;
        return false;
    }

    /** Groups with the menu right, set by the plugin (they need the guard's player views). */
    static volatile java.util.function.BiPredicate<Player, Area> MANAGES = (p, a) -> false;

    /** In the built-in manager group, holding {@code vystormprotect.manage.<area>}, or in a group of the area with the menu right. */
    static boolean manager(Player p, Area a) {
        return p != null && a != null && (a.managedBy(p.getUniqueId()) || p.hasPermission(ProtectPlugin.manageNode(a.name())) || MANAGES.test(p, a));
    }

    /** Admins may do everything; managers what is not {@code adminOnly}, in their own areas. */
    static boolean allowed(Player p, Area a, boolean adminOnly) {
        return a != null && (admin(p) || !adminOnly && manager(p, a));
    }

    /** The areas the viewer may open, in decision order. */
    static List<Area> visible(Collection<Area> all, Player p) {
        List<Area> out = new ArrayList<>();
        for (Area a : AreaIndex.of(all).areas()) if (allowed(p, a, false)) out.add(a);
        return out;
    }

    /** The first of the areas that contains the viewer, or null. */
    static Area standing(List<Area> areas, Player p) {
        Location l = p == null ? null : p.getLocation();
        if (l == null || l.getWorld() == null) return null;
        for (Area a : areas) if (a.world().equals(l.getWorld().getName()) && a.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ())) return a;
        return null;
    }

    /** The remembered area when the viewer may still open it, else the one they stand in, else the first. */
    static Area chosen(List<Area> areas, String remembered, Area here) {
        for (Area a : areas) if (a.name().equals(remembered)) return a;
        if (here != null) return here;
        return areas.isEmpty() ? null : areas.getFirst();
    }

    Area selectedFor(Player p) {
        List<Area> visible = visible(plugin.areas(), p);
        return chosen(visible, state.selected(p.getUniqueId()), standing(visible, p));
    }

    /** Opens the one menu; the chest fallback when no screen can open. */
    void open(Player p) {
        PanelOpenResult result = panels == null ? PanelOpenResult.NONE : panels.open(p, PANEL);
        if (result == null || result == PanelOpenResult.NONE) AreaChest.open(plugin, p);
    }

    /** Opens the menu with this area selected (remembered before {@code open}, for the chest fallback too). */
    void open(Player p, String area, MenuState.Page page) {
        state.select(p.getUniqueId(), area);
        state.page(p.getUniqueId(), page);
        open(p);
    }

    void refreshAll() {
        if (panels == null) return;
        try { panels.refreshAll(PANEL); } catch (RuntimeException ignored) { }
    }

    void forget(UUID id) { state.forget(id); }

    // ---- the panel ---------------------------------------------------------------------------------------------------

    private Result act(PanelAction a, String name, boolean adminOnly, UnaryOperator<Area> change) {
        Player v = a.player();
        Area x = plugin.area(name);
        if (x == null) return Result.error(plugin.lang().plain(v, "unknown-area", "area", name));
        if (!plugin.isEnabled() || !allowed(v, x, adminOnly)) return Result.error(plugin.lang().plain(v, "no-permission"));
        // the same check commit makes, here so that the screen shows the reason in place of "see the chat"
        Area next = change.apply(x);
        SetRights.Denial denied = next == null ? null : SetRights.check(v, x, next, plugin.groups(), Limits.radiusCap(v, plugin.maxRadius(), plugin.managerRadius()));
        if (denied != null) return Result.error(SetRights.reason(plugin.lang(), v, denied));
        if (!plugin.change(v, name, change)) return Result.error(plugin.lang().plain(v, "menu.not-saved"));
        a.refresh();
        return Result.ok();
    }

    /** A control the viewer may not use: disabled, with the reason (and the node for admins) under its description. */
    private <T extends Ui.Element<T>> T locked(T element, Player viewer, Object description, SetRights.Denial lock) {
        if (lock == null) return element;
        return element.disabled(true).tooltip(SetRights.tooltip(plugin.lang(), viewer, description, lock));
    }

    /** The flags the subject's rule set holds in this area (what a row changes). */
    Map<Flag, FlagState> setOf(Area area, String subject) {
        if (Subject.EVERYONE.equals(subject)) return area.flags();
        if (Subject.MEMBERS.equals(subject)) return area.extra().members();
        if (Subject.NON_MEMBERS.equals(subject)) return area.extra().nonMembers();
        if (Subject.isOwn(subject)) { Group g = area.group(Subject.group(subject)); return g == null ? Map.of() : g.rights(); }
        if (Subject.isGlobal(subject)) { Group g = plugin.groups().get(Subject.group(subject)); return g == null ? Map.of() : g.rights(); }
        Area.PlayerEntry e = area.extra().players().get(Subject.playerId(subject));
        return e == null ? Map.of() : e.flags();
    }

    private Result adminOnly(PanelAction a, Runnable run) {
        if (!plugin.isEnabled() || !admin(a.player())) return Result.error(plugin.lang().plain(a.player(), "no-permission"));
        run.run();
        a.refresh();
        return Result.ok();
    }

    Panel render(PanelContext ctx) {
        Lang lang = plugin.lang();
        Player p = ctx.player();
        boolean admin = admin(p);
        List<Area> visible = visible(plugin.areas(), p);
        if (!admin && visible.isEmpty() && p != null && p.hasPermission(ProtectPlugin.BYPASS))
            return Panel.page(lang.ref("menu.title")).child(pluginPart(ctx, p));
        Area here = standing(visible, p);
        boolean publicSelected = p != null && PUBLIC_KEY.equals(state.selected(p.getUniqueId()));
        Area sel = publicSelected ? null : chosen(visible, p == null ? null : state.selected(p.getUniqueId()), here);
        List<Ui.Element<?>> top = new ArrayList<>();
        String notice = p == null ? null : state.notice(p.getUniqueId());
        if (notice != null) top.add(Ui.text(notice).style(Ui.TextStyle.WARN).id("notice"));
        if (admin && plugin.hintFor(p)) {
            top.add(Ui.section(lang.ref("hint.title")).list()
                    .child(Ui.text(lang.ref("hint.text")))
                    .child(Ui.button("hint-spawn").label(ctx.text("hint.spawn", "radius", plugin.defaultRadius())).primary().onClick(a -> adminOnly(a, () -> {
                        plugin.protectSpawn(a.player(), plugin.defaultRadius());
                        state.select(a.player().getUniqueId(), plugin.spawnName(a.player().getWorld().getName()));
                    })))
                    .child(Ui.button("hint-choose").label(lang.ref("hint.choose")).onClick(a -> { a.closeAndThen(plugin::askSpawnRadius); return Result.ok(); }))
                    .child(Ui.button("hint-later").label(lang.ref("hint.later")).ghost().onClick(a -> { plugin.dismissHint(a.player()); a.refresh(); return Result.ok(); })));
        }
        Ui.Box left = Ui.col().gap(6);
        left.grow(2);
        left.child(listOf(ctx, visible, publicSelected ? null : sel, here, publicSelected));
        Ui.Section tools = Ui.section(lang.ref("menu.tools")).list();
        if (admin) {
            tools.child(Ui.button("new").label(lang.ref("menu.new")).primary().tooltip(ctx.text("menu.new-desc", "radius", plugin.defaultRadius()))
                    .onClick(a -> { if (!admin(a.player())) return Result.error(lang.plain(a.player(), "no-permission")); a.closeAndThen(plugin::newAreaHere); return Result.ok(); }));
            String world = p == null || p.getWorld() == null ? null : p.getWorld().getName();
            if (world != null && ProtectPlugin.spawnIn(plugin.areas(), world) == null)
                tools.child(Ui.button("spawn").label(lang.ref("menu.spawn")).tooltip(lang.ref("hint.spawn-hover")).onClick(a -> adminOnly(a, () -> {
                    plugin.protectSpawn(a.player(), plugin.defaultRadius());
                    state.select(a.player().getUniqueId(), plugin.spawnName(a.player().getWorld().getName()));
                })));
            tools.child(Ui.button("flight-repair").label(lang.ref("qol.flight")).onClick(a -> {
                if (!admin(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
                a.closeAndThen(v -> AreaChest.flightPicker(plugin, v));
                return Result.ok();
            }));
            left.child(tools);
        }
        Ui.Section own = pluginPart(ctx, p);
        if (own != null) left.child(own);
        if (admin) left.child(globalGroups(ctx));
        Ui.Box right = Ui.col().gap(6);
        right.grow(3);
        if (publicSelected) publicPage(ctx, right);
        else if (sel == null) right.child(Ui.text(lang.ref(admin ? "menu.pick-new" : "menu.pick")).style(Ui.TextStyle.MUTED));
        else area(ctx, right, sel, admin);
        top.add(Ui.tabs("navigation").tab("protect", lang.ref("menu.title"), Ui.row().gap(8).children(left, right))
                .lazyTab("hub", lang.ref("qol.hub")).select("protect").onTab((a, tab) -> {
                    if ("hub".equals(tab)) a.closeAndThen(v -> v.performCommand("vmenu"));
                    return Result.ok();
                }));
        return Panel.page(lang.ref("menu.title")).subtitle(ctx.text("menu.subtitle", "count", visible.size())).icon(Ui.item(Material.SHIELD))
                .size(Panel.Size.LARGE).children(top.toArray(Ui.Element[]::new));
    }

    private Ui.Element<?> listOf(PanelContext ctx, List<Area> visible, Area sel, Area here, boolean publicSelected) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        String world = publicWorldFor(viewer);
        PublicRegion pr = pub(world);
        // 0.7.0: the public region first, with its state; it stands for the world outside all areas
        Ui.Table table = Ui.table("areas").column("name", lang.ref("menu.areas")).column("info", "").column("add", "").columnWidth(44)
                .empty(lang.ref("menu.none")).selected(publicSelected ? PUBLIC_KEY : sel == null ? null : sel.name())
                .row(Ui.row(PUBLIC_KEY).cell(ctx.text("menu.public.row")).cell(badge(ctx, pr)).cell(""))
                .rows(visible, a -> Ui.row(a.name())
                        .cell(a == here ? ctx.text("menu.name-here", "area", a.name()) : a.name())
                        .cell(ctx.text("menu.area-short", "shape", ctx.text("shape." + a.shape().key()), "radius", a.radius(), "world", a.world(), "kind", a.kind()))
                        .cell(Ui.buttons(Ui.button("add").label(lang.ref("menu.add-quick-label")).icon(Ui.item(Material.PLAYER_HEAD)).tooltip(lang.ref("menu.add-quick"))
                                .onClick(c -> {
                                    if (!allowed(c.player(), plugin.area(a.name()), false)) return Result.error(lang.plain(c.player(), "no-permission"));
                                    SetRights.Denial no = SetRights.editLock(c.player(), SetRights.Edit.PEOPLE);
                                    if (no != null) return Result.error(SetRights.reason(lang, c.player(), no));
                                    String n = a.name();
                                    if (plugin.picker()) return pickPeople(c, n);
                                    state.select(c.player().getUniqueId(), n);
                                    c.closeAndThen(v -> plugin.askMemberName(v, n));
                                    return Result.ok();
                                }))));
        return table
                .onSelect((a, v) -> {
                    if (PUBLIC_KEY.equals(v)) {
                        if (!plugin.isEnabled() || !access(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
                        state.select(a.player().getUniqueId(), PUBLIC_KEY);
                        a.refresh();
                        return Result.ok();
                    }
                    Area x = plugin.area(v);
                    if (!allowed(a.player(), x, false)) return Result.error(lang.plain(a.player(), "no-permission"));
                    state.select(a.player().getUniqueId(), x.name());
                    a.refresh();
                    return Result.ok();
                });
    }

    /** Bypass (with its permission) and the three switches (admins); null when the viewer may use neither. */
    private Ui.Section pluginPart(PanelContext ctx, Player p) {
        Lang lang = plugin.lang();
        boolean bypass = p != null && p.hasPermission(ProtectPlugin.BYPASS), admin = admin(p);
        if (!bypass && !admin) return null;
        Ui.Section s = Ui.section(lang.ref("menu.plugin")).list();
        if (admin && plugin.coreWithoutFlags != null) s.child(Ui.text(ctx.text("legacy-flags", "version", plugin.coreWithoutFlags)));
        if (bypass)
            s.child(Ui.toggle("bypass", lang.ref("menu.bypass")).description(lang.ref("menu.bypass-desc")).value(plugin.guard().bypassOn(p.getUniqueId()))
                    .onChange((a, v) -> { if (v != plugin.guard().bypassOn(a.player().getUniqueId())) plugin.bypass(a.player()); a.refresh(); return Result.ok(); }));
        if (admin)
            for (Feature f : Feature.values())
                s.child(Ui.toggle("switch." + f.id(), lang.ref(f.label())).description(lang.ref(f != Feature.PROTECTION && !plugin.on(Feature.PROTECTION) ? "qol.requires-protection" : f.description())).value(plugin.saved(f))
                        .onChange((a, v) -> {
                            if (!admin(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
                            a.closeAndThen(player -> plugin.menuFeature(player, f, v));
                            return Result.ok();
                        }));
        return s;
    }

    private void area(PanelContext ctx, Ui.Box box, Area area, boolean admin) {
        Lang lang = plugin.lang();
        String n = area.name();
        box.child(Ui.heading(ctx.text("menu.area-title", "area", n)).level(2));
        box.child(Ui.text(ctx.text("menu.area-line", "shape", ctx.text("shape." + area.shape().key()), "radius", area.radius(), "world", area.world(),
                "x", area.x(), "z", area.z(), "kind", area.kind())).style(Ui.TextStyle.MUTED));
        Player viewer = ctx.player();
        MenuState.Page page = viewer == null ? MenuState.Page.SETTINGS : state.page(viewer.getUniqueId());
        box.child(Ui.tabs("page").select(page.key())
                .onTab((a, v) -> { state.page(a.player().getUniqueId(), MenuState.Page.parse(v)); return Result.ok(); })
                .tab(MenuState.Page.SETTINGS.key(), lang.ref("menu.tab.settings"), settings(ctx, area, admin))
                .tab(MenuState.Page.FLAGS.key(), lang.ref("menu.tab.flags"), flags(ctx, area))
                .tab(MenuState.Page.RULES.key(), lang.ref("menu.tab.rules"), rules(ctx, area))
                .tab(MenuState.Page.PEOPLE.key(), ctx.text("menu.tab.people", "count", area.members().size()), people(ctx, area))
                .tab(MenuState.Page.MORE.key(), lang.ref("menu.tab.more"), more(ctx, area, admin)));
    }

    private Ui.Element<?>[] settings(PanelContext ctx, Area area, boolean admin) {
        Lang lang = plugin.lang();
        String n = area.name();
        Player viewer = ctx.player();
        Limits.Limit radiusLimit = Limits.radius(viewer, plugin.maxRadius(), plugin.managerRadius());
        int max = SetRights.radiusMax(area, plugin.maxRadius(), Limits.radiusCap(viewer, plugin.maxRadius(), plugin.managerRadius()));
        SetRights.Denial shapeLock = SetRights.editLock(viewer, SetRights.Edit.SHAPE), radiusLock = SetRights.editLock(viewer, SetRights.Edit.RADIUS),
                centreLock = SetRights.editLock(viewer, SetRights.Edit.CENTRE), heightLock = SetRights.editLock(viewer, SetRights.Edit.HEIGHT);
        Ui.Section size = Ui.section(lang.ref("menu.size")).list();
        if (admin)
            size.child(Ui.input("rename", lang.ref("menu.rename")).tooltip(ProtectPlugin.renameNodes(lang, viewer, area)).value(n).maxLength(32).placeholder(lang.ref("menu.new-name-hint"))
                    .onChange((a, v) -> rename(a, n, v)));
        Object centreNow = ctx.text("menu.centre-now", "x", area.x(), "z", area.z(), "world", area.world());
        size.child(locked(Ui.select("shape", lang.ref("menu.shape")).option("circle", lang.ref("shape.circle")).option("square", lang.ref("shape.square"))
                        .value(area.shape().key()).onChange((a, v) -> act(a, n, false, x -> x.withShape(Shape.parse(v)))), viewer, null, shapeLock))
                .child(locked(radiusSlider(lang, n, area.radius(), max), viewer, null, radiusLock))
                .child(locked(Ui.number("radius-exact", lang.ref("menu.radius-exact")).range(0, max, 1).value(area.radius())
                        .onChange((a, v) -> act(a, n, false, x -> x.withRadius((int) Math.round(v)))), viewer, null, radiusLock))
                .child(locked(Ui.button("centre").label(lang.ref("menu.centre")).tooltip(centreNow)
                        .onClick(a -> { Location l = a.player().getLocation(); return act(a, n, false, x -> x.withCentre(l.getWorld().getName(), l.getBlockX(), l.getBlockZ())); }),
                        viewer, centreNow, centreLock))
                .child(locked(Ui.toggle("height", lang.ref("menu.height")).description(lang.ref("menu.height-desc")).value(area.heightLimited())
                        .onChange((a, v) -> {
                            int y = a.player().getLocation().getBlockY();
                            return act(a, n, false, x -> v ? x.withHeight(y - 8, y + 32) : x.withoutHeight());
                        }), viewer, null, heightLock));
        // where the viewer's radius limit comes from (a limit node, the config cap, or none)
        size.child(Ui.text(ctx.text("menu.radius-cap", "max", radiusLimit.unlimited() ? plugin.maxRadius() : radiusLimit.value(),
                "source", radiusLimit.node() != null ? ctx.text("limit.from-node", "node", radiusLimit.node())
                        : ctx.text(radiusLimit.unlimited() ? "limit.from-free" : "limit.from-config"))).style(Ui.TextStyle.MUTED).id("radius-cap"));
        if (admin && area.priority() != Area.defaultPriority(area.kind())) size.child(Ui.button("default-priority")
                .label(ctx.text("restore-priority", "priority", Area.defaultPriority(area.kind())))
                .onClick(a -> act(a, n, true, x -> x.withPriority(Area.defaultPriority(x.kind())))));
        if (area.heightLimited()) {
            size.child(locked(Ui.number("min-y", lang.ref("menu.min-y")).range(-2048, 4095, 1).value(area.minY())
                    .onChange((a, v) -> act(a, n, false, x -> x.withHeight((int) Math.round(v), x.maxY()))), viewer, null, heightLock));
            size.child(locked(Ui.number("max-y", lang.ref("menu.max-y")).range(-2048, 4095, 1).value(area.maxY())
                    .onChange((a, v) -> act(a, n, false, x -> x.withHeight(x.minY(), (int) Math.round(v)))), viewer, null, heightLock));
        }
        Ui.Section others = Ui.section(lang.ref("menu.others")).list()
                .child(Ui.select("kind", lang.ref("menu.kind")).option("spawn", lang.ref("kind.spawn")).option("safe", lang.ref("kind.safe"))
                        .value(area.kind()).tooltip(lang.ref("menu.kind-desc")).disabled(!admin).onChange((a, v) -> act(a, n, true, x -> x.withKind(v))))
                .child(Ui.number("priority", lang.ref("menu.priority")).range(0, Area.MAX_PRIORITY, 1).value(area.priority())
                        .tooltip(lang.ref("menu.priority-desc")).disabled(!admin).onChange((a, v) -> act(a, n, true, x -> x.withPriority((int) Math.round(v)))))
                .child(locked(Ui.toggle("yield-estate", lang.ref("menu.yield")).description(lang.ref("menu.yield-desc")).value(area.yieldTo().contains("estate"))
                        .onChange((a, v) -> act(a, n, false, x -> {
                            List<String> kinds = new ArrayList<>(x.yieldTo());
                            kinds.remove("estate");
                            if (v) kinds.add("estate");
                            return x.withYieldTo(kinds);
                        })), viewer, null, SetRights.editLock(viewer, SetRights.Edit.YIELD)))
                .child(locked(Ui.input("difficulty", lang.ref("menu.difficulty")).placeholder(lang.ref("menu.difficulty-hint")).maxLength(48).value(area.difficulty())
                        .onChange((a, v) -> act(a, n, false, x -> x.withDifficulty(v))), viewer, null, SetRights.editLock(viewer, SetRights.Edit.DIFFICULTY)));
        // where this area overlaps others: who wins there and why (priority first, then the older area)
        Ui.Section overlaps = Ui.section(lang.ref("menu.overlaps")).list();
        List<AreaIndex.Overlap> ov = AreaIndex.overlaps(area, plugin.areas());
        if (ov.isEmpty()) overlaps.child(Ui.text(lang.ref("menu.overlaps-none")).style(Ui.TextStyle.MUTED).id("overlap-none"));
        for (AreaIndex.Overlap o : ov)
            overlaps.child(Ui.text(ctx.text(o.wins() ? "menu.overlap-wins" : "menu.overlap-loses", "area", o.other().name(),
                    "reason", ProtectPlugin.overlapReason(lang, viewer, area, o))).style(o.wins() ? Ui.TextStyle.MUTED : Ui.TextStyle.WARN).id("overlap." + o.other().name()));
        overlaps.child(Ui.text(lang.ref(admin ? "menu.overlaps-admin" : "menu.overlaps-rule")).style(Ui.TextStyle.MUTED).id("overlap-rule"));
        // 0.7.0: what this area leaves on inherit that the public region of its world sets (while that is on)
        List<String> through = pub(area.world()).fallThrough(area);
        if (!through.isEmpty())
            overlaps.child(Ui.text(ctx.text("menu.public.falls-through", "world", area.world(), "flags", String.join(", ", through))).style(Ui.TextStyle.MUTED).id("overlap-public"));
        return new Ui.Element<?>[]{size, others, overlaps};
    }

    /**
     * The slider's {min, max} for a stored radius: steps of {@link #SLIDER_STEP} on a grid that runs through the radius
     * itself, so the slider shows exactly the stored radius (Core only accepts values on the grid) and a step moves it
     * by {@link #SLIDER_STEP}. The top is the menu cap ({@link #SLIDER_MAX}, or the limit), or the radius when larger.
     */
    static int[] radiusRange(int radius, int maxRadius) {
        int r = Math.max(0, radius);
        int top = Math.max(r, Math.min(SLIDER_MAX, maxRadius));
        int low = r % SLIDER_STEP;
        return new int[]{low, low + (top - low) / SLIDER_STEP * SLIDER_STEP};
    }

    private Ui.Slider radiusSlider(Lang lang, String n, int radius, int max) {
        int[] range = radiusRange(radius, max);
        return Ui.slider("radius", lang.ref("menu.radius")).range(range[0], range[1], SLIDER_STEP).value(Math.max(0, radius)).format("{v}")
                .onChange((a, v) -> act(a, n, false, x -> x.withRadius(Math.min(Math.max(max, x.radius()), (int) Math.round(v)))));
    }

    private Result rename(PanelAction a, String from, String to) {
        Player v = a.player();
        if (!plugin.isEnabled() || !admin(v)) return Result.error(plugin.lang().plain(v, "no-permission"));
        String error = ProtectPlugin.nameProblem(to, plugin.names());
        if (to != null && to.trim().equalsIgnoreCase(from)) return Result.ok();
        if (error != null) return Result.error(plugin.lang().plain(v, error, ProtectPlugin.AREA, to == null ? "" : to.trim().toLowerCase(java.util.Locale.ROOT)));
        String next = to.trim().toLowerCase(java.util.Locale.ROOT);
        if (!plugin.rename(v, from, next)) return Result.error(plugin.lang().plain(v, "menu.not-saved"));
        state.select(v.getUniqueId(), next);
        a.refresh();
        return Result.ok();
    }

    /** The subjects a flag row can be for in this area, in menu order: id and label. */
    List<String[]> subjects(PanelContext ctx, Area area) {
        List<String[]> out = new ArrayList<>();
        out.add(new String[]{Subject.EVERYONE, ctx.text("subject.everyone")});
        out.add(new String[]{Subject.MEMBERS, ctx.text("subject.members")});
        out.add(new String[]{Subject.NON_MEMBERS, ctx.text("subject.non-members")});
        for (Group g : area.groups()) out.add(new String[]{Subject.own(g.name()), ctx.text("subject.group", "group", g.name())});
        for (String g : area.extra().attached()) if (plugin.groups().containsKey(g)) out.add(new String[]{Subject.global(g), ctx.text("subject.global", "group", g)});
        area.extra().players().forEach((id, e) -> out.add(new String[]{Subject.player(id), ctx.text("subject.player", "player", e.name())}));
        for (Member m : members(area)) if (!area.extra().players().containsKey(m.id())) out.add(new String[]{Subject.player(m.id()), ctx.text("subject.player", "player", m.name())});
        return out;
    }

    /** What the subject says about the flag in this area. */
    FlagState stateFor(Area area, String subject, Flag f) {
        if (Subject.EVERYONE.equals(subject)) return area.own(f);
        if (Subject.MEMBERS.equals(subject)) return area.extra().members().getOrDefault(f, FlagState.INHERIT);
        if (Subject.NON_MEMBERS.equals(subject)) return area.extra().nonMembers().getOrDefault(f, FlagState.INHERIT);
        if (Subject.isOwn(subject)) { Group g = area.group(Subject.group(subject)); return g == null ? FlagState.INHERIT : g.right(f); }
        if (Subject.isGlobal(subject)) { Group g = plugin.groups().get(Subject.group(subject)); return g == null ? FlagState.INHERIT : g.right(f); }
        Area.PlayerEntry e = area.extra().players().get(Subject.playerId(subject));
        return e == null ? FlagState.INHERIT : e.flags().getOrDefault(f, FlagState.INHERIT);
    }

    /** Whether the flag's key or its name in the viewer's language contains the filter. */
    boolean matches(PanelContext ctx, Flag f, String filter) {
        if (filter == null || filter.isBlank()) return true;
        String q = filter.trim().toLowerCase(java.util.Locale.ROOT);
        return f.key.contains(q) || ctx.text("flag." + f.key).toLowerCase(java.util.Locale.ROOT).contains(q);
    }

    private Ui.Element<?>[] flags(PanelContext ctx, Area area) {
        Lang lang = plugin.lang();
        String n = area.name();
        Player viewer = ctx.player();
        UUID me = viewer == null ? null : viewer.getUniqueId();
        List<String[]> subjects = subjects(ctx, area);
        String remembered = me == null ? Subject.EVERYONE : state.subject(me);
        String chosen = subjects.stream().anyMatch(x -> x[0].equals(remembered)) ? remembered : Subject.EVERYONE;
        String subject = chosen;
        String filter = me == null ? "" : state.filter(me);
        List<Ui.Element<?>> out = new ArrayList<>();
        Ui.Select who = Ui.select("subject", lang.ref("menu.subject")).tooltip(lang.ref("menu.subject-desc")).value(subject)
                .onChange((a, v) -> { state.subject(a.player().getUniqueId(), v); a.refresh(); return Result.ok(); });
        for (String[] x : subjects) who.option(x[0], x[1]);
        Ui.Section head = Ui.section(lang.ref("menu.flags-for")).list().child(who)
                .child(Ui.input("filter", lang.ref("menu.filter")).placeholder(lang.ref("menu.filter-hint")).maxLength(32).value(filter)
                        .onChange((a, v) -> { state.filter(a.player().getUniqueId(), v); a.refresh(); return Result.ok(); }));
        if (Subject.isGlobal(subject)) head.child(Ui.text(lang.ref("menu.global-note")).style(Ui.TextStyle.MUTED));
        out.add(head);
        boolean globalSubject = Subject.isGlobal(subject);
        Map<Flag, FlagState> set = setOf(area, subject);
        for (Flag.Group g : Flag.Group.values()) {
            Ui.Section s = Ui.section(lang.ref("group." + g.key())).list();
            int shown = 0;
            for (Flag f : g.ordered()) {
                if (!matches(ctx, f, filter)) continue;
                shown++;
                FlagState now = stateFor(area, subject, f);
                SetRights.Denial lock = SetRights.flagLock(viewer, f, set);
                s.child(Ui.select("flag." + f.key, label(ctx, f))
                        .tooltip(lock == null ? new Object[]{tooltip(ctx, f, now)} : SetRights.tooltip(lang, viewer, tooltip(ctx, f, now), lock))
                        .option("deny", lang.ref("state.deny")).option("allow", lang.ref("state.allow")).option("inherit", lang.ref("state.inherit"))
                        .value(now.key()).disabled(globalSubject && !admin(viewer) || lock != null)
                        .onChange((a, v) -> {
                            FlagState st = FlagState.parse(v);
                            if (Subject.isGlobal(subject)) {
                                if (!admin(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
                                Group gr = plugin.groups().get(Subject.group(subject));
                                SetRights.Denial no = gr == null ? null : SetRights.flagLock(a.player(), f, gr.rights());
                                if (no != null) return Result.error(SetRights.reason(lang, a.player(), no));
                                if (!plugin.changeGroup(a.player(), Subject.group(subject), x -> x.withRight(f, st))) return Result.error(lang.plain(a.player(), "menu.not-saved"));
                                a.refresh();
                                return Result.ok();
                            }
                            String name = Subject.isPlayer(subject) ? playerName(area, Subject.playerId(subject)) : null;
                            return act(a, n, false, x -> {
                                if (Subject.isOwn(subject)) { Group gr = x.group(Subject.group(subject)); return gr == null ? null : x.withGroup(gr.withRight(f, st)); }
                                if (Subject.isPlayer(subject)) return x.withPlayerFlag(Subject.playerId(subject), name, f, st);
                                return x.withSubjectFlag(subject, f, st);
                            });
                        }));
            }
            if (shown > 0) out.add(s);
        }
        pluginSections(ctx, out, PluginRules.area(n), subject, filter, "state.inherit", p -> {
            Area x = plugin.area(n);
            if (x == null) return lang.plain(p, "unknown-area", "area", n);
            if (!plugin.isEnabled() || !allowed(p, x, false) || globalSubject && !admin(p)) return lang.plain(p, "no-permission");
            return null;
        });
        return out.toArray(Ui.Element[]::new);
    }

    /**
     * The flags other plugins offer through Core, one section per plugin, with the same three states as the own flags
     * and for the same subject. A flag about the world (no player acts) has one answer per place, so it is only shown
     * for "everyone". {@code refuse} answers why this viewer may not change the scope, or null.
     */
    private void pluginSections(PanelContext ctx, List<Ui.Element<?>> out, String scope, String subject, String filter, String unsetKey,
                                java.util.function.Function<Player, String> refuse) {
        List<PluginFlagGuard.Offered> all = plugin.offeredFlags();
        if (all.isEmpty()) return;
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        boolean everyone = Subject.EVERYONE.equals(subject);
        String store = Subject.isGlobal(subject) ? PluginRules.GLOBAL : scope;
        String locked = viewer == null ? null : !SetRights.may(viewer, ProtectPlugin.PLUGIN_FLAGS) ? lang.plain(viewer, "menu.plugins-locked") : refuse.apply(viewer);
        String q = filter == null ? "" : filter.trim().toLowerCase(java.util.Locale.ROOT);
        PluginRules rules = plugin.pluginRules();
        String current = null;
        Ui.Section section = null;
        for (PluginFlagGuard.Offered f : all) {
            if (!f.player() && !everyone) continue;
            String name = plugin.resolveText(viewer, f.label());
            if (!q.isEmpty() && !f.key().contains(q) && !name.toLowerCase(java.util.Locale.ROOT).contains(q) && !f.plugin().toLowerCase(java.util.Locale.ROOT).contains(q)) continue;
            if (!f.plugin().equals(current)) {
                current = f.plugin();
                section = Ui.section(ctx.text("menu.plugins-section", "plugin", f.plugin())).list();
                out.add(section);
            }
            String description = f.description().isBlank() ? name : plugin.resolveText(viewer, f.description());
            section.child(Ui.select("pflag." + f.key(), name)
                    .tooltip(locked == null ? new Object[]{description} : new Object[]{description, locked})
                    .option("deny", lang.ref("state.deny")).option("allow", lang.ref("state.allow")).option("inherit", lang.ref(unsetKey))
                    .value(rules.get(store, subject, f.key()).key()).disabled(locked != null)
                    .onChange((a, v) -> {
                        Player p = a.player();
                        if (!SetRights.may(p, ProtectPlugin.PLUGIN_FLAGS)) return Result.error(lang.plain(p, "menu.plugins-locked"));
                        String no = refuse.apply(p);
                        if (no != null) return Result.error(no);
                        FlagState st = FlagState.parse(v);
                        if (st == null || !plugin.setPluginFlag(p, store, subject, f.key(), st)) return Result.error(lang.plain(p, "menu.not-saved"));
                        a.refresh();
                        return Result.ok();
                    }));
        }
    }

    /** A length as the largest whole unit, in the viewer's language. */
    static String duration(PanelContext ctx, long seconds) {
        if (seconds >= 86_400) return ctx.text("duration.days", "n", seconds / 86_400);
        if (seconds >= 3600) return ctx.text("duration.hours", "n", seconds / 3600);
        if (seconds <= 0) return ctx.text("access-expired");
        return ctx.text("duration.minutes", "n", Math.max(1, seconds / 60));
    }

    /** The row name of a flag; a child is indented under its parent (plain hyphens: the screen font has no arrows). */
    static String label(PanelContext ctx, Flag f) {
        return f.depth() == 0 ? ctx.text("flag." + f.key) : "  ".repeat(f.depth()) + "- " + ctx.text("flag." + f.key);
    }

    /**
     * The description; a child that is not set ({@code state} INHERIT) for the chosen subject also says which flag it
     * follows, as its own sentence ({@code menu.desc-follows} puts the full stop of the language between them).
     */
    static String tooltip(PanelContext ctx, Flag f, FlagState state) {
        String d = ctx.text("flag-desc." + f.key);
        if (f.parent() == null || state != FlagState.INHERIT) return d;
        return ctx.text("menu.desc-follows", "desc", withoutStop(d), "follows", ctx.text("menu.follows", "parent", ctx.text("flag." + f.parent().key)));
    }

    /** The text without a full stop at its end (Latin or CJK), so a joining pattern can add its own. */
    static String withoutStop(String text) {
        String t = text == null ? "" : text.strip();
        while (!t.isEmpty() && ".。".indexOf(t.charAt(t.length() - 1)) >= 0) t = t.substring(0, t.length() - 1).stripTrailing();
        return t;
    }

    static String playerName(Area area, UUID id) {
        Area.PlayerEntry e = area.extra().players().get(id);
        if (e != null && !e.name().isEmpty()) return e.name();
        Member m = area.members().get(id);
        return m == null ? null : m.name();
    }

    /** Value flags (typed through Core's dialog) and list flags (one row per entry to remove, a row to add). */
    private Ui.Element<?>[] rules(PanelContext ctx, Area area) {
        Lang lang = plugin.lang();
        String n = area.name();
        List<Ui.Element<?>> out = new ArrayList<>();
        Player viewer = ctx.player();
        Ui.Section values = Ui.section(lang.ref("menu.values")).list();
        for (Rule r : Rule.values()) {
            String now = area.value(r);
            SetRights.Denial lock = SetRights.valueLock(viewer, r);
            Object desc = lang.ref("rule-desc." + r.key);
            if (r.type == Rule.Type.CHOICE) {
                Ui.Select sel = Ui.select("rule." + r.key, lang.ref("rule." + r.key)).tooltip(desc).option("-", lang.ref("menu.not-set"));
                for (String o : r.options) sel.option(o, lang.ref("choice." + o));
                values.child(locked(sel.value(now.isEmpty() ? "-" : now).onChange((a, v) -> act(a, n, false, x -> x.withValue(r, "-".equals(v) ? "" : r.normalise(v)))), viewer, desc, lock));
            } else if (r.type == Rule.Type.LOCATION) {
                Rule.Place place = Rule.Place.parse(now);
                values.child(Ui.text(ctx.text("menu.place-now", "rule", ctx.text("rule." + r.key), "place", place == null ? ctx.text("menu.not-set") : place.shortText())).id("rule." + r.key));
                values.child(locked(Ui.button("here." + r.key).label(ctx.text("menu.place-here", "rule", ctx.text("rule." + r.key))).tooltip(desc)
                        .onClick(a -> { String here = ProtectPlugin.here(a.player()); if (here == null) return Result.error(lang.plain(a.player(), "location-invalid")); return act(a, n, false, x -> x.withValue(r, here)); }), viewer, desc, lock));
                if (place != null)
                    values.child(locked(Ui.button("clear." + r.key).label(ctx.text("menu.place-clear", "rule", ctx.text("rule." + r.key)))
                            .onClick(a -> act(a, n, false, x -> x.withValue(r, ""))), viewer, null, lock));
            } else {
                values.child(locked(Ui.input("rule." + r.key, lang.ref("rule." + r.key)).tooltip(desc).value(now)
                        .placeholder(lang.ref("menu.not-set")).maxLength(r.type == Rule.Type.TEXT ? (int) r.max : 12)
                        .onChange((a, v) -> {
                            String norm = r.normalise(v);
                            if (norm == null) return Result.error(lang.plain(a.player(), r.type == Rule.Type.TEXT ? "rule-long" : "rule-range", "rule", r.key, "allowed", r.type == Rule.Type.LOCATION ? lang.plain(a.player(), "location-example") : r.problem()));
                            return act(a, n, false, x -> x.withValue(r, norm));
                        }), viewer, desc, lock));
            }
        }
        out.add(values);
        for (ListRule r : ListRule.values()) {
            ListRule.Value v = area.list(r);
            SetRights.Denial lock = SetRights.listLock(viewer, r);
            Ui.Section s = Ui.section(lang.ref("list." + r.key)).list();
            s.child(Ui.text(lang.ref("list-desc." + r.key)).style(Ui.TextStyle.MUTED));
            if (lock != null) s.child(Ui.text(SetRights.reason(lang, viewer, lock)).style(Ui.TextStyle.WARN).id("lock." + r.key));
            if (r.moded)
                s.child(locked(Ui.select("mode." + r.key, lang.ref("menu.list-mode")).option("deny", lang.ref("menu.list-deny")).option("allow", lang.ref("menu.list-allow"))
                        .value(v.allow() ? "allow" : "deny").onChange((a, m) -> act(a, n, false, x -> x.withList(r, x.list(r).withAllow("allow".equals(m))))), viewer, null, lock));
            for (String item : v.items())
                s.child(locked(Ui.button("rm." + r.key + "." + item.toLowerCase(java.util.Locale.ROOT).replace(':', '-')).label(ctx.text("menu.list-remove", "item", item))
                        .onClick(a -> act(a, n, false, x -> x.withList(r, x.list(r).without(item)))), viewer, null, lock));
            s.child(locked(Ui.input("add." + r.key, lang.ref("menu.list-add")).placeholder(lang.ref("menu.list-add-hint." + r.kind.name().toLowerCase(java.util.Locale.ROOT))).maxLength(64).value("")
                    .onChange((a, text) -> {
                        String item = r.normalise(text);
                        if (item == null || !ProtectPlugin.known(r, item)) return Result.error(lang.plain(a.player(), "list-bad-item", "item", text == null ? "" : text, "list", r.key));
                        if (area.list(r).items().size() >= ListRule.MAX_ITEMS) return Result.error(lang.plain(a.player(), "list-full", "max", ListRule.MAX_ITEMS));
                        return act(a, n, false, x -> x.withList(r, x.list(r).with(item)));
                    }), viewer, null, lock));
            if (plugin.picker() && AreaChest.registryChoices(r))
                s.child(locked(Ui.button("pick." + r.key).label(ctx.text("qol.search", "list", ctx.text("list." + r.key))).onClick(action -> {
                    action.closeAndThen(p -> {
                        try { RegistryPickerLink.open(plugin, p, n, false, r, () -> open(p, n, MenuState.Page.RULES)); }
                        catch (LinkageError | RuntimeException unavailable) { open(p, n, MenuState.Page.RULES); }
                    });
                    return Result.ok();
                }), viewer, lang.ref("list-desc." + r.key), lock));
            out.add(s);
        }
        return out.toArray(Ui.Element[]::new);
    }

    /** Members sorted by name. */
    static List<Member> members(Area area) {
        return area.members().values().stream().sorted(Comparator.comparing((Member m) -> m.name().toLowerCase(java.util.Locale.ROOT)).thenComparing(Member::id)).toList();
    }

    /** Online players who are not yet in the area, by name, at most {@link #MAX_ONLINE}. */
    static List<Player> addable(Collection<? extends Player> online, Area area) {
        Area current = area.withoutExpired(System.currentTimeMillis() / 1000);
        return online.stream().filter(o -> !current.isMember(o.getUniqueId())).sorted(Comparator.comparing(Player::getName, String.CASE_INSENSITIVE_ORDER))
                .limit(MAX_ONLINE).map(o -> (Player) o).toList();
    }

    private Ui.Element<?>[] people(PanelContext ctx, Area area) {
        Lang lang = plugin.lang();
        String n = area.name();
        Player viewer = ctx.player();
        SetRights.Denial lock = SetRights.editLock(viewer, SetRights.Edit.PEOPLE);
        Ui.Section list = Ui.section(ctx.text("menu.people", "count", area.members().size())).list();
        if (lock != null) list.child(Ui.text(SetRights.reason(lang, viewer, lock)).style(Ui.TextStyle.WARN).id("lock.people"));
        if (area.members().isEmpty()) list.child(Ui.text(lang.ref("menu.people-none")).style(Ui.TextStyle.MUTED));
        for (Member m : members(area)) {
            UUID id = m.id();
            list.child(locked(Ui.select("role:" + id, m.name()).option("builder", lang.ref("role.builder")).option("manager", lang.ref("role.manager"))
                    .value(m.role().key()).tooltip(lang.ref("role-desc." + m.role().key()))
                    .onChange((a, v) -> act(a, n, false, x -> {
                        Member now = x.members().get(id);
                        Member.Role role = Member.Role.parse(v);
                        return now == null || role == null ? null : x.withMember(now.withRole(role));
                    })), viewer, lang.ref("role-desc." + m.role().key()), lock));
            long left = m.until() == 0 ? 0 : Math.max(0, m.until() - System.currentTimeMillis() / 1000);
            Ui.Select access = Ui.select("until:" + id, ctx.text("menu.access", "player", m.name()))
                    .option("-", m.until() == 0 ? ctx.text("access.forever") : ctx.text("menu.access-left", "time", duration(ctx, left)));
            for (int i = 0; i < Member.DURATIONS.length; i++) access.option(Member.DURATION_KEYS.get(i), ctx.text("access." + Member.DURATION_KEYS.get(i)));
            long[] lengths = Member.DURATIONS;
            list.child(locked(access.value("-").tooltip(lang.ref("menu.access-desc")).onChange((a, v) -> {
                int i = Member.DURATION_KEYS.indexOf(v);
                if (i < 0) return Result.ok();
                long until = lengths[i] == 0 ? 0 : System.currentTimeMillis() / 1000 + lengths[i];
                return act(a, n, false, x -> { Member now = x.members().get(id); return now == null ? null : x.withMember(now.withUntil(until)); });
            }), viewer, lang.ref("menu.access-desc"), lock));
            list.child(locked(Ui.button("rm:" + id).label(ctx.text("menu.remove", "player", m.name())).danger()
                    .confirm(lang.ref("menu.remove-title"), ctx.text("menu.remove-question", "player", m.name(), "area", n))
                    .onClick(a -> act(a, n, false, x -> x.withoutMember(id))), viewer, null, lock));
        }
        Ui.Section add = Ui.section(lang.ref("menu.add")).list();
        if (plugin.picker()) {
            // Core's player picker (online, nearby, recent, search) instead of the online rows and the typed name
            add.child(locked(Ui.button("add-pick").label(lang.ref("menu.add-pick")).primary().tooltip(lang.ref("menu.add-pick-desc")).onClick(a -> pickPeople(a, n)),
                    viewer, lang.ref("menu.add-pick-desc"), lock));
            return peopleParts(ctx, area, list, add);
        }
        for (Player o : addable(plugin.online(), area)) {
            UUID id = o.getUniqueId();
            String name = o.getName();
            add.child(locked(Ui.button("add:" + id).label(name).tooltip(lang.ref("menu.add-builder"))
                    .onClick(a -> act(a, n, false, x -> x.withoutExpired(System.currentTimeMillis() / 1000).members().size() >= Area.MAX_MEMBERS ? null : x.withMember(new Member(id, name, Member.Role.BUILDER)))),
                    viewer, lang.ref("menu.add-builder"), lock));
        }
        add.child(locked(Ui.button("add-name").label(lang.ref("menu.add-name")).tooltip(lang.ref("menu.add-name-desc"))
                .onClick(a -> {
                    if (!allowed(a.player(), plugin.area(n), false)) return Result.error(lang.plain(a.player(), "no-permission"));
                    SetRights.Denial no = SetRights.editLock(a.player(), SetRights.Edit.PEOPLE);
                    if (no != null) return Result.error(SetRights.reason(lang, a.player(), no));
                    a.closeAndThen(v -> plugin.askMemberName(v, n));
                    return Result.ok();
                }), viewer, lang.ref("menu.add-name-desc"), lock));
        return peopleParts(ctx, area, list, add);
    }

    /** "Add player" through Core's player picker; the pick comes back to this area's People tab. */
    private Result pickPeople(PanelAction a, String n) {
        Area x = plugin.area(n);
        if (!plugin.isEnabled() || !allowed(a.player(), x, false)) return Result.error(plugin.lang().plain(a.player(), "no-permission"));
        SetRights.Denial no = SetRights.editLock(a.player(), SetRights.Edit.PEOPLE);
        if (no != null) return Result.error(SetRights.reason(plugin.lang(), a.player(), no));
        if (x.withoutExpired(System.currentTimeMillis() / 1000).members().size() >= Area.MAX_MEMBERS) return Result.error(plugin.lang().plain(a.player(), "members-full", "max", Area.MAX_MEMBERS));
        state.select(a.player().getUniqueId(), n);
        state.page(a.player().getUniqueId(), MenuState.Page.PEOPLE);
        return PeoplePicker.start(plugin, a, n);
    }

    /** The people list, the add part, the area's groups and the group part below them. */
    private Ui.Element<?>[] peopleParts(PanelContext ctx, Area area, Ui.Section list, Ui.Section add) {
        Lang lang = plugin.lang();
        String n = area.name();
        List<Ui.Element<?>> out = new ArrayList<>(List.of(list, add));
        Player viewer = ctx.player();
        SetRights.Denial lock = SetRights.editLock(viewer, SetRights.Edit.GROUPS), people = SetRights.editLock(viewer, SetRights.Edit.PEOPLE);
        for (Group g : area.groups()) out.add(groupPart(ctx, g, n, lock, Group.builtIn(g) ? people : lock));
        Ui.Section more = Ui.section(lang.ref("menu.groups-area")).list();
        if (lock != null) more.child(Ui.text(SetRights.reason(lang, viewer, lock)).style(Ui.TextStyle.WARN).id("lock.groups"));
        more.child(locked(Ui.button("gnew").label(lang.ref("menu.group-new")).tooltip(lang.ref("menu.group-new-desc"))
                .onClick(a -> {
                    if (!allowed(a.player(), plugin.area(n), false)) return Result.error(lang.plain(a.player(), "no-permission"));
                    SetRights.Denial no = SetRights.editLock(a.player(), SetRights.Edit.GROUPS);
                    if (no != null) return Result.error(SetRights.reason(lang, a.player(), no));
                    a.closeAndThen(v -> plugin.askGroupName(v, n));
                    return Result.ok();
                }), viewer, lang.ref("menu.group-new-desc"), lock));
        for (Group g : plugin.groups().values().stream().sorted(Comparator.comparing(Group::name)).toList()) {
            boolean on = area.extra().attached().contains(g.name());
            more.child(locked(Ui.toggle("attach:" + g.name(), ctx.text("menu.attach", "group", g.name())).description(lang.ref("menu.attach-desc")).value(on)
                    .onChange((a, v) -> act(a, n, false, x -> {
                        List<String> next = new ArrayList<>(x.extra().attached());
                        next.remove(g.name());
                        if (v) next.add(g.name());
                        return x.withAttached(next);
                    })), viewer, null, lock));
        }
        out.add(more);
        return out.toArray(Ui.Element[]::new);
    }

    static String hash(String text) { return Integer.toHexString(text.hashCode()); }

    /**
     * "Set the rights to" shows what applies: the preset the rights equal, "custom" for other rights, "not set" only when
     * no right is set. Those two come first (a click on the row steps to the next option, so it never sticks on them)
     * and choosing them changes nothing.
     */
    Ui.Select presetSelect(Ui.Select select, Group g) {
        Lang lang = plugin.lang();
        String now = g.preset();
        if (now == null) select.option("-", lang.ref("menu.not-set"));
        else if (Group.CUSTOM.equals(now)) select.option(Group.CUSTOM, lang.ref("menu.group-custom"));
        for (String p : Group.PRESETS) select.option(p, lang.ref("group-preset." + p));
        return select.value(now == null ? "-" : now);
    }

    /** One group of an area: priority, permission node, preset, its players, delete (not for the built-in ones). */
    /** {@code lock}: the group's settings (area.edit.groups); {@code players}: its players (people for the built-in groups). */
    private Ui.Section groupPart(PanelContext ctx, Group g, String n, SetRights.Denial lock, SetRights.Denial players) {
        Player viewer = ctx.player();
        Lang lang = plugin.lang();
        String k = g.name();
        boolean one = g.players().size() == 1;
        Ui.Section s = Ui.section(ctx.text(Group.builtIn(g) ? (one ? "menu.group-builtin-one" : "menu.group-builtin") : (one ? "menu.group-one" : "menu.group"),
                "group", k, "count", g.players().size())).list();
        s.child(locked(Ui.number("gprio:" + k, lang.ref("menu.group-priority")).range(0, Group.MAX_PRIORITY, 1).value(g.priority()).tooltip(lang.ref("menu.group-priority-desc"))
                .onChange((a, v) -> act(a, n, false, x -> x.withGroup(x.group(k).withPriority((int) Math.round(v))))), viewer, lang.ref("menu.group-priority-desc"), lock));
        s.child(locked(Ui.input("gperm:" + k, lang.ref("menu.group-permission")).value(g.permission()).placeholder(lang.ref("menu.group-permission-none")).maxLength(96)
                .tooltip(lang.ref("menu.group-permission-desc"))
                .onChange((a, v) -> {
                    String node = v == null ? "" : v.trim();
                    if (!node.isEmpty() && !node.matches("[A-Za-z0-9_.*-]{1,96}")) return Result.error(lang.plain(a.player(), "bad-node"));
                    return act(a, n, false, x -> x.withGroup(x.group(k).withPermission(node)));
                }), viewer, lang.ref("menu.group-permission-desc"), lock));
        // a preset sets the group's rights: refused (by act) when one of its flags is locked for the viewer
        s.child(locked(presetSelect(Ui.select("gpreset:" + k, lang.ref("menu.group-preset")), g)
                .onChange((a, v) -> !Group.PRESETS.contains(v) ? Result.ok() : act(a, n, false, x -> x.withGroup(x.group(k).withPreset(v)))), viewer, null, lock));
        s.child(locked(Ui.button("gadd:" + k).label(lang.ref("menu.group-add")).onClick(a -> {
            if (!allowed(a.player(), plugin.area(n), false)) return Result.error(lang.plain(a.player(), "no-permission"));
            SetRights.Denial no = SetRights.editLock(a.player(), Group.builtIn(g) ? SetRights.Edit.PEOPLE : SetRights.Edit.GROUPS);
            if (no != null) return Result.error(SetRights.reason(lang, a.player(), no));
            a.closeAndThen(v -> plugin.askGroupPlayer(v, n, k));
            return Result.ok();
        }), viewer, null, players));
        for (var e : g.players().entrySet()) {
            UUID id = e.getKey();
            s.child(locked(Ui.button("grm:" + id.toString().replace("-", "") + ":" + hash(k)).label(ctx.text("menu.remove", "player", e.getValue()))
                    .onClick(a -> act(a, n, false, x -> x.withGroup(x.group(k).withoutPlayer(id)))), viewer, null, players));
        }
        if (!Group.builtIn(g))
            s.child(locked(Ui.button("gdel:" + k).label(lang.ref("menu.group-delete")).danger().confirm(lang.ref("menu.group-delete"), ctx.text("menu.group-delete-question", "group", k))
                    .onClick(a -> act(a, n, false, x -> x.withoutGroup(k))), viewer, null, lock));
        return s;
    }

    /** The global groups (admins): new, and for each its priority, node, preset and players. */
    private Ui.Section globalGroups(PanelContext ctx) {
        Lang lang = plugin.lang();
        Ui.Section s = Ui.section(lang.ref("menu.groups-global")).list();
        s.child(Ui.text(lang.ref("menu.groups-global-desc")).style(Ui.TextStyle.MUTED));
        s.child(Ui.button("gg-new").label(lang.ref("menu.group-new")).onClick(a -> {
            if (!admin(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
            a.closeAndThen(v -> plugin.askGroupName(v, null));
            return Result.ok();
        }));
        for (Group g : plugin.groups().values().stream().sorted(Comparator.comparing(Group::name)).toList()) {
            String k = g.name();
            s.child(Ui.number("ggprio:" + k, ctx.text("menu.global-priority", "group", k)).range(0, Group.MAX_PRIORITY, 1).value(g.priority())
                    .onChange((a, v) -> globalAct(a, k, x -> x.withPriority((int) Math.round(v)))));
            s.child(Ui.input("ggperm:" + k, ctx.text("menu.global-permission", "group", k)).value(g.permission()).placeholder(lang.ref("menu.group-permission-none")).maxLength(96)
                    .onChange((a, v) -> {
                        String node = v == null ? "" : v.trim();
                        if (!node.isEmpty() && !node.matches("[A-Za-z0-9_.*-]{1,96}")) return Result.error(lang.plain(a.player(), "bad-node"));
                        return globalAct(a, k, x -> x.withPermission(node));
                    }));
            s.child(presetSelect(Ui.select("ggpreset:" + k, ctx.text("menu.global-preset", "group", k)), g)
                    .onChange((a, v) -> !Group.PRESETS.contains(v) ? Result.ok() : globalAct(a, k, x -> x.withPreset(v))));
            s.child(Ui.button("ggadd:" + k).label(ctx.text("menu.global-add", "group", k, "count", g.players().size())).onClick(a -> {
                if (!admin(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
                a.closeAndThen(v -> plugin.askGroupPlayer(v, null, k));
                return Result.ok();
            }));
            for (var e : g.players().entrySet()) {
                UUID id = e.getKey();
                s.child(Ui.button("ggrm:" + id.toString().replace("-", "") + ":" + hash(k)).label(ctx.text("menu.global-remove", "player", e.getValue(), "group", k))
                        .onClick(a -> globalAct(a, k, x -> x.withoutPlayer(id))));
            }
            s.child(Ui.button("ggdel:" + k).label(ctx.text("menu.global-delete", "group", k)).danger().confirm(lang.ref("menu.group-delete"), ctx.text("menu.group-delete-question", "group", k))
                    .onClick(a -> {
                        if (!admin(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
                        if (!plugin.deleteGroup(a.player(), k)) return Result.error(lang.plain(a.player(), "menu.not-saved"));
                        a.refresh();
                        return Result.ok();
                    }));
        }
        return s;
    }

    private Result globalAct(PanelAction a, String group, UnaryOperator<Group> change) {
        if (!plugin.isEnabled() || !admin(a.player())) return Result.error(plugin.lang().plain(a.player(), "no-permission"));
        if (!plugin.changeGroup(a.player(), group, change)) return Result.error(plugin.lang().plain(a.player(), "menu.not-saved"));
        a.refresh();
        return Result.ok();
    }

    // ---- the public region (0.7.0) ----------------------------------------------------------------------------------

    /** The selection key of the public region in the list (never an area name). */
    static final String PUBLIC_KEY = "public.region";

    /** The public region of a world as the lookups see it now. */
    PublicRegion pub(String world) {
        Guard g = plugin.guard();
        return g == null || world == null ? PublicRegion.empty(world == null ? "world" : world) : g.index().publicRegion(world);
    }

    /** The world the viewer looks at: the one chosen in the menu, else the viewer's own. */
    String publicWorldFor(Player p) {
        if (p == null) return "world";
        String chosen = state.publicWorld(p.getUniqueId());
        List<String> worlds = plugin.publicWorlds();
        if (chosen != null && worlds != null && worlds.contains(chosen)) return chosen;
        return p.getWorld() == null ? "world" : p.getWorld().getName();
    }

    /** The state badge of the list row: off (with how much is prepared) or on with the number of settings. */
    static String badge(PanelContext ctx, PublicRegion r) {
        if (!r.active()) return ctx.text(r.anything() ? "menu.public.badge-ready" : "menu.public.badge-off", "count", r.setCount());
        return ctx.text("menu.public.badge-on", "count", r.setCount());
    }

    /** One change of a public region from the screen: the same checks as {@link ProtectPlugin#commit}, the reason in place. */
    private Result publicAct(PanelAction a, String world, UnaryOperator<PublicRegion> change) {
        Player v = a.player();
        if (!plugin.isEnabled() || !access(v)) return Result.error(plugin.lang().plain(v, "no-permission"));
        PublicRegion now = pub(world), next = change.apply(now);
        if (next == null || next.equals(now)) { a.refresh(); return Result.ok(); }
        SetRights.Denial denied = SetRights.checkPublic(v, Map.of(world, now), Map.of(world, next));
        if (denied != null) return Result.error(SetRights.reason(plugin.lang(), v, denied));
        if (!plugin.changePublic(v, world, change)) return Result.error(plugin.lang().plain(v, "menu.not-saved"));
        a.refresh();
        return Result.ok();
    }

    /** The subjects of the public region's flag rows: everyone and its groups. */
    static List<String> publicSubjects(PublicRegion r) {
        List<String> out = new ArrayList<>(List.of(Subject.EVERYONE));
        for (Group g : r.groups().values()) out.add(Subject.own(g.name()));
        return out;
    }

    static Map<Flag, FlagState> publicSet(PublicRegion r, String subject) {
        if (Subject.isOwn(subject)) { Group g = r.groups().get(Subject.group(subject)); return g == null ? Map.of() : g.rights(); }
        return r.flags();
    }

    /** The public region with one flag of a subject (everyone or one of its groups) changed; null for a group that is gone. */
    static PublicRegion withPublicFlag(PublicRegion r, String subject, Flag f, FlagState s) {
        if (!Subject.isOwn(subject)) return r.withFlag(f, s);
        Group g = r.groups().get(Subject.group(subject));
        return g == null ? null : r.withGroup(g.withRight(f, s));
    }

    /**
     * The page of the public region: what it is, the world, the master switch (asks once before it switches on what
     * blocks players), copy and reset, then flags, lists and groups. Viewers without
     * {@code vystormprotect.area.edit.public} see everything locked with the reason.
     */
    private void publicPage(PanelContext ctx, Ui.Box box) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        String world = publicWorldFor(viewer);
        PublicRegion r = pub(world);
        SetRights.Denial lock = SetRights.publicLock(viewer);
        box.child(Ui.heading(ctx.text("menu.public.title", "world", world)).level(2));
        box.child(Ui.text(lang.ref("menu.public.line")).style(Ui.TextStyle.MUTED).id("public-line"));
        List<String> worlds = plugin.publicWorlds();
        if (worlds != null && worlds.size() > 1) {
            Ui.Select pick = Ui.select("public-world", lang.ref("menu.public.world")).value(world)
                    .onChange((a, v) -> { state.publicWorld(a.player().getUniqueId(), v); a.refresh(); return Result.ok(); });
            for (String w : worlds) pick.option(w, w);
            box.child(pick);
        }
        Ui.Section sw = Ui.section(lang.ref("menu.public.switch")).list();
        sw.child(Ui.text(ctx.text(r.active() ? "menu.public.state-on" : r.anything() ? "menu.public.state-ready" : "menu.public.state-off", "count", r.setCount(), "world", world))
                .style(r.active() ? Ui.TextStyle.WARN : Ui.TextStyle.MUTED).id("public-state"));
        if (lock != null) sw.child(Ui.text(SetRights.reason(lang, viewer, lock)).style(Ui.TextStyle.WARN).id("lock.public"));
        if (r.active()) {
            sw.child(locked(Ui.button("public-off").label(lang.ref("menu.public.switch-off")).tooltip(lang.ref("menu.public.off-desc"))
                    .onClick(a -> publicAct(a, world, x -> x.withActive(false))), viewer, lang.ref("menu.public.off-desc"), lock));
        } else {
            List<String> blocking = ProtectPlugin.blocking(r, plugin.pluginRules());
            String stamp = r.blockingStamp();
            Ui.Button on = Ui.button("public-on").label(lang.ref("menu.public.switch-on")).primary().tooltip(lang.ref("menu.public.on-desc"));
            // what it blocks for players is shown and asked once; a click that was shown another list is refused
            if (!blocking.isEmpty()) on.confirm(lang.ref("menu.public.confirm-title"), ctx.text("menu.public.confirm", "world", world, "flags", String.join(", ", blocking)));
            on.onClick(a -> {
                if (!pub(world).blockingStamp().equals(stamp) || !ProtectPlugin.blocking(pub(world), plugin.pluginRules()).equals(blocking)) { a.refresh(); return Result.error(lang.plain(a.player(), "menu.public.changed")); }
                return publicAct(a, world, x -> x.withActive(true));
            });
            sw.child(locked(on, viewer, lang.ref("menu.public.on-desc"), lock));
        }
        sw.child(locked(Ui.button("public-copy").label(lang.ref("menu.public.copy")).tooltip(lang.ref("menu.public.copy-desc"))
                .confirm(lang.ref("menu.public.copy"), ctx.text("menu.public.copy-question", "world", world))
                .onClick(a -> {
                    if (!plugin.isEnabled() || !access(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
                    SetRights.Denial no = SetRights.publicLock(a.player());
                    if (no != null) return Result.error(SetRights.reason(lang, a.player(), no));
                    if (!plugin.copyPublic(a.player(), world)) return Result.error(lang.plain(a.player(), "menu.not-saved"));
                    a.refresh();
                    return Result.ok();
                }), viewer, lang.ref("menu.public.copy-desc"), lock));
        sw.child(locked(Ui.button("public-reset").label(lang.ref("menu.public.reset")).danger()
                .confirm(lang.ref("menu.public.reset"), ctx.text("menu.public.reset-question", "world", world))
                .onClick(a -> { if (!plugin.isEnabled() || !plugin.resetPublic(a.player(), world)) return Result.error(lang.plain(a.player(), "menu.not-saved")); a.refresh(); return Result.ok(); }), viewer, null, lock));
        box.child(sw);
        box.child(Ui.tabs("public-page").select(viewer == null ? MenuState.Page.FLAGS.key() : state.publicPage(viewer.getUniqueId()).key())
                .onTab((a, v) -> { state.publicPage(a.player().getUniqueId(), MenuState.Page.parse(v)); return Result.ok(); })
                .tab(MenuState.Page.FLAGS.key(), lang.ref("menu.tab.flags"), publicFlags(ctx, world, r, lock))
                .tab(MenuState.Page.RULES.key(), lang.ref("menu.public.lists"), publicLists(ctx, world, r, lock))
                .tab(MenuState.Page.PEOPLE.key(), lang.ref("menu.public.groups"), publicGroups(ctx, world, r, lock)));
    }

    private Ui.Element<?>[] publicFlags(PanelContext ctx, String world, PublicRegion r, SetRights.Denial lock) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        UUID me = viewer == null ? null : viewer.getUniqueId();
        List<String> subjects = publicSubjects(r);
        String remembered = me == null ? Subject.EVERYONE : state.subject(me);
        String subject = subjects.contains(remembered) ? remembered : Subject.EVERYONE;
        String filter = me == null ? "" : state.filter(me);
        List<Ui.Element<?>> out = new ArrayList<>();
        Ui.Select who = Ui.select("subject", lang.ref("menu.subject")).tooltip(lang.ref("menu.public.subject-desc")).value(subject)
                .onChange((a, v) -> { state.subject(a.player().getUniqueId(), v); a.refresh(); return Result.ok(); });
        for (String s : subjects) who.option(s, Subject.EVERYONE.equals(s) ? ctx.text("subject.everyone") : ctx.text("subject.group", "group", Subject.group(s)));
        out.add(Ui.section(lang.ref("menu.flags-for")).list().child(who)
                .child(Ui.input("filter", lang.ref("menu.filter")).placeholder(lang.ref("menu.filter-hint")).maxLength(32).value(filter)
                        .onChange((a, v) -> { state.filter(a.player().getUniqueId(), v); a.refresh(); return Result.ok(); })));
        Map<Flag, FlagState> set = publicSet(r, subject);
        for (Flag.Group g : Flag.Group.values()) {
            Ui.Section s = Ui.section(lang.ref("group." + g.key())).list();
            int shown = 0;
            for (Flag f : PublicRegion.flags(g)) {
                if (!matches(ctx, f, filter)) continue;
                shown++;
                FlagState now = set.getOrDefault(f, FlagState.INHERIT);
                SetRights.Denial rowLock = lock != null ? lock : SetRights.flagLock(viewer, f, set);
                s.child(Ui.select("flag." + f.key, label(ctx, f))
                        .tooltip(rowLock == null ? new Object[]{tooltip(ctx, f, now)} : SetRights.tooltip(lang, viewer, tooltip(ctx, f, now), rowLock))
                        .option("deny", lang.ref("state.deny")).option("allow", lang.ref("state.allow")).option("inherit", lang.ref("menu.public.unset"))
                        .value(now.key()).disabled(rowLock != null)
                        .onChange((a, v) -> publicAct(a, world, x -> withPublicFlag(x, subject, f, FlagState.parse(v)))));
            }
            if (shown > 0) out.add(s);
        }
        pluginSections(ctx, out, PluginRules.publicScope(world), subject, filter, "menu.public.unset", p -> {
            SetRights.Denial no = !plugin.isEnabled() ? SetRights.Denial.adminOnly() : SetRights.publicLock(p);
            return no == null ? null : SetRights.reason(lang, p, no);
        });
        out.add(Ui.section(lang.ref("menu.public.hidden")).list()
                .child(Ui.text(ctx.text("menu.public.hidden-desc", "flags", String.join(", ", PublicRegion.HIDDEN.stream().map(f -> ctx.text("flag." + f.key)).toList())))
                        .style(Ui.TextStyle.MUTED).id("public-hidden")));
        return out.toArray(Ui.Element[]::new);
    }

    private Ui.Element<?>[] publicLists(PanelContext ctx, String world, PublicRegion r, SetRights.Denial lock) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        List<Ui.Element<?>> out = new ArrayList<>();
        for (ListRule rule : ListRule.values()) {
            if (!PublicRegion.offered(rule)) continue;
            ListRule.Value v = r.list(rule);
            SetRights.Denial rowLock = lock != null ? lock : SetRights.listLock(viewer, rule);
            Ui.Section s = Ui.section(lang.ref("list." + rule.key)).list();
            s.child(Ui.text(lang.ref("list-desc." + rule.key)).style(Ui.TextStyle.MUTED));
            if (rowLock != null) s.child(Ui.text(SetRights.reason(lang, viewer, rowLock)).style(Ui.TextStyle.WARN).id("lock." + rule.key));
            // deny lists only in the public region (an allow list would reach past the denies of the areas)
            if (rule.moded) s.child(Ui.text(lang.ref("menu.public.deny-only")).style(Ui.TextStyle.MUTED).id("mode." + rule.key));
            for (String item : v.items())
                s.child(locked(Ui.button("rm." + rule.key + "." + item.toLowerCase(java.util.Locale.ROOT).replace(':', '-')).label(ctx.text("menu.list-remove", "item", item))
                        .onClick(a -> publicAct(a, world, x -> x.withList(rule, x.list(rule).without(item)))), viewer, null, rowLock));
            s.child(locked(Ui.input("add." + rule.key, lang.ref("menu.list-add")).placeholder(lang.ref("menu.list-add-hint." + rule.kind.name().toLowerCase(java.util.Locale.ROOT))).maxLength(64).value("")
                    .onChange((a, text) -> {
                        String item = rule.normalise(text);
                        if (item == null || !ProtectPlugin.known(rule, item)) return Result.error(lang.plain(a.player(), "list-bad-item", "item", text == null ? "" : text, "list", rule.key));
                        if (pub(world).list(rule).items().size() >= ListRule.MAX_ITEMS) return Result.error(lang.plain(a.player(), "list-full", "max", ListRule.MAX_ITEMS));
                        return publicAct(a, world, x -> x.withList(rule, x.list(rule).with(item)));
                    }), viewer, null, rowLock));
            if (plugin.picker() && AreaChest.registryChoices(rule))
                s.child(locked(Ui.button("pick." + rule.key).label(ctx.text("qol.search", "list", ctx.text("list." + rule.key))).onClick(action -> {
                    action.closeAndThen(p -> {
                        try { RegistryPickerLink.open(plugin, p, world, true, rule, () -> open(p)); }
                        catch (LinkageError | RuntimeException unavailable) { open(p); }
                    });
                    return Result.ok();
                }), viewer, lang.ref("list-desc." + rule.key), rowLock));
            out.add(s);
        }
        return out.toArray(Ui.Element[]::new);
    }

    private Ui.Element<?>[] publicGroups(PanelContext ctx, String world, PublicRegion r, SetRights.Denial lock) {
        Lang lang = plugin.lang();
        Player viewer = ctx.player();
        List<Ui.Element<?>> out = new ArrayList<>();
        Ui.Section head = Ui.section(lang.ref("menu.public.groups")).list();
        head.child(Ui.text(lang.ref("menu.public.groups-desc")).style(Ui.TextStyle.MUTED).id("public-groups-desc"));
        head.child(locked(Ui.button("pg-new").label(lang.ref("menu.group-new")).onClick(a -> {
            if (!plugin.isEnabled() || !access(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
            SetRights.Denial no = SetRights.publicLock(a.player());
            if (no != null) return Result.error(SetRights.reason(lang, a.player(), no));
            a.closeAndThen(v -> plugin.askPublicGroupName(v, world));
            return Result.ok();
        }), viewer, null, lock));
        out.add(head);
        for (Group g : r.groups().values()) {
            String k = g.name();
            Ui.Section s = Ui.section(ctx.text("menu.public.group", "group", k)).list();
            s.child(locked(Ui.input("pgperm:" + k, lang.ref("menu.group-permission")).value(g.permission()).placeholder(lang.ref("menu.group-permission-none")).maxLength(96)
                    .tooltip(lang.ref("menu.public.group-permission-desc"))
                    .onChange((a, v) -> {
                        String node = v == null ? "" : v.trim();
                        if (!node.isEmpty() && !node.matches("[A-Za-z0-9_.*-]{1,96}")) return Result.error(lang.plain(a.player(), "bad-node"));
                        return publicAct(a, world, x -> x.groups().containsKey(k) ? x.withGroup(x.groups().get(k).withPermission(node)) : null);
                    }), viewer, lang.ref("menu.public.group-permission-desc"), lock));
            s.child(locked(Ui.number("pgprio:" + k, lang.ref("menu.group-priority")).range(0, Group.MAX_PRIORITY, 1).value(g.priority()).tooltip(lang.ref("menu.group-priority-desc"))
                    .onChange((a, v) -> publicAct(a, world, x -> x.groups().containsKey(k) ? x.withGroup(x.groups().get(k).withPriority((int) Math.round(v))) : null)),
                    viewer, lang.ref("menu.group-priority-desc"), lock));
            s.child(locked(Ui.button("pgflags:" + k).label(lang.ref("menu.public.group-flags")).onClick(a -> {
                state.subject(a.player().getUniqueId(), Subject.own(k));
                state.publicPage(a.player().getUniqueId(), MenuState.Page.FLAGS);
                a.refresh();
                return Result.ok();
            }), viewer, null, null));
            s.child(locked(Ui.button("pgdel:" + k).label(lang.ref("menu.group-delete")).danger().confirm(lang.ref("menu.group-delete"), ctx.text("menu.group-delete-question", "group", k))
                    .onClick(a -> publicAct(a, world, x -> x.withoutGroup(k))), viewer, null, lock));
            out.add(s);
        }
        return out.toArray(Ui.Element[]::new);
    }

    /** Why the viewer may not apply the preset to this area (a flag it changes is locked), or null. */
    SetRights.Denial presetLock(Player viewer, Area area, String preset) {
        var flags = Presets.of(preset);
        if (viewer == null || flags == null) return null;
        return SetRights.check(viewer, area, area.withFlags(flags), plugin.groups(), Limits.radiusCap(viewer, plugin.maxRadius(), plugin.managerRadius()));
    }

    private Ui.Element<?>[] more(PanelContext ctx, Area area, boolean admin) {
        Lang lang = plugin.lang();
        String n = area.name();
        Player viewer = ctx.player();
        String chosen = viewer == null ? "spawn" : state.preset(viewer.getUniqueId());
        Ui.Section actions = Ui.section(lang.ref("menu.actions")).list()
                .child(Ui.select("preset", lang.ref("menu.preset")).option("spawn", lang.ref("preset.spawn")).option("safe", lang.ref("preset.safe"))
                        .option("market", lang.ref("preset.market")).option("arena", lang.ref("preset.arena")).option(Presets.LIVING, lang.ref("preset.safe-growth")).value(chosen)
                        .onChange((a, v) -> { state.preset(a.player().getUniqueId(), v); a.refresh(); return Result.ok(); }))
                .child(locked(Ui.button("preset-apply").label(ctx.text("menu.preset-apply", "preset", ctx.text("preset." + chosen)))
                        .confirm(lang.ref("menu.preset-confirm-title"), ProtectPlugin.presetConfirmation(lang, viewer, n, chosen))
                        .onClick(a -> {
                            var flags = Presets.of(state.preset(a.player().getUniqueId()));
                            return flags == null ? Result.error("?") : act(a, n, false, x -> x.withFlags(flags));
                        }), viewer, null, presetLock(viewer, area, chosen)));
        if (plugin.on(Feature.BORDER))
            actions.child(Ui.button("show").label(lang.ref("menu.show")).onClick(a -> {
                if (!allowed(a.player(), plugin.area(n), false)) return Result.error(lang.plain(a.player(), "no-permission"));
                a.closeAndThen(v -> plugin.show(v, n));
                return Result.ok();
            }));
        if (admin) {
            actions.child(Ui.button("tp").label(lang.ref("menu.tp")).onClick(a -> {
                if (!admin(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
                a.closeAndThen(v -> plugin.teleport(v, n));
                return Result.ok();
            }));
            actions.child(Ui.button("delete").label(lang.ref("menu.delete")).danger()
                    .confirm(lang.ref("delete.title"), ctx.text("delete.question", "area", n))
                    .onClick(a -> {
                        if (!admin(a.player())) return Result.error(lang.plain(a.player(), "no-permission"));
                        if (!plugin.remove(a.player(), n)) return Result.error(lang.plain(a.player(), "menu.not-saved"));
                        state.select(a.player().getUniqueId(), null);
                        a.refresh();
                        return Result.ok();
                    }));
        }
        return new Ui.Element<?>[]{actions};
    }
}
