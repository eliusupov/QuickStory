package server.bot;

import client.Character;
import client.inventory.Item;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.life.LifeFactory;
import server.life.Monster;
import server.maps.Foothold;
import tools.StringUtil;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Live-play mobs for BotSim. In the game the owner's client runs the mobs and the server only relays them; here a seeded
 * Random does it on the BotClock. Movement follows the client (HeavenClient Mob.cpp / Physics.cpp, the source BotPhysics
 * ports): walking pushes with force (100 + Mob.wz speed) x 0.001 per 8 ms tick; a hit of at least Mob.wz `pushed` puts the
 * mob in its hit1 stance pushed away from the attacker with force 0.2 (ground); steady speed = force x GROUNDSLIP 3 /
 * (FRICTION 0.5 + SLOPEFACTOR 0.1) px per tick. Sim-only assumptions (no data): walk 1.5-4.5 s then stand 1-3 s with a 1 in 3
 * chance to turn, respawn RESPAWN_MS after death, a kill drops one meso pile and sometimes one item.
 */
final class BotSimMobs {
    static final long RESPAWN_MS = 8000;
    static final double KB_FORCE = 0.2;
    static final double FORCE_TO_PX_S = 3.0 / (0.5 + 0.1) * 1000.0 / BotPhysics.TICK_MS;
    static final int ETC_ITEM = 4000000; // Blue Snail Shell: a drop that fits any bag

    private static final class Life {
        final int id;
        final Point home;
        Monster mob;
        int hp;
        int dir;
        double fx;
        boolean walking;
        long until;
        long stunUntil;
        int pushDir;
        long respawnAt;

        Life(Monster m, Point home) {
            this.id = m.getId();
            this.home = home;
            this.mob = m;
            this.hp = m.getHp();
        }
    }

    private final BotSim s;
    private final Random rnd;
    private final List<Life> lives = new ArrayList<>();
    int kills, drops;

    BotSimMobs(BotSim s, long seed) {
        this.s = s;
        this.rnd = new Random(seed);
    }

    void add(Monster m) {
        Life l = new Life(m, new Point(m.getPosition()));
        l.fx = m.getPosition().x;
        l.dir = rnd.nextBoolean() ? 1 : -1;
        l.walking = rnd.nextBoolean();
        l.until = BotClock.now() + 500 + rnd.nextInt(3000);
        lives.add(l);
    }

    private static final java.util.Map<String, Integer> INFO = new java.util.HashMap<>();

    private static int info(int id, String key, int def) {
        return INFO.computeIfAbsent(id + key, k -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(id + ".img", '0', 11));
            return d == null ? def : DataTool.getIntConvert("info/" + key, d, def);
        });
    }

    /** Advances every mob by dt ms of the virtual clock. */
    void tick(long now, long dt) {
        for (Life l : lives) {
            if (l.respawnAt > 0) {
                if (now >= l.respawnAt) {
                    l.respawnAt = 0;
                    Monster m = LifeFactory.getMonster(l.id);
                    s.map.spawnMonsterOnGroundBelow(m, l.home);
                    l.mob = m;
                    l.hp = m.getHp();
                    l.fx = m.getPosition().x;
                }
                continue;
            }
            if (!l.mob.isAlive()) {
                died(l, now);
                continue;
            }
            if (l.mob.getHp() < l.hp) {
                hit(l, l.hp - l.mob.getHp(), now);
            }
            l.hp = l.mob.getHp();
            walk(l, now, dt);
        }
    }

    private void died(Life l, long now) {
        l.respawnAt = now + RESPAWN_MS;
        kills++;
        Character bot = s.bot;
        Point at = l.mob.getPosition();
        int level = Math.max(1, l.mob.getLevel());
        s.map.spawnMesoDrop(level + rnd.nextInt(level * 2 + 1), at, l.mob, bot, false, (byte) 0, (short) 0);
        drops++;
        if (rnd.nextInt(100) < 40) {
            s.map.spawnItemDrop(l.mob, bot, new Item(ETC_ITEM, (short) 0, (short) 1), at, (byte) 0, false);
            drops++;
        }
    }

    /** A hit of at least `pushed` damage puts the mob in hit1 for the animation's length, thrown away from the attacker. */
    private void hit(Life l, int damage, long now) {
        if (l.mob.isBoss() || !l.mob.getStats().isMobile() || damage < info(l.id, "pushed", 0)) {
            return;
        }
        l.stunUntil = now + l.mob.getStats().getAnimationTime("hit1");
        l.pushDir = l.mob.getPosition().x >= s.bot.getPosition().x ? 1 : -1;
        l.dir = l.pushDir;
        l.walking = false;
        l.until = l.stunUntil + 300 + rnd.nextInt(1000);
    }

    private void walk(Life l, long now, long dt) {
        if (now < l.stunUntil) {
            step(l, l.pushDir * KB_FORCE * FORCE_TO_PX_S * dt / 1000.0);
            return;
        }
        if (!l.mob.getStats().isMobile() || l.mob.isBoss()) {
            return;
        }
        if (now >= l.until) {
            l.walking = !l.walking;
            l.until = now + (l.walking ? 1500 + rnd.nextInt(3000) : 1000 + rnd.nextInt(2000));
            if (l.walking && rnd.nextInt(3) == 0) {
                l.dir = -l.dir;
            }
        }
        if (!l.walking) {
            return;
        }
        double v = Math.max(0, 100 + info(l.id, "speed", 0)) * 0.001 * FORCE_TO_PX_S;
        if (!step(l, l.dir * v * dt / 1000.0)) {
            l.dir = -l.dir;
        }
    }

    /** Moves along the platform; false (and no move) when the step would leave it. */
    private boolean step(Life l, double dx) {
        BotNav nav = BotNav.of(s.map);
        Point p = l.mob.getPosition();
        double nx = l.fx + dx;
        Foothold f = s.map.getFootholds().findBelow(new Point((int) Math.round(nx), p.y - 3));
        if (f == null) {
            return false;
        }
        Point to = new Point((int) Math.round(nx), f.calculateFooting((int) Math.round(nx)) - 1);
        if (nav.platformAt(to) != nav.platformAt(p)) {
            return false;
        }
        l.fx = nx;
        s.map.moveMonster(l.mob, to);
        return true;
    }
}
