package server.bot.shop;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import constants.inventory.ItemConstants;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.brain.BotBrain;
import server.bot.brain.BotRelation;
import server.bot.brain.BotVoice;
import server.bot.life.BotTravel;
import server.bot.life.BotTravelMap;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import server.bot.shop.BotTrade.In;
import server.bot.shop.BotTrade.Out;
import tools.PacketCreator;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Trade lines in chat, bots answering orders, the whisper haggle. Code decides; the LLM only words a haggle reply. */
public final class BotTradeChat {
    // behaviour, not game data
    static final long DELAY_MIN = 5_000, DELAY_MAX = 25_000; // a bot answers an order this long after he first reads it
    static final long SPACING_MS = 10_000;                     // between two bots answering one order
    static final int ORDER_MAX = 3;                            // bots answering one order
    static final long TIMEOUT_MS = 60_000;                     // silence ends a conversation
    static final long WAIT_MS = 5 * 60_000L;                   // he waits this long for the partner to come
    static final long WINDOW_MS = 10 * 60_000L;                // BotSocial: 3 whispers per player per 10 min
    static final int WINDOW_MAX = 3;
    static final long BACKOFF_MS = 2 * 60 * 60_000L;           // BotSocial.BACKOFF_MS
    static final int LIST_MAX = 3;
    static final double SNIPE = 0.75; // a quarter under fair is a steal
    static final long BARGAIN_SPAN = 5_000; // a price he takes: answered within this much of DELAY_MIN
    // bot_event MAP rows (via PORTAL): 3/4 of portal legs take under 30 s, so 3 legs keep a trip under about 2 min
    static final int MEET_MAX_LEGS = 3;

    private static final Pattern HAVE = Pattern.compile("\\bwhat (do )?(you|u|ya) (have|got|sell\\w*)\\b|\\bwhat(s| is) for sale\\b|\\banything for sale\\b");
    private static final Pattern NEED = Pattern.compile("\\bwhat (do )?(you|u|ya) (need|want|buy\\w*)\\b|\\b(you|u) (need|want) anything\\b|\\blooking for anything\\b");
    private static final Pattern NUM = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*([km])?(?![a-z])");

    enum State { ASKED, APPROACHED, TERMS, AGREED, MET }

    private static final class Convo {
        final Character bot, partner;
        final boolean mine; // he whispered first, answering an order
        State st;
        Order origin;
        BotMarket.Interest in;
        BotTrade.Talk talk;
        long lo, hi, typo;
        boolean declined, told, cantTold;
        volatile boolean map; // he answers in the channel the player used: map chat stays map chat
        volatile long at = BotClock.now();

        Convo(Character bot, Character partner, boolean mine) {
            this.bot = bot;
            this.partner = partner;
            this.mine = mine;
            st = mine ? State.APPROACHED : State.ASKED;
        }
    }

    private static final class Pick {
        long last, lastSent;
        int sent;
        final Set<Integer> seen = new HashSet<>();
        final Map<Integer, Long> due = new HashMap<>();
    }

    private record Pending(Character who, String text) {
    }

    private static final Map<Integer, Convo> CONVOS = new ConcurrentHashMap<>();     // by bot id
    private static final Map<Integer, Pending> WAITING = new ConcurrentHashMap<>();  // by bot id: the second whisperer
    private static final Map<Long, Pick> PICKS = new ConcurrentHashMap<>();          // by order id
    private static final Map<Long, Long> MUTED = new ConcurrentHashMap<>();          // bot+player -> until
    private static final Map<Integer, BotDeal.Terms> TERMS = new ConcurrentHashMap<>();     // by bot id: agreed, not met yet
    private static final Map<Integer, ArrayDeque<Long>> STARTS = new ConcurrentHashMap<>(); // player -> whispers bots started

    /** Tests turn the model off: templates only. */
    static boolean words = true;

    private BotTradeChat() {
    }

