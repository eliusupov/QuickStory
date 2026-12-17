package server.bot.fight;

import server.bot.BotCache;
import client.BuffStat;
import client.Character;
import client.Disease;
import client.Job;
import client.Skill;
import client.SkillFactory;
import client.inventory.Item;
import constants.skills.BlazeWizard;
import constants.skills.Bishop;
import constants.skills.FPArchMage;
import constants.skills.ILArchMage;
import constants.skills.Cleric;
import constants.skills.Evan;
import constants.skills.FPMage;
import constants.skills.ILMage;
import net.server.channel.handlers.MagicDamageHandler;
import provider.Data;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.bot.shop.BotShopData;
import server.StatEffect;
import server.life.Element;
import server.life.ElementalEffectiveness;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Magic attacks for wand / staff holders: the spell with the best expected damage per second (BotFightMagic.magicLine, v84 client MDamage), sent through
 * the real MAGIC_ATTACK handler. The wand swing is BotMelee's and only comes up when no spell is payable. Keydown spells (Big Bang 2121001 / 2221001 / 2321001,
 * Evan Ice / Fire Breath 22121000 / 22151001) are left to BotKeydown.
 */
public final class BotMagic implements BotAttack {
    public static final BotMagic INSTANCE = new BotMagic();
    private static final MagicDamageHandler ATTACK = new MagicDamageHandler();
    private static final int EVAN_MAGIC_MASTERY = 22170001;
    private static final Map<Integer, Boolean> SHAPE = new ConcurrentHashMap<>();
    private static final Map<Long, Integer> MASTERY = new ConcurrentHashMap<>();
    private static final Map<Integer, Integer> CRITICAL = new ConcurrentHashMap<>();
    private static final Map<Integer, int[]> RMA = new ConcurrentHashMap<>();

    /** The v84 client's spell with no lt/rb (TryDoingMagicAttack 0x99137f, 0x9922d2 / 0x992bf7, line search 0x68f578): from 50 to 300 px ahead,
     *  28 px above his feet, in 20 px steps whose band reaches a quarter of the step's distance up and down; the first mob met is the target. The server takes up to 632. */
    static final int BOLT_REACH_PX = 300, BOLT_FROM_PX = 50, BOLT_Y_PX = 28, BOLT_STEP_PX = 20;

    static boolean bigBang(int id) {
        return id == FPArchMage.BIG_BANG || id == ILArchMage.BIG_BANG || id == Bishop.BIG_BANG;
    }

    /** Big Bang: a box round him that grows with the charge (0x992549): 100 + t / 50 each side, 75 + 3t / 200 up and down. */
    static java.awt.Rectangle bigBangBox(Point pos, int chargeMs) {
        int w = 100 + chargeMs / 50, h = 75 + 3 * chargeMs / 200;
        return new java.awt.Rectangle(pos.x - w, pos.y - BOLT_Y_PX - h, 2 * w, 2 * h);
    }

    /** Chain Lightning (0x68f3e7): from each mob hit, the nearest new one up to 150 px further on and 150 up or down, never past 400 px beyond the first. */
    static void chain(List<Monster> hit, boolean left, int count, BiFunction<java.awt.Rectangle, Integer, List<Monster>> inBox) {
        Point first = hit.get(0).getPosition();
        while (hit.size() < count) {
            Point last = hit.get(hit.size() - 1).getPosition();
            int x0 = left ? Math.max(first.x - 400, last.x - 150) : last.x, x1 = left ? last.x : Math.min(last.x + 150, first.x + 400);
            Monster next = inBox.apply(new java.awt.Rectangle(x0, last.y - 150, Math.max(0, x1 - x0), 300), 10).stream()
                    .filter(m -> !hit.contains(m)).min(java.util.Comparator.comparingDouble(m -> m.getPosition().distanceSq(last))).orElse(null);
            if (next == null) {
                return;
            }
            hit.add(next);
        }
    }

    /** The bolt's steps nearest first. */
    static List<java.awt.Rectangle> boltSteps(Point pos, boolean left) {
        List<java.awt.Rectangle> out = new ArrayList<>();
        for (int d = BOLT_FROM_PX; d < BOLT_REACH_PX; d += BOLT_STEP_PX) {
            int w = Math.min(BOLT_STEP_PX, BOLT_REACH_PX - d), h = d / 4;
            out.add(new java.awt.Rectangle(left ? pos.x - d - w : pos.x + d, pos.y - BOLT_Y_PX - h, w, 2 * h + 1));
        }
        return out;
    }

