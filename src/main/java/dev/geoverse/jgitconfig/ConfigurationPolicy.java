package dev.geoverse.jgitconfig;

import java.util.*;
import java.util.regex.Pattern;

/** Mandatory rules are independent of Git ignore rules. Patterns are Java regular expressions over slash-separated paths. */
public record ConfigurationPolicy(List<String> mandatoryPatterns, List<String> ignoreRules, ContentValidator validator) {
    public ConfigurationPolicy {
        mandatoryPatterns = List.copyOf(mandatoryPatterns);
        ignoreRules = List.copyOf(ignoreRules);
        mandatoryPatterns.forEach(Pattern::compile);
        Objects.requireNonNull(validator);
        for (String rule : ignoreRules) if (rule.startsWith("!") || rule.contains("\n") || rule.contains("\r")) throw new IllegalArgumentException("Invalid managed ignore rule");
    }
    public static ConfigurationPolicy defaults() {
        return new ConfigurationPolicy(List.of("(?i)(?:.*/)?[^/]+\\.(?:pem|key|p12|jks|pfx)", "(?:.*/)?\\.env(?:\\..*)?"), List.of("*.pem", "*.key", "*.p12", "*.jks", "*.pfx", ".env", ".env.*"), (p,b)->{});
    }
    public boolean protectedPath(String path) { return mandatoryPatterns.stream().anyMatch(p -> Pattern.matches(p,path)); }
    @FunctionalInterface public interface ContentValidator { void validate(String path, byte[] content) throws Exception; }
}
