package server.bot.life;

import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;

/** What a player holds in mind of a Match Cards table: the faces he saw, the oldest forgotten once he holds more than `cap`; a card he holds slips his mind `slipPct` of the time. */
final class BotCardMemory {
    private final int slots, cap, slipPct;
    private final Map<Integer, Integer> known = new LinkedHashMap<>(); // slot -> card id, oldest first
    private final BitSet gone = new BitSet();

    BotCardMemory(int slots, int cap, int slipPct) {
        this.slots = slots;
        this.cap = cap;
        this.slipPct = slipPct;
    }

    void seen(int slot, int id) {
        known.remove(slot);
        known.put(slot, id);
        if (known.size() > cap) {
            known.remove(known.keySet().iterator().next());
        }
    }

    void matched(int a, int b) {
        gone.set(a);
        gone.set(b);
        known.remove(a);
        known.remove(b);
    }

    boolean isGone(int slot) {
        return gone.get(slot);
    }

    boolean done() {
        return gone.cardinality() >= slots;
    }

    /** First card of a turn: half of a pair he remembers, else a card he has not seen. */
    int first(Random r) {
        if (r.nextInt(100) < slipPct) {
            return unseen(r, -1);
        }
        for (Map.Entry<Integer, Integer> e : known.entrySet()) {
            for (Map.Entry<Integer, Integer> o : known.entrySet()) {
                if (!e.getKey().equals(o.getKey()) && e.getValue().equals(o.getValue())) {
                    return e.getKey();
                }
            }
        }
        return unseen(r, -1);
    }

    /** Second card: the partner of the first when he remembers it, else a card he has not seen. */
    int second(int first, int firstId, Random r) {
        if (r.nextInt(100) < slipPct) {
            return unseen(r, first);
        }
        for (Map.Entry<Integer, Integer> e : known.entrySet()) {
            if (e.getKey() != first && e.getValue() == firstId) {
                return e.getKey();
            }
        }
        return unseen(r, first);
    }

    private int unseen(Random r, int not) {
        int[] pick = new int[slots];
        int n = 0;
        for (int s = 0; s < slots; s++) {
            if (!gone.get(s) && s != not && !known.containsKey(s)) {
                pick[n++] = s;
            }
        }
        if (n == 0) { // everything left is in mind (or forgotten into view): any card still on the table
            for (int s = 0; s < slots; s++) {
                if (!gone.get(s) && s != not) {
                    pick[n++] = s;
                }
            }
        }
        return n == 0 ? -1 : pick[r.nextInt(n)];
    }
}
