package server.bot.shop;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.brain.BotVoice;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.Origin;
import server.bot.shop.BotDealFsm.SayKey;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/** The router (3.1: which bot hears a line, a session or a new one) and the crowd (7.4: which bots answer one board order). The talk itself is the machine's (BotDeal). */
public final class BotTradeChat {
    /** Responders (min, max), the first one's delay and the spacing, per kind of ad against one bot's own limit (7.4). */
    enum Tier {
        STEAL(3, 3, 5, 10, 2), FAIR(1, 2, 8, 25, 10), DEAR(1, 1, 15, 40, 0), CRAZY(1, 1, 20, 60, 0),
        SELLER(1, 2, 8, 25, 10), CHECK(1, 2, 5, 20, 8), GENERIC(1, 1, 10, 30, 0);

        final int min, max;
        final long lo, hi, spacing;

        Tier(int min, int max, int loS, int hiS, int spacingS) {
            this.min = min;
            this.max = max;
            this.lo = loS * 1000L;
            this.hi = hiS * 1000L;
            this.spacing = spacingS * 1000L;
        }
    }

    // behaviour, not game data
    static final int ORDER_MAX = 3;                  // the most bots answering one order (STEAL)
    static final long DELAY_MIN = 5_000, DELAY_MAX = 60_000; // the shortest and longest first delay of the table
    static final long CLAIM_MS = 20_000;             // the first responder holds the order this long
    static final long QUEUE_MS = 5 * 60_000L;        // one QUEUE line per player while the bot is busy
    static final long WINDOW_MS = 10 * 60_000L;      // BotSocial: 3 bot-started contacts per player per 10 min
    static final int WINDOW_MAX = 3;
    static final long BACKOFF_MS = 2 * 60 * 60_000L; // BotSocial.BACKOFF_MS
    static final int LIST_MAX = 3;
    static final double SNIPE = 0.75;                // a quarter under fair is a steal
    private static final String[] LATE = {"aw", "too slow", "argh"};
    private static final Pattern TAKE = Pattern.compile("\\b(?:buy|take|want|need|get|taking|buying)\\b.*\\b(?:that|it|this|one)\\b|\\bill buy\\b");

    private static final class Pick {
        long first, last, lastSent;
        int sent, claim;
        long claimAt;
        final double roll = Bot.rng().nextDouble();
        final Set<Integer> seen = new HashSet<>();
        final Map<Integer, Long> due = new HashMap<>();
        final Map<Integer, Tier> tier = new HashMap<>();
    }

    private record Pending(Character who, String text, BotBrain.Chat chat) {
    }

    private static final Map<Long, Pick> PICKS = new ConcurrentHashMap<>();          // by order id
    private static final Map<Long, Long> MUTED = new ConcurrentHashMap<>();          // bot+player -> until
    private static final Map<Long, Long> QUEUED = new ConcurrentHashMap<>();         // bot+player -> QUEUE said until
    private static final Map<Integer, Pending> WAITING = new ConcurrentHashMap<>();  // by bot id: the second player, depth 1
    private static final Map<Integer, ArrayDeque<Long>> STARTS = new ConcurrentHashMap<>(); // player -> contacts bots started
    private static final Map<Integer, Integer> OPENED = new ConcurrentHashMap<>();   // player -> the bot whose open session he got from an order

    /** Tests turn the model off: templates only. */
    static boolean words = true;

    private BotTradeChat() {
    }

    // ---- routing (3.1) ----

    /** A map line on the board: what it parsed to (empty = not an ad). */
    public static List<Order> board(Character speaker, String text) {
        List<Order> posted = BotOrders.post(speaker, text);
        BotAdLog.posted(speaker, text, posted);
        return posted;
    }

