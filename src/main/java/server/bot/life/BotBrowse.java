package server.bot.life;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import net.server.Server;
import net.server.channel.handlers.PlayerInteractionHandler;
import server.ItemInformationProvider;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.brain.BotVoice;
import server.bot.shop.BotAsk;
import server.bot.shop.BotDeal;
import server.bot.shop.BotMerchant;
import server.bot.shop.BotPlan;
import server.bot.shop.BotPrices;
import server.bot.shop.BotSupply;
import server.maps.HiredMerchant;
import server.maps.MapObject;
import server.maps.MapleMap;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;
import server.maps.Portal;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.function.ToDoubleFunction;

/** A Free Market trip: room by room, he walks up to each stall, visits it, reads it a while and buys what his plan wants. */
public final class BotBrowse {
    private static final PlayerInteractionHandler SHOP = new PlayerInteractionHandler();
    private static final org.slf4j.Logger SHOP_LOG = org.slf4j.LoggerFactory.getLogger("shop");
    // behaviour: how a person shops, not game data
    private static final int ROOMS_MIN = 1, ROOMS_MAX = 4, STALLS_PER_ROOM = 5;
    private static final int NEAR_X_PX = 40, NEAR_Y_PX = 60; // one body from the stall
    private static final long DWELL_MIN_MS = 4_000, DWELL_MAX_MS = 15_000, DWELL_ITEM_MS = 700, DWELL_SPREAD_MS = 2_000;
    private static final long REAL_DWELL_MS = 1_000; // owner: at a player's shop he buys or leaves within 1-2 s
    private static final long BUY_MIN_MS = 1_000, BUY_SPAN_MS = 2_000, REVISIT_MS = 20 * 60_000, WALK_GIVE_UP_MS = 60_000;
    private static final long ASK_WAIT_MS = 20_000; // the owner answers a SHOP_ASK_LOWER inside this or he leaves
    private static final double REAL_WEIGHT = 2.5; // a real player's shop gets this many times the attention of a bot's
    static final double REAL_ROOM_WEIGHT = 8; // owner: a room with a real player's shop draws the browsers (about half the trips pass it)
    static final int BOUGHT = 0, NOTHING = 1, DEAR = 2, NO_MESOS = 3, BAG_FULL = 4, CLOSED = 5; // SHOP_LOOK reasons
    private static final InventoryType[] BAG = {InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC};

    private final BotWorld.Res r;
    private final Random rng;
    private int roomsLeft, room, lastMap = -1;
    private final Set<Integer> rooms = new HashSet<>(); // rooms seen this trip: he wanders, any order, no room twice
    private boolean sent;
    private Deque<MapObject> stalls;
    private MapObject at;
    private boolean inside;
    private long walkStart, dwellEnd, nextBuy, left;
    private int bought, miss, looks;
    private final Deque<BotPlan.Buy> buys = new ArrayDeque<>();
    private final java.util.Map<PlayerShopItem, BotPlan.Cap> caps = new java.util.HashMap<>();
    private final int wantOwner, wantItem; // a visit: this player's shop, this item (0 = a plain trip)
    private final long wantMax;
    private final java.util.Map<Integer, Long> full = new java.util.HashMap<>(); // player's shop he wants something from -> when he first found it full
    private boolean keen; // he wants something in the player's shop he heads for
    private List<PlayerShopItem> want = List.of(); // what he wants there
    private long heard = openedAt; // the last opening of a player's shop he looked into
    int result = -1; // a visit: a SHOP_LOOK reason once it is over

    /** Starts where he stands: a room he came to, or the entrance (he picks the rooms). */
    BotBrowse(BotWorld.Res r, Character c, Random rng) {
        this(r, c, rng, 0, 0, 0, 0);
    }

    /** A visit: one room, one owner's shop, buys `item` there at up to `max` (or what his plan stretches to). */
    BotBrowse(BotWorld.Res r, Character c, Random rng, int room, int owner, int item, long max) {
        this.r = r;
        this.rng = rng;
        this.wantOwner = owner;
        this.wantItem = item;
        this.wantMax = max;
        roomsLeft = owner != 0 ? 1 : ROOMS_MIN + rng.nextInt(ROOMS_MAX - ROOMS_MIN + 1);
        this.room = owner != 0 ? room : c.getMapId() >= BotStall.FIRST_ROOM && c.getMapId() <= BotStall.LAST_ROOM ? c.getMapId() : r.wantRoom == 0 ? 0 : wantedRoom(c); // looked at again: it may be sold by now
        r.wantRoom = 0;
        left = Math.max(BotPlan.of(c).allowance(), max);
    }

