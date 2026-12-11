package server.bot.life;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.life.BotSocialLife.Act;
import server.bot.life.BotSocialLife.Rel;
import server.bot.life.BotSocialLife.Who;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** G1 buddies who remember, gz on a level, G3 crowd manners and kill-steal drama, G4 noobs who beg. */
class BotSocialLifeTest {
    private static final int MAP = 100000000, FAR = 101000000;
    private SocialFixture env;
    private final Who player = SocialFixture.who(9000, "Eli", 45, MAP, 0, true);

    @BeforeEach
    void clear() {
        BotSocialLife.clear();
        env = new SocialFixture();
    }

    private List<Act> plan(List<Who> near, List<Who> known) {
        return BotSocialLife.plan(player, near, known, env, SocialFixture.YES);
    }

    @Test
    void aBuddyFromAnotherMapWhispersFromWhatHeRemembers() {
        Who buddy = SocialFixture.who(101, "Mia", 50, FAR, 0, true);
        env.know(101, 9000, true, "PARTY:you partied with him");
        List<Act> acts = plan(List.of(), List.of(buddy));
        assertEquals(1, acts.size());
        Act a = acts.get(0);
        assertTrue(a.whisper() && a.bot() == 101 && a.to() == 9000);
        assertTrue(a.line().contains("Eli") && a.line().contains("Map" + FAR), "a hunt invite with his own map: " + a.line());
    }

    @Test
    void oneWhisperPerPlayerPerQuarterHourAndPerPairPerTwoHours() {
        Who buddy = SocialFixture.who(101, "Mia", 50, FAR, 0, true);
        env.know(101, 9000, false, "MET:first met him");
        assertEquals(1, plan(List.of(), List.of(buddy)).size());
        env.now += 60_000;
        assertTrue(plan(List.of(), List.of(buddy)).isEmpty(), "a minute later: the player gap");
        env.now += BotSocialLife.G1_PLAYER_GAP_MS;
        assertTrue(plan(List.of(), List.of(buddy)).isEmpty(), "16 minutes later: the pair gap");
        env.now += BotSocialLife.G1_PAIR_GAP_MS;
        assertEquals(1, plan(List.of(), List.of(buddy)).size(), "two hours later he may again");
    }

    @Test
    void aScammerABusyBotAndAStrangerNeverWhisper() {
        env.rels.put(BotSocialLife.key(101, 9000), new Rel(true, false, true, -3));
        assertTrue(plan(List.of(), List.of(SocialFixture.who(101, "Bad", 50, FAR, 0, true))).isEmpty());
        env.know(102, 9000, true);
        assertTrue(plan(List.of(), List.of(SocialFixture.who(102, "Busy", 50, FAR, 0, false))).isEmpty());
        assertTrue(plan(List.of(), List.of(SocialFixture.who(103, "Nobody", 50, FAR, 0, true))).isEmpty(), "no row, no whisper");
    }

    @Test
    void gzGoesToKnownBotsOffHisScreenTwoAtMostAndEveryTenthLevel() {
        Who p30 = SocialFixture.who(9000, "Eli", 30, MAP, 0, true);
        List<Who> known = new ArrayList<>();
        for (int id = 201; id <= 205; id++) {
            known.add(SocialFixture.who(id, "B" + id, 40, FAR, 0, true));
            env.know(id, 9000, true);
        }
        Who onScreen = SocialFixture.who(206, "Near", 40, MAP, 100, true);
        env.know(206, 9000, true);
        known.add(onScreen);
        List<Act> acts = BotSocialLife.gz(p30, known, env, SocialFixture.YES);
        assertEquals(BotSocialLife.GZ_MAX, acts.size());
        assertTrue(acts.stream().allMatch(Act::whisper) && acts.stream().noneMatch(a -> a.bot() == 206), "BotReact already covers bots on his screen");
    }

