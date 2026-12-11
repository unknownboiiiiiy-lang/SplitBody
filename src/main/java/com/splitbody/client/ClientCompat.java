package com.splitbody.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.phys.Vec2;

import java.util.ArrayList;
import java.util.List;

/**
 * Every client-side call that touches a vanilla API whose name or signature has been changing
 * between Minecraft versions lives here. Client classes are only ever loaded on the client.
 */
public final class ClientCompat {

    private ClientCompat() {
    }

    // ------------------------------------------------------------------ keyboard input

    /** Vanilla's per-key booleans -> one forward/strafe pair (strafe > 0 = left). */
    public static SplitClient.Raw read(Input in) {
        float forward = (in.forward() ? 1f : 0f) - (in.backward() ? 1f : 0f);
        float strafe = (in.left() ? 1f : 0f) - (in.right() ? 1f : 0f);
        return new SplitClient.Raw(forward, strafe, in.jump(), in.shift(), in.sprint());
    }

    public static Input toInput(SplitClient.Raw raw) {
        return new Input(raw.forward() > 0, raw.forward() < 0, raw.strafe() > 0, raw.strafe() < 0,
                raw.jump(), raw.sneak(), raw.sprint());
    }

    public static Vec2 toMove(SplitClient.Raw raw) {
        return new Vec2(raw.strafe(), raw.forward()).normalized();
    }

    // ------------------------------------------------------------------ game state

    /** True when SplitBody may take over the controls (in a world, not paused, not Creative/Spectator). */
    public static boolean canControl() {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer p = mc.player;
        return p != null && !mc.isPaused() && !p.isCreative() && !p.isSpectator();
    }

    // ------------------------------------------------------------------ HUD

    private static final int WHITE = 0xFFFFFFFF;
    private static final int RED = 0xFFFF5555;
    private static final int GREY = 0xFFAAAAAA;

    public static void drawHud(GuiGraphicsExtractor graphics, com.splitbody.Payloads.Hud hud) {
        if (!hud.active()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        Font font = mc.font;

        List<String> lines = new ArrayList<>();
        List<Integer> colors = new ArrayList<>();
        lines.add("Your Keys → " + (hud.keysTarget().isEmpty() ? "(nobody)" : hud.keysTarget() + " (Legs)"));
        colors.add(hud.keysTarget().isEmpty() ? GREY : WHITE);
        lines.add("Your Legs ← " + (hud.legsDriver().isEmpty() ? "(nobody)" : hud.legsDriver() + " (Keys)"));
        colors.add(hud.legsDriver().isEmpty() ? GREY : WHITE);
        List<String> shared = new ArrayList<>();
        if (hud.sharedInv()) {
            shared.add("Inv");
        }
        if (hud.sharedHealth()) {
            shared.add("Health");
        }
        if (hud.sharedHunger()) {
            shared.add("Hunger");
        }
        lines.add("Shared: " + (shared.isEmpty() ? "OFF" : String.join(", ", shared)));
        colors.add(shared.isEmpty() ? GREY : WHITE);
        if (hud.soulbound()) {
            lines.add("Soulbound: ON");
            colors.add(RED);
        }
        if (hud.shuffleSeconds() >= 0) {
            int s = hud.shuffleSeconds();
            lines.add("Shuffle in: " + (s / 60) + ":" + String.format("%02d", s % 60));
            colors.add(s <= 10 ? RED : WHITE);
        }

        int width = 0;
        for (String line : lines) {
            width = Math.max(width, font.width(line));
        }
        int x = 6;
        int y = 6;
        int lineHeight = 10;
        graphics.fill(x - 4, y - 4, x + width + 4, y + lines.size() * lineHeight + 1, 0x90000000);
        for (int i = 0; i < lines.size(); i++) {
            graphics.text(font, lines.get(i), x, y + i * lineHeight, colors.get(i), true);
        }
    }
}
