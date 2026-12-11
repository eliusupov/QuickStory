package server.bot.life;

import server.bot.life.BotSocialLife.Env;
import server.bot.life.BotSocialLife.Rel;
import server.bot.life.BotSocialLife.Who;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Stubs for the social-life tests: a world with a clock, relations and memories, and a Random that always says yes. */
final class SocialFixture implements Env {
    long now = 1_000_000_000L;
    int cap = 3;
    final Map<Long, Rel> rels = new HashMap<>();
    final Map<Long, List<String>> mems = new HashMap<>();

    static final Random YES = new Random() {
        public int nextInt(int n) {
            return 0;
        }

        public double nextDouble() {
            return 0.5;
        }

        public boolean nextBoolean() {
            return true;
        }
    };

    public Rel rel(int bot, int player) {
        return rels.getOrDefault(BotSocialLife.key(bot, player), Rel.NONE);
    }

    public List<String> memories(int bot, int player) {
        return mems.getOrDefault(BotSocialLife.key(bot, player), List.of());
    }

    public int cap(int map) {
        return cap;
    }

    public String mapName(int map) {
        return "Map" + map;
    }

    public long now() {
        return now;
    }

    SocialFixture know(int bot, int player, boolean friend, String... mem) {
        rels.put(BotSocialLife.key(bot, player), new Rel(true, friend, false, friend ? 4 : 1));
        mems.put(BotSocialLife.key(bot, player), List.of(mem));
        return this;
    }

    static Who who(int id, String name, int level, int map, int x, boolean free) {
        return new Who(id, name, level, map, x, 0, free);
    }

    static int find(java.util.function.Predicate<BotPersona.Persona> want) {
        for (int id = 1; id < 5000; id++) {
            if (want.test(BotPersona.of(id))) {
                return id;
            }
        }
        throw new IllegalStateException("no such persona");
    }

    /** The first id whose persona is `type` and talks at least `talk`. */
    static int idOf(BotPersona.Archetype type, int talk) {
        for (int id = 1; id < 5000; id++) {
            BotPersona.Persona p = BotPersona.of(id);
            if (p.type() == type && p.talk() >= talk) {
                return id;
            }
        }
        throw new IllegalStateException("no persona " + type);
    }
}
