package at.esoren.vystormprotect;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderNamespace;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderValue;
import java.util.function.UnaryOperator;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/**
 * Namespace {@code protect}. The values read the immutable index snapshot only, so they answer on any thread.
 * <pre>
 * %vystorm_protect_area%     {protect:area}     name of the area the player stands in (empty outside)
 * %vystorm_protect_area_id%  {protect:area_id}  its Core region id (vprotect.name)
 * %vystorm_protect_pvp%      {protect:pvp}      true or false: PvP at the player's spot
 * %vystorm_protect_count%    {protect:count}    number of areas
 * </pre>
 */
final class ProtectPlaceholders {
    static final String NAMESPACE = "protect";

    private ProtectPlaceholders() {}

    private static Area top(Guard guard, Player p) {
        Location l = p.getLocation();
        return l.getWorld() == null ? null : guard.index().top(l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    static PlaceholderNamespace register(PlaceholderInterface registry, Plugin owner, Guard guard, UnaryOperator<String> describe) {
        PlaceholderNamespace ns = registry.register(owner, NAMESPACE);
        ns.add(PlaceholderValue.player("area", p -> { Area a = top(guard, p); return a == null ? "" : a.name(); })
                .asyncSafe().description(describe.apply("placeholder.area")));
        ns.add(PlaceholderValue.player("area_id", p -> { Area a = top(guard, p); return a == null ? "" : a.regionId(); })
                .asyncSafe().description(describe.apply("placeholder.area_id")));
        ns.add(PlaceholderValue.player("pvp", p -> {
            Location l = p.getLocation();
            return !guard.denied(null, Flag.PVP, l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
        }).asyncSafe().description(describe.apply("placeholder.pvp")));
        ns.add(PlaceholderValue.global("count", () -> guard.index().size()).asyncSafe().description(describe.apply("placeholder.count")));
        return ns;
    }
}