    /** True = a trade line, handled here; the brain never sees it. */
    public static boolean heard(Character speaker, String text, BotBrain.Chat chat, Character target) {
        if (chat == BotBrain.Chat.MAP) {
            for (Bot b : BotRoster.bots()) { // he is already talking to this player: the answer is for him, whisper or not
                Character c = b.bot;
                if (c != null && c != speaker && talking(c, speaker) && (trade(text) || number(text.toLowerCase()) != null || BotTradeText.readKeywords(text) != In.CHAT)) {
                    channel(c, speaker, true);
                    go(() -> whispered(c, speaker, text));
                    return true;
                }
            }
            List<Order> posted = BotOrders.post(speaker, text);
            BotAdLog.posted(speaker, text, posted);
            for (Bot b : BotRoster.bots()) { // named: that bot answers now, the others only by the board
                Character c = b.bot;
                if (!posted.isEmpty() && c != null && c != speaker && c.getMap() == speaker.getMap()
                        && Pattern.compile("(?i)\\b" + Pattern.quote(c.getName()) + "\\b").matcher(text).find()) {
                    posted.forEach(o -> PICKS.computeIfAbsent(o.id(), k -> new Pick()).seen.add(c.getId()));
                    pending(c, speaker, true);
                    go(() -> whispered(c, speaker, text));
                }
            }
            return !posted.isEmpty();
        }
        if (chat != BotBrain.Chat.WHISPER || target == null || !BotRoster.BOTS.containsKey(target.getId())) {
            return false;
        }
        Convo v = live(target);
        Pending w = WAITING.get(target.getId());
        boolean ours = v != null && v.partner.getId() == speaker.getId() || w != null && w.who().getId() == speaker.getId();
        if (!ours && !trade(text)) {
            return false;
        }
        Long until = MUTED.get(key(target, speaker));
        if (!ours && until != null && BotClock.now() < until) {
            return true;
        }
        channel(target, speaker, false);
        go(() -> whispered(target, speaker, text));
        return true;
    }

    /** The channel the player's line came in on: his conversation with this bot is answered there. */
    private static void channel(Character bot, Character who, boolean map) {
        Convo v = CONVOS.get(bot.getId());
        if (v != null && v.partner.getId() == who.getId()) {
            v.map = map;
        }
        pending(bot, who, map);
    }

    private static final Map<Integer, Boolean> LAST_MAP = new ConcurrentHashMap<>();

    /** A conversation that starts next answers in this channel. */
    private static void pending(Character bot, Character who, boolean map) {
        LAST_MAP.put(bot.getId() * 31 + who.getId(), map);
    }

    /** An order read from free text (BotRequests), answered in the channel it came in on. */
    static void order(Character bot, Character who, boolean map, Order o) {
        pending(bot, who, map);
        order(bot, who, o);
    }

    static void order(Character bot, Character who, Order o) {
        go(() -> {
            Convo v = live(bot);
            boolean map = LAST_MAP.getOrDefault(bot.getId() * 31 + who.getId(), false);
            if (BotRelation.get(bot.getId(), who.getId()).scammer()) {
                reply(bot, who, map, BotRelation.refusal(Bot.rng()));
            } else if (v != null && v.partner.getId() != who.getId()) {
                reply(bot, who, map, "1 sec, trading");
            } else if (v == null && !BotDeal.free(bot)) {
                reply(bot, who, map, busyLine(bot));
            } else {
                if (v == null) {
                    v = new Convo(bot, who, false);
                    CONVOS.put(bot.getId(), v);
                }
                v.map = map;
                v.at = BotClock.now();
                open(v, o);
            }
        });
    }

    /** He has an open conversation with this player (a second whisperer waiting counts). */
    static boolean talking(Character bot, Character who) {
        Convo v = live(bot);
        Pending w = WAITING.get(bot.getId());
        return v != null && v.partner.getId() == who.getId() || w != null && w.who().getId() == who.getId();
    }

