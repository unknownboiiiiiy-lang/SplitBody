package com.splitbody;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * One synchronized inventory per group of linked players (main inventory, hotbar, armor, offhand).
 * The selected hotbar slot is NOT part of the inventory, so every player keeps their own.
 *
 * Sync works on a canonical copy ("canon") instead of blindly copying one player to the others:
 * every tick each member is compared slot by slot against canon. A slot that changed on exactly one
 * member becomes the new canon and is pushed to everyone else; if several members changed the same
 * stack in the same tick (two players eating from the same stack, say) their changes are added up
 * instead of one overwriting the other, so nothing is duplicated or lost.
 */
final class SharedInventory {

    private static final class Group {
        final Set<UUID> members;
        final ItemStack[] canon;

        Group(Set<UUID> members, int size) {
            this.members = members;
            this.canon = new ItemStack[size];
            Arrays.fill(this.canon, ItemStack.EMPTY);
        }
    }

    private final SplitManager manager;
    private final List<Group> groups = new ArrayList<>();

    SharedInventory(SplitManager manager) {
        this.manager = manager;
    }

    // ------------------------------------------------------------------ group management

    /** Makes the groups match {@code wanted}; unchanged groups keep their contents. */
    void regroup(List<Set<UUID>> wanted) {
        List<Group> keep = new ArrayList<>();
        for (Group g : groups) {
            if (wanted.contains(g.members)) {
                keep.add(g);
            } else {
                dissolve(g);
            }
        }
        groups.clear();
        groups.addAll(keep);
        for (Set<UUID> members : wanted) {
            boolean exists = false;
            for (Group g : groups) {
                if (g.members.equals(members)) {
                    exists = true;
                    break;
                }
            }
            if (!exists) {
                form(members);
            }
        }
    }

    void dissolveAll() {
        for (Group g : new ArrayList<>(groups)) {
            dissolve(g);
        }
        groups.clear();
    }

    /** Hands the group a player belongs to back out as separate inventories (used before they leave). */
    void dissolveGroupOf(UUID player) {
        for (Group g : new ArrayList<>(groups)) {
            if (g.members.contains(player)) {
                dissolve(g);
                groups.remove(g);
            }
        }
    }

    private List<ServerPlayer> online(Set<UUID> members) {
        List<ServerPlayer> out = new ArrayList<>();
        for (UUID id : members) {
            ServerPlayer p = manager.player(id);
            if (p != null && !p.isRemoved()) {
                out.add(p);
            }
        }
        return out;
    }

    /** Pools everybody's items into one inventory. The first member's layout wins; leftovers fill gaps. */
    private void form(Set<UUID> members) {
        List<ServerPlayer> ms = online(members);
        if (ms.size() < 2) {
            return;
        }
        int size = McCompat.invSize(ms.get(0));
        Group g = new Group(new HashSet<>(members), size);
        List<ItemStack> leftovers = new ArrayList<>();
        for (ServerPlayer p : ms) {
            for (int i = 0; i < size; i++) {
                ItemStack s = McCompat.invGet(p, i);
                if (s.isEmpty()) {
                    continue;
                }
                if (g.canon[i].isEmpty()) {
                    g.canon[i] = s.copy();
                } else {
                    leftovers.add(s.copy());
                }
            }
        }
        List<ItemStack> dropped = new ArrayList<>();
        for (ItemStack s : leftovers) {
            insert(g.canon, s, dropped);
        }
        applyToAll(g, ms);
        for (ItemStack s : dropped) {
            McCompat.dropAt(ms.get(0), s); // no room at all: it lands at the first player's feet
        }
        groups.add(g);
    }

    /** Merges a stack into the main-inventory part of canon; whatever does not fit goes to {@code overflow}. */
    private static void insert(ItemStack[] canon, ItemStack stack, List<ItemStack> overflow) {
        int main = Math.min(McCompat.invMainSize(), canon.length);
        ItemStack rest = stack.copy();
        for (int i = 0; i < main && !rest.isEmpty(); i++) {
            ItemStack c = canon[i];
            if (!c.isEmpty() && McCompat.sameItem(c, rest) && c.getCount() < c.getMaxStackSize()) {
                int move = Math.min(rest.getCount(), c.getMaxStackSize() - c.getCount());
                canon[i] = McCompat.withCount(c, c.getCount() + move);
                rest = McCompat.withCount(rest, rest.getCount() - move);
            }
        }
        for (int i = 0; i < main && !rest.isEmpty(); i++) {
            if (canon[i].isEmpty()) {
                canon[i] = rest;
                rest = ItemStack.EMPTY;
            }
        }
        if (!rest.isEmpty()) {
            overflow.add(rest);
        }
    }

