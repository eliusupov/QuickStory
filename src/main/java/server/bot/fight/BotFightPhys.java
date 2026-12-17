package server.bot.fight;

import client.inventory.Item;

import java.util.Set;

/** Physical damage lines: client-exact striker, move and mob maths. */
final class BotFightPhys {
    private BotFightPhys() {
    }

    private static final int S_STR = 0;
    private static final int S_DEX = 1;
    private static final int S_LUK = 3;
    private static final Set<Integer> SHOOT = Set.of(0x16, 0x17, 0x18, 0x19, 0x1a, 0x1b, 0x38, 0x5d, 0x58, 0x4d, 0x56, 0x57, 0x63, 0x5c, 0x64, 0x77, 0xa8, 0xa9);
    private static final Set<Integer> NO_PDD = Set.of(1311005, 4111004, 4211002, 5121004);
    private static final Set<Integer> NO_CRIT = Set.of(3211003, 4111004, 4221001);
    private static final Set<Integer> RUSH = Set.of(1121006, 1221007, 1321003, 1221009);

    /**
     * How the client builds a physical line: d = (U(main x f, main) x mult + sum of the secBits stats) x attack x scale; half = LUK rolled from LUK / 2 (Lucky Seven,
     * Triple Throw). main and secBits use 0 STR, 1 DEX, 2 INT, 3 LUK (secBits bit i = stat i).
     */
    record Formula(int main, int secBits, double mult, double scale, boolean half) {
    }

    /**
     * Main stat, secondary stats, multiplier and scale per weapon type, v84 client PDamage 0x7b2a06 (jump table 0x7b52a6, weapon type 0x462cca; run in Unicorn, 0 mismatches):
     * swords 4.0 / 4.6, axes and BW 4.4 swing 3.2 stab (2H 4.8 / 3.4), spear and polearm 3.0 / 5.0 and 5.0 / 3.0, knuckle STR 4.8, thief dagger and claw LUK 3.6 + STR + DEX
     * (a dagger below a thief job is STR 4.0), bow DEX 3.4, crossbow and gun DEX 3.6, + STR, type 39 4.2 (job 500: 3.0). Ranged weapons on a non-shoot action fall back to
     * bow / crossbow DEX 3.4 scale 1/150, claw LUK 1.0 scale 1/150, gun DEX 1.0 scale 0.005; action 0x20 STR 1.0 scale 0.005. swing = a rush-style skill rolled a swing.
     * Null when the client computes no damage (no weapon). Aran: action codes 0x7a.. are not swings (polearm 3.0), Combo Critical in `Crit`; Combo Ability's attack is the caller's (BotAran).
     */
    static Formula formula(int wt, int job, int action, int skill, boolean swing) {
        boolean shoot = SHOOT.contains(action);
        if ((wt == 45 || wt == 46) && !shoot) {
            return new Formula(S_DEX, 0b0001, 3.4, 1 / 150.0, false);
        }
        if (wt == 49 && !(shoot || action == 0x5f || action == 0x60 || skill == 5201002 || skill == 5221003 || skill == 5221007 || skill == 5221008)) {
            return action == 0x4f || action == 0x4e ? new Formula(S_DEX, 0b0001, 1.8, 0.01, false) : new Formula(S_DEX, 0b0001, 1.0, 0.005, false);
        }
        if (wt == 47 && !(shoot || skill == 4221001 || skill == 4121008 || skill == 14101006 || skill == 14111006)) {
            return new Formula(S_LUK, 0b0011, 1.0, 1 / 150.0, false);
        }
        if (action == 0x20) {
            return new Formula(S_STR, 0b0010, 1.0, 0.005, false);
        }
        boolean sw = action >= 5 && action <= 15 || swing;
        return switch (wt) {
            case 30 -> new Formula(S_STR, 0b0010, 4.0, 0.01, false);
            case 33 -> job % 1000 / 100 == 4 ? new Formula(S_LUK, 0b0011, 3.6, 0.01, false) : new Formula(S_STR, 0b0010, 4.0, 0.01, false);
            case 31, 32, 37, 38 -> new Formula(S_STR, 0b0010, sw ? 4.4 : 3.2, 0.01, false);
            case 39 -> new Formula(S_STR, 0b0010, job == 500 ? 3.0 : 4.2, 0.01, false);
            case 40 -> new Formula(S_STR, 0b0010, 4.6, 0.01, false);
            case 41, 42 -> new Formula(S_STR, 0b0010, sw ? 4.8 : 3.4, 0.01, false);
            case 43, 44 -> new Formula(S_STR, 0b0010, skill == 1311006 ? 4.0 : ((wt == 43) ^ sw) ? 5.0 : 3.0, 0.01, false);
            case 45 -> new Formula(S_DEX, 0b0001, 3.4, 0.01, false);
            case 46, 49 -> new Formula(S_DEX, 0b0001, 3.6, 0.01, false);
            case 47 -> skill == 4001344 || skill == 4121007 || skill == 14001004 || skill == 14111005
                    ? new Formula(S_LUK, 0, 5.0, 0.01, true) : new Formula(S_LUK, 0b0011, 3.6, 0.01, false);
            case 48 -> new Formula(S_STR, 0b0010, 4.8, 0.01, false);
            default -> null;
        };
    }

