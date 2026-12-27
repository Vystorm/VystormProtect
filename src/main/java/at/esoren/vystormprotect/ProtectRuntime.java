package at.esoren.vystormprotect;

import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.region.Region;
import Vystorm.vystorm_core.region.RegionEnterEvent;
import Vystorm.vystorm_core.region.RegionLeaveEvent;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.WorldLoadEvent;

/**
 * What {@link ProtectPlugin} runs besides commands: settings and the admin module, timed area checks, groups, permission
 * nodes and limits, flags of other plugins, publishing areas after an edit with the edit log and notices, and the bodies
 * of the player and world event handlers (the handlers stay in the plugin). Server thread (player thread on Folia);
 * the commits that change areas lock the plugin like before.
 */
final class ProtectRuntime {
    private final ProtectPlugin pp;

    ProtectRuntime(ProtectPlugin pp) { this.pp = pp; }

    /** Which timed places were already warned about before their end. */
    private final AccessWarnings accessWarnings = new AccessWarnings();

    // ---- from the part ProtectRuntime ----
    /** Reads config.yml; a file with a YAML error is left as it is and the last good settings stay. */
    void loadSettings() {
        ProtectPlugin.configProblem(pp, ProtectPlugin.core(pp).data().yaml().problem(new java.io.File(pp.owner.getDataFolder(), "config.yml")));
        if (ProtectPlugin.configProblem(pp) != null) {
            pp.owner.getLogger().severe("config.yml has a YAML error at " + ProtectPlugin.configProblem(pp) + ". The file was left unchanged; "
                    + (ProtectPlugin.configLoaded(pp) ? "the last working settings stay in use." : "the default settings are used."));
            if (ProtectPlugin.configLoaded(pp)) return;
        } else pp.owner.reloadConfig();
        ProtectPlugin.configLoaded(pp, true);
        Feature.Switches before = ProtectPlugin.switches(pp);
        ProtectPlugin.switches(pp, Feature.Switches.read(pp.owner.getConfig()));
        if (before != null && !before.equals(ProtectPlugin.switches(pp)) && ProtectPlugin.core(pp) != null) {
            try { ProtectPlugin.core(pp).command().refresh(); } catch (RuntimeException ignored) { }
        }
        // protection switched off (or on): what areas give is taken back (or given) at once
        if (before != null && !before.equals(ProtectPlugin.switches(pp)) && ProtectPlugin.rules(pp) != null) pp.tasks().eachPlayer(ProtectPlugin.rules(pp)::refresh);
        if (ProtectPlugin.border(pp) != null && !pp.on(Feature.BORDER)) ProtectPlugin.border(pp).stopAll();
    }

    void registerSettings() {
        try {
            var config = ProtectPlugin.core(pp).settings().config();
            JavaPlugin owner = pp.owner; // final field, read once
            config.register(owner, "config.yml", pp::loadSettings);
            for (Feature f : Feature.values()) config.feature(owner, f.path, ProtectPlugin.lang(pp).ref(f.label()), ProtectPlugin.lang(pp).ref(f.description()));
            for (String path : Feature.PLAIN) config.feature(owner, path, ProtectPlugin.lang(pp).ref(Feature.plainLabel(path)), ProtectPlugin.lang(pp).ref(Feature.plainDescription(path)));
            config.range(owner, "limits.max-radius", 1, Area.MAX_RADIUS, 1);
            config.range(owner, "limits.manager-max-radius", 1, Area.MAX_RADIUS, 1);
            config.label(owner, "bypass-reminder-seconds", ProtectPlugin.lang(pp).ref("bypass-reminder-setting"), ProtectPlugin.lang(pp).ref("bypass-reminder-description"));
            config.range(owner, "bypass-reminder-seconds", 0, 3600, 1);
            config.feature(owner, "repair.log-unexplained-flight", ProtectPlugin.lang(pp).ref("flight-log-setting"), ProtectPlugin.lang(pp).ref("flight-log-description"));
            config.range(owner, "border-display.seconds", 2, 60, 1);
            config.range(owner, "flight.fall-grace-seconds", 0, 60, 1);
        } catch (RuntimeException failure) { pp.owner.getLogger().fine("Config editor not registered: " + failure); }
    }

