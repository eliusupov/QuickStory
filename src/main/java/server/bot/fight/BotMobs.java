package server.bot.fight;

import server.bot.BotCache;
import client.Character;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.bot.BotClient;
import server.bot.physics.BotPhysics;
import server.life.MobSkillId;
import server.life.Monster;
import tools.StringUtil;

import java.awt.Point;
import java.util.ArrayList;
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

    private static final Map<Monster, BotMobDrive> driven = new ConcurrentHashMap<>();
    private static final Map<Character, Set<Monster>> byBot = new ConcurrentHashMap<>(); // may hold stale mobs, tick() drops them; a global lock here made every bot's tick wait on the others; insertion order, so the shared rng is drawn in the same mob order every run

    private BotMobs() {
    }

    /** `by` (a bot) leads this mob: the server drives it from now on, ticked with that bot only. */
    public static void take(Monster m, Character by) {
        BotMobDrive d = driven.computeIfAbsent(m, k -> {
            BotMobDrive n = new BotMobDrive(k, true);
            n.by = by;
            return n;
        });
        if (d.by == by) {
            byBot.computeIfAbsent(by, b -> new java.util.concurrent.CopyOnWriteArraySet<>()).add(m);
        }
    }

    /** The mob has another controller (or none) now: the path the client has not been told yet goes out first, so the new controller starts from where it last saw the mob. */
    public static void release(Monster m) {
        BotMobDrive d = driven.remove(m);
        if (d != null && d.server && m.isAlive() && m.getMap() != null) {
            d.settle();
        }
    }

    /** Every bot gone: all driven mobs go back to a real controller. */
    public static void releaseAll() {
        releaseAll(null);
    }

    /** Bot gone, dead or off: every mob he drives goes back to a real controller. */
    public static void releaseAll(Character bot) {
        if (bot == null) {
            byBot.clear();
        } else {
            byBot.remove(bot);
        }
        for (Map.Entry<Monster, BotMobDrive> e : new ArrayList<>(driven.entrySet())) {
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

    public static void tick(Character bot, long now) {
        BotAran.tick(bot, now);
        Set<Monster> mine = byBot.get(bot);
        if (mine == null || mine.isEmpty()) {
            return;
        }
        for (Monster m : mine) {
            BotMobDrive d = driven.get(m);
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
        BotMobDrive d = driven.get(m);
        if (d != null) {
            d.hit(hitAction, attackerX, damage, kind, now);
        }
    }

    /** The attacker's knockback kind (0x98b520..0x98bd8d): 2 for Power Knock-Back or when the weapon's Character.wz info/knockback % roll hits, else 1. */
    static int kind(int skill, int weapon, Random rnd) {
        return skill == 3101003 || skill == 3201003 || weapon > 0 && rnd.nextInt(100) < weaponKnockback(weapon) ? 2 : 1;
    }

    private static int weaponKnockback(int weapon) {
        return BotCache.get(WEAPON_KB, weapon, w -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.CHARACTER).getData("Weapon/" + StringUtil.getLeftPaddedStr(w + ".img", '0', 12));
            return d == null ? 0 : DataTool.getIntConvert("info/knockback", d, 0);
        });
    }

    private static final Map<Integer, Integer> WEAPON_KB = new ConcurrentHashMap<>();

    public static BotMobDrive drive(Monster m) {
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
        return BotCache.get(MOB_SKILL_ACTION, mobId + "/" + skill.type().getId() + "/" + skill.level(), k -> readSkillAction(mobId, skill));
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
        return BotCache.get(INFO, id + key, k -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(id + ".img", '0', 11));
            return d == null ? def : DataTool.getIntConvert("info/" + key, d, def);
        });
    }
}
