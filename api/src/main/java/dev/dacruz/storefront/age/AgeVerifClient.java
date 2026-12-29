package dev.dacruz.storefront.age;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The two server-side calls of AgeVerif's OAuth2 flow, as their documentation
 * describes them: exchange the code for an access token, then read the
 * verification. Every failure becomes {@link AgeVerifException}, so the caller
 * has one path and it never verifies anyone.
 */
@Component
public class AgeVerifClient {

    private final AgeVerifProperties properties;
    private final RestClient http;

    public AgeVerifClient(AgeVerifProperties properties) {
        this.properties = properties;
        var factory = new JdkClientHttpRequestFactory(HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build());
        factory.setReadTimeout(Duration.ofSeconds(10));
        this.http = RestClient.builder().requestFactory(factory).build();
    }

    public Verification verify(String code) {
        return resources(exchange(code));
    }

    private String exchange(String code) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("redirect_uri", properties.redirectUri());
        try {
            Token token = http.post()
                    .uri(properties.tokenUrl())
                    .headers(h -> h.setBasicAuth(properties.clientId(), properties.clientSecret()))
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body(form)
                    .retrieve()
                    .body(Token.class);
            if (token == null || token.accessToken() == null) {
                throw new AgeVerifException("The token response had no access_token.");
            }
            return token.accessToken();
        } catch (RestClientException failed) {
            throw new AgeVerifException("The token exchange failed: " + failed.getMessage());
        }
    }

    private Verification resources(String accessToken) {
        try {
            Resources body = http.get()
                    .uri(properties.resourcesUrl())
                    .headers(h -> h.setBearerAuth(accessToken))
                    .retrieve()
                    .body(Resources.class);
            if (body == null || body.resources() == null) {
                throw new AgeVerifException("The resources response had no verification.");
            }
            return body.resources();
        } catch (RestClientException failed) {
            throw new AgeVerifException("Reading the verification failed: " + failed.getMessage());
        }
    }

    record Token(@JsonProperty("access_token") String accessToken) {
    }

    record Resources(Verification resources) {
    }

    /**
     * assuranceLevel is recorded and not gated on: the documentation lists STANDARD,
     * ENHANCED and STRICT, and the test environment's mock challenge returns NONE.
     */
    public record Verification(
            boolean verified,
            String uid,
            String country,
            @JsonProperty("assurance_level") String assuranceLevel,
            @JsonProperty("age_threshold") int ageThreshold,
            @JsonProperty("expires_at") long expiresAt) {
    }

    public static class AgeVerifException extends RuntimeException {
        AgeVerifException(String message) {
            super(message);
        }
    }
}