    void registerAdmin() {
        try {
            ProtectPlugin.core(pp).admin().register(pp.owner, new Vystorm.vystorm_core._uiMethods.admin.AdminModule("protect", ProtectPlugin.lang(pp).ref("admin.title"), pp.owner.getName(), "protect", ProtectPlugin.ADMIN, "protect",
                    List.of(new Vystorm.vystorm_core._uiMethods.admin.AdminAction("list", ProtectPlugin.lang(pp).ref("admin.list"), ProtectPlugin.ADMIN, "list", "", "", false),
                            new Vystorm.vystorm_core._uiMethods.admin.AdminAction("info", ProtectPlugin.lang(pp).ref("admin.info"), ProtectPlugin.ADMIN, "info", "<area>", "spawn", false),
                            new Vystorm.vystorm_core._uiMethods.admin.AdminAction("spawn", ProtectPlugin.lang(pp).ref("admin.spawn"), ProtectPlugin.ADMIN, "spawn", "<radius>", String.valueOf(pp.defaultRadius()), true),
                            new Vystorm.vystorm_core._uiMethods.admin.AdminAction("bypass", ProtectPlugin.lang(pp).ref("admin.bypass"), pp.BYPASS, "bypass", "", "", false),
                            new Vystorm.vystorm_core._uiMethods.admin.AdminAction("reload", ProtectPlugin.lang(pp).ref("admin.reload"), ProtectPlugin.ADMIN, "reload", "", "", true))));
        } catch (RuntimeException failure) { pp.owner.getLogger().fine("Admin module not registered: " + failure); }
    }

    /** The next creation number: one more than the highest in use. */
    int nextCreated() {
        int max = 0;
        for (Area a : ProtectPlugin.areas(pp).values()) max = Math.max(max, a.created());
        return max + 1;
    }

    /**
     * After a change: where the area now overlaps an area that wins there (older, or a higher priority) and did not
     * before, the sender is told. Information only: size and shape never give precedence.
     */
    void tellOverlaps(CommandSender sender, Area before, Area after) {
        if (sender == null || after == null) return;
        Set<String> losing = new HashSet<>();
        if (before != null) for (AreaIndex.Overlap o : AreaIndex.overlaps(before, ProtectPlugin.areas(pp).values())) if (!o.wins()) losing.add(o.other().name());
        for (AreaIndex.Overlap o : AreaIndex.overlaps(after, ProtectPlugin.areas(pp).values()))
            if (!o.wins() && !losing.contains(o.other().name()))
                ProtectPlugin.lang(pp).send(sender, "overlap-older", ProtectPlugin.AREA, after.name(), "other", o.other().name(), "reason", pp.overlapReason(sender, after, o));
    }

