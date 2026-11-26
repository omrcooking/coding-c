package com.codingc.client;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Lightweight ISO C11 syntax highlighter for the in-game Coding C IDE.
 */
public final class C11SyntaxHighlighter {
    public static final int COLOR_DEFAULT = 0xFFD4D4D4;
    public static final int COLOR_KEYWORD = 0xFF569CD6;
    public static final int COLOR_C11_TYPE = 0xFF4EC9B0;
    public static final int COLOR_PREPROC = 0xFFC586C0;
    public static final int COLOR_STRING = 0xFFCE9178;
    public static final int COLOR_NUMBER = 0xFFB5CEA8;
    public static final int COLOR_COMMENT = 0xFF6A9955;

    private static final Set<String> KEYWORDS = Set.of(
            "auto", "break", "case", "const", "continue", "default", "do", "else",
            "enum", "extern", "for", "goto", "if", "inline", "register", "restrict",
            "return", "sizeof", "static", "struct", "switch", "typedef", "union",
            "volatile", "while",
            "_Alignas", "_Alignof", "_Atomic", "_Generic", "_Noreturn",
            "_Static_assert", "_Thread_local",
            "alignas", "alignof", "noreturn", "static_assert", "thread_local",
            "true", "false", "NULL"
    );

    private static final Set<String> TYPES = Set.of(
            "void", "char", "short", "int", "long", "float", "double", "signed", "unsigned",
            "_Bool", "_Complex", "_Imaginary", "bool",
            "size_t", "ssize_t", "ptrdiff_t", "intptr_t", "uintptr_t",
            "int8_t", "int16_t", "int32_t", "int64_t",
            "uint8_t", "uint16_t", "uint32_t", "uint64_t",
            "atomic_int", "atomic_bool", "atomic_long", "FILE", "va_list"
    );

    public record Span(String text, int color) {
    }

    private C11SyntaxHighlighter() {
    }

    public static List<Span> highlightLine(String line) {
        List<Span> spans = new ArrayList<>();
        if (line == null || line.isEmpty()) {
            return spans;
        }

        int n = line.length();
        int i = 0;

        // Leading whitespace + preprocessor directive
        int wsEnd = 0;
        while (wsEnd < n && (line.charAt(wsEnd) == ' ' || line.charAt(wsEnd) == '\t')) {
            wsEnd++;
        }
        if (wsEnd < n && line.charAt(wsEnd) == '#') {
            if (wsEnd > 0) {
                spans.add(new Span(line.substring(0, wsEnd), COLOR_DEFAULT));
            }
            int dirEnd = wsEnd + 1;
            while (dirEnd < n && Character.isJavaIdentifierPart(line.charAt(dirEnd))) {
                dirEnd++;
            }
            spans.add(new Span(line.substring(wsEnd, dirEnd), COLOR_PREPROC));
            i = dirEnd;
        }

        while (i < n) {
            char c = line.charAt(i);

            // Line comment //
            if (c == '/' && i + 1 < n && line.charAt(i + 1) == '/') {
                spans.add(new Span(line.substring(i), COLOR_COMMENT));
                break;
            }

            // Block comment /* ... */ on same line
            if (c == '/' && i + 1 < n && line.charAt(i + 1) == '*') {
                int end = line.indexOf("*/", i + 2);
                if (end < 0) {
                    spans.add(new Span(line.substring(i), COLOR_COMMENT));
                    break;
                }
                spans.add(new Span(line.substring(i, end + 2), COLOR_COMMENT));
                i = end + 2;
                continue;
            }

            // String or char literal
            if (c == '"' || c == '\'') {
                char quote = c;
                int j = i + 1;
                while (j < n) {
                    char cj = line.charAt(j);
                    if (cj == '\\' && j + 1 < n) {
                        j += 2;
                        continue;
                    }
                    if (cj == quote) {
                        j++;
                        break;
                    }
                    j++;
                }
                spans.add(new Span(line.substring(i, j), COLOR_STRING));
                i = j;
                continue;
            }

            // Angle-bracket header after #include
            if (c == '<' && line.trim().startsWith("#include")) {
                int end = line.indexOf('>', i + 1);
                if (end > i) {
                    spans.add(new Span(line.substring(i, end + 1), COLOR_STRING));
                    i = end + 1;
                    continue;
                }
            }

            // Numbers
            if (Character.isDigit(c)) {
                int j = i + 1;
                while (j < n) {
                    char cj = line.charAt(j);
                    if (Character.isLetterOrDigit(cj) || cj == '.' || cj == '_') {
                        j++;
                    } else {
                        break;
                    }
                }
                spans.add(new Span(line.substring(i, j), COLOR_NUMBER));
                i = j;
                continue;
            }

            // Identifiers / keywords / types
            if (Character.isLetter(c) || c == '_') {
                int j = i + 1;
                while (j < n && (Character.isLetterOrDigit(line.charAt(j)) || line.charAt(j) == '_')) {
                    j++;
                }
                String word = line.substring(i, j);
                int color = COLOR_DEFAULT;
                if (KEYWORDS.contains(word)) {
                    color = COLOR_KEYWORD;
                } else if (TYPES.contains(word)) {
                    color = COLOR_C11_TYPE;
                }
                spans.add(new Span(word, color));
                i = j;
                continue;
            }

            // Plain punctuation/whitespace batch
            int j = i + 1;
            while (j < n) {
                char cj = line.charAt(j);
                if (cj == '/' || cj == '"' || cj == '\'' || cj == '<'
                        || Character.isLetterOrDigit(cj) || cj == '_') {
                    break;
                }
                j++;
            }
            spans.add(new Span(line.substring(i, j), COLOR_DEFAULT));
            i = j;
        }

        return spans;
    }
}
