package com.splitbody;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.Prediction;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * Every call that touches a vanilla API whose name or signature has been changing between
 * Minecraft versions lives here (server side). If the build breaks after a Minecraft update,
 * the fix is almost always in this file or in client/ClientCompat.java.
 */
public final class McCompat {

    private McCompat() {
    }

    public static Identifier id(String path) {
        return Identifier.fromNamespaceAndPath("splitbody", path);
    }

    // ------------------------------------------------------------------ players

    public static List<ServerPlayer> players(MinecraftServer server) {
        return server.getPlayerList().getPlayers();
    }

    public static String name(ServerPlayer p) {
        return p.getName().getString();
    }

    /** Survival/Adventure players that are still connected. */
    public static boolean isEligible(ServerPlayer p) {
        return !p.isSpectator() && !p.isCreative() && !p.isRemoved();
    }

    // ------------------------------------------------------------------ messages

    public static void title(ServerPlayer p, Component title, Component subtitle, int fadeIn, int stay, int fadeOut) {
        p.connection.send(new ClientboundSetTitlesAnimationPacket(fadeIn, stay, fadeOut));
        p.connection.send(new ClientboundSetSubtitleTextPacket(subtitle));
        p.connection.send(new ClientboundSetTitleTextPacket(title));
    }

    public static void actionBar(ServerPlayer p, Component text) {
        p.sendSystemMessage(text, true);
    }

    // ------------------------------------------------------------------ sounds (heard only by that player)

    public static void sound(ServerPlayer p, SoundEvent event, float volume, float pitch) {
        sound(p, Holder.direct(event), volume, pitch);
    }

    public static void sound(ServerPlayer p, Holder<SoundEvent> event, float volume, float pitch) {
        p.connection.send(new ClientboundSoundPacket(event, SoundSource.MASTER,
                p.getX(), p.getY(), p.getZ(), volume, pitch, p.getRandom().nextLong()));
    }

    // ------------------------------------------------------------------ networking

    /** Sends a payload only to players whose client actually has this mod. */
    public static void send(ServerPlayer p, CustomPacketPayload payload) {
        if (ServerPlayNetworking.canSend(p, payload.type())) {
            ServerPlayNetworking.send(p, payload);
        }
    }

    public static boolean hasMod(ServerPlayer p) {
        return ServerPlayNetworking.canSend(p, Payloads.Hud.TYPE);
    }

    // ------------------------------------------------------------------ inventory (shared inventory)

    /** Main inventory + hotbar + armor + offhand. */
    public static int invSize(ServerPlayer p) {
        return p.getInventory().getContainerSize();
    }

    public static int invMainSize() {
        return 36;
    }

    public static ItemStack invGet(ServerPlayer p, int slot) {
        return p.getInventory().getItem(slot);
    }

    public static void invSet(ServerPlayer p, int slot, ItemStack stack) {
        p.getInventory().setItem(slot, stack);
    }

    public static boolean sameStack(ItemStack a, ItemStack b) {
        return ItemStack.matches(a, b);
    }

    public static boolean sameItem(ItemStack a, ItemStack b) {
        return ItemStack.isSameItemSameComponents(a, b);
    }

    public static ItemStack withCount(ItemStack stack, int count) {
        return count <= 0 ? ItemStack.EMPTY : stack.copyWithCount(count);
    }

    public static void dropAt(ServerPlayer p, ItemStack stack) {
        if (!stack.isEmpty()) {
            p.drop(stack, false, Prediction.SERVER_ONLY);
        }
    }

    // ------------------------------------------------------------------ health / hunger / death

    public static boolean isDying(ServerPlayer p) {
        return p.isDeadOrDying();
    }

    public static int entityId(ServerPlayer p) {
        return p.getId();
    }

    public static float health(ServerPlayer p) {
        return p.getHealth();
    }

    public static float maxHealth(ServerPlayer p) {
        return p.getMaxHealth();
    }

    public static void setHealth(ServerPlayer p, float health) {
        p.setHealth(health);
    }

    public static int food(ServerPlayer p) {
        return p.getFoodData().getFoodLevel();
    }

    public static float saturation(ServerPlayer p) {
        return p.getFoodData().getSaturationLevel();
    }

    public static void setFood(ServerPlayer p, int food, float saturation) {
        p.getFoodData().setFoodLevel(food);
        p.getFoodData().setSaturation(saturation);
    }

    /** A real death (not a status effect): in 26.3 Entity.kill takes the ServerLevel. */
    public static void kill(ServerPlayer p) {
        p.kill((ServerLevel) p.level());
    }

    public static void broadcast(MinecraftServer server, Component text) {
        server.getPlayerList().broadcastSystemMessage(text, false);
    }

    // ------------------------------------------------------------------ permissions

    public static boolean hasGamemasterPermission(CommandSourceStack source) {
        return source.permissions().hasPermission(Permissions.COMMANDS_GAMEMASTER);
    }
}
