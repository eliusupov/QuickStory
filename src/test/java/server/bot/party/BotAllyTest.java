package server.bot.party;

import server.bot.BotClock;
import server.bot.BotSim;

import client.Character;
import client.Job;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.awt.Point;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A Cleric bot and a second player in one party on one map: BotAlly casts through the real SpecialMoveHandler. */
class BotAllyTest {
    private static final int HEAL = 2301002, BLESS = 2301004, HASTE = 4101004, RESURRECTION = 2321006;

    @BeforeAll
    static void init() {
        BotSim.initOnce();
    }

    private static Character party(BotSim s, Character ally, int allyHp) {
        s.bot.setJob(Job.CLERIC);
        ally.updateMaxHpMaxMp(1000, 100);
        ally.updateHpMp(allyHp, 100);
        Party p = new Party(1, new PartyCharacter(s.bot));
        p.addMember(new PartyCharacter(s.bot));
        p.addMember(new PartyCharacter(ally));
        s.bot.setParty(p);
        ally.setParty(p);
        s.map.addMapObject(s.bot);
        s.map.addMapObject(ally);
        return ally;
    }

    private static BotSim cleric() throws Exception {
        BotSim s = new BotSim(100020000, new Point(-60, 215), new Point(400, 215), HEAL, 10, BLESS, 10, RESURRECTION, 5);
        s.kit(4000, 1500, 0, 0);
        return s;
    }

    @Test
    void healAndBlessGoThroughTheHandlerAndReachTheAlly() throws Exception {
        try (BotSim s = cleric()) {
            Character ally = party(s, s.player(2, new Point(100, 215)), 300);
            assertEquals(HEAL, BotAlly.pick(s.bot, BotAlly.Role.of(230), BotClock.now()).skill());
            assertTrue(BotAlly.tick(s.self, BotClock.now()));
            assertTrue(ally.getHp() > 300, "heal reached him: " + ally.getHp());
            ally.updateHpMp(1000, 100);
            assertTrue(BotAlly.tick(s.self, BotClock.now() + 10_000));
            assertTrue(ally.hasBuffFromSourceid(BLESS));
            assertFalse(BotAlly.tick(s.self, BotClock.now() + 20_000), "nobody needs anything");
        }
    }

    @Test
    void anEarlierSimsHealDoesNotBlockTheNextOne() throws Exception {
        try (BotSim s = cleric()) {
            party(s, s.player(2, new Point(100, 215)), 300);
            assertTrue(BotAlly.tick(s.self, BotClock.now()));
            BotClock.advance(60_000);
        }
        try (BotSim s = cleric()) {
            party(s, s.player(2, new Point(100, 215)), 300);
            assertEquals(HEAL, BotAlly.pick(s.bot, BotAlly.Role.of(230), BotClock.now()).skill());
        }
    }

    @Test
    void decisionRows() throws Exception {
        try (BotSim s = cleric()) {
            Character ally = party(s, s.player(2, new Point(100, 215)), 1000);
            BotAlly.Role r = BotAlly.Role.of(230);
            long now = BotClock.now();
            assertEquals(BLESS, BotAlly.pick(s.bot, r, now).skill(), "ally lacks Bless");
            s.bot.updateHpMp(4000, 400);
            assertNull(BotAlly.pick(s.bot, r, now), "MP under the 30% line: no buff");
            ally.updateHpMp(100, 100);
            assertEquals(HEAL, BotAlly.pick(s.bot, r, now).skill(), "heal only needs to be payable");
            s.bot.updateHpMp(4000, 10);
            assertNull(BotAlly.pick(s.bot, r, now), "cannot pay");
            ally.setPosition(new Point(1500, 215));
            s.bot.updateHpMp(4000, 1500);
            assertNull(BotAlly.pick(s.bot, r, now), "out of the skill's box");
        }
    }

    private static void pass(int ms) {
        net.server.Server server = net.server.Server.getInstance();
        for (long end = server.getCurrentTime() + ms; server.getCurrentTime() < end; ) {
            server.updateCurrentTime();
        }
        BotClock.advance(ms);
    }

