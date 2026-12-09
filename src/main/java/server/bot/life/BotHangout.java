package server.bot.life;

import client.Character;
import server.bot.BotActs;
import server.bot.brain.BotSocial;
import server.bot.move.BotNav;

import java.awt.Point;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/** Town hangouts: 2-6 bots sit side by side at a social spot of the map (beside the NPCs players gather at), chatting and emoting now and then. */
public final class BotHangout {
    /** A place to sit: the platform and the seats along it, nearest the NPC first. */
    record Site(int plat, List<Point> slots) {
    }

    record Seat(int map, Point at, Group group, int slot) {
    }

    static final class Group {
        final Site site;
        final int cap;
        final Map<Integer, Integer> seated = new HashMap<>(); // charId -> slot

        Group(Site site, int cap) {
            this.site = site;
            this.cap = cap;
        }
    }

    // Behaviour constants, not game formulas:
    public static final int MIN_SIZE = 2, MAX_SIZE = 6, GAP_PX = 40; // a Relaxer is about this wide
    static final long CHAT_MIN_MS = 120_000, CHAT_MAX_MS = 360_000, EMOTE_MIN_MS = 40_000, EMOTE_MAX_MS = 150_000;
    static final long STAY_MIN_MS = 240_000, STAY_MAX_MS = 720_000;

    /** The NPCs (Npc.wz ids) the crowd gathers around, per map: Henesys town / Market / Park, Ellinia tree tops, Lith Harbor dock, Kerning subway entrance, FM entrance. */
    private static final Map<Integer, int[]> NPCS = Map.of(
            100000000, new int[]{1012108, 1012003},
            100000100, new int[]{1012002, 1012004},
            100000200, new int[]{1012005, 1012102},
            101000000, new int[]{1032002, 1032003, 1032005},
            104000000, new int[]{1002005, 9010000},
            103000000, new int[]{1052012, 9020000},
            910000000, new int[]{9030000});

    private static final String[] LINES = {
            "lf party", "lf party for ludi pq", "anyone want to pq?", "need 1 more for kerning pq", "selling 60% overall scrolls pm me",
            "selling red whip cheap", "buying dark scroll for claw", "trade me if u want my stuff", "just got my 3rd job!!", "gz on lvl up",
            "this hat looks so good on me", "what lvl are u", "lol", "omg", "brb", "back", "my pot supply is empty again",
            "got a maple weapon from the boss lol", "anybody know where to farm for ore", "fm is so crowded today", "who wants to chill here",
            "this chair is so comfy", "what gear u using", "i need a better glove", "my dex is too low :(", "scammers everywhere be careful",
            "haha jk", "wtb stirge pots", "S> work gloves pm offer", "B> ilbis", "S> steelys 1m", "selling stuff here, trade me", "can u gimme some mesos plz", "gl everyone"};

    private static final Map<Integer, List<Site>> SITES = new ConcurrentHashMap<>();
    private static final Map<Integer, List<Group>> GROUPS = new HashMap<>();
    private static final Map<Integer, Group> BY_BOT = new HashMap<>();

    private BotHangout() {
    }

    /** Also posts the order; null = nothing to say. */
    static String advert(Character bot, Random rng) {
        return null;
    }

    /** The sites of a map from its NPC spots; the seats lie on the NPC's platform only. */
    static List<Site> sites(int mapId, BotNav nav, List<BotTown.Spot> spots) {
        return SITES.computeIfAbsent(mapId, m -> {
            List<Site> out = new ArrayList<>();
            for (int npc : NPCS.getOrDefault(m, new int[0])) {
                for (BotTown.Spot s : spots) {
                    Point g = s.kind() == BotTown.Kind.NPC && s.seat() == npc ? nav.groundNear(s.x(), s.y(), 40) : null;
                    if (g == null) {
                        continue;
                    }
                    int plat = nav.platformAt(g);
                    List<Point> slots = new ArrayList<>();
                    for (int k = 0; k < MAX_SIZE; k++) {
                        int off = (k + 1) / 2 * GAP_PX * (k % 2 == 1 ? 1 : -1);
                        Point q = nav.groundNear(g.x + off, g.y, 40);
                        if (q != null && nav.platformAt(q) == plat) {
                            slots.add(q);
                        }
                    }
                    if (slots.size() >= MIN_SIZE) {
                        out.add(new Site(plat, List.copyOf(slots)));
                    }
                }
            }
            return List.copyOf(out);
        });
    }

    /** Takes a seat in an open hangout of the map (on a platform `reach` accepts), else starts one at a site nobody sits at; null when there is none. */
    static synchronized Seat join(int map, int charId, Random r, List<Site> sites, IntPredicate reach) {
        leave(charId);
        List<Group> groups = GROUPS.computeIfAbsent(map, m -> new ArrayList<>());
        Group g = groups.stream().filter(o -> o.seated.size() < o.cap && reach.test(o.site.plat())).findFirst().orElse(null);
        if (g == null) {
            List<Site> free = sites.stream().filter(s -> reach.test(s.plat()) && groups.stream().noneMatch(o -> o.site == s)).toList();
            if (free.isEmpty()) {
                return null;
            }
            Site s = free.get(r.nextInt(free.size()));
            g = new Group(s, MIN_SIZE + r.nextInt(s.slots().size() - MIN_SIZE + 1));
            groups.add(g);
        }
        int slot = 0;
        while (g.seated.containsValue(slot)) {
            slot++;
        }
        g.seated.put(charId, slot);
        BY_BOT.put(charId, g);
        return new Seat(map, g.site.slots().get(slot), g, slot);
    }

    /** Frees his seat; an empty hangout is gone. */
    static synchronized void leave(int charId) {
        Group g = BY_BOT.remove(charId);
        if (g != null) {
            g.seated.remove(charId);
            if (g.seated.isEmpty()) {
                GROUPS.values().forEach(l -> l.remove(g));
            }
        }
    }

    static long stay(Random r) {
        return STAY_MIN_MS + (long) (r.nextDouble() * (STAY_MAX_MS - STAY_MIN_MS));
    }

    /** When one seated bot next speaks and emotes; the caller asks once a tick. */
    static final class Talk {
        private long chatAt, emoteAt;

        Talk(long now, Random r) {
            chatAt = now + gap(r, 0, CHAT_MAX_MS);
            emoteAt = now + gap(r, 0, EMOTE_MAX_MS);
        }

        String chat(long now, Random r) {
            if (now < chatAt) {
                return null;
            }
            chatAt = now + gap(r, CHAT_MIN_MS, CHAT_MAX_MS);
            int i = r.nextInt(LINES.length + 2);
            return i < LINES.length ? LINES[i] : BotSocial.text(i == LINES.length ? BotSocial.Intent.GREET : BotSocial.Intent.ASK_PARTY, r);
        }

        /** An emotion id of the free set, or 0. */
        int emote(long now, Random r) {
            if (now < emoteAt) {
                return 0;
            }
            emoteAt = now + gap(r, EMOTE_MIN_MS, EMOTE_MAX_MS);
            return BotActs.EMOTE_FIRST + r.nextInt(BotActs.EMOTE_LAST_FREE - BotActs.EMOTE_FIRST + 1);
        }

        private static long gap(Random r, long lo, long hi) {
            return lo + (long) (r.nextDouble() * (hi - lo));
        }
    }
}
