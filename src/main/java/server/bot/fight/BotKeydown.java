package server.bot.fight;

import client.BuffStat;
import client.Character;
import client.Disease;
import client.Skill;
import client.inventory.Item;
import constants.skills.Bishop;
import constants.skills.Bowmaster;
import constants.skills.Brawler;
import constants.skills.ChiefBandit;
import constants.skills.Corsair;
import constants.skills.Evan;
import constants.skills.FPArchMage;
import constants.skills.Gunslinger;
import constants.skills.ILArchMage;
import constants.skills.Marksman;
import constants.skills.NightWalker;
import constants.skills.ThunderBreaker;
import constants.skills.WindArcher;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import net.server.channel.handlers.CloseRangeDamageHandler;
import net.server.channel.handlers.GrenadeEffectHandler;
import net.server.channel.handlers.MagicDamageHandler;
import net.server.channel.handlers.RangedAttackHandler;
import net.server.channel.handlers.SkillEffectHandler;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotPackets;
import server.StatEffect;
import server.TimerManager;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Keydown and special attacks: Big Bang, Evan breaths, Corkscrew Blow, Piercing Arrow, Grenade, Poison Bomb, Hurricane, Rapid Fire and Meso Explosion.
 * The families (BotMelee / BotRanged / BotMagic) route a skill here when `handles` says so. Keydown skills do what the v84 client does (all VAs base 0x400000):
 * key down sends SKILL_EFFECT (0x5d, send 0x9a9dc2..0x9aa044) and starts the clock (0x9a9deb); a charged skill attacks on key up with
 * charge = clamp(held ms, 30, max) (0x99a1c8..0x99a238, max = 0x509699: 500 Evan, 2000 Hurricane / Rapid Fire, else 1000); Hurricane and Rapid Fire
 * attack once per frame that is more than 100 ms after the last shot while the key is held (0x983609..0x983640).
 */
final class BotKeydown {
    private static final CloseRangeDamageHandler CLOSE = new CloseRangeDamageHandler();
    private static final RangedAttackHandler RANGED = new RangedAttackHandler();
    private static final MagicDamageHandler MAGIC = new MagicDamageHandler();
    private static final SkillEffectHandler EFFECT = new SkillEffectHandler();
    private static final GrenadeEffectHandler GRENADE_FX = new GrenadeEffectHandler();

    /** The client's keydown list (IsKeydownSkill 0x503a12) without Monster Magnet (a SPECIAL_MOVE with a mob list, not an attack), plus Meso Explosion. */
    private static final Set<Integer> SKILLS = Set.of(FPArchMage.BIG_BANG, ILArchMage.BIG_BANG, Bishop.BIG_BANG, Evan.ICE_BREATH, Evan.FIRE_BREATH,
            Brawler.CORKSCREW_BLOW, ThunderBreaker.CORKSCREW_BLOW, Marksman.PIERCING_ARROW, Gunslinger.GRENADE, NightWalker.POISON_BOMB,
            Bowmaster.HURRICANE, WindArcher.HURRICANE, Corsair.RAPID_FIRE, ChiefBandit.MESO_EXPLOSION);
    private static final Set<Integer> MAGIC_SKILLS = Set.of(FPArchMage.BIG_BANG, ILArchMage.BIG_BANG, Bishop.BIG_BANG, Evan.ICE_BREATH, Evan.FIRE_BREATH);
    private static final Set<Integer> MELEE_SKILLS = Set.of(Brawler.CORKSCREW_BLOW, ThunderBreaker.CORKSCREW_BLOW, ChiefBandit.MESO_EXPLOSION);
    private static final Set<Integer> VOLLEY = Set.of(Bowmaster.HURRICANE, WindArcher.HURRICANE, Corsair.RAPID_FIRE);

    /** Behavior, not a client value: a human lets go a little after the gauge is full (the client clamps the charge to its max). */
    private static final int RELEASE_SLOP_MS = 120;
    private static final int SHOT_GAP_MS = 100;
    private static final int MAX_SHOTS = 30;

    private BotKeydown() {
    }

