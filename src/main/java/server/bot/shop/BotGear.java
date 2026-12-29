package server.bot.shop;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import constants.game.GameConstants;
import constants.inventory.ItemConstants;
import server.bot.BotClock;
import server.bot.fight.BotFight;
import server.bot.fight.BotFightMagic;
import server.bot.fight.BotHit;
import server.bot.fight.BotMagic;
import server.bot.life.BotBuild;
import server.ItemInformationProvider;
import server.life.LifeFactory;
import server.life.Monster;
import server.life.MonsterStats;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Gear choice by what a swap does to his real numbers (damage per attack on the mobs he fights, then damage taken), and the scroll policy.
 * The core is pure over stat totals; the Character methods at the bottom only gather the inputs.
 */
public final class BotGear {
    // Behaviour, not game data.
    /** Mesos he would pay for +100% damage per attack; a scroll's or an item's gain is priced with it. */
    static final long MESOS_PER_FULL_DAMAGE = 20_000_000;
    /** owner: everyone loves scrolling, some more, some less. Three dials fixed by his id. nerve: how bold (felt odds, how much a loss hurts); love: how much a gain
     * pleases him and how much of his money one scroll session may take; sight: how far ahead he looks, 1 = HALF_HOURS (a quarter to four times that). */
    public record Dials(double nerve, double love, double sight) {
        static final Dials CAREFUL = new Dials(0.25, 0.5), MID = new Dials(0.5, 0.5), BOLD = new Dials(0.9, 0.9);

        Dials(double nerve, double love) {
            this(nerve, love, 1);
        }

        /** Hours he looks ahead now: being rich or struggling to kill pushes toward acting now. */
        double hours(long mesos, double struggle) {
            return HALF_HOURS * sight / ((1 + struggle) * (1 + Math.min(1, Math.max(0, mesos) / (double) MESOS_PER_FULL_DAMAGE)));
        }

        /** The chance as he feels it: bold, a 10% feels like 25%; careful, a 60% feels like 49%. */
        double felt(double p) {
            return Math.pow(p, 1.4 - 0.8 * nerve);
        }

        /** A loss hurts twice for the careful, half for the bold. */
        double lossW() {
            return 2 - 1.5 * nerve;
        }

        double gainW() {
            return 0.7 + 0.8 * love;
        }

        /** Mesos one scroll session may spend out of what he can spend. */
        long stake(long spendable) {
            return Math.round((0.2 + 0.6 * love) * Math.max(0, spendable));
        }
    }

    /** His dials: nerve inside the range his temper (BotLife.type) allows, love anywhere. */
    public static Dials dials(int id) {
        double lo = switch (server.bot.life.BotLife.type(id)) {
            case CAREFUL -> 0;
            case LAZY -> 0.25;
            case AGGRESSIVE -> 0.5;
        };
        double n = Math.floorMod(id * 0xD6E8FEB86659FD93L >>> 19, 1000L) / 999.0;
        double l = Math.floorMod(id * 0xA0761D6478BD642FL >>> 21, 1000L) / 999.0;
        double f = Math.floorMod(id * 0xE7037ED1A0B428DBL >>> 20, 1000L) / 999.0;
        return new Dials(lo + 0.5 * n, l, Math.pow(4, 2 * f - 1));
    }

    private BotGear() {
    }

    /** What an equip adds to his totals (acc and avoid: the part on top of the class base). */
    record Stats(int str, int dex, int intl, int luk, int watk, int matk, int wdef, int mdef, int acc, int avoid) {
        static final Stats ZERO = new Stats(0, 0, 0, 0, 0, 0, 0, 0, 0, 0);

        Stats plus(Stats o) {
            return new Stats(str + o.str, dex + o.dex, intl + o.intl, luk + o.luk, watk + o.watk, matk + o.matk, wdef + o.wdef, mdef + o.mdef, acc + o.acc, avoid + o.avoid);
        }

        Stats minus(Stats o) {
            return new Stats(str - o.str, dex - o.dex, intl - o.intl, luk - o.luk, watk - o.watk, matk - o.matk, wdef - o.wdef, mdef - o.mdef, acc - o.acc, avoid - o.avoid);
        }

        static Stats of(Equip e) {
            return new Stats(e.getStr(), e.getDex(), e.getInt(), e.getLuk(), e.getWatk(), e.getMatk(), e.getWdef(), e.getMdef(), e.getAcc(), e.getAvoid());
        }
    }

    /** A mob he fights: level, PDD, MDD, avoid, accuracy, PAD, MAD, HP. */
    record Mob(int level, int pdd, int mdd, int avoid, int acc, int pad, int mad, int hp) {
        Mob(int level, int pdd, int mdd, int avoid, int acc, int pad, int mad) {
            this(level, pdd, mdd, avoid, acc, pad, mad, 0);
        }

        static Mob of(int mobId) {
            Monster m = LifeFactory.getMonster(mobId);
            MonsterStats s = m.getStats();
            return new Mob(m.getLevel(), s.getPDDamage(), s.getMDDamage(), BotFight.mob(mobId)[0], BotHit.acc(mobId), s.getPADamage(), s.getMADamage(), s.getHp());
        }
    }

    /** Him: job, level, fame, weapon, mastery step, StandardPDD, totals with everything worn (and buffs), the mobs he fights, and the job whose weapon types he wears (BotBuild.lineJob). */
    record Me(int job, int level, int fame, int weaponId, int step, int stdPdd, Stats total, List<Mob> mobs, int line, int id, Sec sec,
              java.util.function.IntFunction<int[]> mastery, Horizon hz, double power) { // power: his attack skill's damage over a basic hit (BotEngage.power); mastery: weapon id -> {mastery step, accuracy} of his own mastery skill for its type, null keeps the worn one's; hz: null = he looks no further than now
        Me(int job, int level, int fame, int weaponId, int step, int stdPdd, Stats total, List<Mob> mobs, int line, int id, Sec sec, java.util.function.IntFunction<int[]> mastery) {
            this(job, level, fame, weaponId, step, stdPdd, total, mobs, line, id, sec, mastery, null, 1);
        }

        Me(int job, int level, int fame, int weaponId, int step, int stdPdd, Stats total, List<Mob> mobs, int line, int id, Sec sec) {
            this(job, level, fame, weaponId, step, stdPdd, total, mobs, line, id, sec, null);
        }

        Me(int job, int level, int fame, int weaponId, int step, int stdPdd, Stats total, List<Mob> mobs) {
            this(job, level, fame, weaponId, step, stdPdd, total, mobs, job, 0, null);
        }

        Me(int job, int level, int fame, int weaponId, int step, int stdPdd, Stats total, List<Mob> mobs, int line, int id) {
            this(job, level, fame, weaponId, step, stdPdd, total, mobs, line, id, null);
        }

        /** His totals as the build counts them: the secondary stat only where it is worth something. */
        Stats effective() {
            return sec == null ? total : sec.apply(total);
        }

        Me withTotal(Stats t) {
            return new Me(job, level, fame, weaponId, step, stdPdd, t, mobs, line, id, sec, mastery, hz, power);
        }

        /** Whether gear and scrolls that raise his secondary stat are worth anything to him now. */
        boolean secWorth() {
            return sec == null || sec.hi() > sec.lo();
        }

        boolean mage() {
            return job / 100 % 10 == 2;
        }

        /** Totals after taking `out` off and putting `in` on (either may be null). */
        Me swap(Piece out, Piece in) {
            return swap(out == null ? List.of() : List.of(out), in);
        }

        /** Same with every piece in `out` taken off. */
        Me swap(List<Piece> out, Piece in) {
            Stats t = total;
            boolean unarmed = false;
            for (Piece o : out) {
                t = t.minus(o.stats());
                unarmed |= o.slot() == -11;
            }
            t = in == null ? t : t.plus(in.stats());
            int w = in != null && in.slot() == -11 ? in.id() : unarmed ? 0 : weaponId;
            int s = step;
            if (mastery != null && w / 10000 != weaponId / 10000) { // another weapon type: his mastery of that type, not of the one he wields
                int[] was = weaponId == 0 ? new int[2] : mastery.apply(weaponId), now = w == 0 ? new int[2] : mastery.apply(w);
                s = now[0];
                t = t.plus(new Stats(0, 0, 0, 0, 0, 0, 0, 0, now[1] - was[1], 0));
            }
            return new Me(job, level, fame, w, s, stdPdd, t, mobs, line, id, sec, mastery, hz, power);
        }
    }

    /**
     * How his build weighs the secondary stat of his gear (null = fully, the standard build): it counts between lo and hi of his total, so a dexless or pure one
     * (lo = hi) gains nothing from it and a low one counts it up to the next piece's requirement only.
     */
    record Sec(int code, int lo, int hi) {
        Stats apply(Stats t) {
            int v = Math.max(lo, Math.min(hi, stat(code, t)));
            return new Stats(code == 64 ? v : t.str(), code == 128 ? v : t.dex(), code == 256 ? v : t.intl(), code == 512 ? v : t.luk(), t.watk(), t.matk(), t.wdef(), t.mdef(), t.acc(), t.avoid());
        }
    }