    /** Skips orders posted by a bot when c is a bot: BotBrowse answers those through BotDeal.between. */
    public static void scan(Bot b, Character c, long now) {
        if (BotAdLog.live()) {
            BotAdLog.flush(now);
            String why = CONVOS.containsKey(c.getId()) || WAITING.containsKey(c.getId()) ? "talking" : leashed(b) ? "leashed" : BotDeal.free(c) ? null : BotDeal.why(c) != null ? BotDeal.why(c) : "trade";
            if (why != null) {
                BotAdLog.busy(c, BotOrders.open(c.getClient().getChannel(), c.getMapId(), now), why);
            }
        }
        Convo v = CONVOS.get(c.getId());
        if (v != null) {
            go(() -> tick(v));
            return;
        }
        if (WAITING.containsKey(c.getId())) {
            go(() -> next(c));
            return;
        }
        if (leashed(b) || !BotDeal.free(c)) {
            return;
        }
        PICKS.values().removeIf(p -> now - p.last > BotOrders.EXPIRY_MS);
        for (Order o : BotOrders.open(c.getClient().getChannel(), c.getMapId(), now)) {
            if (o.bot() || o.posterId() == c.getId()) {
                continue;
            }
            Character poster = c.getMap().getCharacterById(o.posterId());
            Pick p = PICKS.computeIfAbsent(o.id(), k -> new Pick());
            synchronized (p) {
                p.last = now;
                if (poster == null || p.seen.contains(c.getId())) {
                    continue;
                }
                Long due = p.due.get(c.getId());
                if (due == null) {
                    if (!wanted(c, o)) {
                        p.seen.add(c.getId());
                        BotAdLog.ignored(o, c, BotMarket.impl.get().why(c, o));
                    } else {
                        long wait = bargain(c, o) ? DELAY_MIN + (long) (Bot.rng().nextDouble() * BARGAIN_SPAN) : DELAY_MIN + (long) (Bot.rng().nextDouble() * (DELAY_MAX - DELAY_MIN));
                        p.due.put(c.getId(), now + wait);
                    }
                    continue;
                }
                if (p.sent >= ORDER_MAX) {
                    p.seen.add(c.getId());
                    BotAdLog.ignored(o, c, "enough answered");
                    continue;
                }
                if (now < due || p.sent > 0 && now - p.lastSent < SPACING_MS) {
                    continue;
                }
                if (!mayStart(c, poster, now)) {
                    BotAdLog.ignored(o, c, "cooldown");
                    continue;
                }
                p.sent++;
                p.lastSent = now;
                p.seen.add(c.getId());
            }
            STARTS.computeIfAbsent(poster.getId(), k -> new ArrayDeque<>()).addLast(now);
            Item own = o.side() == Side.BUY ? BotMarket.impl.get().sells(c).stream().map(BotMarket.Offer::item).filter(i -> BotPlan.tradeable(i) && o.target().fits(i.getItemId())).findFirst().orElse(null) : null;
            if (o.side() == Side.SELL || own != null) { // same map: he walks up and invites, the haggle is in the window; no invite possible = one short whisper
                if (BotDeal.approach(c, poster, own != null ? 0 : o.price() * (o.each() ? Math.max(1, o.qty()) : 1), own)) {
                    BotAdLog.reacted(o, c, BotAdLog.WALK, "walk and invite");
                    BotVoice.map(c, own != null ? "got " + name(own.getItemId()) : o.target().ids().size() == 1 ? "ill take " + name(o.target().ids().iterator().next()) : "lemme see");
                } else {
                    BotAdLog.reacted(o, c, BotAdLog.WHISPER, "whisper");
                    whisper(c, poster, poster.getTrade() != null ? "in a trade? invite me after" : "ping me when ur free to trade");
                }
                return;
            }
            Convo n = new Convo(c, poster, true);
            n.origin = o;
            BotAdLog.reacted(o, c, BotAdLog.WHISPER, "whisper");
            CONVOS.put(c.getId(), n);
            go(() -> open(n, o));
            return;
        }
    }

    // ---- whispers ----

    private static boolean trade(String text) {
        String s = text.toLowerCase();
        return HAVE.matcher(s).find() || NEED.matcher(s).find() || !BotTradeParse.parse(text, false).isEmpty();
    }

