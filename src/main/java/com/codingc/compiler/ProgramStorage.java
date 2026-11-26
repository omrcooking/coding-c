package com.codingc.compiler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Pattern;
import java.util.stream.Stream;

public final class ProgramStorage {
    private static final Pattern SAFE_NAME = Pattern.compile("^[a-zA-Z0-9_\\-]{1,48}(\\.c)?$");

    private final Path scriptsDir;

    public ProgramStorage(Path baseDir) {
        this.scriptsDir = baseDir.resolve("scripts");
        try {
            Files.createDirectories(scriptsDir);
        } catch (IOException ignored) {
        }
    }

    public Path getScriptsDir() {
        return scriptsDir;
    }

    public String normalizeName(String rawName) {
        if (rawName == null) {
            throw new IllegalArgumentException("File name cannot be null.");
        }
        String trimmed = rawName.trim();
        if (!SAFE_NAME.matcher(trimmed).matches()) {
            throw new IllegalArgumentException("Invalid file name. Use letters, digits, '_' or '-' (e.g., main.c).");
        }
        return trimmed.endsWith(".c") ? trimmed : trimmed + ".c";
    }

    public List<String> listFiles() {
        try {
            Files.createDirectories(scriptsDir);
            try (Stream<Path> stream = Files.list(scriptsDir)) {
                return stream
                        .filter(Files::isRegularFile)
                        .map(p -> p.getFileName().toString())
                        .filter(name -> name.endsWith(".c"))
                        .sorted(Comparator.naturalOrder())
                        .toList();
            }
        } catch (IOException e) {
            return List.of();
        }
    }

    public String readFile(String name) throws IOException {
        Path file = scriptsDir.resolve(normalizeName(name));
        if (!Files.exists(file)) {
            throw new IOException("File not found: " + name);
        }
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    public String saveFile(String name, String content) throws IOException {
        Files.createDirectories(scriptsDir);
        String normalized = normalizeName(name);
        Path file = scriptsDir.resolve(normalized);
        Files.writeString(file, content == null ? "" : content, StandardCharsets.UTF_8);
        return normalized;
    }

    public boolean deleteFile(String name) throws IOException {
        Path file = scriptsDir.resolve(normalizeName(name));
        return Files.deleteIfExists(file);
    }
}