    /** Every few seconds: when a temporary place has ended, the lookups are built again without it. */
    void checkEnds() {
        long end = ProtectPlugin.nextEnd(pp);
        long now = System.currentTimeMillis() / 1000;
        if (end > 0 && end - now <= AccessWarnings.BEFORE_SECONDS) warnBeforeEnd(now);
        if (end > 0 && now >= end) {
            Collection<Area> before = ProtectPlugin.areas(pp).values();
            pp.tasks().eachPlayer(p -> {
                Location l = p.getLocation();
                for (Area a : before) if (a.world().equals(p.getWorld().getName()) && a.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ()))
                    for (Group g : ProtectPlugin.membershipGroups(pp, a)) if (g.until(p.getUniqueId()) >= end && g.until(p.getUniqueId()) <= now)
                        ProtectPlugin.lang(pp).send(p, "grant-ended", "area", a.name(), "group", g.name());
            });
            pp.apply();
        }
    }

    /** About ten minutes before a timed place ends: one line to the online member, once per end. */
    private void warnBeforeEnd(long now) {
        accessWarnings.prune(now);
        Collection<Area> all = ProtectPlugin.areas(pp).values();
        pp.tasks().eachPlayer(p -> {
            for (AccessWarnings.Due d : accessWarnings.due(p.getUniqueId(), all, this::membershipGroups, now))
                ProtectPlugin.lang(pp).send(p, "access-left", "area", d.area().name(), "time", pp.duration(p, d.until() - now));
        });
    }

    // ---- from the part ProtectRuntime ----
    List<Group> membershipGroups(Area a) {
        List<Group> result = new ArrayList<>(a.groups());
        for (String attached : a.extra().attached()) {
            Group group = ProtectPlugin.groups(pp).get(attached);
            if (group != null) result.add(group);
        }
        return result;
    }

    /**
     * On join: how long the player's temporary places in areas still last. A place with less than ten minutes left
     * that was not warned about yet gets the warning line instead, and the 5-second check does not repeat it.
     */
    void tellAccess(Player p) {
        long now = System.currentTimeMillis() / 1000;
        Collection<Area> all = ProtectPlugin.areas(pp).values();
        List<AccessWarnings.Due> due = accessWarnings.due(p.getUniqueId(), all, this::membershipGroups, now);
        Set<String> warned = new HashSet<>();
        for (AccessWarnings.Due d : due) warned.add(d.area().name() + "|" + d.until());
        List<String> grants = new ArrayList<>();
        for (Area a : all)
            for (Group g : membershipGroups(a)) {
                long t = g.until(p.getUniqueId());
                if (t > now && g.players().containsKey(p.getUniqueId()) && !warned.contains(a.name() + "|" + t))
                    grants.add(a.name() + " (" + pp.duration(p, t - now) + ")");
            }
        if (!grants.isEmpty()) ProtectPlugin.lang(pp).send(p, "access-summary", "grants", String.join(", ", grants));
        for (AccessWarnings.Due d : due)
            ProtectPlugin.lang(pp).send(p, "access-left", "area", d.area().name(), "time", pp.duration(p, d.until() - now));
    }

    /** A length as the largest whole unit (days, hours or minutes) in the reader's language. */
    String duration(CommandSender reader, long seconds) {
        if (seconds >= 86_400) return ProtectPlugin.lang(pp).plain(reader, "duration.days", "n", seconds / 86_400);
        if (seconds >= 3600) return ProtectPlugin.lang(pp).plain(reader, "duration.hours", "n", seconds / 3600);
        if (seconds <= 0) return ProtectPlugin.lang(pp).plain(reader, "access-expired");
        return ProtectPlugin.lang(pp).plain(reader, "duration.minutes", "n", Math.max(1, seconds / 60));
    }

    /** Every permission node that puts players into a group (global and own groups of all areas). */
    Set<String> groupNodes() {
        Set<String> out = new HashSet<>();
        for (Group g : ProtectPlugin.groups(pp).values()) if (!g.permission().isEmpty()) out.add(g.permission());
        for (Area a : ProtectPlugin.areas(pp).values()) for (Group g : a.groups()) if (!g.permission().isEmpty()) out.add(g.permission());
        for (PublicRegion r : ProtectPlugin.publics(pp).values()) for (Group g : r.groups().values()) if (!g.permission().isEmpty()) out.add(g.permission());
        return out;
    }

    /** On join, every 5 seconds and after every change: permission groups and bypass nodes per online player. */
    void refreshViews() {
        if (ProtectPlugin.guard(pp) == null) return;
        Set<String> nodes = pp.groupNodes();
        pp.tasks().eachPlayer(p -> {
            PlayerView previous = ProtectPlugin.guard(pp).view(p.getUniqueId());
            PlayerView current = ProtectPlugin.viewOf(p, nodes);
            ProtectPlugin.guard(pp).view(p.getUniqueId(), current);
            if (ProtectPlugin.rules(pp) != null && !current.equals(previous)) ProtectPlugin.rules(pp).refresh(p);
            observeLimit(p, false);
        });
    }

    void loadLimits() {
        ProtectPlugin.limitFile(pp, pp.owner.getDataFolder().toPath().resolve("area-limits.yml"));
        if (!java.nio.file.Files.exists(ProtectPlugin.limitFile(pp))) return;
        try {
            ProtectPlugin.limitHistory(pp).load(ProtectPlugin.limitFile(pp).toFile());
            for (String id : ProtectPlugin.limitHistory(pp).getKeys(false)) {
                if (!ProtectPlugin.limitHistory(pp).isInt(id + ".value")) throw new IllegalArgumentException("missing limit for " + id);
                ProtectPlugin.areaLimits(pp).put(UUID.fromString(id), new Limits.Limit(ProtectPlugin.limitHistory(pp).getInt(id + ".value"), ProtectPlugin.limitHistory(pp).getString(id + ".node")));
            }
        } catch (IOException | org.bukkit.configuration.InvalidConfigurationException | IllegalArgumentException failure) {
            pp.owner.getLogger().warning("Cannot read area-limits.yml: " + failure.getMessage());
            ProtectPlugin.limitFile(pp, null);
        }
    }

    Limits.Limit observeLimit(Player p, boolean leaving) {
        UUID id = p.getUniqueId();
        Limits.Limit observed = Limits.areas(p);
        Limits.Limit prior = ProtectPlugin.areaLimits(pp).put(id, observed);
        if (ProtectPlugin.limitFile(pp) != null && (leaving || !observed.equals(prior))) {
            ProtectPlugin.limitHistory(pp).set(id + ".value", observed.value());
            ProtectPlugin.limitHistory(pp).set(id + ".node", observed.node());
            ProtectPlugin.limitHistory(pp).set(id + ".verified", java.time.Instant.now().toString());
            try { ProtectPlugin.core(pp).data().files().write(ProtectPlugin.limitFile(pp), ProtectPlugin.limitHistory(pp).saveToString().getBytes(java.nio.charset.StandardCharsets.UTF_8)); }
            catch (IOException failure) { pp.owner.getLogger().warning("Cannot save area-limits.yml: " + failure.getMessage()); }
        }
        return observed;
    }

    /** A player's area limit: read now when online, else the last one seen this run, else none. */
    Limits.Limit areaLimit(UUID id) {
        Player p = id == null ? null : Bukkit.getPlayer(id);
        if (p != null) return observeLimit(p, false);
        return ProtectPlugin.areaLimits(pp).get(id);
    }

    /**
     * Group, management and per-flag bypass nodes are registered with default false: an undeclared node counts as
     * held by every op, which would put ops into every group and lift every flag for them.
     */
    private void registerNode(String node, String description) {
        var pm = pp.owner.getServer().getPluginManager();
        if (node == null || node.isEmpty() || pm.getPermission(node) != null) return;
        try { pm.addPermission(new org.bukkit.permissions.Permission(node, description, org.bukkit.permissions.PermissionDefault.FALSE)); }
        catch (IllegalArgumentException already) { /* registered meanwhile */ }
    }

    void registerBypassNodes() {
        for (Flag f : Flag.values()) registerNode(PlayerView.bypassNode(f), "Vystorm Protect: the flag " + f.key + " never applies to this player");
        registerRightNodes();
    }

    /**
     * The rights per flag are declared in plugin.yml (with their defaults and children); a node that is missing there
     * (an edited plugin.yml) is registered here with the same default, so an ordinary right never turns op-only.
     */
    void registerRightNodes() {
        var pm = pp.owner.getServer().getPluginManager();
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

    void registerNodes() {
        for (String n : pp.groupNodes()) registerNode(n, "Vystorm Protect group");
        for (Area a : ProtectPlugin.areas(pp).values()) registerNode(ProtectPlugin.manageNode(a.name()), "Vystorm Protect: manage the area " + a.name());
    }

    // ---- from the part ProtectRuntime ----
    /**
     * On a Core with {@code edit-ask-own-regions}: bulk edits and Core's BUILD picks get the same answer for a player
     * as building by hand. On an older Core nothing changes (Core reads the published flag {@code build}).
     */
    void registerEditGuard() {
        if (!CoreApi.has(EditGuardLink.CAPABILITY)) return;
        try { ProtectPlugin.editGuard(pp, EditGuardLink.register(pp.owner, ProtectPlugin.core(pp), ProtectPlugin.guard(pp))); }
        catch (RuntimeException | LinkageError failure) { pp.owner.getLogger().log(Level.WARNING, "Edit guard not registered; tools follow the published build flag", failure); }
    }

    /**
     * On a Core with {@code area-flags} (0.74.0): the features other plugins offer as flags are listed in the menu and
     * answered per area. On an older Core the menu shows no plugin flags and nothing else changes.
     */
    void registerPluginFlags() {
        try { ProtectPlugin.pm(pp).addPermission(new org.bukkit.permissions.Permission(ProtectPlugin.PLUGIN_FLAGS, "Change the flags of other plugins in areas the player manages", org.bukkit.permissions.PermissionDefault.TRUE)); }
        catch (IllegalArgumentException already) { /* a reload */ }
        if (!CoreApi.has(PluginFlagLink.CAPABILITY)) {
            org.bukkit.plugin.Plugin corePlugin = ProtectPlugin.pm(pp).getPlugin("vystorm_core");
            pp.coreWithoutFlags = corePlugin == null ? "?" : corePlugin.getDescription().getVersion();
            pp.owner.getLogger().info("Core " + pp.coreWithoutFlags + ": other-plugin flags require Core 0.74.0.");
            return;
        }
        try {
            PluginFlagLink link = PluginFlagLink.register(pp.owner, ProtectPlugin.core(pp), ProtectPlugin.pluginFlags(pp));
            ProtectPlugin.pluginFlagLink(pp, link);
            ProtectPlugin.offered(pp, link);
        } catch (RuntimeException | LinkageError failure) { pp.owner.getLogger().log(Level.WARNING, "Plugin flags not registered; the features of other plugins stay allowed everywhere", failure); }
    }

/** A label or description of another plugin (plain text or a lang reference) in the reader's language. */
    String resolveText(CommandSender reader, String text) {
        if (text == null) return "";
        try { return ProtectPlugin.core(pp).lang().resolve(reader, text); } catch (RuntimeException failure) { return text; }
    }

    /** Reads plugin-flags.yml; a broken file keeps the rules in use and refuses writes until it is fixed. */
    void loadPluginRules() {
        PluginRules loaded = ProtectPlugin.pluginStore(pp).load();
        if (ProtectPlugin.pluginStore(pp).blocked() != null) {
            pp.owner.getLogger().severe(ProtectPlugin.pluginStore(pp).blocked());
            pp.owner.getLogger().severe("plugin-flags.yml will not be written until it is fixed; use /protect reload after fixing it.");
            return;
        }
        ProtectPlugin.pluginFlags(pp).rules(loaded);
    }

    /** The one place that writes plugin-flags.yml: saved first, applied only when the file was written. */
    private boolean commitPluginRules(CommandSender sender, PluginRules next) {
        if (next.equals(ProtectPlugin.pluginFlags(pp).rules())) return true;
        try { ProtectPlugin.pluginStore(pp).save(next); }
        catch (IOException failure) {
            if (sender != null) ProtectPlugin.lang(pp).send(sender, "save-refused", "reason", failure.getMessage());
            pp.owner.getLogger().warning("Cannot save plugin-flags.yml: " + failure.getMessage());
            return false;
        }
        ProtectPlugin.pluginFlags(pp).rules(next);
        if (ProtectPlugin.panels(pp) != null) ProtectPlugin.panels(pp).refreshAll();
        return true;
    }

    /**
     * Sets what a subject of a scope (an area name, {@link PluginRules#publicScope}, or {@link PluginRules#GLOBAL})
     * says about a flag another plugin offers. The caller has checked the sender's rights.
     */
    boolean setPluginFlag(CommandSender sender, String scope, String subject, String key, FlagState state) {
        if (!PluginRules.validKey(key) || !Subject.valid(subject)) return false;
        FlagState before = ProtectPlugin.pluginFlags(pp).rules().get(scope, subject, key);
        if (!commitPluginRules(sender, ProtectPlugin.pluginFlags(pp).rules().with(scope, subject, key, state))) return false;
        if (before != state) ProtectPlugin.logEdit(pp, sender, scope + "/" + subject + "/" + key, before, state);
        return true;
    }

    // ---- from the part ProtectRuntime ----
    /** Says a greeting or farewell text (from an area) in the chat, the action bar or as a title. */
    void say(Player p, String text, String where) {
        var t = net.kyori.adventure.text.Component.text(text);
        switch (where == null ? "" : where) {
            case "actionbar" -> ProtectPlugin.core(pp).compat().platform().sendActionBar(p, t);
            case "title" -> p.sendTitle(text, "", 5, 50, 10);
            default -> ProtectPlugin.core(pp).compat().platform().sendMessage(p, t);
        }
    }

    void publish() {
        try {
            var regions = ProtectPlugin.core(pp).area().regions();
            for (String kind : Area.KINDS)
                regions.sync(pp.owner, kind, RegionPublisher.regions(ProtectPlugin.areas(pp).values(), w -> { World world = Bukkit.getWorld(w); return world == null ? null : world.getUID(); }, kind));
        } catch (RuntimeException failure) { pp.owner.getLogger().log(Level.WARNING, "Areas not published as Core regions", failure); }
    }

    boolean withPluginRules(CommandSender sender, PluginRules next, java.util.function.BooleanSupplier saveAreas) {
        PluginRules before = pp.pluginRules();
        try {
            if (ProtectPlugin.pluginStore(pp) != null) ProtectPlugin.pluginStore(pp).verifyCurrent();
            if (next.equals(before)) return saveAreas.getAsBoolean();
            if (!SetRights.may(sender, ProtectPlugin.PLUGIN_FLAGS)) { ProtectPlugin.lang(pp).send(sender, "menu.plugins-locked"); return false; }
            String snapshot = ProtectPlugin.pluginStore(pp).snapshot();
            ProtectPlugin.pluginStore(pp).save(next);
            ProtectPlugin.pluginFlags(pp).rules(next);
            if (!saveAreas.getAsBoolean()) {
                ProtectPlugin.pluginFlags(pp).rules(before);
                ProtectPlugin.pluginStore(pp).restore(snapshot);
                return false;
            }
        } catch (IOException failure) {
            ProtectPlugin.lang(pp).send(sender, "save-refused", "reason", "plugin-flags.yml: " + failure.getMessage());
            pp.owner.getLogger().warning("Cannot save plugin-flags.yml: " + failure.getMessage());
            return false;
        }
        if (ProtectPlugin.panels(pp) != null) ProtectPlugin.panels(pp).refreshAll();
        return true;
    }

    void logAreaEdits(CommandSender actor, Map<String, Area> next, Map<String, Group> nextGroups, Map<String, PublicRegion> nextPublics) {
        var before = AreaStore.write(changedEntries(ProtectPlugin.areas(pp), next).values(), changedEntries(ProtectPlugin.groups(pp), nextGroups),
                changedEntries(ProtectPlugin.publics(pp), nextPublics).values()).getValues(true);
        var after = AreaStore.write(changedEntries(next, ProtectPlugin.areas(pp)).values(), changedEntries(nextGroups, ProtectPlugin.groups(pp)),
                changedEntries(nextPublics, ProtectPlugin.publics(pp)).values()).getValues(true);
        Set<String> keys = new java.util.TreeSet<>(before.keySet());
        keys.addAll(after.keySet());
        for (String key : keys) {
            if (key.equals("version")) continue;
            Object old = before.get(key), value = after.get(key);
            if (old instanceof org.bukkit.configuration.ConfigurationSection || value instanceof org.bukkit.configuration.ConfigurationSection) continue;
            if (!java.util.Objects.equals(old, value)) logEdit(actor, key, old, value);
        }
    }

    void logEdit(CommandSender actor, String key, Object old, Object value) {
        String line = "Protect edit [" + actor.getName() + "] " + key + ": " + old + " -> " + value;
        pp.owner.getLogger().info(line.replace('\n', ' ').replace('\r', ' '));
    }

    boolean yieldCovers(World world, int x, int y, int z, List<String> kinds) {
        try {
            for (Region r : ProtectPlugin.core(pp).area().regions().at(world.getUID(), x, y, z))
                if (kinds.contains(r.kind()) && RegionPublisher.areaOf(r) == null) return true;
        } catch (RuntimeException ignored) { }
        return false;
    }

    void notice(Player player) { pp.notice(player, null, ""); }

    void notice(Player player, Flag flag, String scope) {
        if (!pp.owner.getConfig().getBoolean("deny-message", true)) return;
        long now = System.currentTimeMillis();
        Long last = ProtectPlugin.lastNotice(pp).put(player.getUniqueId(), now);
        String action = flag + "/" + scope;
        String previous = ProtectPlugin.lastAction(pp).put(player.getUniqueId(), action);
        if (action.equals(previous) && last != null && now - last < 2000) return;
        if (flag == null) ProtectPlugin.lang(pp).actionBar(player, "protected");
        else ProtectPlugin.lang(pp).actionBar(player, "rule-denial", "area", scope, "action", ProtectPlugin.lang(pp).plain(player, "flag." + flag.key));
    }

    boolean showsEntry(Area a) {
        return a != null && pp.on(Feature.MESSAGES) && a.state(Flag.ENTRY_MESSAGES) != FlagState.DENY;
    }

    private static <T> Map<String, T> changedEntries(Map<String, T> values, Map<String, T> comparison) {
        Map<String, T> changed = new LinkedHashMap<>();
        values.forEach((key, value) -> { if (!java.util.Objects.equals(value, comparison.get(key))) changed.put(key, value); });
        return changed;
    }

    // ---- from the part ProtectRuntime ----
    /** One greeting or farewell shown, to drop the same change back within a second; kept per player in the plugin. */
    record Transition(Set<String> before, Set<String> after, long time) {}

    void regionEntered(RegionEnterEvent event) {
        String name = RegionPublisher.areaOf(event.region());
        if (name == null) return;
        queueTransition(event.getPlayer());
        ProtectPlugin.inside(pp).computeIfAbsent(event.getPlayer().getUniqueId(), k -> ConcurrentHashMap.newKeySet()).add(name);
        Area a = pp.area(name);
        if (ProtectPlugin.rules(pp) != null) ProtectPlugin.rules(pp).entered(event.getPlayer(), a);
    }

    void regionLeft(RegionLeaveEvent event) {
        String name = RegionPublisher.areaOf(event.region());
        if (name == null) return;
        queueTransition(event.getPlayer());
        Set<String> set = ProtectPlugin.inside(pp).get(event.getPlayer().getUniqueId());
        if (set != null) set.remove(name);
        Area a = pp.area(name);
        if (ProtectPlugin.rules(pp) != null) ProtectPlugin.rules(pp).left(event.getPlayer(), a);
    }

    /** Core sends no enter or leave event when regions change around a player who stands still: we compare ourselves. */
    void reevaluate() {
        Collection<Area> all = ProtectPlugin.areas(pp).values();
        pp.tasks().eachPlayer(p -> {
            Location l = p.getLocation();
            Set<String> now = new HashSet<>();
            for (Area a : all) if (a.world().equals(l.getWorld().getName()) && a.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ())) now.add(a.name());
            Set<String> before = ProtectPlugin.inside(pp).getOrDefault(p.getUniqueId(), Set.of());
            if (!now.equals(before)) queueTransition(p);
            Set<String> set = ConcurrentHashMap.newKeySet();
            set.addAll(now);
            ProtectPlugin.inside(pp).put(p.getUniqueId(), set);
        });
    }

    private void queueTransition(Player p) {
        UUID id = p.getUniqueId();
        if (ProtectPlugin.pendingTransition(pp).putIfAbsent(id, Set.copyOf(ProtectPlugin.inside(pp).getOrDefault(id, Set.of()))) != null) return;
        pp.tasks().entityLater(p, 1, () -> {
            Set<String> before = ProtectPlugin.pendingTransition(pp).remove(id);
            if (before == null || !p.isOnline()) return;
            Set<String> after = ProtectPlugin.inside(pp).getOrDefault(id, Set.of());
            Area entering = changedArea(after, before);
            Area selected = entering == null ? changedArea(before, after) : entering;
            if (selected == null) return;
            long now = System.currentTimeMillis();
            Transition last = ProtectPlugin.lastTransition(pp).put(id, new Transition(before, Set.copyOf(after), now));
            if (last != null && now - last.time() < 1000 && last.before().equals(after) && last.after().equals(before)) return;
            String message = selected.value(entering == null ? Rule.FAREWELL : Rule.GREETING);
            if (!message.isEmpty()) pp.say(p, message, selected.value(Rule.MESSAGE_WHERE));
            else ProtectPlugin.lang(pp).actionBar(p, entering == null ? "leaving" : "entering", ProtectPlugin.AREA, selected.displayName());
        });
    }

    private Area changedArea(Set<String> current, Set<String> other) {
        return current.stream().filter(n -> !other.contains(n)).map(pp::area).filter(a -> ProtectPlugin.showsEntry(pp, a)).min(AreaIndex.ORDER).orElse(null);
    }

    void remindBypass() {
        long now = System.currentTimeMillis();
        long interval = Math.max(0, pp.owner.getConfig().getInt("bypass-reminder-seconds", 0)) * 1000L;
        for (UUID id : ProtectPlugin.guard(pp).bypassing()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            if (!p.hasPermission(pp.BYPASS)) {
                ProtectPlugin.guard(pp).toggleBypass(id);
                ProtectPlugin.lastReminder(pp).remove(id);
                ProtectPlugin.lang(pp).actionBar(p, "bypass-lost");
            } else if (interval > 0 && now - ProtectPlugin.lastReminder(pp).getOrDefault(id, 0L) >= interval) {
                ProtectPlugin.lastReminder(pp).put(id, now);
                ProtectPlugin.lang(pp).actionBar(p, "bypass-reminder");
            }
        }
    }

    void playerQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        ProtectPlugin.observeLimit(pp, event.getPlayer(), true);
        ProtectPlugin.guard(pp).forget(id);
        if (ProtectPlugin.rules(pp) != null) ProtectPlugin.rules(pp).quit(event.getPlayer());
        ProtectPlugin.inside(pp).remove(id);
        ProtectPlugin.lastNotice(pp).remove(id);
        ProtectPlugin.lastAction(pp).remove(id);
        ProtectPlugin.pendingTransition(pp).remove(id);
        ProtectPlugin.lastTransition(pp).remove(id);
        ProtectPlugin.menuHintShown(pp).remove(id);
        ProtectPlugin.lastReminder(pp).remove(id);
        if (ProtectPlugin.panels(pp) != null) ProtectPlugin.panels(pp).forget(id);
        if (ProtectPlugin.border(pp) != null) ProtectPlugin.border(pp).stop(id);
    }

    void worldLoaded(WorldLoadEvent event) {
        for (Area a : ProtectPlugin.areas(pp).values()) if (a.world().equals(event.getWorld().getName())) { ProtectPlugin.publish(pp); return; }
    }

    void playerJoined(PlayerJoinEvent event) {
        Player p = event.getPlayer();
        ProtectPlugin.guard(pp).view(p.getUniqueId(), ProtectPlugin.viewOf(p, pp.groupNodes()));
        if (ProtectPlugin.rules(pp) != null) ProtectPlugin.rules(pp).join(p);
        pp.tellAccess(p);
        if (!pp.hintFor(p)) return;
        ProtectPlugin.core(pp).tasks().of(pp.owner, "first-run-hint").later(40, () -> { if (p.isOnline() && pp.hintFor(p)) pp.sendHint(p); });
    }
}