    private static void whispered(Character bot, Character who, String text) {
        Convo v = live(bot);
        if (v != null && v.partner.getId() != who.getId()) {
            Pending w = WAITING.get(bot.getId());
            if (w == null || w.who().getId() == who.getId()) {
                WAITING.put(bot.getId(), new Pending(who, text));
            }
            if (w == null) {
                whisper(bot, who, "1 sec, trading");
            }
            return;
        }
        if (v == null) {
            if (BotRelation.get(bot.getId(), who.getId()).scammer()) {
                whisper(bot, who, BotRelation.refusal(Bot.rng()));
                return;
            }
            if (!BotDeal.free(bot)) {
                whisper(bot, who, busyLine(bot));
                return;
            }
            v = new Convo(bot, who, false);
            CONVOS.put(bot.getId(), v);
        }
        said(v, text);
    }

    /** The second whisperer, once the first conversation is over. */
    private static void next(Character bot) {
        if (live(bot) != null || !BotDeal.free(bot)) {
            return;
        }
        Pending w = WAITING.remove(bot.getId());
        if (w != null && w.who().isLoggedinWorld()) {
            whispered(bot, w.who(), w.text());
        }
    }

    private static void said(Convo v, String text) {
        v.at = BotClock.now();
        String s = text.toLowerCase();
        if (v.st == State.MET) {
            return;
        }
        if (BotTradeText.readKeywords(s) == In.CANCEL) {
            end(v);
            return;
        }
        if (v.st == State.AGREED) {
            meetOrGo(v);
            return;
        }
        if (v.declined) {
            whisper(v.bot, v.partner, "no");
            MUTED.put(key(v.bot, v.partner), BotClock.now() + BACKOFF_MS);
            end(v);
            return;
        }
        if (HAVE.matcher(s).find()) {
            List<BotTrade.Priced> list = new ArrayList<>();
            for (BotMarket.Offer f : BotMarket.impl.get().sells(v.bot)) {
                if (list.size() < LIST_MAX && BotPlan.tradeable(f.item())) {
                    list.add(new BotTrade.Priced(f.item(), f.ask()));
                }
            }
            whisper(v.bot, v.partner, BotTradeText.template(new BotTrade.Reply(Out.OFFER_LIST, 0, list)));
            return;
        }
        if (NEED.matcher(s).find()) {
            List<String> names = new ArrayList<>();
            for (BotMarket.Want w : BotMarket.impl.get().wants(v.bot)) {
                if (names.size() < LIST_MAX) {
                    names.add(name(w.target()));
                }
            }
            whisper(v.bot, v.partner, names.isEmpty() ? "nothing rn" : "looking for " + String.join(", ", names));
            return;
        }
        In k = BotTradeText.readKeywords(s);
        boolean answer = (k == In.ACCEPT || k == In.REJECT) && text.trim().split("\\s+").length <= 3; // "ok deal" answers his price, "deal" is not an item
        for (Order o : answer ? List.<Order>of() : BotTradeParse.parse(text, false)) {
            BotOrders.Target t = o.target();
            boolean named = !t.ids().isEmpty() || t.cat() != BotOrders.Cat.NONE && t.cat() != BotOrders.Cat.UNKNOWN;
            if (named && (v.in == null || !t.fits(v.in.itemId()))) {
                Side side = v.origin != null && (o.side() == Side.TRADE || o.side() == Side.PRICE_CHECK && v.talk == null) ? v.origin.side() : o.side();
                open(v, new Order(0, v.partner.getId(), v.partner.getName(), false, side, t, o.qty(), o.price(), o.each(), o.openToOffers(),
                        v.partner.getClient().getChannel(), v.partner.getMapId(), BotClock.now(), o.raw()));
                return;
            }
        }
        if (v.talk != null) {
            haggle(v, s, text);
        }
    }

