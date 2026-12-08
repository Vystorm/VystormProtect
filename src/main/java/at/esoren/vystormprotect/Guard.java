package at.esoren.vystormprotect;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * The one place that decides "denied here": the current index snapshot, the master switch, the bypass toggle, the
 * per-flag bypass nodes, groups and subjects ({@link Rights}) and {@code yield-to}. The index is a volatile field that
 * is replaced as a whole after every change; what a player holds comes from {@link PlayerView}s built off the hot path.
 */
final class Guard {
    static final String BYPASS = "vystormprotect.bypass";

    /** Whether a region of one of the kinds (of another plugin) covers the block, e.g. an Estates plot. */
    @FunctionalInterface interface Yielder { boolean covers(World world, int x, int y, int z, List<String> kinds); }

    private volatile AreaIndex index = AreaIndex.EMPTY;
    private final BooleanSupplier on;
    private final Yielder yielder;
    private final Set<UUID> bypass = ConcurrentHashMap.newKeySet();
    private final Map<UUID, PlayerView> views = new ConcurrentHashMap<>();

    Guard(BooleanSupplier on, Yielder yielder) {
        this.on = on;
        this.yielder = yielder;
    }

    AreaIndex index() { return index; }
    void index(AreaIndex next) { index = next == null ? AreaIndex.EMPTY : next; }

    boolean active() { return on.getAsBoolean(); }

    /** Toggles the bypass of a player; returns the new state. */
    boolean toggleBypass(UUID player) {
        if (bypass.remove(player)) return false;
        bypass.add(player);
        return true;
    }

    boolean bypassOn(UUID player) { return bypass.contains(player); }
    void forget(UUID player) { bypass.remove(player); views.remove(player); }
    Set<UUID> bypassing() { return Set.copyOf(bypass); }

    void view(UUID player, PlayerView view) { if (view == null) views.remove(player); else views.put(player, view); }
    PlayerView view(UUID player) { return player == null ? null : views.get(player); }

    /** Bypass counts only while toggled on AND the player still holds the permission. */
    boolean bypasses(Player player) {
        return player != null && bypass.contains(player.getUniqueId()) && player.hasPermission(BYPASS);
    }

    /**
     * What the areas at the block say about the flag for the actor (null: the world, only the rules for everyone):
     * ALLOW, DENY, or INHERIT when no area decides. Neither bypass nor yield-to is applied here. Allocates nothing.
     */
    FlagState state(Player actor, Flag flag, World world, int x, int y, int z) {
        if (world == null) return FlagState.INHERIT;
        AreaIndex idx = index;
        AreaIndex.Entry[] list = idx.entries(world.getName(), x, z);
        if (list == null && !idx.anyPublic) return FlagState.INHERIT;
        UUID id = actor == null ? null : actor.getUniqueId();
        PlayerView view = view(id);
        if (list != null) for (AreaIndex.Entry e : list) {
            if (!e.area().contains(x, y, z)) continue;
            FlagState s = id == null ? e.area().state(flag) : e.rights().resolve(id, view, flag);
            if (s != FlagState.INHERIT) return s;
        }
        // every area here leaves the flag on inherit: the world's public region, last (0.7.0)
        AreaIndex.Entry pub = idx.publicEntry(world.getName());
        if (pub == null) return FlagState.INHERIT;
        return id == null ? pub.area().state(flag) : pub.rights().resolve(id, view, flag);
    }

    /**
     * True when the flag is denied at the block. {@code actor} is the player doing it (null for the world). Inside an
     * area the player's own entry, groups and subject come before the area's rules for everyone ({@link Rights}); a
     * player flag is lifted by the bypass toggle, any flag by its node {@code vystormprotect.bypass.<flag>}, a yielding
     * flag by a region of a kind in the deciding area's {@code yield-to}.
     */
    boolean denied(Player actor, Flag flag, World world, int x, int y, int z) { return denier(actor, flag, world, x, y, z) != null; }

    /** The area that denies (as {@link #denied}), or null when nothing is denied. */
    Area denier(Player actor, Flag flag, World world, int x, int y, int z) {
        if (world == null || !active()) return null;
        AreaIndex idx = index;
        AreaIndex.Entry[] list = idx.entries(world.getName(), x, z);
        // no area here and no public region acting anywhere (the default): vanilla after one boolean
        if (list == null && !idx.anyPublic) return null;
        AreaIndex.Entry pub = idx.publicEntry(world.getName());
        if (list == null && pub == null) return null;
        UUID id = actor == null ? null : actor.getUniqueId();
        PlayerView view = view(id);
        Area decider = deciding(list, pub, id, view, flag, x, y, z);
        if (decider == null) return null;
        if (flag.player && bypasses(actor)) return null;
        if (view != null && view.bypasses(flag)) return null;
        if (flag.yields && !decider.yieldTo().isEmpty() && yielder != null && yielder.covers(world, x, y, z, decider.yieldTo())) return null;
        return decider;
    }

