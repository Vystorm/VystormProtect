package at.esoren.vystormprotect;

import static at.esoren.vystormprotect.Fakes.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage;
import Vystorm.vystorm_core._coreMethods.eventRegulator.EventStageTesting;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.ExplosionResult;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.event.Event;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockIgniteEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockSpreadEvent;
import org.bukkit.event.block.LeavesDecayEvent;
import org.bukkit.event.block.TNTPrimeEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityToggleGlideEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Every handler through Core's real stage dispatcher, each with a case inside the spawn area (radius 10 around 0 0)
 * and a control case outside (x 30). A plugin that runs after PROTECT records what reached it.
 */
class HandlersTest {
    private static final org.bukkit.damage.DamageSource SOURCE = mock(org.bukkit.damage.DamageSource.class);
    private final boolean[] on = {true}, yields = {false};
    private final List<String> reached = new ArrayList<>();
    private final List<Player> told = new ArrayList<>();
    private EventStageTesting stages;
    private Guard guard;

    @BeforeEach void setUp() {
        guard = guard(List.of(spawn()), on, yields);
        stages = EventStageTesting.detached();
        new ProtectHandlers(guard, told::add).register(EventStageTesting.plugin("VystormProtect"), stages.stages());
    }

    private <E extends Event> E fire(E event) { return stages.fire(event); }

    private boolean cancelled(org.bukkit.event.Cancellable e) { return e.isCancelled(); }

    // ---- building

    @Test void breakingInsideIsDeniedOutsideNot() {
        Player p = player(0, 64, 0);
        assertTrue(cancelled(fire(new BlockBreakEvent(block(Material.STONE, 3, 64, 3), p))));
        assertFalse(cancelled(fire(new BlockBreakEvent(block(Material.STONE, 30, 64, 3), p))));
        assertEquals(1, told.size(), "the player is told once");
    }

    @Test void placingInsideIsDenied() {
        Player p = player(0, 64, 0);
        Block inside = block(Material.STONE, 10, 64, 0), outside = block(Material.STONE, 11, 64, 0);
        assertTrue(cancelled(fire(new BlockPlaceEvent(inside, mock(BlockState.class), block(Material.STONE, 10, 63, 0), mock(ItemStack.class), p, true, EquipmentSlot.HAND))));
        assertFalse(cancelled(fire(new BlockPlaceEvent(outside, mock(BlockState.class), block(Material.STONE, 11, 63, 0), mock(ItemStack.class), p, true, EquipmentSlot.HAND))));
    }

    @Test void bucketsInsideAreDenied() {
        Player p = player(0, 64, 0);
        assertTrue(cancelled(fire(new PlayerBucketEmptyEvent(p, block(Material.AIR, 1, 64, 1), block(Material.STONE, 1, 63, 1), BlockFace.UP, Material.LAVA_BUCKET, mock(ItemStack.class), EquipmentSlot.HAND))));
        assertFalse(cancelled(fire(new PlayerBucketEmptyEvent(p, block(Material.AIR, 31, 64, 1), block(Material.STONE, 31, 63, 1), BlockFace.UP, Material.LAVA_BUCKET, mock(ItemStack.class), EquipmentSlot.HAND))));
    }

    @Test void bypassLiftsPlayerFlagsOnlyWithThePermission() {
        Player staff = player(0, 64, 0, Guard.BYPASS);
        Player noPerm = player(0, 64, 0);
        guard.toggleBypass(staff.getUniqueId());
        guard.toggleBypass(noPerm.getUniqueId());
        assertFalse(cancelled(fire(new BlockBreakEvent(block(Material.STONE, 3, 64, 3), staff))));
        assertTrue(cancelled(fire(new BlockBreakEvent(block(Material.STONE, 3, 64, 3), noPerm))), "toggled on without the permission does nothing");
        guard.toggleBypass(staff.getUniqueId());
        assertTrue(cancelled(fire(new BlockBreakEvent(block(Material.STONE, 3, 64, 3), staff))), "bypass off again");
    }