    /** True while the trip owns him; false once it is over (he is left wherever he is). */
    boolean tick(Bot b, Character c, MapleMap map, Point pos, long now) {
        if (map.getId() != lastMap) {
            lastMap = map.getId();
        }
        if (wantOwner == 0 && at == null && heard != openedAt) {
            heard = openedAt;
            int to = wantedRoom(c);
            if (to != 0) {
                room = to;
                rooms.add(to);
                sent = false;
                stalls = null;
            }
        }
        if (room == 0 || map.getId() != room) {
            if (room == 0) {
                room = next(c);
            } else if (sent) { // the way there failed
                return false;
            }
            if (room == 0) {
                return false;
            }
            sent = true;
            BotWorldTown.trip(b, room);
            b.note("mode", "fm trip: to room " + room);
            return true;
        }
        sent = false;
        if (stalls == null) { // the tick he walks in: he only looks round
            stalls = stalls(c, map, now);
            return true;
        }
        b.note("mode", "fm trip: room " + room);
        if (at == null) {
            at = stalls.poll();
            if (at == null) {
                stalls = null;
                result = result < 0 && wantOwner != 0 ? CLOSED : result;
                room = --roomsLeft > 0 ? next(c) : 0;
                return room != 0;
            }
            if (weight(at) > 1) {
                int o = owner(at);
                long purse = BotPlan.of(c).spendable();
                want = items(at).stream().filter(it -> wantOwner != 0 ? it.getItem().getItemId() == wantItem : wants(c, it, o, purse)).toList();
                keen = wantOwner != 0 || !want.isEmpty();
                if (!full.containsKey(o) && !mix(o, keen, 1)) {
                    at = null;
                    return true;
                }
            }
            walkStart = now;
        }
        return inside ? shop(c, now) : walk(b, c, map, pos, now);
    }

    private boolean walk(Bot b, Character c, MapleMap map, Point pos, long now) {
        if (map.getMapObject(at.getObjectId()) != at || !open(at, c) || now - walkStart > WALK_GIVE_UP_MS || b.move.noWay) {
            BotEvents.emit(c, BotEvents.Kind.SHOP_LOOK, owner(at), 0, CLOSED, c.getClient().getChannel());
            at = null;
            return true;
        }
        if (weight(at) > 1 && (keen || full.containsKey(owner(at))) && want.stream().noneMatch(BotBrowse::onSale)) { // owner: sold before he got there: he turns away
            full.remove(owner(at));
            mix(owner(at), true, -1);
            arrived(owner(at), c.getId());
            result = wantOwner != 0 ? NOTHING : result;
            at = null;
            return true;
        }
        Point to = at.getPosition();
        if (Math.abs(pos.x - to.x) > NEAR_X_PX || Math.abs(pos.y - to.y) > NEAR_Y_PX) {
            if (!b.move.inMotion()) {
                b.move.go(map, pos, to, NEAR_X_PX / 2);
            }
            return true;
        }
        if (left <= 0) {
            return look(c, NO_MESOS, false);
        }
        if (bagFull(c)) {
            return look(c, BAG_FULL, false);
        }
        if (full(c, now)) {
            return true;
        }
        r.looked.put(owner(at), now);
        arrived(owner(at), c.getId());
        looks++;
        SHOP.handlePacket(BotPackets.in(BotActs.shopVisit(at.getObjectId())), c.getClient());
        if (c.getPlayerShop() == null && c.getHiredMerchant() == null) { // seats full or just closed
            BotEvents.emit(c, BotEvents.Kind.SHOP_LOOK, owner(at), 0, CLOSED, c.getClient().getChannel());
            at = null;
            return true;
        }
        inside = true;
        read(c, items(at));
        dwellEnd = now + (weight(at) > 1 ? REAL_DWELL_MS + (long) (rng.nextDouble() * REAL_DWELL_MS)
                : Math.min(DWELL_MAX_MS, DWELL_MIN_MS + DWELL_ITEM_MS * items(at).size() + (long) (rng.nextDouble() * DWELL_SPREAD_MS)));
        nextBuy = dwellEnd;
        ask(c, now);
        return true;
    }

    /** owner: no free seat in a player's shop: who wants something in it looks at another shop of this room and comes back, and waits his turn beside it once he saw them all; the others pass. */
    private boolean full(Character c, long now) {
        if (weight(at) <= 1) {
            return false;
        }
        int o = owner(at);
        if ((at instanceof PlayerShop s ? s.hasFreeSlot() : ((HiredMerchant) at).hasFreeSlot()) && turn(o, c.getId(), now)) {
            keen |= full.remove(o) != null;
            return false;
        }
        if (keen) {
            full.putIfAbsent(o, now);
        }
        if (now - full.getOrDefault(o, Long.MIN_VALUE / 2) >= FULL_WAIT_MS) {
            mix(o, full.remove(o) != null, -1);
            r.looked.put(o, now);
            BotEvents.emit(c, BotEvents.Kind.SHOP_LOOK, o, 0, CLOSED, c.getClient().getChannel());
            at = null;
        } else if (stalls.isEmpty()) {
            synchronized (LINE) {
                LINE.computeIfAbsent(o, k -> new java.util.LinkedHashMap<>()).put(c.getId(), now);
            }
            walkStart = now;
        } else {
            MapObject other = stalls.poll();
            stalls.addFirst(at);
            stalls.addFirst(other);
            at = null;
        }
        return true;
    }