    /** One line of `mob`: damage 0 = miss. Magic families pass `charge` to BotFightMagic.magicLine; physical charge scaling is applied here. */
    interface Line {
        int roll(Monster mob, int line, int charge);
    }

    static boolean handles(int skillId) {
        return SKILLS.contains(skillId);
    }

    /** Client's full-charge time in ms (0x509699); 0 for a skill that is not charged by holding. */
    static int maxChargeMs(int skillId) {
        return switch (skillId) {
            case Evan.ICE_BREATH, Evan.FIRE_BREATH -> 500;
            case Bowmaster.HURRICANE, WindArcher.HURRICANE, Corsair.RAPID_FIRE -> 2000;
            case ChiefBandit.MESO_EXPLOSION -> 0;
            default -> SKILLS.contains(skillId) ? 1000 : 0;
        };
    }

    private static boolean charged(int skillId) {
        return SKILLS.contains(skillId) && !VOLLEY.contains(skillId) && skillId != ChiefBandit.MESO_EXPLOSION;
    }

    /** Time he spends holding the key before the attack, for the family's damage-per-second ranking. */
    static int holdMs(int skillId) {
        return charged(skillId) ? maxChargeMs(skillId) : 0;
    }

    /** Client PDamage step 0x7b502a: d x (charge x 90 / max + 10) / 100 (the client does it on the unrounded line; this is on the rounded one, off by at most 1). */
    static int scale(int damage, int skillId, int charge) {
        if (damage <= 0 || charge <= 0) {
            return damage;
        }
        return (int) Math.min(199999.0, Math.max(1.0, ((charge * 90 / maxChargeMs(skillId) + 10) * (double) damage) * 0.01));
    }

    // ---- packets ----

    /** SKILL_EFFECT sent on key down (v84 client 0x9a9ff1..0x9aa035): skill int, level byte, (left << 15 | action) short, attack speed byte. */
    static OutPacket press(int skill, int level, int action, boolean left, int speed) {
        OutPacket o = new ByteBufOutPacket();
        o.writeInt(skill);
        o.writeByte(level);
        o.writeShort(action & 0x7fff | (left ? 0x8000 : 0));
        o.writeByte(speed);
        return o;
    }

    /**
     * The key-up packet through the family builder of the skill: magic, close range or ranged. Piercing Arrow carries its charge in the extra int
     * (unconfirmed: client bytes are virtualized), Hurricane / Rapid Fire write 0 there (unconfirmed, the server skips it). Poison Bomb appends the 4 bytes and the
     * landing point the server reads after the mobs (the int is unconfirmed, 0).
     */
    static OutPacket release(BotPackets.Attack a, Point landing) {
        int s = a.skill();
        OutPacket o = MAGIC_SKILLS.contains(s) ? BotPackets.magic(a) : MELEE_SKILLS.contains(s) ? BotPackets.closeRange(a) : BotPackets.ranged(a);
        if (s == NightWalker.POISON_BOMB) {
            o.writeInt(0);
            o.writePos(landing);
        }
        return o;
    }

    // ---- sending ----

