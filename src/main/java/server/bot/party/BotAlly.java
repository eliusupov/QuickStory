package server.bot.party;

import client.BuffStat;
import client.Character;
import client.Disease;
import client.Skill;
import client.SkillFactory;
import constants.skills.Bishop;
import constants.skills.Evan;
import constants.skills.Cleric;
import constants.skills.Priest;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.Server;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import server.bot.Bot;
import server.bot.BotCast;
import server.bot.BotPackets;
import server.bot.fight.BotBuff;
import server.bot.fight.BotGate;
import server.StatEffect;
import tools.Pair;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Casting on party members through the real SpecialMoveHandler: Heal, Dispel, Resurrection and the branch's party buffs
 * (Bless, Holy Symbol, Hyper Body, Sharp Eyes, Haste, Meditation, Rage, Speed Infusion, Maple Warrior ...).
 * The server applies a party skill to every party member on the map (StatEffect.applyBuff); the box here is only who he looks at.
 */
public final class BotAlly {
    private static final Logger log = LoggerFactory.getLogger(BotAlly.class);
    private static final long RETRY_MS = 30_000;
    /** What Character.dispelDebuffs removes. */
    private static final Disease[] DISPELLABLE = {Disease.CURSE, Disease.DARKNESS, Disease.POISON, Disease.SEAL, Disease.WEAKEN, Disease.SLOW};

    private static final Map<Long, Long> lastHeal = new ConcurrentHashMap<>();
    private static final Map<Long, Long> dispelSeen = new ConcurrentHashMap<>();
    private static final Map<Long, Long> deadSeen = new ConcurrentHashMap<>();
    private static final Map<Long, Long> retryAt = new ConcurrentHashMap<>();
    private static final Map<Integer, int[]> asked = new ConcurrentHashMap<>(); // bot id -> {asker id, skill}, cast on his next tick
    private static final Map<String, String> SHORT = Map.of("hs", "holy symbol", "se", "sharp eyes", "hb", "hyper body", "mw", "maple warrior", "res", "resurrection", "rez", "resurrection");

    private BotAlly() {
    }

    /** bot-playstyles.md param names, one to one (careful column). Heal / Dispel / Resurrection values are 0 outside the Cleric branch (unlisted = 0). */
    record Role(List<Integer> partyBuffs, int partyBuffReachXPx, int partyBuffReachYPx, boolean partyBuffAllyCheck, int buffRecastMarginS,
                int healPartyHpPct, int healMinMembersBelow, int healMinGapMs, int dispelReactMs, int resurrectReactMs) {
        static final Role NONE = new Role(List.of(), 300, 200, true, 20, 0, 0, 0, 0, 0);

        static Role of(int job) {
            return switch (job / 10) {
                case 11 -> buffs(20, 1101006, 1121000);
                case 12 -> buffs(20, 1221000);
                case 13 -> buffs(40, 1301007, 1301006, 1321000);
                case 21 -> buffs(20, 2101001, 2121000);
                case 22 -> buffs(20, 2201001, 2221000);
                case 23 -> new Role(List.of(2301004, 2311003, 2321000), 300, 200, true, 20, 65, 1, 2000, 800, 1500);
                case 31 -> buffs(20, 3121000, 3121002);
                case 32 -> buffs(20, 3221000, 3221002);
                case 41 -> buffs(20, 4101004, 4111001, 4121000);
                case 42 -> buffs(20, 4201003, 4221000);
                case 51 -> buffs(20, 5121000, 5121009);
                case 52 -> buffs(20, 5221000);
                case 111 -> buffs(20, 11101003);
                case 121 -> buffs(20, 12101000);
                case 141 -> buffs(20, 14101003);
                case 151 -> buffs(20, 15111005);
                case 221 -> new Role(List.of(22171000), 300, 200, true, 20, 0, 0, 0, 0, 1500); // Maple Warrior; Soul Stone raises a dead party member
                default -> NONE;
            };
        }

        private static Role buffs(int marginS, int... ids) {
            return new Role(java.util.Arrays.stream(ids).boxed().toList(), 300, 200, true, marginS, 0, 0, 0, 0, 0);
        }

        boolean serves(int skillId) {
            return partyBuffs.contains(skillId) || skillId == Cleric.HEAL || skillId == Priest.DISPEL || skillId == Bishop.RESURRECTION || skillId == Evan.SOUL_STONE;
        }
    }

    record Pick(int skill, int level) {
    }

    /** At most one cast per call; true when he cast. */
    public static boolean tick(Bot b, long now) {
        Character me = b.bot();
        if (me == null || !b.can(BotGate.Action.SKILL) || !BotCast.ready(me, now)) {
            return false;
        }
        int[] a = asked.remove(me.getId());
        Character asker = a == null ? null : me.getMap().getCharacterById(a[0]);
        if (asker != null && request(b, asker, a[1], now)) {
            return true;
        }
        Pick p = pick(me, Role.of(me.getJob().getId()), now);
        return p != null && cast(b, p, now);
    }

