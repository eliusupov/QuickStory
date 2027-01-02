package server.bot.fight;

import client.Character;
import client.inventory.manipulator.InventoryManipulator;
import constants.id.ItemId;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotEvents;
import server.bot.BotHooks;
import server.bot.move.BotNav;
import server.bot.party.BotKpq;
import server.bot.shop.BotSupply;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObjectType;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.List;

/** Which drop he takes and when, and picking it up. */
public final class BotLoot {
    static final int PICK_MS = 1500;
    static final int LOOT_HOP_PX = 300;
    static final long LOOT_SWEEP_MS = 15_000; // behaviour: after the last swing he still collects for this long
    static final long LOOT_LATE_MS = 5300; // behaviour: a drop this old is taken before the next mob, on any ledge in hop
    private static final int LOOT_MODE_MS = 800;

    private final Bot b;
    int lootId;
    boolean lootMode;
    private long lootModeAt;
    private long lyingSince; // drops he may take have lain here since, 0 for none
    private boolean round;

    public BotLoot(Bot b) {
        this.b = b;
    }

    /** Picks the drop up and books it: mesos, items, rare finds, ks and a full bag; a refused drop is left alone for a while. */
    void pickUp(MapItem loot, int id, long now) {
                b.bot.pickupItem(loot);
                if (loot.isPickedUp()) {
                    if (loot.getOwnerId() > 0 && loot.getOwnerId() != b.bot.getId() && !b.bot.isPartyMember(loot.getOwnerId())
                            && b.bot.getMap().getCharacterById(loot.getOwnerId()) instanceof Character o && !(o.getClient() instanceof BotClient)) {
                        BotEvents.emit(b.bot, BotEvents.Kind.KS, loot.getItemId(), loot.getOwnerId(), 0, 0);
                    }
                    if (loot.getMeso() > 0) {
                        b.stats.mesos += loot.getMeso();
                    } else {
                        b.stats.items++;
                        b.stats.loot += server.bot.life.BotMapMarket.price(loot.getItemId()) * Math.max(1, loot.getItem() == null ? 1 : loot.getItem().getQuantity());
                        if (loot.getItemId() / 1_000_000 == 1) {
                            BotEvents.emit(b.bot, BotEvents.Kind.LOOT_RARE, loot.getItemId(), 1, 0, 0);
                        }
                    }
                }
                if (!loot.isPickedUp() && loot.getMeso() == 0 && !b.bot.canHold(loot.getItemId()) && now - b.outAt > 60_000) {
                    b.outAt = now;
                    BotEvents.emit(b.bot, BotEvents.Kind.OUT, 3, 0, 0, 0);
                }
                if (!loot.isPickedUp()) { // refused (just dropped, not his): the mobs and the other piles first
                    b.target.ignored.put(id, now + 3000);
                }
    }

    /** The client's pick-up box (v84 CDropPool::TryPickUpDrop): 25 px either side, 50 above to 10 below his feet; a drop is his to take only PICK_MS after it fell. */
    static boolean inPickupRange(Point pos, Point at, MapItem loot) {
        return Math.abs(at.x - pos.x) <= 25 && at.y >= pos.y - 50 && at.y <= pos.y + 10 && loot.age() >= PICK_MS;
    }

    /** Loot or mob: a change of mind sticks for LOOT_MODE_MS, so a mob crossing the line does not turn him back and forth. */
    boolean lootMode(long now, boolean want) {
        if (want != lootMode && (now - lootModeAt >= LOOT_MODE_MS || now < lootModeAt)) {
            lootMode = want;
            lootModeAt = now;
        }
        return lootMode;
    }

    /** Fight a while, then loot it all, then fight again: once drops have lain LOOT_LATE_MS he finishes his mob and takes every one before the next mob. */
    boolean round(MapItem loot, long now, boolean halfKilled) {
        if (loot == null) {
            lyingSince = 0;
            round = false;
        } else if (lyingSince == 0) {
            lyingSince = now;
        } else if (!round) {
            round = now - lyingSince >= LOOT_LATE_MS && !halfKilled;
        }
        return round;
    }

    boolean inRound() {
        return round;
    }

