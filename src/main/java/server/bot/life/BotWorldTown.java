package server.bot.life;

import client.Character;
import constants.game.GameConstants;
import constants.id.MapId;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotRoster;
import server.bot.shop.BotMerchant;
import server.bot.brain.BotBrain;
import server.bot.move.BotNav;
import server.bot.party.BotKpq;
import server.maps.MapleMap;
import tools.PacketCreator;

import java.awt.Point;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.function.IntUnaryOperator;
import java.util.Random;
import java.util.Set;

/** The town life of a resident bot: where he stands, hangs out, runs errands and calls for a KPQ party. */
public final class BotWorldTown {
    private static final long LOBBY_LINE_GAP_MS = 1500; // the lobby reads lively, not as a wall: at most one line per this in the map
    private static final int WALK_STOP_PX = 4; // inside BotTown's own "near" distance
    private static final int ERRAND_MIN_PCT = 10, ERRAND_SPAN_PCT = 51; // per bot, this share of his next moves is a trip out of town
    private static final int MERCHANT_ERRAND_PCT = 70; // a merchant scouts the rooms this share of his next moves
    private static final long SHOP_STAY_MS = 60_000, FM_STAY_MS = 300_000; // a trip lasts between half and 1.5 times this
    private static final int TOWN_GAP_PX = 40, IDLE_FM_PCT = 15; // idle bots stand this far apart; this share of the ones waiting in a town go to the Free Market
    private static final int HANGOUT_PCT = 35, HANG_NEAR_PX = 8, HANG_NEAR_Y_PX = 60; // share of arrivals in a town that sit with a crowd; the same "near" as BotTown
    private static final long HANG_WALK_MS = 180_000; // gives up on a seat he cannot reach

    private BotWorldTown() {}

    /** The Free Market entrance on the crowd's channel holds FM_CAP bots already. */
    static boolean fmFull(Character c) {
        MapleMap fm = c.getClient().getWorldServer().getChannel(BotWorld.FM_CHANNEL).getMapFactory().getMap(MapId.FM_ENTRANCE);
        return fm.getCharacters().size() >= BotLife.FM_CAP;
    }

    static int pickTown(Character c) {
        if (c.getMapId() / 1_000_000 <= 2 && !BotTravel.sails(c)) { // Maple Island, where every new character starts: he stays until Shanks takes him
            return BotZones.AMHERST;
        }
        Map<Integer, Integer> here = new HashMap<>();
        for (Bot o : BotRoster.bots()) {
            Character oc = o.bot;
            if (oc != null) {
                here.merge(oc.getMapId(), 1, Integer::sum);
            }
        }
        return BotLife.pickTown(c.getLevel(), BotZones.home(c.getJob().getId()), here, Bot.rng());
    }

    private static boolean fm(int mapId) {
        return mapId == MapId.FM_ENTRANCE || GameConstants.isFreeMarketRoom(mapId);
    }

    /**
     * Owner: the rooms hold only shops and buyers, and Free Market trading lives on channel 1. Where a bot with no stall and no shopping trip, standing in a
     * Free Market map, belongs: the channel 1 entrance while it has room (counting him if he is already there), 0 = stay, -1 = leave the Free Market.
     */
    static int fmTarget(int mapId, int channel, IntUnaryOperator ch1Count) {
        if (!fm(mapId)) {
            return 0;
        }
        boolean here = channel == BotWorld.FM_CHANNEL && mapId == MapId.FM_ENTRANCE;
        if (ch1Count.applyAsInt(MapId.FM_ENTRANCE) - (here ? 1 : 0) < BotLife.FM_CAP) {
            return here ? 0 : MapId.FM_ENTRANCE;
        }
        return -1;
    }

    private static final long FM_CHECK_MS = 15_000, WANT_CHECK_MS = 60_000, WANT_SPREAD_MS = 15_000, WANT_FM_MS = 2_000;

