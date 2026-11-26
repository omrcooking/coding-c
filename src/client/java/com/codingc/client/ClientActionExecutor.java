package com.codingc.client;

import com.codingc.compiler.CodingCConfig;
import com.codingc.compiler.ExecutionResult;
import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class ClientActionExecutor {
    private ClientActionExecutor() {
    }

    public static Map<String, String> buildEnvironment(Minecraft client) {
        Map<String, String> env = new HashMap<>();
        LocalPlayer player = client.player;
        if (player != null) {
            env.put("MC_PLAYER_NAME", player.getName().getString());
            env.put("MC_PLAYER_X", String.format(Locale.ROOT, "%.3f", player.getX()));
            env.put("MC_PLAYER_Y", String.format(Locale.ROOT, "%.3f", player.getY()));
            env.put("MC_PLAYER_Z", String.format(Locale.ROOT, "%.3f", player.getZ()));
        } else {
            env.put("MC_PLAYER_NAME", "Player");
            env.put("MC_PLAYER_X", "0.0");
            env.put("MC_PLAYER_Y", "64.0");
            env.put("MC_PLAYER_Z", "0.0");
        }
        if (client.level != null) {
            env.put("MC_WORLD_TIME", Long.toString(client.level.getGameTime()));
        }
        return env;
    }

    public static void executeActions(
            Minecraft client,
            CodingCConfig config,
            List<ExecutionResult.MinecraftAction> actions
    ) {
        if (actions == null || actions.isEmpty()) return;
        LocalPlayer player = client.player;
        if (player == null) return;

        for (ExecutionResult.MinecraftAction action : actions) {
            switch (action.type()) {
                case "CHAT" -> player.sendSystemMessage(
                        Component.literal("[Coding C] ")
                                .withStyle(ChatFormatting.AQUA)
                                .append(Component.literal(action.payload()).withStyle(ChatFormatting.WHITE))
                );
                case "ACTIONBAR" -> player.sendOverlayMessage(
                        Component.literal(action.payload()).withStyle(ChatFormatting.GREEN)
                );
                case "TITLE" -> {
                    String[] parts = action.payload().split("\t", 2);
                    String title = parts.length > 0 ? parts[0] : "";
                    String subtitle = parts.length > 1 ? parts[1] : "";
                    String combined = subtitle.isEmpty() ? title : (title + " — " + subtitle);
                    player.sendOverlayMessage(Component.literal(combined).withStyle(ChatFormatting.GOLD));
                    player.sendSystemMessage(Component.literal("[Coding C] " + combined).withStyle(ChatFormatting.GOLD));
                }
                case "SETBLOCK" -> {
                    if (config.allowWorldCommands && player.connection != null) {
                        player.connection.sendCommand("setblock " + action.payload());
                    }
                }
                case "CMD" -> {
                    if (config.allowWorldCommands && player.connection != null) {
                        String cmd = action.payload().startsWith("/")
                                ? action.payload().substring(1)
                                : action.payload();
                        player.connection.sendCommand(cmd);
                    }
                }
                default -> {
                }
            }
        }
    }
}
