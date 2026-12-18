package server.bot.shop;

import client.Character;
import client.Client;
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
import java.util.concurrent.ConcurrentHashMap;

/**
 * The estimated market price band of every tradeable item, for the client's item tooltip (tools/price-tooltip): the whole table when a character logs in,
 * then only the entries whose shown text changed, every REFRESH_MS. A client without the hook drops the unknown opcode.
 */
public final class PriceTooltip {
    private static final Logger log = LoggerFactory.getLogger(PriceTooltip.class);
    /** Opcode only the edits/price-tooltip.dll client hook reads. */
    public static final short OP = 0x7FFD;
    private static final long REFRESH_MS = 5 * 60_000;
    /** Entries per packet: a client packet holds at most 64 KB (an entry is at most 4 + 2 + 15 bytes). */
    private static final int CHUNK = 2500;
    private static final long[] DIV = {1_000_000_000L, 1_000_000L, 1_000L};
    private static final String[] SUF = {"b", "m", "k"};

    private static volatile Map<Integer, String> table = Map.of();
    private static volatile List<Packet> full = List.of();
    private static volatile int version;
    /** Table version each online character has: a character that missed a delta (channel change) gets the whole table again. */
    private static final Map<Integer, Integer> sent = new ConcurrentHashMap<>();

    private PriceTooltip() {
    }

    public static void start() {
        Thread t = new Thread(() -> {
            while (true) {
                try {
                    refresh();
                } catch (RuntimeException e) {
                    log.warn("Price tooltip refresh failed: {}", e.toString());
                }
                try {
                    Thread.sleep(REFRESH_MS);
                } catch (InterruptedException e) {
                    return;
                }
            }
        }, "price-tooltip");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    /** On login: the whole table unless this character already holds the current version. */
    public static void login(Client c, Character chr, boolean newcomer) {
        if (BotTalk.bot(chr)) {
            return;
        }
        int v = version;
        if (!newcomer && Objects.equals(sent.get(chr.getId()), v)) {
            return;
        }
        full.forEach(c::sendPacket);
        sent.put(chr.getId(), v);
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
        if (delta.isEmpty()) {
            return;
        }
        int v = ++version;
        List<Packet> d = packets(delta);
        for (World w : Server.getInstance().getWorlds()) {
            for (Character chr : w.getPlayerStorage().getAllCharacters()) {
                if (!BotTalk.bot(chr) && sent.containsKey(chr.getId())) {
                    d.forEach(chr::sendPacket);
                    sent.put(chr.getId(), v);
                }
            }
        }
        if (old.isEmpty()) {
            log.info("Price tooltip: {} items priced in {} ms", now.size(), System.currentTimeMillis() - t0);
        }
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
            OutPacket p = new ByteBufOutPacket();
            p.writeShort(OP);
            int n = Math.min(CHUNK, e.size() - i);
            p.writeShort(n);
            for (int j = i; j < i + n; j++) {
                p.writeInt(e.get(j).getKey());
                p.writeString(e.get(j).getValue());
            }
            byte[] b = p.getBytes();
            out.add(b::clone); // the encoder encrypts in place
        }
        return out;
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
