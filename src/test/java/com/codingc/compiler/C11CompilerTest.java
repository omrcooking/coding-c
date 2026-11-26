package com.codingc.compiler;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class C11CompilerTest {

    @TempDir
    static Path sharedTempDir;
    static C11CompilerService service;

    @BeforeAll
    static void setUp() {
        CodingCConfig config = new CodingCConfig();
        config.pedantic = true;
        service = new C11CompilerService(config, sharedTempDir);
    }

    @Test
    void compilesAndRunsFullIsoC11FeaturesEmbeddedInJvm() {
        String c11Program = """
                #include <stdio.h>
                #include <stdint.h>
                #include <stdbool.h>
                #include <stdalign.h>
                #include <stdatomic.h>
                #include <stdnoreturn.h>
                #include <stdlib.h>
                #include <math.h>

                _Static_assert(__STDC_VERSION__ == 201112L, "Must compile strictly as ISO C11 (201112L)");
                _Static_assert(sizeof(uint64_t) == 8, "uint64_t must be 8 bytes");

                #define type_tag(x) _Generic((x), \\
                    int: "int", \\
                    double: "double", \\
                    const char *: "cstr", \\
                    default: "other" \\
                )

                typedef struct {
                    _Alignas(16) union {
                        struct { int a; int b; };
                        int raw[2];
                    };
                } AlignedPair;

                static noreturn void finish_ok(int code) {
                    exit(code);
                }

                int main(void) {
                    AlignedPair p = { .a = 7, .b = 35 };
                    atomic_int sum = ATOMIC_VAR_INIT(0);
                    atomic_fetch_add(&sum, p.raw[0] + p.raw[1]);

                    int *arr = (int[]){ 1, 2, 3, 4 };
                    int total = 0;
                    for (int i = 0; i < 4; i++) total += arr[i];

                    printf("ver=%ld\\n", __STDC_VERSION__);
                    printf("align=%zu\\n", alignof(AlignedPair));
                    printf("generic=%s,%s\\n", type_tag(42), type_tag(2.5));
                    printf("atomic=%d\\n", atomic_load(&sum));
                    printf("compound=%d\\n", total);
                    printf("sqrt=%.2f\\n", sqrt(81.0));
                    fflush(stdout);
                    finish_ok(0);
                }
                """;

        ExecutionResult result = service.compileAndRun(c11Program, "", Map.of(), false, false);
        assertTrue(result.compiled(), "C11 compilation failed: " + result.compilerOutput() + " / " + result.errorMessage());
        assertTrue(result.executed(), "C11 execution failed: " + result.stderr() + " / " + result.errorMessage());
        assertEquals(0, result.exitCode());
        assertTrue(result.stdout().contains("ver=201112"), "Expected __STDC_VERSION__ == 201112, got: " + result.stdout());
        assertTrue(result.stdout().contains("align=16"), "Expected align=16, got: " + result.stdout());
        assertTrue(result.stdout().contains("generic=int,double"), "Expected generic=int,double, got: " + result.stdout());
        assertTrue(result.stdout().contains("atomic=42"), "Expected atomic=42, got: " + result.stdout());
        assertTrue(result.stdout().contains("compound=10"), "Expected compound=10, got: " + result.stdout());
        assertTrue(result.stdout().contains("sqrt=9.00"), "Expected sqrt=9.00, got: " + result.stdout());
    }

    @Test
    void supportsMinecraftHeaderAndStdinEmbedded() {
        String program = """
                #include <stdio.h>
                #include <minecraft.h>

                int main(void) {
                    int n = 0;
                    if (scanf("%d", &n) != 1) return 2;
                    double x, y, z;
                    mc_player_pos(&x, &y, &z);
                    printf("value=%d\\n", n * 2);
                    mc_chat("Hi %s at %.0f,%.0f,%.0f", mc_player_name(), x, y, z);
                    mc_setblock(10, 64, -5, "minecraft:diamond_block");
                    return 0;
                }
                """;

        Map<String, String> env = Map.of(
                "MC_PLAYER_NAME", "Steve",
                "MC_PLAYER_X", "12.0",
                "MC_PLAYER_Y", "64.0",
                "MC_PLAYER_Z", "-8.0",
                "MC_WORLD_TIME", "1200"
        );

        ExecutionResult result = service.compileAndRun(program, "21\n", env, false, false);
        assertTrue(result.compiled(), "Failed to compile <minecraft.h> program: " + result.compilerOutput() + " / " + result.errorMessage());
        assertTrue(result.executed(), "Failed to run: " + result.stderr() + " / " + result.errorMessage());
        assertEquals(0, result.exitCode());
        assertEquals("value=42", result.stdout().trim());
        assertEquals(2, result.mcActions().size());
        assertEquals("CHAT", result.mcActions().get(0).type());
        assertEquals("Hi Steve at 12,64,-8", result.mcActions().get(0).payload());
        assertEquals("SETBLOCK", result.mcActions().get(1).type());
        assertEquals("10 64 -5 minecraft:diamond_block", result.mcActions().get(1).payload());
    }

    @Test
    void autoWrapsInlineSnippetsAndParsesDiagnostics() {
        ExecutionResult ok = service.compileAndRun("printf(\"sum=%d\", 19 + 23)", "", Map.of(), false, true);
        assertTrue(ok.compiled(), ok.compilerOutput() + " / " + ok.errorMessage());
        assertEquals("sum=42", ok.stdout().trim());

        ExecutionResult bad = service.compileAndRun("int main(void) { int x = ; return 0; }", "", Map.of(), true, false);
        assertFalse(bad.compiled());
        assertFalse(bad.diagnostics().isEmpty(), "Expected parsed diagnostics from: " + bad.compilerOutput());
    }

    @Test
    void enforcesTimeoutOnInfiniteLoopInWasmSandbox() {
        long prevTimeout = service.getConfig().runTimeoutMs;
        service.getConfig().runTimeoutMs = 600L;
        try {
            ExecutionResult res = service.compileAndRun("int main(void) { volatile int i = 0; while (1) { i++; } return 0; }", "", Map.of(), false, false);
            assertTrue(res.compiled(), res.compilerOutput() + " / " + res.errorMessage());
            assertTrue(res.timedOut(), "Expected infinite loop to time out");
            assertFalse(res.executed());
        } finally {
            service.getConfig().runTimeoutMs = prevTimeout;
        }
    }
}