    /**
     * One bot a line reached: named / whispered to him (named), or heard on screen while he advertises. True = taken, the brain never sees it:
     * an open session gets every line; else a trade intent opens one; a busy bot says QUEUE once.
     */
    public static boolean heard(Bot b, Character speaker, String text, BotBrain.Chat chat, boolean named, List<Order> posted) {
        Character bot = b.bot;
        if (bot == null || bot == speaker) {
            return false;
        }
        BotTalk.Chan chan = chan(chat);
        if ((named || chat == BotBrain.Chat.WHISPER) && BotShopTalk.whispered(b, speaker, text, chan)) {
            return true;
        }
        if (talk(bot, speaker, text, chat)) {
            BotDeal.noted(bot, speaker, text, chan);
            return false;
        }
        boolean reposted = chat == BotBrain.Chat.MAP && !named && !posted.isEmpty() && posted.stream().allMatch(o -> o.price() <= 0); // his unpriced ad again: nothing new to answer
        if (BotDeal.hasSession(bot, speaker) && !reposted && BotDeal.hear(bot, speaker, text, chan)) {
            return true;
        }
        if (chat != BotBrain.Chat.MAP && chat != BotBrain.Chat.WHISPER || b.leader() == speaker) {
            return false;
        }
        int[] ad = server.bot.life.BotHangout.advertised(bot, BotClock.now());
        if (!named && (ad == null || !posted.isEmpty())) { // an unnamed ad line is the board's (the crowd answers it)
            return false;
        }
        BotDealIntent.Reading r = BotDealIntent.read(text, new BotDealIntent.Ctx(null, null, null, 0, ad == null ? 0 : ad[1], bot.getName()));
        boolean trade = trade(r, text, bot, named, ad != null);
        if (!trade && !taken(bot)) {
            return false;
        }
        if (taken(bot)) {
            queue(bot, speaker, text, chat);
            return true;
        }
        posted.forEach(o -> PICKS.computeIfAbsent(o.id(), k -> new Pick()).seen.add(bot.getId())); // he answers it now, not by the board
        if (muted(bot, speaker)) {
            return true;
        }
        Origin origin = ad != null && !named ? Origin.AD_MINE : chat == BotBrain.Chat.WHISPER ? Origin.WHISPER : Origin.MAP;
        if (!BotDeal.open(bot, speaker, r, chan, origin)) {
            refuse(bot, speaker, chan);
        }
        return true;
    }

    /** A line to his session partner outside the window that is talk, not a trade move (hi, where r u, ok with nothing on the table): the brain answers it, the deal in its prompt. */
    public static boolean talk(Character bot, Character speaker, String text, BotBrain.Chat chat) {
        if (!BotDeal.hasSession(bot, speaker) || bot.getTrade() != null || speaker.getClient() instanceof BotClient || !words || !server.bot.brain.BotBrainLlm.usable(server.bot.brain.BotLlmGateway.Prio.DIRECT)) {
            return false;
        }
        return switch (BotDealIntent.read(text, new BotDealIntent.Ctx(null, null, null, 0, 0, bot.getName())).intent()) {
            case CHITCHAT, UNCLEAR, WHERE, THANKS -> true;
            case ACCEPT, REJECT, WAIT -> !BotDeal.negotiating(bot, speaker);
            default -> false;
        };
    }

    /** The brain's gate: a bot busy with someone else answers QUEUE once and nothing else. True = skip the brain. */
    public static boolean queued(Bot b, Character speaker, String text, BotBrain.Chat chat) {
        Character bot = b.bot;
        if (bot == null) {
            return false;
        }
        if (BotDeal.hasSession(bot, speaker)) {
            return !talk(bot, speaker, text, chat);
        }
        if (!taken(bot)) {
            return false;
        }
        queue(bot, speaker, text, chat);
        return true;
    }

    /** In a window, agreed, or in a session with someone (this player's own session is handled before). */
    private static boolean taken(Character bot) {
        return BotDeal.busy(bot) || "deal".equals(BotDeal.why(bot));
    }

    private static boolean trade(BotDealIntent.Reading r, String text, Character bot, boolean named, boolean advertising) {
        String clean = text.replaceAll("(?i)\\b" + Pattern.quote(bot.getName()) + "\\b[,:]?", " ");
        boolean item = r.slots().item() != null && r.slots().item().matches("\\d+") || resolves(clean);
        Intent i = r.intent();
        return switch (i) {
            case INVITE_ME, ASK_WHAT, ASK_GIFT, BEG_MESOS -> named || advertising;
            case NAME_ITEM, ASK_PRICE, WANT_OFFERS, OFFER, ASK_SHOW, ASK_STATS, ASK_FACT, ASK_MORE, SET_QTY, SWAP, TRUST_FIRST -> item || named && advertising || i == Intent.NAME_ITEM && gotQuestion(r, clean);
            case ACCEPT -> advertising && TAKE.matcher(clean.toLowerCase().replace("'", "")).find();
            default -> false;
        };
    }

