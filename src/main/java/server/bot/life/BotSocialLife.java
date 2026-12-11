package server.bot.life;

import client.Character;
import net.server.world.Party;
import server.TimerManager;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotUptime;
import server.bot.BotEvents;
import server.bot.BotRoster;
import server.bot.brain.BotBrain;
import server.bot.brain.BotChatter;
import server.bot.brain.BotMemory;
import server.bot.brain.BotRelation;
import server.bot.brain.BotVoice;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The social life around real players, all scripted (SOCIAL-LIFE.md): buddies who remember him (G1), crowd etiquette and kill-steal drama (G3), noobs who beg
 * him (G4), and the one entry for his chat lines (guide, begging, party room). Planning is pure (`plan`), the sweep only builds snapshots and runs the acts.
 */
public final class BotSocialLife {
    // behaviour, not game data
    static final long SWEEP_MS = 20_000, G1_PLAYER_GAP_MS = 15 * 60_000L, G1_PAIR_GAP_MS = 2 * 3_600_000L, CROWD_GAP_MS = 10 * 60_000L, ASK_PLAYER_GAP_MS = 20 * 60_000L,
            ASK_PAIR_GAP_MS = 2 * 3_600_000L, GZ_PAIR_GAP_MS = 10 * 60_000L;
    static final int G1_SWEEP_PCT = 8, CROWD_PCT = 25, ASK_PCT = 10, NOOB_LEVEL = 20, GZ_MAX = 2, MILESTONE = 10;

    /** A real player or a bot as the planner sees it. */
    record Who(int id, String name, int level, int map, int x, int y, boolean free) {
        boolean near(Who o) {
            return map == o.map && Math.abs(x - o.x) <= server.bot.BotHooks.SCREEN_W && Math.abs(y - o.y) <= server.bot.BotHooks.SCREEN_H;
        }
    }

    /** What he knows of a player: known, friend, scammer, score. */
    record Rel(boolean known, boolean friend, boolean scammer, int score) {
        static final Rel NONE = new Rel(false, false, false, 0);
    }

    /** One thing to do: a whisper, or a line on the map aimed at `to`. */
    record Act(int bot, int to, boolean whisper, String line, String why) {
    }

    /** What the planner reads from the world; the server fills it, tests stub it. */
    interface Env {
        Rel rel(int bot, int player);

        List<String> memories(int bot, int player);

        int cap(int map);

        String mapName(int map);

        long now();
    }

    /** Where a line goes; tests record it. */
    interface Talk {
        void map(Character bot, Character to, String line);

        void whisper(Character bot, Character to, String line);
    }

    static volatile Talk talk = new Talk() {
        public void map(Character bot, Character to, String line) {
            BotVoice.map(bot, to, line);
        }

        public void whisper(Character bot, Character to, String line) {
            BotVoice.whisper(bot, to, line, 0);
        }
    };

    private static final Map<Integer, Long> PLAYER_GAP = new ConcurrentHashMap<>();
    private static final Map<Long, Long> PAIR_GAP = new ConcurrentHashMap<>();
    private static final Map<Integer, Long> MAP_GAP = new ConcurrentHashMap<>();

    private BotSocialLife() {
    }

    /** Tests. */
    public static void clear() {
        PLAYER_GAP.clear();
        PAIR_GAP.clear();
        OPEN_GAP.clear();
        MAP_GAP.clear();
        BotRep.clear();
        BotCharity.clear();
        BotCircles.clear();
        BotCircleParty.clear();
    }

    static long key(int a, int b) {
        return ((long) a << 32) | (b & 0xffffffffL);
    }

    private static boolean gap(Map<Long, Long> m, long k, long now, long span) {
        Long last = m.get(k);
        return last != null && now - last < span;
    }

    /** The server's timer: starts the sweep. */
    public static void start() {
        TimerManager.getInstance().register(BotSocialLife::sweep, SWEEP_MS, SWEEP_MS);
    }

    private static final Env LIVE = new Env() {
        public Rel rel(int bot, int player) {
            BotRelation.Row r = BotRelation.get(bot, player);
            return new Rel(r.known(), r.friend(), r.scammer(), r.score());
        }

        public List<String> memories(int bot, int player) {
            return BotMemory.active(bot, player).stream().map(m -> m.kind().name() + ":" + m.text()).toList();
        }

        public int cap(int map) {
            return BotZones.capOf(map);
        }

        public String mapName(int map) {
            return BotGuide.name(map);
        }

        public long now() {
            return BotUptime.now();
        }
    };