    /** owner: of the bots that come to a player's shop 10-20% want nothing in it; the first ones do. */
    private static final double RANDOM_SHARE = 0.15;
    static final java.util.Map<Integer, int[]> MIX = new java.util.HashMap<>(); // shop owner -> {bots that wanted something, the rest}

    /** Counts a bot that comes (1), or one that gave up at the door (-1); false = one too many that wants nothing: he passes the shop. */
    static boolean mix(int owner, boolean keen, int n) {
        synchronized (MIX) {
            int[] m = MIX.computeIfAbsent(owner, k -> new int[2]);
            if (n > 0 && !keen && m[1] + 1 > RANDOM_SHARE * (m[0] + m[1] + 1)) {
                return false;
            }
            int i = keen ? 0 : 1;
            m[i] = Math.max(0, m[i] + n);
            if (m[0] + m[1] > 40) { // the last few dozen count
                m[0] /= 2;
                m[1] /= 2;
            }
            return true;
        }
    }

    private static final long FULL_WAIT_MS = 5 * 60_000, LINE_GONE_MS = 10_000;
    static final java.util.Map<Integer, java.util.LinkedHashMap<Integer, Long>> LINE = new java.util.HashMap<>(); // shop owner -> bots waiting beside it, first come first, and when each was last there

    /** Nobody who still stands there waits before him; his place in the line is used up. */
    static boolean turn(int owner, int bot, long now) {
        synchronized (LINE) {
            java.util.LinkedHashMap<Integer, Long> q = LINE.get(owner);
            if (q == null) {
                return true;
            }
            q.values().removeIf(t -> now - t > LINE_GONE_MS);
            boolean first = q.isEmpty() || q.keySet().iterator().next() == bot;
            if (first) {
                q.remove(bot);
            }
            if (q.isEmpty()) {
                LINE.remove(owner);
            }
            return first;
        }
    }

    /** A listing a little over his limit at a player's stall: one ask in the shop's chat, then he waits for the answer before he leaves. */
    private void ask(Character c, long now) {
        if (!(at instanceof PlayerShop shop)) {
            return;
        }
        if (wantOwner != 0) { // the agreed price is under the listing: one line, then he leaves
            for (PlayerShopItem it : shop.getItems()) {
                if (miss == DEAR && it.isExist() && it.getItem().getItemId() == wantItem) {
                    BotVoice.shop(c, shop.getOwner(), "its up for " + it.getPrice() + ", we said " + wantMax, 0);
                    dwellEnd = nextBuy = now + ASK_WAIT_MS;
                    return;
                }
            }
            return;
        }
        for (PlayerShopItem it : shop.getItems()) {
            if (it.isExist() && it.getBundles() > 0 && buys.stream().noneMatch(b -> b.it() == it)) {
                BotPlan.Cap cap = caps.get(it);
                long open = cap == null || cap.why() != BotPlan.Why.OK ? 0 : BotPlan.opening(c, it.getItem(), it.getPrice(), cap.limit());
                if (open > 0 && BotDeal.shopLooked(c, shop, it, open, cap.limit())) {
                    SHOP_LOG.info("[shop] {} offers {} for {} (ask {})", c.getName(), open, ItemInformationProvider.getInstance().getName(it.getItem().getItemId()), it.getPrice());
                    miss = DEAR;
                    dwellEnd = nextBuy = Math.max(dwellEnd, now + ASK_WAIT_MS);
                    return;
                }
            }
        }
        for (PlayerShopItem it : shop.getItems()) { // no offer: a listing he wants but finds way over what it goes for gets one line naming it
            BotPlan.Cap cap = caps.get(it);
            if (cap != null && cap.why() == BotPlan.Why.OK && it.isExist() && it.getBundles() > 0 && buys.stream().noneMatch(b -> b.it() == it)
                    && say(c, shop, it.getItem(), it.getPrice(), BotPlan.dearLine(ItemInformationProvider.getInstance().getName(it.getItem().getItemId()), it.getPrice(), BotPlan.worth(c, it.getItem()), rng.nextInt(3)), now)) {
                return;
            }
        }
    }

