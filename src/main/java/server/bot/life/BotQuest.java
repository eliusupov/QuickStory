package server.bot.life;

import client.Character;
import client.QuestStatus.Status;
import client.inventory.InventoryType;
import client.inventory.Item;
import net.server.channel.handlers.QuestActionHandler;
import net.server.channel.handlers.ReactorHitHandler;
import net.server.channel.handlers.UseItemHandler;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import scripting.quest.QuestScriptManager;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.bot.fight.BotAttack;
import server.bot.fight.BotFight;
import server.bot.fight.BotTiming;
import server.bot.move.BotNav;
import server.life.NPC;
import server.maps.MapleMap;
import server.maps.Portal;
import server.maps.Reactor;
import server.quest.Quest;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The Maple Island tutorial quests (BotQuestChain) as a player plays them: walk to the NPC, accept through the real QUEST_ACTION handler (a scripted quest
 * through its conversation), do what the quest asks (kill, collect, break boxes, or enter the Adventurer Training Center) where it is, walk back and
 * complete. One current step per bot; he plans the next only when a step ends. While quests are left he does not take Shanks' boat (BotTravel.sails),
 * except to turn in the last one to Olaf; between steps he trains as BotSolo picks.
 */
public final class BotQuest {
    private enum Do { TURN, HUNT, START } // in the order a plan prefers them: finish what is done, then what is under way, then something new

    // Behaviour constants, not game formulas:
    private static final Set<Integer> NO_HUNT = Set.of(1037); // owner: Sam's snails held everyone up; he hands it in without the kills (Maria, Lucas and Mai need it done)
    static final long PLAN_MS = 60_000; // an idle bot looks again for a quest this often (and at every level)
    static final long WALK_MS = 300_000, HUNT_MS = 900_000; // a step not done by then is given up for this session
    static final long LOOT_MS = 10_000; // after a box breaks he collects for this long (BotLoot's sweep)
    static final long CHECK_MS = 2_000; // how often a hunt asks the quest whether it is done
    static final long TALK_GAP_MS = 2_000; // BotKpq's gap between clicks on an NPC
    private static final int TALK_NEAR_X = 650, TALK_NEAR_Y = 380, TALK_STOP_X = 60; // owner: he clicks an NPC once it is on an HD client's screen (1366x768); the server takes 1200 x 800
    static final int TALK_FAR_Y = 360; // the farthest above an NPC the recorded v84 client clicked one on Maple Island (logs/client-truth.log, quest 1031 in 10000)
    private static final int TRIES = 3;
    private static final int PORTAL_STOP = 20;
    private static final QuestActionHandler HANDLER = new QuestActionHandler();
    private static final ReactorHitHandler REACTOR = new ReactorHitHandler();
    private static final UseItemHandler USE_ITEM = new UseItemHandler();

    private final Bot b;
    private BotQuestChain.Entry cur;
    private Do doing;
    private boolean left = true, talking;
    private int planLevel = -1, myDest = -1, huntIdx = -1, huntTo = -1, tries, boxOid = -1;
    private long planAt, stepAt, talkAt, checkAt, lootUntil;
    private final Set<Integer> skip = new HashSet<>();

    public BotQuest(Bot b) {
        this.b = b;
    }

    public static void warm() {
        BotQuestChain.get();
    }

    /** Quests are left for him to do on the island: Shanks' boat waits (BotTravel.sails). */
    public static boolean holds(Character c) {
        Bot o = BotRoster.BOTS.get(c.getId());
        return o != null && o.quest.holds();
    }

    boolean holds() {
        return left && active(b.bot) && !leaving();
    }

    /** His step is the trip to Olaf. */
    private boolean leaving() {
        return cur != null && doing == Do.TURN && !BotQuestChain.island(cur.endMaps().get(0));
    }

    /** A step is his (BotSolo leaves his map and trips alone). */
    public boolean owns() {
        return cur != null;
    }

    private boolean active(Character c) {
        return BotQuestChain.island(c.getMapId()) && b.leader() == null && !b.stay && b.farmSpot == null;
    }

    /** True while he walks to or talks with a quest NPC (or works a box or the training portal); false when the rest of his tick (fighting, a trip, training) goes on. */
    public boolean tick(MapleMap map, Point pos, long now) {
        Character c = b.bot;
        boolean home = BotQuestChain.island(map.getId());
        if (!home && (cur == null || doing != Do.TURN || !cur.endMaps().contains(map.getId())) || home && !active(c) || b.leader() != null || b.stay) {
            cur = null;
            talking = false;
            return false;
        }
        if (b.rest.resting() && !talking) {
            drop();
            return false;
        }
        if (cur == null) {
            if (c.getLevel() == planLevel && now < planAt) {
                return false;
            }
            plan(c, now);
            if (cur == null) {
                return false;
            }
        }
        return step(c, map, pos, now);
    }

