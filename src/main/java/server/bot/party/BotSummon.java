package server.bot.party;

import client.Character;
import client.Skill;
import client.SkillFactory;
import client.inventory.Item;
import constants.inventory.ItemConstants;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.SummonDamageHandler;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.Bot;
import server.bot.BotCast;
import server.bot.BotPackets;
import server.bot.fight.BotBuff;
import server.bot.fight.BotFight;
import server.bot.fight.BotGate;
import server.bot.fight.BotTiming;
import server.bot.move.BotNav;
import server.bot.shop.BotPotion;
import server.StatEffect;
import server.life.ElementalEffectiveness;
import server.life.Monster;
import server.maps.MapleMap;
import server.maps.Summon;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/** Summons: cast through the real SpecialMoveHandler, attacks through the real SummonDamageHandler (v84 client CSummoned::TryDoingAttackManual 0x7c99cf). */
public final class BotSummon {
    private static final SummonDamageHandler ATTACK = new SummonDamageHandler();
    private static final net.server.channel.handlers.CancelBuffHandler DISMISS = new net.server.channel.handlers.CancelBuffHandler();
    private static final int PUPPET_MIN_MOBS = 4; // careful column of bot-playstyles.md; BotStyle has no field for these two yet
    private static final int PUPPET_OFFSET_PX = 100;
    private static final int RETRY_MS = 30_000;
    private static final int ACTION = 4; // attack1 (client 0x7c9a7d: action starts at 4, the loader gets action - 4)
    private static final Set<Integer> STATIONARY = Set.of(3111002, 3211002, 13111004, 5211001, 5220002);
    /** The client decides magic vs physical by skill id (loader 0x7d2709): Elquines, Ifrit, Summon Dragon, Bahamut, Flame, Cygnus Ifrit. */
    private static final Set<Integer> MAGIC = Set.of(2121005, 2221005, 2311006, 2321003, 12001004, 12111004);
    private static final double ROLL_K = 3.0000003000000306e-08;
    private static final double MASTERY_K = 0.009000000000000001;

    /** Skill.wz summon node: the attack range box (null: the summon does not attack), attackAfter, the attack animation length, mobCount. */
    record Info(boolean summon, Point lt, Point rb, int attackAfter, int animMs, int mobCount) {
    }

    private static final Info NOT = new Info(false, null, null, 0, 0, 0);
    private static final Map<Integer, Info> INFO = new ConcurrentHashMap<>();
    private static final Map<Summon, Long> LAST = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<Character, Map<Integer, Long>> RETRY = Collections.synchronizedMap(new WeakHashMap<>());

    private BotSummon() {
    }

    public static boolean isSummon(int skillId) {
        return info(skillId).summon();
    }

    static Info info(int skillId) {
        return INFO.computeIfAbsent(skillId, BotSummon::load);
    }

    private static Data skill(int id) {
        Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
        return job == null ? null : job.getChildByPath("skill/" + id);
    }

    private static Info load(int id) {
        Data sk = skill(id);
        Data node = sk == null ? null : sk.getChildByPath("summon");
        if (node == null) {
            return NOT;
        }
        Data atk = node.getChildByPath("attack1");
        Data lt = atk == null ? null : atk.getChildByPath("info/range/lt");
        Data rb = atk == null ? null : atk.getChildByPath("info/range/rb");
        int anim = 0;
        if (atk != null) {
            for (Data frame : atk) {
                anim += DataTool.getIntConvert("delay", frame, 0);
            }
        }
        return new Info(true, lt == null || rb == null ? null : (Point) lt.getData(), lt == null || rb == null ? null : (Point) rb.getData(),
                atk == null ? 0 : DataTool.getIntConvert("info/attackAfter", atk, 0), anim, atk == null ? 0 : DataTool.getIntConvert("info/mobCount", atk, 0));
    }

    private static final Map<Long, int[]> LEVEL = new ConcurrentHashMap<>();

    /** Skill.wz level node, read once: itemCon, itemConNo, mastery (0 when absent). */
    private static int[] level(int id, int lv) {
        return LEVEL.computeIfAbsent((long) id << 32 | lv & 0xFFFFFFFFL, k -> {
            Data sk = skill(id);
            Data lvl = sk == null ? null : sk.getChildByPath("level/" + lv);
            return lvl == null ? new int[3] : new int[]{DataTool.getIntConvert("itemCon", lvl, 0), DataTool.getIntConvert("itemConNo", lvl, 0), DataTool.getIntConvert("mastery", lvl, 0)};
        });
    }