    /** First words on an order: interest -> the opening number; a generic one -> which ones; a price check -> his band. */
    private static void open(Convo v, Order o) {
        BotMarket m = BotMarket.impl.get();
        if (o.side() == Side.PRICE_CHECK) {
            Item it = item(o.target().ids().stream().findFirst().orElse(0), Math.max(1, o.qty()));
            if (it == null) {
                end(v);
                return;
            }
            BotTrade.Band b = m.price(v.bot, it, Side.SELL);
            whisper(v.bot, v.partner, "prob " + fmt(b.floor()) + "-" + fmt(b.ceil()));
            return;
        }
        if (!o.target().ids().isEmpty() && o.target().ids().stream().noneMatch(id -> tradeable(id))) {
            if (!v.cantTold) {
                v.cantTold = true;
                whisper(v.bot, v.partner, "cant trade that one");
            }
            return;
        }
        BotMarket.Interest in = m.interest(v.bot, o);
        boolean crazy = in == null && retry(v.bot, o) && (in = m.interest(v.bot, unpriced(o))) != null;
        if (in == null) {
            String line = generic(v.bot, o);
            whisper(v.bot, v.partner, line != null ? line : o.side() == Side.BUY ? "dont have that" : "nah im good");
            if (line == null) {
                end(v);
            }
            return;
        }
        v.in = in;
        v.st = State.TERMS;
        v.talk = new BotTrade.Talk(BotTrade.trader(v.bot.getId()), BotTrade.REAL, BotDeal.memory(v.bot, v.partner), v.bot.getJob().getId(),
                new BotTrade.Asker(v.partner.getJob().getId(), v.partner.getLevel(), List.of()), List.of(), List.of());
        if (in.side() == Side.SELL) {
            v.talk.bundle.add(in.item());
            v.talk.ask = BotTrade.roundDown(in.open());
            v.talk.floor = in.limit();
        } else {
            v.talk.buy(in.open(), in.limit());
        }
        BotMerchant.pace(v.bot, v.talk);
        v.lo = Math.min(in.open(), in.limit());
        v.hi = Math.max(in.open(), in.limit());
        if (o.price() > 0 && !crazy) { // their named price is their first offer
            long named = o.each() ? o.price() * Math.max(1, in.qty()) : o.price();
            if (in.side() == Side.BUY && steal(v.bot, in, named)) {
                v.talk.ask = Math.max(v.talk.ask, named); // a steal is taken as named, not haggled down
            }
            move(v, BotTrade.Move.offer(o.each() ? o.price() * Math.max(1, in.qty()) : o.price()), o.raw());
            return;
        }
        String pre = !crazy ? "" : o.side() == Side.SELL ? "too much, " : "too low, ";
        whisper(v.bot, v.partner, pre + name(in.itemId()) + "? "
                + say(BotTrade.Reply.of(in.side() == Side.SELL ? Out.QUOTE : Out.COUNTER, v.talk.ask), v.bot, o.raw()));
    }

    /** A price this far under fair that he buys at once. */
    private static boolean steal(Character bot, BotMarket.Interest in, long named) {
        long fair = Math.round(BotPrices.fair(in.item()) * BotPlan.units(bot, in.itemId(), Math.max(1, in.qty())));
        return named <= SNIPE * fair && named <= in.limit();
    }

    /** The named price is one he takes as it stands: a snipe is quick. */
    private static boolean bargain(Character bot, Order o) {
        BotMarket.Interest in = o.price() > 0 ? BotMarket.impl.get().interest(bot, o) : null;
        return in != null && o.price() * (o.each() ? Math.max(1, o.qty()) : 1) <= in.limit();
    }

    /** He would answer this order: interested (at its price or, a crazy one, at his own), or a generic one he can list for. */
    private static boolean wanted(Character bot, Order o) {
        BotMarket m = BotMarket.impl.get();
        return m.interest(bot, o) != null || retry(bot, o) && m.interest(bot, unpriced(o)) != null || generic(bot, o) != null;
    }

    /** A generic order ("selling scrolls", "lf pots"): which ones, with his wants or what he has; null = nothing for it. */
    private static String generic(Character bot, Order o) {
        if (!o.target().ids().isEmpty()) {
            return null;
        }
        BotMarket m = BotMarket.impl.get();
        List<String> names = new ArrayList<>();
        if (o.side() == Side.SELL) {
            for (BotMarket.Want w : m.wants(bot)) {
                if (names.size() < LIST_MAX && (w.target().cat() == o.target().cat() || o.target().cat() == BotOrders.Cat.UNKNOWN)) {
                    names.add(name(w.target()));
                }
            }
            return names.isEmpty() ? null : "which ones? need " + String.join(", ", names);
        }
        if (o.side() == Side.BUY) {
            for (BotMarket.Offer f : m.sells(bot)) {
                if (names.size() < LIST_MAX && o.target().fits(f.item().getItemId()) && BotPlan.tradeable(f.item())) {
                    names.add(name(f.item().getItemId()) + " " + fmt(f.ask()));
                }
            }
            return names.isEmpty() ? null : "got " + String.join(", ", names);
        }
        return null;
    }

