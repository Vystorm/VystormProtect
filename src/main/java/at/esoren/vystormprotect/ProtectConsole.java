package at.esoren.vystormprotect;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Command paths of {@link ProtectPlugin} that edit areas and the public regions by name: flags, values, lists, groups,
 * the info lines, and the public regions of each world (rules outside all areas). Server thread only; the changes that
 * write go through the plugin's locked commit like before.
 */
final class ProtectConsole {
    private final ProtectPlugin pp;

    ProtectConsole(ProtectPlugin pp) { this.pp = pp; }

    // ---- from the part ProtectConsole ----
    /** The subject of {@code -g group}, {@code -p player} or {@code -s members|non-members}; null (and a message) when unknown. */
    String subject(CommandSender sender, Area a, String kind, String who) {
        if (kind == null) return Subject.EVERYONE;
        switch (kind) {
            case "-s" -> {
                if (Subject.MEMBERS.equals(who) || Subject.NON_MEMBERS.equals(who) || Subject.EVERYONE.equals(who)) return who;
                ProtectPlugin.lang(pp).send(sender, "bad-subject"); return null;
            }
            case "-g" -> {
                String g = who == null ? "" : who.toLowerCase(Locale.ROOT);
                if (a.group(g) != null) return Subject.own(g);
                if (ProtectPlugin.groups(pp).containsKey(g)) return Subject.global(g);
                ProtectPlugin.lang(pp).send(sender, "unknown-group", "group", String.valueOf(who)); return null;
            }
            case "-p" -> {
                Member m = pp.resolve(who);
                if (m == null) { ProtectPlugin.lang(pp).send(sender, "player-unknown", "player", String.valueOf(who)); return null; }
                ProtectPlugin.lastResolved(pp, m);
                return Subject.player(m.id());
            }
            default -> { ProtectPlugin.lang(pp).send(sender, "bad-subject"); return null; }
        }
    }

    /** Sets a flag for a subject of the area (global groups: their rights everywhere). */
    boolean setFlag(CommandSender sender, String name, String subject, Flag f, FlagState s, String playerName) {
        if (Subject.isGlobal(subject)) return pp.changeGroup(sender, Subject.group(subject), g -> g.withRight(f, s));
        return pp.change(sender, name, a -> {
            if (Subject.isOwn(subject)) { Group g = a.group(Subject.group(subject)); return g == null ? null : a.withGroup(g.withRight(f, s)); }
            if (Subject.isPlayer(subject)) return a.withPlayerFlag(Subject.playerId(subject), playerName, f, s);
            return a.withSubjectFlag(subject, f, s);
        });
    }

    void flag(CommandSender sender, String name, String flag, String state, String kind, String who) {
        Area a = pp.area(name);
        if (a == null) { ProtectPlugin.lang(pp).send(sender, "unknown-area", "area", name); return; }
        if (kind == null) { pp.flag(sender, name, flag, state); return; }
        Flag f = Flag.byKey(flag);
        if (f == null) { ProtectPlugin.lang(pp).send(sender, "unknown-flag", "flag", flag); return; }
        FlagState s = FlagState.parse(state);
        if (s == null) { ProtectPlugin.lang(pp).send(sender, "bad-state"); return; }
        String subject = pp.subject(sender, a, kind, who);
        if (subject == null) return;
        String playerName = Subject.isPlayer(subject) && ProtectPlugin.lastResolved(pp) != null ? ProtectPlugin.lastResolved(pp).name() : null;
        if (pp.setFlag(sender, name, subject, f, s, playerName))
            ProtectPlugin.lang(pp).send(sender, "flag-set-for", "area", a.name(), "flag", f.key, "state", ProtectPlugin.lang(pp).plain(sender, "state." + s.key()), "subject", subject);
    }

    /** {@code protect value <area> <rule> <value>}: empty, off or none clears it. */
    void value(CommandSender sender, String name, String rule, String value) {
        Rule r = Rule.byKey(rule);
        if (r == null) { ProtectPlugin.lang(pp).send(sender, "unknown-rule", "rule", rule); return; }
        String v = r.type == Rule.Type.LOCATION && value != null && value.trim().equalsIgnoreCase("here")
                ? (sender instanceof Player p ? ProtectPlugin.here(p) : null) : r.normalise(value);
        if (v == null) { ProtectPlugin.lang(pp).send(sender, r.type == Rule.Type.TEXT ? "rule-long" : "rule-range", "rule", r.key, "allowed", r.type == Rule.Type.LOCATION ? ProtectPlugin.lang(pp).plain(sender, "location-example") : r.problem()); return; }
        if (pp.change(sender, name, a -> a.withValue(r, v))) ProtectPlugin.lang(pp).send(sender, v.isEmpty() ? "rule-cleared" : "rule-set", "area", name, "rule", r.key, "value", v);
    }

