package server.bot.fight;

import client.Character;
import client.Skill;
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

    public static boolean low(int cur, int max, int pct) {
        return cur * 100L < (long) max * pct;
    }

    /** Keeps his learned buff skills up through the real skill-use handler, without dipping MP below the potion line. */
    public void tick(long now) {
        if (!b.can(BotGate.Action.SKILL) || !BotCast.ready(b.bot, now)) {
            return;
        }
        Skill sk = nextBuff(b.bot, b.style, b.castMp, id -> buffRetryAt.getOrDefault(id, 0L) > now, why -> b.note("buff", why));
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

    private void cast(Skill sk, long now) {
        int lv = b.bot.getSkillLevel(sk);
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0);
        o.writeInt(sk.getId());
        o.writeByte(lv);
        BotCast.send(b.bot, o, now);
        boolean up = b.bot.hasBuffFromSourceid(sk.getId());
        b.stats.skill(sk.getId(), sk.getEffect(lv).getMpCon(), 0);
        Bot.log.info("[bot] buff: cast skill {} lv{}{}", sk.getId(), lv, up ? " ok" : " had no effect, retry in 30s"); // every cast, never deduplicated
        if (!up) {
            buffRetryAt.put(sk.getId(), now + 30_000);
        }
        Item w = b.weapon();
        BotTiming.Move mv = BotTiming.cast(sk.getId(), w == null ? 0 : w.getItemId(), b.bot.getLevel(), b.attackSpeed(w));
        b.swingUntil = now + Math.max(BotCast.GAP_MS, mv == null ? 0 : mv.totalMs()); // still while the next cast waits out the gap
    }

    /** First learned self-buff (duration and buff stats in its data, any class) that is not up and that he can pay for without dipping under the potion line. */
    static Skill nextBuff(Character chr, BotStyle st, int castMp, IntPredicate skipped, Consumer<String> why) {
        for (Skill sk : new ArrayList<>(chr.getSkills().keySet())) {
            int lv = chr.getSkillLevel(sk);
            StatEffect e = lv > 0 ? sk.getEffect(lv) : null;
            if (e == null || st.excludes(chr, sk.getId()) || BotSummon.isSummon(sk.getId()) || e.getDuration() <= 0 || e.getStatups().isEmpty() || e.isMonsterRiding() || chr.hasBuffFromSourceid(sk.getId())
                    || chr.skillIsCooling(sk.getId()) || skipped.test(sk.getId())
                    || chr.getMp() - e.getMpCon() < BotPotion.mpLine(castMp, chr.getCurrentMaxMp())) {
                continue;
            }
            if (low(chr.getMp() - e.getMpCon(), chr.getCurrentMaxMp(), 30) || e.getHpCon() > 0 && low(chr.getHp() - e.getHpCon(), chr.getCurrentMaxHp(), 50)) {
                why.accept("buff " + sk.getId() + " waits: no MP/HP above the potion line");
                continue;
            }
            return sk;
        }
        return null;
    }
}
