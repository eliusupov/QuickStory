package server.bot.fight;

import client.Character;
import client.status.MonsterStatus;
import client.status.MonsterStatusEffect;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotHooks;
import server.bot.BotPackets;
import server.bot.move.BotNav;
import server.bot.physics.BotPhysics;
import server.bot.physics.VecCtrlMob;
import server.bot.physics.VecSpace;
import server.life.MobSkill;
import server.life.MobSkillFactory;
import server.life.MobSkillId;
import server.life.MobSkillType;
import server.life.Monster;
import server.life.MonsterInformationProvider;
import tools.PacketCreator;
import tools.Pair;

import java.awt.Point;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import static server.bot.fight.BotMobs.*;

/**
 * One mob driven server-side: server = false is the owner's client standing in (BotSim): it only wanders and sends nothing.
 * Like the client's controller (0x6818c3) it reports the path ahead of time and then walks it, so a viewer sees the mob where the server has it.
 */
public final class BotMobDrive {
    private static final Set<MonsterStatus> HELD = EnumSet.of(MonsterStatus.STUN, MonsterStatus.FREEZE, MonsterStatus.SHADOW_WEB); // 0xa03ef4, 0xa05a9e, 0x6806be
    private static final Set<MonsterStatus> NO_ATTACK = EnumSet.of(MonsterStatus.SEAL); // 0x6806e2
    private static final Set<MonsterStatus> NO_SKILL = EnumSet.of(MonsterStatus.SEAL, MonsterStatus.DOOM); // 0x684b7f, 0x684b8c

    /** Where the mob is at the end of one 30 ms step of the reported path. */
    private record Step(double x, double y, int stance, VecSpace.Fh fh) {
    }

    final Monster mob;
    final boolean server;
    Character by; // the bot that leads it
    double fx;
    double fy;
    public long clock;
    long acc = -1;
    long busyUntil; // an attack, skill or hit animation runs
    boolean attacking;
    long hitUntil;
    long ballAt = Long.MIN_VALUE / 2;
    MobSkill next;
    int nextAction;
    int dir;
    boolean walking;
    long until;
    boolean left;
    boolean held;
    final List<byte[]> frags = new ArrayList<>();
    final ArrayDeque<Step> ahead = new ArrayDeque<>();
    double px; // end of the planned path
    double py;
    int pathMs;
    Point pathStart;
    VecCtrlMob vc;
    VecSpace.Fh fh;
    int seen;

    public BotMobDrive(Monster m, boolean server) {
        this.mob = m;
        this.server = server;
        fx = px = m.getPosition().x;
        fy = py = m.getPosition().y;
        left = m.isFacingLeft();
        pathStart = new Point(m.getPosition());
        dir = Bot.rng().nextBoolean() ? 1 : -1;
        walking = Bot.rng().nextBoolean();
        until = BotClock.now() + 500 + Bot.rng().nextInt(3000);
        BotPhysics.Field field = m.getMap() == null || flies(m) ? null : BotPhysics.forMap(m.getMap());
        if (field != null) {
            int[] cy = new int[1];
            VecSpace.Fh under = field.space.getFootholdUnderneath((int) fx, (int) fy - 3, cy, field.space.mbrBottom, 1);
            if (under != null) {
                vc = new VecCtrlMob(field.space);
                vc.ability = 1;
                vc.setActive(true, (int) fx, cy[0], 0, 0, 0, under);
                fh = under;
            }
        }
    }

    public synchronized void advance(Character bot, long now) {
        if (acc < 0) {
            clock = now;
            acc = 0;
        }
        acc += now - clock;
        clock = now;
        acc = Math.min(acc, 10 * STEP_MS);
        while (acc >= STEP_MS) {
            acc -= STEP_MS;
            step(bot, now - acc);
        }
    }

    private void step(Character bot, long t) {
        boolean foe = server && bot.isAlive();
        if (server && held != mob.isBuffedAny(HELD)) {
            held = !held;
            if (held && t >= busyUntil && mob.getStats().hitAnimations() > 0) { // stops where he stands, not at the end of the path he was on
                restart();
                walkOn(bot, foe, t);
                report(HIT1 << 1 | (left ? 1 : 0), 0, 0);
            }
        }
        if (foe && !held && t >= busyUntil) {
            act(bot, t);
        }
        if (ahead.size() * STEP_MS <= FRAG_MS) { // the next report leaves while the last fragment plays
            walkOn(bot, foe, t + ahead.size() * STEP_MS);
            report(-1, 0, 0);
        }
        play();
    }