    /** Splits the shared inventory back into separate ones (round-robin, so nobody ends up empty-handed). */
    private void dissolve(Group g) {
        List<ServerPlayer> ms = online(g.members);
        int n = ms.size();
        if (n == 0) {
            return;
        }
        int size = g.canon.length;
        int main = Math.min(McCompat.invMainSize(), size);
        ItemStack[][] out = new ItemStack[n][size];
        for (ItemStack[] row : out) {
            Arrays.fill(row, ItemStack.EMPTY);
        }
        for (int i = main; i < size; i++) { // armor + offhand: one piece per member in turn
            if (!g.canon[i].isEmpty()) {
                out[i % n][i] = g.canon[i].copy();
            }
        }
        int next = 0;
        for (int i = 0; i < main; i++) {
            if (g.canon[i].isEmpty()) {
                continue;
            }
            ItemStack[] row = out[next % n];
            next++;
            if (row[i].isEmpty()) {
                row[i] = g.canon[i].copy();
            } else {
                for (int j = 0; j < main; j++) {
                    if (row[j].isEmpty()) {
                        row[j] = g.canon[i].copy();
                        break;
                    }
                }
            }
        }
        for (int k = 0; k < n; k++) {
            for (int i = 0; i < size; i++) {
                if (!McCompat.sameStack(McCompat.invGet(ms.get(k), i), out[k][i])) {
                    McCompat.invSet(ms.get(k), i, out[k][i]);
                }
            }
        }
    }

    private void applyToAll(Group g, List<ServerPlayer> ms) {
        for (ServerPlayer p : ms) {
            for (int i = 0; i < g.canon.length; i++) {
                if (!McCompat.sameStack(McCompat.invGet(p, i), g.canon[i])) {
                    McCompat.invSet(p, i, g.canon[i].copy());
                }
            }
        }
    }

    // ------------------------------------------------------------------ per-tick sync

    /** Called at the end of every server tick, after all clicks / pickups / eating of this tick happened. */
    void tick() {
        for (Group g : groups) {
            List<ServerPlayer> ms = online(g.members);
            if (ms.size() < 2) {
                continue;
            }
            int size = Math.min(g.canon.length, McCompat.invSize(ms.get(0)));
            for (int slot = 0; slot < size; slot++) {
                ItemStack canon = g.canon[slot];
                List<ItemStack> changed = null;
                for (ServerPlayer p : ms) {
                    ItemStack s = McCompat.invGet(p, slot);
                    if (!McCompat.sameStack(s, canon)) {
                        if (changed == null) {
                            changed = new ArrayList<>(2);
                        }
                        changed.add(s);
                    }
                }
                if (changed == null) {
                    continue;
                }
                ItemStack result = changed.get(0).copy();
                boolean merged = false;
                if (changed.size() > 1 && !canon.isEmpty()) {
                    // several members touched the same stack this tick: add their changes together
                    boolean mergeable = true;
                    int count = canon.getCount();
                    for (ItemStack c : changed) {
                        if (!c.isEmpty() && !McCompat.sameItem(c, canon)) {
                            mergeable = false;
                            break;
                        }
                        count += c.getCount() - canon.getCount();
                    }
                    if (mergeable) {
                        result = McCompat.withCount(canon, Math.min(count, canon.getMaxStackSize()));
                        merged = true;
                    }
                }
                g.canon[slot] = result;
                if (changed.size() > 1 && !merged) {
                    // two different new items landed in the same slot: the loser must not vanish
                    List<ItemStack> overflow = new ArrayList<>();
                    for (int k = 1; k < changed.size(); k++) {
                        ItemStack loser = changed.get(k);
                        if (!loser.isEmpty() && !McCompat.sameItem(loser, result)
                                && (canon.isEmpty() || !McCompat.sameItem(loser, canon))) {
                            insert(g.canon, loser.copy(), overflow);
                        }
                    }
                    for (ItemStack o : overflow) {
                        McCompat.dropAt(ms.get(0), o);
                    }
                }
                for (ServerPlayer p : ms) {
                    if (!McCompat.sameStack(McCompat.invGet(p, slot), result)) {
                        McCompat.invSet(p, slot, result.copy());
                    }
                }
            }
        }
    }
}
