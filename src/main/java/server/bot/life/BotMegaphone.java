package server.bot.life;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import net.packet.OutPacket;
import net.server.channel.handlers.UseCashItemHandler;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.brain.BotBrain;
import server.bot.life.BotHangout.Ad;
import server.bot.life.BotPersona.Archetype;
import server.bot.shop.BotMarket;
import server.bot.shop.BotOrders;
import server.bot.shop.BotWorth;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Bots shout with the megaphones the cash shop sells (Commodity.img, OnSale: megaphone, super, item, triple), bought with their own NX
 * (BotLook.buy) and used through UseCashItemHandler, so everyone sees them. Wording is scripted; MEGAPHONES.md has the rules.
 */
public final class BotMegaphone {
    enum Kind {
        REGULAR(5071000), SUPER(5072000), ITEM(5076000), TRIPLE(5077000);

        final int id;

        Kind(int id) {
            this.id = id;
        }

        boolean world() {
            return this != REGULAR;
        }
    }

    enum Purpose { SELL, BUY, GZ, DRAMA, JOKE, PARTY }

    /** What he says, with which megaphone; item = the shown item of an ITEM megaphone. */
    record Shout(Kind kind, Purpose purpose, List<String> lines, Item item) {
    }

    /** One slot at a time, the next one a jittered mean away. */
    static final class Limiter {
        private final long meanMs;
        private final AtomicLong next = new AtomicLong();

        Limiter(long meanMs) {
            this.meanMs = meanMs;
        }

        boolean open(long now) {
            return now >= next.get();
        }

        boolean claim(long now, Random r) {
            long n = next.get();
            return now >= n && next.compareAndSet(n, now + meanMs / 2 + (long) (r.nextDouble() * meanMs));
        }

        void release(long now) {
            next.set(now);
        }
    }

    // owner decision J7: about one world-wide megaphone a minute; behaviour, not game data: the regular one is rarer, a bot talks again after a while
    static final long WORLD_MEAN_MS = 60_000, REGULAR_MEAN_MS = 300_000;
    static final long BOT_COOL_MS = 20 * 60_000L, BOT_COOL_SPAN_MS = 20 * 60_000L, CHECK_MS = 15_000, CHECK_SPAN_MS = 30_000, RETRY_MS = 5 * 60_000L, MOMENT_MS = 10 * 60_000L;
    static final int MAX_CHARS = 70, MIN_LEVEL = 10, REGULAR_PCT = 50, TRIPLE_PCT = 35, MILESTONE = 10, MILESTONE_FROM = 30;

    static final Limiter WORLD = new Limiter(WORLD_MEAN_MS), REGULAR = new Limiter(REGULAR_MEAN_MS);
    /** Worth a megaphone: tests swap it. */
    static volatile Predicate<Item> highEnd = BotWorth::highEnd;

    private static final UseCashItemHandler USE_CASH = new UseCashItemHandler(null); // megaphones never reach the note service
    private static final Map<Integer, State> STATE = new ConcurrentHashMap<>();

    private static final class State {
        long checkAt, coolUntil, momentAt;
        int momentLevel;
    }

    // SELL BUY GZ DRAMA JOKE PARTY, per archetype CHILL GRINDER MERCHANT SOCIAL SHY JOKER VET FASHION
    private static final int[][] WEIGHT = {
            {2, 1, 2, 2, 3, 2}, {3, 3, 1, 1, 1, 4}, {10, 6, 0, 0, 1, 0}, {1, 1, 5, 4, 3, 5},
            {1, 1, 1, 0, 0, 1}, {1, 1, 2, 4, 8, 2}, {4, 2, 2, 2, 2, 4}, {2, 1, 5, 4, 2, 2}};
    private static final String[] GZ = {"gz me lv{lv} lol", "lv{lv} at last, gz me", "finally lv{lv}, ty for the gz", "lv{lv} woot", "gz to me, lv{lv} :D"};
    private static final String[] JOKE = {"anyone got a spare 1m? asking 4 a friend lol", "S> my sanity, 1m obo", "wtb brain, cheap", "gm plz give me lv200", "lf gf, trade me lol",
            "its not lag, its my gaming chair", "i quit this game. brb", "how many mages to kill a snail? all of them"};
    private static final String[][] DRAMA = {{"some noob ks'd me for 2 hours", "report him pls", "u know who u are"}, {"whoever stole my drop in {map}", "lol u know who u are", "karma is real"},
            {"ppl who dont pay after a trade", "r scammers", "dont trade them"}, {"who keeps ksing at {map}", "get ur own mobs", "so rude"}};
    private static final String[] PARTY = {"LF pt lv {lo}-{hi} @ {map}", "lf party at {map} lv{lo}+ pm me", "need 1 more for pt, lv {lo}-{hi}", "lf pt, lv {lo}-{hi}, pm me"};
    private static final String[] KPQ = {"lf kpq lv 21-30", "LF KPQ lv 21-30 pm me", "need 1 more for kpq lv 21-30"};
    private static final Map<Archetype, String[]> VOICE = Map.of(Archetype.JOKER, new String[]{" xD", " lol", " :P"}, Archetype.SOCIAL, new String[]{" :D", " !!", " ^^"},
            Archetype.FASHION, new String[]{" ~", " ^^", " <3"}, Archetype.CHILL, new String[]{" lol", " kk"}, Archetype.GRINDER, new String[]{" lol"});