    private void drop() {
        if (myDest >= 0 && b.travel.active() && b.travel.dest() == myDest) {
            b.travel.cancel();
        }
        myDest = -1;
    }

    private void plan(Character c, long now) {
        planLevel = c.getLevel();
        planAt = now + PLAN_MS;
        cur = null;
        talking = false;
        boolean later = false;
        List<Integer> reach = List.copyOf(BotTravelMap.reach(c.getMapId(), false, false).keySet());
        boolean sails = BotTravel.boat(c.getLevel(), c.getMeso());
        for (BotQuestChain.Entry e : BotQuestChain.get().entries()) {
            if (skip.contains(e.id())) {
                continue;
            }
            Quest q = Quest.getInstance(e.id());
            Status st = c.getQuest(q).getStatus();
            Do d = st == Status.STARTED ? NO_HUNT.contains(e.id()) || q.canComplete(c, e.endNpc()) ? Do.TURN : e.needsQuests() ? null : Do.HUNT
                    : st == Status.NOT_STARTED && q.canStart(c, e.startNpc()) ? Do.START : null;
            if (d == null || cur != null && d.ordinal() >= doing.ordinal()) {
                continue;
            }
            boolean off = !BotQuestChain.island(e.endMaps().get(0)); // ends in the harbour: the boat has to take him
            if (off && !sails) {
                later = true; // he trains for the fare and the level first
                continue;
            }
            int idx = d == Do.TURN ? -1 : unmet(c, e);
            if (idx >= 0) {
                if (hunt(e, reach, idx, c.getId()) < 0) {
                    later = true; // no way to its map from here
                    continue;
                }
            }
            cur = e;
            doing = d;
        }
        left = cur != null || later;
        if (cur != null) {
            stepAt = now;
            tries = 0;
            huntIdx = -1;
            huntTo = -1;
            boxOid = -1;
            checkAt = 0;
        }
    }

    /** The index of the first objective of `e` not met yet (mobs first, then items), -1 when all are. */
    /** The mobs his hunt step still needs killed; empty when he hunts none. His fight goes after these first. */
    public Set<Integer> wants() {
        BotQuestChain.Entry e = cur;
        Character c = b.bot;
        if (e == null || doing != Do.HUNT || c == null) {
            return Set.of();
        }
        Set<Integer> out = new HashSet<>();
        for (BotQuestChain.Obj o : e.mobs()) {
            String p = c.getQuest(e.id()).getProgress(o.id());
            if ((p.isEmpty() ? 0 : Integer.parseInt(p)) < o.count()) {
                out.add(o.id());
            }
        }
        return out;
    }

    private static int unmet(Character c, BotQuestChain.Entry e) {
        int i = 0;
        for (BotQuestChain.Obj o : e.mobs()) {
            String p = c.getQuest(e.id()).getProgress(o.id());
            if ((p.isEmpty() ? 0 : Integer.parseInt(p)) < o.count()) {
                return i;
            }
            i++;
        }
        for (BotQuestChain.Obj o : e.items()) {
            if (c.getItemQuantity(o.id(), false) < o.count()) {
                return i;
            }
            i++;
        }
        return -1;
    }

    /** The maps where objective `idx` can be done: where its mob lives, or a mob drops its item, or else the boxes that drop it. */
    private static List<Integer> hunters(BotQuestChain.Entry e, int idx) {
        BotQuestChain.Chain ch = BotQuestChain.get();
        if (idx < e.mobs().size()) {
            return ch.mobMaps().get(e.mobs().get(idx).id());
        }
        int item = e.items().get(idx - e.mobs().size()).id();
        return ch.itemMaps().containsKey(item) ? ch.itemMaps().get(item) : ch.boxes().get(item).stream().map(BotQuestChain.Box::map).distinct().toList();
    }

    private static boolean boxed(BotQuestChain.Entry e, int idx) {
        return idx >= e.mobs().size() && !BotQuestChain.get().itemMaps().containsKey(e.items().get(idx - e.mobs().size()).id());
    }

    /** The map to work objective `idx` on: one in `reach` (a training map counts as its entrance), spread by `seed` so a crowd uses them all; -1 when there is none. */
    private static int hunt(BotQuestChain.Entry e, List<Integer> reach, int idx, int seed) {
        List<Integer> ok = new ArrayList<>();
        BotQuestChain.Chain ch = BotQuestChain.get();
        for (int m : hunters(e, idx)) {
            BotQuestChain.Training t = ch.training().get(m);
            if (reach.contains(t == null ? m : t.from())) { // owner: an island quest is done whatever its mobs hit for
                ok.add(m);
            }
        }
        return ok.isEmpty() ? -1 : ok.get(Math.floorMod(seed, ok.size()));
    }

