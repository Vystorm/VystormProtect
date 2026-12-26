package at.esoren.vystormprotect;

import Vystorm.vystorm_core.config.YamlFilesInterface;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.UUID;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * {@code areas.yml}: a versioned list of areas, written atomically through Core. Before every write the file on disk is
 * checked strictly: a file that does not parse, carries a newer version, had entries that could not be read, or was
 * changed by hand since it was last read is never overwritten; the write is refused with a reason instead.
 */
final class AreaStore {
    static final int VERSION = 4;
    /**
     * 0.7.0: a file that holds a {@code public} section is written as version 5, so Protect 0.6.0 and older (which would
     * drop the public regions on their next write) refuse to overwrite it. A file without public regions stays version 4,
     * byte for byte the file 0.6.0 writes.
     */
    static final int PUBLIC_VERSION = 5;

    /** A refused write; the message says why (for the admin). */
    static final class Refused extends IOException {
        Refused(String reason) { super(reason); }
    }

    /** What a load found: the areas that could be read and the problems (empty when the file is fine). */
    record Loaded(List<Area> areas, List<String> problems, Map<String, Group> groups, Map<String, PublicRegion> publics) {
        Loaded(List<Area> areas, List<String> problems) { this(areas, problems, Map.of(), Map.of()); }
        Loaded(List<Area> areas, List<String> problems, Map<String, Group> groups) { this(areas, problems, groups, Map.of()); }
    }

    private final Path file;
    @FunctionalInterface
    interface Writer { void write(Path file, byte[] bytes) throws IOException; }

    private final Writer files;
    /** Bytes of the file as last read or written (null: no file yet); a different file on disk was edited by hand. */
    private byte[] known;
    /** Why writes are refused until the next successful load, or null. */
    private String blocked;
    /** Version of the file as last read (0: no file); an older one is copied to {@link #backup()} before the first write. */
    private int readVersion;

    /** Core's YAML part ({@code api.data().yaml()}): names the position of a YAML error. */
    private final YamlFilesInterface yaml;

    AreaStore(Path file, Writer files, YamlFilesInterface yaml) {
        this.file = file;
        this.files = files;
        this.yaml = yaml;
    }

    Path file() { return file; }
    /** Where the file of an older version is kept before the first write in the new format. */
    Path backup() { return file.resolveSibling(file.getFileName() + ".before-v" + VERSION); }
    String blocked() { return blocked; }

    Loaded load() {
        blocked = null;
        readVersion = 0;
        if (Files.notExists(file)) { known = null; return new Loaded(List.of(), List.of()); }
        byte[] bytes;
        try { bytes = Files.readAllBytes(file); }
        catch (IOException unreadable) { blocked = "areas.yml cannot be read: " + unreadable.getMessage(); return new Loaded(List.of(), List.of(blocked)); }
        known = bytes;
        YamlConfiguration yaml = new YamlConfiguration();
        String text = new String(bytes, StandardCharsets.UTF_8);
        try { yaml.loadFromString(text); }
        catch (InvalidConfigurationException invalid) {
            String problem = this.yaml.problemInText(text);
            blocked = "areas.yml has a YAML error at " + (problem != null ? problem : invalid.getMessage());
            return new Loaded(List.of(), List.of(blocked));
        }
        List<String> problems = new ArrayList<>();
        if (yaml.contains("version") && (!yaml.isInt("version") || yaml.getInt("version") < 1)) problems.add("areas.yml version must be a positive integer");
        for (String root : List.of("groups", "areas", "public")) if (yaml.contains(root) && !yaml.isConfigurationSection(root))
            problems.add(root + " must be a section");
        int version = yaml.getInt("version", 1);
        readVersion = version;
        if (version > PUBLIC_VERSION) problems.add("areas.yml has version " + version + ", this plugin writes version " + PUBLIC_VERSION + " (written by a newer Vystorm Protect)");
        Map<String, Group> groups = groups(yaml.getConfigurationSection("groups"), "groups", problems, version);
        List<Area> areas = read(yaml, problems, version);
        Map<String, PublicRegion> publics = publics(yaml.getConfigurationSection("public"), problems);
        if (!problems.isEmpty()) blocked = String.join("; ", problems);
        return new Loaded(areas, problems, groups, publics);
    }

