package server.bot.life;

import client.Character;
import client.QuestStatus.Status;
import net.server.channel.handlers.QuestActionHandler;
import server.bot.Bot;
import server.bot.BotActs;
import server.bot.move.BotNav;
import server.bot.BotPackets;
import server.bot.BotRoster;
import server.life.NPC;
import server.maps.MapleMap;
import server.quest.Quest;

import java.awt.Point;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The Maple Island tutorial quests (BotQuestChain) as a player plays them: walk to the NPC, accept through the real QUEST_ACTION handler, kill what the quest
 * asks for where it spawns, walk back and complete. One current step per bot; he plans the next only when a step ends (or he levels). While quests are
 * left for his level he does not take Shanks' boat (BotTravel.sails); between steps he trains as BotSolo picks.
 */
public final class BotQuest {
    private enum Do { TURN, HUNT, START } // in the order a plan prefers them: finish what is done, then what is under way, then something new

    // Behaviour constants, not game formulas:
    static final long PLAN_MS = 60_000; // an idle bot looks again for a quest this often (and at every level)
    static final long WALK_MS = 300_000, HUNT_MS = 900_000; // a step not done by then is given up for this session
    static final long CHECK_MS = 2_000; // how often a hunt asks the quest whether it is done
    static final long TALK_GAP_MS = 2_000; // BotKpq's gap between clicks on an NPC
    private static final int TALK_NEAR_X = 100, TALK_NEAR_Y = 60, TALK_STOP_X = 60; // BotKpq's distances for clicking an NPC
    private static final int TALK_FAR_Y = 360; // the farthest above an NPC the recorded v84 client clicked one on Maple Island (logs/client-truth.log, quest 1031 in 10000)
    private static final int TRIES = 3;
    private static final QuestActionHandler HANDLER = new QuestActionHandler();

