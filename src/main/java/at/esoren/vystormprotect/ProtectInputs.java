package at.esoren.vystormprotect;

import java.util.Collection;
import java.util.Locale;

/** What players type into commands and menus: area names, numbers, durations, and when the first-run hint shows. Any thread (no server state). */
final class ProtectInputs {
    private ProtectInputs() {}

    /** Null when the name can be used for a new area, else the language key of the reason. */
    static String nameProblem(String text, Collection<String> existing) {
        String n = text == null ? "" : text.trim().toLowerCase(Locale.ROOT);
        if (!Area.validName(n)) return "bad-name";
        if (existing.contains(n)) return "exists";
        return null;
    }

    /** {@code area-1}, {@code area-2} ...: the first that is free. */
    static String nextName(Collection<String> existing) {
        for (int i = 1; ; i++) if (!existing.contains("area-" + i)) return "area-" + i;
    }

    static Integer number(String text) {
        try { return text == null ? null : Integer.parseInt(text.trim()); } catch (NumberFormatException no) { return null; }
    }

    /** The access length of {@code 1h}, {@code 1d}, {@code 7d} or {@code forever} in seconds (0: until removed), or -1. */
    static long length(String text) {
        if (text == null) return 0;
        String value = text.trim().toLowerCase(Locale.ROOT);
        if (value.equals("forever") || value.equals("0")) return 0;
        if (!value.matches("[1-9][0-9]{0,6}[mhdw]")) return -1;
        int unit = switch (value.charAt(value.length() - 1)) {
            case 'w' -> 604800;
            case 'd' -> 86400;
            case 'h' -> 3600;
            default -> 60;
        };
        return Long.parseLong(value.substring(0, value.length() - 1)) * unit;
    }

    /** The hint shows while no area exists, to admins who did not choose "Not now" in this server run. */
    static boolean showHint(boolean configOn, int areaCount, boolean admin, boolean dismissed) {
        return configOn && areaCount == 0 && admin && !dismissed;
    }
}
