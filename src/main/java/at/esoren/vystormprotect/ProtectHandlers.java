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

/**
 * Every rule as a deny-only handler at Core's PROTECT stage. A handler only ever cancels (or removes blocks from an
 * explosion, a growing tree or a sponge); it never un-cancels what another plugin denied. Lookups go through
 * {@link Guard}. Entity types, causes and states are read by NAME where they differ between Paper 1.20.6 and 26.x.
 */
final class ProtectHandlers {
    /** Tells a player once in a while that the area is protected. */
    @FunctionalInterface interface Notice {
        void denied(Player player);
        default void denied(Player player, Flag action, String scope) { denied(player); }
    }

    private static final Set<String> OWN_SPAWNS = Set.of("COMMAND", "CUSTOM", "SPAWNER_EGG");
    private static final Set<String> NATURAL = Set.of("NATURAL", "CHUNK_GEN");
    private static final Set<String> THROWN = Set.of("SNOWBALL", "EGG", "POTION", "SPLASH_POTION", "LINGERING_POTION", "TRIDENT",
            "EXPERIENCE_BOTTLE", "WIND_CHARGE");
    private static final Set<String> GOLEMS = Set.of("IRON_GOLEM", "SNOW_GOLEM", "COPPER_GOLEM");
    /** Where a falling block started (x, y, z), written when it appears; read when it lands. */
    static final NamespacedKey FALL_FROM = NamespacedKey.fromString("vystormprotect:fall-from");

    private final Guard guard;
    private final Notice notice;

    ProtectHandlers(Guard guard, Notice notice) {
        this.guard = guard;
        this.notice = notice;
    }

    void register(Plugin owner, EventStages stages) {
        stages.handle(owner, BlockPlaceEvent.class, EventStage.PROTECT, this::place);
        stages.handle(owner, BlockBreakEvent.class, EventStage.PROTECT, this::breaking);
        stages.handle(owner, PlayerBucketEmptyEvent.class, EventStage.PROTECT, this::bucketEmpty);
        stages.handle(owner, PlayerBucketFillEvent.class, EventStage.PROTECT, this::bucketFill);
        stages.handle(owner, HangingPlaceEvent.class, EventStage.PROTECT, this::hangingPlace);
        stages.handle(owner, HangingBreakEvent.class, EventStage.PROTECT, this::hangingBreak);
        stages.handle(owner, SignChangeEvent.class, EventStage.PROTECT, this::sign);
        // receiveCancelled: an air click arrives cancelled; the block and the item are judged separately
        stages.handle(owner, PlayerInteractEvent.class, EventStage.PROTECT, true, this::interact);
        stages.handle(owner, PlayerInteractEntityEvent.class, EventStage.PROTECT, this::interactEntity);
        stages.handle(owner, PlayerArmorStandManipulateEvent.class, EventStage.PROTECT, this::standUse);
        stages.handle(owner, PlayerShearEntityEvent.class, EventStage.PROTECT, this::shear);
        stages.handle(owner, PlayerLeashEntityEvent.class, EventStage.PROTECT, this::leash);
        stages.handle(owner, PlayerUnleashEntityEvent.class, EventStage.PROTECT, this::unleash);
        stages.handle(owner, PlayerTakeLecternBookEvent.class, EventStage.PROTECT, this::lectern);
        stages.handle(owner, ProjectileLaunchEvent.class, EventStage.PROTECT, this::launch);
        stages.handle(owner, PlayerFishEvent.class, EventStage.PROTECT, this::fish);
        stages.handle(owner, EntityDamageEvent.class, EventStage.PROTECT, this::damage);
        stages.handle(owner, VehicleDamageEvent.class, EventStage.PROTECT, this::vehicleDamage);
        stages.handle(owner, VehicleDestroyEvent.class, EventStage.PROTECT, this::vehicleDestroy);
        stages.handle(owner, CreatureSpawnEvent.class, EventStage.PROTECT, this::spawn);
        stages.handle(owner, RaidTriggerEvent.class, EventStage.PROTECT, this::raid);
        stages.handle(owner, EntityChangeBlockEvent.class, EventStage.PROTECT, this::entityChange);
        stages.handle(owner, EntityInteractEvent.class, EventStage.PROTECT, this::entityInteract);
        stages.handle(owner, EntityExplodeEvent.class, EventStage.PROTECT, this::entityExplode);
        stages.handle(owner, BlockExplodeEvent.class, EventStage.PROTECT, this::blockExplode);
        stages.handle(owner, TNTPrimeEvent.class, EventStage.PROTECT, this::tntPrime);
        stages.handle(owner, BlockIgniteEvent.class, EventStage.PROTECT, this::ignite);
        stages.handle(owner, BlockBurnEvent.class, EventStage.PROTECT, this::burn);
        stages.handle(owner, BlockSpreadEvent.class, EventStage.PROTECT, this::spread);
        stages.handle(owner, BlockFormEvent.class, EventStage.PROTECT, this::form);
        stages.handle(owner, BlockFadeEvent.class, EventStage.PROTECT, this::fade);
        stages.handle(owner, BlockGrowEvent.class, EventStage.PROTECT, this::grow);
        stages.handle(owner, StructureGrowEvent.class, EventStage.PROTECT, this::structure);
        stages.handle(owner, SpongeAbsorbEvent.class, EventStage.PROTECT, this::sponge);
        stages.handle(owner, LightningStrikeEvent.class, EventStage.PROTECT, this::lightning);
        stages.handle(owner, BlockFromToEvent.class, EventStage.PROTECT, this::flow);
        stages.handle(owner, BlockPistonExtendEvent.class, EventStage.PROTECT, this::pistonExtend);
        stages.handle(owner, BlockPistonRetractEvent.class, EventStage.PROTECT, this::pistonRetract);
        stages.handle(owner, BlockDispenseEvent.class, EventStage.PROTECT, this::dispense);
        stages.handle(owner, InventoryMoveItemEvent.class, EventStage.PROTECT, this::hopper);
        stages.handle(owner, PortalCreateEvent.class, EventStage.PROTECT, this::portal);
        stages.handle(owner, PlayerPortalEvent.class, EventStage.PROTECT, this::portalUse);
        stages.handle(owner, EntityPortalEvent.class, EventStage.PROTECT, this::entityPortal);
        stages.handle(owner, FoodLevelChangeEvent.class, EventStage.PROTECT, this::hunger);
        stages.handle(owner, LeavesDecayEvent.class, EventStage.PROTECT, this::leafDecay);
        stages.handle(owner, PlayerDropItemEvent.class, EventStage.PROTECT, this::drop);
        stages.handle(owner, EntityPickupItemEvent.class, EventStage.PROTECT, this::pickup);
        stages.handle(owner, EntityToggleGlideEvent.class, EventStage.PROTECT, this::glide);
        stages.handle(owner, PlayerTeleportEvent.class, EventStage.PROTECT, this::teleport);
        // bookkeeping only: where a falling block started, for falling-blocks-in when it lands
        stages.handle(owner, EntitySpawnEvent.class, EventStage.OBSERVE, this::fallStart);
    }

