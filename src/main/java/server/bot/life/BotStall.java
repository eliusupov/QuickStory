package server.bot.life;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.Server;
import net.server.channel.handlers.PlayerInteractionHandler;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotEvents;
import server.bot.BotPackets;
import server.bot.brain.BotBrain;
import server.bot.shop.BotSupply;
import server.bot.shop.BotTrade;
import server.bot.shop.BotValue;
import server.CashShop;
import server.ItemInformationProvider;
import server.maps.HiredMerchant;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;
import server.maps.Portal;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.function.BiFunction;
import tools.PacketCreator;

/** A resident's Free Market player shop: walk to a free spot in a room, create, fill and open the shop through the real handler, close it at the end. */
final class BotStall {
    static final int FIRST_ROOM = 910000001, LAST_ROOM = 910000022;
    // behaviour, not game data
    private static final String[] DESC = {"cheap, pm me", "selling stuff", "scrolls and gear", "everything must go", "good prices", "buy pls"};
    private static final int SPOT_STEP_PX = 40, NEAR_X_PX = 8, NEAR_Y_PX = 60, SLACK_PX = 2 * NEAR_X_PX;
    private static final long WALK_GIVE_UP_MS = 180_000, SHOUT_MIN_MS = 60_000, SHOUT_MAX_MS = 240_000;
    // PlayerShop.addItem and PlayerInteractionHandler.canPlaceStore limits
    private static final int SHOP_SLOTS = 16, RANGE_SQ = 23000, PORTAL_PX = 120;
    // he stands within NEAR_X_PX of his spot, so spots keep that much more apart than the server asks
    private static final double CLAIM_RANGE_SQ = Math.pow(Math.sqrt(RANGE_SQ) + SLACK_PX, 2);
    private static final String DOOR = "out00"; // the portal every room is entered by
    private static final InventoryType[] TYPES = {InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC};
    private static final PlayerInteractionHandler SHOP = new PlayerInteractionHandler();

    record Place(int channel, int room, Point spot) {}

    private final BotTrade.Values values;
    final int channel;
    final MapleMap room;
    final Point spot;
    private long walkStart = -1;
    private boolean open;
    private long shoutAt;

    BotStall(BotTrade.Values values, int channel, MapleMap room, Point spot) {
        this.values = values;
        this.channel = channel;
        this.room = room;
        this.spot = spot;
    }

    /** Kept valuables he can put in a shop, the most valuable first, at most one shop's worth. */
    static List<Item> spare(Character c, BotTrade.Values v) {
        int job = c.getJob().getId();
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        List<Item> out = new ArrayList<>();
        for (InventoryType t : TYPES) {
            for (Item it : c.getInventory(t)) {
                if (BotValue.fate(c, it) == BotValue.Fate.KEEP && !it.isUntradeable() && !ii.isCash(it.getItemId())) {
                    out.add(it);
                }
            }
        }
        out.sort(Comparator.comparingLong((Item it) -> v.value(it, job) * Math.max(1, it.getQuantity())).reversed());
        return out.subList(0, Math.min(SHOP_SLOTS, out.size()));
    }

    static Item permit(Character c) {
        for (Item it : c.getInventory(InventoryType.CASH)) {
            if (it.getItemId() / 10000 == 514) {
                return it;
            }
        }
        return null;
    }

    /** Spare valuables worth a shop, and a permit in hand or one he can buy with his NX. */
    static boolean worthy(Character c, BotTrade.Values v) {
        long sum = 0;
        for (Item it : spare(c, v)) {
            sum += v.value(it, c.getJob().getId()) * Math.max(1, it.getQuantity());
        }
        return BotTrade.shouldOpenShop(sum, BotTrade.trader(c.getId()))
                && (permit(c) != null || BotLook.permit(c.getCashShop().getCash(CashShop.NX_CREDIT), c.getLevel()) >= 0);
    }

