package at.esoren.vystormprotect;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;

/** Position and name filter for one viewer's chest list. */
final class ChestPage {
    int index;
    String search = "";
    int pages = 1;

    void search(String value) {
        search = value == null ? "" : value.strip();
        index = 0;
    }

    <T> List<T> slice(List<T> values, int size, Function<T, String> name) {
        String needle = search.toLowerCase(Locale.ROOT);
        List<T> matches = values.stream().filter(v -> name.apply(v).toLowerCase(Locale.ROOT).contains(needle)).toList();
        pages = Math.max(1, (matches.size() + size - 1) / size);
        index = Math.clamp(index, 0, pages - 1);
        int start = index * size;
        return matches.subList(start, Math.min(matches.size(), start + size));
    }
}
