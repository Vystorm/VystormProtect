package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderTesting;
import java.util.List;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class PlaceholdersTest {
    @Test void areaIdPvpAndCountResolveAlsoOffTheServerThread() {
        PlaceholderTesting testing = PlaceholderTesting.detached();
        Guard guard = Fakes.guard(List.of(Fakes.spawn(), AreaTest.circle("market", 100, 0, 5).withFlag(Flag.PVP, FlagState.ALLOW)), null, null);
        ProtectPlaceholders.register(testing.placeholders(), PlaceholderTesting.plugin("VystormProtect"), guard, k -> k);
        Player inside = Fakes.player(1, 64, 1);
        when(inside.isOnline()).thenReturn(true);
        when(inside.getPlayer()).thenReturn(inside);
        assertEquals("spawn vprotect.spawn false 2", testing.resolve(inside, "{protect:area} {protect:area_id} {protect:pvp} {protect:count}"));
        assertEquals("spawn", testing.resolveOffThread(inside, "{protect:area}"));
        Player outside = mock(Player.class);
        when(outside.getUniqueId()).thenReturn(UUID.randomUUID());
        when(outside.isOnline()).thenReturn(true);
        when(outside.getPlayer()).thenReturn(outside);
        when(outside.getLocation()).thenReturn(new Location(Fakes.WORLD, 50, 64, 50));
        assertEquals(" true", testing.resolve(outside, "%vystorm_protect_area% %vystorm_protect_pvp%"));
    }
}