    private static Who of(Character c, boolean free) {
        return new Who(c.getId(), c.getName(), c.getLevel(), c.getMapId(), c.getPosition().x, c.getPosition().y, free);
    }

    static boolean free(Bot b) {
        Character c = b.bot();
        return c != null && c.isAlive() && c.getEventInstance() == null && server.bot.shop.BotDeal.free(c) && !b.shopper.running() && BotHangout.advertised(c, BotClock.now()) == null;
    }

    private static boolean real(Character c) {
        return c != null && !(c.getClient() instanceof BotClient) && c.isLoggedinWorld() && c.getMap() != null;
    }

    /** Timer thread: for each real player online, plan and run. Never throws. */
    static void sweep() {
        try {
            List<Character> players = new ArrayList<>();
            List<Bot> bots = BotRoster.bots();
            for (Bot b : bots) {
                Character c = b.bot();
                if (c != null && c.getMap() != null) {
                    for (Character p : c.getMap().getAllPlayers()) {
                        if (real(p) && !players.contains(p)) {
                            players.add(p);
                        }
                    }
                }
            }
            Map<Integer, Bot> byId = new HashMap<>();
            for (Bot b : bots) {
                if (b.bot() != null) {
                    byId.put(b.bot().getId(), b);
                }
            }
            BotCircleParty.expire(BotCircleParty.LIVE_HANDS, LIVE.now());
            for (Character p : players) {
                Who pw = of(p, true);
                List<Who> near = new ArrayList<>(), known = new ArrayList<>();
                List<Bot> here = new ArrayList<>();
                for (int id : BotRelation.knownBots(p.getId())) {
                    Bot b = byId.get(id);
                    if (b != null && b.bot().getMapId() != p.getMapId() && free(b) && BotVoice.mayWhisper(b.bot(), p)) {
                        known.add(of(b.bot(), true));
                    }
                }
                for (Character c : p.getMap().getAllPlayers()) {
                    Bot b = byId.get(c.getId());
                    if (b != null) {
                        near.add(of(c, free(b)));
                        here.add(b);
                    }
                }
                run(plan(pw, near, known, LIVE, Bot.rng()), byId, p);
                opener(p, here);
                formParty(pw, near, byId, p);
                BotPartyYield.bossFirst(p, here);
            }
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(BotSocialLife.class).debug("social sweep: {}", e.toString());
        }
    }

    static final long OPEN_PLAYER_GAP_MS = 10 * 60_000L, OPEN_PAIR_GAP_MS = 60 * 60_000L;
    static final int OPEN_SWEEP_PCT = 25;
    private static final Map<Integer, Long> OPEN_GAP = new ConcurrentHashMap<>();

    /** A bot hunting on the map with a real player sometimes starts a chat with him: at most one every 10 minutes per player, one per bot and player an hour, the model writes it (BotChatter). */
    static void opener(Character p, List<Bot> here) {
        long now = LIVE.now();
        Long last = OPEN_GAP.get(p.getId());
        if (last != null && now - last < OPEN_PLAYER_GAP_MS || Bot.rng().nextInt(100) >= OPEN_SWEEP_PCT || !BotChatter.usable()) {
            return;
        }
        List<Bot> ok = new ArrayList<>();
        for (Bot b : here) {
            Character c = b.bot();
            if (c != null && c != p && c.isAlive() && !c.getMap().isTown() && b.leader() != p && free(b) && !BotRelation.get(c.getId(), p.getId()).scammer()
                    && Math.abs(c.getPosition().x - p.getPosition().x) <= server.bot.BotHooks.SCREEN_W && Math.abs(c.getPosition().y - p.getPosition().y) <= server.bot.BotHooks.SCREEN_H
                    && !gap(PAIR_GAP, key(c.getId(), p.getId()) ^ 2, now, OPEN_PAIR_GAP_MS)) {
                ok.add(b);
            }
        }
        if (ok.isEmpty()) {
            return;
        }
        Bot b = ok.get(Bot.rng().nextInt(ok.size()));
        if (Bot.rng().nextInt(100) < Math.max(15, BotPersona.of(b.bot().getId()).talk())) {
            OPEN_GAP.put(p.getId(), now);
            PAIR_GAP.put(key(b.bot().getId(), p.getId()) ^ 2, now);
            BotChatter.open(b, p);
        }
    }