    /** What its open slots are expected to add once scrolled (slots x success x the scroll's gain) and what those scrolls cost. */
    record Lift(Stats gain, long cost) {
        static final Lift NONE = new Lift(Stats.ZERO, 0);
    }

    /** An equip: id, worn slot, stat contribution, upgrade slots left, scrolls on it, value in mesos, price to buy (0 = he has it), last chaos made it worse, the item itself (null in tests), what its slots can still add. */
    record Piece(int id, int slot, Stats stats, int slots, int level, long value, long price, boolean chaosWorse, Item ref, Lift lift) {
        Piece(int id, int slot, Stats stats, int slots, int level, long value, long price, boolean chaosWorse, Item ref) {
            this(id, slot, stats, slots, level, value, price, chaosWorse, ref, Lift.NONE);
        }

        /** The same piece put on `at` (a ring picked for another of the four ring slots). */
        Piece on(int at) {
            return at == slot ? this : new Piece(id, at, stats, slots, level, value, price, chaosWorse, ref, lift);
        }

        Piece scrolled(Stats gain) {
            return new Piece(id, slot, stats.plus(gain), slots - 1, level + 1, value, price, chaosWorse, ref, Lift.NONE);
        }

        /** The piece counting for nothing: an outgrown one, as if the slot were empty. */
        Piece stripped() {
            return new Piece(id, slot, Stats.ZERO, slots, level, value, price, chaosWorse, ref, Lift.NONE);
        }

        /** The piece with this many free slots (a clean slate gave one back). */
        Piece withSlots(int n) {
            return new Piece(id, slot, stats, n, level, value, price, chaosWorse, ref, lift);
        }

        /** The piece as it will be once its slots are scrolled: what he would end up wearing. */
        Piece ceiling() {
            return new Piece(id, slot, stats.plus(lift.gain()), 0, level, value, price, chaosWorse, ref, Lift.NONE);
        }
    }

    /** Damage per attack and damage taken per mob attack, both averaged over the mobs. */
    record Score(double damage, double taken) {
    }

    // ---- wear ----

    /** Character.wz info/req*: reqJob bitmask (1 warrior, 2 mage, 4 bowman, 8 thief, 16 pirate, 0 any, -1 beginner only). */
    record Req(int job, int level, int str, int dex, int intl, int luk, int pop) {
        static Req of(int itemId) {
            Map<String, Integer> m = ItemInformationProvider.getInstance().getEquipStats(itemId);
            return m == null ? null : new Req(m.get("reqJob"), m.get("reqLevel"), m.get("reqSTR"), m.get("reqDEX"), m.get("reqINT"), m.get("reqLUK"), m.get("reqPOP"));
        }
    }

    /** owner: no level 46 hunter in starter shorts, but lower gear is fine once scrolled. Clean clothes OUTGROWN levels under him are replaced like an empty slot (look) before any scroll goes on. */
    static final int OUTGROWN = 30;

    static boolean outgrown(Piece p, int level) {
        Req r = p.ref() == null || !LOOK_SLOTS.contains(p.slot()) || p.level() > 0 || p.stats().watk() > 0 || p.stats().matk() > 0 ? null : Req.of(p.id()); // clothes only: a medal, ring or weapon has no level to outgrow, attack gloves (5 att Work Gloves) stay
        return r != null && r.level() + OUTGROWN <= level;
    }

    public static boolean canWear(Character c, int itemId) {
        Req r = Req.of(itemId);
        return r != null && genderFits(itemId, c.getGender()) && meets(me(c, List.of()), r, itemId); // a worn weapon of the wrong type stays until a right one replaces it
    }

    /** The server's own checks plus, for a weapon, the types of his branch (BotBuild.GEAR). */
    public static boolean canWear(Me me, Req r, int itemId) {
        int worn = me.weaponId() / 10000, type = itemId / 10000;
        boolean armed = worn >= 130 && worn <= 149 && weaponFits(me.line(), worn);
        // owner: any weapon type of his branch that is better (his mastery of each type counted) replaces the one he wields
        return weaponFits(me.line(), type) && (armed || type < 130 || BotBuild.handFits(me.id(), me.line(), type)) && meets(me, r, itemId);
    }

    /** The server's own checks: level, total stats, fame, the job bit. */
    private static boolean meets(Me me, Req r, int itemId) {
        int g = me.job() / 100 % 10;
        boolean job = r.job() == 0 || (r.job() == -1 ? g == 0 : g >= 1 && g <= 5 && (r.job() & 1 << g - 1) != 0);
        Stats t = me.total();
        int worn = me.weaponId() / 10000, type = itemId / 10000;
        return job && (!ItemConstants.isDragonItem(itemId) || GameConstants.isEvan(me.job())) && (type != 109 || BotBuild.shield(worn)) // the server takes a two-handed weapon off for a shield
                && r.level() <= me.level() && r.str() <= t.str() && r.dex() <= t.dex() && r.intl() <= t.intl() && r.luk() <= t.luk()
                && (r.pop() <= 0 || r.pop() <= me.fame());
    }

    // behaviour: the stat points go in for the shop gear this many levels above him (BotGear.secondary)
    static final int SOON_LEVELS = 5;
    // owner: a future piece is worth all of its value to him within the hour, half at this many hours of play, little a day off
    static final double HALF_HOURS = 3;

    /** owner: gear above his level, by how soon he wears it (BotPace): the share of its worth it has to him now, 0 = none. His job, gender and weapon branch fit, it asks more level
     * than what he wears in that slot, and no other future piece for the slot waits in his bag (one per slot, no hoarding). */
    static double aheadShare(Character c, int itemId) {
        Req r = Req.of(itemId);
        int slot = slotOf(itemId);
        if (r == null || slot == 0 || r.level() <= c.getLevel() || !genderFits(itemId, c.getGender())) {
            return 0;
        }
        Item worn = c.getInventory(InventoryType.EQUIPPED).getItem((short) slot);
        Req wr = worn == null ? null : Req.of(worn.getItemId());
        Me me = me(c, List.of());
        if (wr != null && wr.level() >= r.level() || !canWear(at(me, r.level()), r, itemId)) {
            return 0;
        }
        for (Item it : c.getInventory(InventoryType.EQUIP)) {
            Req br = it.getItemId() == itemId ? null : Req.of(it.getItemId());
            if (br != null && br.level() > c.getLevel() && slotOf(it.getItemId()) == slot) {
                return 0;
            }
        }
        return 1 / (1 + BotPace.hoursTo(c, r.level()) / HALF_HOURS);
    }

    /** What a scroll held for this slot's next piece is worth to him now, as a share of using it today (Span.hold); 0 when no piece that beats his is in reach. */
    static double nextShare(Character c, int slot) {
        Me me = me(c, BotPlan.mobs(c));
        Span sp = spans(c, me).get(slot);
        return sp == null || sp.next() == null ? 0 : sp.hold(dials(c.getId()).hours(c.getMeso(), struggle(me)));
    }

    /** Him at another level: what he can wear then. */
    static Me at(Me me, int level) {
        return new Me(me.job(), level, me.fame(), me.weaponId(), me.step(), me.stdPdd(), me.total(), me.mobs(), me.line(), me.id(), me.sec(), me.mastery(), me.hz(), me.power());
    }

    /** Hats, tops, overalls, bottoms, shoes and gloves carry the gender in the id: x0xxx male, x1xxx female, others unisex. */
    public static boolean genderFits(int itemId, int gender) {
        int type = itemId / 10000, g = itemId / 1000 % 10;
        return type < 100 || type > 108 || g > 1 || g == gender;
    }

