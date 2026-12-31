package dev.geoverse.jgitconfig;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.eclipse.jgit.api.Git;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RemotePolicyTest {
    @TempDir Path temp;
    private static final GitConfig.Identity ID = new GitConfig.Identity("Test", "test@example.org");

    @Test void rejectsUnapprovedAndAmbiguousDestinations() {
        assertThrows(IllegalArgumentException.class, () -> new RemoteAccessPolicy(Set.of(), 30));
        assertThrows(IllegalArgumentException.class, () -> new RemoteAccessPolicy(Set.of("https://example.org/repo"), 0));
        assertThrows(IllegalArgumentException.class, () -> new RemoteAccessPolicy(Set.of("https://example.org/repo"), 301));
        for (String url : new String[]{"https://user:token@example.org/repo", "http://example.org/repo", "ssh://example.org/repo",
                "https://example.org/repo?token=x", "https://example.org/repo#x", "file://host/repo", "https://example.org", "relative", "https:///repo"}) {
            assertThrows(SecurityException.class, () -> new RemoteAccessPolicy(Set.of(url), 30));
        }
        var policy = new RemoteAccessPolicy(Set.of("https://example.org/repo"), 30);
        policy.check("https://example.org/repo");
        assertThrows(SecurityException.class, () -> policy.check("https://other.example.org/repo"));
    }

    @Test void roundTripReportsAheadBehindAndRefusesDivergence() throws Exception {
        Path remote = temp.resolve("bare");
        String url = remote.toUri().toString();
        try (var bare = Git.init().setBare(true).setInitialBranch("main").setDirectory(remote.toFile()).call();
             var local = GitConfig.initialize(temp.resolve("local"), ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            local.configureRemoteAccess(new RemoteAccessPolicy(Set.of(url),30));
            assertThrows(SecurityException.class, () -> local.addRemote("bad", "https://example.org/repo"));
            assertThrows(IllegalArgumentException.class, () -> local.addRemote("../bad", url));
            local.addRemote("origin",url);
            assertThrows(Exception.class, () -> local.remoteState("origin"));
            Files.writeString(local.info().root().resolve("config.xml"),"one");
            String first=local.commit("first",ID).id();
            assertNull(local.remoteState("origin").remoteCommit());
            local.push("origin",null); local.fetch("origin",null);
            assertEquals(0,local.remoteState("origin").ahead());
            try(var peer=GitConfig.cloneRepository(url,temp.resolve("peer"),ConfigurationPolicy.defaults(),new ConfigurationLifecycle(){},null)){
                Files.writeString(peer.info().root().resolve("config.xml"),"two");peer.commit("second",ID);peer.push("origin",null);
                local.fetch("origin",null);
                assertEquals(1,local.remoteState("origin").behind());
                assertEquals(first,local.info().commit());
                local.pull("origin","main",null);
                local.pull("origin","main",null);
                Files.writeString(local.info().root().resolve("config.xml"),"local");local.commit("local",ID);
                assertEquals(1,local.remoteState("origin").ahead());
                Files.writeString(peer.info().root().resolve("config.xml"),"peer");peer.commit("peer",ID);peer.push("origin",null);
                local.fetch("origin",null);
                assertEquals(1,local.remoteState("origin").ahead());assertEquals(1,local.remoteState("origin").behind());
                String saved=local.info().commit();
                assertThrows(Exception.class,()->local.pull("origin","main",null));
                assertThrows(Exception.class,()->local.push("origin",null));
                assertEquals(saved,local.info().commit());
            }
            assertThrows(IllegalArgumentException.class,()->local.pull("origin","../bad",null));
            local.checkout(first);
            assertThrows(Exception.class,()->local.pull("origin","main",null));
            assertThrows(Exception.class,()->local.remoteState("origin"));
        }
    }

    @Test void rejectsChangedPushDestinationAndTransportOverrides() throws Exception {
        Path root=temp.resolve("local");String url="https://example.org/repo";
        try(var local=GitConfig.initialize(root,ConfigurationPolicy.defaults(),new ConfigurationLifecycle(){})){
            local.commit("first",ID); local.addRemote("origin",url);
            local.configureRemoteAccess(new RemoteAccessPolicy(Set.of(url),30));
            try(var raw=Git.open(root.toFile())){
                var config=raw.getRepository().getConfig();
                config.setString("remote","origin","pushurl","https://other.example.org/repo");config.save();
            }
        }
        try(var local=GitConfig.open(root,ConfigurationPolicy.defaults(),new ConfigurationLifecycle(){})){
            local.configureRemoteAccess(new RemoteAccessPolicy(Set.of(url),30));
            assertThrows(SecurityException.class,()->local.push("origin",null));
        }
        try(var raw=Git.open(root.toFile())){
            var config=raw.getRepository().getConfig();config.unset("remote","origin","pushurl");
            config.setString("url","https://other.example.org/","insteadOf","https://example.org/");config.save();
        }
        try(var local=GitConfig.open(root,ConfigurationPolicy.defaults(),new ConfigurationLifecycle(){})){
            local.configureRemoteAccess(new RemoteAccessPolicy(Set.of(url),30));
            assertThrows(SecurityException.class,()->local.fetch("origin",null));
        }
    }
}
