package server.bot;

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
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.StatEffect;
import server.TimerManager;
import server.life.Monster;
import server.maps.MapItem;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.maps.MapleMap;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiFunction;
import java.util.function.Consumer;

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
    private static final int MAX_PILES = 15; // the client's damage function reads 15 mask bits (0x7b69c4..0x7b6acf)
    private static final int PILE_HALF = 50; // each pile hits a 100 x 100 box around itself (0x9aac58, push 0x32)

    private BotKeydown() {
    }

    /** One line of `mob`: damage 0 = miss. Magic families pass `charge` to BotFightMagic.magicLine; physical charge scaling is applied here. */
    interface Line {
        int roll(Monster mob, int line, int charge);
    }

    /** A Meso Explosion option for the family's pick: its swing and the candidate to rank it with. */
    record Meso(BotAttack.Swing swing, BotFight.Cand cand) {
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

    /**
     * Meso Explosion as parseMesoExplosion reads it: the close-range head (47 bytes), then per mob oid, hitAction, foreAction, frame, stat, two positions, a line count byte,
     * the lines and a crc int; then an int (unconfirmed, 0), the pile count, per pile its oid and a byte (unconfirmed, 0), and the hit delay short.
     */
    static OutPacket meso(BotPackets.Attack a, List<Integer> pileOids, int delayMs) {
        OutPacket o = new ByteBufOutPacket();
        o.writeBytes(Arrays.copyOf(BotPackets.closeRange(a).getBytes(), HEAD));
        for (BotPackets.Hit h : a.hits()) {
            o.writeInt(h.oid());
            o.writeByte(h.hitAction());
            o.writeByte(h.foreAction());
            o.writeByte(h.frame());
            o.writeByte(h.stat());
            o.writePos(h.pos());
            o.writePos(h.pos());
            o.writeByte(h.damage().length);
            for (int d : h.damage()) {
                o.writeInt(d);
            }
            o.writeInt(0);
        }
        o.writeInt(0);
        o.writeByte(pileOids.size());
        for (int oid : pileOids) {
            o.writeInt(oid);
            o.writeByte(0);
        }
        o.writeShort(delayMs);
        return o;
    }

    private static final int HEAD = 47;

    // ---- Meso Explosion damage (client 0x7b6941, read from the disassembly, not emulated) ----

    /**
     * One pile's line: trunc(x x 50 x u x ratio), u = 0.5 + r x 5.00000050000005e-8 (r = rnd % 10^7), ratio = meso / (meso + 5250) above 1000, else
     * (0.82 meso + 28) / 5300 (constants 0xb50300, 0xb50310, 0xb48120, 0xb50308). Mob flags +0x1e8 (no damage) and +0x120 (a roll against a char value, damage 1) are not modelled.
     */
    static int mesoLine(int x, int meso, int r) {
        double ratio = meso > 1000 ? meso / (meso + 5250.0) : (meso * 0.82 + 28.0) * 0.00018867924528301886;
        return (int) ((x * 50) * (r * 5.00000050000005e-8 + 0.5) * ratio);
    }

    /** Meso piles the skill takes: in the Skill.wz box (mirrored when facing right), the nearest `attackCount` of them (the client's choice of piles is unconfirmed), lowest meso first (0x9aab6c). */
    static List<MapItem> piles(MapleMap map, Point pos, boolean left, StatEffect fx) {
        Point lt = fx.getLt();
        Point rb = fx.getRb();
        if (lt == null || rb == null) {
            return List.of();
        }
        Rectangle box = left ? new Rectangle(pos.x + lt.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y) : new Rectangle(pos.x - rb.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y);
        List<MapItem> out = new ArrayList<>();
        for (MapObject o : map.getMapObjectsInRect(box, List.of(MapObjectType.ITEM))) {
            if (o instanceof MapItem m && m.getMeso() > 0 && !m.isPickedUp()) {
                out.add(m);
            }
        }
        out.sort(Comparator.comparingInt(m -> Math.abs(m.getPosition().x - pos.x)));
        List<MapItem> nearest = new ArrayList<>(out.subList(0, Math.min(Math.min(MAX_PILES, Math.max(1, fx.getAttackCount())), out.size())));
        nearest.sort(Comparator.comparingInt(MapItem::getMeso));
        return nearest;
    }

    /** Mobs each pile hits: a mob whose foot point is in the pile's 100 x 100 box (the client tests the mob's body box, 0x68f180: approximated), at most mobCount mobs. */
    private static Map<Monster, List<Integer>> reached(List<MapItem> piles, BiFunction<Rectangle, Integer, List<Monster>> inBox, int mobCount) {
        Map<Monster, List<Integer>> hit = new LinkedHashMap<>();
        for (int i = 0; i < piles.size(); i++) {
            Point p = piles.get(i).getPosition();
            for (Monster m : inBox.apply(new Rectangle(p.x - PILE_HALF, p.y - PILE_HALF, 2 * PILE_HALF, 2 * PILE_HALF), mobCount)) {
                if (hit.containsKey(m) || hit.size() < mobCount) {
                    hit.computeIfAbsent(m, k -> new ArrayList<>()).add(i);
                }
            }
        }
        return hit;
    }

    /** Meso Explosion from `pos`, or null when it is not learned, not payable or no pile has a mob next to it. */
    static Meso meso(Character chr, BotStyle style, Point pos, boolean left, BotFight.Attacker a, BiFunction<Rectangle, Integer, List<Monster>> inBox, Consumer<String> why) {
        int lv = chr.getSkillLevel(ChiefBandit.MESO_EXPLOSION);
        Skill sk = client.SkillFactory.getSkill(ChiefBandit.MESO_EXPLOSION);
        StatEffect fx = lv > 0 && sk != null && !style.excludes(chr, ChiefBandit.MESO_EXPLOSION) ? sk.getEffect(lv) : null;
        if (fx == null || fx.getX() <= 0) {
            return null;
        }
        String no = chr.hasDisease(Disease.SEAL) ? "sealed" : chr.skillIsCooling(ChiefBandit.MESO_EXPLOSION) ? "cooling down"
                : chr.getMp() < fx.getMpCon() ? "no MP (need " + fx.getMpCon() + ", have " + chr.getMp() + ")" : null;
        if (no != null) {
            why.accept("skill " + ChiefBandit.MESO_EXPLOSION + " skipped: " + no);
            return null;
        }
        List<MapItem> piles = piles(chr.getMap(), pos, left, fx);
        Map<Monster, List<Integer>> reached = reached(piles, inBox, Math.min(MAX_PILES, Math.max(1, fx.getMobCount())));
        if (reached.isEmpty()) {
            return null;
        }
        double dmg = 0;
        for (Map.Entry<Monster, List<Integer>> e : reached.entrySet()) {
            double sum = 0;
            for (int i : e.getValue()) {
                sum += mesoLine(fx.getX(), piles.get(i).getMeso(), 5_000_000);
            }
            dmg += Math.min(sum, e.getKey().getHp());
        }
        BotTiming.Move mv = BotTiming.move(ChiefBandit.MESO_EXPLOSION, a.weaponId(), a.level(), a.speed(), false, 0);
        BotAttack.Swing sw = new BotAttack.Swing(ChiefBandit.MESO_EXPLOSION, fx, new ArrayList<>(reached.keySet()), left);
        return new Meso(sw, new BotFight.Cand(dmg, Math.max(1, mv.totalMs()), fx.getMpCon() * a.mesoPerMp(), 0.5 / 1.5 / Math.sqrt(3))); // noise: U(0.5, 1) relative std dev
    }

    // ---- sending ----

    /** Plays the skill. Keydown skills press now and attack after the hold; Meso Explosion attacks now. */
    static void send(Bot b, BotAttack.Swing sw, Line line) {
        Character bot = b.bot;
        if (!b.can(BotGate.Action.ATTACK) || !Bot.swung(BotClock.now(), b.swingUntil)) {
            return;
        }
        if (sw.skill() == ChiefBandit.MESO_EXPLOSION) {
            sendMeso(b, sw);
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
        EFFECT.handlePacket(BotPackets.in(press(sw.skill(), bot.getSkillLevel(sw.skill()), mv.code(), sw.left(), speed)), bot.getClient());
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
        List<Monster> mobs = sw.mobs().stream().filter(Monster::isAlive).toList();
        if (mobs.isEmpty()) {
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
        var in = BotPackets.in(release(a, mobs.get(0).getPosition()));
        if (magic) {
            MAGIC.handlePacket(in, bot.getClient());
        } else if (MELEE_SKILLS.contains(s)) {
            CLOSE.handlePacket(in, bot.getClient());
        } else {
            RANGED.handlePacket(in, bot.getClient());
        }
    }

    /** Meso Explosion: one close-range packet listing the piles (they vanish through removeExplodedMesos) and per mob one line per pile that reaches it. */
    private static void sendMeso(Bot b, BotAttack.Swing sw) {
        Character bot = b.bot;
        StatEffect fx = sw.fx();
        List<MapItem> piles = piles(bot.getMap(), bot.getPosition(), sw.left(), fx);
        Map<Monster, List<Integer>> reached = reached(piles, (box, cap) -> sw.mobs().stream().filter(m -> m.isAlive() && box.contains(m.getPosition())).limit(cap).toList(),
                Math.min(MAX_PILES, Math.max(1, fx.getMobCount())));
        if (reached.isEmpty()) {
            return;
        }
        Item w = b.weapon();
        int wid = w == null ? 0 : w.getItemId();
        int speed = b.attackSpeed(w);
        BotTiming.Move mv = BotTiming.move(sw.skill(), wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        if (mv.code() < 0) {
            mv = BotTiming.move(0, wid, bot.getLevel(), speed, false, Bot.rng().nextDouble());
        }
        List<BotPackets.Hit> hits = new ArrayList<>();
        for (Map.Entry<Monster, List<Integer>> e : reached.entrySet()) {
            Monster mob = e.getKey();
            int[] damage = e.getValue().stream().mapToInt(i -> mesoLine(fx.getX(), piles.get(i).getMeso(), Bot.rng().nextInt(BotFight.ROLL))).toArray();
            int n = mob.getStats().hitAnimations();
            hits.add(new BotPackets.Hit(mob.getObjectId(), mob.getPosition(), mv.hitMs(), damage, n <= 0 ? 0xFF : 6 + Bot.rng().nextInt(n),
                    BotPackets.foreAction(mob.getStance(), mob.getStats().getFixedStance() != 0), 0, 0));
        }
        BotPackets.Attack a = new BotPackets.Attack(sw.skill(), 0, bot.getBuffedValue(BuffStat.SHADOWPARTNER) != null ? 8 : 0, mv.code(), sw.left(), speed, b.fieldKey(), hits);
        CLOSE.handlePacket(BotPackets.in(meso(a, piles.stream().map(MapItem::getObjectId).toList(), mv.hitMs())), bot.getClient());
        long now = BotClock.now();
        b.swingUntil = now + mv.totalMs();
        if (b.body != null) {
            b.body.alert(now);
        }
        b.planSeed = Bot.rng().nextLong();
        Bot.log.info("[bot] skill: Meso Explosion on {} mob(s), {} pile(s), {} ms", hits.size(), piles.size(), mv.totalMs());
    }

    /** Body hold after the key goes up: the keydownend animation when Skill.wz has one (Hurricane, Rapid Fire), else the attack animation. */
    private static final java.util.Map<Integer, Integer> END = new java.util.concurrent.ConcurrentHashMap<>(); // skill -> keydownend ms, 0 = none

    private static int endMs(int skillId, BotTiming.Move mv) {
        int ms = END.computeIfAbsent(skillId, id -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
            Data end = job == null ? null : job.getChildByPath("skill/" + id + "/keydownend");
            if (end == null) {
                return 0;
            }
            int sum = 0;
            for (Data f : end) {
                sum += DataTool.getIntConvert("delay", f, 0);
            }
            return Math.max(sum, 1);
        });
        return ms == 0 ? mv.totalMs() : ms;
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
        return (mob, line, charge) -> {
            int gap = mob.getLevel() - bot.getLevel();
            double chance = BotFight.hitChance(att.acc(), BotFight.mob(mob.getId())[0], gap);
            return Bot.rng().nextDouble() < Bot.lineChance(bot.hasDisease(Disease.DARKNESS), chance)
                    ? BotFight.damage(att, mult, gap, mob.getStats().getPDDamage(), pct, Bot.rng().nextInt(BotFight.ROLL), Bot.rng().nextInt(BotFight.ROLL)) : 0;
        };
    }
}
