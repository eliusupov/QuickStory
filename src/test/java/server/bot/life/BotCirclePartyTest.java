package server.bot.life;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.life.BotCircleParty.Hands;
import server.bot.life.BotSocialLife.Act;
import server.bot.life.BotSocialLife.Who;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** I5: circle mates on a player's screen team up, the best level leads, and the party ends by itself. */
class BotCirclePartyTest {
    private final Set<Integer> created = new HashSet<>(), disbanded = new HashSet<>(), joined = new HashSet<>();

    private final Hands hands = new Hands() {
        public boolean create(int leader) {
            return created.add(leader);
        }

        public boolean join(int leader, int member) {
            return joined.add(member);
        }

        public void disband(int leader) {
            disbanded.add(leader);
        }

        public boolean alive(int leader) {
            return !disbanded.contains(leader);
        }
    };

    @BeforeEach
    void clear() {
        BotCircleParty.clear();
        created.clear();
        disbanded.clear();
        joined.clear();
    }

    /** Four ids of one circle at level 50 (the fourth is a stranger to it). */
    private static int[] mates(int n) {
        java.util.Map<Long, List<Integer>> by = new java.util.HashMap<>();
        for (int id = 1; id < 3000; id++) {
            List<Integer> l = by.computeIfAbsent(BotCircles.circle(id, 50), k -> new ArrayList<>());
            l.add(id);
            if (l.size() == n) {
                return l.stream().mapToInt(Integer::intValue).toArray();
            }
        }
        throw new IllegalStateException();
    }

    private static List<Who> screen(int[] ids, int[] levels) {
        List<Who> out = new ArrayList<>();
        for (int i = 0; i < ids.length; i++) {
            out.add(new Who(ids[i], "B" + ids[i], levels[i], 1, 10 * i, 0, true));
        }
        return out;
    }

    @Test
    void theHighestLevelOfTheBiggestCircleLeads() {
        int[] ids = mates(3);
        BotCircleParty.Pick pk = BotCircleParty.pick(screen(ids, new int[]{50, 52, 51}), id -> false);
        assertNotNull(pk);
        assertEquals(ids[1], pk.leader());
        assertEquals(2, pk.members().size());
        assertNull(BotCircleParty.pick(screen(ids, new int[]{50, 52, 51}), id -> id == ids[0]), "a bot already in a party is not asked");
        assertNull(BotCircleParty.pick(screen(new int[]{ids[0], ids[1]}, new int[]{50, 50}), id -> false), "two are not a party");
        assertNull(BotCircleParty.pick(screen(ids, new int[]{5, 5, 5}), id -> false), "under level 10 no party");
    }

    @Test
    void theyTeamUpOnceAndEndAfterTheirTime() {
        int[] ids = mates(3);
        Who p = SocialFixture.who(9000, "Eli", 45, 1, 0, true);
        List<Act> out = new ArrayList<>();
        BotCircleParty.form(p, screen(ids, new int[]{50, 52, 51}), id -> false, hands, 0, SocialFixture.YES, out);
        assertEquals(1, out.size());
        assertEquals("circle party", out.get(0).why());
        assertEquals(Set.of(ids[1]), created);
        assertEquals(Set.of(ids[0], ids[2]), joined);
        BotCircleParty.form(p, screen(ids, new int[]{50, 52, 51}), id -> false, hands, 60_000, SocialFixture.YES, out);
        assertEquals(1, out.size(), "not again while it lives");
        BotCircleParty.expire(hands, BotCircleParty.LIFE_MS - 1);
        assertTrue(disbanded.isEmpty());
        BotCircleParty.expire(hands, BotCircleParty.LIFE_MS);
        assertEquals(Set.of(ids[1]), disbanded);
    }

    @Test
    void aPartyThatCannotBeFilledIsDisbanded() {
        int[] ids = mates(3);
        Hands refuse = new Hands() {
            public boolean create(int leader) {
                return true;
            }

            public boolean join(int leader, int member) {
                return false;
            }

            public void disband(int leader) {
                disbanded.add(leader);
            }

            public boolean alive(int leader) {
                return true;
            }
        };
        List<Act> out = new ArrayList<>();
        BotCircleParty.form(SocialFixture.who(9000, "Eli", 45, 1, 0, true), screen(ids, new int[]{50, 52, 51}), id -> false, refuse, 0, SocialFixture.YES, out);
        assertTrue(out.isEmpty());
        assertEquals(Set.of(ids[1]), disbanded);
    }
}