    @Test void masterSwitchOffDeniesNothing() {
        on[0] = false;
        assertFalse(cancelled(fire(new BlockBreakEvent(block(Material.STONE, 3, 64, 3), player(0, 64, 0)))));
        List<Block> blocks = new ArrayList<>(List.of(block(Material.STONE, 1, 64, 1)));
        fire(new BlockExplodeEvent(block(Material.AIR, 1, 64, 1), mock(BlockState.class), blocks, 1f, ExplosionResult.DESTROY));
        assertEquals(1, blocks.size());
    }

    @Test void estatesPlotsDecidePlayerFlagsButNotWorldFlags() {
        yields[0] = true;
        assertFalse(cancelled(fire(new BlockBreakEvent(block(Material.STONE, 3, 64, 3), player(0, 64, 0)))), "the plot plugin decides");
        assertTrue(cancelled(fire(new BlockBurnEvent(block(Material.OAK_PLANKS, 3, 64, 3), block(Material.FIRE, 3, 65, 3)))), "fire is still denied");
        assertTrue(fire(new EntityChangeBlockEvent(entity(Enderman.class, 3, 64, 3), block(Material.GRASS_BLOCK, 3, 64, 3), null)).isCancelled());
    }

    @Test void neverUncancelsWhatAnotherPluginDenied() {
        Plugin other = EventStageTesting.plugin("AOther");
        stages.handle(other, BlockBreakEvent.class, EventStage.PROTECT, e -> e.setCancelled(true));
        stages.handle(EventStageTesting.plugin("Later"), BlockBreakEvent.class, EventStage.OBSERVE, e -> reached.add("observe"));
        assertTrue(cancelled(fire(new BlockBreakEvent(block(Material.STONE, 30, 64, 3), player(30, 64, 0)))));
        assertEquals(List.of(), reached);
    }

    // ---- interaction

    private PlayerInteractEvent click(Player p, Material type, int x, ItemStack item) {
        return new PlayerInteractEvent(p, Action.RIGHT_CLICK_BLOCK, item, block(type, x, 64, 0), BlockFace.UP, EquipmentSlot.HAND);
    }

