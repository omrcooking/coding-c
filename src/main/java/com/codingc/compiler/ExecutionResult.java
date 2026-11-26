package com.codingc.compiler;

import java.util.List;

public record ExecutionResult(
        boolean compiled,
        boolean executed,
        boolean timedOut,
        int exitCode,
        long compileTimeMs,
        long runTimeMs,
        String compilerUsed,
        String stdout,
        String stderr,
        String compilerOutput,
        List<CompileDiagnostic> diagnostics,
        List<MinecraftAction> mcActions,
        String errorMessage
) {
    public record CompileDiagnostic(Severity severity, int line, int column, String message) {
        public enum Severity {
            ERROR,
            WARNING,
            NOTE
        }
    }

    public record MinecraftAction(String type, String payload) {
    }

    public static ExecutionResult failure(String errorMessage) {
        return new ExecutionResult(
                false, false, false, -1, 0L, 0L,
                "none", "", "", "",
                List.of(), List.of(), errorMessage
        );
    }
}
