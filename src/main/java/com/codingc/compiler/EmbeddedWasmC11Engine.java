package com.codingc.compiler;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 100% self-contained ISO C11 compiler & runtime embedded inside the mod JAR.
 * Extracts the bundled LLVM/Clang 19.1.0 + LLD WASI toolchain, C11 sysroot, and
 * Wasmtime WASI runtime from mod resources — zero external installations required.
 */
public final class EmbeddedWasmC11Engine {
    public static final String ENGINE_NAME = "Embedded Clang 19.1.0 (ISO C11 • WASI)";
    private static final String TOOLCHAIN_VERSION = "llvm19-c11-wasmtime51-v1";
    private static final String RESOURCE_BASE = "/assets/coding_c/toolchain/";
    private static final String LLVM_BOX_RESOURCE = RESOURCE_BASE + "llvm-box.wasm.gz";
    private static final String SYSROOT_RESOURCE = RESOURCE_BASE + "c11-sysroot.zip";

    private final Path cacheRoot;
    private final Path llvmBoxWasm;
    private final Path llvmBoxCwasm;
    private final Path sysrootDir;
    private final Path wasmtimeBin;
    private final Path readyMarker;

    private final Object initLock = new Object();

    public EmbeddedWasmC11Engine(Path workBaseDir) {
        this.cacheRoot = workBaseDir.resolve(".toolchain_cache").resolve(TOOLCHAIN_VERSION);
        this.llvmBoxWasm = cacheRoot.resolve("llvm-box.wasm");
        this.llvmBoxCwasm = cacheRoot.resolve("llvm-box.cwasm");
        this.sysrootDir = cacheRoot.resolve("sysroot");
        this.wasmtimeBin = cacheRoot.resolve(isWindows() ? "wasmtime.exe" : "wasmtime");
        this.readyMarker = cacheRoot.resolve(".ready");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static String wasmtimeResourceForCurrentOs() {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            return RESOURCE_BASE + "wasmtime-win-x64.exe.gz";
        }
        if (os.contains("mac") || os.contains("darwin")) {
            return RESOURCE_BASE + "wasmtime-macos-arm64.gz";
        }
        return RESOURCE_BASE + "wasmtime-linux-x64.gz";
    }

    public void ensureExtracted() throws IOException {
        if (Files.exists(readyMarker)
                && Files.isRegularFile(wasmtimeBin)
                && Files.isRegularFile(llvmBoxWasm)
                && Files.isDirectory(sysrootDir)) {
            return;
        }
        synchronized (initLock) {
            if (Files.exists(readyMarker)
                    && Files.isRegularFile(wasmtimeBin)
                    && Files.isRegularFile(llvmBoxWasm)
                    && Files.isDirectory(sysrootDir)) {
                return;
            }
            Files.createDirectories(cacheRoot);
            Files.createDirectories(sysrootDir);

            // 1. Extract embedded Wasmtime binary for current OS
            String wtRes = wasmtimeResourceForCurrentOs();
            extractGzipResource(wtRes, wasmtimeBin);
            if (!isWindows()) {
                wasmtimeBin.toFile().setExecutable(true, false);
            }

            // 2. Extract embedded llvm-box.wasm (Clang 19.1.0 + LLD)
            extractGzipResource(LLVM_BOX_RESOURCE, llvmBoxWasm);

            // 3. Extract embedded C11 sysroot (wasi-libc + compiler-rt + Clang 19 headers)
            try (InputStream res = EmbeddedWasmC11Engine.class.getResourceAsStream(SYSROOT_RESOURCE)) {
                if (res == null) {
                    throw new IOException("Missing embedded sysroot resource: " + SYSROOT_RESOURCE);
                }
                Path normalizedRoot = sysrootDir.toAbsolutePath().normalize();
                try (ZipInputStream zis = new ZipInputStream(res)) {
                    ZipEntry entry;
                    while ((entry = zis.getNextEntry()) != null) {
                        String entryName = entry.getName().replace('\\', '/');
                        Path target = normalizedRoot.resolve(entryName).normalize();
                        if (!target.startsWith(normalizedRoot)) {
                            continue;
                        }
                        if (entry.isDirectory()) {
                            Files.createDirectories(target);
                        } else {
                            if (target.getParent() != null) {
                                Files.createDirectories(target.getParent());
                            }
                            try (OutputStream out = Files.newOutputStream(target)) {
                                zis.transferTo(out);
                            }
                        }
                        zis.closeEntry();
                    }
                }
            }

            // 4. Precompile llvm-box.wasm -> llvm-box.cwasm once for ultra-fast <200ms compilations
            precompileLlvmBox();

            Files.writeString(readyMarker, TOOLCHAIN_VERSION, StandardCharsets.UTF_8);
        }
    }

