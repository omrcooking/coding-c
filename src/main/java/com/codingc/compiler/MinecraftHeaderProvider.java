package com.codingc.compiler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Generates the built-in ISO C11 compatible <minecraft.h> header so C programs
 * inside Minecraft can communicate cleanly with the game without custom linker flags.
 */
public final class MinecraftHeaderProvider {
    public static final String API_MARKER = "\u001E__MC_API__|";

    private static final String MINECRAFT_H = """
            #ifndef CODING_C_MINECRAFT_H
            #define CODING_C_MINECRAFT_H

            #include <stdarg.h>
            #include <stdbool.h>
            #include <stdint.h>
            #include <stdio.h>
            #include <stdlib.h>
            #include <string.h>

            #ifdef __cplusplus
            extern "C" {
            #endif

            static inline void mc__emit_raw(const char *op, const char *payload) {
                fputs("\\x1E__MC_API__|", stdout);
                fputs(op, stdout);
                fputc('|', stdout);
                if (payload != NULL) {
                    for (const char *p = payload; *p != '\\0'; ++p) {
                        if (*p == '\\n' || *p == '\\r') {
                            fputc(' ', stdout);
                        } else {
                            fputc(*p, stdout);
                        }
                    }
                }
                fputc('\\n', stdout);
                fflush(stdout);
            }

            static inline void mc_chat(const char *fmt, ...) {
                char buf[2048];
                va_list args;
                va_start(args, fmt);
                vsnprintf(buf, sizeof(buf), fmt, args);
                va_end(args);
                mc__emit_raw("CHAT", buf);
            }

            static inline void mc_actionbar(const char *fmt, ...) {
                char buf[512];
                va_list args;
                va_start(args, fmt);
                vsnprintf(buf, sizeof(buf), fmt, args);
                va_end(args);
                mc__emit_raw("ACTIONBAR", buf);
            }

            static inline void mc_title(const char *title, const char *subtitle) {
                char buf[1024];
                snprintf(buf, sizeof(buf), "%s\\t%s",
                         title != NULL ? title : "",
                         subtitle != NULL ? subtitle : "");
                mc__emit_raw("TITLE", buf);
            }

            static inline void mc_setblock(int x, int y, int z, const char *block_id) {
                char buf[512];
                snprintf(buf, sizeof(buf), "%d %d %d %s", x, y, z,
                         block_id != NULL ? block_id : "minecraft:stone");
                mc__emit_raw("SETBLOCK", buf);
            }

            static inline void mc_cmd(const char *fmt, ...) {
                char buf[1024];
                va_list args;
                va_start(args, fmt);
                vsnprintf(buf, sizeof(buf), fmt, args);
                va_end(args);
                mc__emit_raw("CMD", buf);
            }

            static inline bool mc_player_pos(double *x, double *y, double *z) {
                const char *sx = getenv("MC_PLAYER_X");
                const char *sy = getenv("MC_PLAYER_Y");
                const char *sz = getenv("MC_PLAYER_Z");
                if (sx == NULL || sy == NULL || sz == NULL) {
                    if (x != NULL) *x = 0.0;
                    if (y != NULL) *y = 0.0;
                    if (z != NULL) *z = 0.0;
                    return false;
                }
                if (x != NULL) *x = strtod(sx, NULL);
                if (y != NULL) *y = strtod(sy, NULL);
                if (z != NULL) *z = strtod(sz, NULL);
                return true;
            }

            static inline const char *mc_player_name(void) {
                const char *name = getenv("MC_PLAYER_NAME");
                return name != NULL ? name : "Player";
            }

            static inline int64_t mc_world_time(void) {
                const char *t = getenv("MC_WORLD_TIME");
                return t != NULL ? (int64_t)strtoll(t, NULL, 10) : 0;
            }

            #ifdef __cplusplus
            }
            #endif

            #endif /* CODING_C_MINECRAFT_H */
            """;

    private MinecraftHeaderProvider() {
    }

    public static Path ensureHeader(Path includeDir) throws IOException {
        Files.createDirectories(includeDir);
        Path headerPath = includeDir.resolve("minecraft.h");
        if (!Files.exists(headerPath) || !Files.readString(headerPath, StandardCharsets.UTF_8).equals(MINECRAFT_H)) {
            Files.writeString(headerPath, MINECRAFT_H, StandardCharsets.UTF_8);
        }
        return headerPath;
    }
}