    private static List<Integer> rooms(Random rng) {
        List<Integer> ids = new ArrayList<>();
        for (int id = FIRST_ROOM; id <= LAST_ROOM; id++) {
            ids.add(id);
        }
        Collections.shuffle(ids, rng);
        return ids;
    }

    private static MapleMap map(int id, int channel) {
        return Server.getInstance().getWorld(BotCreate.WORLD).getChannel(channel).getMapFactory().getMap(id);
    }

    /** Channels 1.., in each room 1..22: the first with a free spot (Free Market room 1 is the best), or null when every room of every channel is full. */
    static Place place(int channels, BiFunction<Integer, Integer, Point> spotAt) {
        for (int ch = 1; ch <= channels; ch++) {
            for (int id = FIRST_ROOM; id <= LAST_ROOM; id++) {
                Point p = spotAt.apply(ch, id);
                if (p != null) {
                    return new Place(ch, id, p);
                }
            }
        }
        return null;
    }

    /** Gives the resident the first free place for a stall (kept as r.stall, so no one else is sent to it), or null. */
    static synchronized BotStall claim(BotWorld.Res r, BotTrade.Values values) {
        Place p = place(Server.getInstance().getWorld(BotCreate.WORLD).getChannelsSize(), (ch, id) -> spot(map(id, ch)));
        if (p == null) {
            return null;
        }
        r.stall = new BotStall(values, p.channel(), map(p.room(), p.channel()), p.spot());
        return r.stall;
    }

    private static final List<MapObjectType> STALLS = List.of(MapObjectType.SHOP, MapObjectType.HIRED_MERCHANT);

    /** A Free Market room with a shop in it to look at, or 0. */
    static int busyRoom(Random rng, int channel) {
        for (int id : rooms(rng)) {
            if (!map(id, channel).getMapObjectsInRange(new Point(), Double.MAX_VALUE, STALLS).isEmpty()) {
                return id;
            }
        }
        return 0;
    }

