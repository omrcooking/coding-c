package com.codingc.compiler;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

public final class CodingCConfig {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public long compileTimeoutMs = 30000L;
    public long runTimeoutMs = 10000L;
    public int maxOutputBytes = 131072;
    public boolean pedantic = false;
    public boolean allowWorldCommands = true;
    public String optimizationLevel = "-O0";
    public List<String> extraFlags = new ArrayList<>(List.of("-Wall", "-Wextra"));

    public static CodingCConfig load(Path configFile) {
        if (Files.exists(configFile)) {
            try {
                String json = Files.readString(configFile, StandardCharsets.UTF_8);
                CodingCConfig loaded = GSON.fromJson(json, CodingCConfig.class);
                if (loaded != null) {
                    loaded.sanitize();
                    return loaded;
                }
            } catch (Exception ignored) {
            }
        }
        CodingCConfig defaults = new CodingCConfig();
        defaults.save(configFile);
        return defaults;
    }

    public void save(Path configFile) {
        sanitize();
        try {
            if (configFile.getParent() != null) {
                Files.createDirectories(configFile.getParent());
            }
            Files.writeString(configFile, GSON.toJson(this), StandardCharsets.UTF_8);
        } catch (IOException ignored) {
        }
    }

    private void sanitize() {
        if (compileTimeoutMs < 2000L) {
            compileTimeoutMs = 2000L;
        }
        if (runTimeoutMs < 500L) {
            runTimeoutMs = 500L;
        }
        if (maxOutputBytes < 4096) {
            maxOutputBytes = 4096;
        }
        if (optimizationLevel == null || optimizationLevel.isBlank()) {
            optimizationLevel = "-O0";
        }
        if (extraFlags == null) {
            extraFlags = new ArrayList<>();
        }
    }
}
