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
        guard = new Guard(() -> on(Feature.PROTECTION), this::yieldCovers);
        registerSettings();
        store = new AreaStore(owner.getDataFolder().toPath().resolve("areas.yml"), core.data().files()::write);
        pluginStore = new PluginRuleStore(owner.getDataFolder().toPath().resolve("plugin-flags.yml"), core.data().files());
        pluginFlags = new PluginFlagGuard(guard);
        registerRightNodes();   // before the group nodes of areas.yml, so a group can never register a right with default false
        loadLimits();
        loadAreas(null);
        new ProtectHandlers(guard, new ProtectHandlers.Notice() {
            public void denied(Player player) { notice(player); }
            public void denied(Player player, Flag flag, String scope) { notice(player, flag, scope); }
        }).register(owner, core.priority().stages());
        registerEditGuard();
        registerPluginFlags();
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
            @Override public void log(String line) { owner.getLogger().info(line); }
            @Override public boolean logUnexplainedFlight() { return owner.getConfig().getBoolean("repair.log-unexplained-flight", false); }
            @Override public boolean repairFlightOnJoin() { return owner.getConfig().getBoolean("repair.clear-unexplained-flight-on-join", false); }
            @Override public boolean assumeAreaGrant() { return owner.getConfig().getBoolean("flight.assume-area-grant", true); }
            @Override public int fallGraceSeconds() { return Math.clamp(owner.getConfig().getInt("flight.fall-grace-seconds", 5), 0, 60); }
        });
        rules.register(owner, core.priority().stages());
        ProtectPanels.MANAGES = guard::manages;
        registerBypassNodes();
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
        registerAdmin();
        core.tasks().of(owner, "bypass-reminder").timer(40, 40, this::remindBypass);
        owner.getLogger().info(areas.size() + " protected areas loaded.");
        // players online at enable (reload): what a marker left changed, then their areas
        tasks().eachPlayer(rules::join);
    }

    /** Handle of the edit guard for Core's edit ask (Core 0.71.0 and newer), or null. */
    private AutoCloseable editGuard;

    /**
     * On a Core with {@code edit-ask-own-regions}: bulk edits and Core's BUILD picks get the same answer for a player
     * as building by hand. On an older Core nothing changes (Core reads the published flag {@code build}).
     */
    private void registerEditGuard() {
        if (!CoreApi.has(EditGuardLink.CAPABILITY)) return;
        try { editGuard = EditGuardLink.register(owner, core, guard); }
        catch (RuntimeException | LinkageError failure) { owner.getLogger().log(Level.WARNING, "Edit guard not registered; tools follow the published build flag", failure); }
    }

    /**
     * On a Core with {@code area-flags} (0.74.0): the features other plugins offer as flags are listed in the menu and
     * answered per area. On an older Core the menu shows no plugin flags and nothing else changes.
     */
    private void registerPluginFlags() {
        try { pm().addPermission(new org.bukkit.permissions.Permission(PLUGIN_FLAGS, "Change the flags of other plugins in areas the player manages", org.bukkit.permissions.PermissionDefault.TRUE)); }
        catch (IllegalArgumentException already) { /* a reload */ }
        if (!CoreApi.has(PluginFlagLink.CAPABILITY)) {
            org.bukkit.plugin.Plugin corePlugin = pm().getPlugin("vystorm_core");
            coreWithoutFlags = corePlugin == null ? "?" : corePlugin.getDescription().getVersion();
            owner.getLogger().info("Core " + coreWithoutFlags + ": other-plugin flags require Core 0.74.0.");
            return;
        }
        try {
            PluginFlagLink link = PluginFlagLink.register(owner, core, pluginFlags);
            pluginFlagLink = link;
            offered = link;
        } catch (RuntimeException | LinkageError failure) { owner.getLogger().log(Level.WARNING, "Plugin flags not registered; the features of other plugins stay allowed everywhere", failure); }
    }

    private org.bukkit.plugin.PluginManager pm() { return owner.getServer().getPluginManager(); }

    /** The flags other plugins offer right now, sorted by plugin; empty on a Core without area flags. */
    String coreWithoutFlags;

    List<PluginFlagGuard.Offered> offeredFlags() {
        try { return offered.offered(); } catch (RuntimeException | LinkageError failure) { return List.of(); }
    }

