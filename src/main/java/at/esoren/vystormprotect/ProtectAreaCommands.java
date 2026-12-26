package at.esoren.vystormprotect;

import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Area commands of {@link ProtectPlugin}: creating areas and adding members (commands, chat questions, the spawn area,
 * the first-join hint), the per-area settings (size, shape, preset, kind, priority, difficulty), teleport, delete, show,
 * bypass and the flight checks, and the texts these show. Server thread only.
 */
final class ProtectAreaCommands {
    private final ProtectPlugin pp;

    ProtectAreaCommands(ProtectPlugin pp) { this.pp = pp; }

    // ---- from the part ProtectAreaCommands ----
    /** One chat line: the hint, [Open /protect] and [Protect spawn, radius 32]. */
    void sendHint(Player p) {
        var chat = ProtectPlugin.core(pp).message().chat();
        // Spigot has no Player.sendMessage(Component): Core's platform layer sends it on every server
        ProtectPlugin.core(pp).compat().platform().sendMessage(p, ProtectPlugin.lang(pp).component(p, "hint.text")
                .append(net.kyori.adventure.text.Component.space())
                .append(chat.button(ProtectPlugin.lang(pp).ref("hint.open"), ProtectPlugin.lang(pp).ref("hint.open-hover"), ProtectPlugin.ADMIN, pp::openMenu))
                .append(net.kyori.adventure.text.Component.space())
                .append(chat.buttonOnce(ProtectPlugin.lang(pp).plain(p, "hint.spawn", "radius", pp.defaultRadius()), ProtectPlugin.lang(pp).ref("hint.spawn-hover"), ProtectPlugin.ADMIN, viewer -> pp.protectSpawn(viewer, pp.defaultRadius())))
                .append(net.kyori.adventure.text.Component.space())
                .append(chat.buttonOnce(ProtectPlugin.lang(pp).ref("hint.later"), ProtectPlugin.lang(pp).ref("hint.later"), ProtectPlugin.ADMIN, pp::dismissHint)));
    }

    void askSpawnRadius(Player p) {
        ProtectPlugin.core(pp).dialogs().prompt(pp.owner, p, ProtectPlugin.lang(pp).ref("prompt.spawn-title"), ProtectPlugin.lang(pp).ref("prompt.radius"), String.valueOf(pp.defaultRadius()), text -> {
            Integer r = ProtectInputs.number(text);
            if (r == null || r < 0 || r > pp.maxRadius()) { ProtectPlugin.lang(pp).send(p, "radius-range", "max", pp.maxRadius()); return; }
            pp.protectSpawn(p, r);
        }, () -> {}, viewer -> viewer.isOnline() && viewer.hasPermission(ProtectPlugin.ADMIN));
    }

    World defaultWorld(CommandSender sender) {
        if (sender instanceof Player p) return p.getWorld();
        return Bukkit.getWorlds().isEmpty() ? null : Bukkit.getWorlds().getFirst();
    }

    /** The name the spawn area of this world has or gets: {@code spawn}, or {@code spawn-<world>} when spawn is taken elsewhere. */
    String spawnName(String world) {
        Area existing = ProtectPlugin.spawnIn(ProtectPlugin.areas(pp).values(), world);
        if (existing != null) return existing.name();
        Area named = pp.area("spawn");
        if (named == null) return "spawn";
        String alt = ("spawn-" + world.toLowerCase(Locale.ROOT)).replaceAll("[^a-z0-9_-]", "-");
        String base = alt.substring(0, Math.min(32, alt.length()));
        String candidate = base;
        for (int i = 2; pp.area(candidate) != null; i++) {
            String suffix = "-" + i;
            candidate = base.substring(0, Math.min(base.length(), 32 - suffix.length())) + suffix;
        }
        return candidate;
    }