    static boolean town(Bot b, BotWorld.Res r, Character c, MapleMap map, Point pos, long now) {
        boolean led = b.leader() != null; // he keeps to his leader: no trip of his own
        if (!led && r.stall == null && r.visit == null && fm(map.getId()) && now >= r.fmAt) { // a promised shop visit walks into the room
            r.fmAt = now + FM_CHECK_MS;
            var ch1 = c.getClient().getWorldServer().getChannel(BotWorld.FM_CHANNEL).getMapFactory();
            int to = fmTarget(map.getId(), c.getClient().getChannel(), id -> ch1.getMap(id).getCharacters().size());
            if (to < 0) {
                int t = pickTown(c);
                r.townMap = fm(t) ? BotZones.HENESYS : t;
                r.errandMap = -1;
                b.travel.to(r.townMap);
                return false;
            }
            if (to != 0) {
                b.changeChannel(BotWorld.FM_CHANNEL); // logged in, or walked in after a channel change failed on the way
                if (c.getClient().getChannel() == BotWorld.FM_CHANNEL && to != map.getId()) {
                    r.townMap = to;
                    if (fm(r.errandMap)) {
                        r.errandMap = to;
                    }
                    b.travel.to(to);
                    return false;
                }
            }
        }
        if (r.town == null || r.townNow != map.getId()) {
            r.townNow = map.getId();
            r.favs = BotTown.favourites(c.getId(), BotTown.spots(map.getId()));
            r.town = new BotTown(r.favs, rnd -> spread(c, rnd), rnd -> errandFor(r, c, rnd));
            r.townAt = 0;
        }
        if (r.lobby != null && map.getId() == r.lobby.town()) {
            return lobby(b, r, c, map, pos, now);
        }
        if (!led && wanted(b, r, c, map, now)) {
            return true;
        }
        if (r.hangRoll != map.getId()) {
            r.hangRoll = map.getId();
            BotHangout.leave(r.charId);
            r.seat = Bot.rng().nextInt(100) < HANGOUT_PCT ? join(r, c, map, now) : null;
        }
        boolean hung = r.seat != null && hangout(r, c, map, pos, now);
        if (!hung && spam(b, r, c, map, pos, now)) {
            return true;
        }
        if (!hung && now >= r.townAt) {
            r.townAt = now + BotWorld.TICK_MS;
            BotTown.Act a = r.town.tick(now, pos, seatTaken(map, c, BotTown.spots(map.getId())), Bot.rng());
            r.walkTo = a.kind() == BotTown.Do.WALK || a.kind() == BotTown.Do.HOP ? a.to() : null;
            switch (a.kind()) {
                case HOP -> b.move.jump();
                case SIT -> BotChair.sit(c); // owner: a map seat's pose off its exact spot reads as sitting on air; he sits on his Relaxer
                case CHAIR -> BotChair.sit(c);
                case STAND_UP -> BotChair.stand(c);
                case ERRAND -> {
                    if (led) {
                        break;
                    }
                    r.errandHome = map.getId();
                    leave(b, r, c, a.arg());
                    return true;
                }
                default -> { }
            }
        }
        b.note("mode", "town");
        if (r.walkTo != null) {
            if (b.move.inMotion()) {
                return true;
            }
            b.move.go(map, pos, r.walkTo, WALK_STOP_PX);
        }
        return true;
    }

    private static void leave(Bot b, BotWorld.Res r, Character c, int to) {
        BotChair.stand(c);
        r.errandMap = to;
        r.errandEnd = 0;
        r.walkTo = null;
        if (fm(to)) {
            b.changeChannel(BotWorld.FM_CHANNEL); // the Free Market crowd is on that channel
        }
        trip(b, to);
    }