    private static final Pattern GOT_Q = Pattern.compile("(?i)^\\s*(?:(?:do )?(?:u|you) )?(?:got|have)\\s+\\S.*\\?\\s*$");

    /** "got glove att 100%?": the reader resolved every word of the item (named() only says NAME_ITEM then), and the line asks for it as a question. */
    private static boolean gotQuestion(BotDealIntent.Reading r, String clean) {
        return r.slots().side() == Side.BUY && r.slots().item() != null && GOT_Q.matcher(clean).find();
    }

    /** The line names an item or a kind of item the parser resolves. */
    private static boolean resolves(String text) {
        for (Order o : BotTradeParse.parse(text, false)) {
            BotOrders.Target t = o.target();
            if (!t.ids().isEmpty() || t.cat() != BotOrders.Cat.NONE && t.cat() != BotOrders.Cat.UNKNOWN) {
                return true;
            }
        }
        return false;
    }

    private static void refuse(Character bot, Character who, BotTalk.Chan chan) {
        if (server.bot.brain.BotRelation.get(bot.getId(), who.getId()).scammer()) {
            BotDeal.say(bot, who, SayKey.SCAM_NO, chan, null);
            return;
        }
        String why = BotDeal.why(bot);
        BotDeal.say(bot, who, "deal".equals(why) || "trade".equals(why) ? SayKey.QUEUE : SayKey.BUSY, chan, null);
    }

    private static void queue(Character bot, Character who, String text, BotBrain.Chat chat) {
        Pending w = WAITING.get(bot.getId());
        if (w != null && w.who().getId() != who.getId()) {
            return; // a third is ignored
        }
        long now = BotClock.now();
        Long until = QUEUED.get(key(bot, who));
        if (until != null && now < until) {
            return;
        }
        QUEUED.put(key(bot, who), now + QUEUE_MS);
        WAITING.put(bot.getId(), new Pending(who, text, chat));
        BotDeal.say(bot, who, SayKey.QUEUE, chan(chat), null);
    }

    static BotTalk.Chan chan(BotBrain.Chat chat) {
        return switch (chat) {
            case MAP -> BotTalk.Chan.MAP;
            case WHISPER -> BotTalk.Chan.WHISPER;
            case PARTY -> BotTalk.Chan.PARTY;
            case BUDDY -> BotTalk.Chan.BUDDY;
            case GUILD -> BotTalk.Chan.GUILD;
        };
    }

    /** A world ad shouted by megaphone: at most 2 bots that want it answer, by whisper (they are far). */
    /** A megaphone line, read like a map ad (one parser for every public line). It invites whispers: up to two bots that can fill it answer, on his map in map chat, else by whisper. world: a super/item/triple megaphone reaches every channel, a plain one only his. */
    public static void megaphone(Character speaker, String text, boolean world) {
        List<Order> os = BotTradeParse.parse(text, true);
        if (os.isEmpty()) {
            BotAdLog.megaphone(speaker, text, null, 0, 0);
            return;
        }
        Order o = os.get(0);
        Order ad = new Order(0, speaker.getId(), speaker.getName(), false, o.side(), o.target(), o.qty(), o.price(), o.each(), o.openToOffers(),
                speaker.getClient().getChannel(), speaker.getMapId(), BotClock.now(), o.raw());
        int able = 0, sent = 0;
        List<Bot> all = new ArrayList<>(BotRoster.bots());
        java.util.Collections.shuffle(all, Bot.rng());
        for (Bot b : all) {
            Character c = b.bot;
            if (sent >= 2) {
                break;
            }
            if (c == null || c == speaker || !world && c.getClient().getChannel() != speaker.getClient().getChannel()
                    || leashed(b) || !BotDeal.free(c) || muted(c, speaker) || tier(c, ad) == null) {
                continue;
            }
            able++;
            boolean here = c.getMap() == speaker.getMap();
            if (!here) {
                BotVoice.prompted(c, speaker); // ponytail: the prompt stays if open() refuses; it only lets this bot whisper him for PROMPT_MS
            }
            if (BotDeal.open(c, speaker, reading(c, ad), here ? BotTalk.Chan.MAP : BotTalk.Chan.WHISPER, Origin.AD_HIS)) {
                sent++;
            }
        }
        BotAdLog.megaphone(speaker, text, ad, able, sent);
    }