    /** Mobs first: loot waits while a mob is near, unless it lies on the way to that mob (a player loots in passing and when clear). A pile he already walks to is dropped only once a mob is really close (no flicker at the line). */
    static boolean lootFirst(BotStyle st, Point pos, Monster mob, Point loot, boolean walking) {
        if (mob == null) {
            return true;
        }
        int mx = mob.getPosition().x;
        return Math.abs(mx - pos.x) > (walking ? st.lootDropsPx() : st.lootWaitsPx()) || loot.x >= Math.min(pos.x, mx) && loot.x <= Math.max(pos.x, mx);
    }

    /** Another bot's drop that is free for all and whose owner is not within a screen of it, or any drop whose owner left the map. A real player's drops are his while he is on the map. */
    static boolean human(MapleMap map, int id) {
        Character c = map.getCharacterById(id);
        return c != null && !(c.getClient() instanceof BotClient);
    }

    /** A pass (or any item but a coupon handed to a teammate) a bot dropped is for the players: no bot or pet takes it back, in an event too. */
    public static boolean droppedByBot(MapItem it) {
        return it.isPlayerDrop() && it.getItemId() != BotKpq.COUPON && it.getDropper() instanceof Character d && d.getClient() instanceof BotClient;
    }

    /** A real player's drop, whoever it is booked to: his, one he dropped, or a party drop of a party with a real player on the map. A bot's own drops are never his. */
    public static boolean belongsToPlayer(MapleMap map, Character bot, MapItem it) {
        return belongsToPlayer(map, bot, it, null, -1);
    }

    private static boolean belongsToPlayer(MapleMap map, Character bot, MapItem it, BotItemSnap snap, int i) {
        if (server.bot.party.BotOpq.fuse(it.getItemId())) {
            return true;
        }
        if ((it.getItemId() == BotKpq.PASS || it.getItemId() == server.bot.party.BotHpq.CAKE || it.getItemId() == server.bot.party.BotLpq.PASS || it.getItemId() == server.bot.party.BotLpq.KEY || server.bot.party.BotOpq.handed(it.getItemId())) && bot.getEventInstance() != null && bot.getEventInstance().isEventLeader(bot)) { // the passes are the leader's to hand in, a bot leader's too (BotKpqLead)
            return false;
        }
        if (droppedByBot(it)) {
            return true;
        }
        if (it.getItemId() == BotKpq.COUPON && map != null && bot.getEventInstance() != null && !it.isPlayerDrop()) { // owner: a player's own kill is his coupon until he has his pass
            Character killer = map.getCharacterById(it.getOwnerId());
            if (killer != null && !(killer.getClient() instanceof BotClient) && killer.getEventInstance() == bot.getEventInstance()
                    && !bot.getEventInstance().isEventLeader(killer) && killer.getItemQuantity(BotKpq.PASS, false) == 0) {
                return true;
            }
        }
        if (bot.getEventInstance() != null && (it.getItemId() == BotKpq.COUPON || it.getItemId() == BotKpq.PASS || server.bot.party.BotHpq.pqItem(it.getItemId()) || server.bot.party.BotLpq.pqItem(it.getItemId()) || server.bot.party.BotOpq.pqItem(it.getItemId()) || it.getQuest() > 0)) { // a PQ item is the party's, not one player's
            return false;
        }
        if (map != null && bot.getEventInstance() == null && bot.getParty() != null && it.getDropper() instanceof Monster m && m.isBoss() // owner: a boss killed in a party with a real player drops for the player
                && map.getCharacters().stream().anyMatch(c -> !(c.getClient() instanceof BotClient) && bot.isPartyMember(c))) {
            return true;
        }
        if (map == null || it.getOwnerId() == bot.getId()) {
            return false;
        }
        if (snap != null ? snap.humanOwner(i) : human(map, it.getOwnerId())) {
            return true;
        }
        Character owner = map.getCharacterById(it.getOwnerId());
        int party = owner != null ? owner.getPartyId() : it.getPartyOwnerId();
        return party > 0 && map.getCharacters().stream().anyMatch(c -> c.getPartyId() == party && !(c.getClient() instanceof BotClient));
    }

