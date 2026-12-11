package server.bot.shop;

import client.Character;
import server.bot.BotClock;
import server.bot.BotTalk;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** What a bot has said to one real player about one item, whatever channel it was said on: his last number, his ask, where it stands. In memory, expired when read. */
public final class BotThread {
    public enum Side { BUY, SELL }

    public enum Status { OPEN, AGREED, DONE, DEAD }

    public enum Kind { PAY_IN_WINDOW, VISIT_SHOP, MEET }

    /** What the bot owes next; blocker is why it has not happened. Set by the follow-through code. */
    public static final class Promise {
        public Kind kind;
        public int channel, map, ownerId;
        public long by;
        public String blocker;
    }

    public static final class Topic {
        public int itemId, qty;
        public String sig;
        public Side side;
        public long limit, myOffer, myOfferAt, hisAsk, agreed;
        public BotTalk.Chan myOfferChan, hisAskChan;
        public boolean myFinal;
        public Status status = Status.OPEN;
        public long expires;

        /** Total money, as the bot's own bound: the most he pays / the least he takes. */
        boolean live() {
            return BotClock.now() < expires;
        }
    }

    static final long DAY_MS = 24 * 3_600_000L;
    static final int MAX = 2_000;
    private static final int PAST = 4;
    private static final Map<Long, BotThread> THREADS = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, BotThread> e) {
            return size() > MAX;
        }
    };

    public final int bot, player;
    public Topic topic;
    public final List<Topic> past = new ArrayList<>();
    public Promise promise;
    private final Deque<Said> said = new ArrayDeque<>();

    /** One line either side said to the other, on any channel. */
    public record Said(long at, BotTalk.Chan chan, boolean me, String text) {
    }

    private static final int SAID = 8;

    private BotThread(int bot, int player) {
        this.bot = bot;
        this.player = player;
    }

    private static long key(int bot, int player) {
        return ((long) bot << 32) | (player & 0xffffffffL);
    }

    /** The thread with a live topic, else null. */
    public static synchronized BotThread live(int bot, int player) {
        BotThread t = THREADS.get(key(bot, player));
        if (t != null && t.topic != null && !t.topic.live()) {
            t.drop();
        }
        return t == null || t.topic == null ? null : t;
    }

    /** The topic for this item, new (and the old one kept in `past`) when the item or its signature changed. */
    public static synchronized Topic topic(int bot, int player, int itemId, int qty, String sig, Side side) {
        BotThread t = THREADS.computeIfAbsent(key(bot, player), k -> new BotThread(bot, player));
        if (t.topic != null && !t.topic.live()) {
            t.drop();
        }
        Topic o = t.topic;
        if (o != null && o.itemId == itemId && o.side == side && java.util.Objects.equals(o.sig, sig)) {
            o.qty = qty;
            return o;
        }
        if (o != null) {
            t.past.add(0, o);
            while (t.past.size() > PAST) {
                t.past.remove(PAST);
            }
        }
        Topic n = new Topic();
        n.itemId = itemId;
        n.qty = qty;
        n.sig = sig;
        n.side = side;
        n.expires = BotClock.now() + DAY_MS;
        t.topic = n;
        return n;
    }

    /** The bot said `n` on `chan`: it only moves toward the player (a buyer up, a seller down) while the topic lives. */
    public static synchronized void offered(Topic t, long n, BotTalk.Chan chan, boolean fin) {
        if (n <= 0) {
            return;
        }
        boolean toward = t.myOffer == 0 || (t.side == Side.BUY ? n >= t.myOffer : n <= t.myOffer);
        if (toward) {
            t.myOffer = n;
            t.myOfferChan = chan;
            t.myFinal = fin;
        }
        t.myOfferAt = BotClock.now();
        t.expires = t.myOfferAt + DAY_MS;
    }

    /** A line between the bot and a real player; kept while a deal session or a topic exists for the pair. Same line twice in a row on the same side is one line. */
    public static synchronized void said(Character bot, Character player, BotTalk.Chan chan, boolean me, String text) {
        if (text == null || text.isBlank()) {
            return;
        }
        BotThread t = THREADS.get(key(bot.getId(), player.getId()));
        if (t == null) {
            if (!BotDeal.hasSession(bot, player)) {
                return;
            }
            t = new BotThread(bot.getId(), player.getId());
            THREADS.put(key(bot.getId(), player.getId()), t);
        }
        Said last = t.said.peekLast();
        if (last != null && last.me == me && last.text.equals(text)) {
            return;
        }
        t.said.add(new Said(BotClock.now(), chan, me, text));
        while (t.said.size() > SAID) {
            t.said.poll();
        }
    }

    /** The thread of this pair, topic or not; null when nothing was said under one. */
    public static synchronized BotThread of(int bot, int player) {
        live(bot, player);
        return THREADS.get(key(bot, player));
    }

    public synchronized List<Said> lines() {
        return new ArrayList<>(said);
    }

    /** His last line has no answer from the bot yet. */
    public static synchronized boolean owed(int bot, int player) {
        BotThread t = THREADS.get(key(bot, player));
        return t != null && !t.said.isEmpty() && !t.said.peekLast().me;
    }

    private void drop() {
        topic = null;
    }

    static synchronized void clear() {
        THREADS.clear();
    }
}
