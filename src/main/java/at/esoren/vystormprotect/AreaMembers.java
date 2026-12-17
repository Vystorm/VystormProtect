package at.esoren.vystormprotect;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.offer.RegionMembers;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;

/**
 * Offers the people of every protected area to other plugins ({@link RegionMembers}, Core 0.88.2), e.g. so Vystorm Locks
 * opens a manager's chests to the builders of his area. Managers count as owners, builders as members; access that has
 * ended counts for nothing. The public region of a world has no people.
 *
 * <p>The only class that names Core 0.88.2 types; loaded only after the caller asked CoreApi.has(..), never before: with an older Core even loading this class fails.
 */
final class AreaMembers implements RegionMembers {
    private final Supplier<AreaIndex> index;

    AreaMembers(Supplier<AreaIndex> index) { this.index = index; }

    static void offer(Plugin plugin, API core, Supplier<AreaIndex> index, BooleanSupplier on) {
        core.offers().offer(plugin, CONTRACT, new AreaMembers(index), 0, on);
    }

    @Override public List<MemberArea> at(Location location) {
        if (location == null || location.getWorld() == null) return List.of();
        AreaIndex.Entry[] entries = index.get().entries(location.getWorld().getName(), location.getBlockX(), location.getBlockZ());
        if (entries == null) return List.of();
        long now = System.currentTimeMillis() / 1000;
        List<MemberArea> found = new ArrayList<>(2);
        for (AreaIndex.Entry entry : entries) {
            Area area = entry.area();
            if (area.wide() || area.members().isEmpty() || !area.contains(location.getBlockX(), location.getBlockY(), location.getBlockZ())) continue;
            Set<UUID> managers = new HashSet<>(), builders = new HashSet<>();
            for (Member member : area.members().values()) {
                if (member.until() != 0 && member.until() <= now) continue;
                (member.role() == Member.Role.MANAGER ? managers : builders).add(member.id());
            }
            found.add(new MemberArea("area:" + area.name(), area.name(), managers, builders));
        }
        return found;
    }
}
