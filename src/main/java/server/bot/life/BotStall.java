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
import tools.PacketCreator;

/** A resident's Free Market player shop: walk to a free spot in a room, create, fill and open the shop through the real handler, close it at the end. */
final class BotStall {
    static final int FIRST_ROOM = 910000001, LAST_ROOM = 910000022;
    // behaviour, not game data
    private static final String[] DESC = {"cheap, pm me", "selling stuff", "scrolls and gear", "everything must go", "good prices", "buy pls"};
    private static final int SPOT_STEP_PX = 40, NEAR_X_PX = 8, NEAR_Y_PX = 60;
    private static final long WALK_GIVE_UP_MS = 180_000, SHOUT_MIN_MS = 60_000, SHOUT_MAX_MS = 240_000;
    // PlayerShop.addItem and PlayerInteractionHandler.canPlaceStore limits
    private static final int SHOP_SLOTS = 16, RANGE_SQ = 23000, PORTAL_PX = 120;
    private static final InventoryType[] TYPES = {InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC};
    private static final PlayerInteractionHandler SHOP = new PlayerInteractionHandler();

    private final BotTrade.Values values;
    private Point spot;
    private long walkStart = -1;
    private boolean open;
    private long shoutAt;

    BotStall(BotTrade.Values values) {
        this.values = values;
    }

    /** Kept valuables he can put in a shop, the most valuable first, at most one shop's worth. */
    static List<Item> spare(Character c, BotTrade.Values v) {
        int job = c.getJob().getId();
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        List<Item> out = new ArrayList<>();
        for (InventoryType t : TYPES) {
            for (Item it : c.getInventory(t)) {
                if (BotValue.fate(c, it) == BotValue.Fate.KEEP && !it.isUntradeable() && !ii.isUnmerchable(it.getItemId())) {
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

    /** A Free Market room with a free spot, or -1. */
    static int room(Random rng, int channel) {
        for (int id : rooms(rng)) {
            if (spot(map(id, channel), new Point()) != null) {
                return id;
            }
        }
        return -1;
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

    /** The free standing point nearest `from` where the server lets a shop be placed, or null. */
    static Point spot(MapleMap map, Point from) {
        Rectangle area = map.getMapArea();
        Point best = null;
        for (int x = area.x; x <= area.x + area.width; x += SPOT_STEP_PX) {
            Point p = map.getPointBelow(new Point(x, area.y));
            if (p != null && free(map, p) && (best == null || Math.abs(p.x - from.x) < Math.abs(best.x - from.x))) {
                best = p;
            }
        }
        return best;
    }

    private static boolean free(MapleMap map, Point p) {
        for (MapObject o : map.getMapObjectsInRange(p, RANGE_SQ, List.of(MapObjectType.HIRED_MERCHANT, MapObjectType.PLAYER))) {
            if (!(o instanceof Character mc) || mc.getPlayerShop() != null && mc.getPlayerShop().isOwner(mc)) {
                return false;
            }
        }
        Portal portal = map.findClosestTeleportPortal(p);
        return portal == null || portal.getPosition().distance(p) >= PORTAL_PX;
    }

    /** True while the shop session owns him; false when it cannot be (or can no longer be) held, and he plays on. */
    boolean tick(Bot b, Character c, MapleMap map, Point pos, long now) {
        if (open) {
            shout(c, map, now);
            return c.getPlayerShop() != null;
        }
        if (spot == null) {
            spot = spot(map, pos);
            walkStart = now;
            if (spot == null) {
                return false;
            }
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
