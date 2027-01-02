package server.bot.life;

import client.Character;
import constants.game.GameConstants;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.brain.BotVoice;
import server.bot.shop.BotThread;
import server.maps.MapleMap;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.awt.Point;

/** An agreed price at a real player's shop: he changes channel, walks to the room and buys the item there, or says once why he cannot. Runs as the `visit` slot of BotWorld.Res, read by the BotWorld tick. */
public final class BotVisit {
    private static final long BY_MS = 5 * 60_000L; // behaviour: how long a person takes to get to a shop he was asked to
    private final Character owner;
    private final BotThread th;
    private final int channel, room, itemId;
    private final long max, by;
    private BotBrowse browse;

    private BotVisit(Character owner, BotThread th, int channel, int room, long max, long by) {
        this.owner = owner;
        this.th = th;
        this.channel = channel;
        this.room = room;
        this.itemId = th.topic.itemId;
        this.max = max;
        this.by = by;
    }

    /** Null = he is on his way (the thread's promise is set); else why he cannot go, in words for the owner. */
    public static String go(Bot b, Character owner, BotThread th) {
        Character c = b.bot;
        BotWorld.Res r = c == null ? null : BotWorld.RES.get(c.getId());
        BotThread.Topic t = th.topic;
        if (r == null || !r.on || r.lobby != null || BotWorld.leashed(b) || c.getEventInstance() != null || c.getTrade() != null) {
            return c != null && c.getEventInstance() != null ? "cant leave pq rn, 10 min?" : "cant leave rn, try later";
        }
        PlayerShop shop = owner.getPlayerShop();
        if (shop == null || !shop.isOwner(owner) || !shop.isOpen() || !GameConstants.isFreeMarketRoom(owner.getMapId())) {
            return "u dont have a shop open in fm";
        }
        if (shop.getItems().stream().noneMatch(it -> it.isExist() && it.getBundles() > 0 && it.getItem().getItemId() == t.itemId)) {
            return "its not in ur shop";
        }
        long max = Math.max(t.agreed > 0 ? t.agreed : t.myOffer, t.limit);
        if (c.getMeso() < Math.min(max, shop.getItems().stream().filter(it -> it.getItem().getItemId() == t.itemId).mapToLong(PlayerShopItem::getPrice).min().orElse(max))) {
            return "dont have the mesos rn";
        }
        BotThread.Promise p = new BotThread.Promise();
        p.kind = BotThread.Kind.VISIT_SHOP;
        p.channel = owner.getClient().getChannel();
        p.map = owner.getMapId();
        p.ownerId = owner.getId();
        p.by = BotClock.now() + BY_MS;
        th.promise = p;
        r.visit = new BotVisit(owner, th, p.channel, p.map, max, p.by);
        return null;
    }

    /** True while the visit owns him this tick; false once it is over (or while he travels). */
    boolean tick(Bot b, BotWorld.Res r, Character c, MapleMap map, Point pos, long now) {
        if (now > by) {
            return finish(b, r, c, browse != null && browse.boughtAny() ? BotBrowse.BOUGHT : -1); // bought just before the clock ran out
        }
        if (browse == null) {
            BotWorld.end(b, r, c);
            b.solo.off = true;
            r.act = BotLife.Activity.TOWN;
            r.actEnd = by;
            b.changeChannel(channel);
            if (c.getClient().getChannel() != channel) {
                return finish(b, r, c, -2);
            }
            browse = new BotBrowse(r, c, Bot.rng(), room, owner.getId(), itemId, max);
            return false;
        }
        if (b.travel.active()) {
            return false;
        }
        if (browse.tick(b, c, map, pos, now)) {
            return true;
        }
        return finish(b, r, c, browse.result);
    }

    private boolean finish(Bot b, BotWorld.Res r, Character c, int result) {
        if (browse != null) {
            browse.leave(c);
        }
        BotWorld.end(b, r, c);
        r.visit = null;
        r.act = null;
        th.promise = null;
        BotThread.Topic t = th.topic;
        if (result == BotBrowse.BOUGHT) {
            if (t != null) {
                t.status = BotThread.Status.DONE;
            }
            return false;
        }
        if (t != null) {
            t.status = BotThread.Status.OPEN;
            t.agreed = 0;
        }
        String line = switch (result) {
            case BotBrowse.NOTHING -> "its not in ur shop";
            case BotBrowse.NO_MESOS -> "dont have the mesos rn";
            case BotBrowse.BAG_FULL -> "my bag is full, ill clear it";
            case BotBrowse.CLOSED -> "cant get in ur shop, closed or full";
            case -2 -> "cant get to ch" + channel;
            case -1 -> "cant make it rn, try again later";
            default -> null; // DEAR: he said it in the shop
        };
        if (line != null) {
            BotVoice.whisper(c, owner, line, 0);
        }
        return false;
    }

    /** He is inside this shop and the price is agreed: buys the item at its listing price when that is within `max`. True = bought. */
    public static boolean buyHere(Character bot, PlayerShop shop, int itemId, long max) {
        return BotBrowse.buyIn(bot, shop, itemId, max) > 0;
    }
}