    static void mute(Character bot, Character player) {
        MUTED.put(key(bot, player), BotClock.now() + BACKOFF_MS);
    }

    private static boolean muted(Character bot, Character player) {
        Long until = MUTED.get(key(bot, player));
        return until != null && BotClock.now() < until;
    }

    // ---- the crowd (7.4) ----

    /** A resident's tick: his queued second player, then the board orders on his map. Orders posted by a bot are BotBrowse's. */
    public static void scan(Bot b, Character c, long now) {
        if (c == null) { // logged out mid-tick
            return;
        }
        if (BotAdLog.live()) {
            BotAdLog.flush(now);
            String why = leashed(b) ? "leashed" : BotDeal.free(c) ? null : BotDeal.why(c) != null ? BotDeal.why(c) : "trade";
            if (why != null) {
                BotAdLog.busy(c, BotOrders.open(c.getClient().getChannel(), c.getMapId(), now), why);
            }
        }
        Pending w = WAITING.get(c.getId());
        if (w != null && !taken(c) && BotDeal.free(c) && WAITING.remove(c.getId(), w) && w.who().isLoggedinWorld()) {
            heard(b, w.who(), w.text(), w.chat(), true, List.of());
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
            Tier t;
            synchronized (p) {
                p.last = now;
                p.first = p.first == 0 ? now : p.first;
                if (poster == null || p.seen.contains(c.getId())) {
                    continue;
                }
                if ((poster.getPlayerShop() != null || poster.getHiredMerchant() != null) && !BotVoice.mayWhisper(c, poster)) { // an ad answered by whisper is an unprompted whisper: only buddies get it
                    p.seen.add(c.getId());
                    continue;
                }
                Long due = p.due.get(c.getId());
                if (due == null) {
                    Tier mine = tier(c, o);
                    if (mine == null) {
                        p.seen.add(c.getId());
                        BotAdLog.ignored(o, c, BotMarket.impl.get().why(c, o));
                    } else {
                        long wait = mine.lo + (long) (Bot.rng().nextDouble() * (mine.hi - mine.lo));
                        p.tier.put(c.getId(), mine);
                        p.due.put(c.getId(), now + wait);
                    }
                    continue;
                }
                t = p.tier.get(c.getId());
                if (now < due) {
                    continue;
                }
                if (p.sent >= t.min + Math.round(p.roll * (t.max - t.min))) {
                    p.seen.add(c.getId());
                    BotAdLog.ignored(o, c, "enough answered");
                    continue;
                }
                if (p.claim != 0 && p.claim != c.getId() && claimed(p, poster, now)) {
                    if (t == Tier.STEAL) { // too late: the first to arrive got it
                        p.sent++;
                        p.seen.add(c.getId());
                        BotAdLog.ignored(o, c, "late, claimed by " + p.claim);
                        BotVoice.map(c, LATE[Bot.rng().nextInt(LATE.length)]);
                    }
                    continue;
                }
                if (p.sent > 0 && now - p.lastSent < t.spacing) {
                    continue;
                }
                if (!mayStart(c, poster, now)) {
                    BotAdLog.ignored(o, c, "cooldown");
                    continue;
                }
                p.sent++;
                p.lastSent = now;
                p.seen.add(c.getId());
                if (p.claim == 0 || !claimed(p, poster, now)) {
                    p.claim = c.getId();
                    p.claimAt = now;
                }
            }
            STARTS.computeIfAbsent(poster.getId(), k -> new ArrayDeque<>()).addLast(now);
            OPENED.put(poster.getId(), c.getId());
            boolean atShop = poster.getPlayerShop() != null || poster.getHiredMerchant() != null;
            if (BotDeal.open(c, poster, reading(c, o), atShop ? BotTalk.Chan.WHISPER : BotTalk.Chan.MAP, Origin.AD_HIS)) {
                BotAdLog.reacted(o, c, BotAdLog.INVITE, t + (p.claim == c.getId() ? " claimed" : "") + " after " + (now - p.first) / 1000 + "s");
            } else {
                BotAdLog.ignored(o, c, "busy");
            }
            return;
        }
    }

