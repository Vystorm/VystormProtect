package at.esoren.vystormprotect;

import Vystorm.vystorm_core._uiMethods.menu.MenuCategory;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.Panel;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.PanelContext;
import Vystorm.vystorm_core.panel.PanelOpenResult;
import Vystorm.vystorm_core.panel.PanelSpec;
import Vystorm.vystorm_core.panel.Panels;
import Vystorm.vystorm_core.panel.PanelsInterface;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.panel.Ui;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.UnaryOperator;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** Who may open the protection menu and act on an area: admins, and managers of their own areas. Any thread (reads permissions and area data only). */
final class PanelAccess {
    private PanelAccess() {}

    static boolean admin(Player p) { return p != null && p.hasPermission(ProtectPlugin.ADMIN); }

    static boolean managesAny(Collection<Area> areas, Player p) {
        if (p == null) return false;
        for (Area a : areas) if (manager(p, a)) return true;
        return false;
    }

    /** In the built-in manager group, holding {@code vystormprotect.manage.<area>}, or in a group of the area with the menu right. */
    static boolean manager(Player p, Area a) {
        return p != null && a != null && (a.managedBy(p.getUniqueId()) || p.hasPermission(ProtectPlugin.manageNode(a.name())) || ProtectPanels.MANAGES.test(p, a));
    }

    /** Admins may do everything; managers what is not {@code adminOnly}, in their own areas. */
    static boolean allowed(Player p, Area a, boolean adminOnly) {
        return a != null && (admin(p) || !adminOnly && manager(p, a));
    }

    /** The areas the viewer may open, in decision order. */
    static List<Area> visible(Collection<Area> all, Player p) {
        List<Area> out = new ArrayList<>();
        for (Area a : AreaIndex.of(all).areas()) if (allowed(p, a, false)) out.add(a);
        return out;
    }

    /** The first of the areas that contains the viewer, or null. */
    static Area standing(List<Area> areas, Player p) {
        Location l = p == null ? null : p.getLocation();
        if (l == null || l.getWorld() == null) return null;
        for (Area a : areas) if (a.world().equals(l.getWorld().getName()) && a.contains(l.getBlockX(), l.getBlockY(), l.getBlockZ())) return a;
        return null;
    }

    /** The remembered area when the viewer may still open it, else the one they stand in, else the first. */
    static Area chosen(List<Area> areas, String remembered, Area here) {
        for (Area a : areas) if (a.name().equals(remembered)) return a;
        if (here != null) return here;
        return areas.isEmpty() ? null : areas.getFirst();
    }
}
