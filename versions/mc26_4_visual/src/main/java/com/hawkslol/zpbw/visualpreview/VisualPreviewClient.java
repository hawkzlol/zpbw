package com.hawkslol.zpbw.visualpreview;

import com.mojang.brigadier.Command;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.fabricmc.loader.api.FabricLoader;

public final class VisualPreviewClient implements ClientModInitializer {
    private boolean openRequested;

    @Override
    public void onInitializeClient() {
        var path = FabricLoader.getInstance().getConfigDir().resolve("zpbw-visual-preview.json");
        VisualSettings settings = VisualSettings.load(path);
        LevelRenderEvents.COLLECT_SUBMITS.register(context -> TargetOverlay.submit(context, settings));
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) ->
            dispatcher.register(ClientCommands.literal("zpbwvisual").executes(context -> {
                // The chat screen closes after running a command. Open the menu after that transition.
                openRequested = true;
                return Command.SINGLE_SUCCESS;
            }))
        );
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (openRequested) {
                openRequested = false;
                if (client.level != null && client.player != null) {
                    client.gui.setScreen(new VisualSettingsScreen(settings));
                }
            }
        });
    }
}