    // ponytail: bot+item -> last ask he spoke about, grows with bots x real listings; a cap if real shops get many
    /** owner: one price line per shop and item this often, not every passer-by repeating it. */
    static final long HEARD_GAP_MS = 5 * 60_000;
    static final java.util.Map<Long, Long> HEARD = new java.util.concurrent.ConcurrentHashMap<>();
    static final java.util.Map<Long, Long> SAID = new java.util.concurrent.ConcurrentHashMap<>();

    /** A price line in a real player's shop, once per bot per item at that price; he stays until it lands. */
    private boolean say(Character c, PlayerShop shop, Item item, long ask, String line, long now) {
        long key = ((long) shop.getOwner().getId() << 32) | item.getItemId();
        if (line == null || shop.getOwner().getClient() instanceof server.bot.BotClient || now < HEARD.getOrDefault(key, 0L)
                || Long.valueOf(ask).equals(SAID.put(((long) c.getId() << 32) | item.getItemId(), ask))) {
            return false;
        }
        HEARD.put(key, now + HEARD_GAP_MS);
        BotVoice.shop(c, shop.getOwner(), line, 0);
        SHOP_LOG.info("[shop] {} on {} @{}: {}", c.getName(), ItemInformationProvider.getInstance().getName(item.getItemId()), ask, line);
        dwellEnd = nextBuy = Math.max(nextBuy, now + BotVoice.LINE_MAX_MS);
        return true;
    }

    /** He reads every listing and judges it; the wanted ones go in order of surplus. */
    private void read(Character c, List<PlayerShopItem> stock) {
        int seller = owner(at);
        if (wantOwner != 0) {
            readWanted(c, stock, seller);
            return;
        }
        for (PlayerShopItem it : stock) {
            if (it.isExist() && it.getBundles() > 0) {
                BotPrices.seen(seller, it.getItem().getItemId());
                BotAsk.seen(c, it.getItem(), it.getPrice());
            }
        }
        miss = NOTHING;
        buys.clear();
        buys.addAll(BotPlan.read(c, stock, seller, tired()));
        caps.clear();
        for (PlayerShopItem it : BotWorld.RES.containsKey(seller) ? List.<PlayerShopItem>of() : stock) { // a real player's listing: the stretch, or an offer
            if (it.isExist() && it.getBundles() > 0 && buys.stream().noneMatch(b -> b.it() == it)) {
                Item item = it.getItem();
                BotPlan.Cap cap = BotPlan.limit(c, item, Math.max(1, item.getQuantity()), it.getPrice(), seller, tired());
                caps.put(it, cap);
                if (BotPlan.stretches(cap, it.getPrice(), BotPlan.of(c).spendable())) {
                    buys.add(new BotPlan.Buy(it, it.getPrice(), 0));
                }
            }
        }
        if (!BotWorld.RES.containsKey(seller)) { // owner: what each bot at a player's shop thinks of every listing
            StringBuilder sb = new StringBuilder();
            for (PlayerShopItem it : stock) {
                BotPlan.Cap cap = caps.get(it);
                sb.append(" | ").append(ItemInformationProvider.getInstance().getName(it.getItem().getItemId())).append(" @").append(it.getPrice()).append(": ")
                        .append(buys.stream().anyMatch(b -> b.it() == it) ? "buys" : cap == null ? "-" : cap.why() == BotPlan.Why.OK ? "worth " + cap.limit() + " to him" : cap.why().name().toLowerCase());
            }
            SHOP_LOG.info("[shop] {} lv{} {} {}k mesos at {}'s shop{}", c.getName(), c.getLevel(), server.bot.JobFamily.display(c.getJob()).toLowerCase(), c.getMeso() / 1000, at instanceof PlayerShop s ? s.getOwner().getName() : seller, sb);
        }
    }

    private void readWanted(Character c, List<PlayerShopItem> stock, int seller) {
        miss = NOTHING;
        buys.clear();
        caps.clear();
        for (PlayerShopItem it : stock) {
            if (it.isExist() && it.getBundles() > 0 && it.getItem().getItemId() == wantItem) {
                BotPlan.Cap cap = BotPlan.limit(c, it.getItem(), Math.max(1, it.getItem().getQuantity()), it.getPrice(), seller, 0);
                if (it.getPrice() <= wantMax || BotPlan.stretches(cap, it.getPrice(), BotPlan.of(c).spendable())) {
                    buys.add(new BotPlan.Buy(it, it.getPrice(), 0));
                } else {
                    miss = DEAR;
                }
            }
        }
    }

    /** Decision fatigue: a whole browse round of stalls and he stops holding out for a saving. */
    private double tired() {
        return Math.min(1, looks / (double) (ROOMS_MAX * STALLS_PER_ROOM));
    }