    @Test
    void aNonMilestoneLevelIsOftenSkipped() {
        env.know(201, 9000, true);
        Who p31 = SocialFixture.who(9000, "Eli", 31, MAP, 0, true);
        Random skip = new Random() {
            public int nextInt(int n) {
                return n == 3 ? 1 : 0;
            }
        };
        assertTrue(BotSocialLife.gz(p31, List.of(SocialFixture.who(201, "B", 40, FAR, 0, true)), env, skip).isEmpty());
        assertFalse(BotSocialLife.gz(p31, List.of(SocialFixture.who(201, "B", 40, FAR, 0, true)), env, SocialFixture.YES).isEmpty());
    }

    @Test
    void aCrowdedMapMakesOneBotAskForAChannelChangeOnceInTenMinutes() {
        int vet = SocialFixture.idOf(BotPersona.Archetype.VET, 0);
        List<Who> near = new ArrayList<>(List.of(SocialFixture.who(vet, "Vet", 60, MAP, 50, true)));
        for (int i = 0; i < 4; i++) {
            near.add(SocialFixture.who(300 + i, "X" + i, 50, MAP, 80, true));
        }
        List<Act> acts = plan(near, List.of());
        assertTrue(acts.stream().anyMatch(a -> a.why().equals("crowd etiquette") && !a.whisper() && a.line().contains("cc")), acts.toString());
        env.now += 60_000;
        assertTrue(plan(near, List.of()).stream().noneMatch(a -> a.why().equals("crowd etiquette")), "once per ten minutes");
    }

    @Test
    void noCrowdNoComplaint() {
        env.cap = 12;
        int vet = SocialFixture.idOf(BotPersona.Archetype.VET, 0);
        assertTrue(plan(List.of(SocialFixture.who(vet, "Vet", 60, MAP, 50, true), SocialFixture.who(300, "X", 50, MAP, 80, true)), List.of()).stream()
                .noneMatch(a -> a.why().equals("crowd etiquette")));
    }

    @Test
    void aNoobOnHisScreenAsksForMesosAMapOrTheWay() {
        int chatty = SocialFixture.idOf(BotPersona.Archetype.SOCIAL, 40);
        Who noob = SocialFixture.who(chatty, "Newbie", 12, MAP, 100, true);
        List<Act> acts = plan(List.of(noob), List.of());
        Act ask = acts.stream().filter(a -> a.why().equals("noob asks")).findFirst().orElseThrow();
        assertEquals(chatty, ask.bot());
        assertFalse(ask.whisper());
        assertTrue(plan(List.of(noob), List.of()).stream().noneMatch(a -> a.why().equals("noob asks")), "once per player per twenty minutes");
    }

    @Test
    void aHighLevelBotOrAPlayerOfHisOwnLevelIsNotAsked() {
        int chatty = SocialFixture.idOf(BotPersona.Archetype.SOCIAL, 40);
        assertTrue(plan(List.of(SocialFixture.who(chatty, "Vet", 60, MAP, 100, true)), List.of()).stream().noneMatch(a -> a.why().equals("noob asks")));
        Who peer = SocialFixture.who(9000, "Eli", 15, MAP, 0, true);
        assertTrue(BotSocialLife.plan(peer, List.of(SocialFixture.who(chatty, "Newbie", 12, MAP, 100, true)), List.of(), env, SocialFixture.YES).stream()
                .noneMatch(a -> a.why().equals("noob asks")));
    }

    @Test
    void ksDramaFollowsPersonaAndGetsSharperEachTime() {
        int chill = SocialFixture.idOf(BotPersona.Archetype.CHILL, 0);
        assertEquals("ks", BotSocialLife.ksLine(chill, 1, SocialFixture.YES));
        assertEquals("ks again.. seriously?", BotSocialLife.ksLine(chill, 2, SocialFixture.YES));
        assertEquals("ok this is the 3rd time", BotSocialLife.ksLine(chill, 5, SocialFixture.YES));
        int joker = SocialFixture.idOf(BotPersona.Archetype.JOKER, 0);
        assertTrue(BotSocialLife.ksLine(joker, 1, SocialFixture.YES).contains("lol"), "a joker mocks");
    }
}
