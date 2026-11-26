package com.codingc.client;

import com.codingc.compiler.C11CompilerService;
import com.codingc.compiler.CodingCConfig;
import com.codingc.compiler.ProgramStorage;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;

public final class CodingCClientMod implements ClientModInitializer {
    public static final String MOD_ID = "coding_c";
    public static final Logger LOGGER = LoggerFactory.getLogger("Coding C");

    private static final KeyMapping.Category CATEGORY =
            KeyMapping.Category.register(Identifier.fromNamespaceAndPath(MOD_ID, "category"));

    private static KeyMapping openIdeKey;
    private static C11CompilerService compilerService;
    private static ProgramStorage programStorage;

    public static C11CompilerService getCompilerService() {
        return compilerService;
    }

    public static ProgramStorage getProgramStorage() {
        return programStorage;
    }

    @Override
    public void onInitializeClient() {
        Path configDir = FabricLoader.getInstance().getConfigDir();
        Path gameDir = FabricLoader.getInstance().getGameDir();
        Path workDir = gameDir.resolve("coding_c");

        CodingCConfig config = CodingCConfig.load(configDir.resolve("coding_c.json"));
        compilerService = new C11CompilerService(config, workDir);
        programStorage = new ProgramStorage(workDir);

        // Extract & precompile embedded LLVM 19 WASI toolchain asynchronously
        compilerService.warmupAsync();

        openIdeKey = KeyMappingHelper.registerKeyMapping(new KeyMapping(
                "key.coding_c.open_ide",
                InputConstants.Type.KEYBOARD,
                InputConstants.KEY_K,
                CATEGORY
        ));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openIdeKey.consumeClick()) {
                if (client.player != null && client.gui.screen() == null) {
                    client.gui.setScreen(new CodingCIdeScreen(compilerService, programStorage));
                }
            }
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                CodingCClientCommands.register(dispatcher, compilerService, programStorage)
        );

        LOGGER.info("Coding C (client-side) initialized with {}", compilerService.getCompilerDescription());
    }
}
