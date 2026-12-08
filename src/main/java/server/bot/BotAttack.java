package server.bot;

import server.StatEffect;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.List;

/** One weapon family's way to choose and send an attack; Bot only talks to this. */
interface BotAttack {
    /** What one swing hits: skill (0 = basic attack), its effect, the mobs in its box, the side it faces. */
    record Swing(int skill, StatEffect fx, List<Monster> mobs, boolean left) {
    }

    /** Best attack from here, or null when nothing is in reach; left = the side to face (null: either). */
    Swing pick(Bot b, MapleMap map, Point pos, Boolean left);

    /** Sends the swing the way the real client does and holds the body for its animation. */
    void send(Bot b, Swing sw);

    /** Jobs a bot can play today: Beginners (starter-weapon melee) and the Warrior line. The one place to extend when a family is wired. */
    static boolean playable(int jobId) {
        return jobId == 0 || jobId / 100 == 1;
    }

    /** The family a weapon belongs to; every weapon is melee until ranged and magic exist. */
    static BotAttack family(int weaponId) {
        int t = weaponId / 10000;
        return t == 137 || t == 138 ? BotMagic.INSTANCE : t == 145 || t == 146 || t == 147 || t == 149 ? BotRanged.INSTANCE : BotMelee.INSTANCE;
    }
}