    /**
     * The rules of the areas alone, shared by the hand checks and the edit ask ({@link ProtectEditGuard}): the first
     * area of {@code list} (decision order) containing the block whose rules for the player (null: everyone) are not
     * inherit decides; returns that area when it denies, null when it allows or no area decides. Bypasses and
     * {@code yield-to} are not applied. Pure on immutable inputs, allocates nothing, any thread.
     */
    static Area deciding(AreaIndex.Entry[] list, UUID id, PlayerView view, Flag flag, int x, int y, int z) {
        return deciding(list, null, id, view, flag, x, y, z);
    }

    /**
     * As above, and when every area at the block leaves the flag on inherit (or none covers it), the world's public
     * region {@code pub} (null: none acts) decides last. {@code list} may be null (no area in the chunk).
     */
    static Area deciding(AreaIndex.Entry[] list, AreaIndex.Entry pub, UUID id, PlayerView view, Flag flag, int x, int y, int z) {
        if (list != null) for (AreaIndex.Entry e : list) {
            if (!e.area().contains(x, y, z)) continue;
            FlagState s = id == null ? e.area().state(flag) : e.rights().resolve(id, view, flag);
            if (s == FlagState.INHERIT) continue;
            return s == FlagState.ALLOW ? null : e.area();
        }
        if (pub == null) return null;
        FlagState s = id == null ? pub.area().state(flag) : pub.rights().resolve(id, view, flag);
        return s == FlagState.DENY ? pub.area() : null;
    }

    /** Whether the player counts as a member of the area (own entry or any of its groups). */
    boolean member(Player p, Area area) {
        if (p == null || area == null) return false;
        AreaIndex.Entry[] list = index.entries(area.world(), area.x(), area.z());
        if (list != null) for (AreaIndex.Entry e : list) if (e.area().name().equals(area.name())) return e.rights().member(p.getUniqueId(), view(p.getUniqueId()));
        return area.isMember(p.getUniqueId());
    }

    /**
     * Whether this one area denies the flag for the player by its own rules (entry, group, subject, everyone), with
     * the bypass toggle and the bypass nodes; the areas around it are not asked. For exit, which Core reports after
     * the step out.
     */
    boolean deniedIn(Player p, Area area, Flag flag) {
        if (p == null || area == null || !active()) return false;
        AreaIndex.Entry[] list = index.entries(area.world(), area.x(), area.z());
        if (list == null) return false;
        for (AreaIndex.Entry e : list) {
            if (!e.area().name().equals(area.name())) continue;
            PlayerView view = view(p.getUniqueId());
            if (e.rights().resolve(p.getUniqueId(), view, flag) != FlagState.DENY) return false;
            if (flag.player && bypasses(p)) return false;
            return view == null || !view.bypasses(flag);
        }
        return false;
    }

    /** Whether one of the area's groups with the menu right holds the player. */
    boolean manages(Player p, Area area) {
        if (p == null || area == null) return false;
        AreaIndex.Entry[] list = index.entries(area.world(), area.x(), area.z());
        if (list != null) for (AreaIndex.Entry e : list) if (e.area().name().equals(area.name())) return e.rights().manages(p.getUniqueId(), view(p.getUniqueId()));
        return area.managedBy(p.getUniqueId());
    }

    /**
     * A list flag decides for a player's block or item: {@code true} refused, {@code false} explicitly allowed by an
     * allow list, {@code null} the list says nothing (then the normal flag decides). The bypass toggle lifts refusals.
     */
    Boolean list(Player actor, ListRule rule, String item, World world, int x, int y, int z) {
        if (world == null || !active() || item == null) return null;
        ListRule.Value v = index.list(world.getName(), x, y, z, rule);
        if (v == null) return null;
        boolean listed = v.contains(item);
        if (rule.moded && v.allow()) return listed ? Boolean.FALSE : null;
        if (!listed) return null;
        if (bypasses(actor)) return null;
        return Boolean.TRUE;
    }

    /** Fluids, dispensers: target in a denying area that does not contain the source (never lifted by bypass). */
    boolean crosses(Flag flag, World world, int fx, int fy, int fz, int tx, int ty, int tz) {
        return world != null && active() && Rules.crosses(index, flag, world.getName(), fx, fy, fz, tx, ty, tz);
    }

    boolean leaves(Flag flag, World world, int fx, int fy, int fz, int tx, int ty, int tz) {
        return world != null && active() && Rules.leaves(index, flag, world.getName(), fx, fy, fz, tx, ty, tz);
    }

    boolean piston(World world, int bx, int by, int bz, int[][] moved, int dx, int dy, int dz) {
        return world != null && active() && Rules.piston(index, world.getName(), bx, by, bz, moved, dx, dy, dz);
    }
}
