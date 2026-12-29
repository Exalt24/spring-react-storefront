package dev.dacruz.storefront.age;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.util.Base64;
import java.util.Optional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

/**
 * HMAC-signed, expiring cookie values. The purpose is part of what is signed, so a
 * value issued for one cookie (the OAuth state) is refused as another (the age
 * session).
 */
@Component
public class SignedValues {

    private static final Logger log = LoggerFactory.getLogger(SignedValues.class);
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    private final byte[] key;
    private final Clock clock;

    @Autowired
    public SignedValues(AgeVerifProperties properties) {
        this(keyFrom(properties.cookieSecret()), Clock.systemUTC());
    }

    SignedValues(byte[] key, Clock clock) {
        this.key = key.clone();
        this.clock = clock;
    }

    private static byte[] keyFrom(String secret) {
        if (StringUtils.hasText(secret)) {
            if (secret.length() < 32) {
                throw new IllegalArgumentException("AGE_COOKIE_SECRET must be at least 32 characters.");
            }
            return secret.getBytes(StandardCharsets.UTF_8);
        }
        log.warn("AGE_COOKIE_SECRET is not set, so age sessions will not survive a restart.");
        byte[] random = new byte[32];
        new SecureRandom().nextBytes(random);
        return random;
    }

    public String sign(String purpose, String payload, long expiresAtEpochSeconds) {
        String body = purpose + "|" + expiresAtEpochSeconds + "|" + payload;
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        return ENCODER.encodeToString(bytes) + "." + ENCODER.encodeToString(mac(bytes));
    }

    /** The payload, only if the signature holds, the purpose matches and it has not expired. */
    public Optional<String> verify(String purpose, String value) {
        if (value == null) {
            return Optional.empty();
        }
        int dot = value.indexOf('.');
        if (dot < 0) {
            return Optional.empty();
        }
        byte[] body;
        byte[] signature;
        try {
            body = DECODER.decode(value.substring(0, dot));
            signature = DECODER.decode(value.substring(dot + 1));
        } catch (IllegalArgumentException notBase64) {
            return Optional.empty();
        }
        if (!MessageDigest.isEqual(mac(body), signature)) {
            return Optional.empty();
        }
        String[] parts = new String(body, StandardCharsets.UTF_8).split("\\|", 3);
        if (parts.length != 3 || !parts[0].equals(purpose)) {
            return Optional.empty();
        }
        if (Long.parseLong(parts[1]) <= clock.instant().getEpochSecond()) {
            return Optional.empty();
        }
        return Optional.of(parts[2]);
    }

    private byte[] mac(byte[] body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(body);
        } catch (GeneralSecurityException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}