    /** A priced order he does not take at its price may still be answered at his own, but a merchant never sells into a low bid. */
    private static boolean retry(Character bot, Order o) {
        return o.price() > 0 && !(o.side() == Side.BUY && BotMerchant.is(bot.getId()));
    }

    private static Order unpriced(Order o) {
        return new Order(o.id(), o.posterId(), o.posterName(), o.bot(), o.side(), o.target(), o.qty(), 0, o.each(), o.openToOffers(),
                o.channel(), o.mapId(), o.at(), o.raw());
    }

    private static void haggle(Convo v, String s, String text) {
        double[] n = number(s);
        if (v.typo > 0) {
            long t = v.typo;
            v.typo = 0;
            if (n == null && BotTradeText.readKeywords(s) == In.ACCEPT) {
                move(v, BotTrade.Move.offer(t), text);
                return;
            }
        }
        if (n != null && n[1] == 0 && typo(v, n[0])) {
            return;
        }
        In k = BotTradeText.readKeywords(s);
        long mesos = n == null ? -1 : (long) n[0];
        if (mesos > 0 && k != In.ACCEPT && k != In.REJECT) {
            move(v, BotTrade.Move.offer(mesos), text);
        } else if (k == In.ACCEPT || k == In.REJECT) {
            move(v, BotTrade.Move.of(k), text);
        } else if (BotTradeText.readKeywords(s) == In.ASK_PRICE) {
            whisper(v.bot, v.partner, say(BotTrade.Reply.of(Out.QUOTE, v.talk.ask), v.bot, text));
        }
    }

    /** "5" for 5m: a bare amount far under his band whose x1,000,000 or x1,000 reading lands in it is asked back, not haggled. */
    private static boolean typo(Convo v, double n) {
        if (n * 2 >= v.lo) {
            return false;
        }
        for (long k : new long[]{1_000_000, 1_000}) {
            long x = Math.round(n * k);
            if (x * 2 >= v.lo && x <= v.hi * 2) {
                v.typo = x;
                whisper(v.bot, v.partner, fmt(x) + "?");
                return true;
            }
        }
        return false;
    }

    /** {amount, 1 if it had k/m or commas}; null = no number. */
    private static double[] number(String s) {
        Matcher m = NUM.matcher(s.replace(",", ""));
        if (!m.find()) {
            return null;
        }
        double n = Double.parseDouble(m.group(1));
        String u = m.group(2);
        boolean marked = u != null || s.matches("(?s).*\\d,\\d.*");
        return new double[]{u == null ? n : n * (u.equals("k") ? 1_000 : 1_000_000), marked ? 1 : 0};
    }

    private static void move(Convo v, BotTrade.Move m, String text) {
        v.talk.playerFinal = BotTradeText.isFinal(text);
        BotTrade.Reply r = v.talk.move(m);
        switch (r.kind()) {
            case ACCEPT -> agreed(v, r.price(), text);
            case DECLINE -> {
                v.declined = true;
                whisper(v.bot, v.partner, say(r, v.bot, text));
            }
            case QUOTE, COUNTER, FINAL -> whisper(v.bot, v.partner, say(r, v.bot, text));
            default -> {
            }
        }
    }

    private static void agreed(Convo v, long price, String text) {
        BotMarket.Interest in = v.in;
        BotDeal.Terms t = new BotDeal.Terms(in.side(), in.itemId(), in.qty(), price);
        String no = cant(v.bot, t);
        if (no != null) {
            whisper(v.bot, v.partner, no);
            end(v);
            return;
        }
        whisper(v.bot, v.partner, say(BotTrade.Reply.of(Out.ACCEPT, price), v.bot, text));
        v.st = State.AGREED;
        TERMS.put(v.bot.getId(), t);
        meetOrGo(v);
    }

