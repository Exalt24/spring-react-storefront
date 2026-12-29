package dev.dacruz.storefront.age;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import dev.dacruz.storefront.common.ApiError;
import jakarta.servlet.http.HttpServletRequest;

/**
 * The AgeVerif OAuth2 flow. The browser is sent to AgeVerif with a one-time state,
 * comes back with a code, and the server trades that code for the verification.
 * Nothing the browser says about its own age is trusted.
 */
@RestController
@RequestMapping("/api/age")
@EnableConfigurationProperties(AgeVerifProperties.class)
public class AgeController {

    private static final Logger log = LoggerFactory.getLogger(AgeController.class);
    private static final String STATE_COOKIE = "age_state";
    private static final String STATE_PURPOSE = "state";
    /** AgeVerif's codes are valid for ten minutes, so the state lives as long. */
    private static final Duration STATE_TTL = Duration.ofMinutes(10);
    private static final Set<String> LANGUAGES = Set.of("auto", "de", "en", "es", "fr", "it", "pt");

    private final AgeVerifProperties properties;
    private final AgeVerifClient ageVerif;
    private final SignedValues signed;
    private final AgeGate gate;
    private final Clock clock = Clock.systemUTC();
    private final SecureRandom random = new SecureRandom();

    public AgeController(AgeVerifProperties properties, AgeVerifClient ageVerif, SignedValues signed, AgeGate gate) {
        this.properties = properties;
        this.ageVerif = ageVerif;
        this.signed = signed;
        this.gate = gate;
    }

    @GetMapping("/start")
    public ResponseEntity<?> start(@RequestParam(defaultValue = "auto") String language) {
        if (!properties.configured()) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(ApiError.of("AGE_VERIFICATION_UNAVAILABLE", "Age verification is not set up."));
        }
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        String state = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        URI authorize = UriComponentsBuilder.fromUriString(properties.authorizeUrl())
                .queryParam("response_type", "code")
                .queryParam("client_id", "{clientId}")
                .queryParam("redirect_uri", "{redirectUri}")
                .queryParam("scope", "read")
                .queryParam("state", "{state}")
                .queryParam("language", LANGUAGES.contains(language) ? language : "auto")
                .encode()
                .build(properties.clientId(), properties.redirectUri(), state);

        long expires = clock.instant().plus(STATE_TTL).getEpochSecond();
        return redirect(authorize, gate.cookie(STATE_COOKIE, signed.sign(STATE_PURPOSE, state, expires),
                "/api/age", STATE_TTL));
    }

    @GetMapping("/callback")
    public ResponseEntity<Void> callback(
            @RequestParam(required = false) String code,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String error,
            HttpServletRequest request) {
        ResponseCookie clearState = gate.cookie(STATE_COOKIE, "", "/api/age", Duration.ZERO);

        // The state ties this callback to a browser that asked for it (CSRF).
        boolean stateMatches = state != null && AgeGate.cookie(request, STATE_COOKIE)
                .flatMap(value -> signed.verify(STATE_PURPOSE, value))
                .map(expected -> MessageDigest.isEqual(
                        expected.getBytes(StandardCharsets.UTF_8), state.getBytes(StandardCharsets.UTF_8)))
                .orElse(false);
        if (!stateMatches) {
            return redirect(back("failed"), clearState);
        }
        if (error != null) {
            return redirect(back("access_denied".equals(error) ? "declined" : "failed"), clearState);
        }
        if (code == null || code.isBlank()) {
            return redirect(back("failed"), clearState);
        }

        try {
            AgeVerifClient.Verification verification = ageVerif.verify(code);
            long now = clock.instant().getEpochSecond();
            if (!verification.verified() || verification.expiresAt() <= now) {
                log.info("AgeVerif returned no usable verification for uid {}", verification.uid());
                return redirect(back("failed"), clearState);
            }
            log.info("Age verified: uid={} threshold={} assurance={}",
                    verification.uid(), verification.ageThreshold(), verification.assuranceLevel());
            ResponseCookie session = gate.sessionCookie(verification.ageThreshold(), verification.expiresAt(),
                    Duration.ofSeconds(verification.expiresAt() - now));
            return redirect(back("verified"), clearState, session);
        } catch (AgeVerifClient.AgeVerifException failed) {
            log.warn(failed.getMessage());
            return redirect(back("failed"), clearState);
        }
    }

    @GetMapping("/status")
    public ResponseEntity<Status> status(HttpServletRequest request) {
        Status status = gate.session(request)
                .map(s -> new Status(properties.configured(), s.ageThreshold(), s.expiresAt()))
                .orElseGet(() -> new Status(properties.configured(), 0, null));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(status);
    }

    @DeleteMapping("/session")
    public ResponseEntity<Void> end() {
        return ResponseEntity.noContent()
                .header(HttpHeaders.SET_COOKIE, gate.expiredSessionCookie().toString())
                .build();
    }

    private URI back(String result) {
        return UriComponentsBuilder.fromUriString(properties.returnUrl())
                .queryParam("age", result)
                .build()
                .toUri();
    }

    private <T> ResponseEntity<T> redirect(URI to, ResponseCookie... cookies) {
        var response = ResponseEntity.status(HttpStatus.FOUND)
                .location(to)
                .cacheControl(CacheControl.noStore());
        for (ResponseCookie cookie : cookies) {
            response.header(HttpHeaders.SET_COOKIE, cookie.toString());
        }
        return response.build();
    }

    /** ageThreshold is 0 and expiresAt null when this browser is not verified. */
    public record Status(boolean available, int ageThreshold, Long expiresAt) {
    }
}
