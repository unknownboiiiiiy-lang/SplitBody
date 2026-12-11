package com.splitbody.client;

import com.splitbody.McCompat;
import com.splitbody.Payloads;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** Client entrypoint: packet receivers and the HUD overlay. The input hook lives in the mixins. */
public class SplitBodyClient implements ClientModInitializer {

    @Override
    public void onInitializeClient() {
        ClientPlayNetworking.registerGlobalReceiver(Payloads.Hud.TYPE,
                (payload, context) -> SplitClient.onHud(payload));
        ClientPlayNetworking.registerGlobalReceiver(Payloads.Remote.TYPE,
                (payload, context) -> SplitClient.onRemote(payload));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> SplitClient.reset());

        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, McCompat.id("hud"), SplitBodyClient::renderHud);
    }

    private static void renderHud(GuiGraphicsExtractor graphics, DeltaTracker tickCounter) {
        ClientCompat.drawHud(graphics, SplitClient.hud());
    }
}