    private BotMegaphone() {
    }

    static boolean sells(int itemId) {
        for (Kind k : Kind.values()) {
            if (k.id == itemId) {
                return true;
            }
        }
        return false;
    }

    /** A level milestone is a big moment he may shout about for a while. */
    public static void leveled(Character c, long now) {
        int lv = c.getLevel();
        if (lv >= MILESTONE_FROM && lv % MILESTONE == 0) {
            State s = STATE.computeIfAbsent(c.getId(), id -> new State());
            s.momentAt = now;
            s.momentLevel = lv;
        }
    }

    /** Every tick of a bot; most of the time a single read. */
    public static void tick(Character c, long now) {
        if (!WORLD.open(now) && !REGULAR.open(now)) {
            return;
        }
        State s = STATE.get(c.getId());
        if (s == null) {
            s = STATE.computeIfAbsent(c.getId(), id -> new State());
        }
        if (now < s.checkAt) {
            return;
        }
        Random r = Bot.rng();
        s.checkAt = now + CHECK_MS + r.nextInt((int) CHECK_SPAN_MS);
        if (c.getLevel() <= MIN_LEVEL || now < s.coolUntil || !c.isAlive() || c.getTrade() != null || c.getClient() == null
                || r.nextInt(100) >= BotPersona.of(c).talk()) {
            return;
        }
        Purpose p = purpose(BotPersona.of(c).type(), now - s.momentAt < MOMENT_MS && s.momentAt > 0, r);
        Kind k = kind(p, r);
        Limiter lim = k.world() ? WORLD : REGULAR;
        if (!lim.open(now)) {
            return;
        }
        Shout sh = plan(c, p, k, s.momentLevel, r);
        if (sh == null) {
            s.checkAt = now + RETRY_MS;
            return;
        }
        if (!lim.claim(now, r)) {
            return;
        }
        if (use(c, sh)) {
            s.coolUntil = now + BOT_COOL_MS + r.nextInt((int) BOT_COOL_SPAN_MS);
        } else {
            lim.release(now);
            s.checkAt = now + RETRY_MS;
        }
    }

    static Purpose purpose(Archetype a, boolean moment, Random r) {
        int[] w = WEIGHT[a.ordinal()].clone();
        w[Purpose.GZ.ordinal()] = moment ? w[Purpose.GZ.ordinal()] : 0;
        int total = 0;
        for (int x : w) {
            total += x;
        }
        int x = r.nextInt(total);
        for (int i = 0; i < w.length; i++) {
            if ((x -= w[i]) < 0) {
                return Purpose.values()[i];
            }
        }
        return Purpose.JOKE;
    }

    static Kind kind(Purpose p, Random r) {
        return switch (p) {
            case SELL -> Kind.ITEM;
            case BUY -> Kind.SUPER;
            case DRAMA -> r.nextInt(100) < TRIPLE_PCT ? Kind.TRIPLE : Kind.SUPER;
            default -> r.nextInt(100) < REGULAR_PCT ? Kind.REGULAR : Kind.SUPER;
        };
    }

    /** What he would shout, or null when the purpose has nothing real behind it (an item worth it, a want, a moment). */
    static Shout plan(Character c, Purpose p, Kind k, int momentLevel, Random r) {
        BotMarket m = BotMarket.impl.get();
        BotHangout.Style st = BotHangout.Style.of(c.getId());
        switch (p) {
            case SELL -> {
                for (BotMarket.Offer o : m.sells(c)) {
                    Item it = o.item();
                    if (it != null && highEnd.test(it) && c.getInventory(ItemConstants.getInventoryType(it.getItemId())).getItem(it.getPosition()) == it) {
                        Ad a = BotHangout.ad(st, true, it.getItemId(), o.qty(), o.ask());
                        return a == null ? null : new Shout(Kind.ITEM, p, List.of(a.text()), it);
                    }
                }
                return null;
            }
            case BUY -> {
                List<Ad> wants = new ArrayList<>();
                for (Ad a : BotHangout.ads(c, r)) {
                    if (!a.sell()) {
                        wants.add(a);
                    }
                }
                return wants.isEmpty() ? null : new Shout(k, p, List.of(wants.get(r.nextInt(wants.size())).text()), null);
            }
            default -> {
                return new Shout(k, p, say(c, p, k, momentLevel, r), null);
            }
        }
    }

