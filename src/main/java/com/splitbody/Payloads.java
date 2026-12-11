package com.splitbody;

import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** The three tiny packets SplitBody uses. */
public final class Payloads {

    private Payloads() {
    }

    /** Client -> server: what the driver's keyboard is doing right now. */
    public record Input(float forward, float strafe, boolean jump, boolean sneak, boolean sprint)
            implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<Input> TYPE = new CustomPacketPayload.Type<>(McCompat.id("input"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Input> CODEC = StreamCodec.composite(
                ByteBufCodecs.FLOAT, Input::forward,
                ByteBufCodecs.FLOAT, Input::strafe,
                ByteBufCodecs.BOOL, Input::jump,
                ByteBufCodecs.BOOL, Input::sneak,
                ByteBufCodecs.BOOL, Input::sprint,
                Input::new);

        public static final Input ZERO = new Input(0f, 0f, false, false, false);

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Server -> legs player: the driver's input, to be applied to their own movement. */
    public record Remote(float forward, float strafe, boolean jump, boolean sneak, boolean sprint)
            implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<Remote> TYPE = new CustomPacketPayload.Type<>(McCompat.id("remote"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Remote> CODEC = StreamCodec.composite(
                ByteBufCodecs.FLOAT, Remote::forward,
                ByteBufCodecs.FLOAT, Remote::strafe,
                ByteBufCodecs.BOOL, Remote::jump,
                ByteBufCodecs.BOOL, Remote::sneak,
                ByteBufCodecs.BOOL, Remote::sprint,
                Remote::new);

        public static Remote of(Input in) {
            return new Remote(in.forward(), in.strafe(), in.jump(), in.sneak(), in.sprint());
        }

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * Server -> player: everything the HUD and the input mixin need to know.
     * keysTarget / legsDriver are player names, empty when there is no such link.
     * flags is a bit set of the shared/soulbound toggles (see FLAG_*), packed into one int because
     * StreamCodec.composite only takes a handful of fields.
     * shuffleSeconds is -1 when the auto-shuffle timer is off.
     */
    public record Hud(boolean active, String keysTarget, String legsDriver, int flags, int shuffleSeconds)
            implements CustomPacketPayload {
        public static final CustomPacketPayload.Type<Hud> TYPE = new CustomPacketPayload.Type<>(McCompat.id("hud"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Hud> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, Hud::active,
                ByteBufCodecs.STRING_UTF8, Hud::keysTarget,
                ByteBufCodecs.STRING_UTF8, Hud::legsDriver,
                ByteBufCodecs.VAR_INT, Hud::flags,
                ByteBufCodecs.VAR_INT, Hud::shuffleSeconds,
                Hud::new);

        public static final int FLAG_INV = 1;
        public static final int FLAG_HEALTH = 2;
        public static final int FLAG_HUNGER = 4;
        public static final int FLAG_SOULBOUND = 8;

        public static final Hud OFF = new Hud(false, "", "", 0, -1);

        public static int flags(boolean inv, boolean health, boolean hunger, boolean soulbound) {
            return (inv ? FLAG_INV : 0) | (health ? FLAG_HEALTH : 0) | (hunger ? FLAG_HUNGER : 0)
                    | (soulbound ? FLAG_SOULBOUND : 0);
        }

        public boolean sharedInv() {
            return (flags & FLAG_INV) != 0;
        }

        public boolean sharedHealth() {
            return (flags & FLAG_HEALTH) != 0;
        }

        public boolean sharedHunger() {
            return (flags & FLAG_HUNGER) != 0;
        }

        public boolean soulbound() {
            return (flags & FLAG_SOULBOUND) != 0;
        }

        @Override
        public CustomPacketPayload.Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
