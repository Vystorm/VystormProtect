package at.esoren.vystormprotect;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Flag sets an admin can apply in one step. {@code spawn} sets every flag; the others leave some flags unset (inherit)
 * so that the area below or vanilla decides.
 */
final class Presets {
    static final List<String> NAMES = List.of("spawn", "safe", "market", "arena");

    static final String LIVING = "safe-growth";
    static final List<String> OPTIONS = java.util.stream.Stream.concat(NAMES.stream(), java.util.stream.Stream.of(LIVING)).toList();
    static final List<Flag> LANDSCAPE = List.of(Flag.CROP_GROWTH, Flag.GRASS_SPREAD, Flag.MYCELIUM_SPREAD, Flag.VINE_SPREAD,
            Flag.MUSHROOM_SPREAD, Flag.SNOW_FORM, Flag.SNOW_MELT, Flag.ICE_FORM, Flag.ICE_MELT, Flag.BLOCK_FADE, Flag.CORAL_DEATH);

    private Presets() {}

    private static Map<Flag, FlagState> spawn() {
        Map<Flag, FlagState> m = new EnumMap<>(Flag.class);
        for (Flag f : Flag.values()) m.put(f, FlagState.DENY);
        for (Flag f : List.of(Flag.INTERACT_DOORS, Flag.INTERACT_BUTTONS, Flag.DAMAGE, Flag.HUNGER, Flag.LEAF_DECAY,
                Flag.ITEM_DROP, Flag.ITEM_PICKUP, Flag.ELYTRA, Flag.PEARLS, Flag.ENTRY_MESSAGES)) m.put(f, FlagState.ALLOW);
        // 0.3.0: what vanilla does (moving, chat, fall damage allowed; vehicle placing like building; the switches off)
        for (Flag f : List.of(Flag.ENTRY, Flag.EXIT, Flag.ENTRY_VEHICLE, Flag.EXIT_VEHICLE, Flag.ENTRY_TELEPORT, Flag.EXIT_TELEPORT,
                Flag.CHORUS_FRUIT, Flag.RIPTIDE, Flag.MOUNT, Flag.FALL_DAMAGE, Flag.CHAT_SEND, Flag.CHAT_RECEIVE)) m.put(f, FlagState.ALLOW);
        // 0.4.0: uses that change nothing in the area stay vanilla; everything that changes blocks or mobs is denied
        for (Flag f : List.of(Flag.ENDER_CHEST, Flag.BED, Flag.FIREWORKS, Flag.THROW_ITEMS, Flag.FISHING, Flag.VILLAGER_TRADING,
                Flag.HURT_MONSTERS, Flag.ANIMAL_SPAWN, Flag.PORTAL_USE)) m.put(f, FlagState.ALLOW);
        return following(m);
    }

    /**
     * Every flag keeps its entry; a child whose wanted state is what its parent gives is stored as INHERIT, so that it
     * follows the parent when an admin changes the parent later.
     */
    static Map<Flag, FlagState> following(Map<Flag, FlagState> want) {
        FlagState[] effective = Flag.table(want);
        Map<Flag, FlagState> out = new EnumMap<>(Flag.class);
        for (Flag f : Flag.values()) {
            FlagState s = want.getOrDefault(f, FlagState.INHERIT);
            if (f.parent() != null && s == effective[f.parent().ordinal()]) s = FlagState.INHERIT;
            out.put(f, s);
        }
        return out;
    }

    /** A new, changeable map; null for an unknown preset. */
    static Map<Flag, FlagState> of(String preset) {
        if (preset == null) return null;
        Map<Flag, FlagState> m = spawn();
        switch (preset) {
            case "spawn" -> { }
            case "safe", LIVING -> {
                // a safe zone: no PvP, no monsters, no griefing by the world; who may build is decided below
                for (Flag f : Flag.values()) if (f.player) m.remove(f);
                m.put(Flag.ENTRY_MESSAGES, FlagState.ALLOW);
                if (LIVING.equals(preset)) LANDSCAPE.forEach(m::remove);
            }
            case "market" -> m.put(Flag.INTERACT_CONTAINERS, FlagState.ALLOW);
            case "arena" -> {
                m.put(Flag.PVP, FlagState.ALLOW);
                m.put(Flag.ITEM_DROP, FlagState.DENY);
            }
            default -> { return null; }
        }
        return m;
    }

    /** The Core region kind a preset suggests: spawn for the spawn preset, safe for the others. */
    static String kindOf(String preset) { return "spawn".equals(preset) ? "spawn" : "safe"; }

    static Map<Flag, FlagState> view(String preset) {
        Map<Flag, FlagState> m = of(preset);
        return m == null ? null : Collections.unmodifiableMap(m);
    }
}