    /** His side holds before he says yes: mesos and bag space when buying, the item when selling. */
    private static String cant(Character bot, BotDeal.Terms t) {
        if (t.side() == Side.BUY) {
            if (bot.getMeso() < t.price()) {
                return "not enough mesos rn";
            }
            return InventoryManipulator.checkSpace(bot.getClient(), t.itemId(), t.qty(), "") ? null : "inv full";
        }
        for (InventoryType type : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            for (Item it : bot.getInventory(type)) {
                if (it.getItemId() == t.itemId() && it.getQuantity() >= t.qty()) {
                    return null;
                }
            }
        }
        return "sold it already, sry";
    }

    /** Same map: the deal. Else the partner comes (he names the place), or he goes when the trip is short. */
    private static void meetOrGo(Convo v) {
        Character bot = v.bot, p = v.partner;
        if (!p.isLoggedinWorld()) {
            end(v);
            return;
        }
        if (bot.getMap() == p.getMap()) {
            v.st = State.MET;
            v.at = BotClock.now();
            logAd(v, BotDeal.tied(p) ? -1 : BotAdLog.INVITE, "invite");
            BotDeal.meet(bot, p, TERMS.remove(bot.getId()));
            return;
        }
        if (v.told) {
            return;
        }
        v.told = true;
        int ch = bot.getClient().getChannel();
        if (p.getClient().getChannel() != ch) {
            logAd(v, BotAdLog.WHISPER, "other channel");
            whisper(bot, p, "cc " + ch + "?");
            return;
        }
        Bot b = BotRoster.BOTS.get(bot.getId());
        BotTravel.Node node = BotTravelMap.node(p.getMapId());
        List<BotTravel.Link> route = node == null || !node.mobs().isEmpty() ? null : BotTravelMap.route(bot.getMapId(), p.getMapId(), false);
        if (b != null && !leashed(b) && BotDeal.free(bot) && route != null && route.size() <= MEET_MAX_LEGS) {
            logAd(v, BotAdLog.WALK, "walk");
            whisper(bot, p, "omw");
            b.travel.to(p.getMapId());
            return;
        }
        logAd(v, BotAdLog.WHISPER, "too far");
        whisper(bot, p, "im in " + bot.getMap().getMapName().toLowerCase() + " ch" + ch);
    }

    /** what < 0: he cannot, busy. */
    private static void logAd(Convo v, int what, String note) {
        if (v.origin != null) {
            if (what < 0) {
                BotAdLog.ignored(v.origin, v.bot, "busy");
            } else {
                BotAdLog.reacted(v.origin, v.bot, what, note);
            }
        }
    }

    /** His tick: timeouts, the partner gone or arrived, the deal over. */
    private static void tick(Convo v) {
        if (live(v.bot) != v) {
            return;
        }
        if (v.st == State.AGREED) {
            meetOrGo(v);
        }
    }

    /** His open conversation; one that is over is ended here. */
    private static Convo live(Character bot) {
        Convo v = CONVOS.get(bot.getId());
        if (v == null) {
            return null;
        }
        long idle = BotClock.now() - v.at;
        boolean over = !v.partner.isLoggedinWorld()
                || (v.st == State.AGREED ? idle > WAIT_MS : v.st == State.MET ? BotDeal.free(bot) : idle > TIMEOUT_MS);
        if (over) {
            end(v);
            return null;
        }
        return v;
    }

    private static void end(Convo v) {
        if (CONVOS.remove(v.bot.getId(), v)) {
            TERMS.remove(v.bot.getId());
            if (WAITING.containsKey(v.bot.getId())) {
                go(() -> next(v.bot));
            }
        }
    }