    /** Ranged attack: W = clamp(T + trunc(T x pct / 100), 0, 1999), T = attack + bullet attack (WATK getter 0x7a0add; the Item.wz property of the bullet attack is unconfirmed, caller's job). */
    static int rangedWatk(int base, int bulletAttack, int pct) {
        int t = base + bulletAttack;
        if (pct > 0) {
            t += (int) (t * pct / 100.0);
        }
        return Math.min(1999, Math.max(0, t));
    }

    /** Client weapon crit skill (0x7873cd): bow / crossbow 3000001 (13000000 for job / 1000 == 1) and claw 4100001 (14100001) on a ranged attack, knuckle 15110000 for any job. 0 for the rest. */
    static int weaponCritSkill(int job, int wt, boolean ranged) {
        boolean cygnus = job / 1000 == 1;
        return (wt == 45 || wt == 46) && ranged ? (cygnus ? 13000000 : 3000001) : wt == 47 && ranged ? (cygnus ? 14100001 : 4100001) : wt == 48 ? 15110000 : 0;
    }

    /** Client element index of a weapon charge buff (Fire / Flame 2, Ice / Blizzard 1, Thunder / Lightning 3, Holy / Divine 5), 0 for any other skill. */
    static int chargeElement(int skillId) {
        return switch (skillId) {
            case 1211003, 1211004 -> 2;
            case 1211005, 1211006 -> 1;
            case 1211007, 1211008 -> 3;
            case 1221003, 1221004 -> 5;
            default -> 0;
        };
    }

    /** Player side of a physical hit: acc = accuracy total, step = mastery step, bulletId = the projectile item (0 melee), stats are totals. */
    record Striker(int job, int level, int str, int dex, int intl, int luk, int watk, int step, int acc, int weaponId, int bulletId) {
        int stat(int slot) {
            return switch (slot) {
                case S_STR -> str;
                case S_DEX -> dex;
                case 2 -> intl;
                default -> luk;
            };
        }
    }

    /** One attack: skill id (0 basic), client action code, ranged attack packet, skill percent (Skill.wz `damage`), `prop`, element index (client) and `x` for 3111003 / 3211003. */
    record Move(int skill, int action, boolean ranged, int pct, int prop, int element, int x) {
    }

    /** level, defense, avoid (both sums) and the 8 element states (0 normal, 1 immune, 2 strong, 3 weak). */
    record PhysMob(int level, int pdd, int avoid, int[] elem) {
    }

    /** Weapon charge buff data: skill id, its `damage` percent and `z`. */
    record Charge(int skill, int damage, int z) {
    }

    /**
     * Crit inputs: the weapon crit skill level (0 = not learned) with its Skill.wz `prop` (rate) and damage percent, the Sharp Eyes word (rate << 8 | 100 + damage %, 0 without it),
     * and Stun Mastery (5110000) on a stunned mob.
     */
    record Crit(int level, int rate, int dmg, int sharpEyes, boolean stun, int stunRate, int stunDmg, boolean combo, int comboRate, int comboDmg) {
        Crit(int level, int rate, int dmg, int sharpEyes, boolean stun, int stunRate, int stunDmg) {
            this(level, rate, dmg, sharpEyes, stun, stunRate, stunDmg, false, 0, 0);
        }
    }

    record Hit(int damage, boolean crit) {
    }

