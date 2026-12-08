package server.bot;

import client.Character;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.life.MobSkill;
import server.life.MobSkillFactory;
import server.life.MobSkillId;
import server.life.MobSkillType;
import server.life.Monster;
import server.life.MonsterInformationProvider;
import server.maps.Foothold;
import tools.PacketCreator;
import tools.Pair;
import tools.StringUtil;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The controlling client for mobs the bot leads aggro on: in v84 only the attacker's own client knocks a mob back and
 * reports it (MOVE_LIFE), and the bot has none. Such a mob has no player controller (Monster.botDriven); this class walks it
 * and broadcasts MOVE_MONSTER the way a controller's reports arrive: one 14-byte type-0 fragment per ~90 ms of movement
 * (one for a still stretch), a report once the path is >= 1110 ms (client-truth.log median; CMovePath flush >= 1000 ms,
 * VA 0x6a1502). Ground mobs move with VecCtrlMob (the client CVecCtrlMob: 90 ms walk steps, knockback in 30 ms chunks of the
 * impulse function 0xa0340c); flying mobs keep a straight-line chase. Knockback: bot-client-formulas.md G.
 */
public final class BotMobs {
    static final int STEP_MS = 30;
    static final int FRAG_MS = 90;
    static final int REPORT_MS = 1110;
    static final int KB_VX = 130; // 0x681d41
    static final int KB_PARAM = 40000;
    static final int KB2_VX = 300; // kind 2, 0x681c61
    static final int KB2_PARAM = 20000;
    static final int BALL_MS = 2500; // attack types 3 and 4: 0x680c7b
    static final int SKILL_ACTION = 0x15; // Mob.wz info/skill/N/action + 0x15, 0x684c14
    static final int SPEED_MIN = 10; // 0x67a2aa..0x67a2b9
    static final int SPEED_MAX = 140;
    static final int HIT_STATE_MS = 1000; // 0x681a50
    static final int KB_MIN_ANIM_MS = 90; // 0x681bcb
    static final int STAND = 2; // action ids: stance byte = action << 1 | facing left (stand 4/5 = Cosmic's spawn stance; move is inferred)
    static final int MOVE = 3;
    static final int ATTACK1 = 12; // MOVE_LIFE raw activity 24..41 (MoveLifeHandler)

    private static final Map<Monster, Drive> driven = new ConcurrentHashMap<>();
    private static final Map<Character, Set<Monster>> byBot = new ConcurrentHashMap<>(); // may hold stale mobs, tick() drops them; a global lock here made every bot's tick wait on the others

    private BotMobs() {
    }

    /** `by` (a bot) leads this mob: the server drives it from now on, ticked with that bot only. */
    public static void take(Monster m, Character by) {
        Drive d = driven.computeIfAbsent(m, k -> {
            Drive n = new Drive(k, true);
            n.by = by;
            return n;
        });
        if (d.by == by) {
            byBot.computeIfAbsent(by, b -> ConcurrentHashMap.newKeySet()).add(m);
        }
    }

    /** The mob has another controller (or none) now: the path the client has not been told yet goes out first, so the new controller starts from where it last saw the mob. */
    public static void release(Monster m) {
        Drive d = driven.remove(m);
        if (d != null && d.server && m.isAlive() && m.getMap() != null) {
            d.settle();
        }
    }

    /** Every bot gone: all driven mobs go back to a real controller. */
    static void releaseAll() {
        releaseAll(null);
    }

    /** Bot gone, dead or off: every mob he drives goes back to a real controller. */
    static void releaseAll(Character bot) {
        if (bot == null) {
            byBot.clear();
        } else {
            byBot.remove(bot);
        }
        for (Map.Entry<Monster, Drive> e : new ArrayList<>(driven.entrySet())) {
            if (bot == null || e.getValue().by == bot) {
                e.getKey().aggroRedirectController();
                driven.remove(e.getKey());
            }
        }
    }

    /** A real (non-bot) living player on the map, or null. */
    public static Character realPlayer(server.maps.MapleMap map) {
        if (map == null) {
            return null;
        }
        for (Character c : map.getAllPlayers()) {
            if (!(c.getClient() instanceof BotClient) && c.isLoggedinWorld() && c.isAlive()) {
                return c;
            }
        }
        return null;
    }

