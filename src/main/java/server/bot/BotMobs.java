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
import server.maps.MapleMap;
import tools.PacketCreator;
import tools.Pair;
import tools.StringUtil;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The controlling client for mobs the bot leads aggro on: in v84 only the attacker's own client knocks a mob back and
 * reports it (MOVE_LIFE), and the bot has none. Such a mob has no player controller (Monster.botDriven); this class walks it
 * and broadcasts MOVE_MONSTER the way a controller's reports arrive: one 14-byte type-0 fragment per ~90 ms of movement
 * (one for a still stretch), a report once the path is >= 1110 ms (client-truth.log median; CMovePath flush >= 1000 ms,
 * VA 0x6a1502). Physics runs in 30 ms chunks like the impulse function 0xa0340c. Knockback: bot-client-formulas.md G.
 */
public final class BotMobs {
    static final int STEP_MS = 30;
    static final int FRAG_MS = 90;
    static final int REPORT_MS = 1110;
    static final double FORCE_TO_PX_S = 3.0 / (0.5 + 0.1) * 1000.0 / BotPhysics.TICK_MS; // HeavenClient Physics.cpp: force x GROUNDSLIP / (FRICTION + SLOPEFACTOR)
    static final int KB_VX = 130; // 0x681d41
    static final int KB_PARAM = 40000;
    static final int KB2_VX = 300; // kind 2, 0x681c61
    static final int KB2_PARAM = 20000;
    static final int BALL_MS = 2500; // attack types 3 and 4: 0x680c7b
    static final int SKILL_ACTION = 0x15; // Mob.wz info/skill/N/action + 0x15, 0x684c14
    static final int SPEED_MIN = 10; // 0x67a2aa..0x67a2b9
    static final int SPEED_MAX = 140;
    static final double DECEL_DIV = 100.0; // [CMob+0x50c] physics factors, 0x67a1dd
    static final int HIT_STATE_MS = 1000; // 0x681a50
    static final int KB_MIN_ANIM_MS = 90; // 0x681bcb
    static final int STAND = 2; // action ids: stance byte = action << 1 | facing left (stand 4/5 = Cosmic's spawn stance; move is inferred)
    static final int MOVE = 3;
    static final int ATTACK1 = 12; // MOVE_LIFE raw activity 24..41 (MoveLifeHandler)

    private static final Map<Monster, Drive> driven = new ConcurrentHashMap<>();

    private BotMobs() {
    }

    /** `by` (a bot) leads this mob: the server drives it from now on, ticked with that bot only. */
    public static void take(Monster m, Character by) {
        driven.computeIfAbsent(m, k -> {
            Drive d = new Drive(k, true);
            d.by = by;
            return d;
        });
    }

    /** The mob has another controller (or none) now. */
    public static void release(Monster m) {
        driven.remove(m);
    }

    /** Every bot gone: all driven mobs go back to a real controller. */
    static void releaseAll() {
        releaseAll(null);
    }

    /** Bot gone, dead or off: every mob he drives goes back to a real controller. */
    static void releaseAll(Character bot) {
        for (Map.Entry<Monster, Drive> e : new ArrayList<>(driven.entrySet())) {
            if (bot == null || e.getValue().by == bot) {
                e.getKey().aggroRedirectController();
                driven.remove(e.getKey());
            }
        }
    }