    /** The first responder's hold: 20 s, and for as long as his deal with the poster is still open. */
    private static boolean claimed(Pick p, Character poster, long now) {
        if (now - p.claimAt < CLAIM_MS) {
            return true;
        }
        Bot holder = BotRoster.BOTS.get(p.claim);
        return holder != null && holder.bot != null && BotDeal.hasSession(holder.bot, poster);
    }

    /** The order as the first event of a session: what the ad said, in the reader's terms. */
    private static BotDealIntent.Reading reading(Character bot, Order o) {
        BotMarket.Interest in = BotMarket.impl.get().interest(bot, o);
        String item = in != null && o.target().fits(in.itemId()) ? name(in.itemId()) : label(o.target()); // the one he trades, not the first of a kind
        BotDealFsm.Slots s = new BotDealFsm.Slots(item, Math.max(0, o.qty()), false, o.price(), o.each(), false, false, false, 0, o.side(), o.target().percent() > 0 ? o.target().percent() + "%" : BotDealFsm.Slots.ANY); // "100%" keeps the 10% and 60% of the same name out
        return new BotDealIntent.Reading(o.side() == Side.PRICE_CHECK ? Intent.ASK_PRICE : Intent.NAME_ITEM, s, true);
    }

    /** How this bot rates an order (7.4); null = nothing for him. */
    private static Tier tier(Character bot, Order o) {
        BotMarket m = BotMarket.impl.get();
        if (o.side() == Side.PRICE_CHECK) {
            return o.target().ids().stream().anyMatch(BotTradeChat::tradeable) ? Tier.CHECK : null;
        }
        BotMarket.Interest in = m.interest(bot, o);
        if (in != null) {
            long named = o.price() * (o.each() ? Math.max(1, o.qty()) : 1);
            if (in.side() == Side.SELL) {
                return Tier.SELLER;
            }
            if (named <= 0) {
                return Tier.DEAR;
            }
            return steal(bot, in, named) ? Tier.STEAL : named <= in.limit() ? Tier.FAIR : Tier.DEAR;
        }
        if (retry(bot, o) && m.interest(bot, unpriced(o)) != null) {
            return Tier.CRAZY;
        }
        return generic(bot, o) != null ? Tier.GENERIC : null;
    }

    /** A price this far under fair that he buys at once. */
    private static boolean steal(Character bot, BotMarket.Interest in, long named) {
        long fair = Math.round(BotPrices.fair(in.item()) * BotPlan.units(bot, in.itemId(), Math.max(1, in.qty())));
        return named <= SNIPE * fair && named <= in.limit();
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
                    names.add(label(w.target()));
                }
            }
            return names.isEmpty() ? null : String.join(", ", names);
        }
        if (o.side() == Side.BUY) {
            for (BotMarket.Offer f : m.sells(bot)) {
                if (names.size() < LIST_MAX && o.target().fits(f.item().getItemId()) && BotPlan.tradeable(f.item())) {
                    names.add(name(f.item().getItemId()));
                }
            }
            return names.isEmpty() ? null : String.join(", ", names);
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

    /** One open session a bot started per player, 3 contacts per 10 min, none while backed off. */
    private static boolean mayStart(Character bot, Character player, long now) {
        if (muted(bot, player) || player.getTrade() != null) {
            return false;
        }
        Integer other = OPENED.get(player.getId());
        Bot ob = other == null || other == bot.getId() ? null : BotRoster.BOTS.get(other);
        if (ob != null && ob.bot != null && BotDeal.hasSession(ob.bot, player)) {
            return false;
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

    // ---- words ----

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

    private static String label(BotOrders.Target t) {
        return t.ids().isEmpty() ? t.cat().name().toLowerCase() : name(t.ids().iterator().next());
    }

    private static boolean tradeable(int id) {
        if (id <= 0 || ItemInformationProvider.getInstance().getName(id) == null) {
            return false;
        }
        Item it = ItemConstants.getInventoryType(id) == InventoryType.EQUIP
                ? ItemInformationProvider.getInstance().getEquipById(id) : new Item(id, (short) 0, (short) 1);
        return it != null && BotPlan.tradeable(it);
    }

    private static long key(Character bot, Character player) {
        return ((long) bot.getId() << 32) | (player.getId() & 0xffffffffL);
    }

    static void clear() {
        WAITING.clear();
        PICKS.clear();
        MUTED.clear();
        QUEUED.clear();
        STARTS.clear();
        OPENED.clear();
    }
}