    private final Bot b;
    private BotQuestChain.Entry cur;
    private Do doing;
    private boolean left = true;
    private int planLevel = -1, myDest = -1, huntIdx = -1, huntTo = -1, tries;
    private long planAt, stepAt, talkAt, checkAt;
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
        return left && active(b.bot);
    }

    /** A step is his (BotSolo leaves his map and trips alone). */
    public boolean owns() {
        return cur != null;
    }

    private boolean active(Character c) {
        return BotQuestChain.island(c.getMapId()) && c.getLevel() < BotQuestChain.get().exit() && b.leader() == null && !b.stay && b.farmSpot == null;
    }

    /** True while he walks to or talks with a quest NPC; false when the rest of his tick (fighting, a trip, training) goes on. */
    public boolean tick(MapleMap map, Point pos, long now) {
        if (!BotQuestChain.island(map.getId())) {
            return false;
        }
        Character c = b.bot;
        if (!active(c)) {
            cur = null;
            return false;
        }
        if (b.rest.resting()) {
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
        boolean later = false;
        BotTravel.Fighter f = null;
        List<Integer> reach = List.copyOf(BotTravelMap.reach(c.getMapId(), false, false).keySet()); // nearest first; the island's walks are one way
        int bestAt = Integer.MAX_VALUE;
        for (BotQuestChain.Entry e : BotQuestChain.get().entries()) {
            if (skip.contains(e.id())) {
                continue;
            }
            Quest q = Quest.getInstance(e.id());
            Status st = c.getQuest(q).getStatus();
            Do d = st == Status.STARTED ? q.canComplete(c, e.endNpc()) ? Do.TURN : e.needsQuests() ? null : Do.HUNT
                    : st == Status.NOT_STARTED && q.canStart(c, e.startNpc()) ? Do.START : null;
            if (d == null) {
                continue;
            }
            int at = nearest(reach, d == Do.START ? e.startMaps() : e.endMaps());
            int idx = d == Do.TURN ? -1 : unmet(c, e);
            if (idx >= 0) {
                f = f == null ? BotTravel.Fighter.of(c) : f;
                int m = hunt(e, f, reach, idx);
                if (m < 0) {
                    later = later || nearest(reach, hunters(e, idx)) < Integer.MAX_VALUE; // too strong for him now: he trains first
                    continue;
                }
                at = reach.indexOf(m);
            }
            if (at == Integer.MAX_VALUE || cur != null && (d.ordinal() > doing.ordinal() || d == doing && at >= bestAt)) {
                continue;
            }
            cur = e;
            doing = d;
            bestAt = at;
        }
        left = cur != null || later;
        if (cur != null) {
            stepAt = now;
            tries = 0;
            huntIdx = -1;
            huntTo = -1;
        }
    }

    /** The place in `reach` of the first of `maps` he can walk to, MAX_VALUE for none. */
    private static int nearest(List<Integer> reach, List<Integer> maps) {
        int best = Integer.MAX_VALUE;
        for (int m : maps) {
            int i = reach.indexOf(m);
            best = i >= 0 ? Math.min(best, i) : best;
        }
        return best;
    }

    private static List<Integer> hunters(BotQuestChain.Entry e, int idx) {
        BotQuestChain.Chain ch = BotQuestChain.get();
        return idx < e.mobs().size() ? ch.mobMaps().get(e.mobs().get(idx).id()) : ch.itemMaps().get(e.items().get(idx - e.mobs().size()).id());
    }

    /** The index of the first objective of `e` not met yet (mobs first, then items), -1 when all are. */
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

    /** The map to work objective `idx` on: the nearest in `reach` whose mobs he survives and hurts; -1 when there is none. */
    private static int hunt(BotQuestChain.Entry e, BotTravel.Fighter f, List<Integer> reach, int idx) {
        int best = -1, at = Integer.MAX_VALUE;
        for (int m : hunters(e, idx)) {
            int i = reach.indexOf(m);
            if (i >= 0 && i < at && BotTravelMap.score(BotTravelMap.node(m), f, BotTravelMap::mob) > 0) {
                best = m;
                at = i;
            }
        }
        return best;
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
        if (doing == Do.HUNT && !hunting(c, map, now)) {
            return false;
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
            if (++tries > TRIES) {
                giveUp();
                return false;
            }
            HANDLER.handlePacket(BotPackets.in(BotActs.questAction(doing == Do.START ? 1 : 2, cur.id(), npc, pos)), c.getClient());
            Status st = c.getQuest(cur.id()).getStatus();
            if (doing == Do.START ? st == Status.STARTED : st == Status.COMPLETED) {
                cur = null;
                planAt = 0;
            }
        }
        return true;
    }

    /** `at` when its floor is one he can walk to, else the nearest ground he can: Sera and Nina stand on ledges with no way up, and the v84 client talks to them from below. */
    private Point standAt(MapleMap map, Point pos, Point at) {
        BotNav nav = BotNav.of(map);
        return nav == null || b.body == null ? at : nav.reachable(nav.platformOf(b.body.phys, pos), at);
    }

    /** True once the quest can be turned in (the step becomes the walk to its NPC); false while he works toward it, and the rest of his tick (the fight, the trip) goes on. */
    private boolean hunting(Character c, MapleMap map, long now) {
        if (now >= checkAt) {
            checkAt = now + CHECK_MS;
            int idx = unmet(c, cur);
            if (idx < 0 && Quest.getInstance(cur.id()).canComplete(c, cur.endNpc())) {
                doing = Do.TURN;
                stepAt = now;
                tries = 0;
                drop();
                return true;
            }
            if (idx != huntIdx) {
                huntIdx = idx;
                huntTo = idx < 0 ? -1 : hunt(cur, BotTravel.Fighter.of(c), List.copyOf(BotTravelMap.reach(map.getId(), false, false).keySet()), idx);
            }
        }
        if (huntTo < 0) {
            giveUp();
            return false;
        }
        if (map.getId() != huntTo) {
            go(huntTo);
        } else if (b.travel.active()) {
            drop();
        }
        return false;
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
        planAt = 0;
    }
}