    private void precompileLlvmBox() {
        try {
            ProcessBuilder pb = new ProcessBuilder(
                    wasmtimeBin.toAbsolutePath().toString(),
                    "compile",
                    "-O", "opt-level=1",
                    "-o", llvmBoxCwasm.toAbsolutePath().toString(),
                    llvmBoxWasm.toAbsolutePath().toString()
            );
            pb.redirectErrorStream(true);
            Process p = pb.start();
            p.getInputStream().readAllBytes();
            boolean finished = p.waitFor(120, TimeUnit.SECONDS);
            if (!finished || p.exitValue() != 0) {
                killProcessTree(p);
                Files.deleteIfExists(llvmBoxCwasm);
            }
        } catch (Exception ignored) {
            try {
                Files.deleteIfExists(llvmBoxCwasm);
            } catch (IOException ignored2) {
            }
        }
    }

    private static void extractGzipResource(String resourcePath, Path destination) throws IOException {
        try (InputStream res = EmbeddedWasmC11Engine.class.getResourceAsStream(resourcePath)) {
            if (res == null) {
                throw new IOException("Missing embedded toolchain resource: " + resourcePath);
            }
            try (GZIPInputStream gz = new GZIPInputStream(res);
                 OutputStream out = Files.newOutputStream(destination)) {
                gz.transferTo(out);
            }
        }
    }

    public record WasmRunOutcome(int exitCode, boolean timedOut, String stdout, String stderr) {
    }

    public WasmRunOutcome compileToObject(
            Path workDir,
            Path mcIncludeDir,
            CodingCConfig config,
            boolean syntaxOnly
    ) throws IOException {
        ensureExtracted();

        List<String> cmd = buildLlvmRunCommand(Map.of(
                "/sysroot", sysrootDir,
                "/work", workDir,
                "/mc_include", mcIncludeDir
        ), Map.of());

        cmd.add("--argv0=clang");
        cmd.add(Files.isRegularFile(llvmBoxCwasm)
                ? llvmBoxCwasm.toAbsolutePath().toString()
                : llvmBoxWasm.toAbsolutePath().toString());
        cmd.add("-cc1");
        cmd.add("-triple");
        cmd.add("wasm32-unknown-wasi");
        cmd.add(syntaxOnly ? "-fsyntax-only" : "-emit-obj");
        cmd.add("-std=c11");
        cmd.add("-disable-free");
        cmd.add("-mrelocation-model");
        cmd.add("static");
        cmd.add("-target-cpu");
        cmd.add("generic");
        cmd.add("-isysroot");
        cmd.add("/sysroot");
        cmd.add("-internal-isystem");
        cmd.add("/sysroot/lib/clang/19/include");
        cmd.add("-internal-isystem");
        cmd.add("/sysroot/include/wasm32-wasi");
        cmd.add("-internal-isystem");
        cmd.add("/sysroot/include");
        cmd.add("-I");
        cmd.add("/mc_include");
        cmd.add("-D__wasi__");
        cmd.add("-D_WASI_EMULATED_PROCESS_CLOCKS");
        cmd.add("-D_WASI_EMULATED_SIGNAL");
        cmd.add("-D_WASI_EMULATED_GETPID");
        if (config.optimizationLevel != null && !config.optimizationLevel.isBlank()) {
            cmd.add(config.optimizationLevel.trim());
        }
        if (config.pedantic) {
            cmd.add("-pedantic");
        }
        for (String flag : config.extraFlags) {
            if (flag != null && !flag.isBlank()) {
                cmd.add(flag.trim());
            }
        }
        if (!syntaxOnly) {
            cmd.add("-o");
            cmd.add("/work/main.o");
        }
        cmd.add("-x");
        cmd.add("c");
        cmd.add("/work/main.c");

        return execProcess(cmd, workDir, "", config.compileTimeoutMs, config.maxOutputBytes);
    }

    public WasmRunOutcome linkObject(Path workDir, CodingCConfig config) throws IOException {
        ensureExtracted();

        List<String> cmd = buildLlvmRunCommand(Map.of(
                "/sysroot", sysrootDir,
                "/work", workDir
        ), Map.of());

        cmd.add("--argv0=wasm-ld");
        cmd.add(Files.isRegularFile(llvmBoxCwasm)
                ? llvmBoxCwasm.toAbsolutePath().toString()
                : llvmBoxWasm.toAbsolutePath().toString());
        cmd.add("-z");
        cmd.add("stack-size=1048576");
        cmd.add("-L/sysroot/lib/wasm32-wasi");
        cmd.add("/sysroot/lib/wasm32-wasi/crt1.o");
        cmd.add("/work/main.o");
        cmd.add("-lc");
        cmd.add("-lm");
        cmd.add("-lwasi-emulated-process-clocks");
        cmd.add("-lwasi-emulated-signal");
        cmd.add("-lwasi-emulated-getpid");
        cmd.add("/sysroot/lib/clang/19/lib/wasm32-unknown-wasi/libclang_rt.builtins.a");
        cmd.add("-o");
        cmd.add("/work/program.wasm");

        return execProcess(cmd, workDir, "", config.compileTimeoutMs, config.maxOutputBytes);
    }