    // ---- the public regions (0.7.0) -------------------------------------------------------------------------------

    /** The key of a world under {@code public}: its name, or {@code w-<hex>} for a name YAML paths cannot hold. */
    static String worldKey(String world) {
        if (world.matches("[A-Za-z0-9_-]{1,64}")) return world;
        StringBuilder b = new StringBuilder("w-");
        for (byte x : world.getBytes(StandardCharsets.UTF_8)) b.append(String.format("%02x", x & 0xff));
        return b.toString();
    }

    /**
     * {@code public.<world>: {world, active, flags, groups, lists}}. A flag that needs a border, a list that is not
     * offered world-wide, or a group with players is a problem (named, writes refused) like any wrong entry.
     */
    static Map<String, PublicRegion> publics(ConfigurationSection all, List<String> problems) {
        Map<String, PublicRegion> out = new LinkedHashMap<>();
        if (all == null) return out;
        for (String key : all.getKeys(false)) {
            String where = "public." + key;
            ConfigurationSection s = all.getConfigurationSection(key);
            if (s == null) { problems.add(where + " is not a section"); continue; }
            String world = s.getString("world", key);
            if (world == null || world.isBlank()) { problems.add(where + ".world is missing"); continue; }
            if (s.contains("active") && !s.isBoolean("active")) { problems.add(where + ".active must be true or false"); continue; }
            int before = problems.size();
            Map<Flag, FlagState> flags = flags(s.getConfigurationSection("flags"), where + ".flags", problems);
            if (flags != null) for (Flag f : flags.keySet()) if (!PublicRegion.offered(f)) problems.add(where + ".flags." + f.key + " needs a border and cannot be set for the public region");
            Map<String, Group> groups = groups(s.getConfigurationSection("groups"), where + ".groups", problems, VERSION);
            for (Group g : groups.values()) {
                if (!g.players().isEmpty()) problems.add(where + ".groups." + g.name() + " lists players: groups of the public region work by permission only");
                if (g.manage()) problems.add(where + ".groups." + g.name() + ".manage: the public region has no managers");
                for (Flag f : g.rights().keySet()) if (!PublicRegion.offered(f)) problems.add(where + ".groups." + g.name() + ".rights." + f.key + " needs a border");
            }
            Map<ListRule, ListRule.Value> lists = lists(s.getConfigurationSection("lists"), where, problems);
            for (ListRule r : lists.keySet()) if (!PublicRegion.offered(r)) problems.add(where + ".lists." + r.key + " is not offered for the public region");
            if (problems.size() > before || flags == null) continue;
            out.put(world, new PublicRegion(world, s.getBoolean("active", false), flags, groups, lists));
        }
        return out;
    }

    private static void writePublics(YamlConfiguration yaml, Collection<PublicRegion> publics) {
        List<PublicRegion> sorted = new ArrayList<>(publics);
        sorted.sort(java.util.Comparator.comparing(PublicRegion::world));
        for (PublicRegion r : sorted) {
            String p = "public." + worldKey(r.world()) + ".";
            yaml.set(p + "world", r.world());
            yaml.set(p + "active", r.active());
            yaml.createSection(p + "flags");
            flags(yaml, p + "flags", r.flags());
            for (Group g : r.groups().values()) {
                yaml.set(p + "groups." + g.name() + ".priority", g.priority());
                yaml.set(p + "groups." + g.name() + ".permission", g.permission());
                yaml.createSection(p + "groups." + g.name() + ".rights");
                flags(yaml, p + "groups." + g.name() + ".rights", g.rights());
            }
            writeLists(yaml, p, r.lists());
        }
    }