    /** {@code /protect spawn [radius]}: the spawn area of the world around its spawn point, spawn preset, kind spawn. */
    void protectSpawn(CommandSender sender, int radius) {
        if (radius < 0 || radius > pp.maxRadius()) { ProtectPlugin.lang(pp).send(sender, "radius-range", "max", pp.maxRadius()); return; }
        World world = pp.defaultWorld(sender);
        if (world == null) { ProtectPlugin.lang(pp).send(sender, "no-world", "world", "-"); return; }
        Location spawn = world.getSpawnLocation();
        String name = pp.spawnName(world.getName());
        Area existing = pp.area(name);
        boolean ok;
        if (existing != null) ok = pp.change(sender, name, a -> a.withCentre(world.getName(), spawn.getBlockX(), spawn.getBlockZ()).withRadius(radius));
        else ok = pp.add(sender, Area.create(name, world.getName(), Shape.CIRCLE, spawn.getBlockX(), spawn.getBlockZ(), radius, "spawn", Presets.of("spawn")));
        if (ok && sender instanceof Player && world.equals(Bukkit.getWorlds().getFirst()) && Bukkit.getSpawnRadius() > 0 && !Bukkit.getOperators().isEmpty())
            ProtectPlugin.lang(pp).send(sender, "vanilla-spawn", "radius", Bukkit.getSpawnRadius());
        if (ok) ProtectPlugin.lang(pp).send(sender, existing != null ? "spawn-moved" : "spawn-done", "area", name, "radius", radius, "x", spawn.getBlockX(), "z", spawn.getBlockZ(), "world", world.getName());
    }

    /** A new area around the player with the safe preset; false (and a chat line) when it was refused. */
    boolean create(Player p, String name, Integer radius) {
        return create(p, name, radius, false);
    }

    boolean create(Player p, String name, Integer radius, boolean protectBuild) {
        String n = name.trim().toLowerCase(Locale.ROOT);
        String problem = ProtectInputs.nameProblem(n, pp.names());
        if (problem != null) { ProtectPlugin.lang(pp).send(p, problem, ProtectPlugin.AREA, n); return false; }
        int r = radius == null ? pp.defaultRadius() : radius;
        if (r < 0 || r > pp.maxRadius()) { ProtectPlugin.lang(pp).send(p, "radius-range", "max", pp.maxRadius()); return false; }
        Location l = p.getLocation();
        Map<Flag, FlagState> flags = Presets.of("safe");
        if (protectBuild) flags.put(Flag.BUILD, FlagState.DENY);
        if (!pp.add(p, Area.create(n, l.getWorld().getName(), Shape.CIRCLE, l.getBlockX(), l.getBlockZ(), r, "safe", flags))) return false;
        ProtectPlugin.lang(pp).send(p, "created", "area", n, "radius", r);
        return true;
    }

    /** "New area here" of the menu: asks the name (a free {@code area-N} is filled in), creates, selects it. */
    void newAreaHere(Player p) {
        if (!p.hasPermission(ProtectPlugin.ADMIN)) { ProtectPlugin.lang(pp).send(p, "no-permission"); return; }
        ProtectPlugin.core(pp).dialogs().prompt(pp.owner, p, ProtectPlugin.lang(pp).ref("menu.new"), ProtectPlugin.lang(pp).plain(p, "prompt.new-name", "radius", pp.defaultRadius()) + "\n" + ProtectPlugin.lang(pp).plain(p, "choose-building"), ProtectInputs.nextName(pp.names()), text -> pp.newAreaNamed(p, text),
                () -> ProtectPlugin.panels(pp).open(p), viewer -> viewer.isOnline() && viewer.hasPermission(ProtectPlugin.ADMIN));
    }

