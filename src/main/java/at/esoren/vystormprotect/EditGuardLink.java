package at.esoren.vystormprotect;

import Vystorm.vystorm_core.API;
import org.bukkit.Bukkit;

/**
 * Registers {@link ProtectEditGuard} for the plugin's own regions. Called only after
 * {@code CoreApi.has("edit-ask-own-regions")}, so an older Core never loads this class or the guard.
 */
final class EditGuardLink {
    static final String CAPABILITY = "edit-ask-own-regions";

    private EditGuardLink() {}

    static AutoCloseable register(org.bukkit.plugin.Plugin plugin, API core, Guard guard) {
        ProtectEditGuard edits = new ProtectEditGuard(guard, Bukkit::getPlayer, core.area().regions(), plugin.getName());
        return core.area().editGuards().registerOwnRegions(plugin, edits);
    }
}
