package server.bot.life;

import client.Character;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import server.bot.brain.BotRelation.Event;
import server.bot.life.BotMoment.Moment;
import server.bot.life.BotSocialLife.Act;
import server.bot.life.BotSocialLife.Rel;
import server.bot.life.BotSocialLife.Who;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** One scripted player walks through the social situations; only the planners and answerers run, the world is stubbed. Model calls are counted. */
class BotSocialSimTest {
    private static final int MAP = 100000000, FAR = 101000000;

    @BeforeEach
    void clear() {
        BotSocialLife.clear();
        BotRep.remember = (bot, player, kind, text, imp) -> { };
    }

    @Test
    void aPlayerMeetsTheLivingWorld() {
        SocialFixture env = new SocialFixture();
        Who eli = SocialFixture.who(9000, "Eli", 25, MAP, 0, true);
        int vet = SocialFixture.idOf(BotPersona.Archetype.VET, 0), social = SocialFixture.idOf(BotPersona.Archetype.SOCIAL, 40);

        // 1. a buddy in another map whispers a hunt invite from what he remembers
        env.know(vet, 9000, true, "PARTY:you partied with him");
        List<Act> acts = BotSocialLife.plan(eli, List.of(), List.of(SocialFixture.who(vet, "Buddy", 50, FAR, 0, true)), env, SocialFixture.YES);
        assertTrue(acts.get(0).whisper() && acts.get(0).line().contains("Eli"), acts.toString());

        // 2. he reaches level 30 and the buddy congratulates him by whisper
        Who eli30 = SocialFixture.who(9000, "Eli", 30, MAP, 0, true);
        assertEquals(1, BotSocialLife.gz(eli30, List.of(SocialFixture.who(vet, "Buddy", 50, FAR, 0, true)), env, SocialFixture.YES).size());

        // 3. a crowded map: a bot asks for a channel change
        env.now += BotSocialLife.CROWD_GAP_MS;
        List<Who> crowd = new ArrayList<>(List.of(SocialFixture.who(vet, "Vet", 60, MAP, 40, true)));
        for (int i = 0; i < 3; i++) {
            crowd.add(SocialFixture.who(500 + i, "X" + i, 50, MAP, 60, true));
        }
        assertTrue(BotSocialLife.plan(eli, crowd, List.of(), env, SocialFixture.YES).stream().anyMatch(a -> a.why().equals("crowd etiquette")));

        // 4. a noob asks him for help
        assertTrue(BotSocialLife.plan(eli, List.of(SocialFixture.who(social, "Newbie", 10, MAP, 40, true)), List.of(), env, SocialFixture.YES).stream()
                .anyMatch(a -> a.why().equals("noob asks")));

        // 5. he begs a rich generous bot for 1k and a trade with the mesos follows, from the bot's own purse
        int[] purse = {50_000};
        String line = BotCharity.act(vet, 9000, new Rel(true, true, false, 3), "1k plz", new BotCharity.Hands() {
            public int mesos() {
                return purse[0];
            }

            public boolean near() {
                return true;
            }

            public boolean give(int n) {
                purse[0] -= n;
                return true;
            }

            public int owned(java.util.Set<Integer> ids) {
                return 0;
            }

            public int count(int itemId) {
                return 0;
            }

            public boolean gift(int itemId, int qty) {
                return false;
            }
        }, 0, SocialFixture.YES);
        assertEquals(49_000, purse[0]);
        assertNotNull(line);

        // 6. a full bot party: the loosest member goes
        assertEquals(6, BotPartyYield.lowestTie(List.of(new BotPartyYield.Member(1, true, 0, 60), new BotPartyYield.Member(2, false, 2, 55), new BotPartyYield.Member(6, false, 0, 50))));

        // 7. a scroll booms on a valuable cape in his earshot: one model line, nothing else costs
        AtomicInteger llm = new AtomicInteger();
        BotMoment.clear();
        BotMoment.scene = new BotMoment.Scene() {
            public boolean realNear(Character bot) {
                return true;
            }

            public boolean anyoneNear(Character bot) {
                return true;
            }

            public long fair(int itemId) {
                return 3_000_000;
            }

            public int scrollSuccess(int scrollId) {
                return 30;
            }

            public String itemName(int itemId) {
                return "Cape";
            }
        };
        BotMoment.llm = (k, s, u) -> {
            llm.incrementAndGet();
            return "my cape.. gone";
        };
        List<String> heard = new ArrayList<>();
        BotSocialLife.talk = new BotSocialLife.Talk() {
            public void map(Character bot, Character to, String l) {
                heard.add(l);
            }

            public void whisper(Character bot, Character to, String l) {
                heard.add(l);
            }
        };
        Character c = Mockito.mock(Character.class);
        Mockito.when(c.getId()).thenReturn(vet);
        Mockito.when(c.getMapId()).thenReturn(MAP);
        assertEquals("llm", BotMoment.run(c, Moment.BOOM, 1102000, 2040000, 0, SocialFixture.YES));
        assertEquals(1, llm.get());
        assertEquals(List.of("my cape.. gone"), heard);

        // 8. a stranger has heard what he did and says it, no model
        BotRep.spread(vet, 9000, Event.GIFT, List.of(social), List.of(), 0, SocialFixture.YES);
        List<Act> hearsay = new ArrayList<>();
        BotRep.stranger(eli, List.of(SocialFixture.who(social, "Pal", 40, MAP, 30, true)), env, SocialFixture.YES, 86_400_000L, hearsay);
        assertEquals(1, hearsay.size());

        // 9. he asks where to train and how to reach a town: map data answers
        BotGuide.Maps maps = new BotGuide.Maps() {
            public int named(String text, int from) {
                return 102000000;
            }

            public List<Integer> trainable(int level, int from) {
                return List.of(101030000);
            }

            public List<Integer> route(int from, int to) {
                return List.of(101000000, to);
            }

            public String name(int map) {
                return Map.of(101030000, "Ant Tunnel Park", 101000000, "Ellinia", 102000000, "Perion").get(map);
            }
        };
        BotGuide.Q train = BotGuide.read("where do i train at 25", 25, MAP, maps), way = BotGuide.read("how do i get to perion", 25, MAP, maps);
        assertTrue(BotGuide.answer(train, vet, MAP, maps, SocialFixture.YES).contains("Ant Tunnel Park"));
        assertEquals("from here go to Ellinia, then Perion", BotGuide.answer(way, vet, MAP, maps, SocialFixture.YES));
        assertFalse(heard.size() > 1, "the only model call was the scroll moment");
        assertEquals(1, llm.get());
    }
}
