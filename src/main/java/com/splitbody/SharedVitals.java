package com.splitbody;

import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Shared health and shared hunger, per linked group (same groups as the shared inventory).
 * Like the inventory, each group keeps a canonical value and every tick each member's change
 * against it is applied to the canon and pushed to everybody, so simultaneous changes add up
 * instead of overwriting each other. Dead/dying players never take part in the sync.
 */
final class SharedVitals {

    private static final float EPS = 0.001f;

    private static final class State {
        final Set<UUID> members;
        boolean healthInit;
        boolean foodInit;
        boolean wipe;       // everyone in the group is dead: wait for all of them, then start fresh
        boolean poolKilled; // the shared health already ran out and took the group down
        float canonHealth;
        int canonFood;
        float canonSaturation;
        final Map<UUID, Integer> entityIds = new HashMap<>();

        State(Set<UUID> members) {
            this.members = members;
        }
    }

    private final SplitManager manager;
    private final List<State> states = new ArrayList<>();

    SharedVitals(SplitManager manager) {
        this.manager = manager;
    }

    void regroup(List<Set<UUID>> wanted) {
        List<State> keep = new ArrayList<>();
        for (State s : states) {
            if (wanted.contains(s.members)) {
                keep.add(s);
            }
        }
        for (Set<UUID> members : wanted) {
            boolean exists = false;
            for (State s : keep) {
                if (s.members.equals(members)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                keep.add(new State(new HashSet<>(members)));
            }
        }
        states.clear();
        states.addAll(keep);
    }

    void clear() {
        states.clear();
    }

    /** Toggled on: start again from the first alive member's current health. */
    void resetHealth() {
        for (State s : states) {
            s.healthInit = false;
            s.poolKilled = false;
        }
    }

    void resetHunger() {
        for (State s : states) {
            s.foodInit = false;
        }
    }

    void tick(boolean health, boolean hunger) {
        for (State st : states) {
            List<ServerPlayer> alive = new ArrayList<>();
            int dying = 0;
            for (UUID id : st.members) {
                ServerPlayer p = manager.player(id);
                if (p == null || p.isRemoved()) {
                    continue;
                }
                if (McCompat.isDying(p)) {
                    dying++;
                    st.entityIds.put(id, McCompat.entityId(p)); // so a later respawn is recognised as a new body
                } else {
                    alive.add(p);
                }
            }
            if (alive.isEmpty()) {
                if (dying > 0) {
                    st.wipe = true; // everybody is dead: nothing to sync until they are all back
                }
                continue;
            }
            if (st.wipe) {
                if (dying > 0) {
                    continue; // somebody is still on the death screen
                }
                st.wipe = false; // everyone is alive again: start from the respawned values
                st.poolKilled = false;
                st.healthInit = false;
                st.foodInit = false;
                st.entityIds.clear();
            }

            // A member whose entity changed (respawned) gets the canon pushed instead of counting as a change.
            Set<UUID> fresh = new HashSet<>();
            for (ServerPlayer p : alive) {
                Integer prev = st.entityIds.put(p.getUUID(), McCompat.entityId(p));
                if (prev != null && prev != McCompat.entityId(p)) {
                    fresh.add(p.getUUID());
                }
            }

            if (health) {
                syncHealth(st, alive, fresh, dying > 0);
            }
            if (hunger) {
                syncHunger(st, alive, fresh);
            }
        }
    }

    private void syncHealth(State st, List<ServerPlayer> alive, Set<UUID> fresh, boolean someoneDying) {
        if (st.poolKilled) {
            return;
        }
        if (st.healthInit && someoneDying) {
            killPool(st, alive); // one body died, so the shared bar is empty for everyone
            return;
        }
        if (!st.healthInit) {
            st.canonHealth = McCompat.health(alive.get(0));
            st.healthInit = true;
        }
        float negative = 0f;
        float positive = 0f;
        float max = Float.MAX_VALUE;
        for (ServerPlayer p : alive) {
            max = Math.min(max, McCompat.maxHealth(p));
            if (fresh.contains(p.getUUID())) {
                continue;
            }
            float delta = McCompat.health(p) - st.canonHealth;
            if (delta < -EPS) {
                negative += delta; // damage taken by different players adds up
            } else if (delta > EPS) {
                // natural regeneration happens on every body at once, so take the biggest single
                // gain instead of adding up one gain per player
                positive = Math.max(positive, delta);
            }
        }
        st.canonHealth = Math.clamp(st.canonHealth + negative + positive, 0f, max);
        if (st.canonHealth <= EPS) {
            killPool(st, alive); // simultaneous hits emptied the bar without any single lethal hit
            return;
        }
        for (ServerPlayer p : alive) {
            if (Math.abs(McCompat.health(p) - st.canonHealth) > EPS) {
                McCompat.setHealth(p, st.canonHealth);
            }
        }
    }

    private void killPool(State st, List<ServerPlayer> alive) {
        st.poolKilled = true;
        manager.cascade(() -> {
            for (ServerPlayer p : alive) {
                McCompat.kill(p);
            }
        });
    }

    private void syncHunger(State st, List<ServerPlayer> alive, Set<UUID> fresh) {
        if (!st.foodInit) {
            st.canonFood = McCompat.food(alive.get(0));
            st.canonSaturation = McCompat.saturation(alive.get(0));
            st.foodInit = true;
        }
        int foodDelta = 0;
        float satDelta = 0f;
        for (ServerPlayer p : alive) {
            if (fresh.contains(p.getUUID())) {
                continue;
            }
            foodDelta += McCompat.food(p) - st.canonFood;
            float s = McCompat.saturation(p) - st.canonSaturation;
            if (Math.abs(s) > EPS) {
                satDelta += s;
            }
        }
        st.canonFood = Math.clamp(st.canonFood + foodDelta, 0, 20);
        st.canonSaturation = Math.clamp(st.canonSaturation + satDelta, 0f, (float) st.canonFood);
        for (ServerPlayer p : alive) {
            if (McCompat.food(p) != st.canonFood
                    || Math.abs(McCompat.saturation(p) - st.canonSaturation) > EPS) {
                McCompat.setFood(p, st.canonFood, st.canonSaturation);
            }
        }
    }
}
