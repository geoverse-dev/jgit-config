package dev.geoverse.jgitconfig;

import java.io.IOException;

/** Stable user-facing categories; messages never contain transport details or content. */
public final class ConfigurationFailure extends IOException {
    public enum Code { VALIDATION, POLICY, AUTHENTICATION, TIMEOUT, DIVERGENCE, DIRTY, DENIED, RECOVERY, UNAVAILABLE }
    private final Code code;
    public ConfigurationFailure(Code code) { super(message(code)); this.code = code; }
    public Code code() { return code; }
    public static String message(Code code) {
        return switch (code) {
            case VALIDATION -> "Catalog references could not be validated. Review validation results.";
            case POLICY -> "The configuration contains unsupported or protected content.";
            case AUTHENTICATION -> "Remote authentication failed. Check the external credentials.";
            case TIMEOUT -> "The remote operation timed out. Check connectivity and retry.";
            case DIVERGENCE -> "Local and remote versions have diverged. Administrator attention is required.";
            case DIRTY -> "Save or discard pending catalog changes before activation.";
            case DENIED -> "The action is not permitted. Check authorization, maintenance and remote settings.";
            case RECOVERY -> "Catalog recovery requires administrator attention. Keep maintenance isolation in place.";
            case UNAVAILABLE -> "The operation could not be completed. Review the catalog and repository state.";
        };
    }
    public static Code classify(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConfigurationFailure known) return known.code();
            if (cause instanceof SecurityException) return Code.DENIED;
            if (cause instanceof java.net.SocketTimeoutException || cause instanceof java.net.http.HttpTimeoutException) return Code.TIMEOUT;
            if (cause instanceof org.eclipse.jgit.errors.TransportException || cause instanceof org.eclipse.jgit.api.errors.TransportException) {
                String detail = String.valueOf(cause.getMessage()).toLowerCase(java.util.Locale.ROOT);
                if (detail.contains("authentication") || detail.contains("not authorized") || detail.contains("401") || detail.contains("403")) return Code.AUTHENTICATION;
                if (detail.contains("timed out") || detail.contains("timeout")) return Code.TIMEOUT;
            }
        }
        return Code.UNAVAILABLE;
    }
}
