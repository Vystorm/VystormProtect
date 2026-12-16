package at.esoren.vystormprotect;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Every flag. {@link #key} is the name in areas.yml, in commands and in the published Core region; {@link #alias} the
 * name the other Vystorm plugins already read (published too, with the same value). {@link #player} flags are actions
 * of a player: the bypass toggle lifts them. {@link #yields} flags are left to the plugin of a region kind listed in the
 * area's {@code yield-to} (Estates plots).
 *
 * <p>A flag may have a {@link #parent()} in the same menu group: while the child is not set (inherit) in one rule set
 * (everyone, a subject, a group, a player entry), the parent's state in that same rule set counts for it; a child that
 * is set wins over its parent. Parents are declared before their children.
 */
enum Flag {
    BUILD("build", Group.BUILDING, "build", true, true),
    CROP_TRAMPLE("crop-trample", Group.BUILDING, null, true, true),
    VEHICLES_BREAK("vehicles-break", Group.BUILDING, null, true, true),
    INTERACT_CONTAINERS("interact-containers", Group.INTERACTION, "interact", true, true),
    INTERACT_DOORS("interact-doors", Group.INTERACTION, null, true, true),
    INTERACT_BUTTONS("interact-buttons", Group.INTERACTION, null, true, true),
    INTERACT_REDSTONE("interact-redstone", Group.INTERACTION, null, true, true),
    USE_ITEMS("use-items", Group.INTERACTION, null, true, true),
    FRAMES_STANDS("frames-stands", Group.INTERACTION, null, true, true),
    ITEM_DROP("item-drop", Group.INTERACTION, null, true, true),
    ITEM_PICKUP("item-pickup", Group.INTERACTION, null, true, true),
    PVP("pvp", Group.COMBAT, "pvp", false, false),
    DAMAGE("damage", Group.COMBAT, "monster-damage", false, false),
    ANIMALS_HURT("animals-hurt", Group.COMBAT, null, true, true),
    HUNGER("hunger", Group.COMBAT, null, false, false),
    MONSTER_SPAWN("monster-spawn", Group.MOBS, "mob-spawn", false, false),
    ENTITY_GRIEF("entity-grief", Group.MOBS, null, false, false),
    EXPLOSIONS_BLOCKS("explosions-blocks", Group.ENVIRONMENT, "explosions", false, false),
    FIRE("fire", Group.ENVIRONMENT, null, false, false),
    FLUID_INFLOW("fluid-inflow", Group.ENVIRONMENT, null, false, false),
    PISTONS_CROSS("pistons-cross", Group.ENVIRONMENT, null, false, false),
    DISPENSE_IN("dispense-in", Group.ENVIRONMENT, null, false, false),
    HOPPER_OUT("hopper-out", Group.ENVIRONMENT, null, false, false),
    PORTALS_CREATE("portals-create", Group.ENVIRONMENT, null, false, false),
    LEAF_DECAY("leaf-decay", Group.ENVIRONMENT, null, false, false),
    WINTER("winter", Group.ENVIRONMENT, null, false, false),
    ELYTRA("elytra", Group.MOVEMENT, null, true, false),
    PEARLS("pearls", Group.MOVEMENT, null, true, false),
    ENTRY_MESSAGES("entry-messages", Group.MESSAGES, null, false, false),
    // ---- 0.3.0 (never set by the presets of 0.1.0; INHERIT until an admin sets them) ----
    ENTRY("entry", Group.MOVEMENT, null, true, false, 3),
    EXIT("exit", Group.MOVEMENT, null, true, false, 3),
    ENTRY_VEHICLE("entry-vehicle", Group.MOVEMENT, null, true, false, 3),
    EXIT_VEHICLE("exit-vehicle", Group.MOVEMENT, null, true, false, 3),
    ENTRY_TELEPORT("entry-teleport", Group.MOVEMENT, null, true, false, 3),
    EXIT_TELEPORT("exit-teleport", Group.MOVEMENT, null, true, false, 3),
    CHORUS_FRUIT("chorus-fruit", Group.MOVEMENT, null, true, false, 3),
    FLIGHT("flight", Group.MOVEMENT, null, true, false, 3),
    RIPTIDE("riptide", Group.MOVEMENT, null, true, false, 3),
    VEHICLE_PLACE("vehicle-place", Group.MOVEMENT, null, true, false, 3),
    MOUNT("mount", Group.MOVEMENT, null, true, false, 3),
    FALL_DAMAGE("fall-damage", Group.PLAYER, null, false, false, 3),
    INVINCIBLE("invincible", Group.PLAYER, null, false, false, 3),
    KEEP_INVENTORY("keep-inventory", Group.PLAYER, null, false, false, 3),
    KEEP_XP("keep-xp", Group.PLAYER, null, false, false, 3),
    CHAT_SEND("chat-send", Group.PLAYER, null, true, false, 3),
    CHAT_RECEIVE("chat-receive", Group.PLAYER, null, false, false, 3),
    // ---- 0.4.0: blocks and items (children follow their parent while they are not set) ----
    BUCKET_FILL("bucket-fill", Group.BUILDING, true, true, "build"),
    BUCKET_EMPTY("bucket-empty", Group.BUILDING, true, true, "build"),
    WORKSTATIONS("workstations", Group.INTERACTION, true, true, "interact-containers"),
    ANVIL("anvil", Group.INTERACTION, true, true, "workstations"),
    ENCHANTING_TABLE("enchanting-table", Group.INTERACTION, true, true, "workstations"),
    CRAFTING_TABLE("crafting-table", Group.INTERACTION, true, true, "workstations"),
    BREWING_STAND("brewing-stand", Group.INTERACTION, true, true, "workstations"),
    FURNACES("furnaces", Group.INTERACTION, true, true, "workstations"),
    LECTERN_TAKE("lectern-take", Group.INTERACTION, true, true, "interact-containers"),
    RESPAWN_ANCHOR("respawn-anchor", Group.INTERACTION, true, true, "interact-containers"),
    ENDER_CHEST("ender-chest", Group.INTERACTION, true, true, null),
    BED("bed", Group.INTERACTION, true, true, null),
    SPAWN_EGGS("spawn-eggs", Group.INTERACTION, true, true, "use-items"),
    BONE_MEAL("bone-meal", Group.INTERACTION, true, true, "use-items"),
    FLINT_AND_STEEL("flint-and-steel", Group.INTERACTION, true, true, "use-items"),
    FIRE_CHARGE("fire-charge", Group.INTERACTION, true, true, "use-items"),
    FRAME_ROTATE("frame-rotate", Group.INTERACTION, true, true, "frames-stands"),
    ARMOR_STAND_USE("armor-stand-use", Group.INTERACTION, true, true, "frames-stands"),
    FIREWORKS("fireworks", Group.ITEMS, true, false, null),
    THROW_ITEMS("throw-items", Group.ITEMS, true, false, null),
    FISHING("fishing", Group.ITEMS, true, false, null),
    VILLAGER_TRADING("villager-trading", Group.CREATURES, true, true, null),
    SHEARING("shearing", Group.CREATURES, true, true, null),
    MILKING("milking", Group.CREATURES, true, true, null),
    LEASH("leash", Group.CREATURES, true, true, null),
    NAME_TAG("name-tag", Group.CREATURES, true, true, null),
    // ---- 0.4.0: combat and mobs ----
    HURT_VILLAGERS("hurt-villagers", Group.COMBAT, true, true, "animals-hurt"),
    HURT_MONSTERS("hurt-monsters", Group.COMBAT, true, true, null),
    HURT_GOLEMS("hurt-golems", Group.COMBAT, true, true, null),
    PHANTOM_SPAWN("phantom-spawn", Group.MOBS, false, false, "monster-spawn"),
    PATROL_SPAWN("patrol-spawn", Group.MOBS, false, false, "monster-spawn"),
    ANIMAL_SPAWN("animal-spawn", Group.MOBS, false, false, null),
    TRADER_SPAWN("trader-spawn", Group.MOBS, false, false, null),
    RAIDS("raids", Group.MOBS, false, false, null),
    CREEPER_BLOCKS("creeper-blocks", Group.MOBS, false, false, "entity-grief"),
    ENDERMAN_PICKUP("enderman-pickup", Group.MOBS, false, false, "entity-grief"),
    WITHER_BLOCKS("wither-blocks", Group.MOBS, false, false, "entity-grief"),
    GHAST_BLOCKS("ghast-blocks", Group.MOBS, false, false, "entity-grief"),
    DRAGON_BLOCKS("dragon-blocks", Group.MOBS, false, false, "entity-grief"),
    RAVAGER_BLOCKS("ravager-blocks", Group.MOBS, false, false, "entity-grief"),
    ZOMBIE_DOORS("zombie-doors", Group.MOBS, false, false, "entity-grief"),
    SILVERFISH_BLOCKS("silverfish-blocks", Group.MOBS, false, false, "entity-grief"),
    SNOW_GOLEM_TRAIL("snow-golem-trail", Group.MOBS, false, false, "entity-grief"),
    MOB_PICKUP("mob-pickup", Group.MOBS, false, false, "entity-grief"),
    VILLAGER_FARMING("villager-farming", Group.MOBS, false, false, "entity-grief"),
    SHEEP_EAT_GRASS("sheep-eat-grass", Group.MOBS, false, false, "entity-grief"),
    // ---- 0.4.0: environment and world ----
    TNT("tnt", Group.ENVIRONMENT, false, false, "explosions-blocks"),
    LAVA_FIRE("lava-fire", Group.ENVIRONMENT, false, false, "fire"),
    LIGHTNING_FIRE("lightning-fire", Group.ENVIRONMENT, false, false, "fire"),
    LIGHTNING("lightning", Group.ENVIRONMENT, false, false, null),
    PORTAL_USE("portal-use", Group.ENVIRONMENT, true, false, null),
    FALLING_BLOCKS_IN("falling-blocks-in", Group.ENVIRONMENT, false, false, null),
    GROWTH_IN("growth-in", Group.ENVIRONMENT, false, false, null),
    SPONGES_IN("sponges-in", Group.ENVIRONMENT, false, false, null),
    DRAGON_EGG("dragon-egg", Group.ENVIRONMENT, false, false, null),
    ICE_FORM("ice-form", Group.WORLD, false, false, null),
    ICE_MELT("ice-melt", Group.WORLD, false, false, null),
    SNOW_FORM("snow-form", Group.WORLD, false, false, null),
    SNOW_MELT("snow-melt", Group.WORLD, false, false, null),
    FROST_WALKER("frost-walker", Group.WORLD, true, false, null),
    GRASS_SPREAD("grass-spread", Group.WORLD, false, false, null),
    MYCELIUM_SPREAD("mycelium-spread", Group.WORLD, false, false, null),
    VINE_SPREAD("vine-spread", Group.WORLD, false, false, null),
    SCULK_SPREAD("sculk-spread", Group.WORLD, false, false, null),
    MUSHROOM_SPREAD("mushroom-spread", Group.WORLD, false, false, null),
    CROP_GROWTH("crop-growth", Group.WORLD, false, false, null),
    CORAL_DEATH("coral-death", Group.WORLD, false, false, null),
    BLOCK_FADE("block-fade", Group.WORLD, false, false, null),
    // ---- 0.10.0: end crystals (WorldGuard users asked for this for years) ----
    END_CRYSTALS("end-crystals", Group.ENVIRONMENT, false, false, "explosions-blocks");

    /** Flags where ALLOW switches something on for the player (they deny nothing). */
    static final java.util.Set<Flag> TURNS_ON = java.util.EnumSet.of(INVINCIBLE, KEEP_INVENTORY, KEEP_XP, FLIGHT);

    /** The menu sections, in this order. */
    enum Group {
        BUILDING, INTERACTION, ITEMS, CREATURES, COMBAT, MOBS, ENVIRONMENT, WORLD, MOVEMENT, PLAYER, MESSAGES;

        String key() { return name().toLowerCase(java.util.Locale.ROOT); }

        List<Flag> flags() { return java.util.Arrays.stream(Flag.values()).filter(f -> f.group == this).toList(); }

        /** The flags in menu order: every parent followed by its children (and theirs). */
        List<Flag> ordered() {
            List<Flag> out = new ArrayList<>();
            for (Flag f : flags()) if (f.parent() == null || f.parent().group != this) add(f, out);
            return out;
        }

        private void add(Flag f, List<Flag> out) {
            out.add(f);
            for (Flag c : f.children()) if (c.group == this) add(c, out);
        }
    }

    final String key;
    final Group group;
    /** The second name in the published region (family vocabulary), or null. */
    final String alias;
    final boolean player;
    final boolean yields;
    /** The version that brought the flag; the presets of 0.1.0 set only the flags of version 1. */
    final int since;
    private final String parentKey;

    Flag(String key, Group group, String alias, boolean player, boolean yields) { this(key, group, alias, player, yields, 1); }

    Flag(String key, Group group, String alias, boolean player, boolean yields, int since) { this(key, group, alias, player, yields, since, null); }

    Flag(String key, Group group, boolean player, boolean yields, String parentKey) { this(key, group, null, player, yields, 4, parentKey); }

    Flag(String key, Group group, String alias, boolean player, boolean yields, int since, String parentKey) {
        this.key = key;
        this.group = group;
        this.alias = alias;
        this.player = player;
        this.yields = yields;
        this.since = since;
        this.parentKey = parentKey;
    }

    /** The flags of the first version. */
    static List<Flag> classic() { return java.util.Arrays.stream(values()).filter(f -> f.since == 1).toList(); }

    String key() { return key; }

    private static final Map<String, Flag> BY_KEY = new HashMap<>();
    private static final Flag[] PARENT = new Flag[values().length];
    private static final Flag[][] CHILDREN = new Flag[values().length][];
    private static final int[] DEPTH = new int[values().length];
    static {
        for (Flag f : values()) BY_KEY.put(f.key, f);
        for (Flag f : values()) {
            if (f.parentKey == null) continue;
            Flag p = BY_KEY.get(f.parentKey);
            if (p == null || p.ordinal() >= f.ordinal()) throw new IllegalStateException("parent of " + f.key + " must be declared before it: " + f.parentKey);
            PARENT[f.ordinal()] = p;
        }
        for (Flag f : values()) {
            List<Flag> c = new ArrayList<>();
            for (Flag x : values()) if (PARENT[x.ordinal()] == f) c.add(x);
            CHILDREN[f.ordinal()] = c.toArray(new Flag[0]);
            DEPTH[f.ordinal()] = PARENT[f.ordinal()] == null ? 0 : DEPTH[PARENT[f.ordinal()].ordinal()] + 1;
        }
    }

    /** The flag whose state counts while this one is not set, or null. */
    Flag parent() { return PARENT[ordinal()]; }

    /** The flags that follow this one while they are not set. */
    List<Flag> children() { return List.of(CHILDREN[ordinal()]); }

    /** 0 for a flag without a parent, 1 for a child, 2 for a child of a child. */
    int depth() { return DEPTH[ordinal()]; }

    /**
     * One rule set as a table by ordinal with the parents filled in: a flag that is not set takes its parent's state
     * (after the parent's own parent was filled in). Built off the hot path.
     */
    static FlagState[] table(Map<Flag, FlagState> set) {
        FlagState[] t = new FlagState[values().length];
        for (Flag f : values()) {
            FlagState s = set == null ? null : set.get(f);
            if (s == null || s == FlagState.INHERIT) s = f.parent() == null ? FlagState.INHERIT : t[f.parent().ordinal()];
            t[f.ordinal()] = s;
        }
        return t;
    }

    /** Null for an unknown key. */
    static Flag byKey(String key) { return key == null ? null : BY_KEY.get(key.trim().toLowerCase(java.util.Locale.ROOT)); }

    static List<String> keys() { return java.util.Arrays.stream(values()).map(Flag::key).toList(); }
}
