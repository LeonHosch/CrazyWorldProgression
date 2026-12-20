package ekuzo.crazyworldprogression.config;

import java.text.Normalizer;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * The one rule for IDs of everything built in game: an ID is made once from the first name it was given and never
 * changes afterwards (renaming changes only the shown name). Lowercase letters, digits and _ only: German umlauts become
 * ae, oe, ue and ss, other accents are dropped, everything else becomes _. When the ID is taken, _2, _3 … is added.
 */
public final class Ids {
    /** Longest ID made from a name (before a _2 suffix). */
    public static final int MAX_LENGTH = 48;

    private Ids() { }

    /** The ID a name gives, without checking whether it is taken: "Die Höhle der Ölmänner" → die_hoehle_der_oelmaenner. */
    public static String slug(String name) {
        String text = name == null ? "" : name.trim().toLowerCase(Locale.ROOT)
                .replace("ä", "ae").replace("ö", "oe").replace("ü", "ue").replace("ß", "ss");
        text = Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}+", "");
        text = text.replaceAll("[^a-z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (text.length() > MAX_LENGTH) text = text.substring(0, MAX_LENGTH).replaceAll("_+$", "");
        return text.isEmpty() ? "unnamed" : text;
    }

    /** The ID a name gives, made unique: slug, then slug_2, slug_3 … while {@code taken} says it is in use. */
    public static String unique(String name, Predicate<String> taken) {
        String base = slug(name);
        if (!taken.test(base)) return base;
        for (int number = 2; ; number++) {
            String candidate = base + "_" + number;
            if (!taken.test(candidate)) return candidate;
        }
    }

    /** The name the builder typed, required: blank throws with a message the panel shows. */
    public static String requireName(String raw) {
        String name = raw == null ? "" : raw.trim();
        if (name.isEmpty()) throw new IllegalArgumentException("Enter a name");
        return name;
    }
}
