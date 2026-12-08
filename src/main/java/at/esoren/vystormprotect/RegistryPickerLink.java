package at.esoren.vystormprotect;

import org.bukkit.entity.Player;

/** Optional Core registry picker. Callers on older Core versions can keep using typed entries. */
final class RegistryPickerLink {
    private RegistryPickerLink() {}

    static void open(ProtectPlugin plugin, Player player, String scope, boolean pub, ListRule rule, Runnable back) {
        var kind = switch (rule.kind) {
            case MATERIAL -> Vystorm.vystorm_core.compat.registry.RegistryKind.ITEM;
            case ENTITY -> Vystorm.vystorm_core.compat.registry.RegistryKind.ENTITY_TYPE;
            case EFFECT -> Vystorm.vystorm_core.compat.registry.RegistryKind.EFFECT;
            default -> throw new IllegalArgumentException(rule.key);
        };
        var selection = Vystorm.vystorm_core.picker.EntryPick.of(kind, plugin.lang().ref("list." + rule.key)).onPick((viewer, choice) -> {
            if (!AreaChest.listAllowed(plugin, viewer, scope, pub, rule)) return Vystorm.vystorm_core.panel.Result.error(plugin.lang().plain(viewer, "no-permission"));
            String item = choice.entry().shortId();
            if (rule.kind == ListRule.Kind.EFFECT) item += ":" + Math.max(1, choice.level());
            if (pub) plugin.publicList(viewer, rule.key, "add", item, scope);
            else plugin.list(viewer, scope, rule.key, "add", item);
            return Vystorm.vystorm_core.panel.Result.ok();
        }).build();
        var pickers = plugin.core().gui().pickers();
        var destination = Vystorm.vystorm_core.picker.PickReturn.to(p -> back.run());
        if (rule.kind == ListRule.Kind.MATERIAL) pickers.items(plugin.owner, player, selection, destination);
        else pickers.registry(plugin.owner, player, selection, destination);
    }
}