    private boolean step(Character c, MapleMap map, Point pos, long now) {
        BotTravel t = b.travel;
        if (t.active() && t.dest() != myDest) {
            return false; // somebody's order, or BotSolo's own trip
        }
        if (now - stepAt > (doing == Do.HUNT ? HUNT_MS : WALK_MS)) {
            giveUp();
            return false;
        }
        if (talking) {
            return converse(c, now);
        }
        if (doing == Do.HUNT) {
            int h = hunting(c, map, pos, now);
            if (h != 0) {
                return h > 0;
            }
        }
        int npc = doing == Do.START ? cur.startNpc() : cur.endNpc();
        List<Integer> maps = doing == Do.START ? cur.startMaps() : cur.endMaps();
        if (!maps.contains(map.getId())) {
            go(maps.get(0));
            return false;
        }
        NPC n = BotTravel.npc(c, npc);
        if (n == null) {
            giveUp();
            return false;
        }
        Point at = n.getPosition();
        Point to = standAt(map, pos, at);
        if (Math.abs(pos.x - at.x) > TALK_NEAR_X || Math.abs(pos.y - at.y) > (to == at ? TALK_NEAR_Y : TALK_FAR_Y)) {
            if (!b.move.inMotion() && !b.move.go(map, pos, to, TALK_STOP_X) && (b.move.noWay || Math.abs(pos.x - to.x) <= TALK_STOP_X)) {
                giveUp(); // no way there, or as near as the floor goes and still too far
                return false;
            }
            return true;
        }
        if (now >= talkAt) {
            talkAt = now + TALK_GAP_MS;
            if (doing == Do.TURN && !recovered(c)) {
                return true; // the end script wants his HP back: he eats what the quest gave him and waits
            }
            if (++tries > TRIES) {
                giveUp();
                return false;
            }
            if (doing == Do.TURN && NO_HUNT.contains(cur.id())) {
                Quest.getInstance(cur.id()).forceComplete(c, npc);
                finished(c);
                return true;
            }
            boolean script = doing == Do.START ? cur.scriptStart() : cur.scriptEnd();
            int action = doing == Do.START ? script ? 4 : 1 : script ? 5 : 2;
            HANDLER.handlePacket(BotPackets.in(BotActs.questAction(action, cur.id(), npc, pos)), c.getClient());
            if (script && c.getClient().getQM() != null) {
                talking = true;
            } else {
                finished(c);
            }
        }
        return true;
    }

    /** One Next / Yes of the open quest conversation per click gap, until the script ends. */
    private boolean converse(Character c, long now) {
        if (c.getClient().getQM() == null) {
            talking = false;
            finished(c);
            return true;
        }
        if (now >= talkAt) {
            talkAt = now + TALK_GAP_MS;
            if (doing == Do.START) {
                QuestScriptManager.getInstance().start(c.getClient(), (byte) 1, (byte) 0, 0);
            } else {
                QuestScriptManager.getInstance().end(c.getClient(), (byte) 1, (byte) 0, 0);
            }
        }
        return true;
    }

    private void finished(Character c) {
        Status st = c.getQuest(cur.id()).getStatus();
        if (doing == Do.START ? st == Status.STARTED : st == Status.COMPLETED) {
            cur = null;
            planAt = 0;
        }
    }

    /** True when the end script will take him; else eats one of the quest's items (a USE_ITEM click) and says no. */
    private boolean recovered(Character c) {
        if (cur.hpMin() <= 0 || c.getHp() >= cur.hpMin()) {
            return true;
        }
        for (int id : cur.eat()) {
            Item it = c.getInventory(InventoryType.USE).findById(id);
            if (it != null) {
                OutPacket o = new ByteBufOutPacket();
                o.writeInt(0);
                o.writeShort(it.getPosition());
                o.writeInt(id);
                USE_ITEM.handlePacket(BotPackets.in(o), c.getClient());
                break;
            }
        }
        return false;
    }

    /** `at` when its floor is one he can walk to, else the nearest ground he can: Sera and Nina stand on ledges with no way up, and the v84 client talks to them from below. */
    private Point standAt(MapleMap map, Point pos, Point at) {
        BotNav nav = BotNav.of(map);
        return nav == null || b.body == null ? at : nav.reachable(nav.platformOf(b.body.phys, pos), at);
    }

