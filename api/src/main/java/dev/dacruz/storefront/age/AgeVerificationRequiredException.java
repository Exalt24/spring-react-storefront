package dev.dacruz.storefront.age;

public class AgeVerificationRequiredException extends RuntimeException {
    public AgeVerificationRequiredException(int minAge) {
        super("Verify that you are " + minAge + " or over first.");
    }
}