    static List<Area> read(YamlConfiguration yaml, List<String> problems) { return read(yaml, problems, VERSION); }

    static List<Area> read(YamlConfiguration yaml, List<String> problems, int version) {
        List<Area> out = new ArrayList<>();
        ConfigurationSection all = yaml.getConfigurationSection("areas");
        if (all == null) return out;
        for (String name : all.getKeys(false)) {
            ConfigurationSection s = all.getConfigurationSection(name);
            String where = "areas." + name;
            if (s == null) { problems.add(where + " is not a section"); continue; }
            if (!Area.validName(name)) { problems.add(where + ": names use a-z, 0-9, _ and - (at most 32)"); continue; }
            String world = s.getString("world");
            Shape shape = Shape.parse(s.getString("shape", "circle"));
            String kind = s.getString("kind", "safe");
            if (world == null || world.isBlank()) { problems.add(where + ".world is missing"); continue; }
            if (shape == null) { problems.add(where + ".shape must be circle or square"); continue; }
            if (!Area.KINDS.contains(kind)) { problems.add(where + ".kind must be spawn or safe"); continue; }
            if (!s.isInt("x") || !s.isInt("z") || !s.isInt("radius")) { problems.add(where + " needs whole numbers x, z and radius"); continue; }
            int radius = s.getInt("radius");
            if (radius < 0 || radius > Area.MAX_RADIUS) { problems.add(where + ".radius must be 0 to " + Area.MAX_RADIUS); continue; }
            Map<Flag, FlagState> flags = new EnumMap<>(Flag.class);
            ConfigurationSection fs = s.getConfigurationSection("flags");
            if (s.contains("flags") && fs == null) { problems.add(where + ".flags must be a section"); continue; }
            boolean bad = false;
            if (fs != null) for (String key : fs.getKeys(false)) {
                Flag flag = Flag.byKey(key);
                FlagState state = FlagState.parse(fs.getString(key));
                if (flag == null) { problems.add(where + ".flags." + key + " is not a known flag"); bad = true; continue; }
                if (state == null) { problems.add(where + ".flags." + key + " must be allow, deny or inherit"); bad = true; continue; }
                flags.put(flag, state);
            }
            if (bad) continue;
            Area a = Area.create(name, world, shape, s.getInt("x"), s.getInt("z"), radius, kind, flags);
            if (s.contains("min-y") || s.contains("max-y")) {
                if (!s.isInt("min-y") || !s.isInt("max-y")) { problems.add(where + " needs both min-y and max-y as whole numbers"); continue; }
                a = a.withHeight(s.getInt("min-y"), s.getInt("max-y"));
            }
            if (s.contains("priority")) a = a.withPriority(s.getInt("priority", a.priority()));
            if (s.contains("yield-to")) a = a.withYieldTo(s.getStringList("yield-to").stream().map(String::trim).filter(k -> !k.isEmpty()).toList());
            a = a.withDifficulty(s.getString("difficulty", ""));
            Map<UUID, Member> members = members(s.getConfigurationSection("members"), where, problems);
            if (members == null) continue;
            int before = problems.size();
            Area.Extra extra = extra(s, where, problems, version);
            if (problems.size() > before) continue;
            a = a.withExtra(extra).withMembers(members);
            // 0.6.0: the creation number (older wins at equal priority); files without it are numbered once at load
            if (s.isInt("created")) a = a.withCreated(s.getInt("created"));
            out.add(a);
        }
        return out;
    }

