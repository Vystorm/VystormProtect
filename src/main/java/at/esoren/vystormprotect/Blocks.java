package at.esoren.vystormprotect;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Material;

/**
 * What a right click on a block or with an item does, read from the material NAME (names that differ between
 * Paper 1.20.6 and 26.x are never touched as constants). Cached per material after the first look.
 */
final class Blocks {
    enum Use { NONE, CONTAINER, DOOR, BUTTON, REDSTONE, TRAMPLE, SIGN, BUILD, STATION, ANVIL, ENCHANTING, CRAFTING, BREWING, FURNACE,
        LECTERN, ANCHOR, ENDER_CHEST, BED }

    private static final Set<String> CONTAINERS = Set.of("CHEST", "TRAPPED_CHEST", "BARREL", "HOPPER", "DISPENSER", "DROPPER",
            "CRAFTER", "CHISELED_BOOKSHELF", "JUKEBOX", "DECORATED_POT", "COMPOSTER", "FLOWER_POT", "CAULDRON", "WATER_CAULDRON",
            "LAVA_CAULDRON", "POWDER_SNOW_CAULDRON", "BEACON", "CAMPFIRE", "SOUL_CAMPFIRE");
    private static final Set<String> STATIONS = Set.of("GRINDSTONE", "STONECUTTER", "LOOM", "CARTOGRAPHY_TABLE", "SMITHING_TABLE");
    private static final Set<String> FURNACES = Set.of("FURNACE", "BLAST_FURNACE", "SMOKER");
    private static final Set<String> REDSTONE = Set.of("LEVER", "REPEATER", "COMPARATOR", "DAYLIGHT_DETECTOR",
            "NOTE_BLOCK", "REDSTONE_WIRE");
    private static final Set<String> TRAMPLE = Set.of("FARMLAND", "TURTLE_EGG", "SNIFFER_EGG");
    private static final Set<String> BUILD = Set.of("DRAGON_EGG", "SWEET_BERRY_BUSH", "CAVE_VINES", "CAVE_VINES_PLANT",
            "BEEHIVE", "BEE_NEST", "CAKE");
    private static final Set<String> SIGN_ITEMS = Set.of("GLOW_INK_SAC", "INK_SAC", "HONEYCOMB");

    private static final Map<Material, Use> USES = new ConcurrentHashMap<>();
    /** The flag of a risky item, empty for an item that is not risky. */
    private static final Map<Material, java.util.Optional<Flag>> ITEMS = new ConcurrentHashMap<>();
    private static final Map<Material, Boolean> SIGN = new ConcurrentHashMap<>();

    private Blocks() {}

    static Use use(Material type) { return type == null ? Use.NONE : USES.computeIfAbsent(type, t -> use(t.name())); }

    static Use use(String n) {
        if (n.equals("ANVIL") || n.equals("CHIPPED_ANVIL") || n.equals("DAMAGED_ANVIL")) return Use.ANVIL;
        if (n.equals("ENCHANTING_TABLE")) return Use.ENCHANTING;
        if (n.equals("CRAFTING_TABLE")) return Use.CRAFTING;
        if (n.equals("BREWING_STAND")) return Use.BREWING;
        if (FURNACES.contains(n)) return Use.FURNACE;
        if (STATIONS.contains(n)) return Use.STATION;
        if (n.equals("LECTERN")) return Use.LECTERN;
        if (n.equals("RESPAWN_ANCHOR")) return Use.ANCHOR;
        if (n.equals("ENDER_CHEST")) return Use.ENDER_CHEST;
        if (n.endsWith("_BED")) return Use.BED;
        if (CONTAINERS.contains(n) || n.endsWith("SHULKER_BOX") || n.endsWith("COPPER_CHEST") || n.startsWith("POTTED_")
                || n.endsWith("_SHELF")) return Use.CONTAINER;
        if (n.endsWith("_DOOR") || n.endsWith("_TRAPDOOR") || n.endsWith("_FENCE_GATE")) return Use.DOOR;
        if (n.endsWith("_BUTTON") || n.endsWith("_PRESSURE_PLATE")) return Use.BUTTON;
        if (REDSTONE.contains(n)) return Use.REDSTONE;
        if (TRAMPLE.contains(n)) return Use.TRAMPLE;
        if (n.endsWith("_SIGN")) return Use.SIGN;
        if (BUILD.contains(n) || n.endsWith("CANDLE_CAKE")) return Use.BUILD;
        return Use.NONE;
    }

    /** Items that change the world around the click: fire, growth, spawned entities. */
    static boolean risky(Material type) { return item(type) != null; }

    static boolean risky(String n) { return item(n) != null; }

    /** The flag of an item that changes the world around the click, or null: fire, growth, spawned entities. */
    static Flag item(Material type) {
        if (type == null) return null;
        return ITEMS.computeIfAbsent(type, t -> java.util.Optional.ofNullable(item(t.name()))).orElse(null);
    }

    static Flag item(String n) {
        return switch (n) {
            case "FLINT_AND_STEEL" -> Flag.FLINT_AND_STEEL;
            case "FIRE_CHARGE" -> Flag.FIRE_CHARGE;
            case "BONE_MEAL" -> Flag.BONE_MEAL;
            case "END_CRYSTAL", "ARMOR_STAND" -> Flag.USE_ITEMS;
            default -> n.endsWith("_SPAWN_EGG") ? Flag.SPAWN_EGGS : null;
        };
    }

    /** Items that change a sign when used on it (dyes, ink, wax). */
    static boolean signItem(Material type) { return type != null && SIGN.computeIfAbsent(type, t -> signItem(t.name())); }

    static boolean signItem(String n) { return SIGN_ITEMS.contains(n) || n.endsWith("_DYE"); }

    /** The interaction flag a block use falls under, or null. */
    static Flag flag(Use use) {
        return switch (use) {
            case CONTAINER -> Flag.INTERACT_CONTAINERS;
            case LECTERN -> Flag.INTERACT_CONTAINERS;   // reading; taking the book is lectern-take
            case STATION -> Flag.WORKSTATIONS;
            case ANVIL -> Flag.ANVIL;
            case ENCHANTING -> Flag.ENCHANTING_TABLE;
            case CRAFTING -> Flag.CRAFTING_TABLE;
            case BREWING -> Flag.BREWING_STAND;
            case FURNACE -> Flag.FURNACES;
            case ANCHOR -> Flag.RESPAWN_ANCHOR;
            case ENDER_CHEST -> Flag.ENDER_CHEST;
            case BED -> Flag.BED;
            case DOOR -> Flag.INTERACT_DOORS;
            case BUTTON -> Flag.INTERACT_BUTTONS;
            case REDSTONE -> Flag.INTERACT_REDSTONE;
            case TRAMPLE -> Flag.CROP_TRAMPLE;
            case BUILD -> Flag.BUILD;
            case SIGN, NONE -> null;
        };
    }

    /** Air by name (Material.isAir needs the server registry on Paper 26). */
    static boolean air(Material type) {
        if (type == null) return true;
        String n = type.name();
        return n.equals("AIR") || n.equals("CAVE_AIR") || n.equals("VOID_AIR");
    }

    static boolean fire(Material type) {
        if (type == null) return false;
        String n = type.name();
        return n.equals("FIRE") || n.equals("SOUL_FIRE");
    }
}
