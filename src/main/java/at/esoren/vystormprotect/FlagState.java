package at.esoren.vystormprotect;

import java.util.Locale;

/** What an area says about one flag. INHERIT leaves the decision to the next area below it, and in the end to vanilla. */
enum FlagState {
    DENY, ALLOW, INHERIT;

    String key() { return name().toLowerCase(Locale.ROOT); }

    /** The order of the menu rows: DENY, ALLOW, INHERIT, then DENY again. */
    FlagState next() { return values()[(ordinal() + 1) % 3]; }

    FlagState previous() { return values()[(ordinal() + 2) % 3]; }

    /** Null for anything else than allow, deny or inherit. */
    static FlagState parse(String text) {
        if (text == null) return null;
        return switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "deny" -> DENY;
            case "allow" -> ALLOW;
            case "inherit" -> INHERIT;
            default -> null;
        };
    }
}
