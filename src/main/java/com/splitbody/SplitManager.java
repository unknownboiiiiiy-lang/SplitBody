package com.splitbody;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.UUID;

/**
 * Who's keyboard drives whose legs. "legsOf" maps driver -> legs player.
 *   ring : P1's keys -> P2's legs -> P3's legs -> ... -> P1's legs (any count >= 2, nobody sits out)
 *   pairs: strict 2-player swaps; an odd player out keeps normal controls
 */
public final class SplitManager {

    public enum Mode {
        RING, PAIRS;

        public String id() {
            return name().toLowerCase(Locale.ROOT);
        }
    }

    private MinecraftServer server;
    private final Random random = new Random();

    private boolean running;
    private Mode mode = Mode.RING;
    private boolean sharedInv = true;
    private boolean sharedHealth;
    private boolean sharedHunger;
    private boolean soulbound;
    /** True while we are killing teammates ourselves, so those deaths don't trigger anything again. */
    private boolean cascading;
    private List<Set<UUID>> groups = new ArrayList<>();
    private boolean manual;
    private int timerSeconds; // 0 = off
    private int remaining;
    private long tickCount;
    private boolean dirty;

    private Map<UUID, UUID> legsOf = new LinkedHashMap<>(); // driver -> legs
    private List<UUID> ringOrder = new ArrayList<>();
    private Set<UUID> lastEligible = new HashSet<>();
    private final Set<UUID> oddNotified = new HashSet<>();
    private final SharedInventory shared = new SharedInventory(this);
    private final SharedVitals vitals = new SharedVitals(this);

    // ------------------------------------------------------------------ basics

    public void setServer(MinecraftServer server) {
        this.server = server;
    }

    public MinecraftServer server() {
        return server;
    }

    public boolean isRunning() {
        return running;
    }

    public Mode mode() {
        return mode;
    }

    public boolean sharedInv() {
        return sharedInv;
    }

    public boolean sharedHealth() {
        return sharedHealth;
    }

    public boolean sharedHunger() {
        return sharedHunger;
    }

    public boolean soulbound() {
        return soulbound;
    }

    public int timerSeconds() {
        return timerSeconds;
    }

    ServerPlayer player(UUID id) {
        return server == null ? null : server.getPlayerList().getPlayer(id);
    }

    public List<ServerPlayer> eligiblePlayers() {
        List<ServerPlayer> out = new ArrayList<>();
        if (server != null) {
            for (ServerPlayer p : McCompat.players(server)) {
                if (McCompat.isEligible(p)) {
                    out.add(p);
                }
            }
        }
        return out;
    }

    private static List<UUID> ids(List<ServerPlayer> players) {
        List<UUID> out = new ArrayList<>();
        for (ServerPlayer p : players) {
            out.add(p.getUUID());
        }
        return out;
    }

    private UUID driverOf(UUID legs) {
        for (Map.Entry<UUID, UUID> e : legsOf.entrySet()) {
            if (e.getValue().equals(legs)) {
                return e.getKey();
            }
        }
        return null;
    }

    private String nameOf(UUID id) {
        ServerPlayer p = player(id);
        return p == null ? "?" : McCompat.name(p);
    }

    // ------------------------------------------------------------------ control

    public boolean start() {
        if (running) {
            return false;
        }
        running = true;
        manual = false;
        remaining = timerSeconds;
        lastEligible = new HashSet<>(ids(eligiblePlayers()));
        relinkAuto(true, true);
        return true;
    }

    public boolean stop() {
        if (!running) {
            return false;
        }
        running = false;
        shared.dissolveAll();
        Map<UUID, UUID> old = legsOf;
        legsOf = new LinkedHashMap<>();
        groups = new ArrayList<>();
        vitals.clear();
        ringOrder.clear();
        oddNotified.clear();
        for (ServerPlayer p : McCompat.players(server)) {
            if (old.containsValue(p.getUUID())) {
                McCompat.send(p, Payloads.Remote.of(Payloads.Input.ZERO));
            }
            McCompat.send(p, Payloads.Hud.OFF);
        }
        return true;
    }

