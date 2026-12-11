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

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * Bots shout with the megaphones the cash shop sells (Commodity.img, OnSale: megaphone, super, item, triple, avatar messengers), bought with their own NX
 * (BotLook.buy) and used through UseCashItemHandler, so everyone sees them. Wording is scripted; MEGAPHONES.md has the rules.
 */
public final class BotMegaphone {
    enum Kind {
        REGULAR(5071000), SUPER(5072000), ITEM(5076000), TRIPLE(5077000),
        AVATAR_FIRE(5390000), AVATAR_CLOUD(5390001), AVATAR_HEART(5390002), AVATAR_TIGER(5390005), AVATAR_ROAR(5390006);

        final int id;

        Kind(int id) {
            this.id = id;
        }

        boolean world() {
            return this != REGULAR;
        }

        boolean avatar() {
            return id / 10000 == 539;
        }
    }

    enum Purpose { SELL, KIND }

    /** What he says, with which megaphone; item = the shown item of an ITEM megaphone. */
    record Shout(Kind kind, Purpose purpose, List<String> lines, Item item) {
    }

    /** One slot at a time, the next one a jittered mean away. */
    static final class Limiter {
        private final long minMs, spanMs;
        private final AtomicLong next = new AtomicLong();

        Limiter(long meanMs) {
            this(meanMs / 2, meanMs);
        }

        Limiter(long minMs, long spanMs) {
            this.minMs = minMs;
            this.spanMs = spanMs;
        }

        boolean open(long now) {
            return now >= next.get();
        }

        boolean claim(long now, Random r) {
            long n = next.get();
            return now >= n && next.compareAndSet(n, now + minMs + (long) (r.nextDouble() * spanMs));
        }

        void release(long now) {
            next.set(now);
        }

        void hold(long until) {
            next.accumulateAndGet(until, Math::max);
        }
    }

    // owner decision J7: about one world-wide megaphone a minute; behaviour, not game data: the regular one is rarer, a bot talks again after a while
    static final long WORLD_MEAN_MS = 60_000, REGULAR_MEAN_MS = 300_000;
    static final long BOT_COOL_MS = 20 * 60_000L, BOT_COOL_SPAN_MS = 20 * 60_000L, CHECK_MS = 15_000, CHECK_SPAN_MS = 30_000, RETRY_MS = 5 * 60_000L, SPACING_MS = 30_000;
    static final int MAX_CHARS = 70, MIN_LEVEL = 10, REGULAR_PCT = 50, AVATAR_PCT = 8, KIND_PCT = 15;

    // owner: the kind ones ("happy mapling") once in a while, 15 to 30 minutes apart world-wide
    static final long KIND_MIN_MS = 15 * 60_000L, KIND_SPAN_MS = 15 * 60_000L;
    static final Limiter WORLD = new Limiter(WORLD_MEAN_MS), REGULAR = new Limiter(REGULAR_MEAN_MS), KIND_GATE = new Limiter(KIND_MIN_MS, KIND_SPAN_MS);
    /** Worth a megaphone: tests swap it. */
    static volatile Predicate<Item> highEnd = BotWorth::highEnd;

    private static final UseCashItemHandler USE_CASH = new UseCashItemHandler(null); // megaphones never reach the note service
    private static final Map<Integer, State> STATE = new ConcurrentHashMap<>();

    private static final class State {
        long checkAt, coolUntil;
    }

    private static final String[] KIND = {"have a nice day everyone", "i love maplestory", "happy mapling all :)", "gl with ur drops everyone", "have fun all ^^",
            "hope ur all having a good day", "be nice to each other pls :)", "love this game so much", "stay safe out there everyone", "good luck on ur scrolls all"};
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
        Purpose p = purpose(r);
        if (p == Purpose.KIND && !KIND_GATE.open(now)) {
            return;
        }
        Kind k = kind(p, r);
        Limiter lim = k.world() ? WORLD : REGULAR;
        if (!lim.open(now)) {
            return;
        }
        Shout sh = plan(c, p, k, r);
        if (sh == null) {
            s.checkAt = now + RETRY_MS;
            return;
        }
        lim = sh.kind().world() ? WORLD : REGULAR;
        if (!lim.claim(now, r)) {
            return;
        }
        if (p == Purpose.KIND && !KIND_GATE.claim(now, r)) {
            lim.release(now);
            return;
        }
        if (use(c, sh)) {
            (lim == WORLD ? REGULAR : WORLD).hold(now + SPACING_MS);
            s.coolUntil = now + BOT_COOL_MS + r.nextInt((int) BOT_COOL_SPAN_MS);
        } else {
            lim.release(now);
            if (p == Purpose.KIND) {
                KIND_GATE.release(now);
            }
            s.checkAt = now + RETRY_MS;
        }
    }

    static Purpose purpose(Random r) {
        return r.nextInt(100) < KIND_PCT ? Purpose.KIND : Purpose.SELL;
    }

    static Kind kind(Purpose p, Random r) {
        if (p == Purpose.SELL) {
            return Kind.ITEM;
        }
        if (r.nextInt(100) < AVATAR_PCT) {
            Kind[] avatars = Arrays.stream(Kind.values()).filter(Kind::avatar).toArray(Kind[]::new);
            return avatars[r.nextInt(avatars.length)];
        }
        return r.nextInt(100) < REGULAR_PCT ? Kind.REGULAR : Kind.SUPER;
    }

    /** What he would shout, or null when the purpose has nothing real behind it (an item worth it). */
    static Shout plan(Character c, Purpose p, Kind k, Random r) {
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
            default -> {
                return new Shout(k, p, List.of(say(c, r)), null);
            }
        }
    }

    static String say(Character c, Random r) {
        String l = KIND[r.nextInt(KIND.length)];
        String[] tail = VOICE.get(BotPersona.of(c).type());
        return tail != null && r.nextBoolean() && l.length() + 4 <= MAX_CHARS ? l + tail[r.nextInt(tail.length)] : l;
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
            default -> {
                for (int i = 0; i < 4; i++) {
                    o.writeString(i < sh.lines().size() ? sh.lines().get(i) : "");
                }
                o.writeByte(ear(sh));
            }
        }
        USE_CASH.handlePacket(BotPackets.in(o), c.getClient());
        if (c.getItemQuantity(k.id, false) >= before) {
            return false;
        }
        String text = String.join(" / ", sh.lines());
        if (sh.purpose() == Purpose.SELL) {
            BotOrders.post(c, sh.lines().get(0));
        }
        BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), k.id, 0, 0, text);
        return true;
    }

    // a trade ad invites whispers
    private static int ear(Shout sh) {
        return sh.purpose() == Purpose.SELL ? 1 : 0;
    }
}
