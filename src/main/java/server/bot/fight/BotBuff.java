package server.bot.fight;

import client.Character;
import client.Skill;
import constants.skills.Bishop;
import constants.skills.Evan;
import constants.skills.FPArchMage;
import constants.skills.Hero;
import constants.skills.ILArchMage;
import constants.skills.NightLord;
import client.inventory.Item;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import server.bot.Bot;
import server.bot.BotCast;
import server.bot.party.BotSummon;
import server.bot.shop.BotPotion;
import server.StatEffect;

import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/** Keeps his learned self-buff skills up. */
public final class BotBuff {
    private final Bot b;
    private final Map<Integer, Long> buffRetryAt = new ConcurrentHashMap<>();

    public BotBuff(Bot b) {
        this.b = b;
    }

    /** A buff waits until his MP after it stays over this share of his max; BotHeal drinks MP up to it. */
    public static final int MP_FLOOR_PCT = 30;

    public static boolean low(int cur, int max, int pct) {
        return cur * 100L < (long) max * pct;
    }

    private static final int LOOK_MS = 300; // he glances at his buff icons this often, not every frame (behaviour)
    private long lookAt;

    /** Keeps his learned buff skills up through the real skill-use handler, without dipping MP below the potion line. */
    public void tick(long now) {
        if (!b.can(BotGate.Action.SKILL) || !BotCast.ready(b.bot, now) || now < lookAt) {
            return;
        }
        lookAt = now + LOOK_MS;
        java.awt.Point pos = b.bot.getPosition();
        boolean fighting = b.bot.getMap() != null && !b.target.inBox(b.bot.getMap(), new java.awt.Rectangle(pos.x - FIGHT_PX, pos.y - FIGHT_PX / 2, 2 * FIGHT_PX, FIGHT_PX), pos, 1).isEmpty();
        Skill sk = nextBuff(b.bot, b.style, b.castMp, id -> buffRetryAt.getOrDefault(id, 0L) > now, why -> b.note("buff", why), fighting);
        if (sk != null) {
            cast(sk, now);
        }
    }

    /** One learned skill cast now through the skill-use handler (a buff a bot casts only where it needs it, Dark Sight in Ludi PQ); false when he cannot. */
    public boolean cast(int skillId, long now) {
        Skill sk = client.SkillFactory.getSkill(skillId);
        if (sk == null || b.bot.getSkillLevel(sk) <= 0 || !b.can(BotGate.Action.SKILL) || !BotCast.ready(b.bot, now) || b.bot.getMp() < sk.getEffect(b.bot.getSkillLevel(sk)).getMpCon()) {
            return false;
        }
        cast(sk, now);
        return true;
    }

    private static final net.server.channel.handlers.CancelBuffHandler DISMISS = new net.server.channel.handlers.CancelBuffHandler();

