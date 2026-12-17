package at.esoren.vystormprotect;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStages;
import java.util.List;
import java.util.Set;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.AbstractVillager;
import org.bukkit.entity.Ambient;
import org.bukkit.entity.Animals;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Ghast;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.WaterMob;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.SignChangeEvent;
import org.bukkit.event.block.SpongeAbsorbEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityBreakDoorEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityInteractEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerUnleashEntityEvent;
import org.bukkit.event.raid.RaidTriggerEvent;
import org.bukkit.event.vehicle.VehicleDamageEvent;
import org.bukkit.event.vehicle.VehicleDestroyEvent;
import org.bukkit.event.weather.LightningStrikeEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.projectiles.ProjectileSource;

/** Which protection flag an event touches: items, hurting, spawning, griefing, explosions, spreading and fading. Server thread (reads entity and block types). */
final class FlagRules {
    private FlagRules() {}

    /** The player behind a hit: the attacker itself, the shooter of a projectile, the igniter of TNT. */
    static Player playerOf(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile projectile) {
            ProjectileSource shooter = projectile.getShooter();
            if (shooter instanceof Player p) return p;
        }
        if (damager instanceof TNTPrimed tnt && tnt.getSource() instanceof Player p) return p;
        return null;
    }

    static boolean passive(Entity e) {
        return e instanceof Animals || e instanceof AbstractVillager || e instanceof WaterMob || e instanceof Ambient;
    }

    /** The flag of a right click with the item, or null: fireworks, then the risky items (fire, bone meal, eggs ...). */
    static Flag itemFlag(Material hand) {
        if (hand == null) return null;
        if (hand.name().equals("FIREWORK_ROCKET")) return Flag.FIREWORKS;
        return Blocks.item(hand);
    }

    /** The flag of a player hurting this mob, or null (players: PvP through Core). */
    static Flag hurtFlag(Entity victim) {
        if (victim instanceof AbstractVillager) return Flag.HURT_VILLAGERS;
        if (passive(victim)) return Flag.ANIMALS_HURT;
        if (ProtectHandlers.GOLEMS.contains(ProtectHandlers.type(victim))) return Flag.HURT_GOLEMS;
        if (victim instanceof Enemy) return Flag.HURT_MONSTERS;
        return null;
    }

    /** The flag of a natural spawn, or null when no flag is about it. */
    static Flag spawnFlag(Entity entity, String type, String reason) {
        if (reason.equals("PATROL")) return Flag.PATROL_SPAWN;
        if (type.equals("PHANTOM") && reason.equals("NATURAL")) return Flag.PHANTOM_SPAWN;
        if ((type.equals("WANDERING_TRADER") || type.equals("TRADER_LLAMA")) && reason.equals("NATURAL")) return Flag.TRADER_SPAWN;
        if (entity instanceof Enemy) return Flag.MONSTER_SPAWN;
        if (entity instanceof Animals && ProtectHandlers.NATURAL.contains(reason)) return Flag.ANIMAL_SPAWN;
        return null;
    }

    /** The flag of a mob changing a block (trampling aside). */
    static Flag griefFlag(EntityChangeBlockEvent e, Entity entity) {
        if (e instanceof EntityBreakDoorEvent) return Flag.ZOMBIE_DOORS;
        return switch (ProtectHandlers.type(entity)) {
            case "ENDERMAN" -> Flag.ENDERMAN_PICKUP;
            case "WITHER" -> Flag.WITHER_BLOCKS;
            case "RAVAGER" -> Flag.RAVAGER_BLOCKS;
            case "SILVERFISH" -> Flag.SILVERFISH_BLOCKS;
            case "SHEEP" -> Flag.SHEEP_EAT_GRASS;
            case "VILLAGER" -> Flag.VILLAGER_FARMING;
            default -> Flag.ENTITY_GRIEF;
        };
    }

    /** The flag about the blocks an exploding entity breaks; creepers, withers, ghasts and the dragon also obey explosions-blocks. */
    static Flag explosionFlag(Entity source) {
        return switch (ProtectHandlers.type(source)) {
            case "CREEPER" -> Flag.CREEPER_BLOCKS;
            case "TNT", "TNT_MINECART" -> Flag.TNT;
            case "END_CRYSTAL", "ENDER_CRYSTAL" -> Flag.END_CRYSTALS;
            case "WITHER", "WITHER_SKULL" -> Flag.WITHER_BLOCKS;
            case "ENDER_DRAGON" -> Flag.DRAGON_BLOCKS;
            default -> isCrystal(source) ? Flag.END_CRYSTALS
                    : source instanceof Fireball ball && ball.getShooter() instanceof Ghast ? Flag.GHAST_BLOCKS : Flag.EXPLOSIONS_BLOCKS;
        };
    }

    static boolean isCrystal(Entity e) { return e instanceof org.bukkit.entity.EnderCrystal; }

    /** The flag of a block spreading into the block, by what it becomes. */
    static Flag spreadFlag(Material next) {
        if (next == null) return null;
        return switch (next.name()) {
            case "FIRE", "SOUL_FIRE" -> Flag.FIRE;
            case "GRASS_BLOCK" -> Flag.GRASS_SPREAD;
            case "MYCELIUM" -> Flag.MYCELIUM_SPREAD;
            case "VINE", "CAVE_VINES", "WEEPING_VINES", "TWISTING_VINES", "GLOW_LICHEN" -> Flag.VINE_SPREAD;
            case "SCULK", "SCULK_VEIN", "SCULK_SENSOR", "SCULK_SHRIEKER" -> Flag.SCULK_SPREAD;
            case "BROWN_MUSHROOM", "RED_MUSHROOM" -> Flag.MUSHROOM_SPREAD;
            case "KELP", "BAMBOO", "CHORUS_FLOWER", "CHORUS_PLANT" -> Flag.CROP_GROWTH;
            default -> null;
        };
    }

    /** The flag of a block fading, by what it is; null for fire and frost walker ice, which always go. */
    static Flag fadeFlag(Material type) {
        if (type == null) return null;
        String n = type.name();
        return switch (n) {
            case "ICE" -> Flag.ICE_MELT;
            case "SNOW" -> Flag.SNOW_MELT;
            case "FIRE", "SOUL_FIRE", "FROSTED_ICE" -> null;
            default -> n.contains("CORAL") && !n.startsWith("DEAD_") ? Flag.CORAL_DEATH : Flag.BLOCK_FADE;
        };
    }
}
