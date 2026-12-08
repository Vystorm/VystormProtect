package at.esoren.vystormprotect;

import Vystorm.vystorm_core.lang.Lang;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * What a player may CHANGE in an area (0.6.0): one permission node per flag, value, list and area edit. Who may open an
 * area at all is still {@link ProtectPanels#manager}; this class decides what he may change there. Every write goes
 * through {@link ProtectPlugin#commit}, which compares the areas before and after and asks {@link #check} for every
 * difference, so the screen, the chest menu, the prompts, the player picker and the console commands follow one rule.
 *
 * <p>How a node decides ({@link #may}):
 * <ol>
 *   <li>the console and other non-players may change everything;</li>
 *   <li>a node that is set for the player (granted or negated, also on a category it belongs to) decides, also for ops
 *       and admins;</li>
 *   <li>a node that is not set: its default. Ordinary settings default to true (what managers could change before
 *       0.6.0 stays allowed until it is negated); the admin-grade settings ({@link #ADMIN_GRADE}) default to op. Admins
 *       ({@code vystormprotect.admin}) who are not op are treated like ops here.</li>
 * </ol>
 * An op needs no grant: Bukkit gives ops every node that is not negated.
 */
final class SetRights {
    static final String FLAG = "vystormprotect.flag.set.", CATEGORY = "vystormprotect.flag.category.", VALUE = "vystormprotect.value.set.",
            LIST = "vystormprotect.list.set.", EDIT = "vystormprotect.area.edit.";
    static final String FLAG_ALL = FLAG + "all", VALUE_ALL = VALUE + "all", LIST_ALL = LIST + "all", EDIT_ALL = EDIT + "all";
    /** The admin-grade settings in one node (flags, values, lists and area edits). */
    static final String ADMIN_CATEGORY = CATEGORY + "admin";

    private SetRights() {}

    /** The parts of an area a manager can change besides flags, values and lists (what the menu offers him). */
    enum Edit {
        SHAPE("shape"), RADIUS("radius"), RADIUS_OVER_CAP("radius-over-cap"), HEIGHT("height"), CENTRE("centre"), WORLD("world"),
        YIELD("yield"), DIFFICULTY("difficulty"), PEOPLE("people"), GROUPS("groups"),
        /** 0.7.0: the public region of a world (its switch, flags, groups and lists); each flag also needs its own node. */
        PUBLIC("public");

        final String key;

        Edit(String key) { this.key = key; }

        String node() { return EDIT + key; }
    }

    static String node(Flag f) { return FLAG + f.key; }
    static String node(Rule r) { return VALUE + r.key; }
    static String node(ListRule r) { return LIST + r.key; }

    /**
     * The admin-grade settings: default op, one reason each. Everything else a manager could change before stays
     * default true. Changing this table changes plugin.yml and the README (RightsDocsTest).
     */
    static final Map<String, String> ADMIN_GRADE;
    static {
        Map<String, String> m = new LinkedHashMap<>();
        m.put(node(Flag.INVINCIBLE), "nobody inside can be hurt, a god mode for everyone in the area");
        m.put(node(Flag.KEEP_INVENTORY), "dying inside costs no items");
        m.put(node(Flag.KEEP_XP), "dying inside costs no levels");
        m.put(node(Flag.FLIGHT), "survival players can fly inside");
        m.put(node(Rule.GAME_MODE), "puts players inside into creative or spectator mode");
        for (Rule r : List.of(Rule.HEAL_AMOUNT, Rule.HEAL_EVERY, Rule.HEAL_MIN, Rule.HEAL_MAX)) m.put(node(r), "free healing (or damage) every few seconds");
        for (Rule r : List.of(Rule.FEED_AMOUNT, Rule.FEED_EVERY, Rule.FEED_MIN, Rule.FEED_MAX)) m.put(node(r), "free food (or hunger) every few seconds");
        m.put(node(Rule.TIME_LOCK), "sets the time of day every player inside sees");
        m.put(node(Rule.WEATHER_LOCK), "sets the weather every player inside sees");
        m.put(node(Rule.WALK_SPEED), "makes players inside faster or slower than the game allows");
        m.put(node(Rule.RESPAWN), "moves where players respawn, also into other worlds");
        m.put(node(Rule.ENTRY_TARGET), "teleports everyone who walks in, also into other worlds");
        m.put(node(ListRule.EFFECTS), "free potion effects for everyone inside (speed, regeneration, resistance ...)");
        m.put(node(ListRule.COMMANDS_BLOCKED), "takes commands away from players inside");
        m.put(node(ListRule.COMMANDS_ALLOWED), "leaves players inside only the listed commands");
        m.put(Edit.CENTRE.node(), "moves the protection onto other players' land");
        m.put(Edit.WORLD.node(), "moves the area into another world (needs centre too)");
        m.put(Edit.RADIUS_OVER_CAP.node(), "grows the area beyond limits.manager-max-radius (up to limits.max-radius)");
        m.put(Edit.PUBLIC.node(), "sets the rules of the whole world outside all areas (the public region) and switches them on or off");
        ADMIN_GRADE = Collections.unmodifiableMap(m);
    }

    static boolean adminGrade(String node) { return ADMIN_GRADE.containsKey(node); }

    /** One declared node: its default (true or op), its parent nodes and a description for plugin.yml. */
    record Node(String node, boolean adminGrade, String description) {
        String defaultValue() { return adminGrade ? "op" : "true"; }
    }

    /** Every leaf node, in table order: flags, values, lists, area edits. */
    static List<Node> leaves() {
        List<Node> out = new ArrayList<>();
        for (Flag f : Flag.values()) out.add(leaf(node(f), "Change the flag " + f.key + " in areas the player manages"));
        for (Rule r : Rule.values()) out.add(leaf(node(r), "Change the value " + r.key + " in areas the player manages"));
        for (ListRule r : ListRule.values()) out.add(leaf(node(r), "Change the list " + r.key + " in areas the player manages"));
        for (Edit e : Edit.values()) out.add(leaf(e.node(), EDIT_TEXT.get(e)));
        return out;
    }

    private static final Map<Edit, String> EDIT_TEXT = Map.ofEntries(
            Map.entry(Edit.SHAPE, "Change the shape (circle or square) of areas the player manages"),
            Map.entry(Edit.RADIUS, "Change the radius of areas the player manages, up to limits.manager-max-radius"),
            Map.entry(Edit.RADIUS_OVER_CAP, "Grow areas the player manages beyond limits.manager-max-radius"),
            Map.entry(Edit.HEIGHT, "Change the height range of areas the player manages"),
            Map.entry(Edit.CENTRE, "Move the centre of areas the player manages to where he stands"),
            Map.entry(Edit.WORLD, "Move areas the player manages into another world (with centre)"),
            Map.entry(Edit.YIELD, "Change whether areas the player manages leave plots to Estates"),
            Map.entry(Edit.DIFFICULTY, "Change the difficulty hint of areas the player manages"),
            Map.entry(Edit.PEOPLE, "Add and remove people (builders, managers) of areas the player manages, and their access time"),
            Map.entry(Edit.GROUPS, "Create, change and delete the own groups of areas the player manages, and attach global groups"),
            Map.entry(Edit.PUBLIC, "Change the public region of a world (outside all areas): its switch, flags, groups and lists; each flag also needs its flag node"));

    private static Node leaf(String node, String text) {
        boolean admin = adminGrade(node);
        return new Node(node, admin, admin ? text + " (admin-grade: " + ADMIN_GRADE.get(node) + ")" : text);
    }

    /** The parent nodes with their children, in table order (categories, the admin-grade group, the "all" nodes). */
    static Map<String, List<String>> parents() {
        Map<String, List<String>> out = new LinkedHashMap<>();
        for (Flag.Group g : Flag.Group.values()) {
            List<String> c = new ArrayList<>();
            for (Flag f : Flag.values()) if (f.group == g && !adminGrade(node(f))) c.add(node(f));
            out.put(CATEGORY + g.key(), c);
        }
        out.put(ADMIN_CATEGORY, List.copyOf(ADMIN_GRADE.keySet()));
        List<String> all = new ArrayList<>();
        for (Flag.Group g : Flag.Group.values()) all.add(CATEGORY + g.key());
        // the admin-grade flags on their own: the admin category also holds values, lists and area edits
        for (Flag f : Flag.values()) if (adminGrade(node(f))) all.add(node(f));
        out.put(FLAG_ALL, all);
        out.put(VALUE_ALL, java.util.Arrays.stream(Rule.values()).map(SetRights::node).toList());
        out.put(LIST_ALL, java.util.Arrays.stream(ListRule.values()).map(SetRights::node).toList());
        // 0.7.0: the public region is not part of "every area edit": who held area.edit.all in 0.6.0 gains no world-wide rule
        out.put(EDIT_ALL, java.util.Arrays.stream(Edit.values()).filter(e -> e != Edit.PUBLIC).map(Edit::node).toList());
        return out;
    }

    static String parentText(String parent) {
        if (parent.equals(ADMIN_CATEGORY)) return "Every admin-grade setting (flags, values, lists, centre, world, radius over the cap, the public region); default op";
        if (parent.equals(FLAG_ALL)) return "Every flag, including the admin-grade flags (all categories and the four admin-grade flags)";
        if (parent.equals(VALUE_ALL)) return "Every value, including the admin-grade values";
        if (parent.equals(LIST_ALL)) return "Every list, including the admin-grade lists";
        if (parent.equals(EDIT_ALL)) return "Every area edit, including centre, world and radius over the cap (not the public region)";
        return "Every flag of the menu group " + parent.substring(CATEGORY.length()) + " except the admin-grade ones";
    }

    /** True for a leaf that defaults to true (everything a manager may change unless it is negated). */
    static boolean defaultTrue(String node) {
        return node != null && !adminGrade(node) && LEAVES.contains(node);
    }

    private static final Set<String> LEAVES;
    static {
        Set<String> s = new LinkedHashSet<>();
        for (Node n : leaves()) s.add(n.node());
        LEAVES = Collections.unmodifiableSet(s);
    }

    // ---- the decision -----------------------------------------------------------------------------------------------

    /**
     * Whether the sender may change what the node stands for. A set node (granted or negated, directly or through a
     * parent it is a child of) decides for everyone; a node that is not set: its default, and admins are not limited.
     */
    static boolean may(CommandSender sender, String node) {
        sender = caller(sender);
        if (!(sender instanceof Player p)) return true;
        if (p.hasPermission(node)) return true;
        if (p.isPermissionSet(node)) return false;
        return p.hasPermission(ProtectPlugin.ADMIN);
    }

    /** The player behind {@code /execute as ...} (a proxied sender), else the sender itself. */
    static CommandSender caller(CommandSender sender) {
        return sender instanceof org.bukkit.command.ProxiedCommandSender p ? caller(p.getCaller()) : sender;
    }

    /** Why a change is refused: what it was, the node that refused it and, for a parent flag, the child that blocks it. */
    record Denial(Kind kind, String key, String node, String child, int cap) {
        static Denial adminOnly() { return new Denial(Kind.ADMIN, "", ProtectPlugin.ADMIN, null, 0); }
    }

    enum Kind { FLAG, VALUE, LIST, EDIT, ADMIN }

    /** One thing a change touches: the node it needs and the denial to report when the node refuses. */
    record Need(String node, Denial denial) {}

    /**
     * The first refused part of a set of changes, or null when the sender may make all of them. Areas made, removed or
     * renamed and every change of a global group are admin changes; the rights of a global group are flags too.
     */
    static Denial check(CommandSender sender, Map<String, Area> before, Map<String, Area> after, Map<String, Group> globalsBefore,
                        Map<String, Group> globalsAfter, int cap) {
        sender = caller(sender);
        if (!(sender instanceof Player)) return null;
        Set<String> names = new LinkedHashSet<>(before.keySet());
        names.addAll(after.keySet());
        for (String n : names) {
            Area b = before.get(n), a = after.get(n);
            if (b == null || a == null || !b.name().equals(a.name())) {
                if (!may(sender, ProtectPlugin.ADMIN)) return Denial.adminOnly();
                continue;
            }
            Denial d = check(sender, b, a, globalsAfter, cap);
            if (d != null) return d;
        }
        Set<String> groups = new LinkedHashSet<>(globalsBefore.keySet());
        groups.addAll(globalsAfter.keySet());
        for (String g : groups) {
            Group gb = globalsBefore.get(g), ga = globalsAfter.get(g);
            if (Objects.equals(gb, ga)) continue;
            if (!may(sender, ProtectPlugin.ADMIN)) return Denial.adminOnly();
            List<Need> needs = new ArrayList<>();
            flags(needs, gb == null ? Map.of() : gb.rights(), ga == null ? Map.of() : ga.rights());
            Denial d = first(sender, needs);
            if (d != null) return d;
        }
        return null;
    }

    /**
     * The first refused part of a change of the public regions (0.7.0), or null. Every change needs
     * {@code vystormprotect.area.edit.public} (default op: admin-grade, the region acts on the whole world); on top every
     * flag it changes needs its flag node (also through a group's rights or a group's new node) and every list its list
     * node, exactly as in an area. A group node outside this plugin's families needs the admin node.
     */
    static Denial checkPublic(CommandSender sender, Map<String, PublicRegion> before, Map<String, PublicRegion> after) {
        sender = caller(sender);
        if (!(sender instanceof Player)) return null;
        Set<String> worlds = new LinkedHashSet<>(before.keySet());
        worlds.addAll(after.keySet());
        for (String w : worlds) {
            PublicRegion b = before.getOrDefault(w, PublicRegion.empty(w)), a = after.getOrDefault(w, PublicRegion.empty(w));
            if (b.equals(a)) continue;
            Denial d = first(sender, publicNeeds(b, a));
            if (d != null) return d;
            for (Group g : a.groups().values()) {
                Group was = b.groups().get(g.name());
                if ((was == null || !was.permission().equals(g.permission())) && !g.permission().isEmpty()
                        && !g.permission().startsWith(PublicRegion.NODE) && !g.permission().startsWith("vystormprotect.group.")
                        && !may(sender, ProtectPlugin.ADMIN)) return Denial.adminOnly();
            }
        }
        return null;
    }

    /** Every node one change of a public region needs: the public edit first, then flags, groups and lists. */
    static List<Need> publicNeeds(PublicRegion b, PublicRegion a) {
        List<Need> out = new ArrayList<>();
        if (b.equals(a)) return out;
        edit(out, Edit.PUBLIC, 0);
        // switching on makes everything set act at once: as if all of it were set now
        if (!b.active() && a.active()) {
            flags(out, Map.of(), a.flags());
            for (Group g : a.groups().values()) flags(out, Map.of(), g.rights());
            for (ListRule r : a.lists().keySet()) out.add(new Need(node(r), new Denial(Kind.LIST, r.key, node(r), null, 0)));
        }
        flags(out, b.flags(), a.flags());
        Set<String> names = new LinkedHashSet<>(b.groups().keySet());
        names.addAll(a.groups().keySet());
        for (String n : names) {
            Group gb = b.groups().get(n), ga = a.groups().get(n);
            if (Objects.equals(gb, ga)) continue;
            flags(out, gb == null ? Map.of() : gb.rights(), ga == null ? Map.of() : ga.rights());
            // a new node brings the group's rights to other players: as if its rights were set now
            if (gb != null && ga != null && !gb.permission().equals(ga.permission())) flags(out, Map.of(), ga.rights());
        }
        for (ListRule r : ListRule.values()) if (!b.list(r).equals(a.list(r))) out.add(new Need(node(r), new Denial(Kind.LIST, r.key, node(r), null, 0)));
        return out;
    }

    /** The lock of the public region for the viewer (the public edit node), or null. */
    static Denial publicLock(CommandSender viewer) { return editLock(viewer, Edit.PUBLIC); }

    /** The first refused part of one area's change, or null. */
    static Denial check(CommandSender sender, Area before, Area after, Map<String, Group> globals, int cap) {
        sender = caller(sender);
        if (!(sender instanceof Player) || before.equals(after)) return null;
        Denial d = first(sender, needs(before, after, globals, cap));
        if (d != null) return d;
        // a group's permission node decides who is in it: a player sets only nodes of this plugin's group family
        for (Group g : after.groups()) {
            Group was = before.group(g.name());
            if ((was == null || !was.permission().equals(g.permission())) && !g.permission().isEmpty() && !g.permission().startsWith("vystormprotect.group.")
                    && !may(sender, ProtectPlugin.ADMIN)) return Denial.adminOnly();
        }
        return null;
    }

    private static Denial first(CommandSender sender, List<Need> needs) {
        for (Need n : needs) if (n.node() == null || !may(sender, n.node())) return n.denial();
        return null;
    }

    /**
     * Every node one change of an area needs. Nothing is left out: a difference this method does not know (a future
     * field) needs the admin node, so a new write can never pass without a check.
     */
    static List<Need> needs(Area b, Area a, Map<String, Group> globals, int cap) {
        List<Need> out = new ArrayList<>();
        if (b.equals(a)) return out;
        if (!b.world().equals(a.world())) { edit(out, Edit.WORLD, 0); edit(out, Edit.CENTRE, 0); }
        else if (b.x() != a.x() || b.z() != a.z()) edit(out, Edit.CENTRE, 0);
        if (b.radius() != a.radius()) {
            edit(out, Edit.RADIUS, 0);
            // the player's radius limit ({@link Limits#radiusCap}: a limit node, the config cap, or none): a fixed number,
            // so the need has no node of its own and always refuses (a limit node set for an op decides for him too)
            if (cap > 0 && a.radius() > cap && a.radius() > b.radius())
                out.add(new Need(null, new Denial(Kind.EDIT, Edit.RADIUS_OVER_CAP.key, Limits.RADIUS + "<n>", null, cap)));
        }
        if (b.shape() != a.shape()) edit(out, Edit.SHAPE, 0);
        if (b.heightLimited() != a.heightLimited() || b.minY() != a.minY() || b.maxY() != a.maxY()) edit(out, Edit.HEIGHT, 0);
        if (!b.kind().equals(a.kind()) || b.priority() != a.priority()) out.add(new Need(ProtectPlugin.ADMIN, Denial.adminOnly()));
        if (!b.yieldTo().equals(a.yieldTo())) edit(out, Edit.YIELD, 0);
        if (!b.difficulty().equals(a.difficulty())) edit(out, Edit.DIFFICULTY, 0);
        // flags of every rule set: everyone, members, non-members, single players, own groups
        flags(out, b.flags(), a.flags());
        flags(out, b.extra().members(), a.extra().members());
        flags(out, b.extra().nonMembers(), a.extra().nonMembers());
        Set<java.util.UUID> players = new LinkedHashSet<>(b.extra().players().keySet());
        players.addAll(a.extra().players().keySet());
        for (java.util.UUID id : players) {
            Area.PlayerEntry eb = b.extra().players().get(id), ea = a.extra().players().get(id);
            flags(out, eb == null ? Map.of() : eb.flags(), ea == null ? Map.of() : ea.flags());
        }
        Set<String> own = new LinkedHashSet<>();
        for (Group g : b.groups()) own.add(g.name());
        for (Group g : a.groups()) own.add(g.name());
        for (String name : own) {
            Group gb = b.group(name), ga = a.group(name);
            if (Objects.equals(gb, ga)) continue;
            flags(out, gb == null ? Map.of() : gb.rights(), ga == null ? Map.of() : ga.rights());
            boolean builtIn = Group.BUILDER.equals(name) || Group.MANAGER.equals(name);
            if (gb == null || ga == null || gb.priority() != ga.priority() || !gb.permission().equals(ga.permission()) || gb.manage() != ga.manage())
                edit(out, Edit.GROUPS, 0);
            if (gb != null && ga != null && (!gb.players().equals(ga.players()) || !gb.until().equals(ga.until()))) {
                edit(out, builtIn ? Edit.PEOPLE : Edit.GROUPS, 0);
                if (ga.manage()) edit(out, Edit.PEOPLE, 0);
            }
            // a new node or the menu right brings the group's rights to other players: as if its rights were set now
            if (gb != null && ga != null && (!gb.permission().equals(ga.permission()) || gb.manage() != ga.manage())) {
                edit(out, Edit.PEOPLE, 0);
                flags(out, Map.of(), ga.rights());
            }
        }
        // attaching a global group brings its rights into the area: they count as flags set here
        if (!b.extra().attached().equals(a.extra().attached())) {
            edit(out, Edit.GROUPS, 0);
            Map<String, Group> g = globals == null ? Map.of() : globals;
            for (String name : b.extra().attached()) if (!a.extra().attached().contains(name) && g.containsKey(name)) flags(out, g.get(name).rights(), Map.of());
            for (String name : a.extra().attached()) if (!b.extra().attached().contains(name) && g.containsKey(name)) flags(out, Map.of(), g.get(name).rights());
        }
        for (Rule r : Rule.values()) if (!b.value(r).equals(a.value(r))) out.add(new Need(node(r), new Denial(Kind.VALUE, r.key, node(r), null, 0)));
        for (ListRule r : ListRule.values()) if (!b.list(r).equals(a.list(r))) out.add(new Need(node(r), new Denial(Kind.LIST, r.key, node(r), null, 0)));
        if (out.isEmpty()) out.add(new Need(ProtectPlugin.ADMIN, Denial.adminOnly()));
        return out;
    }

    private static void edit(List<Need> out, Edit e, int cap) {
        for (Need n : out) if (e.node().equals(n.node())) return;
        out.add(new Need(e.node(), new Denial(Kind.EDIT, e.key, e.node(), null, cap)));
    }

    /**
     * The flags one rule set changes: a flag whose own state changes, and a child that follows a changed parent (its
     * state changes with it, so the parent may only be set when the child may be set too). Direct changes come first.
     */
    static void flags(List<Need> out, Map<Flag, FlagState> before, Map<Flag, FlagState> after) {
        FlagState[] tb = Flag.table(before), ta = Flag.table(after);
        List<Need> followers = new ArrayList<>();
        for (Flag f : Flag.values()) {
            FlagState ob = before.getOrDefault(f, FlagState.INHERIT), oa = after.getOrDefault(f, FlagState.INHERIT);
            if (ob != oa) out.add(new Need(node(f), new Denial(Kind.FLAG, f.key, node(f), null, 0)));
            else if (tb[f.ordinal()] != ta[f.ordinal()]) {
                Flag changed = f.parent();
                while (changed != null && before.getOrDefault(changed, FlagState.INHERIT) == after.getOrDefault(changed, FlagState.INHERIT)) changed = changed.parent();
                followers.add(new Need(node(f), new Denial(Kind.FLAG, changed == null ? f.key : changed.key, node(f), f.key, 0)));
            }
        }
        out.addAll(followers);
    }

    // ---- the menu ---------------------------------------------------------------------------------------------------

    /**
     * The flag that stops the viewer from changing {@code f} in this rule set: {@code f} itself, or a child (or its
     * child) that is not set here and so would change with it. Null when the row may be changed.
     */
    static Flag blocker(CommandSender viewer, Flag f, Map<Flag, FlagState> set) {
        if (!may(viewer, node(f))) return f;
        return childBlocker(viewer, f, set);
    }

    private static Flag childBlocker(CommandSender viewer, Flag f, Map<Flag, FlagState> set) {
        for (Flag c : f.children()) {
            if (set.getOrDefault(c, FlagState.INHERIT) != FlagState.INHERIT) continue;
            if (!may(viewer, node(c))) return c;
            Flag deeper = childBlocker(viewer, c, set);
            if (deeper != null) return deeper;
        }
        return null;
    }

    /** The lock of a flag row as a denial, or null. */
    static Denial flagLock(CommandSender viewer, Flag f, Map<Flag, FlagState> set) {
        Flag b = blocker(viewer, f, set);
        if (b == null) return null;
        return new Denial(Kind.FLAG, f.key, node(b), b == f ? null : b.key, 0);
    }

    static Denial valueLock(CommandSender viewer, Rule r) { return may(viewer, node(r)) ? null : new Denial(Kind.VALUE, r.key, node(r), null, 0); }

    static Denial listLock(CommandSender viewer, ListRule r) { return may(viewer, node(r)) ? null : new Denial(Kind.LIST, r.key, node(r), null, 0); }

    static Denial editLock(CommandSender viewer, Edit e) { return may(viewer, e.node()) ? null : new Denial(Kind.EDIT, e.key, e.node(), null, 0); }

    /** The largest radius the viewer may give this area: {@code cap} ({@link Limits#radiusCap}, 0 = none) or the limit, never below the radius it has. */
    static int radiusMax(Area a, int maxRadius, int cap) {
        if (cap <= 0 || cap >= maxRadius) return maxRadius;
        return Math.min(maxRadius, Math.max(cap, a == null ? 0 : a.radius()));
    }

    // ---- texts ------------------------------------------------------------------------------------------------------

    /** The reason in the reader's language (one line, without the node). */
    static String reason(Lang lang, CommandSender reader, Denial d) {
        return switch (d.kind()) {
            case FLAG -> d.child() == null ? lang.plain(reader, "rights.flag", "flag", lang.plain(reader, "flag." + d.key()))
                    : lang.plain(reader, "rights.flag-child", "flag", lang.plain(reader, "flag." + d.key()), "child", lang.plain(reader, "flag." + d.child()));
            case VALUE -> lang.plain(reader, "rights.value", "rule", lang.plain(reader, "rule." + d.key()));
            case LIST -> lang.plain(reader, "rights.list", "list", lang.plain(reader, "list." + d.key()));
            case EDIT -> d.cap() > 0 ? lang.plain(reader, "rights.radius-cap", "max", d.cap())
                    : lang.plain(reader, "rights.edit", "what", lang.plain(reader, "rights.what." + d.key()));
            case ADMIN -> lang.plain(reader, "no-permission");
        };
    }

    /** The node line admins see under a lock ("Permission: ..."), null for everyone else. */
    static String nodeLine(Lang lang, CommandSender reader, Denial d) {
        if (d.kind() == Kind.ADMIN || reader instanceof Player p && !p.hasPermission(ProtectPlugin.ADMIN) && !p.isOp()) return null;
        return lang.plain(reader, "rights.node", "node", d.node());
    }

    /** The tooltip of a locked control: the description, the reason and (for admins) the node. */
    static Object[] tooltip(Lang lang, CommandSender reader, Object description, Denial d) {
        List<Object> lines = new ArrayList<>();
        if (description != null) lines.add(description);
        lines.add(reason(lang, reader, d));
        String node = nodeLine(lang, reader, d);
        if (node != null) lines.add(node);
        return lines.toArray();
    }

    /** Tells the sender why a change was refused (chat), with the node for admins. */
    static void tell(Lang lang, CommandSender sender, Denial d) {
        lang.send(sender, "rights.refused", "reason", reason(lang, sender, d));
        String node = nodeLine(lang, sender, d);
        if (node != null) lang.send(sender, "rights.refused-node", "node", d.node());
    }
}