    static boolean weaponFits(int job, int type) {
        int g = job / 100 % 10;
        if (type < 130 || type > 149 || g == 0) {
            return true;
        }
        BotBuild.Gear own = BotBuild.GEAR.get(BotBuild.key(job));
        for (BotBuild.Gear gear : own != null ? List.of(own) : BotBuild.GEAR.values()) {
            if (own != null || gear.reqJob() == 1 << g - 1) {
                for (int w : gear.weapons()) {
                    if (w == type) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    /** The four ring slots (EquipSlot.RING); a ring is scored for each. */
    static final int[] RING_SLOTS = {-12, -13, -15, -16};

    /** Worn slot an item id goes to (hat, top / overall, bottom, shoes, gloves, shield, cape, weapon), 0 for anything not scored. */
    static int slotOf(int itemId) {
        if (ItemConstants.isDragonItem(itemId)) { // an Evan's dragon: mask, pendant, wings, tail
            return ItemConstants.getDragonSlot(itemId);
        }
        int t = itemId / 10000;
        return switch (t) {
            case 100 -> -1;
            case 101 -> -2;
            case 102 -> -3;
            case 103 -> -4;
            case 111 -> RING_SLOTS[0];
            case 112 -> -17;
            case 113 -> -50;
            case 114 -> -49;
            case 104, 105 -> -5;
            case 106 -> -6;
            case 107 -> -7;
            case 108 -> -8;
            case 109 -> -10;
            case 110 -> -9;
            default -> t >= 130 && t <= 149 ? -11 : 0;
        };
    }

    // ---- how long he enjoys a piece ----

    /** A piece he may reach later, by his job and weapon branch: stock of a shop he reaches or a mob's drop. */
    record Reach(int id, int slot, int level, Stats stats, Req req) {
    }

    /** Reachable pieces per slot, by level, and the highest level among them. */
    record Pool(Map<Integer, List<Reach>> bySlot, int top) {
        static final Pool NONE = new Pool(Map.of(), 0);
    }

    private static final Map<Integer, Pool> POOLS = new ConcurrentHashMap<>();

    /** Read once per line. A later piece that an earlier one of its type matches on every stat and asks no more for can never be the first to beat anything, so it is left out. */
    static Pool reach(int line) {
        Pool have = POOLS.get(line);
        if (have != null) {
            return have;
        }
        Map<Integer, List<Reach>> by = new HashMap<>();
        try {
            ItemInformationProvider ii = ItemInformationProvider.getInstance();
            Set<Integer> ids = new TreeSet<>(BotValue.shopPrices().keySet());
            ids.addAll(BotValue.dropped());
            int g = line / 100 % 10;
            for (int id : ids) {
                int slot = slotOf(id);
                Req r = slot == 0 || id / 1000000 != 1 || !BotItems.exists(id) || ii.isCash(id) ? null : Req.of(id);
                if (r != null && (r.job() == 0 || (r.job() == -1 ? g == 0 : g >= 1 && g <= 5 && (r.job() & 1 << g - 1) != 0)) && weaponFits(line, id / 10000)) {
                    by.computeIfAbsent(slot, k -> new ArrayList<>()).add(new Reach(id, slot, r.level(), Stats.of((Equip) ii.getEquipById(id)), r));
                }
            }
        } catch (RuntimeException e) {
            return Pool.NONE; // no database (headless): no shop data
        }
        int top = 0;
        Map<Integer, List<Reach>> out = new HashMap<>();
        for (Map.Entry<Integer, List<Reach>> en : by.entrySet()) {
            List<Reach> kept = new ArrayList<>();
            en.getValue().stream().sorted(java.util.Comparator.comparingInt(Reach::level).thenComparingInt(Reach::id)).forEach(c -> {
                if (kept.stream().noneMatch(k -> matches(k, c))) {
                    kept.add(c);
                }
            });
            out.put(en.getKey(), List.copyOf(kept));
            top = Math.max(top, kept.get(kept.size() - 1).level());
        }
        Pool pool = new Pool(out, top);
        POOLS.put(line, pool);
        return pool;
    }

    private static boolean matches(Reach k, Reach c) {
        Stats a = k.stats(), b = c.stats();
        int kg = k.id() / 10000 < 109 ? k.id() / 1000 % 10 : 2, cg = c.id() / 10000 < 109 ? c.id() / 1000 % 10 : 2;
        return k.id() / 10000 == c.id() / 10000 && (kg == 2 || kg == cg) && a.str() >= b.str() && a.dex() >= b.dex() && a.intl() >= b.intl() && a.luk() >= b.luk()
                && a.watk() >= b.watk() && a.matk() >= b.matk() && a.acc() >= b.acc() && a.avoid() >= b.avoid()
                && k.req().str() <= c.req().str() && k.req().dex() <= c.req().dex() && k.req().intl() <= c.req().intl() && k.req().luk() <= c.req().luk() && k.req().pop() <= c.req().pop();
    }

    /**
     * owner: he keeps a piece until something he can reach beats its number, so how long he enjoys a gain is read off the damage, never set per slot or item. Hours are play
     * hours (BotPace); a hour counts exp(-t / h) of one, h = what he looks ahead (Dials.hours).
     */
    record Horizon(Character c, Pool pool) {
        /** Hours of play to a level; infinite while the pace is unknown. */
        double hours(int level) {
            return BotPace.hoursTo(c, level);
        }

        /** Hours to the last piece anything reaches, the longest a piece can last; infinite when there is nothing to look at (then he looks no further). */
        double cap() {
            double h = pool.top() > 0 ? hours(pool.top()) : 0;
            return h > 0 ? h : Double.POSITIVE_INFINITY;
        }

        /** The first piece above level `from` he can reach that beats `p` (worn, in `with`) in its slot; null when none does. */
        Reach beater(Me with, List<Piece> worn, Piece p, int from) {
            List<Reach> l = pool.bySlot().get(p.slot() == RING_SLOTS[1] || p.slot() == RING_SLOTS[2] || p.slot() == RING_SLOTS[3] ? RING_SLOTS[0] : p.slot());
            Score now = l == null ? null : score(with);
            for (Reach r : l == null ? List.<Reach>of() : l) {
                if (r.level() > from && genderFits(r.id(), c.getGender()) && canWear(at(with, r.level()), r.req(), r.id())) {
                    Piece n = new Piece(r.id(), p.slot(), r.stats(), 0, 0, 0, 0, false, null);
                    if (better(score(with.swap(displaced(worn, n), n)), now)) {
                        return r;
                    }
                }
            }
            return null;
        }

        /** The share of a gain on `p` (worn, in `with`) he enjoys before something beats it; 1 when he cannot look ahead. */
        double share(Me with, List<Piece> worn, Piece p, double h) {
            double cap = cap();
            if (Double.isInfinite(cap)) {
                return 1;
            }
            Reach b = beater(with, worn, p, with.level());
            return lasting(h, 0, b == null ? cap : Math.min(cap, hours(b.level())), cap);
        }

        /** `p` is worn: how long it lasts, and the piece that ends it with how long that one lasts in turn. Null when he cannot look ahead. */
        Span span(Me me, List<Piece> worn, Piece p) {
            double cap = cap();
            if (Double.isInfinite(cap)) {
                return null;
            }
            Reach b = beater(me, worn, p, me.level());
            if (b == null) {
                return new Span(cap, 0, null, 0, cap);
            }
            double wait = Math.min(cap, hours(b.level()));
            long shop = BotValue.shopPrice(b.id());
            Piece n = new Piece(b.id(), p.slot(), b.stats(), BotScrolled.tuc(b.id()), 0, shop > 0 ? shop : BotValue.value(b.id()), 0, false, null);
            Reach after = beater(me.swap(displaced(worn, n), n), with(worn, n), n, b.level());
            return new Span(wait, wait, n, Math.max(0, (after == null ? cap : Math.min(cap, hours(after.level()))) - wait), cap);
        }
    }

    /** How long he keeps a worn piece (life), the piece that ends it and when he gets it (until), how long that one lasts (nextLife); hours of play. */
    record Span(double life, double until, Piece next, double nextLife, double cap) {
        /** A better base is on sale to him: nothing is scrolled on this piece. */
        static final Span BLOCKED = new Span(0, 0, null, 0, 1);

        /** Share of a gain on this piece he enjoys, 1 = all there is to enjoy. */
        double use(double h) {
            return lasting(h, 0, life, cap);
        }

        /** The same for a gain put on the next piece when he gets it. */
        double hold(double h) {
            return lasting(h, until, nextLife, cap);
        }
    }

    /** What an hour at t counts: exp(-t / h). The share of all the hours up to `cap` that fall between wait and wait + life. */
    static double lasting(double h, double wait, double life, double cap) {
        return Math.min(1, (Math.exp(-wait / h) - Math.exp(-(wait + life) / h)) / (1 - Math.exp(-cap / h)));
    }

    /** 0 = mobs fall in one hit, toward 1 = many hits to kill one: 1 - 1/hits, hits = his average mob's HP over his damage per attack. */
    static double struggle(Me me) {
        double dmg = damage(me), hp = me.mobs().stream().mapToInt(Mob::hp).average().orElse(0);
        return dmg <= 0 || hp <= dmg ? 0 : 1 - dmg / hp;
    }

    /** The share of a gain from `o` worn he enjoys (Horizon.share); 1 when he looks no further than now. */
    static double share(Me me, List<Piece> worn, Piece o, Dials d, long mesos) {
        if (me.hz() == null) {
            return 1;
        }
        Me with = me.swap(displaced(worn, o), o);
        return me.hz().share(with, with(worn, o), o, d.hours(mesos, struggle(with)));
    }

    /** What he wears with `in` on: what it displaces is gone. */
    static List<Piece> with(List<Piece> worn, Piece in) {
        List<Piece> out = new ArrayList<>(worn);
        out.removeAll(displaced(worn, in));
        out.add(in);
        return out;
    }

    private record Spans(Me me, long at, Map<Integer, Span> by) {
    }

    private static final Map<Integer, Spans> SPANS = new ConcurrentHashMap<>();

    /** Per worn slot, how long its piece lasts (Horizon.span); kept for a minute while nothing about him changes. Empty when he cannot look ahead. */
    static Map<Integer, Span> spans(Character c, Me me) {
        if (me.hz() == null) {
            return Map.of();
        }
        Spans have = SPANS.get(me.id());
        long now = BotClock.now();
        if (have != null && now - have.at() < SPAN_MS && have.me().equals(me)) {
            return have.by();
        }
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(piece((Equip) it, it.getPosition(), me, 0, false));
        }
        Map<Integer, Span> by = new HashMap<>();
        for (Piece p : worn) {
            Span sp = me.hz().span(me, worn, p);
            if (sp != null) {
                by.put(p.slot(), sp);
            }
        }
        SPANS.put(me.id(), new Spans(me, now, by));
        return by;
    }

    private static final long SPAN_MS = 60_000;

    /** The roll's draw for a piece or a project, from his id, the slot and ten minutes of play (BotPlan.REBUILD_MS), not Bot.rng(): the shop trip that rolled "buy" must roll it again when he gets there. */
    static double draw(long seed, int key) {
        long x = seed * 0x9E3779B97F4A7C15L ^ key * 0xC2B2AE3D27D4EB4FL ^ BotClock.now() / BotPlan.REBUILD_MS * 0xA0761D6478BD642FL;
        x = (x ^ x >>> 33) * 0xFF51AFD7ED558CCDL;
        return ((x ^ x >>> 33) >>> 11) * 0x1.0p-53;
    }

    /** owner: the pick is rolled, not the maximum: chance is the square of the score (benefit over cost); saving carries the weight 1. u in 0..1; the index rolled, -1 = he saves. */
    static int roll(double u, boolean save, double... score) {
        double total = save ? 1 : 0;
        for (double s : score) {
            total += weight(s);
        }
        double r = u * total;
        if (save && r < 1) {
            return -1;
        }
        r -= save ? 1 : 0;
        for (int i = 0; i < score.length; i++) {
            r -= weight(score[i]);
            if (r < 0) {
                return i;
            }
        }
        return score.length - 1;
    }

    private static double weight(double score) {
        double s = Double.isNaN(score) ? 0 : Math.min(1e6, Math.max(0, score));
        return s * s;
    }

    // ---- score ----

    private static final Random MID = new Random() {
        @Override
        public double nextDouble() {
            return 0.5;
        }
    };

    /** How much of a gain counts by the kills it saves; the rest is plain damage, which pays off on the next, tougher mobs. */
    static final double KILL_WEIGHT = 0.5;
    /** Up to this many attacks a kill one less is a jump; it fades out by MANY_ATTACKS. */
    private static final int FEW_ATTACKS = 8, MANY_ATTACKS = 12;

    /** Attacks to kill `hp` when each lands evenly between lo and hi: one hit less is a jump, damage past the kill is wasted. */
    static double attacks(double hp, double lo, double hi) {
        double mean = (lo + hi) / 2, w = (hi - lo) / 2;
        double many = hp / mean + (1 + w * w / (3 * mean * mean)) / 2, fade = (hp / mean - FEW_ATTACKS) / (MANY_ATTACKS - FEW_ATTACKS);
        if (fade >= 1) {
            return many;
        }
        double n = 1;
        for (int i = 1; i * mean - Math.sqrt(i) * w < hp; i++) { // the chance he is still standing after i attacks; their sum spreads with the root of i
            n += w <= 0 ? 1 : Math.min(1, (hp - i * mean + Math.sqrt(i) * w) / (2 * Math.sqrt(i) * w));
        }
        return fade <= 0 ? n : n + fade * (many - n);
    }

    /** Mean damage of an attack, half of it counted as what it takes off a mob's life before the kill (attacks). */
    private static double felt(Me me, Mob m, double lo, double hi, boolean kills) {
        double mean = (lo + hi) / 2;
        return !kills || m.hp() <= 0 || mean <= 0 ? mean : (1 - KILL_WEIGHT) * mean + KILL_WEIGHT * m.hp() / me.power() / attacks(m.hp(), lo * me.power(), hi * me.power());
    }

    /** Expected damage per attack: hit chance (his accuracy vs the mob's avoid) x the average of the lowest and highest roll, BotFight's own formulas. */
    static double damage(Me me) {
        return damage(me, false);
    }

    private static double damage(Me me, boolean kills) {
        if (me.mobs().isEmpty()) {
            return 0;
        }
        Stats t = me.effective();
        BotFight.Attacker a = me.mage() ? null : BotFight.attacker(me.job(), me.weaponId(), t.str(), t.dex(), t.intl(), t.luk(), t.watk(), me.step(),
                BotFight.baseAccuracy(me.job(), t.dex(), t.luk()) + t.acc(), me.level(), 0, 0, 0);
        double mult = a == null ? 0 : BotFight.mult(me.weaponId(), 5, a.mult());
        double sum = 0;
        for (Mob m : me.mobs()) {
            int gap = m.level() - me.level();
            if (a == null) {
                var c = new BotFightMagic.Caster(me.level(), t.intl(), t.luk(), t.matk(), 0, 100, 0, BotMagic.rma(me.weaponId()));
                var sk = new BotFightMagic.MagicSkill(0, 100, me.step(), 0, 0, 0, 0);
                var mm = new BotFightMagic.MagicMob(m.level(), m.mdd(), m.avoid(), new int[8]);
                double lo = BotFightMagic.magicLine(c, sk, mm, 1, 0, new int[]{0, BotFight.ROLL - 1, 0, BotFight.ROLL - 1, 0});
                double hi = BotFightMagic.magicLine(c, sk, mm, 1, 0, new int[]{0, BotFight.ROLL - 1, BotFight.ROLL - 1, 0, 0});
                sum += BotFightMagic.magicHitChance(t.intl(), t.luk(), Math.max(0, gap), m.avoid()) * felt(me, m, lo, hi, kills);
            } else {
                double lo = BotFight.damage(a, mult, gap, m.pdd(), 0, 0, BotFight.ROLL - 1);
                double hi = BotFight.damage(a, mult, gap, m.pdd(), 0, BotFight.ROLL - 1, 0);
                sum += BotFight.hitChance(a.acc(), m.avoid(), gap) * felt(me, m, lo, hi, kills);
            }
        }
        return sum / me.mobs().size();
    }

    /** Expected damage taken per mob attack: BotHit's damage at the middle roll, times the chance it is not dodged (BotHit.missPercent over his avoid; magic uses the same dodge). Owner: defense is worth nothing in old-school MapleStory, so gear WDEF / MDEF is not counted. */
    static double taken(Me me) {
        if (me.mobs().isEmpty()) {
            return 0;
        }
        Stats t = me.effective();
        int avoid = BotFight.baseAvoid(me.job(), t.dex(), t.luk()) + t.avoid();
        var body = new BotHit.Body(me.level(), me.job(), t.str(), t.dex(), t.intl(), t.luk());
        double sum = 0;
        for (Mob m : me.mobs()) {
            double parts = 0;
            int n = 0;
            if (m.pad() > 0) {
                parts += new BotHit.Hit(0, m.pad(), false, 0).damage(0, me.stdPdd(), m.level(), body, MID);
                n++;
            }
            if (m.mad() > 0) {
                parts += new BotHit.Hit(0, m.mad(), true, 0).damage(0, me.stdPdd(), m.level(), body, MID);
                n++;
            }
            if (n > 0) {
                sum += (1 - BotHit.missPercent(m.acc(), avoid, m.level(), me.level(), me.job()) / 100) * parts / n;
            }
        }
        return sum / me.mobs().size();
    }

    static Score score(Me me) { // owner: the most damage a second: a faster weapon (and his booster for its type, to the client's speed floor) swings more often
        int wid = me.weaponId();
        int[] own = me.mastery() == null || wid == 0 ? null : me.mastery().apply(wid);
        double rate = wid == 0 || !weaponFits(me.line(), wid / 10000) ? 1
                : server.bot.fight.BotTiming.rate(server.bot.fight.BotTiming.speed(server.bot.fight.BotTiming.weaponSpeed(wid), own != null && own.length > 2 ? own[2] : null));
        return new Score(damage(me, true) * rate, taken(me));
    }

    /** His numbers with `out` replaced by `in`. */
    static Score score(Me me, Piece out, Piece in) {
        return score(me.swap(out, in));
    }

    /** What wearing `in` takes off besides its own slot: an overall takes the bottom, a two-handed weapon the shield (InventoryManipulator.equip). */
    static List<Piece> displaced(List<Piece> worn, Piece in) {
        List<Piece> out = new ArrayList<>();
        for (Piece w : worn) {
            if (w.slot() == in.slot() || w.slot() == -6 && in.id() / 10000 == 105 || w.slot() == -10 && in.slot() == -11 && !BotBuild.shield(in.id() / 10000)) {
                out.add(w);
            }
        }
        return out;
    }

    private static final double NEAR_TIE = 0.01;

    /** Damage first; equal damage: less damage taken. */
    static boolean better(Score a, Score b) {
        double eps = 1e-9 * Math.max(1, Math.max(a.damage(), b.damage()));
        if (Math.abs(a.damage() - b.damage()) > eps) {
            return a.damage() > b.damage();
        }
        return a.taken() < b.taken() - 1e-9 * Math.max(1, b.taken());
    }

    /** owner: a player weighs an upgrade against his own money: +100% damage is worth this many times what he can spend (never under MESOS_PER_FULL_DAMAGE). */
    static final long WEALTH_X = 10;

    /** worth() for a player who can spend `mesos`. */
    static double worth(Score now, Score after, long mesos) {
        double perFull = mesos >= Long.MAX_VALUE / WEALTH_X ? MESOS_PER_FULL_DAMAGE : Math.max(MESOS_PER_FULL_DAMAGE, (double) WEALTH_X * mesos);
        return worth(now, after) * perFull / MESOS_PER_FULL_DAMAGE;
    }

    /** owner: players are not all perfect. Fixed per bot by his id (no-lifers always perfect): the share of damage below the best he settles for (second or third best),
     * and whether he keeps what he wears while the best is within that share. 25 / 65 / 10 %. */
    enum Savvy {
        PERFECT(NEAR_TIE, false), NORMAL(0.04, false), CARELESS(0.10, true);

        final double tol;
        final boolean keeps;

        Savvy(double tol, boolean keeps) {
            this.tol = tol;
            this.keeps = keeps;
        }
    }

    /** owner: a cheapskate (10%, never a no-lifer) buys only big upgrades and nothing for looks, and saves for one big buy (CHEAP_TARGET_X). */
    static boolean cheapskate(long id) {
        return id != 0 && !server.bot.life.BotLife.nolife((int) id) && Math.floorMod(id * 0xC2B2AE3D27D4EB4FL >>> 23, 100L) < 10;
    }

    /** A cheapskate counts an upgrade at this share of what another player would pay for it. */
    static final double STINGY = 0.3;
    /** He saves toward a goal up to this many times what he can spend (others: BotPlan.TARGET_X). */
    static final int CHEAP_TARGET_X = 30;

    /** How many times what he can spend he saves toward a goal. */
    static long targetX(long id) {
        return cheapskate(id) ? CHEAP_TARGET_X : BotPlan.TARGET_X;
    }

    static Savvy savvy(long id) {
        if (id == 0 || server.bot.life.BotLife.nolife((int) id)) {
            return Savvy.PERFECT;
        }
        int h = (int) Math.floorMod(id * 0x9E3779B97F4A7C15L >>> 17, 100L);
        return h < 25 ? Savvy.PERFECT : h < 90 ? Savvy.NORMAL : Savvy.CARELESS;
    }

    /** What a change from `now` to `after` is worth in mesos: the damage alone (owner), less damage taken only breaks a tie (better). */
    static double worth(Score now, Score after) {
        return MESOS_PER_FULL_DAMAGE * (after.damage() - now.damage()) / Math.max(1, now.damage());
    }

    /** Per slot, the offer (his EQUIP inventory at price 0, shop items with their price) that beats what he wears; shop items must also be worth their price and fit his mesos. */
    static Map<Integer, Piece> best(Me me, List<Piece> worn, List<Piece> offers, long mesos) {
        return best(me, worn, offers, mesos, 0);
    }

    /** `seed` (his id) picks among offers within NEAR_TIE of the best one, so equal bots do not all buy the same piece. A piece is worth what it adds now plus what its open slots can add once scrolled, less those scrolls. */
    static Map<Integer, Piece> best(Me me, List<Piece> worn, List<Piece> offers, long mesos, long seed) {
        Map<Integer, Piece> out = best(me, worn, offers.stream().filter(p -> p.price() > 0).toList(), mesos, seed, true);
        // scrolls go only on what he wears and he wears only what is better as it is: a piece better only once scrolled would sit in his bag and be sold back
        Score as = score(me);
        out.entrySet().removeIf(en -> {
            Piece buy = en.getValue().on(en.getKey());
            Piece on = worn.stream().filter(x -> x.slot() == buy.slot()).findFirst().orElse(null); // none: an empty slot, worn for looks or to be scrolled
            Score s = score(me.swap(displaced(worn, buy), buy));
            boolean fresh = on != null && !better(as, s) && buy.slots() > on.slots(); // owner: a clean copy of a base his scroll failed on ("10% on ten bases")
            return on != null && !wornNow(me, worn, buy.slot()) && !better(s, as) && !fresh && !outgrown(on, me.level());
        });
        // what he already has is compared as it is: scrolls he has not bought are no stats
        best(me, worn, offers.stream().filter(p -> p.price() == 0).toList(), mesos, seed, false).forEach((slot, own) -> {
            Piece buy = out.get(slot) == null ? null : out.get(slot).on(slot), mine = own.on(slot);
            if (buy == null || !better(score(me.swap(displaced(worn, buy), buy)), score(me.swap(displaced(worn, mine), mine)))) {
                out.put(slot, own);
            }
        });
        return out;
    }

    /** False when the slot holds nothing he can use: no weapon, or one of the wrong type (any right one is better). */
    private static boolean wornNow(Me me, List<Piece> worn, int slot) {
        if (slot != -11) {
            return false;
        }
        Piece on = worn.stream().filter(w -> w.slot() == slot).findFirst().orElse(null);
        return me.weaponId() == 0 || on != null && !weaponFits(me.line(), on.id() / 10000);
    }

    private static Map<Integer, Piece> best(Me me, List<Piece> worn, List<Piece> offers, long mesos, long seed, boolean lifted) {
        java.util.IdentityHashMap<Piece, Piece> orig = new java.util.IdentityHashMap<>();
        Stats up = Stats.ZERO;
        List<Piece> w = new ArrayList<>();
        for (Piece p : worn) {
            up = up.plus(lifted ? p.lift().gain() : Stats.ZERO);
            w.add(lifted ? p.ceiling() : p);
        }
        List<Piece> o = new ArrayList<>();
        for (Piece p : offers) {
            Piece c = new Piece(p.id(), p.slot(), lifted ? p.stats().plus(p.lift().gain()) : p.stats(), lifted ? 0 : p.slots(), p.level(), p.value(), p.price() == 0 ? 0 : p.price() + p.lift().cost(), p.chaosWorse(), p.ref(), Lift.NONE);
            if (p.slot() == RING_SLOTS[0]) { // a ring may go into any of the four slots
                for (int slot : RING_SLOTS) {
                    Piece r = new Piece(c.id(), slot, c.stats(), 0, c.level(), c.value(), c.price(), c.chaosWorse(), c.ref(), Lift.NONE);
                    orig.put(r, p);
                    o.add(r);
                }
                continue;
            }
            orig.put(c, p);
            o.add(c);
        }
        Me ceil = me.withTotal(me.total().plus(up));
        Map<Integer, Piece> out = new LinkedHashMap<>();
        pick(ceil, w, o, mesos, seed, orig).forEach((slot, p) -> out.put(slot, orig.get(p)));
        return out;
    }

    /** `cash` is what a piece costs him today; a bought piece's price here also carries its scrolls. */
    private static Map<Integer, Piece> pick(Me me, List<Piece> worn, List<Piece> offers, long mesos, long seed, java.util.IdentityHashMap<Piece, Piece> orig) {
        java.util.Set<Piece> used = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>()); // a ring already put on a slot is not offered to the next
        Map<Integer, Piece> out = new LinkedHashMap<>();
        Score all = score(me);
        Set<Integer> slots = new TreeSet<>();
        offers.forEach(o -> slots.add(o.slot()));
        double k = cheapskate(seed) ? STINGY : 1;
        Dials dl = seed == 0 ? new Dials(0.5, 0.5) : dials((int) seed);
        for (int slot : slots) {
            Piece on = worn.stream().filter(w -> w.slot() == slot).findFirst().orElse(null);
            boolean overall = worn.stream().anyMatch(w -> w.slot() == -5 && w.id() / 10000 == 105);
            boolean bare = slot == -11 && me.weaponId() == 0;
            Score now = bare || slot == -11 && on != null && !weaponFits(me.line(), on.id() / 10000) ? new Score(-1, Double.MAX_VALUE) : all; // no weapon, or one of the wrong type, loses to any right one
            Piece pick = null;
            Score top = now;
            for (Piece o : offers) {
                if (o.slot() != slot || orig.get(o).price() > mesos || used.contains(orig.get(o)) || slot == -6 && overall || on != null && outgrown(o, me.level())) { // a bottom would take the overall off
                    continue;
                }
                Score s = score(me.swap(displaced(worn, o), o));
                Piece held = pick != null ? pick : on;
                boolean fresh = !better(top, s) && held != null && o.slots() > held.slots(); // as good as it is, more slots open: a clean copy wins
                if ((better(s, top) || fresh) && (o.price() == 0 || k * worth(now, s, mesos) * share(me, worn, o, dl, mesos) > o.price())) {
                    pick = o;
                    top = s;
                }
            }
            Savvy sv = savvy(seed);
            if (pick != null && sv.keeps && now.damage() > 0 && now.damage() >= top.damage() * (1 - sv.tol)) {
                continue; // careless: what he wears is close enough, he does not bother
            }
            if (pick != null) {
                Score t = top;
                List<Piece> near = new ArrayList<>();
                List<Double> score = new ArrayList<>();
                for (Piece o : offers) {
                    Score s = o.slot() != slot || orig.get(o).price() > mesos || used.contains(orig.get(o)) || slot == -6 && overall || on != null && outgrown(o, me.level()) ? null : score(me.swap(displaced(worn, o), o));
                    double gain = s == null || !better(s, now) ? -1 : k * worth(now, s, mesos) * (o.price() == 0 ? 1 : share(me, worn, o, dl, mesos));
                    if (gain >= 0 && (o.price() == 0 || gain > o.price())
                            && s.damage() >= t.damage() - sv.tol * Math.abs(t.damage())) {
                        near.add(o);
                        score.add(gain / Math.max(1, o.price() > 0 ? o.price() : o.value()));
                    }
                }
                int at = near.isEmpty() ? -2 : sv == Savvy.PERFECT ? score.indexOf(java.util.Collections.max(score)) // a perfect player takes the best
                        : roll(draw(seed, slot), near.stream().allMatch(o -> o.price() > 0), score.stream().mapToDouble(Double::doubleValue).toArray());
                if (at == -1) {
                    continue; // saves
                }
                Piece chosen = at < 0 || near.size() < 2 ? pick : near.get(at);
                out.put(slot, chosen);
                used.add(orig.get(chosen));
            } else if ((on == null || outgrown(on, me.level())) && !(slot == -6 && overall)) {
                Piece look = look(me, worn, offers, mesos, seed, slot, on == null ? all : score(me.swap(on, on.stripped())), orig, on == null); // a bare slot takes any cheap piece; an outgrown one only a piece of his level
                if (look != null) {
                    out.put(slot, look);
                }
            }
        }
        return out;
    }

    /** Slots a player never leaves bare, for looks, even when nothing there adds to his numbers. */
    static final Set<Integer> LOOK_SLOTS = Set.of(-1, -5, -6, -7, -8);
    /** A look piece costs at most this share of what he can spend. */
    static final int LOOKS_SHARE = 10;

    /** For an empty slot: one of the three highest-level pieces that do him no harm and cost little, by his id; outside LOOK_SLOTS only one his scrolls will raise. */
    private static Piece look(Me me, List<Piece> worn, List<Piece> offers, long mesos, long seed, int slot, Score all, java.util.IdentityHashMap<Piece, Piece> orig, boolean bare) {
        List<Piece> ok = new ArrayList<>();
        for (Piece o : offers) {
            long price = orig.get(o).price();
            if (o.slot() == slot && (bare || !outgrown(o, me.level())) && (LOOK_SLOTS.contains(slot) || !orig.get(o).lift().gain().equals(Stats.ZERO))
                    && (price == 0 || price <= mesos / LOOKS_SHARE && !cheapskate(seed)) && !better(all, score(me.swap(displaced(worn, o), o)))) {
                ok.add(o);
            }
        }
        ok.sort(java.util.Comparator.comparingInt((Piece p) -> {
            Req r = Req.of(p.id());
            return r == null ? 0 : -r.level();
        }).thenComparingInt(Piece::id));
        List<Piece> top = ok.subList(0, Math.min(3, ok.size()));
        return top.isEmpty() ? null : top.get(new java.util.Random((seed * 31 + slot) * 0x9E3779B97F4A7C15L).nextInt(top.size()));
    }

    // ---- AP: the secondary stat his gear asks ----

    /** A shop equip his line may wear: worn slot, level and the four stat requirements. */
    record Cand(int slot, int level, int str, int dex, int intl, int luk) {
        int req(int code) {
            return switch (code) {
                case 64 -> str;
                case 128 -> dex;
                case 256 -> intl;
                default -> luk;
            };
        }
    }

    private static final Map<Integer, List<Cand>> CANDS = new java.util.concurrent.ConcurrentHashMap<>();

    /** The shop equips (BotValue.shopPrices: the shops a player can reach, custom ones included) a character of this line may wear, by Item.wz requirements; empty when the shop data is not there. Read once per line. */
    static List<Cand> cands(int line) {
        List<Cand> have = CANDS.get(line);
        if (have != null) {
            return have;
        }
        List<Cand> out = new ArrayList<>();
        try {
            int g = line / 100 % 10;
            for (int id : BotValue.shopPrices().keySet()) {
                int slot = slotOf(id);
                Req r = slot == 0 ? null : Req.of(id);
                boolean job = r != null && (r.job() == 0 || (r.job() == -1 ? g == 0 : g >= 1 && g <= 5 && (r.job() & 1 << g - 1) != 0));
                if (job && weaponFits(line, id / 10000)) {
                    out.add(new Cand(slot, r.level(), r.str(), r.dex(), r.intl(), r.luk()));
                }
            }
        } catch (RuntimeException e) {
            return List.of(); // no database (headless): no shop data, the build's own rule stands
        }
        CANDS.put(line, out);
        return out;
    }

    /** The secondary stat (AP code `sec`) that unlocks, in every slot, the best shop piece of his level band (up to SOON_LEVELS above him, so the points are in before he needs them) he can still wear (main stat `mainNow` meets its requirement, the others are his base, secondary within `cap`, 0 = none): the highest level piece of the slot, the cheapest requirement among those. -1 when no shop piece asks any. */
    public static int secNeed(int line, int level, int main, int sec, int mainNow, int cap) {
        return secNeed(cands(line), level, main, sec, mainNow, cap);
    }

    static int secNeed(List<Cand> cands, int level, int main, int sec, int mainNow, int cap) {
        Map<Integer, Cand> best = new java.util.HashMap<>();
        for (Cand c : cands) {
            boolean others = true;
            for (int code : new int[]{64, 128, 256, 512}) {
                others &= code == main || code == sec || c.req(code) <= BASE_STAT;
            }
            if (c.level() > level + SOON_LEVELS || !others || c.req(main) > mainNow || cap > 0 && c.req(sec) > cap) {
                continue;
            }
            Cand have = best.get(c.slot());
            if (have == null || c.level() > have.level() || c.level() == have.level() && c.req(sec) < have.req(sec)) {
                best.put(c.slot(), c);
            }
        }
        return best.values().stream().mapToInt(c -> c.req(sec)).max().orElse(-1);
    }

    /** The 4 STR / DEX / INT / LUK a new character starts with. */
    private static final int BASE_STAT = 4;

    // ---- inputs from the game ----

    static Me me(Character c, List<Mob> mobs) {
        Item w = c.getInventory(InventoryType.EQUIPPED).getItem((short) -11);
        int wid = w == null ? 0 : w.getItemId();
        int job = c.getJob().getId();
        int[] m = BotFight.masterySkill(c, wid);
        int wdef = 0;
        int mdef = 0;
        int avoid = 0;
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            wdef += ((Equip) it).getWdef();
            mdef += ((Equip) it).getMdef();
            avoid += ((Equip) it).getAvoid();
        }
        Stats t = new Stats(c.getTotalStr(), c.getTotalDex(), c.getTotalInt(), c.getTotalLuk(), c.getTotalWatk(), c.getTotalMagic(), wdef, mdef,
                BotFight.accuracy(c, m[1]) - BotFight.baseAccuracy(job, c.getTotalDex(), c.getTotalLuk()), avoid);
        int line = BotBuild.lineJob(c);
        server.bot.Bot b = server.bot.BotRoster.BOTS.get(c.getId());
        return new Me(job, c.getLevel(), c.getFame(), wid, m[0], BotHit.standardPdd(job, c.getLevel()), t, mobs, line, c.getId(), sec(c, line, wid, t), new Skills(c), new Horizon(c, reach(line)), b == null ? 1 : b.engage.power);
    }

    /** His own type skills; equal for the same him, so a memo keyed on Me still matches. */
    record Skills(Character c) implements java.util.function.IntFunction<int[]> {
        @Override
        public int[] apply(int weaponId) {
            return typeSkills(c, weaponId);
        }
    }

    private static final Map<Long, Integer> BOOST = new java.util.concurrent.ConcurrentHashMap<>();

    /** {mastery step, accuracy, booster speed steps} of his own skills for this weapon's type. */
    static int[] typeSkills(Character c, int weaponId) {
        int[] m = BotFight.masterySkill(c, weaponId);
        int boost = 0;
        for (int id : boosters(weaponId / 10000)) {
            int lv = c.getSkillLevel(id);
            if (lv > 0) {
                boost = server.bot.BotCache.get(BOOST, id * 1000L + lv, k -> Math.abs(client.SkillFactory.getSkill(id).getEffect(lv).getX()));
                break;
            }
        }
        return new int[]{m[0], m[1], boost};
    }

    static int[] boosters(int type) {
        return switch (type) {
            case 130, 140 -> new int[]{constants.skills.Fighter.SWORD_BOOSTER, constants.skills.Page.SWORD_BOOSTER, constants.skills.DawnWarrior.SWORD_BOOSTER};
            case 131, 141 -> new int[]{constants.skills.Fighter.AXE_BOOSTER};
            case 132, 142 -> new int[]{constants.skills.Page.BW_BOOSTER};
            case 143 -> new int[]{constants.skills.Spearman.SPEAR_BOOSTER};
            case 144 -> new int[]{constants.skills.Spearman.POLEARM_BOOSTER, constants.skills.Aran.POLEARM_BOOSTER};
            case 133 -> new int[]{constants.skills.Bandit.DAGGER_BOOSTER};
            case 147 -> new int[]{constants.skills.Assassin.CLAW_BOOSTER, constants.skills.NightWalker.CLAW_BOOSTER};
            case 145 -> new int[]{constants.skills.Hunter.BOW_BOOSTER, constants.skills.WindArcher.BOW_BOOSTER};
            case 146 -> new int[]{constants.skills.Crossbowman.CROSSBOW_BOOSTER};
            case 148 -> new int[]{constants.skills.Brawler.KNUCKLER_BOOSTER, constants.skills.ThunderBreaker.KNUCKLER_BOOSTER};
            case 149 -> new int[]{constants.skills.Gunslinger.GUN_BOOSTER};
            case 137, 138 -> new int[]{constants.skills.FPMage.SPELL_BOOSTER, constants.skills.ILMage.SPELL_BOOSTER, constants.skills.BlazeWizard.SPELL_BOOSTER, constants.skills.Evan.MAGIC_BOOSTER};
            default -> new int[0];
        };
    }

    /** Dexless, pure and lukless builds count their secondary stat for nothing; a low one counts it up to what the best shop piece of his band asks. */
    private static Sec sec(Character c, int line, int weaponId, Stats t) {
        String name = BotBuild.variant(c.getId(), BotBuild.key(line)).name();
        BotBuild.Branch b = name.equals("standard") ? null : BotBuild.branch(line, weaponId / 10000);
        if (b == null) {
            return null;
        }
        int have = stat(b.sec(), t);
        int need = name.equals("lowdex") ? secNeed(line, c.getLevel(), b.main(), b.sec(), stat(b.main(), t), 0) : -1;
        return need > have ? new Sec(b.sec(), Integer.MIN_VALUE, need) : new Sec(b.sec(), have, have);
    }

    static Piece piece(Equip e, int slot, Me me, long price, boolean chaosWorse) {
        return new Piece(e.getItemId(), slot, Stats.of(e), e.getUpgradeSlots(), e.getLevel(), BotValue.value(e, me.job()), price, chaosWorse, e, lift(e, me.job(), me.secWorth()));
    }

    /** Open slots x the success chance x the gain of the shop scroll that fits (BotScrolled.typical), and one such scroll per slot. */
    static Lift lift(Equip e, int job, boolean secWorth) {
        int n = e.getUpgradeSlots();
        BotScrolled.Typical t = n > 0 ? scrollFor(e.getItemId(), job, secWorth) : null;
        return t == null || t.scroll() == null ? Lift.NONE : lift(n, t.scroll(), t.price());
    }

    private static final Map<Long, BotScrolled.Typical> SCROLL_FOR = new java.util.concurrent.ConcurrentHashMap<>();

    /** The shop scroll he would put on this item: one that fits and cannot destroy it, attack first, then the main stat of his build (and the secondary one while it is worth something to him), then the cheapest per success. Cached per item, job and that. */
    static BotScrolled.Typical scrollFor(int itemId, int job, boolean secWorth) {
        return SCROLL_FOR.computeIfAbsent(((long) itemId << 17) | job << 1 | (secWorth ? 1 : 0), k -> {
            BotBuild.Branch b = BotBuild.branch(job, itemId / 10000);
            boolean mage = b != null && b.main() == 256;
            BotScrolled.Typical best = new BotScrolled.Typical(null, 0);
            int bestRank = -1;
            double bestCost = Double.MAX_VALUE;
            for (Map.Entry<Integer, Integer> p : BotValue.shopPrices().entrySet()) {
                BotScrolls.Scroll s = p.getKey() / 10000 == 204 ? BotScrolls.scroll(p.getKey()) : null;
                if (s == null || s.chaos() || s.cursed() > 0 || !BotScrolls.scrollFits(s.id(), itemId) || defenseOnly(s.gain())) {
                    continue;
                }
                int rank = (mage ? s.gain().matk() : s.gain().watk()) > 0 ? 2 : b != null && (stat(b.main(), s.gain()) > 0 || secWorth && stat(b.sec(), s.gain()) > 0) ? 1 : 0;
                double cost = p.getValue() * 100.0 / s.success();
                if (rank > bestRank || rank == bestRank && cost < bestCost) {
                    best = new BotScrolled.Typical(s, p.getValue());
                    bestRank = rank;
                    bestCost = cost;
                }
            }
            return best;
        });
    }

    /** owner: defense is worth nothing; a scroll that only adds it is not one to buy. */
    static boolean defenseOnly(Stats g) {
        return g.str() == 0 && g.dex() == 0 && g.intl() == 0 && g.luk() == 0 && g.watk() == 0 && g.matk() == 0 && g.acc() == 0 && g.avoid() == 0;
    }

    private static int stat(int code, Stats g) {
        return switch (code) {
            case 64 -> g.str();
            case 128 -> g.dex();
            case 256 -> g.intl();
            case 512 -> g.luk();
            default -> 0;
        };
    }

    static Lift lift(int slots, BotScrolls.Scroll s, long price) {
        double k = slots * s.success() / 100.0;
        Stats g = s.gain();
        return new Lift(new Stats(r(k * g.str()), r(k * g.dex()), r(k * g.intl()), r(k * g.luk()), r(k * g.watk()), r(k * g.matk()), r(k * g.wdef()), r(k * g.mdef()), r(k * g.acc()), r(k * g.avoid())), slots * price);
    }

    private static int r(double x) {
        return (int) Math.round(x);
    }

    /** Per slot, what to put on: from his EQUIP inventory and the shop list (item id -> price). */
    static Map<Integer, Piece> best(Character c, List<Mob> mobs, Map<Integer, Long> shop) {
        Me me = me(c, mobs);
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(piece((Equip) it, it.getPosition(), me, 0, false));
        }
        List<Piece> offers = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIP)) {
            offer(me, offers, it.getItemId(), (Equip) it, 0, c.getGender());
        }
        shop.forEach((id, price) -> offer(me, offers, id, null, price, c.getGender()));
        while (true) {
            Map<Integer, Piece> out = best(me, worn, offers, c.getMeso(), c.getId());
            List<Item> sell = out.entrySet().stream().filter(en -> en.getValue().price() == 0 && dear(c, me, worn, en.getValue().on(en.getKey()), BAG_X)).map(en -> en.getValue().ref()).toList();
            if (!offers.removeIf(o -> sell.stream().anyMatch(it -> it == o.ref()))) {
                return out;
            }
        }
    }

    // behaviour: a piece in the bag goes to the stall when the mesos beat it this many times over, one he wears only when they beat it clearly more, so he never swaps back and forth
    static final double BAG_X = 1.5, WORN_X = 2;

    /** owner: a player asks what a piece is worth, not only how hard he hits with it: true when selling `p` (his) and wearing what he has without it leaves him better off. `me` and `worn` are him without it. */
    private static boolean dear(Character c, Me me, List<Piece> worn, Piece p, double x) {
        long net = BotPlan.resale(c, p.ref());
        if (net < BotTrade.OPEN_MIN || !BotPlan.tradeable(p.ref()) || BotValue.fate(c, p.ref()) != BotValue.Fate.KEEP || BotAsk.stale(c.getId(), p.id()) // not worth a stall, not for sale, or nobody bought it: he wears it
                || BotCraft.project(c) != null || BotCraft.holds(c, p.ref()) || server.bot.life.BotSet.holds(c, p.ref()) || BotDesire.keeps(c, p.ref())) {
            return false;
        }
        long wealth = Math.max(0, c.getMeso() - BotPlan.reserve(c)) + net;
        Score now = score(me), with = score(me.swap(displaced(worn, p), p));
        double use = Math.max(gain(c, me, worn, p, wealth), better(with, now) ? worth(now, with, wealth) * share(me, worn, p, dials(c.getId()), wealth) : 0);
        return net - BotPlan.resale(c, displaced(worn, p)) > x * (use + BotPlan.PARKED * wealth);
    }

    /** A worn piece he would rather sell, and what he puts on instead (null = the slot stays empty). */
    record Shed(Item off, Item on) {
    }

    /** owner: he sells what he wears when it is worth far more than it does for him. A weapon only with another to hold, clothes only with others to put on or a cheap one in a shop; null = nothing. */
    static Shed shed(Character c, List<Mob> mobs) {
        Me me = me(c, mobs);
        List<Piece> worn = BotGoal.worn(c, me);
        for (Piece p : worn) {
            if (!(p.ref() instanceof Equip) || p.slot() <= -100 || BotPlan.resale(c, p.ref()) < BotTrade.OPEN_MIN) {
                continue;
            }
            Me bare = me.swap(p, null);
            List<Piece> rest = new ArrayList<>(worn), bag = new ArrayList<>();
            rest.remove(p);
            for (Item it : c.getInventory(InventoryType.EQUIP)) {
                offer(bare, bag, it.getItemId(), (Equip) it, 0, c.getGender());
            }
            Piece alt = bag.stream().map(o -> slotOf(o.id()) == slotOf(p.id()) ? o.on(p.slot()) : o).filter(o -> o.slot() == p.slot() && displaced(rest, o).isEmpty())
                    .max((a, b) -> better(score(bare.swap((Piece) null, a)), score(bare.swap((Piece) null, b))) ? 1 : -1).orElse(null);
            if (alt == null && (p.slot() == -11 || LOOK_SLOTS.contains(p.slot()) && !dressed(c, bare, p.slot()))) {
                continue;
            }
            if (dear(c, alt == null ? bare : bare.swap((Piece) null, alt), alt == null ? rest : with(rest, alt), p, WORN_X)) {
                return new Shed(p.ref(), alt == null ? null : alt.ref());
            }
        }
        return null;
    }

    /** A shop he reaches sells something cheap to put on there (look): he does not walk around bare. */
    private static boolean dressed(Character c, Me me, int slot) {
        return !cheapskate(c.getId()) && BotGoal.shopEquips(c).entrySet().stream().anyMatch(s -> slotOf(s.getKey()) == slot && s.getValue() <= c.getMeso() / LOOKS_SHARE
                && genderFits(s.getKey(), c.getGender()) && canWear(me, Req.of(s.getKey()), s.getKey()));
    }

    /** Of equips on sale elsewhere (real items and their prices), the index of the one that beats what he wears at a price it is worth within `mesos`, else -1. */
    static int upgrade(Character c, List<Mob> mobs, List<Item> items, List<Long> prices, long mesos) {
        Me me = me(c, mobs);
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(piece((Equip) it, it.getPosition(), me, 0, false));
        }
        List<Piece> offers = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            offer(me, offers, items.get(i).getItemId(), (Equip) items.get(i), prices.get(i), c.getGender());
        }
        for (Piece p : best(me, worn, offers, mesos, c.getId()).values()) {
            for (int i = 0; i < items.size(); i++) {
                if (items.get(i) == p.ref()) {
                    return i;
                }
            }
        }
        return -1;
    }

    /** What wearing e instead of what he wears now is worth to him in mesos (worth, both with their open slots scrolled, less e's scrolls); 0 when it is no upgrade or he cannot wear it. */
    static long gain(Character c, List<Mob> mobs, Equip e) {
        return gain(c, mobs, e, 0);
    }

    /** As gain(); mesos > 0: weighed against what he can spend (worth's wealth scale), uncapped. */
    static long gain(Character c, List<Mob> mobs, Equip e, long mesos) {
        Me me = me(c, mobs);
        List<Piece> offers = new ArrayList<>();
        offer(me, offers, e.getItemId(), e, 1, c.getGender());
        return offers.isEmpty() ? 0 : gain(c, me, BotGoal.worn(c, me), offers.get(0), mesos);
    }

    /** What one more attack on every hit is worth to him in mesos (worth). */
    static double attackPoint(Character c, List<Mob> mobs, long mesos) {
        Me me = me(c, mobs);
        return worth(score(me), score(me.withTotal(me.total().plus(new Stats(0, 0, 0, 0, 10, 0, 0, 0, 0, 0)))), mesos) / 10; // over 10: damage rolls are whole numbers
    }

    /** What putting `in` on takes off him: in a free ring slot nothing. */
    static List<Item> replaced(Character c, Equip in) {
        int slot = slotOf(in.getItemId());
        if (slot == RING_SLOTS[0]) {
            for (int s : RING_SLOTS) {
                if (c.getInventory(InventoryType.EQUIPPED).getItem((short) s) == null) {
                    return List.of();
                }
            }
        }
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(new Piece(it.getItemId(), it.getPosition(), Stats.ZERO, 0, 0, 0, 0, false, it));
        }
        return displaced(worn, new Piece(in.getItemId(), slot, Stats.ZERO, 0, 0, 0, 0, false, in)).stream().map(Piece::ref).toList();
    }

    private static long gain(Character c, Me me, List<Piece> on, Piece in, long mesos) {
        List<Piece> worn = new ArrayList<>();
        Stats up = Stats.ZERO;
        for (Piece w : on) {
            up = up.plus(w.lift().gain());
            worn.add(w.ceiling());
        }
        me = me.withTotal(me.total().plus(up));
        Piece o = in.ceiling();
        if (o.slot() == RING_SLOTS[0]) { // a free ring slot, else the first
            for (int slot : RING_SLOTS) {
                if (worn.stream().noneMatch(w -> w.slot() == slot)) {
                    o = new Piece(o.id(), slot, o.stats(), 0, o.level(), o.value(), o.price(), o.chaosWorse(), o.ref(), Lift.NONE);
                    break;
                }
            }
        }
        Score now = me.weaponId() == 0 && o.slot() == -11 ? new Score(-1, Double.MAX_VALUE) : score(me);
        Score after = score(me.swap(displaced(worn, o), o));
        double worth = mesos > 0 ? worth(now, after, mesos) : Math.min(worth(now, after), MESOS_PER_FULL_DAMAGE);
        return better(after, now) ? Math.max(0, Math.round(worth * share(me, worn, o, dials(c.getId()), mesos)) - in.lift().cost()) : 0;
    }

    /** `e` null: a fresh one of the shop's item, made only once he can wear it. */
    /** owner: a new (or re-dressed) bot's outfit by the same chooser as every later buy, the gear free: per slot the item id of `sold` he puts on. The weapon is BotSeed's (his type). */
    public static Map<Integer, Integer> outfit(Character c, java.util.Collection<Integer> sold) {
        Me me = me(c, atLevel(c.getLevel()));
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(piece((Equip) it, it.getPosition(), me, 0, false));
        }
        List<Piece> offers = new ArrayList<>();
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (int id : sold) {
            int slot = slotOf(id);
            if (slot != 0 && slot != -11 && id / 1000000 == 1 && !ii.isCash(id)) {
                offer(me, offers, id, null, 1, c.getGender());
            }
        }
        Map<Integer, Integer> out = new LinkedHashMap<>();
        best(me, worn, offers, Long.MAX_VALUE / 2, c.getId()).forEach((slot, p) -> out.put(slot, p.id()));
        if (out.containsKey(-5) && out.get(-5) / 10000 == 105) {
            out.remove(-6);
        }
        return out;
    }

    private static void offer(Me me, List<Piece> offers, int itemId, Equip e, long price, int gender) {
        int slot = slotOf(itemId);
        Req r = slot == 0 ? null : Req.of(itemId);
        if (r != null && genderFits(itemId, gender) && (canWear(me, r, itemId) || price == 0 && slot == -11 && me.weaponId() == 0 && meets(me, r, itemId))) { // a bare-handed bot wears any weapon he owns that his job can
            offers.add(piece(e != null ? e : (Equip) ItemInformationProvider.getInstance().getEquipById(itemId), slot, me, price, false));
        }
    }


    private static volatile java.util.NavigableMap<Integer, List<Integer>> byLevel;

    /** Before he has fought anything: the normal mobs (no bosses) of his level to a few above it, from Mob.wz, read once. */
    static List<Mob> atLevel(int level) {
        java.util.NavigableMap<Integer, List<Integer>> m = byLevel;
        if (m == null) {
            m = new java.util.TreeMap<>();
            provider.DataProvider wz = provider.DataProviderFactory.getDataProvider(provider.wz.WZFiles.MOB);
            for (provider.DataFileEntry f : wz.getRoot().getFiles()) {
                provider.Data d = wz.getData(f.getName());
                int lv = provider.DataTool.getInt("info/level", d, 0);
                if (lv > 0 && provider.DataTool.getInt("info/boss", d, 0) == 0 && d.getChildByPath("info/link") == null) {
                    m.computeIfAbsent(lv, k -> new ArrayList<>()).add(Integer.parseInt(f.getName().substring(0, f.getName().indexOf('.'))));
                }
            }
            byLevel = m;
        }
        List<Mob> out = new ArrayList<>();
        for (List<Integer> ids : m.subMap(level, true, level + MOB_LEVEL_SPREAD, true).values()) {
            for (int id : ids) {
                if (out.size() < 4) {
                    out.add(Mob.of(id));
                }
            }
        }
        return out;
    }

    /** A mob up to this many levels over him is one he trains on (the training band starts at the map's mob level - 8, BotZones.BAND_BELOW). */
    private static final int MOB_LEVEL_SPREAD = 8;

    static List<Mob> mobs(int... ids) {
        List<Mob> out = new ArrayList<>();
        for (int id : ids) {
            out.add(Mob.of(id));
        }
        return out;
    }
}