    static void tick(Character bot, long now) {
        Set<Monster> mine = byBot.get(bot);
        if (mine == null || mine.isEmpty()) {
            return;
        }
        for (Monster m : mine) {
            Drive d = driven.get(m);
            if (d == null || d.by != bot) {
                mine.remove(m);
                continue;
            }
            if (!m.isAlive() || m.getMap() == null) {
                driven.remove(m);
                mine.remove(m);
            } else if (m.getMap() != bot.getMap()) {
                m.aggroRedirectController();
            } else {
                d.advance(bot, now);
            }
        }
    }

    /** The bot's own attack landed on `m` (hitAction = the byte he sent): the client-side knockback, only on mobs he already drives. */
    static void hit(Monster m, int hitAction, int attackerX, int damage, int kind, long now) {
        Drive d = driven.get(m);
        if (d != null) {
            d.hit(hitAction, attackerX, damage, kind, now);
        }
    }

    /** The attacker's knockback kind (0x98b520..0x98bd8d): 2 for Power Knock-Back or when the weapon's Character.wz info/knockback % roll hits, else 1. */
    static int kind(int skill, int weapon, Random rnd) {
        return skill == 3101003 || skill == 3201003 || weapon > 0 && rnd.nextInt(100) < weaponKnockback(weapon) ? 2 : 1;
    }