    /** Called when the server shuts down. */
    public void shutdown() {
        if (running) {
            shared.dissolveAll();
        }
        running = false;
        legsOf.clear();
    }

    /** Randomizes who controls whose legs (also clears any manual /splitbody link). */
    public boolean shuffle() {
        if (!running) {
            return false;
        }
        manual = false;
        relinkAuto(true, true);
        remaining = timerSeconds;
        return true;
    }

    public void setMode(Mode newMode) {
        this.mode = newMode;
        if (running) {
            manual = false;
            relinkAuto(true, true);
        }
    }

    public void setTimer(int seconds) {
        this.timerSeconds = Math.max(0, seconds);
        this.remaining = this.timerSeconds;
        syncAll();
    }

    public void setSharedInv(boolean on) {
        this.sharedInv = on;
        if (running) {
            if (on) {
                shared.regroup(groups);
            } else {
                shared.dissolveAll();
            }
            syncAll();
        }
    }

    public void setSharedHealth(boolean on) {
        this.sharedHealth = on;
        if (on) {
            vitals.resetHealth();
        }
        syncAll();
    }

    public void setSharedHunger(boolean on) {
        this.sharedHunger = on;
        if (on) {
            vitals.resetHunger();
        }
        syncAll();
    }

    public void setSoulbound(boolean on) {
        this.soulbound = on;
        syncAll();
    }

    /** Runs {@code action} with the "we are the ones killing" guard up. */
    void cascade(Runnable action) {
        boolean before = cascading;
        cascading = true;
        try {
            action.run();
        } finally {
            cascading = before;
        }
    }

    /**
     * Soulbound Deaths (ServerLivingEntityEvents.AFTER_DEATH): when a linked player really dies,
     * everyone in THEIR linked group dies with them. In ring mode that is the whole ring; in pairs
     * mode only the partner; unlinked players and other pairs are untouched.
     */
    public void onDeath(ServerPlayer dead, DamageSource source) {
        if (!running || !soulbound || cascading || server == null) {
            return;
        }
        Set<UUID> group = null;
        for (Set<UUID> g : groups) {
            if (g.contains(dead.getUUID())) {
                group = g;
                break;
            }
        }
        if (group == null) {
            return;
        }
        List<ServerPlayer> victims = new ArrayList<>();
        for (UUID id : group) {
            ServerPlayer p = player(id);
            if (p != null && !p.getUUID().equals(dead.getUUID()) && !p.isRemoved()
                    && McCompat.isEligible(p) && !McCompat.isDying(p)) {
                victims.add(p);
            }
        }
        if (victims.isEmpty()) {
            return;
        }
        cascade(() -> {
            for (ServerPlayer v : victims) {
                McCompat.kill(v);
            }
        });
        StringBuilder names = new StringBuilder();
        for (ServerPlayer v : victims) {
            if (names.length() > 0) {
                names.append(", ");
            }
            names.append(McCompat.name(v));
        }
        McCompat.broadcast(server, Component.literal("[SplitBody] " + McCompat.name(dead)
                + " died - Soulbound took " + names + " down with them!").withStyle(ChatFormatting.DARK_RED));
        for (UUID id : group) {
            ServerPlayer p = player(id);
            if (p != null) {
                McCompat.sound(p, SoundEvents.WITHER_DEATH, 0.8f, 1.0f);
            }
        }
    }

    /** Forces driver's keyboard onto legs' body. Whoever drove legs before loses that link. */
    public String link(ServerPlayer driver, ServerPlayer legs) {
        if (!running) {
            return "Not running. Use /splitbody start first.";
        }
        if (driver == legs) {
            return "A player can't drive their own legs - that's just normal controls.";
        }
        if (!McCompat.isEligible(driver) || !McCompat.isEligible(legs)) {
            return "Both players must be in Survival or Adventure.";
        }
        Map<UUID, UUID> links = new LinkedHashMap<>(legsOf);
        links.values().removeIf(v -> v.equals(legs.getUUID()));
        links.put(driver.getUUID(), legs.getUUID());
        manual = true;
        applyLinks(links, true);
        return null;
    }