    /** The answer of the "New area here" prompt: create and select it, or show why not; then the menu again. */
    void newAreaNamed(Player p, String text) {
        if (!p.hasPermission(ProtectPlugin.ADMIN)) { ProtectPlugin.lang(pp).send(p, "no-permission"); return; }
        String input = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        String suffix = " +build";
        boolean restricted = input.endsWith(suffix);
        String n = restricted ? input.substring(0, input.length() - suffix.length()).trim() : input;
        String problem = ProtectInputs.nameProblem(n, pp.names());
        if (problem != null) ProtectPlugin.panels(pp).state().notice(p.getUniqueId(), ProtectPlugin.lang(pp).plain(p, problem, ProtectPlugin.AREA, n));
        else if (create(p, n, pp.defaultRadius(), restricted)) { ProtectPlugin.panels(pp).open(p, n, MenuState.Page.SETTINGS); return; }
        ProtectPlugin.panels(pp).open(p);
    }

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
        org.bukkit.OfflinePlayer cached = ProtectPlugin.core(pp).compat().platform().getOfflinePlayerIfCached(t);
        if (cached == null || cached.getUniqueId() == null) return null;
        return new Member(cached.getUniqueId(), cached.getName() == null ? t : cached.getName(), Member.Role.BUILDER);
    }

    /** Adds the person (or changes their role). */
    boolean addMember(CommandSender sender, String name, UUID id, String player, Member.Role role) {
        Area a = pp.area(name);
        Member before = a == null ? null : a.members().get(id);
        return pp.addMember(sender, name, id, player, role, before == null || before.until() <= System.currentTimeMillis() / 1000 ? 0 : before.until());
    }

    /** {@code until}: end of the access in epoch seconds, 0 until removed. */
    boolean addMember(CommandSender sender, String name, UUID id, String player, Member.Role role, long until) {
        Area a = pp.area(name);
        if (a == null) { ProtectPlugin.lang(pp).send(sender, "unknown-area", "area", name); return false; }
        Area active = a.withoutExpired(System.currentTimeMillis() / 1000);
        if (!active.isMember(id) && active.members().size() >= Area.MAX_MEMBERS) { ProtectPlugin.lang(pp).send(sender, "members-full", "max", Area.MAX_MEMBERS); return false; }
        return pp.change(sender, name, x -> x.withMember(new Member(id, player, role, until)));
    }

    /** "Add player" from the chest menu: Core's player picker, else the typed name. */
    void addPlayers(Player p, String name) {
        if (pp.picker()) {
            try { PeoplePicker.start(pp, p, name); return; }
            catch (RuntimeException | LinkageError failure) { pp.owner.getLogger().log(Level.WARNING, "Player picker did not open; asking for a name", failure); }
        }
        pp.askMemberName(p, name);
    }

    /** The "add by name" prompt of the menu's People part. */
    void askMemberName(Player p, String name) {
        ProtectPlugin.core(pp).dialogs().prompt(pp.owner, p, ProtectPlugin.lang(pp).ref("menu.add-name"), ProtectPlugin.lang(pp).ref("prompt.player"), "", text -> {
            Area a = pp.area(name);
            if (a == null || !PanelAccess.allowed(p, a, false)) { ProtectPlugin.lang(pp).send(p, "no-permission"); return; }
            Member found = pp.resolve(text);
            String typed = text == null ? "" : text.trim();
            if (found == null) ProtectPlugin.panels(pp).state().notice(p.getUniqueId(), ProtectPlugin.lang(pp).plain(p, "player-unknown", "player", typed));
            else if (pp.addMember(p, name, found.id(), found.name(), a.isMember(found.id()) ? a.members().get(found.id()).role() : Member.Role.BUILDER))
                ProtectPlugin.panels(pp).state().notice(p.getUniqueId(), ProtectPlugin.lang(pp).plain(p, "member-added", "player", found.name(), "area", name, "role", ProtectPlugin.lang(pp).plain(p, "role.builder")));
            ProtectPlugin.panels(pp).open(p, name, MenuState.Page.PEOPLE);
        }, () -> ProtectPlugin.panels(pp).open(p, name, MenuState.Page.PEOPLE), viewer -> viewer.isOnline() && PanelAccess.allowed(viewer, pp.area(name), false));
    }

    /** "New group" in the menu: an own group of the area, or a global group when {@code area} is null (admins). */
    void askGroupName(Player p, String area) {
        ProtectPlugin.core(pp).dialogs().prompt(pp.owner, p, ProtectPlugin.lang(pp).ref("menu.group-new"), ProtectPlugin.lang(pp).ref("prompt.group"), "", text -> {
            String n = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            if (area == null) {
                if (!p.hasPermission(ProtectPlugin.ADMIN)) { ProtectPlugin.lang(pp).send(p, "no-permission"); return; }
                if (!pp.createGroup(p, n, "builder")) ProtectPlugin.panels(pp).state().notice(p.getUniqueId(), ProtectPlugin.lang(pp).plain(p, Area.validName(n) ? "group-exists" : "bad-name", pp.GROUP, n));
                ProtectPlugin.panels(pp).open(p);
                return;
            }
            Area a = pp.area(area);
            if (a == null || !PanelAccess.allowed(p, a, false)) { ProtectPlugin.lang(pp).send(p, "no-permission"); return; }
            if (!Area.validName(n) || a.group(n) != null) ProtectPlugin.panels(pp).state().notice(p.getUniqueId(), ProtectPlugin.lang(pp).plain(p, Area.validName(n) ? "group-exists" : "bad-name", pp.GROUP, n));
            else pp.change(p, area, x -> x.withGroup(Group.create(x.name(), n, "visitor")));
            ProtectPlugin.panels(pp).open(p, area, MenuState.Page.PEOPLE);
        }, () -> ProtectPlugin.panels(pp).open(p), viewer -> viewer.isOnline());
    }

    /** "Add a player" of a group: an own group of the area, or a global group when {@code area} is null (admins). */
    void askGroupPlayer(Player p, String area, String group) {
        ProtectPlugin.core(pp).dialogs().prompt(pp.owner, p, ProtectPlugin.lang(pp).ref("menu.group-add"), ProtectPlugin.lang(pp).ref("group-grant-input"), "", text -> {
            String[] parts = text == null ? new String[]{""} : text.trim().split("\\s+", 2);
            long seconds = ProtectInputs.length(parts.length == 2 ? parts[1] : null);
            if (seconds < 0) { ProtectPlugin.lang(pp).send(p, "group-grant-input"); return; }
            Member m = pp.resolve(parts[0]);
            long end = seconds == 0 ? 0 : System.currentTimeMillis() / 1000 + seconds;
            UnaryOperator<Group> grant = g -> {
                if (g == null || m == null) return g;
                Group current = g.withoutExpired(System.currentTimeMillis() / 1000);
                if (!current.players().containsKey(m.id()) && current.players().size() >= Group.MAX_PLAYERS) return null;
                return current.withPlayer(m.id(), m.name(), parts.length == 2 ? end : current.until(m.id()));
            };
            String typed = text == null ? "" : text.trim();
            if (m == null) ProtectPlugin.panels(pp).state().notice(p.getUniqueId(), ProtectPlugin.lang(pp).plain(p, "player-unknown", "player", typed));
            else if (area == null) {
                if (p.hasPermission(ProtectPlugin.ADMIN)) pp.changeGroup(p, group, grant);
            } else {
                Area a = pp.area(area);
                if (a != null && PanelAccess.allowed(p, a, false) && a.group(group) != null)
                    pp.change(p, area, x -> { Group updated = grant.apply(x.group(group)); return updated == null ? null : x.withGroup(updated); });
            }
            if (area == null) ProtectPlugin.panels(pp).open(p); else ProtectPlugin.panels(pp).open(p, area, MenuState.Page.PEOPLE);
        }, () -> ProtectPlugin.panels(pp).open(p), viewer -> viewer.isOnline());
    }

    /** {@code /protect member <area> add|remove|list [player] [builder|manager]} (console and automation). */
    void member(CommandSender sender, String name, String action, String player, String role) { pp.member(sender, name, action, player, role, null); }

    /** {@code time}: how long the access lasts ({@link #length}), null for until removed. */
    void member(CommandSender sender, String name, String action, String player, String role, String time) {
        Area a = pp.area(name);
        if (a == null) { ProtectPlugin.lang(pp).send(sender, "unknown-area", "area", name); return; }
        switch (action.toLowerCase(Locale.ROOT)) {
            case "list" -> {
                if (a.members().isEmpty()) { ProtectPlugin.lang(pp).send(sender, "member-list-empty", "area", a.name()); return; }
                ProtectPlugin.lang(pp).send(sender, "member-list", "area", a.name(), "count", a.members().size());
                for (Member m : ProtectPanels.members(a))
                    ProtectPlugin.lang(pp).send(sender, "member-line", "player", m.name(), "role", ProtectPlugin.lang(pp).plain(sender, "role." + m.role().key()), "id", m.id().toString());
            }
            case "add" -> {
                if (player == null) { ProtectPlugin.lang(pp).send(sender, "member-usage"); return; }
                Member.Role r = role == null ? Member.Role.BUILDER : Member.Role.parse(role);
                if (r == null) { ProtectPlugin.lang(pp).send(sender, "bad-role"); return; }
                long seconds = ProtectInputs.length(time);
                if (seconds < 0) { ProtectPlugin.lang(pp).send(sender, "member-usage"); return; }
                Member found = pp.resolve(player);
                if (found == null) { ProtectPlugin.lang(pp).send(sender, "player-unknown", "player", player); return; }
                long until = seconds == 0 ? 0 : System.currentTimeMillis() / 1000 + seconds;
                if (time == null ? pp.addMember(sender, a.name(), found.id(), found.name(), r) : pp.addMember(sender, a.name(), found.id(), found.name(), r, until)) {
                    String role0 = ProtectPlugin.lang(pp).plain(sender, "role." + r.key());
                    long existingEnd = pp.area(name).members().get(found.id()).until();
                    if (sender instanceof Player && time == null && existingEnd > 0) ProtectPlugin.lang(pp).send(sender, "member-added-for", "player", found.name(), "area", a.name(),
                            "role", role0, "time", pp.duration(sender, existingEnd - System.currentTimeMillis() / 1000));
                    else if (seconds == 0) ProtectPlugin.lang(pp).send(sender, "member-added", "player", found.name(), "area", a.name(), "role", role0);
                    else ProtectPlugin.lang(pp).send(sender, "member-added-for", "player", found.name(), "area", a.name(), "role", role0,
                            "time", Member.durationKey(seconds).equals("forever") ? pp.duration(sender, seconds) : ProtectPlugin.lang(pp).plain(sender, "access." + Member.durationKey(seconds)));
                }
            }
            case "remove" -> {
                if (player == null) { ProtectPlugin.lang(pp).send(sender, "member-usage"); return; }
                Member m = a.members().values().stream().filter(x -> x.name().equalsIgnoreCase(player) || x.id().toString().equalsIgnoreCase(player)).findFirst().orElse(null);
                if (m == null) { ProtectPlugin.lang(pp).send(sender, "member-not", "player", player, "area", a.name()); return; }
                if (pp.change(sender, a.name(), x -> x.withoutMember(m.id()))) ProtectPlugin.lang(pp).send(sender, "member-removed", "player", m.name(), "area", a.name());
            }
            default -> ProtectPlugin.lang(pp).send(sender, "member-usage");
        }
    }

    /** A feature switch from the menu: written to config.yml (never over a file with a YAML error) and applied at once. */
    void setFeature(CommandSender sender, Feature feature, boolean on) {
        String problem = ProtectPlugin.core(pp).data().yaml().problem(new java.io.File(pp.owner.getDataFolder(), "config.yml"));
        if (problem != null) { ProtectPlugin.lang(pp).send(sender, "config-broken", "where", problem); return; }
        pp.owner.getConfig().set(feature.path, on);
        pp.owner.saveConfig();
        pp.loadSettings();
        if (ProtectPlugin.panels(pp) != null) ProtectPlugin.panels(pp).refreshAll();
        ProtectPlugin.lang(pp).send(sender, on ? "switch-on" : "switch-off", "switch", ProtectPlugin.lang(pp).plain(sender, feature.label()));
    }

    // ---- from the part ProtectAreaCommands ----
    void radius(CommandSender sender, String name, int radius) {
        if (radius < 0 || radius > pp.maxRadius()) { ProtectPlugin.lang(pp).send(sender, "radius-range", "max", pp.maxRadius()); return; }
        if (pp.change(sender, name, a -> a.withRadius(radius))) ProtectPlugin.lang(pp).send(sender, "radius-set", "area", name, "radius", radius);
    }

    void height(CommandSender sender, String name, String min, Integer max) {
        if (min.equalsIgnoreCase("off")) {
            if (pp.change(sender, name, Area::withoutHeight)) ProtectPlugin.lang(pp).send(sender, "height-off", "area", name);
            return;
        }
        Integer low = ProtectInputs.number(min);
        if (low == null || max == null) { ProtectPlugin.lang(pp).send(sender, "height-usage"); return; }
        if (pp.change(sender, name, a -> a.withHeight(low, max))) ProtectPlugin.lang(pp).send(sender, "height-set", "area", name, "min", Math.min(low, max), "max", Math.max(low, max));
    }

    void centre(Player p, String name) {
        Location l = p.getLocation();
        if (pp.change(p, name, a -> a.withCentre(l.getWorld().getName(), l.getBlockX(), l.getBlockZ())))
            ProtectPlugin.lang(pp).send(p, "center-set", "area", name, "x", l.getBlockX(), "z", l.getBlockZ());
    }

    void shape(CommandSender sender, String name, String shape) {
        Shape s = Shape.parse(shape);
        if (s == null) { ProtectPlugin.lang(pp).send(sender, "bad-shape"); return; }
        if (pp.change(sender, name, a -> a.withShape(s))) ProtectPlugin.lang(pp).send(sender, "shape-set", "area", name, "shape", ProtectPlugin.lang(pp).plain(sender, "shape." + s.key()));
    }

    void preset(CommandSender sender, String name, String preset) {
        var flags = Presets.of(preset == null ? null : preset.toLowerCase(Locale.ROOT));
        if (flags == null) { ProtectPlugin.lang(pp).send(sender, "unknown-preset", "presets", String.join(", ", Presets.NAMES)); return; }
        if (pp.change(sender, name, a -> a.withFlags(flags))) ProtectPlugin.lang(pp).send(sender, "preset-set", "area", name, "preset", preset.toLowerCase(Locale.ROOT));
    }

    void kind(CommandSender sender, String name, String kind) {
        String k = kind.toLowerCase(Locale.ROOT);
        if (!Area.KINDS.contains(k)) { ProtectPlugin.lang(pp).send(sender, "bad-kind"); return; }
        if (pp.change(sender, name, a -> a.withKind(k))) ProtectPlugin.lang(pp).send(sender, "kind-set", "area", name, "kind", k, "priority", pp.area(name).priority());
    }

    void priority(CommandSender sender, String name, int priority) {
        if (pp.change(sender, name, a -> a.withPriority(priority))) ProtectPlugin.lang(pp).send(sender, "priority-set", "area", name, "priority", Math.clamp(priority, 0, Area.MAX_PRIORITY));
    }

    void difficulty(CommandSender sender, String name, String value) {
        String v = value == null || value.equalsIgnoreCase("off") ? "" : value.trim();
        if (v.length() > 48) { ProtectPlugin.lang(pp).send(sender, "difficulty-long"); return; }
        if (pp.change(sender, name, a -> a.withDifficulty(v))) ProtectPlugin.lang(pp).send(sender, v.isEmpty() ? "difficulty-off" : "difficulty-set", "area", name, "value", v);
    }

    void delete(CommandSender sender, String name, boolean confirmed) {
        Area a = pp.area(name);
        if (a == null) { ProtectPlugin.lang(pp).send(sender, "unknown-area", "area", name); return; }
        if (!confirmed && sender instanceof Player p) {
            ProtectPlugin.core(pp).dialogs().confirm(pp.owner, p, ProtectPlugin.lang(pp).ref("delete.title"), ProtectPlugin.lang(pp).plain(p, "delete.question", "area", a.name()),
                    () -> pp.delete(p, a.name(), true), () -> {}, viewer -> viewer.hasPermission(ProtectPlugin.ADMIN));
            return;
        }
        if (!confirmed) { ProtectPlugin.lang(pp).send(sender, "delete-confirm", "area", a.name()); return; }
        if (pp.remove(sender, a.name())) ProtectPlugin.lang(pp).send(sender, "deleted", "area", a.name());
    }

    void show(Player p, String name) {
        if (!pp.on(Feature.BORDER)) { ProtectPlugin.lang(pp).send(p, "feature-off"); return; }
        Area a;
        if (name != null) a = pp.area(name);
        else {
            Location l = p.getLocation();
            a = ProtectPlugin.guard(pp).index().top(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
            if (a == null) a = BorderPreview.nearest(ProtectPlugin.areas(pp).values(), l.getWorld().getName(), l.getBlockX(), l.getBlockZ());
        }
        if (a == null) { ProtectPlugin.lang(pp).send(p, name == null ? "info-none" : "unknown-area", "area", String.valueOf(name)); return; }
        if (!a.world().equals(p.getWorld().getName())) { ProtectPlugin.lang(pp).send(p, "show-world", "area", a.name(), "world", a.world()); return; }
        Location location = p.getLocation();
        double[] edge = BorderPreview.nearestEdge(a, location);
        double distance = Math.hypot(Math.hypot(edge[0] - location.getX(), edge[2] - location.getZ()), edge[1] - location.getY());
        if (distance > BorderPreview.REACH || a.heightLimited()) ProtectPlugin.lang(pp).send(p, "border-position",
                "x", (int) Math.floor(edge[0]), "y", (int) Math.floor(edge[1]), "z", (int) Math.floor(edge[2]),
                "distance", Math.round(distance), "height", a.heightLimited() ? a.minY() + ".." + a.maxY() : p.getWorld().getMinHeight() + ".." + (p.getWorld().getMaxHeight() - 1));
        ProtectPlugin.border(pp).start(p, a, pp.borderSeconds());
        ProtectPlugin.lang(pp).send(p, "show-started", "area", a.name(), "seconds", pp.borderSeconds());
    }

    void bypass(Player p) {
        if (!p.hasPermission(pp.BYPASS)) { ProtectPlugin.lang(pp).send(p, "no-permission"); return; }
        boolean now = ProtectPlugin.guard(pp).toggleBypass(p.getUniqueId());
        if (now) ProtectPlugin.lastReminder(pp).put(p.getUniqueId(), System.currentTimeMillis()); else ProtectPlugin.lastReminder(pp).remove(p.getUniqueId());
        ProtectPlugin.lang(pp).send(p, now ? "bypass-on" : "bypass-off");
        if (ProtectPlugin.panels(pp) != null) ProtectPlugin.panels(pp).refreshAll();
    }

    /**
     * {@code /protect fixflight <player|all-online>}: takes flight away from players in survival or adventure whom no
     * area at their spot grants it and whom this plugin did not give it (left over from older versions).
     */
    String flightPreview(CommandSender sender, String target) {
        List<Player> players = pp.online().stream().filter(p -> target.equalsIgnoreCase("all-online") || p.getName().equalsIgnoreCase(target)).toList();
        PlayerRules.FlightFix fix = ProtectPlugin.rules(pp).flightReview(players, false);
        List<String> risk = players.stream().filter(p -> fix.taken().contains(p.getName()) && !p.isOnGround()).map(Player::getName).toList();
        return ProtectPlugin.lang(pp).plain(sender, "qol.flight-preview", "taken", ProtectLookups.namesOrDash(fix.taken()), "recorded", ProtectLookups.namesOrDash(fix.recorded()), "risk", ProtectLookups.namesOrDash(risk));
    }

    void previewFlight(CommandSender sender, String who) {
        sender.sendMessage(pp.flightPreview(sender, who));
        ProtectPlugin.lang(pp).send(sender, "qol.flight-confirm");
    }

    void askFlight(Player p, String target) {
        if (!PanelAccess.admin(p)) return;
        String preview = pp.flightPreview(p, target);
        pp.core().dialogs().confirm(pp.owner, p, pp.lang().ref("qol.flight"), preview, () -> {
            if (!PanelAccess.admin(p)) return;
            if (!preview.equals(pp.flightPreview(p, target))) { pp.askFlight(p, target); return; }
            pp.fixFlight(p, target);
            pp.panels().open(p);
        }, () -> pp.panels().open(p), PanelAccess::admin);
    }

    void fixFlight(CommandSender sender, String who) {
        if (ProtectPlugin.rules(pp) == null) return;
        if (Vystorm.vystorm_core.schedule.TaskGroup.regionThreaded()) { fixFlightPerPlayer(sender, who); return; }
        List<Player> targets;
        if (who.equalsIgnoreCase("all-online")) targets = new ArrayList<>(Bukkit.getOnlinePlayers());
        else {
            Player one = Bukkit.getPlayerExact(who);
            if (one == null) { ProtectPlugin.lang(pp).send(sender, "fixflight-offline", "player", who); return; }
            targets = List.of(one);
        }
        reportFix(sender, ProtectPlugin.rules(pp).fixFlight(targets));
    }

    private void reportFix(CommandSender sender, PlayerRules.FlightFix fix) {
        if (fix.nothing()) { ProtectPlugin.lang(pp).send(sender, "fixflight-none"); return; }
        if (!fix.taken().isEmpty()) {
            ProtectPlugin.lang(pp).send(sender, "fixflight-done", "count", fix.taken().size(), "players", String.join(", ", fix.taken()));
            pp.owner.getLogger().info(sender.getName() + " took flight away from " + String.join(", ", fix.taken()) + " (/protect fixflight).");
        }
        if (!fix.recorded().isEmpty()) {
            ProtectPlugin.lang(pp).send(sender, "fixflight-recorded", "count", fix.recorded().size(), "players", String.join(", ", fix.recorded()));
            pp.owner.getLogger().info(sender.getName() + " counted the flight of " + String.join(", ", fix.recorded()) + " as granted by the area they stand in; it ends when they leave (/protect fixflight).");
        }
    }

    /** Folia: each player's flight is checked on his own thread; the answer counts them all once every one is done. */
    private void fixFlightPerPlayer(CommandSender sender, String who) {
        List<Player> targets;
        if (who.equalsIgnoreCase("all-online")) targets = new ArrayList<>(Bukkit.getOnlinePlayers());
        else {
            Player one = Bukkit.getPlayerExact(who);
            if (one == null) { ProtectPlugin.lang(pp).send(sender, "fixflight-offline", "player", who); return; }
            targets = List.of(one);
        }
        if (targets.isEmpty()) { ProtectPlugin.lang(pp).send(sender, "fixflight-none"); return; }
        List<String> taken = java.util.Collections.synchronizedList(new ArrayList<>());
        List<String> recorded = java.util.Collections.synchronizedList(new ArrayList<>());
        java.util.concurrent.atomic.AtomicInteger left = new java.util.concurrent.atomic.AtomicInteger(targets.size());
        Runnable done = () -> {
            if (left.decrementAndGet() != 0) return;
            pp.tasks().runGlobal(() -> reportFix(sender, new PlayerRules.FlightFix(List.copyOf(taken), List.copyOf(recorded))));
        };
        for (Player p : targets) pp.tasks().entityLater(p, 0, () -> {
            try {
                PlayerRules.FlightFix fix = ProtectPlugin.rules(pp).fixFlight(List.of(p));
                taken.addAll(fix.taken());
                recorded.addAll(fix.recorded());
            } finally { done.run(); }
        }, done);
    }

    void reload(CommandSender sender) {
        pp.loadSettings();
        pp.loadAreas(sender);
    }

    void teleport(Player p, String name) {
        Area a = pp.area(name);
        if (a == null) { ProtectPlugin.lang(pp).send(p, "unknown-area", "area", name); return; }
        World w = Bukkit.getWorld(a.world());
        if (w == null) { ProtectPlugin.lang(pp).send(p, "no-world", "world", a.world()); return; }
        float yaw = p.getLocation().getYaw(), pitch = p.getLocation().getPitch();
        // the landing is read where the area lies (Folia: its region's thread), the player is moved on his own
        Location column = new Location(w, a.x(), w.getMinHeight(), a.z());
        if (Vystorm.vystorm_core.schedule.TaskGroup.owns(column)) teleport(p, a, w, yaw, pitch);
        else pp.tasks().region(column, () -> teleport(p, a, w, yaw, pitch));
    }

    private void teleport(Player p, Area a, World w, float yaw, float pitch) {
        int low = Math.max(w.getMinHeight() + 1, a.heightLimited() ? a.minY() : w.getMinHeight() + 1);
        int high = Math.min(w.getMaxHeight() - 2, a.heightLimited() ? a.maxY() : w.getMaxHeight() - 2);
        int y = Math.min(high, w.getHighestBlockYAt(a.x(), a.z()) + 1);
        while (y >= low && !PlayerRules.safeLanding(w, a.x(), y, a.z())) y--;
        if (y < low) { ProtectPlugin.lang(pp).send(p, "target-unavailable", "area", a.name()); return; }
        Location to = new Location(w, a.x() + 0.5, y, a.z() + 0.5, yaw, pitch);
        pp.tasks().runFor(p, () -> pp.move(p, to).thenAccept(moved -> ProtectPlugin.lang(pp).send(p, moved ? "tp-done" : "target-unavailable", "area", a.name())));
    }

    // ---- texts and checks without plugin state (static) ----
    static String overlapReason(Lang lang, CommandSender reader, Area self, AreaIndex.Overlap o) {
        if (!o.byPriority()) return lang.plain(reader, "overlap.older");
        return lang.plain(reader, "overlap.priority", "priority", o.wins() ? self.priority() : o.other().priority());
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

    static String renameNodes(Lang lang, Player p, Area area) {
        List<String> nodes = new ArrayList<>();
        nodes.add(ProtectPlugin.manageNode(area.name()));
        for (Group group : area.groups())
            if (group.permission().equals(Group.defaultPermission(area.name(), group.name()))) nodes.add(group.permission());
        return lang.plain(p, "rename-permissions", "nodes", String.join(", ", nodes));
    }

    /** The stored place of the player's position (for respawn-location and entry-target). */
    static String here(Player p) {
        Location l = p.getLocation();
        return Rule.ENTRY_TARGET.normalise(Rule.Place.of(l.getWorld().getName(), l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()));
    }

    /** Whether the server knows a list entry (materials, effects, mob types, spawn reasons); commands are not checked. */
    static boolean known(ListRule r, String item) {
        return switch (r.kind) {
            case MATERIAL -> org.bukkit.Material.matchMaterial(item) != null;
            case EFFECT -> PlayerRules.effect(item) != null;
            case COMMAND -> true;
            case ENTITY -> ProtectLookups.enumHas(org.bukkit.entity.EntityType.class, item);
            case REASON -> ProtectLookups.enumHas(org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.class, item);
        };
    }

    static String presetConfirmation(Lang lang, Player player, String name, String preset) {
        String question = lang.plain(player, "menu.preset-confirm", "preset", lang.plain(player, "preset." + preset), ProtectPlugin.AREA, name);
        if (!"safe".equals(preset)) return question;
        return question + "\n" + lang.plain(player, "frozen-landscape", "flags", String.join(", ",
                Presets.LANDSCAPE.stream().map(f -> lang.plain(player, "flag." + f.key)).toList()));
    }
}
