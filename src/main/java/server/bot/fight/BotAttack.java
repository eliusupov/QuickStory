package server.bot.fight;

import server.bot.Bot;
import server.StatEffect;
import server.life.Monster;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.List;

/** One weapon family's way to choose and send an attack; Bot only talks to this. */
public interface BotAttack {
    /** What one swing hits: skill (0 = basic attack), its effect, the mobs in its box, the side it faces. */
    record Swing(int skill, StatEffect fx, List<Monster> mobs, boolean left) {
    }

    /** Best attack from here, or null when nothing is in reach; left = the side to face (null: either). */
    Swing pick(Bot b, MapleMap map, Point pos, Boolean left);

    /** Sends the swing the way the real client does and holds the body for its animation. */
    void send(Bot b, Swing sw);

    /** Families a bot logs in as: Explorer, Cygnus and Evan; each new family is added when its combat and progression are done. */
    java.util.Set<server.bot.JobFamily.Family> LIVE = java.util.Set.of(server.bot.JobFamily.Family.EXPLORER, server.bot.JobFamily.Family.CYGNUS, server.bot.JobFamily.Family.EVAN);

    /** Jobs a bot can play today: Beginners, every Explorer, Cygnus and Evan line. */
    static boolean playable(int jobId) {
        server.bot.JobFamily.Family f = server.bot.JobFamily.of(jobId);
        return jobId >= 0 && LIVE.contains(f) && (f != server.bot.JobFamily.Family.EXPLORER || jobId < 600);
    }

    /** The family a weapon belongs to: wand / staff magic, bow / crossbow / claw / gun ranged, the rest melee; a mage casts whatever he holds (v84 magic needs no wand). */
    static BotAttack family(int jobId, int weaponId) {
        int t = weaponId / 10000;
        if (BotAran.aran(jobId) && t == 144) {
            return BotAran.INSTANCE;
        }
        return jobId % 1000 / 100 == 2 || t == 137 || t == 138 ? BotMagic.INSTANCE : t == 145 || t == 146 || t == 147 || t == 149 ? BotRanged.INSTANCE : BotMelee.INSTANCE;
    }
}
