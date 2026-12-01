package dev.geoverse.jgitconfig;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicBoolean;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitConfigBranchCoverageTest {
    private static final GitConfig.Identity AUTHOR = new GitConfig.Identity("Branches", "branches@example.org");
    @TempDir Path temp;

    private GitConfig initialized(String name) throws Exception {
        return GitConfig.initialize(temp.resolve(name), ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {});
    }

    private String firstCommit(GitConfig config, Path root) throws Exception {
        Files.writeString(root.resolve("config.xml"), "one");
        return config.commit("first", AUTHOR).id();
    }

    @Test void rejectsDuplicateRepositoryInitialization() throws Exception {
        Path root = temp.resolve("duplicate");
        try (GitConfig config = GitConfig.initialize(root, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            assertThrows(IOException.class, () -> GitConfig.initialize(root, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {}));
        }
    }

    @Test void rejectsNegativeHistoryLimit() throws Exception {
        try (GitConfig config = initialized("negative-history")) {
            assertThrows(IllegalArgumentException.class, () -> config.history("HEAD", -1));
        }
    }

    @Test void rejectsExcessiveHistoryLimit() throws Exception {
        try (GitConfig config = initialized("excessive-history")) {
            assertThrows(IllegalArgumentException.class, () -> config.history("HEAD", 10001));
        }
    }

    @Test void rejectsOpeningNestedDirectoryAsRepositoryRoot() throws Exception {
        Path root = temp.resolve("nested-root");
        try (GitConfig ignored = GitConfig.initialize(root, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            Files.createDirectories(root.resolve("nested"));
            assertThrows(IOException.class, () -> GitConfig.open(root.resolve("nested"), ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {}));
        }
    }

    @Test void rejectsNullConfigurationValidator() {
        assertThrows(NullPointerException.class, () -> new ConfigurationPolicy(List.of(), List.of(), null));
    }

    @Test void rejectsNegatedManagedIgnoreRule() {
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationPolicy(List.of(), List.of("!allow"), (p,b)->{}));
    }

    @Test void rejectsManagedIgnoreRulesContainingLineBreaks() {
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationPolicy(List.of(), List.of("bad\nrule"), (p,b)->{}));
        assertThrows(IllegalArgumentException.class, () -> new ConfigurationPolicy(List.of(), List.of("bad\rrule"), (p,b)->{}));
    }

    @Test void identifiesProtectedAndPublicPaths() {
        ConfigurationPolicy policy = new ConfigurationPolicy(List.of("secret/.*"), List.of("*.tmp"), (p,b)->{});
        assertTrue(policy.protectedPath("secret/value.xml"));
        assertFalse(policy.protectedPath("public/value.xml"));
    }

    @Test void reportsDeletedRevisionAndRejectsDirectoryRead() throws Exception {
        Path root = temp.resolve("revision-delete");
        try (GitConfig config = GitConfig.initialize(root, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            Files.createDirectories(root.resolve("nested"));
            Files.writeString(root.resolve("nested/config.xml"), "one");
            config.commit("first", AUTHOR);
            Files.delete(root.resolve("nested/config.xml"));
            String deleted = config.commit("delete", AUTHOR).id();
            assertTrue(config.revisionChanges(deleted).stream().anyMatch(c -> c.kind().equals("DELETE")));
            assertThrows(IOException.class, () -> config.readFile("HEAD", "nested"));
        }
    }

    @Test void rejectsUnsafeCommitInputsAndDetachedMutations() throws Exception {
        Path root = temp.resolve("commit-guards");
        try (GitConfig config = GitConfig.initialize(root, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            String first = firstCommit(config, root);
            config.checkout(first);
            Files.writeString(root.resolve("config.xml"), "two");
            assertThrows(IOException.class, () -> config.commit("detached", AUTHOR));
            assertThrows(IOException.class, () -> config.restore(first, "restore", AUTHOR));
        }
        Path protectedRoot = temp.resolve("protected");
        ConfigurationPolicy protectedPolicy = new ConfigurationPolicy(List.of("blocked\\.xml"), List.of(), (p,b)->{});
        try (GitConfig config = GitConfig.initialize(protectedRoot, protectedPolicy, new ConfigurationLifecycle() {})) {
            Files.writeString(protectedRoot.resolve("blocked.xml"), "blocked");
            assertThrows(IOException.class, () -> config.commit("blocked", AUTHOR));
        }
    }

    @Test void rejectsSymlinkLargeFileAndValidatorFailure() throws Exception {
        Path symlinkRoot = temp.resolve("symlink");
        try (GitConfig config = GitConfig.initialize(symlinkRoot, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            Files.writeString(symlinkRoot.resolve("target.xml"), "target");
            Files.createSymbolicLink(symlinkRoot.resolve("link.xml"), Path.of("target.xml"));
            assertThrows(IOException.class, () -> config.commit("symlink", AUTHOR));
        }
        Path executableRoot = temp.resolve("executable");
        try (GitConfig config = GitConfig.initialize(executableRoot, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            Path executable = executableRoot.resolve("hook.xml");
            Files.writeString(executable, "executable");
            Files.setPosixFilePermissions(executable, Set.of(
                    java.nio.file.attribute.PosixFilePermission.OWNER_READ,
                    java.nio.file.attribute.PosixFilePermission.OWNER_WRITE,
                    java.nio.file.attribute.PosixFilePermission.OWNER_EXECUTE));
            assertNotNull(config.commit("executable", AUTHOR));
        }
        Path largeRoot = temp.resolve("large");
        try (GitConfig config = GitConfig.initialize(largeRoot, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            try (var channel = Files.newByteChannel(largeRoot.resolve("large.xml"), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE)) {
                channel.position(16L * 1024 * 1024);
                channel.write(java.nio.ByteBuffer.wrap(new byte[] {1}));
            }
            assertThrows(IOException.class, () -> config.commit("large", AUTHOR));
        }
        Path invalidRoot = temp.resolve("validator");
        ConfigurationPolicy invalid = new ConfigurationPolicy(List.of(), List.of(), (p,b) -> { throw new IOException("invalid"); });
        try (GitConfig config = GitConfig.initialize(invalidRoot, invalid, new ConfigurationLifecycle() {})) {
            Files.writeString(invalidRoot.resolve("config.xml"), "invalid");
            assertThrows(IOException.class, () -> config.commit("invalid", AUTHOR));
        }
    }

    @Test void discardGuardsHeadProtectedSymlinkLargeAndInvalidFiles() throws Exception {
        try (GitConfig config = initialized("no-head")) {
            assertThrows(IOException.class, config::discardChanges);
        }
        assertDiscardRejected("discard-protected", new ConfigurationPolicy(List.of("blocked\\.xml"), List.of(), (p,b)->{}), root -> Files.writeString(root.resolve("blocked.xml"), "x"));
        assertDiscardRejected("discard-symlink", new ConfigurationPolicy(List.of(), List.of(), (p,b)->{}), root -> {
            Files.writeString(root.resolve("target.xml"), "x");
            Files.createSymbolicLink(root.resolve("link.xml"), Path.of("target.xml"));
        });
        assertDiscardRejected("discard-validator", new ConfigurationPolicy(List.of(), List.of(), (p,b)->{ if (p.equals("bad.xml")) throw new IOException("bad"); }), root -> Files.writeString(root.resolve("bad.xml"), "x"));
        assertDiscardRejected("discard-large", new ConfigurationPolicy(List.of(), List.of(), (p,b)->{}), root -> {
            try (var channel = Files.newByteChannel(root.resolve("large.xml"), java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.WRITE)) {
                channel.position(16L * 1024 * 1024);
                channel.write(java.nio.ByteBuffer.wrap(new byte[] {1}));
            }
        });
    }

    private void assertDiscardRejected(String name, ConfigurationPolicy policy, ThrowingWriter writer) throws Exception {
        Path root = temp.resolve(name);
        try (GitConfig config = GitConfig.initialize(root, policy, new ConfigurationLifecycle() {})) {
            Files.writeString(root.resolve("base.xml"), "base");
            config.commit("base", AUTHOR);
            writer.write(root);
            assertThrows(IOException.class, config::discardChanges);
        }
    }

    @Test void rejectsSymlinkAndReservedCustomIgnoreRules() throws Exception {
        Path root = temp.resolve("ignore-guards");
        try (GitConfig config = GitConfig.initialize(root, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            assertThrows(IllegalArgumentException.class, () -> config.updateIgnoreRules(List.of("bad\rrule")));
            assertThrows(IllegalArgumentException.class, () -> config.updateIgnoreRules(List.of("# BEGIN JGIT-CONFIG MANAGED")));
            assertThrows(IllegalArgumentException.class, () -> config.updateIgnoreRules(List.of("# END JGIT-CONFIG MANAGED")));
            Files.delete(root.resolve(".gitignore"));
            Files.writeString(root.resolve("ignore-target"), "x");
            Files.createSymbolicLink(root.resolve(".gitignore"), Path.of("ignore-target"));
            assertThrows(IOException.class, () -> config.updateIgnoreRules(List.of()));
        }
    }

    @Test void validatesRemoteSchemesAndSanitizesUserInformation() throws Exception {
        try (GitConfig config = initialized("urls")) {
            config.addRemote("https", "https://example.org/repository.git");
            config.addRemote("ssh", "ssh://git@example.org/repository.git");
            assertTrue(config.remotes().stream().anyMatch(r -> r.name().equals("ssh") && !r.url().contains("git@")));
            assertThrows(IllegalArgumentException.class, () -> config.addRemote("ftp", "ftp://example.org/repository.git"));
            assertThrows(IllegalArgumentException.class, () -> config.addRemote("user", "https://user@example.org/repository.git"));
            assertThrows(IllegalArgumentException.class, () -> config.addRemote("password", "https://user:secret@example.org/repository.git"));
        }
    }

    @Test void lifecycleFailuresRollbackAndPreserveSuppressedFailures() throws Exception {
        Path beforeRoot = temp.resolve("before-failure");
        ConfigurationLifecycle before = new ConfigurationLifecycle() {
            public void beforeActivation(Context context) throws Exception { throw new IOException("before"); }
        };
        assertLifecycleFailure(beforeRoot, before, false);

        Path rollbackRoot = temp.resolve("rollback-failure");
        AtomicInteger rollbacks = new AtomicInteger();
        ConfigurationLifecycle rollback = new ConfigurationLifecycle() {
            public void validate(Context context) throws Exception { throw new IOException("validate"); }
            public void onRollback(Context context) throws Exception { rollbacks.incrementAndGet(); throw new IOException("rollback"); }
        };
        Exception failure = assertLifecycleFailure(rollbackRoot, rollback, true);
        assertEquals(1, rollbacks.get());
        assertEquals(1, failure.getSuppressed().length);

        Path finishedRoot = temp.resolve("finished-failure");
        ConfigurationLifecycle finished = new ConfigurationLifecycle() {
            public void finished(Context context) throws Exception { throw new IOException("finished"); }
        };
        Exception finishedFailure = assertLifecycleFailure(finishedRoot, finished, false);
        assertEquals("finished", finishedFailure.getMessage());
    }

    private Exception assertLifecycleFailure(Path root, ConfigurationLifecycle lifecycle, boolean createBranch) throws Exception {
        try (GitConfig config = GitConfig.initialize(root, ConfigurationPolicy.defaults(), lifecycle)) {
            String first = firstCommit(config, root);
            if (createBranch) config.createBranch("target", first);
            else config.createBranch("target", first);
            Files.writeString(root.resolve("config.xml"), "two");
            String current = config.commit("second", AUTHOR).id();
            Exception failure = assertThrows(Exception.class, () -> config.activateBranch("target"));
            if (!"finished".equals(failure.getMessage())) assertEquals(current, config.info().commit());
            return failure;
        }
    }

    @Test void credentialsDefensivelyCopyPasswordInputAndOutput() {
        char[] password = "secret".toCharArray();
        GitConfig.Credentials credentials = new GitConfig.Credentials("user", password);
        password[0] = 'X';
        assertArrayEquals("secret".toCharArray(), credentials.password());
        char[] returned = credentials.password();
        returned[0] = 'X';
        assertArrayEquals("secret".toCharArray(), credentials.password());
    }

    @Test void fetchRejectsUnknownRemote() throws Exception {
        try (GitConfig config = initialized("unknown-remote")) {
            assertThrows(IOException.class, () -> config.fetch("missing", null));
        }
    }

    @Test void pullRejectsUnknownRemote() throws Exception {
        try (GitConfig config = initialized("unknown-pull-remote")) {
            assertThrows(IOException.class, () -> config.pull("missing", "main", null));
        }
    }

    @Test void pushRejectsUnknownRemote() throws Exception {
        try (GitConfig config = initialized("unknown-push-remote")) {
            assertThrows(IOException.class, () -> config.push("missing", null));
        }
    }

    @Test void authenticatedFilePushDetachedPushAndDivergentPullExerciseRemoteGuards() throws Exception {
        Path remote = temp.resolve("remote.git");
        try (Git ignored = Git.init().setBare(true).setDirectory(remote.toFile()).call()) {}
        Path source = temp.resolve("remote-source");
        GitConfig.Credentials credentials = new GitConfig.Credentials("user", "password".toCharArray());
        String first;
        try (GitConfig config = GitConfig.initialize(source, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            first = firstCommit(config, source);
            config.addRemote("origin", remote.toUri().toString());
            config.push("origin", credentials);
        }
        try (Git bare = Git.open(remote.toFile())) { bare.getRepository().updateRef("HEAD").link("refs/heads/main"); }
        Path clone = temp.resolve("remote-clone");
        try (GitConfig copy = GitConfig.cloneRepository(remote.toUri().toString(), clone, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {}, credentials)) {
            Files.writeString(clone.resolve("local.xml"), "local");
            copy.commit("local", AUTHOR);
            copy.addRemote("backup", temp.resolve("backup.git").toUri().toString());
            copy.checkout(first);
            assertThrows(IOException.class, () -> copy.push("backup", credentials));
        }
        try (GitConfig sourceConfig = GitConfig.open(source, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            Files.writeString(source.resolve("remote.xml"), "remote");
            sourceConfig.commit("remote", AUTHOR);
            sourceConfig.push("origin", credentials);
        }
        try (GitConfig copy = GitConfig.open(clone, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            copy.activateBranch("main");
            assertThrows(IOException.class, () -> copy.pull("origin", "main", credentials));
        }
    }

    @Test void detachedActivationFailureUsesDetachedRollbackPath() throws Exception {
        Path root = temp.resolve("detached-rollback");
        AtomicBoolean fail = new AtomicBoolean();
        ConfigurationLifecycle lifecycle = new ConfigurationLifecycle() {
            public void validate(Context context) throws Exception { if (fail.get()) throw new IOException("validate"); }
        };
        try (GitConfig config = GitConfig.initialize(root, ConfigurationPolicy.defaults(), lifecycle)) {
            String first = firstCommit(config, root);
            config.createBranch("target", first);
            Files.writeString(root.resolve("config.xml"), "two");
            config.commit("second", AUTHOR);
            config.checkout(first);
            fail.set(true);
            assertThrows(IOException.class, () -> config.activateBranch("target"));
            assertNull(config.info().branch());
            assertEquals(first, config.info().commit());
        }
    }

    @FunctionalInterface private interface ThrowingWriter { void write(Path root) throws Exception; }
}
