package dev.dacruz.storefront.age;

import java.time.Duration;
import java.util.Optional;

import org.springframework.http.ResponseCookie;
import org.springframework.stereotype.Component;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Who has been verified, read from the signed session cookie. The video files and
 * the cart both ask here, so the rule is enforced on the server whatever the page
 * shows.
 */
@Component
public class AgeGate {

    static final String SESSION_COOKIE = "age_session";
    private static final String SESSION_PURPOSE = "session";

    private final SignedValues signed;
    private final AgeVerifProperties properties;

    public AgeGate(SignedValues signed, AgeVerifProperties properties) {
        this.signed = signed;
        this.properties = properties;
    }

    /** The verified age threshold, or 0 when there is no valid session. */
    public int verifiedAge(HttpServletRequest request) {
        return session(request).map(Session::ageThreshold).orElse(0);
    }

    public void require(Integer minAge, int verifiedAge) {
        if (minAge != null && verifiedAge < minAge) {
            throw new AgeVerificationRequiredException(minAge);
        }
    }

    Optional<Session> session(HttpServletRequest request) {
        return cookie(request, SESSION_COOKIE)
                .flatMap(value -> signed.verify(SESSION_PURPOSE, value))
                .map(payload -> {
                    String[] parts = payload.split(":", 2);
                    return new Session(Integer.parseInt(parts[0]), Long.parseLong(parts[1]));
                });
    }

    ResponseCookie sessionCookie(int ageThreshold, long expiresAt, Duration maxAge) {
        String value = signed.sign(SESSION_PURPOSE, ageThreshold + ":" + expiresAt, expiresAt);
        return cookie(SESSION_COOKIE, value, "/api", maxAge);
    }

    ResponseCookie expiredSessionCookie() {
        return cookie(SESSION_COOKIE, "", "/api", Duration.ZERO);
    }

    ResponseCookie cookie(String name, String value, String path, Duration maxAge) {
        return ResponseCookie.from(name, value)
                .httpOnly(true)
                .secure(properties.cookieSecure())
                .sameSite(properties.cookieSameSite())
                .path(path)
                .maxAge(maxAge)
                .build();
    }

    static Optional<String> cookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies == null) {
            return Optional.empty();
        }
        for (Cookie cookie : cookies) {
            if (cookie.getName().equals(name)) {
                return Optional.of(cookie.getValue());
            }
        }
        return Optional.empty();
    }

    record Session(int ageThreshold, long expiresAt) {
    }
}
