package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.PlayerInteractionHandler;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.Trade;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.bot.BotStats;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.brain.BotReact;
import server.bot.brain.BotRelation;
import server.bot.life.BotPersona;
import server.bot.brain.BotTradeTurn;
import server.bot.brain.BotVoice;
import server.bot.life.BotWorld;
import server.bot.move.BotNav;
import server.bot.shop.BotDealFsm.Act;
import server.bot.shop.BotDealFsm.ActType;
import server.bot.shop.BotDealFsm.Cause;
import server.bot.shop.BotDealFsm.Event;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.Kind;
import server.bot.shop.BotDealFsm.Line;
import server.bot.shop.BotDealFsm.Origin;
import server.bot.shop.BotDealFsm.Phase;
import server.bot.shop.BotDealFsm.Place;
import server.bot.shop.BotDealFsm.Role;
import server.bot.shop.BotDealFsm.SayKey;
import server.bot.shop.BotDealFsm.Serve;
import server.bot.shop.BotDealFsm.Session;
import server.bot.shop.BotDealFsm.Slots;
import server.maps.MapleMap;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Drives BotDealFsm for one bot: Trade callbacks and chat become events, the server's facts are set before each step, acts become packets through the real
 * PlayerInteractionHandler. The machine owns every rule; this class owns the clock, the safe spot and the packets. He never opens a window within mob reach.
 */