    /** Inside: reads until the dwell is over, then buys one item every 1-3 s, then leaves. */
    private boolean shop(Character c, long now) {
        if (c.getPlayerShop() == null && c.getHiredMerchant() == null) { // the shop closed on him
            return look(c, CLOSED, false);
        }
        if (now < nextBuy) {
            return true;
        }
        BotPlan.Buy buy = buys.poll();
        if (buy == null) {
            return look(c, bought > 0 ? BOUGHT : miss, true);
        }
        nextBuy = now + BUY_MIN_MS + (long) (rng.nextDouble() * BUY_SPAN_MS);
        int index = items(at).indexOf(buy.it());
        if (index < 0) {
            return true; // someone else was quicker
        }
        if (buy.price() > left || buy.price() > c.getMeso()) {
            miss = NO_MESOS;
            Item want = buy.it().getItem();
            if (!ItemConstants.isRechargeable(want.getItemId())) { // demand: a buyer who wanted it and could not pay pulls the market's price toward what he had
                server.bot.shop.BotLedger.wanted(want.getItemId(), Math.min(left, c.getMeso()) / Math.max(1, want.getQuantity()));
            }
            server.bot.BotMood.react(c, server.bot.BotMood.Mood.SAD, 60);
            return true;
        }
        if (c.getInventory(buy.it().getItem().getInventoryType()).isFull()) {
            miss = BAG_FULL;
            return true;
        }
        long before = c.getMeso();
        SHOP.handlePacket(BotPackets.in(BotActs.shopBuyItem(index, (short) 1)), c.getClient());
        long paid = before - c.getMeso();
        if (paid > 0) {
            left -= paid;
            bought++;
            int id = buy.it().getItem().getItemId();
            BotMerchant.bought(c, buy.it().getItem(), paid);
            BotEvents.emit(c, BotEvents.Kind.BUY, id, Math.max(1, buy.it().getItem().getQuantity()), (int) Math.min(paid, Integer.MAX_VALUE), 0);
            BotEvents.emit(c, BotEvents.Kind.SHOP_LOOK, owner(at), id, BOUGHT, c.getClient().getChannel());
        }
        return true;
    }

    boolean boughtAny() {
        return bought > 0 || result == BOUGHT;
    }

    /** Ends the look at this stall (leaving it when inside); one SHOP_LOOK unless he already logged his buys. */
    private boolean look(Character c, int reason, boolean exit) {
        arrived(owner(at), c.getId());
        if (exit || inside) {
            leave(c);
        }
        result = bought > 0 ? BOUGHT : reason;
        if (bought == 0) {
            BotEvents.emit(c, BotEvents.Kind.SHOP_LOOK, owner(at), 0, reason, c.getClient().getChannel());
            server.bot.BotTalk.emit(c, at instanceof PlayerShop s ? s.getOwner() : null, server.bot.BotTalk.Kind.SHOP_FAIL, server.bot.BotTalk.Chan.SHOP, 0, 0, 0, "left the stall without buying",
                    new String[]{"bought", "nothing he wanted", "too dear", "no mesos", "bag full", "closed"}[reason]);
        }
        at = null;
        inside = false;
        bought = 0;
        buys.clear();
        return true;
    }

    void leave(Character c) {
        if (c.getPlayerShop() != null || c.getHiredMerchant() != null) {
            SHOP.handlePacket(BotPackets.in(BotActs.miniRoomExit()), c.getClient());
        }
    }

    private List<MapObject> rawStalls(Character c, MapleMap map) {
        List<MapObject> out = new ArrayList<>();
        for (MapObject o : map.getMapObjectsInRange(new Point(), Double.MAX_VALUE, BotStall.STALLS)) {
            if (open(o, c)) {
                out.add(o);
            }
        }
        return out;
    }

    /** The room's open stalls he has not looked at lately, players' first, then nearest the door first, at most 5. */
    private Deque<MapObject> stalls(Character c, MapleMap map, long now) {
        Portal door = map.getPortal("out00");
        Point from = door != null ? door.getPosition() : c.getPosition();
        List<MapObject> all = rawStalls(c, map);
        if (wantOwner != 0) {
            all.removeIf(o -> owner(o) != wantOwner);
            return new ArrayDeque<>(all);
        }
        all.removeIf(o -> seen(r, o, now));
        List<MapObject> pick = new ArrayList<>(all.stream().filter(o -> weight(o) > 1).toList()); // a real player's stall is always on his round
        all.removeAll(pick);
        Set<Integer> ids = BotPrices.wantedBy(c.getId());
        for (java.util.Iterator<MapObject> i = all.iterator(); i.hasNext() && pick.size() < STALLS_PER_ROOM; ) { // and so is one listing what his plan names
            MapObject o = i.next();
            if (lists(o, ids)) {
                pick.add(o);
                i.remove();
            }
        }
        while (pick.size() < STALLS_PER_ROOM && !all.isEmpty()) {
            MapObject o = draw(all, BotBrowse::weight, rng);
            all.remove(o);
            pick.add(o);
        }
        pick.sort(Comparator.<MapObject>comparingDouble(o -> -weight(o)).thenComparingDouble(o -> o.getPosition().distance(from)));
        return new ArrayDeque<>(pick);
    }