    private static void formParty(Who pw, List<Who> near, Map<Integer, Bot> byId, Character p) {
        List<Act> acts = new ArrayList<>();
        BotCircleParty.form(pw, near.stream().filter(w -> w.id() != pw.id() && w.near(pw)).toList(), id -> byId.get(id).bot().getParty() != null, BotCircleParty.LIVE_HANDS, LIVE.now(), Bot.rng(), acts);
        run(acts, byId, p);
    }

    private static void run(List<Act> acts, Map<Integer, Bot> byId, Character p) {
        for (Act a : acts) {
            Bot b = byId.get(a.bot());
            if (b == null || b.bot() == null) {
                continue;
            }
            server.bot.BotTalk.how(a.why());
            if (a.whisper()) {
                talk.whisper(b.bot(), p, a.line());
            } else {
                talk.map(b.bot(), p, a.line());
            }
        }
    }

    /** Everything one sweep may do for one player: at most one G1 whisper, one crowd line, one noob ask, one circle chat, one stranger line. */
    static List<Act> plan(Who p, List<Who> near, List<Who> known, Env env, Random r) {
        long now = env.now();
        List<Act> out = new ArrayList<>();
        List<Who> screen = near.stream().filter(w -> w.id() != p.id() && w.near(p)).toList();
        g1(p, known, env, r, now, out);
        crowd(p, near, screen, env, r, now, out);
        ask(p, screen, env, r, now, out);
        BotCircles.chat(p, screen, r, now, out);
        BotRep.stranger(p, screen, env, r, now, out);
        return out;
    }

    private static void g1(Who p, List<Who> known, Env env, Random r, long now, List<Act> out) {
        Long last = PLAYER_GAP.get(p.id());
        if (known.isEmpty() || last != null && now - last < G1_PLAYER_GAP_MS || r.nextInt(100) >= G1_SWEEP_PCT) {
            return;
        }
        Who best = null;
        double bestW = 0;
        for (Who w : known) {
            Rel rel = env.rel(w.id(), p.id());
            if (!w.free() || !rel.known() || rel.scammer() || rel.score() < 0 || gap(PAIR_GAP, key(w.id(), p.id()), now, G1_PAIR_GAP_MS)) {
                continue;
            }
            double weight = (BotPersona.of(w.id()).social() + (rel.friend() ? 30 : 0) + 1) * r.nextDouble();
            if (weight > bestW) {
                best = w;
                bestW = weight;
            }
        }
        if (best == null) {
            return;
        }
        PLAYER_GAP.put(p.id(), now);
        PAIR_GAP.put(key(best.id(), p.id()), now);
        out.add(new Act(best.id(), p.id(), true, buddyLine(best, p, env.memories(best.id(), p.id()), env.mapName(best.map()), r), "buddy whisper"));
    }

    static final String[] LONG_TIME = {"%s! long time, how r u", "hey %s, where u been", "%s sup, been a while"};
    static final String[] HUNT = {"%s wanna hunt? im at %s", "yo %s, hunt w me? im at %s", "%s lets hunt, im at %s"};
    static final String[] DEAL = {"hey %s, got more stuff to sell?", "%s! any deals today?", "yo %s need anything?"};
    static final String[] LEVEL = {"%s what lvl r u now? im %d", "hey %s still grinding? im lvl %d now", "%s u lvl up yet? im %d"};

    /** The whisper from what he remembers of the player: a party together, a deal, his level, else just a hello. */
    static String buddyLine(Who bot, Who p, List<String> mem, String map, Random r) {
        boolean party = mem.stream().anyMatch(m -> m.startsWith("PARTY:")), deal = mem.stream().anyMatch(m -> m.startsWith("DEAL:")), lvl = mem.stream().anyMatch(m -> m.startsWith("LEVEL:"));
        if (party && r.nextInt(100) < 70) {
            return String.format(pick(HUNT, r), p.name(), map);
        }
        if (deal && r.nextBoolean()) {
            return String.format(pick(DEAL, r), p.name());
        }
        if (lvl && r.nextBoolean()) {
            return String.format(pick(LEVEL, r), p.name(), bot.level());
        }
        return String.format(pick(LONG_TIME, r), p.name());
    }

    static String pick(String[] pool, Random r) {
        return pool[r.nextInt(pool.length)];
    }

    static final String[] GZ = {"gz!", "gz %s!", "gratz %s", "grats!! lvl %d", "gz gz"};