    /** Plays the skill. Keydown skills press now and attack after the hold; Meso Explosion attacks now. */
    static void send(Bot b, BotAttack.Swing sw, Line line) {
        Character bot = b.bot;
        if (!b.can(BotGate.Action.ATTACK) || !BotEngage.swung(BotClock.now(), b.swingUntil)) {
            return;
        }
        BotBuff.dismiss(bot, client.BuffStat.DARKSIGHT); // the client lets no one attack from Dark Sight
        if (sw.skill() == ChiefBandit.MESO_EXPLOSION) {
            BotMesoExplosion.sendMeso(b, sw);
            return;
        }
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        int speed = b.attackSpeed(w);
        BotTiming.Move mv = BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        if (mv.code() < 0) {
            b.note("skill", "no action data for skill " + sw.skill() + ", using the weapon stance");
            mv = BotTiming.move(0, wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        }
        EFFECT.handlePacket(BotPackets.in(press(sw.skill(), bot.getSkillLevel(sw.skill()), BotTiming.prepareCode(sw.skill()), sw.left(), speed)), bot.getClient());
        long now = BotClock.now();
        int end = endMs(sw.skill(), mv);
        BotTiming.Move move = mv;
        if (VOLLEY.contains(sw.skill())) {
            b.swingUntil = now + (long) SHOT_GAP_MS * MAX_SHOTS + end;
            volley(b, sw, line, move, speed, end, new AtomicInteger());
            return;
        }
        int hold = maxChargeMs(sw.skill()) + Bot.rng().nextInt(RELEASE_SLOP_MS);
        b.swingUntil = now + hold + end;
        TimerManager.getInstance().schedule(() -> guarded(b, () -> fire(b, sw, line, move, speed, Math.max(30, Math.min(hold, maxChargeMs(sw.skill()))))), hold);
        Bot.log.info("[bot] keydown: skill {} pressed, charge {} ms", sw.skill(), hold);
    }

    private static void guarded(Bot b, Runnable r) {
        try {
            if (b.bot != null && b.bot.isAlive()) {
                r.run();
            }
        } catch (RuntimeException e) {
            Bot.log.warn("[bot] keydown: {}", e.toString());
        }
    }

    /** The key-up attack: per mob one roll per line, then the real handler. */
    private static void fire(Bot b, BotAttack.Swing sw, Line line, BotTiming.Move mv, int speed, int charge) {
        Character bot = b.bot;
        if (!enough(bot, sw)) {
            b.swingUntil = BotClock.now();
            return;
        }
        StatEffect fx = sw.fx();
        Point pos = bot.getPosition();
        boolean boxed = fx != null && fx.getLt() != null && MAGIC_SKILLS.contains(sw.skill()); // a breath hits what stands in front of him when the key goes up, not when it went down
        List<Monster> mobs = boxed ? b.target.inBox(bot.getMap(), BotFight.box(pos, sw.left(), fx.getLt(), fx.getRb()), pos, Math.max(1, fx.getMobCount()))
                : sw.mobs().stream().filter(m -> m.isAlive() && (BotMagic.bigBang(sw.skill()) || Math.abs(m.getPosition().x - pos.x) <= BotEngage.BODY_PX || m.getPosition().x < pos.x == sw.left())).toList();
        if (mobs.isEmpty() && !boxed) {
            b.swingUntil = BotClock.now();
            return;
        }
        if (sw.skill() == Gunslinger.GRENADE || sw.skill() == NightWalker.POISON_BOMB) {
            Point at = mobs.get(0).getPosition(); // GRENADE_EFFECT: landing point, held ms, skill; its order against the attack is unconfirmed
            OutPacket g = new ByteBufOutPacket();
            g.writeInt(at.x);
            g.writeInt(at.y);
            g.writeInt(charge);
            g.writeInt(sw.skill());
            GRENADE_FX.handlePacket(BotPackets.in(g), b.bot.getClient());
        }
        shoot(b, sw, mobs, line, mv, speed, charge, charged(sw.skill()) ? charge : 0);
        long now = BotClock.now();
        b.swingUntil = now + endMs(sw.skill(), mv);
        if (b.body != null) {
            b.body.alert(now);
        }
        b.planSeed = Bot.rng().nextLong();
    }

    /** Hurricane / Rapid Fire: a shot every SHOT_GAP_MS while he holds, until the targets are dead, MP runs out or the cap. */
    private static void volley(Bot b, BotAttack.Swing sw, Line line, BotTiming.Move mv, int speed, int end, AtomicInteger shots) {
        TimerManager.getInstance().schedule(() -> guarded(b, () -> {
            List<Monster> mobs = sw.mobs().stream().filter(Monster::isAlive).toList();
            if (shots.get() >= MAX_SHOTS || mobs.isEmpty() || !enough(b.bot, sw)) {
                long now = BotClock.now();
                b.swingUntil = now + end;
                if (b.body != null) {
                    b.body.alert(now);
                }
                b.planSeed = Bot.rng().nextLong();
                Bot.log.info("[bot] keydown: skill {} released after {} shots", sw.skill(), shots.get());
                return;
            }
            shots.incrementAndGet();
            shoot(b, sw, mobs, line, mv, speed, 0, 0);
            volley(b, sw, line, mv, speed, end, shots);
        }), SHOT_GAP_MS + Bot.rng().nextInt(16)); // plus up to one 60 fps frame: the client checks once per frame (0x983619)
    }

    private static boolean enough(Character bot, BotAttack.Swing sw) {
        return !bot.hasDisease(Disease.SEAL) && bot.getMp() >= (sw.fx() == null ? 0 : sw.fx().getMpCon());
    }

    private static void shoot(Bot b, BotAttack.Swing sw, List<Monster> mobs, Line line, BotTiming.Move mv, int speed, int charge, int packetCharge) {
        Character bot = b.bot;
        int s = sw.skill();
        StatEffect fx = sw.fx();
        boolean magic = MAGIC_SKILLS.contains(s);
        int lines = fx == null ? 1 : Math.max(1, magic || MELEE_SKILLS.contains(s) ? fx.getAttackCount() : Math.max(fx.getBulletCount(), fx.getAttackCount()));
        List<BotPackets.Hit> hits = new ArrayList<>();
        for (Monster mob : mobs) {
            int[] damage = new int[lines];
            for (int i = 0; i < lines; i++) {
                int d = line.roll(mob, i, charge);
                damage[i] = magic ? d : scale(d, s, charge);
            }
            int n = mob.getStats().hitAnimations();
            hits.add(new BotPackets.Hit(mob.getObjectId(), mob.getPosition(), mv.hitMs(), damage, n <= 0 ? 0xFF : 6 + Bot.rng().nextInt(n),
                    BotPackets.foreAction(mob.getStance(), mob.getStats().getFixedStance() != 0), 0, 0)); // delay = the hit frame: unconfirmed for shots and breaths
        }
        int option = bot.getBuffedValue(BuffStat.SHADOWPARTNER) != null ? 8 : 0;
        BotPackets.Attack a = new BotPackets.Attack(s, packetCharge, option, mv.code(), sw.left(), speed, b.fieldKey(), hits);
        var in = BotPackets.in(release(a, mobs.isEmpty() ? bot.getPosition() : mobs.get(0).getPosition()));
        if (magic) {
            MAGIC.handlePacket(in, bot.getClient());
        } else if (MELEE_SKILLS.contains(s)) {
            CLOSE.handlePacket(in, bot.getClient());
        } else {
            RANGED.handlePacket(in, bot.getClient());
        }
    }

    /**
     * Body hold after the key goes up (0x99a1c8): a charged skill attacks on release, so its own attack animation plays out; Hurricane and Rapid Fire
     * restart the body action they were shooting at speed 6 (0x99a25b -> 0x4556df) and it plays out. Skill.wz keydownend is the effect, not the body.
     */
    static int endMs(int skillId, BotTiming.Move mv) {
        return VOLLEY.contains(skillId) ? BotTiming.totalMs(mv.action(), 6) : mv.totalMs();
    }

    /** Corkscrew Blow's lines for BotMelee: the same hit roll and damage as its swing (BotMelee.send), before the charge scaling that `send` adds. */
    static Line meleeLine(Bot b, BotAttack.Swing sw) {
        Character bot = b.bot;
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        int speed = b.attackSpeed(w);
        BotFight.Attacker att = BotFight.attacker(bot, wid, speed, 0, 0);
        BotTiming.Move mv = BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, 0);
        double mult = BotFight.mult(wid, mv.code(), att.mult());
        int pct = sw.fx() == null ? 100 : sw.fx().getDamage();
        Line punch = BotMelee.critPunch(bot, sw.skill(), pct, wid, att, mv.code());
        if (punch != null) {
            return punch;
        }
        return (mob, line, charge) -> {
            int gap = mob.getLevel() - bot.getLevel();
            double chance = BotFight.hitChance(att.acc(), BotFight.mob(mob.getId())[0], gap);
            return Bot.rng().nextDouble() < BotEngage.lineChance(bot.hasDisease(Disease.DARKNESS), chance)
                    ? BotFight.damage(att, mult, gap, mob.getStats().getPDDamage(), pct, Bot.rng().nextInt(BotFight.ROLL), Bot.rng().nextInt(BotFight.ROLL)) : 0;
        };
    }
}