    @Test
    void aStrongerOlderSpeedBuffDoesNotMakeHimSpamHaste() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(-60, 215), new Point(400, 215), HASTE, 6)) {
            s.kit(4000, 1500, 0, 0);
            Character ally = party(s, s.player(2, new Point(100, 215)), 1000);
            s.bot.setJob(Job.ASSASSIN);
            BotAlly.Role r = BotAlly.Role.of(410);
            client.SkillFactory.getSkill(1002).getEffect(3).applyTo(ally); // Nimble Feet: speed 30 for 10 min
            pass(290_000);
            assertEquals(HASTE, BotAlly.pick(s.bot, r, BotClock.now()).skill(), "he lacks the jump");
            assertTrue(BotAlly.tick(s.self, BotClock.now()));
            assertNull(BotAlly.pick(s.bot, r, BotClock.now()), "Haste 6 is fresh, whatever the age of Nimble Feet");
            pass(270_000);
            assertNull(BotAlly.pick(s.bot, r, BotClock.now()), "30 s left");
            pass(15_000);
            assertEquals(HASTE, BotAlly.pick(s.bot, r, BotClock.now()).skill(), "about to run out: one recast");
            assertTrue(BotAlly.tick(s.self, BotClock.now()));
            assertNull(BotAlly.pick(s.bot, r, BotClock.now()));
            pass(1000);
        }
    }

    @Test
    void anotherCastersBuffCountsByItsOwnLevelAndTime() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(-60, 215), new Point(400, 215), HASTE, 6)) {
            s.kit(4000, 1500, 0, 0);
            Character ally = party(s, s.player(2, new Point(100, 215)), 1000);
            s.bot.setJob(Job.ASSASSIN);
            BotAlly.Role r = BotAlly.Role.of(410);
            client.SkillFactory.getSkill(HASTE).getEffect(20).applyTo(ally); // 1000 s
            pass(400_000);
            assertNull(BotAlly.pick(s.bot, r, BotClock.now()), "a better Haste with 10 min left is not overwritten");
            ally.cancelAllBuffs(false);
            client.SkillFactory.getSkill(4201003).getEffect(20).applyTo(ally);
            assertNull(BotAlly.pick(s.bot, r, BotClock.now()), "a bandit's Haste is as good");
            ally.cancelAllBuffs(false);
            client.SkillFactory.getSkill(HASTE).getEffect(1).applyTo(ally); // 50 s of speed 2
            assertEquals(HASTE, BotAlly.pick(s.bot, r, BotClock.now()).skill(), "a weaker one is topped");
        }
    }

    @Test
    void aShortBuffIsNotRecastRightAfterTheCast() throws Exception {
        try (BotSim s = new BotSim(100020000, new Point(-60, 215), new Point(400, 215), 1301007, 1)) {
            s.kit(4000, 1500, 0, 0);
            party(s, s.player(2, new Point(100, 215)), 1000);
            s.bot.setJob(Job.SPEARMAN);
            BotAlly.Role r = BotAlly.Role.of(130); // recasts 40 s before the end, Hyper Body 1 lasts 50 s
            assertTrue(BotAlly.tick(s.self, BotClock.now()));
            pass(30_000);
            assertNull(BotAlly.pick(s.bot, r, BotClock.now()));
            pass(10_000);
            assertEquals(1301007, BotAlly.pick(s.bot, r, BotClock.now()).skill());
        }
    }

    @Test
    void resurrectionRevivesADeadAllyAfterTheReactionDelay() throws Exception {
        try (BotSim s = cleric()) {
            Character ally = party(s, s.player(2, new Point(100, 215)), 1000);
            ally.updateHp(0);
            assertFalse(ally.isAlive());
            long now = BotClock.now();
            BotAlly.Role r = BotAlly.Role.of(230);
            assertNull(BotAlly.pick(s.bot, r, now), "still reacting");
            assertEquals(RESURRECTION, BotAlly.pick(s.bot, r, now + r.resurrectReactMs()).skill());
            assertTrue(BotAlly.tick(s.self, now + r.resurrectReactMs()));
            assertTrue(ally.isAlive(), "server revived him");
        }
    }

    @org.junit.jupiter.api.Test
    void cygnusPartyBuffsAreThoseWithAPartyReachInSkillWz() {
        assertEquals(java.util.List.of(11101003), BotAlly.Role.of(1110).partyBuffs());
        assertEquals(java.util.List.of(11101003), BotAlly.Role.of(1111).partyBuffs());
        assertEquals(java.util.List.of(12101000), BotAlly.Role.of(1211).partyBuffs());
        assertEquals(java.util.List.of(14101003), BotAlly.Role.of(1410).partyBuffs());
        assertEquals(java.util.List.of(15111005), BotAlly.Role.of(1511).partyBuffs());
        assertTrue(BotAlly.Role.of(1311).partyBuffs().isEmpty() && BotAlly.Role.of(1100).partyBuffs().isEmpty());
        for (int id : new int[]{11101003, 12101000, 14101003, 15111005}) {
            assertNotNull(client.SkillFactory.getSkill(id).getEffect(1).getLt(), "skill " + id);
        }
    }
}