    /** One summon step of a bot: upkeep casts (true: the tick is spent on a cast) and the attacks of the summons he has out. */
    public static boolean tick(Bot b, long now) {
        Character bot = b.bot;
        MapleMap map = bot.getMap();
        if (map == null || !bot.isAlive()) {
            return false;
        }
        if (map.isTown()) { // no summons out in town: dismissed like a right-click on the buff icon, never recast there
            for (Summon sm : new ArrayList<>(bot.getSummonsValues())) {
                OutPacket o = new ByteBufOutPacket();
                o.writeInt(sm.getSkill());
                DISMISS.handlePacket(BotPackets.in(o), bot.getClient());
            }
            return false;
        }
        Point pos = bot.getPosition();
        attack(b, map, pos, now);
        return now >= b.swingUntil && b.can(BotGate.Action.SKILL) && BotCast.ready(bot, now) && upkeep(b, map, pos, now);
    }

    private static boolean upkeep(Bot b, MapleMap map, Point pos, long now) {
        Character bot = b.bot;
        for (Skill sk : new ArrayList<>(bot.getSkills().keySet())) {
            int id = sk.getId();
            int lv = bot.getSkillLevel(sk);
            if (lv <= 0 || !isSummon(id) || bot.getSummonByKey(id) != null || bot.skillIsCooling(id) || retry(bot).getOrDefault(id, 0L) > now) {
                continue;
            }
            StatEffect e = sk.getEffect(lv);
            if (e == null || bot.getMp() - e.getMpCon() < BotPotion.mpLine(0, bot.getCurrentMaxMp()) || BotBuff.low(bot.getMp() - e.getMpCon(), bot.getCurrentMaxMp(), 30) || !hasReagent(bot, id, lv)) {
                continue;
            }
            Point at = pos;
            if (STATIONARY.contains(id)) {
                at = puppetSpot(b, map, pos);
                if (at == null) {
                    continue;
                }
            }
            OutPacket o = new ByteBufOutPacket();
            o.writeInt(0);
            o.writeInt(id);
            o.writeByte(lv);
            o.writeShort(at.x);
            o.writeShort(at.y);
            o.writeByte(0); // the byte after the position: the handler needs 5 bytes there, its meaning is unconfirmed
            BotCast.send(bot, o, now);
            boolean out = bot.getSummonByKey(id) != null;
            Bot.log.info("[bot] summon: cast skill {} lv{} at {},{}{}", id, lv, at.x, at.y, out ? " ok" : " had no effect, retry in 30s");
            if (!out) {
                retry(bot).put(id, now + RETRY_MS);
            }
            Item w = b.weapon();
            BotTiming.Move mv = BotTiming.cast(id, w == null ? 0 : w.getItemId(), bot.getLevel(), b.attackSpeed(w));
            b.swingUntil = now + Math.max(BotCast.GAP_MS, mv == null ? 0 : mv.totalMs());
            return true;
        }
        return false;
    }

    private static Map<Integer, Long> retry(Character bot) {
        return RETRY.computeIfAbsent(bot, c -> new ConcurrentHashMap<>());
    }

    /** He has learned a skill that uses up `item` (Summoning Rock: Silver Hawk, Golden Eagle, Summon Dragon, Shadow Partner). */
    public static boolean consumes(Character bot, int item) {
        for (Skill sk : new ArrayList<>(bot.getSkills().keySet())) {
            int lv = bot.getSkillLevel(sk);
            if (lv > 0 && level(sk.getId(), lv)[0] == item && level(sk.getId(), lv)[1] > 0) {
                return true;
            }
        }
        return false;
    }

    public static boolean hasReagent(Character bot, int id, int lv) {
        int[] lvl = level(id, lv);
        int item = lvl[0];
        int count = lvl[1];
        return count == 0 || bot.getInventory(ItemConstants.getInventoryType(item)).countById(item) >= count;
    }

    /** Puppet: on the mobs' side of him, `puppet_offset_px` away, once enough mobs stand on his platform; null: not now. */
    private static Point puppetSpot(Bot b, MapleMap map, Point pos) {
        BotNav nav = BotNav.of(map);
        List<Monster> mobs = new ArrayList<>(b.target.inBox(map, new Rectangle(pos.x - 400, pos.y - 120, 800, 240), pos, 99));
        mobs.removeIf(m -> nav != null && nav.platformAt(m.getPosition()) != nav.platformAt(pos));
        if (mobs.size() < PUPPET_MIN_MOBS) {
            return null;
        }
        int side = mobs.get(0).getPosition().x < pos.x ? -1 : 1;
        Point spot = new Point(pos.x + side * PUPPET_OFFSET_PX, pos.y);
        return nav != null && nav.platformAt(spot) != nav.platformAt(pos) ? pos : spot;
    }