    /**
     * One physical line, v84 client PDamage 0x7b2a06 (closed form, emulated in Unicorn against the real function: thousands of random cases, 0 mismatches). rolls supplies the
     * client's rnd % 10^7 in draw order (immunity, [Snipe | prop], hit, [rush swing], stat, defense, [crit], [floor]); line = index of the line of a multi-line skill.
     * Returns damage 0 for a miss. Not modelled (unconfirmed item-derived terms, taken as 0 / neutral): A+0x48..0x54, 0x633, 0x657..0x683, mob flags 0x120 / 0x144 / 0x1e8 / 0xec,
     * double damage C+0x7f8, T+0x7c floor and boss, fixed-HP skills 1009 / 1020, action 0x3c (Assassinate) crit, Aran and Cygnus branches. Element ignore and boost are 0 for a bot.
     */
    static Hit physLine(Striker s, Move m, PhysMob mob, Charge charge, Crit crit, int line, java.util.function.IntSupplier rolls) {
        int skill = m.skill();
        rolls.getAsInt();
        if (skill == 3221007 && m.ranged()) {
            return new Hit((int) (199999 - ((10000.0 * rolls.getAsInt()) * BotFight.ROLL_K)), false);
        }
        if ((skill == 4121008 || skill == 21110006) && !((100.0 * rolls.getAsInt()) * BotFight.ROLL_K < m.prop())) {
            return new Hit(0, false);
        }
        int acc = Math.min(999, Math.max(0, s.acc()));
        double pp = acc * 100.0 / (Math.max(0, mob.level() - s.level()) * 10.0 + 255.0);
        if (BotFight.roll(pp * 0.7, pp * 1.3, rolls.getAsInt()) < Math.min(999, Math.max(0, mob.avoid()))) {
            return new Hit(0, false);
        }
        boolean swing = false;
        if (RUSH.contains(skill)) {
            swing = BotFight.roll(0, 5.0, rolls.getAsInt()) < 3.0;
        }
        if ((skill == 1121008 || skill == 11111004) && line == 1) {
            swing = true;
        }
        int wt = BotFight.weaponType(s.weaponId());
        Formula f = formula(wt, s.job(), m.action(), skill, swing);
        double d = 0.0;
        if (f != null) {
            int r = rolls.getAsInt();
            double u = f.half() ? BotFight.roll(s.luk() * 0.5, s.luk(), r) : BotFight.roll(s.stat(f.main()) * ((s.step() * 5 + 10) * BotFight.MASTERY_K), s.stat(f.main()), r);
            int sec = 0;
            for (int i = 0; i < 4; i++) {
                if ((f.secBits() >> i & 1) != 0) {
                    sec += s.stat(i);
                }
            }
            d = (u * f.mult() + sec) * s.watk() * f.scale();
            if (wt == 49 && f.mult() == 3.6 && (skill == 5211004 && s.bulletId() / 1000 != 2331 || skill == 5211005 && s.bulletId() / 1000 != 2332)) {
                d *= 0.5;
            }
        }
        if (s.level() < mob.level()) {
            d = (100.0 - (mob.level() - s.level())) * d * 0.01;
        }
        if (skill != 0) {
            double a1 = skill == 3111003 || skill == 3211003 ? m.x() * BotFight.FLOAT_PERCENT : 1.0;
            d = BotFightMagic.elementState(d, mob.elem()[m.element()], a1, 0.0);
        }
        if (charge != null && chargeElement(charge.skill()) != 0) {
            d = BotFightMagic.elementState(charge.damage() * BotFight.FLOAT_PERCENT * d, mob.elem()[chargeElement(charge.skill())], charge.z() * BotFight.FLOAT_PERCENT, 0.0);
        }
        if (!NO_PDD.contains(skill)) {
            double p = Math.min(1999, Math.max(0, mob.pdd()));
            d -= BotFight.roll(p * 0.5, p * 0.6, rolls.getAsInt());
        }
        int base = (int) d;
        if (m.pct() > 0) {
            d = m.pct() * 0.01 * d;
        }
        boolean crited = false;
        if (crit != null && !NO_CRIT.contains(skill)) {
            int v = crit.sharpEyes();
            int rate = (crit.level() > 0 ? crit.rate() : 0) + Math.min(100, Math.max(0, v >> 8));
            int cdm = crit.level() > 0 ? crit.dmg() : 0;
            int dmg = v > 0 ? cdm + (v & 0xff) + (cdm == 0 ? 100 : 0) : cdm;
            dmg = dmg == 0 ? 100 : dmg;
            if (crit.stun()) {
                rate += Math.min(100, Math.max(0, crit.stunRate()));
                dmg += crit.stunDmg();
            }
            if (crit.combo()) { // Combo Critical (0x7b2d04): after the stun term, +100 and its own damage
                rate += crit.comboRate();
                dmg += 100 + crit.comboDmg();
            }
            if (rate > 0 && dmg > 0 && (crit.level() > 0 || v != 0 || crit.stun() || crit.combo()) && rolls.getAsInt() * BotFight.PERCENT_K < rate) {
                crited = true;
                d = d + (dmg - 100) * 0.01 * base;
            }
        }
        d = (100 * d) * 0.01;
        if (skill == 5121007 || skill == 15111004) {
            d = line == 4 ? d + d : line == 5 ? d * 4.0 : d;
        }
        if (d < 0) {
            rolls.getAsInt();
        }
        return new Hit((int) Math.min(199999.0, Math.max(1.0, d)), crited);
    }
}
