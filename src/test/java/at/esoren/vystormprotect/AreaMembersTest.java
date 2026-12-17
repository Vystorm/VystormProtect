package at.esoren.vystormprotect;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import Vystorm.vystorm_core.offer.RegionMembers;
import java.util.*;
import org.bukkit.Location;
import org.bukkit.World;
import org.junit.jupiter.api.Test;

class AreaMembersTest {
    private final UUID manager = UUID.randomUUID(), builder = UUID.randomUUID();

    private boolean trusts(Area area, Location at, UUID holder, UUID visitor) {
        AreaIndex index = AreaIndex.of(List.of(area));
        return RegionMembers.trusts(List.of(new AreaMembers(() -> index)), at, holder, visitor);
    }

    @Test void buildersAreTrustedByTheManagerUntilTheyAreRemovedOrTheirTimeEnds() {
        World world = mock(World.class);
        when(world.getName()).thenReturn("world");
        Location inside = new Location(world, 3, 64, 3), outside = new Location(world, 300, 64, 3);
        Area empty = Area.create("base", "world", Shape.SQUARE, 0, 0, 20, "safe", Map.of());
        Map<UUID, Member> people = new LinkedHashMap<>();
        people.put(manager, new Member(manager, "Ann", Member.Role.MANAGER));
        people.put(builder, new Member(builder, "Ben", Member.Role.BUILDER));
        Area area = empty.withMembers(people);
        assertTrue(trusts(area, inside, manager, builder));
        assertFalse(trusts(area, inside, builder, manager), "a builder's own chest stays his");
        assertFalse(trusts(area, outside, manager, builder));
        assertFalse(trusts(area.withoutMember(builder), inside, manager, builder), "removed");
        people.put(builder, new Member(builder, "Ben", Member.Role.BUILDER, 1));
        assertFalse(trusts(empty.withMembers(people), inside, manager, builder), "access ended");
        assertFalse(trusts(empty, inside, manager, builder));
    }
}
