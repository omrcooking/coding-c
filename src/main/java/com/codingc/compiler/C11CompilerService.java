package com.codingc.compiler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Full ISO/IEC 9899:2011 (C11) compilation and execution service powered by the
 * embedded LLVM/Clang 19.1.0 + LLD WASI toolchain inside the mod JAR.
 * Requires zero external compiler installations on any operating system.
 */
public final class C11CompilerService {
    private static final Pattern MAIN_PATTERN = Pattern.compile("\\bmain\\s*\\(");
    private static final Pattern DIAGNOSTIC_PATTERN = Pattern.compile(
            "^.*?:(\\d+):(\\d+):\\s*(fatal error|error|warning|note):\\s*(.+)$",
            Pattern.MULTILINE
    );

    private final CodingCConfig config;
    private final Path includeDir;
    private final EmbeddedWasmC11Engine wasmEngine;
    private final Semaphore concurrencyLimiter = new Semaphore(2, true);

    public C11CompilerService(CodingCConfig config, Path workBaseDir) {
        this.config = config;
        this.includeDir = workBaseDir.resolve("include");
        this.wasmEngine = new EmbeddedWasmC11Engine(workBaseDir);
    }

    public String getCompilerDescription() {
        return EmbeddedWasmC11Engine.ENGINE_NAME;
    }

    public CodingCConfig getConfig() {
        return config;
    }

    public void warmupAsync() {
        Thread t = new Thread(() -> {
            try {
                MinecraftHeaderProvider.ensureHeader(includeDir);
                wasmEngine.ensureExtracted();
            } catch (Exception ignored) {
            }
        }, "CodingC-ToolchainWarmup");
        t.setDaemon(true);
        t.start();
    }

    public ExecutionResult compileAndRun(
            String sourceCode,
            String stdinText,
            Map<String, String> extraEnv,
            boolean compileOnly,
            boolean autoWrapSnippet
    ) {
        String finalSource = autoWrapSnippet ? maybeWrapSnippet(sourceCode) : sourceCode;

        if (!concurrencyLimiter.tryAcquire()) {
            return ExecutionResult.failure("Compiler is busy. Please wait a moment and try again.");
        }

        Path tempDir = null;
        try {
            MinecraftHeaderProvider.ensureHeader(includeDir);
            tempDir = Files.createTempDirectory("coding_c_");
            Path sourceFile = tempDir.resolve("main.c");
            Path programWasm = tempDir.resolve("program.wasm");
            Files.writeString(sourceFile, finalSource, StandardCharsets.UTF_8);

            // 1. Compile C11 -> WebAssembly object file (main.o)
            long compileStart = System.nanoTime();
            EmbeddedWasmC11Engine.WasmRunOutcome ccOut = wasmEngine.compileToObject(
                    tempDir, includeDir, config, compileOnly
            );
            String ccLog = combineCompilerStreams(ccOut.stdout(), ccOut.stderr());
            List<ExecutionResult.CompileDiagnostic> diagnostics = parseDiagnostics(ccLog);

            if (ccOut.timedOut()) {
                long compileMs = TimeUnitNanos.toMillis(System.nanoTime() - compileStart);
                return new ExecutionResult(
                        false, false, true, -1, compileMs, 0L,
                        EmbeddedWasmC11Engine.ENGINE_NAME, "", "",
                        ccLog, diagnostics, List.of(),
                        "Compilation timed out after " + config.compileTimeoutMs + " ms."
                );
            }
            if (ccOut.exitCode() != 0) {
                long compileMs = TimeUnitNanos.toMillis(System.nanoTime() - compileStart);
                return new ExecutionResult(
                        false, false, false, ccOut.exitCode(), compileMs, 0L,
                        EmbeddedWasmC11Engine.ENGINE_NAME, "", "",
                        ccLog, diagnostics, List.of(),
                        "Compilation failed."
                );
            }

            if (compileOnly) {
                long compileMs = TimeUnitNanos.toMillis(System.nanoTime() - compileStart);
                return new ExecutionResult(
                        true, false, false, 0, compileMs, 0L,
                        EmbeddedWasmC11Engine.ENGINE_NAME, "", "",
                        ccLog, diagnostics, List.of(),
                        ""
                );
            }

            // 2. Link main.o + wasi-libc + compiler-rt -> program.wasm
            EmbeddedWasmC11Engine.WasmRunOutcome ldOut = wasmEngine.linkObject(tempDir, config);
            long compileMs = TimeUnitNanos.toMillis(System.nanoTime() - compileStart);
            String ldLog = combineCompilerStreams(ldOut.stdout(), ldOut.stderr());
            String fullCompilerLog = combineCompilerStreams(ccLog, ldLog);

            if (ldOut.timedOut()) {
                return new ExecutionResult(
                        false, false, true, -1, compileMs, 0L,
                        EmbeddedWasmC11Engine.ENGINE_NAME, "", "",
                        fullCompilerLog, diagnostics, List.of(),
                        "Linking timed out after " + config.compileTimeoutMs + " ms."
                );
            }
            if (ldOut.exitCode() != 0 || !Files.isRegularFile(programWasm)) {
                return new ExecutionResult(
                        false, false, false, ldOut.exitCode(), compileMs, 0L,
                        EmbeddedWasmC11Engine.ENGINE_NAME, "", "",
                        fullCompilerLog, diagnostics, List.of(),
                        "Linking failed."
                );
            }

            // 3. Execute program.wasm inside Chicory WASI sandbox
            long runStart = System.nanoTime();
            EmbeddedWasmC11Engine.WasmRunOutcome runOut = wasmEngine.runCompiledProgram(
                    programWasm, tempDir, stdinText, extraEnv, config
            );
            long runMs = TimeUnitNanos.toMillis(System.nanoTime() - runStart);

            String rawStdout = runOut.stdout();
            String rawStderr = runOut.stderr();

            // Extract <minecraft.h> IPC actions from stdout
            StringBuilder cleanStdout = new StringBuilder();
            List<ExecutionResult.MinecraftAction> mcActions = new ArrayList<>();
            String[] lines = rawStdout.split("\\r?\\n", -1);
            for (String line : lines) {
                if (line.startsWith(MinecraftHeaderProvider.API_MARKER)) {
                    String rest = line.substring(MinecraftHeaderProvider.API_MARKER.length());
                    int sep = rest.indexOf('|');
                    if (sep > 0) {
                        String op = rest.substring(0, sep);
                        String payload = rest.substring(sep + 1);
                        mcActions.add(new ExecutionResult.MinecraftAction(op, payload));
                    }
                } else {
                    if (!cleanStdout.isEmpty()) {
                        cleanStdout.append('\n');
                    }
                    cleanStdout.append(line);
                }
            }
            String finalStdout = cleanStdout.toString();
            if (finalStdout.endsWith("\n") && !rawStdout.endsWith("\n")) {
                finalStdout = finalStdout.substring(0, finalStdout.length() - 1);
            }

            String errMsg = runOut.timedOut() ? ("Execution timed out after " + config.runTimeoutMs + " ms.") : "";
            return new ExecutionResult(
                    true, !runOut.timedOut(), runOut.timedOut(), runOut.exitCode(),
                    compileMs, runMs,
                    EmbeddedWasmC11Engine.ENGINE_NAME,
                    finalStdout, rawStderr,
                    fullCompilerLog, diagnostics, mcActions, errMsg
            );
        } catch (Exception e) {
            return ExecutionResult.failure("Embedded C11 compiler error: " + e.getMessage());
        } finally {
            if (tempDir != null) {
                deleteDirectoryQuietly(tempDir);
            }
            concurrencyLimiter.release();
        }
    }