    /** The people of an area (version 2): {@code members.<uuid>: {name, role}}; null when an entry is wrong. */
    static Map<UUID, Member> members(ConfigurationSection section, String where, List<String> problems) {
        Map<UUID, Member> out = new LinkedHashMap<>();
        if (section == null) return out;
        boolean bad = false;
        for (String key : section.getKeys(false)) {
            UUID id;
            try { id = UUID.fromString(key); }
            catch (IllegalArgumentException no) { problems.add(where + ".members." + key + " is not a player UUID"); bad = true; continue; }
            ConfigurationSection m = section.getConfigurationSection(key);
            Member.Role role = m == null ? null : Member.Role.parse(m.getString("role", "builder"));
            if (role == null) { problems.add(where + ".members." + key + " needs name and role builder or manager"); bad = true; continue; }
            out.put(id, new Member(id, m.getString("name", ""), role));
        }
        if (out.size() > Area.MAX_MEMBERS) { problems.add(where + " has more than " + Area.MAX_MEMBERS + " members"); bad = true; }
        return bad ? null : out;
    }

    /** Flags under a section ({@code key: allow|deny}); null after a wrong entry. */
    static Map<Flag, FlagState> flags(ConfigurationSection fs, String where, List<String> problems) {
        Map<Flag, FlagState> flags = new EnumMap<>(Flag.class);
        if (fs == null) return flags;
        boolean bad = false;
        for (String key : fs.getKeys(false)) {
            Flag flag = Flag.byKey(key);
            FlagState state = FlagState.parse(fs.getString(key));
            if (flag == null) { problems.add(where + "." + key + " is not a known flag"); bad = true; continue; }
            if (state == null) { problems.add(where + "." + key + " must be allow, deny or inherit"); bad = true; continue; }
            flags.put(flag, state);
        }
        return bad ? null : flags;
    }

    /** {@code <uuid>: name}, or (version 4) {@code <uuid>: {name, until}} for a place that ends; ends go into {@code until}. */
    static Map<UUID, String> players(ConfigurationSection ps, String where, List<String> problems, Map<UUID, Long> until) {
        Map<UUID, String> out = new LinkedHashMap<>();
        if (ps == null) return out;
        for (String key : ps.getKeys(false)) {
            UUID id;
            try { id = UUID.fromString(key); }
            catch (IllegalArgumentException no) { problems.add(where + "." + key + " is not a player UUID"); return null; }
            ConfigurationSection entry = ps.getConfigurationSection(key);
            if (entry == null) { out.put(id, ps.getString(key, "")); continue; }
            out.put(id, entry.getString("name", ""));
            if (entry.contains("until")) {
                if (!entry.isLong("until") && !entry.isInt("until")) { problems.add(where + "." + key + ".until must be a time in epoch seconds"); return null; }
                until.put(id, entry.getLong("until"));
            }
        }
        return out;
    }

    static Group group(ConfigurationSection g, String name, String where, List<String> problems) { return group(g, name, where, problems, VERSION); }

    /**
     * One group. A file older than version 4 has no rights for the flags of 0.4.0: a group that allows every player
     * flag of 0.3.0 (the builder preset) also gets the new player flags allowed, so builders keep building.
     */
    static Group group(ConfigurationSection g, String name, String where, List<String> problems, int version) {
        if (g == null) { problems.add(where + " is not a section"); return null; }
        if (!Area.validName(name)) { problems.add(where + ": group names use a-z, 0-9, _ and - (at most 32)"); return null; }
        Map<Flag, FlagState> rights = flags(g.getConfigurationSection("rights"), where + ".rights", problems);
        Map<UUID, Long> until = new LinkedHashMap<>();
        Map<UUID, String> players = players(g.getConfigurationSection("players"), where + ".players", problems, until);
        if (rights == null || players == null) return null;
        if (players.size() > Group.MAX_PLAYERS) { problems.add(where + " has more than " + Group.MAX_PLAYERS + " players"); return null; }
        if (version < 4) rights = upgradeRights(rights);
        return new Group(name, g.getInt("priority", 0), g.getString("permission", ""), players, rights, g.getBoolean("manage", false), until);
    }

