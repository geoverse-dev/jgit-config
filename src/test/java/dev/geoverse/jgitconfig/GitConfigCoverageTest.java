package dev.geoverse.jgitconfig;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GitConfigCoverageTest {
    private static final GitConfig.Identity AUTHOR =
            new GitConfig.Identity("Coverage", "coverage@example.org");

    @TempDir Path temp;

    @Test
    void inspectionDiffFilesIgnoreAndValidationPaths() throws Exception {
        Path root = temp.resolve("repo");
        try (GitConfig config = GitConfig.initialize(
                root, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            assertNull(config.info().commit());
            assertTrue(config.history("HEAD", 10).isEmpty());
            assertThrows(IllegalArgumentException.class, () -> config.history("HEAD", 0));

            Files.writeString(root.resolve("a.txt"), "one\n");
            String first = config.commit("first", AUTHOR).id();
            assertTrue(config.revisionChanges(first).stream().anyMatch(c -> c.path().equals("a.txt") && c.kind().equals("ADD")));
            assertTrue(config.revisionDiff(first).contains("one"));
            assertEquals("one\n", new String(config.readFile(first, "a.txt")));
            assertEquals(List.of(new GitConfig.FileInfo(".gitignore", false), new GitConfig.FileInfo("a.txt", false)), config.files(first));
            assertThrows(Exception.class, () -> config.readFile(first, "missing"));

            Files.writeString(root.resolve("a.txt"), "two\n");
            assertTrue(config.workingDiff(false).contains("two"));
            assertFalse(config.status().clean());
            String second = config.commit("second", AUTHOR).id();
            assertTrue(config.revisionChanges(second).stream().anyMatch(c -> c.path().equals("a.txt") && c.kind().equals("MODIFY")));
            assertTrue(config.revisionDiff(second).contains("two"));
            assertTrue(config.diff(first, second).contains("two"));
            assertEquals(2, config.history("HEAD", 10).size());

            Files.writeString(root.resolve("a.txt"), "discarded\n");
            Files.writeString(root.resolve("new.xml"), "temporary\n");
            config.discardChanges();
            assertEquals("two\n", Files.readString(root.resolve("a.txt")));
            assertFalse(Files.exists(root.resolve("new.xml")));
            assertTrue(config.status().clean());

            config.createBranch("feature", first);
            config.createVersion("v1", first);
            assertTrue(config.branches().stream().anyMatch(r -> r.name().equals("feature")));
            assertTrue(config.versions().stream().anyMatch(r -> r.name().equals("v1")));

            config.updateIgnoreRules(List.of("local.tmp"));
            assertTrue(Files.readString(root.resolve(".gitignore")).contains("local.tmp"));
            assertThrows(IllegalArgumentException.class,
                    () -> config.updateIgnoreRules(List.of("bad\nrule")));
            assertThrows(IllegalArgumentException.class, () -> config.commit(" ", AUTHOR));
            assertThrows(Exception.class, () -> config.diff("missing", "HEAD"));
        }

        assertThrows(Exception.class, () -> GitConfig.open(root.resolve("a.txt"),
                ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {}));
        assertThrows(IllegalArgumentException.class,
                () -> new ConfigurationPolicy(List.of("["), List.of(), (p, b) -> {}));
        assertThrows(IllegalArgumentException.class,
                () -> new ConfigurationPolicy(List.of(), List.of("!unsafe"), (p, b) -> {}));
    }

    @Test
    void localRemoteCloneFetchPullAndPush() throws Exception {
        Path remote = temp.resolve("remote.git");
        try (Git ignored = Git.init().setBare(true).setDirectory(remote.toFile()).call()) {
            // created below through the public API
        }

        Path source = temp.resolve("source");
        try (GitConfig config = GitConfig.initialize(
                source, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            Files.writeString(source.resolve("config.xml"), "one");
            config.commit("first", AUTHOR);
            config.addRemote("origin", remote.toUri().toString());
            assertEquals("origin", config.remotes().get(0).name());
            config.push("origin", null);
            assertThrows(Exception.class,
                    () -> config.addRemote("bad", "https://user:password@example.org/repo.git"));
        }
        try (Git bare = Git.open(remote.toFile())) {
            bare.getRepository().updateRef("HEAD").link("refs/heads/main");
        }

        Path clone = temp.resolve("clone");
        GitConfig.Credentials credentials = new GitConfig.Credentials("user", "secret".toCharArray());
        assertNotSame(credentials.password(), credentials.password());
        try (GitConfig copy = GitConfig.cloneRepository(
                remote.toUri().toString(), clone, ConfigurationPolicy.defaults(),
                new ConfigurationLifecycle() {}, null)) {
            assertEquals("one", Files.readString(clone.resolve("config.xml")));
            assertThrows(Exception.class, () -> copy.fetch("missing", null));
        }

        try (GitConfig config = GitConfig.open(
                source, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            Files.writeString(source.resolve("config.xml"), "two");
            config.commit("second", AUTHOR);
            config.push("origin", null);
        }
        try (GitConfig copy = GitConfig.open(
                clone, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            copy.pull("origin", "main", null);
            assertEquals("two", Files.readString(clone.resolve("config.xml")));
            copy.fetch("origin", null);
        }
    }
}
