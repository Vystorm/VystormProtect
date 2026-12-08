package at.esoren.vystormprotect;

import java.util.Collection;
import java.util.UUID;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachmentInfo;

/**
 * Limits by permission (0.6.0, owner 2026-11-27): a number at the end of a node, read from the player's effective
 * permissions (any permission plugin; wildcards and op do not count as a number). The highest granted number wins and
 * replaces the default; {@code .unlimited} means no limit. A negated node is ignored.
 * <ul>
 *   <li>{@code vystormprotect.limit.radius.<n>}: the largest radius the player may give an area he manages. No node: an
 *       op, an admin or a holder of {@code vystormprotect.area.edit.radius-over-cap} has no limit (up to
 *       {@code limits.max-radius}), everyone else {@code limits.manager-max-radius}. A node set for an op decides for him too.</li>
 *   <li>{@code vystormprotect.limit.areas.<n>}: how many areas a player may be a manager of through the plugin (the
 *       manager role or a group with the menu right). No node: no limit.</li>
 * </ul>
 * Read on the main thread (effective permissions are not thread safe).
 */
final class Limits {
    static final String RADIUS = "vystormprotect.limit.radius.", AREAS = "vystormprotect.limit.areas.";
    static final int UNLIMITED = -1;

    private Limits() {}

    /** A resolved limit: the number ({@link #UNLIMITED} for none) and the node that gave it (null: no node). */
    record Limit(int value, String node) {
        boolean unlimited() { return value == UNLIMITED; }
    }

    /** The highest granted {@code <prefix><n>} or {@code <prefix>unlimited}, or null when the player has none. */
    static Limit fromNodes(CommandSender sender, String prefix) {
        if (!(sender instanceof Player p)) return null;
        Collection<PermissionAttachmentInfo> all;
        try { all = p.getEffectivePermissions(); } catch (RuntimeException failure) { return null; }
        if (all == null) return null;
        Limit best = null;
        for (PermissionAttachmentInfo i : all) {
            String n = i.getPermission();
            if (n == null || !i.getValue() || !n.toLowerCase(java.util.Locale.ROOT).startsWith(prefix)) continue;
            String tail = n.substring(prefix.length());
            if (tail.equalsIgnoreCase("unlimited")) return new Limit(UNLIMITED, n);
            try {
                int v = Integer.parseInt(tail);
                if (v >= 0 && (best == null || v > best.value())) best = new Limit(v, n);
            } catch (NumberFormatException notANumber) { /* another node of the family */ }
        }
        return best;
    }

    /** The radius limit of the sender (console: none); {@code value} never above {@code maxRadius} when it is a number. */
    static Limit radius(CommandSender sender, int maxRadius, int configCap) {
        sender = SetRights.caller(sender);
        if (!(sender instanceof Player)) return new Limit(UNLIMITED, null);
        Limit node = fromNodes(sender, RADIUS);
        if (node != null) return node.unlimited() ? node : new Limit(Math.min(node.value(), maxRadius), node.node());
        // the 0.6.0 node of the same meaning, and the family rule: ops and admins without a node have no limit
        if (SetRights.may(sender, SetRights.Edit.RADIUS_OVER_CAP.node())) return new Limit(UNLIMITED, null);
        return new Limit(Math.min(configCap, maxRadius), null);
    }

    /** The cap for the rights check and the menu: 0 = none (up to max-radius), else the largest radius. */
    static int radiusCap(CommandSender sender, int maxRadius, int configCap) {
        Limit l = radius(sender, maxRadius, configCap);
        return l.unlimited() || l.value() >= maxRadius ? 0 : l.value();
    }

    /** How many areas the player may manage; null node = no limit unless a node says otherwise. */
    static Limit areas(CommandSender sender) {
        Limit node = fromNodes(sender, AREAS);
        return node == null ? new Limit(UNLIMITED, null) : node;
    }

    /** Whether the player is a manager of the area through the plugin: the manager role or an own group with the menu right. */
    static boolean manages(Area a, UUID id, long now) {
        if (a == null || id == null) return false;
        if (a.managedBy(id)) return true;
        for (Group g : a.groups()) if (g.manage() && g.holds(id, now)) return true;
        return false;
    }

    /** How many of the areas the player manages through the plugin. */
    static int managed(Collection<Area> areas, UUID id, long now) {
        int n = 0;
        for (Area a : areas) if (manages(a, id, now)) n++;
        return n;
    }

    /** A player who would manage more areas than his limit after a change: who, the limit and its node. */
    record Over(UUID player, String name, Limit limit) {}

    /**
     * The first player who becomes a manager of an area in this change and would then manage more areas than his limit
     * allows (existing assignments are never counted as new). {@code limitOf} gives a player's limit (null: none known).
     */
    static Over overLimit(java.util.Map<String, Area> before, java.util.Map<String, Area> after, java.util.function.Function<UUID, Limit> limitOf, long now) {
        for (Area a : after.values()) {
            Area b = before.get(a.name());
            java.util.Set<UUID> candidates = new java.util.LinkedHashSet<>(a.members().keySet());
            for (Group g : a.groups()) if (g.manage()) candidates.addAll(g.players().keySet());
            for (UUID id : candidates) {
                if (!manages(a, id, now) || manages(b, id, now)) continue;
                Limit l = limitOf.apply(id);
                if (l == null || l.unlimited()) continue;
                if (managed(after.values(), id, now) > l.value()) {
                    Member m = a.members().get(id);
                    String name = m != null ? m.name() : nameIn(a, id);
                    return new Over(id, name, l);
                }
            }
        }
        return null;
    }

    private static String nameIn(Area a, UUID id) {
        for (Group g : a.groups()) { String n = g.players().get(id); if (n != null) return n; }
        return id.toString().substring(0, 8);
    }
}
