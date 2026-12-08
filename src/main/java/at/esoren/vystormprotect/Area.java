package at.esoren.vystormprotect;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * One protected area: immutable, every change makes a copy. A circle contains a block column when
 * {@code dx*dx + dz*dz <= r*r} (the same cells as Core's {@code RegionShape.Cylinder}), a square when {@code |dx| <= r}
 * and {@code |dz| <= r} (Core's {@code Box}); with a height limit only {@code minY..maxY} (inclusive).
 *
 * <p>{@link #flags()} are the rules for everyone. {@link Extra} holds the rest of 0.3.0: the area's own groups (always
 * including the built-in {@code builder} and {@code manager}, the roles of 0.2.0), the global groups it attaches, flags
 * for the subjects {@code members} and {@code non-members}, entries for single players, value flags and list flags.
 */
final class Area {
    static final int MAX_RADIUS = 4096, MAX_PRIORITY = 10_000, MAX_MEMBERS = 256;
    static final List<String> KINDS = List.of("spawn", "safe");
    static final List<String> DEFAULT_YIELD = List.of("estate");
    private static final Pattern NAME = Pattern.compile("[a-z0-9_-]{1,32}");

    /** One player's own flags in an area (they come before every group). */
    record PlayerEntry(String name, Map<Flag, FlagState> flags) {
        PlayerEntry {
            name = name == null ? "" : name;
            EnumMap<Flag, FlagState> copy = new EnumMap<>(Flag.class);
            if (flags != null) flags.forEach((f, s) -> { if (f != null && s != null && s != FlagState.INHERIT) copy.put(f, s); });
            flags = Collections.unmodifiableMap(copy);
        }
    }

    /** Everything of an area beyond shape, size and the rules for everyone. */
    record Extra(Map<String, Group> groups, List<String> attached, Map<Flag, FlagState> members, Map<Flag, FlagState> nonMembers,
                 Map<UUID, PlayerEntry> players, Map<Rule, String> values, Map<ListRule, ListRule.Value> lists) {
        static final Extra NONE = new Extra(null, null, null, null, null, null, null);

        Extra {
            groups = Collections.unmodifiableMap(new LinkedHashMap<>(groups == null ? Map.of() : groups));
            attached = List.copyOf(attached == null ? List.of() : attached.stream().distinct().toList());
            members = clean(members);
            nonMembers = clean(nonMembers);
            players = Collections.unmodifiableMap(new LinkedHashMap<>(players == null ? Map.of() : players));
            EnumMap<Rule, String> v = new EnumMap<>(Rule.class);
            if (values != null) values.forEach((k, s) -> { if (k != null && s != null && !s.isEmpty()) v.put(k, s); });
            values = Collections.unmodifiableMap(v);
            EnumMap<ListRule, ListRule.Value> l = new EnumMap<>(ListRule.class);
            if (lists != null) lists.forEach((k, s) -> { if (k != null && s != null && (!s.items().isEmpty() || s.allow())) l.put(k, s); });
            lists = Collections.unmodifiableMap(l);
        }

        private static Map<Flag, FlagState> clean(Map<Flag, FlagState> m) {
            EnumMap<Flag, FlagState> copy = new EnumMap<>(Flag.class);
            if (m != null) m.forEach((f, s) -> { if (f != null && s != null && s != FlagState.INHERIT) copy.put(f, s); });
            return Collections.unmodifiableMap(copy);
        }
    }

    private final String name, world, kind, difficulty;
    private final Shape shape;
    private final int x, z, radius, priority;
    private final boolean limited;
    private final int minY, maxY;
    private final List<String> yieldTo;
    private final Map<Flag, FlagState> flags;
    private final Extra extra;
    /** builder and manager players as the roles of 0.2.0 (derived). */
    private final Map<UUID, Member> members;
    /** Flag states by ordinal, for lookups without a map. */
    private final FlagState[] states;
    private final long footprint;
    /** The creation number: 1 for the oldest area; 0 until the plugin gives it one (see {@link AreaIndex#ORDER}). */
    private final int created;

    private Area(String name, String world, Shape shape, int x, int z, int radius, boolean limited, int minY, int maxY,
                 String kind, int priority, List<String> yieldTo, String difficulty, Map<Flag, FlagState> flags, Extra extra) {
        this(name, world, shape, x, z, radius, limited, minY, maxY, kind, priority, yieldTo, difficulty, flags, extra, 0);
    }

    private Area(String name, String world, Shape shape, int x, int z, int radius, boolean limited, int minY, int maxY,
                 String kind, int priority, List<String> yieldTo, String difficulty, Map<Flag, FlagState> flags, Extra extra, int created) {
        this.created = Math.max(0, created);
        // the public region of a world (0.7.0) is compiled into an area under a name no real area can have: a square
        // without a radius limit, so it contains every block of its world and every lookup can treat it like an area
        boolean wide = PublicRegion.NAME.equals(name);
        if (!wide && !validName(name)) throw new IllegalArgumentException("area name must match [a-z0-9_-]{1,32}: " + name);
        if (!KINDS.contains(kind)) throw new IllegalArgumentException("kind must be spawn or safe: " + kind);
        this.name = name;
        this.world = Objects.requireNonNull(world, "world");
        this.shape = wide ? Shape.SQUARE : shape == null ? Shape.CIRCLE : shape;
        this.x = wide ? 0 : x;
        this.z = wide ? 0 : z;
        this.radius = wide ? Integer.MAX_VALUE : Math.clamp(radius, 0, MAX_RADIUS);
        this.limited = limited;
        this.minY = limited ? Math.min(minY, maxY) : 0;
        this.maxY = limited ? Math.max(minY, maxY) : 0;
        this.kind = kind;
        this.priority = Math.clamp(priority, 0, MAX_PRIORITY);
        this.yieldTo = List.copyOf(yieldTo == null ? List.of() : yieldTo);
        this.difficulty = difficulty == null ? "" : difficulty.trim();
        EnumMap<Flag, FlagState> copy = new EnumMap<>(Flag.class);
        if (flags != null) flags.forEach((f, s) -> { if (f != null && s != null && s != FlagState.INHERIT) copy.put(f, s); });
        this.flags = Collections.unmodifiableMap(copy);
        this.extra = extra == null ? Extra.NONE : extra;
        Map<UUID, Member> m = new LinkedHashMap<>();
        Group b = this.extra.groups().get(Group.BUILDER), mg = this.extra.groups().get(Group.MANAGER);
        if (b != null) b.players().forEach((id, n) -> m.put(id, new Member(id, n, Member.Role.BUILDER, b.until(id))));
        if (mg != null) mg.players().forEach((id, n) -> m.put(id, new Member(id, n, Member.Role.MANAGER, mg.until(id))));
        this.members = Map.copyOf(m);
        this.states = Flag.table(copy);
        long side = 2L * this.radius + 1;
        long cells = this.shape == Shape.SQUARE ? side * side : Math.round(Math.PI * this.radius * this.radius) + 1;
        long height = limited ? this.maxY - this.minY + 1L : 4096L;
        this.footprint = wide ? Long.MAX_VALUE : cells * height;
    }

    static Area create(String name, String world, Shape shape, int x, int z, int radius, String kind, Map<Flag, FlagState> flags) {
        return new Area(name, world, shape, x, z, radius, false, 0, 0, kind, defaultPriority(kind), DEFAULT_YIELD, "", flags, Extra.NONE);
    }

    static boolean validName(String name) { return name != null && NAME.matcher(name).matches(); }

    /** The public region of a world as an area: everyone's flags, its permission groups and lists (see {@link PublicRegion}). */
    static Area wide(String world, Map<Flag, FlagState> flags, Map<String, Group> groups, Map<ListRule, ListRule.Value> lists) {
        return new Area(PublicRegion.NAME, world, Shape.SQUARE, 0, 0, 0, false, 0, 0, "safe", 0, DEFAULT_YIELD, "", flags,
                new Extra(groups, null, null, null, null, null, lists));
    }

    /** Whether this is the compiled public region of a world, not an area of the list. */
    boolean wide() { return PublicRegion.NAME.equals(name); }

    static int defaultPriority(String kind) { return "spawn".equals(kind) ? 1000 : 950; }

    boolean contains(int bx, int by, int bz) {
        if (limited && (by < minY || by > maxY)) return false;
        long dx = (long) bx - x, dz = (long) bz - z;
        if (shape == Shape.SQUARE) return Math.abs(dx) <= radius && Math.abs(dz) <= radius;
        return dx * dx + dz * dz <= (long) radius * radius;
    }

    /** What the area says for everyone, with the parent's state for a flag that is not set. */
    FlagState state(Flag flag) { return states[flag.ordinal()]; }

    /** Only what is set on the flag itself (for the menu and the file); INHERIT when it follows its parent. */
    FlagState own(Flag flag) { return flags.getOrDefault(flag, FlagState.INHERIT); }

    String name() { return name; }
    String world() { return world; }
    Shape shape() { return shape; }
    int x() { return x; }
    int z() { return z; }
    int radius() { return radius; }
    boolean heightLimited() { return limited; }
    /** Only meaningful while {@link #heightLimited()}. */
    int minY() { return minY; }
    int maxY() { return maxY; }
    String kind() { return kind; }
    int priority() { return priority; }
    List<String> yieldTo() { return yieldTo; }
    String difficulty() { return difficulty; }
    /** The flags this area sets for everyone (allow or deny); a flag that is missing inherits. */
    Map<Flag, FlagState> flags() { return flags; }
    Extra extra() { return extra; }
    /** The players of the built-in groups as roles (immutable). */
    Map<UUID, Member> members() { return members; }
    /** Whether the player is in the built-in builder or manager group here. */
    boolean isMember(UUID id) { return id != null && members.containsKey(id); }
    /** Whether the player is in the built-in manager group of this area (admins, permission and global groups are checked elsewhere). */
    boolean managedBy(UUID id) {
        Member m = id == null ? null : members.get(id);
        return m != null && m.role() == Member.Role.MANAGER && (m.until() == 0 || m.until() > System.currentTimeMillis() / 1000);
    }
    /** The area's own group, the built-in ones with their default rights when they were never changed. */
    Group group(String g) {
        Group own = extra.groups().get(g);
        if (own != null) return own;
        return Group.BUILDER.equals(g) || Group.MANAGER.equals(g) ? Group.builtIn(g) : null;
    }
    /** Every own group, the built-in ones first. */
    List<Group> groups() {
        List<Group> out = new ArrayList<>();
        out.add(group(Group.BUILDER));
        out.add(group(Group.MANAGER));
        for (Group g : extra.groups().values()) if (!Group.builtIn(g)) out.add(g);
        return out;
    }
    String value(Rule r) { return extra.values().getOrDefault(r, ""); }
    ListRule.Value list(ListRule r) { return extra.lists().getOrDefault(r, ListRule.Value.EMPTY); }
    /** Block columns times height (4096 without a limit): the smaller area wins on equal priority. */
    long footprint() { return footprint; }
    String regionId() { return "vprotect." + name; }

    int minChunkX() { return (int) Math.floorDiv((long) x - radius, 16); }
    int maxChunkX() { return (int) Math.floorDiv((long) x + radius, 16); }
    int minChunkZ() { return (int) Math.floorDiv((long) z - radius, 16); }
    int maxChunkZ() { return (int) Math.floorDiv((long) z + radius, 16); }

    private Area copy(String world, Shape shape, int x, int z, int radius, boolean limited, int minY, int maxY, String kind,
                      int priority, List<String> yieldTo, String difficulty, Map<Flag, FlagState> flags) {
        return new Area(name, world, shape, x, z, radius, limited, minY, maxY, kind, priority, yieldTo, difficulty, flags, extra, created);
    }

    String displayName() {
        String label = value(Rule.DISPLAY_NAME);
        return label.isEmpty() ? name : label;
    }

    Area withShape(Shape s) { return copy(world, s, x, z, radius, limited, minY, maxY, kind, priority, yieldTo, difficulty, flags); }
    Area withRadius(int r) { return copy(world, shape, x, z, r, limited, minY, maxY, kind, priority, yieldTo, difficulty, flags); }
    Area withCentre(String w, int cx, int cz) { return copy(w, shape, cx, cz, radius, limited, minY, maxY, kind, priority, yieldTo, difficulty, flags); }
    Area withHeight(int low, int high) { return copy(world, shape, x, z, radius, true, low, high, kind, priority, yieldTo, difficulty, flags); }
    Area withoutHeight() { return copy(world, shape, x, z, radius, false, 0, 0, kind, priority, yieldTo, difficulty, flags); }
    /** Follow the new default only when the old kind still used its default. */
    Area withKind(String k) { return copy(world, shape, x, z, radius, limited, minY, maxY, k, priority == defaultPriority(kind) ? defaultPriority(k) : priority, yieldTo, difficulty, flags); }
    Area withPriority(int p) { return copy(world, shape, x, z, radius, limited, minY, maxY, kind, p, yieldTo, difficulty, flags); }
    Area withYieldTo(List<String> kinds) { return copy(world, shape, x, z, radius, limited, minY, maxY, kind, priority, kinds, difficulty, flags); }
    Area withDifficulty(String d) { return copy(world, shape, x, z, radius, limited, minY, maxY, kind, priority, yieldTo, d, flags); }
    Area withFlags(Map<Flag, FlagState> all) { return copy(world, shape, x, z, radius, limited, minY, maxY, kind, priority, yieldTo, difficulty, all); }

    /** The same area under another (valid) name. */
    Area withName(String next) {
        Area out = new Area(next, world, shape, x, z, radius, limited, minY, maxY, kind, priority, yieldTo, difficulty, flags, extra, created);
        // own groups that still have the default node of the old name get the default node of the new name
        for (Group g : extra.groups().values())
            if (!g.permission().isEmpty() && g.permission().equals(Group.defaultPermission(name, g.name())))
                out = out.withGroup(g.withPermission(Group.defaultPermission(next, g.name())));
        return out;
    }

    Area withExtra(Extra next) {
        return new Area(name, world, shape, x, z, radius, limited, minY, maxY, kind, priority, yieldTo, difficulty, flags, next, created);
    }

    /** The same area with a creation number (the plugin gives one to every new area and once to old files). */
    Area withCreated(int number) {
        return new Area(name, world, shape, x, z, radius, limited, minY, maxY, kind, priority, yieldTo, difficulty, flags, extra, number);
    }

    /** The creation number: lower is older; 0 = not given yet. */
    int created() { return created; }

    /** Whether the two areas share at least one block (same world, footprints and height ranges meet). */
    boolean overlaps(Area o) {
        if (o == null || !world.equals(o.world)) return false;
        if (limited && o.limited && (maxY < o.minY || o.maxY < minY)) return false;
        if (shape == Shape.SQUARE && o.shape == Shape.SQUARE)
            return Math.abs((long) x - o.x) <= (long) radius + o.radius && Math.abs((long) z - o.z) <= (long) radius + o.radius;
        if (shape == Shape.CIRCLE && o.shape == Shape.CIRCLE) {
            long dx = (long) x - o.x, dz = (long) z - o.z, r = (long) radius + o.radius;
            return dx * dx + dz * dz <= r * r;
        }
        Area c = shape == Shape.CIRCLE ? this : o, s = c == this ? o : this;
        long nx = Math.clamp(c.x, (long) s.x - s.radius, (long) s.x + s.radius), nz = Math.clamp(c.z, (long) s.z - s.radius, (long) s.z + s.radius);
        long dx = nx - c.x, dz = nz - c.z;
        return dx * dx + dz * dz <= (long) c.radius * c.radius;
    }

    /** Replaces or adds one own group (a built-in one too). */
    Area withGroup(Group g) {
        Map<String, Group> next = new LinkedHashMap<>(extra.groups());
        next.put(g.name(), g);
        return withExtra(new Extra(next, extra.attached(), extra.members(), extra.nonMembers(), extra.players(), extra.values(), extra.lists()));
    }

    /** Removes an own group; the built-in ones go back to their default rights and lose their players. */
    Area withoutGroup(String g) {
        Map<String, Group> next = new LinkedHashMap<>(extra.groups());
        next.remove(g);
        return withExtra(new Extra(next, extra.attached(), extra.members(), extra.nonMembers(), extra.players(), extra.values(), extra.lists()));
    }

    Area withAttached(List<String> globals) {
        return withExtra(new Extra(extra.groups(), globals, extra.members(), extra.nonMembers(), extra.players(), extra.values(), extra.lists()));
    }

    /** The 0.2.0 roles: puts the player into the built-in group of the role (and out of the other). */
    Area withMember(Member m) {
        Area out = withoutMember(m.id());
        String g = m.role() == Member.Role.MANAGER ? Group.MANAGER : Group.BUILDER;
        return out.withGroup(out.group(g).withPlayer(m.id(), m.name(), m.until()));
    }

    /** Without the players whose place in one of the own groups has ended; the same area when none has. */
    Area withoutExpired(long now) {
        Area out = this;
        for (Group g : extra.groups().values()) {
            Group next = g.withoutExpired(now);
            if (next != g) out = out.withGroup(next);
        }
        return out;
    }

    /** The earliest end of a place in one of the own groups after {@code now}, or 0. */
    long nextEnd(long now) {
        long next = 0;
        for (Group g : extra.groups().values()) { long t = g.nextEnd(now); if (t > 0 && (next == 0 || t < next)) next = t; }
        return next;
    }

    Area withoutMember(UUID id) {
        Area out = this;
        for (String g : List.of(Group.BUILDER, Group.MANAGER)) {
            Group own = out.extra.groups().get(g);
            if (own != null && own.players().containsKey(id)) out = out.withGroup(own.withoutPlayer(id));
        }
        return out;
    }

    /** All 0.2.0 members at once (tests and the store of version 2). */
    Area withMembers(Map<UUID, Member> all) {
        Area out = this;
        for (Member m : all.values()) out = out.withMember(m);
        return out;
    }

    /** Sets one flag for a subject: {@code everyone}, {@code members}, {@code non-members}. */
    Area withSubjectFlag(String subject, Flag f, FlagState s) {
        if (Subject.EVERYONE.equals(subject)) return withFlag(f, s);
        EnumMap<Flag, FlagState> m = new EnumMap<>(Flag.class);
        boolean members = Subject.MEMBERS.equals(subject);
        m.putAll(members ? extra.members() : extra.nonMembers());
        if (s == null || s == FlagState.INHERIT) m.remove(f); else m.put(f, s);
        return withExtra(new Extra(extra.groups(), extra.attached(), members ? m : extra.members(), members ? extra.nonMembers() : m,
                extra.players(), extra.values(), extra.lists()));
    }

    /** Sets one flag for a single player (the name is kept for the menu and the file). */
    Area withPlayerFlag(UUID id, String player, Flag f, FlagState s) {
        Map<UUID, PlayerEntry> next = new LinkedHashMap<>(extra.players());
        PlayerEntry old = next.get(id);
        EnumMap<Flag, FlagState> m = new EnumMap<>(Flag.class);
        if (old != null) m.putAll(old.flags());
        if (s == null || s == FlagState.INHERIT) m.remove(f); else m.put(f, s);
        if (m.isEmpty()) next.remove(id); else next.put(id, new PlayerEntry(player != null ? player : old == null ? "" : old.name(), m));
        return withExtra(new Extra(extra.groups(), extra.attached(), extra.members(), extra.nonMembers(), next, extra.values(), extra.lists()));
    }

    Area withValue(Rule r, String v) {
        EnumMap<Rule, String> next = new EnumMap<>(Rule.class);
        next.putAll(extra.values());
        if (v == null || v.isEmpty()) next.remove(r); else next.put(r, v);
        return withExtra(new Extra(extra.groups(), extra.attached(), extra.members(), extra.nonMembers(), extra.players(), next, extra.lists()));
    }

    Area withList(ListRule r, ListRule.Value v) {
        EnumMap<ListRule, ListRule.Value> next = new EnumMap<>(ListRule.class);
        next.putAll(extra.lists());
        if (v == null) next.remove(r); else next.put(r, v);
        return withExtra(new Extra(extra.groups(), extra.attached(), extra.members(), extra.nonMembers(), extra.players(), extra.values(), next));
    }

    Area withFlag(Flag flag, FlagState state) {
        EnumMap<Flag, FlagState> next = new EnumMap<>(Flag.class);
        next.putAll(flags);
        if (state == null || state == FlagState.INHERIT) next.remove(flag); else next.put(flag, state);
        return withFlags(next);
    }

    /** Same settings (used to skip writes and region updates that change nothing). */
    @Override public boolean equals(Object o) {
        return o instanceof Area a && a.name.equals(name) && a.world.equals(world) && a.shape == shape && a.x == x && a.z == z
                && a.radius == radius && a.limited == limited && a.minY == minY && a.maxY == maxY && a.kind.equals(kind)
                && a.priority == priority && a.created == created && a.yieldTo.equals(yieldTo) && a.difficulty.equals(difficulty) && a.flags.equals(flags)
                && a.extra.equals(extra);
    }

    @Override public int hashCode() { return Objects.hash(name, world, shape, x, z, radius, minY, maxY, kind, priority); }

    @Override public String toString() { return "Area[" + name + " " + world + " " + shape.key() + " " + x + "," + z + " r" + radius + "]"; }
}