    /** See {@link #group(ConfigurationSection, String, String, List, int)}. */
    static Map<Flag, FlagState> upgradeRights(Map<Flag, FlagState> rights) {
        for (Flag f : Flag.values()) if (f.player && f.since < 4 && rights.get(f) != FlagState.ALLOW) return rights;
        Map<Flag, FlagState> next = new EnumMap<>(Flag.class);
        next.putAll(rights);
        for (Flag f : Flag.values()) if (f.player && f.since >= 4) next.putIfAbsent(f, FlagState.ALLOW);
        return next;
    }

    static Map<String, Group> groups(ConfigurationSection all, String where, List<String> problems) { return groups(all, where, problems, VERSION); }

    static Map<String, Group> groups(ConfigurationSection all, String where, List<String> problems, int version) {
        Map<String, Group> out = new LinkedHashMap<>();
        if (all == null) return out;
        for (String name : all.getKeys(false)) {
            Group g = group(all.getConfigurationSection(name), name, where + "." + name, problems, version);
            if (g != null) out.put(name, g);
        }
        return out;
    }

    /** Groups, attached global groups, subjects, player entries, value and list flags of one area (version 3). */
    static Area.Extra extra(ConfigurationSection s, String where, List<String> problems) { return extra(s, where, problems, VERSION); }

    static Area.Extra extra(ConfigurationSection s, String where, List<String> problems, int version) {
        Map<String, Group> groups = groups(s.getConfigurationSection("groups"), where + ".groups", problems, version);
        List<String> attached = s.getStringList("attach").stream().map(String::trim).filter(Area::validName).toList();
        ConfigurationSection subjects = s.getConfigurationSection("subjects");
        Map<Flag, FlagState> members = subjects == null ? Map.of() : flags(subjects.getConfigurationSection(Subject.MEMBERS), where + ".subjects.members", problems);
        Map<Flag, FlagState> nonMembers = subjects == null ? Map.of() : flags(subjects.getConfigurationSection(Subject.NON_MEMBERS), where + ".subjects.non-members", problems);
        Map<UUID, Area.PlayerEntry> players = new LinkedHashMap<>();
        ConfigurationSection ps = s.getConfigurationSection("players");
        if (ps != null) for (String key : ps.getKeys(false)) {
            UUID id;
            try { id = UUID.fromString(key); } catch (IllegalArgumentException no) { problems.add(where + ".players." + key + " is not a player UUID"); continue; }
            ConfigurationSection e = ps.getConfigurationSection(key);
            Map<Flag, FlagState> f = e == null ? null : flags(e.getConfigurationSection("flags"), where + ".players." + key + ".flags", problems);
            if (f != null) players.put(id, new Area.PlayerEntry(e.getString("name", ""), f));
        }
        Map<Rule, String> values = new EnumMap<>(Rule.class);
        ConfigurationSection vs = s.getConfigurationSection("values");
        if (vs != null) for (String key : vs.getKeys(false)) {
            Rule r = Rule.byKey(key);
            if (r == null) { problems.add(where + ".values." + key + " is not a known value flag"); continue; }
            String v = r.normalise(vs.getString(key, ""));
            if (v == null) { problems.add(where + ".values." + key + " must be " + r.problem()); continue; }
            values.put(r, v);
        }
        Map<ListRule, ListRule.Value> lists = lists(s.getConfigurationSection("lists"), where, problems);
        if (members == null || nonMembers == null) return Area.Extra.NONE;
        return new Area.Extra(groups, attached, members, nonMembers, players, values, lists);
    }

