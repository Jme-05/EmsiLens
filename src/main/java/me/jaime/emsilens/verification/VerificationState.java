package me.jaime.emsilens.verification;

public record VerificationState(
    VerificationStatus status,
    String launcherId,
    String reasonKey
) {
    public static VerificationState disabled() {
        return new VerificationState(VerificationStatus.DISABLED, "", "disabled");
    }

    public static VerificationState unverified() {
        return new VerificationState(VerificationStatus.UNVERIFIED, "", "companion-not-detected");
    }
}