    /** One open conversation a bot started per player, 3 per 10 min, none while backed off. */
    private static boolean mayStart(Character bot, Character player, long now) {
        Long until = MUTED.get(key(bot, player));
        if (until != null && now < until || player.getTrade() != null) {
            return false;
        }
        for (Convo v : CONVOS.values()) {
            if (v.mine && v.partner.getId() == player.getId()) {
                return false;
            }
        }
        ArrayDeque<Long> recent = STARTS.computeIfAbsent(player.getId(), k -> new ArrayDeque<>());
        synchronized (recent) {
            while (!recent.isEmpty() && now - recent.peekFirst() >= WINDOW_MS) {
                recent.pollFirst();
            }
            return recent.size() < WINDOW_MAX;
        }
    }

    /** BotWorld.leashed: following, told to stay, camping, or partied with a real player. */
    private static boolean leashed(Bot b) {
        Character c = b.bot;
        if (c == null || b.leader() != null || b.stay || b.farmSpot != null) {
            return true;
        }
        Party party = c.getParty();
        if (party != null) {
            for (PartyCharacter pc : party.getMembers()) {
                Character m = pc.getPlayer();
                if (m != null && m != c && !(m.getClient() instanceof BotClient)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Why he cannot trade now, as he says it (BotDeal.free is false). */
    static String busyLine(Character bot) {
        if (bot.getEventInstance() != null) {
            return "in pq, after";
        }
        if (bot.getMap().getAllMonsters().stream().anyMatch(m -> m.isAlive() && m.isBoss())) {
            return "bossing, sec";
        }
        return bot.getPlayerShop() != null || bot.getHiredMerchant() != null ? "check my shop" : "busy, 1 sec";
    }

    // ---- words ----

    private static String say(BotTrade.Reply r, Character bot, String text) {
        Convo v = BotMerchant.is(bot.getId()) ? CONVOS.get(bot.getId()) : null;
        String line = v == null || v.talk == null ? null : BotMerchant.line(r, v.talk, Bot.rng());
        if (line != null) {
            return line;
        }
        return words ? BotTradeText.say(r, BotTrade.trader(bot.getId()), text == null ? "" : text) : BotTradeText.template(r);
    }

    private static void whisper(Character bot, Character to, String text) {
        Convo v = CONVOS.get(bot.getId());
        reply(bot, to, v != null && v.partner.getId() == to.getId() && v.map, text);
    }

    private static void reply(Character bot, Character to, boolean map, String text) {
        if (map && bot.getMap() == to.getMap()) {
            BotVoice.map(bot, to, to.getName() + " " + text);
        } else {
            BotVoice.whisper(bot, to, text, 0);
        }
    }

    /** 8m, 1.2m, 900k, 500. */
    static String fmt(long x) {
        if (x >= 1_000_000) {
            return (x % 1_000_000 == 0 ? String.valueOf(x / 1_000_000) : String.valueOf(Math.round(x / 100_000.0) / 10.0)) + "m";
        }
        if (x >= 1_000) {
            return x / 1_000 + "k";
        }
        return String.valueOf(x);
    }

    private static String name(int id) {
        String n = ItemInformationProvider.getInstance().getName(id);
        return n == null ? "that" : n.toLowerCase();
    }

    private static String name(BotOrders.Target t) {
        return t.ids().isEmpty() ? t.cat().name().toLowerCase() + "s" : name(t.ids().iterator().next());
    }

    private static boolean tradeable(int id) {
        Item it = item(id, 1);
        return it != null && BotPlan.tradeable(it);
    }

    private static Item item(int id, int qty) {
        if (id <= 0 || ItemInformationProvider.getInstance().getName(id) == null) {
            return null;
        }
        return ItemConstants.getInventoryType(id) == InventoryType.EQUIP
                ? ItemInformationProvider.getInstance().getEquipById(id) : new Item(id, (short) 0, (short) qty);
    }

    private static long key(Character bot, Character player) {
        return ((long) bot.getId() << 32) | (player.getId() & 0xffffffffL);
    }

    private static void go(Runnable r) {
        BotDeal.run.execute(() -> {
            try {
                r.run();
            } catch (Throwable e) {
                org.slf4j.LoggerFactory.getLogger(BotTradeChat.class).error("[bot] trade chat failed", e);
            }
        });
    }

    static void clear() {
        CONVOS.clear();
        WAITING.clear();
        PICKS.clear();
        MUTED.clear();
        STARTS.clear();
        TERMS.clear();
    }
}
