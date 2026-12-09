package server.bot.fight;

/** Magic damage lines: client-exact caster, skill and mob maths. */
public final class BotFightMagic {
    private BotFightMagic() {
    }

    private static final int HEAL = 2301002;

    /**
     * Caster side of a magic hit. mad = magic attack total (gear + buffs), madPct the buff percent, amp the Element Amplification percent (100
     * without it), sharpEyes the buff word (rate << 8 | 100 + damage percent, 0 without it), rma the weapon's 5 element boosts in the client's order or null for no weapon.
     */
    public record Caster(int level, int intl, int luk, int mad, int madPct, int amp, int sharpEyes, int[] rma) {
    }

    /** Skill.wz level data: damage = `mad` (`damage` for 3111003 / 3211003), mastery, healHp = `hp`, fixed = `fixdamage`, x. element = the client's index (1 ice, 2 fire, 3 lightning, 4 poison, 5 holy). */
    public record MagicSkill(int id, int damage, int mastery, int healHp, int fixed, int element, int x) {
    }

    /** mdd = magic defense (both sums), eva = avoid, elem = the 8 element states: 0 normal, 1 immune, 2 strong, 3 weak. */
    public record MagicMob(int level, int mdd, int eva, int[] elem) {
    }

    /** P(hit) of a magic line: x ~ U(0.5p, 1.2p), p = 100 acc / (255 + 10 gap), acc = 5 (INT / 10 + LUK / 10); miss iff x < avoid (0..999). */
    public static double magicHitChance(int intl, int luk, int gap, int eva) {
        double p = 5 * (intl / 10 + luk / 10) * 100.0 / (gap * 10.0 + 255.0);
        double e = Math.max(0, Math.min(999, eva));
        double lo = p * 0.5;
        double hi = p * 1.2;
        return hi <= e ? 0 : lo >= e ? 1 : (hi - e) / (hi - lo);
    }

    static double elementState(double d, int state, double c1, double c2) {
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
    public static int magicLine(Caster c, MagicSkill s, MagicMob m, int targets, int charge, int[] r) {
        int gap = Math.max(0, m.level() - c.level());
        int eva = Math.max(0, Math.min(999, m.eva()));
        if (s.fixed() != 0) {
            double p = c.level() * 100.0 / (150 * gap + 255.0);
            return BotFight.roll(p * 0.7, p * 1.3, r[1]) < eva ? 0 : s.fixed();
        }
        double acc = 5 * (c.intl() / 10 + c.luk() / 10) * 100.0 / (gap * 10.0 + 255.0);
        if (BotFight.roll(acc * 0.5, acc * 1.2, r[1]) < eva) {
            return 0;
        }
        int mx = Math.min(1999, Math.max(0, c.mad()));
        if (c.madPct() > 0) {
            mx = Math.min(1999, mx + (int) (mx * c.madPct() / 100.0));
        }
        double x;
        if (s.id() == HEAL) {
            double xx = BotFight.roll(c.intl() * 0.2, c.intl() * 0.8, r[2]);
            double a1 = (xx * 1.5 + c.luk()) * (s.healHp() * 0.01);
            x = (a1 * (1.0 + targets * 0.3)) * mx * 0.005 / targets;
        } else {
            double u = BotFight.roll(mx * ((s.mastery() * 5.0 + 10.0) * BotFight.MASTERY_K), mx, r[2]);
            double t = mx * 0.058;
            x = ((t * t + c.intl() * 0.5) + 3.3 * u) * s.damage() * 0.01;
        }
        double d = (c.amp() * x) * 0.01;
        int[] st = m.elem();
        d = switch (s.id()) {
            case 2111006 -> elementState(d * 0.5, st[2], 1.0, 0.0) + elementState(d * 0.5, st[4], 1.0, 0.0);
            case 2211006 -> elementState(d * 0.5, st[1], 1.0, 0.0) + elementState(d * 0.5, st[3], 1.0, 0.0);
            case 3111003, 3211003 -> elementState(d, st[s.element()], s.x() * BotFight.FLOAT_PERCENT, 0.0);
            default -> elementState(d, st[s.element()], 1.0, 0.0);
        };
        double mdd = Math.max(0, Math.min(1999, m.mdd()));
        d -= BotFight.roll(mdd * 0.5, mdd * 0.6, r[3]);
        int rate = Math.max(0, Math.min(100, c.sharpEyes() >> 8));
        int bonus = Math.max(0, (c.sharpEyes() & 0xff) - 100);
        if (rate > 0 && bonus > 0 && r[4] * BotFight.PERCENT_K < rate) {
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
}
