package dev.geoverse.jgitconfig;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.Properties;

final class ActivationJournal {
    private final Path file;
    ActivationJournal(Path metadata) { file = metadata.resolve("gitconfig-activation.properties"); }

    ActivationState read() throws IOException {
        if (Files.isSymbolicLink(file)) throw new IOException("Unsafe activation journal");
        if (!Files.exists(file)) return new ActivationState(ActivationState.Phase.NONE, "", "", "", "", Instant.EPOCH);
        if (Files.size(file) > 16384) throw new IOException("Invalid activation journal");
        var properties = new Properties();
        try (var input = Files.newInputStream(file)) { properties.load(input); }
        try {
            return new ActivationState(ActivationState.Phase.valueOf(properties.getProperty("phase")),
                    properties.getProperty("previous", ""), properties.getProperty("target", ""),
                    properties.getProperty("result", ""), properties.getProperty("operation", ""),
                    Instant.parse(properties.getProperty("updated")));
        } catch (RuntimeException invalid) { throw new IOException("Invalid activation journal"); }
    }

    void write(ActivationState.Phase phase, ConfigurationLifecycle.Context context, String result) throws IOException {
        if (Files.isSymbolicLink(file)) throw new IOException("Unsafe activation journal");
        var properties = new Properties();
        properties.setProperty("phase", phase.name());
        properties.setProperty("previous", context.previousCommit());
        properties.setProperty("target", context.targetCommit());
        properties.setProperty("result", result == null ? "" : result);
        properties.setProperty("operation", context.operation());
        properties.setProperty("updated", Instant.now().toString());
        Path temporary = Files.createTempFile(file.getParent(), "gitconfig-activation-", ".tmp");
        try {
            try (var output = Files.newOutputStream(temporary)) { properties.store(output, "GitConfig activation state"); }
            try { Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING); }
            catch (AtomicMoveNotSupportedException unsupported) { Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING); }
        } finally { Files.deleteIfExists(temporary); }
    }
}
