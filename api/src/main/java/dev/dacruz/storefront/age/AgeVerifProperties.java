package dev.dacruz.storefront.age;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.StringUtils;

/**
 * Settings for the AgeVerif OAuth2 flow. The endpoints are properties so the tests
 * can point them at a local stand-in server.
 */
@ConfigurationProperties("storefront.ageverif")
public record AgeVerifProperties(
        String clientId,
        String clientSecret,
        String redirectUri,
        String authorizeUrl,
        String tokenUrl,
        String resourcesUrl,
        String returnUrl,
        String cookieSecret,
        boolean cookieSecure,
        String cookieSameSite) {

    /** Without credentials nobody can be verified, so restricted items stay locked. */
    public boolean configured() {
        return StringUtils.hasText(clientId) && StringUtils.hasText(clientSecret);
    }
}