    @Test void containersAndRedstoneAreDeniedDoorsAndButtonsAllowed() {
        Player p = player(0, 64, 0);
        assertEquals(Event.Result.DENY, fire(click(p, Material.CHEST, 2, null)).useInteractedBlock());
        assertEquals(Event.Result.DENY, fire(click(p, Material.LEVER, 2, null)).useInteractedBlock());
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.OAK_DOOR, 2, null)).useInteractedBlock());
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.STONE_BUTTON, 2, null)).useInteractedBlock());
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.CHEST, 25, null)).useInteractedBlock(), "outside");
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.OAK_SIGN, 2, null)).useInteractedBlock(), "clicking a sign stays for sign plugins");
    }

    @Test void dyeOnASignAndRiskyItemsAreDenied() {
        Player p = player(0, 64, 0);
        ItemStack dye = mock(ItemStack.class);
        when(dye.getType()).thenReturn(Material.RED_DYE);
        PlayerInteractEvent sign = fire(click(p, Material.OAK_SIGN, 2, dye));
        assertEquals(Event.Result.DENY, sign.useInteractedBlock());
        assertEquals(Event.Result.DENY, sign.useItemInHand());
        ItemStack flint = mock(ItemStack.class);
        when(flint.getType()).thenReturn(Material.FLINT_AND_STEEL);
        assertEquals(Event.Result.DENY, fire(click(p, Material.STONE, 2, flint)).useItemInHand());
        assertNotEquals(Event.Result.DENY, fire(click(p, Material.STONE, 25, flint)).useItemInHand());
        ItemStack egg = mock(ItemStack.class);
        when(egg.getType()).thenReturn(Material.ZOMBIE_SPAWN_EGG);
        assertEquals(Event.Result.DENY, fire(click(p, Material.STONE, 2, egg)).useItemInHand());
    }

    @Test void tramplingFarmlandIsDenied() {
        Player p = player(0, 64, 0);
        PlayerInteractEvent inside = fire(new PlayerInteractEvent(p, Action.PHYSICAL, null, block(Material.FARMLAND, 1, 63, 1), BlockFace.SELF));
        assertEquals(Event.Result.DENY, inside.useInteractedBlock());
        PlayerInteractEvent outside = fire(new PlayerInteractEvent(p, Action.PHYSICAL, null, block(Material.FARMLAND, 31, 63, 1), BlockFace.SELF));
        assertNotEquals(Event.Result.DENY, outside.useInteractedBlock());
        PlayerInteractEvent plate = fire(new PlayerInteractEvent(p, Action.PHYSICAL, null, block(Material.STONE_PRESSURE_PLATE, 1, 64, 1), BlockFace.SELF));
        assertNotEquals(Event.Result.DENY, plate.useInteractedBlock(), "pressure plates are allowed in the spawn preset");
    }

    @Test void framesAndStandsAreProtected() {
        Player p = player(0, 64, 0);
        assertTrue(fire(new PlayerInteractEntityEvent(p, entity(ItemFrame.class, 2, 64, 2))).isCancelled());
        assertFalse(fire(new PlayerInteractEntityEvent(p, entity(ItemFrame.class, 32, 64, 2))).isCancelled());
        assertTrue(fire(new EntityDamageByEntityEvent(p, entity(ArmorStand.class, 2, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 1)).isCancelled());
        assertFalse(fire(new PlayerInteractEntityEvent(p, entity(Cow.class, 2, 64, 2))).isCancelled(), "other entities are not frames or stands");
    }

    @Test void endCrystalsCannotBeSetOffInsideAndTheirBlastBreaksNothingThere() {
        Player p = player(0, 64, 0);
        org.bukkit.entity.EnderCrystal inside = entity(org.bukkit.entity.EnderCrystal.class, 2, 64, 2), outside = entity(org.bukkit.entity.EnderCrystal.class, 32, 64, 2);
        assertTrue(fire(new EntityDamageByEntityEvent(p, inside, EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 1)).isCancelled(), "hit by a player");
        assertFalse(fire(new EntityDamageByEntityEvent(p, outside, EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 1)).isCancelled(), "control outside");
        assertTrue(fire(new EntityDamageEvent(inside, EntityDamageEvent.DamageCause.BLOCK_EXPLOSION, SOURCE, 1)).isCancelled(), "set off by another blast");
        List<Block> blocks = new ArrayList<>(List.of(block(Material.STONE, 9, 64, 0), block(Material.STONE, 12, 64, 0)));
        fire(new EntityExplodeEvent(entity(org.bukkit.entity.EnderCrystal.class, 11, 64, 0), new Location(WORLD, 11, 64, 0), blocks, 1f, ExplosionResult.DESTROY));
        assertEquals(List.of(12), blocks.stream().map(Block::getX).toList());
        assertEquals(Flag.END_CRYSTALS, ProtectHandlers.explosionFlag(inside));
        assertEquals(Flag.EXPLOSIONS_BLOCKS, Flag.END_CRYSTALS.parent(), "follows explosions-blocks until set");
    }

    @Test void blastsAndFishingRodsLeaveFramesAndStandsInside() {
        Player p = player(0, 64, 0);
        // a creeper blast: creeper-blocks follows entity-grief, explosions-blocks counts as well
        assertTrue(fire(new EntityDamageByEntityEvent(entity(Creeper.class, 3, 64, 3), entity(ItemFrame.class, 2, 64, 2),
                EntityDamageEvent.DamageCause.ENTITY_EXPLOSION, SOURCE, 1)).isCancelled());
        assertFalse(fire(new EntityDamageByEntityEvent(entity(Creeper.class, 33, 64, 3), entity(ItemFrame.class, 32, 64, 2),
                EntityDamageEvent.DamageCause.ENTITY_EXPLOSION, SOURCE, 1)).isCancelled());
        assertTrue(fire(new EntityDamageByEntityEvent(entity(org.bukkit.entity.EnderCrystal.class, 3, 64, 3), entity(ArmorStand.class, 2, 64, 2),
                EntityDamageEvent.DamageCause.ENTITY_EXPLOSION, SOURCE, 1)).isCancelled());
        // fishing is allowed in the spawn preset, pulling a stand off its place is not
        org.bukkit.entity.FishHook hook = entity(org.bukkit.entity.FishHook.class, 2, 64, 2);
        assertTrue(fire(new org.bukkit.event.player.PlayerFishEvent(p, entity(ArmorStand.class, 2, 64, 2), hook,
                org.bukkit.event.player.PlayerFishEvent.State.CAUGHT_ENTITY)).isCancelled());
        assertFalse(fire(new org.bukkit.event.player.PlayerFishEvent(p, entity(Cow.class, 2, 64, 2), hook,
                org.bukkit.event.player.PlayerFishEvent.State.CAUGHT_ENTITY)).isCancelled(), "a cow on the line stays fishing");
        assertFalse(fire(new org.bukkit.event.player.PlayerFishEvent(p, entity(ArmorStand.class, 32, 64, 2), hook,
                org.bukkit.event.player.PlayerFishEvent.State.CAUGHT_ENTITY)).isCancelled(), "outside");
    }

    @Test void droppingIsAllowedInTheSpawnPresetAndDeniedWhenSet() {
        Player p = player(0, 64, 0);
        Item item = entity(Item.class, 0, 64, 0);
        assertFalse(fire(new PlayerDropItemEvent(p, item)).isCancelled());
        guard.index(AreaIndex.of(List.of(spawn().withFlag(Flag.ITEM_DROP, FlagState.DENY).withFlag(Flag.ITEM_PICKUP, FlagState.DENY))));
        assertTrue(fire(new PlayerDropItemEvent(p, item)).isCancelled());
        assertTrue(fire(new EntityPickupItemEvent(p, item, 0)).isCancelled());
        Player far = player(40, 64, 0);
        assertFalse(fire(new PlayerDropItemEvent(far, entity(Item.class, 40, 64, 0))).isCancelled());
    }

    // ---- combat

    @Test void damageIsVanillaInTheSpawnAndCanBeDenied() {
        Player p = player(0, 64, 0);
        assertFalse(fire(new EntityDamageEvent(p, EntityDamageEvent.DamageCause.FALL, SOURCE, 3)).isCancelled());
        guard.index(AreaIndex.of(List.of(spawn().withFlag(Flag.DAMAGE, FlagState.DENY))));
        assertTrue(fire(new EntityDamageEvent(p, EntityDamageEvent.DamageCause.FALL, SOURCE, 3)).isCancelled());
        assertFalse(fire(new EntityDamageEvent(player(40, 64, 0), EntityDamageEvent.DamageCause.FALL, SOURCE, 3)).isCancelled());
    }

    @Test void pvpIsLeftToTheCombatPolicy() {
        Player a = player(0, 64, 0), b = player(1, 64, 0);
        assertFalse(fire(new EntityDamageByEntityEvent(a, b, EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled(),
                "the stage handler leaves PvP alone, Core's CombatRegistry asks PvpPolicy");
        PvpPolicy policy = new PvpPolicy(guard);
        var deny = Vystorm.vystorm_core.combat.CombatRegistry.Decision.DENY;
        var pass = Vystorm.vystorm_core.combat.CombatRegistry.Decision.PASS;
        assertEquals(deny, policy.evaluate(new Vystorm.vystorm_core.combat.CombatRegistry.Context(a, b)));
        assertEquals(deny, policy.evaluate(new Vystorm.vystorm_core.combat.CombatRegistry.Context(player(40, 64, 0), b)), "target inside");
        assertEquals(pass, policy.evaluate(new Vystorm.vystorm_core.combat.CombatRegistry.Context(player(40, 64, 0), player(41, 64, 0))));
        assertEquals(pass, policy.evaluate(new Vystorm.vystorm_core.combat.CombatRegistry.Context(a, b, Vystorm.vystorm_core.combat.CombatRegistry.Kind.SUPPORT)), "healing passes");
        on[0] = false;
        assertEquals(pass, policy.evaluate(new Vystorm.vystorm_core.combat.CombatRegistry.Context(a, b)));
    }

    @Test void animalsAreProtectedFromPlayers() {
        Player p = player(0, 64, 0);
        assertTrue(fire(new EntityDamageByEntityEvent(p, entity(Cow.class, 2, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled());
        assertFalse(fire(new EntityDamageByEntityEvent(p, entity(Cow.class, 32, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled());
        assertFalse(fire(new EntityDamageByEntityEvent(p, entity(Zombie.class, 2, 64, 2), EntityDamageEvent.DamageCause.ENTITY_ATTACK, SOURCE, 2)).isCancelled(), "monsters may be hit");
    }

    @Test void hungerIsAllowedByDefaultAndCanBeStopped() {
        Player p = player(0, 64, 0);
        assertFalse(fire(new FoodLevelChangeEvent(p, 19)).isCancelled());
        guard.index(AreaIndex.of(List.of(spawn().withFlag(Flag.HUNGER, FlagState.DENY))));
        assertTrue(fire(new FoodLevelChangeEvent(p, 19)).isCancelled());
        assertFalse(fire(new FoodLevelChangeEvent(p, 20)).isCancelled(), "eating still works");
    }

    // ---- mobs

    @Test void monstersDoNotSpawnInsideButCommandsStillWork() {
        assertTrue(fire(new CreatureSpawnEvent(entity(Zombie.class, 2, 64, 2), CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled());
        assertFalse(fire(new CreatureSpawnEvent(entity(Zombie.class, 32, 64, 2), CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled());
        assertFalse(fire(new CreatureSpawnEvent(entity(Zombie.class, 2, 64, 2), CreatureSpawnEvent.SpawnReason.COMMAND)).isCancelled());
        assertFalse(fire(new CreatureSpawnEvent(entity(Cow.class, 2, 64, 2), CreatureSpawnEvent.SpawnReason.NATURAL)).isCancelled(), "animals are not monsters");
    }

    @Test void mobsChangingBlocksAreDeniedFallingBlocksNot() {
        assertTrue(fire(new EntityChangeBlockEvent(entity(Enderman.class, 2, 64, 2), block(Material.GRASS_BLOCK, 2, 64, 2), null)).isCancelled());
        assertFalse(fire(new EntityChangeBlockEvent(entity(Enderman.class, 32, 64, 2), block(Material.GRASS_BLOCK, 32, 64, 2), null)).isCancelled());
        assertFalse(fire(new EntityChangeBlockEvent(entity(FallingBlock.class, 2, 64, 2), block(Material.AIR, 2, 64, 2), null)).isCancelled());
        Player p = player(0, 64, 0);
        assertTrue(fire(new EntityChangeBlockEvent(p, block(Material.OAK_LOG, 2, 64, 2), null)).isCancelled(), "stripping a log is building");
    }

    // ---- environment

    @Test void explosionsKeepInsideBlocksAndBreakOutsideBlocks() {
        List<Block> blocks = new ArrayList<>();
        for (int x = 7; x <= 14; x++) blocks.add(block(Material.STONE, x, 64, 0));
        fire(new EntityExplodeEvent(entity(Creeper.class, 11, 64, 0), new Location(WORLD, 11, 64, 0), blocks, 1f, ExplosionResult.DESTROY));
        assertEquals(List.of(11, 12, 13, 14), blocks.stream().map(Block::getX).toList());
        List<Block> tnt = new ArrayList<>(List.of(block(Material.STONE, 9, 64, 0), block(Material.STONE, 12, 64, 0)));
        fire(new BlockExplodeEvent(block(Material.AIR, 11, 64, 0), mock(BlockState.class), tnt, 1f, ExplosionResult.DESTROY));
        assertEquals(List.of(12), tnt.stream().map(Block::getX).toList());
    }

    @Test void tntCannotBePrimedInside() {
        assertTrue(fire(new TNTPrimeEvent(block(Material.TNT, 2, 64, 2), TNTPrimeEvent.PrimeCause.REDSTONE, null, null)).isCancelled());
        assertFalse(fire(new TNTPrimeEvent(block(Material.TNT, 32, 64, 2), TNTPrimeEvent.PrimeCause.REDSTONE, null, null)).isCancelled());
    }

    @Test void fireNeitherSpreadsNorBurnsNorIsLitInside() {
        assertTrue(fire(new BlockBurnEvent(block(Material.OAK_PLANKS, 2, 64, 2), block(Material.FIRE, 2, 65, 2))).isCancelled());
        assertFalse(fire(new BlockBurnEvent(block(Material.OAK_PLANKS, 32, 64, 2), block(Material.FIRE, 32, 65, 2))).isCancelled());
        assertTrue(fire(new BlockIgniteEvent(block(Material.AIR, 2, 64, 2), BlockIgniteEvent.IgniteCause.LAVA, (Block) null)).isCancelled());
        BlockState fireState = mock(BlockState.class);
        when(fireState.getType()).thenReturn(Material.FIRE);
        assertTrue(fire(new BlockSpreadEvent(block(Material.AIR, 2, 64, 2), block(Material.FIRE, 3, 64, 2), fireState)).isCancelled());
        BlockState grass = mock(BlockState.class);
        when(grass.getType()).thenReturn(Material.GRASS_BLOCK);
        // 0.4.0: grass has its own flag (denied in the spawn preset); with only fire denied it spreads
        guard.index(AreaIndex.of(List.of(spawn().withFlag(Flag.GRASS_SPREAD, FlagState.ALLOW))));
        assertFalse(fire(new BlockSpreadEvent(block(Material.DIRT, 2, 64, 2), block(Material.GRASS_BLOCK, 3, 64, 2), grass)).isCancelled(), "grass spreading is not fire");
        guard.index(AreaIndex.of(List.of(spawn())));
        Player staff = player(0, 64, 0, Guard.BYPASS);
        guard.toggleBypass(staff.getUniqueId());
        assertFalse(fire(new BlockIgniteEvent(block(Material.AIR, 2, 64, 2), BlockIgniteEvent.IgniteCause.FLINT_AND_STEEL, staff)).isCancelled());
    }

    @Test void fluidsFromOutsideDoNotFlowIn() {
        assertTrue(fire(new BlockFromToEvent(block(Material.LAVA, 11, 64, 0), block(Material.AIR, 10, 64, 0))).isCancelled());
        assertFalse(fire(new BlockFromToEvent(block(Material.LAVA, 9, 64, 0), block(Material.AIR, 10, 64, 0))).isCancelled(), "inside flows freely");
        assertFalse(fire(new BlockFromToEvent(block(Material.LAVA, 31, 64, 0), block(Material.AIR, 32, 64, 0))).isCancelled());
    }

    @Test void pistonsCannotPushOrPullAcrossTheBorder() {
        Block base = block(Material.PISTON, 12, 64, 0);
        assertTrue(fire(new BlockPistonExtendEvent(base, List.of(block(Material.STONE, 11, 64, 0)), BlockFace.WEST)).isCancelled());
        assertFalse(fire(new BlockPistonExtendEvent(base, List.of(), BlockFace.EAST)).isCancelled());
        assertTrue(fire(new BlockPistonRetractEvent(base, List.of(block(Material.STONE, 10, 64, 0)), BlockFace.WEST)).isCancelled());
        Block insideBase = block(Material.PISTON, 9, 64, 0);
        assertFalse(fire(new BlockPistonExtendEvent(insideBase, List.of(block(Material.STONE, 10, 64, 0)), BlockFace.EAST)).isCancelled(), "pushing out is allowed");
    }

    @Test void dispensersOutsideCannotShootIn() {
        Block dispenser = block(Material.DISPENSER, 11, 64, 0);
        Directional facing = mock(Directional.class);
        when(facing.getFacing()).thenReturn(BlockFace.WEST);
        when(dispenser.getBlockData()).thenReturn(facing);
        assertTrue(fire(new BlockDispenseEvent(dispenser, mock(ItemStack.class), new org.bukkit.util.Vector())).isCancelled());
        Directional east = mock(Directional.class);
        when(east.getFacing()).thenReturn(BlockFace.EAST);
        Block away = block(Material.DISPENSER, 11, 64, 0);
        when(away.getBlockData()).thenReturn(east);
        assertFalse(fire(new BlockDispenseEvent(away, mock(ItemStack.class), new org.bukkit.util.Vector())).isCancelled());
    }

    private static Inventory inventory(Location at) {
        Inventory inv = mock(Inventory.class);
        when(inv.getLocation()).thenReturn(at);
        return inv;
    }

    @Test void hoppersOutsideCannotPullFromInside() {
        Inventory chestInside = inventory(new Location(WORLD, 10, 64, 0)), hopperOutside = inventory(new Location(WORLD, 11, 64, 0));
        assertTrue(fire(new InventoryMoveItemEvent(chestInside, mock(ItemStack.class), hopperOutside, true)).isCancelled());
        Inventory hopperInside = inventory(new Location(WORLD, 9, 64, 0));
        assertFalse(fire(new InventoryMoveItemEvent(chestInside, mock(ItemStack.class), hopperInside, true)).isCancelled());
        assertFalse(fire(new InventoryMoveItemEvent(hopperOutside, mock(ItemStack.class), chestInside, true)).isCancelled(), "into the area is fine");
    }

    @Test void portalsDoNotFormInside() {
        BlockState in = mock(BlockState.class);
        when(in.getWorld()).thenReturn(WORLD);
        when(in.getX()).thenReturn(2);
        when(in.getY()).thenReturn(64);
        when(in.getZ()).thenReturn(2);
        assertTrue(fire(new PortalCreateEvent(new ArrayList<>(List.of(in)), WORLD, null, PortalCreateEvent.CreateReason.FIRE)).isCancelled());
        BlockState out = mock(BlockState.class);
        when(out.getWorld()).thenReturn(WORLD);
        when(out.getX()).thenReturn(40);
        when(out.getY()).thenReturn(64);
        assertFalse(fire(new PortalCreateEvent(new ArrayList<>(List.of(out)), WORLD, null, PortalCreateEvent.CreateReason.FIRE)).isCancelled());
    }

    @Test void leavesDecayInTheSpawnPresetAndCanBeStopped() {
        assertFalse(fire(new LeavesDecayEvent(block(Material.OAK_LEAVES, 2, 70, 2))).isCancelled());
        guard.index(AreaIndex.of(List.of(spawn().withFlag(Flag.LEAF_DECAY, FlagState.DENY))));
        assertTrue(fire(new LeavesDecayEvent(block(Material.OAK_LEAVES, 2, 70, 2))).isCancelled());
    }

    // ---- movement

    @Test void elytraAndPearlsFollowTheirFlags() {
        Player p = player(0, 64, 0);
        assertFalse(fire(new EntityToggleGlideEvent(p, true)).isCancelled());
        Location inside = new Location(WORLD, 1, 64, 1), outside = new Location(WORLD, 40, 64, 1);
        assertFalse(fire(new PlayerTeleportEvent(p, outside, inside, PlayerTeleportEvent.TeleportCause.ENDER_PEARL)).isCancelled());
        guard.index(AreaIndex.of(List.of(spawn().withFlag(Flag.ELYTRA, FlagState.DENY).withFlag(Flag.PEARLS, FlagState.DENY))));
        assertTrue(fire(new EntityToggleGlideEvent(p, true)).isCancelled());
        assertFalse(fire(new EntityToggleGlideEvent(p, false)).isCancelled(), "landing is never refused");
        assertTrue(fire(new PlayerTeleportEvent(p, outside, inside, PlayerTeleportEvent.TeleportCause.ENDER_PEARL)).isCancelled());
        assertFalse(fire(new PlayerTeleportEvent(p, outside, inside, PlayerTeleportEvent.TeleportCause.COMMAND)).isCancelled(), "only pearls");
    }
}