    private static void attack(Bot b, MapleMap map, Point pos, long now) {
        Character bot = b.bot;
        if (!b.can(BotGate.Action.ATTACK)) {
            return;
        }
        for (Summon s : new ArrayList<>(bot.getSummonsValues())) {
            Info in = info(s.getSkill());
            if (in.lt() == null) {
                continue;
            }
            long last = LAST.computeIfAbsent(s, k -> now);
            if (now - last < Math.max(in.attackAfter(), in.animMs())) { // interval: attackAfter, or the attack animation when that is longer (unconfirmed)
                continue;
            }
            Point at = s.isStationary() ? s.getPosition() : pos; // a following summon is taken to be at the owner (no MOVE_SUMMON is sent)
            List<Monster> mobs = target(b, map, in, at, Math.max(1, in.mobCount() > 0 ? in.mobCount() : effect(s).getMobCount()));
            if (mobs.isEmpty()) {
                continue;
            }
            LAST.put(s, now);
            send(b, s, in, at, pos, mobs, now);
        }
    }

    private static StatEffect effect(Summon s) {
        return SkillFactory.getSkill(s.getSkill()).getEffect(s.getSkillLevel());
    }

    /** The mobs inside the range box facing the side that holds the most of them (the nearer one on a tie). */
    private static List<Monster> target(Bot b, MapleMap map, Info in, Point at, int cap) {
        List<Monster> best = List.of();
        for (boolean left : new boolean[]{true, false}) {
            List<Monster> hit = b.target.inBox(map, box(at, left, in.lt(), in.rb()), at, cap);
            if (hit.size() > best.size() || !hit.isEmpty() && hit.size() == best.size()
                    && Math.abs(hit.get(0).getPosition().x - at.x) < Math.abs(best.get(0).getPosition().x - at.x)) {
                best = hit;
            }
        }
        return best;
    }

    static Rectangle box(Point at, boolean left, Point lt, Point rb) {
        return left ? new Rectangle(at.x + lt.x, at.y + lt.y, rb.x - lt.x, rb.y - lt.y) : new Rectangle(at.x - rb.x, at.y + lt.y, rb.x - lt.x, rb.y - lt.y);
    }

    private static void send(Bot b, Summon s, Info in, Point at, Point owner, List<Monster> mobs, long now) {
        Character bot = b.bot;
        boolean left = mobs.get(0).getPosition().x < at.x;
        StatEffect fx = effect(s);
        boolean magic = MAGIC.contains(s.getSkill());
        int mastery = level(s.getSkill(), s.getSkillLevel())[2];
        Item w = b.weapon();
        List<Target> targets = new ArrayList<>();
        for (Monster mob : mobs) {
            int[] r = {ThreadLocalRandom.current().nextInt(), ThreadLocalRandom.current().nextInt(), ThreadLocalRandom.current().nextInt()};
            ElementalEffectiveness eff = mob.getStats().getEffectiveness(SkillFactory.getSkill(s.getSkill()).getElement());
            int state = eff == ElementalEffectiveness.IMMUNE ? 1 : eff == ElementalEffectiveness.STRONG ? 2 : eff == ElementalEffectiveness.WEAK ? 3 : 0;
            int eva = BotFight.mob(mob.getId())[0];
            int dmg = magic
                    ? magic(bot.getLevel(), bot.getTotalInt(), bot.getTotalLuk(), bot.getTotalMagic(), mastery, fx.getMatk(), mob.getLevel(), eva, state, r)
                    : physical(bot.getJob().getId(), bot.getLevel(), bot.getTotalStr(), bot.getTotalDex(), bot.getTotalLuk(), BotFight.accuracy(bot, BotFight.masterySkill(bot, w == null ? 0 : w.getItemId())[1]), fx.getWatk(), mob.getLevel(), eva, state, r);
            int n = mob.getStats().hitAnimations();
            targets.add(new Target(mob.getObjectId(), mob.getId(), mob.getPosition(), in.attackAfter(), dmg, n <= 0 ? 0xFF : 6 + Bot.rng().nextInt(n),
                    BotPackets.foreAction(mob.getStance(), mob.getStats().getFixedStance() != 0), 0, 0));
        }
        ATTACK.handlePacket(BotPackets.in(packet(s.getObjectId(), (int) now, left, owner, at, targets)), bot.getClient());
        Bot.log.info("[bot] summon: skill {} hits {} mob(s), damage {}", s.getSkill(), targets.size(), targets.stream().map(t -> String.valueOf(t.damage())).toList());
    }

    /** One mob of a summon attack; hitAction, foreAction, frame and stat are the animation bytes, hit and cur are where the client saw the mob. */
    record Target(int oid, int mobId, Point pos, int delayMs, int damage, int hitAction, int foreAction, int frame, int stat) {
    }