    private static int weaponKnockback(int weapon) {
        return WEAPON_KB.computeIfAbsent(weapon, w -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("Weapon/" + StringUtil.getLeftPaddedStr(w + ".img", '0', 12));
            return d == null ? 0 : DataTool.getIntConvert("info/knockback", d, 0);
        });
    }

    private static final Map<Integer, Integer> WEAPON_KB = new ConcurrentHashMap<>();

    static Drive drive(Monster m) {
        return driven.get(m);
    }

    static boolean drives(Monster m) {
        return driven.containsKey(m);
    }

    static boolean flies(Monster m) {
        return m.getStats().animationTimes.containsKey("fly");
    }

    /** The client's speed sum (0x67a2a2..0x67a2bf): 100 + Mob.wz speed (flySpeed for flyers); the engine clamps it 10..140. */
    static int speedSum(Monster m) {
        return 100 + (flies(m) ? info(m.getId(), "flySpeed", info(m.getId(), "speed", 0)) : info(m.getId(), "speed", 0));
    }

    /** Flyers have no engine: the same speed factor on the walk speed, px/s. */
    static double flyPxS(Monster m) {
        return Math.max(SPEED_MIN, Math.min(SPEED_MAX, speedSum(m))) * 0.01 * BotPhysics.WALK_PX_S;
    }

    /** Mob.wz info/skill/N/action of the entry that is this skill (the animation skill<action>). */
    private static final java.util.Map<String, Integer> MOB_SKILL_ACTION = new java.util.concurrent.ConcurrentHashMap<>();

    static int skillAction(int mobId, MobSkillId skill) {
        return MOB_SKILL_ACTION.computeIfAbsent(mobId + "/" + skill.type().getId() + "/" + skill.level(), k -> readSkillAction(mobId, skill));
    }

    private static int readSkillAction(int mobId, MobSkillId skill) {
        Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(mobId + ".img", '0', 11));
        Data list = d == null ? null : d.getChildByPath("info/skill");
        for (int i = 0; list != null && list.getChildByPath(Integer.toString(i)) != null; i++) {
            if (DataTool.getInt(i + "/skill", list, 0) == skill.type().getId() && DataTool.getInt(i + "/level", list, 0) == skill.level()) {
                return DataTool.getInt(i + "/action", list, 0);
            }
        }
        return 0;
    }

    private static final Map<String, Integer> INFO = new ConcurrentHashMap<>();

    static int info(int id, String key, int def) {
        return INFO.computeIfAbsent(id + key, k -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(id + ".img", '0', 11));
            return d == null ? def : DataTool.getIntConvert("info/" + key, d, def);
        });
    }

    /** One mob's state. server = false is the owner's client standing in (BotSim): it only wanders and sends nothing. */
    static final class Drive {
        final Monster mob;
        final boolean server;
        Character by; // the bot that leads it
        double fx;
        double fy;
        long clock;
        long acc = -1;
        long attackUntil;
        long animUntil;
        long hitUntil;
        long ballAt = Long.MIN_VALUE / 2;
        MobSkill next;
        int nextAction;
        int kbParam = KB_PARAM;
        int hitAction;
        double kbV; // px/s, signed
        long kbMs;
        int dir;
        boolean walking;
        long until;
        boolean left;
        int stance;
        final List<byte[]> frags = new ArrayList<>();
        int pathMs;
        int segMs;
        int segStance = -1;
        boolean segMoving;
        double segVx;
        Point pathStart;
        VecCtrlMob vc;
        int engMs, lastMoving;

        Drive(Monster m, boolean server) {
            this.mob = m;
            this.server = server;
            fx = m.getPosition().x;
            fy = m.getPosition().y;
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
                    vc.setSpeed(speedSum(m), m.getStats().isMobile());
                    vc.setActive(true, (int) fx, cy[0], 0, 0, 0, under);
                }
            }
        }

        synchronized void advance(Character bot, long now) {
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
            boolean attacking = t < attackUntil;
            boolean knocked = !attacking && kbMs > 0;
            boolean hurt = !attacking && t < animUntil;
            int moving = 0;
            if (knocked) {
                moving = knock();
            } else {
                if (!attacking && !hurt) {
                    moving = think(bot, t);
                    attacking = t < attackUntil; // an attack that just began keeps its stance
                }
                moving = run(attacking || hurt ? 0 : moving);
            }
            int action = attacking ? stance >> 1 : hurt || knocked ? hitAction : moving != 0 ? MOVE : STAND;
            stance = action << 1 | (left ? 1 : 0);
            mob.setStance(stance);
            if (!server || attacking) {
                return;
            }
            double vx = vc != null ? vc.apVx : knocked ? kbV : moving * flyPxS(mob);
            if (segMs > 0 && (stance != segStance || segMoving && segMs >= FRAG_MS)) {
                boolean hitEnded = isHit(segStance) && !isHit(stance);
                emit();
                if (hitEnded) {
                    flush(-1);
                }
            }
            segStance = stance;
            segMoving = moving != 0 || knocked;
            segVx = vx;
            segMs += STEP_MS;
            pathMs += STEP_MS;
            if (pathMs >= REPORT_MS) {
                emit();
                flush(-1);
            }
        }

        /** Decides this step: attack if the bot is in range, else chase him on his platform / wander. Returns the walk direction (0 = standing). */
        private int think(Character bot, long t) {
            Point bp = bot.getPosition();
            if (server && bot.isAlive()) {
                left = bp.x < fx;
                mob.setStance(STAND << 1 | (left ? 1 : 0));
                if (next != null && cast(bot, t) || attack(bp, t)) {
                    return 0;
                }
                if (BotHit.touching(mob, bp.x, bp.y) != null) {
                    return 0;
                }
            }
            if (!mob.getStats().isMobile()) {
                return 0;
            }
            if (server && bot.isAlive() && chases(bp)) {
                dir = bp.x < fx ? -1 : 1;
                left = dir < 0;
                return isFlying() ? fly(dir * flyPxS(mob) * STEP_MS / 1000.0, bp) : dir;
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
            return isFlying() ? fly(dir * flyPxS(mob) * STEP_MS / 1000.0, bp) : dir;
        }

        /** Ground mobs: the engine walks one 90 ms step per three 30 ms ticks; the walk direction in effect (0 = standing or blocked). */
        private int run(int moving) {
            if (vc == null) {
                return moving;
            }
            engMs += STEP_MS;
            if (engMs >= VecCtrlMob.STEP_MS) {
                engMs = 0;
                vc.step(moving, false);
                put(vc.apX, vc.apY - 1);
                lastMoving = moving;
                if (moving != 0 && vc.apVx == 0) { // an edge or wall stopped it
                    lastMoving = 0;
                    dir = -dir;
                }
            }
            return moving == 0 ? 0 : lastMoving;
        }

        /** Ground mobs chase when the bot stands on their platform; flying mobs always. */
        private boolean chases(Point bp) {
            if (isFlying()) {
                return true;
            }
            BotNav nav = BotNav.of(mob.getMap());
            int p = nav == null ? -1 : nav.platformAt(bp);
            return p >= 0 && p == nav.platformAt(mob.getPosition());
        }

        private boolean isFlying() {
            return flies(mob);
        }

        /** The client's chooser (0x680655): every attack whose range holds the bot and whose mp cost is covered (types 3 and 4 only every 2.5 s) is a candidate, one is picked at random and goes off now. */
        private boolean attack(Point bp, long t) {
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
            perform(ATTACK1 + i, mob.getStats().getAnimationTime("attack" + (i + 1)), t, 0, 0);
            Bot.onMobAttack(mob, i);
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
            perform(nextAction + SKILL_ACTION, ms, t, s.getId().type().getId(), s.getId().level());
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

        private void perform(int action, int ms, long t, int skillId, int skillLv) {
            attackUntil = t + ms;
            stance = action << 1 | (left ? 1 : 0);
            mob.setStance(stance);
            if (segMs > 0) {
                emit();
            }
            if (!frags.isEmpty()) {
                flush(-1, 0, 0);
            }
            segStance = stance;
            segMs = ms;
            segVx = 0;
            emit();
            flush(stance, skillId, skillLv);
        }

        /** One 30 ms step of a flyer toward the bot. */
        private int fly(double dx, Point bp) {
            double dy = bp.y - 25 - fy;
            double len = Math.hypot(bp.x - fx, dy);
            if (len < 1) {
                return 0;
            }
            double s = Math.abs(dx) / len;
            put(fx + (bp.x - fx) * s, fy + dy * s);
            return dx < 0 ? -1 : 1;
        }

        private void put(double x, double y) {
            fx = x;
            fy = y;
            Point to = new Point((int) Math.round(x), (int) Math.round(y));
            if (!to.equals(mob.getPosition())) {
                mob.getMap().moveMonster(mob, to);
            }
        }

        synchronized void hit(int action, int attackerX, int damage, int kind, long t) {
            if (damage < info(mob.getId(), "pushed", 0) || !mob.getStats().isMobile() || action < 6 || action > 8 || t < hitUntil || t < attackUntil) {
                return;
            }
            int anim = mob.getStats().getAnimationTime("hit" + (action - 5));
            hitUntil = t + Math.max(HIT_STATE_MS, anim);
            animUntil = t + anim;
            hitAction = action;
            if (anim >= KB_MIN_ANIM_MS) {
                int vx = kind == 2 ? KB2_VX : KB_VX;
                kbParam = kind == 2 ? KB2_PARAM : KB_PARAM;
                kbV = mob.getPosition().x >= attackerX ? vx : -vx;
                kbMs = anim;
                if (vc != null) {
                    vc.knockbackStart((int) kbV, 0);
                    engMs = 0;
                }
            }
            if (segMs > 0) {
                emit();
            }
            if (server) { // the hit report (0x6818c3) goes out at once, its activity byte the hit stance
                stance = action << 1 | (left ? 1 : 0);
                mob.setStance(stance);
                segStance = stance;
                segMs = STEP_MS;
                emit();
                flush(stance);
            }
        }

        private static boolean isHit(int stance) {
            return stance >> 1 >= 6 && stance >> 1 <= 8;
        }

        /** One 30 ms chunk of the impulse (the engine's for ground mobs; a flyer decays and slides straight). */
        private int knock() {
            kbMs -= STEP_MS;
            if (vc != null) {
                vc.knockbackChunk(STEP_MS, kbParam);
                put(vc.apX, vc.apY - 1);
                if (vc.rpV == 0) {
                    kbMs = 0;
                }
                return 0;
            }
            double v = Math.abs(kbV);
            double nv = Math.max(0, v - kbParam / 100.0 * STEP_MS / 1000.0);
            if (isFlying()) {
                put(fx + Math.signum(kbV) * (v + nv) * STEP_MS * 0.0005, fy);
            }
            kbV = Math.signum(kbV) * nv;
            if (nv == 0) {
                kbMs = 0;
            }
            return 0;
        }

        synchronized void settle() {
            if (segMs > 0) {
                emit();
            }
            flush(-1);
        }

        private void emit() {
            Point p = mob.getPosition();
            Foothold f = mob.getMap().getFootholds().findBelow(new Point(p.x, p.y - 3));
            OutPacket o = new ByteBufOutPacket();
            o.writeByte(0);
            o.writeShort(p.x);
            o.writeShort(p.y + 2);
            o.writeShort((int) Math.round(segVx));
            o.writeShort(0);
            o.writeShort(f == null || isFlying() ? 0 : f.getId());
            o.writeByte(segStance);
            o.writeShort(segMs);
            frags.add(o.getBytes());
            segMs = 0;
        }

        private void flush(int activity) {
            flush(activity, 0, 0);
        }

        private void flush(int activity, int skillId, int skillLv) {
            if (frags.isEmpty()) {
                return;
            }
            OutPacket o = new ByteBufOutPacket();
            o.writeByte(frags.size());
            frags.forEach(o::writeBytes);
            byte[] body = o.getBytes();
            frags.clear();
            pathMs = 0;
            Point at = pathStart;
            pathStart = new Point(mob.getPosition());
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
}