public final class BotDeal {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BotDeal.class);
    private static final PlayerInteractionHandler PI = new PlayerInteractionHandler();
    private static final InventoryType[] BAGS = {InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC};
    static final long SAFE_MS = 20_000;         // to get out of mob reach before he declines
    static final long CALM_MS = 2_000;          // behaviour: no hit on him this long at the safe spot before he accepts
    static final int HANG_PX = 20;              // at the rope's hang height within this
    static final long WRONG_MS = BotDealFsm.WRONG_MS;
    static final long STEP_MS = BotDealFsm.STEP_MS;
    static final long WALK_MS = 30_000;         // time a walk to the player may take
    private static final long TICK_MS = 1_000;
    private static final long NO_REINVITE_MS = 10 * 60_000L;
    private static final long CAP_LV15 = 1_000_000;
    private static final int ARRIVE_PX = 10;
    private static final int NEAR_PX = 70;       // he stops next to the player, not on him, before the invite

    /** How long the model already took on the line a tool call is about to make him say; the typing delay counts it. */
    private static final ThreadLocal<String> NOTE = new ThreadLocal<>(); // the note a tool-driven line carries into bot_talk
    public static final ThreadLocal<Long> MODEL_MS = ThreadLocal.withInitial(() -> 0L);
    private static final Map<Integer, Deal> DEALS = new ConcurrentHashMap<>(); // by bot char id
    private static final Map<Long, Long> FAILED = new ConcurrentHashMap<>();   // bot+partner -> when a deal failed: he invites no more
    private static final Map<Long, Map<SayKey, Integer>> LOOSE = new ConcurrentHashMap<>(); // lines said with no session
    private static final Map<Long, Deal> STALLS = new ConcurrentHashMap<>();   // bot+partner -> a talk inside a stall (no window, no timers)

    static void clear() {
        BotRelation.clear();
        FAILED.clear();
        DEALS.clear();
        STALLS.clear();
        BotThread.clear();
        LOOSE.clear();
        BotBudget.reset();
    }

    /** The reads and wording can be slow: all deal work runs on one thread, never on a handler's. Tests swap in a direct executor. */
    static Executor run = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-deal");
        t.setDaemon(true);
        return t;
    });

    /** side = what the bot does. */
    public record Terms(BotOrders.Side side, int itemId, int qty, long price) {
    }

    /** What a tool call did: ok, the machine's refusal code when not, and what the bot said (null = nothing). */
    public record Result(boolean ok, String reason, String line) {
        static Result no(String reason) {
            return new Result(false, reason, null);
        }
    }

    private static final class Deal {
        final Character bot, player;
        final Session s;
        final Map<Line, Item> own = new IdentityHashMap<>();
        final List<Item> seen = new ArrayList<>();
        final Set<String> said = new HashSet<>();
        final List<String> lastLines = new ArrayList<>();
        final List<Line> variants = new ArrayList<>();
        final List<Object[]> typing = new ArrayList<>(); // {due, text}: window lines still being typed
        long saidNumber = -1; // the last number he put in the window since the player last spoke
        final Map<Item, Long> readUntil = new IdentityHashMap<>();
        BotOrders.Cat like;
        Terms terms;
        long seenMesos, tickAt, goneAt, by, hurtMark;
        String fairKey;
        boolean seeded;
        Point spot;
        BotNav.Edge rope; // a rope out of the mobs' reach he hangs on for the trade
        int ropeY;
        long calmMark, calmUntil;
        boolean noRope;
        Character closer;
        int placed, lines, spoke, acted;
        boolean timer; // the step in hand is the clock's
        String heard;
        java.util.concurrent.CompletableFuture<Void> mouth = java.util.concurrent.CompletableFuture.completedFuture(null); // a worded line leaves after the one before it
        volatile boolean mine, wantAccept, pending, sent, safe, opening, done, instant, walkUp, near, reinvited, hisInvite, unique, windowSeen, wasNear;
        String why = "his own offer";

        Deal(Character bot, Character player) {
            this.bot = bot;
            this.player = player;
            this.s = new Session(bot.getId(), player.getId());
        }
    }

    private BotDeal() {
    }

    // ---- hooks (Trade / PlayerInteractionHandler, only where the partner is a bot) ----

    public static void invited(Character bot, Character player) {
        go(() -> {
            BotVoice.prompted(bot, player);
            Deal pre = DEALS.get(bot.getId());
            if (pre != null && pre.player == player) {
                if (!pre.instant) {
                    synchronized (pre) {
                        pre.hisInvite = true;
                        feed(pre, Event.of(Kind.INVITE_IN, BotClock.now()));
                    }
                }
                return;
            }
            if (inShop(bot, player, null, BotTalk.Chan.WHISPER)) {
                declined(bot, "in his stall");
                return;
            }
            if (BotRelation.get(bot.getId(), player.getId()).scammer()) {
                say(bot, player, SayKey.SCAM_NO, BotTalk.Chan.WHISPER, null);
                declined(bot, "scam check: known scammer");
                return;
            }
            if (busyKey(bot) != null) {
                say(bot, player, SayKey.BUSY, BotTalk.Chan.WHISPER, null);
                declined(bot, "busy: " + busyKey(bot));
                return;
            }
            Deal d = newDeal(bot, player, Origin.WALK_UP);
            d.hisInvite = true;
            BotWorld.answered(bot.getId(), player.getId());
            feed(d, Event.of(Kind.INVITE_IN, BotClock.now()));
        });
    }

    /** A line typed in the trade window. */
    public static void heard(Character bot, Character player, String text) {
        Deal d = DEALS.get(bot.getId());
        if (d != null) {
            d.saidNumber = -1;
        }
        go(() -> text(bot, player, text, BotTalk.Chan.TRADE));
    }

    /** The partner put something in or changed the mesos. */
    public static void changed(Character bot, Character player) {
        go(() -> {
            Deal d = session(bot, player);
            if (d != null && !d.instant) {
                synchronized (d) {
                    syncWindow(d);
                }
            }
        });
    }

    /** The player pressed confirm. */
    public static void confirmed(Character bot, Character player) {
        go(() -> {
            Deal d = session(bot, player);
            if (d != null && !d.instant) {
                synchronized (d) {
                    syncWindow(d);
                    feed(d, Event.of(Kind.HE_CONFIRMED, BotClock.now()));
                }
            }
        });
    }

    /** A window of this pair closed: cause, who closed it, and whether the server cancelled on a unique item. */
    public static void closed(Character bot, Character partner, BotDealFsm.Cause cause, Character closer, boolean unique) {
        go(() -> {
            Deal d = session(bot, partner);
            if (d != null) {
                synchronized (d) {
                    d.closer = closer;
                    d.unique = unique;
                    d.pending = false;
                    d.sent = false;
                    feed(d, Event.windowClosed(BotClock.now(), cause));
                }
            }
        });
    }

    /** Called by Trade just before the swap: one TRADE row per bot side. */
    public static void completed(Trade a, Trade b) {
        for (Trade[] s : new Trade[][]{{a, b}, {b, a}}) {
            Character bot = s[0].getChr();
            if (!(bot.getClient() instanceof BotClient)) {
                continue;
            }
            if (!(s[1].getChr().getClient() instanceof BotClient)) {
                BotWorld.traded(bot.getId(), s[1].getChr().getId());
                BotReact.traded(bot, s[1].getChr(), s[0].getItems().isEmpty() && s[0].getMeso() == 0);
            }
            List<Item> items = s[0].getItems().isEmpty() ? s[1].getItems() : s[0].getItems();
            Item it = items.isEmpty() ? null : items.get(0);
            Deal d = DEALS.get(bot.getId());
            String haggle = null;
            if (d != null) {
                d.done = true;
                haggle = "rounds=" + d.s.rounds + " mine=" + d.s.myLast + " his=" + d.s.hisLast;
            }
            for (Item gave : s[0].getItems()) {
                BotAsk.sold(bot.getId(), gave.getItemId());
            }
            if (d != null) {
                BotLearn.deal(bot.getId(), d.s, true);
            }
            if (d != null && d.terms != null) {
                long in = s[1].getMeso();
                BotMarket.impl.get().done(bot, s[1].getChr().getId(), s[0].getItems(), s[0].getMeso(), s[1].getItems(), in - Trade.getFee(in), true);
            }
            BotEvents.emit(bot, BotEvents.Kind.TRADE, s[1].getChr().getId(), it == null ? 0 : it.getItemId(), it == null ? 0 : it.getQuantity(), s[1].getMeso() - s[0].getMeso(), haggle);
            if (d != null) {
                synchronized (d) {
                    feed(d, Event.of(Kind.TRADE_DONE, BotClock.now()));
                }
            }
        }
    }

    public static void sold(Character owner, int buyer, int item, int qty, int price) {
        if (owner.getClient() instanceof BotClient) {
            BotEvents.emit(owner, BotEvents.Kind.SHOP_SALE, buyer, item, qty, price);
            BotReact.sold(owner, buyer);
            BotAsk.sold(owner.getId(), item);
            Deal d = STALLS.get(((long) owner.getId() << 32) | (buyer & 0xffffffffL));
            if (d != null) {
                go(() -> stallFeed(d, Event.of(Kind.HE_BOUGHT, BotClock.now())));
            }
        }
    }

    // ---- stalls: a bot owner answers in the shop's own chat, a bot browser asks a player owner once ----

    /** A visitor walked into a stall. */
    public static void shopEntered(PlayerShop shop, Character visitor) {
        Character owner = shop.getOwner();
        if (owner.getClient() instanceof BotClient && !(visitor.getClient() instanceof BotClient)) {
            go(() -> stall(owner, visitor, Role.SELLER, null));
        }
    }

    /** A line in a stall's chat. */
    public static void shopHeard(PlayerShop shop, Character speaker, String text) {
        Character owner = shop.getOwner();
        if (speaker == owner && !(owner.getClient() instanceof BotClient)) {
            BotShopTalk.ownerSaid(shop, owner, text);
            return;
        }
        if (speaker == owner || speaker.getClient() instanceof BotClient || !(owner.getClient() instanceof BotClient)) {
            return;
        }
        BotTalk.emit(speaker, owner, BotTalk.Kind.SAY, BotTalk.Chan.SHOP, 0, 0, 0, text, null);
        go(() -> {
            Deal d = STALLS.get(key(owner, speaker));
            d = d != null ? d : stall(owner, speaker, Role.SELLER, null);
            BotWorld.answered(owner.getId(), speaker.getId());
            synchronized (d) {
                BotDealIntent.Reading r = BotDealIntent.read(text, new BotDealIntent.Ctx(null, null, null, 0, 0, owner.getName()));
                stallFacts(d, shop, r.slots() == null ? Slots.NONE : r.slots());
                stallFeed(d, Event.text(BotClock.now(), r.intent(), r.slots(), BotTalk.Chan.SHOP));
            }
        });
    }

    /** A real owner's shop-chat line to the bot visitor it is for: the buyer session answers from his thread. */
    static void ownerLine(Character bot, Character owner, PlayerShop shop, String text) {
        go(() -> {
            if (hasSession(bot, owner)) {
                text(bot, owner, text, BotTalk.Chan.SHOP);
            } else {
                open(bot, owner, BotDealIntent.read(text, new BotDealIntent.Ctx(null, null, null, 0, 0, bot.getName())), BotTalk.Chan.SHOP, Origin.WHISPER);
            }
            BotShopTalk.agreedInShop(bot, owner, shop);
        });
    }

    /** The visitor left, or the shop closed on him. */
    public static void shopLeft(Character owner, Character visitor) {
        go(() -> {
            for (long k : new long[]{key(owner, visitor), key(visitor, owner)}) {
                Deal d = STALLS.remove(k);
                if (d != null) {
                    stallFeed(d, Event.of(Kind.HE_LEFT_SHOP, BotClock.now()));
                }
            }
        });
    }

    /** A bot browsing a player's stall found a listing a little over his limit: one ask in the shop's chat, once per item a day. False = no line (the owner is a bot, or he asked already). */
    public static boolean shopLooked(Character bot, PlayerShop shop, PlayerShopItem listing, long open, long limit) {
        Character owner = shop.getOwner();
        if (owner.getClient() instanceof BotClient || bot.getPlayerShop() != shop) {
            return false;
        }
        Item item = listing.getItem();
        int id = item.getItemId(), qty = Math.max(1, item.getQuantity());
        BotThread.Topic t = BotThread.topic(bot.getId(), owner.getId(), id, qty, sigOf(item), BotThread.Side.BUY);
        if (t.myOffer > 0) {
            return false;
        }
        t.limit = limit;
        t.hisAsk = listing.getPrice();
        t.hisAskChan = BotTalk.Chan.SHOP;
        BotThread.offered(t, open, BotTalk.Chan.SHOP, false);
        go(() -> stall(bot, owner, Role.BUYER, lineOf(id, qty, open, limit, sigOf(item), 0)));
        return true;
    }

    private static Deal stall(Character bot, Character other, Role role, Line ask) {
        Deal d = STALLS.computeIfAbsent(key(bot, other), k -> {
            Deal n = new Deal(bot, other);
            n.s.origin = Origin.SHOP;
            n.s.role = role;
            return n;
        });
        synchronized (d) {
            d.s.adLine = ask;
            stallFeed(d, Event.of(Kind.HE_ENTERED, BotClock.now()));
        }
        return d;
    }

    private static void stallFeed(Deal d, Event e) {
        synchronized (d) {
            for (Act a : BotDealFsm.step(d.s, e)) {
                if (a.type() == ActType.SAY) {
                    speak(d, a);
                }
            }
            note(d);
        }
    }

    /** The listing the line means: the item he named, else the only one; a named item the shop does not list is NOT_HAVE. */
    private static void stallFacts(Deal d, PlayerShop shop, Slots sl) {
        Session s = d.s;
        s.serve = Serve.OK;
        s.windowLine = null;
        List<PlayerShopItem> live = new ArrayList<>();
        for (PlayerShopItem it : shop.getItems()) {
            if (it.isExist() && it.getBundles() > 0) {
                live.add(it);
            }
        }
        List<String> menu = new ArrayList<>();
        for (PlayerShopItem it : live) {
            String n = name(it.getItem().getItemId());
            if (menu.size() < BotTradeChat.LIST_MAX && !menu.contains(n)) {
                menu.add(n);
            }
        }
        s.menu = menu;
        Set<Integer> ids = idsOf(sl.item(), sl.spec());
        PlayerShopItem hit = null;
        for (PlayerShopItem it : live) {
            hit = hit == null && ids.contains(it.getItem().getItemId()) ? it : hit;
        }
        if (hit == null && !ids.isEmpty()) {
            s.serve = Serve.NOT_HAVE;
        } else if (hit == null && ids.isEmpty() && live.size() == 1) {
            hit = live.get(0);
        }
        if (hit != null) {
            Item it = hit.getItem();
            s.windowLine = lineOf(it.getItemId(), 1, hit.getPrice(), hit.getPrice(), sigOf(it), hit.getBundles());
        }
    }

    /** He sits in his own open stall: a trade cannot start with him, he says where the item is (once). True = he is in one. */
    private static boolean inShop(Character bot, Character player, Slots sl, BotTalk.Chan chan) {
        PlayerShop shop = bot.getPlayerShop();
        if (shop == null || !shop.isOwner(bot) || !shop.isOpen()) {
            return false;
        }
        Map<SayKey, Integer> said = LOOSE.get(key(bot, player));
        if (said == null || said.getOrDefault(SayKey.IN_SHOP, 0) == 0) {
            Set<Integer> ids = sl == null ? Set.of() : idsOf(sl.item(), sl.spec());
            PlayerShopItem pick = null;
            for (PlayerShopItem it : shop.getItems()) {
                if (it.isExist() && it.getBundles() > 0 && (pick == null || !ids.contains(pick.getItem().getItemId()) && ids.contains(it.getItem().getItemId()))) {
                    pick = it;
                }
            }
            Map<String, Object> v = new HashMap<>();
            v.put("ch", bot.getClient().getChannel());
            v.put("n", pick == null ? null : (long) pick.getPrice());
            v.put("fm", where(bot.getMapId()));
            say(bot, player, SayKey.IN_SHOP, chan, v);
        }
        return true;
    }

    // ---- the router's API (BotTradeChat / BotHooks) ----

    /** True while a session of this pair is open. */
    public static boolean hasSession(Character bot, Character player) {
        Deal d = DEALS.get(bot.getId());
        return d != null && d.player == player;
    }

    /** True while the bot is in a window or has agreed terms with anyone. */
    public static boolean busy(Character bot) {
        Deal d = DEALS.get(bot.getId());
        return d != null && (d.s.place == Place.WINDOW || d.s.phase.compareTo(Phase.AGREED) >= 0 && d.s.phase.compareTo(Phase.LOCKED) <= 0);
    }

    /** A line to the open session: true = consumed, the brain never sees it. */
    public static boolean hear(Character bot, Character player, String text, BotTalk.Chan chan) {
        if (!hasSession(bot, player)) {
            return false;
        }
        go(() -> text(bot, player, text, chan));
        return true;
    }

    /** Something is on the table (an item or a price), not just first contact. */
    static boolean negotiating(Character bot, Character player) {
        Deal d = DEALS.get(bot.getId());
        return d != null && d.player == player && d.s.phase != Phase.CONTACT;
    }

    /** A talk line the brain answers: the session only notes he spoke (no idle ping), says nothing. */
    static void noted(Character bot, Character player, String text, BotTalk.Chan chan) {
        go(() -> text(bot, player, text, chan, new BotDealIntent.Reading(Intent.CHITCHAT, Slots.NONE, true)));
    }

    /** The open deal in words, for the brain's prompt; "" when there is none with him. */
    public static String chatFacts(Character bot, Character who) {
        Deal d = DEALS.get(bot.getId());
        return d == null || d.player != who ? "" : dealFacts(d);
    }

    /** Opens a session with this player and feeds the first reading; false = the router says QUEUE (bot busy) or nothing (known scammer). */
    public static boolean open(Character bot, Character player, BotDealIntent.Reading first, BotTalk.Chan chan, Origin origin) {
        if (inShop(bot, player, first == null ? null : first.slots(), chan == null ? BotTalk.Chan.MAP : chan)) {
            return true;
        }
        if (BotRelation.get(bot.getId(), player.getId()).scammer() || DEALS.containsKey(bot.getId()) || !free(bot)) {
            return false;
        }
        Deal d = newDeal(bot, player, origin);
        synchronized (d) {
            d.s.chan = d.s.outChan = chan == null ? BotTalk.Chan.MAP : chan;
            if (first != null) {
                textEvent(d, first, d.s.chan);
            }
            boolean refusal = first != null && (first.intent() == Intent.BEG_MESOS || first.intent() == Intent.ASK_GIFT || first.intent() == Intent.TRUST_FIRST || first.slots().side() == BotOrders.Side.PRICE_CHECK); // a price check is answered, not invited
            if (DEALS.get(bot.getId()) == d && d.s.place == Place.NEAR && d.s.invites == 0 && !(refusal && d.s.phase != BotDealFsm.Phase.AGREED)) { // same map: the invite follows the line
                feed(d, Event.text(BotClock.now(), Intent.INVITE_ME, Slots.NONE, d.s.chan));
            }
            if (first != null && first.slots().side() == BotOrders.Side.PRICE_CHECK && d.s.chan != BotTalk.Chan.TRADE) {
                end(d, true);
            }
        }
        return true;
    }

    /** The one mouth for the router's lines: a pool line in TALK register, in the channel asked, with the typing delay. */
    public static void say(Character bot, Character player, SayKey key, BotTalk.Chan chan, Map<String, Object> vars) {
        say(bot, player, key, chan, vars, 0);
    }

    /** spentMs: how long the model already took on this line; over 3 s adds no typing delay. */
    public static void say(Character bot, Character player, SayKey key, BotTalk.Chan chan, Map<String, Object> vars, long spentMs) {
        Map<SayKey, Integer> said = LOOSE.computeIfAbsent(key(bot, player), k -> new ConcurrentHashMap<>());
        Map<String, Object> v = new HashMap<>(vars == null ? Map.of() : vars);
        v.put("said", said.getOrDefault(key, 0));
        String line = null;
        for (int i = 0; i < 12 && (line == null || v.get("map") instanceof String m && !line.contains(m)); i++) { // a place named is a place in the line
            String tried = BotDealSay.say(key, BotVoice.Register.TALK, bot.getId(), v, (int) (BotClock.now() / 1000) + key.ordinal() + i * 31);
            line = tried == null ? line : tried;
        }
        if (line == null) {
            return;
        }
        said.merge(key, 1, Integer::sum);
        deliver(bot, player, chan == null ? BotTalk.Chan.MAP : chan, line, spentMs);
    }

    // ---- the tool API: validated moves for a chooser outside the rules (the machine still owns every rule) ----

    /** Invite (same map) or the meeting line (apart). */
    public static Result openTrade(Character bot, Character player, BotTalk.Chan chan) {
        Deal d = sessionOrOpen(bot, player, chan);
        if (d == null) {
            return Result.no(BotRelation.get(bot.getId(), player.getId()).scammer() ? "scam_risk" : "no_session");
        }
        synchronized (d) {
            Result r = move(d, () -> feed(d, Event.text(BotClock.now(), Intent.INVITE_ME, Slots.NONE, d.s.chan)));
            return r.ok() || d.s.place != Place.INVITED && d.s.place != Place.WINDOW ? r : new Result(true, null, r.line()); // the invite went out even when the machine had a stale note
        }
    }

    /** Price of an item; variant null or "any" = any variant. */
    public static Result quote(Character bot, Character player, int itemId, String variant) {
        Deal d = session(bot, player);
        if (d == null) { // a price asked on the map with no session: the router's own opening, its lines come back as the tool's answer
            List<String> tap = new ArrayList<>();
            TAP.set(tap);
            try {
                boolean ok = open(bot, player, new BotDealIntent.Reading(Intent.ASK_PRICE, slots(String.valueOf(itemId), variant, 0), true), BotTalk.Chan.MAP, Origin.MAP);
                return ok ? new Result(true, null, tap.isEmpty() ? null : String.join(" / ", tap)) : Result.no(BotRelation.get(bot.getId(), player.getId()).scammer() ? "scam_risk" : "no_session");
            } finally {
                TAP.remove();
            }
        }
        return move(d, () -> textEvent(d, new BotDealIntent.Reading(Intent.ASK_PRICE, slots(String.valueOf(itemId), variant, 0), true), d.s.chan));
    }

    /** The bot's own bid or ask on an item: a counter inside its walk. */
    public static Result offer(Character bot, Character player, int itemId, long mesos) {
        Deal d = session(bot, player);
        if (d == null) {
            return Result.no("no_session");
        }
        synchronized (d) {
            if (d.s.lines.isEmpty() && d.s.phase == Phase.CONTACT) {
                textEvent(d, new BotDealIntent.Reading(Intent.ASK_PRICE, slots(String.valueOf(itemId), null, 0), true), d.s.chan);
            }
        }
        return counter(bot, player, mesos);
    }

    /** A number of the bot's own: only forward of its last, inside its limit, never after its final. */
    public static Result counter(Character bot, Character player, long mesos) {
        Deal d = session(bot, player);
        if (d == null) {
            return Result.no("no_session");
        }
        synchronized (d) {
            Session s = d.s;
            if (s.phase != Phase.HAGGLE || s.walker == null) {
                return Result.no("phase");
            }
            BotTrade.Haggler w = s.walker;
            if (s.myFinal) {
                return Result.no("final_price");
            }
            boolean past = w.buying ? mesos > w.limit : mesos < w.limit;
            boolean back = w.buying ? mesos < w.mine : mesos > w.mine;
            if (mesos <= 0 || past || back) {
                return Result.no("over_budget");
            }
            if (mesos > s.lvRoom && s.role == Role.BUYER) {
                return Result.no("cap");
            }
            w.mine = mesos;
            w.rounds++;
            s.standing = new BotDealFsm.Standing(true, mesos, false);
            s.myLast = mesos;
            return move(d, () -> speakNow(d, SayKey.COUNTER, "n", mesos, "item", itemName(s), "qty", s.lines.size() == 1 ? s.lines.get(0).qty : 0));
        }
    }

    /** Takes his standing number if it is inside the walk; the walk decides. */
    public static Result acceptDeal(Character bot, Character player) {
        Deal d = session(bot, player);
        if (d == null) {
            return Result.no("no_session");
        }
        synchronized (d) {
            Session s = d.s;
            if (s.phase != Phase.HAGGLE || s.standing == null) {
                return Result.no("phase");
            }
            if (s.standing.byMe()) {
                return Result.no("phase");
            }
            Result r = move(d, () -> feed(d, Event.text(BotClock.now(), Intent.ACCEPT, Slots.NONE, s.chan)));
            return s.phase.compareTo(Phase.AGREED) >= 0 && s.phase != Phase.FAILED ? r : new Result(false, s.hisFinal || s.standing.fin() ? "final_price" : "over_budget", r.line());
        }
    }

    /** Ends the session with a reason key: price, not_wanted, busy, cancel. */
    public static Result decline(Character bot, Character player, String reasonKey) {
        Deal d = session(bot, player);
        if (d == null) {
            return Result.no("no_session");
        }
        synchronized (d) {
            SayKey k = switch (reasonKey == null ? "" : reasonKey) {
                case "price" -> SayKey.DECLINE_PRICE;
                case "not_wanted" -> SayKey.NOT_WANTED;
                case "busy" -> SayKey.BUSY;
                default -> SayKey.K_BYE;
            };
            return move(d, () -> {
                speakNow(d, k);
                exit(d, "declined: " + reasonKey);
            });
        }
    }

    /** Puts one of his own tradeable items in the open window. */
    public static Result putItem(Character bot, Character player, int itemId, int qty) {
        Deal d = session(bot, player);
        if (d == null) {
            return Result.no("no_session");
        }
        synchronized (d) {
            syncWindow(d);
            if (d.s.place != Place.WINDOW) {
                return Result.no("phase");
            }
            Item it = held(bot, itemId, Math.max(1, qty));
            if (it == null || !BotPlan.tradeable(it) || ItemInformationProvider.getInstance().isUnmerchable(itemId)) {
                return Result.no("not_owned");
            }
            for (Line l : d.s.lines) {
                if (d.own.get(l) == it && d.s.myPlaced.contains(d.s.lines.indexOf(l))) {
                    return Result.no("phase");
                }
            }
            return move(d, () -> {
                Line l = sellLine(d, Set.of(itemId), Math.max(1, qty));
                if (l == null) {
                    l = lineOf(itemId, Math.max(1, qty), 0, 0, sigOf(it), it.getQuantity());
                    d.own.put(l, it);
                }
                if (d.s.role == null) {
                    d.s.role = Role.SELLER;
                }
                d.s.lines.add(l);
                int idx = d.s.lines.size() - 1;
                d.s.myPlaced.add(idx);
                put(d, it, l.qty);
            });
        }
    }

    /** Puts mesos in: only what the terms say he pays, after his items check out, inside his reserve and the lv15 cap. */
    public static Result putMesos(Character bot, Character player, long mesos) {
        Deal d = session(bot, player);
        if (d == null) {
            return Result.no("no_session");
        }
        synchronized (d) {
            syncWindow(d);
            Session s = d.s;
            if (s.place != Place.WINDOW || s.terms == null || !s.terms.botPays()) {
                return Result.no("phase");
            }
            if (mesos <= 0 || s.myMesos + mesos > s.terms.total() || mesos > bot.getMeso() - BotDealFsm.reserve(s)) {
                return Result.no("over_budget");
            }
            if (s.terms.total() > s.lvRoom) {
                return Result.no("cap");
            }
            if (s.hisItems.isEmpty() && !s.terms.lines().isEmpty()) {
                return Result.no("scam_risk");
            }
            return move(d, () -> {
                feed(bot, BotActs.tradeMeso((int) mesos));
                s.myMesos += mesos;
            });
        }
    }

    /** A gift: his own mesos in an open window, nothing asked back; inside his reserve and the lv15 cap. */
    public static Result giveMesos(Character bot, Character player, long mesos) {
        Deal d = session(bot, player);
        if (d == null) {
            return Result.no("no_session");
        }
        synchronized (d) {
            syncWindow(d);
            Session s = d.s;
            if (s.place != Place.WINDOW || s.terms != null || s.myMesos > 0) {
                return Result.no("phase");
            }
            if (mesos <= 0 || mesos > bot.getMeso() - BotDealFsm.reserve(s)) {
                return Result.no("over_budget");
            }
            if (mesos > s.lvRoom) {
                return Result.no("cap");
            }
            return move(d, () -> {
                feed(bot, BotActs.tradeMeso((int) mesos));
                s.myMesos += mesos;
            });
        }
    }

    /** Asks him for one missing slot: variant, item, price or qty. */
    public static Result askClarify(Character bot, Character player, String slot) {
        Deal d = session(bot, player);
        if (d == null) {
            return Result.no("no_session");
        }
        SayKey k = switch (slot == null ? "" : slot) {
            case "variant", "item", "qty" -> SayKey.ASK_WHICH;
            case "price" -> SayKey.ASK_WHAT;
            default -> null;
        };
        if (k == null) {
            return Result.no("phase");
        }
        return move(d, () -> speakNow(d, k));
    }

    private static Result move(Deal d, Runnable r) {
        synchronized (d) {
            d.lastLines.clear();
            r.run();
            String line = d.lastLines.isEmpty() ? null : String.join(" / ", d.lastLines);
            String reason = d.s.note != null && d.s.note.startsWith("ignored") && line == null ? "phase" : null;
            return reason == null ? new Result(true, null, line) : Result.no(reason);
        }
    }

    private static Deal sessionOrOpen(Character bot, Character player, BotTalk.Chan chan) {
        Deal d = session(bot, player);
        if (d != null || !open(bot, player, null, chan, Origin.MAP)) {
            return d;
        }
        return DEALS.get(bot.getId());
    }

    private static Slots slots(String item, String spec, long amount) {
        return new Slots(item, 0, false, amount, false, false, false, false, 0, null, spec == null ? Slots.ANY : spec);
    }

    private static void speakNow(Deal d, SayKey k, Object... kv) {
        Map<String, Object> v = new HashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            v.put((String) kv[i], kv[i + 1]);
        }
        int n = d.s.said.merge(k, 1, Integer::sum);
        v.put("nth", n);
        perform(d, Act.say(k, d.s.place == Place.WINDOW ? BotTalk.Chan.TRADE : d.s.outChan, v));
    }

    // ---- BotWorld ----

    /** Something to sell this player. */
    public static boolean offers(Character bot, Character player) {
        return bot.getTrade() == null && player.getTrade() == null
                && !talk(bot, player).move(BotTrade.Move.of(BotTrade.In.WANT_OFFERS)).items().isEmpty();
    }

    /** He invites the player to trade (what a client sends: create, then invite), once out of mob reach. */
    public static void offer(Character bot, Character player) {
        Long failed = FAILED.get(key(bot, player));
        if (!free(bot) || DEALS.containsKey(bot.getId()) || player.getTrade() != null || failed != null && BotClock.now() - failed < NO_REINVITE_MS) {
            return;
        }
        Deal d = newDeal(bot, player, Origin.BOT);
        Line own = ownOffer(d);
        if (own == null) {
            DEALS.remove(bot.getId(), d);
            return;
        }
        synchronized (d) {
            d.s.role = Role.SELLER;
            d.s.lines.add(own);
            d.s.chan = d.s.outChan = BotTalk.Chan.MAP;
            feed(d, Event.text(BotClock.now(), Intent.INVITE_ME, Slots.NONE, BotTalk.Chan.MAP));
        }
    }

    /** The first thing he would sell this player (what `offers` counted), as a line; null = nothing, so no invite. */
    private static Line ownOffer(Deal d) {
        for (BotTrade.Priced p : talk(d.bot, d.player).move(BotTrade.Move.of(BotTrade.In.WANT_OFFERS)).items()) {
            Line l = heldLine(d, Set.of(p.item().getItemId()), null, 0);
            if (l != null) {
                return l;
            }
        }
        return null;
    }

    /** Agreed in whispers: go trade. He checks his side first; a "no" is said, not dealt. */
    public static void meet(Character bot, Character partner, Terms terms) {
        String no = busyKey(bot) != null ? "busy" : tied(partner) ? "busy" : null;
        if (no == null && DEALS.containsKey(bot.getId())) {
            no = "busy";
        }
        Deal d = termsDeal(bot, partner, terms);
        if (no == null) {
            facts(d);
            no = firstRefusal(d);
        }
        if (no != null) {
            SayKey k = no.equals("busy") ? SayKey.BUSY : SayKey.valueOf(no);
            say(bot, partner, k, BotTalk.Chan.WHISPER, k == SayKey.CAP_LV15 ? Map.of("need", d.s.lvRoom, "room", d.s.lvRoom, "n", terms.price()) : null);
            BotTalk.emit(bot, partner, BotTalk.Kind.TRADE_CANCEL, BotTalk.Chan.WHISPER, 0, 0, 0, "agreed in whispers, cannot meet", "cannot: " + no);
            return;
        }
        DEALS.put(bot.getId(), d);
        synchronized (d) {
            invite(d);
        }
    }

    /** Feature B's bot-to-bot deal, two bots on one map; no text. Watched by a real player: paced like a person (safety, steps apart); else instant. */
    public static boolean between(Character botA, Character botB, Terms termsOfA) {
        if (botA == botB || botA.getMap() != botB.getMap() || !free(botA) || !free(botB) || DEALS.containsKey(botA.getId()) || DEALS.containsKey(botB.getId())) {
            return false;
        }
        Terms tb = new Terms(termsOfA.side() == BotOrders.Side.SELL ? BotOrders.Side.BUY : BotOrders.Side.SELL, termsOfA.itemId(), termsOfA.qty(), termsOfA.price());
        Deal da = termsDeal(botA, botB, termsOfA), db = termsDeal(botB, botA, tb);
        facts(da);
        facts(db);
        if (firstRefusal(da) != null || firstRefusal(db) != null) {
            return false;
        }
        boolean watched = botA.getMap().getAllPlayers().stream().anyMatch(p -> !(p.getClient() instanceof BotClient));
        da.instant = db.instant = !watched;
        da.by = db.by = BotClock.now() + SAFE_MS;
        DEALS.put(botA.getId(), da);
        DEALS.put(botB.getId(), db);
        da.mine = true;
        da.pending = db.pending = true;
        db.wantAccept = true;
        db.mine = false;
        db.hisInvite = true;
        if (watched) {
            da.walkUp = false;
            return true;
        }
        open(da);
        open(db);
        for (int i = 0; i < 8 && botA.getTrade() != null && !da.done; i++) {
            for (Deal d : new Deal[]{da, db}) {
                synchronized (d) {
                    d.s.stepAt = 0;
                    syncWindow(d);
                    feed(d, Event.of(Kind.TICK, BotClock.now()));
                }
            }
        }
        if (botA.getTrade() != null) {
            feed(botA, BotActs.miniRoomExit(), "no deal in 8 rounds: " + da.s.role + " " + da.s.phase + "/" + da.s.failed + ", " + db.s.role + " " + db.s.phase + "/" + db.s.failed);
        }
        boolean ok = da.done;
        end(da, ok);
        end(db, ok);
        return ok;
    }

    /** In a trade or at a shop: an invite cannot reach him. */
    static boolean tied(Character p) {
        return p.getTrade() != null || p.getPlayerShop() != null || p.getHiredMerchant() != null;
    }

    /** May start a deal now: no window, and no deal being set up or agreed (a chat haggle left idle, or a cancelled window, does not hold him). */
    public static boolean free(Character bot) {
        return why(bot, false) == null && bot.getTrade() == null;
    }

    private static boolean live(Deal d) {
        return d.pending || d.s.place == Place.WINDOW || d.s.phase.compareTo(Phase.AGREED) >= 0;
    }

    /** Ticks every deal and ends the ones nobody is talking in. */
    public static void sweep(long now) {
        go(() -> {
            for (Deal d : DEALS.values()) {
                if (d.instant) {
                    continue;
                }
                synchronized (d) {
                    tick(d, now);
                    if (d.pending && !d.sent && now > d.by + SAFE_MS && DEALS.get(d.bot.getId()) == d) {
                        exit(d, "no window opened in time");
                    }
                }
            }
        });
    }

    /** True while a deal holds the tick: he gets out of mob reach, opens the window, never fights with it open. */
    public static boolean owns(Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot();
        Deal d = c == null ? null : DEALS.get(c.getId());
        if (d == null) {
            return c != null && c.getTrade() != null;
        }
        if (d.instant) {
            return true;
        }
        go(() -> {
            synchronized (d) {
                tick(d, now);
            }
        });
        Trade t = c.getTrade();
        if (DEALS.get(c.getId()) != d) {
            return t != null;
        }
        if (t != null && t.isFullTrade()) {
            d.pending = false;
            b.engage.fighting = false;
            if (d.hurtMark == 0) {
                d.hurtMark = Math.max(1, b.hurt.invincibleUntil);
            }
            if (d.rope != null && b.body != null) {
                b.move.keys |= Math.max(0, b.move.route.hang(BotNav.of(map), b.body, d.rope, d.ropeY, true));
            }
            boolean hit = d.hurtMark != 0 && b.hurt.invincibleUntil > d.hurtMark; // every hit or miss on him restarts this window
            if (hit || !calm(c) && !hanging(d, b)) {
                go(() -> resafe(d));
            }
            return true;
        }
        if (!d.pending) {
            return t != null;
        }
        if (d.sent && t == null) {
            d.pending = false;
            return false;
        }
        if (d.sent && quiet(map)) { // town: the invite is out, his life goes on as before
            return false;
        }
        b.engage.fighting = false;
        if (now > d.by) {
            go(() -> refuse(d));
            return true;
        }
        if (!d.safe && d.spot == null && d.rope == null && calm(c) && calmFor(d, b, now)) {
            d.safe = true;
        }
        if (!d.safe) {
            BotNav nav = BotNav.of(map);
            if (d.spot == null && d.rope == null) {
                int on = nav == null ? -1 : nav.platformAt(pos);
                d.spot = on < 0 ? null : nav.calmSpot(map, on, pos);
                BotNav.Edge rope = on < 0 || d.noRope || b.body == null ? null : nav.hangRope(on, pos);
                if (rope != null && (d.spot == null || Math.abs(rope.x() - pos.x) < Math.abs(d.spot.x - pos.x) + Math.abs(d.spot.y - pos.y))) {
                    d.rope = rope; // a rope nearer than any calm platform: he climbs out of the mobs' reach
                    d.ropeY = BotNav.hangY(rope, nav.plats.get(on));
                    d.spot = null;
                }
                if (d.spot == null && d.rope == null) {
                    go(() -> refuse(d));
                    return true;
                }
                d.calmUntil = 0;
                d.by = Math.max(d.by, now + SAFE_MS); // the time runs from the spot he chose
                if (d.rope != null || !d.spot.equals(pos)) {
                    go(() -> say(d.bot, d.player, SayKey.HOLD, BotTalk.Chan.WHISPER, Map.of()));
                }
            }
            if (d.rope != null) {
                int k = b.move.route.hang(nav, b.body, d.rope, d.ropeY, true);
                if (k < 0) { // the rope would not take him: a calm platform, else the town
                    d.rope = null;
                    d.noRope = true;
                    return true;
                }
                b.move.keys |= k;
                if (!hanging(d, b) || !calmFor(d, b, now)) {
                    return true;
                }
            } else {
                if (b.move.go(map, pos, d.spot, ARRIVE_PX)) {
                    return true;
                }
                if (!calm(c)) {
                    d.spot = null;
                    return true;
                }
                if (!calmFor(d, b, now)) {
                    return true;
                }
            }
            d.safe = true;
        }
        if (d.walkUp && !d.near && d.rope == null) {
            if (d.player.getMap() != map) {
                go(() -> exit(d, "he left the map"));
                return true;
            }
            if (b.move.go(map, pos, d.player.getPosition(), NEAR_PX)) {
                return true;
            }
            d.near = true;
        }
        if (!d.opening && (d.mine || t != null)) {
            d.opening = true;
            go(() -> {
                synchronized (d) {
                    open(d);
                }
            });
        }
        return true;
    }

    /** What the server says is in the window with this player and the last offer; empty when none is open. */
    public static String tradeFacts(Character bot, Character who) {
        Deal d = DEALS.get(bot.getId());
        if (d == null || d.player != who) {
            return "";
        }
        Trade mine = bot.getTrade(), theirs = who.getTrade();
        if (mine == null || theirs == null) {
            return "";
        }
        Session s = d.s;
        return "He put " + list(theirs.getItems()) + " and " + theirs.getMeso() + " mesos" + (theirs.isLocked() ? " (he confirmed)" : "")
                + ". You put " + list(mine.getItems()) + " and " + mine.getMeso() + " mesos" + (mine.isLocked() ? " (you confirmed)" : "")
                + (s.role == Role.BUYER ? ". You are buying what he put; your last bid " + s.myLast + " mesos" : s.role == Role.SELLER ? ". You are selling; your last ask " + s.myLast + " mesos" : "") + ".";
    }

    /** The net a seller wants after the trade fee -> what the buyer puts in. */
    static long gross(long net) {
        for (long g = net, step = Math.max(1, net / 2000); g <= net * 105 / 100 + 1; g += step) {
            if (g - Trade.getFee(g) >= net) {
                return g;
            }
        }
        return net;
    }

    /** Why he cannot trade now, for the ad log and the router (pq, boss, dead, low hp, shopping, deal, trade); null = nothing. */
    static String why(Character bot) {
        return why(bot, true);
    }

    private static String why(Character bot, boolean idleDeal) {
        if (bot.getEventInstance() != null) {
            return "pq";
        }
        if (bot.getMap().monsters().stream().anyMatch(m -> m.isAlive() && m.isBoss())) {
            return "boss";
        }
        Trade t = bot.getTrade();
        Bot b = BotRoster.BOTS.get(bot.getId());
        if (!bot.isAlive()) {
            return "dead";
        }
        if (bot.getHp() < BotPotion.hpLine(bot.getJob().getId(), bot.getCurrentMaxHp(), 0) && BotStats.pots(bot) >> 16 == 0) {
            return "low hp";
        }
        if (b != null && b.shopper.running()) {
            return "shopping";
        }
        Deal d = DEALS.get(bot.getId());
        return d != null && (idleDeal || live(d)) ? "deal" : t != null && t.isFullTrade() ? "trade" : null;
    }

    private static String busyKey(Character bot) {
        return why(bot);
    }

    // ---- the session ----

    static void go(Runnable r) {
        run.execute(() -> {
            try {
                r.run();
            } catch (Throwable e) {
                log.error("[bot] trade failed", e);
            }
        });
    }

    private static Deal session(Character bot, Character player) {
        Deal d = DEALS.get(bot.getId());
        return d != null && d.player == player ? d : null;
    }

    private static Deal newDeal(Character bot, Character player, Origin origin) {
        Deal d = new Deal(bot, player);
        d.s.origin = origin;
        d.s.place = near(bot, player) ? Place.NEAR : Place.APART;
        d.wasNear = d.s.place == Place.NEAR;
        d.s.startedAt = BotClock.now();
        DEALS.put(bot.getId(), d);
        return d;
    }

    private static boolean online(Character p) {
        return p.isLoggedin() || p.getMap() != null && p.getMap().getCharacterById(p.getId()) != null;
    }

    private static boolean near(Character bot, Character p) {
        return p.getMap() == bot.getMap() && p.getPlayerShop() == null && p.getHiredMerchant() == null; // at his stall he cannot open a window
    }

    private static Deal termsDeal(Character bot, Character partner, Terms t) {
        Deal d = new Deal(bot, partner);
        Session s = d.s;
        boolean sells = t.side() == BotOrders.Side.SELL;
        s.role = sells ? Role.SELLER : Role.BUYER;
        s.origin = Origin.BOT;
        s.place = Place.INVITED;
        s.chan = s.outChan = BotTalk.Chan.WHISPER;
        Item it = sells ? held(bot, t.itemId(), t.qty()) : null;
        Line l = lineOf(t.itemId(), t.qty(), t.price(), t.price(), it == null ? null : sigOf(it), t.qty());
        if (it != null) {
            d.own.put(l, it);
        }
        s.lines.add(l);
        s.terms = new BotDealFsm.Terms(List.of(l.copy()), t.price(), !sells);
        s.phase = Phase.AGREED;
        BotDealFsm.budget(s);
        s.startedAt = s.phaseAt = BotClock.now();
        s.holdUntil = s.phaseAt + BotDealFsm.HOLD_MS;
        d.terms = t;
        d.mine = true;
        d.pending = true;
        d.why = "agreed: he " + t.side().name().toLowerCase() + "s " + t.qty() + "x " + t.itemId() + " for " + t.price();
        return d;
    }

    /** The first reason a deal with terms cannot start, as a say-key name; null = it can. */
    private static String firstRefusal(Deal d) {
        Session s = d.s;
        long total = s.terms.total();
        if (s.role == Role.SELLER && (s.itemGone || d.own.isEmpty())) {
            return "SOLD_ALREADY";
        }
        if (s.role == Role.SELLER && s.cantHold) {
            return "CANT_HOLD";
        }
        if (total > s.lvRoom) {
            return "CAP_LV15";
        }
        if (s.role == Role.BUYER && s.botMesos - BotDealFsm.reserve(s) < total) {
            return "BROKE";
        }
        return s.role == Role.BUYER && s.bagFull ? "INV_FULL_ME" : null;
    }

    private static void invite(Deal d) {
        d.mine = true;
        d.pending = true;
        d.sent = false;
        d.opening = false;
        d.safe = false;
        d.spot = null;
        d.rope = null;
        d.noRope = false;
        d.calmUntil = 0;
        d.near = false;
        d.walkUp = d.player.getMap() == d.bot.getMap() && d.player.getPosition().distance(d.bot.getPosition()) > NEAR_PX;
        d.hurtMark = 0;
        start(d);
    }

    /** Safe where he stands: open now (a town trade); else the tick walks him to a calm spot first. */
    private static void start(Deal d) {
        d.by = BotClock.now() + SAFE_MS + (d.walkUp ? WALK_MS : 0);
        if (!d.walkUp && quiet(d.bot.getMap())) { // a field: the tick checks he takes no hit where he stands first
            d.safe = d.opening = true;
            open(d);
        }
    }

    /** Accepts the invite, or (his own deal) creates and invites. */
    private static void open(Deal d) {
        Trade t = d.bot.getTrade();
        if (d.mine && t == null && d.player.getTrade() == null) {
            BotTalk.why(d.why);
            try {
                feed(d.bot, BotActs.tradeCreate());
                feed(d.bot, BotActs.tradeInvite(d.player.getId()));
            } finally {
                BotTalk.why(null);
            }
        } else if (!d.mine && t != null && !t.isFullTrade()) {
            feed(d.bot, BotActs.tradeAccept());
        } else {
            d.pending = false;
            return;
        }
        d.sent = true;
        syncWindow(d);
    }

    /** A mob reached him with the window open: out, safe again, one more invite; the second time the deal is off. */
    private static void resafe(Deal d) {
        synchronized (d) {
            if (DEALS.get(d.bot.getId()) != d || d.bot.getTrade() == null) {
                return;
            }
            if (d.reinvited || d.player.getClient() instanceof BotClient) {
                speakNow(d, SayKey.SAFE_MOVE);
                exit(d, "mobs reached him again");
                return;
            }
            d.reinvited = true;
            if (d.s.phase == Phase.SETTLE || d.s.phase == Phase.LOCKED) {
                feed(d, Event.of(Kind.MOB_NEAR, BotClock.now()));
            } else {
                speakNow(d, SayKey.SAFE_MOVE);
                feed(d.bot, BotActs.miniRoomExit());
                feed(d, Event.windowClosed(BotClock.now(), Cause.MANUAL));
                d.s.place = Place.INVITED;
                d.mine = d.pending = true;
                d.sent = d.opening = d.safe = d.near = d.walkUp = false;
                d.noRope |= d.rope != null; // hit on the rope: a calm platform next
                d.spot = null;
                d.rope = null;
                d.calmUntil = 0;
                d.by = BotClock.now() + SAFE_MS;
            }
            d.hurtMark = 0;
        }
    }

    /** No calm spot, or not there in time: he declines and names the town to meet in. */
    private static void refuse(Deal d) {
        synchronized (d) {
            if (DEALS.get(d.bot.getId()) != d) {
                return;
            }
            say(d.bot, d.player, SayKey.SAFE_MOVE, BotTalk.Chan.WHISPER, Map.of("map", town(d.bot.getMap().getReturnMapId())));
            exit(d, "mobs near him, no calm spot in time");
        }
    }

    private static void exit(Deal d, String why) {
        Trade t = d.bot.getTrade();
        if (t != null) {
            BotTalk.why(why);
            try {
                feed(d.bot, t.isFullTrade() || !d.hisInvite ? BotActs.miniRoomExit() : decline());
            } finally {
                BotTalk.why(null);
            }
        }
        if (d.s.phase != Phase.DONE) {
            d.s.phase = Phase.FAILED;
            if (d.s.failed == null) {
                d.s.failed = BotDealFsm.Fail.CANCEL;
            }
        }
        end(d, false);
    }

    /** The deal is over; a failed one is told to the market and he invites that partner no more for a while. */
    private static void end(Deal d, boolean ok) {
        BotBudget.release(d.bot.getId(), d.s);
        if (!DEALS.remove(d.bot.getId(), d) || ok || d.done) {
            return;
        }
        if (!d.windowSeen) {
            BotTalk.emit(d.bot, d.player, BotTalk.Kind.TRADE_CANCEL, BotTalk.Chan.TRADE, 0, 0, 0, "no window opened", BotTalk.takeWhy("not opened in time"));
        }
        FAILED.put(key(d.bot, d.player), BotClock.now());
        BotLearn.deal(d.bot.getId(), d.s, false);
        if (d.terms != null) {
            BotMarket.impl.get().done(d.bot, d.player.getId(), List.of(), 0, List.of(), 0, false);
        }
    }

    private static void finish(Deal d) {
        boolean ok = d.s.phase == Phase.DONE;
        Trade t = d.bot.getTrade();
        if (!ok && t != null) {
            feed(d.bot, t.isFullTrade() ? BotActs.miniRoomExit() : d.hisInvite ? decline() : BotActs.miniRoomExit(), "deal ended at " + d.s.phase + "/" + d.s.failed);
        }
        end(d, ok);
    }

    // ---- events ----

    private static void tick(Deal d, long now) {
        flushTyped(d, now);
        if (DEALS.get(d.bot.getId()) != d || d.tickAt != 0 && now - d.tickAt < TICK_MS) {
            return;
        }
        d.tickAt = now;
        syncWindow(d);
        Trade t = d.bot.getTrade();
        if (t == null && d.s.place == Place.WINDOW) {
            d.goneAt = d.goneAt == 0 ? now : d.goneAt;
            if (now - d.goneAt >= 2 * TICK_MS) {
                feed(d, Event.windowClosed(now, Cause.MANUAL));
            }
        } else {
            d.goneAt = 0;
        }
        if (DEALS.get(d.bot.getId()) != d) {
            return;
        }
        if (!online(d.player)) {
            feed(d, Event.of(Kind.HE_LOGGED_OUT, now));
            return;
        }
        boolean near = near(d.bot, d.player);
        if (near != d.wasNear) {
            d.wasNear = near;
            if (d.s.place != Place.WINDOW) {
                if (near) {
                    d.s.place = d.s.place == Place.APART ? Place.APART : d.s.place;
                    feed(d, Event.of(Kind.HE_ARRIVED, now));
                } else {
                    feed(d, Event.of(Kind.HE_LEFT_MAP, now));
                }
            }
        }
        if (DEALS.get(d.bot.getId()) == d && d.s.phase != Phase.CONTACT && gone(d)) {
            feed(d, Event.of(Kind.ITEM_GONE, now));
        }
        if (DEALS.get(d.bot.getId()) == d) {
            feed(d, Event.of(Kind.TICK, now));
        }
    }

    private static void text(Character bot, Character player, String text, BotTalk.Chan chan) {
        text(bot, player, text, chan, null);
    }

    /** given: the reading the model already made (or the rules' own after it failed); null = read it now. */
    private static void text(Character bot, Character player, String text, BotTalk.Chan chan, BotDealIntent.Reading given) {
        Deal d = session(bot, player);
        if (d == null) {
            if (chan == BotTalk.Chan.TRADE) {
                unplaced(bot, player, text, "the window is open.", Set.of(BotTradeText.mesosIn(text)));
            }
            return;
        }
        BotWorld.answered(bot.getId(), player.getId());
        BotThread.said(bot, player, chan, false, text);
        String facts = null;
        Set<Long> allowed = Set.of();
        BotDealIntent.Reading ask = null;
        boolean brain = false;
        synchronized (d) {
            syncWindow(d);
            if (DEALS.get(bot.getId()) != d) {
                return;
            }
            d.heard = text;
            BotDealIntent.Reading r = given != null ? given : BotDealIntent.read(text, ctx(d));
            if (given == null && unread(r) && BotTradeText.model() && !(player.getClient() instanceof BotClient)) {
                ask = r;
                facts = windowFacts(d);
            } else {
                int spoke = d.spoke, acted = d.acted;
                textEvent(d, r, chan);
                brain = chan != BotTalk.Chan.TRADE && d.spoke == spoke && d.acted == acted && DEALS.get(bot.getId()) == d && BotReply.toBrain(r.intent()); // a line the machine has no move for is answered, not dropped
                if (chan == BotTalk.Chan.TRADE && d.spoke == spoke && DEALS.get(bot.getId()) == d && (r.intent() == Intent.CHITCHAT || r.intent() == Intent.UNCLEAR)) { // a placed intent's silence is the machine's own (a repeat, a hold)
                    facts = dealFacts(d);
                    allowed = allowedNumbers(d, text);
                }
            }
        }
        if (ask != null) {
            BotDealIntent.Reading rules = ask;
            String f = facts;
            TALK.execute(() -> {
                BotDealIntent.Reading m = null;
                try {
                    m = modelRead(rules, text, f);
                } catch (Exception e) {
                    // model down or late: the rules' reading stands
                }
                BotDealIntent.Reading use = m != null ? m : rules;
                go(() -> text(bot, player, text, chan, use));
            });
        } else if (facts != null) {
            unplaced(bot, player, text, facts, allowed);
        } else if (brain) {
            BotReply.brain(bot, player, text, chan);
        }
    }

    /** The rules could not place the line: no intent, or a price with no amount. */
    private static boolean unread(BotDealIntent.Reading r) {
        Slots s = r.slots();
        return r.needsModel() || r.intent() == Intent.OFFER && (s == null || s.amount() == 0 && s.delta() == 0 && !s.split());
    }

    /** The model's read of the line as the machine's intent; the amount comes from the text, never from the model. Null = it placed nothing. */
    private static BotDealIntent.Reading modelRead(BotDealIntent.Reading rules, String text, String facts) throws Exception {
        BotTrade.In in = BotTradeText.readLlm(text, facts);
        long mesos = BotDealIntent.mesosIn(text);
        if (in == null || in == BotTrade.In.CHAT || (in == BotTrade.In.OFFER || in == BotTrade.In.COUNTER) && mesos <= 0) {
            return null;
        }
        Intent it = in == BotTrade.In.OFFER || in == BotTrade.In.COUNTER ? Intent.OFFER : Intent.valueOf(in.name());
        Slots sl = rules.slots() == null ? Slots.NONE : rules.slots();
        if (it == Intent.OFFER) {
            sl = new Slots(sl.item(), sl.qty(), sl.all(), mesos, sl.each(), sl.net(), BotTradeText.isFinal(text), sl.split(), 0, sl.side(), sl.spec());
        }
        return new BotDealIntent.Reading(it, sl, false);
    }

    /** What the server says is in the window, for the model. */
    private static String windowFacts(Deal d) {
        Trade t = d.bot.getTrade();
        return t == null || !t.isFullTrade() ? "the trade window is not open yet." : "his side of the window: " + BotTalk.describe(d.seen, d.seenMesos > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) d.seenMesos) + ".";
    }

    private static final Executor TALK = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "bot-deal-talk");
        t.setDaemon(true);
        return t;
    });

    /** The deal as the model may know it: both sides of the window, the item, what the bot wants, the number on the table. Never the bot's limit. */
    private static String dealFacts(Deal d) {
        Session s = d.s;
        Trade t = d.bot.getTrade();
        StringBuilder b = new StringBuilder(windowFacts(d)).append(" Your side: ").append(t == null ? "nothing" : BotTalk.describe(t.getItems(), t.getMeso())).append('.');
        if (s.role != null) {
            b.append(" You are the ").append(s.role == Role.BUYER ? "buyer" : "seller").append(s.lines.isEmpty() ? "." : s.role == Role.BUYER ? ": you want " + itemName(s) + " from him." : ": you want to sell " + itemName(s) + ".");
        }
        if (s.standing != null) {
            b.append(" The number on the table is ").append(BotMerchant.num(s.standing.total())).append(s.standing.byMe() ? " (yours)" : " (his)").append(s.standing.fin() ? ", final" : "").append('.');
        }
        return b.toString();
    }

    /** The only prices a model move may carry: his own number, the one on the table, the bot's last, the agreed terms. */
    private static Set<Long> allowedNumbers(Deal d, String text) {
        Session s = d.s;
        Set<Long> n = new HashSet<>();
        n.add(BotTradeText.mesosIn(text));
        n.add(s.myLast);
        n.add(s.hisLast);
        if (s.standing != null) {
            n.add(s.standing.total());
        }
        if (s.terms != null) {
            n.add(s.terms.total());
        }
        n.remove(0L);
        return n;
    }

    private static final Pattern BIG = Pattern.compile("\\d{3,}");

    /** True when every price in the line (5k, 12,000) is one of the allowed numbers. */
    private static boolean pricesIn(String line, Set<Long> allowed) {
        Matcher m = BIG.matcher(BotTradeText.expand(line));
        while (m.find()) {
            if (!allowed.contains(Long.parseLong(m.group()))) {
                return false;
            }
        }
        return true;
    }

    /**
     * A line in an open window the machine did not place: the model picks one validated move (a trade tool, or just chat); the pool answers when it is
     * down, late, over budget or asks for a number the code did not give. Never silence. Every such line is noted "unplaced: <tool>" in bot_talk.
     */
    private static void unplaced(Character bot, Character player, String text, String facts, Set<Long> allowed) {
        Trade t = bot.getTrade();
        if (t == null || !t.isFullTrade() || player.getClient() instanceof BotClient) {
            return;
        }
        if (!BotTradeText.model()) {
            pool(bot, player);
            return;
        }
        TALK.execute(() -> {
            long t0 = System.currentTimeMillis();
            BotBrain.Action a = null;
            try {
                a = BotTradeTurn.ask(bot, player, text, facts);
            } catch (Exception e) {
                // down, late or over budget: the pool
            }
            if (bot.getTrade() == null) {
                return;
            }
            String price = a == null ? "" : a.action().equals("offer") ? a.arg("price") : a.arg();
            if (a == null || BotTradeTurn.TOOLS.contains(a.action()) && Set.of("offer", "counter", "put_mesos").contains(a.action()) && !allowed.contains(BotTradeText.mesosIn(price))) {
                pool(bot, player);
                return;
            }
            String note = "unplaced: " + (BotTradeTurn.TOOLS.contains(a.action()) ? a.action() : "say");
            MODEL_MS.set(System.currentTimeMillis() - t0);
            NOTE.set(note);
            try {
                BotTradeTurn.Out o = BotTradeTurn.run(bot, player, a);
                if (!o.spoken()) {
                    boolean quiet = o.say().isBlank() && o.ok() && !o.tool().equals("say");
                    if (!quiet && (o.say().isBlank() || !pricesIn(o.say(), allowed))) {
                        pool(bot, player);
                    } else if (!quiet && bot.getTrade() != null) {
                        BotTalk.how(note);
                        deliver(bot, player, BotTalk.Chan.TRADE, o.say(), MODEL_MS.get());
                    }
                }
            } finally {
                NOTE.remove();
                MODEL_MS.remove();
            }
        });
    }

    /** The pool's "huh", noted as an unplaced line. */
    private static void pool(Character bot, Character player) {
        BotTalk.how("unplaced: pool");
        say(bot, player, SayKey.UNCLEAR, BotTalk.Chan.TRADE, null);
        BotTalk.takeHow(null);
    }

    private static BotDealIntent.Ctx ctx(Deal d) {
        int[] ad = server.bot.life.BotHangout.advertised(d.bot, BotClock.now());
        Item w = d.seen.isEmpty() ? null : d.seen.get(d.seen.size() - 1);
        return new BotDealIntent.Ctx(d.s.phase, d.s.role, d.s.standing, w == null ? 0 : w.getItemId(), ad == null ? 0 : ad[1], d.bot.getName());
    }

    private static void textEvent(Deal d, BotDealIntent.Reading r, BotTalk.Chan chan) {
        d.variants.clear();
        prepare(d, r);
        if (cheaper(d)) {
            feed(d, Event.of(Kind.BETTER_SEEN, BotClock.now()));
            return;
        }
        feed(d, Event.text(BotClock.now(), r.intent(), r.slots(), chan));
        if (d.s.phase == Phase.HAGGLE && d.s.role == Role.BUYER) { // the other variants he wants, each named with its own price
            for (Line l : d.variants) {
                perform(d, Act.say(SayKey.NAME_AND_BID, d.s.place == Place.WINDOW ? BotTalk.Chan.TRADE : d.s.outChan, Map.of("n", l.unitOpen * l.qty, "item", l.name, "nth", 1)));
            }
            if (!d.variants.isEmpty() && d.s.place == Place.WINDOW && d.s.hisItems.isEmpty()) {
                speakNow(d, SayKey.PUT_ITEM_PLS);
            }
        }
        d.variants.clear();
    }

    /** A buyer haggling for an item he has seen at least a tenth cheaper at a stall (his own memory): he changes his mind before the terms are agreed. */
    private static boolean cheaper(Deal d) {
        Session s = d.s;
        if (s.role != Role.BUYER || s.phase != Phase.HAGGLE || s.lines.size() != 1 || s.hisLast <= 0) {
            return false;
        }
        Line l = s.lines.get(0);
        BotMarket.Seen seen = mk().cheapestSeen(d.bot, l.itemId);
        return seen != null && seen.unitPrice() * l.qty * 10 < s.hisLast * 9;
    }

    /** Window open/close from the server's own trade object. */
    private static void syncWindow(Deal d) {
        Trade t = d.bot.getTrade();
        boolean full = t != null && t.isFullTrade();
        if (full && d.s.place != Place.WINDOW && d.s.phase != Phase.DONE && d.s.phase != Phase.FAILED) {
            d.windowSeen = true;
            d.pending = false;
            d.placed = 0;
            d.seen.clear();
            d.seenMesos = 0;
            d.hurtMark = 0;
            if (d.s.phase == Phase.CONTACT) {
                adFacts(d);
            }
            feed(d, Event.of(Kind.WINDOW_OPEN, BotClock.now()));
            if (d.s.phase == Phase.CONTACT && d.s.origin != Origin.BOT && !d.mine && d.s.adLine != null && DEALS.get(d.bot.getId()) == d) {
                feed(d, Event.text(BotClock.now(), d.s.role == Role.SELLER ? Intent.ASK_PRICE : Intent.ASK_SHOW, Slots.NONE, BotTalk.Chan.TRADE));
            }
        }
        if (full && d.s.place == Place.WINDOW && DEALS.get(d.bot.getId()) == d) {
            poll(d);
        }
    }

    /** What is new in his half of the window: items first, then the mesos total. */
    private static void poll(Deal d) {
        Trade ht = d.player.getTrade();
        if (ht == null) {
            return;
        }
        if (d.bot.getTrade().isLocked() && (d.seen.size() != ht.getItems().size() || d.seenMesos != ht.getMeso())) { // he changed it after I confirmed: never stay locked on other contents
            feed(d.bot, BotActs.miniRoomExit(), "scam check: window changed after he confirmed");
            feed(d, Event.windowClosed(BotClock.now(), Cause.MANUAL));
            return;
        }
        for (Item it : new ArrayList<>(ht.getItems())) {
            if (d.seen.stream().noneMatch(x -> x == it) && DEALS.get(d.bot.getId()) == d && !reading(d, it)) {
                d.seen.add(it);
                windowFacts(d, it);
                feed(d, Event.item(BotClock.now(), it.getItemId(), Math.max(1, it.getQuantity()), sigOf(it), name(it.getItemId())));
            }
        }
        long m = ht.getMeso();
        if (m != d.seenMesos && DEALS.get(d.bot.getId()) == d) {
            d.seenMesos = m;
            d.saidNumber = -1; // his mesos are an answer too
            feed(d, Event.mesos(BotClock.now(), m));
        }
    }

    /** A buyer looks over a scrolled equip before his first word about it: true while he still reads (the item is picked up again on a later tick). */
    private static boolean reading(Deal d, Item it) {
        if (!(it instanceof Equip) || d.s.role == Role.SELLER || d.s.role == Role.SWAP) {
            return false;
        }
        int passed = BotWorth.traits(it).successes();
        long until = passed == 0 ? 0 : d.readUntil.computeIfAbsent(it, k -> BotClock.now() + BotVoice.readMs(d.bot.getId(), passed));
        return BotClock.now() < until;
    }

    /** The buyer session's numbers into the player's thread. */
    private static void note(Deal d) {
        Session s = d.s;
        if (s.role != Role.BUYER && s.role != Role.SELLER || s.lines.size() != 1 || s.myLast <= 0 || d.player.getClient() instanceof BotClient) {
            return;
        }
        Line l = s.lines.get(0);
        BotThread.Topic t = BotThread.topic(d.bot.getId(), d.player.getId(), l.itemId, l.qty, l.statSig, s.role == Role.BUYER ? BotThread.Side.BUY : BotThread.Side.SELL);
        BotThread.offered(t, s.myLast, s.outChan, s.myFinal);
        t.limit = l.unitLimit * l.qty;
        t.hisAsk = s.hisLast > 0 ? s.hisLast : t.hisAsk;
        t.hisAskChan = s.hisLast > 0 ? s.chan : t.hisAskChan;
        t.status = s.phase == Phase.DONE ? BotThread.Status.DONE : s.phase == Phase.FAILED ? BotThread.Status.DEAD : s.phase.compareTo(Phase.AGREED) >= 0 ? BotThread.Status.AGREED : BotThread.Status.OPEN;
        t.agreed = t.status == BotThread.Status.AGREED || t.status == BotThread.Status.DONE ? s.terms == null ? t.agreed : s.terms.total() : 0;
        t.myFinal = s.myFinal;
    }

    private static List<Act> feed(Deal d, Event e) {
        synchronized (d) {
            facts(d);
            d.timer = e.kind() == Kind.TICK;
            List<Act> acts = BotReply.merge(BotDealFsm.step(d.s, e));
            BotDealFsm.budget(d.s);
            for (Act a : acts) {
                perform(d, a);
            }
            for (String r : d.s.rel) {
                BotRelation.Event ev = switch (r) {
                    case "SCAM" -> BotRelation.Event.SCAM;
                    case "LOWBALL" -> BotRelation.Event.LOWBALL;
                    default -> null; // FAIR_DEAL / GIFT are BotReact.traded's; PUSHY, FLAKE, BEG have no event
                };
                if (ev != null) {
                    BotRelation.note(d.bot.getId(), d.player, ev);
                }
            }
            d.s.rel.clear();
            note(d);
            if (d.s.phase == Phase.DONE || d.s.phase == Phase.FAILED) {
                finish(d);
            }
            return acts;
        }
    }

    // ---- acts ----

    private static void perform(Deal d, Act a) {
        Session s = d.s;
        if (a.type() != ActType.SAY) {
            d.acted++;
        }
        switch (a.type()) {
            case SAY -> speak(d, a);
            case PUT_ITEM -> {
                Line l = a.line() < s.lines.size() ? s.lines.get(a.line()) : null;
                Item it = l == null ? null : current(d.bot, d.own.get(l), l.qty);
                if (it == null) {
                    if (l != null && !placedInWindow(d, l)) {
                        feed(d, Event.of(Kind.ITEM_GONE, BotClock.now()));
                    }
                } else {
                    put(d, it, l.qty);
                }
            }
            case PUT_MESOS -> feed(d.bot, BotActs.tradeMeso((int) Math.min(Integer.MAX_VALUE, a.mesos())));
            case CONFIRM -> feed(d.bot, BotActs.tradeConfirm());
            case INVITE -> {
                if (a.vars().get("accept") != null) {
                    d.wantAccept = true;
                    d.pending = true;
                    d.mine = false;
                    start(d);
                } else {
                    d.why = d.s.origin == Origin.BOT ? "his own offer" : "player asked to trade";
                    invite(d);
                }
            }
            case WALK -> {
                d.safe = false;
                d.spot = null;
                d.rope = null;
                d.calmUntil = 0;
            }
            case LEAVE -> {
                if (d.bot.getTrade() != null) {
                    feed(d.bot, a.vars().get("decline") != null ? decline() : BotActs.miniRoomExit(), (String) a.vars().get("why"));
                }
            }
            case CHANGE_ITEM -> {
                if (d.bot.getTrade() != null) {
                    feed(d.bot, BotActs.miniRoomExit());
                }
                d.seen.clear();
            }
            default -> {
            }
        }
    }

    private static void speak(Deal d, Act a) {
        SayKey key = a.key();
        if (key == SayKey.THANKS_DONE || key == SayKey.GIFT_THANKS || d.player.getClient() instanceof BotClient || d.timer && BotReply.held(d.bot, d.player, key)) {
            return;
        }
        if (key == SayKey.INV_FULL_YOU) {
            key = d.unique ? SayKey.UNIQUE_HELD : d.closer == d.bot ? SayKey.INV_FULL_ME : key;
        }
        Map<String, Object> v = new HashMap<>(a.vars());
        v.remove("alsoKey");
        v.remove("alsoVars");
        alias(d, v);
        v.put("said", ((Number) v.getOrDefault("nth", 1)).intValue() - 1);
        v.put("saidLines", d.said);
        BotTalk.Chan ch = a.chan() == null ? d.s.outChan : a.chan();
        boolean window = d.bot.getTrade() != null && d.bot.getTrade().isFullTrade();
        if (ch == BotTalk.Chan.TRADE && !window) {
            ch = d.s.outChan == BotTalk.Chan.TRADE ? BotTalk.Chan.MAP : d.s.outChan;
        }
        if (ch == BotTalk.Chan.MAP && !near(d.bot, d.player) || ch != BotTalk.Chan.MAP && ch != BotTalk.Chan.TRADE && ch != BotTalk.Chan.SHOP) {
            ch = BotTalk.Chan.WHISPER;
        }
        BotVoice.Register reg = ch == BotTalk.Chan.TRADE ? BotVoice.Register.WINDOW : BotVoice.Register.TALK;
        String line = BotDealSay.say(key, reg, d.bot.getId(), v, (int) (BotClock.now() / 1000) + key.ordinal() * 7 + d.lines++);
        if (line == null) {
            return;
        }
        SayKey alsoKey = (SayKey) a.vars().get("alsoKey");
        Map<String, Object> av = null;
        String other = null;
        if (alsoKey != null) {
            av = new HashMap<>((Map<String, Object>) a.vars().get("alsoVars"));
            alias(d, av);
            av.put("said", ((Number) av.getOrDefault("nth", 1)).intValue() - 1);
            av.put("saidLines", d.said);
            int seed = (int) (BotClock.now() / 1000) + alsoKey.ordinal() * 7 + d.lines++;
            for (int i = 0; i < 12 && (i == 0 || other != null && repeatsNumber(line, other)); i++) { // one price per line: "fine, 2.5k, ur turn, 2.5k" reads broken
                other = BotDealSay.say(alsoKey, reg, d.bot.getId(), av, seed + i * 31);
            }
            if (other != null && repeatsNumber(line, other)) {
                other = null;
            }
        }
        String pool = other == null ? line : line.replaceAll("[,.]$", "") + (line.matches(".*[?!]$") ? " " : ", ") + other;
        d.said.add(pool);
        d.lastLines.add(pool);
        List<String> tap = TAP.get();
        if (tap != null) {
            tap.add(pool);
        }
        d.spoke++;
        BotTrade.Out out = WORDED.get(key);
        Map<String, Object> wv = v;
        String rest = other;
        if (out == null && alsoKey != null && WORDED.get(alsoKey) != null) { // the worded part is the second key: the first says its pool words beside it
            out = WORDED.get(alsoKey);
            wv = av;
            rest = line;
        }
        boolean price = out == BotTrade.Out.ACCEPT || out == BotTrade.Out.DECLINE || wv.get("n") instanceof Number;
        if (out != null && price && !(d.player.getClient() instanceof BotClient) && BotTradeText.model() && wv.get("alt") == null) {
            word(d, out, wv.get("n") instanceof Number n ? n.longValue() : 0, ch, pool, NOTE.get(), rest, wv.get("qty") instanceof Number q ? q.intValue() : 1);
            return;
        }
        if (NOTE.get() != null) {
            BotTalk.how(NOTE.get());
        }
        deliver(d.bot, d.player, ch, pool, MODEL_MS.get());
    }

    private static boolean repeatsNumber(String a, String b) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d[\\d.,]*[kmb]?").matcher(b);
        while (m.find()) {
            if (a.matches(".*(?<![\\d.])" + java.util.regex.Pattern.quote(m.group()) + "(?![\\d.]).*")) {
                return true;
            }
        }
        return false;
    }

    /** Lines a tool call's step said, for the one that called it (the tool's result carries them). */
    private static final ThreadLocal<List<String>> TAP = new ThreadLocal<>();

    private static final Map<SayKey, BotTrade.Out> WORDED = Map.of(SayKey.QUOTE, BotTrade.Out.QUOTE, SayKey.NAME_AND_BID, BotTrade.Out.COUNTER, SayKey.COUNTER, BotTrade.Out.COUNTER,
            SayKey.FINAL, BotTrade.Out.FINAL, SayKey.ACCEPT, BotTrade.Out.ACCEPT, SayKey.DECLINE_PRICE, BotTrade.Out.DECLINE);

    private static final Pattern DIGITS = Pattern.compile("\\d+");

    /** The model words the move off the thread (who, where, the deal, the last lines) under the trade deadline; the pool line goes when it is down, late or changed a number. The model's time counts as typing time. */
    private static void word(Deal d, BotTrade.Out out, long price, BotTalk.Chan ch, String pool, String note, String rest, int qty) {
        String heard = d.heard == null ? "" : d.heard;
        String window = windowFacts(d) + (d.s.lines.isEmpty() ? "" : " You are talking about: " + itemName(d.s) + ".");
        Character bot = d.bot, player = d.player;
        BotTrade.Trader t = BotTrade.trader(bot.getId());
        Set<String> extra = new HashSet<>();
        Matcher m = DIGITS.matcher(BotTradeText.expand(pool));
        while (m.find()) {
            extra.add(m.group());
        }
        d.mouth = d.mouth.thenRunAsync(() -> {
            long t0 = System.currentTimeMillis();
            String w = null;
            try {
                w = BotTradeText.word(BotTrade.Reply.of(out, price), t, heard, BotReply.context(bot, player) + window, rest, extra, qty);
            } catch (Throwable e) {
                // the pool line
            }
            if (ch != BotTalk.Chan.TRADE || bot.getTrade() != null) {
                if (note != null) {
                    BotTalk.how(note);
                }
                deliver(bot, player, ch, w != null ? w : pool, System.currentTimeMillis() - t0);
            }
        }, TALK);
    }

    /** Where he stands, as a player types it: fm7, fm (the entrance), else the town's name; never a map id. */
    static String where(int map) {
        if (map >= 910000000 && map <= 910000022) {
            return map == 910000000 ? "fm" : "fm" + (map - 910000000);
        }
        for (Data region : DataProviderFactory.getDataProvider(WZFiles.STRING).getData("Map.img").getChildren()) {
            Data m = region.getChildByPath(Integer.toString(map));
            if (m != null) {
                String n = DataTool.getString("streetName", m, "");
                return (n.isEmpty() ? DataTool.getString("mapName", m, "here") : n).toLowerCase();
            }
        }
        return "here";
    }

    /** The pool's slot names for what the machine passes. */
    private static void alias(Deal d, Map<String, Object> v) {
        Session s = d.s;
        if (v.containsKey("stats")) {
            v.putIfAbsent("stat", v.get("stats"));
        }
        if (v.get("room") != null) {
            v.putIfAbsent("need", v.get("room"));
        }
        if (v.get("alt") != null && v.get("price") != null) {
            v.putIfAbsent("altn", v.get("price"));
        }
        if (v.get("map") instanceof Number m) {
            v.put("fm", where(m.intValue()));
        }
        if (v.get("item") == null && !s.lines.isEmpty()) {
            v.put("item", itemName(s));
        }
        if (v.get("item") == null && s.windowLine != null) {
            v.put("item", s.windowLine.name);
        }
        if (v.get("have") == null && v.get("have") == null && !s.lines.isEmpty() && s.lines.get(0).have > 0) {
            v.put("unit", s.lines.get(0).unitOpen);
        }
        if (v.get("wanted") != null && v.get("item") == null) {
            v.put("item", v.get("wanted"));
        }
    }

    private static String itemName(Session s) {
        StringBuilder b = new StringBuilder();
        for (Line l : s.lines) {
            b.append(b.length() > 0 ? " + " : "").append(l.name != null ? l.name : "item " + l.itemId);
        }
        return b.toString();
    }

    private static void deliver(Character bot, Character player, BotTalk.Chan chan, String line, long spentMs) {
        if (player.getClient() instanceof BotClient) {
            return;
        }
        switch (chan) {
            case TRADE -> typed(bot, line, spentMs);
            case MAP -> BotVoice.map(bot, player, player.getName() + " " + line, (s, how) -> inWindow(bot, player, s.substring(s.indexOf(' ') + 1), how));
            case SHOP -> BotVoice.shop(bot, player, line, spentMs);
            default -> BotVoice.whisper(bot, player, line, spentMs, (s, how) -> inWindow(bot, player, s, how));
        }
    }

    /** A line due on map or whisper while the window is open with him goes in the window; the channel is decided when it goes out, not when it was worded. */
    private static boolean inWindow(Character bot, Character player, String line, String how) {
        Trade t = bot.getTrade();
        if (t == null || !t.isFullTrade() || t.getPartner() == null || t.getPartner().getChr() != player) {
            return false;
        }
        if (!repeats(bot, line)) {
            BotTalk.how(how);
            feed(bot, BotActs.tradeChat(line));
        }
        return true;
    }

    /** The same number he just put in the window, the player silent since: never said twice in a row. */
    private static boolean repeats(Character bot, String line) {
        Deal d = DEALS.get(bot.getId());
        long n = BotDealIntent.mesosIn(line);
        if (d == null || n <= 0) {
            return false;
        }
        if (n == d.saidNumber) {
            return true;
        }
        d.saidNumber = n;
        return false;
    }

    private static void typed(Character bot, String text, long spentMs) {
        String how = BotTalk.takeHow(null);
        String s = BotVoice.styled(bot.getId(), text);
        Deal d = DEALS.get(bot.getId());
        long wait = s == null || d == null || !BotVoice.live ? 0 : BotVoice.windowMs(bot.getId(), s, spentMs);
        if (s != null && wait > 0) {
            synchronized (d.typing) {
                d.typing.add(new Object[]{BotClock.now() + wait, s, how});
            }
        } else if (s != null && !repeats(bot, s)) {
            BotTalk.how(how);
            feed(bot, BotActs.tradeChat(s));
            BotTalk.takeHow(null);
        }
    }

    private static void flushTyped(Deal d, long now) {
        while (true) {
            Object[] e;
            synchronized (d.typing) {
                if (d.typing.isEmpty() || (long) d.typing.get(0)[0] > now) {
                    return;
                }
                e = d.typing.remove(0);
            }
            if (d.bot.getTrade() != null && !repeats(d.bot, (String) e[1])) {
                BotTalk.how((String) e[2]);
                feed(d.bot, BotActs.tradeChat((String) e[1]));
                BotTalk.takeHow(null);
            }
        }
    }

    private static void declined(Character bot, String why) {
        BotTalk.why(why);
        try {
            feed(bot, decline());
        } finally {
            BotTalk.why(null);
        }
    }

    /** A packet that closes the window, with the reason the log shows. */
    private static void feed(Character bot, OutPacket o, String why) {
        BotTalk.why(why);
        try {
            feed(bot, o);
        } finally {
            BotTalk.why(null);
        }
    }

    private static void feed(Character bot, OutPacket o) {
        PI.handlePacket(BotPackets.in(o), bot.getClient());
    }

    private static void put(Deal d, Item it, int qty) {
        feed(d.bot, BotActs.tradeItem(it.getInventoryType(), it.getPosition(), (short) qty, d.placed + 1));
        d.placed++;
    }

    /** What a client sends to decline an invite (BotActs keeps its builder package-private). */
    private static OutPacket decline() {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(3);
        return o;
    }

    // ---- facts: what the server says, set before every step ----

    private static void facts(Deal d) {
        Session s = d.s;
        Character bot = d.bot, p = d.player;
        s.myMap = bot.getMapId();
        s.myCh = bot.getClient().getChannel();
        s.botMesos = bot.getMeso();
        s.reserve = BotPlan.reserve(bot) - BotBudget.held(bot.getId());
        BotRelation.Row rel = BotRelation.get(bot.getId(), p.getId());
        s.scammer = rel.scammer();
        s.wary = rel.scammy() > 0;
        s.concede = BotTrade.trader(bot.getId()).concede;
        s.hisInvite = d.hisInvite;
        Character receiver = s.role == Role.BUYER ? p : s.role == null ? null : bot;
        s.lvRoom = receiver != null && receiver.getLevel() < 15 ? Math.max(0, CAP_LV15 - receiver.getMesosTraded()) : Long.MAX_VALUE;
        fairFacts(d);
        boolean sells = s.role == Role.SELLER || s.role == Role.SWAP || s.role == Role.GIVER;
        s.itemGone = sells && gone(d);
        s.cantHold = false;
        if (s.role == Role.SELLER && !s.lines.isEmpty()) {
            long open = 0;
            for (Line l : s.lines) {
                open += l.unitOpen * l.qty;
            }
            s.cantHold = !bot.canHoldMeso((int) Math.min(Integer.MAX_VALUE, open - Trade.getFee(open)));
        }
        s.bagFull = false;
        s.fitQty = -1;
        if (s.role == Role.BUYER || s.role == Role.RECEIVER) {
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            for (Line l : s.lines) {
                if (ii.isPickupRestricted(l.itemId) && bot.haveItem(l.itemId)) {
                    continue; // already held and unique: the server's own cancel says it (UNIQUE_HELD)
                }
                if (!InventoryManipulator.checkSpace(bot.getClient(), l.itemId, l.qty, "")) {
                    s.bagFull = true;
                    int fit = 0;
                    for (int q = l.qty - 1; q >= 1 && fit == 0; q--) {
                        fit = InventoryManipulator.checkSpace(bot.getClient(), l.itemId, q, "") ? q : 0;
                    }
                    s.fitQty = fit;
                }
            }
        }
    }

    /** What the item he sells is worth to this bot (the instance in his window when it is the line's), once per set of lines. */
    private static void fairFacts(Deal d) {
        Session s = d.s;
        List<Item> hers = d.player.getTrade() == null ? List.of() : d.player.getTrade().getItems();
        String key = s.role == Role.BUYER ? s.lines.stream().map(l -> l.itemId + "x" + l.qty).collect(java.util.stream.Collectors.joining(",")) + "/" + hers.size() : "";
        if (key.equals(d.fairKey)) {
            return;
        }
        d.fairKey = key;
        s.fair = s.fairLow = 0;
        if (d.seeded || s.role != Role.BUYER || s.lines.isEmpty()) { // a continued shop offer is never re-priced as a worth correction
            return;
        }
        for (Line l : s.lines) {
            Item his = hers.stream().filter(i -> i.getItemId() == l.itemId).findFirst().orElse(null);
            BotWorth.Quote q = BotWorth.quote(his != null ? his : newItem(l.itemId, l.qty), d.bot);
            s.fair += q.fair();
            s.fairLow += q.low();
        }
        s.tellsWorth = tells(BotPersona.of(d.bot), BotRelation.get(d.bot.getId(), d.player.getId()).known(), d.bot.getId(), d.player.getId());
    }

    /** Most personas correct a player who prices his item far under its worth; a merchant or grinder does about half the time, by his generous knob and whether he knows the player. */
    static boolean tells(BotPersona.Persona p, boolean known, int botId, int playerId) {
        if (p.type() != BotPersona.Archetype.MERCHANT && p.type() != BotPersona.Archetype.GRINDER) {
            return true;
        }
        int chance = Math.min(100, p.generous() + 25 + (known ? 25 : 0));
        return new java.util.Random(botId * 31L + playerId).nextInt(100) < chance;
    }

    /** The bot sells and an item of the deal left his bag (and is not in the window). */
    private static boolean gone(Deal d) {
        for (Line l : d.s.lines) {
            Item it = d.own.get(l);
            if (it != null && current(d.bot, it, l.qty) == null && !placedInWindow(d, l)) {
                return d.s.role == Role.SELLER || d.s.role == Role.SWAP || d.s.role == Role.GIVER;
            }
        }
        return false;
    }

    private static boolean placedInWindow(Deal d, Line l) {
        Trade t = d.bot.getTrade();
        return t != null && t.getItems().stream().anyMatch(i -> i.getItemId() == l.itemId);
    }

    /** The live stack in his bags (never what he wears) that still holds the item and quantity. */
    private static Item current(Character bot, Item it, int qty) {
        if (it == null) {
            return null;
        }
        Item cur = bot.getInventory(it.getInventoryType()).getItem(it.getPosition());
        if (cur != null && cur.getItemId() == it.getItemId() && cur.getQuantity() >= qty) {
            return cur;
        }
        return held(bot, it.getItemId(), qty);
    }

    private static Item held(Character bot, int id, int qty) {
        for (InventoryType type : BAGS) {
            for (Item it : bot.getInventory(type)) {
                if (it.getItemId() == id && it.getQuantity() >= qty) {
                    return it;
                }
            }
        }
        return null;
    }

    // ---- facts for a line of text: what the named item is, whose it is, what it is worth ----

    private static BotMarket mk() {
        return BotMarket.impl.get();
    }

    static String name(int id) {
        String n = ItemInformationProvider.getInstance().getName(id);
        Map<String, Integer> st = ItemInformationProvider.getInstance().getEquipStats(id);
        Integer rate = st == null ? null : st.get("success");
        return n == null ? "that" : n.toLowerCase() + (rate != null && rate > 0 && rate < 100 && id / 10000 == 204 && !n.contains(rate + "%") ? " " + rate + "%" : ""); // "accuracy 10%" names its rate already
    }

    private static String list(List<Item> items) {
        if (items.isEmpty()) {
            return "nothing";
        }
        List<String> out = new ArrayList<>();
        for (Item it : items) {
            out.add(it.getQuantity() + "x " + name(it.getItemId()));
        }
        return String.join(", ", out);
    }

    /** A readable stat signature of an equip (stats, slots left, level); null for anything else. */
    static String sigOf(Item it) {
        if (!(it instanceof Equip e)) {
            return null;
        }
        String[] names = {"str", "dex", "int", "luk", "watk", "matk", "wdef", "mdef", "acc", "avoid", "speed", "jump", "hp", "mp"};
        int[] v = {e.getStr(), e.getDex(), e.getInt(), e.getLuk(), e.getWatk(), e.getMatk(), e.getWdef(), e.getMdef(), e.getAcc(), e.getAvoid(), e.getSpeed(), e.getJump(), e.getHp(), e.getMp()};
        List<String> st = new ArrayList<>();
        for (int i = 0; i < v.length; i++) {
            if (v[i] != 0) {
                st.add(names[i] + " " + v[i]);
            }
        }
        return (st.isEmpty() ? "no stats" : String.join(", ", st)) + ", " + e.getUpgradeSlots() + " slots, lv" + e.getLevel();
    }

    /** A price check on an item whose market history is thinner than this is answered as a guess. */
    private static final double UNSURE_BELOW = 0.3;
    private static final String[] STAT_WORDS = {"str", "dex", "int", "luk", "att", "magic att", "wdef", "mdef", "acc", "avoid", "speed", "jump", "hp", "mp"};

    /** The equip instance in a player's words (BotWorth.traits for slots and scrolls); null for anything else. */
    static BotDealFsm.Look lookOf(Item it) {
        if (!(it instanceof Equip e)) {
            return null;
        }
        BotWorth.Traits t = BotWorth.traits(e);
        int[] v = {e.getStr(), e.getDex(), e.getInt(), e.getLuk(), e.getWatk(), e.getMatk(), e.getWdef(), e.getMdef(), e.getAcc(), e.getAvoid(), e.getSpeed(), e.getJump(), e.getHp(), e.getMp()};
        int[] first = {4, 5, 0, 1, 2, 3, 6, 7, 8, 9, 10, 11, 12, 13};
        List<String> st = new ArrayList<>();
        for (int i : first) {
            if (v[i] != 0 && st.size() < 2) {
                st.add(v[i] + " " + STAT_WORDS[i]);
            }
        }
        Integer req = ItemInformationProvider.getInstance().getEquipLevelReq(e.getItemId());
        int passed = t.successes(), used = t.scrollsUsed(), left = e.getUpgradeSlots();
        return new BotDealFsm.Look(st.isEmpty() ? "no stats" : String.join(", ", st), left + " slots left", passed > 0 ? passed + " scrolled" : used > 0 ? used + " slots used" : "clean",
                req == null || req <= 0 ? null : "lv " + req, e.getWatk() > 0 ? e.getWatk() : e.getMatk(), left, passed, used);
    }

    private static Line lineOf(int id, int qty, long open, long limit, String sig, int have) {
        Line l = new Line();
        l.itemId = id;
        l.qty = Math.max(1, qty);
        l.unitOpen = open / l.qty;
        l.unitLimit = limit / l.qty;
        l.statSig = sig;
        l.name = name(id);
        l.have = have;
        return l;
    }

    private static Item newItem(int id, int qty) {
        return BotEcon.item(id, qty);
    }

    private static BotMarket.Relation relation(Deal d) {
        BotRelation.Row r = BotRelation.get(d.bot.getId(), d.player.getId());
        boolean buddy = d.bot.getBuddylist().containsVisible(d.player.getId());
        boolean party = d.bot.getParty() != null && d.bot.getParty().getMemberById(d.player.getId()) != null;
        return new BotMarket.Relation(r.deals(), r.friend(), buddy, party, false, r.score(), r.scammy() > 0);
    }

    /** One of his own stacks as a line he sells: the market's ask down to its floor. */
    private static Line sellLine(Deal d, Set<Integer> ids, int qty) {
        for (BotMarket.Offer o : mk().sells(d.bot)) {
            Item it = o.item();
            if (ids.contains(it.getItemId())) {
                int have = Math.max(1, o.qty());
                Line l = lineOf(it.getItemId(), qty > 0 ? Math.min(qty, have) : have, o.ask() * Math.max(1, qty > 0 ? Math.min(qty, have) : have) / have,
                        o.floor() * Math.max(1, qty > 0 ? Math.min(qty, have) : have) / have, sigOf(it), have);
                l.unitOpen = o.ask() / have;
                l.unitLimit = o.floor() / have;
                l.look = lookOf(it);
                d.own.put(l, it);
                return l;
            }
        }
        return null;
    }

    /** Anything in his bags the player names, by id or by what his words describe ("the helmet for warrior"): asked, he sells a spare he would have taken to the NPC. */
    private static Line heldLine(Deal d, Set<Integer> ids, String said, int qty) {
        List<BotOrders.Target> ts = said == null || said.matches("\\d+") ? List.of() : BotTradeParse.parse("wtb " + said, true).stream().map(BotOrders.Order::target).toList();
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (InventoryType t : new InventoryType[]{InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC}) {
            for (Item it : d.bot.getInventory(t)) {
                int id = it.getItemId();
                if (it.isUntradeable() || ii.isCash(id) || ii.isDropRestricted(id) || BotValue.fate(d.bot, it) == BotValue.Fate.USE
                        || !ids.contains(id) && ts.stream().noneMatch(x -> x.fits(id))) {
                    continue;
                }
                Line market = sellLine(d, Set.of(id), qty);
                if (market != null) {
                    return market;
                }
                BotTrade.Band b = mk().price(d.bot, it, BotOrders.Side.SELL);
                int have = Math.max(1, it.getQuantity()), n = qty > 0 ? Math.min(qty, have) : have;
                Line l = lineOf(id, n, b.ceil() * n / have, b.floor() * n / have, sigOf(it), have);
                l.unitOpen = b.ceil() / have;
                l.unitLimit = b.floor() / have;
                l.look = lookOf(it);
                d.own.put(l, it);
                return l;
            }
        }
        return null;
    }

    private static BotMarket.Interest interest(Deal d, int id, int qty) {
        Character p = d.player;
        BotOrders.Target t = new BotOrders.Target(Set.of(id), BotTradeParse.catOf(id), 0, 0, 0, "");
        return mk().interest(d.bot, new BotOrders.Order(0, p.getId(), p.getName(), false, BotOrders.Side.SELL, t, qty, 0, false, false,
                p.getClient().getChannel(), p.getMapId(), BotClock.now(), ""));
    }

    /** The substitute rule needs the offered item to be of the kind he wants. */
    private static boolean related(Deal d, int id) {
        BotOrders.Cat cat = BotTradeParse.catOf(id);
        if (cat != BotOrders.Cat.NONE && cat != BotOrders.Cat.UNKNOWN && d.like == cat) { // no kind is not a kind he likes
            return true;
        }
        for (BotMarket.Want w : mk().wants(d.bot)) {
            if (w.target().cat() == cat || w.target().ids().stream().anyMatch(i -> BotTradeParse.catOf(i) == cat)) {
                return true;
            }
        }
        return false;
    }

    private static String wanted(Deal d) {
        for (BotMarket.Want w : mk().wants(d.bot)) {
            if (!w.target().ids().isEmpty()) {
                return name(w.target().ids().iterator().next());
            }
            if (w.target().cat() != null && w.target().cat() != BotOrders.Cat.NONE && w.target().cat() != BotOrders.Cat.UNKNOWN) {
                return w.target().cat().name().toLowerCase();
            }
        }
        return null;
    }

    /** A line he buys: the instance's own bounds when the market has them, else the order's. */
    private static Line buyLine(Deal d, Item inst, int qty, BotMarket.Interest in) {
        long open = in.open(), limit = in.limit();
        int base = Math.max(1, in.qty());
        BotMarket.Haggle h = mk().haggle(d.bot, inst, BotOrders.Side.BUY, relation(d), BotMarket.Venue.TRADE);
        if (h.open() > 0 && h.walk() > 0) {
            open = h.open();
            limit = h.walk();
            base = Math.max(1, inst.getQuantity());
        }
        Line l = lineOf(inst.getItemId(), qty, open * Math.max(1, qty) / base, limit * Math.max(1, qty) / base, sigOf(inst) != null && inst == in.item() ? null : sigOf(inst), 0);
        l.look = lookOf(inst);
        return l;
    }

    /** One line per wanted variant of a named item: the order's own bounds, rounded as players write, identical prices once, the highest first. */
    private static List<Line> variants(Deal d, Set<Integer> ids, int qty) {
        List<Line> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (int id : ids) {
            BotMarket.Interest in = interest(d, id, qty);
            Item inst = in != null && in.item() != null ? in.item() : newItem(id, qty);
            if (in == null && related(d, id)) {
                in = BotPlan.offered(d.bot, inst, qty);
            }
            if (in == null) {
                continue;
            }
            int base = Math.max(1, in.qty());
            Line l = lineOf(id, qty, BotTrade.roundDown(in.open() * qty / base), BotTrade.roundDown(in.limit() * qty / base), null, 0);
            if (seen.add(l.unitOpen + "/" + l.unitLimit + "/" + l.name)) {
                out.add(l);
            }
        }
        out.sort((a, b) -> Long.compare(b.unitLimit, a.unitLimit));
        return out;
    }

    private static Line buyLine(Deal d, Set<Integer> ids, int qty) {
        List<Line> all = variants(d, ids, qty);
        return all.isEmpty() ? null : all.get(0);
    }

    private static Set<Integer> idsOf(String item, String spec) {
        Set<Integer> ids = new LinkedHashSet<>();
        if (item == null) {
            return ids;
        }
        if (item.matches("\\d+")) {
            ids.add(Integer.parseInt(item));
            return ids;
        }
        for (BotOrders.Order o : BotTradeParse.parse("wtb " + item, true)) {
            ids.addAll(o.target().ids());
        }
        if (spec != null && spec.endsWith("%") && ids.size() > 1) {
            int pct = Integer.parseInt(spec.substring(0, spec.length() - 1).replaceAll("\\D.*", "").isEmpty() ? "0" : spec.substring(0, spec.length() - 1).replaceAll("\\D.*", ""));
            Set<Integer> only = new LinkedHashSet<>();
            for (int id : ids) {
                Integer have = ItemInformationProvider.getInstance().getEquipStats(id) == null ? null : ItemInformationProvider.getInstance().getEquipStats(id).get("success");
                if (have != null && have == pct) {
                    only.add(id);
                }
            }
            if (!only.isEmpty()) {
                return only;
            }
        }
        return ids;
    }

    /** His window item as the subject; the deal's own hold does not count against it. */
    private static void windowFacts(Deal d, Item it) {
        BotBudget.release(d.bot.getId(), d.s);
        try {
            windowLook(d, it);
        } finally {
            BotDealFsm.budget(d.s);
        }
    }

    /** His window item as the subject: priced as that instance, never as the item the words name. */
    private static void windowLook(Deal d, Item it) {
        Session s = d.s;
        s.serve = Serve.OK;
        s.windowLine = null;
        int qty = Math.max(1, it.getQuantity());
        if (s.terms != null && s.role == Role.BUYER && s.hisItems.isEmpty() && (s.phase == Phase.AGREED || s.phase == Phase.SETTLE)
                && s.terms.lines().stream().noneMatch(l -> l.itemId == it.getItemId())) {
            substitute(d, it, qty);
            return;
        }
        if (!BotPlan.tradeable(it)) {
            s.serve = Serve.CANT_TRADE;
            return;
        }
        BotMarket.Interest in = interest(d, it.getItemId(), qty);
        if (in == null && related(d, it.getItemId())) {
            in = BotPlan.offered(d.bot, it, qty);
        }
        if (in == null) {
            s.serve = Serve.NOT_WANTED;
            s.wantedItem = wanted(d);
            s.pending = null;
            return;
        }
        s.windowLine = buyLine(d, it, qty, in);
        s.windowLine.statSig = sigOf(it);
        s.pending = s.lines.isEmpty() ? null : s.windowLine;
    }

    /** He put another item than the agreed one: priced by what it is worth to him, never above the agreed total; not worth anything = the machine's wrong item. */
    private static void substitute(Deal d, Item it, int qty) {
        Session s = d.s;
        BotMarket.Interest in = BotTradeParse.catOf(it.getItemId()) == BotTradeParse.catOf(s.terms.lines().get(0).itemId) && BotPlan.tradeable(it) ? BotPlan.offered(d.bot, it, qty) : null;
        if (in == null) {
            return;
        }
        long total = Math.min(s.terms.total(), in.limit());
        Line l = lineOf(it.getItemId(), qty, total, total, sigOf(it), 0);
        s.lines.clear();
        s.lines.add(l);
        s.terms = new BotDealFsm.Terms(List.of(l.copy()), total, true);
        s.myLast = total;
        if (total < d.terms.price()) {
            speakNow(d, SayKey.NAME_AND_BID, "n", total, "item", l.name);
        }
    }

    /** The bot's own ad as a candidate subject: what he sells (from his stock) or buys. */
    private static void adFacts(Deal d) {
        Session s = d.s;
        int[] ad = server.bot.life.BotHangout.advertised(d.bot, BotClock.now());
        if (ad == null || !s.lines.isEmpty()) {
            return;
        }
        Line l = ad[0] == 1 ? sellLine(d, Set.of(ad[1]), 0) : buyLine(d, Set.of(ad[1]), 1);
        if (l != null) {
            s.adLine = l;
            s.role = ad[0] == 1 ? Role.SELLER : Role.BUYER;
        }
    }

    /** Resolves what a line of text means into the session's facts before the machine reads it. */
    private static void prepare(Deal d, BotDealIntent.Reading r) {
        Session s = d.s;
        Slots sl = r.slots() == null ? Slots.NONE : r.slots();
        Intent in = r.intent();
        s.serve = Serve.OK;
        s.pending = null;
        s.pendingIdx = -1;
        s.menu = menu(d, sl);
        if (sl.item() != null) {
            Set<Integer> named = idsOf(sl.item(), sl.spec());
            d.like = named.isEmpty() ? d.like : BotTradeParse.catOf(named.iterator().next());
        }
        s.wantedItem = wanted(d);
        Item hisItem = d.player.getTrade() == null || d.player.getTrade().getItems().isEmpty() ? null : d.player.getTrade().getItems().get(0);
        if (s.lines.isEmpty() && s.phase == Phase.CONTACT) {
            s.adLine = s.windowLine = s.onlyLine = null;
            if (hisItem == null && seed(d, sl)) {
                s.serve = Serve.OK;
            } else if (hisItem != null) {
                windowFacts(d, hisItem);
                if (s.windowLine != null) {
        s.role = Role.BUYER;
                    s.lines.add(s.windowLine);
                    s.windowLine = null;
                    s.lines.get(0).statSig = sigOf(hisItem);
                } else {
                    s.windowLine = null;
                }
            } else if (sl.item() != null && !(in == Intent.ASK_WHAT)) {
                named(d, sl);
            } else {
                adFacts(d);
                List<BotMarket.Offer> sells = mk().sells(d.bot);
                if (s.adLine == null && sells.size() == 1 && (in == Intent.ASK_SHOW || in == Intent.ASK_PRICE || in == Intent.ASK_WHAT)) { // never his own item unasked
                    s.onlyLine = sellLine(d, Set.of(sells.get(0).item().getItemId()), 0);
                    s.role = Role.SELLER;
                }
            }
            if (s.serve != Serve.OK) {
                s.lines.clear();
            }
        } else if (sl.item() != null && !s.lines.isEmpty()) {
            Set<Integer> ids = idsOf(sl.item(), sl.spec());
            int at = -1;
            for (int i = 0; i < s.lines.size(); i++) {
                at = ids.contains(s.lines.get(i).itemId) ? i : at;
            }
            switch (in) {
                case DROP_ITEM, SET_QTY -> s.pendingIdx = at;
                case ADD_ITEM -> s.pending = at >= 0 ? null : other(d, ids, sl);
                case NAME_ITEM -> s.pending = at >= 0 || s.phase != Phase.AGREED ? null : other(d, ids, sl);
                default -> {
                }
            }
        }
        if (in == Intent.SWAP) {
            swapFacts(d);
        }
        if (in == Intent.ASK_GIFT) {
            giftFacts(d, sl);
        }
        s.asked = sl.item() == null || sl.item().matches("\\d+") ? null : sl.item();
        s.unsure = false;
        if (sl.side() == BotOrders.Side.PRICE_CHECK && !s.lines.isEmpty()) {
            Line l = s.lines.get(0);
            Item inst = d.own.get(l) != null ? d.own.get(l) : newItem(l.itemId, l.qty);
            double sure = mk().haggle(d.bot, inst, BotOrders.Side.SELL, relation(d), BotMarket.Venue.TRADE).confidence();
            s.unsure = (sure > 0 ? sure : BotWorth.quote(inst, d.bot).confidence()) < UNSURE_BELOW;
        }
    }

    /** The line names this item: by id, or by its words ("the pole arm" for a Pole Arm). */
    static boolean names(int itemId, Slots sl) {
        String text = sl.item().toLowerCase().replaceAll("[^a-z0-9 ]", "").trim();
        String n = name(itemId);
        return idsOf(sl.item(), sl.spec()).contains(itemId) || !text.isEmpty() && (n.contains(text) || text.contains(n));
    }

    /** A player who comes back to an open offer of his (shop chat, a whisper, the map) gets the same haggle: the walk starts at the bot's last number, never behind it. */
    private static boolean seed(Deal d, Slots sl) {
        BotThread th = d.player.getClient() instanceof BotClient ? null : BotThread.live(d.bot.getId(), d.player.getId());
        BotThread.Topic o = th == null ? null : th.topic;
        if (o == null || o.status != BotThread.Status.OPEN || o.myOffer <= 0 || sl.item() != null && !names(o.itemId, sl)) {
            return false;
        }
        Session s = d.s;
        boolean buys = o.side == BotThread.Side.BUY;
        Line l = buys ? lineOf(o.itemId, o.qty, o.myOffer, o.limit, o.sig, 0) : sellLine(d, Set.of(o.itemId), o.qty);
        if (l == null) { // sold since: the machine starts fresh
            return false;
        }
        BotTrade.Haggler w = new BotTrade.Haggler(buys, o.myOffer, o.limit, BotTrade.HAGGLE_ROUNDS, BotTrade.trader(d.bot.getId()).concede);
        w.mine = o.myOffer;
        w.hisLast = o.hisAsk;
        w.myFinal = o.myFinal;
        d.seeded = true;
        s.role = buys ? Role.BUYER : Role.SELLER;
        s.lines.add(l);
        s.walker = w;
        s.myLast = o.myOffer;
        s.hisLast = o.hisAsk;
        s.myFinal = o.myFinal;
        s.standing = new BotDealFsm.Standing(true, o.myOffer, o.myFinal);
        s.phase = Phase.HAGGLE;
        s.phaseAt = BotClock.now();
        return true;
    }

    private static Line other(Deal d, Set<Integer> ids, Slots sl) {
        return d.s.role == Role.BUYER ? buyLine(d, ids, Math.max(1, sl.qty())) : sellLine(d, ids, sl.qty());
    }

    /** A named item, no window item: the bot's own stock first unless he says he sells; else what the market wants of it. */
    private static void named(Deal d, Slots sl) {
        Session s = d.s;
        Set<Integer> ids = idsOf(sl.item(), sl.spec());
        boolean heSells = sl.side() == BotOrders.Side.SELL;
        String text = sl.item() == null ? "" : sl.item().toLowerCase().replaceAll("[^a-z0-9 ]", "").trim();
        if (!heSells && !text.isEmpty()) { // his own stock by the name the player said
            for (BotMarket.Offer o : mk().sells(d.bot)) {
                String n = name(o.item().getItemId());
                if (n.contains(text) || text.contains(n)) {
                    ids.add(o.item().getItemId());
                }
            }
        }
        Line mine = heSells ? null : sellLine(d, ids, sl.qty());
        mine = mine != null || heSells ? mine : heldLine(d, ids, sl.item(), sl.qty());
        List<Line> all = mine == null ? variants(d, ids, Math.max(1, sl.qty())) : List.of();
        Line buy = all.isEmpty() ? null : all.get(0);
        d.variants.clear();
        d.variants.addAll(all.stream().skip(1).toList());
        if (mine != null) {
            s.role = Role.SELLER;
            s.lines.add(mine);
        } else if (buy != null) {
            s.role = Role.BUYER;
            s.lines.add(buy);
            buy.claim = sl.spec() != null && sl.spec().matches(".*\\d+ (?:att|slots).*") ? sl.spec() : null;
        } else {
            s.serve = heSells || !ids.isEmpty() && related(d, ids.iterator().next()) ? Serve.NOT_WANTED : Serve.NOT_HAVE;
            if (!heSells && ids.isEmpty()) {
                s.serve = Serve.NOT_HAVE;
            }
            s.altItem = null;
            for (BotMarket.Offer o : mk().sells(d.bot)) {
                if (!ids.isEmpty() && BotTradeParse.catOf(o.item().getItemId()) == BotTradeParse.catOf(ids.iterator().next())) {
                    s.altItem = name(o.item().getItemId()).replaceFirst("^scroll for (.+?) for (.+?)( \\d+%)?$", "$1 $2$3");
                    s.altPrice = o.ask();
                    break;
                }
            }
        }
    }

    private static List<String> menu(Deal d, Slots sl) {
        List<String> out = new ArrayList<>();
        if (sl.side() == BotOrders.Side.BUY) { // he buys: what the bot sells
            for (BotMarket.Offer o : mk().sells(d.bot)) {
                if (out.size() < BotTradeChat.LIST_MAX) {
                    out.add(name(o.item().getItemId()));
                }
            }
        } else if (sl.side() != null) {
            for (BotMarket.Want w : mk().wants(d.bot)) {
                if (out.size() < BotTradeChat.LIST_MAX && !w.target().ids().isEmpty()) {
                    out.add(name(w.target().ids().iterator().next()));
                }
            }
        }
        return out;
    }

    private static void swapFacts(Deal d) {
        Session s = d.s;
        s.swapLines.clear();
        s.swapValue = 0;
        Trade ht = d.player.getTrade();
        if (ht == null) {
            return;
        }
        for (Item it : ht.getItems()) {
            long v = swapWorth(d.bot, it);
            s.swapValue += v;
            Line l = lineOf(it.getItemId(), Math.max(1, it.getQuantity()), v, v, sigOf(it), 0);
            s.swapLines.add(l);
        }
        s.swapOk = s.swapValue > 0;
    }

    static final double RESELLS = 1.25; // a bid this far over the NPC price is worth listing in a stall

    /** Owner: what his item is worth to the bot in a swap: its value when the bot wants it, a resale bid when it sells above the NPC, else what the NPC pays. */
    static long swapWorth(Character bot, Item it) {
        BotTrade.Band b = mk().price(bot, it, BotOrders.Side.BUY);
        int id = it.getItemId();
        long npc = Math.round(BotPrices.floor(id) * Math.max(1, BotPlan.units(bot, id, Math.max(1, it.getQuantity()))));
        if (mk().wants(bot).stream().anyMatch(w -> w.target().fits(id))) {
            return Math.max(b.floor(), (b.floor() + b.ceil()) / 2);
        }
        return b.floor() >= npc * RESELLS ? b.floor() : npc;
    }

    private static void giftFacts(Deal d, Slots sl) {
        Session s = d.s;
        s.giftOk = false;
        Set<Integer> ids = idsOf(sl.item(), sl.spec());
        BotTrade.Talk t = talk(d.bot, d.player);
        for (Item it : t.stock) {
            if (ids.isEmpty() || ids.contains(it.getItemId())) {
                BotTrade.Reply rep = t.move(BotTrade.Move.item(BotTrade.In.ASK_GIFT, it));
                if (rep.kind() == BotTrade.Out.GIFT) {
                    s.giftOk = true;
                    s.pending = lineOf(it.getItemId(), 1, 0, 0, sigOf(it), it.getQuantity());
                    d.own.put(s.pending, it);
                }
                return;
            }
        }
    }

    // ---- places ----

    /** No monster and no spawn point: a town, the Free Market. */
    private static boolean quiet(MapleMap map) {
        return map.getMonsterSpawnPoints().isEmpty() && map.monsters().isEmpty();
    }

    /** On his trade rope, at the height out of the mobs' reach. */
    private static boolean hanging(Deal d, Bot b) {
        return d.rope != null && b.body != null && b.body.phys.climbing() && Math.abs(b.body.phys.yi() - d.ropeY) <= HANG_PX;
    }

    /** No hit on him for CALM_MS where he now stands (a quiet map needs no wait). */
    private static boolean calmFor(Deal d, Bot b, long now) {
        if (quiet(b.bot().getMap())) {
            return true;
        }
        if (d.calmUntil == 0 || b.hurt.invincibleUntil > d.calmMark) {
            d.calmMark = b.hurt.invincibleUntil;
            d.calmUntil = now + CALM_MS;
        }
        return now >= d.calmUntil;
    }

    /** Out of mob reach where he stands: a quiet map, or a platform no mob can be on. */
    private static boolean calm(Character c) {
        MapleMap map = c.getMap();
        if (quiet(map)) {
            return true;
        }
        BotNav nav = BotNav.of(map);
        return nav != null && !nav.mobPlatforms(map).contains(nav.platformAt(c.getPosition()));
    }

    private static String town(int mapId) {
        Data names = DataProviderFactory.getDataProvider(WZFiles.STRING).getData("Map.img");
        for (Data region : names.getChildren()) {
            Data m = region.getChildByPath(String.valueOf(mapId));
            if (m != null) {
                return DataTool.getString("mapName", m, "town").toLowerCase();
            }
        }
        return "town";
    }

    private static long key(Character bot, Character player) {
        return ((long) bot.getId() << 32) | (player.getId() & 0xffffffffL);
    }

    // ---- what he remembers: the gift and offer rules still run on the old walk ----

    private static BotTrade.Memory memory(Character bot, Character player) {
        BotRelation.Row r = BotRelation.get(bot.getId(), player.getId());
        BotTrade.Memory m = new BotTrade.Memory(r.deals(), r.mesos(), r.lastPrice(), r.gifted(), false, false);
        boolean buddy = bot.getBuddylist().containsVisible(player.getId());
        boolean party = bot.getParty() != null && bot.getParty().getMemberById(player.getId()) != null;
        return new BotTrade.Memory(m.deals(), m.mesos(), m.lastPrice(), m.gifted(), buddy, party, r.score(), r.scammy());
    }

    private static BotTrade.Talk talk(Character bot, Character player) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        List<Item> keep = new ArrayList<>(), stock = new ArrayList<>();
        for (InventoryType t : BAGS) {
            for (Item it : bot.getInventory(t)) {
                if (ii.isUnmerchable(it.getItemId()) || ii.isDropRestricted(it.getItemId())) {
                    continue;
                }
                switch (BotValue.fate(bot, it)) {
                    case KEEP -> {
                        if (!BotValue.junkEtc(it.getItemId())) {
                            keep.add(it);
                        }
                    }
                    case SELL -> stock.add(it);
                    default -> {
                    }
                }
            }
        }
        List<Integer> worn = new ArrayList<>();
        for (Item it : player.getInventory(InventoryType.EQUIPPED)) {
            worn.add(it.getItemId());
        }
        BotTrade.Talk t = new BotTrade.Talk(BotTrade.trader(bot.getId()), BotTrade.REAL, memory(bot, player), bot.getJob().getId(),
                new BotTrade.Asker(player.getJob().getId(), player.getLevel(), worn), keep, stock);
        t.desperate = BotTrade.desperate(new java.util.Random(), bot.getMeso());
        return t;
    }
}
