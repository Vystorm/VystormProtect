package at.esoren.vystormprotect;

import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.schedule.TaskGroup;
import java.lang.reflect.Field;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.plugin.java.JavaPlugin;
import org.junit.jupiter.api.Test;

/** Disabling or reloading closes the area chest menu: without its click listener the icons could be taken out. */
class DisableTest {
    @Test void disablingClosesTheAreaChestMenu() throws Exception {
        ProtectPlugin plugin = new ProtectPlugin(mock(JavaPlugin.class));
        API core = mock(API.class, RETURNS_DEEP_STUBS);
        Field field = ProtectPlugin.class.getDeclaredField("core");
        field.setAccessible(true);
        field.set(plugin, core);
        Player player = mock(Player.class), elsewhere = mock(Player.class);
        InventoryView view = mock(InventoryView.class);
        Inventory inventory = mock(Inventory.class);
        when(player.getOpenInventory()).thenReturn(view);
        when(elsewhere.getOpenInventory()).thenReturn(view);
        when(core.compat().inventory().top(view)).thenReturn(inventory);
        try (var bukkit = mockStatic(Bukkit.class); var tasks = mockStatic(TaskGroup.class)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(player, elsewhere));
            tasks.when(() -> TaskGroup.owns(player)).thenReturn(true);
            for (InventoryHolder holder : List.<InventoryHolder>of(mock(AreaChest.class), mock(org.bukkit.block.Chest.class))) {
                when(inventory.getHolder()).thenReturn(holder);
                plugin.onDisable();
            }
        }
        verify(player, times(1)).closeInventory();   // the area menu, not a chest of the world
        verify(elsewhere, never()).closeInventory(); // Folia: a player of another region is not touched
    }
}