    /** The player gained a level: known bots not on his screen whisper gz, two at most; every tenth level always, else 1 in 3, by sociability. */
    public static void levelUp(Character p) {
        if (!real(p)) {
            return;
        }
        try {
            Map<Integer, Bot> byId = new HashMap<>();
            for (Bot b : BotRoster.bots()) {
                if (b.bot() != null) {
                    byId.put(b.bot().getId(), b);
                }
            }
            Who pw = of(p, true);
            List<Who> known = new ArrayList<>();
            for (int id : BotRelation.knownBots(p.getId())) {
                Bot b = byId.get(id);
                if (b != null && free(b) && BotVoice.mayWhisper(b.bot(), p)) {
                    known.add(of(b.bot(), true));
                }
            }
            run(gz(pw, known, LIVE, Bot.rng()), byId, p);
        } catch (RuntimeException e) {
            org.slf4j.LoggerFactory.getLogger(BotSocialLife.class).debug("social gz: {}", e.toString());
        }
    }

    static List<Act> gz(Who p, List<Who> known, Env env, Random r) {
        long now = env.now();
        List<Act> out = new ArrayList<>();
        boolean milestone = p.level() % MILESTONE == 0;
        if (!milestone && r.nextInt(3) != 0) {
            return out;
        }
        for (Who w : known) {
            if (out.size() >= GZ_MAX) {
                break;
            }
            Rel rel = env.rel(w.id(), p.id());
            if (!rel.known() || rel.scammer() || w.near(p) || gap(PAIR_GAP, key(w.id(), p.id()) ^ 1, now, GZ_PAIR_GAP_MS)
                    || r.nextInt(100) >= Math.min(100, BotPersona.of(w.id()).social() + (rel.friend() ? 30 : 0))) {
                continue;
            }
            PAIR_GAP.put(key(w.id(), p.id()) ^ 1, now);
            out.add(new Act(w.id(), p.id(), true, gzLine(p, r), "buddy gz"));
        }
        return out;
    }

    static String gzLine(Who p, Random r) {
        String g = pick(GZ, r);
        return g.contains("%d") ? String.format(g, p.level()) : g.contains("%s") ? String.format(g, p.name()) : g;
    }

    private static final Map<BotPersona.Archetype, String[]> CC = Map.of(
            BotPersona.Archetype.GRINDER, new String[]{"cc plz", "too many ppl cc", "cc?"},
            BotPersona.Archetype.JOKER, new String[]{"this map is full lol cc", "cc plz im not sharing", "ppl everywhere, cc"},
            BotPersona.Archetype.VET, new String[]{"crowded, try another ch", "full here, cc if u can", "cc plz, no mobs left"},
            BotPersona.Archetype.CHILL, new String[]{"so crowded, cc?", "cc anyone"},
            BotPersona.Archetype.SOCIAL, new String[]{"wow crowded, cc?", "cc plz anyone"});

    private static void crowd(Who p, List<Who> near, List<Who> screen, Env env, Random r, long now, List<Act> out) {
        long bots = near.stream().filter(w -> w.id() != p.id()).count();
        Long last = MAP_GAP.get(p.map());
        if (screen.isEmpty() || bots < Math.max(2, env.cap(p.map())) || last != null && now - last < CROWD_GAP_MS || r.nextInt(100) >= CROWD_PCT) {
            return;
        }
        Who pick = null;
        for (Who w : screen) {
            String[] pool = CC.get(BotPersona.of(w.id()).type());
            if (w.free() && pool != null && (pick == null || r.nextBoolean())) {
                pick = w;
            }
        }
        if (pick != null) {
            MAP_GAP.put(p.map(), now);
            out.add(new Act(pick.id(), p.id(), false, ccLine(pick.id(), r), "crowd etiquette"));
        }
    }

    static String ccLine(int bot, Random r) {
        return pick(CC.get(BotPersona.of(bot).type()), r);
    }

    private static final String[] ASK_MESO = {"can i have 1k pls", "any spare mesos? lost all my money", "plz 5k, need pots", "pls give me some mesos"};
    private static final String[] ASK_MAP = {"where do i go at lv %d?", "hi, where should i train at lvl %d", "wat map is good for lv %d"};
    private static final String[] ASK_WAY = {"how do i get to henesys?", "how do i get to perion", "where is kerning city"};