/** A label or description of another plugin (plain text or a lang reference) in the reader's language. */
    String resolveText(CommandSender reader, String text) {
        if (text == null) return "";
        try { return core.lang().resolve(reader, text); } catch (RuntimeException failure) { return text; }
    }

    PluginRules pluginRules() { return pluginFlags == null ? PluginRules.EMPTY : pluginFlags.rules(); }
    PluginFlagGuard pluginFlags() { return pluginFlags; }

    /** Reads plugin-flags.yml; a broken file keeps the rules in use and refuses writes until it is fixed. */
    private void loadPluginRules() {
        PluginRules loaded = pluginStore.load();
        if (pluginStore.blocked() != null) {
            owner.getLogger().severe(pluginStore.blocked());
            owner.getLogger().severe("plugin-flags.yml will not be written until it is fixed; use /protect reload after fixing it.");
            return;
        }
        pluginFlags.rules(loaded);
    }

    /** The one place that writes plugin-flags.yml: saved first, applied only when the file was written. */
    private boolean commitPluginRules(CommandSender sender, PluginRules next) {
        if (next.equals(pluginFlags.rules())) return true;
        try { pluginStore.save(next); }
        catch (IOException failure) {
            if (sender != null) lang.send(sender, "save-refused", "reason", failure.getMessage());
            owner.getLogger().warning("Cannot save plugin-flags.yml: " + failure.getMessage());
            return false;
        }
        pluginFlags.rules(next);
        if (panels != null) panels.refreshAll();
        return true;
    }

    /**
     * Sets what a subject of a scope (an area name, {@link PluginRules#publicScope}, or {@link PluginRules#GLOBAL})
     * says about a flag another plugin offers. The caller has checked the sender's rights.
     */
    boolean setPluginFlag(CommandSender sender, String scope, String subject, String key, FlagState state) {
        if (!PluginRules.validKey(key) || !Subject.valid(subject)) return false;
        FlagState before = pluginFlags.rules().get(scope, subject, key);
        if (!commitPluginRules(sender, pluginFlags.rules().with(scope, subject, key, state))) return false;
        if (before != state) logEdit(sender, scope + "/" + subject + "/" + key, before, state);
        return true;
    }

    void onDisable() {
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
        if (!ProtectPanels.admin(p)) return;
        if (f == Feature.PROTECTION && !enabled) {
            core().dialogs().confirm(owner, p, lang().ref(f.label()), lang().plain(p, "qol.disable"),
                    () -> { if (ProtectPanels.admin(p)) setFeature(p, f, false); panels().open(p); },
                    () -> panels().open(p), ProtectPanels::admin);
        } else {
            setFeature(p, f, enabled);
            panels().open(p);
        }
    }

    boolean on(Feature feature) {
        Feature.Switches s = switches;
        return s == null || s.on(feature);
    }

    /** Reads config.yml; a file with a YAML error is left as it is and the last good settings stay. */
    void loadSettings() {
        configProblem = YamlCheck.problem(new java.io.File(owner.getDataFolder(), "config.yml"));
        if (configProblem != null) {
            owner.getLogger().severe("config.yml has a YAML error at " + configProblem + ". The file was left unchanged; "
                    + (configLoaded ? "the last working settings stay in use." : "the default settings are used."));
            if (configLoaded) return;
        } else owner.reloadConfig();
        configLoaded = true;
        Feature.Switches before = switches;
        switches = Feature.Switches.read(owner.getConfig());
        if (before != null && !before.equals(switches) && core != null) {
            try { core.command().refresh(); } catch (RuntimeException ignored) { }
        }
        // protection switched off (or on): what areas give is taken back (or given) at once
        if (before != null && !before.equals(switches) && rules != null) tasks().eachPlayer(rules::refresh);
        if (border != null && !on(Feature.BORDER)) border.stopAll();
    }

    private void registerSettings() {
        try {
            var config = core.settings().config();
            config.register(owner, "config.yml", this::loadSettings);
            for (Feature f : Feature.values()) config.feature(owner, f.path, lang.ref(f.label()), lang.ref(f.description()));
            for (String path : Feature.PLAIN) config.feature(owner, path, lang.ref(Feature.plainLabel(path)), lang.ref(Feature.plainDescription(path)));
            config.range(owner, "limits.max-radius", 1, Area.MAX_RADIUS, 1);
            config.range(owner, "limits.manager-max-radius", 1, Area.MAX_RADIUS, 1);
            config.label(owner, "bypass-reminder-seconds", lang.ref("bypass-reminder-setting"), lang.ref("bypass-reminder-description"));
            config.range(owner, "bypass-reminder-seconds", 0, 3600, 1);
            config.feature(owner, "repair.log-unexplained-flight", lang.ref("flight-log-setting"), lang.ref("flight-log-description"));
            config.range(owner, "border-display.seconds", 2, 60, 1);
            config.range(owner, "flight.fall-grace-seconds", 0, 60, 1);
        } catch (RuntimeException failure) { owner.getLogger().fine("Config editor not registered: " + failure); }
    }

    int defaultRadius() { return Math.min(ProtectPanels.NEW_RADIUS, maxRadius()); }

    int maxRadius() { return Math.clamp(owner.getConfig().getInt("limits.max-radius", Area.MAX_RADIUS), 1, Area.MAX_RADIUS); }

    /** The default of {@code limits.manager-max-radius}. */
    static final int MANAGER_RADIUS = 128;

    /** How far a manager without {@code vystormprotect.area.edit.radius-over-cap} may grow an area (never above max-radius). */
    int managerRadius() { return Math.clamp(owner.getConfig().getInt("limits.manager-max-radius", MANAGER_RADIUS), 1, maxRadius()); }

    int borderSeconds() { return Math.clamp(owner.getConfig().getInt("border-display.seconds", 10), 2, 60); }

    private void registerAdmin() {
        try {
            core.admin().register(owner, new Vystorm.vystorm_core._uiMethods.admin.AdminModule("protect", lang.ref("admin.title"), owner.getName(), "protect", ADMIN, "protect",
                    List.of(new Vystorm.vystorm_core._uiMethods.admin.AdminAction("list", lang.ref("admin.list"), ADMIN, "list", "", "", false),
                            new Vystorm.vystorm_core._uiMethods.admin.AdminAction("info", lang.ref("admin.info"), ADMIN, "info", "<area>", "spawn", false),
                            new Vystorm.vystorm_core._uiMethods.admin.AdminAction("spawn", lang.ref("admin.spawn"), ADMIN, "spawn", "<radius>", String.valueOf(defaultRadius()), true),
                            new Vystorm.vystorm_core._uiMethods.admin.AdminAction("bypass", lang.ref("admin.bypass"), BYPASS, "bypass", "", "", false),
                            new Vystorm.vystorm_core._uiMethods.admin.AdminAction("reload", lang.ref("admin.reload"), ADMIN, "reload", "", "", true))));
        } catch (RuntimeException failure) { owner.getLogger().fine("Admin module not registered: " + failure); }
    }

    // ---- areas ------------------------------------------------------------------------------------------------------

    Collection<Area> areas() { return List.copyOf(areas.values()); }

    Area area(String name) { return name == null ? null : areas.get(name.toLowerCase(Locale.ROOT)); }

    List<String> names() { return new ArrayList<>(areas.keySet()); }

    private boolean hasAreaSnapshot;

    /** A failed reload keeps the last working snapshot. On first startup only, usable areas still protect their blocks. */
    synchronized void loadAreas(CommandSender reporter) {
        loadPluginRules();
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

    /** The next creation number: one more than the highest in use. */
    int nextCreated() {
        int max = 0;
        for (Area a : areas.values()) max = Math.max(max, a.created());
        return max + 1;
    }

    /**
     * After a change: where the area now overlaps an area that wins there (older, or a higher priority) and did not
     * before, the sender is told. Information only: size and shape never give precedence.
     */
    void tellOverlaps(CommandSender sender, Area before, Area after) {
        if (sender == null || after == null) return;
        Set<String> losing = new HashSet<>();
        if (before != null) for (AreaIndex.Overlap o : AreaIndex.overlaps(before, areas.values())) if (!o.wins()) losing.add(o.other().name());
        for (AreaIndex.Overlap o : AreaIndex.overlaps(after, areas.values()))
            if (!o.wins() && !losing.contains(o.other().name()))
                lang.send(sender, "overlap-older", AREA, after.name(), "other", o.other().name(), "reason", overlapReason(sender, after, o));
    }

    /** Why the winner of an overlap wins, in the reader's language: "older" or "priority N" (the winner's). */
    String overlapReason(CommandSender reader, Area self, AreaIndex.Overlap o) { return overlapReason(lang, reader, self, o); }

    static String overlapReason(Lang lang, CommandSender reader, Area self, AreaIndex.Overlap o) {
        if (!o.byPriority()) return lang.plain(reader, "overlap.older");
        return lang.plain(reader, "overlap.priority", "priority", o.wins() ? self.priority() : o.other().priority());
    }

    /** New index, Core regions, entry messages for players whose areas changed, open menus refreshed. */
    synchronized void apply() {
        long now = System.currentTimeMillis() / 1000;
        guard.index(AreaIndex.of(areas.values(), groups, now, publics));
        nextEnd = nextEnd(areas.values(), groups.values(), now);
        registerNodes();
        refreshViews();
        publish();
        reevaluate();
        if (rules != null) tasks().eachPlayer(rules::refresh);
        if (panels != null) panels.refreshAll();
    }

    /** The earliest end of a temporary place (epoch seconds), 0 for none; the index is rebuilt when it has passed. */
    private volatile long nextEnd;

    static long nextEnd(Collection<Area> all, Collection<Group> globals, long now) {
        long next = 0;
        for (Area a : all) { long t = a.nextEnd(now); if (t > 0 && (next == 0 || t < next)) next = t; }
        for (Group g : globals) { long t = g.nextEnd(now); if (t > 0 && (next == 0 || t < next)) next = t; }
        return next;
    }

    /** Every few seconds: when a temporary place has ended, the lookups are built again without it. */
    void checkEnds() {
        long end = nextEnd;
        long now = System.currentTimeMillis() / 1000;
        if (end > 0 && now >= end) {
            Collection<Area> before = areas.values();
            tasks().eachPlayer(p -> {
                Location l = p.getLocation();
                for (Area a : before) if (a.world().equals(p.getWorld().getName()) && a.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ()))
                    for (Group g : membershipGroups(a)) if (g.until(p.getUniqueId()) >= end && g.until(p.getUniqueId()) <= now)
                        lang.send(p, "grant-ended", "area", a.name(), "group", g.name());
            });
            apply();
        }
    }

    private List<Group> membershipGroups(Area a) {
        List<Group> result = new ArrayList<>(a.groups());
        for (String attached : a.extra().attached()) {
            Group group = groups.get(attached);
            if (group != null) result.add(group);
        }
        return result;
    }

    /** On join: how long the player's temporary places in areas still last. */
    void tellAccess(Player p) {
        long now = System.currentTimeMillis() / 1000;
        List<String> grants = new ArrayList<>();
        for (Area a : areas.values())
            for (Group g : membershipGroups(a)) {
                long t = g.until(p.getUniqueId());
                if (t > now && g.players().containsKey(p.getUniqueId())) grants.add(a.name() + " (" + duration(p, t - now) + ")");
            }
        if (!grants.isEmpty()) lang.send(p, "access-summary", "grants", String.join(", ", grants));
    }

    /** A length as the largest whole unit (days, hours or minutes) in the reader's language. */
    String duration(CommandSender reader, long seconds) {
        if (seconds >= 86_400) return lang.plain(reader, "duration.days", "n", seconds / 86_400);
        if (seconds >= 3600) return lang.plain(reader, "duration.hours", "n", seconds / 3600);
        if (seconds <= 0) return lang.plain(reader, "access-expired");
        return lang.plain(reader, "duration.minutes", "n", Math.max(1, seconds / 60));
    }

    // ---- groups and permissions ---------------------------------------------------------------------------------------

    Map<String, Group> groups() { return Map.copyOf(groups); }

    Group globalGroup(String name) { return name == null ? null : groups.get(name.toLowerCase(Locale.ROOT)); }

    /** Every permission node that puts players into a group (global and own groups of all areas). */
    Set<String> groupNodes() {
        Set<String> out = new HashSet<>();
        for (Group g : groups.values()) if (!g.permission().isEmpty()) out.add(g.permission());
        for (Area a : areas.values()) for (Group g : a.groups()) if (!g.permission().isEmpty()) out.add(g.permission());
        for (PublicRegion r : publics.values()) for (Group g : r.groups().values()) if (!g.permission().isEmpty()) out.add(g.permission());
        return out;
    }

    /** What the guard needs to know about the player's permissions, built here and never in a block event. */
    static PlayerView viewOf(org.bukkit.permissions.Permissible p, Set<String> nodes) {
        Set<String> held = new HashSet<>();
        for (String n : nodes) if (p.hasPermission(n)) held.add(n);
        boolean[] bypass = new boolean[Flag.values().length];
        // a parent's node lifts its children too (declared before them, so already known here)
        for (Flag f : Flag.values()) bypass[f.ordinal()] = p.hasPermission(PlayerView.bypassNode(f)) || f.parent() != null && bypass[f.parent().ordinal()];
        return new PlayerView(held, bypass);
    }

    /** On join, every 5 seconds and after every change: permission groups and bypass nodes per online player. */
    void refreshViews() {
        if (guard == null) return;
        Set<String> nodes = groupNodes();
        tasks().eachPlayer(p -> {
            PlayerView previous = guard.view(p.getUniqueId());
            PlayerView current = viewOf(p, nodes);
            guard.view(p.getUniqueId(), current);
            if (rules != null && !current.equals(previous)) rules.refresh(p);
            observeLimit(p, false);
        });
    }

    /** The last {@code vystormprotect.limit.areas.<n>} seen for each player (read every 5 s while online). */
    private final Map<UUID, Limits.Limit> areaLimits = new ConcurrentHashMap<>();

    private final org.bukkit.configuration.file.YamlConfiguration limitHistory = new org.bukkit.configuration.file.YamlConfiguration();
    private java.nio.file.Path limitFile;
    private void loadLimits() {
        limitFile = owner.getDataFolder().toPath().resolve("area-limits.yml");
        if (!java.nio.file.Files.exists(limitFile)) return;
        try {
            limitHistory.load(limitFile.toFile());
            for (String id : limitHistory.getKeys(false)) {
                if (!limitHistory.isInt(id + ".value")) throw new IllegalArgumentException("missing limit for " + id);
                areaLimits.put(UUID.fromString(id), new Limits.Limit(limitHistory.getInt(id + ".value"), limitHistory.getString(id + ".node")));
            }
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException | IllegalArgumentException failure) {
            owner.getLogger().warning("Cannot read area-limits.yml: " + failure.getMessage());
            limitFile = null;
        }
    }

    private Limits.Limit observeLimit(Player p, boolean leaving) {
        UUID id = p.getUniqueId();
        Limits.Limit observed = Limits.areas(p);
        Limits.Limit prior = areaLimits.put(id, observed);
        if (limitFile != null && (leaving || !observed.equals(prior))) {
            limitHistory.set(id + ".value", observed.value());
            limitHistory.set(id + ".node", observed.node());
            limitHistory.set(id + ".verified", java.time.Instant.now().toString());
            try { core.data().files().write(limitFile, limitHistory.saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
            catch (IOException failure) { owner.getLogger().warning("Cannot save area-limits.yml: " + failure.getMessage()); }
        }
        return observed;
    }

    /** A player's area limit: read now when online, else the last one seen this run, else none. */
    Limits.Limit areaLimit(UUID id) {
        Player p = id == null ? null : Bukkit.getPlayer(id);
        if (p != null) return observeLimit(p, false);
        return areaLimits.get(id);
    }

    /**
     * Group, management and per-flag bypass nodes are registered with default false: an undeclared node counts as
     * held by every op, which would put ops into every group and lift every flag for them.
     */
    private void registerNode(String node, String description) {
        var pm = owner.getServer().getPluginManager();
        if (node == null || node.isEmpty() || pm.getPermission(node) != null) return;
        try { pm.addPermission(new org.bukkit.permissions.Permission(node, description, org.bukkit.permissions.PermissionDefault.FALSE)); }
        catch (IllegalArgumentException already) { /* registered meanwhile */ }
    }

    private void registerBypassNodes() {
        for (Flag f : Flag.values()) registerNode(PlayerView.bypassNode(f), "Vystorm Protect: the flag " + f.key + " never applies to this player");
        registerRightNodes();
    }

    /**
     * The rights per flag are declared in plugin.yml (with their defaults and children); a node that is missing there
     * (an edited plugin.yml) is registered here with the same default, so an ordinary right never turns op-only.
     */
    private void registerRightNodes() {
        var pm = owner.getServer().getPluginManager();
        for (SetRights.Node n : SetRights.leaves()) {
            if (pm.getPermission(n.node()) != null) continue;
            try { pm.addPermission(new org.bukkit.permissions.Permission(n.node(), n.description(), n.adminGrade() ? org.bukkit.permissions.PermissionDefault.OP : org.bukkit.permissions.PermissionDefault.TRUE)); }
            catch (IllegalArgumentException already) { /* registered meanwhile */ }
        }
        for (var e : SetRights.parents().entrySet()) {
            if (pm.getPermission(e.getKey()) != null) continue;
            Map<String, Boolean> children = new LinkedHashMap<>();
            for (String c : e.getValue()) children.put(c, true);
            try { pm.addPermission(new org.bukkit.permissions.Permission(e.getKey(), SetRights.parentText(e.getKey()), org.bukkit.permissions.PermissionDefault.FALSE, children)); }
            catch (IllegalArgumentException already) { /* registered meanwhile */ }
        }
    }

    private void registerNodes() {
        for (String n : groupNodes()) registerNode(n, "Vystorm Protect group");
        for (Area a : areas.values()) registerNode(manageNode(a.name()), "Vystorm Protect: manage the area " + a.name());
    }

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
        if (!withPluginRules(sender, flags, () -> commit(sender, next, copy))) return false;
        lang.send(sender, "group-deleted", "group", g.name());
        return true;
    }

    /** Says a greeting or farewell text (from an area) in the chat, the action bar or as a title. */
    void say(Player p, String text, String where) {
        var t = net.kyori.adventure.text.Component.text(text);
        switch (where == null ? "" : where) {
            case "actionbar" -> core.compat().platform().sendActionBar(p, t);
            case "title" -> p.sendTitle(text, "", 5, 50, 10);
            default -> core.compat().platform().sendMessage(p, t);
        }
    }

    private void publish() {
        try {
            var regions = core.area().regions();
            for (String kind : Area.KINDS)
                regions.sync(owner, kind, RegionPublisher.regions(areas.values(), w -> { World world = Bukkit.getWorld(w); return world == null ? null : world.getUID(); }, kind));
        } catch (RuntimeException failure) { owner.getLogger().log(Level.WARNING, "Areas not published as Core regions", failure); }
    }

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
        logAreaEdits(sender, next, nextGroups, nextPublics);
        areas = snapshot(next);
        groups = snapshot(nextGroups);
        publics = snapshot(nextPublics);
        apply();
        return true;
    }

    private boolean withPluginRules(CommandSender sender, PluginRules next, java.util.function.BooleanSupplier saveAreas) {
        PluginRules before = pluginRules();
        try {
            if (pluginStore != null) pluginStore.verifyCurrent();
            if (next.equals(before)) return saveAreas.getAsBoolean();
            if (!SetRights.may(sender, PLUGIN_FLAGS)) { lang.send(sender, "menu.plugins-locked"); return false; }
            String snapshot = pluginStore.snapshot();
            pluginStore.save(next);
            pluginFlags.rules(next);
            if (!saveAreas.getAsBoolean()) {
                pluginFlags.rules(before);
                pluginStore.restore(snapshot);
                return false;
            }
        } catch (IOException failure) {
            lang.send(sender, "save-refused", "reason", "plugin-flags.yml: " + failure.getMessage());
            owner.getLogger().warning("Cannot save plugin-flags.yml: " + failure.getMessage());
            return false;
        }
        if (panels != null) panels.refreshAll();
        return true;
    }

    private void logAreaEdits(CommandSender actor, Map<String, Area> next, Map<String, Group> nextGroups, Map<String, PublicRegion> nextPublics) {
        var before = AreaStore.write(changedEntries(areas, next).values(), changedEntries(groups, nextGroups),
                changedEntries(publics, nextPublics).values()).getValues(true);
        var after = AreaStore.write(changedEntries(next, areas).values(), changedEntries(nextGroups, groups),
                changedEntries(nextPublics, publics).values()).getValues(true);
        Set<String> keys = new java.util.TreeSet<>(before.keySet());
        keys.addAll(after.keySet());
        for (String key : keys) {
            if (key.equals("version")) continue;
            Object old = before.get(key), value = after.get(key);
            if (old instanceof org.bukkit.configuration.ConfigurationSection || value instanceof org.bukkit.configuration.ConfigurationSection) continue;
            if (!java.util.Objects.equals(old, value)) logEdit(actor, key, old, value);
        }
    }

    private static <T> Map<String, T> changedEntries(Map<String, T> values, Map<String, T> comparison) {
        Map<String, T> changed = new LinkedHashMap<>();
        values.forEach((key, value) -> { if (!java.util.Objects.equals(value, comparison.get(key))) changed.put(key, value); });
        return changed;
    }

    private void logEdit(CommandSender actor, String key, Object old, Object value) {
        String line = "Protect edit [" + actor.getName() + "] " + key + ": " + old + " -> " + value;
        owner.getLogger().info(line.replace('\n', ' ').replace('\r', ' '));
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
        if (!(removedGroup ? withPluginRules(sender, flags, () -> commit(sender, copy)) : commit(sender, copy))) return false;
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
        return withPluginRules(sender, pluginRules().without(name), () -> commit(sender, copy));
    }

    // ---- Core regions of other plugins (yield-to) ---------------------------------------------------------------------

    private boolean yieldCovers(World world, int x, int y, int z, List<String> kinds) {
        try {
            for (Region r : core.area().regions().at(world.getUID(), x, y, z))
                if (kinds.contains(r.kind()) && RegionPublisher.areaOf(r) == null) return true;
        } catch (RuntimeException ignored) { }
        return false;
    }

    // ---- messages -----------------------------------------------------------------------------------------------------

    void notice(Player player) { notice(player, null, ""); }

    void notice(Player player, Flag flag, String scope) {
        if (!owner.getConfig().getBoolean("deny-message", true)) return;
        long now = System.currentTimeMillis();
        Long last = lastNotice.put(player.getUniqueId(), now);
        String action = flag + "/" + scope;
        String previous = lastAction.put(player.getUniqueId(), action);
        if (action.equals(previous) && last != null && now - last < 2000) return;
        if (flag == null) lang.actionBar(player, "protected");
        else lang.actionBar(player, "rule-denial", "area", scope, "action", lang.plain(player, "flag." + flag.key));
    }

    private boolean showsEntry(Area a) {
        return a != null && on(Feature.MESSAGES) && a.state(Flag.ENTRY_MESSAGES) != FlagState.DENY;
    }

    @EventHandler
    public void onEnter(RegionEnterEvent event) {
        String name = RegionPublisher.areaOf(event.region());
        if (name == null) return;
        queueTransition(event.getPlayer());
        inside.computeIfAbsent(event.getPlayer().getUniqueId(), k -> ConcurrentHashMap.newKeySet()).add(name);
        Area a = area(name);
        if (rules != null) rules.entered(event.getPlayer(), a);
    }

    @EventHandler
    public void onLeave(RegionLeaveEvent event) {
        String name = RegionPublisher.areaOf(event.region());
        if (name == null) return;
        queueTransition(event.getPlayer());
        Set<String> set = inside.get(event.getPlayer().getUniqueId());
        if (set != null) set.remove(name);
        Area a = area(name);
        if (rules != null) rules.left(event.getPlayer(), a);
    }

    /** Core sends no enter or leave event when regions change around a player who stands still: we compare ourselves. */
    private void reevaluate() {
        Collection<Area> all = areas.values();
        tasks().eachPlayer(p -> {
            Location l = p.getLocation();
            Set<String> now = new HashSet<>();
            for (Area a : all) if (a.world().equals(l.getWorld().getName()) && a.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ())) now.add(a.name());
            Set<String> before = inside.getOrDefault(p.getUniqueId(), Set.of());
            if (!now.equals(before)) queueTransition(p);
            Set<String> set = ConcurrentHashMap.newKeySet();
            set.addAll(now);
            inside.put(p.getUniqueId(), set);
        });
    }

    private final Map<UUID, Set<String>> pendingTransition = new ConcurrentHashMap<>();
    private record Transition(Set<String> before, Set<String> after, long time) {}
    private final Map<UUID, Transition> lastTransition = new ConcurrentHashMap<>();

    private void queueTransition(Player p) {
        UUID id = p.getUniqueId();
        if (pendingTransition.putIfAbsent(id, Set.copyOf(inside.getOrDefault(id, Set.of()))) != null) return;
        tasks().entityLater(p, 1, () -> {
            Set<String> before = pendingTransition.remove(id);
            if (before == null || !p.isOnline()) return;
            Set<String> after = inside.getOrDefault(id, Set.of());
            Area entering = changedArea(after, before);
            Area selected = entering == null ? changedArea(before, after) : entering;
            if (selected == null) return;
            long now = System.currentTimeMillis();
            Transition last = lastTransition.put(id, new Transition(before, Set.copyOf(after), now));
            if (last != null && now - last.time() < 1000 && last.before().equals(after) && last.after().equals(before)) return;
            String message = selected.value(entering == null ? Rule.FAREWELL : Rule.GREETING);
            if (!message.isEmpty()) say(p, message, selected.value(Rule.MESSAGE_WHERE));
            else lang.actionBar(p, entering == null ? "leaving" : "entering", AREA, selected.displayName());
        });
    }

    private Area changedArea(Set<String> current, Set<String> other) {
        return current.stream().filter(n -> !other.contains(n)).map(this::area).filter(this::showsEntry).min(AreaIndex.ORDER).orElse(null);
    }

    private final Map<UUID, Long> lastReminder = new ConcurrentHashMap<>();

    private void remindBypass() {
        long now = System.currentTimeMillis();
        long interval = Math.max(0, owner.getConfig().getInt("bypass-reminder-seconds", 0)) * 1000L;
        for (UUID id : guard.bypassing()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            if (!p.hasPermission(BYPASS)) {
                guard.toggleBypass(id);
                lastReminder.remove(id);
                lang.actionBar(p, "bypass-lost");
            } else if (interval > 0 && now - lastReminder.getOrDefault(id, 0L) >= interval) {
                lastReminder.put(id, now);
                lang.actionBar(p, "bypass-reminder");
            }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        observeLimit(event.getPlayer(), true);
        guard.forget(id);
        if (rules != null) rules.quit(event.getPlayer());
        inside.remove(id);
        lastNotice.remove(id);
        lastAction.remove(id);
        pendingTransition.remove(id);
        lastTransition.remove(id);
        menuHintShown.remove(id);
        lastReminder.remove(id);
        if (panels != null) panels.forget(id);
        if (border != null) border.stop(id);
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        for (Area a : areas.values()) if (a.world().equals(event.getWorld().getName())) { publish(); return; }
    }

    // ---- first run ----------------------------------------------------------------------------------------------------

    /** The hint shows while no area exists, to admins who did not choose "Not now" in this server run. */
    static boolean showHint(boolean configOn, int areaCount, boolean admin, boolean dismissed) {
        return configOn && areaCount == 0 && admin && !dismissed;
    }

    boolean hintFor(Player p) {
        return showHint(owner.getConfig().getBoolean("first-run-hint", true), areas.size() + (publics.values().stream().anyMatch(PublicRegion::active) ? 1 : 0), p.hasPermission(ADMIN), p.getPersistentDataContainer().has(HINT_DISMISSED, org.bukkit.persistence.PersistentDataType.BYTE));
    }

    private static final org.bukkit.NamespacedKey HINT_DISMISSED = new org.bukkit.NamespacedKey("vystormprotect", "hint-dismissed");

    void dismissHint(Player p) {
        p.getPersistentDataContainer().set(HINT_DISMISSED, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        guard.view(p.getUniqueId(), viewOf(p, groupNodes()));
        if (rules != null) rules.join(p);
        tellAccess(p);
        if (!hintFor(p)) return;
        core.tasks().of(owner, "first-run-hint").later(40, () -> { if (p.isOnline() && hintFor(p)) sendHint(p); });
    }

    /** One chat line: the hint, [Open /protect] and [Protect spawn, radius 32]. */
    void sendHint(Player p) {
        var chat = core.message().chat();
        // Spigot has no Player.sendMessage(Component): Core's platform layer sends it on every server
        core.compat().platform().sendMessage(p, lang.component(p, "hint.text")
                .append(net.kyori.adventure.text.Component.space())
                .append(chat.button(lang.ref("hint.open"), lang.ref("hint.open-hover"), ADMIN, this::openMenu))
                .append(net.kyori.adventure.text.Component.space())
                .append(chat.buttonOnce(lang.plain(p, "hint.spawn", "radius", defaultRadius()), lang.ref("hint.spawn-hover"), ADMIN, viewer -> protectSpawn(viewer, defaultRadius())))
                .append(net.kyori.adventure.text.Component.space())
                .append(chat.buttonOnce(lang.ref("hint.later"), lang.ref("hint.later"), ADMIN, this::dismissHint)));
    }

    void askSpawnRadius(Player p) {
        core.dialogs().prompt(owner, p, lang.ref("prompt.spawn-title"), lang.ref("prompt.radius"), String.valueOf(defaultRadius()), text -> {
            Integer r = number(text);
            if (r == null || r < 0 || r > maxRadius()) { lang.send(p, "radius-range", "max", maxRadius()); return; }
            protectSpawn(p, r);
        }, () -> {}, viewer -> viewer.isOnline() && viewer.hasPermission(ADMIN));
    }

    static Integer number(String text) {
        try { return text == null ? null : Integer.parseInt(text.trim()); } catch (NumberFormatException no) { return null; }
    }

    // ---- actions (commands and menus) ---------------------------------------------------------------------------------

    World defaultWorld(CommandSender sender) {
        if (sender instanceof Player p) return p.getWorld();
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    /** The spawn area of a world: the first area of kind spawn there, or null. */
    static Area spawnIn(Collection<Area> all, String world) {
        for (Area a : AreaIndex.of(all).areas()) if (a.kind().equals("spawn") && a.world().equals(world)) return a;
        return null;
    }

    /** The name the spawn area of this world has or gets: {@code spawn}, or {@code spawn-<world>} when spawn is taken elsewhere. */
    String spawnName(String world) {
        Area existing = spawnIn(areas.values(), world);
        if (existing != null) return existing.name();
        Area named = area("spawn");
        if (named == null) return "spawn";
        String alt = ("spawn-" + world.toLowerCase(Locale.ROOT)).replaceAll("[^a-z0-9_-]", "-");
        String base = alt.substring(0, Math.min(32, alt.length()));
        String candidate = base;
        for (int i = 2; area(candidate) != null; i++) {
            String suffix = "-" + i;
            candidate = base.substring(0, Math.min(base.length(), 32 - suffix.length())) + suffix;
        }
        return candidate;
    }

    /** {@code /protect spawn [radius]}: the spawn area of the world around its spawn point, spawn preset, kind spawn. */
    void protectSpawn(CommandSender sender, int radius) {
        if (radius < 0 || radius > maxRadius()) { lang.send(sender, "radius-range", "max", maxRadius()); return; }
        World world = defaultWorld(sender);
        if (world == null) { lang.send(sender, "no-world", "world", "-"); return; }
        Location spawn = world.getSpawnLocation();
        String name = spawnName(world.getName());
        Area existing = area(name);
        boolean ok;
        if (existing != null) ok = change(sender, name, a -> a.withCentre(world.getName(), spawn.getBlockX(), spawn.getBlockZ()).withRadius(radius));
        else ok = add(sender, Area.create(name, world.getName(), Shape.CIRCLE, spawn.getBlockX(), spawn.getBlockZ(), radius, "spawn", Presets.of("spawn")));
        if (ok && sender instanceof Player && world.equals(Bukkit.getWorlds().getFirst()) && Bukkit.getSpawnRadius() > 0 && !Bukkit.getOperators().isEmpty())
            lang.send(sender, "vanilla-spawn", "radius", Bukkit.getSpawnRadius());
        if (ok) lang.send(sender, existing != null ? "spawn-moved" : "spawn-done", "area", name, "radius", radius, "x", spawn.getBlockX(), "z", spawn.getBlockZ(), "world", world.getName());
    }

    /** Null when the name can be used for a new area, else the language key of the reason. */
    static String nameProblem(String text, Collection<String> existing) {
        String n = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        if (!Area.validName(n)) return "bad-name";
        if (existing.contains(n)) return "exists";
        return null;
    }

    /** {@code area-1}, {@code area-2} ...: the first that is free. */
    static String nextName(Collection<String> existing) {
        for (int i = 1; ; i++) if (!existing.contains("area-" + i)) return "area-" + i;
    }

    /** A new area around the player with the safe preset; false (and a chat line) when it was refused. */
    boolean create(Player p, String name, Integer radius) {
        return create(p, name, radius, false);
    }

    private boolean create(Player p, String name, Integer radius, boolean protectBuild) {
        String n = name.trim().toLowerCase(Locale.ROOT);
        String problem = nameProblem(n, names());
        if (problem != null) { lang.send(p, problem, ProtectPlugin.AREA, n); return false; }
        int r = radius == null ? defaultRadius() : radius;
        if (r < 0 || r > maxRadius()) { lang.send(p, "radius-range", "max", maxRadius()); return false; }
        Location l = p.getLocation();
        Map<Flag, FlagState> flags = Presets.of("safe");
        if (protectBuild) flags.put(Flag.BUILD, FlagState.DENY);
        if (!add(p, Area.create(n, l.getWorld().getName(), Shape.CIRCLE, l.getBlockX(), l.getBlockZ(), r, "safe", flags))) return false;
        lang.send(p, "created", "area", n, "radius", r);
        return true;
    }

    /** "New area here" of the menu: asks the name (a free {@code area-N} is filled in), creates, selects it. */
    void newAreaHere(Player p) {
        if (!p.hasPermission(ADMIN)) { lang.send(p, "no-permission"); return; }
        core.dialogs().prompt(owner, p, lang.ref("menu.new"), lang.plain(p, "prompt.new-name", "radius", defaultRadius()) + "\n" + lang.plain(p, "choose-building"), nextName(names()), text -> newAreaNamed(p, text),
                () -> panels.open(p), viewer -> viewer.isOnline() && viewer.hasPermission(ADMIN));
    }

    /** The answer of the "New area here" prompt: create and select it, or show why not; then the menu again. */
    void newAreaNamed(Player p, String text) {
        if (!p.hasPermission(ADMIN)) { lang.send(p, "no-permission"); return; }
        String input = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        String suffix = " +build";
        boolean restricted = input.endsWith(suffix);
        String n = restricted ? input.substring(0, input.length() - suffix.length()).trim() : input;
        String problem = nameProblem(n, names());
        if (problem != null) panels.state().notice(p.getUniqueId(), lang.plain(p, problem, ProtectPlugin.AREA, n));
        else if (create(p, n, defaultRadius(), restricted)) { panels.open(p, n, MenuState.Page.SETTINGS); return; }
        panels.open(p);
    }

    static String renameNodes(Lang lang, Player p, Area area) {
        List<String> nodes = new ArrayList<>();
        nodes.add(manageNode(area.name()));
        for (Group group : area.groups())
            if (group.permission().equals(Group.defaultPermission(area.name(), group.name()))) nodes.add(group.permission());
        return lang.plain(p, "rename-permissions", "nodes", String.join(", ", nodes));
    }

    /** Gives the area another name (the Core region id changes with it). */
    synchronized boolean rename(CommandSender sender, String from, String to) {
        Area a = area(from);
        if (a == null) { lang.send(sender, "unknown-area", "area", from); return false; }
        String n = to == null ? "" : to.trim().toLowerCase(Locale.ROOT);
        String problem = nameProblem(n, names());
        if (problem != null) { lang.send(sender, problem, ProtectPlugin.AREA, n); return false; }
        Map<String, Area> copy = new LinkedHashMap<>();
        for (Map.Entry<String, Area> e : areas.entrySet()) {
            if (e.getKey().equals(a.name())) copy.put(n, a.withName(n)); else copy.put(e.getKey(), e.getValue());
        }
        if (!withPluginRules(sender, pluginRules().renamed(a.name(), n), () -> commit(sender, copy))) return false;
        lang.send(sender, "renamed", "area", a.name(), "name", n);
        return true;
    }

    /** Players online now (for the "add player" rows). */
    List<Player> online() { return new ArrayList<>(Bukkit.getOnlinePlayers()); }

    /** A player by exact online name, UUID, or a name the server already knows; never a network lookup. Null if unknown. */
    Member resolve(String text) {
        if (text == null || text.isBlank()) return null;
        String t = text.trim();
        try {
            UUID id = UUID.fromString(t);
            org.bukkit.OfflinePlayer op = Bukkit.getOfflinePlayer(id);
            if (op.isOnline() || op.hasPlayedBefore()) return new Member(id, op.getName(), Member.Role.BUILDER);
            return null;
        } catch (IllegalArgumentException notAUuid) { /* a name */ }
        Player online = Bukkit.getPlayerExact(t);
        if (online != null) return new Member(online.getUniqueId(), online.getName(), Member.Role.BUILDER);
        org.bukkit.OfflinePlayer cached = core.compat().platform().getOfflinePlayerIfCached(t);
        if (cached == null || cached.getUniqueId() == null) return null;
        return new Member(cached.getUniqueId(), cached.getName() == null ? t : cached.getName(), Member.Role.BUILDER);
    }

    /** Adds the person (or changes their role). */
    boolean addMember(CommandSender sender, String name, UUID id, String player, Member.Role role) {
        Area a = area(name);
        Member before = a == null ? null : a.members().get(id);
        return addMember(sender, name, id, player, role, before == null || before.until() <= System.currentTimeMillis() / 1000 ? 0 : before.until());
    }

    /** {@code until}: end of the access in epoch seconds, 0 until removed. */
    boolean addMember(CommandSender sender, String name, UUID id, String player, Member.Role role, long until) {
        Area a = area(name);
        if (a == null) { lang.send(sender, "unknown-area", "area", name); return false; }
        Area active = a.withoutExpired(System.currentTimeMillis() / 1000);
        if (!active.isMember(id) && active.members().size() >= Area.MAX_MEMBERS) { lang.send(sender, "members-full", "max", Area.MAX_MEMBERS); return false; }
        return change(sender, name, x -> x.withMember(new Member(id, player, role, until)));
    }

    /** Core has the player picker ({@code player-picker}); read once at start. */
    private boolean picker;

    /** "Add player" of the People part goes through Core's player picker (Core has it and it is switched on). */
    boolean picker() {
        if (!picker) return false;
        try { return PeoplePicker.available(core); } catch (RuntimeException | LinkageError failure) { return false; }
    }

    /** "Add player" from the chest menu: Core's player picker, else the typed name. */
    void addPlayers(Player p, String name) {
        if (picker()) {
            try { PeoplePicker.start(this, p, name); return; }
            catch (RuntimeException | LinkageError failure) { owner.getLogger().log(Level.WARNING, "Player picker did not open; asking for a name", failure); }
        }
        askMemberName(p, name);
    }

    /** The "add by name" prompt of the menu's People part. */
    void askMemberName(Player p, String name) {
        core.dialogs().prompt(owner, p, lang.ref("menu.add-name"), lang.ref("prompt.player"), "", text -> {
            Area a = area(name);
            if (a == null || !ProtectPanels.allowed(p, a, false)) { lang.send(p, "no-permission"); return; }
            Member found = resolve(text);
            String typed = text == null ? "" : text.trim();
            if (found == null) panels.state().notice(p.getUniqueId(), lang.plain(p, "player-unknown", "player", typed));
            else if (addMember(p, name, found.id(), found.name(), a.isMember(found.id()) ? a.members().get(found.id()).role() : Member.Role.BUILDER))
                panels.state().notice(p.getUniqueId(), lang.plain(p, "member-added", "player", found.name(), "area", name, "role", lang.plain(p, "role.builder")));
            panels.open(p, name, MenuState.Page.PEOPLE);
        }, () -> panels.open(p, name, MenuState.Page.PEOPLE), viewer -> viewer.isOnline() && ProtectPanels.allowed(viewer, area(name), false));
    }

    /** "New group" in the menu: an own group of the area, or a global group when {@code area} is null (admins). */
    void askGroupName(Player p, String area) {
        core.dialogs().prompt(owner, p, lang.ref("menu.group-new"), lang.ref("prompt.group"), "", text -> {
            String n = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            if (area == null) {
                if (!p.hasPermission(ADMIN)) { lang.send(p, "no-permission"); return; }
                if (!createGroup(p, n, "builder")) panels.state().notice(p.getUniqueId(), lang.plain(p, Area.validName(n) ? "group-exists" : "bad-name", GROUP, n));
                panels.open(p);
                return;
            }
            Area a = area(area);
            if (a == null || !ProtectPanels.allowed(p, a, false)) { lang.send(p, "no-permission"); return; }
            if (!Area.validName(n) || a.group(n) != null) panels.state().notice(p.getUniqueId(), lang.plain(p, Area.validName(n) ? "group-exists" : "bad-name", GROUP, n));
            else change(p, area, x -> x.withGroup(Group.create(x.name(), n, "visitor")));
            panels.open(p, area, MenuState.Page.PEOPLE);
        }, () -> panels.open(p), viewer -> viewer.isOnline());
    }

    /** "Add a player" of a group: an own group of the area, or a global group when {@code area} is null (admins). */
    void askGroupPlayer(Player p, String area, String group) {
        core.dialogs().prompt(owner, p, lang.ref("menu.group-add"), lang.ref("group-grant-input"), "", text -> {
            String[] parts = text == null ? new String[]{""} : text.trim().split("\\s+", 2);
            long seconds = length(parts.length == 2 ? parts[1] : null);
            if (seconds < 0) { lang.send(p, "group-grant-input"); return; }
            Member m = resolve(parts[0]);
            long end = seconds == 0 ? 0 : System.currentTimeMillis() / 1000 + seconds;
            UnaryOperator<Group> grant = g -> {
                if (g == null || m == null) return g;
                Group current = g.withoutExpired(System.currentTimeMillis() / 1000);
                if (!current.players().containsKey(m.id()) && current.players().size() >= Group.MAX_PLAYERS) return null;
                return current.withPlayer(m.id(), m.name(), parts.length == 2 ? end : current.until(m.id()));
            };
            String typed = text == null ? "" : text.trim();
            if (m == null) panels.state().notice(p.getUniqueId(), lang.plain(p, "player-unknown", "player", typed));
            else if (area == null) {
                if (p.hasPermission(ADMIN)) changeGroup(p, group, grant);
            } else {
                Area a = area(area);
                if (a != null && ProtectPanels.allowed(p, a, false) && a.group(group) != null)
                    change(p, area, x -> { Group updated = grant.apply(x.group(group)); return updated == null ? null : x.withGroup(updated); });
            }
            if (area == null) panels.open(p); else panels.open(p, area, MenuState.Page.PEOPLE);
        }, () -> panels.open(p), viewer -> viewer.isOnline());
    }

    /** {@code /protect member <area> add|remove|list [player] [builder|manager]} (console and automation). */
    void member(CommandSender sender, String name, String action, String player, String role) { member(sender, name, action, player, role, null); }

    /** The access length of {@code 1h}, {@code 1d}, {@code 7d} or {@code forever} in seconds (0: until removed), or -1. */
    static long length(String text) {
        if (text == null) return 0;
        String value = text.trim().toLowerCase(Locale.ROOT);
        if (value.equals("forever") || value.equals("0")) return 0;
        if (!value.matches("[1-9][0-9]{0,6}[mhdw]")) return -1;
        int unit = switch (value.charAt(value.length() - 1)) {
            case 'w' -> 604800;
            case 'd' -> 86400;
            case 'h' -> 3600;
            default -> 60;
        };
        return Long.parseLong(value.substring(0, value.length() - 1)) * unit;
    }

    /** {@code time}: how long the access lasts ({@link #length}), null for until removed. */
    void member(CommandSender sender, String name, String action, String player, String role, String time) {
        Area a = area(name);
        if (a == null) { lang.send(sender, "unknown-area", "area", name); return; }
        switch (action.toLowerCase(Locale.ROOT)) {
            case "list" -> {
                if (a.members().isEmpty()) { lang.send(sender, "member-list-empty", "area", a.name()); return; }
                lang.send(sender, "member-list", "area", a.name(), "count", a.members().size());
                for (Member m : ProtectPanels.members(a))
                    lang.send(sender, "member-line", "player", m.name(), "role", lang.plain(sender, "role." + m.role().key()), "id", m.id().toString());
            }
            case "add" -> {
                if (player == null) { lang.send(sender, "member-usage"); return; }
                Member.Role r = role == null ? Member.Role.BUILDER : Member.Role.parse(role);
                if (r == null) { lang.send(sender, "bad-role"); return; }
                long seconds = length(time);
                if (seconds < 0) { lang.send(sender, "member-usage"); return; }
                Member found = resolve(player);
                if (found == null) { lang.send(sender, "player-unknown", "player", player); return; }
                long until = seconds == 0 ? 0 : System.currentTimeMillis() / 1000 + seconds;
                if (time == null ? addMember(sender, a.name(), found.id(), found.name(), r) : addMember(sender, a.name(), found.id(), found.name(), r, until)) {
                    String role0 = lang.plain(sender, "role." + r.key());
                    long existingEnd = area(name).members().get(found.id()).until();
                    if (sender instanceof Player && time == null && existingEnd > 0) lang.send(sender, "member-added-for", "player", found.name(), "area", a.name(),
                            "role", role0, "time", duration(sender, existingEnd - System.currentTimeMillis() / 1000));
                    else if (seconds == 0) lang.send(sender, "member-added", "player", found.name(), "area", a.name(), "role", role0);
                    else lang.send(sender, "member-added-for", "player", found.name(), "area", a.name(), "role", role0,
                            "time", Member.durationKey(seconds).equals("forever") ? duration(sender, seconds) : lang.plain(sender, "access." + Member.durationKey(seconds)));
                }
            }
            case "remove" -> {
                if (player == null) { lang.send(sender, "member-usage"); return; }
                Member m = a.members().values().stream().filter(x -> x.name().equalsIgnoreCase(player) || x.id().toString().equalsIgnoreCase(player)).findFirst().orElse(null);
                if (m == null) { lang.send(sender, "member-not", "player", player, "area", a.name()); return; }
                if (change(sender, a.name(), x -> x.withoutMember(m.id()))) lang.send(sender, "member-removed", "player", m.name(), "area", a.name());
            }
            default -> lang.send(sender, "member-usage");
        }
    }

    /** A feature switch from the menu: written to config.yml (never over a file with a YAML error) and applied at once. */
    void setFeature(CommandSender sender, Feature feature, boolean on) {
        String problem = YamlCheck.problem(new java.io.File(owner.getDataFolder(), "config.yml"));
        if (problem != null) { lang.send(sender, "config-broken", "where", problem); return; }
        owner.getConfig().set(feature.path, on);
        owner.saveConfig();
        loadSettings();
        if (panels != null) panels.refreshAll();
        lang.send(sender, on ? "switch-on" : "switch-off", "switch", lang.plain(sender, feature.label()));
    }

    /** Admins and the managers of at least one area may open the menu. */
    boolean mayOpenMenu(Player p) { return p.hasPermission(ADMIN) || p.hasPermission(BYPASS) || ProtectPanels.managesAny(areas.values(), p); }

    // ---- 0.3.0 console paths: flags for subjects, groups, value and list flags -----------------------------------------

    /** The subject of {@code -g group}, {@code -p player} or {@code -s members|non-members}; null (and a message) when unknown. */
    String subject(CommandSender sender, Area a, String kind, String who) {
        if (kind == null) return Subject.EVERYONE;
        switch (kind) {
            case "-s" -> {
                if (Subject.MEMBERS.equals(who) || Subject.NON_MEMBERS.equals(who) || Subject.EVERYONE.equals(who)) return who;
                lang.send(sender, "bad-subject"); return null;
            }
            case "-g" -> {
                String g = who == null ? "" : who.toLowerCase(Locale.ROOT);
                if (a.group(g) != null) return Subject.own(g);
                if (groups.containsKey(g)) return Subject.global(g);
                lang.send(sender, "unknown-group", "group", String.valueOf(who)); return null;
            }
            case "-p" -> {
                Member m = resolve(who);
                if (m == null) { lang.send(sender, "player-unknown", "player", String.valueOf(who)); return null; }
                lastResolved = m;
                return Subject.player(m.id());
            }
            default -> { lang.send(sender, "bad-subject"); return null; }
        }
    }

    private Member lastResolved;

    /** Sets a flag for a subject of the area (global groups: their rights everywhere). */
    boolean setFlag(CommandSender sender, String name, String subject, Flag f, FlagState s, String playerName) {
        if (Subject.isGlobal(subject)) return changeGroup(sender, Subject.group(subject), g -> g.withRight(f, s));
        return change(sender, name, a -> {
            if (Subject.isOwn(subject)) { Group g = a.group(Subject.group(subject)); return g == null ? null : a.withGroup(g.withRight(f, s)); }
            if (Subject.isPlayer(subject)) return a.withPlayerFlag(Subject.playerId(subject), playerName, f, s);
            return a.withSubjectFlag(subject, f, s);
        });
    }

    void flag(CommandSender sender, String name, String flag, String state, String kind, String who) {
        Area a = area(name);
        if (a == null) { lang.send(sender, "unknown-area", "area", name); return; }
        if (kind == null) { flag(sender, name, flag, state); return; }
        Flag f = Flag.byKey(flag);
        if (f == null) { lang.send(sender, "unknown-flag", "flag", flag); return; }
        FlagState s = FlagState.parse(state);
        if (s == null) { lang.send(sender, "bad-state"); return; }
        String subject = subject(sender, a, kind, who);
        if (subject == null) return;
        String playerName = Subject.isPlayer(subject) && lastResolved != null ? lastResolved.name() : null;
        if (setFlag(sender, name, subject, f, s, playerName))
            lang.send(sender, "flag-set-for", "area", a.name(), "flag", f.key, "state", lang.plain(sender, "state." + s.key()), "subject", subject);
    }

    /** {@code protect value <area> <rule> <value>}: empty, off or none clears it. */
    void value(CommandSender sender, String name, String rule, String value) {
        Rule r = Rule.byKey(rule);
        if (r == null) { lang.send(sender, "unknown-rule", "rule", rule); return; }
        String v = r.type == Rule.Type.LOCATION && value != null && value.trim().equalsIgnoreCase("here")
                ? (sender instanceof Player p ? here(p) : null) : r.normalise(value);
        if (v == null) { lang.send(sender, r.type == Rule.Type.TEXT ? "rule-long" : "rule-range", "rule", r.key, "allowed", r.type == Rule.Type.LOCATION ? lang.plain(sender, "location-example") : r.problem()); return; }
        if (change(sender, name, a -> a.withValue(r, v))) lang.send(sender, v.isEmpty() ? "rule-cleared" : "rule-set", "area", name, "rule", r.key, "value", v);
    }

    /** The stored place of the player's position (for respawn-location and entry-target). */
    static String here(Player p) {
        Location l = p.getLocation();
        return Rule.ENTRY_TARGET.normalise(Rule.Place.of(l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()));
    }

    private void listEdited(CommandSender sender, String area, ListRule list, String action, String item, List<String> entries) {
        if (sender instanceof Player) lang.send(sender, "list-edit", AREA, area, "list", list.key,
                "change", action.equals("add") ? "+" : "-", "item", item, "count", entries.size());
        else lang.send(sender, "list-changed", AREA, area, "list", list.key, "items", String.join(", ", entries));
    }

    /** Whether the server knows a list entry (materials, effects, mob types, spawn reasons); commands are not checked. */
    static boolean known(ListRule r, String item) {
        return switch (r.kind) {
            case MATERIAL -> org.bukkit.Material.matchMaterial(item) != null;
            case EFFECT -> PlayerRules.effect(item) != null;
            case COMMAND -> true;
            case ENTITY -> enumHas(org.bukkit.entity.EntityType.class, item);
            case REASON -> enumHas(org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.class, item);
        };
    }

    /** By name, so that names of other server versions are only refused, never a link error. */
    static boolean enumHas(Class<? extends Enum<?>> type, String name) {
        for (Enum<?> e : type.getEnumConstants()) if (e.name().equals(name)) return true;
        return false;
    }

    /** {@code protect lists <area> <list> add|remove <item>}, {@code mode allow|deny}, {@code clear}. */
    void list(CommandSender sender, String name, String rule, String action, String item) {
        ListRule r = ListRule.byKey(rule);
        if (r == null) { lang.send(sender, "unknown-list", "list", rule); return; }
        Area a = area(name);
        if (a == null) { lang.send(sender, "unknown-area", "area", name); return; }
        ListRule.Value now = a.list(r);
        switch (action) {
            case "add", "remove" -> {
                String n = r.normalise(item);
                if (n == null || "add".equals(action) && !known(r, n)) { lang.send(sender, "list-bad-item", "item", String.valueOf(item), "list", r.key); return; }
                if ("add".equals(action) && now.items().size() >= ListRule.MAX_ITEMS) { lang.send(sender, "list-full", "max", ListRule.MAX_ITEMS); return; }
                if (change(sender, name, x -> x.withList(r, "add".equals(action) ? x.list(r).with(n) : x.list(r).without(n))))
                    listEdited(sender, name, r, action, n, area(name).list(r).items());
            }
            case "mode" -> {
                if (!r.moded || !("allow".equals(item) || "deny".equals(item))) { lang.send(sender, "list-mode-usage"); return; }
                if (change(sender, name, x -> x.withList(r, x.list(r).withAllow("allow".equals(item))))) lang.send(sender, "list-mode-set", "area", name, "list", r.key, "mode", item);
            }
            case "clear" -> { if (change(sender, name, x -> x.withList(r, null))) lang.send(sender, "list-changed", "area", name, "list", r.key, "items", "-"); }
            default -> lang.send(sender, "list-usage");
        }
    }

    /**
     * {@code protect group <name> <action> [a] [b]}: a global group, or {@code <area>:<group>} for an area's own group.
     * Actions: create [preset], delete, priority <n>, permission <node|default|none>, add <player>, remove <player>,
     * right <flag> <state>, preset <builder|visitor|manager>, manage on|off, attach <area>, detach <area>, info.
     */
    void group(CommandSender sender, String target, String action, String a1, String a2) {
        String t = target.toLowerCase(Locale.ROOT);
        String areaName = t.contains(":") ? t.substring(0, t.indexOf(':')) : null;
        String name = t.contains(":") ? t.substring(t.indexOf(':') + 1) : t;
        Area area = areaName == null ? null : area(areaName);
        if (areaName != null && area == null) { lang.send(sender, "unknown-area", "area", areaName); return; }
        UnaryOperator<Group> op;
        switch (action) {
            case "create" -> {
                if (area == null) { createGroup(sender, name, a1); return; }
                if (!Area.validName(name)) { lang.send(sender, "bad-name"); return; }
                if (area.extra().groups().containsKey(name) || Group.BUILDER.equals(name) || Group.MANAGER.equals(name)) { lang.send(sender, "group-exists", "group", name); return; }
                if (change(sender, areaName, x -> x.withGroup(Group.create(areaName, name, a1 == null ? "builder" : a1)))) lang.send(sender, "group-created", "group", t, "node", Group.defaultPermission(areaName, name));
                return;
            }
            case "delete" -> {
                if (area == null) { deleteGroup(sender, name); return; }
                if (change(sender, areaName, x -> x.withoutGroup(name))) lang.send(sender, "group-deleted", "group", t);
                return;
            }
            case "attach", "detach" -> {
                Area to = area(a1);
                if (to == null || globalGroup(name) == null) { lang.send(sender, to == null ? "unknown-area" : "unknown-group", "area", String.valueOf(a1), "group", name); return; }
                List<String> next = new ArrayList<>(to.extra().attached());
                next.remove(name);
                if ("attach".equals(action)) next.add(name);
                if (change(sender, to.name(), x -> x.withAttached(next))) { String done = action.equals("attach") ? "group-attached" : "group-detached"; lang.send(sender, done, GROUP, name, AREA, to.name()); }
                return;
            }
            case "info" -> {
                Group g = area == null ? globalGroup(name) : area.group(name);
                if (g == null) { lang.send(sender, "unknown-group", "group", t); return; }
                List<String> rights = new ArrayList<>();
                g.rights().forEach((f, s) -> rights.add(f.key + "=" + s.key()));
                lang.send(sender, "group-info", "group", t, "priority", g.priority(), "node", g.permission().isEmpty() ? "-" : g.permission(),
                        "players", g.players().isEmpty() ? "-" : String.join(", ", g.players().values()), "rights", rights.isEmpty() ? "-" : String.join(", ", rights),
                        "manage", g.manage());
                return;
            }
            case "priority" -> {
                Integer n = number(a1);
                if (n == null) { lang.send(sender, "not-a-number"); return; }
                op = g -> g.withPriority(n);
            }
            case "permission" -> {
                String node = a1 == null || a1.equals("default") ? Group.defaultPermission(areaName, name) : a1.equals("none") ? "" : a1;
                op = g -> g.withPermission(node);
            }
            case "add", "remove" -> {
                Member m = resolve(a1);
                if (m == null && "add".equals(action)) { lang.send(sender, "player-unknown", "player", String.valueOf(a1)); return; }
                if ("add".equals(action)) {
                    long seconds = length(a2);
                    if (seconds < 0) { lang.send(sender, "member-usage"); return; }
                    long end = seconds == 0 ? 0 : System.currentTimeMillis() / 1000 + seconds;
                    op = g -> !g.players().containsKey(m.id()) && g.players().size() >= Group.MAX_PLAYERS ? null
                            : g.withPlayer(m.id(), m.name(), a2 == null ? g.until(m.id()) : end);
                }
                else {
                    String who = a1 == null ? "" : a1;
                    op = g -> {
                        UUID id = g.players().entrySet().stream().filter(e -> e.getValue().equalsIgnoreCase(who) || e.getKey().toString().equalsIgnoreCase(who))
                                .map(Map.Entry::getKey).findFirst().orElse(m == null ? null : m.id());
                        return id == null ? g : g.withoutPlayer(id);
                    };
                }
            }
            case "right" -> {
                Flag f = Flag.byKey(a1);
                FlagState s = FlagState.parse(a2);
                if (f == null || s == null) { lang.send(sender, f == null ? "unknown-flag" : "bad-state", "flag", String.valueOf(a1)); return; }
                op = g -> g.withRight(f, s);
            }
            case "preset" -> {
                if (!Group.PRESETS.contains(a1)) { lang.send(sender, "bad-group-preset"); return; }
                op = g -> g.withPreset(a1);
            }
            case "manage" -> {
                if (!"on".equals(a1) && !"off".equals(a1)) { lang.send(sender, "group-usage"); return; }
                op = g -> g.withManage("on".equals(a1));
            }
            default -> { lang.send(sender, "group-usage"); return; }
        }
        boolean ok;
        if (area == null) ok = changeGroup(sender, name, op);
        else {
            Group g = area.group(name);
            if (g == null) { lang.send(sender, "unknown-group", "group", t); return; }
            Group next = op.apply(g);
            ok = next != null && change(sender, areaName, x -> x.withGroup(next));
        }
        if (ok) lang.send(sender, "group-changed", "group", t);
    }

    void list(CommandSender sender) {
        if (areas.isEmpty()) { lang.send(sender, "list-empty"); return; }
        lang.send(sender, "list-header", "count", areas.size());
        for (Area a : AreaIndex.of(areas.values()).areas())
            lang.send(sender, "list-line", "area", a.name(), "shape", lang.plain(sender, "shape." + a.shape().key()), "radius", a.radius(),
                    "world", a.world(), "x", a.x(), "z", a.z(), "kind", a.kind(), "priority", a.priority());
    }

    void info(CommandSender sender, String name) {
        Area a = name != null ? area(name) : null;
        if (name == null) {
            if (!(sender instanceof Player p)) { lang.send(sender, "players-only"); return; }
            Location l = p.getLocation();
            a = guard.index().top(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
            if (a == null) {
                // 0.7.0: outside all areas the public region of the world applies (or nothing, while it is off)
                lang.send(sender, "info-none");
                publicLine(sender, l.getWorld().getName());
                return;
            }
        }
        if (a == null) { lang.send(sender, "unknown-area", "area", name); return; }
        lang.send(sender, "info", "area", a.name(), "shape", lang.plain(sender, "shape." + a.shape().key()), "radius", a.radius(),
                "x", a.x(), "z", a.z(), "world", a.world(),
                "height", a.heightLimited() ? a.minY() + ".." + a.maxY() : lang.plain(sender, "height-none"),
                "kind", a.kind(), "priority", a.priority());
        List<String> denied = new ArrayList<>(), allowed = new ArrayList<>();
        for (Flag f : Flag.values()) {
            if (a.state(f) == FlagState.DENY) denied.add(f.key);
            else if (a.state(f) == FlagState.ALLOW) allowed.add(f.key);
        }
        lang.send(sender, "info-flags", "denied", denied.isEmpty() ? "-" : String.join(", ", denied), "allowed", allowed.isEmpty() ? "-" : String.join(", ", allowed));
        lang.send(sender, "info-more", "yield", a.yieldTo().isEmpty() ? "-" : String.join(", ", a.yieldTo()),
                "difficulty", a.difficulty().isEmpty() ? "-" : a.difficulty(), "id", a.kind() + ":" + a.regionId());
        for (AreaIndex.Overlap o : AreaIndex.overlaps(a, areas.values()))
            lang.send(sender, "overlap-info", AREA, o.other().name(), "winner", o.wins() ? a.name() : o.other().name(), "reason", overlapReason(sender, a, o));
        List<String> through = fallThrough(a);
        if (!through.isEmpty()) lang.send(sender, "public.falls-through", "world", a.world(), "flags", String.join(", ", through));
    }

    // ---- the public region (0.7.0) ------------------------------------------------------------------------------------

    /** The stored public region of a world, or the default (off, nothing set). */
    PublicRegion publicRegion(String world) {
        PublicRegion r = world == null ? null : publics.get(world);
        return r != null ? r : PublicRegion.empty(world == null ? "" : world);
    }

    Map<String, PublicRegion> publicRegions() { return Map.copyOf(publics); }

    /** The worlds a public region can be set for: every loaded world, and every world that has one stored. */
    List<String> publicWorlds() {
        java.util.TreeSet<String> out = new java.util.TreeSet<>(publics.keySet());
        for (World w : Bukkit.getWorlds()) out.add(w.getName());
        return new ArrayList<>(out);
    }

    /**
     * The flags the area leaves on inherit for everyone that the public region of its world sets while it acts: there
     * they fall through to the public region (after any lower area). Empty while the region is off.
     */
    List<String> fallThrough(Area a) { return publicRegion(a.world()).fallThrough(a); }

    /** One line: the public region of the world, on or off, and what it sets. */
    void publicLine(CommandSender sender, String world) {
        PublicRegion r = publicRegion(world);
        if (!r.active()) lang.send(sender, r.anything() ? "public.info-off-set" : "public.info-off", "world", world, "count", r.setCount());
        else if (!r.anything()) lang.send(sender, "public.info-on-empty", "world", world);
        else lang.send(sender, "public.info-on", "world", world, "flags", String.join(", ", r.activeFlags()), "count", r.setCount());
    }

    /** The world a public command means: the one named, else the sender's, else the first. Null (and a message) when unknown. */
    String publicWorld(CommandSender sender, String typed) {
        if (typed == null || typed.isBlank()) { World w = defaultWorld(sender); return w == null ? null : w.getName(); }
        for (String w : publicWorlds()) if (w.equalsIgnoreCase(typed.trim())) return w;
        lang.send(sender, "no-world", "world", typed);
        return null;
    }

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
        return removedGroup ? withPluginRules(sender, flags, () -> commit(sender, new LinkedHashMap<>(areas), new LinkedHashMap<>(groups), copy))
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
        if (!withPluginRules(sender, flags, () -> commit(sender, new LinkedHashMap<>(areas), new LinkedHashMap<>(groups), copy))) return false;
        lang.send(sender, "public.copied", "world", world, "count", copied);
        if (!skipped.isEmpty()) lang.send(sender, "public.copy-skipped", "worlds", String.join(", ", skipped));
        return true;
    }

    /** {@code protect public [world]}: the state, what is set, the hidden flags. */
    void publicInfo(CommandSender sender, String typed) {
        String world = publicWorld(sender, typed);
        if (world == null) return;
        PublicRegion r = publicRegion(world);
        publicLine(sender, world);
        List<String> set = new ArrayList<>();
        r.flags().forEach((f, s) -> set.add(f.key + "=" + s.key()));
        lang.send(sender, "public.info-set", "flags", set.isEmpty() ? "-" : String.join(", ", set));
        for (Group g : r.groups().values()) {
            List<String> rights = new ArrayList<>();
            g.rights().forEach((f, s) -> rights.add(f.key + "=" + s.key()));
            lang.send(sender, "public.info-group", GROUP, g.name(), "node", g.permission().isEmpty() ? "-" : g.permission(), "rights", rights.isEmpty() ? "-" : String.join(", ", rights));
        }
        r.lists().forEach((l, v) -> lang.send(sender, "public.info-list", "list", l.key, "mode", v.allow() ? "allow" : "deny", "items", v.items().isEmpty() ? "-" : String.join(", ", v.items())));
        lang.send(sender, "public.info-hidden", "flags", String.join(", ", PublicRegion.HIDDEN.stream().map(Flag::key).toList()));
    }

    /** {@code protect public flag <flag> allow|deny|unset [world]} ({@code inherit} is the same as unset). */
    void publicFlag(CommandSender sender, String flag, String state, String typed) {
        Flag f = Flag.byKey(flag);
        if (f == null) { lang.send(sender, "unknown-flag", "flag", flag); return; }
        if (!PublicRegion.offered(f)) { lang.send(sender, "public.hidden-flag", "flag", f.key); return; }
        FlagState s = "unset".equalsIgnoreCase(state) ? FlagState.INHERIT : FlagState.parse(state);
        if (s == null) { lang.send(sender, "bad-state"); return; }
        String world = publicWorld(sender, typed);
        if (world == null) return;
        if (changePublic(sender, world, r -> r.withFlag(f, s))) {
            lang.send(sender, "public.flag-set", "world", world, "flag", f.key, "state", lang.plain(sender, "state." + s.key()));
            if (!publicRegion(world).active()) lang.send(sender, "public.still-off", "world", world);
        }
    }

    /**
     * {@code protect public on [world] [confirm]}: a player is asked once (by {@code confirm}) when the region would
     * block building or using things everywhere outside the areas; the console switches at once.
     */
    static List<String> blocking(PublicRegion region, PluginRules flags) {
        List<String> result = new ArrayList<>(region.blocking());
        if (flags == null) return result;
        PluginRules.Scope scope = flags.scope(PluginRules.publicScope(region.world()));
        for (String subject : scope.subjects()) scope.of(subject).forEach((key, state) -> {
            if (state == FlagState.DENY) result.add(key + " (" + subject + ")");
        });
        return result;
    }

    void publicOn(CommandSender sender, String typed, boolean confirmed) {
        String world = publicWorld(sender, typed);
        if (world == null) return;
        PublicRegion r = publicRegion(world);
        if (r.active()) { lang.send(sender, "public.already-on", "world", world); return; }
        List<String> blocking = blocking(r, pluginRules());
        if (!blocking.isEmpty() && !confirmed && SetRights.caller(sender) instanceof Player) {
            lang.send(sender, "public.confirm-on", "world", world, "flags", String.join(", ", blocking));
            return;
        }
        if (changePublic(sender, world, x -> x.withActive(true))) {
            lang.send(sender, "public.switch-on", "world", world, "count", r.setCount());
            owner.getLogger().info(sender.getName() + " switched the public region of " + world + " on (" + (blocking.isEmpty() ? "nothing blocked for players" : "blocks " + String.join(", ", blocking)) + ").");
        }
    }

    void publicOff(CommandSender sender, String typed) {
        String world = publicWorld(sender, typed);
        if (world == null) return;
        if (!publicRegion(world).active()) { lang.send(sender, "public.already-off", "world", world); return; }
        if (changePublic(sender, world, x -> x.withActive(false))) {
            lang.send(sender, "public.switch-off", "world", world);
            owner.getLogger().info(sender.getName() + " switched the public region of " + world + " off.");
        }
    }

    boolean resetPublic(CommandSender sender, String world) {
        SetRights.Denial denied = SetRights.publicLock(sender);
        if (denied != null) { SetRights.tell(lang, sender, denied); return false; }
        return withPluginRules(sender, pluginRules().without(PluginRules.publicScope(world)),
                () -> changePublic(sender, world, x -> PublicRegion.empty(world)));
    }

    /** Off and nothing set: the world is vanilla again outside the areas, and the file forgets the region. */
    void publicReset(CommandSender sender, String typed) {
        String world = publicWorld(sender, typed);
        if (world == null) return;
        if (resetPublic(sender, world)) {
            lang.send(sender, "public.reset", "world", world);
            owner.getLogger().info(sender.getName() + " reset the public region of " + world + ".");
        }
    }

    /** {@code protect public lists <list> add|remove <item> [world]}, {@code mode allow|deny [world]}, {@code clear [world]}. */
    void publicList(CommandSender sender, String rule, String action, String first, String second) {
        ListRule r = ListRule.byKey(rule);
        if (r == null) { lang.send(sender, "unknown-list", "list", rule); return; }
        if (!PublicRegion.offered(r)) { lang.send(sender, "public.hidden-list", "list", r.key); return; }
        boolean takesItem = !"clear".equals(action);
        String world = publicWorld(sender, takesItem ? second : first);
        if (world == null) return;
        String item = takesItem ? first : null;
        switch (action) {
            case "add", "remove" -> {
                String n = r.normalise(item);
                if (n == null || "add".equals(action) && !known(r, n)) { lang.send(sender, "list-bad-item", "item", String.valueOf(item), "list", r.key); return; }
                if ("add".equals(action) && publicRegion(world).list(r).items().size() >= ListRule.MAX_ITEMS) { lang.send(sender, "list-full", "max", ListRule.MAX_ITEMS); return; }
                if (changePublic(sender, world, x -> x.withList(r, "add".equals(action) ? x.list(r).with(n) : x.list(r).without(n))))
                    listEdited(sender, publicLabel(sender, world), r, action, n, publicRegion(world).list(r).items());
            }
            case "mode" -> {
                // the public region keeps deny lists only (an allow list would reach past the areas' own denies)
                if (!"deny".equals(item)) { lang.send(sender, "public.deny-lists-only"); return; }
                if (changePublic(sender, world, x -> x.withList(r, x.list(r).withAllow("allow".equals(item))))) lang.send(sender, "list-mode-set", AREA, publicLabel(sender, world), "list", r.key, "mode", item);
            }
            case "clear" -> { if (changePublic(sender, world, x -> x.withList(r, null))) lang.send(sender, "list-changed", AREA, publicLabel(sender, world), "list", r.key, "items", "-"); }
            default -> lang.send(sender, "public.usage");
        }
    }

    /** {@code protect public group <name> create|delete [world]}, {@code permission <node|default|none> [world]}, {@code priority <n> [world]}, {@code right <flag> <state> [world]}. */
    void publicGroup(CommandSender sender, String name, String action, String a1, String a2, String a3) {
        String n = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        if (!Area.validName(n) || Group.BUILDER.equals(n) || Group.MANAGER.equals(n)) { lang.send(sender, "bad-name"); return; }
        int args = switch (action) { case "create", "delete" -> 0; case "permission", "priority" -> 1; case "right" -> 2; default -> -1; };
        if (args < 0) { lang.send(sender, "public.usage"); return; }
        String typed = args == 0 ? a1 : args == 1 ? a2 : a3;
        String world = publicWorld(sender, typed);
        if (world == null) return;
        Group g = publicRegion(world).groups().get(n);
        if (!"create".equals(action) && g == null) { lang.send(sender, "unknown-group", GROUP, n); return; }
        boolean ok = switch (action) {
            case "create" -> {
                if (g != null) { lang.send(sender, "group-exists", GROUP, n); yield false; }
                yield changePublic(sender, world, x -> x.withGroup(PublicRegion.newGroup(n)));
            }
            case "delete" -> changePublic(sender, world, x -> x.withoutGroup(n));
            case "permission" -> {
                String node = a1 == null || a1.equals("default") ? PublicRegion.NODE + n : a1.equals("none") ? "" : a1;
                if (!node.isEmpty() && !node.matches("[A-Za-z0-9_.*-]{1,96}")) { lang.send(sender, "bad-node"); yield false; }
                yield changePublic(sender, world, x -> x.withGroup(g.withPermission(node)));
            }
            case "priority" -> {
                Integer p = number(a1);
                if (p == null) { lang.send(sender, "not-a-number"); yield false; }
                yield changePublic(sender, world, x -> x.withGroup(g.withPriority(p)));
            }
            default -> {
                Flag f = Flag.byKey(a1);
                FlagState s = "unset".equalsIgnoreCase(a2) ? FlagState.INHERIT : FlagState.parse(a2);
                if (f == null || s == null) { lang.send(sender, f == null ? "unknown-flag" : "bad-state", "flag", String.valueOf(a1)); yield false; }
                if (!PublicRegion.offered(f)) { lang.send(sender, "public.hidden-flag", "flag", f.key); yield false; }
                yield changePublic(sender, world, x -> x.withGroup(g.withRight(f, s)));
            }
        };
        if (ok) lang.send(sender, "public.group-changed", GROUP, n, "world", world, "node", PublicRegion.NODE + n);
    }

    /** "New group" of the public region's menu: the name is asked; the group starts with the node vystormprotect.public.NAME. */
    void askPublicGroupName(Player p, String world) {
        core.dialogs().prompt(owner, p, lang.ref("menu.group-new"), lang.ref("prompt.group"), "", text -> {
            String n = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            if (!Area.validName(n) || Group.BUILDER.equals(n) || Group.MANAGER.equals(n) || publicRegion(world).groups().containsKey(n))
                panels.state().notice(p.getUniqueId(), lang.plain(p, Area.validName(n) ? "group-exists" : "bad-name", GROUP, n));
            else changePublic(p, world, x -> x.withGroup(PublicRegion.newGroup(n)));
            panels.open(p);
        }, () -> panels.open(p), viewer -> viewer.isOnline() && SetRights.may(viewer, SetRights.Edit.PUBLIC.node()));
    }

    /** A typed value for the public region's chest menu (a list entry, a group node): {@code apply} returns a problem or null. */
    void askPublic(Player p, String questionKey, String current, java.util.function.Function<String, String> apply) {
        core.dialogs().prompt(owner, p, lang.ref("menu.public.title-short"), lang.ref(questionKey), current, text -> {
            String problem = apply.apply(text);
            if (problem != null) panels.state().notice(p.getUniqueId(), problem);
            panels.open(p);
        }, () -> panels.open(p), viewer -> viewer.isOnline() && SetRights.may(viewer, SetRights.Edit.PUBLIC.node()));
    }

    /** "the public region of world" in the reader's language, where a message names an area. */
    String publicLabel(CommandSender reader, String world) { return lang.plain(reader, "public.label", "world", world); }

    void radius(CommandSender sender, String name, int radius) {
        if (radius < 0 || radius > maxRadius()) { lang.send(sender, "radius-range", "max", maxRadius()); return; }
        if (change(sender, name, a -> a.withRadius(radius))) lang.send(sender, "radius-set", "area", name, "radius", radius);
    }

    void height(CommandSender sender, String name, String min, Integer max) {
        if (min.equalsIgnoreCase("off")) {
            if (change(sender, name, Area::withoutHeight)) lang.send(sender, "height-off", "area", name);
            return;
        }
        Integer low = number(min);
        if (low == null || max == null) { lang.send(sender, "height-usage"); return; }
        if (change(sender, name, a -> a.withHeight(low, max))) lang.send(sender, "height-set", "area", name, "min", Math.min(low, max), "max", Math.max(low, max));
    }

    void centre(Player p, String name) {
        Location l = p.getLocation();
        if (change(p, name, a -> a.withCentre(l.getWorld().getName(), l.getBlockX(), l.getBlockZ())))
            lang.send(p, "center-set", "area", name, "x", l.getBlockX(), "z", l.getBlockZ());
    }

    void shape(CommandSender sender, String name, String shape) {
        Shape s = Shape.parse(shape);
        if (s == null) { lang.send(sender, "bad-shape"); return; }
        if (change(sender, name, a -> a.withShape(s))) lang.send(sender, "shape-set", "area", name, "shape", lang.plain(sender, "shape." + s.key()));
    }

    void flag(CommandSender sender, String name, String flag, String state) {
        Flag f = Flag.byKey(flag);
        if (f == null) { lang.send(sender, "unknown-flag", "flag", flag); return; }
        FlagState s = FlagState.parse(state);
        if (s == null) { lang.send(sender, "bad-state"); return; }
        if (change(sender, name, a -> a.withFlag(f, s))) lang.send(sender, "flag-set", "area", name, "flag", f.key, "state", lang.plain(sender, "state." + s.key()));
    }

    static String presetConfirmation(Lang lang, Player player, String name, String preset) {
        String question = lang.plain(player, "menu.preset-confirm", "preset", lang.plain(player, "preset." + preset), AREA, name);
        if (!"safe".equals(preset)) return question;
        return question + "\n" + lang.plain(player, "frozen-landscape", "flags", String.join(", ",
                Presets.LANDSCAPE.stream().map(f -> lang.plain(player, "flag." + f.key)).toList()));
    }

    void preset(CommandSender sender, String name, String preset) {
        var flags = Presets.of(preset == null ? null : preset.toLowerCase(Locale.ROOT));
        if (flags == null) { lang.send(sender, "unknown-preset", "presets", String.join(", ", Presets.NAMES)); return; }
        if (change(sender, name, a -> a.withFlags(flags))) lang.send(sender, "preset-set", "area", name, "preset", preset.toLowerCase(Locale.ROOT));
    }

    void kind(CommandSender sender, String name, String kind) {
        String k = kind.toLowerCase(Locale.ROOT);
        if (!Area.KINDS.contains(k)) { lang.send(sender, "bad-kind"); return; }
        if (change(sender, name, a -> a.withKind(k))) lang.send(sender, "kind-set", "area", name, "kind", k, "priority", area(name).priority());
    }

    void priority(CommandSender sender, String name, int priority) {
        if (change(sender, name, a -> a.withPriority(priority))) lang.send(sender, "priority-set", "area", name, "priority", Math.clamp(priority, 0, Area.MAX_PRIORITY));
    }

    void difficulty(CommandSender sender, String name, String value) {
        String v = value == null || value.equalsIgnoreCase("off") ? "" : value.trim();
        if (v.length() > 48) { lang.send(sender, "difficulty-long"); return; }
        if (change(sender, name, a -> a.withDifficulty(v))) lang.send(sender, v.isEmpty() ? "difficulty-off" : "difficulty-set", "area", name, "value", v);
    }

    void teleport(Player p, String name) {
        Area a = area(name);
        if (a == null) { lang.send(p, "unknown-area", "area", name); return; }
        World w = Bukkit.getWorld(a.world());
        if (w == null) { lang.send(p, "no-world", "world", a.world()); return; }
        float yaw = p.getLocation().getYaw(), pitch = p.getLocation().getPitch();
        // the landing is read where the area lies (Folia: its region's thread), the player is moved on his own
        Location column = new Location(w, a.x(), w.getMinHeight(), a.z());
        if (Vystorm.vystorm_core.schedule.TaskGroup.owns(column)) teleport(p, a, w, yaw, pitch);
        else tasks().region(column, () -> teleport(p, a, w, yaw, pitch));
    }

    private void teleport(Player p, Area a, World w, float yaw, float pitch) {
        int low = Math.max(w.getMinHeight() + 1, a.heightLimited() ? a.minY() : w.getMinHeight() + 1);
        int high = Math.min(w.getMaxHeight() - 2, a.heightLimited() ? a.maxY() : w.getMaxHeight() - 2);
        int y = Math.min(high, w.getHighestBlockYAt(a.x(), a.z()) + 1);
        while (y >= low && !PlayerRules.safeLanding(w, a.x(), y, a.z())) y--;
        if (y < low) { lang.send(p, "target-unavailable", "area", a.name()); return; }
        Location to = new Location(w, a.x() + 0.5, y, a.z() + 0.5, yaw, pitch);
        tasks().runFor(p, () -> move(p, to).thenAccept(moved -> lang.send(p, moved ? "tp-done" : "target-unavailable", "area", a.name())));
    }

    void delete(CommandSender sender, String name, boolean confirmed) {
        Area a = area(name);
        if (a == null) { lang.send(sender, "unknown-area", "area", name); return; }
        if (!confirmed && sender instanceof Player p) {
            core.dialogs().confirm(owner, p, lang.ref("delete.title"), lang.plain(p, "delete.question", "area", a.name()),
                    () -> delete(p, a.name(), true), () -> {}, viewer -> viewer.hasPermission(ADMIN));
            return;
        }
        if (!confirmed) { lang.send(sender, "delete-confirm", "area", a.name()); return; }
        if (remove(sender, a.name())) lang.send(sender, "deleted", "area", a.name());
    }

    void show(Player p, String name) {
        if (!on(Feature.BORDER)) { lang.send(p, "feature-off"); return; }
        Area a;
        if (name != null) a = area(name);
        else {
            Location l = p.getLocation();
            a = guard.index().top(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
            if (a == null) a = BorderPreview.nearest(areas.values(), l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
        }
        if (a == null) { lang.send(p, name == null ? "info-none" : "unknown-area", "area", String.valueOf(name)); return; }
        if (!a.world().equals(p.getWorld().getName())) { lang.send(p, "show-world", "area", a.name(), "world", a.world()); return; }
        Location location = p.getLocation();
        double[] edge = BorderPreview.nearestEdge(a, location);
        double distance = Math.hypot(Math.hypot(edge[0] - location.getX(), edge[2] - location.getZ()), edge[1] - location.getY());
        if (distance > BorderPreview.REACH || a.heightLimited()) lang.send(p, "border-position",
                "x", (int) Math.floor(edge[0]), "y", (int) Math.floor(edge[1]), "z", (int) Math.floor(edge[2]),
                "distance", Math.round(distance), "height", a.heightLimited() ? a.minY() + ".." + a.maxY() : p.getWorld().getMinHeight() + ".." + (p.getWorld().getMaxHeight() - 1));
        border.start(p, a, borderSeconds());
        lang.send(p, "show-started", "area", a.name(), "seconds", borderSeconds());
    }

    void bypass(Player p) {
        if (!p.hasPermission(BYPASS)) { lang.send(p, "no-permission"); return; }
        boolean now = guard.toggleBypass(p.getUniqueId());
        if (now) lastReminder.put(p.getUniqueId(), System.currentTimeMillis()); else lastReminder.remove(p.getUniqueId());
        lang.send(p, now ? "bypass-on" : "bypass-off");
        if (panels != null) panels.refreshAll();
    }

    /**
     * {@code /protect fixflight <player|all-online>}: takes flight away from players in survival or adventure whom no
     * area at their spot grants it and whom this plugin did not give it (left over from older versions).
     */
    String flightPreview(CommandSender sender, String target) {
        List<Player> players = online().stream().filter(p -> target.equalsIgnoreCase("all-online") || p.getName().equalsIgnoreCase(target)).toList();
        PlayerRules.FlightFix fix = rules.flightReview(players, false);
        List<String> risk = players.stream().filter(p -> fix.taken().contains(p.getName()) && !p.isOnGround()).map(Player::getName).toList();
        return lang.plain(sender, "qol.flight-preview", "taken", namesOrDash(fix.taken()), "recorded", namesOrDash(fix.recorded()), "risk", namesOrDash(risk));
    }

    private static String namesOrDash(List<String> names) { return names.isEmpty() ? "-" : String.join(", ", names); }

    void previewFlight(CommandSender sender, String who) {
        sender.sendMessage(flightPreview(sender, who));
        lang.send(sender, "qol.flight-confirm");
    }

    void askFlight(Player p, String target) {
        if (!ProtectPanels.admin(p)) return;
        String preview = flightPreview(p, target);
        core().dialogs().confirm(owner, p, lang().ref("qol.flight"), preview, () -> {
            if (!ProtectPanels.admin(p)) return;
            if (!preview.equals(flightPreview(p, target))) { askFlight(p, target); return; }
            fixFlight(p, target);
            panels().open(p);
        }, () -> panels().open(p), ProtectPanels::admin);
    }

    void fixFlight(CommandSender sender, String who) {
        if (rules == null) return;
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) { fixFlightPerPlayer(sender, who); return; }
        List<Player> targets;
        if (who.equalsIgnoreCase("all-online")) targets = new ArrayList<>(Bukkit.getOnlinePlayers());
        else {
            Player one = Bukkit.getPlayerExact(who);
            if (one == null) { lang.send(sender, "fixflight-offline", "player", who); return; }
            targets = List.of(one);
        }
        reportFix(sender, rules.fixFlight(targets));
    }

    private void reportFix(CommandSender sender, PlayerRules.FlightFix fix) {
        if (fix.nothing()) { lang.send(sender, "fixflight-none"); return; }
        if (!fix.taken().isEmpty()) {
            lang.send(sender, "fixflight-done", "count", fix.taken().size(), "players", String.join(", ", fix.taken()));
            owner.getLogger().info(sender.getName() + " took flight away from " + String.join(", ", fix.taken()) + " (/protect fixflight).");
        }
        if (!fix.recorded().isEmpty()) {
            lang.send(sender, "fixflight-recorded", "count", fix.recorded().size(), "players", String.join(", ", fix.recorded()));
            owner.getLogger().info(sender.getName() + " counted the flight of " + String.join(", ", fix.recorded()) + " as granted by the area they stand in; it ends when they leave (/protect fixflight).");
        }
    }

    /** Folia: each player's flight is checked on his own thread; the answer counts them all once every one is done. */
    private void fixFlightPerPlayer(CommandSender sender, String who) {
        List<Player> targets;
        if (who.equalsIgnoreCase("all-online")) targets = new ArrayList<>(Bukkit.getOnlinePlayers());
        else {
            Player one = Bukkit.getPlayerExact(who);
            if (one == null) { lang.send(sender, "fixflight-offline", "player", who); return; }
            targets = List.of(one);
        }
        if (targets.isEmpty()) { lang.send(sender, "fixflight-none"); return; }
        List<String> taken = java.util.Collections.synchronizedList(new ArrayList<>());
        List<String> recorded = java.util.Collections.synchronizedList(new ArrayList<>());
        java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(targets.size());
        Runnable done = () -> {
            if (left.decrementAndGet() != 0) return;
            tasks().runGlobal(() -> reportFix(sender, new PlayerRules.FlightFix(List.copyOf(taken), List.copyOf(recorded))));
        };
        for (Player p : targets) tasks().entityLater(p, 0, () -> {
            try {
                PlayerRules.FlightFix fix = rules.fixFlight(List.of(p));
                taken.addAll(fix.taken());
                recorded.addAll(fix.recorded());
            } finally { done.run(); }
        }, done);
    }

    void reload(CommandSender sender) {
        loadSettings();
        loadAreas(sender);
    }

    void openMenu(Player p) { panels.open(p); }

    /** For the tests and the placeholder: names of the online players' current areas. */
    Map<UUID, Set<String>> insideView() { return new HashMap<>(inside); }
}