    // ------------------------------------------------------------------ linking

    private static Map<UUID, UUID> ringLinks(List<UUID> order) {
        Map<UUID, UUID> links = new LinkedHashMap<>();
        int n = order.size();
        if (n >= 2) {
            for (int i = 0; i < n; i++) {
                links.put(order.get(i), order.get((i + 1) % n));
            }
        }
        return links;
    }

    private static Map<UUID, UUID> pairLinks(List<UUID> order) {
        Map<UUID, UUID> links = new LinkedHashMap<>();
        for (int i = 0; i + 1 < order.size(); i += 2) {
            links.put(order.get(i), order.get(i + 1));
            links.put(order.get(i + 1), order.get(i));
        }
        return links;
    }

    private void relinkAuto(boolean reshuffle, boolean announce) {
        List<UUID> ids = ids(eligiblePlayers());
        Map<UUID, UUID> links;
        if (mode == Mode.RING) {
            List<UUID> order = new ArrayList<>();
            if (reshuffle) {
                order.addAll(ids);
                for (int attempt = 0; attempt < 8; attempt++) {
                    Collections.shuffle(order, random);
                    if (ids.size() < 3 || !ringLinks(order).equals(legsOf)) {
                        break; // with 3+ players try to give a genuinely different arrangement
                    }
                }
            } else {
                for (UUID id : ringOrder) {
                    if (ids.contains(id)) {
                        order.add(id);
                    }
                }
                for (UUID id : ids) {
                    if (!order.contains(id)) {
                        order.add(id);
                    }
                }
            }
            ringOrder = order;
            links = ringLinks(order);
        } else {
            if (reshuffle) {
                List<UUID> order = new ArrayList<>(ids);
                for (int attempt = 0; attempt < 8; attempt++) {
                    Collections.shuffle(order, random);
                    if (ids.size() < 4 || !pairLinks(order).equals(legsOf)) {
                        break;
                    }
                }
                links = pairLinks(order);
            } else {
                links = new LinkedHashMap<>();
                Set<UUID> used = new HashSet<>();
                for (Map.Entry<UUID, UUID> e : legsOf.entrySet()) {
                    UUID a = e.getKey();
                    UUID b = e.getValue();
                    if (ids.contains(a) && ids.contains(b) && a.equals(legsOf.get(b))
                            && !used.contains(a) && !used.contains(b)) {
                        links.put(a, b);
                        links.put(b, a);
                        used.add(a);
                        used.add(b);
                    }
                }
                List<UUID> rest = new ArrayList<>();
                for (UUID id : ids) {
                    if (!used.contains(id)) {
                        rest.add(id);
                    }
                }
                Collections.shuffle(rest, random);
                links.putAll(pairLinks(rest));
            }
        }
        applyLinks(links, announce);
    }

    /** Drops links to players who are no longer eligible, without inventing new ones (manual mode). */
    private void pruneLinks() {
        Set<UUID> ok = new HashSet<>(ids(eligiblePlayers()));
        Map<UUID, UUID> links = new LinkedHashMap<>();
        for (Map.Entry<UUID, UUID> e : legsOf.entrySet()) {
            if (ok.contains(e.getKey()) && ok.contains(e.getValue())) {
                links.put(e.getKey(), e.getValue());
            }
        }
        if (!links.equals(legsOf)) {
            applyLinks(links, false);
        }
    }