    /** One 30 ms step of the reported path. */
    private void play() {
        Step s = ahead.remove();
        fx = s.x;
        fy = s.y;
        fh = s.fh;
        mob.setStance(s.stance);
        Point to = new Point((int) Math.round(fx), (int) Math.round(fy));
        if (!to.equals(mob.getPosition())) {
            if (++seen % (FRAG_MS / STEP_MS) == 0) {
                mob.getMap().moveMonster(mob, to);
            } else {
                mob.setPosition(to);
            }
        }
    }

    /** Drops the rest of the path: what comes next starts where the mob stands now. */
    private void restart() {
        ahead.clear();
        frags.clear();
        pathMs = 0;
        px = fx;
        py = fy;
        pathStart = new Point(mob.getPosition());
        left = (mob.getStance() & 1) == 1;
        if (vc != null) {
            vc.setActive(true, (int) Math.round(fx), (int) Math.round(fy) + 1, 0, 0, 0, fh);
        }
    }

    /** Walks or stands on until the report is full (CMovePath flush, 0x6a1502). */
    private void walkOn(Character bot, boolean foe, long t) {
        Point bp = bot.getPosition();
        MonsterStatusEffect buff = mob.getStati(MonsterStatus.SPEED);
        int speed = speedSum(mob) + (buff == null ? 0 : buff.getStati().getOrDefault(MonsterStatus.SPEED, 0)); // [mob+0x228] + [mob+0x224], 0x67a2a2
        if (vc != null) {
            vc.setSpeed(speed, mob.getStats().isMobile());
        }
        int still = 0;
        while (pathMs + still < REPORT_MS) {
            int go = think(bp, foe, t + pathMs + still);
            double x = px, y = py, vx = 0, vy = 0;
            if (vc != null) {
                vc.step(go, false);
                x = vc.apX;
                y = vc.apY - 1;
                vx = vc.apVx;
                vy = vc.apVy;
                if (go != 0 && vx == 0) { // an edge or wall stopped it
                    go = 0;
                    dir = -dir;
                }
            } else if (go != 0 && isFlying()) {
                double dx = bp.x - px, dy = bp.y - 25 - py, len = Math.hypot(dx, dy);
                double s = Math.min(len, pxS(speed) * FRAG_MS / 1000.0);
                if (len >= 1) {
                    x = px + dx / len * s;
                    y = py + dy / len * s;
                }
                vx = (x - px) * 1000 / FRAG_MS;
                vy = (y - py) * 1000 / FRAG_MS;
            }
            if (go == 0 && x == px && y == py) {
                still += FRAG_MS;
                continue;
            }
            if (still > 0) {
                add(px, py, 0, 0, still, false);
                still = 0;
            }
            add(x, y, vx, vy, FRAG_MS, go != 0);
        }
        if (still > 0) {
            add(px, py, 0, 0, still, false);
        }
    }

    /** One fragment of the path. It carries the move action, never the hit or attack (0x67ac66: raw 1 move, 2 stand, 6 fly; anything the mob lacks is one frozen frame). */
    private void add(double x, double y, double vx, double vy, int ms, boolean walks) {
        int stance = (isFlying() ? FLY : walks ? MOVE : STAND) << 1 | (left ? 1 : 0);
        VecSpace.Fh on = vc == null ? null : vc.pfh;
        int n = Math.max(1, Math.round(ms / (float) STEP_MS));
        for (int i = 1; i <= n; i++) {
            ahead.add(new Step(px + (x - px) * i / n, py + (y - py) * i / n, stance, on));
        }
        px = x;
        py = y;
        pathMs += ms;
        if (!server) {
            return;
        }
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(0);
        o.writeShort((int) Math.round(x));
        o.writeShort((int) Math.round(y) + 2);
        o.writeShort((int) Math.round(vx));
        o.writeShort((int) Math.round(vy));
        o.writeShort(on == null ? 0 : on.sn);
        o.writeByte(stance);
        o.writeShort(ms);
        frags.add(o.getBytes());
    }