    public static String maybeWrapSnippet(String code) {
        if (code == null) return "";
        String trimmed = code.trim();
        if (MAIN_PATTERN.matcher(trimmed).find() || trimmed.contains("#include")) {
            return code;
        }
        String body = trimmed;
        if (!body.endsWith(";") && !body.endsWith("}")) {
            body = body + ";";
        }
        return """
                #include <stdio.h>
                #include <stdlib.h>
                #include <stdint.h>
                #include <stdbool.h>
                #include <string.h>
                #include <math.h>
                #include <minecraft.h>

                int main(void) {
                    %s
                    return 0;
                }
                """.formatted(body);
    }

    private static String combineCompilerStreams(String a, String b) {
        String sa = a == null ? "" : a.trim();
        String sb = b == null ? "" : b.trim();
        if (sa.isEmpty()) return sb;
        if (sb.isEmpty()) return sa;
        return sa + "\n" + sb;
    }

    private static List<ExecutionResult.CompileDiagnostic> parseDiagnostics(String output) {
        List<ExecutionResult.CompileDiagnostic> list = new ArrayList<>();
        if (output == null || output.isBlank()) return list;
        Matcher m = DIAGNOSTIC_PATTERN.matcher(output);
        while (m.find()) {
            int line = Integer.parseInt(m.group(1));
            int col = Integer.parseInt(m.group(2));
            String sevRaw = m.group(3).toLowerCase(Locale.ROOT);
            ExecutionResult.CompileDiagnostic.Severity sev = switch (sevRaw) {
                case "warning" -> ExecutionResult.CompileDiagnostic.Severity.WARNING;
                case "note" -> ExecutionResult.CompileDiagnostic.Severity.NOTE;
                default -> ExecutionResult.CompileDiagnostic.Severity.ERROR;
            };
            list.add(new ExecutionResult.CompileDiagnostic(sev, line, col, m.group(4).trim()));
        }
        return list;
    }

    private static void deleteDirectoryQuietly(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {
                }
            });
        } catch (IOException ignored) {
        }
    }

    private static final class TimeUnitNanos {
        static long toMillis(long nanos) {
            return nanos / 1_000_000L;
        }
    }
}