    /** List flags under {@code lists} ({@code <list>: {mode, items}}); wrong entries are named in {@code problems}. */
    static Map<ListRule, ListRule.Value> lists(ConfigurationSection ls, String where, List<String> problems) {
        Map<ListRule, ListRule.Value> lists = new EnumMap<>(ListRule.class);
        if (ls != null) for (String key : ls.getKeys(false)) {
            ListRule r = ListRule.byKey(key);
            ConfigurationSection l = ls.getConfigurationSection(key);
            if (r == null || l == null) { problems.add(where + ".lists." + key + " is not a known list"); continue; }
            List<String> items = new ArrayList<>();
            for (String item : l.getStringList("items")) {
                String n = r.normalise(item);
                if (n == null) { problems.add(where + ".lists." + key + ": " + item + " is not a valid entry"); continue; }
                items.add(n);
            }
            long excess = items.stream().distinct().count() - ListRule.MAX_ITEMS;
            if (excess > 0) { problems.add(where + ".lists." + key + " exceeds the limit by " + excess); continue; }
            String mode = l.getString("mode", "deny");
            if (!mode.equals("allow") && !mode.equals("deny")) { problems.add(where + ".lists." + key + ".mode must be allow or deny"); continue; }
            lists.put(r, new ListRule.Value(r.moded && mode.equals("allow"), items));
        }
        return lists;
    }

    private static void writeLists(YamlConfiguration yaml, String p, Map<ListRule, ListRule.Value> lists) {
        lists.forEach((r, v) -> {
            if (r.moded) yaml.set(p + "lists." + r.key + ".mode", v.allow() ? "allow" : "deny");
            yaml.set(p + "lists." + r.key + ".items", v.items());
        });
    }

    private static void flags(YamlConfiguration yaml, String path, Map<Flag, FlagState> flags) {
        for (Flag f : Flag.values()) {
            FlagState s = flags.getOrDefault(f, FlagState.INHERIT);
            if (s != FlagState.INHERIT) yaml.set(path + "." + f.key, s.key());
        }
    }