    /** A chat line naming one of his party skills ("holy symbol", "hs", "heal", "bless me"), or "buff" for the first one the asker lacks: queued for his next tick. */
    public static boolean ask(Bot b, Character asker, String text) {
        Character me = b.bot();
        if (me == null) {
            return false;
        }
        String t = " " + text.toLowerCase().replaceAll("[^a-z]+", " ") + " ";
        for (Map.Entry<String, String> e : SHORT.entrySet()) {
            t = t.replace(" " + e.getKey() + " ", " " + e.getValue() + " ");
        }
        Role r = Role.of(me.getJob().getId());
        List<Integer> ids = new ArrayList<>(r.partyBuffs());
        if (r.healPartyHpPct() > 0) {
            ids.addAll(List.of(Cleric.HEAL, Priest.DISPEL, Bishop.RESURRECTION));
        }
        Integer pick = null;
        for (int id : ids) {
            String n = SkillFactory.getSkillName(id);
            if (me.getSkillLevel(id) > 0 && n != null && t.contains(" " + n.toLowerCase().replaceAll("[^a-z]+", " ").trim() + " ")) {
                pick = id;
                break;
            }
        }
        if (pick == null && t.contains(" buff")) {
            pick = r.partyBuffs().stream().filter(id -> me.getSkillLevel(id) > 0 && !asker.hasBuffFromSourceid(id)).findFirst().orElse(null);
        }
        if (pick != null) {
            asked.put(me.getId(), new int[]{asker.getId(), pick});
        }
        return pick != null;
    }

    /** A buff or heal an ally asked for ("bless me"): cast when learned, payable and the asker is a living party member in reach (a dead one only for Resurrection). */
    static boolean request(Bot b, Character asker, int skillId, long now) {
        Character me = b.bot();
        Role r = me == null ? Role.NONE : Role.of(me.getJob().getId());
        if (!r.serves(skillId) || asker == me || !b.can(BotGate.Action.SKILL) || !me.isAlive() || me.getParty() == null || !me.getParty().equals(asker.getParty())
                || asker.getMap() != me.getMap() || asker.isAlive() == (skillId == Bishop.RESURRECTION || skillId == Evan.SOUL_STONE)) {
            return false;
        }
        StatEffect e = effect(me, skillId, now);
        if (e == null || !inBox(me, e, asker, r) || !pays(me, e, false)) {
            return false;
        }
        return cast(b, new Pick(skillId, me.getSkillLevel(SkillFactory.getSkill(skillId))), now);
    }

    /** The decision alone: priority Resurrection, Heal, Dispel, then the branch's party buffs; null when nobody needs anything or he cannot pay. */
    static Pick pick(Character me, Role r, long now) {
        if (me.getParty() == null || !me.isAlive()) {
            return null;
        }
        List<Character> allies = me.getPartyMembersOnSameMap();
        allies.removeIf(a -> a == me);
        Pick p = resurrect(me, r, allies, now);
        if (p == null) {
            p = heal(me, r, allies, now);
        }
        if (p == null) {
            p = dispel(me, r, allies, now);
        }
        return p != null ? p : buff(me, r, allies, now);
    }

    private static Pick resurrect(Character me, Role r, List<Character> allies, long now) {
        int rez = me.getSkillLevel(Evan.SOUL_STONE) > 0 ? Evan.SOUL_STONE : Bishop.RESURRECTION;
        StatEffect e = effect(me, rez, now);
        Pick found = null;
        for (Character a : allies) {
            long k = key(me, a.getId());
            if (a.isAlive() || e == null || !inBox(me, e, a, r)) {
                deadSeen.remove(k);
            } else if (ripe(deadSeen, k, now, r.resurrectReactMs()) && found == null && pays(me, e, false)) {
                found = new Pick(rez, me.getSkillLevel(SkillFactory.getSkill(rez)));
            }
        }
        return found;
    }

    private static Pick heal(Character me, Role r, List<Character> allies, long now) {
        StatEffect e = effect(me, Cleric.HEAL, now);
        if (e == null || r.healPartyHpPct() <= 0 || now - lastHeal.getOrDefault((long) me.getId(), Long.MIN_VALUE / 2) < r.healMinGapMs() || !pays(me, e, false)) {
            return null;
        }
        int below = hurt(me, r) ? 1 : 0;
        for (Character a : allies) {
            below += a.isAlive() && inBox(me, e, a, r) && hurt(a, r) ? 1 : 0;
        }
        return below >= Math.max(1, r.healMinMembersBelow()) ? new Pick(Cleric.HEAL, me.getSkillLevel(SkillFactory.getSkill(Cleric.HEAL))) : null;
    }

    private static boolean hurt(Character c, Role r) {
        return c.getHp() * 100L < (long) r.healPartyHpPct() * c.getCurrentMaxHp();
    }