    /** He looked at this stall lately; a player's shop opened since then is a new one. */
    private static boolean seen(BotWorld.Res r, MapObject o, long now) {
        long at = r.looked.getOrDefault(owner(o), Long.MIN_VALUE / 2);
        return now - at < REVISIT_MS / weight(o) && at >= OPENED.getOrDefault(owner(o), Long.MIN_VALUE);
    }

    private static final java.util.Map<Integer, Long> OPENED = new java.util.concurrent.ConcurrentHashMap<>(); // real owner -> when his shop last opened
    static volatile long openedAt; // the last of them

    /** A shop opened: a player's one in a Free Market room is looked into by the bots right away, not at the next scan. */
    public static void opened(MapObject shop, int owner, int channel, int room) {
        if (channel != BotWorld.FM_CHANNEL || room < BotStall.FIRST_ROOM || room > BotStall.LAST_ROOM || BotWorld.RES.containsKey(owner)) {
            return;
        }
        long now = server.bot.BotClock.now();
        OPENED.put(owner, now);
        synchronized (COMING) {
            COMING.remove(owner);
        }
        if (real.stream().noneMatch(s -> s.stall() == shop)) {
            List<Real> more = new ArrayList<>(real);
            more.add(new Real(room, shop));
            real = more;
        }
        openedAt = now;
    }

    /** A cheap listing is wanted by hundreds: this many are on their way to one player's shop at a time, the others look again a minute later. */
    static final int COMING_MAX = 10;
    private static final long COMING_MS = 120_000;
    static final java.util.Map<Integer, java.util.Map<Integer, Long>> COMING = new java.util.HashMap<>(); // shop owner -> bots on their way, since when

    /** Room for one more on the way there (or he is one of them); `go` = he sets off. */
    static boolean coming(int owner, int bot, long now, boolean go) {
        synchronized (COMING) {
            java.util.Map<Integer, Long> m = COMING.computeIfAbsent(owner, k -> new java.util.HashMap<>());
            m.values().removeIf(t -> now - t > COMING_MS);
            boolean ok = m.containsKey(bot) || m.size() < COMING_MAX;
            if (ok && go) {
                m.putIfAbsent(bot, now);
            }
            return ok;
        }
    }

    static void arrived(int owner, int bot) {
        synchronized (COMING) {
            java.util.Map<Integer, Long> m = COMING.get(owner);
            if (m != null) {
                m.remove(bot);
            }
        }
    }

    /** Attention a stall gets: a player's shop (its owner is no resident bot) counts REAL_WEIGHT times a bot's. */
    static double weight(MapObject o) {
        return BotWorld.RES.containsKey(owner(o)) ? 1 : REAL_WEIGHT;
    }

    static <T> T draw(List<T> xs, ToDoubleFunction<T> w, Random rng) {
        double at = rng.nextDouble() * xs.stream().mapToDouble(w).sum();
        for (T x : xs) {
            at -= w.applyAsDouble(x);
            if (at < 0) {
                return x;
            }
        }
        return xs.get(xs.size() - 1);
    }

    /** A room with stalls in it that is not in `skip`, any order; a room with a player's shop REAL_ROOM_WEIGHT times as likely; or 0. */
    static int pickRoom(Set<Integer> skip, IntFunction<List<MapObject>> stalls, Random rng) {
        List<Integer> ids = new ArrayList<>();
        List<Double> w = new ArrayList<>();
        for (int id = BotStall.FIRST_ROOM; id <= BotStall.LAST_ROOM; id++) {
            List<MapObject> in = skip.contains(id) ? List.of() : stalls.apply(id);
            if (!in.isEmpty()) {
                ids.add(id);
                w.add(in.stream().anyMatch(o -> weight(o) > 1) ? REAL_ROOM_WEIGHT : 1.0);
            }
        }
        if (ids.isEmpty()) {
            return 0;
        }
        int i = draw(java.util.stream.IntStream.range(0, ids.size()).boxed().toList(), w::get, rng);
        return ids.get(i);
    }