    /** The client's right-click on a buff icon. */
    public static void dismiss(Character chr, int skillId) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(skillId);
        DISMISS.handlePacket(server.bot.BotPackets.in(o), chr.getClient());
    }

    /** Dismisses the skill that gives him this stat now, his own or a party member's; a potion's stays. */
    public static void dismiss(Character chr, client.BuffStat stat) {
        int id = chr.getBuffedValue(stat) == null ? -1 : chr.getBuffSource(stat);
        if (id > 0 && id != constants.skills.GM.HIDE && id != constants.skills.SuperGM.HIDE && client.SkillFactory.getSkill(id) != null) {
            dismiss(chr, id);
        }
    }

    /** A speed skill (Haste, Nimble Feet, Wind Walk) has no place in a town or the Free Market. */
    public static boolean townBars(Character chr, StatEffect e) {
        return chr.getMap() != null && chr.getMap().isTown() && e.getStatups().stream().anyMatch(p -> p.getLeft() == client.BuffStat.SPEED);
    }

    private void cast(Skill sk, long now) {
        int lv = b.bot.getSkillLevel(sk);
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0);
        o.writeInt(sk.getId());
        o.writeByte(lv);
        BotCast.send(b.bot, o, now);
        boolean up = sk.getId() == Evan.RECOVERY_AURA || b.bot.hasBuffFromSourceid(sk.getId());
        b.stats.skill(sk.getId(), sk.getEffect(lv).getMpCon(), 0);
        Bot.log.info("[bot] buff: cast skill {} lv{}{}", sk.getId(), lv, up ? " ok" : " had no effect, retry in 30s"); // every cast, never deduplicated
        if (!up) {
            buffRetryAt.put(sk.getId(), now + 30_000);
        }
        Item w = b.weapon();
        BotTiming.Move mv = BotTiming.cast(sk.getId(), w == null ? 0 : w.getItemId(), b.bot.getLevel(), b.attackSpeed(w));
        b.swingUntil = now + Math.max(BotCast.GAP_MS, mv == null ? 0 : mv.totalMs()); // still while the next cast waits out the gap
    }

    /** Every stat the buff gives is already up at least as high from another skill: the charges and boosters replace each other, so casting one only swaps it for another. */
    static boolean covered(Character chr, StatEffect e) {
        for (var p : e.getStatups()) {
            Integer up = chr.getBuffedValue(p.getLeft());
            if (up == null || up < p.getRight()) {
                return false;
            }
        }
        return true;
    }

    /** First learned self-buff (duration and buff stats in its data, any class) that is not up and that he can pay for without dipping under the potion line. */
    static Skill nextBuff(Character chr, BotStyle st, int castMp, IntPredicate skipped, Consumer<String> why) {
        return nextBuff(chr, st, castMp, skipped, why, false);
    }

    /** A burst a player casts when the mobs are on him, not on the way: Infinity (long cooldown), Enrage (spends the orbs), Shadow Stars (spends stars). */
    private static final Set<Integer> COMBAT = Set.of(FPArchMage.INFINITY, ILArchMage.INFINITY, Bishop.INFINITY, Hero.ENRAGE, NightLord.SHADOW_STARS, constants.skills.Aran.COMBO_DRAIN, constants.skills.Aran.COMBO_BARRIER);
    private static final int FIGHT_PX = 400; // mobs this close: he is fighting (behaviour)

    /** Whether a combat buff pays now: Enrage at full orbs (CloseRangeDamageHandler's cap), Shadow Stars with its stars to spare. */
    private static boolean burstReady(Character chr, int id, StatEffect e) {
        if (id == Hero.ENRAGE) {
            Integer orbs = chr.getBuffedValue(client.BuffStat.COMBO);
            Skill adv = client.SkillFactory.getSkill(Hero.ADVANCED_COMBO), combo = client.SkillFactory.getSkill(constants.skills.Crusader.COMBO);
            int adl = chr.getSkillLevel(adv), cl = chr.getSkillLevel(combo);
            StatEffect c = adl > 0 ? adv.getEffect(adl) : cl > 0 ? combo.getEffect(cl) : null;
            return orbs != null && c != null && orbs >= c.getX() + 1;
        }
        if (BotAran.comboNeeded(id) > 0) { // they spend the combo: the client lets them start at 30 / 200 hits (0x788dc6)
            return BotAran.combo(chr) >= BotAran.comboNeeded(id);
        }
        if (id == NightLord.SHADOW_STARS) {
            int stars = 0;
            for (client.inventory.Item it : chr.getInventory(client.inventory.InventoryType.USE)) {
                if (constants.inventory.ItemConstants.isThrowingStar(it.getItemId())) {
                    stars += it.getQuantity();
                }
            }
            return stars >= 2 * Math.max(1, e.getBulletConsume()); // what it spends, and as many left to throw
        }
        return true;
    }

    static Skill nextBuff(Character chr, BotStyle st, int castMp, IntPredicate skipped, Consumer<String> why, boolean fighting) {
        for (Skill sk : new ArrayList<>(chr.getSkills().keySet())) {
            int lv = chr.getSkillLevel(sk);
            StatEffect e = lv > 0 ? sk.getEffect(lv) : null;
            boolean aura = sk.getId() == Evan.RECOVERY_AURA; // a mist that gives MP back to him and his party: cast on its cooldown while MP is missing
            boolean nimble = sk.getId() % 10_000 == 1002 && server.bot.JobFamily.beginner(sk.getId() / 10_000); // owner: Nimble Feet (10 MP) whenever it is off, unless Haste or more speed is up (covered)
            nimble |= e != null && e.getStatups().stream().anyMatch(p -> p.getLeft() == client.BuffStat.MAGIC_GUARD); // Magic Guard is a mage's life: at a boss his MP never climbs back over the line, and without it he died at Alishar
            if (e == null || st.excludes(chr, sk.getId()) || BotSummon.isSummon(sk.getId()) || e.getDuration() <= 0 || !aura && e.getStatups().isEmpty() || aura && chr.getMp() >= chr.getCurrentMaxMp() || e.isMonsterRiding() || chr.hasBuffFromSourceid(sk.getId())
                    || chr.skillIsCooling(sk.getId()) || skipped.test(sk.getId()) || !aura && covered(chr, e) || !BotSummon.hasReagent(chr, sk.getId(), lv)
                    || COMBAT.contains(sk.getId()) && (!fighting || !burstReady(chr, sk.getId(), e))
                    || townBars(chr, e)
                    || chr.getMp() < e.getMpCon() || !nimble && chr.getMp() - e.getMpCon() < BotPotion.mpLine(castMp, chr.getCurrentMaxMp())) {
                continue;
            }
            if (!nimble && low(chr.getMp() - e.getMpCon(), chr.getCurrentMaxMp(), MP_FLOOR_PCT) || e.getHpCon() > 0 && low(chr.getHp() - e.getHpCon(), chr.getCurrentMaxHp(), 50)) {
                why.accept("buff " + sk.getId() + " waits: no MP/HP above the potion line");
                continue;
            }
            return sk;
        }
        return null;
    }
}