    private void applyLinks(Map<UUID, UUID> newLinks, boolean announce) {
        Map<UUID, UUID> old = legsOf;
        legsOf = newLinks;
        groups = groupSets(newLinks);
        vitals.regroup(groups);
        if (sharedInv) {
            shared.regroup(groups);
        }
        Map<UUID, UUID> oldDriver = invert(old);
        Map<UUID, UUID> newDriver = invert(newLinks);
        for (ServerPlayer p : McCompat.players(server)) {
            UUID id = p.getUUID();
            boolean driverChanged = !Objects.equals(oldDriver.get(id), newDriver.get(id));
            boolean changed = driverChanged || !Objects.equals(old.get(id), newLinks.get(id));
            if (driverChanged) {
                McCompat.send(p, Payloads.Remote.of(Payloads.Input.ZERO)); // forget stale keys
            }
            if (changed && announce && McCompat.isEligible(p)) {
                announceLinks(p);
            }
            if (McCompat.isEligible(p) && !newLinks.containsKey(id) && !newDriver.containsKey(id)) {
                if (oddNotified.add(id)) {
                    McCompat.actionBar(p, Component.literal(eligiblePlayers().size() < 2
                            ? "SplitBody: waiting for another player..."
                            : "SplitBody: no partner for you - your controls stay normal")
                            .withStyle(ChatFormatting.GRAY));
                }
            } else {
                oddNotified.remove(id);
            }
        }
        syncAll();
    }

    private static Map<UUID, UUID> invert(Map<UUID, UUID> links) {
        Map<UUID, UUID> out = new HashMap<>();
        for (Map.Entry<UUID, UUID> e : links.entrySet()) {
            out.put(e.getValue(), e.getKey());
        }
        return out;
    }

    private void announceLinks(ServerPlayer p) {
        UUID id = p.getUUID();
        UUID target = legsOf.get(id);
        UUID driver = driverOf(id);
        Component sub = Component.literal("Keys -> " + (target == null ? "nobody" : nameOf(target))
                + "   |   Legs <- " + (driver == null ? "nobody" : nameOf(driver)))
                .withStyle(ChatFormatting.YELLOW);
        McCompat.title(p, Component.literal("Controls changed!").withStyle(ChatFormatting.GOLD), sub, 5, 50, 10);
        McCompat.sound(p, SoundEvents.ENDERMAN_TELEPORT, 0.7f, 1.2f);
    }

    /** Union of everyone connected by a link = one shared-inventory group. */
    private static List<Set<UUID>> groupSets(Map<UUID, UUID> links) {
        Map<UUID, UUID> parent = new HashMap<>();
        for (Map.Entry<UUID, UUID> e : links.entrySet()) {
            parent.putIfAbsent(e.getKey(), e.getKey());
            parent.putIfAbsent(e.getValue(), e.getValue());
        }
        for (Map.Entry<UUID, UUID> e : links.entrySet()) {
            UUID a = find(parent, e.getKey());
            UUID b = find(parent, e.getValue());
            if (!a.equals(b)) {
                parent.put(a, b);
            }
        }
        Map<UUID, Set<UUID>> sets = new HashMap<>();
        for (UUID id : parent.keySet()) {
            sets.computeIfAbsent(find(parent, id), k -> new HashSet<>()).add(id);
        }
        List<Set<UUID>> out = new ArrayList<>();
        for (Set<UUID> s : sets.values()) {
            if (s.size() >= 2) {
                out.add(s);
            }
        }
        return out;
    }

    private static UUID find(Map<UUID, UUID> parent, UUID x) {
        while (!parent.get(x).equals(x)) {
            x = parent.get(x);
        }
        return x;
    }

    // ------------------------------------------------------------------ input relay

    /** A driver's keyboard state arrived: hand it to whoever owns their legs now. */
    public void onInput(ServerPlayer driver, Payloads.Input in) {
        if (!running || !McCompat.isEligible(driver)) {
            return;
        }
        UUID legsId = legsOf.get(driver.getUUID());
        if (legsId == null) {
            return;
        }
        ServerPlayer legs = player(legsId);
        if (legs != null && McCompat.isEligible(legs)) {
            McCompat.send(legs, Payloads.Remote.of(in));
        }
    }

    // ------------------------------------------------------------------ ticking

    public void onServerTick(MinecraftServer s) {
        if (!running) {
            return;
        }
        tickCount++;
        if (sharedInv) {
            shared.tick();
        }
        if (sharedHealth || sharedHunger) {
            vitals.tick(sharedHealth, sharedHunger);
        }
        if (dirty) {
            dirty = false;
            membershipChanged();
        }
        if (tickCount % 20 == 0) {
            secondTick();
        }
    }