    public WasmRunOutcome runCompiledProgram(
            Path programWasm,
            Path workDir,
            String stdinText,
            Map<String, String> env,
            CodingCConfig config
    ) throws IOException {
        ensureExtracted();

        List<String> cmd = new ArrayList<>();
        cmd.add(wasmtimeBin.toAbsolutePath().toString());
        cmd.add("run");
        cmd.add("--dir=" + workDir.toAbsolutePath() + "::/work");
        if (env != null) {
            for (Map.Entry<String, String> e : env.entrySet()) {
                cmd.add("--env");
                cmd.add(e.getKey() + "=" + e.getValue());
            }
        }
        cmd.add(programWasm.toAbsolutePath().toString());

        return execProcess(cmd, workDir, stdinText != null ? stdinText : "", config.runTimeoutMs, config.maxOutputBytes);
    }

    private List<String> buildLlvmRunCommand(Map<String, Path> dirs, Map<String, String> env) {
        List<String> cmd = new ArrayList<>();
        cmd.add(wasmtimeBin.toAbsolutePath().toString());
        cmd.add("run");
        if (Files.isRegularFile(llvmBoxCwasm)) {
            cmd.add("--allow-precompiled");
        }
        for (Map.Entry<String, Path> d : dirs.entrySet()) {
            cmd.add("--dir=" + d.getValue().toAbsolutePath() + "::" + d.getKey());
        }
        for (Map.Entry<String, String> e : env.entrySet()) {
            cmd.add("--env");
            cmd.add(e.getKey() + "=" + e.getValue());
        }
        return cmd;
    }

    private static WasmRunOutcome execProcess(
            List<String> cmd,
            Path workDir,
            String stdinText,
            long timeoutMs,
            int maxOutputBytes
    ) throws IOException {
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(workDir.toFile());
        Process proc = pb.start();

        if (stdinText != null && !stdinText.isEmpty()) {
            try (OutputStream os = proc.getOutputStream()) {
                os.write(stdinText.getBytes(StandardCharsets.UTF_8));
                os.flush();
            } catch (IOException ignored) {
            }
        } else {
            try {
                proc.getOutputStream().close();
            } catch (IOException ignored) {
            }
        }

        ByteArrayOutputStream stdoutBuf = new ByteArrayOutputStream();
        ByteArrayOutputStream stderrBuf = new ByteArrayOutputStream();
        Thread outThread = gobble(proc.getInputStream(), stdoutBuf, maxOutputBytes);
        Thread errThread = gobble(proc.getErrorStream(), stderrBuf, maxOutputBytes);

        try {
            boolean finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS);
            boolean timedOut = !finished;
            int exitCode;
            if (timedOut) {
                killProcessTree(proc);
                exitCode = -1;
            } else {
                exitCode = proc.exitValue();
            }
            outThread.join(1000);
            errThread.join(1000);
            return new WasmRunOutcome(
                    exitCode,
                    timedOut,
                    stdoutBuf.toString(StandardCharsets.UTF_8),
                    stderrBuf.toString(StandardCharsets.UTF_8)
            );
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            killProcessTree(proc);
            return new WasmRunOutcome(
                    -1,
                    true,
                    stdoutBuf.toString(StandardCharsets.UTF_8),
                    stderrBuf.toString(StandardCharsets.UTF_8)
            );
        }
    }

    private static Thread gobble(InputStream in, ByteArrayOutputStream out, int maxBytes) {
        Thread t = new Thread(() -> {
            byte[] buf = new byte[4096];
            int total = 0;
            try (InputStream s = in) {
                int r;
                while ((r = s.read(buf)) != -1) {
                    int rem = maxBytes - total;
                    if (rem > 0) {
                        int n = Math.min(r, rem);
                        out.write(buf, 0, n);
                        total += n;
                    }
                }
            } catch (IOException ignored) {
            }
        }, "CodingC-StreamGobbler");
        t.setDaemon(true);
        t.start();
        return t;
    }

    private static void killProcessTree(Process process) {
        try {
            process.toHandle().descendants().forEach(ProcessHandle::destroyForcibly);
        } catch (Exception ignored) {
        }
        process.destroyForcibly();
    }
}
