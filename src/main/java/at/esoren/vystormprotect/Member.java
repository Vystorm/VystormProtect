package at.esoren.vystormprotect;

import java.util.Locale;
import java.util.UUID;

/**
 * A person added to one area. {@link Role#BUILDER}: the area's player flags (build, interact-*, use-items,
 * frames-stands, crop-trample, vehicles-break, item drop and pickup, animals-hurt) do not apply to them; world flags
 * still do. {@link Role#MANAGER}: builder rights plus the menu of this area (settings and people, not delete, kind,
 * priority or new areas). {@code name} is the last known name, for the menu and the file.
 */
record Member(UUID id, String name, Role role, long until) {
    enum Role {
        BUILDER, MANAGER;

        String key() { return name().toLowerCase(Locale.ROOT); }

        /** Null for anything else than builder or manager. */
        static Role parse(String text) {
            if (text == null) return null;
            return switch (text.trim().toLowerCase(Locale.ROOT)) {
                case "builder" -> BUILDER;
                case "manager" -> MANAGER;
                default -> null;
            };
        }
    }

    Member {
        if (id == null) throw new IllegalArgumentException("member id");
        name = name == null || name.isBlank() ? id.toString().substring(0, 8) : name.trim();
        role = role == null ? Role.BUILDER : role;
        until = Math.max(0, until);
    }

    /** Until removed. */
    Member(UUID id, String name, Role role) { this(id, name, role, 0); }

    Member withRole(Role next) { return new Member(id, name, next, until); }

    /** {@code endsAt} epoch seconds, 0 for until removed. */
    Member withUntil(long endsAt) { return new Member(id, name, role, endsAt); }

    /** The access lengths the menu offers, in seconds (0: until removed). */
    static final long[] DURATIONS = {0, 3600, 86_400, 7 * 86_400};
    static final java.util.List<String> DURATION_KEYS = java.util.List.of("forever", "hour", "day", "week");

    /** The text key ({@code access.<key>}) of one of the {@link #DURATIONS}; "forever" for any other length. */
    static String durationKey(long seconds) {
        for (int i = 0; i < DURATIONS.length; i++) if (DURATIONS[i] == seconds) return DURATION_KEYS.get(i);
        return DURATION_KEYS.getFirst();
    }
}