    static boolean abandoned(MapleMap map, MapItem it) {
        return abandoned(map, it, null, -1);
    }

    private static boolean abandoned(MapleMap map, MapItem it, BotItemSnap snap, int i) {
        if (snap != null ? snap.humanOwner(i) : human(map, it.getOwnerId())) {
            return false;
        }
        Character owner = map.getCharacterById(it.getOwnerId());
        return it.isFFADrop() && (owner == null || owner.getPosition().distance(it.getPosition()) > BotHooks.SCREEN_W);
    }

    /** Equips, scrolls, throwing stars and NX cards. */
    static boolean prized(MapItem it) {
        int t = it.getItemId() / 10_000;
        return it.getMeso() == 0 && (t / 100 == 1 || t == 204 || t == 207 || ItemId.isNxCard(it.getItemId()));
    }

    /** A prized drop within a screen that he would take now: a trip that can wait waits for it. */
    public boolean prizeNear(MapleMap map, Point pos) {
        if (BotNav.of(map) == null) {
            return false;
        }
        MapItem it = nearestLoot(map, pos, false);
        if (it != null) {
            return prized(it);
        }
        return map.getMapObjectsInRange(pos, BotHooks.SCREEN_W * BotHooks.SCREEN_W / 4.0, List.of(MapObjectType.ITEM)).stream() // a drop still too young to take
                .anyMatch(o -> o instanceof MapItem m && prized(m) && !m.isPickedUp() && m.age() < PICK_MS / 2);
    }

    public boolean hasLoot(MapleMap map, Point pos) {
        return nearestLoot(map, pos, false) != null;
    }

    MapItem nearestLoot(MapleMap map, Point pos, boolean hop) {
        BotItemSnap snap = BotItemSnap.of(map);
        if (snap.items.isEmpty()) {
            return null;
        }
        MapItem best = null;
        int bestCost = Integer.MAX_VALUE;
        BotNav nav = BotNav.of(map);
        int here = nav == null ? -1 : nav.platformAt(pos);
        long now = BotClock.now();
        for (int i = 0; i < snap.items.size(); i++) { // the geometry and cost first: the checks after it are pure, so a drop that cannot win never pays for them
            MapItem it = snap.items.get(i);
            if (it.isPickedUp() || it.age() < PICK_MS / 2 || !b.target.ignored.isEmpty() && b.target.ignored.getOrDefault(it.getObjectId(), 0L) > now) {
                continue;
            }
            int ix = it.posX(), iy = it.posY();
            int dx = Math.abs(ix - pos.x), dy = Math.abs(iy - pos.y);
            boolean same = nav == null ? dx + dy <= LOOT_HOP_PX : nav.platformAt(ix, iy) == here; // a swim map has no platforms: what lies near is as good as on his own
            boolean prize = prized(it);
            int cost = (same ? dx : dx + dy + 150) - (prize ? 100_000 : 0); // a drop on the next ledge is worth a hop, not a trek
            if (cost >= bestCost) {
                continue;
            }
            if (same || (nav != null && prize ? dx <= BotHooks.SCREEN_W / 2 && dy <= BotHooks.SCREEN_H / 2 && nav.bfs(here).containsKey(nav.platformAt(ix, iy)) : (hop || it.age() >= LOOT_LATE_MS) && dx + dy <= LOOT_HOP_PX)) { // the next ledge once nothing is left to fight on this one
                if (it.canBePickedBy(b.bot) && !belongsToPlayer(map, b.bot, it, snap, i)
                        && b.bot.needQuestItem(it.getQuest(), it.getItemId()) // a quest drop he does not need is hidden from him: the pick-up refuses it
                        && (it.getOwnerId() <= 0 || it.getOwnerId() == b.bot.getId() || b.bot.isPartyMember(it.getOwnerId()) || abandoned(map, it, snap, i))
                        && (it.getMeso() > 0 || ItemId.isNxCard(it.getItemId()) || InventoryManipulator.checkSpace(b.bot.getClient(), it.getItemId(), it.getItem().getQuantity(), "") && !BotSupply.junk(b.bot, it.getItem()))) {
                    best = it;
                    bestCost = cost;
                }
            }
        }
        return best;
    }
}