    /** Decides one step of the path: chase him on his platform, else wander. Returns the walk direction (0 = standing). */
    private int think(Point bp, boolean foe, long t) {
        if (held) {
            return 0;
        }
        if (foe) {
            left = bp.x < px;
            if (BotHit.touching(mob.getId(), new Point((int) Math.round(px), (int) Math.round(py)), left, mob.getPADamage(), bp.x, bp.y) != null) {
                return 0;
            }
        }
        if (!mob.getStats().isMobile()) {
            return 0;
        }
        if (foe && chases(bp)) {
            return dir = left ? -1 : 1;
        }
        if (t >= until) {
            walking = !walking;
            until = t + (walking ? 1500 + Bot.rng().nextInt(3000) : 1000 + Bot.rng().nextInt(2000));
            if (walking && Bot.rng().nextInt(3) == 0) {
                dir = -dir;
            }
        }
        if (!walking) {
            return 0;
        }
        left = dir < 0;
        return dir;
    }

    /** The pending skill, else an attack that reaches him. */
    private void act(Character bot, long t) {
        if (next != null && !mob.isBuffedAny(NO_SKILL) && cast(bot, t) || mob.isBuffedAny(NO_ATTACK)) {
            return;
        }
        Point bp = bot.getPosition();
        int stance = mob.getStance();
        mob.setStance(stance & ~1 | (bp.x < fx ? 1 : 0)); // an attack faces him
        if (!attack(bot, bp, t)) {
            mob.setStance(stance);
        }
    }

    /** Ground mobs chase when the bot stands on their platform; flying mobs always. */
    private boolean chases(Point bp) {
        if (isFlying()) {
            return true;
        }
        BotNav nav = BotNav.of(mob.getMap());
        int p = nav == null ? -1 : nav.platformAt(bp);
        return p >= 0 && p == nav.platformAt(new Point((int) Math.round(px), (int) Math.round(py)));
    }

    private boolean isFlying() {
        return flies(mob);
    }

    /** The client's chooser (0x680655): every attack whose range holds the bot and whose mp cost is covered (types 3 and 4 only every 2.5 s) is a candidate, one is picked at random and goes off now. */
    private boolean attack(Character bot, Point bp, long t) {
        int id = mob.getId();
        List<Integer> ok = new ArrayList<>();
        for (int i = 0; i < BotHit.attackCount(id); i++) {
            Pair<Integer, Integer> cost = MonsterInformationProvider.getInstance().getMobAttackInfo(id, i);
            if (cost != null && mob.getMp() >= cost.getLeft() && BotHit.attacking(mob, i, bp.x, bp.y) != null
                    && (BotHit.type(id, i) < 3 || t - ballAt >= BALL_MS)) {
                ok.add(i);
            }
        }
        if (ok.isEmpty()) {
            return false;
        }
        int i = ok.get(Bot.rng().nextInt(ok.size()));
        mob.canUseAttack(i, false);
        if (BotHit.type(id, i) >= 3) {
            ballAt = t;
        }
        perform(bot, ATTACK1 + i, mob.getStats().getAnimationTime("attack" + (i + 1)), t, 0, 0);
        BotHooks.onMobAttack(mob, i);
        return true;
    }

    /** The pending skill the last report's answer carried (MoveLifeHandler picks it, 0x684b6f runs it): cast it like a controller's skill report. */
    private boolean cast(Character bot, long t) {
        MobSkill s = next;
        next = null;
        if (!mob.canUseSkill(s, true)) {
            return false;
        }
        int ms = mob.getStats().getAnimationTime("skill" + nextAction);
        perform(bot, nextAction + SKILL_ACTION, ms, t, s.getId().type().getId(), s.getId().level());
        MonsterInformationProvider mi = MonsterInformationProvider.getInstance();
        int anim = mi.getMobSkillAnimationTime(s);
        List<Character> banish = new ArrayList<>();
        if (anim > 0 && s.getType() != MobSkillType.BANISH) {
            s.applyDelayedEffect(bot, mob, true, anim);
        } else {
            s.applyEffect(bot, mob, true, banish);
        }
        banish.forEach(c -> c.changeMapBanish(mob.getBanish()));
        return true;
    }

