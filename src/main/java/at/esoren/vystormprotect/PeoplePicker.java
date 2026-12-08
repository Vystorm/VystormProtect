package at.esoren.vystormprotect;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.lang.Lang;
import Vystorm.vystorm_core.panel.PanelAction;
import Vystorm.vystorm_core.panel.Result;
import Vystorm.vystorm_core.picker.PickReturn;
import Vystorm.vystorm_core.picker.PickedPlayer;
import Vystorm.vystorm_core.picker.PlayerPick;
import Vystorm.vystorm_core.picker.PlayerSource;
import java.util.List;
import org.bukkit.entity.Player;

/**
 * "Add player" of the People tab through Core's player picker (tabs Online, Nearby, Recent, Search; Core 0.71.0,
 * capability {@code player-picker}). Players who are already people of the area are not listed; the chosen ones become
 * builders, as the old online rows and the typed name did. The pick comes back to the menu, which shows the same area
 * on the People tab (both live in {@link MenuState}, so the screen and the chest fallback agree).
 * <p>Names Core 0.71.0 types: reached only after {@link ProtectPlugin#picker()} said yes.
 */
final class PeoplePicker {
    static final String CAPABILITY = "player-picker";
    /** At most this many players in one pick (and never more than the area still has room for). */
    static final int MAX_PICK = 10;

    private PeoplePicker() {}

    /** Whether Core's pickers are switched on ({@code pickers.enabled}). */
    static boolean available(API core) { return core.gui().pickers().available(); }

    /** How many players one pick may tick: the room left in the area, at most {@link #MAX_PICK}, at least 1. */
    static int room(Area a) { return Math.max(1, Math.min(MAX_PICK, Area.MAX_MEMBERS - a.withoutExpired(System.currentTimeMillis() / 1000).members().size())); }

    static PlayerPick pick(ProtectPlugin plugin, String area) {
        Lang lang = plugin.lang();
        Area a = plugin.area(area);
        return PlayerPick.builder(lang.ref("menu.add-pick-title"))
                .subtitle(lang.ref("menu.add-pick-sub"))
                .sources(PlayerSource.ONLINE, PlayerSource.NEARBY, PlayerSource.RECENT, PlayerSource.SEARCH)
                .includeSelf(true)
                .filter((viewer, c) -> { Area now = plugin.area(area); return now == null || !now.withoutExpired(System.currentTimeMillis() / 1000).isMember(c.id()); })
                .multiple(a == null ? 1 : room(a))
                .confirmLabel(lang.ref("menu.add-pick-confirm"))
                .onPick((viewer, picks) -> {
                    List<PickedPlayer> chosen = List.copyOf(picks.chosen());
                    if (chosen.size() <= 1) return add(plugin, viewer, area, chosen);
                    plugin.core().tasks().of(plugin.owner, "batch-access").later(1, () -> batch(plugin, viewer, area, chosen));
                    return Result.ok();
                })
                .build();
    }

    /** The picked players become builders of the area; the answer is the status line of the menu it returns to. */
    static Result add(ProtectPlugin plugin, Player viewer, String area, List<PickedPlayer> chosen) {
        Lang lang = plugin.lang();
        Area a = plugin.area(area);
        if (a == null) return Result.ok(lang.plain(viewer, "unknown-area", "area", area));
        if (!plugin.isEnabled() || !ProtectPanels.allowed(viewer, a, false)) return Result.ok(lang.plain(viewer, "no-permission"));
        MenuState state = plugin.panels().state();
        state.select(viewer.getUniqueId(), area);
        state.page(viewer.getUniqueId(), MenuState.Page.PEOPLE);
        String last = null;
        int added = 0;
        for (PickedPlayer c : chosen) {
            Area now = plugin.area(area);
            if (now == null || now.withoutExpired(System.currentTimeMillis() / 1000).isMember(c.id())) continue;
            if (plugin.addMember(viewer, area, c.id(), c.name(), Member.Role.BUILDER)) { added++; last = c.name(); }
        }
        String role = lang.plain(viewer, "role.builder");
        if (added == 1) return Result.ok(lang.plain(viewer, "member-added", "player", last, "area", area, "role", role));
        if (added > 1) return Result.ok(lang.plain(viewer, "members-added", "count", added, "area", area, "role", role));
        return Result.ok();
    }

    private static void batch(ProtectPlugin plugin, Player viewer, String name, List<PickedPlayer> chosen) {
        if (!viewer.isOnline() || !ProtectPanels.allowed(viewer, plugin.area(name), false)) return;
        var lang = plugin.lang();
        plugin.core().dialogs().prompt(plugin.owner, viewer, lang.ref("menu.add-pick-title"), lang.ref("batch-grant-input"), "builder forever", input -> {
            String[] parts = input.trim().split("\\s+", 2);
            Member.Role role = Member.Role.parse(parts[0]);
            long duration = parts.length == 2 ? ProtectPlugin.length(parts[1]) : -1;
            if (role == null || duration < 0) { lang.send(viewer, "batch-grant-input"); return; }
            long now = System.currentTimeMillis() / 1000;
            long end = duration == 0 ? 0 : now + duration;
            if (plugin.change(viewer, name, original -> {
                Area area = original.withoutExpired(now);
                for (PickedPlayer p : chosen) {
                    if (area.isMember(p.id())) continue;
                    if (area.members().size() >= Area.MAX_MEMBERS) { lang.send(viewer, "members-full", "max", Area.MAX_MEMBERS); return null; }
                    area = area.withMember(new Member(p.id(), p.name(), role, end));
                }
                return area;
            })) plugin.panels().open(viewer, name, MenuState.Page.PEOPLE);
        }, () -> plugin.panels().open(viewer, name, MenuState.Page.PEOPLE),
                p -> p.isOnline() && ProtectPanels.allowed(p, plugin.area(name), false));
    }

    /** From the screen menu (a panel button): Core opens the picker and comes back to this panel. */
    static Result start(ProtectPlugin plugin, PanelAction action, String area) {
        return plugin.core().gui().pickers().players(action, pick(plugin, area));
    }

    /** From the chest menu: the pick comes back to the one menu (a screen if it can open now, else the chest). */
    static void start(ProtectPlugin plugin, Player viewer, String area) {
        plugin.core().gui().pickers().players(plugin.owner, viewer, pick(plugin, area), PickReturn.panel(plugin.owner, ProtectPanels.PANEL, ""));
    }
}
