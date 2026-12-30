package io.github.gseobi.commerce.orchestration.security;

import com.nimbusds.jwt.SignedJWT;
import java.text.ParseException;
import java.util.Collection;
import java.util.Map;
import java.nio.charset.StandardCharsets;
import org.springframework.security.oauth2.jwt.BadJwtException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;

final class StrictClaimShapeJwtDecoder implements JwtDecoder {
    private static final int MAX_TOKEN_CHARS = 8192;
    private static final int MAX_ACTOR_CHARS = 120;
    private final JwtDecoder delegate;

    StrictClaimShapeJwtDecoder(JwtDecoder delegate) {
        this.delegate = delegate;
    }

    @Override
    public Jwt decode(String token) {
        if (token == null || token.length() > MAX_TOKEN_CHARS) {
            throw new BadJwtException("Invalid access token");
        }
        try {
            // Check raw types before framework claim coercion; only the delegate establishes trust.
            Map<String, Object> claims = SignedJWT.parse(token).getPayload().toJSONObject();
            if (claims == null || !validSubject(claims.get("sub"))
                    || !validIdentity(claims.get("iss")) || !(claims.get("exp") instanceof Number)
                    || (claims.containsKey("nbf") && !(claims.get("nbf") instanceof Number))
                    || !validAudience(claims.get("aud"))) {
                throw new BadJwtException("Invalid access token");
            }
            return delegate.decode(token);
        } catch (ParseException | IllegalArgumentException exception) {
            throw new BadJwtException("Invalid access token");
        }
    }

    private boolean validSubject(Object subject) {
        return subject instanceof String text && text.length() <= MAX_ACTOR_CHARS && validIdentity(text)
                && !boundarySpace(text.codePointAt(0)) && !boundarySpace(text.codePointBefore(text.length()));
    }

    private boolean boundarySpace(int point) {
        // Match merchant identifier boundaries, including non-breaking spaces omitted by strip().
        return Character.isWhitespace(point) || Character.isSpaceChar(point);
    }

    private boolean validAudience(Object audience) {
        return validIdentity(audience)
                || (audience instanceof Collection<?> values && !values.isEmpty()
                    && values.stream().allMatch(this::validIdentity));
    }

    private boolean validIdentity(Object value) {
        return value instanceof String text && !text.isBlank() && text.chars().noneMatch(Character::isISOControl)
                && StandardCharsets.UTF_8.newEncoder().canEncode(text);
    }
}
