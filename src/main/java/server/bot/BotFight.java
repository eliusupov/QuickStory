package server.bot;

import client.BuffStat;
import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.inventory.WeaponType;
import constants.skills.Assassin;
import constants.skills.Bandit;
import constants.skills.Bowmaster;
import constants.skills.Brawler;
import constants.skills.Crossbowman;
import constants.skills.Fighter;
import constants.skills.Gunslinger;
import constants.skills.Hunter;
import constants.skills.Marksman;
import constants.skills.Page;
import constants.skills.Spearman;
import provider.Data;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.ItemInformationProvider;
import server.life.Monster;
import tools.StringUtil;

import java.awt.Point;
import java.awt.Rectangle;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Numbers behind believable fighting: accuracy vs avoid, swing speed, reach, skill value. Mostly pure and unit-tested. */
final class BotFight {
    private static final Map<Integer, int[]> MOBS = new ConcurrentHashMap<>(); // {avoid, invincible}
    private static final Map<Integer, int[]> WEAPONS = new ConcurrentHashMap<>(); // {attackSpeed, lt.x, lt.y, rb.x, rb.y}
    private BotFight() {
    }
    private static final Map<String, int[]> MASTERY = new ConcurrentHashMap<>(); // skill/level -> {mastery, accuracy}
    private static final Map<Integer, Boolean> MELEE = new ConcurrentHashMap<>();

    /** Timed Explorer skills a bot never casts as an upkeep buff. */
    static final Set<Integer> NOT_AUTO_BUFF = Set.of(
            4001003, // Dark Sight: hides the bot from mobs it is meant to fight
            5001005, // Dash: a movement burst, not an upkeep buff
            5101007, 5111005, 5121003, // Oak Barrel, Transformation, Super Transformation: morphs that block normal attacks and skills
            5221006, // Battleship: mount with its own HP, no normal attacks
            5221010, // Speed Infusion (1 s duration, 360 s cooldown): not a real upkeep buff
            2121004, 2221004, 2321004, // Infinity: 10 min cooldown, one-off burst
            4211005, // Meso Guard: pays mesos on every hit
            4121006, // Shadow Stars: spends 200 throwing stars per cast
            4221006, // Smokescreen: area mist for a party, no buff
            1121010, // Enrage: fails without 4 combo orbs, then retried forever
            2311002, 2311005, // Mystic Door, Doom: need the reagent item 4006000
            2311006, 3111005, 3211005, 4111002); // Summon Dragon, Silver Hawk, Golden Eagle, Shadow Partner: need the reagent item 4006001

    /** Skill.wz lists the skill with a mob-hit animation and no projectile: a melee attack (buffs, heals and ranged skills have none). skillType 3 is Final Attack: passive, it hits on its own. */
    static boolean melee(int skillId) {
        return MELEE.computeIfAbsent(skillId, id -> {
            Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
            Data sk = job == null ? null : job.getChildByPath("skill/" + id);
            return sk != null && sk.getChildByPath("hit") != null && sk.getChildByPath("ball") == null && DataTool.getIntConvert("skillType", sk, 0) != 3;
        });
    }


    /**
     * Player physical hit on a mob, v84 client (bot-client-formulas.md D): p = 100 acc / (255 + 10 gap), gap = max(0, mob level - level),
     * per hit x ~ U(0.7p, 1.3p), miss iff x < mob avoid; acc and avoid capped 0..999. Returns P(hit).
     */
    static double hitChance(int acc, double avoid, int levelGap) {
        double eva = Math.min(999, avoid);
        if (eva <= 0) {
            return 1;
        }
        double p = 100.0 * Math.max(0, Math.min(999, acc)) / (255 + 10 * Math.max(0, levelGap));
        return p <= 0 ? 0 : Math.max(0, Math.min(1, (1.3 * p - eva) / (0.6 * p)));
    }

