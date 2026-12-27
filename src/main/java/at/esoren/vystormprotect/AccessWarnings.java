package at.esoren.vystormprotect;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * The warning before a timed place in an area ends ({@code access-left}): once per player, area and end, about ten
 * minutes before. Safe from every player thread (Folia).
 */
final class AccessWarnings {
    /** How long before the end the member is warned. */
    static final long BEFORE_SECONDS = 600;

    record Due(Area area, long until) { }

    private final Set<String> sent = ConcurrentHashMap.newKeySet();

    /** The player's places that end within {@link #BEFORE_SECONDS} and were not warned about yet; each end once. */
    List<Due> due(UUID id, Collection<Area> areas, Function<Area, List<Group>> groups, long now) {
        List<Due> out = new ArrayList<>();
        for (Area a : areas)
            for (Group g : groups.apply(a)) {
                long t = g.until(id);
                if (t > now && t - now <= BEFORE_SECONDS && g.players().containsKey(id)
                        && sent.add(id + "|" + a.name() + "|" + t)) out.add(new Due(a, t));
            }
        return out;
    }

    /** Forgets the warnings of ends that have passed. */
    void prune(long now) { sent.removeIf(k -> Long.parseLong(k.substring(k.lastIndexOf('|') + 1)) <= now); }

    int size() { return sent.size(); }
}
