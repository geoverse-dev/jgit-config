package dev.geoverse.jgitconfig;

import java.util.List;

/** Host-owned, non-sensitive diagnostics. Never include content, credentials or raw exceptions. */
public record ValidationReport(List<String> warnings, List<String> blockers) {
    public ValidationReport { warnings = List.copyOf(warnings); blockers = List.copyOf(blockers); }
    public static ValidationReport valid() { return new ValidationReport(List.of(), List.of()); }
    public boolean accepted() { return blockers.isEmpty(); }
    public void requireAccepted() throws ConfigurationFailure {
        if (!accepted()) throw new ConfigurationFailure(ConfigurationFailure.Code.VALIDATION);
    }
}