    void listEdited(CommandSender sender, String area, ListRule list, String action, String item, List<String> entries) {
        if (sender instanceof Player) ProtectPlugin.lang(pp).send(sender, "list-edit", ProtectPlugin.AREA, area, "list", list.key,
                "change", action.equals("add") ? "+" : "-", "item", item, "count", entries.size());
        else ProtectPlugin.lang(pp).send(sender, "list-changed", ProtectPlugin.AREA, area, "list", list.key, "items", String.join(", ", entries));
    }

    /** {@code protect lists <area> <list> add|remove <item>}, {@code mode allow|deny}, {@code clear}. */
    void list(CommandSender sender, String name, String rule, String action, String item) {
        ListRule r = ListRule.byKey(rule);
        if (r == null) { ProtectPlugin.lang(pp).send(sender, "unknown-list", "list", rule); return; }
        Area a = pp.area(name);
        if (a == null) { ProtectPlugin.lang(pp).send(sender, "unknown-area", "area", name); return; }
        ListRule.Value now = a.list(r);
        switch (action) {
            case "add", "remove" -> {
                String n = r.normalise(item);
                if (n == null || "add".equals(action) && !ProtectPlugin.known(r, n)) { ProtectPlugin.lang(pp).send(sender, "list-bad-item", "item", String.valueOf(item), "list", r.key); return; }
                if ("add".equals(action) && now.items().size() >= ListRule.MAX_ITEMS) { ProtectPlugin.lang(pp).send(sender, "list-full", "max", ListRule.MAX_ITEMS); return; }
                if (pp.change(sender, name, x -> x.withList(r, "add".equals(action) ? x.list(r).with(n) : x.list(r).without(n))))
                    listEdited(sender, name, r, action, n, pp.area(name).list(r).items());
            }
            case "mode" -> {
                if (!r.moded || !("allow".equals(item) || "deny".equals(item))) { ProtectPlugin.lang(pp).send(sender, "list-mode-usage"); return; }
                if (pp.change(sender, name, x -> x.withList(r, x.list(r).withAllow("allow".equals(item))))) ProtectPlugin.lang(pp).send(sender, "list-mode-set", "area", name, "list", r.key, "mode", item);
            }
            case "clear" -> { if (pp.change(sender, name, x -> x.withList(r, null))) ProtectPlugin.lang(pp).send(sender, "list-changed", "area", name, "list", r.key, "items", "-"); }
            default -> ProtectPlugin.lang(pp).send(sender, "list-usage");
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
        Area area = areaName == null ? null : pp.area(areaName);
        if (areaName != null && area == null) { ProtectPlugin.lang(pp).send(sender, "unknown-area", "area", areaName); return; }
        UnaryOperator<Group> op;
        switch (action) {
            case "create" -> {
                if (area == null) { pp.createGroup(sender, name, a1); return; }
                if (!Area.validName(name)) { ProtectPlugin.lang(pp).send(sender, "bad-name"); return; }
                if (area.extra().groups().containsKey(name) || Group.BUILDER.equals(name) || Group.MANAGER.equals(name)) { ProtectPlugin.lang(pp).send(sender, "group-exists", "group", name); return; }
                if (pp.change(sender, areaName, x -> x.withGroup(Group.create(areaName, name, a1 == null ? "builder" : a1)))) ProtectPlugin.lang(pp).send(sender, "group-created", "group", t, "node", Group.defaultPermission(areaName, name));
                return;
            }
            case "delete" -> {
                if (area == null) { pp.deleteGroup(sender, name); return; }
                if (pp.change(sender, areaName, x -> x.withoutGroup(name))) ProtectPlugin.lang(pp).send(sender, "group-deleted", "group", t);
                return;
            }
            case "attach", "detach" -> {
                Area to = pp.area(a1);
                if (to == null || pp.globalGroup(name) == null) { ProtectPlugin.lang(pp).send(sender, to == null ? "unknown-area" : "unknown-group", "area", String.valueOf(a1), "group", name); return; }
                List<String> next = new ArrayList<>(to.extra().attached());
                next.remove(name);
                if ("attach".equals(action)) next.add(name);
                if (pp.change(sender, to.name(), x -> x.withAttached(next))) { String done = action.equals("attach") ? "group-attached" : "group-detached"; ProtectPlugin.lang(pp).send(sender, done, pp.GROUP, name, ProtectPlugin.AREA, to.name()); }
                return;
            }
            case "info" -> {
                Group g = area == null ? pp.globalGroup(name) : area.group(name);
                if (g == null) { ProtectPlugin.lang(pp).send(sender, "unknown-group", "group", t); return; }
                List<String> rights = new ArrayList<>();
                g.rights().forEach((f, s) -> rights.add(f.key + "=" + s.key()));
                ProtectPlugin.lang(pp).send(sender, "group-info", "group", t, "priority", g.priority(), "node", g.permission().isEmpty() ? "-" : g.permission(),
                        "players", g.players().isEmpty() ? "-" : String.join(", ", g.players().values()), "rights", rights.isEmpty() ? "-" : String.join(", ", rights),
                        "manage", g.manage());
                return;
            }
            case "priority" -> {
                Integer n = ProtectInputs.number(a1);
                if (n == null) { ProtectPlugin.lang(pp).send(sender, "not-a-number"); return; }
                op = g -> g.withPriority(n);
            }
            case "permission" -> {
                String node = a1 == null || a1.equals("default") ? Group.defaultPermission(areaName, name) : a1.equals("none") ? "" : a1;
                op = g -> g.withPermission(node);
            }
            case "add", "remove" -> {
                Member m = pp.resolve(a1);
                if (m == null && "add".equals(action)) { ProtectPlugin.lang(pp).send(sender, "player-unknown", "player", String.valueOf(a1)); return; }
                if ("add".equals(action)) {
                    long seconds = ProtectInputs.length(a2);
                    if (seconds < 0) { ProtectPlugin.lang(pp).send(sender, "member-usage"); return; }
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
                if (f == null || s == null) { ProtectPlugin.lang(pp).send(sender, f == null ? "unknown-flag" : "bad-state", "flag", String.valueOf(a1)); return; }
                op = g -> g.withRight(f, s);
            }
            case "preset" -> {
                if (!Group.PRESETS.contains(a1)) { ProtectPlugin.lang(pp).send(sender, "bad-group-preset"); return; }
                op = g -> g.withPreset(a1);
            }
            case "manage" -> {
                if (!"on".equals(a1) && !"off".equals(a1)) { ProtectPlugin.lang(pp).send(sender, "group-usage"); return; }
                op = g -> g.withManage("on".equals(a1));
            }
            default -> { ProtectPlugin.lang(pp).send(sender, "group-usage"); return; }
        }
        boolean ok;
        if (area == null) ok = pp.changeGroup(sender, name, op);
        else {
            Group g = area.group(name);
            if (g == null) { ProtectPlugin.lang(pp).send(sender, "unknown-group", "group", t); return; }
            Group next = op.apply(g);
            ok = next != null && pp.change(sender, areaName, x -> x.withGroup(next));
        }
        if (ok) ProtectPlugin.lang(pp).send(sender, "group-changed", "group", t);
    }

    void list(CommandSender sender) {
        if (ProtectPlugin.areas(pp).isEmpty()) { ProtectPlugin.lang(pp).send(sender, "list-empty"); return; }
        ProtectPlugin.lang(pp).send(sender, "list-header", "count", ProtectPlugin.areas(pp).size());
        for (Area a : AreaIndex.of(ProtectPlugin.areas(pp).values()).areas())
            ProtectPlugin.lang(pp).send(sender, "list-line", "area", a.name(), "shape", ProtectPlugin.lang(pp).plain(sender, "shape." + a.shape().key()), "radius", a.radius(),
                    "world", a.world(), "x", a.x(), "z", a.z(), "kind", a.kind(), "priority", a.priority());
    }

    void info(CommandSender sender, String name) {
        Area a = name != null ? pp.area(name) : null;
        if (name == null) {
            if (!(sender instanceof Player p)) { ProtectPlugin.lang(pp).send(sender, "players-only"); return; }
            Location l = p.getLocation();
            a = ProtectPlugin.guard(pp).index().top(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
            if (a == null) {
                // 0.7.0: outside all areas the public region of the world applies (or nothing, while it is off)
                ProtectPlugin.lang(pp).send(sender, "info-none");
                pp.publicLine(sender, l.getWorld().getName());
                return;
            }
        }
        if (a == null) { ProtectPlugin.lang(pp).send(sender, "unknown-area", "area", name); return; }
        ProtectPlugin.lang(pp).send(sender, "info", "area", a.name(), "shape", ProtectPlugin.lang(pp).plain(sender, "shape." + a.shape().key()), "radius", a.radius(),
                "x", a.x(), "z", a.z(), "world", a.world(),
                "height", a.heightLimited() ? a.minY() + ".." + a.maxY() : ProtectPlugin.lang(pp).plain(sender, "height-none"),
                "kind", a.kind(), "priority", a.priority());
        List<String> denied = new ArrayList<>(), allowed = new ArrayList<>();
        for (Flag f : Flag.values()) {
            if (a.state(f) == FlagState.DENY) denied.add(f.key);
            else if (a.state(f) == FlagState.ALLOW) allowed.add(f.key);
        }
        ProtectPlugin.lang(pp).send(sender, "info-flags", "denied", denied.isEmpty() ? "-" : String.join(", ", denied), "allowed", allowed.isEmpty() ? "-" : String.join(", ", allowed));
        ProtectPlugin.lang(pp).send(sender, "info-more", "yield", a.yieldTo().isEmpty() ? "-" : String.join(", ", a.yieldTo()),
                "difficulty", a.difficulty().isEmpty() ? "-" : a.difficulty(), "id", a.kind() + ":" + a.regionId());
        for (AreaIndex.Overlap o : AreaIndex.overlaps(a, ProtectPlugin.areas(pp).values()))
            ProtectPlugin.lang(pp).send(sender, "overlap-info", ProtectPlugin.AREA, o.other().name(), "winner", o.wins() ? a.name() : o.other().name(), "reason", pp.overlapReason(sender, a, o));
        List<String> through = pp.fallThrough(a);
        if (!through.isEmpty()) ProtectPlugin.lang(pp).send(sender, "public.falls-through", "world", a.world(), "flags", String.join(", ", through));
    }

    void flag(CommandSender sender, String name, String flag, String state) {
        Flag f = Flag.byKey(flag);
        if (f == null) { ProtectPlugin.lang(pp).send(sender, "unknown-flag", "flag", flag); return; }
        FlagState s = FlagState.parse(state);
        if (s == null) { ProtectPlugin.lang(pp).send(sender, "bad-state"); return; }
        if (pp.change(sender, name, a -> a.withFlag(f, s))) ProtectPlugin.lang(pp).send(sender, "flag-set", "area", name, "flag", f.key, "state", ProtectPlugin.lang(pp).plain(sender, "state." + s.key()));
    }

    // ---- from the part ProtectConsole ----
    /** The stored public region of a world, or the default (off, nothing set). */
    PublicRegion publicRegion(String world) {
        PublicRegion r = world == null ? null : ProtectPlugin.publics(pp).get(world);
        return r != null ? r : PublicRegion.empty(world == null ? "" : world);
    }

    /** The worlds a public region can be set for: every loaded world, and every world that has one stored. */
    List<String> publicWorlds() {
        java.util.TreeSet<String> out = new java.util.TreeSet<>(ProtectPlugin.publics(pp).keySet());
        for (World w : Bukkit.getWorlds()) out.add(w.getName());
        return new ArrayList<>(out);
    }

    /** One line: the public region of the world, on or off, and what it sets. */
    void publicLine(CommandSender sender, String world) {
        PublicRegion r = pp.publicRegion(world);
        if (!r.active()) ProtectPlugin.lang(pp).send(sender, r.anything() ? "public.info-off-set" : "public.info-off", "world", world, "count", r.setCount());
        else if (!r.anything()) ProtectPlugin.lang(pp).send(sender, "public.info-on-empty", "world", world);
        else ProtectPlugin.lang(pp).send(sender, "public.info-on", "world", world, "flags", String.join(", ", r.activeFlags()), "count", r.setCount());
    }

    /** The world a public command means: the one named, else the sender's, else the first. Null (and a message) when unknown. */
    String publicWorld(CommandSender sender, String typed) {
        if (typed == null || typed.isBlank()) { World w = pp.defaultWorld(sender); return w == null ? null : w.getName(); }
        for (String w : pp.publicWorlds()) if (w.equalsIgnoreCase(typed.trim())) return w;
        ProtectPlugin.lang(pp).send(sender, "no-world", "world", typed);
        return null;
    }

    /** {@code protect public [world]}: the state, what is set, the hidden flags. */
    void publicInfo(CommandSender sender, String typed) {
        String world = pp.publicWorld(sender, typed);
        if (world == null) return;
        PublicRegion r = pp.publicRegion(world);
        pp.publicLine(sender, world);
        List<String> set = new ArrayList<>();
        r.flags().forEach((f, s) -> set.add(f.key + "=" + s.key()));
        ProtectPlugin.lang(pp).send(sender, "public.info-set", "flags", set.isEmpty() ? "-" : String.join(", ", set));
        for (Group g : r.groups().values()) {
            List<String> rights = new ArrayList<>();
            g.rights().forEach((f, s) -> rights.add(f.key + "=" + s.key()));
            ProtectPlugin.lang(pp).send(sender, "public.info-group", pp.GROUP, g.name(), "node", g.permission().isEmpty() ? "-" : g.permission(), "rights", rights.isEmpty() ? "-" : String.join(", ", rights));
        }
        r.lists().forEach((l, v) -> ProtectPlugin.lang(pp).send(sender, "public.info-list", "list", l.key, "mode", v.allow() ? "allow" : "deny", "items", v.items().isEmpty() ? "-" : String.join(", ", v.items())));
        ProtectPlugin.lang(pp).send(sender, "public.info-hidden", "flags", String.join(", ", PublicRegion.HIDDEN.stream().map(Flag::key).toList()));
    }

    /** {@code protect public flag <flag> allow|deny|unset [world]} ({@code inherit} is the same as unset). */
    void publicFlag(CommandSender sender, String flag, String state, String typed) {
        Flag f = Flag.byKey(flag);
        if (f == null) { ProtectPlugin.lang(pp).send(sender, "unknown-flag", "flag", flag); return; }
        if (!PublicRegion.offered(f)) { ProtectPlugin.lang(pp).send(sender, "public.hidden-flag", "flag", f.key); return; }
        FlagState s = "unset".equalsIgnoreCase(state) ? FlagState.INHERIT : FlagState.parse(state);
        if (s == null) { ProtectPlugin.lang(pp).send(sender, "bad-state"); return; }
        String world = pp.publicWorld(sender, typed);
        if (world == null) return;
        if (pp.changePublic(sender, world, r -> r.withFlag(f, s))) {
            ProtectPlugin.lang(pp).send(sender, "public.flag-set", "world", world, "flag", f.key, "state", ProtectPlugin.lang(pp).plain(sender, "state." + s.key()));
            if (!pp.publicRegion(world).active()) ProtectPlugin.lang(pp).send(sender, "public.still-off", "world", world);
        }
    }

    void publicOn(CommandSender sender, String typed, boolean confirmed) {
        String world = pp.publicWorld(sender, typed);
        if (world == null) return;
        PublicRegion r = pp.publicRegion(world);
        if (r.active()) { ProtectPlugin.lang(pp).send(sender, "public.already-on", "world", world); return; }
        List<String> blocking = ProtectPlugin.blocking(r, pp.pluginRules());
        if (!blocking.isEmpty() && !confirmed && SetRights.caller(sender) instanceof Player) {
            ProtectPlugin.lang(pp).send(sender, "public.confirm-on", "world", world, "flags", String.join(", ", blocking));
            return;
        }
        if (pp.changePublic(sender, world, x -> x.withActive(true))) {
            ProtectPlugin.lang(pp).send(sender, "public.switch-on", "world", world, "count", r.setCount());
            pp.owner.getLogger().info(sender.getName() + " switched the public region of " + world + " on (" + (blocking.isEmpty() ? "nothing blocked for players" : "blocks " + String.join(", ", blocking)) + ").");
        }
    }

    void publicOff(CommandSender sender, String typed) {
        String world = pp.publicWorld(sender, typed);
        if (world == null) return;
        if (!pp.publicRegion(world).active()) { ProtectPlugin.lang(pp).send(sender, "public.already-off", "world", world); return; }
        if (pp.changePublic(sender, world, x -> x.withActive(false))) {
            ProtectPlugin.lang(pp).send(sender, "public.switch-off", "world", world);
            pp.owner.getLogger().info(sender.getName() + " switched the public region of " + world + " off.");
        }
    }

    boolean resetPublic(CommandSender sender, String world) {
        SetRights.Denial denied = SetRights.publicLock(sender);
        if (denied != null) { SetRights.tell(ProtectPlugin.lang(pp), sender, denied); return false; }
        return ProtectPlugin.withPluginRules(pp, sender, pp.pluginRules().without(PluginRules.publicScope(world)),
                () -> pp.changePublic(sender, world, x -> PublicRegion.empty(world)));
    }

    /** Off and nothing set: the world is vanilla again outside the areas, and the file forgets the region. */
    void publicReset(CommandSender sender, String typed) {
        String world = pp.publicWorld(sender, typed);
        if (world == null) return;
        if (pp.resetPublic(sender, world)) {
            ProtectPlugin.lang(pp).send(sender, "public.reset", "world", world);
            pp.owner.getLogger().info(sender.getName() + " reset the public region of " + world + ".");
        }
    }

    /** {@code protect public lists <list> add|remove <item> [world]}, {@code mode allow|deny [world]}, {@code clear [world]}. */
    void publicList(CommandSender sender, String rule, String action, String first, String second) {
        ListRule r = ListRule.byKey(rule);
        if (r == null) { ProtectPlugin.lang(pp).send(sender, "unknown-list", "list", rule); return; }
        if (!PublicRegion.offered(r)) { ProtectPlugin.lang(pp).send(sender, "public.hidden-list", "list", r.key); return; }
        boolean takesItem = !"clear".equals(action);
        String world = pp.publicWorld(sender, takesItem ? second : first);
        if (world == null) return;
        String item = takesItem ? first : null;
        switch (action) {
            case "add", "remove" -> {
                String n = r.normalise(item);
                if (n == null || "add".equals(action) && !ProtectPlugin.known(r, n)) { ProtectPlugin.lang(pp).send(sender, "list-bad-item", "item", String.valueOf(item), "list", r.key); return; }
                if ("add".equals(action) && pp.publicRegion(world).list(r).items().size() >= ListRule.MAX_ITEMS) { ProtectPlugin.lang(pp).send(sender, "list-full", "max", ListRule.MAX_ITEMS); return; }
                if (pp.changePublic(sender, world, x -> x.withList(r, "add".equals(action) ? x.list(r).with(n) : x.list(r).without(n))))
                    ProtectPlugin.listEdited(pp, sender, pp.publicLabel(sender, world), r, action, n, pp.publicRegion(world).list(r).items());
            }
            case "mode" -> {
                // the public region keeps deny lists only (an allow list would reach past the areas' own denies)
                if (!"deny".equals(item)) { ProtectPlugin.lang(pp).send(sender, "public.deny-lists-only"); return; }
                if (pp.changePublic(sender, world, x -> x.withList(r, x.list(r).withAllow("allow".equals(item))))) ProtectPlugin.lang(pp).send(sender, "list-mode-set", ProtectPlugin.AREA, pp.publicLabel(sender, world), "list", r.key, "mode", item);
            }
            case "clear" -> { if (pp.changePublic(sender, world, x -> x.withList(r, null))) ProtectPlugin.lang(pp).send(sender, "list-changed", ProtectPlugin.AREA, pp.publicLabel(sender, world), "list", r.key, "items", "-"); }
            default -> ProtectPlugin.lang(pp).send(sender, "public.usage");
        }
    }

    /** {@code protect public group <name> create|delete [world]}, {@code permission <node|default|none> [world]}, {@code priority <n> [world]}, {@code right <flag> <state> [world]}. */
    void publicGroup(CommandSender sender, String name, String action, String a1, String a2, String a3) {
        String n = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        if (!Area.validName(n) || Group.BUILDER.equals(n) || Group.MANAGER.equals(n)) { ProtectPlugin.lang(pp).send(sender, "bad-name"); return; }
        int args = switch (action) { case "create", "delete" -> 0; case "permission", "priority" -> 1; case "right" -> 2; default -> -1; };
        if (args < 0) { ProtectPlugin.lang(pp).send(sender, "public.usage"); return; }
        String typed = args == 0 ? a1 : args == 1 ? a2 : a3;
        String world = pp.publicWorld(sender, typed);
        if (world == null) return;
        Group g = pp.publicRegion(world).groups().get(n);
        if (!"create".equals(action) && g == null) { ProtectPlugin.lang(pp).send(sender, "unknown-group", pp.GROUP, n); return; }
        boolean ok = switch (action) {
            case "create" -> {
                if (g != null) { ProtectPlugin.lang(pp).send(sender, "group-exists", pp.GROUP, n); yield false; }
                yield pp.changePublic(sender, world, x -> x.withGroup(PublicRegion.newGroup(n)));
            }
            case "delete" -> pp.changePublic(sender, world, x -> x.withoutGroup(n));
            case "permission" -> {
                String node = a1 == null || a1.equals("default") ? PublicRegion.NODE + n : a1.equals("none") ? "" : a1;
                if (!node.isEmpty() && !node.matches("[A-Za-z0-9_.*-]{1,96}")) { ProtectPlugin.lang(pp).send(sender, "bad-node"); yield false; }
                yield pp.changePublic(sender, world, x -> x.withGroup(g.withPermission(node)));
            }
            case "priority" -> {
                Integer p = ProtectInputs.number(a1);
                if (p == null) { ProtectPlugin.lang(pp).send(sender, "not-a-number"); yield false; }
                yield pp.changePublic(sender, world, x -> x.withGroup(g.withPriority(p)));
            }
            default -> {
                Flag f = Flag.byKey(a1);
                FlagState s = "unset".equalsIgnoreCase(a2) ? FlagState.INHERIT : FlagState.parse(a2);
                if (f == null || s == null) { ProtectPlugin.lang(pp).send(sender, f == null ? "unknown-flag" : "bad-state", "flag", String.valueOf(a1)); yield false; }
                if (!PublicRegion.offered(f)) { ProtectPlugin.lang(pp).send(sender, "public.hidden-flag", "flag", f.key); yield false; }
                yield pp.changePublic(sender, world, x -> x.withGroup(g.withRight(f, s)));
            }
        };
        if (ok) ProtectPlugin.lang(pp).send(sender, "public.group-changed", pp.GROUP, n, "world", world, "node", PublicRegion.NODE + n);
    }

    /** "New group" of the public region's menu: the name is asked; the group starts with the node vystormprotect.public.NAME. */
    void askPublicGroupName(Player p, String world) {
        ProtectPlugin.core(pp).dialogs().prompt(pp.owner, p, ProtectPlugin.lang(pp).ref("menu.group-new"), ProtectPlugin.lang(pp).ref("prompt.group"), "", text -> {
            String n = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
            if (!Area.validName(n) || Group.BUILDER.equals(n) || Group.MANAGER.equals(n) || pp.publicRegion(world).groups().containsKey(n))
                ProtectPlugin.panels(pp).state().notice(p.getUniqueId(), ProtectPlugin.lang(pp).plain(p, Area.validName(n) ? "group-exists" : "bad-name", pp.GROUP, n));
            else pp.changePublic(p, world, x -> x.withGroup(PublicRegion.newGroup(n)));
            ProtectPlugin.panels(pp).open(p);
        }, () -> ProtectPlugin.panels(pp).open(p), viewer -> viewer.isOnline() && SetRights.may(viewer, SetRights.Edit.PUBLIC.node()));
    }

    /** A typed value for the public region's chest menu (a list entry, a group node): {@code apply} returns a problem or null. */
    void askPublic(Player p, String questionKey, String current, java.util.function.Function<String, String> apply) {
        ProtectPlugin.core(pp).dialogs().prompt(pp.owner, p, ProtectPlugin.lang(pp).ref("menu.public.title-short"), ProtectPlugin.lang(pp).ref(questionKey), current, text -> {
            String problem = apply.apply(text);
            if (problem != null) ProtectPlugin.panels(pp).state().notice(p.getUniqueId(), problem);
            ProtectPlugin.panels(pp).open(p);
        }, () -> ProtectPlugin.panels(pp).open(p), viewer -> viewer.isOnline() && SetRights.may(viewer, SetRights.Edit.PUBLIC.node()));
    }
}