    private BotMagic() {
    }

    @Override
    public Swing pick(Bot b, MapleMap map, Point pos, Boolean left) {
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        return pick(b.bot, b.style, pos, BotFight.weapon(wid), wid, b.attackSpeed(w), BotShopData.mesoPerPoint(b.bot, BotShopData.Kind.MP),
                (box, cap) -> b.target.inBox(map, box, pos, cap), b.style.humanChance(), new Random(b.planSeed), left, why -> b.note("skill-skip", why),
                () -> BotMelee.INSTANCE.pick(b, map, pos, left));
    }

    /** The spell with the best damage per second on what is in reach (see BotFight.pick); the wand swing only when no spell is payable. */
    static Swing pick(Character chr, BotStyle style, Point pos, int[] wp, int wid, int speed, double mesoPerMp, BiFunction<Rectangle, Integer, List<Monster>> inBox,
                      double human, Random rnd, Boolean side, Consumer<String> skipNote, Supplier<Swing> wand) {
        List<Swing> swings = new ArrayList<>();
        List<BotFight.Cand> cands = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        if (BotGate.can(BotGate.Action.SKILL, chr::hasDisease)) {
            BotFightMagic.Caster caster = caster(chr, wid);
            for (Skill sk : new ArrayList<>(chr.getSkills().keySet())) {
                StatEffect e = spell(chr, style, sk, skipped::add);
                if (e == null) {
                    continue;
                }
                int id = sk.getId();
                BotFightMagic.MagicSkill data = data(chr, sk);
                BotTiming.Move mv = BotTiming.move(id, wid, chr.getLevel(), speed, false, 0);
                int lines = Math.max(1, e.getAttackCount());
                boolean boxed = e.getLt() != null;
                for (boolean left : side == null ? new boolean[]{true, false} : new boolean[]{side}) {
                    List<Monster> hit = new ArrayList<>(boxed ? inBox.apply(BotFight.box(pos, left, e.getLt(), e.getRb()), 99)
                            : bigBang(id) ? inBox.apply(bigBangBox(pos, BotKeydown.holdMs(id)), 99) : List.of());
                    for (java.awt.Rectangle step : boxed || bigBang(id) ? List.<java.awt.Rectangle>of() : boltSteps(pos, left)) {
                        hit.addAll(inBox.apply(step, 1));
                        if (!hit.isEmpty()) {
                            break; // the client's bolt takes the first mob it meets
                        }
                    }
                    if (id == ILArchMage.CHAIN_LIGHTNING && !hit.isEmpty()) {
                        chain(hit, left, Math.max(1, e.getMobCount()), inBox);
                    }
                    hit.removeIf(m -> id == Cleric.HEAL && !m.getStats().isUndead());
                    hit = hit.subList(0, Math.min(Math.max(1, e.getMobCount()), hit.size()));
                    swings.add(new Swing(id, e, hit, left));
                    cands.add(cand(caster, data, hit, lines, mpCost(chr, e), mesoPerMp, mv.totalMs() + BotKeydown.holdMs(id)));
                }
            }
        }
        if (!skipped.isEmpty()) {
            skipNote.accept(String.join("; ", skipped));
        }
        int pick = BotFight.pick(cands, human, rnd);
        return pick < 0 ? wand.get() : swings.get(pick);
    }

    /** Expected damage on the mobs (hit chance x mean line x lines, capped by each mob's HP), its time, and its MP in mesos. */
    static BotFight.Cand cand(BotFightMagic.Caster c, BotFightMagic.MagicSkill s, List<Monster> mobs, int lines, int mp, double mesoPerMp, int totalMs) {
        double dmg = 0;
        double noise = 0;
        for (Monster m : mobs) {
            BotFightMagic.MagicMob mm = magicMob(m);
            double p = BotFightMagic.magicHitChance(c.intl(), c.luk(), Math.max(0, mm.level() - c.level()), mm.eva());
            double lo = BotFightMagic.magicLine(c, s, mm, 1, 0, new int[]{0, BotFight.ROLL - 1, 0, BotFight.ROLL - 1, BotFight.ROLL - 1});
            double hi = BotFightMagic.magicLine(c, s, mm, 1, 0, new int[]{0, BotFight.ROLL - 1, BotFight.ROLL - 1, 0, BotFight.ROLL - 1});
            dmg += Math.min(p * (lo + hi) / 2 * lines, m.getHp());
            noise += hi + lo > 0 ? (hi - lo) / (hi + lo) / Math.sqrt(3) / mobs.size() : 0;
        }
        return new BotFight.Cand(dmg, Math.max(1, totalMs), mp * mesoPerMp, noise);
    }

