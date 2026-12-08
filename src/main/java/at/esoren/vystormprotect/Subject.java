package at.esoren.vystormprotect;

import java.util.UUID;

/**
 * Who a flag row is for, as the menu and the console name it: {@code everyone} (the area's own flags),
 * {@code members} (players in any group of the area or with an own entry), {@code non-members}, {@code g.<group>}
 * (an own group of the area), {@code w.<group>} (a global group; its rights are the same in every area it is attached
 * to) or {@code p.<uuid>} (one player).
 */
final class Subject {
    static final String EVERYONE = "everyone", MEMBERS = "members", NON_MEMBERS = "non-members";

    private Subject() {}

    static String own(String group) { return "g." + group; }
    static String global(String group) { return "w." + group; }
    static String player(UUID id) { return "p." + id; }

    static boolean isOwn(String s) { return s != null && s.startsWith("g."); }
    static boolean isGlobal(String s) { return s != null && s.startsWith("w."); }
    static boolean isPlayer(String s) { return s != null && s.startsWith("p."); }

    /** The group name of {@code g.x} or {@code w.x}. */
    static String group(String s) { return s.substring(2); }

    /** The player of {@code p.<uuid>}, or null. */
    static UUID playerId(String s) {
        try { return UUID.fromString(s.substring(2)); } catch (RuntimeException no) { return null; }
    }

    static boolean valid(String s) {
        return EVERYONE.equals(s) || MEMBERS.equals(s) || NON_MEMBERS.equals(s)
                || (isOwn(s) || isGlobal(s)) && Area.validName(group(s)) || isPlayer(s) && playerId(s) != null;
    }
}