    /** Base accuracy by class, v84 client (C, 0x7a24ac): g = job/100%10; bowman/thief/pirate 0.6 DEX + 0.3 LUK, Brawler 0.9 DEX + 0.3 LUK, others 0.8 DEX + 0.5 LUK. */
    static int baseAccuracy(int job, int dex, int luk) {
        int g = job % 1000 / 100;
        if (job % 1000 / 10 == 51) {
            return (int) (dex * 0.9 + luk * 0.3);
        }
        return g >= 3 && g <= 5 ? (int) (dex * 0.6 + luk * 0.3) : (int) (dex * 0.8 + luk * 0.5);
    }

    /** Base avoid by class, v84 client (C, 0x7a22cc): LUK/2 + DEX/4 (int division); Brawler line DEX x 1.5, Gunslinger line DEX/8 instead. */
    static int baseAvoid(int job, int dex, int luk) {
        int line = job % 1000 / 10;
        return luk / 2 + (line == 51 ? (int) (dex * 1.5) : line == 52 ? dex / 8 : dex / 4);
    }

    /** Behavior, not a game formula: chance per decision that he picks another affordable attack instead of the best. */
    static final double HUMAN_CHANCE = 0.10;

    /** What he swings with: main / secondary stat, weapon multiplier, attack, mastery step, accuracy, level, weapon, swing speed, mesos per MP / HP point of his potions. */
    record Attacker(int main, int sec, double mult, int watk, int step, int acc, int level, int weaponId, int speed, double mesoPerMp, double mesoPerHp) {
    }

    static Attacker attacker(Character c, int weaponId, int speed, double mesoPerMp, double mesoPerHp) {
        int[] m = masterySkill(c, weaponId);
        return attacker(c.getJob().getId(), weaponId, c.getTotalStr(), c.getTotalDex(), c.getTotalInt(), c.getTotalLuk(), c.getTotalWatk(),
                m[0], accuracy(c, m[1]), c.getLevel(), speed, mesoPerMp, mesoPerHp);
    }

    /** Same from explicit totals: acc = the full accuracy, step = the mastery step. */
    static Attacker attacker(int job, int weaponId, int str, int dex, int intl, int luk, int watk, int step, int acc, int level, int speed, double mesoPerMp, double mesoPerHp) {
        int wt = weaponType(weaponId);
        int[] stats = {str, dex, intl, luk};
        Formula f = formula(wt, job, wt == 45 || wt == 46 || wt == 47 || wt == 49 ? 0x16 : 5, 0, true);
        int main = str;
        int sec = dex;
        double mult;
        if (f != null) {
            main = stats[f.main()];
            sec = 0;
            for (int i = 0; i < 4; i++) {
                sec += (f.secBits() >> i & 1) != 0 ? stats[i] : 0;
            }
            mult = f.mult();
        } else {
            mult = (weaponId == 0 ? WeaponType.NOT_A_WEAPON : ItemInformationProvider.getInstance().getWeaponType(weaponId)).getMaxDamageMultiplier();
        }
        return new Attacker(main, sec, mult, watk, step, acc, level, weaponId, speed, mesoPerMp, mesoPerHp);
    }

    /**
     * Weapon multiplier per swing, v84 client (PDamage 0x7b2a06, jump table 0x7b52a6, run in Unicorn per weapon type and action): 1H axe / BW / wand / staff
     * 4.4 swing, 3.2 stab; 2H axe / BW 4.8 / 3.4; spear 3.0 / 5.0; polearm 5.0 / 3.0; swords 4.0 and 4.6 either way. Action codes 5..15 swing, 16.. stab.
     */
    static double mult(int weaponId, int action, double dflt) {
        boolean swing = action >= 5 && action <= 15;
        return switch (weaponId / 10000) {
            case 131, 132, 137, 138 -> swing ? 4.4 : 3.2;
            case 141, 142 -> swing ? 4.8 : 3.4;
            case 143 -> swing ? 3.0 : 5.0;
            case 144 -> swing ? 5.0 : 3.0;
            default -> dflt;
        };
    }

    static final int ROLL = 10_000_000;

