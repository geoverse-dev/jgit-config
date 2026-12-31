package dev.geoverse.jgitconfig;

import static org.junit.jupiter.api.Assertions.*;

import java.io.Serializable;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CredentialsTest {
    @TempDir Path temp;

    @Test void copiesSecretsRedactsDiagnosticsAndDestroysOnClose() {
        char[] original = "test-only-password".toCharArray();
        GitConfig.Credentials credentials = new GitConfig.Credentials("test-user", original);
        original[0] = 'X';
        assertEquals("test-user", credentials.username());
        char[] copy = credentials.password();
        assertEquals('t', copy[0]);
        copy[0] = 'Y';
        assertEquals('t', credentials.password()[0]);
        assertEquals("Credentials[redacted]", credentials.toString());
        assertFalse(Serializable.class.isInstance(credentials));
        credentials.close();
        credentials.close();
        assertThrows(IllegalStateException.class, credentials::password);
    }

    @Test void rejectsMissingCredentialFields() {
        assertThrows(NullPointerException.class, () -> new GitConfig.Credentials(null, new char[0]));
        assertThrows(NullPointerException.class, () -> new GitConfig.Credentials("user", null));
    }

    @Test void transportSeesTheSecretDuringTheOperationAndClearsItOnSuccessAndFailure() throws Exception {
        var field = org.eclipse.jgit.api.TransportCommand.class.getDeclaredField("credentialsProvider");
        field.setAccessible(true);
        try (var credentials = new GitConfig.Credentials("test", "test-only".toCharArray())) {
            for (boolean fail : new boolean[]{false, true}) {
                var command = org.eclipse.jgit.api.Git.cloneRepository();
                org.eclipse.jgit.transport.CredentialItem.Password item = new org.eclipse.jgit.transport.CredentialItem.Password();
                GitConfig.TransportAction<String> operation = () -> {
                    var provider = (org.eclipse.jgit.transport.CredentialsProvider) field.get(command);
                    assertTrue(provider.get(new org.eclipse.jgit.transport.URIish("https://example.org/repo"), item));
                    assertArrayEquals("test-only".toCharArray(), item.getValue());
                    if (fail) throw new java.io.IOException("controlled failure");
                    return "ok";
                };
                if (fail) assertThrows(java.io.IOException.class, () -> GitConfig.authenticated(command, credentials, operation));
                else assertEquals("ok", GitConfig.authenticated(command, credentials, operation));
                var provider = (org.eclipse.jgit.transport.CredentialsProvider) field.get(command);
                item.clear();
                provider.get(new org.eclipse.jgit.transport.URIish("https://example.org/repo"), item);
                assertNull(item.getValue());
            }
        }
    }

    @Test void credentialsCanBeReusedForAnOperationThenExplicitlyClosed() throws Exception {
        Path remote = temp.resolve("remote");
        try (var bare = org.eclipse.jgit.api.Git.init().setBare(true).setDirectory(remote.toFile()).call();
             var config = GitConfig.initialize(temp.resolve("local"), ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {});
             var credentials = new GitConfig.Credentials("test", "test-only".toCharArray())) {
            config.commit("initial", new GitConfig.Identity("Test", "test@example.org"));
            config.addRemote("origin", remote.toUri().toString());
            config.push("origin", credentials);
            config.fetch("origin", credentials);
            assertArrayEquals("test-only".toCharArray(), credentials.password());
        }
    }
}