    private void secondTick() {
        Set<UUID> now = new HashSet<>(ids(eligiblePlayers()));
        if (!now.equals(lastEligible)) {
            lastEligible = now;
            membershipChanged();
        }
        if (timerSeconds > 0) {
            remaining--;
            if (remaining <= 0) {
                shuffle();
            } else if (remaining <= 10) {
                for (ServerPlayer p : eligiblePlayers()) {
                    if (legsOf.containsKey(p.getUUID()) || legsOf.containsValue(p.getUUID())) {
                        McCompat.sound(p, SoundEvents.NOTE_BLOCK_HAT, 0.6f, remaining <= 3 ? 1.6f : 1.2f);
                    }
                }
            }
        }
        syncAll();
    }

    private void membershipChanged() {
        if (manual) {
            pruneLinks();
        } else {
            relinkAuto(false, true);
        }
    }

    // ------------------------------------------------------------------ player events

    public void onJoin(ServerPlayer p) {
        if (running) {
            dirty = true;
        }
        McCompat.send(p, Payloads.Hud.OFF);
    }

    /** The player is still fully online here, so the shared inventory can be split before they go. */
    public void onLeave(ServerPlayer p) {
        if (!running) {
            return;
        }
        shared.dissolveGroupOf(p.getUUID());
        Map<UUID, UUID> links = new LinkedHashMap<>(legsOf);
        links.remove(p.getUUID());
        links.values().removeIf(v -> v.equals(p.getUUID()));
        lastEligible.remove(p.getUUID());
        ringOrder.remove(p.getUUID());
        legsOf = links;
        groups = groupSets(links);
        vitals.regroup(groups);
        dirty = true;
    }

    // ------------------------------------------------------------------ HUD / status

    private void syncAll() {
        if (server == null) {
            return;
        }
        for (ServerPlayer p : McCompat.players(server)) {
            syncHud(p);
        }
    }

    private void syncHud(ServerPlayer p) {
        if (!running || !McCompat.isEligible(p)) {
            McCompat.send(p, Payloads.Hud.OFF);
            return;
        }
        UUID target = legsOf.get(p.getUUID());
        UUID driver = driverOf(p.getUUID());
        McCompat.send(p, new Payloads.Hud(true,
                target == null ? "" : nameOf(target),
                driver == null ? "" : nameOf(driver),
                Payloads.Hud.flags(sharedInv, sharedHealth, sharedHunger, soulbound),
                timerSeconds > 0 ? Math.max(0, remaining) : -1));
    }

    public List<String> statusLines() {
        List<String> out = new ArrayList<>();
        out.add((running ? "Running" : "Stopped") + " | mode: " + mode.id() + (manual ? " (manual links)" : "")
                + " | shared inventory: " + (sharedInv ? "ON" : "OFF")
                + " | shared health: " + (sharedHealth ? "ON" : "OFF")
                + " | shared hunger: " + (sharedHunger ? "ON" : "OFF")
                + " | soulbound: " + (soulbound ? "ON" : "OFF")
                + " | timer: " + (timerSeconds > 0 ? timerSeconds + "s (" + Math.max(0, remaining) + "s left)" : "off"));
        if (!running) {
            return out;
        }
        for (Map.Entry<UUID, UUID> e : legsOf.entrySet()) {
            out.add(nameOf(e.getKey()) + "'s keys -> " + nameOf(e.getValue()) + "'s legs");
        }
        for (ServerPlayer p : McCompat.players(server)) {
            String note = null;
            if (!McCompat.isEligible(p)) {
                note = "not linked (Creative/Spectator)";
            } else if (!legsOf.containsKey(p.getUUID()) && !legsOf.containsValue(p.getUUID())) {
                note = "not linked";
            }
            if (!McCompat.hasMod(p)) {
                note = (note == null ? "" : note + ", ") + "DOES NOT HAVE THE MOD";
            }
            if (note != null) {
                out.add(McCompat.name(p) + ": " + note);
            }
        }
        return out;
    }
}
