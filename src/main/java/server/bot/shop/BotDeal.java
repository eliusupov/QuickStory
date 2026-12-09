package server.bot.shop;

import client.Character;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.packet.OutPacket;
import net.server.channel.handlers.PlayerInteractionHandler;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.life.BotWorld;
import server.ItemInformationProvider;
import server.Trade;
import server.maps.MapleMap;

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

/** A real player trading with a bot. Trade hands him the invite, the window and the chat; every answer goes through the real PlayerInteractionHandler. */
public final class BotDeal {
    private static final org.slf4j.Logger log = org.slf4j.LoggerFactory.getLogger(BotDeal.class);
    private static final PlayerInteractionHandler PI = new PlayerInteractionHandler();
    private static final InventoryType[] BAGS = {InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC};
    private static final long IDLE_MS = 2 * 60_000L; // behaviour, not game data

    private static final Map<Integer, Deal> DEALS = new ConcurrentHashMap<>(); // by bot char id
    private static final Map<Long, BotTrade.Memory> MEM = new ConcurrentHashMap<>(); // what each bot remembers of each player

    /** The LLM reads and wording are slow: all deal work runs on one thread, never on a handler's. Tests swap in a direct executor. */
    static Executor run = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-deal");
        t.setDaemon(true);
        return t;
    });

    private static final class Deal {
        final Character bot, player;
        final BotTrade.Talk talk;
        long at = BotClock.now();
        boolean agreed, gift, confirmed;
        long price;
        int placed; // items he put in his window

        Deal(Character bot, Character player, BotTrade.Talk talk) {
            this.bot = bot;
            this.player = player;
            this.talk = talk;
        }
    }

    private BotDeal() {
    }

    // ---- hooks (Trade / PlayerInteractionHandler, only where the partner is a bot) ----

    public static void invited(Character bot, Character player) {
        go(() -> {
            DEALS.put(bot.getId(), new Deal(bot, player, talk(bot, player)));
            feed(bot, BotActs.tradeAccept());
            BotWorld.answered(bot.getId(), player.getId());
        });
    }

    public static void heard(Character bot, Character player, String text) {
        go(() -> {
            Deal d = deal(bot, player);
            if (d == null) {
                return;
            }
            BotWorld.answered(bot.getId(), player.getId());
            if (d.agreed) {
                if (BotTradeText.readKeywords(text) == BotTrade.In.CANCEL) {
                    exit(d);
                }
                return;
            }
            BotTrade.Move m = withItem(d, BotTradeText.read(text), text);
            BotTrade.Reply r = d.talk.move(m);
            switch (r.kind()) {
                case ACCEPT -> {
                    d.agreed = true;
                    d.price = r.price();
                    for (Item it : d.talk.bundle) {
                        put(d, it, it.getQuantity());
                    }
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
            feed(bot, BotActs.tradeChat(BotTradeText.say(r, d.talk.t, text)));
            MEM.put(key(bot, player), d.talk.mem);
            if (m.kind() == BotTrade.In.CANCEL || r.kind() == BotTrade.Out.DECLINE && d.talk.done) {
                exit(d);
            } else {
                ready(d);
            }
        });
    }

    public static void changed(Character bot, Character player) {
        go(() -> {
            Deal d = deal(bot, player);
            if (d != null) {
                d.at = BotClock.now();
                ready(d);
            }
        });
    }

    /** The player pressed confirm. */
    public static void confirmed(Character bot, Character player) {
        go(() -> {
            Deal d = deal(bot, player);
            if (d == null) {
                return;
            }
            d.at = BotClock.now();
            if (d.agreed) {
                ready(d);
                return;
            }
            Trade mine = bot.getTrade(), theirs = player.getTrade();
            if (mine == null || theirs == null || d.confirmed || !mine.getItems().isEmpty() || !d.talk.bundle.isEmpty()
                    || theirs.getMeso() <= 0 && theirs.getItems().isEmpty()) {
                return;
            }
            long worth = theirs.getMeso();
            for (Item it : theirs.getItems()) {
                worth += BotTrade.REAL.value(it, bot.getJob().getId()) * Math.max(1, it.getQuantity());
            }
            d.talk.receive(worth);
            MEM.put(key(bot, player), d.talk.mem);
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

    /** He invites the player to trade (what a client sends: create, then invite). */
    public static void offer(Character bot, Character player) {
        if (bot.getTrade() != null || player.getTrade() != null || DEALS.containsKey(bot.getId())) {
            return;
        }
        DEALS.put(bot.getId(), new Deal(bot, player, talk(bot, player)));
        feed(bot, BotActs.tradeCreate());
        feed(bot, BotActs.tradeInvite(player.getId()));
    }

    /** Ends deals whose trade is gone and walks out of ones nobody is talking in. */
    public static void sweep(long now) {
        go(() -> DEALS.values().removeIf(d -> {
            if (d.bot.getTrade() == null) {
                return true;
            }
            if (now - d.at > IDLE_MS) {
                exit(d);
                return true;
            }
            return false;
        }));
    }

    /** Called by Trade just before the swap: one TRADE row per bot side. */
    public static void completed(Trade a, Trade b) {
        for (Trade[] s : new Trade[][]{{a, b}, {b, a}}) {
            Character bot = s[0].getChr();
            if (!(bot.getClient() instanceof BotClient)) {
                continue;
            }
            List<Item> items = s[0].getItems().isEmpty() ? s[1].getItems() : s[0].getItems();
            Item it = items.isEmpty() ? null : items.get(0);
            Deal d = DEALS.get(bot.getId());
            String haggle = d == null ? null : "rounds=" + d.talk.rounds + " ask=" + d.talk.ask + " price=" + d.price + (d.gift ? " gift" : "");
            BotEvents.emit(bot, BotEvents.Kind.TRADE, s[1].getChr().getId(), it == null ? 0 : it.getItemId(), it == null ? 0 : it.getQuantity(), s[1].getMeso() - s[0].getMeso(), haggle);
        }
    }

    public static void sold(Character owner, int buyer, int item, int qty, int price) {
        if (owner.getClient() instanceof BotClient) {
            BotEvents.emit(owner, BotEvents.Kind.SHOP_SALE, buyer, item, qty, price);
        }
    }

    /** side = what the bot does. */
    public record Terms(BotOrders.Side side, int itemId, int qty, long price) {
    }

    /** True while a deal holds the tick. */
    public static boolean owns(Bot b, MapleMap map, Point pos, long now) {
        return false;
    }

    /** Agreed in whispers: go trade. */
    public static void meet(Character bot, Character partner, Terms terms) {
    }

    /** Feature B's bot-to-bot deal. */
    public static boolean between(Character botA, Character botB, Terms termsOfA) {
        return false;
    }

    /** May start a deal now. */
    public static boolean free(Character bot) {
        return true;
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

    private static void feed(Character bot, OutPacket o) {
        PI.handlePacket(BotPackets.in(o), bot.getClient());
    }

    private static void put(Deal d, Item it, int qty) {
        feed(d.bot, BotActs.tradeItem(it.getInventoryType(), it.getPosition(), (short) qty, d.placed + 1));
        d.placed++;
    }

    private static void exit(Deal d) {
        feed(d.bot, BotActs.miniRoomExit());
        DEALS.remove(d.bot.getId(), d);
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

    private static BotTrade.Talk talk(Character bot, Character player) {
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
        BotTrade.Memory m = MEM.getOrDefault(key(bot, player), BotTrade.Memory.NONE);
        boolean buddy = bot.getBuddylist().containsVisible(player.getId());
        boolean party = bot.getParty() != null && bot.getParty().getMemberById(player.getId()) != null;
        m = new BotTrade.Memory(m.deals(), m.mesos(), m.lastPrice(), m.gifted(), buddy, party);
        BotTrade.Talk t = new BotTrade.Talk(BotTrade.trader(bot.getId()), BotTrade.REAL, m, bot.getJob().getId(),
                new BotTrade.Asker(player.getJob().getId(), player.getLevel(), worn), keep, stock);
        t.desperate = BotTrade.desperate(new java.util.Random(), bot.getMeso());
        return t;
    }
}
