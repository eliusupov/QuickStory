package server.bot.life;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import server.bot.life.BotSocialLife.Rel;

import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** G4: a player begs a bot for mesos; the bot gives only what he owns, by generosity, relation and amount. */
class BotCharityTest {
    private static final Random YES = new Random() {
        public int nextInt(int n) {
            return 0;
        }

        public double nextDouble() {
            return 0.0;
        }
    };

    private static final int STEELIES = 2070006;
    private static final Rel STRANGER = Rel.NONE, FRIEND = new Rel(true, true, false, 4), SCAMMER = new Rel(true, false, true, -4);

    private static final class Purse implements BotCharity.Hands {
        int mesos;
        boolean near = true;
        final AtomicInteger dropped = new AtomicInteger();

        Purse(int mesos) {
            this.mesos = mesos;
        }

        public int mesos() {
            return mesos;
        }

        public boolean near() {
            return near;
        }

        public boolean give(int n) {
            mesos -= n;
            dropped.addAndGet(n);
            return true;
        }

        int have = 200, gifted;

        public int owned(java.util.Set<Integer> ids) {
            return ids.contains(STEELIES) && have > 0 ? STEELIES : 0;
        }

        public int count(int itemId) {
            return have;
        }

        public boolean gift(int itemId, int qty) {
            gifted += qty;
            return true;
        }
    }

    @BeforeEach
    void clear() {
        BotCharity.clear();
    }

    @Test
    void pleasAreReadWithTheirAmounts() {
        assertEquals(1000, BotCharity.asked("1k plz"));
        assertEquals(5000, BotCharity.asked("can i have 5k"));
        assertEquals(2500, BotCharity.asked("gimme 2.5k mesos"));
        assertEquals(1000, BotCharity.asked("any spare mesos?"), "no amount: a thousand");
        assertEquals(0, BotCharity.asked("can i have steelies"), "items are the trade driver's");
        assertEquals(0, BotCharity.asked("S> blue scroll 1k plz offer"), "an ad is not a plea");
        assertEquals(0, BotCharity.asked("hi"));
    }

    @Test
    void aGenerousFriendGivesFromHisOwnPurseAndNeverMoreThanATenth() {
        int vet = SocialFixture.idOf(BotPersona.Archetype.VET, 0);
        Purse p = new Purse(20_000);
        String line = BotCharity.act(vet, 1, FRIEND, "gimme 5k mesos", p, 0, YES);
        assertEquals(2000, p.dropped.get(), "a tenth of 20k, not the 5k asked, put in through the window");
        assertEquals(18_000, p.mesos);
        assertTrue(line.matches("only got a bit, accept the trade|thats all i can spare, accept|putting in what i can, accept the trade"), line);
    }

    @Test
    void oneGiftPerPairPerHalfHour() {
        int vet = SocialFixture.idOf(BotPersona.Archetype.VET, 0);
        Purse p = new Purse(100_000);
        BotCharity.act(vet, 1, FRIEND, "1k plz", p, 0, YES);
        assertEquals(1000, p.dropped.get());
        String again = BotCharity.act(vet, 1, FRIEND, "1k plz", p, 60_000, YES);
        assertEquals(1000, p.dropped.get(), "nothing more");
        assertTrue(again.contains("gave u"), again);
        BotCharity.act(vet, 1, FRIEND, "1k plz", p, BotCharity.PAIR_GAP_MS + 1, YES);
        assertEquals(2000, p.dropped.get());
    }

    @Test
    void aScammerAFarAwayPlayerAndABrokeBotGetNothing() {
        int vet = SocialFixture.idOf(BotPersona.Archetype.VET, 0);
        Purse rich = new Purse(100_000);
        BotCharity.act(vet, 1, SCAMMER, "1k plz", rich, 0, YES);
        assertEquals(0, rich.dropped.get());
        rich.near = false;
        BotCharity.act(vet, 2, FRIEND, "1k plz", rich, 0, YES);
        assertEquals(0, rich.dropped.get());
        Purse poor = new Purse(50);
        String line = BotCharity.act(vet, 3, FRIEND, "1k plz", poor, 0, YES);
        assertEquals(0, poor.dropped.get());
        assertTrue(line.matches("im broke too|i have no mesos lol|sry im poor"), line);
    }

    @Test
    void anItemPleaGivesAShareThroughATradeAndNeverWhatHeDoesNotOwn() {
        BotCharity.lexicon = phrase -> phrase.contains("steel") ? java.util.Set.of(STEELIES) : java.util.Set.of();
        assertEquals(java.util.Set.of(STEELIES), BotCharity.itemAsked("can i have steelies plz"));
        assertTrue(BotCharity.itemAsked("1k plz").isEmpty(), "mesos are the other path");
        assertTrue(BotCharity.itemAsked("hello there").isEmpty());
        int vet = SocialFixture.find(p -> p.generous() > 85);
        Purse p = new Purse(1000);
        String line = BotCharity.actItem(vet, 1, FRIEND, java.util.Set.of(STEELIES), p, 0, YES);
        assertEquals(20, p.gifted, "a tenth of his 200");
        assertTrue(line.contains("trade"), line);
        assertEquals(1000, p.mesos(), "nothing else leaves him");
        p.have = 0;
        assertNull(BotCharity.actItem(vet, 2, FRIEND, java.util.Set.of(STEELIES), p, 0, YES), "he has none: the trade driver answers");
        p.have = 200;
        int before = p.gifted;
        BotCharity.actItem(vet, 3, SCAMMER, java.util.Set.of(STEELIES), p, 0, YES);
        assertEquals(before, p.gifted);
        BotCharity.actItem(vet, 1, FRIEND, java.util.Set.of(STEELIES), p, 60_000, YES);
        assertEquals(before, p.gifted, "one gift per pair per half hour");
    }

    @Test
    void generosityAndRelationShapeTheOdds() {
        int stingy = SocialFixture.find(p -> p.generous() < 30), kind = SocialFixture.find(p -> p.generous() > 85);
        Random fixed = new Random(7);
        int stingyYes = 0, kindYes = 0, strangerAsksBig = 0;
        for (int i = 0; i < 400; i++) {
            BotCharity.clear();
            stingyYes += BotCharity.decide(stingy, 1, STRANGER, 1000, 100_000, 0, fixed) > 0 ? 1 : 0;
            kindYes += BotCharity.decide(kind, 1, FRIEND, 1000, 100_000, 0, fixed) > 0 ? 1 : 0;
            strangerAsksBig += BotCharity.decide(kind, 2, STRANGER, 50_000, 1_000_000, 0, fixed) > 0 ? 1 : 0;
        }
        assertTrue(kindYes > 250 && stingyYes < 100 && kindYes > 3 * stingyYes, "friend of a kind bot " + kindYes + ", stranger of a stingy one " + stingyYes);
        assertTrue(strangerAsksBig < 60, "a stranger asking for 50k rarely gets it: " + strangerAsksBig);
    }
}