    static List<String> say(Character c, Purpose p, Kind k, int momentLevel, Random r) {
        int lv = c.getLevel();
        String map = c.getMap() == null ? "" : c.getMap().getMapName();
        List<String> lines = switch (p) {
            case GZ -> List.of(GZ[r.nextInt(GZ.length)].replace("{lv}", String.valueOf(momentLevel)));
            case JOKE -> List.of(JOKE[r.nextInt(JOKE.length)]);
            case DRAMA -> List.of(DRAMA[r.nextInt(DRAMA.length)]).stream().map(l -> l.replace("{map}", map)).toList();
            default -> List.of(party(lv, map, r));
        };
        if (k != Kind.TRIPLE && lines.size() > 1) {
            String one = String.join(", ", lines);
            lines = List.of(one.length() <= MAX_CHARS ? one : lines.get(0));
        }
        String[] tail = VOICE.get(BotPersona.of(c).type());
        List<String> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            String l = lines.get(i);
            if (i == lines.size() - 1 && tail != null && r.nextBoolean() && l.length() + 4 <= MAX_CHARS) {
                l += tail[r.nextInt(tail.length)];
            }
            out.add(l.length() <= MAX_CHARS ? l : l.substring(0, MAX_CHARS));
        }
        return out;
    }

    private static String party(int lv, String map, Random r) {
        if (lv >= 21 && lv <= 30 && r.nextBoolean()) {
            return KPQ[r.nextInt(KPQ.length)];
        }
        return PARTY[r.nextInt(PARTY.length)].replace("{lo}", String.valueOf(Math.max(1, lv - 5))).replace("{hi}", String.valueOf(lv + 5)).replace("{map}", map);
    }

    /** The megaphone he holds, else one bought with his own NX (the permit he saves for stays); null when he can't pay. */
    static Item stock(Character c, Kind k) {
        Item have = c.getInventory(InventoryType.CASH).findById(k.id);
        if (have != null) {
            return have;
        }
        int sn = BotLook.snFor(k.id, BotLook.spare(c));
        return sn < 0 || BotLook.buy(c, sn) == null ? null : c.getInventory(InventoryType.CASH).findById(k.id);
    }

    /** UseCashItemHandler with the packet the client sends for that megaphone; true when one megaphone was used up. */
    static boolean use(Character c, Shout sh) {
        Kind k = sh.kind();
        Item mega = stock(c, k);
        if (mega == null) {
            return false;
        }
        int before = c.getItemQuantity(k.id, false);
        OutPacket o = BotActs.cashItem(mega.getPosition(), k.id);
        switch (k) {
            case REGULAR -> o.writeString(sh.lines().get(0));
            case SUPER -> {
                o.writeString(sh.lines().get(0));
                o.writeByte(ear(sh));
            }
            case ITEM -> {
                o.writeString(sh.lines().get(0));
                o.writeByte(ear(sh));
                o.writeByte(sh.item() == null ? 0 : 1);
                if (sh.item() != null) {
                    o.writeInt(ItemConstants.getInventoryType(sh.item().getItemId()).getType());
                    o.writeInt(sh.item().getPosition());
                }
            }
            case TRIPLE -> {
                o.writeByte(sh.lines().size());
                sh.lines().forEach(o::writeString);
                o.writeByte(ear(sh));
            }
        }
        USE_CASH.handlePacket(BotPackets.in(o), c.getClient());
        if (c.getItemQuantity(k.id, false) >= before) {
            return false;
        }
        String text = String.join(" / ", sh.lines());
        if (sh.purpose() == Purpose.SELL || sh.purpose() == Purpose.BUY) {
            BotOrders.post(c, sh.lines().get(0));
        }
        BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), k.id, 0, 0, text);
        return true;
    }

    // a trade ad invites whispers
    private static int ear(Shout sh) {
        return sh.purpose() == Purpose.SELL || sh.purpose() == Purpose.BUY ? 1 : 0;
    }
}