    // ---- helpers ------------------------------------------------------------------------------------------------

    private boolean denied(Player actor, Flag flag, Block b) {
        return b != null && guard.denied(actor, flag, b.getWorld(), b.getX(), b.getY(), b.getZ());
    }

    private boolean denied(Player actor, Flag flag, Location l) {
        return l != null && guard.denied(actor, flag, l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
    }

    private boolean denied(Player actor, Flag flag, Entity e) { return e != null && denied(actor, flag, e.getLocation()); }


    private void tell(Player player) { if (player != null && notice != null) notice.denied(player); }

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

    private static String name(Enum<?> value) { return value == null ? "" : value.name(); }

    private static String type(Entity e) { return e == null ? "" : name(e.getType()); }

    // ---- building -----------------------------------------------------------------------------------------------

    /** A block list decides first (allow list: listed blocks are free, deny list: listed blocks are refused); then build. */
    private void tell(Player p, Flag action, Location at, ListRule list) {
        if (notice == null) return;
        if (at == null || at.getWorld() == null) { notice.denied(p); return; }
        Area area = guard.denier(p, action, at.getWorld(), at.getBlockX(), at.getBlockY(), at.getBlockZ());
        if (list != null) {
            AreaIndex.Entry[] entries = guard.index().entries(at.getWorld().getName(), at.getBlockX(), at.getBlockZ());
            if (entries != null) for (AreaIndex.Entry entry : entries) {
                Area a = entry.area();
                if (a.contains(at.getBlockX(), at.getBlockY(), at.getBlockZ()) && a.extra().lists().containsKey(list)) { area = a; break; }
            }
        }
        notice.denied(p, action, area == null || area.name().equals(PublicRegion.NAME) ? at.getWorld().getName() : area.name());
    }

    private void tellBuild(Player p, ListRule rule, Block block) {
        Boolean listed = guard.list(p, rule, block.getType().name(), block.getWorld(), block.getX(), block.getY(), block.getZ());
        tell(p, Flag.BUILD, block.getLocation(), Boolean.TRUE.equals(listed) ? rule : null);
    }

    private boolean build(Player p, ListRule list, Block b) {
        if (b == null) return false;
        Boolean listed = guard.list(p, list, b.getType().name(), b.getWorld(), b.getX(), b.getY(), b.getZ());
        if (listed != null) return listed;
        return denied(p, Flag.BUILD, b);
    }

    void place(BlockPlaceEvent e) {
        if (build(e.getPlayer(), ListRule.BLOCK_PLACE, e.getBlockPlaced())) { e.setCancelled(true); tellBuild(e.getPlayer(), ListRule.BLOCK_PLACE, e.getBlockPlaced()); }
    }

    void breaking(BlockBreakEvent e) {
        if (build(e.getPlayer(), ListRule.BLOCK_BREAK, e.getBlock())) { e.setCancelled(true); tellBuild(e.getPlayer(), ListRule.BLOCK_BREAK, e.getBlock()); }
    }

    void bucketEmpty(PlayerBucketEmptyEvent e) {
        if (denied(e.getPlayer(), Flag.BUCKET_EMPTY, e.getBlock())) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    /** Milking a cow or goat fires this event too (the result is a milk bucket): that is {@code milking}. */
    void bucketFill(PlayerBucketFillEvent e) {
        ItemStack result = e.getItemStack();
        Flag flag = result != null && name(result.getType()).equals("MILK_BUCKET") ? Flag.MILKING : Flag.BUCKET_FILL;
        if (denied(e.getPlayer(), flag, e.getBlock())) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    void hangingPlace(HangingPlaceEvent e) {
        Block at = e.getBlock() == null ? null : e.getBlock().getRelative(e.getBlockFace());
        if (denied(e.getPlayer(), Flag.BUILD, at != null ? at : e.getBlock())) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    void hangingBreak(HangingBreakEvent e) {
        Entity remover = e instanceof HangingBreakByEntityEvent by ? by.getRemover() : null;
        Player player = playerOf(remover);
        String cause = name(e.getCause());
        Flag flag;
        if (player != null) flag = Flag.BUILD;
        else if (cause.equals("EXPLOSION")) {
            // the exploding thing decides (creeper, TNT, end crystal ...); explosions-blocks always counts too
            if (explosionDenied(remover == null ? Flag.EXPLOSIONS_BLOCKS : explosionFlag(remover), e.getEntity())) e.setCancelled(true);
            return;
        }
        else if (remover != null) flag = Flag.ENTITY_GRIEF;
        else return;   // physics, obstruction: vanilla
        if (denied(player, flag, e.getEntity())) { e.setCancelled(true); tell(player); }
    }

    void sign(SignChangeEvent e) {
        if (denied(e.getPlayer(), Flag.BUILD, e.getBlock())) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    // ---- interaction --------------------------------------------------------------------------------------------

    /** The flag of a right click with the item, or null: fireworks, then the risky items (fire, bone meal, eggs ...). */
    static Flag itemFlag(Material hand) {
        if (hand == null) return null;
        if (hand.name().equals("FIREWORK_ROCKET")) return Flag.FIREWORKS;
        return Blocks.item(hand);
    }

    void interact(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        Block b = e.getClickedBlock();
        Action action = e.getAction();
        if (action == Action.PHYSICAL) {
            if (b == null || e.useInteractedBlock() == Event.Result.DENY) return;
            Blocks.Use use = Blocks.use(b.getType());
            Flag flag = use == Blocks.Use.TRAMPLE ? Flag.CROP_TRAMPLE : use == Blocks.Use.BUTTON ? Flag.INTERACT_BUTTONS
                    : use == Blocks.Use.REDSTONE ? Flag.INTERACT_REDSTONE : null;
            if (flag != null && denied(p, flag, b)) e.setUseInteractedBlock(Event.Result.DENY);
            return;
        }
        ItemStack item = e.getItem();
        Material hand = item == null ? null : item.getType();
        boolean told = false;
        if (hand != null && action != Action.LEFT_CLICK_AIR && action != Action.LEFT_CLICK_BLOCK && e.useItemInHand() != Event.Result.DENY) {
            Location at = b != null ? b.getLocation() : p.getLocation();
            if (Boolean.TRUE.equals(guard.list(p, ListRule.ITEM_USE, hand.name(), at.getWorld(), at.getBlockX(), at.getBlockY(), at.getBlockZ()))) {
                e.setUseItemInHand(Event.Result.DENY);
                tell(p, Flag.USE_ITEMS, at, ListRule.ITEM_USE);
                told = true;
            }
        }
        if (action == Action.RIGHT_CLICK_BLOCK && b != null && e.useInteractedBlock() != Event.Result.DENY) {
            Blocks.Use use = Blocks.use(b.getType());
            Flag flag = use == Blocks.Use.SIGN ? (Blocks.signItem(hand) ? Flag.BUILD : null) : Blocks.flag(use);
            if (flag != null && denied(p, flag, b)) {
                e.setUseInteractedBlock(Event.Result.DENY);
                if (flag == Flag.BUILD && use == Blocks.Use.SIGN) e.setUseItemInHand(Event.Result.DENY);
                tell(p, flag, b.getLocation(), null);
                told = true;
            }
        }
        Flag itemFlag = action == Action.RIGHT_CLICK_BLOCK || action == Action.RIGHT_CLICK_AIR ? itemFlag(hand) : null;
        if (itemFlag != null && e.useItemInHand() != Event.Result.DENY) {
            Block target = b == null ? null : b.getRelative(e.getBlockFace() == null ? BlockFace.SELF : e.getBlockFace());
            boolean deny = target != null ? denied(p, itemFlag, target) || denied(p, itemFlag, b) : denied(p, itemFlag, p);
            if (deny) {
                e.setUseItemInHand(Event.Result.DENY);
                if (!told) tell(p);
            }
        }
    }

    /** Name tags on any mob, trading, item frames (rotating a filled one, filling an empty one) and armour stands. */
    void interactEntity(PlayerInteractEntityEvent e) {
        Entity target = e.getRightClicked();
        Player p = e.getPlayer();
        Flag flag = null;
        ItemStack hand = null;
        try { hand = e.getHand() == null || p.getInventory() == null ? null : p.getInventory().getItem(e.getHand()); }
        catch (RuntimeException noInventory) { /* a stand-in player */ }
        if (hand != null && name(hand.getType()).equals("NAME_TAG") && target instanceof LivingEntity && !(target instanceof Player)) flag = Flag.NAME_TAG;
        else if (target instanceof ItemFrame frame) flag = frame.getItem() != null && !Blocks.air(frame.getItem().getType()) ? Flag.FRAME_ROTATE : Flag.FRAMES_STANDS;
        else if (target instanceof ArmorStand) flag = Flag.ARMOR_STAND_USE;
        else if (target instanceof AbstractVillager) flag = Flag.VILLAGER_TRADING;
        if (flag != null && denied(p, flag, target)) { e.setCancelled(true); tell(p); }
    }

    void standUse(PlayerArmorStandManipulateEvent e) {
        if (denied(e.getPlayer(), Flag.ARMOR_STAND_USE, e.getRightClicked())) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    void shear(PlayerShearEntityEvent e) {
        if (denied(e.getPlayer(), Flag.SHEARING, e.getEntity())) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    void leash(PlayerLeashEntityEvent e) {
        if (denied(e.getPlayer(), Flag.LEASH, e.getEntity())) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    void unleash(PlayerUnleashEntityEvent e) {
        if (denied(e.getPlayer(), Flag.LEASH, e.getEntity())) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    void lectern(PlayerTakeLecternBookEvent e) {
        Location at = e.getLectern() == null ? null : e.getLectern().getLocation();
        if (denied(e.getPlayer(), Flag.LECTERN_TAKE, at)) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    /** Snowballs, eggs, potions, tridents, bottles o' enchanting and wind charges thrown by a player (pearls: pearls). */
    void launch(ProjectileLaunchEvent e) {
        Projectile thrown = e.getEntity();
        if (thrown == null || !(thrown.getShooter() instanceof Player p) || !THROWN.contains(type(thrown))) return;
        if (denied(p, Flag.THROW_ITEMS, p)) { e.setCancelled(true); tell(p); }
    }

    /** Casting the line here, or pulling a mob that is inside. */
    void fish(PlayerFishEvent e) {
        Player p = e.getPlayer();
        String state = name(e.getState());
        boolean deny = switch (state) {
            case "FISHING" -> denied(p, Flag.FISHING, p) || denied(p, Flag.FISHING, e.getHook());
            // pulling an item frame, painting or armour stand off its place is changing it, not fishing (0.10.0)
            case "CAUGHT_ENTITY" -> e.getCaught() != null && (denied(p, Flag.FISHING, e.getCaught())
                    || decoration(e.getCaught()) && denied(p, Flag.FRAMES_STANDS, e.getCaught()));
            default -> false;
        };
        if (deny) { e.setCancelled(true); tell(p); }
    }

    // ---- combat -------------------------------------------------------------------------------------------------

    /** The flag of a player hurting this mob, or null (players: PvP through Core). */
    static Flag hurtFlag(Entity victim) {
        if (victim instanceof AbstractVillager) return Flag.HURT_VILLAGERS;
        if (passive(victim)) return Flag.ANIMALS_HURT;
        if (GOLEMS.contains(type(victim))) return Flag.HURT_GOLEMS;
        if (victim instanceof Enemy) return Flag.HURT_MONSTERS;
        return null;
    }

    void damage(EntityDamageEvent e) {
        Entity victim = e.getEntity();
        Entity damager = e instanceof EntityDamageByEntityEvent by ? by.getDamager() : null;
        Player attacker = playerOf(damager);
        if (victim instanceof Player) {
            if (attacker != null && attacker != victim) return;   // PvP: Core's CombatRegistry asks our policy
            if (denied(null, Flag.DAMAGE, victim)) e.setCancelled(true);
            return;
        }
        if (victim instanceof ItemFrame || victim instanceof ArmorStand) {
            if (attacker == null && name(e.getCause()).contains("EXPLOSION")) {
                if (explosionDenied(damager == null ? Flag.EXPLOSIONS_BLOCKS : explosionFlag(damager), victim)) e.setCancelled(true);
                return;
            }
            Flag flag = attacker != null ? Flag.FRAMES_STANDS : damager != null ? Flag.ENTITY_GRIEF : null;
            if (flag != null && denied(attacker, flag, victim)) { e.setCancelled(true); tell(attacker); }
            return;
        }
        if (isCrystal(victim)) {
            // an end crystal explodes when hit: a stranger, an arrow or a nearby blast may not set it off here (0.10.0)
            if (denied(attacker, Flag.END_CRYSTALS, victim) && !guard.bypasses(attacker)) { e.setCancelled(true); tell(attacker); }
            return;
        }
        if (attacker == null) return;
        Flag flag = hurtFlag(victim);
        if (flag != null && denied(attacker, flag, victim)) { e.setCancelled(true); tell(attacker); }
    }

    void vehicleDamage(VehicleDamageEvent e) {
        Player p = playerOf(e.getAttacker());
        if (p != null && denied(p, Flag.VEHICLES_BREAK, e.getVehicle())) { e.setCancelled(true); tell(p); }
    }

    void vehicleDestroy(VehicleDestroyEvent e) {
        Player p = playerOf(e.getAttacker());
        if (p != null && denied(p, Flag.VEHICLES_BREAK, e.getVehicle())) { e.setCancelled(true); tell(p); }
    }

    // ---- mobs ---------------------------------------------------------------------------------------------------

    /** The flag of a natural spawn, or null when no flag is about it. */
    static Flag spawnFlag(Entity entity, String type, String reason) {
        if (reason.equals("PATROL")) return Flag.PATROL_SPAWN;
        if (type.equals("PHANTOM") && reason.equals("NATURAL")) return Flag.PHANTOM_SPAWN;
        if ((type.equals("WANDERING_TRADER") || type.equals("TRADER_LLAMA")) && reason.equals("NATURAL")) return Flag.TRADER_SPAWN;
        if (entity instanceof Enemy) return Flag.MONSTER_SPAWN;
        if (entity instanceof Animals && NATURAL.contains(reason)) return Flag.ANIMAL_SPAWN;
        return null;
    }

    /**
     * Commands, plugins and spawn eggs are never refused here. The lists decide first (deny list: never; allow list:
     * listed types or reasons spawn even where the flags deny), then the flags.
     */
    void spawn(CreatureSpawnEvent e) {
        String reason = name(e.getSpawnReason());
        if (OWN_SPAWNS.contains(reason)) return;
        Location l = e.getLocation();
        if (l == null || l.getWorld() == null) return;
        Entity entity = e.getEntity();
        String type = type(entity);
        Boolean byType = guard.list(null, ListRule.SPAWN_TYPES, type, l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
        if (byType != null) { if (byType) e.setCancelled(true); return; }
        Boolean byReason = guard.list(null, ListRule.SPAWN_REASONS, reason, l.getWorld(), l.getBlockX(), l.getBlockY(), l.getBlockZ());
        if (byReason != null) { if (byReason) e.setCancelled(true); return; }
        Flag flag = spawnFlag(entity, type, reason);
        if (flag != null && denied(null, flag, l)) e.setCancelled(true);
    }

    void raid(RaidTriggerEvent e) {
        Location at = e.getRaid() == null ? null : e.getRaid().getLocation();
        if (denied(null, Flag.RAIDS, at) || denied(null, Flag.RAIDS, e.getPlayer())) e.setCancelled(true);
    }

    /** The flag of a mob changing a block (trampling aside). */
    static Flag griefFlag(EntityChangeBlockEvent e, Entity entity) {
        if (e instanceof EntityBreakDoorEvent) return Flag.ZOMBIE_DOORS;
        return switch (type(entity)) {
            case "ENDERMAN" -> Flag.ENDERMAN_PICKUP;
            case "WITHER" -> Flag.WITHER_BLOCKS;
            case "RAVAGER" -> Flag.RAVAGER_BLOCKS;
            case "SILVERFISH" -> Flag.SILVERFISH_BLOCKS;
            case "SHEEP" -> Flag.SHEEP_EAT_GRASS;
            case "VILLAGER" -> Flag.VILLAGER_FARMING;
            default -> Flag.ENTITY_GRIEF;
        };
    }

    void entityChange(EntityChangeBlockEvent e) {
        Entity entity = e.getEntity();
        Block b = e.getBlock();
        if (entity instanceof Player p) {
            // axes, hoes, shovels, trampling by a player: building, or trampling for farmland and eggs
            Flag flag = Blocks.use(b.getType()) == Blocks.Use.TRAMPLE ? Flag.CROP_TRAMPLE : Flag.BUILD;
            if (denied(p, flag, b)) { e.setCancelled(true); tell(p); }
            return;
        }
        if (entity instanceof FallingBlock falling) { landing(e, falling, b); return; }
        Flag flag = Blocks.use(b.getType()) == Blocks.Use.TRAMPLE ? Flag.CROP_TRAMPLE : griefFlag(e, entity);
        if (denied(null, flag, b)) e.setCancelled(true);
    }

    /** Sand, gravel, anvils landing inside an area that denies falling-blocks-in and does not hold their start. */
    private void landing(EntityChangeBlockEvent e, FallingBlock falling, Block b) {
        Material to = e.getTo();
        if (to == null || Blocks.air(to) || FALL_FROM == null) return;   // starting to fall
        int[] from;
        try { from = falling.getPersistentDataContainer().get(FALL_FROM, PersistentDataType.INTEGER_ARRAY); }
        catch (RuntimeException unreadable) { return; }
        if (from == null || from.length != 3) return;   // started before this plugin, nothing to compare
        if (guard.crosses(Flag.FALLING_BLOCKS_IN, b.getWorld(), from[0], from[1], from[2], b.getX(), b.getY(), b.getZ())) e.setCancelled(true);
    }

    /** Remembers the start of a falling block (only in worlds with areas). */
    void fallStart(EntitySpawnEvent e) {
        if (!(e.getEntity() instanceof FallingBlock falling) || FALL_FROM == null || !guard.active()) return;
        Location l = e.getLocation();
        if (l == null || l.getWorld() == null || !guard.index().hasWorld(l.getWorld().getName())) return;
        try { falling.getPersistentDataContainer().set(FALL_FROM, PersistentDataType.INTEGER_ARRAY, new int[]{l.getBlockX(), l.getBlockY(), l.getBlockZ()}); }
        catch (RuntimeException noData) { /* a stand-in entity */ }
    }

    void entityInteract(EntityInteractEvent e) {
        if (e.getEntity() instanceof Player) return;
        Block b = e.getBlock();
        if (b != null && Blocks.use(b.getType()) == Blocks.Use.TRAMPLE && denied(null, Flag.CROP_TRAMPLE, b)) e.setCancelled(true);
    }

    // ---- environment --------------------------------------------------------------------------------------------

    /** The flag about the blocks an exploding entity breaks; creepers, withers, ghasts and the dragon also obey explosions-blocks. */
    static Flag explosionFlag(Entity source) {
        return switch (type(source)) {
            case "CREEPER" -> Flag.CREEPER_BLOCKS;
            case "TNT", "TNT_MINECART" -> Flag.TNT;
            case "END_CRYSTAL", "ENDER_CRYSTAL" -> Flag.END_CRYSTALS;
            case "WITHER", "WITHER_SKULL" -> Flag.WITHER_BLOCKS;
            case "ENDER_DRAGON" -> Flag.DRAGON_BLOCKS;
            default -> isCrystal(source) ? Flag.END_CRYSTALS
                    : source instanceof Fireball ball && ball.getShooter() instanceof Ghast ? Flag.GHAST_BLOCKS : Flag.EXPLOSIONS_BLOCKS;
        };
    }

    /** An explosion's own flag, and explosions-blocks too when that flag belongs to the mob griefing family. */
    private boolean explosionDenied(Flag own, Entity at) {
        return denied(null, own, at) || own.parent() == Flag.ENTITY_GRIEF && denied(null, Flag.EXPLOSIONS_BLOCKS, at);
    }

    static boolean isCrystal(Entity e) { return e instanceof org.bukkit.entity.EnderCrystal; }

    /** Item frames, paintings and armour stands. */
    static boolean decoration(Entity e) { return e instanceof org.bukkit.entity.Hanging || e instanceof ArmorStand; }

    private void filter(List<Block> blocks, Flag own) {
        if (!guard.active()) return;
        boolean both = own.parent() == Flag.ENTITY_GRIEF;
        blocks.removeIf(b -> denied(null, own, b) || both && denied(null, Flag.EXPLOSIONS_BLOCKS, b));
    }

    void entityExplode(EntityExplodeEvent e) { filter(e.blockList(), explosionFlag(e.getEntity())); }

    void blockExplode(BlockExplodeEvent e) { filter(e.blockList(), Flag.EXPLOSIONS_BLOCKS); }

    void tntPrime(TNTPrimeEvent e) {
        Player p = e.getPrimingEntity() instanceof Player player ? player : null;
        if (denied(p, Flag.TNT, e.getBlock()) && !guard.bypasses(p)) { e.setCancelled(true); tell(p); }
    }

    void ignite(BlockIgniteEvent e) {
        Player p = e.getPlayer();
        String cause = name(e.getCause());
        Flag flag = cause.equals("LAVA") ? Flag.LAVA_FIRE : cause.equals("LIGHTNING") ? Flag.LIGHTNING_FIRE : Flag.FIRE;
        if (denied(p, flag, e.getBlock()) && !guard.bypasses(p)) { e.setCancelled(true); tell(p); }
    }

    void burn(BlockBurnEvent e) { if (denied(null, Flag.FIRE, e.getBlock())) e.setCancelled(true); }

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

    void spread(BlockSpreadEvent e) {
        BlockState next = e.getNewState();
        Flag flag = next == null ? null : spreadFlag(next.getType());
        if (flag != null && denied(null, flag, e.getBlock())) e.setCancelled(true);
    }

    /** Ice and snow forming; snow golem trails and frost walker ice (by the entity). */
    void form(BlockFormEvent e) {
        if (e instanceof BlockSpreadEvent) return;   // its own handler
        BlockState next = e.getNewState();
        String n = next == null ? "" : name(next.getType());
        Block b = e.getBlock();
        if (e instanceof EntityBlockFormEvent by) {
            Entity who = by.getEntity();
            if (who instanceof Player p) { if (n.equals("FROSTED_ICE") && denied(p, Flag.FROST_WALKER, b)) e.setCancelled(true); }
            else if (type(who).equals("SNOW_GOLEM") && denied(null, Flag.SNOW_GOLEM_TRAIL, b)) e.setCancelled(true);
            return;
        }
        Flag flag = n.equals("ICE") ? Flag.ICE_FORM : n.equals("SNOW") ? Flag.SNOW_FORM : null;
        if (flag != null && denied(null, flag, b)) e.setCancelled(true);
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

    void fade(BlockFadeEvent e) {
        Block b = e.getBlock();
        Flag flag = b == null ? null : fadeFlag(b.getType());
        if (flag != null && denied(null, flag, b)) e.setCancelled(true);
    }

    /** Crops, stems, sugar cane, cactus, berries, cocoa growing (forming and spreading have their own events). */
    void grow(BlockGrowEvent e) {
        if (e instanceof BlockFormEvent) return;
        if (denied(null, Flag.CROP_GROWTH, e.getBlock())) e.setCancelled(true);
    }

    /** A tree or mushroom growing outside does not put blocks into an area that denies growth-in. */
    void structure(StructureGrowEvent e) {
        Location at = e.getLocation();
        if (at == null || at.getWorld() == null || !guard.active()) return;
        World w = at.getWorld();
        e.getBlocks().removeIf(s -> guard.crosses(Flag.GROWTH_IN, w, at.getBlockX(), at.getBlockY(), at.getBlockZ(), s.getX(), s.getY(), s.getZ()));
    }

    /** A sponge outside does not soak up water inside an area that denies sponges-in. */
    void sponge(SpongeAbsorbEvent e) {
        Block s = e.getBlock();
        if (s == null || !guard.active()) return;
        e.getBlocks().removeIf(x -> guard.crosses(Flag.SPONGES_IN, s.getWorld(), s.getX(), s.getY(), s.getZ(), x.getX(), x.getY(), x.getZ()));
    }

    /** Lightning from the weather and tridents (commands and plugins still strike). */
    void lightning(LightningStrikeEvent e) {
        String cause = name(e.getCause());
        if (cause.equals("COMMAND") || cause.equals("CUSTOM")) return;
        if (e.getLightning() != null && denied(null, Flag.LIGHTNING, e.getLightning().getLocation())) e.setCancelled(true);
    }

    void flow(BlockFromToEvent e) {
        Block from = e.getBlock(), to = e.getToBlock();
        if (from == null || to == null) return;
        if (name(from.getType()).equals("DRAGON_EGG")) {
            if (denied(null, Flag.DRAGON_EGG, from) || denied(null, Flag.DRAGON_EGG, to)) e.setCancelled(true);
            return;
        }
        if (guard.crosses(Flag.FLUID_INFLOW, to.getWorld(), from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ())) e.setCancelled(true);
    }

    private static int[][] positions(List<Block> blocks) {
        int[][] out = new int[blocks.size()][];
        for (int i = 0; i < out.length; i++) { Block b = blocks.get(i); out[i] = new int[]{b.getX(), b.getY(), b.getZ()}; }
        return out;
    }

    void pistonExtend(BlockPistonExtendEvent e) {
        Block base = e.getBlock();
        BlockFace d = e.getDirection();
        if (guard.piston(base.getWorld(), base.getX(), base.getY(), base.getZ(), positions(e.getBlocks()), d.getModX(), d.getModY(), d.getModZ()))
            e.setCancelled(true);
    }

    /** The retract direction differs between server versions: both ways along the axis are checked. */
    void pistonRetract(BlockPistonRetractEvent e) {
        Block base = e.getBlock();
        BlockFace d = e.getDirection();
        int[][] moved = positions(e.getBlocks());
        World w = base.getWorld();
        if (guard.piston(w, base.getX(), base.getY(), base.getZ(), moved, d.getModX(), d.getModY(), d.getModZ())
                || guard.piston(w, base.getX(), base.getY(), base.getZ(), moved, -d.getModX(), -d.getModY(), -d.getModZ()))
            e.setCancelled(true);
    }

    void dispense(BlockDispenseEvent e) {
        Block b = e.getBlock();
        BlockData data = b.getBlockData();
        if (!(data instanceof Directional directional)) return;
        BlockFace f = directional.getFacing();
        if (guard.crosses(Flag.DISPENSE_IN, b.getWorld(), b.getX(), b.getY(), b.getZ(), b.getX() + f.getModX(), b.getY() + f.getModY(), b.getZ() + f.getModZ()))
            e.setCancelled(true);
    }

    void hopper(InventoryMoveItemEvent e) {
        Location from = e.getSource().getLocation();
        if (from == null || from.getWorld() == null) return;
        Location to = e.getDestination().getLocation();
        boolean nowhere = to == null || to.getWorld() == null || !to.getWorld().equals(from.getWorld());
        if (guard.leaves(Flag.HOPPER_OUT, from.getWorld(), from.getBlockX(), from.getBlockY(), from.getBlockZ(),
                nowhere ? Rules.NOWHERE : to.getBlockX(), nowhere ? 0 : to.getBlockY(), nowhere ? 0 : to.getBlockZ()))
            e.setCancelled(true);
    }

    void portal(PortalCreateEvent e) {
        Player p = e.getEntity() instanceof Player player ? player : null;
        for (BlockState s : e.getBlocks()) {
            if (guard.denied(p, Flag.PORTALS_CREATE, s.getWorld(), s.getX(), s.getY(), s.getZ()) && !guard.bypasses(p)) {
                e.setCancelled(true);
                tell(p);
                return;
            }
        }
    }

    /** Travelling through a nether or end portal that stands in the area (or arriving in one). */
    void portalUse(PlayerPortalEvent e) {
        Player p = e.getPlayer();
        if (denied(p, Flag.PORTAL_USE, e.getFrom()) || denied(p, Flag.PORTAL_USE, e.getTo())) { e.setCancelled(true); tell(p); }
    }

    void entityPortal(EntityPortalEvent e) {
        if (e.getEntity() instanceof Player) return;
        if (denied(null, Flag.PORTAL_USE, e.getFrom()) || denied(null, Flag.PORTAL_USE, e.getTo())) e.setCancelled(true);
    }

    void hunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && e.getFoodLevel() < p.getFoodLevel() && denied(null, Flag.HUNGER, p)) e.setCancelled(true);
    }

    void leafDecay(LeavesDecayEvent e) { if (denied(null, Flag.LEAF_DECAY, e.getBlock())) e.setCancelled(true); }

    // ---- items and movement -------------------------------------------------------------------------------------

    void drop(PlayerDropItemEvent e) {
        if (denied(e.getPlayer(), Flag.ITEM_DROP, e.getPlayer())) { e.setCancelled(true); tell(e.getPlayer()); }
    }

    /** Players: item-pickup; mobs (foxes, villagers, zombies, piglins ...): mob-pickup. */
    void pickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p) { if (denied(p, Flag.ITEM_PICKUP, e.getItem())) { e.setCancelled(true); tell(p, Flag.ITEM_PICKUP, e.getItem().getLocation(), null); } return; }
        if (denied(null, Flag.MOB_PICKUP, e.getItem())) e.setCancelled(true);
    }

    void glide(EntityToggleGlideEvent e) {
        if (e.isGliding() && e.getEntity() instanceof Player p && denied(p, Flag.ELYTRA, p)) { e.setCancelled(true); tell(p); }
    }

    void teleport(PlayerTeleportEvent e) {
        if (!name(e.getCause()).equals("ENDER_PEARL")) return;
        Player p = e.getPlayer();
        if (denied(p, Flag.PEARLS, e.getTo()) || denied(p, Flag.PEARLS, e.getFrom())) { e.setCancelled(true); tell(p); }
    }
}
