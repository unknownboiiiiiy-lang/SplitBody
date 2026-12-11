package com.splitbody;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Common entrypoint: packets, commands and the server-side link logic. */
public class SplitBodyMod implements ModInitializer {

    public static final Logger LOGGER = LoggerFactory.getLogger("splitbody");

    private final SplitManager manager = new SplitManager();

    @Override
    public void onInitialize() {
        // ---- packets (registered on both sides so client and server agree on the codecs)
        PayloadTypeRegistry.serverboundPlay().register(Payloads.Input.TYPE, Payloads.Input.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.Remote.TYPE, Payloads.Remote.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(Payloads.Hud.TYPE, Payloads.Hud.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(Payloads.Input.TYPE,
                (payload, context) -> manager.onInput(context.player(), payload));

        // ---- lifecycle
        ServerLifecycleEvents.SERVER_STARTED.register(manager::setServer);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> manager.shutdown());
        ServerTickEvents.END_SERVER_TICK.register(manager::onServerTick);

        // ---- players
        ServerPlayerEvents.JOIN.register(manager::onJoin);
        ServerPlayerEvents.LEAVE.register(manager::onLeave);

        // ---- Soulbound Deaths
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) {
                manager.onDeath(player, source);
            }
        });

        // ---- commands
        CommandRegistrationCallback.EVENT.register((dispatcher, registryAccess, environment) ->
                SplitCommands.register(dispatcher, manager));

        LOGGER.info("SplitBody loaded. Everyone needs the mod. Use /splitbody start to begin.");
    }
}
