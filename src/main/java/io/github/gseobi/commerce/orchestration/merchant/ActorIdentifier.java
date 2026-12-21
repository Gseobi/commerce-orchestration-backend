package io.github.gseobi.commerce.orchestration.merchant;

import java.nio.charset.StandardCharsets;

/** Reject ambiguous identifiers without silently rewriting membership keys. */
public final class ActorIdentifier {
    private ActorIdentifier() {}

    public static boolean valid(String value) {
        if (value == null || value.isEmpty() || value.length() > 120) {
            return false;
        }
        return !space(value.codePointAt(0)) && !space(value.codePointBefore(value.length()))
                && value.codePoints().noneMatch(Character::isISOControl)
                && StandardCharsets.UTF_8.newEncoder().canEncode(value);
    }

    private static boolean space(int point) {
        return Character.isWhitespace(point) || Character.isSpaceChar(point);
    }
}
