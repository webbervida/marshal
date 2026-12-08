package app.shortlink.domain;

import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Custom alias rules: 3-32 characters of [A-Za-z0-9_-], case-sensitive, and not a reserved word (matched
 * case-insensitively).
 */
public final class AliasPolicy {

    private static final Pattern FORMAT = Pattern.compile("^[A-Za-z0-9_-]{3,32}$");
    static final Set<String> RESERVED = Set.of("api", "admin", "actuator", "health", "static", "assets");

    /** Returns the alias unchanged if valid, else throws {@link InvalidInputException}. */
    public String validate(String alias) {
        if (alias == null || !FORMAT.matcher(alias).matches()) {
            throw new InvalidInputException("alias must be 3-32 characters of [A-Za-z0-9_-]");
        }
        if (RESERVED.contains(alias.toLowerCase(Locale.ROOT))) {
            throw new InvalidInputException("alias is a reserved word");
        }
        return alias;
    }
}
