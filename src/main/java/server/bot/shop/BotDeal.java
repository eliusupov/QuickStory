package server.bot.shop;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.manipulator.InventoryManipulator;
import constants.inventory.ItemConstants;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.PlayerInteractionHandler;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClient;
import server.bot.brain.BotReact;
import server.bot.brain.BotRelation;
import server.bot.brain.BotVoice;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.bot.BotStats;
import server.bot.BotTalk;
import server.bot.life.BotWorld;
import server.bot.move.BotNav;
import server.ItemInformationProvider;
import server.Trade;
import server.maps.MapleMap;
import tools.PacketCreator;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** A bot in a trade window. Trade hands him the invite, the window and the chat; every answer goes through the real PlayerInteractionHandler. He never opens a window within mob reach. */
public final class BotDeal {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BotDeal.class);
    private static final PlayerInteractionHandler PI = new PlayerInteractionHandler();
    private static final InventoryType[] BAGS = {InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC};
    // behaviour, not game data
    private static final long IDLE_MS = 60_000L;
    private static final long REMEMBER_MS = 5 * 60_000L; // an agreed price outlives a closed window this long
    private static final long SILENT_MS = 15_000L;       // a window opened and nothing said or put in
    static final long SAFE_MS = 20_000;         // to get out of mob reach before he declines
    static final long WRONG_MS = 30_000;        // a wrong item in the window: he leaves after this
    static final long STEP_MS = 2_000;          // between his window steps, like a person
    private static final long NO_REINVITE_MS = 10 * 60_000L;
    private static final int ARRIVE_PX = 10;
    private static final int NEAR_PX = 70;        // he stops next to the player, not on him, before the invite
    static final long WALK_MS = 30_000;       // time a walk to the player may take

    private static final Map<Integer, Deal> DEALS = new ConcurrentHashMap<>(); // by bot char id
    static void clear() {
        MEM.clear();
        BotRelation.clear();
        FAILED.clear();
        AGREED.clear();
        DEALS.clear();
        LOOSE.clear();
    }

    private static final Map<Long, BotTrade.Memory> MEM = new ConcurrentHashMap<>(); // what each bot remembers of each player
    private static final Map<Long, Long> FAILED = new ConcurrentHashMap<>(); // bot+partner -> when a deal failed: he invites no more

    /** The LLM reads and wording are slow: all deal work runs on one thread, never on a handler's. Tests swap in a direct executor. */
    static Executor run = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-deal");
        t.setDaemon(true);
        return t;
    });

    private static final class Deal {
        final Character bot, player;
        final BotTrade.Talk talk; // null with terms
        volatile Terms terms;     // null = haggled in the window; set once he agreed to buy what is in theirs
        long at = BotClock.now();
        boolean agreed, gift, confirmed, reacted, asked, scammed, lowballed;
        String why = "his own offer";
        String sig = "", last = "";
        int repeats, shows, wantId, wantQty;
        Item shown, offer; // offer: what his order answer sells the player (approach)
        long price, adPrice; // adPrice: what his ad named (0 = none)
        int placed; // items he put in his window
        volatile boolean mine, safe, opening, opened, done, reinvited, instant, told, mesoPut, approach, near, adTold;
        Point spot;
        long by, nextAt, wrongAt, hurtMark; // hurtMark: his invincibility end when the window opened (0 = not open yet)

        Deal(Character bot, Character player, BotTrade.Talk talk, Terms terms) {
            this.bot = bot;
            this.player = player;
            this.talk = talk;
            this.terms = terms;
        }
    }

    private static final java.util.regex.Pattern SHOW = java.util.regex.Pattern.compile("(?i)\\b(?:sh?ow|shw|sho|shwo|sohw|lemme see|let me see|can i see|lemme look|let me look|look|see it|put (?:it|that|ur [a-z ]+|the [a-z ]+) in|put in|display|stats?|info|details?|whats it|pic)\\b");
    private static final String[] NUDGE = {"yes?", "so?", "u taking it?", "put the mesos in then", "hello?", "???"};

    private BotDeal() {
    }

    // ---- hooks (Trade / PlayerInteractionHandler, only where the partner is a bot) ----

    public static void invited(Character bot, Character player) {
        Deal pre = DEALS.get(bot.getId());
        if (pre != null && pre.player == player) { // arranged: he accepts once safe
            pre.mine = false;
            return;
        }
        go(() -> {
            if (BotRelation.get(bot.getId(), player.getId()).scammer()) {
                whisper(bot, player, BotRelation.refusal(Bot.rng()));
                declined(bot, "scam check: known scammer");
                return;
            }
            String busy = busyLine(bot);
            if (busy != null) {
                whisper(bot, player, busy);
                declined(bot, "busy: " + busy);
                return;
            }
            Deal d = new Deal(bot, player, talk(bot, player), null);
            DEALS.put(bot.getId(), d);
            BotWorld.answered(bot.getId(), player.getId());
            start(d);
        });
    }

    public static void heard(Character bot, Character player, String text) {
        go(() -> {
            Deal d = deal(bot, player);
            if (d == null) {
                return;
            }
            BotWorld.answered(bot.getId(), player.getId());
            if (d.agreed || d.terms != null) {
                if (BotTradeText.readKeywords(text) == BotTrade.In.CANCEL) {
                    exit(d, "player said cancel");
                }
                return;
            }
            d.at = BotClock.now();
            if (BotTradeText.trust(text)) {
                if (!d.scammed) {
                    d.scammed = true;
                    BotRelation.note(bot.getId(), player, BotRelation.Event.SCAM);
                }
                say(d, "lol no, use trade");
                return;
            }
            BotTrade.Move m = withItem(d, BotTradeText.read(text, facts(d)), text);
            if (m.mesos() > 0 && text.toLowerCase().matches("(?s).*(?<![a-z])(after tax|aft tax|net|tax incl\\w*|incl\\w* tax|\\+ ?tax|w/ ?tax)(?![a-z]).*")) {
                m = new BotTrade.Move(m.kind(), gross(m.mesos()), m.item(), m.upgrade()); // they quote what they receive
            }
            if (window(d, text, m)) {
                return;
            }
            if (named(d, text, m)) {
                return;
            }
            if (!d.lowballed && !d.talk.buying && (m.kind() == BotTrade.In.OFFER || m.kind() == BotTrade.In.COUNTER) && m.mesos() > 0 && m.mesos() < d.talk.floor) {
                d.lowballed = true;
                BotRelation.note(bot.getId(), player, BotRelation.Event.LOWBALL);
            }
            if (!d.talk.buying && d.terms == null && theirItems(d).isEmpty() && SHOW.matcher(text).find() && show(d, text)) {
                return;
            }
            d.talk.playerFinal = BotTradeText.isFinal(text);
            answer(d, d.talk.move(m), m, text);
        });
    }

    /** What he does with the haggle's reply: put the item or mesos, say it, remember, leave when it is over. */
    private static void answer(Deal d, BotTrade.Reply r, BotTrade.Move m, String text) {
        Character bot = d.bot, player = d.player;
        switch (r.kind()) {
            case ACCEPT -> {
                d.agreed = true;
                d.price = r.price();
                if (d.talk.buying && (!theirItems(d).isEmpty() || d.wantId != 0)) {
                    d.terms = theirItems(d).isEmpty() ? new Terms(BotOrders.Side.BUY, d.wantId, d.wantQty, d.price) : buyTerms(d);
                    AGREED.put(key(bot, player), new long[]{d.terms.itemId(), d.price, BotClock.now() + REMEMBER_MS});
                }
                placeBundle(d);
            }
            case GIFT -> {
                int id = r.items().get(0).item().getItemId();
                for (Item it : d.talk.stock) {
                    if (it.getItemId() == id) {
                        d.agreed = d.gift = true;
                        put(d, it, 1);
                        break;
                    }
                }
            }
            default -> {
            }
        }
        if (!d.talk.buying && (r.kind() == BotTrade.Out.QUOTE || r.kind() == BotTrade.Out.COUNTER || r.kind() == BotTrade.Out.FINAL) && !d.agreed) {
            if (!placeBundle(d)) {
                return;
            }
        }
        typed(bot, fresh(d, BotTradeText.say(r, d.talk.t, text, facts(d))));
        store(bot, player, d.talk.mem);
        if (m.kind() == BotTrade.In.CANCEL || r.kind() == BotTrade.Out.DECLINE && d.talk.done) {
            exit(d, m.kind() == BotTrade.In.CANCEL ? "player said cancel" : "no deal: price not met");
        } else if (d.terms == null) {
            ready(d);
        } else if (d.agreed && d.terms.side() == BotOrders.Side.BUY) {
            step(d); // he pays now: the mesos go in right after the deal, he confirms when the item is right
        }
    }

    /** The item he sells goes into the window as soon as it is talked about; false = it is gone from his bag and the deal is off. */
    private static boolean placeBundle(Deal d) {
        Trade mine = d.bot.getTrade();
        for (Item it : new ArrayList<>(d.talk.bundle)) {
            Item cur = d.bot.getInventory(it.getInventoryType()).getItem(it.getPosition());
            boolean in = mine != null && mine.getItems().stream().anyMatch(x -> x.getItemId() == it.getItemId());
            if (in) {
                continue;
            }
            if (cur == null || cur.getItemId() != it.getItemId()) {
                say(d, "sry sold it");
                exit(d, "the item is gone from his bag");
                return false;
            }
            put(d, it, it.getQuantity());
        }
        return true;
    }

    /** "show", "show me", "stats?": the item goes in if it is not, else he describes it; never the same line twice. True = handled. */
    private static boolean show(Deal d, String text) {
        Item it = d.shown != null ? d.shown : match(text, d.talk.keep);
        if (it == null && d.talk.bundle.size() == 1) {
            it = d.talk.bundle.get(0);
        }
        if (it == null && d.talk.keep.size() == 1) {
            it = d.talk.keep.get(0);
        }
        if (it == null) {
            int[] ad = server.bot.life.BotHangout.advertised(d.bot, BotClock.now());
            for (Item k : d.talk.keep) {
                it = ad != null && ad[0] == 1 && k.getItemId() == ad[1] ? k : it;
            }
        }
        if (it == null) {
            say(d, "which one?");
            return true;
        }
        d.shown = it;
        Trade mine = d.bot.getTrade();
        Item put = it;
        if (mine == null || mine.getItems().stream().noneMatch(x -> x.getItemId() == put.getItemId())) {
            BotTrade.Move m = BotTrade.Move.item(BotTrade.In.ASK_PRICE, it);
            BotTrade.Reply r = d.talk.move(m);
            if (placeBundle(d)) {
                typed(d.bot, fresh(d, BotTradeText.template(r)));
            }
            return true;
        }
        say(d, describe(it, ++d.shows));
        return true;
    }

    private static String describe(Item it, int n) {
        String first;
        if (it instanceof client.inventory.Equip e) {
            List<String> st = new ArrayList<>();
            String[] names = {"str", "dex", "int", "luk", "watk", "matk", "wdef", "mdef", "acc", "avoid", "speed", "jump", "hp", "mp"};
            int[] v = {e.getStr(), e.getDex(), e.getInt(), e.getLuk(), e.getWatk(), e.getMatk(), e.getWdef(), e.getMdef(), e.getAcc(), e.getAvoid(), e.getSpeed(), e.getJump(), e.getHp(), e.getMp()};
            for (int i = 0; i < v.length; i++) {
                if (v[i] != 0) {
                    st.add(names[i] + " " + v[i]);
                }
            }
            first = (st.isEmpty() ? "no stats" : String.join(", ", st)) + (e.getUpgradeSlots() > 0 ? ", " + e.getUpgradeSlots() + " slots" : "");
        } else {
            first = it.getQuantity() + "x " + name(it.getItemId());
        }
        return n == 1 ? first : n == 2 ? "its in the window, check it" : NUDGE[(n - 3) % NUDGE.length];
    }

    /** The same line twice in a row becomes something new. */
    private static String fresh(Deal d, String text) {
        if (text != null && text.equalsIgnoreCase(d.last)) {
            text = NUDGE[d.repeats++ % NUDGE.length];
        }
        d.last = text == null ? "" : text;
        return text;
    }

    // ---- what the server says is in the window ----

    private static List<Item> theirItems(Deal d) {
        Trade t = d.player.getTrade();
        return t == null ? List.of() : new ArrayList<>(t.getItems());
    }

    private static String name(int id) {
        String n = ItemInformationProvider.getInstance().getName(id);
        return n == null ? "that" : n.toLowerCase();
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

    /** The window as the server has it, for the decision code's replies and the model's prompt. */
    /** What the server says is in the window with this player and the last offer; empty when none is open. */
    public static String tradeFacts(Character bot, Character who) {
        Deal d = deal(bot, who);
        return d == null ? "" : facts(d);
    }

    static String facts(Deal d) {
        Trade mine = d.bot.getTrade(), theirs = d.player.getTrade();
        if (mine == null || theirs == null) {
            return "";
        }
        return "He put " + list(theirs.getItems()) + " and " + theirs.getMeso() + " mesos" + (theirs.isLocked() ? " (he confirmed)" : "")
                + ". You put " + list(mine.getItems()) + " and " + mine.getMeso() + " mesos" + (mine.isLocked() ? " (you confirmed)" : "")
                + (d.talk != null && d.talk.buying ? ". You are buying what he put; your last bid " + d.talk.ask + " mesos" : d.talk != null && !d.talk.bundle.isEmpty() ? ". You are selling; your last ask " + d.talk.ask + " mesos" : "") + ".";
    }

    private static Set<Integer> named(String text) {
        Set<Integer> ids = new HashSet<>();
        for (BotOrders.Order o : BotTradeParse.parse(text, false)) {
            ids.addAll(o.target().ids());
        }
        return ids;
    }

    private static Terms buyTerms(Deal d) {
        Item first = theirItems(d).get(0);
        int qty = 0;
        for (Item it : theirItems(d)) {
            qty += it.getItemId() == first.getItemId() ? it.getQuantity() : 0;
        }
        return new Terms(BotOrders.Side.BUY, first.getItemId(), qty, d.price);
    }

    /** What is in their window decides first: another item than the one he names is noticed; an item he has no quote for is for sale to him. True = answered. */
    private static boolean window(Deal d, String text, BotTrade.Move m) {
        List<Item> theirs = theirItems(d);
        if (theirs.isEmpty() || !d.talk.bundle.isEmpty()) {
            return false;
        }
        Set<Integer> named = m.kind() == BotTrade.In.ACCEPT || m.kind() == BotTrade.In.REJECT || BotTradeText.isFinal(text) ? Set.of() : named(text); // "k" and "final" are also items
        if (!named.isEmpty() && theirs.stream().noneMatch(i -> named.contains(i.getItemId()))) {
            say(d, "thats not a " + name(named.iterator().next()) + " lol");
            return true;
        }
        String s = text.toLowerCase();
        boolean sells = s.matches("(?s).*\\b(selling|wts|sell)\\b(?!\\s+(me|ur|your)).*");
        if (d.talk.buying) {
            if (m.kind() == BotTrade.In.CHAT && (sells || !named.isEmpty())) {
                say(d, BotTradeText.template(BotTrade.Reply.of(BotTrade.Out.COUNTER, d.talk.ask)));
                return true;
            }
            return false;
        }
        if (!sells && m.kind() != BotTrade.In.CHAT && m.kind() != BotTrade.In.OFFER && m.kind() != BotTrade.In.COUNTER) {
            return false;
        }
        return bid(d, text, m);
    }

    /** An item in their window he never quoted: a bid if he wants it, else a no. False = he is buying and the move they made (a price) goes on to the haggle. */
    private static boolean bid(Deal d, String text, BotTrade.Move m) {
        List<Item> theirs = theirItems(d);
        Item it = theirs.get(0);
        int qty = 0;
        for (Item x : theirs) {
            qty += x.getItemId() == it.getItemId() ? x.getQuantity() : 0;
        }
        d.reacted = true;
        BotMarket.Interest in = bidOn(d, it, qty, text, d.wantId);
        if (in == null) {
            say(d, refusal(d, it));
            return true;
        }
        long open = in.open(), limit = in.limit();
        if (it instanceof client.inventory.Equip) { // the exact pair in the window (scrolled or clean), not the fresh one the words name
            BotTrade.Band band = BotMarket.impl.get().price(d.bot, it, BotOrders.Side.BUY);
            open = band.floor();
            limit = band.ceil();
        }
        d.wantId = it.getItemId();
        d.wantQty = qty;
        d.talk.buy(open, limit);
        d.sig = sig(d);
        long[] was = AGREED.get(key(d.bot, d.player));
        if (was != null && was[0] == it.getItemId() && BotClock.now() < was[2]) {
            d.talk.ask = Math.min(was[1], d.talk.limit); // the window was closed after they agreed: the same price
        }
        if (d.bot.getMeso() < d.talk.ask) {
            say(d, "cant afford, sry");
            return true;
        }
        if (m.mesos() > 0 && (m.kind() == BotTrade.In.OFFER || m.kind() == BotTrade.In.COUNTER)) {
            return false;
        }
        if (d.adPrice > 0) { // the price his ad named is his first ask
            long named = d.adPrice;
            d.adPrice = 0;
            BotTrade.Move ask = BotTrade.Move.offer(named);
            answer(d, d.talk.move(ask), ask, text);
            return true;
        }
        say(d, BotTradeText.say(BotTrade.Reply.of(BotTrade.Out.COUNTER, d.talk.ask), d.talk.t, text, facts(d)));
        return true;
    }

    /** His bid on an item: the market's interest, else what it is worth to him (use toward his goal or resale less a margin); null = he does not want it. */
    private static BotMarket.Interest bidOn(Deal d, Item it, int qty, String text, int like) {
        int id = it.getItemId();
        BotOrders.Target t = new BotOrders.Target(Set.of(id), BotTradeParse.catOf(id), 0, 0, 0, "");
        BotMarket.Interest in = BotMarket.impl.get().interest(d.bot, new BotOrders.Order(0, d.player.getId(), d.player.getName(), false,
                BotOrders.Side.SELL, t, qty, 0, false, false, d.player.getClient().getChannel(), d.player.getMapId(), BotClock.now(), text));
        if (in != null || !related(d, id, like)) {
            return in;
        }
        BotWorth.Quote q = BotWorth.quote(it instanceof client.inventory.Equip ? it : BotEcon.item(id, qty), d.bot);
        double margin = BotMerchant.is(d.bot.getId()) ? BotMerchant.FLIP.buy() : BotPlan.FLIP_BUY;
        long value = Math.max(q.useValue(), q.basis() == BotWorth.Basis.TRADES ? Math.round(margin * q.fair()) : 0); // resale only at a price the ledger has seen
        long limit = Math.min(BotTrade.roundDown(Math.max(1, value)), BotPlan.of(d.bot).spendable());
        if (limit <= Math.max(q.npcSell(), 0) || !BotPlan.tradeable(it)) {
            return null;
        }
        return new BotMarket.Interest(BotOrders.Side.BUY, it, id, qty, Math.min(BotMerchant.bid(value), limit), limit);
    }

    /** The value fallback is for the kind of item he is after: the one asked for (like), else one of his wants' kind. */
    private static boolean related(Deal d, int id, int like) {
        BotOrders.Cat cat = BotTradeParse.catOf(id);
        return like != 0 ? BotTradeParse.catOf(like) == cat : BotMarket.impl.get().wants(d.bot).stream().anyMatch(w -> w.target().cat() == cat);
    }

    /** Why he passes on an item, and what he wants instead. */
    private static String refusal(Deal d, Item it) {
        if (BotPlan.of(d.bot).spendable() <= 0) {
            return "cant afford anything rn";
        }
        BotWorth.Quote q = BotWorth.quote(it, d.bot);
        List<String> wants = new ArrayList<>();
        for (BotMarket.Want w : BotMarket.impl.get().wants(d.bot)) {
            if (wants.size() < 2 && w.target().ids().size() == 1) {
                wants.add(name(w.target().ids().iterator().next()));
            }
        }
        String why = q.npcSell() > 0 && q.fair() <= q.npcSell() ? "npc gives " + BotMerchant.num(q.npcSell()) + " for it" : "no use for it";
        return why + (wants.isEmpty() ? "" : ", need " + String.join(" or ", wants));
    }

    /** A named item that is not in the window: a bid on it, per variant when the variants are not worth the same; "put it in". True = answered. */
    private static boolean named(Deal d, String text, BotTrade.Move m) {
        if (!theirItems(d).isEmpty() || !d.talk.bundle.isEmpty() || d.talk.buying || m.kind() != BotTrade.In.CHAT && m.kind() != BotTrade.In.WANT_OFFERS) {
            return false;
        }
        for (BotOrders.Order o : BotTradeParse.parse(text, false)) {
            List<Integer> ids = o.target().ids().stream().sorted().limit(BotTradeChat.LIST_MAX).toList();
            if (ids.isEmpty() || d.talk.keep.stream().anyMatch(k -> ids.contains(k.getItemId()))) {
                continue;
            }
            int qty = Math.max(1, o.qty());
            Map<Integer, BotMarket.Interest> bids = new java.util.LinkedHashMap<>();
            for (int id : ids) {
                BotMarket.Interest in = bidOn(d, BotEcon.item(id, qty), qty, text, id);
                if (in != null) {
                    bids.put(id, in);
                }
            }
            d.reacted = true;
            if (bids.isEmpty()) {
                say(d, refusal(d, BotEcon.item(ids.get(0), qty)));
                return true;
            }
            boolean apart = bids.values().stream().map(BotMarket.Interest::open).distinct().count() > 1;
            if (apart) {
                d.reacted = false;
                List<String> list = new ArrayList<>();
                bids.forEach((id, in) -> list.add(label(id) + " " + BotMerchant.num(in.open())));
                say(d, String.join(", ", list) + ", put it in");
                return true;
            }
            BotMarket.Interest in = bids.values().iterator().next();
            d.wantId = in.itemId();
            d.wantQty = qty;
            d.talk.buy(in.open(), in.limit());
            d.sig = sig(d);
            say(d, name(in.itemId()) + "? " + BotTradeText.shortLine(BotTrade.Reply.of(BotTrade.Out.COUNTER, d.talk.ask)) + ", put it in");
            return true;
        }
        return false;
    }

    /** "60%" for a scroll, else its name. */
    private static String label(int id) {
        java.util.Map<String, Integer> st = ItemInformationProvider.getInstance().getEquipStats(id);
        Integer pct = st == null ? null : st.get("success");
        return pct != null && pct > 0 && id / 10000 == 204 ? pct + "%" : name(id);
    }

    public static void changed(Character bot, Character player) {
        go(() -> {
            Deal d = deal(bot, player);
            if (d != null && d.terms != null && d.confirmed && !d.done && !sig(d).equals(d.sig)) {
                say(d, "nice try"); // he locked on what was there; a change after that is a swap
                exit(d, "scam check: window changed after he confirmed");
            } else if (d != null && d.terms != null && d.agreed && !d.confirmed && !d.done && d.terms.side() == BotOrders.Side.BUY) {
                d.at = BotClock.now();
                step(d);
            } else if (d != null && d.terms == null) {
                d.at = BotClock.now();
                Trade theirs = d.player.getTrade();
                if (!d.agreed && d.talk.bundle.isEmpty() && !theirItems(d).isEmpty() && (!d.reacted || d.talk.buying && !sig(d).equals(d.sig))) {
                    bid(d, "", BotTrade.Move.of(BotTrade.In.CHAT)); // an item put in, with or without a word, or swapped after his bid
                } else if (d.agreed && !d.talk.buying && theirs != null && theirs.getMeso() > 0 && theirs.getMeso() < d.price) {
                    say(d, "its " + BotTradeChat.fmt(d.price));
                } else {
                    ready(d);
                }
            }
        });
    }

    private static String sig(Deal d) {
        Trade t = d.player.getTrade();
        StringBuilder b = new StringBuilder(t == null ? "" : "m" + t.getMeso() + ",");
        for (Item it : theirItems(d)) {
            b.append(it.getItemId()).append('x').append(it.getQuantity()).append(it instanceof client.inventory.Equip e ? "/" + e.getUpgradeSlots() + "/" + e.getLevel() : "").append(',');
        }
        return b.toString();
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

    private static final Map<Long, long[]> AGREED = new ConcurrentHashMap<>(); // bot+player -> item, price, until

    /** The player pressed confirm. */
    public static void confirmed(Character bot, Character player) {
        go(() -> {
            Deal d = deal(bot, player);
            if (d == null || d.terms != null) {
                return;
            }
            d.at = BotClock.now();
            if (d.agreed) {
                ready(d);
                return;
            }
            Trade mine = bot.getTrade(), theirs = player.getTrade();
            if (d.talk.buying) { // a bid is open: never a gift
                return;
            }
            if (mine == null || theirs == null || d.confirmed || !mine.getItems().isEmpty() || !d.talk.bundle.isEmpty()
                    || theirs.getMeso() <= 0 && theirs.getItems().isEmpty()) {
                return;
            }
            long worth = theirs.getMeso();
            for (Item it : theirs.getItems()) {
                worth += BotTrade.REAL.value(it, bot.getJob().getId()) * Math.max(1, it.getQuantity());
            }
            d.talk.receive(worth);
            store(bot, player, d.talk.mem);
            d.confirmed = true;
            feed(bot, BotActs.tradeConfirm());
        });
    }

    // ---- BotWorld ----

    /** Something to sell this player. */
    public static boolean offers(Character bot, Character player) {
        return bot.getTrade() == null && player.getTrade() == null
                && !talk(bot, player).move(BotTrade.Move.of(BotTrade.In.WANT_OFFERS)).items().isEmpty();
    }

    /** His ad named something he wants: he walks up to the player and invites, the haggle happens in the window. False = he cannot now. */
    static boolean approach(Character bot, Character player, long adPrice, Item offer) {
        Long failed = FAILED.get(key(bot, player));
        if (!free(bot) || tied(player) || failed != null && BotClock.now() - failed < NO_REINVITE_MS) {
            return false;
        }
        Deal d = new Deal(bot, player, talk(bot, player), null);
        d.mine = d.approach = true;
        d.adPrice = adPrice;
        d.offer = offer;
        DEALS.put(bot.getId(), d);
        start(d);
        return true;
    }

    /** The player asked for the window: an earlier failed deal does not count. */
    static void invite(Character bot, Character player) {
        FAILED.remove(key(bot, player));
        offer(bot, player, "player asked to trade");
    }

    /** He invites the player to trade (what a client sends: create, then invite), once out of mob reach. */
    public static void offer(Character bot, Character player) {
        offer(bot, player, "his own offer");
    }

    private static void offer(Character bot, Character player, String why) {
        Long failed = FAILED.get(key(bot, player));
        if (!free(bot) || player.getTrade() != null || failed != null && BotClock.now() - failed < NO_REINVITE_MS) {
            return;
        }
        Deal d = new Deal(bot, player, talk(bot, player), null);
        d.mine = true;
        d.why = why;
        DEALS.put(bot.getId(), d);
        start(d);
    }

    /** Ends deals whose trade is gone and walks out of ones nobody is talking in. */
    public static void sweep(long now) {
        go(() -> {
            for (Deal d : DEALS.values()) {
                if (d.instant) {
                    continue;
                }
                if (d.opened && d.bot.getTrade() == null || !d.opened && now > d.by + IDLE_MS) {
                    end(d, d.done);
                } else if (d.opened && now - d.at > IDLE_MS) {
                    say(d, "hello? ill go");
                    exit(d, "idle " + IDLE_MS / 1000 + "s");
                } else if (d.opened && !d.mine && !d.asked && d.terms == null && now - d.at > SILENT_MS && d.talk.bundle.isEmpty()
                        && d.player.getTrade() != null && d.player.getTrade().getItems().isEmpty() && d.player.getTrade().getMeso() == 0) {
                    d.asked = true;
                    say(d, "wat u selling");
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
            if (d != null) {
                d.done = true;
            }
            for (Item gave : s[0].getItems()) {
                BotAsk.sold(bot.getId(), gave.getItemId());
            }
            if (d != null && d.terms != null) {
                long in = s[1].getMeso();
                BotMarket.impl.get().done(bot, s[1].getChr().getId(), s[0].getItems(), s[0].getMeso(), s[1].getItems(), in - Trade.getFee(in), true);
            }
            String haggle = d == null || d.talk == null ? null : "rounds=" + d.talk.rounds + " ask=" + d.talk.ask + " price=" + d.price + (d.gift ? " gift" : "");
            BotEvents.emit(bot, BotEvents.Kind.TRADE, s[1].getChr().getId(), it == null ? 0 : it.getItemId(), it == null ? 0 : it.getQuantity(), s[1].getMeso() - s[0].getMeso(), haggle);
        }
    }

    public static void sold(Character owner, int buyer, int item, int qty, int price) {
        if (owner.getClient() instanceof BotClient) {
            BotEvents.emit(owner, BotEvents.Kind.SHOP_SALE, buyer, item, qty, price);
            BotReact.sold(owner, buyer);
            BotAsk.sold(owner.getId(), item);
        }
    }


    // ---- the router's API (BotTradeChat / BotHooks) ----

    private static final Map<Long, Map<BotDealFsm.SayKey, Integer>> LOOSE = new ConcurrentHashMap<>(); // lines said with no session

    /** True while a session of this pair is open. */
    public static boolean hasSession(Character bot, Character player) {
        Deal d = DEALS.get(bot.getId());
        return d != null && d.player == player;
    }

    /** True while the bot is in a window or has agreed terms with anyone. */
    public static boolean busy(Character bot) {
        Deal d = DEALS.get(bot.getId());
        return d != null && (d.opened || d.agreed || d.terms != null);
    }

    /** A line to the open session: true = consumed, the brain never sees it. */
    public static boolean hear(Character bot, Character player, String text, BotTalk.Chan chan) {
        if (!hasSession(bot, player)) {
            return false;
        }
        heard(bot, player, text);
        return true;
    }

    /** Opens a session with this player; false = the router says QUEUE (bot busy) or nothing (known scammer). */
    public static boolean open(Character bot, Character player, BotDealIntent.Reading first, BotTalk.Chan chan, BotDealFsm.Origin origin) {
        if (BotRelation.get(bot.getId(), player.getId()).scammer() || DEALS.containsKey(bot.getId()) || !free(bot)) {
            return false;
        }
        offer(bot, player, "opened by " + origin);
        return true;
    }

    /** The one mouth for the router's lines: a pool line in TALK register, in the channel asked, with the typing delay. */
    public static void say(Character bot, Character player, BotDealFsm.SayKey key, BotTalk.Chan chan, Map<String, Object> vars) {
        Map<BotDealFsm.SayKey, Integer> said = LOOSE.computeIfAbsent(key(bot, player), k -> new ConcurrentHashMap<>());
        Map<String, Object> v = new java.util.HashMap<>(vars == null ? Map.of() : vars);
        v.put("said", said.getOrDefault(key, 0));
        String line = BotDealSay.say(key, BotVoice.Register.TALK, bot.getId(), v, (int) (BotClock.now() / 1000) + key.ordinal());
        if (line == null) {
            return;
        }
        said.merge(key, 1, Integer::sum);
        switch (chan == null ? BotTalk.Chan.MAP : chan) {
            case WHISPER -> whisper(bot, player, line);
            case TRADE -> typed(bot, line);
            default -> BotVoice.map(bot, player, line);
        }
    }

    /** A window of this pair closed: cause, who closed it, and whether the server cancelled on a unique item. The session driver consumes it. */
    public static void closed(Character bot, Character partner, BotDealFsm.Cause cause, Character closer, boolean unique) {
    }

    /** side = what the bot does. */
    public record Terms(BotOrders.Side side, int itemId, int qty, long price) {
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
        Trade t = c.getTrade();
        if (d.opened) {
            if (t == null) {
                end(d, d.done);
                return false;
            }
            if (quiet(map) && !t.isFullTrade()) { // town: the invite is out, his life goes on as before
                return false;
            }
            b.engage.fighting = false;
            if (t.isFullTrade() && !d.adTold && d.talk != null && !d.approach && d.player.getTrade() != null) {
                d.adTold = true;
                go(() -> advertised(d));
            }
            if (t.isFullTrade() && !d.adTold && d.offer != null && d.player.getTrade() != null) {
                d.adTold = true;
                go(() -> offerIt(d));
            }
            if (t.isFullTrade() && d.hurtMark == 0) {
                d.hurtMark = Math.max(1, b.hurt.invincibleUntil);
            }
            boolean hit = d.hurtMark != 0 && b.hurt.invincibleUntil > d.hurtMark; // every hit or miss on him restarts this window
            if (t.isFullTrade() && (hit || !calm(c))) {
                resafe(d, now);
            } else if (d.terms != null && t.isFullTrade() && now >= d.nextAt) {
                d.nextAt = now + STEP_MS;
                go(() -> step(d));
            }
            return true;
        }
        b.engage.fighting = false;
        if (now > d.by) {
            refuse(d);
            return true;
        }
        if (!d.safe && d.spot == null && calm(c)) {
            d.safe = true;
        }
        if (!d.safe) {
            if (d.spot == null) {
                BotNav nav = BotNav.of(map);
                d.spot = nav == null ? null : nav.calmSpot(map, nav.platformAt(pos), pos);
                if (d.spot == null) {
                    refuse(d);
                    return true;
                }
                if (!d.told && !d.spot.equals(pos)) {
                    d.told = true;
                    say(d, "1 sec, mobs");
                }
            }
            if (b.move.go(map, pos, d.spot, ARRIVE_PX)) {
                return true;
            }
            if (!calm(c)) {
                d.spot = null;
                return true;
            }
            d.safe = true;
        }
        if (d.approach && !d.near) {
            if (d.player.getMap() != map) {
                end(d, false);
                return true;
            }
            if (b.move.go(map, pos, d.player.getPosition(), NEAR_PX)) {
                return true;
            }
            d.near = true;
        }
        if (!d.opening && (d.mine || t != null)) {
            d.opening = true;
            go(() -> open(d));
        }
        return true;
    }

    /** Agreed in whispers: go trade. He checks his side first; a "no" is said, not dealt. */
    public static void meet(Character bot, Character partner, Terms terms) {
        String busy = busyLine(bot);
        if (busy == null && tied(partner)) {
            busy = "busy, 1 sec";
        }
        Deal d = new Deal(bot, partner, null, terms);
        d.mine = true;
        String no = busy != null ? busy : check(d);
        if (no != null) {
            whisper(bot, partner, no);
            BotTalk.emit(bot, partner, BotTalk.Kind.TRADE_CANCEL, BotTalk.Chan.WHISPER, 0, 0, 0, "agreed in whispers, cannot meet", "cannot: " + no);
            return;
        }
        DEALS.put(bot.getId(), d);
        start(d);
    }

    /** Feature B's bot-to-bot deal, two bots on one map; no LLM. Watched by a real player: paced like a person (safety, steps apart); else instant. */
    public static boolean between(Character botA, Character botB, Terms termsOfA) {
        if (botA == botB || botA.getMap() != botB.getMap() || !free(botA) || !free(botB)) {
            return false;
        }
        Terms tb = new Terms(termsOfA.side() == BotOrders.Side.SELL ? BotOrders.Side.BUY : BotOrders.Side.SELL, termsOfA.itemId(), termsOfA.qty(), termsOfA.price());
        Deal da = new Deal(botA, botB, null, termsOfA), db = new Deal(botB, botA, null, tb);
        da.mine = true;
        if (check(da) != null || check(db) != null) {
            return false;
        }
        boolean watched = botA.getMap().getAllPlayers().stream().anyMatch(p -> !(p.getClient() instanceof BotClient));
        da.instant = db.instant = !watched;
        da.by = db.by = BotClock.now() + SAFE_MS;
        DEALS.put(botA.getId(), da);
        DEALS.put(botB.getId(), db);
        if (watched) {
            return true;
        }
        open(da);
        open(db);
        for (int i = 0; i < 6 && botA.getTrade() != null; i++) {
            step(da);
            step(db);
        }
        if (botA.getTrade() != null) {
            feed(botA, BotActs.miniRoomExit());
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

    /** May start a deal now. */
    public static boolean free(Character bot) {
        return busyLine(bot) == null && bot.getTrade() == null;
    }

    /** What he remembers of this player after a talk that was not in a window. */
    static void remember(Character bot, Character player, BotTrade.Talk t) {
        store(bot, player, t.mem);
    }

    private static void store(Character bot, Character player, BotTrade.Memory m) {
        MEM.put(key(bot, player), m);
        BotRelation.deals(bot.getId(), player, m.deals(), m.mesos(), m.lastPrice(), m.gifted());
    }

    /** What he remembers of this player: the deals (cached, else from bot_player), the score, buddy and party. */
    static BotTrade.Memory memory(Character bot, Character player) {
        BotRelation.Row r = BotRelation.get(bot.getId(), player.getId());
        BotTrade.Memory m = MEM.getOrDefault(key(bot, player), new BotTrade.Memory(r.deals(), r.mesos(), r.lastPrice(), r.gifted(), false, false));
        boolean buddy = bot.getBuddylist().containsVisible(player.getId());
        boolean party = bot.getParty() != null && bot.getParty().getMemberById(player.getId()) != null;
        return new BotTrade.Memory(m.deals(), m.mesos(), m.lastPrice(), m.gifted(), buddy, party, r.score(), r.scammy());
    }

    static BotTrade.Talk talkOf(Character bot) {
        Deal d = DEALS.get(bot.getId());
        return d == null ? null : d.talk;
    }

    // ---- the deal ----

    private static void go(Runnable r) {
        run.execute(() -> {
            try {
                r.run();
            } catch (Throwable e) {
                log.error("[bot] trade failed", e);
            }
        });
    }

    private static Deal deal(Character bot, Character player) {
        Deal d = DEALS.get(bot.getId());
        return d != null && d.player == player && bot.getTrade() != null ? d : null;
    }

    private static void typed(Character bot, String text) {
        String s = BotVoice.styled(bot.getId(), text);
        if (s != null) {
            feed(bot, BotActs.tradeChat(s));
        }
        BotTalk.takeHow(null);
    }

    private static void declined(Character bot, String why) {
        BotTalk.why(why);
        try {
            feed(bot, decline());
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

    private static void exit(Deal d, String why) {
        BotTalk.why(why);
        try {
            feed(d.bot, BotActs.miniRoomExit());
        } finally {
            BotTalk.why(null);
        }
        end(d, false);
    }

    /** The deal is over; a failed one is told to the market and he invites that partner no more for a while. */
    private static void end(Deal d, boolean ok) {
        if (!DEALS.remove(d.bot.getId(), d) || ok || d.done) {
            return;
        }
        if (!d.opened) {
            BotTalk.emit(d.bot, d.player, BotTalk.Kind.TRADE_CANCEL, BotTalk.Chan.TRADE, 0, 0, 0, "no window opened", BotTalk.takeWhy("not opened in time"));
        }
        FAILED.put(key(d.bot, d.player), BotClock.now());
        if (d.terms != null) {
            BotMarket.impl.get().done(d.bot, d.player.getId(), List.of(), 0, List.of(), 0, false);
        }
    }

    /** Why he cannot trade now, as he says it; null = he can. */
    private static String busyLine(Character bot) {
        String why = why(bot);
        return why == null ? null : why.equals("pq") ? "in pq, after" : why.equals("boss") ? "bossing, sec" : "busy, 1 sec";
    }

    /** What keeps him from a trade now (pq, boss, dead, low hp, shopping, deal, trade), for the ad log; null = nothing. */
    static String why(Character bot) {
        if (bot.getEventInstance() != null) {
            return "pq";
        }
        if (bot.getMap().getAllMonsters().stream().anyMatch(m -> m.isAlive() && m.isBoss())) {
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
        return DEALS.containsKey(bot.getId()) ? "deal" : t != null && t.isFullTrade() ? "trade" : null;
    }

    /** No monster and no spawn point: a town, the Free Market. */
    private static boolean quiet(MapleMap map) {
        return map.getMonsterSpawnPoints().isEmpty() && map.getAllMonsters().isEmpty();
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

    /** Safe where he stands: open now (a town trade, as before); else the tick walks him to a calm spot first. */
    private static void start(Deal d) {
        d.by = BotClock.now() + SAFE_MS + (d.approach ? WALK_MS : 0);
        if (!d.approach && calm(d.bot)) {
            d.safe = d.opening = true;
            open(d);
        }
    }

    /** Accepts the invite, or (his own deal) creates and invites. */
    private static void open(Deal d) {
        Trade t = d.bot.getTrade();
        if (d.mine && t == null && d.player.getTrade() == null) {
            BotTalk.why(d.terms == null ? d.why : "agreed: he " + d.terms.side().name().toLowerCase() + "s " + d.terms.qty() + "x " + d.terms.itemId() + " for " + d.terms.price());
            try {
                feed(d.bot, BotActs.tradeCreate());
                feed(d.bot, BotActs.tradeInvite(d.player.getId()));
            } finally {
                BotTalk.why(null);
            }
        } else if (!d.mine && t != null && !t.isFullTrade()) {
            feed(d.bot, BotActs.tradeAccept());
        } else {
            end(d, false);
            return;
        }
        d.opened = true;
        d.at = BotClock.now();
    }

    /** The window is open for the item the player asked for: it goes in with his price. */
    private static void offerIt(Deal d) {
        Item it = d.talk.keep.stream().filter(k -> k.getItemId() == d.offer.getItemId()).findFirst().orElse(null);
        if (it == null) {
            say(d, "sry sold it");
            return;
        }
        BotTrade.Move m = BotTrade.Move.item(BotTrade.In.ASK_PRICE, it);
        answer(d, d.talk.move(m), m, "");
    }

    /** A player opened the window with a bot that is advertising: he knows what he advertised and starts that deal. */
    private static void advertised(Deal d) {
        int[] ad = server.bot.life.BotHangout.advertised(d.bot, BotClock.now());
        if (ad == null) {
            return;
        }
        Item it = null;
        for (Item k : d.talk.keep) {
            it = it == null && k.getItemId() == ad[1] ? k : it;
        }
        if (ad[0] == 1 && it != null) {
            BotTrade.Move m = BotTrade.Move.item(BotTrade.In.ASK_PRICE, it);
            answer(d, d.talk.move(m), m, "");
        } else if (ad[0] == 0) {
            say(d, "put the " + name(ad[1]) + " in");
        }
    }

    /** A mob reached him with the window open: out, safe again, one more invite; the second time the deal is off. */
    private static void resafe(Deal d, long now) {
        if (d.reinvited || d.player.getClient() instanceof BotClient) {
            say(d, "too many mobs, sry");
            exit(d, "mobs reached him again");
            return;
        }
        say(d, "mobs, 1 sec");
        d.reinvited = d.mine = true;
        d.safe = d.opening = d.opened = d.confirmed = d.mesoPut = d.agreed = d.gift = false;
        d.spot = null;
        d.placed = 0;
        d.wrongAt = d.hurtMark = 0;
        d.by = now + SAFE_MS;
        if (d.talk != null) {
            d.talk.bundle.clear();
            d.talk.done = false;
        }
        feed(d.bot, BotActs.miniRoomExit());
    }

    /** No calm spot, or not there in time: he declines and names the town to meet in. */
    private static void refuse(Deal d) {
        say(d, "too many mobs, meet in " + town(d.bot.getMap().getReturnMapId()) + "?");
        Trade t = d.bot.getTrade();
        if (!d.mine && t != null && !t.isFullTrade()) {
            declined(d.bot, "mobs near him, no calm spot in time");
        }
        end(d, false);
    }

    /** One step of a deal with terms. Selling: his item in, the price in mesos from them, confirm. Buying: their item checked, then his mesos, confirm. */
    private static void step(Deal d) {
        Trade mine = d.bot.getTrade(), theirs = d.player.getTrade();
        if (mine == null || theirs == null || !mine.isFullTrade() || d.confirmed || d.done) {
            return;
        }
        Terms t = d.terms;
        if (t.side() == BotOrders.Side.SELL) {
            String no = check(d);
            if (no != null) {
                say(d, no);
                exit(d, "cannot: " + no);
            } else if (d.placed == 0) {
                put(d, has(d.bot, t), t.qty());
            } else if (theirs.getMeso() >= t.price()) {
                confirm(d);
            }
            return;
        }
        List<Item> got = theirs.getItems();
        if (got.isEmpty()) {
            return;
        }
        int n = 0;
        boolean wrong = false;
        for (Item it : got) {
            if (it.getItemId() == t.itemId()) {
                n += it.getQuantity();
            } else {
                wrong = true;
            }
        }
        if (!wrong && n >= t.qty() && ItemConstants.isEquipment(t.itemId())) {
            wrong = !BotMarket.impl.get().acceptable(d.bot, List.of(), t.price(), got, 0);
        }
        if (wrong) {
            long now = BotClock.now();
            if (d.wrongAt == 0 && n == 0 && judgeOffered(d, got)) {
                return;
            }
            if (d.wrongAt == 0) {
                d.wrongAt = now;
                say(d, "need " + name(t.itemId()) + " tho");
            } else if (now - d.wrongAt >= WRONG_MS) {
                exit(d, "wrong item left in the window");
            }
            return;
        }
        if (n < t.qty()) {
            return;
        }
        String no = check(d);
        if (no != null) {
            say(d, no);
            exit(d, "cannot: " + no);
        } else if (!d.mesoPut) {
            d.mesoPut = true;
            feed(d.bot, BotActs.tradeMeso((int) t.price()));
            confirm(d); // the item is right and checked: mesos in and confirmed in one go
        } else {
            confirm(d);
        }
    }

    /** Another item than the asked one is in the window: he prices it by its value; at the agreed price if it is worth that to him, else at his own; true = the deal goes on with it. */
    private static boolean judgeOffered(Deal d, List<Item> got) {
        Item it = got.get(0);
        int qty = 0;
        for (Item x : got) {
            if (x.getItemId() != it.getItemId()) {
                return false;
            }
            qty += x.getQuantity();
        }
        BotMarket.Interest in = bidOn(d, it, qty, "", d.terms.itemId());
        if (in == null || in.open() > d.bot.getMeso()) {
            return false;
        }
        long asked = d.terms.price();
        long price = asked <= in.limit() ? asked : BotTrade.roundDown(Math.max(1, (in.open() + in.limit()) / 2));
        d.terms = new Terms(BotOrders.Side.BUY, it.getItemId(), qty, price);
        say(d, price == asked ? "ok ill take that one" : name(it.getItemId()) + " is worth " + BotMerchant.num(price) + " to me");
        step(d);
        return true;
    }

    /** His side of a deal with terms still holds; else the line he says. */
    private static String check(Deal d) {
        Terms t = d.terms;
        if (d.player.getLevel() < 15 && d.player.getMesosTraded() + t.price() > 1_000_000) {
            return "u cant trade that much mesos under lv15";
        }
        if (t.side() == BotOrders.Side.BUY) {
            if (!d.mesoPut && d.bot.getMeso() < t.price()) {
                return "not enough mesos rn";
            }
            return InventoryManipulator.checkSpace(d.bot.getClient(), t.itemId(), t.qty(), "") ? null : "inv full";
        }
        boolean in = d.placed > 0 || has(d.bot, t) != null;
        return in && d.bot.canHoldMeso((int) (t.price() - Trade.getFee(t.price()))) ? null : "sold it already, sry";
    }

    /** The stack in his bags (never what he wears) holding the item and quantity. */
    private static Item has(Character bot, Terms t) {
        for (InventoryType type : BAGS) {
            for (Item it : bot.getInventory(type)) {
                if (it.getItemId() == t.itemId() && it.getQuantity() >= t.qty()) {
                    return it;
                }
            }
        }
        return null;
    }

    private static void confirm(Deal d) {
        d.confirmed = true;
        d.sig = sig(d);
        feed(d.bot, BotActs.tradeConfirm());
    }

    /** Before the window: a whisper; in it: trade chat. Bots get no lines. */
    private static void say(Deal d, String text) {
        if (d.player.getClient() instanceof BotClient) {
            return;
        }
        Trade t = d.bot.getTrade();
        if (t != null && t.isFullTrade()) {
            typed(d.bot, fresh(d, text));
        } else {
            whisper(d.bot, d.player, text);
        }
    }

    private static void whisper(Character bot, Character to, String text) {
        BotVoice.whisper(bot, to, text, 0);
    }

    /** What a client sends to decline an invite (BotActs keeps its builder package-private). */
    private static OutPacket decline() {
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(3);
        return o;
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

    /** He confirms once the deal is agreed and the window is it: his items in, at least the price in mesos from the player. */
    private static void ready(Deal d) {
        Trade mine = d.bot.getTrade(), theirs = d.player.getTrade();
        if (!d.agreed || d.confirmed || mine == null || theirs == null) {
            return;
        }
        if (mine.getItems().size() == d.placed && theirs.getMeso() >= d.price && (d.gift || d.price > 0 || !theirs.getItems().isEmpty())) {
            d.confirmed = true;
            feed(d.bot, BotActs.tradeConfirm());
        }
    }

    /** The item a move means: ASK_PRICE / ADD_ITEM from what he sells, ASK_GIFT from what he can give, SWAP from the player's window. */
    private static BotTrade.Move withItem(Deal d, BotTrade.Move m, String text) {
        return switch (m.kind()) {
            case ASK_PRICE, ADD_ITEM -> BotTrade.Move.item(m.kind(), match(text, d.talk.keep));
            case ASK_GIFT -> BotTrade.Move.item(m.kind(), match(text, d.talk.stock));
            case SWAP -> {
                List<Item> window = d.player.getTrade() == null ? List.of() : d.player.getTrade().getItems();
                Item it = match(text, window);
                yield BotTrade.Move.item(m.kind(), it != null || window.isEmpty() ? it : window.get(window.size() - 1));
            }
            default -> m;
        };
    }

    private static Item match(String text, Collection<Item> items) {
        Set<String> words = words(text);
        Item best = null;
        int most = 0;
        for (Item it : items) {
            Set<String> name = words(ItemInformationProvider.getInstance().getName(it.getItemId()));
            name.retainAll(words);
            if (name.size() > most) {
                best = it;
                most = name.size();
            }
        }
        return best;
    }

    private static Set<String> words(String s) {
        Set<String> out = new HashSet<>();
        if (s != null) {
            for (String w : s.toLowerCase().split("[^a-z0-9]+")) {
                if (w.length() >= 3 && !w.equals("the")) {
                    out.add(w);
                }
            }
        }
        return out;
    }

    private static long key(Character bot, Character player) {
        return ((long) bot.getId() << 32) | (player.getId() & 0xffffffffL);
    }

    static BotTrade.Talk talk(Character bot, Character player) {
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        List<Item> keep = new ArrayList<>(), stock = new ArrayList<>();
        for (InventoryType t : BAGS) {
            for (Item it : bot.getInventory(t)) {
                if (ii.isUnmerchable(it.getItemId()) || ii.isDropRestricted(it.getItemId())) {
                    continue;
                }
                switch (BotValue.fate(bot, it)) {
                    case KEEP -> keep.add(it);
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
        BotTrade.Memory m = memory(bot, player);
        BotTrade.Talk t = new BotTrade.Talk(BotTrade.trader(bot.getId()), BotTrade.REAL, m, bot.getJob().getId(),
                new BotTrade.Asker(player.getJob().getId(), player.getLevel(), worn), keep, stock);
        t.desperate = BotTrade.desperate(new java.util.Random(), bot.getMeso());
        return t;
    }
}