    /** The spell's effect when he can cast it now (learned, not sealed or cooling, MP and HP cost payable), else null; `why` hears the missing resource. */
    static StatEffect spell(Character chr, BotStyle style, Skill sk, Consumer<String> why) {
        int id = sk.getId();
        int lv = chr.getSkillLevel(sk);
        StatEffect e = lv > 0 && !style.excludes(chr, id) && (id == Cleric.HEAL || BotKeydown.handles(id) || attackShape(id)) ? sk.getEffect(lv) : null;
        if (e == null || id != Cleric.HEAL && (e.getMatk() <= 0 || !BotKeydown.handles(id) && !e.getStatups().isEmpty())) {
            return null;
        }
        int mp = mpCost(chr, e);
        String no = chr.skillIsCooling(id) ? "cooling down" : chr.getMp() < mp ? "no MP (need " + mp + ", have " + chr.getMp() + ")"
                : e.getHpCon() > 0 && BotBuff.low(chr.getHp() - e.getHpCon(), chr.getCurrentMaxHp(), 30) ? "no HP (cost " + e.getHpCon() + ")" : null;
        if (no != null) {
            why.accept("skill " + id + " skipped: " + no);
            return null;
        }
        return e;
    }

    /** Skill.wz: a mob-hit animation (hit / ball; Explosion has only its blast) and not a keydown spell (`keydown`, or `prepare/time` for the Evan breaths). */
    public static boolean attackShape(int id) {
        return BotCache.get(SHAPE, id, i -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", i / 10000));
            Data sk = job == null ? null : job.getChildByPath("skill/" + i);
            return sk != null && (sk.getChildByPath("hit") != null || sk.getChildByPath("ball") != null || i == FPMage.EXPLOSION)
                    && sk.getChildByPath("keydown") == null && sk.getChildByPath("prepare/time") == null;
        });
    }

    /** MP the real server takes for a cast (StatEffect.calcMPChange): mpCon x the Amplification x %, none under Infinity. Concentrate (pirates) not read. */
    static int mpCost(Character chr, StatEffect e) {
        if (chr.getBuffedValue(BuffStat.INFINITY) != null) {
            return 0;
        }
        int amp = ampSkill(chr.getJob());
        int lv = amp == 0 ? 0 : chr.getSkillLevel(amp);
        return (int) (e.getMpCon() * (lv > 0 ? SkillFactory.getSkill(amp).getEffect(lv).getX() / 100.0 : 1.0));
    }

    private static int ampSkill(Job j) {
        return j.isA(Job.FP_MAGE) ? FPMage.ELEMENT_AMPLIFICATION : j.isA(Job.BLAZEWIZARD2) ? BlazeWizard.ELEMENT_AMPLIFICATION
                : j.isA(Job.EVAN7) ? Evan.MAGIC_AMPLIFICATION : j.isA(Job.IL_MAGE) ? ILMage.ELEMENT_AMPLIFICATION : 0;
    }

    /** Caster side of MDamage. UNCONFIRMED: the MAD buff percent is taken as 0 (the flat Meditation MAD is in getTotalMagic). */
    public static BotFightMagic.Caster caster(Character c, int weaponId) {
        Integer se = c.getBuffedValue(BuffStat.SHARP_EYES);
        int amp = ampSkill(c.getJob());
        int lv = amp == 0 ? 0 : c.getSkillLevel(amp);
        return new BotFightMagic.Caster(c.getLevel(), c.getTotalInt(), c.getTotalLuk(), c.getTotalMagic(), 0, lv > 0 ? SkillFactory.getSkill(amp).getEffect(lv).getY() : 100,
                se == null ? critical(c) : se, rma(weaponId));
    }

    /** Evan's Critical Magic as D4's crit word (rate << 8 | damage): MDamage 0x7b5f8a adds the skill's prop (+0xf4) to the rate and damage - 100 (+0xd0) to the bonus for job 22xx / 2001. */
    private static int critical(Character c) {
        int lv = c.getSkillLevel(Evan.CRITICAL_MAGIC);
        return lv <= 0 ? 0 : BotCache.get(CRITICAL, lv, k -> {
            Data node = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData("2214.img").getChildByPath("skill/" + Evan.CRITICAL_MAGIC + "/level/" + k);
            return node == null ? 0 : DataTool.getIntConvert("prop", node, 0) << 8 | DataTool.getIntConvert("damage", node, 0);
        });
    }

    /**
     * The weapon's element boosts in the client's slot order (D4: ice 1, fire 2, lightning 3, poison 0, holy 4) from Character.wz info incRMAI / F / L / S, each
     * defaulting to elemDefault and that to 100. UNCONFIRMED: which WZ field fills which client slot, the 100 default, and elemDefault for holy. Null without a weapon.
     */
    public static int[] rma(int weaponId) {
        return weaponId == 0 ? null : BotCache.get(RMA, weaponId, id -> {
            Data w = DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("Weapon/" + String.format("%08d.img", id));
            int base = w == null ? 100 : DataTool.getIntConvert("info/elemDefault", w, 100);
            return w == null ? new int[]{100, 100, 100, 100, 100} : new int[]{DataTool.getIntConvert("info/incRMAS", w, base), DataTool.getIntConvert("info/incRMAI", w, base),
                    DataTool.getIntConvert("info/incRMAF", w, base), DataTool.getIntConvert("info/incRMAL", w, base), base};
        });
    }

    /** Skill.wz level data for MDamage: `mad`, mastery (Evan reads Magic Mastery 22170001), Heal's `hp`, and the spell's element as the client's index. */
    public static BotFightMagic.MagicSkill data(Character chr, Skill sk) {
        int id = sk.getId();
        int src = id / 1_000_000 == 22 ? EVAN_MAGIC_MASTERY : id;
        StatEffect e = sk.getEffect(chr.getSkillLevel(sk));
        return new BotFightMagic.MagicSkill(id, e.getMatk(), mastery(src, src == id ? chr.getSkillLevel(sk) : chr.getSkillLevel(src)), id == Cleric.HEAL ? e.getHp() : 0, 0, element(sk.getElement()), 0);
    }

    private static int mastery(int id, int lv) {
        return lv <= 0 ? 0 : BotCache.get(MASTERY, id * 1000L + lv, k -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
            Data node = job == null ? null : job.getChildByPath("skill/" + id + "/level/" + lv);
            return node == null ? 0 : DataTool.getIntConvert("mastery", node, 0);
        });
    }

    /** The client's element index (D4): 1 ice, 2 fire, 3 lightning, 4 poison, 5 holy, 0 none. 6 for dark (Evan): the same index space as the verified ones (8 slots, 0x4f2486), the char loader itself is not isolated in the image. */
    static int element(Element e) {
        return switch (e) {
            case ICE -> 1;
            case FIRE -> 2;
            case LIGHTING -> 3;
            case POISON -> 4;
            case HOLY -> 5;
            case DARKNESS -> 6;
            default -> 0;
        };
    }

    /** The mob as MDamage reads it: its 8 element states by client index (0 normal, 1 immune, 2 strong, 3 weak), magic defense, avoid. */
    static BotFightMagic.MagicMob magicMob(Monster m) {
        Element[] byIndex = {Element.NEUTRAL, Element.ICE, Element.FIRE, Element.LIGHTING, Element.POISON, Element.HOLY, Element.DARKNESS};
        int[] elem = new int[8];
        for (int i = 0; i < byIndex.length; i++) {
            ElementalEffectiveness ee = m.getElementalEffectiveness(byIndex[i]);
            elem[i] = ee == ElementalEffectiveness.NEUTRAL ? 0 : ee.ordinal();
        }
        return new BotFightMagic.MagicMob(m.getLevel(), m.getStats().getMDDamage(), BotFight.mob(m.getId())[0], elem);
    }

    /** One cast through the real MAGIC_ATTACK handler: per mob and line the client's MDamage (a miss is 0); Darkness as in BotMelee. A wand swing goes to BotMelee. */
    @Override
    public void send(Bot b, Swing sw) {
        if (sw.skill() == 0) {
            BotMelee.INSTANCE.send(b, sw);
            return;
        }
        if (BotKeydown.handles(sw.skill())) {
            Item w = b.weapon();
            BotKeydown.send(b, sw, roll(b.bot, w == null ? 0 : w.getItemId(), sw, Bot.rng()));
            return;
        }
        if (!b.can(BotGate.Action.ATTACK) || !b.can(BotGate.Action.SKILL) || !BotEngage.swung(BotClock.now(), b.swingUntil)) {
            return;
        }
        Item w = b.weapon();
        BotTiming.Move mv = cast(b.bot, b.fieldKey(), w == null ? 0 : w.getItemId(), b.attackSpeed(w), sw);
        long now = BotClock.now();
        b.swingUntil = now + mv.totalMs();
        if (b.body != null) {
            b.body.alert(now);
        }
        b.planSeed = Bot.rng().nextLong();
        Bot.log.info("[bot] skill: skill {} on {} mob(s), facing {}, {} ms", sw.skill(), sw.mobs().size(), sw.left() ? "left" : "right", mv.totalMs());
    }

    /** One line of one mob through the client's MDamage; `charge` is the key-down hold of a keydown spell. */
    static BotKeydown.Line roll(Character bot, int wid, Swing sw, Random rng) {
        BotFightMagic.Caster caster = caster(bot, wid);
        BotFightMagic.MagicSkill data = data(bot, SkillFactory.getSkill(sw.skill()));
        boolean dark = bot.hasDisease(Disease.DARKNESS);
        return (mob, line, charge) -> {
            if (dark && rng.nextDouble() >= BotEngage.lineChance(true, 1)) {
                return 0;
            }
            // rolls in the client's draw order: immunity (unused), hit, stat, magic defense, crit; Darkness has settled the hit
            return BotFightMagic.magicLine(caster, data, magicMob(mob), 1, charge, new int[]{rng.nextInt(BotFight.ROLL), dark ? BotFight.ROLL - 1 : rng.nextInt(BotFight.ROLL),
                    rng.nextInt(BotFight.ROLL), rng.nextInt(BotFight.ROLL), rng.nextInt(BotFight.ROLL)});
        };
    }

    static BotTiming.Move cast(Character bot, int fieldKey, int wid, int speed, Swing sw) {
        StatEffect fx = sw.fx();
        BotTiming.Move mv = BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        if (mv.code() < 0) {
            Bot.log.info("[bot] skill: no action data for skill {}, using the weapon stance", sw.skill());
            mv = BotTiming.move(0, wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        }
        int lines = Math.max(1, fx.getAttackCount());
        Random rng = Bot.rng();
        BotKeydown.Line roll = roll(bot, wid, sw, rng);
        List<BotPackets.Hit> hits = new ArrayList<>();
        for (Monster mob : sw.mobs()) {
            int[] damage = new int[lines];
            for (int i = 0; i < lines; i++) {
                damage[i] = roll.roll(mob, i, 0);
            }
            int n = mob.getStats().hitAnimations();
            hits.add(new BotPackets.Hit(mob.getObjectId(), mob.getPosition(), mv.hitMs(), damage, n <= 0 ? 0xFF : 6 + rng.nextInt(n),
                    BotPackets.foreAction(mob.getStance(), mob.getStats().getFixedStance() != 0), 0, 0));
        }
        List<Monster> led = sw.mobs().stream().filter(BotMobs::drives).toList();
        ATTACK.handlePacket(BotPackets.in(BotPackets.magic(new BotPackets.Attack(sw.skill(), 0, 0, mv.code(), sw.left(), speed, fieldKey, hits))), bot.getClient());
        if (sw.skill() == Cleric.HEAL) {
            bot.addMP(-mpCost(bot, fx)); // the server skips the MP of a Heal that hits undead (AbstractDealDamageHandler.java:182)
        }
        long now = BotClock.now();
        for (BotPackets.Hit h : hits) {
            Monster m = led.stream().filter(l -> l.getObjectId() == h.oid()).findFirst().orElse(null);
            if (m != null && java.util.Arrays.stream(h.damage()).sum() > 0) {
                // UNCONFIRMED: the magic entry's knockback kind (0x99d35a not read) is taken from the melee rule
                BotMobs.hit(m, h.hitAction(), bot.getPosition().x, java.util.Arrays.stream(h.damage()).max().getAsInt(), BotMobs.kind(sw.skill(), wid, rng), now);
            }
        }
        return mv;
    }
}
