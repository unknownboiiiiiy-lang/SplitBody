package com.splitbody.client;

import com.splitbody.Payloads;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

/**
 * Client-side state: what the server told us about our links, the keyboard input of whoever drives
 * our legs, and the logic that decides what our own KeyboardInput should look like each tick.
 */
public final class SplitClient {

    /** Movement input in a version-independent shape. strafe > 0 means "left". */
    public record Raw(float forward, float strafe, boolean jump, boolean sneak, boolean sprint) {
        public static final Raw ZERO = new Raw(0f, 0f, false, false, false);
    }

    /** Remote input older than this (ticks) is ignored - the driver stopped sending (heartbeat is 10). */
    private static final int REMOTE_TIMEOUT = 40;
    private static final int HEARTBEAT = 10;

    private static volatile Payloads.Hud hud = Payloads.Hud.OFF;
    private static volatile Raw remote = Raw.ZERO;
    private static volatile long remoteAt = Long.MIN_VALUE / 2;
    private static volatile Raw override;

    private static long ticks;
    private static Payloads.Input lastSent;
    private static long lastSentAt;

    private SplitClient() {
    }

    public static Payloads.Hud hud() {
        return hud;
    }

    public static void onHud(Payloads.Hud h) {
        hud = h;
        lastSent = null; // links may have changed: send our keys again right away
        if (!h.active()) {
            remote = Raw.ZERO;
            override = null;
        }
    }

    public static void onRemote(Payloads.Remote r) {
        remote = new Raw(r.forward(), r.strafe(), r.jump(), r.sneak(), r.sprint());
        remoteAt = ticks;
    }

    public static void reset() {
        hud = Payloads.Hud.OFF;
        remote = Raw.ZERO;
        override = null;
        lastSent = null;
    }

    /** The input we replaced this tick (null = normal controls). The move-vector mixin reads this. */
    public static Raw currentOverride() {
        return override;
    }

    /**
     * Called at the end of every KeyboardInput.tick with what the local keyboard is doing.
     * @return the input to use instead, or null to leave the controls alone
     */
    public static Raw process(Raw local) {
        ticks++;
        override = null;
        Payloads.Hud h = hud;
        if (!h.active() || !ClientCompat.canControl()) {
            lastSent = null; // unlinked / paused / Creative / Spectator: normal local controls
            return null;
        }
        boolean drives = !h.keysTarget().isEmpty();
        boolean driven = !h.legsDriver().isEmpty();
        if (drives) {
            send(local);
        }
        Raw out = null;
        if (driven) {
            out = ticks - remoteAt <= REMOTE_TIMEOUT ? remote : Raw.ZERO;
        } else if (drives) {
            out = Raw.ZERO; // my keys drive someone else; nobody drives my legs, so they stay still
        }
        override = out;
        return out;
    }

    private static void send(Raw local) {
        Payloads.Input in = new Payloads.Input(local.forward(), local.strafe(), local.jump(), local.sneak(), local.sprint());
        if (!in.equals(lastSent) || ticks - lastSentAt >= HEARTBEAT) {
            ClientPlayNetworking.send(in);
            lastSent = in;
            lastSentAt = ticks;
        }
    }
}