    /**
     * SUMMON_ATTACK body (no opcode), v84 CSummoned::TryDoingAttackManual send block 0x7cafcd, laid out as SummonDamageHandler reads it. Unconfirmed (no summon
     * in the owner's logs): summonId is the summon's object id (the export says owner id, the server compares object ids), the four dr words 0xFFFFFFFF as in
     * player attacks, dwKey / crc32 / skillCRC random, templateId first of the per-mob bytes, frame and stat 0, hit position = mob position, tDelay = attackAfter.
     */
    static OutPacket packet(int summonId, int updateTime, boolean left, Point owner, Point summon, List<Target> targets) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(summonId);
        o.writeLong(-1);
        o.writeInt(updateTime);
        o.writeLong(-1);
        o.writeByte(ACTION | (left ? 0x80 : 0));
        o.writeInt(ThreadLocalRandom.current().nextInt());
        o.writeInt(ThreadLocalRandom.current().nextInt());
        o.writeByte(targets.size());
        o.writeShort(owner.x);
        o.writeShort(owner.y);
        o.writeShort(summon.x);
        o.writeShort(summon.y);
        for (Target t : targets) {
            o.writeInt(t.oid());
            o.writeInt(t.mobId());
            o.writeByte(t.hitAction());
            o.writeByte(t.foreAction());
            o.writeByte(t.frame());
            o.writeByte(t.stat());
            o.writePos(t.pos());
            o.writePos(t.pos());
            o.writeShort(t.delayMs());
            o.writeInt(t.damage());
        }
        o.writeInt(ThreadLocalRandom.current().nextInt());
        return o;
    }

    private static double elem(double d, int state) {
        return switch (state) {
            case 1 -> 0.0;
            case 2 -> 0.5 * d;
            case 3 -> Math.min(199999.0, Math.max(d, 1.5 * d));
            default -> d;
        };
    }

    /**
     * Summon physical hit, v84 client 0x7b6ae3 (closed form equal to the real function on 400 random inputs, 0 mismatches; re/cls-summon): miss when
     * U(0.7p, 1.3p) < avoid, p = 100 acc / (255 + 10 gap); else ((scaled x f) x 2.5 + flat) x pct / 100 with f = rnd % 10^7 x 3e-8 + 0.7, then the element state
     * of the mob (1 immune 0, 2 strong x 0.5, 3 weak x 1.5). Cygnus lines: Dawn flat DEX scaled STR, Wind flat STR scaled DEX, Night flat DEX scaled LUK,
     * Thunder flat DEX scaled STR; everyone else flat STR scaled DEX. r = the client's rolls: hit, (unused), stat; raw 32 bit. Mob immunity flags 0x120 / 0x1e8 are not modelled.
     */
    static int physical(int job, int level, int str, int dex, int luk, int acc, int pct, int mobLevel, int eva, int state, int[] r) {
        int gap = Math.max(0, mobLevel - level);
        double p = Math.max(0, Math.min(999, acc)) * 100.0 / (gap * 10.0 + 255.0);
        if (BotFight.roll(p * 0.7, p * 1.3, reduce(r[0])) < Math.max(0, Math.min(999, eva))) {
            return 0;
        }
        int g = job % 1000 / 100;
        int flat = str;
        int scaled = dex;
        if (job / 1000 == 1 && (g == 1 || g == 4 || g == 5)) {
            flat = dex;
            scaled = g == 4 ? luk : str;
        }
        double f = reduce(r[2]) * ROLL_K + 0.7;
        return (int) elem(((scaled * f) * 2.5 + flat) * pct * 0.01, state);
    }

    private static int reduce(int r) {
        return Integer.remainderUnsigned(r, BotFight.ROLL);
    }

    /**
     * Summon magic hit, v84 client 0x7b6ee5 (closed form equal to the real function on 400 random inputs, 0 mismatches; re/cls-summon): miss when
     * U(0.5p, 1.2p) < avoid, p = 100 x 5 (INT / 10 + LUK / 10) / (255 + 10 gap); else ((0.058 mad)^2 + INT / 2 + 3.3 u) x pct / 100, u = U(mad x f, mad),
     * f = (mastery x 5 + 10) x 0.009, mad clamped 0..1999; then the element state. r = hit, (unused), stat.
     */
    static int magic(int level, int intl, int luk, int mad, int mastery, int pct, int mobLevel, int eva, int state, int[] r) {
        int gap = Math.max(0, mobLevel - level);
        double p = 5 * (intl / 10 + luk / 10) * 100.0 / (gap * 10.0 + 255.0);
        if (BotFight.roll(p * 0.5, p * 1.2, reduce(r[0])) < Math.max(0, Math.min(999, eva))) {
            return 0;
        }
        int mx = Math.max(0, Math.min(1999, mad));
        double u = BotFight.roll(mx * ((mastery * 5.0 + 10.0) * MASTERY_K), mx, reduce(r[2]));
        double t = mx * 0.058;
        return (int) elem(((t * t + intl * 0.5) + 3.3 * u) * pct * 0.01, state);
    }
}