    /** owner: a player's shop that sells what he wants draws him at once, whatever he does in town: the Free Market crowd within WANT_FM_MS of its opening, the other towns within WANT_SPREAD_MS (a look costs about 2 ms: never all in one tick); else a look a minute. */
    private static boolean wanted(Bot b, BotWorld.Res r, Character c, MapleMap map, long now) {
        if (r.wantOpen != BotBrowse.openedAt) {
            r.wantOpen = BotBrowse.openedAt;
            r.wantAt = now + (long) (Bot.rng().nextDouble() * (fm(map.getId()) ? WANT_FM_MS : WANT_SPREAD_MS));
        }
        if (now < r.wantAt || r.stall != null || r.visit != null || r.trip != null) {
            return false;
        }
        r.wantAt = now + WANT_CHECK_MS;
        int room = BotBrowse.wantedRoom(c);
        if (room == 0) {
            return false;
        }
        r.wantRoom = room;
        r.errandHome = r.errandMap < 0 ? map.getId() : r.errandHome;
        BotHangout.leave(r.charId);
        r.seat = null;
        leave(b, r, c, fm(map.getId()) ? room : MapId.FM_ENTRANCE);
        return true;
    }

    /** Stands beside the quest's NPC (Lakelis, Tory) and now and then calls for a party, as players do at a PQ entrance. */
    private static boolean lobby(Bot b, BotWorld.Res r, Character c, MapleMap map, Point pos, long now) {
        Point to = r.lobby.spot(map);
        long mapKey = (long) c.getClient().getChannel() << 32 | map.getId();
        BotNav nav = BotNav.of(map);
        boolean there = to != null && nav != null && nav.platformAt(pos) == nav.platformAt(to); // on his way up he keeps walking: a clear spot is looked for on the floor he waits on
        String say = r.lobby.chat(c, now, Bot.rng(), () -> there && r.place.ready(c, now) && BotSpam.allow(mapKey, now, LOBBY_LINE_GAP_MS));
        if (say != null) {
            BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, say);
            map.broadcastMessage(PacketCreator.getChatText(c.getId(), say, false, 0));
            server.bot.BotTalk.emit(c, null, server.bot.BotTalk.Kind.SAY, server.bot.BotTalk.Chan.MAP, 0, 0, 0, say, "template");
            r.place.spoke(c, say, now);
        } else if (r.place.to != null && there) {
            r.lobby.shift(new Point(r.place.to, to.y));
            to = r.lobby.spot(map);
        }
        b.note("mode", "town: " + r.lobby.tag() + " lobby");
        if (!b.move.inMotion() && to != null) {
            switch (r.lobby.idle(map, now, Bot.rng())) {
                case TURN -> b.move.idle(map, pos, new Point(pos.x + (Bot.rng().nextBoolean() ? 1 : -1), pos.y));
                default -> b.move.go(map, pos, r.lobby.spot(map), WALK_STOP_PX);
            }
        }
        return true;
    }

    /** A Free Market stander who spams the map chat stands still, turning about now and then; false when he does not spam. */
    private static boolean spam(Bot b, BotWorld.Res r, Character c, MapleMap map, Point pos, long now) {
        BotSpam.Out o = BotSpam.tick(c, now, Bot.rng());
        if (o.say() != null) {
            BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, o.say());
            map.broadcastMessage(PacketCreator.getChatText(c.getId(), o.say(), false, 0));
            server.bot.BotTalk.emit(c, null, server.bot.BotTalk.Kind.SAY, server.bot.BotTalk.Chan.MAP, 0, 0, 0, o.say(), "template");
        }
        if (!o.hold()) {
            return false;
        }
        b.note("mode", "town: free market spam");
        r.walkTo = null;
        if (o.to() != null) {
            b.move.go(map, pos, new Point(o.to(), pos.y), WALK_STOP_PX);
        } else if (!b.move.inMotion() && Bot.rng().nextInt(10) == 0) {
            b.move.idle(map, pos, new Point(pos.x + (Bot.rng().nextBoolean() ? 1 : -1), pos.y));
        }
        return true;
    }

    private static BotHangout.Seat join(BotWorld.Res r, Character c, MapleMap map, long now) {
        BotNav nav = BotNav.of(map);
        List<BotHangout.Site> sites = nav == null ? List.of() : BotHangout.sites(map.getId(), nav, BotTown.spots(map.getId()));
        int from = nav == null ? -1 : nav.platformAt(c.getPosition());
        Set<Integer> reach = from < 0 ? new HashSet<>() : new HashSet<>(nav.bfs(from).keySet());
        reach.add(from);
        BotHangout.Seat seat = BotHangout.join(map.getId(), r.charId, Bot.rng(), sites, reach::contains);
        r.talk = new BotHangout.Talk(now, Bot.rng());
        r.seatStart = now;
        r.seatEnd = now + BotHangout.stay(Bot.rng());
        return seat;
    }

    /** Walks him to his hangout seat, sits him on the Relaxer, and lets him chat and emote; false once he has left (the town life goes on). */
    private static boolean hangout(BotWorld.Res r, Character c, MapleMap map, Point pos, long now) {
        Point to = r.seat.at();
        boolean there = Math.abs(pos.x - to.x) <= HANG_NEAR_PX && Math.abs(pos.y - to.y) <= HANG_NEAR_Y_PX;
        if (now >= r.seatEnd || (!there && now - r.seatStart > HANG_WALK_MS) || (there && c.getChair() < 0 && !sitDown(c))) {
            BotChair.stand(c);
            BotHangout.leave(r.charId);
            r.seat = null;
            r.walkTo = null;
            r.townAt = 0;
            return false;
        }
        r.walkTo = there ? null : to;
        if (there) {
            String say = r.talk.chat(now, Bot.rng());
            say = say != null && Bot.rng().nextInt(3) == 0 ? orAdvert(c, say) : say;
            if (say != null) {
                BotEvents.emit(c, BotEvents.Kind.CHAT_OUT, BotBrain.Chat.MAP.ordinal(), 0, 0, 0, say);
                map.broadcastMessage(PacketCreator.getChatText(c.getId(), say, false, 0));
                server.bot.BotTalk.emit(c, null, server.bot.BotTalk.Kind.SAY, server.bot.BotTalk.Chan.MAP, 0, 0, 0, say, "template");
            }
        }
        return true;
    }

    private static String orAdvert(Character c, String say) {
        String ad = BotHangout.advert(c, Bot.rng());
        return ad != null ? ad : say;
    }

    private static boolean sitDown(Character c) {
        BotChair.sit(c);
        return c.getChair() >= 0 || !BotChair.caughtUp(c);
    }

    /** A bot with no training map waiting in a town (BotSolo retries every 30 s): he lives the town life where he is instead of standing on the arrival point. */
    public static boolean idleTown(Bot b, MapleMap map, Point pos, long now) {
        Character c = b.bot;
        BotWorld.Res r = BotWorld.RES.get(c.getId());
        if (r == null || !r.on || r.visit != null) { // a shop visit owns him, also on the tick his trip there ends
            return false;
        }
        if (r.errandMap >= 0 && errand(b, r, c, map, pos, now)) {
            return true;
        }
        if (!map.isTown()) {
            return false;
        }
        if (r.fmRoll != map.getId()) {
            r.fmRoll = map.getId();
            if (b.leader() == null && map.getId() != MapId.FM_ENTRANCE && Bot.rng().nextInt(100) < IDLE_FM_PCT && !fmFull(c)) {
                b.solo.toTown(MapId.FM_ENTRANCE);
                return false;
            }
        }
        return town(b, r, c, map, pos, now);
    }

    /** On his trip out of town (no trip of his is walking): he lives the life of the place he came to for a while, then sets off home. False when the trip is over. */
    static boolean errand(Bot b, BotWorld.Res r, Character c, MapleMap map, Point pos, long now) {
        if (r.trip != null) {
            if (r.trip.tick(b, c, map, pos, now)) {
                return true;
            }
            r.trip = null;
            if (map.getId() != r.errandMap) {
                trip(b, r.errandMap);
                return true;
            }
        }
        if (map.getId() == r.errandMap) {
            if (r.errandEnd == 0) {
                BotSet.craft(c);
                boolean fm = r.errandMap == MapId.FM_ENTRANCE || GameConstants.isFreeMarketRoom(map.getId());
                long stay = fm ? FM_STAY_MS : SHOP_STAY_MS;
                r.errandEnd = now + stay / 2 + (long) (Bot.rng().nextDouble() * stay);
                if (fm) {
                    r.trip = new BotBrowse(r, c, Bot.rng());
                    r.tripAt = now;
                    return true;
                }
            }
            if (now < r.errandEnd) {
                return town(b, r, c, map, pos, now);
            }
            trip(b, r.errandHome);
        }
        r.errandMap = -1;
        return false;
    }

    static void trip(Bot b, int dest) {
        if (b.solo.off) {
            b.travel.to(dest);
        } else {
            b.solo.toTown(dest);
        }
    }

    /** The map of a trip out of this town, or 0: a shop building, or the Free Market (BotTravel finds the way); he takes one now and then, some often, some rarely. */
    private static int errandFor(BotWorld.Res r, Character c, Random rnd) {
        MapleMap map = c.getMap();
        if (r.errandMap < 0 && r.stall == null && BotSet.due(c)) {
            return BotMiniGame.TABLE_MAP;
        }
        if (r.errandMap >= 0 || r.stall != null || rnd.nextInt(100) >= (BotMerchant.is(r.charId) ? MERCHANT_ERRAND_PCT : ERRAND_MIN_PCT + Math.floorMod(r.charId * 31L, ERRAND_SPAN_PCT))) {
            return 0;
        }
        if (map.getId() == MapId.FM_ENTRANCE) {
            return BotBrowse.busyRoom(rnd, c.getClient().getChannel());
        }
        List<Integer> in = BotTown.buildings(map.getId());
        if (in.isEmpty() || rnd.nextInt(3) == 0) {
            return MapId.FM_ENTRANCE;
        }
        return in.isEmpty() ? 0 : in.get(rnd.nextInt(in.size()));
    }

    private static BotTown.Spot spread(Character c, Random rnd) {
        MapleMap map = c.getMap();
        BotNav nav = BotNav.of(map);
        if (nav == null) {
            return null;
        }
        int from = nav.platformAt(c.getPosition());
        Set<Integer> reach = from < 0 ? null : new HashSet<>(nav.bfs(from).keySet());
        if (reach != null) {
            reach.add(from);
        }
        return BotTown.spread(nav, BotTown.spots(map.getId()), rnd, p -> free(map, c, p), id -> id >= 0 && (reach == null || reach.contains(id)));
    }

    /** No other player stands at p or is walking there. */
    private static boolean free(MapleMap map, Character self, Point p) {
        long now = BotClock.now();
        for (Character o : map.getAllPlayers()) {
            BotWorld.Res or = o == self ? null : BotWorld.RES.get(o.getId());
            Point at = or != null && or.walkTo != null && or.townAt > now - BotWorld.TICK_MS ? or.walkTo : o.getPosition();
            if (o != self && at.distance(p) < TOWN_GAP_PX) {
                return false;
            }
        }
        return true;
    }

    private static boolean seatTaken(MapleMap map, Character self, List<BotTown.Spot> favs) {
        for (Character o : map.getAllPlayers()) {
            if (o != self && o.getChair() >= 0) {
                for (BotTown.Spot s : favs) {
                    if (s.kind() == BotTown.Kind.SEAT && s.seat() == o.getChair()) {
                        return true;
                    }
                }
            }
        }
        return false;
    }
}
