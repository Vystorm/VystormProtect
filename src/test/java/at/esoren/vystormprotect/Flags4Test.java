package at.esoren.vystormprotect;

import static at.esoren.vystormprotect.Fakes.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.TreeType;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.Lectern;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.FishHook;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Item;
import org.bukkit.entity.LightningStrike;
import org.bukkit.entity.Phantom;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Snowball;
import org.bukkit.entity.Snowman;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFormEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.block.SpongeAbsorbEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityBreakDoorEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.event.player.PlayerTakeLecternBookEvent;
import org.bukkit.event.player.PlayerUnleashEntityEvent;
import org.bukkit.event.weather.LightningStrikeEvent;
import org.bukkit.event.world.StructureGrowEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The flags of 0.4.0 through Core's real stage dispatcher: each with a case inside the spawn area (radius 10 around
 * 0 0, spawn preset) and a control case outside (x 30), and the parent rules (a child that is set wins, a child that is
 * not set follows its parent).
 */
class Flags4Test {
    private static final org.bukkit.damage.DamageSource SOURCE = mock(org.bukkit.damage.DamageSource.class);
    private final boolean[] on = {true};
    private EventStageTesting stages;
    private Guard guard;

    @BeforeEach void setUp() {
        guard = guard(List.of(spawn()), on, null);
        stages = EventStageTesting.detached();
        new ProtectHandlers(guard, p -> { }).register(EventStageTesting.plugin("VystormProtect"), stages.stages());
    }

    private <E extends Event> E fire(E event) { return stages.fire(event); }

    private void areas(Area... all) { guard.index(AreaIndex.of(List.of(all))); }

    private static <E extends Entity> E typed(Class<E> type, EntityType t, int x, int y, int z) {
        E e = entity(type, x, y, z);
        when(e.getType()).thenReturn(t);
        return e;
    }

    private static ItemStack item(Material m) {
        ItemStack i = mock(ItemStack.class);
        when(i.getType()).thenReturn(m);
        return i;
    }

    private static BlockState state(Material m, int x, int y, int z) {
        BlockState s = mock(BlockState.class);
        when(s.getType()).thenReturn(m);
        when(s.getWorld()).thenReturn(WORLD);
        when(s.getX()).thenReturn(x);
        when(s.getY()).thenReturn(y);
        when(s.getZ()).thenReturn(z);
        return s;
    }