    private static void ask(Who p, List<Who> screen, Env env, Random r, long now, List<Act> out) {
        Long last = PLAYER_GAP.get(-p.id());
        if (last != null && now - last < ASK_PLAYER_GAP_MS || r.nextInt(100) >= ASK_PCT) {
            return;
        }
        for (Who w : screen) {
            BotPersona.Persona ps = BotPersona.of(w.id());
            if (w.level() > NOOB_LEVEL || p.level() < w.level() + 10 || !w.free() || ps.talk() < 40 || env.rel(w.id(), p.id()).scammer()
                    || gap(PAIR_GAP, key(w.id(), p.id()) ^ 2, now, ASK_PAIR_GAP_MS)) {
                continue;
            }
            PLAYER_GAP.put(-p.id(), now);
            PAIR_GAP.put(key(w.id(), p.id()) ^ 2, now);
            int kind = r.nextInt(3);
            String line = kind == 0 ? pick(ASK_MESO, r) : kind == 1 ? String.format(pick(ASK_MAP, r), w.level()) : pick(ASK_WAY, r);
            out.add(new Act(w.id(), p.id(), false, line, "noob asks"));
            return;
        }
    }

    private static final String[][] KS = { // first time, again, third time and more
            {"ks", "hey i was hitting that", "dude that was mine"},
            {"ks again.. seriously?", "stop stealing my kills", "u did it again lol"},
            {"ok this is the 3rd time", "u keep ksing me, cut it out", "every time.. rude"}};
    private static final Map<BotPersona.Archetype, String[]> KS_FLAVOR = Map.of(
            BotPersona.Archetype.JOKER, new String[]{"wow thanks for my kill lol", "ty for the free ks genius", "ks king lol"},
            BotPersona.Archetype.SHY, new String[]{"um that was my mob..", "oh.. i was hitting that", "ks.. ok.."},
            BotPersona.Archetype.VET, new String[]{"mind the ks, kid", "kid, that mob was mine", "ks is rude, learn manners"},
            BotPersona.Archetype.GRINDER, new String[]{"KS. ugh", "my mob. get ur own", "dont ks me"});

    /** What a robbed bot says: his persona's drama, sharper the more often the same player did it (times >= 1). */
    public static String ksLine(int botId, int times, Random r) {
        BotPersona.Archetype t = BotPersona.of(botId).type();
        String[] flavor = KS_FLAVOR.get(t);
        int tier = Math.max(0, Math.min(2, times - 1));
        return flavor != null && r.nextInt(100) < 60 ? pick(flavor, r) : pick(KS[tier], r);
    }

    /** One bot event (BotEvents.emit): the emotional moments. */
    public static void event(Character c, BotEvents.Kind k, int a, int b, int c2, int d) {
        BotMoment.event(c, k, a, b, c2, d);
    }

    /** True = taken: the line was a direction question, a party-room ask, or a plea for mesos. */
    public static boolean heard(Character speaker, String text, BotBrain.Chat chat, List<Bot> named) {
        if (speaker == null || speaker.getClient() instanceof BotClient || chat != BotBrain.Chat.MAP && chat != BotBrain.Chat.WHISPER) {
            return false;
        }
        return BotPartyYield.heard(speaker, text, chat, named) || BotCharity.heard(speaker, text, chat, named) || BotGuide.heard(speaker, text, chat, named);
    }

    /** The bot nearest to him on his screen: the one who answers a line nobody was named in. */
    static Bot nearest(Character speaker, List<Bot> named) {
        if (!named.isEmpty()) {
            return named.get(0);
        }
        Bot best = null;
        for (Bot b : BotRoster.bots()) {
            Character c = b.bot();
            if (c != null && c != speaker && c.getMap() == speaker.getMap() && Math.abs(c.getPosition().x - speaker.getPosition().x) <= server.bot.BotHooks.SCREEN_W
                    && Math.abs(c.getPosition().y - speaker.getPosition().y) <= server.bot.BotHooks.SCREEN_H
                    && (best == null || c.getPosition().distanceSq(speaker.getPosition()) < best.bot().getPosition().distanceSq(speaker.getPosition()))) {
                best = b;
            }
        }
        return best;
    }

    /** One line on the map or in a whisper, in the chat he was asked in. */
    static void say(Character bot, Character to, BotBrain.Chat chat, String line, String how) {
        server.bot.BotTalk.how(how);
        if (chat == BotBrain.Chat.WHISPER) {
            talk.whisper(bot, to, line);
        } else {
            talk.map(bot, to, line);
        }
    }

    static boolean inParty(Character a, Character b) {
        Party p = a.getParty();
        return p != null && b.getParty() != null && p.getId() == b.getParty().getId();
    }
}
