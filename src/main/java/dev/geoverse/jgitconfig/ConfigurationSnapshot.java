package dev.geoverse.jgitconfig;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** Bounded, immutable, policy-validated configuration, with no repository metadata. */
public final class ConfigurationSnapshot {
    public static final int MAX_BYTES = 64 * 1024 * 1024;
    private final Map<String, byte[]> files = new TreeMap<>();
    ConfigurationSnapshot(Map<String, byte[]> source) throws IOException {
        long size = 0;
        for (var entry : source.entrySet()) {
            String path = entry.getKey();
            if (path.startsWith("/") || path.contains("\\") || List.of(path.split("/", -1)).stream()
                    .anyMatch(part -> part.isEmpty() || part.equals(".") || part.equals("..") || part.equalsIgnoreCase(".git")))
                throw new IOException("Unsafe snapshot path");
            size += entry.getValue().length;
            if (size > MAX_BYTES || files.size() >= 20000) throw new IOException("Snapshot exceeds configured bounds");
            files.put(path, entry.getValue().clone());
        }
    }
    public List<String> paths() { return List.copyOf(files.keySet()); }
    public static ConfigurationSnapshot empty() {
        try { return new ConfigurationSnapshot(Map.of()); }
        catch (IOException impossible) { throw new IllegalStateException(impossible); }
    }
    public byte[] read(String path) { return files.get(path).clone(); }
    public record Difference(String path, String kind) {}
    public List<Difference> compare(ConfigurationSnapshot other) {
        var paths = new TreeSet<>(files.keySet()); paths.addAll(other.files.keySet());
        var result = new ArrayList<Difference>();
        for (String path : paths) {
            byte[] before = files.get(path), after = other.files.get(path);
            if (!java.util.Arrays.equals(before, after)) result.add(new Difference(path, before == null ? "ADD" : after == null ? "DELETE" : "MODIFY"));
        }
        return List.copyOf(result);
    }
    private static String text(byte[] value) {
        if (value == null) return "";
        try {
            String result = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(value)).toString();
            return result.indexOf('\0') >= 0 ? null : result;
        } catch (java.nio.charset.CharacterCodingException binary) { return null; }
    }
    /** Full-file textual comparison, bounded before rendering, with binary and host exclusions. */
    public String preview(ConfigurationSnapshot other, Predicate<String> readable) {
        StringBuilder output = new StringBuilder();
        for (var change : compare(other)) {
            String before = text(files.get(change.path())), after = text(other.files.get(change.path()));
            String section = "\n--- " + change.path() + "\n+++ " + change.path() + "\n";
            if (!readable.test(change.path()) || before == null || after == null) section += "[Content omitted by preview policy]\n";
            else section += "- " + before + "\n+ " + after + "\n";
            int remaining = 100000 - output.length();
            if (section.length() > remaining) { output.append(section, 0, Math.max(remaining, 0)).append("\n[truncated]"); break; }
            output.append(section);
        }
        return output.toString();
    }
    public byte[] zip() throws IOException {
        var output = new ByteArrayOutputStream();
        try (var archive = new ZipOutputStream(output)) {
            for (var entry : files.entrySet()) {
                var file = new ZipEntry(entry.getKey()); file.setTime(0);
                archive.putNextEntry(file); archive.write(entry.getValue()); archive.closeEntry();
            }
        }
        return output.toByteArray();
    }
}
