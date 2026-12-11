package server.bot.life;

import client.Character;
import net.server.world.Party;
import server.bot.Bot;
import server.bot.BotEvents;
import server.bot.BotRoster;
import server.bot.BotTalk;
import server.bot.life.BotSocialLife.Act;
import server.bot.life.BotSocialLife.Who;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/**
 * I5: three or four free circle mates on a real player's screen team up: the highest level leads, the rest follow him (Bot.leader reads the party), and they share the map's exp the way any
 * party does. The party lasts LIFE_MS, then the leader disbands it.
 */
final class BotCircleParty {
    // behaviour, not game data
    static final int MIN = 3, MAX = 4, FORM_PCT = 15, MIN_LEVEL = 10;
    static final long LIFE_MS = 45 * 60_000L, PLAYER_GAP_MS = 10 * 60_000L;

    /** The party the sweep makes and ends; tests stub it. */
    interface Hands {
        boolean create(int leader);

        boolean join(int leader, int member);

        void disband(int leader);

        boolean alive(int leader);
    }

    record Pick(int leader, List<Integer> members) {
    }

    private static final Map<Integer, Long> LIVE = new ConcurrentHashMap<>(); // leader -> formed at
    private static final Map<Integer, Long> LAST = new ConcurrentHashMap<>(); // player -> last formed

    private BotCircleParty() {
    }

    static void clear() {
        LIVE.clear();
        LAST.clear();
    }

    /** The biggest circle of bots that are free and in no party: its highest level leads (then the lower id); null when no circle has MIN of them. */
    static Pick pick(List<Who> screen, IntPredicate inParty) {
        Map<Long, List<Who>> circles = new HashMap<>();
        for (Who w : screen) {
            if (w.free() && w.level() >= MIN_LEVEL && !inParty.test(w.id())) {
                circles.computeIfAbsent(BotCircles.circle(w.id(), w.level()), k -> new ArrayList<>()).add(w);
            }
        }
        List<Who> best = null;
        long bestKey = 0;
        for (Map.Entry<Long, List<Who>> e : circles.entrySet()) {
            List<Who> g = e.getValue();
            if (g.size() >= MIN && (best == null || g.size() > best.size() || g.size() == best.size() && e.getKey() < bestKey)) {
                best = g;
                bestKey = e.getKey();
            }
        }
        if (best == null) {
            return null;
        }
        List<Who> team = new ArrayList<>(best);
        team.sort(Comparator.comparingInt(Who::level).reversed().thenComparingInt(Who::id));
        team = team.subList(0, Math.min(MAX, team.size()));
        return new Pick(team.get(0).id(), team.subList(1, team.size()).stream().map(Who::id).toList());
    }

    private static final String[] FORM = {"lets team up", "party up guys, same map", "wanna hunt together? inv sent", "come, we hunt together"};

    /** One player's screen: maybe a circle teams up (a line from the leader tells it). */
    static void form(Who p, List<Who> screen, IntPredicate inParty, Hands h, long now, Random r, List<Act> out) {
        Long last = LAST.get(p.id());
        if (r.nextInt(100) >= FORM_PCT || last != null && now - last < PLAYER_GAP_MS || screen.stream().anyMatch(w -> LIVE.containsKey(w.id()))) {
            return;
        }
        Pick pk = pick(screen, inParty);
        if (pk == null || !h.create(pk.leader())) {
            return;
        }
        int joined = 0;
        for (int m : pk.members()) {
            joined += h.join(pk.leader(), m) ? 1 : 0;
        }
        if (joined < MIN - 1) {
            h.disband(pk.leader());
            return;
        }
        LIVE.put(pk.leader(), now);
        LAST.put(p.id(), now);
        out.add(new Act(pk.leader(), p.id(), false, BotSocialLife.pick(FORM, r), "circle party"));
    }

    /** Ends the parties that ran their time, or whose leader lost his party (logged off, kicked). */
    static void expire(Hands h, long now) {
        LIVE.entrySet().removeIf(e -> {
            boolean over = now - e.getValue() >= LIFE_MS;
            if (over || !h.alive(e.getKey())) {
                if (over) {
                    h.disband(e.getKey());
                }
                return true;
            }
            return false;
        });
    }

    static final Hands LIVE_HANDS = new Hands() {
        private Character chr(int id) {
            Bot b = BotRoster.BOTS.get(id);
            return b == null ? null : b.bot();
        }

        public boolean create(int leader) {
            Character c = chr(leader);
            return c != null && Party.createParty(c, true);
        }

        public boolean join(int leader, int member) {
            Character l = chr(leader), m = chr(member);
            if (l == null || l.getParty() == null || m == null || !Party.joinParty(m, l.getParty().getId(), true)) {
                return false;
            }
            BotEvents.emit(m, BotEvents.Kind.PARTY, 1, leader, 0, 0);
            return true;
        }

        public void disband(int leader) {
            Character c = chr(leader);
            if (c != null && c.getParty() != null && c.getParty().getLeaderId() == leader) {
                BotTalk.why("circle party over");
                Party.leaveParty(c.getParty(), c.getClient());
            }
        }

        public boolean alive(int leader) {
            Character c = chr(leader);
            return c != null && c.getParty() != null && c.getParty().getLeaderId() == leader;
        }
    };
}
