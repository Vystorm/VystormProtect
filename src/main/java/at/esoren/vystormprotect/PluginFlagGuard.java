package at.esoren.vystormprotect;

import java.util.List;
import java.util.UUID;
import org.bukkit.entity.Player;

/**
 * Answers Core's ask for a flag another plugin offers: the areas at the block in decision order, each with the
 * player's own entry, groups, members or non-members and everyone ({@link Rights}); when every area leaves the flag
 * unset, the world's public region while it is switched on. The master switch off means no answer; the bypass toggle
 * lifts a deny of a player flag. Reads only immutable snapshots, so it may run on any thread.
 */
final class PluginFlagGuard {
    /** A flag another plugin offers, as plain data for the menu. {@code player}: a protection plugin may answer per player. */
    record Offered(String plugin, String key, String id, boolean player, String label, String description) {}

    /** The flags Core lists right now; empty on a Core without area flags. */
    interface Source {
        Source NONE = List::of;
        List<Offered> offered();
    }

    private final Guard guard;
    private volatile PluginRules rules = PluginRules.EMPTY;
    /** The compiled rights of the public regions for the index they were built from. */
    private volatile PublicRights publics = new PublicRights(null, java.util.Map.of());

    private record PublicRights(AreaIndex index, java.util.Map<String, Rights> byWorld) {}

    PluginFlagGuard(Guard guard) { this.guard = guard; }

    PluginRules rules() { return rules; }
    void rules(PluginRules next) { rules = next == null ? PluginRules.EMPTY : next; }

    /**
     * @param playerKind whether the flag is about a player's action (else the player is ignored)
     * @return TRUE allow, FALSE deny, null when no area here sets the flag
     */
    Boolean answer(String key, boolean playerKind, Player player, String world, int x, int y, int z) {
        PluginRules all = rules;
        if (all.isEmpty() || world == null || !guard.active()) return null;
        AreaIndex idx = guard.index();
        Player actor = playerKind ? player : null;
        UUID id = actor == null ? null : actor.getUniqueId();
        PlayerView view = guard.view(id);
        PluginRules.Scope globals = all.globals();
        FlagState state = FlagState.INHERIT;
        AreaIndex.Entry[] list = idx.entries(world, x, z);
        if (list != null) for (AreaIndex.Entry e : list) {
            if (!e.area().contains(x, y, z)) continue;
            state = e.rights().resolve(id, view, all.scope(PluginRules.area(e.area().name())), globals, key);
            if (state != FlagState.INHERIT) break;
        }
        if (state == FlagState.INHERIT) {
            PublicRegion region = idx.publicRegion(world);
            PluginRules.Scope scope = all.scope(PluginRules.publicScope(world));
            if (region.active() && !scope.isEmpty()) state = publicRights(idx, region).resolve(id, view, scope, PluginRules.Scope.NONE, key);
        }
        if (state == FlagState.INHERIT) return null;
        if (state == FlagState.DENY && actor != null && guard.bypasses(actor)) return null;
        return state == FlagState.ALLOW;
    }

    private Rights publicRights(AreaIndex idx, PublicRegion region) {
        PublicRights cache = publics;
        if (cache.index() != idx) cache = new PublicRights(idx, new java.util.concurrent.ConcurrentHashMap<>());
        Rights r = cache.byWorld().computeIfAbsent(region.world(), w -> Rights.of(region.area(), java.util.Map.of()));
        publics = cache;
        return r;
    }
}