    /** owner: a real player's shop draws the bots that want what it sells: a room on the Free Market channel whose player's shop lists something he would buy or bid on, or 0. */
    static int wantedRoom(Character c, IntFunction<List<MapObject>> stallsIn) {
        List<Real> all = new ArrayList<>();
        for (int id = BotStall.FIRST_ROOM; id <= BotStall.LAST_ROOM; id++) {
            for (MapObject o : stallsIn.apply(id)) {
                if (weight(o) > 1) {
                    all.add(new Real(id, o));
                }
            }
        }
        return wantedRoom(c, all);
    }

    private record Real(int room, MapObject stall) {
    }

    private static final long REAL_SCAN_MS = 10_000;
    private static final int REAL_PER_CHECK = 3; // many players: a bot looks over a few of their shops per check, so the cost stays flat
    private static volatile List<Real> real = List.of();
    private static volatile long realAt;

    /** Every player's shop on the Free Market channel, shared by all bots and rescanned at most every REAL_SCAN_MS. */
    static int wantedRoom(Character c) {
        long now = server.bot.BotClock.now();
        if (now - realAt >= REAL_SCAN_MS) {
            realAt = now;
            List<Real> found = new ArrayList<>();
            for (int id = BotStall.FIRST_ROOM; id <= BotStall.LAST_ROOM; id++) {
                for (MapObject o : room(BotWorld.FM_CHANNEL, id).getMapObjectsInRange(new Point(), Double.MAX_VALUE, BotStall.STALLS)) {
                    if (weight(o) > 1) {
                        found.add(new Real(id, o));
                    }
                }
            }
            real = found;
        }
        return wantedRoom(c, real);
    }

    private static int wantedRoom(Character c, List<Real> all) {
        if (all.isEmpty()) {
            return 0;
        }
        BotWorld.Res me = BotWorld.RES.get(c.getId());
        long purse = BotPlan.of(c).spendable(), now = server.bot.BotClock.now();
        List<Real> look = new ArrayList<>(all);
        java.util.Collections.shuffle(look, Bot.rng());
        for (Real s : look.subList(0, Math.min(REAL_PER_CHECK, look.size()))) {
            MapObject o = s.stall();
            if (open(o, c) && !(me != null && seen(me, o, now)) && coming(owner(o), c.getId(), now, false) && wantsAny(c, o, purse) && coming(owner(o), c.getId(), now, true)) {
                return s.room();
            }
        }
        return 0;
    }

    /** Something in it he would buy or bid on. */
    private static boolean wantsAny(Character c, MapObject shop, long purse) {
        return items(shop).stream().anyMatch(it -> wants(c, it, owner(shop), purse));
    }

    private static boolean onSale(PlayerShopItem it) {
        return it.isExist() && it.getBundles() > 0;
    }

    private static boolean wants(Character c, PlayerShopItem it, int seller, long purse) {
        if (!onSale(it) || it.getPrice() > 2 * purse) { // cheap cut first: most bots cannot pay
            return false;
        }
        Item item = it.getItem();
        BotPlan.Cap cap = BotPlan.limit(c, item, Math.max(1, item.getQuantity()), it.getPrice(), seller, 0);
        return cap.why() == BotPlan.Why.OK && (it.getPrice() <= BotPlan.STRETCH * cap.limit() && it.getPrice() <= purse || BotPlan.opening(c, item, it.getPrice(), cap.limit()) > 0);
    }

    /** A Free Market room with a shop in it to look at, or 0. */
    static int busyRoom(Random rng, int channel) {
        return pickRoom(Set.of(), id -> room(channel, id).getMapObjectsInRange(new Point(), Double.MAX_VALUE, BotStall.STALLS), rng);
    }

    private static MapleMap room(int channel, int id) {
        return Server.getInstance().getWorld(BotCreate.WORLD).getChannel(channel).getMapFactory().getMap(id);
    }

    /**
     * Another room on his channel with a stall in it, one he has not seen this trip, or 0. owner (2027-01-01): he looks for what his plan names, as a player reads the shop names or asks the owl:
     * a room with a stall listing it that he has not looked into lately comes first. Before, every trip was a random walk and three of four looks found nothing he wanted.
     */
    private int next(Character c) {
        Set<Integer> ids = BotPrices.wantedBy(c.getId());
        long now = server.bot.BotClock.now();
        int id = ids.isEmpty() ? 0 : pickRoom(rooms, x -> {
            List<MapObject> in = rawStalls(c, room(c.getClient().getChannel(), x));
            in.removeIf(o -> seen(r, o, now) || !lists(o, ids));
            return in;
        }, rng);
        if (id == 0) {
            id = pickRoom(rooms, x -> rawStalls(c, room(c.getClient().getChannel(), x)), rng);
        }
        rooms.add(id);
        return id;
    }

