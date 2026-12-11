package server.bot.shop;

import org.junit.jupiter.api.Test;
import server.bot.shop.BotCoherence.Line;
import server.bot.shop.BotCoherence.Rule;
import server.bot.shop.BotCoherence.Violation;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BotCoherenceTest {
    static final String SCROLL = "Scroll for Knuckler for Attack 100%", SOCK = "Red Christmas Sock", ARM = "Pole Arm";
    static final Set<String> WANTS = Set.of(SCROLL, SOCK), STOCK = Set.of(ARM);
    static final long T0 = 1796956046749L;

    private static Line map(long at, String txt) {
        return Line.say(T0 + at, "map", txt);
    }

    private static Line trade(long at, String txt) {
        return Line.say(T0 + at, "trade", txt);
    }

    private static Set<Rule> rules(List<Violation> v) {
        return v.stream().map(Violation::rule).collect(java.util.stream.Collectors.toSet());
    }

    /** char 5982 as the live bot_talk logged it, oldest first. */
    static List<Line> live() {
        return List.of(
                map(0, "lf Scroll for Knuckler for Attack 100% 55k pm me"),
                map(4_902, "anyone selling Red Christmas Sock?"),
                map(8_552, "wts Pole Arm 3k pm me"),
                map(37_894, "anyone selling Red Christmas Sock?"),
                map(48_000, "anyone selling Pole Arm?"),
                map(53_000, "PC Pole Arm?"),
                map(158_000, "lf Scroll for Knuckler for Attack 100% 55k pm me"),
                map(162_000, "anyone selling Scroll for Knuckler for Attack 100%?"),
                map(172_000, "anyone selling Pole Arm?"),
                map(224_000, "anyone selling Red Christmas Sock?"),
                Line.opened(T0 + 173_181 - T0),
                Line.put(T0 + 173_182 - T0, "put 1x Pole Arm (1442000) watk+35 slots 7"),
                trade(175_000, "2900 kk?"),
                trade(180_000, "pole arm 2900"),
                map(217_000, "PC Scroll for Knuckler for Attack 100%?"),
                map(221_000, "anyone selling Scroll for Knuckler for Attack 100%?"),
                Line.opened(221_500),
                trade(221_510, "put the red christmas sock in"),
                trade(235_000, "no use for it, need red christmas sock or scroll for knuckler for attack 100%"),
                trade(251_000, "100% 205785, 100% 205785, 100% 17k, put it in.."),
                trade(268_000, "nothing for ya right now"),
                map(272_000, "anyone selling Red Christmas Sock?"),
                map(631_000, "B> Red Christmas Sock 160k, obo"),
                map(635_000, "B> Red Christmas Sock 160k, obo"),
                map(640_000, "B> Red Christmas Sock 160k, obo"),
                map(645_000, "B> Red Christmas Sock 160k, obo"),
                map(650_000, "B> Red Christmas Sock 160k, obo"),
                map(655_000, "B> Red Christmas Sock 160k, obo"),
                map(660_000, "B> Red Christmas Sock 160k, obo"),
                map(665_000, "B> Red Christmas Sock 160k, obo"),
                map(745_000, "b> Scroll for Knuckler for Attack 100% 55k, Red Christmas Sock 160k :D"),
                map(748_000, "b> Scroll for Knuckler for Attack 100% 55k, Red Christmas Sock 160k :D"));
    }

    @Test
    void theLiveConversationReportsEveryViolation() {
        List<Violation> v = BotCoherence.check(WANTS, STOCK, Set.of(SCROLL), live());
        v.forEach(System.out::println);
        assertTrue(rules(v).containsAll(Set.of(Rule.CONTRADICTION, Rule.WINDOW_FIRST, Rule.DENIES_OWN, Rule.RAW_NUMBER, Rule.DUP_VARIANT,
                Rule.AD_GAP, Rule.AD_REPEAT, Rule.AD_NO_STOP)), rules(v).toString());
        assertThrows(AssertionError.class, () -> BotCoherence.assertCoherent(WANTS, STOCK, live()));
    }

    @Test
    void sellingAndPriceCheckingTheSameItemIsOneContradiction() {
        List<Violation> v = BotCoherence.check(WANTS, STOCK, List.of(map(0, "wts Pole Arm 3k pm me"), map(120_000, "PC Pole Arm?")));
        assertTrue(rules(v).contains(Rule.CONTRADICTION), v.toString());
        assertTrue(rules(BotCoherence.check(WANTS, STOCK, List.of(map(0, "PC Pole Arm?")))).contains(Rule.CONTRADICTION));
        assertTrue(BotCoherence.check(WANTS, STOCK, List.of(map(0, "wts Pole Arm 3k pm me"), map(120_000, "PC Red Christmas Sock?"))).isEmpty());
    }

    @Test
    void firstWindowLineMustBeTheWantOrWhatHeBrought() {
        List<Line> bad = List.of(Line.opened(0), Line.put(1, "put 1x Pole Arm (1442000) watk+35 slots 7"));
        assertTrue(rules(BotCoherence.check(WANTS, STOCK, bad)).contains(Rule.WINDOW_FIRST));
        assertTrue(BotCoherence.check(WANTS, STOCK, Set.of(ARM), bad).isEmpty());
        assertTrue(BotCoherence.check(WANTS, STOCK, List.of(Line.opened(0), trade(1, "need red christmas sock or scroll for knuckler for attack 100%"))).isEmpty());
        assertTrue(BotCoherence.check(Set.of(), STOCK, bad).isEmpty());
    }

    @Test
    void neverNothingForYaWhenHeHoldsStockOrIsBroughtAWant() {
        assertTrue(rules(BotCoherence.check(WANTS, STOCK, List.of(trade(0, "nothing for ya right now")))).contains(Rule.DENIES_OWN));
        assertTrue(rules(BotCoherence.check(WANTS, Set.of(), Set.of(SOCK), List.of(trade(0, "no use for it")))).contains(Rule.DENIES_OWN));
        assertTrue(BotCoherence.check(WANTS, Set.of(), Set.of("Blue Cap"), List.of(trade(0, "no use for it"))).isEmpty());
    }

    @Test
    void quotesAreRoundedUniqueAndNamed() {
        assertTrue(rules(BotCoherence.check(WANTS, STOCK, List.of(trade(0, "100% 205785, 100% 17k, put it in.."))))
                .containsAll(Set.of(Rule.RAW_NUMBER, Rule.DUP_VARIANT)));
        assertTrue(rules(BotCoherence.check(WANTS, STOCK, List.of(trade(0, "100% 205k, 17k")))).contains(Rule.UNNAMED_VARIANT));
        assertTrue(BotCoherence.check(WANTS, STOCK, List.of(trade(0, "100% 205k, 60% 17k, 10% 2.1m"), trade(5, "2900 kk?"), trade(9, "lv 30 x300"))).isEmpty());
    }

    @Test
    void adsKeepAHumanCadence() {
        List<Line> bad = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            bad.add(map(i * 5_000L, "B> Red Christmas Sock 160k, obo"));
        }
        assertTrue(rules(BotCoherence.check(WANTS, STOCK, bad)).containsAll(Set.of(Rule.AD_GAP, Rule.AD_REPEAT, Rule.AD_NO_STOP)));
        List<Line> six = new ArrayList<>();
        for (int i = 0; i <= BotCoherence.MAX_ADS; i++) {
            six.add(map(i * 90_000L, "B> Red Christmas Sock " + (100 + i) + "k, obo"));
        }
        assertTrue(rules(BotCoherence.check(WANTS, STOCK, six)).contains(Rule.AD_NO_STOP));
    }

    @Test
    void aCoherentConversationPasses() {
        List<Line> good = List.of(
                map(0, "lf Scroll for Knuckler for Attack 100% 55k pm me"),
                map(90_000, "B> Red Christmas Sock 160k, obo"),
                Line.opened(100_000),
                trade(100_500, "red christmas sock?"),
                trade(110_000, "100% 205k, 60% 17k, put it in"),
                map(240_000, "wts Pole Arm 3k pm me"));
        assertDoesNotThrow(() -> BotCoherence.assertCoherent(WANTS, STOCK, Set.of(SOCK), good));
        assertTrue(BotCoherence.check(WANTS, STOCK, Set.of(SOCK), good).isEmpty());
    }
}
