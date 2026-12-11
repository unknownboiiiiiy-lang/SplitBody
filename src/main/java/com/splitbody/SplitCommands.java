package com.splitbody;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** /splitbody start | stop | shuffle | mode <ring|pairs> | link <driver> <legs> | timer <time|off> | sharedinv <on|off> | status */
public final class SplitCommands {

    private SplitCommands() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher, SplitManager manager) {
        dispatcher.register(Commands.literal("splitbody")
                .requires(source -> allowed(source, manager))
                .executes(ctx -> {
                    info(ctx, "Usage: /splitbody <start|stop|shuffle|mode <ring|pairs>|link <driver> <legs>|timer <time|off>|sharedinv|sharedhealth|sharedhunger|soulbound <on|off>|status>");
                    return 1;
                })
                .then(Commands.literal("start").executes(ctx -> {
                    if (!manager.start()) {
                        return fail(ctx, "Already running.");
                    }
                    ok(ctx, "SplitBody started (" + manager.mode().id() + " mode, shared inventory "
                            + (manager.sharedInv() ? "ON" : "OFF") + ").");
                    return 1;
                }))
                .then(Commands.literal("stop").executes(ctx -> {
                    if (!manager.stop()) {
                        return fail(ctx, "Not running.");
                    }
                    ok(ctx, "SplitBody stopped. Everyone has normal controls again.");
                    return 1;
                }))
                .then(Commands.literal("shuffle").executes(ctx -> {
                    if (!manager.shuffle()) {
                        return fail(ctx, "Not running. Use /splitbody start first.");
                    }
                    ok(ctx, "Links shuffled.");
                    return 1;
                }))
                .then(Commands.literal("mode")
                        .then(Commands.literal("ring").executes(ctx -> mode(ctx, manager, SplitManager.Mode.RING)))
                        .then(Commands.literal("pairs").executes(ctx -> mode(ctx, manager, SplitManager.Mode.PAIRS))))
                .then(Commands.literal("link")
                        .then(Commands.argument("driver", EntityArgument.player())
                                .then(Commands.argument("legs", EntityArgument.player())
                                        .executes(ctx -> {
                                            ServerPlayer driver = EntityArgument.getPlayer(ctx, "driver");
                                            ServerPlayer legs = EntityArgument.getPlayer(ctx, "legs");
                                            String error = manager.link(driver, legs);
                                            if (error != null) {
                                                return fail(ctx, error);
                                            }
                                            ok(ctx, McCompat.name(driver) + "'s keyboard now drives "
                                                    + McCompat.name(legs) + "'s legs.");
                                            return 1;
                                        }))))
                .then(Commands.literal("timer")
                        .executes(ctx -> {
                            info(ctx, manager.timerSeconds() > 0
                                    ? "Auto-shuffle every " + manager.timerSeconds() + "s. Use /splitbody timer off to disable."
                                    : "Auto-shuffle is off. Example: /splitbody timer 3m");
                            return 1;
                        })
                        .then(Commands.argument("time", StringArgumentType.word())
                                .suggests((ctx, builder) -> SharedSuggestionProvider.suggest(
                                        List.of("off", "60s", "180s", "3m", "2m30s"), builder))
                                .executes(ctx -> {
                                    String raw = StringArgumentType.getString(ctx, "time");
                                    if (raw.equalsIgnoreCase("off")) {
                                        manager.setTimer(0);
                                        ok(ctx, "Auto-shuffle timer turned off.");
                                        return 1;
                                    }
                                    int seconds = parseSeconds(raw);
                                    if (seconds < 15) {
                                        return fail(ctx, "Use a time of at least 15s, like 180s, 3m or 2m30s (or 'off').");
                                    }
                                    manager.setTimer(seconds);
                                    ok(ctx, "Links will shuffle every " + seconds + "s.");
                                    return 1;
                                })))
                .then(Commands.literal("sharedinv")
                        .then(Commands.literal("on").executes(ctx -> sharedInv(ctx, manager, true)))
                        .then(Commands.literal("off").executes(ctx -> sharedInv(ctx, manager, false))))
                .then(Commands.literal("sharedhealth")
                        .then(Commands.literal("on").executes(ctx -> toggle(ctx, "Shared health", true, manager::setSharedHealth)))
                        .then(Commands.literal("off").executes(ctx -> toggle(ctx, "Shared health", false, manager::setSharedHealth))))
                .then(Commands.literal("sharedhunger")
                        .then(Commands.literal("on").executes(ctx -> toggle(ctx, "Shared hunger", true, manager::setSharedHunger)))
                        .then(Commands.literal("off").executes(ctx -> toggle(ctx, "Shared hunger", false, manager::setSharedHunger))))
                .then(Commands.literal("soulbound")
                        .then(Commands.literal("on").executes(ctx -> toggle(ctx, "Soulbound Deaths", true, manager::setSoulbound)))
                        .then(Commands.literal("off").executes(ctx -> toggle(ctx, "Soulbound Deaths", false, manager::setSoulbound))))
                .then(Commands.literal("status").executes(ctx -> {
                    for (String line : manager.statusLines()) {
                        info(ctx, line);
                    }
                    return 1;
                })));
    }

    private static int toggle(CommandContext<CommandSourceStack> ctx, String label, boolean on,
                              java.util.function.Consumer<Boolean> setter) {
        setter.accept(on);
        ok(ctx, label + " " + (on ? "ON" : "OFF") + ".");
        return 1;
    }

    private static int mode(CommandContext<CommandSourceStack> ctx, SplitManager manager, SplitManager.Mode mode) {
        manager.setMode(mode);
        ok(ctx, "Mode set to " + mode.id() + (manager.isRunning() ? " (links reshuffled)." : "."));
        return 1;
    }

    private static int sharedInv(CommandContext<CommandSourceStack> ctx, SplitManager manager, boolean on) {
        manager.setSharedInv(on);
        ok(ctx, "Shared inventory " + (on ? "ON" : "OFF")
                + (on ? " (everyone's items were pooled together)." : " (the pooled items were split between the players)."));
        return 1;
    }

    /** Operators, or anyone in singleplayer / on a LAN world. */
    private static boolean allowed(CommandSourceStack source, SplitManager manager) {
        if (McCompat.hasGamemasterPermission(source)) {
            return true;
        }
        // The command tree is also built for ClientboundCommandsPacket when a player joins,
        // where the source may have no server attached. Fall back to the manager's server and
        // never dereference null.
        var server = source.getServer() != null ? source.getServer() : manager.server();
        return server != null && !server.isDedicatedServer();
    }

    private static Component prefix(String text, ChatFormatting color) {
        return Component.literal("[SplitBody] " + text).withStyle(color);
    }

    private static void ok(CommandContext<CommandSourceStack> ctx, String text) {
        ctx.getSource().sendSuccess(() -> prefix(text, ChatFormatting.GREEN), true);
    }

    private static void info(CommandContext<CommandSourceStack> ctx, String text) {
        ctx.getSource().sendSuccess(() -> prefix(text, ChatFormatting.YELLOW), false);
    }

    private static int fail(CommandContext<CommandSourceStack> ctx, String text) {
        ctx.getSource().sendFailure(prefix(text, ChatFormatting.RED));
        return 0;
    }

    /** "180", "180s", "3m", "2m30s", "1h" -> seconds, or -1 if it doesn't parse. */
    static int parseSeconds(String input) {
        String s = input.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) {
            return -1;
        }
        try {
            if (s.chars().allMatch(Character::isDigit)) {
                return Integer.parseInt(s);
            }
            Matcher m = Pattern.compile("(\\d+)([hms])").matcher(s);
            int pos = 0;
            long total = 0;
            while (m.find()) {
                if (m.start() != pos) {
                    return -1;
                }
                long v = Long.parseLong(m.group(1));
                total += switch (m.group(2).charAt(0)) {
                    case 'h' -> v * 3600;
                    case 'm' -> v * 60;
                    default -> v;
                };
                pos = m.end();
            }
            if (pos != s.length() || total <= 0 || total > 86_400) {
                return -1;
            }
            return (int) total;
        } catch (NumberFormatException ex) {
            return -1;
        }
    }
}
