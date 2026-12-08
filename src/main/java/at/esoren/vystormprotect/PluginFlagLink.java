package at.esoren.vystormprotect;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.region.AreaFlag;
import Vystorm.vystorm_core.region.AreaFlags;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;

/**
 * The only class that names Core's area flags ({@code api.area().flags()}, Core 0.74.0). Reached only after
 * {@code CoreApi.has("area-flags")}, so an older Core never loads it.
 */
final class PluginFlagLink implements PluginFlagGuard.Source, AutoCloseable {
    static final String CAPABILITY = "area-flags";

    private final AreaFlags flags;
    private final String self;
    private final AutoCloseable handle;

    private PluginFlagLink(AreaFlags flags, String self, AutoCloseable handle) {
        this.flags = flags;
        this.self = self;
        this.handle = handle;
    }

    /** Registers the guard as the answer for this plugin's areas and lists the flags of the other plugins. */
    static PluginFlagLink register(Plugin plugin, API core, PluginFlagGuard guard) {
        AreaFlags flags = core.area().flags();
        AutoCloseable handle = flags.resolver(plugin, (flag, player, at) -> {
            Location l = at;
            if (l == null || l.getWorld() == null) return null;
            return guard.answer(flag.key(), flag.kind() == AreaFlag.Kind.PLAYER, player, l.getWorld().getName(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
        });
        return new PluginFlagLink(flags, plugin.getName(), handle);
    }

    @Override public List<PluginFlagGuard.Offered> offered() {
        List<PluginFlagGuard.Offered> out = new ArrayList<>();
        for (AreaFlag f : flags.all()) {
            if (f.plugin().equals(self)) continue;
            out.add(new PluginFlagGuard.Offered(f.plugin(), f.key(), f.id(), f.kind() == AreaFlag.Kind.PLAYER, f.label(), f.description()));
        }
        return out;
    }

    @Override public void close() throws Exception { handle.close(); }
}