    /** MoveLifeHandler's reply to a report: a random skill of the mob's if it may cast it now. */
    private void plan() {
        next = null;
        if (!server || !mob.hasAnySkill()) {
            return;
        }
        MobSkillId id = mob.getRandomSkill();
        MobSkill s = MobSkillFactory.getMobSkillOrThrow(id.type(), id.level());
        if (mob.canUseSkill(s, false) && s.getHP() >= (int) ((float) mob.getHp() / mob.getMaxHp() * 100) && mob.getMp() >= s.getMpCon()) {
            next = s;
            nextAction = skillAction(mob.getId(), id);
        }
    }

    /** The action's own animation is the report's activity byte; the path stands still under it and then walks on (0x681d99). */
    private void perform(Character bot, int action, int ms, long t, int skillId, int skillLv) {
        restart();
        busyUntil = t + ms;
        attacking = true;
        add(px, py, 0, 0, ms, false);
        int activity = action << 1 | (left ? 1 : 0);
        walkOn(bot, true, t);
        report(activity, skillId, skillLv);
    }

    synchronized void hit(int action, int attackerX, int damage, int kind, long t) {
        if (damage < info(mob.getId(), "pushed", 0) || !mob.getStats().isMobile() || action < HIT1 || action > HIT1 + 2 || t < hitUntil || attacking && t < busyUntil) {
            return;
        }
        int anim = mob.getStats().getAnimationTime("hit" + (action - HIT1 + 1));
        hitUntil = t + Math.max(HIT_STATE_MS, anim);
        busyUntil = t + anim;
        attacking = false;
        restart();
        held = mob.isBuffedAny(HELD);
        int activity = action << 1 | (left ? 1 : 0);
        if (anim >= KB_MIN_ANIM_MS) {
            knock((mob.getPosition().x >= attackerX ? 1 : -1) * (kind == 2 ? KB2_VX : KB_VX), kind == 2 ? KB2_PARAM : KB_PARAM, anim);
        }
        if (pathMs < anim) {
            add(px, py, 0, 0, anim - pathMs, false);
        }
        walkOn(by, by.isAlive(), t);
        report(activity, 0, 0);
    }

    /** The whole impulse at once, in 30 ms chunks (0xa0340c; the engine's for ground mobs, a flyer decays and slides straight). */
    private void knock(int vx, int param, int ms) {
        if (vc != null) {
            vc.knockbackStart(vx, 0);
        } else if (!isFlying()) {
            return;
        }
        double v = vx;
        for (int rem = ms; rem > 0 && v != 0; ) {
            double x = px;
            int frag = 0;
            while (frag < FRAG_MS && rem > 0 && v != 0) {
                int dt = Math.min(rem, STEP_MS);
                rem -= dt;
                frag += dt;
                if (vc != null) {
                    vc.knockbackChunk(dt, param);
                    v = vc.rpV;
                } else {
                    double nv = Math.signum(vx) * Math.max(0, Math.abs(v) - param / 100.0 * dt / 1000.0);
                    x += (v + nv) * dt * 0.0005;
                    v = nv;
                }
            }
            if (vc != null) {
                add(vc.apX, vc.apY - 1, vc.apVx, vc.apVy, frag, false);
            } else {
                add(x, py, v, 0, frag, false);
            }
        }
    }

    private void report(int activity, int skillId, int skillLv) {
        pathMs = 0;
        if (!server) {
            return;
        }
        OutPacket o = new ByteBufOutPacket();
        o.writeByte(frags.size());
        frags.forEach(o::writeBytes);
        byte[] body = o.getBytes();
        frags.clear();
        Point at = pathStart;
        pathStart = new Point((int) Math.round(px), (int) Math.round(py));
        mob.getMap().broadcastMessage(PacketCreator.moveMonster(mob.getObjectId(), false, activity, skillId, skillLv, 0, at,
                BotPackets.in(raw(body)), body.length), mob.getPosition());
        if (skillId == 0) {
            plan();
        } else {
            next = null;
        }
    }

    private static OutPacket raw(byte[] b) {
        OutPacket o = new ByteBufOutPacket();
        o.writeBytes(b);
        return o;
    }
}
