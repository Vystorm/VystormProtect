package at.esoren.vystormprotect;

import java.util.Locale;

/** The outline of an area: a circle (Core's {@code Cylinder}) or a square (Core's {@code Box}) around the centre. */
enum Shape {
    CIRCLE, SQUARE;

    String key() { return name().toLowerCase(Locale.ROOT); }

    /** Null for anything else than circle or square. */
    static Shape parse(String text) {
        if (text == null) return null;
        return switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "circle" -> CIRCLE;
            case "square" -> SQUARE;
            default -> null;
        };
    }
}