    /**
     * One line that hit, v84 client PDamage 0x7b2a06 (closed form equal to the real function on 400 random inputs, 0 mismatches): stat roll
     * U(main x f, main) x mult + sec, f = (step x 5 + 10) x 0.009 (rolls: see `roll`), x attack / 100; x (100 - gap) / 100 for a mob above his level; minus a separate
     * roll U(0.5, 0.6) x PDD (PDD capped 1999); then x skill % (when above 0); clamped 1..199999. rs and rp are the client's rnd % 10^7.
     */
    static int damage(Attacker a, double mult, int gap, int pdd, int pct, int rs, int rp) {
        double u = roll(a.main() * ((a.step() * 5 + 10) * MASTERY_K), a.main(), rs);
        double d = (u * mult + a.sec()) * a.watk() * 0.01;
        if (gap > 0) {
            d = (100.0 - gap) * d * 0.01;
        }
        double p = Math.min(1999, Math.max(0, pdd));
        d -= roll(p * 0.5, p * 0.6, rp);
        if (pct > 0) {
            d = pct * 0.01 * d;
        }
        return (int) Math.min(199999, Math.max(1, d));
    }

    /** Client roll scale: 1e-7 x 10^7/(10^7 - 1), so a roll of 10^7 - 1 gives exactly 1.0 (0xb502d0). */
    private static final double ROLL_K = 1.00000010000001e-7;
    private static final double PERCENT_K = 1.00000010000001e-5;
    private static final double MASTERY_K = 0.009000000000000001;
    private static final double FLOAT_PERCENT = 0.009999999776482582; // the float 0.01 the client widens (0xb4f494)
    private static final int HEAL = 2301002;

    /** Client get_rand(a, b) for a roll r = rnd % 10^7. */
    static double roll(double a, double b, int r) {
        double lo = Math.min(a, b);
        double hi = Math.max(a, b);
        return lo == hi ? lo : lo + ((hi - lo) * r) * ROLL_K;
    }

    /**
     * Caster side of a magic hit. mad = magic attack total (gear + buffs), madPct the buff percent, amp the Element Amplification percent (100
     * without it), sharpEyes the buff word (rate << 8 | 100 + damage percent, 0 without it), rma the weapon's 5 element boosts in the client's order or null for no weapon.
     */
    record Caster(int level, int intl, int luk, int mad, int madPct, int amp, int sharpEyes, int[] rma) {
    }

    /** Skill.wz level data: damage = `mad` (`damage` for 3111003 / 3211003), mastery, healHp = `hp`, fixed = `fixdamage`, x. element = the client's index (1 ice, 2 fire, 3 lightning, 4 poison, 5 holy). */
    record MagicSkill(int id, int damage, int mastery, int healHp, int fixed, int element, int x) {
    }

    /** mdd = magic defense (both sums), eva = avoid, elem = the 8 element states: 0 normal, 1 immune, 2 strong, 3 weak. */
    record MagicMob(int level, int mdd, int eva, int[] elem) {
    }

    /** P(hit) of a magic line: x ~ U(0.5p, 1.2p), p = 100 acc / (255 + 10 gap), acc = 5 (INT / 10 + LUK / 10); miss iff x < avoid (0..999). */
    static double magicHitChance(int intl, int luk, int gap, int eva) {
        double p = 5 * (intl / 10 + luk / 10) * 100.0 / (gap * 10.0 + 255.0);
        double e = Math.max(0, Math.min(999, eva));
        double lo = p * 0.5;
        double hi = p * 1.2;
        return hi <= e ? 0 : lo >= e ? 1 : (hi - e) / (hi - lo);
    }

    private static double elementState(double d, int state, double c1, double c2) {
        switch (state) {
            case 1:
                return (1.0 - c1) * d;
            case 2:
                return (1.0 - (c1 * 0.5 + c2)) * d;
            case 3:
                double x = Math.max(d, (c1 * 0.5 + c2 + 1.0) * d);
                return x >= 199999.0 ? 199999.0 : x;
            default:
                return d;
        }
    }

    private static int chargeDivisor(int skillId) {
        return switch (skillId) {
            case 3221001, 1121001, 1221001, 1321001, 2121001, 2221001, 2321001, 5101004, 5201002, 14111006, 15101003 -> 1000;
            case 22121000, 22151001 -> 500;
            default -> 2000;
        };
    }