    private static Pick dispel(Character me, Role r, List<Character> allies, long now) {
        StatEffect e = effect(me, Priest.DISPEL, now);
        Pick found = null;
        for (Character a : allies) {
            long k = key(me, a.getId());
            if (e == null || !a.isAlive() || !inBox(me, e, a, r) || java.util.Arrays.stream(DISPELLABLE).noneMatch(a::hasDisease)) {
                dispelSeen.remove(k);
            } else if (ripe(dispelSeen, k, now, r.dispelReactMs()) && found == null && pays(me, e, false)) {
                found = new Pick(Priest.DISPEL, me.getSkillLevel(SkillFactory.getSkill(Priest.DISPEL)));
            }
        }
        return found;
    }

    private static Pick buff(Character me, Role r, List<Character> allies, long now) {
        if (!r.partyBuffAllyCheck()) {
            return null;
        }
        for (int id : r.partyBuffs()) {
            StatEffect e = effect(me, id, now);
            if (e == null || e.getDuration() <= 0 || !pays(me, e, true)) {
                continue;
            }
            for (Character a : allies) {
                if (a.isAlive() && inBox(me, e, a, r) && lacks(a, id, e, r)) {
                    return new Pick(id, me.getSkillLevel(SkillFactory.getSkill(id)));
                }
            }
        }
        return null;
    }

    /** No buff from this skill, or under the recast margin of its run time. */
    private static boolean lacks(Character ally, int id, StatEffect e, Role r) {
        if (!ally.hasBuffFromSourceid(id)) {
            return true;
        }
        List<Pair<BuffStat, Integer>> ups = e.getStatups();
        Long start = ups.isEmpty() ? null : ally.getBuffedStarttime(ups.get(0).getLeft());
        return start != null && r.buffRecastMarginS() > 0
                && start + e.getDuration() - Server.getInstance().getCurrentTime() < r.buffRecastMarginS() * 1000L;
    }

    private static boolean cast(Bot b, Pick p, long now) {
        if (!BotCast.ready(b.bot(), now)) {
            return false;
        }
        Character me = b.bot();
        int mp = me.getMp();
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(0); // tick
        o.writeInt(p.skill());
        o.writeByte(p.level());
        o.writeShort(0); // the two bytes the owner's client sends after the level on Nimble Feet (client-truth.log); other skills unconfirmed
        BotCast.send(me, o, now);
        b.swingUntil = Math.max(b.swingUntil, now + BotCast.GAP_MS);
        boolean done = me.getMp() < mp;
        log.info("[bot] ally: cast skill {} lv{}{}", p.skill(), p.level(), done ? " ok" : " had no effect, retry in 30s");
        if (!done) {
            retryAt.put(key(me, p.skill()), now + RETRY_MS);
        } else if (p.skill() == Cleric.HEAL) {
            lastHeal.put((long) me.getId(), now);
        }
        return done;
    }

    /** The learned, off-cooldown, not recently refused effect of a skill; null otherwise. */
    private static StatEffect effect(Character me, int id, long now) {
        Skill sk = SkillFactory.getSkill(id);
        int lv = sk == null ? 0 : me.getSkillLevel(sk);
        if (lv <= 0 || me.skillIsCooling(id) || retryAt.getOrDefault(key(me, id), 0L) > now) {
            return null;
        }
        return sk.getEffect(lv);
    }

    /** Buffs keep MP over the same 30% line as BotBuff.nextBuff; heals, dispels, resurrections and requests only need to be payable. */
    private static boolean pays(Character me, StatEffect e, boolean keepLine) {
        int mp = me.getMp() - e.getMpCon();
        return mp >= 0 && (!keepLine || !BotBuff.low(mp, me.getCurrentMaxMp(), 30))
                && (e.getHpCon() == 0 || !BotBuff.low(me.getHp() - e.getHpCon(), me.getCurrentMaxHp(), 50));
    }

    /** The skill's own box (lt / rb mirrored by facing, as StatEffect does), else the profile's reach. */
    static boolean inBox(Character me, StatEffect e, Character ally, Role r) {
        Point lt = e.getLt(), rb = e.getRb();
        int x1 = -r.partyBuffReachXPx(), x2 = r.partyBuffReachXPx(), y1 = -r.partyBuffReachYPx(), y2 = r.partyBuffReachYPx();
        if (lt != null && rb != null) {
            x1 = me.isFacingLeft() ? lt.x : -rb.x;
            x2 = me.isFacingLeft() ? rb.x : -lt.x;
            y1 = lt.y;
            y2 = rb.y;
        }
        Point p = me.getPosition();
        return new Rectangle(p.x + x1, p.y + y1, x2 - x1, y2 - y1).contains(ally.getPosition());
    }

    private static boolean ripe(Map<Long, Long> seen, long key, long now, int delayMs) {
        return now - seen.computeIfAbsent(key, k -> now) >= delayMs;
    }

    private static long key(Character me, int other) {
        return ((long) me.getId() << 32) | (other & 0xffffffffL);
    }
}
