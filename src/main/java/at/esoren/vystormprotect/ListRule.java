package at.esoren.vystormprotect;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * List flags of an area. Block lists: in {@code allow} mode the listed materials may be placed or broken even where
 * {@code build} is denied for the player, in {@code deny} mode they are refused even where building is allowed. The
 * item list refuses using the listed items. Effects are given on entry (name or name:level). Commands: blocked lists
 * the refused commands, allowed (when not empty) the only ones that work inside. The bypass toggle lifts every list
 * except the effects. Spawn lists: in {@code allow} mode the listed mob types (or spawn reasons) spawn even where
 * monster-spawn or animal-spawn is denied, in {@code deny} mode they never spawn naturally.
 */
enum ListRule {
    BLOCK_PLACE("block-place", Kind.MATERIAL, true),
    BLOCK_BREAK("block-break", Kind.MATERIAL, true),
    ITEM_USE("item-use", Kind.MATERIAL, false),
    EFFECTS("effects", Kind.EFFECT, false),
    COMMANDS_BLOCKED("commands-blocked", Kind.COMMAND, false),
    COMMANDS_ALLOWED("commands-allowed", Kind.COMMAND, false),
    // 0.4.0: natural spawns (commands, plugins and spawn eggs are never refused by these)
    SPAWN_TYPES("spawn-types", Kind.ENTITY, true),
    SPAWN_REASONS("spawn-reasons", Kind.REASON, true);

    enum Kind { MATERIAL, EFFECT, COMMAND, ENTITY, REASON }

    static final int MAX_ITEMS = 64;

    final String key;
    final Kind kind;
    /** Whether the list has a mode (allow or deny); the others are always what their name says. */
    final boolean moded;

    ListRule(String key, Kind kind, boolean moded) {
        this.key = key;
        this.kind = kind;
        this.moded = moded;
    }

    static ListRule byKey(String key) {
        if (key == null) return null;
        String k = key.trim().toLowerCase(Locale.ROOT);
        for (ListRule r : values()) if (r.key.equals(k)) return r;
        return null;
    }

    /** One list with its mode ({@code true} = allow list). Items are stored in their normal form. */
    record Value(boolean allow, List<String> items) {
        Value {
            Set<String> seen = new LinkedHashSet<>();
            if (items != null) for (String i : items) if (i != null && !i.isBlank()) seen.add(i.trim());
            items = List.copyOf(new ArrayList<>(seen).subList(0, Math.min(seen.size(), MAX_ITEMS)));
        }

        static final Value EMPTY = new Value(false, List.of());

        boolean contains(String item) { return items.contains(item); }

        Value with(String item) {
            List<String> next = new ArrayList<>(items);
            if (!next.contains(item)) next.add(item);
            return new Value(allow, next);
        }

        Value without(String item) {
            List<String> next = new ArrayList<>(items);
            next.remove(item);
            return new Value(allow, next);
        }

        Value withAllow(boolean mode) { return new Value(mode, items); }
    }

    /**
     * The normal form of one typed item, or null when it is not one: materials and effects upper or lower case as Bukkit
     * names them ({@code stone}, {@code minecraft:stone} = {@code STONE}; effects {@code speed} or {@code speed:2}),
     * commands without the slash and namespace ({@code /essentials:home} = {@code home}). Materials and effects are
     * checked against the server by the caller.
     */
    String normalise(String text) {
        if (text == null) return null;
        String t = text.trim().toLowerCase(Locale.ROOT);
        if (t.isEmpty()) return null;
        switch (kind) {
            case MATERIAL, ENTITY, REASON -> {
                if (t.startsWith("minecraft:")) t = t.substring(10);
                return t.matches("[a-z0-9_]{1,64}") ? t.toUpperCase(Locale.ROOT) : null;
            }
            case EFFECT -> {
                if (t.startsWith("minecraft:")) t = t.substring(10);
                if (!t.matches("[a-z0-9_]{1,64}(:[1-9][0-9]?)?")) return null;
                return t.contains(":") ? t : t + ":1";
            }
            default -> {
                if (t.startsWith("/")) t = t.substring(1);
                int colon = t.indexOf(':');
                if (colon >= 0 && colon < t.length() - 1 && !t.substring(0, colon).contains(" ")) t = t.substring(colon + 1);

                return t.matches("[a-z0-9_.-]{1,64}") ? t : null;
            }
        }
    }

    /** The command a chat line runs ({@code /tp a b} = {@code tp}, {@code /minecraft:tp} = {@code tp}). */
    static String command(String message) { return message == null ? null : COMMANDS_BLOCKED.normalise(message.trim().split("\\s+", 2)[0]); }
}
