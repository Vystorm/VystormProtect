package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/** The pure helpers that moved out of ProtectPlugin into ProtectLookups. */
class ProtectLookupsTest {
    @Test void anEmptyListReadsAsADash() {
        assertEquals("-", ProtectLookups.namesOrDash(List.of()));
        assertEquals("Alex, Sam", ProtectLookups.namesOrDash(List.of("Alex", "Sam")));
    }

    @Test void enumNamesAreMatchedExactly() {
        assertTrue(ProtectLookups.enumHas(org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.class, "NATURAL"));
        assertFalse(ProtectLookups.enumHas(org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.class, "natural"));
        assertFalse(ProtectLookups.enumHas(org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.class, "NOT_A_REASON"));
    }

    @Test void theManageNodeOfAnAreaIsUnderManage() {
        assertEquals("vystormprotect.manage.shop", ProtectPlugin.manageNode("shop"));
    }
}
