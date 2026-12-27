package at.esoren.vystormprotect;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.combat.CombatRegistry;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionEnterEvent;
import Vystorm.vystorm_core.region.RegionLeaveEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Vystorm Protect: admin-made areas (circle or square around a centre, optional height range) with allow / deny /
 * inherit flags. The plugin denies what its areas deny at Core's PROTECT stage and publishes every area as a Core region
 * so the other Vystorm plugins respect it.
 */
public final class ProtectPlugin implements Listener {
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private ProtectRuntime playerActions() { return setupActions(); }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private ProtectRuntime setupActionsPart;
    private ProtectRuntime setupActions() { ProtectRuntime h = setupActionsPart; if (h == null) setupActionsPart = h = new ProtectRuntime(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private ProtectRuntime pluginFlagActions() { return setupActions(); }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private ProtectRuntime editActions() { return setupActions(); }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private ProtectRuntime groupActions() { return setupActions(); }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private ProtectAreaCommands areaSettings() { return areaActions(); }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private ProtectAreaCommands areaActionsPart;
    private ProtectAreaCommands areaActions() { ProtectAreaCommands h = areaActionsPart; if (h == null) areaActionsPart = h = new ProtectAreaCommands(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private ProtectConsole consoleActionsPart;
    private ProtectConsole consoleActions() { ProtectConsole h = consoleActionsPart; if (h == null) consoleActionsPart = h = new ProtectConsole(this); return h; }
    // Internal parts of this class, each made on first use (stateless, a second copy from a race does no harm).
    private ProtectConsole publicActions() { return consoleActions(); }
    static final String ADMIN = "vystormprotect.admin", BYPASS = Guard.BYPASS;
    final JavaPlugin owner;

    ProtectPlugin(JavaPlugin owner) { this.owner = owner; }
    boolean isEnabled() { return owner.isEnabled(); }

    /** Server-thread decision for integrations. An unknown flag or an inactive guard inherits. */
    public String flagAt(Player player, Location at, String key) {
        Flag flag = Flag.byKey(key);
        if (flag == null || at == null || at.getWorld() == null || guard == null || !guard.active()) return "inherit";
        World world = at.getWorld();
        int x = at.getBlockX(), y = at.getBlockY(), z = at.getBlockZ();
        FlagState state = guard.state(player, flag, world, x, y, z);
        if (state == FlagState.DENY && !guard.denied(player, flag, world, x, y, z)) return "inherit";
        return state.key();
    }

    /** Exact block-list decision when a tool knows the material it will place or break. */
    public boolean mayEditBlock(Player player, Location at, org.bukkit.Material material, boolean placing) {
        if (at == null || at.getWorld() == null || material == null) throw new IllegalArgumentException("location and material are required");
        World world = at.getWorld();
        int x = at.getBlockX(), y = at.getBlockY(), z = at.getBlockZ();
        Boolean listed = guard.list(player, placing ? ListRule.BLOCK_PLACE : ListRule.BLOCK_BREAK, material.name(), world, x, y, z);
        return listed == null ? !guard.denied(player, Flag.BUILD, world, x, y, z) : !listed;
    }

    /** Placeholder name of an area in the texts (a constant so the key scan reads only real keys). */
    static final String AREA = "area", GROUP = "group";

    private API core;
    private Lang lang;
    private AreaStore store;
    /** The flags other plugins offer through Core (0.8.0): the rules, their file, the answer for Core and Core's list. */
    private PluginRuleStore pluginStore;
    private PluginFlagGuard pluginFlags;
    private PluginFlagGuard.Source offered = PluginFlagGuard.Source.NONE;
    private AutoCloseable pluginFlagLink;
    /** May change the flags of other plugins in areas the player manages (default true, like the ordinary flags). */
    static final String PLUGIN_FLAGS = "vystormprotect.flag.plugins";
    /** All areas by name, server thread only; the guard holds the matching index snapshot. */
    /** The areas, groups and public regions: read-only snapshots, replaced as a whole (Folia: read by every region thread). */
    private volatile Map<String, Area> areas = Map.of();
    /** The global groups by name (areas attach them), server thread only. */
    private volatile Map<String, Group> groups = Map.of();
    /** The stored public regions by world (0.7.0; only worlds an admin touched), server thread only. */
    private volatile Map<String, PublicRegion> publics = Map.of();

    private static <K, V> Map<K, V> snapshot(Map<K, V> next) { return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(next)); }

    /** One-off work: on a player's or a block's thread (Folia), else the main thread. */
    private volatile Vystorm.vystorm_core.schedule.TaskGroup tasks;

    Vystorm.vystorm_core.schedule.TaskGroup tasks() {
        var group = tasks;
        if (group == null) synchronized (this) {
            group = tasks;
            if (group == null) tasks = group = core.tasks().of(owner, "protect");
        }
        return group;
    }

    /** Moves a player: at once on Paper (with its answer), through Folia's asynchronous teleport there. */
    java.util.concurrent.CompletableFuture<Boolean> move(Player p, Location to) {
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded())
            return Vystorm.vystorm_core.compat.PlatformCompat.teleportAsync(p, to, org.bukkit.event.player.PlayerTeleportEvent.TeleportCause.PLUGIN);
        return java.util.concurrent.CompletableFuture.completedFuture(p.teleport(to));
    }
    private PlayerRules rules;
    private volatile Feature.Switches switches;
    private Guard guard;
    private ProtectPanels panels;
    private BorderPreview border;
    /** Own areas each online player stands in (names), for the entry messages after an area change. */
    private final Map<UUID, Set<String>> inside = new ConcurrentHashMap<>();
    /** Last deny message per player (millis), at most one a second. */
    private final Map<UUID, String> lastAction = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastNotice = new ConcurrentHashMap<>();
    /** Admins who chose "Not now" on the first-run hint during this server run. */
    private final Set<UUID> menuHintShown = ConcurrentHashMap.newKeySet();
    boolean menuHintSeen(Player p) { return !menuHintShown.add(p.getUniqueId()); }
    private String configProblem;
    private boolean configLoaded;

    // ---- lifecycle ------------------------------------------------------------------------------------------------

    void onEnable() {
        core = CoreApi.api().orElseThrow();
        core.admin().updates().spigot(owner, 140878);
        picker = CoreApi.has("player-picker");
        owner.saveDefaultConfig();
        loadSettings();
        lang = core.lang().register(owner);
        guard = new Guard(() -> on(Feature.PROTECTION), editActions()::yieldCovers);
        setupActions().registerSettings();
        store = new AreaStore(owner.getDataFolder().toPath().resolve("areas.yml"), core.data().files()::write, core.data().yaml());
        pluginStore = new PluginRuleStore(owner.getDataFolder().toPath().resolve("plugin-flags.yml"), core.data().files(), core.data().yaml());
        pluginFlags = new PluginFlagGuard(guard);
        groupActions().registerRightNodes();   // before the group nodes of areas.yml, so a group can never register a right with default false
        groupActions().loadLimits();
        loadAreas(null);
        new ProtectHandlers(guard, new ProtectHandlers.Notice() {
            public void denied(Player player) { notice(player); }
            public void denied(Player player, Flag flag, String scope) { notice(player, flag, scope); }
        }).register(owner, core.priority().stages());
        pluginFlagActions().registerEditGuard();
        pluginFlagActions().registerPluginFlags();
        if (Vystorm.vystorm_core.CoreApi.has("region-members")) try { AreaMembers.offer(owner, core, guard::index, () -> on(Feature.PROTECTION)); }
        catch (RuntimeException | LinkageError failure) { owner.getLogger().log(Level.WARNING, "Area members not offered to other plugins", failure); }
        rules = new PlayerRules(new PlayerRules.Host() {
            @Override public Guard guard() { return guard; }
            @Override public Area area(String name) { return ProtectPlugin.this.area(name); }
            @Override public void later(Runnable task) { core.tasks().of(owner, "rules").later(1, task); }
            @Override public void message(Player p, String key, Object... placeholders) { lang.actionBar(p, key, placeholders); }
            @Override public void raw(Player p, String text, String where) { say(p, text, where); }
            @Override public boolean messagesOn() { return on(Feature.MESSAGES); }
            @Override public void later(long ticks, Runnable task) { core.tasks().of(owner, "rules").later(ticks, task); }
            @Override public void later(Player p, Runnable task) { tasks().entity(p, task); }
            @Override public void later(Player p, long ticks, Runnable task) { tasks().entityLater(p, ticks, task); }
            @Override public java.util.concurrent.CompletableFuture<Boolean> teleport(Player p, Location to) { return move(p, to); }
            @Override public org.bukkit.command.Command command(String label) {
                var map = core.compat().platform().getCommandMap();
                return map == null ? null : map.getCommand(label);
            }
            @Override public void log(String line) { owner.getLogger().info(line); }
            @Override public boolean logUnexplainedFlight() { return owner.getConfig().getBoolean("repair.log-unexplained-flight", false); }
            @Override public boolean repairFlightOnJoin() { return owner.getConfig().getBoolean("repair.clear-unexplained-flight-on-join", false); }
            @Override public boolean assumeAreaGrant() { return owner.getConfig().getBoolean("flight.assume-area-grant", true); }
            @Override public int fallGraceSeconds() { return Math.clamp(owner.getConfig().getInt("flight.fall-grace-seconds", 5), 0, 60); }
        });
        rules.register(owner, core.priority().stages());
        ProtectPanels.MANAGES = guard::manages;
        groupActions().registerBypassNodes();
        // each player on his own thread (Folia); all at once on the main thread elsewhere
        core.tasks().of(owner, "rules-second").timer(20, 20, () -> tasks().eachPlayer(p -> rules.second(List.of(p))));
        core.tasks().of(owner, "player-views").timer(100, 100, this::refreshViews);
        core.tasks().of(owner, "access-ends").timer(100, 100, this::checkEnds);
        try { core.runtime().combat().register(owner, new PvpPolicy(guard)); }
        catch (RuntimeException failure) { owner.getLogger().log(Level.WARNING, "PvP policy not registered", failure); }
        owner.getServer().getPluginManager().registerEvents(this, owner);
        border = new BorderPreview(owner, core);
        panels = new ProtectPanels(this, core.gui().panels());
        try { panels.register(); } catch (RuntimeException failure) { owner.getLogger().log(Level.WARNING, "Menus not registered", failure); }
        owner.getServer().getPluginManager().registerEvents(new AreaChest.Clicks(), owner);
        try { ProtectPlaceholders.register(core.placeholders(), owner, guard, key -> lang.ref(key)); }
        catch (RuntimeException failure) { owner.getLogger().log(Level.WARNING, "Placeholders not registered", failure); }
        core.command().register(owner, lang, ProtectCommands.spec(this));
        setupActions().registerAdmin();
        core.tasks().of(owner, "bypass-reminder").timer(40, 40, playerActions()::remindBypass);
        owner.getLogger().info(areas.size() + " protected areas loaded.");
        // players online at enable (reload): what a marker left changed, then their areas
        tasks().eachPlayer(rules::join);
    }

    /** Handle of the edit guard for Core's edit ask (Core 0.71.0 and newer), or null. */
    private AutoCloseable editGuard;

    private org.bukkit.plugin.PluginManager pm() { return owner.getServer().getPluginManager(); }

    /** The flags other plugins offer right now, sorted by plugin; empty on a Core without area flags. */
    String coreWithoutFlags;

    List<PluginFlagGuard.Offered> offeredFlags() {
        try { return offered.offered(); } catch (RuntimeException | LinkageError failure) { return List.of(); }
    }

    String resolveText(CommandSender reader, String text) { return pluginFlagActions().resolveText(reader, text); }
    PluginRules pluginRules() { return pluginFlags == null ? PluginRules.EMPTY : pluginFlags.rules(); }
    PluginFlagGuard pluginFlags() { return pluginFlags; }
    boolean setPluginFlag(CommandSender sender, String scope, String subject, String key, FlagState state) { return pluginFlagActions().setPluginFlag(sender, scope, subject, key, state); }

    /** Whether an open inventory is one of this plugin's chest menus (area chest or any later one): its holder is a class of this plugin. */
    static boolean ownMenu(Object holder) {
        return holder != null && holder.getClass().getName().startsWith("at.esoren.vystormprotect.");
    }

    void onDisable() {
        var inventory = core == null ? null : core.compat().inventory();
        if (inventory != null) for (Player p : Bukkit.getOnlinePlayers()) {
            if (!Vystorm.vystorm_core.schedule.TaskGroup.owns(p)) continue; // Folia: players are kicked before plugins stop
            if (ownMenu(inventory.top(p.getOpenInventory()).getHolder())) p.closeInventory();   // the icons of a menu left open could be taken out
        }
        if (pluginFlagLink != null) {
            try { pluginFlagLink.close(); } catch (Exception ignored) { }
            pluginFlagLink = null;
            offered = PluginFlagGuard.Source.NONE;
        }
        if (editGuard != null) {
            try { editGuard.close(); } catch (Exception ignored) { }
            editGuard = null;
        }
        try { if (core != null) core.runtime().combat().unregister(owner, PvpPolicy.ID); } catch (RuntimeException | LinkageError ignored) { }
        if (border != null) border.stopAll();
        // flight, game mode, walk speed and effects from areas are saved with the player: give them back before the save
        if (rules != null) for (Player p : Bukkit.getOnlinePlayers()) {
            // Folia: a player of another region is not ours to change now; his marker gives it back when he joins next
            if (!Vystorm.vystorm_core.schedule.TaskGroup.owns(p)) continue;
            try { rules.restore(p); } catch (RuntimeException failure) { owner.getLogger().log(Level.WARNING, "Could not give " + p.getName() + " back what an area changed", failure); }
        }
        var oneOff = tasks;
        if (oneOff != null) { oneOff.close(); tasks = null; }
    }

    API core() { return core; }
    Lang lang() { return lang; }
    Guard guard() { return guard; }
    ProtectPanels panels() { return panels; }

    // ---- settings ---------------------------------------------------------------------------------------------------

    boolean saved(Feature f) { return switches == null || switches.saved(f); }

    void menuFeature(Player p, Feature f, boolean enabled) {
        if (!PanelAccess.admin(p)) return;
        if (f == Feature.PROTECTION && !enabled) {
            core().dialogs().confirm(owner, p, lang().ref(f.label()), lang().plain(p, "qol.disable"),
                    () -> { if (PanelAccess.admin(p)) setFeature(p, f, false); panels().open(p); },
                    () -> panels().open(p), PanelAccess::admin);
        } else {
            setFeature(p, f, enabled);
            panels().open(p);
        }
    }

    boolean on(Feature feature) {
        Feature.Switches s = switches;
        return s == null || s.on(feature);
    }

    void loadSettings() { setupActions().loadSettings(); }
    int defaultRadius() { return Math.min(ProtectPanels.NEW_RADIUS, maxRadius()); }
    int maxRadius() { return Math.clamp(owner.getConfig().getInt("limits.max-radius", Area.MAX_RADIUS), 1, Area.MAX_RADIUS); }

    /** The default of {@code limits.manager-max-radius}. */
    static final int MANAGER_RADIUS = 128;

    /** How far a manager without {@code vystormprotect.area.edit.radius-over-cap} may grow an area (never above max-radius). */
    int managerRadius() { return Math.clamp(owner.getConfig().getInt("limits.manager-max-radius", MANAGER_RADIUS), 1, maxRadius()); }
    int borderSeconds() { return Math.clamp(owner.getConfig().getInt("border-display.seconds", 10), 2, 60); }

    // ---- areas ------------------------------------------------------------------------------------------------------

    Collection<Area> areas() { return List.copyOf(areas.values()); }
    Area area(String name) { return name == null ? null : areas.get(name.toLowerCase(Locale.ROOT)); }
    List<String> names() { return new ArrayList<>(areas.keySet()); }

    private boolean hasAreaSnapshot;

    /** A failed reload keeps the last working snapshot. On first startup only, usable areas still protect their blocks. */
    synchronized void loadAreas(CommandSender reporter) {
        pluginFlagActions().loadPluginRules();
        AreaStore.Loaded loaded = store.load();
        for (String problem : loaded.problems()) owner.getLogger().severe(problem);
        if (!loaded.problems().isEmpty()) owner.getLogger().severe("areas.yml will not be written until it is fixed; use /protect reload after fixing it.");
        if (!loaded.problems().isEmpty() && hasAreaSnapshot) {
            owner.getLogger().severe("The areas loaded before stay in use.");
        } else {
            Map<String, Area> read = new LinkedHashMap<>();
            for (Area a : loaded.areas()) read.put(a.name(), a);
            areas = snapshot(read);
            hasAreaSnapshot = loaded.problems().isEmpty();
            groups = snapshot(loaded.groups());
            publics = snapshot(loaded.publics());
            stampAreas();
        }
        apply();
        if (reporter != null) {
            if (reporter instanceof Player) {
                for (String file : List.of("config.yml", "areas.yml", "plugin-flags.yml")) {
                    boolean accepted = switch (file) {
                        case "config.yml" -> configProblem == null;
                        case "areas.yml" -> loaded.problems().isEmpty();
                        default -> pluginStore.blocked() == null;
                    };
                    lang.send(reporter, accepted ? "reload-accepted" : "reload-rejected", "file", file);
                }
            }
            if (reporter instanceof Player && configProblem != null) lang.send(reporter, "config-broken", "where", configProblem);
            if (reporter instanceof Player && pluginStore.blocked() != null) lang.send(reporter, "reload-problems", "count", 1, "first", pluginStore.blocked());
            if (loaded.problems().isEmpty() && (!(reporter instanceof Player) || configProblem == null && pluginStore.blocked() == null)) lang.send(reporter, "reloaded", "count", areas.size());
            else if (!loaded.problems().isEmpty()) lang.send(reporter, "reload-problems", "count", loaded.problems().size(), "first", loaded.problems().getFirst());
        }
    }

    /**
     * Areas without a creation number (files of 0.5.0 and older, or added by hand) get one, in the order that decided
     * for them until now ({@link AreaIndex#stamp}); written to areas.yml at once when the file can be written.
     */
    private synchronized void stampAreas() {
        List<Area> stamped = AreaIndex.stamp(areas.values());
        Map<String, Area> next = new LinkedHashMap<>();
        boolean changed = false;
        for (Area a : stamped) { next.put(a.name(), a); changed |= a.created() != areas.get(a.name()).created(); }
        if (!changed) return;
        if (commit(Bukkit.getConsoleSender(), new LinkedHashMap<>(next))) { owner.getLogger().info("Areas numbered by age once (older wins at equal priority); saved in areas.yml."); return; }
        // not written (areas.yml has problems): the numbers still count in this run, and the next save writes them
        areas = snapshot(next);
    }

    int nextCreated() { return setupActions().nextCreated(); }
    void tellOverlaps(CommandSender sender, Area before, Area after) { setupActions().tellOverlaps(sender, before, after); }

    /** Why the winner of an overlap wins, in the reader's language: "older" or "priority N" (the winner's). */
    String overlapReason(CommandSender reader, Area self, AreaIndex.Overlap o) { return overlapReason(lang, reader, self, o); }
    static String overlapReason(Lang lang, CommandSender reader, Area self, AreaIndex.Overlap o) { return ProtectAreaCommands.overlapReason(lang, reader, self, o); }

    /** New index, Core regions, entry messages for players whose areas changed, open menus refreshed. */
    synchronized void apply() {
        long now = System.currentTimeMillis() / 1000;
        guard.index(AreaIndex.of(areas.values(), groups, now, publics));
        nextEnd = nextEnd(areas.values(), groups.values(), now);
        groupActions().registerNodes();
        refreshViews();
        editActions().publish();
        playerActions().reevaluate();
        if (rules != null) tasks().eachPlayer(rules::refresh);
        if (panels != null) panels.refreshAll();
    }

    /** The earliest end of a temporary place (epoch seconds), 0 for none; the index is rebuilt when it has passed. */
    private volatile long nextEnd;

    static long nextEnd(Collection<Area> all, Collection<Group> globals, long now) { return ProtectLookups.nextEnd(all, globals, now); }
    void checkEnds() { setupActions().checkEnds(); }
    void tellAccess(Player p) { groupActions().tellAccess(p); }
    String duration(CommandSender reader, long seconds) { return groupActions().duration(reader, seconds); }

    // ---- groups and permissions ---------------------------------------------------------------------------------------

    Map<String, Group> groups() { return Map.copyOf(groups); }
    Group globalGroup(String name) { return name == null ? null : groups.get(name.toLowerCase(Locale.ROOT)); }
    Set<String> groupNodes() { return groupActions().groupNodes(); }
    static PlayerView viewOf(org.bukkit.permissions.Permissible p, Set<String> nodes) { return ProtectAreaCommands.viewOf(p, nodes); }
    void refreshViews() { groupActions().refreshViews(); }

    /** The last {@code vystormprotect.limit.areas.<n>} seen for each player (read every 5 s while online). */
    private final Map<UUID, Limits.Limit> areaLimits = new ConcurrentHashMap<>();

    private final org.bukkit.configuration.file.YamlConfiguration limitHistory = new org.bukkit.configuration.file.YamlConfiguration();
    private java.nio.file.Path limitFile;

    Limits.Limit areaLimit(UUID id) { return groupActions().areaLimit(id); }
    static String manageNode(String area) { return "vystormprotect.manage." + area; }

    /** Saves the areas with a changed set of global groups. */
    synchronized boolean commitGroups(CommandSender sender, Map<String, Group> next) {
        return commit(sender, new LinkedHashMap<>(areas), new LinkedHashMap<>(next));
    }

    boolean changeGroup(CommandSender sender, String name, UnaryOperator<Group> change) {
        Group g = globalGroup(name);
        if (g == null) { lang.send(sender, "unknown-group", "group", name); return false; }
        Group next = change.apply(g);
        if (next == null || next.equals(g)) return next != null;
        Map<String, Group> copy = new LinkedHashMap<>(groups);
        copy.put(g.name(), next);
        return commitGroups(sender, copy);
    }
    boolean createGroup(CommandSender sender, String name, String preset) {
        String n = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        if (!Area.validName(n)) { lang.send(sender, "bad-name"); return false; }
        if (groups.containsKey(n) || Group.BUILDER.equals(n) || Group.MANAGER.equals(n)) { lang.send(sender, "group-exists", "group", n); return false; }
        Map<String, Group> copy = new LinkedHashMap<>(groups);
        copy.put(n, Group.create(n, preset == null ? "builder" : preset));
        if (!commitGroups(sender, copy)) return false;
        lang.send(sender, "group-created", "group", n, "node", Group.defaultPermission(n));
        return true;
    }

    synchronized boolean deleteGroup(CommandSender sender, String name) {
        Group g = globalGroup(name);
        if (g == null) { lang.send(sender, "unknown-group", "group", name); return false; }
        Map<String, Group> copy = new LinkedHashMap<>(groups);
        copy.remove(g.name());
        Map<String, Area> next = new LinkedHashMap<>();
        for (Area a : areas.values()) next.put(a.name(), a.extra().attached().contains(g.name()) ? a.withAttached(a.extra().attached().stream().filter(x -> !x.equals(g.name())).toList()) : a);
        PluginRules flags = pluginRules();
        for (String scope : flags.scopes()) flags = flags.withoutSubject(scope, Subject.global(g.name()));
        if (!editActions().withPluginRules(sender, flags, () -> commit(sender, next, copy))) return false;
        lang.send(sender, "group-deleted", "group", g.name());
        return true;
    }

    void say(Player p, String text, String where) { editActions().say(p, text, where); }

    /**
     * Saves the changed set first; only when areas.yml was written does the change apply. Returns false (and tells the
     * sender) when the file refused the write.
     */
    boolean commit(CommandSender sender, Map<String, Area> next) { return commit(sender, next, new LinkedHashMap<>(groups)); }

    /**
     * The one place that writes areas.yml (RightsWritePathsTest checks that): every difference to the areas and global
     * groups in use is checked against the sender's rights first ({@link SetRights#check}); a refused change is not
     * saved and the sender is told why.
     */
    boolean commit(CommandSender sender, Map<String, Area> next, Map<String, Group> nextGroups) {
        return commit(sender, next, nextGroups, new LinkedHashMap<>(publics));
    }

    /** With the public regions (0.7.0): their changes are checked too ({@link SetRights#checkPublic}). */
    synchronized boolean commit(CommandSender sender, Map<String, Area> next, Map<String, Group> nextGroups, Map<String, PublicRegion> nextPublics) {
        SetRights.Denial denied = SetRights.check(sender, areas, next, groups, nextGroups, Limits.radiusCap(sender, maxRadius(), managerRadius()));
        if (denied == null) denied = SetRights.checkPublic(sender, publics, nextPublics);
        if (denied != null) { SetRights.tell(lang, sender, denied); return false; }
        // a region that is off and empty again is not stored (the file goes back to what it was without it)
        nextPublics.values().removeIf(PublicRegion::isDefault);
        // vystormprotect.limit.areas.<n>: nobody becomes a manager of more areas than his limit (existing ones stay)
        Limits.Over over = Limits.overLimit(areas, next, this::areaLimit, System.currentTimeMillis() / 1000);
        if (over != null) { lang.send(sender, "limit.areas-full", "player", over.name(), "max", over.limit().value(), "node", over.limit().node());
            if (sender instanceof Player && Bukkit.getPlayer(over.player()) == null) lang.send(sender, "limit-verified", "time", limitHistory.getString(over.player() + ".verified", "?"));
            return false; }
        // places that have ended go with the next write (the index has ignored them since they ended)
        long now = System.currentTimeMillis() / 1000;
        next.replaceAll((k, a) -> a.withoutExpired(now));
        nextGroups.replaceAll((k, g) -> g.withoutExpired(now));
        try { store.save(next.values(), nextGroups, nextPublics.values()); }
        catch (AreaStore.Refused refused) { lang.send(sender, "save-refused", "reason", refused.getMessage()); return false; }
        catch (IOException failure) {
            if (sender instanceof Player) lang.send(sender, "save-refused", "reason", "areas.yml: " + failure.getMessage());
            else lang.send(sender, "save-failed");
            owner.getLogger().warning("Cannot save areas.yml: " + failure.getMessage());
            return false;
        }
        editActions().logAreaEdits(sender, next, nextGroups, nextPublics);
        areas = snapshot(next);
        groups = snapshot(nextGroups);
        publics = snapshot(nextPublics);
        apply();
        return true;
    }

    /** Changes one area; null from the change leaves everything as it is. */
    synchronized boolean change(CommandSender sender, String name, UnaryOperator<Area> change) {
        Area a = area(name);
        if (a == null) { lang.send(sender, "unknown-area", "area", name); return false; }
        Area next = change.apply(a);
        if (next == null || next.equals(a)) return next != null;
        Map<String, Area> copy = new LinkedHashMap<>(areas);
        copy.put(a.name(), next);
        PluginRules flags = pluginRules();
        boolean removedGroup = false;
        for (Group g : a.groups()) if (next.group(g.name()) == null) {
            removedGroup = true;
            flags = flags.withoutSubject(name, Subject.own(g.name()));
        }
        if (!(removedGroup ? editActions().withPluginRules(sender, flags, () -> commit(sender, copy)) : commit(sender, copy))) return false;
        if (!a.world().equals(next.world()) || a.x() != next.x() || a.z() != next.z() || a.radius() != next.radius() || a.shape() != next.shape()
                || a.heightLimited() != next.heightLimited() || a.minY() != next.minY() || a.maxY() != next.maxY() || a.priority() != next.priority())
            tellOverlaps(sender, a, area(next.name()));
        return true;
    }

    /** A new area; it gets the next creation number (it is the newest, so older areas it overlaps win there at equal priority). */
    synchronized boolean add(CommandSender sender, Area a) {
        Area numbered = a.created() > 0 ? a : a.withCreated(nextCreated());
        Map<String, Area> copy = new LinkedHashMap<>(areas);
        copy.put(numbered.name(), numbered);
        if (!commit(sender, copy)) return false;
        tellOverlaps(sender, null, area(numbered.name()));
        return true;
    }

    synchronized boolean remove(CommandSender sender, String name) {
        Map<String, Area> copy = new LinkedHashMap<>(areas);
        if (copy.remove(name) == null) { lang.send(sender, "unknown-area", "area", name); return false; }
        return editActions().withPluginRules(sender, pluginRules().without(name), () -> commit(sender, copy));
    }

    // ---- messages -----------------------------------------------------------------------------------------------------

    void notice(Player player) { editActions().notice(player); }
    void notice(Player player, Flag flag, String scope) { editActions().notice(player, flag, scope); }

    @EventHandler
    public void onEnter(RegionEnterEvent event) { playerActions().regionEntered(event); }

    @EventHandler
    public void onLeave(RegionLeaveEvent event) { playerActions().regionLeft(event); }

    private final Map<UUID, Set<String>> pendingTransition = new ConcurrentHashMap<>();
    private final Map<UUID, ProtectRuntime.Transition> lastTransition = new ConcurrentHashMap<>();

    private final Map<UUID, Long> lastReminder = new ConcurrentHashMap<>();

    @EventHandler
    public void onQuit(PlayerQuitEvent event) { playerActions().playerQuit(event); }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) { playerActions().worldLoaded(event); }

    // ---- first run ----------------------------------------------------------------------------------------------------

    boolean hintFor(Player p) {
        return ProtectInputs.showHint(owner.getConfig().getBoolean("first-run-hint", true), areas.size() + (publics.values().stream().anyMatch(PublicRegion::active) ? 1 : 0), p.hasPermission(ADMIN), p.getPersistentDataContainer().has(HINT_DISMISSED, org.bukkit.persistence.PersistentDataType.BYTE));
    }

    private static final org.bukkit.NamespacedKey HINT_DISMISSED = new org.bukkit.NamespacedKey("vystormprotect", "hint-dismissed");

    void dismissHint(Player p) {
        p.getPersistentDataContainer().set(HINT_DISMISSED, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) { playerActions().playerJoined(event); }
    void sendHint(Player p) { areaActions().sendHint(p); }
    void askSpawnRadius(Player p) { areaActions().askSpawnRadius(p); }

    // ---- actions (commands and menus) ---------------------------------------------------------------------------------

    World defaultWorld(CommandSender sender) { return areaActions().defaultWorld(sender); }
    static Area spawnIn(Collection<Area> all, String world) { return ProtectLookups.spawnIn(all, world); }
    String spawnName(String world) { return areaActions().spawnName(world); }
    void protectSpawn(CommandSender sender, int radius) { areaActions().protectSpawn(sender, radius); }
    boolean create(Player p, String name, Integer radius) { return areaActions().create(p, name, radius); }
    void newAreaHere(Player p) { areaActions().newAreaHere(p); }
    void newAreaNamed(Player p, String text) { areaActions().newAreaNamed(p, text); }
    static String renameNodes(Lang lang, Player p, Area area) { return ProtectAreaCommands.renameNodes(lang, p, area); }

    /** Gives the area another name (the Core region id changes with it). */
    synchronized boolean rename(CommandSender sender, String from, String to) {
        Area a = area(from);
        if (a == null) { lang.send(sender, "unknown-area", "area", from); return false; }
        String n = to == null ? "" : to.trim().toLowerCase(Locale.ROOT);
        String problem = ProtectInputs.nameProblem(n, names());
        if (problem != null) { lang.send(sender, problem, ProtectPlugin.AREA, n); return false; }
        Map<String, Area> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Area> e : areas.entrySet()) {
            if (e.getKey().equals(a.name())) copy.put(n, a.withName(n)); else copy.put(e.getKey(), e.getValue());
        }
        if (!editActions().withPluginRules(sender, pluginRules().renamed(a.name(), n), () -> commit(sender, copy))) return false;
        lang.send(sender, "renamed", "area", a.name(), "name", n);
        return true;
    }

    /** Players online now (for the "add player" rows). */
    List<Player> online() { return new ArrayList<>(Bukkit.getOnlinePlayers()); }
    Member resolve(String text) { return areaActions().resolve(text); }
    boolean addMember(CommandSender sender, String name, UUID id, String player, Member.Role role) { return areaActions().addMember(sender, name, id, player, role); }
    boolean addMember(CommandSender sender, String name, UUID id, String player, Member.Role role, long until) { return areaActions().addMember(sender, name, id, player, role, until); }

    /** Core has the player picker ({@code player-picker}); read once at start. */
    private boolean picker;

    /** "Add player" of the People part goes through Core's player picker (Core has it and it is switched on). */
    boolean picker() {
        if (!picker) return false;
        try { return PeoplePicker.available(core); } catch (RuntimeException | LinkageError failure) { return false; }
    }

    void addPlayers(Player p, String name) { areaActions().addPlayers(p, name); }
    void askMemberName(Player p, String name) { areaActions().askMemberName(p, name); }
    void askGroupName(Player p, String area) { areaActions().askGroupName(p, area); }
    void askGroupPlayer(Player p, String area, String group) { areaActions().askGroupPlayer(p, area, group); }
    void member(CommandSender sender, String name, String action, String player, String role) { areaActions().member(sender, name, action, player, role); }
    void member(CommandSender sender, String name, String action, String player, String role, String time) { areaActions().member(sender, name, action, player, role, time); }
    void setFeature(CommandSender sender, Feature feature, boolean on) { areaActions().setFeature(sender, feature, on); }

    /** Admins and the managers of at least one area may open the menu. */
    boolean mayOpenMenu(Player p) { return p.hasPermission(ADMIN) || p.hasPermission(BYPASS) || PanelAccess.managesAny(areas.values(), p); }

    // ---- 0.3.0 console paths: flags for subjects, groups, value and list flags -----------------------------------------

    String subject(CommandSender sender, Area a, String kind, String who) { return consoleActions().subject(sender, a, kind, who); }

    private Member lastResolved;

    boolean setFlag(CommandSender sender, String name, String subject, Flag f, FlagState s, String playerName) { return consoleActions().setFlag(sender, name, subject, f, s, playerName); }
    void flag(CommandSender sender, String name, String flag, String state, String kind, String who) { consoleActions().flag(sender, name, flag, state, kind, who); }
    void value(CommandSender sender, String name, String rule, String value) { consoleActions().value(sender, name, rule, value); }
    static String here(Player p) { return ProtectAreaCommands.here(p); }
    static boolean known(ListRule r, String item) { return ProtectAreaCommands.known(r, item); }
    static boolean enumHas(Class<? extends Enum<?>> type, String name) { return ProtectLookups.enumHas(type, name); }
    void list(CommandSender sender, String name, String rule, String action, String item) { consoleActions().list(sender, name, rule, action, item); }
    void group(CommandSender sender, String target, String action, String a1, String a2) { consoleActions().group(sender, target, action, a1, a2); }
    void list(CommandSender sender) { consoleActions().list(sender); }
    void info(CommandSender sender, String name) { consoleActions().info(sender, name); }

    // ---- the public region (0.7.0) ------------------------------------------------------------------------------------

    PublicRegion publicRegion(String world) { return publicActions().publicRegion(world); }
    Map<String, PublicRegion> publicRegions() { return Map.copyOf(publics); }
    List<String> publicWorlds() { return publicActions().publicWorlds(); }

    /**
     * The flags the area leaves on inherit for everyone that the public region of its world sets while it acts: there
     * they fall through to the public region (after any lower area). Empty while the region is off.
     */
    List<String> fallThrough(Area a) { return publicRegion(a.world()).fallThrough(a); }
    void publicLine(CommandSender sender, String world) { publicActions().publicLine(sender, world); }
    String publicWorld(CommandSender sender, String typed) { return publicActions().publicWorld(sender, typed); }

    /** Changes the public region of one world; null from the change leaves everything as it is. */
    synchronized boolean changePublic(CommandSender sender, String world, UnaryOperator<PublicRegion> change) {
        PublicRegion now = publicRegion(world);
        PublicRegion next = change.apply(now);
        if (next == null) return false;
        String scope = PluginRules.publicScope(world);
        PluginRules flags = pluginRules();
        boolean removedGroup = false;
        for (String group : now.groups().keySet()) if (!next.groups().containsKey(group)) {
            removedGroup = true;
            flags = flags.withoutSubject(scope, Subject.own(group));
        }
        if (next.equals(now) && flags.equals(pluginRules())) return true;
        Map<String, PublicRegion> copy = new LinkedHashMap<>(publics);
        copy.put(world, next);
        return removedGroup ? editActions().withPluginRules(sender, flags, () -> commit(sender, new LinkedHashMap<>(areas), new LinkedHashMap<>(groups), copy))
                : commit(sender, new LinkedHashMap<>(areas), new LinkedHashMap<>(groups), copy);
    }

    /** "Copy to all worlds": the flags, groups and lists of this world to every other one; each keeps its own switch. */
    synchronized boolean copyPublic(CommandSender sender, String world) {
        SetRights.Denial denied = SetRights.publicLock(sender);
        if (denied != null) { SetRights.tell(lang, sender, denied); return false; }
        PublicRegion from = publicRegion(world);
        Map<String, PublicRegion> copy = new LinkedHashMap<>(publics);
        // worlds whose region is on are left alone: a copy must never start blocking somewhere without the question
        List<String> skipped = new ArrayList<>();
        PluginRules flags = pluginRules();
        int copied = 0;
        for (String w : publicWorlds()) {
            if (w.equals(world)) continue;
            if (publicRegion(w).active()) { skipped.add(w); continue; }
            copy.put(w, from.copyTo(w, false));
            flags = flags.copied(PluginRules.publicScope(world), PluginRules.publicScope(w));
            copied++;
        }
        if (!editActions().withPluginRules(sender, flags, () -> commit(sender, new LinkedHashMap<>(areas), new LinkedHashMap<>(groups), copy))) return false;
        lang.send(sender, "public.copied", "world", world, "count", copied);
        if (!skipped.isEmpty()) lang.send(sender, "public.copy-skipped", "worlds", String.join(", ", skipped));
        return true;
    }

    void publicInfo(CommandSender sender, String typed) { publicActions().publicInfo(sender, typed); }
    void publicFlag(CommandSender sender, String flag, String state, String typed) { publicActions().publicFlag(sender, flag, state, typed); }
    static List<String> blocking(PublicRegion region, PluginRules flags) { return ProtectLookups.blocking(region, flags); }
    void publicOn(CommandSender sender, String typed, boolean confirmed) { publicActions().publicOn(sender, typed, confirmed); }
    void publicOff(CommandSender sender, String typed) { publicActions().publicOff(sender, typed); }
    boolean resetPublic(CommandSender sender, String world) { return publicActions().resetPublic(sender, world); }
    void publicReset(CommandSender sender, String typed) { publicActions().publicReset(sender, typed); }
    void publicList(CommandSender sender, String rule, String action, String first, String second) { publicActions().publicList(sender, rule, action, first, second); }
    void publicGroup(CommandSender sender, String name, String action, String a1, String a2, String a3) { publicActions().publicGroup(sender, name, action, a1, a2, a3); }
    void askPublicGroupName(Player p, String world) { publicActions().askPublicGroupName(p, world); }
    void askPublic(Player p, String questionKey, String current, java.util.function.Function<String, String> apply) { publicActions().askPublic(p, questionKey, current, apply); }

    /** "the public region of world" in the reader's language, where a message names an area. */
    String publicLabel(CommandSender reader, String world) { return lang.plain(reader, "public.label", "world", world); }
    void radius(CommandSender sender, String name, int radius) { areaSettings().radius(sender, name, radius); }
    void height(CommandSender sender, String name, String min, Integer max) { areaSettings().height(sender, name, min, max); }
    void centre(Player p, String name) { areaSettings().centre(p, name); }
    void shape(CommandSender sender, String name, String shape) { areaSettings().shape(sender, name, shape); }
    void flag(CommandSender sender, String name, String flag, String state) { consoleActions().flag(sender, name, flag, state); }
    static String presetConfirmation(Lang lang, Player player, String name, String preset) { return ProtectAreaCommands.presetConfirmation(lang, player, name, preset); }
    void preset(CommandSender sender, String name, String preset) { areaSettings().preset(sender, name, preset); }
    void kind(CommandSender sender, String name, String kind) { areaSettings().kind(sender, name, kind); }
    void priority(CommandSender sender, String name, int priority) { areaSettings().priority(sender, name, priority); }
    void difficulty(CommandSender sender, String name, String value) { areaSettings().difficulty(sender, name, value); }

    void teleport(Player p, String name) { areaSettings().teleport(p, name); }

    void delete(CommandSender sender, String name, boolean confirmed) { areaSettings().delete(sender, name, confirmed); }
    void show(Player p, String name) { areaSettings().show(p, name); }
    void bypass(Player p) { areaSettings().bypass(p); }
    String flightPreview(CommandSender sender, String target) { return areaSettings().flightPreview(sender, target); }


    void previewFlight(CommandSender sender, String who) { areaSettings().previewFlight(sender, who); }
    void askFlight(Player p, String target) { areaSettings().askFlight(p, target); }
    void fixFlight(CommandSender sender, String who) { areaSettings().fixFlight(sender, who); }
    void reload(CommandSender sender) { areaSettings().reload(sender); }
    void openMenu(Player p) { panels.open(p); }

    /** For the tests and the placeholder: names of the online players' current areas. */
    Map<UUID, Set<String>> insideView() { return new HashMap<>(inside); }

    // Same entries as before the split, kept so callers that look them up by name still find them.
    private void loadLimits() { groupActions().loadLimits(); }

    // ---- bridges for the parts in this package: static, so the members stay private and mocks of this class still
    // run the real member (a private member is never stubbed); "// in X" marks a member that now lives in the part X
    static boolean showsEntry(ProtectPlugin o, Area a) { return o.editActions().showsEntry(a); } // in ProtectRuntime
    static API core(ProtectPlugin o) { return o.core; }
    static Lang lang(ProtectPlugin o) { return o.lang; }
    static ProtectPanels panels(ProtectPlugin o) { return o.panels; }
    static Map<String, PublicRegion> publics(ProtectPlugin o) { return o.publics; }
    static void listEdited(ProtectPlugin o, CommandSender sender, String area, ListRule list, String action, String item, List<String> entries) { o.consoleActions().listEdited(sender, area, list, action, item, entries); } // in ProtectConsole
    static Guard guard(ProtectPlugin o) { return o.guard; }
    static Member lastResolved(ProtectPlugin o) { return o.lastResolved; }
    static void lastResolved(ProtectPlugin o, Member value) { o.lastResolved = value; }
    static Map<String, Area> areas(ProtectPlugin o) { return o.areas; }
    static Map<String, Group> groups(ProtectPlugin o) { return o.groups; }
    static BorderPreview border(ProtectPlugin o) { return o.border; }
    static PlayerRules rules(ProtectPlugin o) { return o.rules; }
    static Map<UUID, Long> lastReminder(ProtectPlugin o) { return o.lastReminder; }
    static java.nio.file.Path limitFile(ProtectPlugin o) { return o.limitFile; }
    static void limitFile(ProtectPlugin o, java.nio.file.Path value) { o.limitFile = value; }
    static org.bukkit.configuration.file.YamlConfiguration limitHistory(ProtectPlugin o) { return o.limitHistory; }
    static Map<UUID, Limits.Limit> areaLimits(ProtectPlugin o) { return o.areaLimits; }
    static boolean withPluginRules(ProtectPlugin o, CommandSender sender, PluginRules next, java.util.function.BooleanSupplier saveAreas) { return o.editActions().withPluginRules(sender, next, saveAreas); }
    static PluginFlagGuard pluginFlags(ProtectPlugin o) { return o.pluginFlags; }
    static PluginRuleStore pluginStore(ProtectPlugin o) { return o.pluginStore; }
    static Map<UUID, String> lastAction(ProtectPlugin o) { return o.lastAction; }
    static Map<UUID, Long> lastNotice(ProtectPlugin o) { return o.lastNotice; }
    static void logEdit(ProtectPlugin o, CommandSender actor, String key, Object old, Object value) { o.editActions().logEdit(actor, key, old, value); } // in ProtectRuntime
    static void editGuard(ProtectPlugin o, AutoCloseable value) { o.editGuard = value; }
    static void offered(ProtectPlugin o, PluginFlagGuard.Source value) { o.offered = value; }
    static void pluginFlagLink(ProtectPlugin o, AutoCloseable value) { o.pluginFlagLink = value; }
    static org.bukkit.plugin.PluginManager pm(ProtectPlugin o) { return o.pm(); }
    static List<Group> membershipGroups(ProtectPlugin o, Area a) { return o.groupActions().membershipGroups(a); } // in ProtectRuntime
    static boolean configLoaded(ProtectPlugin o) { return o.configLoaded; }
    static void configLoaded(ProtectPlugin o, boolean value) { o.configLoaded = value; }
    static String configProblem(ProtectPlugin o) { return o.configProblem; }
    static void configProblem(ProtectPlugin o, String value) { o.configProblem = value; }
    static long nextEnd(ProtectPlugin o) { return o.nextEnd; }
    static Feature.Switches switches(ProtectPlugin o) { return o.switches; }
    static void switches(ProtectPlugin o, Feature.Switches value) { o.switches = value; }
    static Limits.Limit observeLimit(ProtectPlugin o, Player p, boolean leaving) { return o.groupActions().observeLimit(p, leaving); } // in ProtectRuntime
    static void publish(ProtectPlugin o) { o.editActions().publish(); } // in ProtectRuntime
    static Set<UUID> menuHintShown(ProtectPlugin o) { return o.menuHintShown; }
    static Map<UUID, Set<String>> inside(ProtectPlugin o) { return o.inside; }
    static Map<UUID, ProtectRuntime.Transition> lastTransition(ProtectPlugin o) { return o.lastTransition; }
    static Map<UUID, Set<String>> pendingTransition(ProtectPlugin o) { return o.pendingTransition; }
}