    /** The stall has one of these items on sale; read once per room he enters or picks, never per tick. */
    static boolean lists(MapObject stall, Set<Integer> ids) {
        if (ids.isEmpty()) {
            return false;
        }
        try {
            for (PlayerShopItem it : items(stall)) {
                if (onSale(it) && ids.contains(it.getItem().getItemId())) {
                    return true;
                }
            }
        } catch (RuntimeException e) { // a sale changed the list under him: he did not catch what it sells
            return false;
        }
        return false;
    }

    private static boolean bagFull(Character c) {
        for (InventoryType t : BAG) {
            if (!c.getInventory(t).isFull()) {
                return false;
            }
        }
        return true;
    }

    private static boolean open(MapObject o, Character c) {
        return o instanceof PlayerShop s ? s.isOpen() && !s.isOwner(c) : o instanceof HiredMerchant m && m.isOpen() && !m.isOwner(c);
    }

    private static int owner(MapObject o) {
        return o instanceof PlayerShop s ? s.getOwner().getId() : o instanceof HiredMerchant m ? m.getOwnerId() : 0;
    }

    private static List<PlayerShopItem> items(MapObject o) {
        return o instanceof PlayerShop s ? s.getItems() : o instanceof HiredMerchant m ? m.getItems() : List.of();
    }

    /** He is inside this shop and buys `item` at its listing price when that is within `max`: 0 = nothing bought, else what he paid. */
    static long buyIn(Character c, PlayerShop shop, int item, long max) {
        List<PlayerShopItem> stock = shop.getItems();
        for (int i = 0; i < stock.size(); i++) {
            PlayerShopItem it = stock.get(i);
            if (it.isExist() && it.getBundles() > 0 && it.getItem().getItemId() == item && it.getPrice() <= max && it.getPrice() <= c.getMeso()
                    && !c.getInventory(it.getItem().getInventoryType()).isFull()) {
                long before = c.getMeso();
                SHOP.handlePacket(BotPackets.in(BotActs.shopBuyItem(i, (short) 1)), c.getClient());
                long paid = before - c.getMeso();
                if (paid > 0) {
                    BotMerchant.bought(c, it.getItem(), paid);
                    BotEvents.emit(c, BotEvents.Kind.BUY, item, Math.max(1, it.getItem().getQuantity()), (int) Math.min(paid, Integer.MAX_VALUE), 0);
                    return paid;
                }
            }
        }
        return 0;
    }

    /** He looks over the room's open shops (bots' and players') and buys the first equip that is a real upgrade within his gear budget, through the shop handler. */
    static void browse(Bot b, Character c, MapleMap map) {
        if (c.getPlayerShop() != null || c.getHiredMerchant() != null || c.getTrade() != null) {
            return;
        }
        for (MapObject o : map.getMapObjectsInRange(c.getPosition(), Double.MAX_VALUE, BotStall.STALLS)) {
            List<PlayerShopItem> stock = open(o, c) ? items(o) : List.of();
            List<Item> items = new ArrayList<>();
            List<Long> prices = new ArrayList<>();
            List<Integer> index = new ArrayList<>();
            for (int i = 0; i < stock.size(); i++) {
                PlayerShopItem it = stock.get(i);
                if (it.isExist() && it.getBundles() > 0 && it.getItem() instanceof Equip) {
                    items.add(it.getItem());
                    prices.add((long) it.getPrice());
                    index.add(i);
                }
            }
            int k = items.isEmpty() ? -1 : b.shopper.upgrade(c, items, prices);
            for (int i = 0; k < 0 && i < stock.size(); i++) { // a claw user also looks for stars
                PlayerShopItem it = stock.get(i);
                if (it.isExist() && it.getBundles() > 0 && BotSupply.fairStar(c, it.getItem(), it.getPrice())) {
                    items.add(it.getItem());
                    index.add(i);
                    k = items.size() - 1;
                }
            }
            if (k < 0) {
                continue;
            }
            long before = c.getMeso();
            SHOP.handlePacket(BotPackets.in(BotActs.shopVisit(o.getObjectId())), c.getClient());
            if (c.getPlayerShop() != null || c.getHiredMerchant() != null) {
                SHOP.handlePacket(BotPackets.in(BotActs.shopBuyItem(index.get(k), (short) 1)), c.getClient());
                SHOP.handlePacket(BotPackets.in(BotActs.miniRoomExit()), c.getClient());
            }
            if (c.getMeso() < before) {
                BotEvents.emit(c, BotEvents.Kind.BUY, items.get(k).getItemId(), 1, (int) Math.min(before - c.getMeso(), Integer.MAX_VALUE), 0);
                return;
            }
        }
    }
}