    private static void group(YamlConfiguration yaml, String path, Group g) {
        yaml.set(path + ".priority", g.priority());
        yaml.set(path + ".permission", g.permission());
        if (g.manage()) yaml.set(path + ".manage", true);
        yaml.createSection(path + ".players");
        g.players().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
            long until = g.until(e.getKey());
            if (until == 0) { yaml.set(path + ".players." + e.getKey(), e.getValue()); return; }
            yaml.set(path + ".players." + e.getKey() + ".name", e.getValue());
            yaml.set(path + ".players." + e.getKey() + ".until", until);
        });
        yaml.createSection(path + ".rights");
        flags(yaml, path + ".rights", g.rights());
    }

    static YamlConfiguration write(Collection<Area> areas) { return write(areas, Map.of()); }

    static YamlConfiguration write(Collection<Area> areas, Map<String, Group> globals) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().setHeader(List.of("Vystorm Protect areas. Edit with /protect or here, then /protect reload.",
                "Flags: allow or deny; a flag that is not listed inherits from the area below (in the end: vanilla)."));
        yaml.set("version", VERSION);
        if (!globals.isEmpty()) {
            yaml.createSection("groups");
            globals.values().stream().sorted(java.util.Comparator.comparing(Group::name)).forEach(g -> group(yaml, "groups." + g.name(), g));
        }
        yaml.createSection("areas");
        List<Area> sorted = new ArrayList<>(areas);
        sorted.sort(java.util.Comparator.comparing(Area::name));
        for (Area a : sorted) {
            String p = "areas." + a.name() + ".";
            yaml.set(p + "world", a.world());
            yaml.set(p + "shape", a.shape().key());
            yaml.set(p + "x", a.x());
            yaml.set(p + "z", a.z());
            yaml.set(p + "radius", a.radius());
            if (a.heightLimited()) { yaml.set(p + "min-y", a.minY()); yaml.set(p + "max-y", a.maxY()); }
            yaml.set(p + "kind", a.kind());
            yaml.set(p + "priority", a.priority());
            if (a.created() > 0) yaml.set(p + "created", a.created());
            yaml.set(p + "yield-to", a.yieldTo());
            if (!a.difficulty().isEmpty()) yaml.set(p + "difficulty", a.difficulty());
            yaml.createSection(p + "flags");
            for (Flag f : Flag.values()) {
                FlagState s = a.own(f);
                if (s != FlagState.INHERIT) yaml.set(p + "flags." + f.key, s.key());
            }
            Area.Extra x = a.extra();
            for (Group g : x.groups().values()) group(yaml, p + "groups." + g.name(), g);
            if (!x.attached().isEmpty()) yaml.set(p + "attach", x.attached());
            if (!x.members().isEmpty()) flags(yaml, p + "subjects." + Subject.MEMBERS, x.members());
            if (!x.nonMembers().isEmpty()) flags(yaml, p + "subjects." + Subject.NON_MEMBERS, x.nonMembers());
            x.players().entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(e -> {
                yaml.set(p + "players." + e.getKey() + ".name", e.getValue().name());
                flags(yaml, p + "players." + e.getKey() + ".flags", e.getValue().flags());
            });
            x.values().forEach((r, v) -> yaml.set(p + "values." + r.key, v));
            writeLists(yaml, p, x.lists());
        }
        return yaml;
    }

    /**
     * With the public regions (0.7.0): only those that are not the default (off and empty) are written; without any the
     * file is exactly what {@link #write(Collection, Map)} gives (version 4, the 0.6.0 layout).
     */
    static YamlConfiguration write(Collection<Area> areas, Map<String, Group> globals, Collection<PublicRegion> publics) {
        List<PublicRegion> stored = publics == null ? List.of() : publics.stream().filter(r -> !r.isDefault()).toList();
        YamlConfiguration yaml = write(areas, globals);
        if (stored.isEmpty()) return yaml;
        yaml.options().setHeader(List.of("Vystorm Protect areas. Edit with /protect or here, then /protect reload.",
                "Flags: allow or deny; a flag that is not listed inherits from the area below (in the end: vanilla).",
                "public: the rules of each world outside all areas; they act only while active is true, and areas win."));
        yaml.set("version", PUBLIC_VERSION);
        writePublics(yaml, stored);
        return yaml;
    }

    /** Writes all areas, or throws {@link Refused} when the file on disk must not be overwritten. */
    void save(Collection<Area> areas) throws IOException { save(areas, Map.of()); }

    /** Writes all areas and the global groups (and no public regions). */
    void save(Collection<Area> areas, Map<String, Group> globals) throws IOException { save(areas, globals, List.of()); }

    /** Writes all areas, the global groups and the public regions that are not the default. */
    void save(Collection<Area> areas, Map<String, Group> globals, Collection<PublicRegion> publics) throws IOException {
        if (blocked != null) throw new Refused(blocked);
        byte[] onDisk = Files.isRegularFile(file) ? Files.readAllBytes(file) : null;
        if (!Arrays.equals(onDisk, known)) {
            String problem = onDisk == null ? null : yaml.problemInText(new String(onDisk, StandardCharsets.UTF_8));
            throw new Refused(problem != null ? "areas.yml has a YAML error at " + problem
                    : onDisk == null ? "areas.yml was removed since it was read; use /protect reload"
                    : "areas.yml was changed by hand since it was read; use /protect reload first");
        }
        YamlConfiguration yaml = write(areas, globals, publics);
        int version = yaml.getInt("version", VERSION);
        byte[] next = yaml.saveToString().getBytes(StandardCharsets.UTF_8);
        if (Arrays.equals(next, onDisk)) return;
        Files.createDirectories(file.getParent());
        if (onDisk != null && readVersion > 0 && readVersion < VERSION && !Files.exists(backup())) files.write(backup(), onDisk);
        // the first public region turns a version 4 file into version 5: the file as 0.6.0 could read it is kept once
        Path before5 = file.resolveSibling(file.getFileName() + ".before-v" + PUBLIC_VERSION);
        if (onDisk != null && version == PUBLIC_VERSION && readVersion > 0 && readVersion < PUBLIC_VERSION && !Files.exists(before5)) files.write(before5, onDisk);
        files.write(file, next);
        known = next;
        readVersion = version;
    }
}
