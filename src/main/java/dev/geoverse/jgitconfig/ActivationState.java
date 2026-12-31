package dev.geoverse.jgitconfig;

import java.time.Instant;

/** Non-secret, durable last-activation evidence; no crash-recovery guarantee. */
public record ActivationState(Phase phase, String previousCommit, String targetCommit,
                              String resultCommit, String operation, Instant updated) {
    public enum Phase { NONE, PREPARING, APPLYING, VERIFYING, VERIFIED, RECOVERING, RECOVERED, FAILED, RECOVERY_REQUIRED }
    public boolean requiresRecovery() {
        return switch (phase) {
            case PREPARING, APPLYING, VERIFYING, RECOVERING, RECOVERY_REQUIRED -> true;
            default -> false;
        };
    }
}
