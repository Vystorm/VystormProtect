package at.esoren.vystormprotect;

import Vystorm.vystorm_core.combat.CombatRegistry;
import org.bukkit.Location;
import org.bukkit.entity.Player;

/**
 * The pvp flag as a Core {@link CombatRegistry} policy: a harmful hit is DENY when the attacker or the target stands in
 * an area that denies pvp. Healing and buffs (SUPPORT) pass. ALLOW is never returned, so another plugin's refusal is
 * never lifted.
 */
final class PvpPolicy implements CombatRegistry.Policy {
    static final String ID = "vystormprotect-areas";
    private final Guard guard;

    PvpPolicy(Guard guard) { this.guard = guard; }

    @Override public String id() { return ID; }

    /** Above the usual duel and party policies: a protected spawn stays free of PvP. */
    @Override public int priority() { return 900; }

    @Override public CombatRegistry.Decision evaluate(CombatRegistry.Context context) {
        if (context == null || !context.harmful()) return CombatRegistry.Decision.PASS;
        return denied(context.attacker()) || denied(context.target()) ? CombatRegistry.Decision.DENY : CombatRegistry.Decision.PASS;
    }

    private boolean denied(Player player) {
        if (player == null) return false;
        Location l = player.getLocation();
        return l != null && guard.denied(null, Flag.PVP, l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }
}
