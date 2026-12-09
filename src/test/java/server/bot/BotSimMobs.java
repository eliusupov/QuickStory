package server.bot;

import client.Character;
import client.inventory.Item;
import server.bot.fight.BotMobDrive;
import server.life.LifeFactory;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Live-play mobs for BotSim. In the game the owner's client runs the mobs until the bot leads the aggro, then the server does
 * (BotMobs, the same code the game runs). Here the owner's client is a BotMobDrive that only wanders: walk 1.5-4.5 s then
 * stand 1-3 s with a 1 in 3 chance to turn (sim-only assumption, no data). Also sim-only: respawn RESPAWN_MS after death,
 * a kill drops one meso pile and sometimes one item.
 */
public final class BotSimMobs {
    static final long RESPAWN_MS = 8000;
    static final int ETC_ITEM = 4000000; // Blue Snail Shell: a drop that fits any bag

    private static final class Life {
        final int id;
        final Point home;
        Monster mob;
        BotMobDrive drive;
        long respawnAt;

        Life(Monster m, Point home) {
            this.id = m.getId();
            this.home = home;
            this.mob = m;
            this.drive = new BotMobDrive(m, false);
        }
    }

    private final BotSim s;
    private final Random rnd;
    private final List<Life> lives = new ArrayList<>();
    public int kills, drops;
    /** false: a kill drops only what the map's own drop path rolls (real drop rows in MonsterInformationProvider). */
    public boolean fakeDrops = true;
    /** false: a dead mob stays dead, like the Kerning stage 5 mobs (mobTime -1). */
    public boolean respawn = true;

    BotSimMobs(BotSim s, long seed) {
        this.s = s;
        this.rnd = new Random(seed);
    }

    void add(Monster m) {
        lives.add(new Life(m, new Point(m.getPosition())));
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
                    l.drive = new BotMobDrive(m, false);
                }
                continue;
            }
            if (!l.mob.isAlive()) {
                died(l, now);
            } else if (!l.mob.isBotDriven()) {
                l.drive.advance(s.bot, now);
            }
        }
    }

    private void died(Life l, long now) {
        l.respawnAt = respawn ? now + RESPAWN_MS : Long.MAX_VALUE;
        kills++;
        if (!fakeDrops) {
            return;
        }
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
}
