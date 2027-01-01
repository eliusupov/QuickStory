package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.packet.Packet;
import net.server.Server;
import net.server.world.World;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.ItemInformationProvider;
import server.bot.BotTalk;
import tools.Pair;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The estimated market price band of every tradeable item, for the client's item tooltip (tools/price-tooltip): the whole table when a character logs in,
 * then only the entries whose shown text changed, every REFRESH_MS. A client without the hook drops the unknown opcode.
 * The equips a player holds or looks at in a stall or trade are priced per copy (rolls, scrolls, luck: BotWorth's instance price) and sent keyed by a hash of the stats the client sees.
 */
public final class PriceTooltip {
    private static final Logger log = LoggerFactory.getLogger("server.PriceTooltip"); // server.bot logs only warnings
    /** Opcode only the edits/price-tooltip.dll client hook reads. */
    public static final short OP = 0x7FFD;
    /** Per-copy prices of the equips a player holds: the whole set each time it changes, replacing the last. */
    public static final short OP_COPY = 0x7FFC;
    private static final long REFRESH_MS = 5 * 60_000;
    private static final long SCAN_MS = 1_000;
    /** Entries per packet: a client packet holds at most 64 KB (an entry is at most 4 + 2 + 15 bytes). */
    private static final int CHUNK = 2500;
    private static final long[] DIV = {1_000_000_000L, 1_000_000L, 1_000L};
    private static final String[] SUF = {"b", "m", "k"};

    private static volatile Map<Integer, String> table = Map.of();
    private static volatile List<Packet> full = List.of();
    private static volatile int version;
    /** Table version each online character has: a character that missed a delta (channel change) gets the whole table again. */
    private static final Map<Integer, Integer> sent = new ConcurrentHashMap<>();
    /** Copy keys last sent per character, and each copy key's band; both cleared on a table refresh. */
    private static final Map<Integer, Set<Integer>> held = new ConcurrentHashMap<>();
    private static final Map<Integer, String> copies = new ConcurrentHashMap<>();
    /** A login wakes the copy scan at once. */
    private static final java.util.concurrent.Semaphore wake = new java.util.concurrent.Semaphore(0);

    private PriceTooltip() {
    }

    /** Two threads: the table refresh takes seconds, the held-copy scan must not wait behind it. */
    public static void start() {
        daemon("price-tooltip", PriceTooltip::refresh, () -> Thread.sleep(REFRESH_MS));
        daemon("price-copies", PriceTooltip::scan, () -> wake.tryAcquire(SCAN_MS, java.util.concurrent.TimeUnit.MILLISECONDS));
    }

    private interface Wait {
        void run() throws InterruptedException;
    }

    private static void daemon(String name, Runnable work, Wait wait) {
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    work.run();
                } catch (RuntimeException e) {
                    log.warn("{} failed: {}", name, e.toString());
                }
                try {
                    wait.run();
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, name);
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** On login: the whole table unless this character already holds the current version. */
    public static void login(Client c, Character chr, boolean newcomer) {
        if (BotTalk.bot(chr)) {
            return;
        }
        held.remove(chr.getId());
        int v = version;
        if (newcomer || !Objects.equals(sent.get(chr.getId()), v)) {
            full.forEach(c::sendPacket);
            sent.put(chr.getId(), v);
        }
        wake.release(); // his copies follow the table at once
    }

    static void refresh() {
        long t0 = System.currentTimeMillis();
        Map<Integer, String> now = compute();
        Map<Integer, String> old = table;
        Map<Integer, String> delta = new HashMap<>();
        now.forEach((id, s) -> {
            if (!s.equals(old.get(id))) {
                delta.put(id, s);
            }
        });
        old.keySet().forEach(id -> {
            if (!now.containsKey(id)) {
                delta.put(id, ""); // no price any more: the client drops the line
            }
        });
        table = now;
        full = packets(now);
        copies.clear();
        held.clear();
        if (delta.isEmpty()) {
            return;
        }
        int v = ++version;
        List<Packet> d = packets(delta);
        for (World w : Server.getInstance().getWorlds()) {
            for (int id : sent.keySet()) {
                Character chr = w.getPlayerStorage().getCharacterById(id);
                if (chr != null) {
                    d.forEach(chr::sendPacket);
                    sent.put(id, v);
                }
            }
        }
        if (old.isEmpty()) {
            log.info("Price tooltip: {} items priced in {} ms", now.size(), System.currentTimeMillis() - t0);
        }
    }

    /** Each logged-in player's held and looked-at equips, every second and at login: sent again only when the set of copies changed (picked up, scrolled, sold) or prices were refreshed. */
    static void scan() {
        wake.drainPermits();
        for (World w : Server.getInstance().getWorlds()) {
            for (int id : sent.keySet()) { // players only: never a walk over the thousands of bots
                Character chr = w.getPlayerStorage().getCharacterById(id);
                if (chr == null) {
                    continue;
                }
                List<Item> items;
                try {
                    items = shown(chr);
                } catch (RuntimeException e) {
                    continue; // a live view changed while copied: the next scan gets it
                }
                Map<Integer, String> m = new HashMap<>();
                for (Item it : items) {
                    if (it instanceof Equip e) {
                        int k = key(e);
                        String s = copies.computeIfAbsent(k, x -> copyBand(e));
                        if (!s.isEmpty()) {
                            m.put(k, s);
                        }
                    }
                }
                if (!m.keySet().equals(held.get(chr.getId()))) {
                    held.put(chr.getId(), m.keySet());
                    chr.sendPacket(packet(OP_COPY, new ArrayList<>(m.entrySet())));
                }
            }
        }
    }

    /**
     * The copies whose tooltips he can open: what he wears and holds, and (owner, 2027-01-01) what the stall, hired merchant or trade window he is looking into shows.
     * Before only his own were priced, so a scrolled copy in a bot's shop showed no price for that copy.
     */
    static List<Item> shown(Character chr) {
        List<Item> items = new ArrayList<>();
        items.addAll(chr.getInventory(InventoryType.EQUIPPED).list());
        items.addAll(chr.getInventory(InventoryType.EQUIP).list());
        List<server.maps.PlayerShopItem> stall = chr.getPlayerShop() != null ? chr.getPlayerShop().getItems() : chr.getHiredMerchant() != null ? chr.getHiredMerchant().getItems() : List.of();
        for (server.maps.PlayerShopItem it : new ArrayList<>(stall)) {
            items.add(it.getItem());
        }
        server.Trade trade = chr.getTrade();
        if (trade != null && trade.getPartner() != null) {
            items.addAll(trade.getPartner().getItems());
        }
        return items;
    }

    private static String copyBand(Equip e) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        if (e.isUntradeable() || ii.isCash(e.getItemId()) || ii.isUntradeableRestricted(e.getItemId())) {
            return "";
        }
        try {
            long[] u = BotWorth.unit(e);
            return u[2] > 0 ? band(Math.max(0, u[1]), u[2]) : "";
        } catch (RuntimeException ex) {
            return "";
        }
    }

    /** FNV-1a over what the client's GW_ItemSlotEquip holds, in its order (tools/price-tooltip computes the same); never 0. */
    static int key(Equip e) {
        return key(e.getItemId(), e.getUpgradeSlots() & 0xFF, e.getLevel() & 0xFF, e.getStr(), e.getDex(), e.getInt(), e.getLuk(), e.getHp(), e.getMp(),
                e.getWatk(), e.getMatk(), e.getWdef(), e.getMdef(), e.getAcc(), e.getAvoid(), e.getHands(), e.getSpeed(), e.getJump());
    }

    static int key(int... v) {
        int h = 0x811C9DC5;
        for (int x : v) {
            h = (h ^ x) * 0x01000193;
        }
        return h == 0 ? 1 : h;
    }

    static Map<Integer, String> compute() {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        Map<Integer, String> out = new HashMap<>();
        for (Pair<Integer, String> p : ii.getAllItems()) {
            int id = p.getLeft();
            if (ii.isCash(id) || ii.isQuestItem(id) || ii.isUntradeableRestricted(id) || !BotItems.exists(id)) {
                continue;
            }
            try {
                long[] u = BotWorth.unit(new Item(id, (short) 0, (short) 1));
                if (u[2] > 0) {
                    out.put(id, band(Math.max(0, u[1]), u[2]));
                }
            } catch (RuntimeException e) {
                // no market data for this id: no line
            }
        }
        return out;
    }

    private static List<Packet> packets(Map<Integer, String> m) {
        List<Packet> out = new ArrayList<>();
        List<Map.Entry<Integer, String>> e = new ArrayList<>(m.entrySet());
        for (int i = 0; i < e.size(); i += CHUNK) {
            out.add(packet(OP, e.subList(i, Math.min(e.size(), i + CHUNK))));
        }
        return out;
    }

    private static Packet packet(short op, List<Map.Entry<Integer, String>> e) {
        OutPacket p = new ByteBufOutPacket();
        p.writeShort(op);
        p.writeShort(e.size());
        for (Map.Entry<Integer, String> x : e) {
            p.writeInt(x.getKey());
            p.writeString(x.getValue());
        }
        byte[] b = p.getBytes();
        return b::clone; // the encoder encrypts in place
    }

    /** "50k-100k"; one number when both ends read the same. */
    static String band(long lo, long hi) {
        String a = mesos(Math.min(lo, hi)), b = mesos(Math.max(lo, hi));
        return a.equals(b) ? a : a + "-" + b;
    }

    /** 950, 1.5k, 50k, 120k, 1m, 12.5m, 1.5b. */
    static String mesos(long v) {
        for (int i = 0; i < DIV.length; i++) {
            if (v >= DIV[i]) {
                double x = v / (double) DIV[i];
                double r = x < 100 ? Math.round(x * 10) / 10.0 : Math.round(x);
                if (r >= 1000 && i > 0) {
                    return "1" + SUF[i - 1];
                }
                return (r == Math.floor(r) ? Long.toString((long) r) : Double.toString(r)) + SUF[i];
            }
        }
        return Long.toString(Math.max(0, v));
    }
}