    /** 0: the quest can be turned in (the step becomes the walk to its NPC); 1: he acts this tick; -1: he works toward it and the rest of his tick (the fight, the trip) goes on. */
    private int hunting(Character c, MapleMap map, Point pos, long now) {
        if (now >= checkAt) {
            checkAt = now + CHECK_MS;
            int idx = unmet(c, cur);
            if (idx < 0 && Quest.getInstance(cur.id()).canComplete(c, cur.endNpc())) {
                doing = Do.TURN;
                stepAt = now;
                tries = 0;
                drop();
                return 0;
            }
            if (idx != huntIdx) {
                huntIdx = idx;
                huntTo = idx < 0 ? -1 : hunt(cur, List.copyOf(BotTravelMap.reach(map.getId(), false, false).keySet()), idx, c.getId());
                boxOid = -1;
            }
        }
        if (huntTo < 0) {
            giveUp();
            return -1;
        }
        BotQuestChain.Training tr = BotQuestChain.get().training().get(huntTo);
        if (map.getId() == huntTo) {
            if (b.travel.active()) {
                drop();
            }
            return boxed(cur, huntIdx) && smash(c, map, pos, now) ? 1 : -1;
        }
        if (tr == null) {
            go(huntTo);
            return -1;
        }
        if (map.getId() != tr.from()) {
            go(tr.from());
            return -1;
        }
        return enter(c, map, pos, now, tr) ? 1 : -1;
    }

    /** Walks to the training center's portal and presses up there. */
    private boolean enter(Character c, MapleMap map, Point pos, long now, BotQuestChain.Training tr) {
        Portal p = map.getPortal(tr.portal());
        if (p == null) {
            giveUp();
            return false;
        }
        Point at = p.getPosition();
        if (Math.abs(pos.x - at.x) > BotTravel.REACH_X || Math.abs(pos.y - at.y) > BotTravel.REACH_Y) {
            if (!b.move.inMotion() && !b.move.go(map, pos, at, PORTAL_STOP) && b.move.noWay) {
                giveUp();
                return false;
            }
            return true;
        }
        if (now >= talkAt) {
            talkAt = now + TALK_GAP_MS;
            if (++tries > TRIES) {
                giveUp();
                return false;
            }
            BotTravel.changeMap(c, tr.portal());
        }
        return true;
    }

    /** Swings at the nearest box (reactor) of the quest's item and sends the client's hit packet; false when there is no box to hit. */
    private boolean smash(Character c, MapleMap map, Point pos, long now) {
        Reactor r = boxOid < 0 ? null : map.getReactorByOid(boxOid);
        if (r == null || !r.isActive()) {
            if (boxOid >= 0) {
                lootUntil = now + LOOT_MS; // a box broke: its drop is on the floor
            }
            r = box(map, pos);
            boxOid = r == null ? -1 : r.getObjectId();
        }
        if ((r == null || now < lootUntil) && b.engage.lootOnTrip(map, pos, now)) {
            return true; // the drop of a box is no fight, so the engine's own loot sweep never starts
        }
        if (r == null) {
            return false;
        }
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        int[] wp = BotFight.weapon(wid);
        boolean leftSide = r.getPosition().x < pos.x;
        Rectangle swing = BotFight.box(pos, leftSide, new Point(wp[1], wp[2]), new Point(wp[3], wp[4]));
        if (!swing.intersects(BotQuestChain.frame(r.getId(), r.getPosition()))) {
            if (!b.move.inMotion()) {
                b.move.go(map, pos, r.getPosition(), PORTAL_STOP);
            }
            return true;
        }
        if (now < b.swingUntil) {
            return true;
        }
        BotAttack.family(0, wid).send(b, new BotAttack.Swing(0, null, List.of(), leftSide));
        if (b.swingUntil > now) {
            int speed = b.attackSpeed(w);
            int delay = BotTiming.move(0, wid, c.getLevel(), speed, false, Bot.rng().nextDouble()).hitMs();
            REACTOR.handlePacket(BotPackets.in(BotActs.reactorHit(r.getObjectId(), leftSide ? 3 : 2, delay)), c.getClient());
        }
        return true;
    }

    private Reactor box(MapleMap map, Point pos) {
        Reactor best = null;
        for (BotQuestChain.Box x : BotQuestChain.get().boxes().get(cur.items().get(huntIdx - cur.mobs().size()).id())) {
            for (Reactor r : map.getAllReactors()) {
                if (x.reactor() == r.getId() && r.isActive() && (best == null || r.getPosition().distance(pos) < best.getPosition().distance(pos))) {
                    best = r;
                }
            }
        }
        return best;
    }

    private void go(int to) {
        if (!b.travel.active()) {
            b.travel.to(to);
            myDest = to;
        }
    }

    private void giveUp() {
        drop();
        skip.add(cur.id());
        cur = null;
        talking = false;
        planAt = 0;
    }
}
