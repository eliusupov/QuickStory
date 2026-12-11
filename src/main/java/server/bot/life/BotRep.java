package server.bot.life;

import client.Character;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotUptime;
import server.bot.BotRoster;
import server.bot.brain.BotMemory;
import server.bot.brain.BotRelation;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/** A real player's deeds spread from bot to bot (I6): a few bots hear of each deed, the story fades with time, and a stranger who heard may say so, rarely. Scripted. */
public final class BotRep {
    // behaviour, not game data
    static final int SPREAD = 4, SAY_PCT = 8;
    static final long HALF_LIFE_MS = 7 * 86_400_000L, SAY_GAP_MS = 6 * 3_600_000L;
    static final double MIN_WEIGHT = 0.3;

    /** What was heard: the deed, when. */
    record Heard(BotRelation.Event deed, long at) {
        double weight(long now) {
            return Math.pow(0.5, Math.max(0, now - at) / (double) HALF_LIFE_MS);
        }
    }

    static volatile Remember remember = BotMemory::add;

    interface Remember {
        void add(int botId, int playerId, BotMemory.Kind kind, String text, int importance);
    }

    private static final Map<Long, List<Heard>> HEARD = new ConcurrentHashMap<>();
    private static final Map<Long, Long> SAID = new ConcurrentHashMap<>();

    private BotRep() {
    }

    static void clear() {
        HEARD.clear();
        SAID.clear();
    }

    static boolean bad(BotRelation.Event e) {
        return e == BotRelation.Event.LOWBALL || e == BotRelation.Event.KS || e == BotRelation.Event.SCAM;
    }

    static String story(BotRelation.Event e) {
        return switch (e) {
            case FAIR_DEAL -> "he does fair deals";
            case GIFT -> "he gave a bot a gift";
            case HELPED_HIM, HELPED_ME -> "he helped a bot out";
            case LOWBALL -> "he lowballs";
            case KS -> "he steals kills";
            case SCAM -> "he tried to scam a bot";
        };
    }

    /** Bots that hear of a deed: those near the witness first, then others online, SPREAD in all, never the one it happened to. */
    static List<Integer> audience(int from, List<Integer> sameMap, List<Integer> online, Random r) {
        List<Integer> out = new ArrayList<>();
        for (List<Integer> pool : List.of(sameMap, online)) {
            List<Integer> p = new ArrayList<>(pool);
            java.util.Collections.shuffle(p, r);
            for (int id : p) {
                if (out.size() < SPREAD && id != from && !out.contains(id)) {
                    out.add(id);
                }
            }
        }
        return out;
    }

    /** `botId` just noted a deed of `player` (BotRelation.note): others hear of it. */
    public static void spread(int botId, Character player, BotRelation.Event e) {
        if (player == null || player.getClient() instanceof BotClient) {
            return;
        }
        List<Integer> same = new ArrayList<>(), online = new ArrayList<>();
        Bot src = BotRoster.BOTS.get(botId);
        for (Bot b : BotRoster.bots()) {
            Character c = b.bot();
            if (c != null) {
                (src != null && src.bot() != null && c.getMap() == src.bot().getMap() ? same : online).add(c.getId());
            }
        }
        spread(botId, player.getId(), e, same, online, BotUptime.now(), Bot.rng());
    }

    static void spread(int botId, int playerId, BotRelation.Event e, List<Integer> same, List<Integer> online, long now, Random r) {
        for (int id : audience(botId, same, online, r)) {
            HEARD.computeIfAbsent(BotSocialLife.key(id, playerId), k -> new java.util.concurrent.CopyOnWriteArrayList<>()).add(new Heard(e, now));
            remember.add(id, playerId, BotMemory.Kind.FACT, "heard: " + story(e), 3);
        }
    }

    /** The deed he is best known for to this bot (the heaviest by weight now, bad deeds counting double), or null when nothing is left. */
    static BotRelation.Event reputation(int botId, int playerId, long now) {
        List<Heard> hs = HEARD.get(BotSocialLife.key(botId, playerId));
        if (hs == null) {
            return null;
        }
        return hs.stream().filter(h -> h.weight(now) >= MIN_WEIGHT)
                .max(Comparator.comparingDouble(h -> h.weight(now) * (bad(h.deed()) ? 2 : 1))).map(Heard::deed).orElse(null);
    }

    /** After a restart the in-RAM story is gone; the persisted "heard:" memory brings back the heaviest deed (its age is not known, so it counts as it was told). */
    static BotRelation.Event fromMemory(List<String> memories) {
        BotRelation.Event best = null;
        for (String m : memories) {
            for (BotRelation.Event e : BotRelation.Event.values()) {
                if (m.equals("FACT:heard: " + story(e)) && (best == null || bad(e) && !bad(best))) {
                    best = e;
                }
            }
        }
        return best;
    }

    static final Map<BotRelation.Event, String[]> LINES = Map.of(
            BotRelation.Event.FAIR_DEAL, new String[]{"ur that guy who does fair deals right?", "heard u r good to trade with"},
            BotRelation.Event.GIFT, new String[]{"ur that guy who gives stuff away right?", "heard u r generous"},
            BotRelation.Event.HELPED_HIM, new String[]{"ur that guy who helps ppl right?", "heard u help out newbies"},
            BotRelation.Event.HELPED_ME, new String[]{"ur that guy who helps ppl right?", "heard u help out newbies"},
            BotRelation.Event.LOWBALL, new String[]{"ur that lowballer.. heard about u", "heard u lowball ppl"},
            BotRelation.Event.KS, new String[]{"ur the guy who ks's ppl right?", "heard u steal kills.."},
            BotRelation.Event.SCAM, new String[]{"ur that guy who tried to scam.. not trading w u", "heard u scam ppl"});

    /** A stranger on his screen who heard of him: once in a while, once per pair per SAY_GAP. */
    static void stranger(BotSocialLife.Who p, List<BotSocialLife.Who> screen, BotSocialLife.Env env, Random r, long now, List<BotSocialLife.Act> out) {
        if (r.nextInt(100) >= SAY_PCT) {
            return;
        }
        for (BotSocialLife.Who w : screen) {
            long k = BotSocialLife.key(w.id(), p.id());
            Long last = SAID.get(k);
            if (!w.free() || env.rel(w.id(), p.id()).known() || last != null && now - last < SAY_GAP_MS) {
                continue;
            }
            BotRelation.Event e = HEARD.containsKey(k) ? reputation(w.id(), p.id(), now) : fromMemory(env.memories(w.id(), p.id()));
            if (e != null) {
                SAID.put(k, now);
                out.add(new BotSocialLife.Act(w.id(), p.id(), false, BotSocialLife.pick(LINES.get(e), r), "heard of him"));
                return;
            }
        }
    }
}