    private static PlayerInteractEvent click(Player p, Material type, int x, ItemStack item) {
        return new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, item, block(type, x, 64, 0), BlockFace.UP, EquipmentSlot.HAND);
    }

    // ---- parents

    @Test void aChildFollowsItsParentUntilItIsSetItself() {
        Area a = AreaTest.circle("a", 0, 0, 10).withFlags(Map.of(Flag.USE_ITEMS, FlagState.DENY));
        assertEquals(FlagState.DENY, a.state(Flag.BONE_MEAL), "not set: the parent counts");
        assertEquals(FlagState.INHERIT, a.own(Flag.BONE_MEAL));
        Area b = a.withFlag(Flag.BONE_MEAL, FlagState.ALLOW);
        assertEquals(FlagState.ALLOW, b.state(Flag.BONE_MEAL), "set: the child wins");
        assertEquals(FlagState.DENY, b.state(Flag.SPAWN_EGGS));
        Area c = AreaTest.circle("c", 0, 0, 10).withFlags(Map.of(Flag.INTERACT_CONTAINERS, FlagState.DENY));
        assertEquals(FlagState.DENY, c.state(Flag.ANVIL), "two steps: anvil follows work blocks, which follow containers");
        assertEquals(FlagState.INHERIT, AreaTest.circle("d", 0, 0, 10).withFlags(Map.of()).state(Flag.ANVIL));
    }

    @Test void parentsComeFirstInTheSameGroupAndTheMenuShowsChildrenUnderThem() {
        for (Flag f : Flag.values()) {
            if (f.parent() == null) continue;
            assertTrue(f.parent().ordinal() < f.ordinal(), f.key);
            assertEquals(f.parent().group, f.group, f.key + " sits in the group of its parent");
        }
        List<Flag> order = Flag.Group.INTERACTION.ordered();
        assertEquals(Flag.Group.INTERACTION.flags().size(), order.size());
        int containers = order.indexOf(Flag.INTERACT_CONTAINERS);
        assertEquals(Flag.WORKSTATIONS, order.get(containers + 1));
        assertEquals(Flag.ANVIL, order.get(containers + 2));
        assertEquals(2, Flag.ANVIL.depth());
        for (Flag.Group g : Flag.Group.values()) assertTrue(g.ordered().size() <= 27, g.key());
    }

    @Test void aChildInAGroupsRightsFollowsTheGroupsParentRight() {
        // a builder group saved by 0.3.0 has use-items allowed but no bone-meal: builders keep using bone meal
        Group builders = new Group("builder", 10, "", Map.of(), Map.of(Flag.USE_ITEMS, FlagState.ALLOW), false);
        java.util.UUID id = java.util.UUID.randomUUID();
        Area a = Fakes.spawn().withGroup(builders.withPlayer(id, "Alex")).withFlag(Flag.BONE_MEAL, FlagState.DENY);
        Rights r = Rights.of(a, Map.of());
        assertEquals(FlagState.ALLOW, r.resolve(id, null, Flag.BONE_MEAL), "the group's parent right counts before everyone's child");
        assertEquals(FlagState.DENY, r.resolve(java.util.UUID.randomUUID(), null, Flag.BONE_MEAL));
    }

    @Test void theSpawnPresetDecidesEveryFlagAndChildrenFollowTheirParents() {
        Map<Flag, FlagState> spawn = Presets.of("spawn");
        assertEquals(Flag.values().length, spawn.size(), "every flag has a preset value");
        FlagState[] effective = Flag.table(spawn);
        for (Flag f : Flag.values()) assertNotEquals(FlagState.INHERIT, effective[f.ordinal()], f.key + " is decided in the spawn preset");
        for (Flag f : Flag.values()) if (f.parent() != null) assertEquals(FlagState.INHERIT, spawn.get(f), f.key + " follows " + f.parent().key);
        for (Flag f : List.of(Flag.ICE_FORM, Flag.SNOW_FORM, Flag.CROP_GROWTH, Flag.GRASS_SPREAD, Flag.CORAL_DEATH, Flag.LIGHTNING, Flag.RAIDS,
                Flag.SHEARING, Flag.LEASH, Flag.NAME_TAG, Flag.HURT_GOLEMS, Flag.FALLING_BLOCKS_IN, Flag.SPONGES_IN, Flag.DRAGON_EGG, Flag.TRADER_SPAWN))
            assertEquals(FlagState.DENY, effective[f.ordinal()], f.key + ": nothing changes in the spawn");
        for (Flag f : List.of(Flag.ENDER_CHEST, Flag.BED, Flag.FIREWORKS, Flag.THROW_ITEMS, Flag.FISHING, Flag.VILLAGER_TRADING, Flag.HURT_MONSTERS,
                Flag.ANIMAL_SPAWN, Flag.PORTAL_USE))
            assertEquals(FlagState.ALLOW, effective[f.ordinal()], f.key + " stays vanilla");
        assertEquals(FlagState.ALLOW, Flag.table(Presets.of("market"))[Flag.ANVIL.ordinal()], "market: containers allowed, so the work blocks too");
    }

    @Test void theReadmeHasARowForEveryFlagAndNamesEachParent() throws java.io.IOException {
        String readme = java.nio.file.Files.readString(java.nio.file.Path.of("README.md"));
        for (Flag f : Flag.values()) assertTrue(readme.contains("`" + f.key + "`"), f.key);
        for (Flag f : Flag.values()) if (f.since >= 4)
            assertTrue(readme.contains("| `" + f.key + "` | " + (f.parent() == null ? "" : "`" + f.parent().key + "`") + " |"), f.key + ": one row with its parent");
    }

    @Test void theParentsBypassNodeLiftsItsChildren() {
        Player p = player(0, 64, 0, PlayerView.bypassNode(Flag.USE_ITEMS));
        PlayerView v = ProtectPlugin.viewOf(p, java.util.Set.of());
        assertTrue(v.bypasses(Flag.BONE_MEAL));
        assertFalse(v.bypasses(Flag.BUILD));
    }

    // ---- blocks and items

    @Test void workBlocksBedsEnderChestsAndAnchors() {
        Player p = player(0, 64, 0);
        for (Material m : List.of(Material.ANVIL, Material.ENCHANTING_TABLE, Material.CRAFTING_TABLE, Material.BREWING_STAND, Material.FURNACE,
                Material.SMOKER, Material.GRINDSTONE, Material.RESPAWN_ANCHOR)) {
            assertEquals(Event.Result.DENY, fire(click(p, m, 2, null)).useInteractedBlock(), m.name());
            assertNotEquals(Event.Result.DENY, fire(click(p, m, 30, null)).useInteractedBlock(), m.name() + " outside");
        }
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.ENDER_CHEST, 2, null)).useInteractedBlock(), "ender chests stay vanilla");
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.RED_BED, 2, null)).useInteractedBlock(), "beds stay vanilla");
        areas(spawn().withFlag(Flag.CRAFTING_TABLE, FlagState.ALLOW).withFlag(Flag.BED, FlagState.DENY));
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.CRAFTING_TABLE, 2, null)).useInteractedBlock(), "the child set to allow wins");
        assertEquals(Event.Result.DENY, fire(click(p, Material.ANVIL, 2, null)).useInteractedBlock());
        assertEquals(Event.Result.DENY, fire(click(p, Material.RED_BED, 2, null)).useInteractedBlock());
    }

    @Test void theRiskyItemsAreSplitAndUseItemsSetsThemAll() {
        Player p = player(0, 64, 0);
        for (Material m : List.of(Material.BONE_MEAL, Material.FLINT_AND_STEEL, Material.FIRE_CHARGE, Material.PIG_SPAWN_EGG, Material.END_CRYSTAL))
            assertEquals(Event.Result.DENY, fire(click(p, Material.GRASS_BLOCK, 2, item(m))).useItemInHand(), m.name());
        areas(spawn().withFlag(Flag.BONE_MEAL, FlagState.ALLOW));
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.GRASS_BLOCK, 2, item(Material.BONE_MEAL))).useItemInHand(), "bone meal allowed alone");
        assertEquals(Event.Result.DENY, fire(click(p, Material.GRASS_BLOCK, 2, item(Material.FLINT_AND_STEEL))).useItemInHand());
        areas(spawn().withFlag(Flag.USE_ITEMS, FlagState.ALLOW));
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.GRASS_BLOCK, 2, item(Material.FIRE_CHARGE))).useItemInHand(), "the parent sets the children");
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.GRASS_BLOCK, 30, item(Material.FIRE_CHARGE))).useItemInHand());
    }

    @Test void fireworksAreAllowedInTheSpawnAndCanBeDenied() {
        Player p = player(0, 64, 0);
        PlayerInteractEvent air = new PlayerInteractEvent(p, Action.RIGHT_CLICK_AIR, item(Material.FIREWORK_ROCKET), null, BlockFace.SELF, EquipmentSlot.HAND);
        assertNotEquals(Event.Result.DENY, fire(air).useItemInHand());
        areas(spawn().withFlag(Flag.FIREWORKS, FlagState.DENY));
        assertEquals(Event.Result.DENY, fire(new PlayerInteractEvent(p, Action.RIGHT_CLICK_AIR, item(Material.FIREWORK_ROCKET), null, BlockFace.SELF, EquipmentSlot.HAND)).useItemInHand());
        Player out = player(30, 64, 0);
        assertNotEquals(Event.Result.DENY, fire(new PlayerInteractEvent(out, Action.RIGHT_CLICK_AIR, item(Material.FIREWORK_ROCKET), null, BlockFace.SELF, EquipmentSlot.HAND)).useItemInHand());
    }

    @Test void bucketsAreSplitAndMilkingIsItsOwn() {
        Player p = player(0, 64, 0);
        areas(spawn().withFlag(Flag.BUCKET_EMPTY, FlagState.ALLOW));
        assertFalse(fire(new PlayerBucketEmptyEvent(p, block(Material.AIR, 1, 64, 1), block(Material.STONE, 1, 63, 1), BlockFace.UP, Material.WATER_BUCKET, item(Material.BUCKET), EquipmentSlot.HAND)).isCancelled());
        assertTrue(fire(new PlayerBucketFillEvent(p, block(Material.WATER, 1, 64, 1), block(Material.STONE, 1, 63, 1), BlockFace.UP, Material.BUCKET, item(Material.WATER_BUCKET), EquipmentSlot.HAND)).isCancelled(), "fill follows build");
        assertTrue(fire(new PlayerBucketFillEvent(p, block(Material.AIR, 1, 64, 1), block(Material.AIR, 1, 64, 1), BlockFace.UP, Material.BUCKET, item(Material.MILK_BUCKET), EquipmentSlot.HAND)).isCancelled(), "milking");
        areas(spawn().withFlag(Flag.MILKING, FlagState.ALLOW));
        assertFalse(fire(new PlayerBucketFillEvent(p, block(Material.AIR, 1, 64, 1), block(Material.AIR, 1, 64, 1), BlockFace.UP, Material.BUCKET, item(Material.MILK_BUCKET), EquipmentSlot.HAND)).isCancelled());
        assertTrue(fire(new PlayerBucketFillEvent(p, block(Material.WATER, 1, 64, 1), block(Material.STONE, 1, 63, 1), BlockFace.UP, Material.BUCKET, item(Material.WATER_BUCKET), EquipmentSlot.HAND)).isCancelled());
        assertFalse(fire(new PlayerBucketFillEvent(p, block(Material.WATER, 31, 64, 1), block(Material.STONE, 31, 63, 1), BlockFace.UP, Material.BUCKET, item(Material.WATER_BUCKET), EquipmentSlot.HAND)).isCancelled());
    }

    @Test void mobsShearedLeashedNamedTradedFramesAndStands() {
        Player p = player(0, 64, 0);
        assertTrue(fire(new PlayerShearEntityEvent(p, entity(Sheep.class, 2, 64, 2), item(Material.SHEARS), EquipmentSlot.HAND, List.of())).isCancelled());
        assertFalse(fire(new PlayerShearEntityEvent(p, entity(Sheep.class, 32, 64, 2), item(Material.SHEARS), EquipmentSlot.HAND, List.of())).isCancelled());
        assertTrue(fire(new PlayerLeashEntityEvent(entity(Cow.class, 2, 64, 2), p, p)).isCancelled());
        assertFalse(fire(new PlayerLeashEntityEvent(entity(Cow.class, 32, 64, 2), p, p)).isCancelled());
        assertTrue(fire(new PlayerUnleashEntityEvent(entity(Cow.class, 2, 64, 2), p)).isCancelled());
        assertFalse(fire(new PlayerUnleashEntityEvent(entity(Cow.class, 32, 64, 2), p)).isCancelled());
        assertFalse(fire(new PlayerInteractEntityEvent(p, entity(Villager.class, 2, 64, 2))).isCancelled(), "trading stays vanilla in the spawn");
        assertTrue(fire(new PlayerArmorStandManipulateEvent(p, entity(ArmorStand.class, 2, 64, 2), item(Material.AIR), item(Material.IRON_HELMET), EquipmentSlot.HEAD, EquipmentSlot.HAND)).isCancelled());
        assertFalse(fire(new PlayerArmorStandManipulateEvent(p, entity(ArmorStand.class, 32, 64, 2), item(Material.AIR), item(Material.IRON_HELMET), EquipmentSlot.HEAD, EquipmentSlot.HAND)).isCancelled());
        Player named = player(0, 64, 0);
        org.bukkit.inventory.PlayerInventory inv = mock(org.bukkit.inventory.PlayerInventory.class);
        ItemStack tag = item(Material.NAME_TAG);
        when(inv.getItem(EquipmentSlot.HAND)).thenReturn(tag);
        when(named.getInventory()).thenReturn(inv);
        assertTrue(fire(new PlayerInteractEntityEvent(named, entity(Villager.class, 2, 64, 2))).isCancelled(), "a name tag on a villager");
        assertFalse(fire(new PlayerInteractEntityEvent(named, entity(Villager.class, 32, 64, 2))).isCancelled());
        areas(spawn().withFlag(Flag.VILLAGER_TRADING, FlagState.DENY).withFlag(Flag.ARMOR_STAND_USE, FlagState.ALLOW));
        assertTrue(fire(new PlayerInteractEntityEvent(p, entity(Villager.class, 2, 64, 2))).isCancelled());
        assertFalse(fire(new PlayerArmorStandManipulateEvent(p, entity(ArmorStand.class, 2, 64, 2), item(Material.AIR), item(Material.IRON_HELMET), EquipmentSlot.HEAD, EquipmentSlot.HAND)).isCancelled(),
                "the child set to allow wins over frames-stands");
    }

    @Test void lecternBooksStayWhereTakingIsDenied() {
        Player p = player(0, 64, 0);
        Lectern in = mock(Lectern.class), out = mock(Lectern.class);
        when(in.getLocation()).thenReturn(new Location(WORLD, 2, 64, 2));
        when(out.getLocation()).thenReturn(new Location(WORLD, 32, 64, 2));
        assertTrue(fire(new PlayerTakeLecternBookEvent(p, in)).isCancelled());
        assertFalse(fire(new PlayerTakeLecternBookEvent(p, out)).isCancelled());
    }

    @Test void throwingAndFishingCanBeDenied() {
        areas(spawn().withFlag(Flag.THROW_ITEMS, FlagState.DENY).withFlag(Flag.FISHING, FlagState.DENY));
        Player in = player(0, 64, 0), out = player(30, 64, 0);
        Snowball ball = typed(Snowball.class, EntityType.SNOWBALL, 0, 65, 0);
        when(ball.getShooter()).thenReturn(in);
        assertTrue(fire(new ProjectileLaunchEvent(ball)).isCancelled());
        Snowball far = typed(Snowball.class, EntityType.SNOWBALL, 30, 65, 0);
        when(far.getShooter()).thenReturn(out);
        assertFalse(fire(new ProjectileLaunchEvent(far)).isCancelled());
        FishHook hook = entity(FishHook.class, 1, 64, 1), hookOut = entity(FishHook.class, 31, 64, 1);
        assertTrue(fire(new PlayerFishEvent(in, null, hook, EquipmentSlot.HAND, PlayerFishEvent.State.FISHING)).isCancelled());
        assertFalse(fire(new PlayerFishEvent(out, null, hookOut, EquipmentSlot.HAND, PlayerFishEvent.State.FISHING)).isCancelled());
        assertTrue(fire(new PlayerFishEvent(out, entity(Cow.class, 2, 64, 2), hookOut, EquipmentSlot.HAND, PlayerFishEvent.State.CAUGHT_ENTITY)).isCancelled(),
                "pulling a mob out of the area");
    }

    // ---- combat and mobs

    @Test void hurtingIsSplitByVictim() {
        Player p = player(0, 64, 0);
        assertTrue(fire(new EntityDamageByEntityEvent(p, entity(Villager.class, 2, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled());
        assertTrue(fire(new EntityDamageByEntityEvent(p, typed(IronGolem.class, EntityType.IRON_GOLEM, 2, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled());
        assertFalse(fire(new EntityDamageByEntityEvent(p, typed(IronGolem.class, EntityType.IRON_GOLEM, 32, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled());
        assertFalse(fire(new EntityDamageByEntityEvent(p, entity(Zombie.class, 2, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled());
        areas(spawn().withFlag(Flag.HURT_MONSTERS, FlagState.DENY).withFlag(Flag.ANIMALS_HURT, FlagState.ALLOW));
        assertTrue(fire(new EntityDamageByEntityEvent(p, entity(Zombie.class, 2, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled());
        assertFalse(fire(new EntityDamageByEntityEvent(p, entity(Villager.class, 2, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled(),
                "villagers follow animals-hurt while not set");
    }

    private CreatureSpawnEvent spawnAt(Class<? extends org.bukkit.entity.LivingEntity> type, EntityType t, int x, CreatureSpawnEvent.SpawnReason reason) {
        var e = typed(type, t, x, 64, 0);
        return new CreatureSpawnEvent(e, reason);
    }

    @Test void spawnsByTypeListReasonListAndTheNewSpawnFlags() {
        Area deny = spawn().withFlag(Flag.MONSTER_SPAWN, FlagState.ALLOW)
                .withList(ListRule.SPAWN_TYPES, new ListRule.Value(false, List.of("ZOMBIE")));
        areas(deny);
        assertTrue(fire(spawnAt(Zombie.class, EntityType.ZOMBIE, 2, CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled(), "deny list");
        assertFalse(fire(spawnAt(Creeper.class, EntityType.CREEPER, 2, CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled(), "not listed, monsters allowed");
        assertFalse(fire(spawnAt(Zombie.class, EntityType.ZOMBIE, 30, CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled(), "outside");
        assertFalse(fire(spawnAt(Zombie.class, EntityType.ZOMBIE, 2, CreatureSpawnEvent.SpawnReason.COMMAND)).isCancelled(), "commands always spawn");
        areas(spawn().withList(ListRule.SPAWN_TYPES, new ListRule.Value(true, List.of("ZOMBIE"))));
        assertFalse(fire(spawnAt(Zombie.class, EntityType.ZOMBIE, 2, CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled(), "allow list beats monster-spawn");
        assertTrue(fire(spawnAt(Creeper.class, EntityType.CREEPER, 2, CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled());
        areas(spawn().withFlag(Flag.MONSTER_SPAWN, FlagState.ALLOW).withList(ListRule.SPAWN_REASONS, new ListRule.Value(false, List.of("SPAWNER"))));
        assertTrue(fire(spawnAt(Zombie.class, EntityType.ZOMBIE, 2, CreatureSpawnEvent.SpawnReason.SPAWNER)).isCancelled(), "reason deny list");
        assertFalse(fire(spawnAt(Zombie.class, EntityType.ZOMBIE, 2, CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled());
        areas(spawn().withFlag(Flag.MONSTER_SPAWN, FlagState.ALLOW).withFlag(Flag.PHANTOM_SPAWN, FlagState.DENY).withFlag(Flag.ANIMAL_SPAWN, FlagState.DENY));
        assertTrue(fire(spawnAt(Phantom.class, EntityType.PHANTOM, 2, CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled());
        assertFalse(fire(spawnAt(Zombie.class, EntityType.ZOMBIE, 2, CreatureSpawnEvent.SpawnReason.PATROL)).isCancelled(), "patrols follow monster-spawn: allowed");
        assertTrue(fire(spawnAt(Pig.class, EntityType.PIG, 2, CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled());
        assertFalse(fire(spawnAt(Pig.class, EntityType.PIG, 2, CreatureSpawnEvent.SpawnReason.BREEDING)).isCancelled(), "breeding is not a natural spawn");
        assertFalse(fire(spawnAt(Pig.class, EntityType.PIG, 30, CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled());
    }

    @Test void mobGriefingIsSplitAndEntityGriefSetsItAll() {
        BlockData data = mock(BlockData.class);
        areas(spawn().withFlag(Flag.ENTITY_GRIEF, FlagState.ALLOW).withFlag(Flag.ENDERMAN_PICKUP, FlagState.DENY));
        assertTrue(fire(new EntityChangeBlockEvent(typed(Enderman.class, EntityType.ENDERMAN, 2, 64, 2), block(Material.GRASS_BLOCK, 2, 64, 2), data)).isCancelled());
        assertFalse(fire(new EntityChangeBlockEvent(typed(Enderman.class, EntityType.ENDERMAN, 32, 64, 2), block(Material.GRASS_BLOCK, 32, 64, 2), data)).isCancelled());
        assertFalse(fire(new EntityChangeBlockEvent(typed(Sheep.class, EntityType.SHEEP, 2, 64, 2), block(Material.GRASS_BLOCK, 2, 64, 2), data)).isCancelled(), "sheep follow entity-grief: allowed");
        assertFalse(fire(new EntityBreakDoorEvent(typed(Zombie.class, EntityType.ZOMBIE, 2, 64, 2), block(Material.OAK_DOOR, 2, 64, 2), data)).isCancelled());
        areas(spawn());
        assertTrue(fire(new EntityBreakDoorEvent(typed(Zombie.class, EntityType.ZOMBIE, 2, 64, 2), block(Material.OAK_DOOR, 2, 64, 2), data)).isCancelled(), "the spawn denies them all");
        assertTrue(fire(new EntityChangeBlockEvent(typed(Sheep.class, EntityType.SHEEP, 2, 64, 2), block(Material.GRASS_BLOCK, 2, 64, 2), data)).isCancelled());
        assertTrue(fire(new EntityPickupItemEvent(typed(Zombie.class, EntityType.ZOMBIE, 2, 64, 2), entity(Item.class, 2, 64, 2), 0)).isCancelled(), "mob-pickup");
        assertFalse(fire(new EntityPickupItemEvent(typed(Zombie.class, EntityType.ZOMBIE, 32, 64, 2), entity(Item.class, 32, 64, 2), 0)).isCancelled());
    }

    @Test void onlyCreepersCanBeKeptFromBreakingBlocks() {
        areas(spawn().withFlag(Flag.EXPLOSIONS_BLOCKS, FlagState.ALLOW).withFlag(Flag.ENTITY_GRIEF, FlagState.ALLOW).withFlag(Flag.CREEPER_BLOCKS, FlagState.DENY));
        List<Block> creeper = new ArrayList<>(List.of(block(Material.STONE, 1, 64, 1), block(Material.STONE, 30, 64, 1)));
        fire(new EntityExplodeEvent(typed(Creeper.class, EntityType.CREEPER, 1, 64, 1), new Location(WORLD, 1, 64, 1), creeper, 3f, ExplosionResult.DESTROY));
        assertEquals(1, creeper.size(), "the block inside stays, the one outside breaks");
        assertEquals(30, creeper.getFirst().getX());
        List<Block> tnt = new ArrayList<>(List.of(block(Material.STONE, 1, 64, 1)));
        fire(new EntityExplodeEvent(typed(TNTPrimed.class, EntityType.TNT, 1, 64, 1), new Location(WORLD, 1, 64, 1), tnt, 4f, ExplosionResult.DESTROY));
        assertEquals(1, tnt.size(), "TNT still breaks blocks");
        areas(spawn().withFlag(Flag.TNT, FlagState.ALLOW));
        List<Block> tnt2 = new ArrayList<>(List.of(block(Material.STONE, 1, 64, 1)));
        fire(new EntityExplodeEvent(typed(TNTPrimed.class, EntityType.TNT, 1, 64, 1), new Location(WORLD, 1, 64, 1), tnt2, 4f, ExplosionResult.DESTROY));
        assertEquals(1, tnt2.size(), "tnt allowed alone wins over explosions-blocks");
        assertFalse(fire(new TNTPrimeEvent(block(Material.TNT, 2, 64, 2), TNTPrimeEvent.PrimeCause.REDSTONE, null, null)).isCancelled());
    }

    @Test void lightningAndItsFireAndLavaFire() {
        LightningStrike in = entity(LightningStrike.class, 2, 64, 2), out = entity(LightningStrike.class, 32, 64, 2);
        assertTrue(fire(new LightningStrikeEvent(WORLD, in, LightningStrikeEvent.Cause.WEATHER)).isCancelled());
        assertFalse(fire(new LightningStrikeEvent(WORLD, out, LightningStrikeEvent.Cause.WEATHER)).isCancelled());
        assertFalse(fire(new LightningStrikeEvent(WORLD, in, LightningStrikeEvent.Cause.COMMAND)).isCancelled(), "commands still strike");
        areas(spawn().withFlag(Flag.FIRE, FlagState.ALLOW).withFlag(Flag.LAVA_FIRE, FlagState.DENY));
        assertTrue(fire(new BlockIgniteEvent(block(Material.AIR, 2, 64, 2), BlockIgniteEvent.IgniteCause.LAVA, (Block) null)).isCancelled());
        assertFalse(fire(new BlockIgniteEvent(block(Material.AIR, 2, 64, 2), BlockIgniteEvent.IgniteCause.LIGHTNING, (Block) null)).isCancelled(), "lightning fire follows fire");
        assertFalse(fire(new BlockIgniteEvent(block(Material.AIR, 32, 64, 2), BlockIgniteEvent.IgniteCause.LAVA, (Block) null)).isCancelled());
    }

    @Test void raidsAndPortals() {
        Player p = player(0, 64, 0);
        org.bukkit.Raid raid = mock(org.bukkit.Raid.class);
        when(raid.getLocation()).thenReturn(new Location(WORLD, 2, 64, 2));
        assertTrue(fire(new org.bukkit.event.raid.RaidTriggerEvent(raid, WORLD, p)).isCancelled());
        org.bukkit.Raid far = mock(org.bukkit.Raid.class);
        when(far.getLocation()).thenReturn(new Location(WORLD, 40, 64, 2));
        assertFalse(fire(new org.bukkit.event.raid.RaidTriggerEvent(far, WORLD, player(40, 64, 0))).isCancelled());
        assertFalse(fire(new PlayerPortalEvent(p, new Location(WORLD, 1, 64, 1), new Location(WORLD, 100, 64, 100))).isCancelled(), "portals stay usable in the spawn");
        areas(spawn().withFlag(Flag.PORTAL_USE, FlagState.DENY));
        assertTrue(fire(new PlayerPortalEvent(p, new Location(WORLD, 1, 64, 1), new Location(WORLD, 100, 64, 100))).isCancelled());
        assertFalse(fire(new PlayerPortalEvent(player(40, 64, 0), new Location(WORLD, 40, 64, 1), new Location(WORLD, 100, 64, 100))).isCancelled());
        assertTrue(fire(new EntityPortalEvent(entity(Cow.class, 1, 64, 1), new Location(WORLD, 1, 64, 1), new Location(WORLD, 100, 64, 100))).isCancelled());
        assertFalse(fire(new EntityPortalEvent(entity(Cow.class, 40, 64, 1), new Location(WORLD, 40, 64, 1), new Location(WORLD, 100, 64, 100))).isCancelled());
    }

    // ---- world

    @Test void iceAndSnowFormAndMelt() {
        assertTrue(fire(new BlockFormEvent(block(Material.WATER, 2, 64, 2), state(Material.ICE, 2, 64, 2))).isCancelled());
        assertFalse(fire(new BlockFormEvent(block(Material.WATER, 32, 64, 2), state(Material.ICE, 32, 64, 2))).isCancelled());
        assertTrue(fire(new BlockFormEvent(block(Material.AIR, 2, 64, 2), state(Material.SNOW, 2, 64, 2))).isCancelled());
        assertFalse(fire(new BlockFormEvent(block(Material.AIR, 2, 64, 2), state(Material.OBSIDIAN, 2, 64, 2))).isCancelled(), "other forming stays vanilla");
        assertTrue(fire(new BlockFadeEvent(block(Material.ICE, 2, 64, 2), state(Material.WATER, 2, 64, 2))).isCancelled());
        assertTrue(fire(new BlockFadeEvent(block(Material.SNOW, 2, 64, 2), state(Material.AIR, 2, 64, 2))).isCancelled());
        assertFalse(fire(new BlockFadeEvent(block(Material.SNOW, 32, 64, 2), state(Material.AIR, 32, 64, 2))).isCancelled());
        assertFalse(fire(new BlockFadeEvent(block(Material.FIRE, 2, 64, 2), state(Material.AIR, 2, 64, 2))).isCancelled(), "fire always burns out");
        assertFalse(fire(new BlockFadeEvent(block(Material.FROSTED_ICE, 2, 64, 2), state(Material.WATER, 2, 64, 2))).isCancelled(), "frost walker ice melts");
        assertTrue(fire(new BlockFadeEvent(block(Material.BRAIN_CORAL, 2, 64, 2), state(Material.DEAD_BRAIN_CORAL, 2, 64, 2))).isCancelled());
        assertTrue(fire(new BlockFadeEvent(block(Material.FARMLAND, 2, 64, 2), state(Material.DIRT, 2, 64, 2))).isCancelled(), "block-fade");
        areas(spawn().withFlag(Flag.ICE_MELT, FlagState.ALLOW));
        assertFalse(fire(new BlockFadeEvent(block(Material.ICE, 2, 64, 2), state(Material.WATER, 2, 64, 2))).isCancelled());
    }

    @Test void snowGolemsAndFrostWalker() {
        Snowman golem = typed(Snowman.class, EntityType.SNOW_GOLEM, 2, 64, 2);
        assertTrue(fire(new EntityBlockFormEvent(golem, block(Material.AIR, 2, 64, 2), state(Material.SNOW, 2, 64, 2))).isCancelled());
        Snowman far = typed(Snowman.class, EntityType.SNOW_GOLEM, 32, 64, 2);
        assertFalse(fire(new EntityBlockFormEvent(far, block(Material.AIR, 32, 64, 2), state(Material.SNOW, 32, 64, 2))).isCancelled());
        Player p = player(0, 64, 0);
        assertTrue(fire(new EntityBlockFormEvent(p, block(Material.WATER, 2, 63, 2), state(Material.FROSTED_ICE, 2, 63, 2))).isCancelled());
        assertFalse(fire(new EntityBlockFormEvent(p, block(Material.WATER, 32, 63, 2), state(Material.FROSTED_ICE, 32, 63, 2))).isCancelled());
    }

    @Test void spreadingGrowingAndCrossingTheBorder() {
        assertTrue(fire(new BlockSpreadEvent(block(Material.DIRT, 2, 64, 2), block(Material.GRASS_BLOCK, 3, 64, 2), state(Material.GRASS_BLOCK, 2, 64, 2))).isCancelled());
        assertFalse(fire(new BlockSpreadEvent(block(Material.DIRT, 32, 64, 2), block(Material.GRASS_BLOCK, 33, 64, 2), state(Material.GRASS_BLOCK, 32, 64, 2))).isCancelled());
        assertTrue(fire(new BlockSpreadEvent(block(Material.AIR, 2, 64, 2), block(Material.VINE, 2, 65, 2), state(Material.VINE, 2, 64, 2))).isCancelled());
        assertTrue(fire(new BlockSpreadEvent(block(Material.STONE, 2, 64, 2), block(Material.SCULK_CATALYST, 3, 64, 2), state(Material.SCULK, 2, 64, 2))).isCancelled());
        assertTrue(fire(new BlockSpreadEvent(block(Material.AIR, 2, 64, 2), block(Material.RED_MUSHROOM, 3, 64, 2), state(Material.RED_MUSHROOM, 2, 64, 2))).isCancelled());
        assertTrue(fire(new BlockGrowEvent(block(Material.WHEAT, 2, 64, 2), state(Material.WHEAT, 2, 64, 2))).isCancelled());
        assertFalse(fire(new BlockGrowEvent(block(Material.WHEAT, 32, 64, 2), state(Material.WHEAT, 32, 64, 2))).isCancelled());
        List<BlockState> tree = new ArrayList<>(List.of(state(Material.OAK_LOG, 11, 64, 0), state(Material.OAK_LEAVES, 9, 66, 0), state(Material.OAK_LEAVES, 12, 66, 0)));
        fire(new StructureGrowEvent(new Location(WORLD, 11, 64, 0), TreeType.TREE, false, null, tree));
        assertEquals(2, tree.size(), "a tree outside puts no leaves inside");
        List<BlockState> inside = new ArrayList<>(List.of(state(Material.OAK_LOG, 5, 64, 0), state(Material.OAK_LEAVES, 6, 66, 0)));
        fire(new StructureGrowEvent(new Location(WORLD, 5, 64, 0), TreeType.TREE, false, null, inside));
        assertEquals(2, inside.size(), "growth-in is about crossing: a tree inside is crop-growth's business, not this one's");
        List<BlockState> water = new ArrayList<>(List.of(state(Material.WATER, 9, 64, 0), state(Material.WATER, 12, 64, 0)));
        fire(new SpongeAbsorbEvent(block(Material.SPONGE, 12, 64, 1), water));
        assertEquals(1, water.size(), "a sponge outside does not drain the water inside");
        assertEquals(12, water.getFirst().getX());
    }

    @Test void theDragonEggStays() {
        assertTrue(fire(new BlockFromToEvent(block(Material.DRAGON_EGG, 2, 64, 2), block(Material.AIR, 30, 64, 2))).isCancelled());
        assertFalse(fire(new BlockFromToEvent(block(Material.DRAGON_EGG, 32, 64, 2), block(Material.AIR, 40, 64, 2))).isCancelled());
        assertTrue(fire(new BlockFromToEvent(block(Material.DRAGON_EGG, 32, 64, 2), block(Material.AIR, 2, 64, 2))).isCancelled(), "nor jumps in");
    }

    @Test void fallingBlocksFromOutsideDoNotLandInside() {
        Map<String, int[]> data = new HashMap<>();
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        org.mockito.Mockito.doAnswer(i -> { data.put("from", i.getArgument(2)); return null; }).when(pdc).set(any(), any(), any());
        when(pdc.get(ProtectHandlers.FALL_FROM, PersistentDataType.INTEGER_ARRAY)).thenAnswer(i -> data.get("from"));
        FallingBlock sand = entity(FallingBlock.class, 14, 70, 0);
        when(sand.getPersistentDataContainer()).thenReturn(pdc);
        fire(new EntitySpawnEvent(sand));
        assertArrayEquals(new int[]{14, 70, 0}, data.get("from"), "the start is remembered");
        BlockData landing = mock(BlockData.class);
        when(landing.getMaterial()).thenReturn(Material.SAND);
        assertTrue(fire(new EntityChangeBlockEvent(sand, block(Material.AIR, 8, 64, 0), landing)).isCancelled(), "from outside into the area");
        assertFalse(fire(new EntityChangeBlockEvent(sand, block(Material.AIR, 14, 64, 0), landing)).isCancelled(), "outside");
        data.put("from", new int[]{5, 70, 0});
        assertFalse(fire(new EntityChangeBlockEvent(sand, block(Material.AIR, 6, 64, 0), landing)).isCancelled(), "started inside: vanilla");
    }
}
