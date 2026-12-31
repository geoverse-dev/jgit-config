package dev.geoverse.jgitconfig;

import static org.junit.jupiter.api.Assertions.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipInputStream;
import java.io.ByteArrayInputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SnapshotTest {
    @TempDir Path root;
    private static final GitConfig.Identity AUTHOR = new GitConfig.Identity("admin", "admin@example.org");
    @Test void validatesWholeCandidateAndExportAndRecordsActualOutcomes() throws Exception {
        var events = new ArrayList<ConfigurationLifecycle.AuditEvent>();
        var reject = new java.util.concurrent.atomic.AtomicBoolean();
        var lifecycle = new ConfigurationLifecycle() {
            public void audit(AuditEvent event) { events.add(event); }
            public ValidationReport validateSnapshot(ConfigurationSnapshot snapshot) {
                return new ValidationReport(List.of("External source not tested"), reject.get() ? List.of("Invalid reference") : List.of());
            }
        };
        try (var config = GitConfig.initialize(root, ConfigurationPolicy.defaults(), lifecycle)) {
            Files.writeString(root.resolve("config.xml"), "<config/>");
            assertTrue(config.validateCandidate().accepted());
            var first = config.commit("initial", AUTHOR).id();
            assertNull(config.parentRevision(first));
            assertTrue(config.validateRevision(first).accepted());
            reject.set(true);
            Files.writeString(root.resolve("config.xml"), "<config>changed</config>");
            assertEquals(ConfigurationFailure.Code.VALIDATION, assertThrows(ConfigurationFailure.class, () -> config.commit("rejected", AUTHOR)).code());
            assertEquals(first, config.info().commit());
            assertThrows(ConfigurationFailure.class, () -> config.export(first));
            reject.set(false);
            var second = config.commit("second", AUTHOR).id();
            assertEquals(first, config.parentRevision(second));
            byte[] exported = config.export(first);
            var names = new HashSet<String>();
            try (var archive = new ZipInputStream(new ByteArrayInputStream(exported))) {
                for (var file = archive.getNextEntry(); file != null; file = archive.getNextEntry()) names.add(file.getName());
            }
            assertEquals(Set.of(".gitignore", "config.xml"), names);
            assertTrue(events.stream().anyMatch(e -> e.action().equals("EXPORT") && e.outcome().equals("FAILED")));
            assertTrue(events.stream().anyMatch(e -> e.action().equals("SAVE") && e.outcome().equals("SUCCEEDED")));
            assertFalse(config.snapshot(first).paths().contains(".git/config"));
            config.discardChanges();
            Files.delete(root.resolve("config.xml"));
            assertFalse(config.candidateSnapshot().paths().contains("config.xml"));
        }
    }
    @Test void preventsSymlinksOversizedFilesAndProtectedCandidateContent() throws Exception {
        try (var config = GitConfig.initialize(root, ConfigurationPolicy.defaults(), new ConfigurationLifecycle() {})) {
            Files.writeString(root.resolve("ok.xml"), "<ok/>");config.commit("initial", AUTHOR);
            Files.createSymbolicLink(root.resolve("link.xml"), root.resolve("ok.xml"));
            assertThrows(Exception.class, config::candidateSnapshot);Files.delete(root.resolve("link.xml"));
            Files.createDirectory(root.resolve("folder"));Files.createSymbolicLink(root.resolve("folder/link"), root);
            Files.delete(root.resolve("folder/link"));
            try (var file = new java.io.RandomAccessFile(root.resolve("large.xml").toFile(), "rw")) { file.setLength(16L*1024*1024+1); }
            assertThrows(ConfigurationFailure.class, config::candidateSnapshot);Files.delete(root.resolve("large.xml"));
            Files.writeString(root.resolve(".env"), "ignored");
            assertFalse(config.candidateSnapshot().paths().contains(".env"));
        }
    }
    @Test void comparisonIsBoundedBinarySafeAndImmutableAndZipPathsAreSafe() throws Exception {
        byte[] bytes = "before".getBytes();
        var before = new ConfigurationSnapshot(Map.of("a.xml", bytes, "removed.xml", new byte[] {0}));bytes[0]=0;
        var after = new ConfigurationSnapshot(Map.of("a.xml", "after".getBytes(), "new.xml", "<script>".getBytes()));
        assertEquals("before", new String(before.read("a.xml")));
        byte[] read = before.read("a.xml");read[0]=0;assertEquals("before", new String(before.read("a.xml")));
        assertEquals(3, before.compare(after).size());
        String preview = before.preview(after, path -> !path.equals("new.xml"));
        assertTrue(preview.contains("before"));assertTrue(preview.contains("after"));assertFalse(preview.contains("<script>"));
        assertTrue(preview.contains("omitted"));assertTrue(ConfigurationSnapshot.empty().compare(after).stream().allMatch(e -> e.kind().equals("ADD")));
        assertTrue(after.preview(before, path -> true).contains("removed.xml"));
        var huge = new ConfigurationSnapshot(Map.of("huge.xml", "x".repeat(120000).getBytes()));
        assertTrue(ConfigurationSnapshot.empty().preview(huge, path -> true).endsWith("[truncated]"));
        assertTrue(ConfigurationSnapshot.empty().preview(new ConfigurationSnapshot(Map.of("binary", new byte[] {(byte) 0xff})), path -> true).contains("omitted"));
        for (String path : List.of("/absolute", "../escape", "a//b", "a/./b", ".git/config", "a\\b"))
            assertThrows(java.io.IOException.class, () -> new ConfigurationSnapshot(Map.of(path, new byte[0])));
        assertThrows(java.io.IOException.class, () -> new ConfigurationSnapshot(Map.of("large", new byte[ConfigurationSnapshot.MAX_BYTES+1])));
        var many = new HashMap<String,byte[]>();for(int i=0;i<20001;i++)many.put("file"+i,new byte[0]);
        assertThrows(java.io.IOException.class, () -> new ConfigurationSnapshot(many));
    }
    @Test void failureClassificationNeverLeaksExceptionTextAndAuditFailsClosed() throws Exception {
        for (var code : ConfigurationFailure.Code.values()) assertFalse(new ConfigurationFailure(code).getMessage().isBlank());
        assertEquals(ConfigurationFailure.Code.DENIED,ConfigurationFailure.classify(new SecurityException("secret")));
        assertEquals(ConfigurationFailure.Code.TIMEOUT,ConfigurationFailure.classify(new java.io.IOException(new java.net.SocketTimeoutException("secret"))));
        assertEquals(ConfigurationFailure.Code.TIMEOUT,ConfigurationFailure.classify(new java.net.http.HttpTimeoutException("secret")));
        assertEquals(ConfigurationFailure.Code.UNAVAILABLE,ConfigurationFailure.classify(new Exception("secret")));
        assertEquals(ConfigurationFailure.Code.AUTHENTICATION,ConfigurationFailure.classify(new org.eclipse.jgit.api.errors.TransportException("not authorized: secret")));
        assertEquals(ConfigurationFailure.Code.TIMEOUT,ConfigurationFailure.classify(new org.eclipse.jgit.errors.TransportException("connection timed out")));
        assertEquals(ConfigurationFailure.Code.UNAVAILABLE,ConfigurationFailure.classify(new org.eclipse.jgit.errors.TransportException("unavailable")));
        var failAudit = new java.util.concurrent.atomic.AtomicBoolean();
        var lifecycle = new ConfigurationLifecycle() { public void audit(AuditEvent e) throws Exception {if(failAudit.get())throw new java.io.IOException("audit unavailable");} };
        try (var config=GitConfig.initialize(root,ConfigurationPolicy.defaults(),lifecycle)) {
            Files.writeString(root.resolve("config.xml"),"<ok/>");failAudit.set(true);
            assertThrows(java.io.IOException.class,()->config.commit("blocked",AUTHOR));assertNull(config.info().commit());
        }
    }
}
