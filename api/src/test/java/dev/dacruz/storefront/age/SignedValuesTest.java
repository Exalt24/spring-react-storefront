package dev.dacruz.storefront.age;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class SignedValuesTest {

    private static final byte[] KEY = "unit-test-key-of-at-least-32-characters".getBytes(StandardCharsets.UTF_8);
    private static final long NOW = 1_800_000_000L;

    private static SignedValues at(long epochSecond) {
        return new SignedValues(KEY, Clock.fixed(Instant.ofEpochSecond(epochSecond), ZoneOffset.UTC));
    }

    @Test
    void aValueIsReadBackUntilItExpires() {
        String value = at(NOW).sign("session", "18:a|b", NOW + 60);

        assertThat(at(NOW + 59).verify("session", value)).contains("18:a|b");
        assertThat(at(NOW + 60).verify("session", value)).isEmpty();
    }

    @Test
    void anotherPurposeAnotherKeyOrAnyEditIsRefused() {
        String value = at(NOW).sign("state", "abc", NOW + 60);
        SignedValues otherKey = new SignedValues("a-completely-different-key-32-characters"
                .getBytes(StandardCharsets.UTF_8), Clock.fixed(Instant.ofEpochSecond(NOW), ZoneOffset.UTC));

        assertThat(at(NOW).verify("session", value)).isEmpty();
        assertThat(otherKey.verify("state", value)).isEmpty();
        assertThat(at(NOW).verify("state", "x" + value.substring(1))).isEmpty();
        assertThat(at(NOW).verify("state", value.substring(0, value.length() - 2))).isEmpty();
        assertThat(at(NOW).verify("state", "not a signed value")).isEmpty();
        assertThat(at(NOW).verify("state", "%%%.%%%")).isEmpty();
        assertThat(at(NOW).verify("state", null)).isEmpty();
    }

    @Test
    void aShortConfiguredSecretStopsTheApp() {
        var properties = new AgeVerifProperties("id", "secret", "r", "a", "t", "s", "/", "too-short", false, "Lax");

        assertThatThrownBy(() -> new SignedValues(properties)).hasMessageContaining("32 characters");
    }
}