    /** He looks over the room's open shops (bots' and players') and buys the first equip that is a real upgrade within his gear budget, through the shop handler. */
    static void browse(Bot b, Character c, MapleMap map) {
        if (c.getPlayerShop() != null || c.getHiredMerchant() != null || c.getTrade() != null) {
            return;
        }
        for (MapObject o : map.getMapObjectsInRange(c.getPosition(), Double.MAX_VALUE, STALLS)) {
            List<PlayerShopItem> stock = o instanceof PlayerShop s && s.isOpen() && !s.isOwner(c) ? s.getItems()
                    : o instanceof HiredMerchant m && m.isOpen() && !m.isOwner(c) ? m.getItems() : List.of();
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
                BotEvents.emit(c, BotEvents.Kind.BUY, items.get(k).getItemId(), 1, (int) (before - c.getMeso()), 0);
                return;
            }
        }
    }

    /** The free standing point nearest the room's door where the server lets a shop be placed, or null: footholds of every level, a spot at a time outward. */
    static Point spot(MapleMap map) {
        Rectangle area = map.getMapArea();
        Portal door = map.getPortal(DOOR);
        Point from = door != null ? door.getPosition() : new Point(area.x, area.y + area.height);
        Point best = null;
        for (int x = area.x; x <= area.x + area.width; x += SPOT_STEP_PX) {
            for (Point p = map.getPointBelow(new Point(x, area.y)); p != null; p = map.getPointBelow(new Point(x, p.y + 1))) {
                if ((best == null || p.distanceSq(from) < best.distanceSq(from)) && free(map, p)) {
                    best = p;
                }
            }
        }
        return best;
    }

    private static boolean free(MapleMap map, Point p) {
        for (MapObject o : map.getMapObjectsInRange(p, CLAIM_RANGE_SQ, List.of(MapObjectType.HIRED_MERCHANT, MapObjectType.PLAYER))) {
            if (!(o instanceof Character mc) || mc.getPlayerShop() != null && mc.getPlayerShop().isOwner(mc)) {
                return false;
            }
        }
        for (BotWorld.Res r : BotWorld.RES.values()) {
            if (r.stall != null && r.stall.room == map && r.stall.spot.distanceSq(p) <= CLAIM_RANGE_SQ) {
                return false;
            }
        }
        Portal portal = map.findClosestTeleportPortal(p);
        return portal == null || portal.getPosition().distance(p) >= PORTAL_PX + SLACK_PX;
    }

    /** True while the shop session owns him; false when it cannot be (or can no longer be) held, and he plays on. */
    boolean tick(Bot b, Character c, MapleMap map, Point pos, long now) {
        if (open) {
            shout(c, map, now);
            return c.getPlayerShop() != null;
        }
        if (walkStart < 0) {
            walkStart = now;
        }
        if (Math.abs(pos.x - spot.x) <= NEAR_X_PX && Math.abs(pos.y - spot.y) <= NEAR_Y_PX) {
            open = create(c);
            return open;
        }
        if (now - walkStart > WALK_GIVE_UP_MS) {
            return false;
        }
        b.note("mode", "walk to shop spot");
        if (!b.move.inMotion()) {
            b.move.go(map, pos, spot, NEAR_X_PX / 2);
        }
        return true;
    }

    /** Now and then he calls out one thing of his shop in the room's chat, as sellers do. */
    private void shout(Character c, MapleMap map, long now) {
        PlayerShop shop = c.getPlayerShop();
        if (shop == null || shop.getItems().isEmpty()) {
            return;
        }
        Random rng = Bot.rng();
        if (shoutAt == 0) {
            shoutAt = now + rng.nextInt((int) SHOUT_MIN_MS);
        }
        if (now < shoutAt) {
            return;
        }
        shoutAt = now + SHOUT_MIN_MS + rng.nextInt((int) (SHOUT_MAX_MS - SHOUT_MIN_MS));
        PlayerShopItem it = shop.getItems().get(rng.nextInt(shop.getItems().size()));
        int p = it.getPrice();
        String say = "S> " + ItemInformationProvider.getInstance().getName(it.getItem().getItemId()) + " "
                + (p >= 1_000_000 ? p / 1_000_000 + "m" : p >= 1000 ? p / 1000 + "k" : p) + " in my shop";
        BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, say);
        map.broadcastMessage(PacketCreator.getChatText(c.getId(), say, false, 0));
    }

    private boolean create(Character c) {
        Item permit = permit(c);
        if (permit == null) {
            int sn = BotLook.permit(c.getCashShop().getCash(CashShop.NX_CREDIT), c.getLevel());
            permit = sn < 0 ? null : BotLook.buy(c, sn);
            if (permit == null) {
                return false;
            }
        }
        Random rng = Bot.rng();
        SHOP.handlePacket(BotPackets.in(BotActs.shopCreate(DESC[rng.nextInt(DESC.length)], permit.getItemId())), c.getClient());
        PlayerShop shop = c.getPlayerShop();
        if (shop == null) {
            return false;
        }
        for (BotTrade.Priced p : BotTrade.shopList(spare(c, values), BotTrade.trader(c.getId()), values, c.getJob().getId(), rng)) {
            Item it = p.item();
            SHOP.handlePacket(BotPackets.in(BotActs.shopAddItem(it.getInventoryType(), it.getPosition(), (short) 1, it.getQuantity(),
                    (int) Math.min(p.price(), Integer.MAX_VALUE))), c.getClient());
        }
        if (!shop.getItems().isEmpty()) {
            SHOP.handlePacket(BotPackets.in(BotActs.shopOpen()), c.getClient());
        }
        if (!shop.isOpen()) {
            close(c);
            return false;
        }
        BotEvents.emit(c, BotEvents.Kind.SHOP_OPEN, 0, 0, 0, 0);
        return true;
    }

    static void close(Character c) {
        if (c.getPlayerShop() != null) {
            SHOP.handlePacket(BotPackets.in(BotActs.miniRoomExit()), c.getClient());
        }
    }
}