    /**
     * One magic line, v84 client CalcDamage::MDamage 0x7b5da8 (closed form equal to the real function, emulated: 950 random cases, 0 mismatches).
     * r = the line's rolls (rnd % 10^7) in draw order: unused, hit, stat, defense, crit. Returns 0 for a miss, else 1..199999 (fixed damage: exactly it).
     * Heal 2301002 is the same pipeline with its own stat roll; targets = party members healed.
     * Not modelled (unconfirmed item-derived terms, taken as 0 / neutral): A+0x62f / 0x633 / 0x657 / 0x677..0x683, T+0x7c floor, mob flags 12c / 144 / 1d0 / f8 / 1e8,
     * double damage, boss, Evan skills 22140000 / 22170001 and the mob-code skills 9000..9002. Element ignore b = 1 and a = 0, as for a bot.
     */
    static int magicLine(Caster c, MagicSkill s, MagicMob m, int targets, int charge, int[] r) {
        int gap = Math.max(0, m.level() - c.level());
        int eva = Math.max(0, Math.min(999, m.eva()));
        if (s.fixed() != 0) {
            double p = c.level() * 100.0 / (150 * gap + 255.0);
            return roll(p * 0.7, p * 1.3, r[1]) < eva ? 0 : s.fixed();
        }
        double acc = 5 * (c.intl() / 10 + c.luk() / 10) * 100.0 / (gap * 10.0 + 255.0);
        if (roll(acc * 0.5, acc * 1.2, r[1]) < eva) {
            return 0;
        }
        int mx = Math.min(1999, Math.max(0, c.mad()));
        if (c.madPct() > 0) {
            mx = Math.min(1999, mx + (int) (mx * c.madPct() / 100.0));
        }
        double x;
        if (s.id() == HEAL) {
            double xx = roll(c.intl() * 0.2, c.intl() * 0.8, r[2]);
            double a1 = (xx * 1.5 + c.luk()) * (s.healHp() * 0.01);
            x = (a1 * (1.0 + targets * 0.3)) * mx * 0.005 / targets;
        } else {
            double u = roll(mx * ((s.mastery() * 5.0 + 10.0) * MASTERY_K), mx, r[2]);
            double t = mx * 0.058;
            x = ((t * t + c.intl() * 0.5) + 3.3 * u) * s.damage() * 0.01;
        }
        double d = (c.amp() * x) * 0.01;
        int[] st = m.elem();
        d = switch (s.id()) {
            case 2111006 -> elementState(d * 0.5, st[2], 1.0, 0.0) + elementState(d * 0.5, st[4], 1.0, 0.0);
            case 2211006 -> elementState(d * 0.5, st[1], 1.0, 0.0) + elementState(d * 0.5, st[3], 1.0, 0.0);
            case 3111003, 3211003 -> elementState(d, st[s.element()], s.x() * FLOAT_PERCENT, 0.0);
            default -> elementState(d, st[s.element()], 1.0, 0.0);
        };
        double mdd = Math.max(0, Math.min(1999, m.mdd()));
        d -= roll(mdd * 0.5, mdd * 0.6, r[3]);
        int rate = Math.max(0, Math.min(100, c.sharpEyes() >> 8));
        int bonus = Math.max(0, (c.sharpEyes() & 0xff) - 100);
        if (rate > 0 && bonus > 0 && r[4] * PERCENT_K < rate) {
            d = ((bonus * 0.01) + 1.0) * d;
        }
        d = (100 * d) * 0.01;
        if (charge > 0) {
            d = ((charge * 90 / chargeDivisor(s.id()) + 10) * d) * 0.01;
        }
        int e = s.element();
        int[] w = c.rma();
        int pct = w == null ? 0 : e >= 1 && e <= 5 ? new int[]{100, w[1], w[2], w[3], w[0], w[4]}[e] : 100;
        d = (Math.max(0, pct) * d) * 0.01;
        double v = Math.min(199999.0, Math.max(1.0, d));
        return (int) v;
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

    /** Weapon type as the client reads it: item id / 10000 % 100, 0 for anything that is not a weapon (valid 30..33 and 37..49). */
    static int weaponType(int weaponId) {
        int t = weaponId / 10000 % 100;
        return t >= 30 && t <= 33 || t >= 37 && t <= 49 ? t : 0;
    }

    /**
     * Main stat, secondary stats, multiplier and scale per weapon type, v84 client PDamage 0x7b2a06 (jump table 0x7b52a6, weapon type 0x462cca; run in Unicorn, 0 mismatches):
     * swords 4.0 / 4.6, axes and BW 4.4 swing 3.2 stab (2H 4.8 / 3.4), spear and polearm 3.0 / 5.0 and 5.0 / 3.0, knuckle STR 4.8, thief dagger and claw LUK 3.6 + STR + DEX
     * (a dagger below a thief job is STR 4.0), bow DEX 3.4, crossbow and gun DEX 3.6, + STR, type 39 4.2 (job 500: 3.0). Ranged weapons on a non-shoot action fall back to
     * bow / crossbow DEX 3.4 scale 1/150, claw LUK 1.0 scale 1/150, gun DEX 1.0 scale 0.005; action 0x20 STR 1.0 scale 0.005. swing = a rush-style skill rolled a swing.
     * Null when the client computes no damage (no weapon). Aran variants not ported.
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

    /** Client weapon crit skill: 3000001 bow / crossbow and 4100001 claw on a ranged attack, 15110000 knuckle. 0 for the rest. */
    static int weaponCritSkill(int wt, boolean ranged) {
        return (wt == 45 || wt == 46) && ranged ? 3000001 : wt == 47 && ranged ? 4100001 : wt == 48 ? 15110000 : 0;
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
    record Crit(int level, int rate, int dmg, int sharpEyes, boolean stun, int stunRate, int stunDmg) {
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
            return new Hit((int) (199999 - ((10000.0 * rolls.getAsInt()) * ROLL_K)), false);
        }
        if ((skill == 4121008 || skill == 21110006) && !((100.0 * rolls.getAsInt()) * ROLL_K < m.prop())) {
            return new Hit(0, false);
        }
        int acc = Math.min(999, Math.max(0, s.acc()));
        double pp = acc * 100.0 / (Math.max(0, mob.level() - s.level()) * 10.0 + 255.0);
        if (roll(pp * 0.7, pp * 1.3, rolls.getAsInt()) < Math.min(999, Math.max(0, mob.avoid()))) {
            return new Hit(0, false);
        }
        boolean swing = false;
        if (RUSH.contains(skill)) {
            swing = roll(0, 5.0, rolls.getAsInt()) < 3.0;
        }
        if ((skill == 1121008 || skill == 11111004) && line == 1) {
            swing = true;
        }
        int wt = weaponType(s.weaponId());
        Formula f = formula(wt, s.job(), m.action(), skill, swing);
        double d = 0.0;
        if (f != null) {
            int r = rolls.getAsInt();
            double u = f.half() ? roll(s.luk() * 0.5, s.luk(), r) : roll(s.stat(f.main()) * ((s.step() * 5 + 10) * MASTERY_K), s.stat(f.main()), r);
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
            double a1 = skill == 3111003 || skill == 3211003 ? m.x() * FLOAT_PERCENT : 1.0;
            d = elementState(d, mob.elem()[m.element()], a1, 0.0);
        }
        if (charge != null && chargeElement(charge.skill()) != 0) {
            d = elementState(charge.damage() * FLOAT_PERCENT * d, mob.elem()[chargeElement(charge.skill())], charge.z() * FLOAT_PERCENT, 0.0);
        }
        if (!NO_PDD.contains(skill)) {
            double p = Math.min(1999, Math.max(0, mob.pdd()));
            d -= roll(p * 0.5, p * 0.6, rolls.getAsInt());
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
            if (rate > 0 && dmg > 0 && (crit.level() > 0 || v != 0 || crit.stun()) && rolls.getAsInt() * PERCENT_K < rate) {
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

    /** One way to swing: expected damage, its time, its cost in mesos, the relative std dev of its damage roll, and whether it is the basic attack. */
    record Cand(double damage, double ms, double mesos, double noise, boolean basic) {
        Cand(double damage, double ms, double mesos, double noise) {
            this(damage, ms, mesos, noise, false);
        }

        double dps() {
            return damage / ms;
        }
    }

    /** Expected damage on each mob = min(hit chance x average line x lines, the mob's remaining HP): overkill earns nothing. */
    static Cand cand(Attacker a, List<Monster> mobs, int skill, int pct, int lines, int mpCon, int hpCon) {
        double dmg = 0;
        double noise = 0;
        BotTiming.Move mv = BotTiming.move(skill, a.weaponId(), a.level(), a.speed(), false, 0);
        double mult = mult(a.weaponId(), mv.code(), a.mult());
        for (Monster m : mobs) {
            int gap = m.getLevel() - a.level();
            int pdd = m.getStats().getPDDamage();
            double lo = damage(a, mult, gap, pdd, pct, 0, ROLL - 1);
            double hi = damage(a, mult, gap, pdd, pct, ROLL - 1, 0);
            dmg += Math.min(hitChance(a.acc(), mob(m.getId())[0], gap) * (lo + hi) / 2 * lines, m.getHp());
            noise += (hi - lo) / (hi + lo) / Math.sqrt(3) / mobs.size(); // std dev of a uniform roll over its mean
        }
        return new Cand(dmg, Math.max(1, mv.totalMs()), mpCon * a.mesoPerMp() + hpCon * a.mesoPerHp(), noise, skill == 0);
    }

    /**
     * Index of the pick: the highest damage per second among the skills (the basic attack only when no skill does damage); options within the
     * damage roll's relative std dev of it tie, and the cheapest in mesos wins. With chance `human` he takes another skill instead. -1 when no option does damage.
     */
    static int pick(List<Cand> c, double human, Random rnd) {
        boolean skills = c.stream().anyMatch(o -> o.damage() > 0 && !o.basic());
        int best = -1;
        for (int i = 0; i < c.size(); i++) {
            if (usable(c.get(i), skills) && (best < 0 || c.get(i).dps() > c.get(best).dps())) {
                best = i;
            }
        }
        if (best < 0) {
            return -1;
        }
        double floor = c.get(best).dps() * (1 - c.get(best).noise());
        int pick = best;
        for (int i = 0; i < c.size(); i++) {
            Cand o = c.get(i);
            if (usable(o, skills) && o.dps() >= floor && (o.mesos() < c.get(pick).mesos() || o.mesos() == c.get(pick).mesos() && o.dps() > c.get(pick).dps())) {
                pick = i;
            }
        }
        List<Integer> others = new ArrayList<>();
        for (int i = 0; i < c.size(); i++) {
            if (i != pick && usable(c.get(i), skills)) {
                others.add(i);
            }
        }
        return !others.isEmpty() && rnd.nextDouble() < human ? others.get(rnd.nextInt(others.size())) : pick;
    }

    private static boolean usable(Cand o, boolean skills) {
        return o.damage() > 0 && !(skills && o.basic());
    }

    /** Lowest stat roll as a share of the top one: f = (Skill.wz "mastery" step x 5 + 10) x 0.009, v84 client PDamage 0x7b2a2b..0x7b2b72 (10% base, 5% per step, x 0.9). */
    static double mastery(int step) {
        return (step * 5 + 10) * 0.009;
    }

    /** Lowest hit for a given top hit before defense: (main x f x mult + sec) / (main x mult + sec). */
    static int minDamage(int max, double mult, int main, int sec, double mastery) {
        return (int) (max * (mastery * mult * main + sec) / (mult * main + sec));
    }

    /** Weapon-mastery skills by weapon item class, 4th-job expert skill first (Bow Expert, Marksman Boost: mastery 11+). Mage spells carry their own Skill.wz `mastery`. */
    static int[] masterySkillIds(int weaponId) {
        return switch (weaponId / 10000) {
            case 130, 140 -> new int[]{Fighter.SWORD_MASTERY, Page.SWORD_MASTERY};
            case 131, 141 -> new int[]{Fighter.AXE_MASTERY};
            case 132, 142 -> new int[]{Page.BW_MASTERY};
            case 143 -> new int[]{Spearman.SPEAR_MASTERY};
            case 144 -> new int[]{Spearman.POLEARM_MASTERY};
            case 133 -> new int[]{Bandit.DAGGER_MASTERY};
            case 147 -> new int[]{Assassin.CLAW_MASTERY};
            case 145 -> new int[]{Bowmaster.BOW_EXPERT, Hunter.BOW_MASTERY};
            case 146 -> new int[]{Marksman.MARKSMAN_BOOST, Crossbowman.CROSSBOW_MASTERY};
            case 148 -> new int[]{Brawler.KNUCKLER_MASTERY};
            case 149 -> new int[]{Gunslinger.GUN_MASTERY};
            default -> new int[0];
        };
    }

    /** {mastery step, accuracy} of the learned mastery skill for this weapon (Skill.wz level mastery / x), {0, 0} when none. */
    static int[] masterySkill(Character c, int weaponId) {
        for (int id : masterySkillIds(weaponId)) {
            int lv = c.getSkillLevel(id);
            if (lv <= 0) {
                continue;
            }
            int[] m = MASTERY.computeIfAbsent(id + "/" + lv, k -> {
                Data job = DataProviderFactory.getDataProvider(WZFiles.SKILL).getData(String.format("%03d.img", id / 10000));
                Data node = job == null ? null : job.getChildByPath("skill/" + id + "/level/" + lv);
                return node == null ? null : new int[]{DataTool.getIntConvert("mastery", node, 0), DataTool.getIntConvert("x", node, 0)};
            });
            if (m != null) {
                return m;
            }
        }
        return new int[2];
    }

    /** Reach box in front of `pos` from a left-facing lt/rb, widened to include the body so adjacent mobs count. */
    static Rectangle box(Point pos, boolean left, Point lt, Point rb) {
        Rectangle r = left ? new Rectangle(pos.x + lt.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y)
                : new Rectangle(pos.x - rb.x, pos.y + lt.y, rb.x - lt.x, rb.y - lt.y);
        r.add(pos);
        r.grow(10, 10);
        return r;
    }

    /** Accuracy = class base (baseAccuracy) + worn acc + ACC buff + mastery skill acc. */
    static int accuracy(Character c, int masteryAcc) {
        int acc = baseAccuracy(c.getJob().getId(), c.getTotalDex(), c.getTotalLuk()) + masteryAcc;
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            acc += ((Equip) it).getAcc();
        }
        Integer buff = c.getBuffedValue(BuffStat.ACC);
        return buff == null ? acc : acc + buff;
    }

    static int[] mob(int mobId) {
        return MOBS.computeIfAbsent(mobId, id -> {
            Data d = DataProviderFactory.getDataProvider(WZFiles.MOB).getData(StringUtil.getLeftPaddedStr(id + ".img", '0', 11));
            return d == null ? new int[2] : new int[]{DataTool.getIntConvert("info/eva", d, 0), DataTool.getIntConvert("info/invincible", d, 0)};
        });
    }

    /** Speed and the first afterimage swing box (barehanded default when unknown). */
    static int[] weapon(int itemId) {
        return WEAPONS.computeIfAbsent(itemId, id -> {
            int[] out = {6, -60, -40, -10, 0};
            DataProvider wz = DataProviderFactory.getDataProvider(WZFiles.CHARACTER);
            Data w = id == 0 ? null : wz.getData("Weapon/" + String.format("%08d.img", id));
            if (w == null) {
                return out;
            }
            out[0] = DataTool.getIntConvert("info/attackSpeed", w, 6);
            Data after = wz.getData("Afterimage/" + DataTool.getString("info/afterImage", w, "") + ".img");
            Data swings = after == null ? null : after.getChildByPath("0");
            if (swings != null) {
                for (Data swing : swings) {
                    if (swing.getChildByPath("lt") != null) {
                        Point lt = (Point) swing.getChildByPath("lt").getData();
                        Point rb = (Point) swing.getChildByPath("rb").getData();
                        return new int[]{out[0], lt.x, lt.y, rb.x, rb.y};
                    }
                }
            }
            return out;
        });
    }
}