    static void tick(Character bot, long now) {
        for (Map.Entry<Monster, Drive> e : driven.entrySet()) {
            Monster m = e.getKey();
            if (e.getValue().by != bot) {
                continue;
            }
            if (!m.isAlive() || m.getMap() == null) {
                driven.remove(m);
            } else if (m.getMap() != bot.getMap()) {
                m.aggroRedirectController();
            } else {
                e.getValue().advance(bot, now);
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

    /** The client's speed percent (0x67a2a2..0x67a2bf): (100 + Mob.wz speed, flySpeed for flyers) clamped 10..140, then x 0.01 into the walk force; HeavenClient force to px/s. */
    static double walkPxS(Monster m) {
        int base = flies(m) ? info(m.getId(), "flySpeed", info(m.getId(), "speed", 0)) : info(m.getId(), "speed", 0);
        return Math.max(SPEED_MIN, Math.min(SPEED_MAX, 100 + base)) * 0.001 * FORCE_TO_PX_S;
    }

    /** Mob.wz info/skill/N/action of the entry that is this skill (the animation skill<action>). */
    static int skillAction(int mobId, MobSkillId skill) {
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
        }

        void advance(Character bot, long now) {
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
            } else if (!attacking && !hurt) {
                moving = think(bot, t);
                attacking = t < attackUntil; // an attack that just began keeps its stance
            }
            int action = attacking ? stance >> 1 : hurt || knocked ? hitAction : moving != 0 ? MOVE : STAND;
            stance = action << 1 | (left ? 1 : 0);
            mob.setStance(stance);
            if (!server || attacking) {
                return;
            }
            double vx = knocked ? kbV : moving * walkPxS(mob);
            if (segMs > 0 && (stance != segStance || segMoving && segMs >= FRAG_MS)) {
                emit();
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
                return walk(dir * walkPxS(mob) * STEP_MS / 1000.0, bp);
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
            int w = walk(dir * walkPxS(mob) * STEP_MS / 1000.0, bp);
            if (w == 0) {
                dir = -dir;
            }
            return w;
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

        /** One 30 ms step along the ground (or through the air); 0 when it would leave the platform, else the direction. */
        private int walk(double dx, Point bp) {
            if (isFlying()) {
                double dy = bp.y - 25 - fy;
                double len = Math.hypot(bp.x - fx, dy);
                if (len < 1) {
                    return 0;
                }
                double s = Math.abs(dx) / len;
                put(fx + (bp.x - fx) * s, fy + dy * s);
                return dx < 0 ? -1 : 1;
            }
            return ground(fx + dx) ? (dx < 0 ? -1 : 1) : 0;
        }

        private boolean ground(double nx) {
            MapleMap map = mob.getMap();
            BotNav nav = BotNav.of(map);
            Point p = mob.getPosition();
            Foothold f = map.getFootholds().findBelow(new Point((int) Math.round(nx), p.y - 3));
            if (f == null || nav == null) {
                return false;
            }
            Point to = new Point((int) Math.round(nx), f.calculateFooting((int) Math.round(nx)) - 1);
            if (nav.platformAt(to) != nav.platformAt(p)) {
                return false;
            }
            put(nx, to.y);
            return true;
        }

        private void put(double x, double y) {
            fx = x;
            fy = y;
            Point to = new Point((int) Math.round(x), (int) Math.round(y));
            if (!to.equals(mob.getPosition())) {
                mob.getMap().moveMonster(mob, to);
            }
        }

        void hit(int action, int attackerX, int damage, int kind, long t) {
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
            }
            if (segMs > 0) {
                emit();
            }
        }

        /** One 30 ms chunk of the impulse: v' = max(0, v - param/100 dt), x += (v + v') dt / 2; an edge clamps x and keeps a third of v (0xb92600). */
        private int knock() {
            double v = Math.abs(kbV);
            double nv = Math.max(0, v - kbParam / DECEL_DIV * STEP_MS / 1000.0);
            double dx = Math.signum(kbV) * (v + nv) * STEP_MS * 0.0005;
            kbMs -= STEP_MS;
            kbV = Math.signum(kbV) * nv;
            if (!isFlying() && !ground(fx + dx)) {
                BotNav nav = BotNav.of(mob.getMap());
                BotNav.Plat pl = nav == null ? null : nav.plats.get(nav.platformAt(mob.getPosition()));
                if (pl != null) {
                    ground(Math.max(pl.x1(), Math.min(pl.x2(), fx + dx)));
                }
                kbV /= 3;
            } else if (isFlying()) {
                put(fx + dx, fy);
            }
            if (nv == 0) {
                kbMs = 0;
            }
            return 0;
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
