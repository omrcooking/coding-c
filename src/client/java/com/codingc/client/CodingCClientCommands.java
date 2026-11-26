package com.codingc.client;

import com.codingc.compiler.C11CompilerService;
import com.codingc.compiler.ProgramStorage;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

public final class CodingCClientCommands {
    private CodingCClientCommands() {
    }

    public static void register(
            CommandDispatcher<FabricClientCommandSource> dispatcher,
            C11CompilerService compiler,
            ProgramStorage storage
    ) {
        SuggestionProvider<FabricClientCommandSource> fileSuggestions = (ctx, builder) -> {
            for (String f : storage.listFiles()) {
                builder.suggest(f);
            }
            return builder.buildFuture();
        };

        dispatcher.register(ClientCommands.literal("c")
                .executes(ctx -> sendHelp(ctx.getSource()))
                .then(ClientCommands.literal("help").executes(ctx -> sendHelp(ctx.getSource())))
                .then(ClientCommands.literal("info").executes(ctx -> sendInfo(ctx.getSource(), compiler, storage)))
                .then(ClientCommands.literal("ide").executes(ctx -> {
                    Minecraft client = ctx.getSource().getClient();
                    client.execute(() -> client.gui.setScreen(new CodingCIdeScreen(compiler, storage)));
                    return 1;
                }))
                .then(ClientCommands.literal("run")
                        .then(ClientCommands.argument("code", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    String code = StringArgumentType.getString(ctx, "code");
                                    runAsync(ctx.getSource(), compiler, code, "", false, true);
                                    return 1;
                                })))
                .then(ClientCommands.literal("check")
                        .then(ClientCommands.argument("code", StringArgumentType.greedyString())
                                .executes(ctx -> {
                                    String code = StringArgumentType.getString(ctx, "code");
                                    runAsync(ctx.getSource(), compiler, code, "", true, true);
                                    return 1;
                                })))
                .then(ClientCommands.literal("file")
                        .then(ClientCommands.literal("list").executes(ctx -> {
                            List<String> files = storage.listFiles();
                            if (files.isEmpty()) {
                                ctx.getSource().sendFeedback(Component.literal("[Coding C] No .c files saved yet.")
                                        .withStyle(ChatFormatting.GRAY));
                            } else {
                                ctx.getSource().sendFeedback(Component.literal("[Coding C] Files: ")
                                        .withStyle(ChatFormatting.AQUA)
                                        .append(Component.literal(String.join(", ", files))
                                                .withStyle(ChatFormatting.WHITE)));
                            }
                            return files.size();
                        }))
                        .then(ClientCommands.literal("read")
                                .then(ClientCommands.argument("name", StringArgumentType.word())
                                        .suggests(fileSuggestions)
                                        .executes(ctx -> {
                                            String name = StringArgumentType.getString(ctx, "name");
                                            try {
                                                String content = storage.readFile(name);
                                                ctx.getSource().sendFeedback(Component.literal("=== " + name + " ===\n")
                                                        .withStyle(ChatFormatting.AQUA)
                                                        .append(Component.literal(content).withStyle(ChatFormatting.WHITE)));
                                                return 1;
                                            } catch (Exception e) {
                                                ctx.getSource().sendError(Component.literal("[Coding C] " + e.getMessage()));
                                                return 0;
                                            }
                                        })))
                        .then(ClientCommands.literal("create")
                                .then(ClientCommands.argument("name", StringArgumentType.word())
                                        .then(ClientCommands.argument("code", StringArgumentType.greedyString())
                                                .executes(ctx -> {
                                                    String name = StringArgumentType.getString(ctx, "name");
                                                    String code = StringArgumentType.getString(ctx, "code");
                                                    try {
                                                        String saved = storage.saveFile(name, code);
                                                        ctx.getSource().sendFeedback(Component.literal("[Coding C] Saved ")
                                                                .withStyle(ChatFormatting.GREEN)
                                                                .append(Component.literal(saved).withStyle(ChatFormatting.WHITE)));
                                                        return 1;
                                                    } catch (Exception e) {
                                                        ctx.getSource().sendError(Component.literal("[Coding C] " + e.getMessage()));
                                                        return 0;
                                                    }
                                                }))))
                        .then(ClientCommands.literal("delete")
                                .then(ClientCommands.argument("name", StringArgumentType.word())
                                        .suggests(fileSuggestions)
                                        .executes(ctx -> {
                                            String name = StringArgumentType.getString(ctx, "name");
                                            try {
                                                if (storage.deleteFile(name)) {
                                                    ctx.getSource().sendFeedback(Component.literal("[Coding C] Deleted " + name)
                                                            .withStyle(ChatFormatting.YELLOW));
                                                    return 1;
                                                }
                                                ctx.getSource().sendError(Component.literal("[Coding C] File not found: " + name));
                                                return 0;
                                            } catch (Exception e) {
                                                ctx.getSource().sendError(Component.literal("[Coding C] " + e.getMessage()));
                                                return 0;
                                            }
                                        })))
                        .then(ClientCommands.literal("run")
                                .then(ClientCommands.argument("name", StringArgumentType.word())
                                        .suggests(fileSuggestions)
                                        .executes(ctx -> runFile(ctx.getSource(), compiler, storage,
                                                StringArgumentType.getString(ctx, "name"), ""))
                                        .then(ClientCommands.argument("stdin", StringArgumentType.greedyString())
                                                .executes(ctx -> runFile(ctx.getSource(), compiler, storage,
                                                        StringArgumentType.getString(ctx, "name"),
                                                        StringArgumentType.getString(ctx, "stdin"))))))
                )
        );
    }

    private static int runFile(
            FabricClientCommandSource source,
            C11CompilerService compiler,
            ProgramStorage storage,
            String name,
            String stdin
    ) {
        try {
            String code = storage.readFile(name);
            runAsync(source, compiler, code, stdin, false, false);
            return 1;
        } catch (Exception e) {
            source.sendError(Component.literal("[Coding C] " + e.getMessage()));
            return 0;
        }
    }

    private static void runAsync(
            FabricClientCommandSource source,
            C11CompilerService compiler,
            String code,
            String stdin,
            boolean compileOnly,
            boolean autoWrap
    ) {
        Minecraft client = source.getClient();
        Map<String, String> env = ClientActionExecutor.buildEnvironment(client);

        source.sendFeedback(Component.literal("[Coding C] Compiling ISO C11...")
                .withStyle(ChatFormatting.GRAY));

        CompletableFuture.supplyAsync(() -> compiler.compileAndRun(code, stdin, env, compileOnly, autoWrap))
                .thenAccept(result -> client.execute(() -> {
                    if (!result.compiled()) {
                        source.sendError(Component.literal("[Coding C] Compilation failed (" + result.compileTimeMs() + " ms):"));
                        if (!result.compilerOutput().isBlank()) {
                            source.sendError(Component.literal(truncate(result.compilerOutput(), 1200)));
                        } else if (!result.errorMessage().isBlank()) {
                            source.sendError(Component.literal(result.errorMessage()));
                        }
                        return;
                    }

                    if (compileOnly) {
                        source.sendFeedback(Component.literal("[Coding C] ISO C11 syntax OK! (" + result.compileTimeMs() + " ms)")
                                .withStyle(ChatFormatting.GREEN));
                        return;
                    }

                    ClientActionExecutor.executeActions(client, compiler.getConfig(), result.mcActions());

                    if (result.timedOut()) {
                        source.sendError(Component.literal("[Coding C] " + result.errorMessage()));
                    } else {
                        String summary = String.format("[Coding C] Exit %d (compile %dms, run %dms)",
                                result.exitCode(), result.compileTimeMs(), result.runTimeMs());
                        source.sendFeedback(Component.literal(summary)
                                .withStyle(result.exitCode() == 0 ? ChatFormatting.GREEN : ChatFormatting.YELLOW));
                    }

                    if (!result.stdout().isBlank()) {
                        source.sendFeedback(Component.literal(truncate(result.stdout(), 1500))
                                .withStyle(ChatFormatting.WHITE));
                    }
                    if (!result.stderr().isBlank()) {
                        source.sendError(Component.literal("stderr: " + truncate(result.stderr(), 800)));
                    }
                }));
    }

    private static int sendInfo(FabricClientCommandSource source, C11CompilerService compiler, ProgramStorage storage) {
        source.sendFeedback(Component.literal("=== Coding C (Client-Side • Minecraft 26.3 Fabric) ===\n")
                .withStyle(ChatFormatting.AQUA)
                .append(Component.literal("Compiler: " + compiler.getCompilerDescription() + "\n").withStyle(ChatFormatting.GREEN))
                .append(Component.literal("Standard: ISO/IEC 9899:2011 (C11, zero external install)\n").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("Scripts: " + storage.getScriptsDir().toAbsolutePath() + "\n").withStyle(ChatFormatting.GRAY))
                .append(Component.literal("Saved files: " + storage.listFiles().size()).withStyle(ChatFormatting.WHITE)));
        return 1;
    }

    private static int sendHelp(FabricClientCommandSource source) {
        source.sendFeedback(Component.literal("=== Coding C Commands (Client-Side) ===\n")
                .withStyle(ChatFormatting.AQUA)
                .append(Component.literal("/c ide").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(" - Open the in-game C11 IDE (or press K)\n").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("/c run <code>").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(" - Compile & run C11 code or snippet\n").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("/c check <code>").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(" - Check ISO C11 syntax\n").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("/c file <list|read|create|delete|run>").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(" - Manage & run local .c files\n").withStyle(ChatFormatting.WHITE))
                .append(Component.literal("/c info").withStyle(ChatFormatting.YELLOW))
                .append(Component.literal(" - Show embedded C11 compiler info").withStyle(ChatFormatting.WHITE)));
        return 1;
    }

    private static String truncate(String s, int max) {
        if (s.length() <= max) return s;
        return s.substring(0, max) + "\n... (truncated)";
    }
}
