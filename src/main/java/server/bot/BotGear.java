package server.bot;

import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;
import config.YamlConfig;
import constants.id.ItemId;
import constants.inventory.ItemConstants;
import net.server.channel.handlers.ScrollHandler;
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
import java.util.function.BiPredicate;
import java.util.function.IntFunction;

/**
 * Gear choice by what a swap does to his real numbers (damage per attack on the mobs he fights, then damage taken), and the scroll policy.
 * The core is pure over stat totals; the Character methods at the bottom only gather the inputs.
 */
final class BotGear {
    // Behaviour, not game data.
    /** Mesos he would pay for +100% damage per attack; a scroll's or an item's gain is priced with it. */
    static final long MESOS_PER_FULL_DAMAGE = 20_000_000;
    /** How much a relative cut of damage taken counts next to the same relative damage gain. */
    static final double SURVIVAL_WEIGHT = 0.25;
    /** An item with at least this many scrolls on it is worth protecting with a white scroll. */
    static final int WHITE_MIN_LEVEL = 3;

    /** Risk appetite: cursed = takes scrolls that can destroy the item, minSuccess = lowest success % he accepts, white = ever uses a white scroll, dumpChaos = all spare slots of a weapon / glove take chaos (else one), waryChaos = no chaos on small attack or after a bad roll. */
    enum Play {
        CAREFUL(false, 0, true, false, true),
        AGGRESSIVE(true, 0, true, true, false),
        LAZY(true, 60, false, false, false);

        final boolean cursed;
        final int minSuccess;
        final boolean white;
        final boolean dumpChaos;
        final boolean waryChaos;

        Play(boolean cursed, int minSuccess, boolean white, boolean dumpChaos, boolean waryChaos) {
            this.cursed = cursed;
            this.minSuccess = minSuccess;
            this.white = white;
            this.dumpChaos = dumpChaos;
            this.waryChaos = waryChaos;
        }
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

    /** A mob he fights: level, PDD, MDD, avoid, accuracy, PAD, MAD. */
    record Mob(int level, int pdd, int mdd, int avoid, int acc, int pad, int mad) {
        static Mob of(int mobId) {
            Monster m = LifeFactory.getMonster(mobId);
            MonsterStats s = m.getStats();
            return new Mob(m.getLevel(), s.getPDDamage(), s.getMDDamage(), BotFight.mob(mobId)[0], BotHit.acc(mobId), s.getPADamage(), s.getMADamage());
        }
    }

    /** Him: job, level, fame, weapon, mastery step, StandardPDD, totals with everything worn (and buffs), and the mobs he fights. */
    record Me(int job, int level, int fame, int weaponId, int step, int stdPdd, Stats total, List<Mob> mobs) {
        boolean mage() {
            return job / 100 % 10 == 2;
        }

        /** Totals after taking `out` off and putting `in` on (either may be null). */
        Me swap(Piece out, Piece in) {
            Stats t = out == null ? total : total.minus(out.stats());
            t = in == null ? t : t.plus(in.stats());
            int w = in != null && in.slot() == -11 ? in.id() : out != null && out.slot() == -11 && in == null ? 0 : weaponId;
            return new Me(job, level, fame, w, step, stdPdd, t, mobs);
        }
    }

    /** An equip: id, worn slot, stat contribution, upgrade slots left, scrolls on it, value in mesos, price to buy (0 = he has it), last chaos made it worse, the item itself (null in tests). */
    record Piece(int id, int slot, Stats stats, int slots, int level, long value, long price, boolean chaosWorse, Item ref) {
        Piece scrolled(Stats gain) {
            return new Piece(id, slot, stats.plus(gain), slots - 1, level + 1, value, price, chaosWorse, ref);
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

    static boolean canWear(Character c, int itemId) {
        Req r = Req.of(itemId);
        return r != null && genderFits(itemId, c.getGender()) && canWear(me(c, List.of()), r, itemId);
    }

    /** The server's own checks (level, total stats, fame) plus the job bit and, for a weapon, the types of his branch (BotBuild.GEAR). */
    static boolean canWear(Me me, Req r, int itemId) {
        int g = me.job() / 100 % 10;
        boolean job = r.job() == 0 || (r.job() == -1 ? g == 0 : g >= 1 && g <= 5 && (r.job() & 1 << g - 1) != 0);
        Stats t = me.total();
        int worn = me.weaponId() / 10000, type = itemId / 10000;
        boolean ownType = type < 130 || type > 149 || worn == type || !(worn >= 130 && worn <= 149 && weaponFits(me.job(), worn)); // a weapon upgrade keeps the type he wields
        return job && ownType && weaponFits(me.job(), type)
                && r.level() <= me.level() && r.str() <= t.str() && r.dex() <= t.dex() && r.intl() <= t.intl() && r.luk() <= t.luk()
                && (r.pop() <= 0 || r.pop() <= me.fame());
    }

    /** Hats, tops, overalls, bottoms, shoes and gloves carry the gender in the id: x0xxx male, x1xxx female, others unisex. */
    static boolean genderFits(int itemId, int gender) {
        int type = itemId / 10000, g = itemId / 1000 % 10;
        return type < 100 || type > 108 || g > 1 || g == gender;
    }

    static boolean weaponFits(int job, int type) {
        int g = job / 100 % 10;
        if (type < 130 || type > 149 || g == 0) {
            return true;
        }
        BotBuild.Gear own = job % 100 != 0 ? BotBuild.GEAR.get(job / 10) : null;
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

    /** Worn slot an item id goes to (hat, top / overall, bottom, shoes, gloves, shield, cape, weapon), 0 for anything not scored. */
    static int slotOf(int itemId) {
        int t = itemId / 10000;
        return switch (t) {
            case 100 -> -1;
            case 104, 105 -> -5;
            case 106 -> -6;
            case 107 -> -7;
            case 108 -> -8;
            case 109 -> -10;
            case 110 -> -9;
            default -> t >= 130 && t <= 149 ? -11 : 0;
        };
    }

    // ---- score ----

    private static final Random MID = new Random() {
        @Override
        public double nextDouble() {
            return 0.5;
        }
    };

    /** Expected damage per attack: hit chance (his accuracy vs the mob's avoid) x the average of the lowest and highest roll, BotFight's own formulas. */
    static double damage(Me me) {
        if (me.mobs().isEmpty()) {
            return 0;
        }
        Stats t = me.total();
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
                sum += BotFightMagic.magicHitChance(t.intl(), t.luk(), Math.max(0, gap), m.avoid()) * (lo + hi) / 2;
            } else {
                double lo = BotFight.damage(a, mult, gap, m.pdd(), 0, 0, BotFight.ROLL - 1);
                double hi = BotFight.damage(a, mult, gap, m.pdd(), 0, BotFight.ROLL - 1, 0);
                sum += BotFight.hitChance(a.acc(), m.avoid(), gap) * (lo + hi) / 2;
            }
        }
        return sum / me.mobs().size();
    }

    /** Expected damage taken per mob attack: BotHit's damage after his WDEF / MDEF at the middle roll, times the chance it is not dodged (BotHit.missPercent over his avoid; magic uses the same dodge). */
    static double taken(Me me) {
        if (me.mobs().isEmpty()) {
            return 0;
        }
        Stats t = me.total();
        int avoid = BotFight.baseAvoid(me.job(), t.dex(), t.luk()) + t.avoid();
        var body = new BotHit.Body(me.level(), me.job(), t.str(), t.dex(), t.intl(), t.luk());
        double sum = 0;
        for (Mob m : me.mobs()) {
            double parts = 0;
            int n = 0;
            if (m.pad() > 0) {
                parts += new BotHit.Hit(0, m.pad(), false, 0).damage(t.wdef(), me.stdPdd(), m.level(), body, MID);
                n++;
            }
            if (m.mad() > 0) {
                parts += new BotHit.Hit(0, m.mad(), true, 0).damage(t.mdef(), me.stdPdd(), m.level(), body, MID);
                n++;
            }
            if (n > 0) {
                sum += (1 - BotHit.missPercent(m.acc(), avoid, m.level(), me.level(), me.job()) / 100) * parts / n;
            }
        }
        return sum / me.mobs().size();
    }

    static Score score(Me me) {
        return new Score(damage(me), taken(me));
    }

    /** His numbers with `out` replaced by `in`. */
    static Score score(Me me, Piece out, Piece in) {
        return score(me.swap(out, in));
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

    /** What a change from `now` to `after` is worth in mesos. */
    static double worth(Score now, Score after) {
        double dmg = (after.damage() - now.damage()) / Math.max(1, now.damage());
        double surv = now.taken() > 0 ? (now.taken() - after.taken()) / now.taken() : 0;
        return MESOS_PER_FULL_DAMAGE * (dmg + SURVIVAL_WEIGHT * surv);
    }

    /** Per slot, the offer (his EQUIP inventory at price 0, shop items with their price) that beats what he wears; shop items must also be worth their price and fit his mesos. */
    static Map<Integer, Piece> best(Me me, List<Piece> worn, List<Piece> offers, long mesos) {
        return best(me, worn, offers, mesos, 0);
    }

    /** `seed` (his id) picks among offers within NEAR_TIE of the best one, so equal bots do not all buy the same piece. */
    static Map<Integer, Piece> best(Me me, List<Piece> worn, List<Piece> offers, long mesos, long seed) {
        Map<Integer, Piece> out = new LinkedHashMap<>();
        Score now = score(me);
        Set<Integer> slots = new TreeSet<>();
        offers.forEach(o -> slots.add(o.slot()));
        for (int slot : slots) {
            Piece on = worn.stream().filter(w -> w.slot() == slot).findFirst().orElse(null);
            Piece pick = null;
            Score top = now;
            for (Piece o : offers) {
                if (o.slot() != slot || o.price() > mesos) {
                    continue;
                }
                Score s = score(me, on, o);
                if (better(s, top) && (o.price() == 0 || worth(now, s) > o.price())) {
                    pick = o;
                    top = s;
                }
            }
            if (pick != null) {
                Score t = top;
                List<Piece> near = new ArrayList<>();
                for (Piece o : offers) {
                    Score s = o.slot() != slot || o.price() > mesos ? null : score(me, on, o);
                    if (s != null && better(s, now) && (o.price() == 0 || worth(now, s) > o.price())
                            && s.damage() >= t.damage() - NEAR_TIE * Math.abs(t.damage()) && s.taken() <= t.taken() + NEAR_TIE * Math.abs(t.taken())) {
                        near.add(o);
                    }
                }
                out.put(slot, near.size() > 1 ? near.get(new java.util.Random((seed * 31 + slot) * 0x9E3779B97F4A7C15L).nextInt(near.size())) : pick);
            }
        }
        return out;
    }

    // ---- scrolls ----

    /** Item.wz info: success %, cursed % on failure, chaos (randstat), the flat stats a success adds. */
    record Scroll(int id, int success, int cursed, boolean chaos, Stats gain) {
    }

    record Step(int scroll, int slot, boolean white) {
    }

    /** What he can use: scrolls owned (id -> count), shop prices (id -> mesos; also the opportunity price of an owned one), his mesos, the server's chaos stat range, scroll data, fit test (scroll id, equip id). */
    record Market(Map<Integer, Integer> owned, Map<Integer, Long> price, long mesos, int chaosRange, IntFunction<Scroll> info, BiPredicate<Integer, Integer> fits) {
    }

    private static boolean damageSlot(int slot) {
        return slot == -11 || slot == -8;
    }

    private static int rank(int slot) {
        return slot == -11 ? 0 : slot == -8 ? 1 : 2;
    }

    /**
     * Ordered scrolls to use on worn items with slots left: weapon, gloves, then the rest. Per item, best expected value first (success x gain in mesos, minus price,
     * minus the failure cost: the slot (kept with a white scroll, which is spent either way) and the curse chance x the item's value), assuming each one succeeds.
     * A slot's worth is what a safe 100% scroll would net there. Chaos (no gain of its own, +-range on every stat above 0, stats at 0 never move) goes only into
     * weapon / glove slots nothing better wants, and never while the attack stat is 0.
     */
    static List<Step> plan(Me me, List<Piece> worn, Market mk, Play play) {
        List<Step> out = new ArrayList<>();
        Map<Integer, Integer> owned = new HashMap<>(mk.owned());
        long mesos = mk.mesos();
        List<Piece> order = new ArrayList<>(worn);
        order.sort((x, y) -> Integer.compare(rank(x.slot()), rank(y.slot())));
        Set<Integer> ids = new TreeSet<>(mk.owned().keySet());
        ids.addAll(mk.price().keySet());
        ids.remove(ItemId.WHITE_SCROLL);
        for (Piece p : order) {
            int chaosUsed = 0;
            while (p.slots() > 0) {
                Score now = score(me);
                double slotWorth = 0;
                for (int id : ids) {
                    Scroll s = usable(mk, owned, mesos, id, p, play);
                    if (s != null && s.success() == 100 && s.cursed() == 0) {
                        slotWorth = Math.max(slotWorth, worth(now, score(me, p, p.scrolled(s.gain()))) - mk.price().getOrDefault(id, 0L));
                    }
                }
                double bestEv = 0;
                int bestId = 0;
                boolean bestWhite = false;
                for (int id : ids) {
                    Scroll s = usable(mk, owned, mesos, id, p, play);
                    if (s == null) {
                        continue;
                    }
                    long cost = mk.price().getOrDefault(id, 0L);
                    long cash = owned.getOrDefault(id, 0) > 0 ? 0 : cost;
                    double succ = s.success() / 100.0;
                    double ev = succ * worth(now, score(me, p, p.scrolled(s.gain()))) - cost - (1 - succ) * s.cursed() / 100.0 * p.value();
                    double plain = ev - (1 - succ) * slotWorth;
                    long wp = mk.price().getOrDefault(ItemId.WHITE_SCROLL, 0L);
                    boolean haveWhite = owned.getOrDefault(ItemId.WHITE_SCROLL, 0) > 0;
                    boolean white = play.white && succ < 1 && p.level() >= WHITE_MIN_LEVEL
                            && (haveWhite || mk.price().containsKey(ItemId.WHITE_SCROLL) && cash + wp <= mesos) && ev - wp > plain;
                    double v = white ? ev - wp : plain;
                    if (v > bestEv) {
                        bestEv = v;
                        bestId = id;
                        bestWhite = white;
                    }
                }
                int chaos = bestId == 0 ? chaosFor(mk, owned, p, me, play, chaosUsed) : 0;
                if (bestId == 0 && chaos == 0) {
                    break;
                }
                int use = bestId != 0 ? bestId : chaos;
                Scroll s = mk.info().apply(use);
                if (owned.getOrDefault(use, 0) > 0) {
                    owned.merge(use, -1, Integer::sum);
                } else {
                    mesos -= mk.price().get(use);
                }
                if (bestWhite) {
                    if (owned.getOrDefault(ItemId.WHITE_SCROLL, 0) > 0) {
                        owned.merge(ItemId.WHITE_SCROLL, -1, Integer::sum);
                    } else {
                        mesos -= mk.price().get(ItemId.WHITE_SCROLL);
                    }
                }
                out.add(new Step(use, p.slot(), bestWhite));
                chaosUsed += bestId == 0 ? 1 : 0;
                Piece next = p.scrolled(s.gain());
                me = me.swap(p, next);
                p = next;
            }
        }
        return out;
    }

    /** The scroll if he would consider it on this item (fits, has or can buy it, within his risk appetite, not chaos), else null. */
    private static Scroll usable(Market mk, Map<Integer, Integer> owned, long mesos, int id, Piece p, Play play) {
        Scroll s = mk.info().apply(id);
        if (s == null || s.chaos() || !mk.fits().test(id, p.id()) || s.success() < play.minSuccess || s.cursed() > 0 && !play.cursed) {
            return null;
        }
        boolean has = owned.getOrDefault(id, 0) > 0;
        return has || mk.price().containsKey(id) && mk.price().get(id) <= mesos ? s : null;
    }

    /** An owned chaos scroll for this item, or 0. */
    private static int chaosFor(Market mk, Map<Integer, Integer> owned, Piece p, Me me, Play play, int used) {
        int attack = me.mage() ? p.stats().matk() : p.stats().watk();
        if (!damageSlot(p.slot()) || attack <= 0 || used > 0 && !play.dumpChaos
                || play.waryChaos && (p.chaosWorse() || attack <= mk.chaosRange())) {
            return 0;
        }
        for (var e : new TreeSet<>(owned.keySet())) {
            Scroll s = mk.info().apply(e);
            if (s != null && s.chaos() && owned.get(e) > 0 && mk.fits().test(e, p.id())) {
                return e;
            }
        }
        return 0;
    }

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
        return new Me(job, c.getLevel(), c.getFame(), wid, m[0], BotHit.standardPdd(job, c.getLevel()), t, mobs);
    }

    static Piece piece(Equip e, int slot, int job, long price, boolean chaosWorse) {
        return new Piece(e.getItemId(), slot, Stats.of(e), e.getUpgradeSlots(), e.getLevel(), BotValue.value(e, job), price, chaosWorse, e);
    }

    /** Per slot, what to put on: from his EQUIP inventory and the shop list (item id -> price). */
    static Map<Integer, Piece> best(Character c, List<Mob> mobs, Map<Integer, Long> shop) {
        Me me = me(c, mobs);
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(piece((Equip) it, it.getPosition(), me.job(), 0, false));
        }
        List<Piece> offers = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIP)) {
            offer(me, offers, (Equip) it, 0, c.getGender());
        }
        shop.forEach((id, price) -> offer(me, offers, (Equip) ItemInformationProvider.getInstance().getEquipById(id), price, c.getGender()));
        return best(me, worn, offers, c.getMeso(), c.getId());
    }

    private static void offer(Me me, List<Piece> offers, Equip e, long price, int gender) {
        int slot = slotOf(e.getItemId());
        Req r = slot == 0 ? null : Req.of(e.getItemId());
        if (r != null && genderFits(e.getItemId(), gender) && canWear(me, r, e.getItemId())) {
            offers.add(piece(e, slot, me.job(), price, false));
        }
    }

    /** Scroll data from Item.wz, null for anything that is not a plain stat or chaos scroll with known odds. */
    static Scroll scroll(int id) {
        Map<String, Integer> m = id / 10000 == 204 && !ItemConstants.isCleanSlate(id) && !ItemConstants.isModifierScroll(id)
                ? ItemInformationProvider.getInstance().getEquipStats(id) : null;
        if (m == null || m.get("success") == 0) {
            return null;
        }
        Stats g = new Stats(m.getOrDefault("STR", 0), m.getOrDefault("DEX", 0), m.getOrDefault("INT", 0), m.getOrDefault("LUK", 0), m.getOrDefault("PAD", 0),
                m.getOrDefault("MAD", 0), m.getOrDefault("PDD", 0), m.getOrDefault("MDD", 0), m.getOrDefault("ACC", 0), m.getOrDefault("EVA", 0));
        return new Scroll(id, m.get("success"), m.get("cursed"), m.get("randstat") > 0, g);
    }

    /** The server's own checks: the scroll's item list when it has one, the scroll class vs the equip class (chaos fits anything). */
    static boolean scrollFits(int scrollId, int equipId) {
        List<Integer> reqs = ItemInformationProvider.getInstance().getScrollReqs(scrollId);
        return (reqs.isEmpty() || reqs.contains(equipId)) && (ItemConstants.isChaosScroll(scrollId) || ScrollHandler.canScroll(scrollId, equipId));
    }

    /** Scrolls to use now: prices = Tulcus / Inkwell stock (id -> mesos). chaosWorse = worn slots where his last chaos made the item worse. */
    static List<Step> plan(Character c, List<Mob> mobs, Play play, Map<Integer, Long> prices, Set<Integer> chaosWorse) {
        Me me = me(c, mobs);
        List<Piece> worn = new ArrayList<>();
        for (Item it : c.getInventory(InventoryType.EQUIPPED)) {
            worn.add(piece((Equip) it, it.getPosition(), me.job(), 0, chaosWorse.contains((int) it.getPosition())));
        }
        Map<Integer, Integer> owned = new HashMap<>();
        for (Item it : c.getInventory(InventoryType.USE)) {
            owned.merge(it.getItemId(), (int) it.getQuantity(), Integer::sum);
        }
        owned.keySet().removeIf(id -> id / 10000 != 204 && id != ItemId.WHITE_SCROLL);
        Market mk = new Market(owned, prices, c.getMeso(), YamlConfig.config.server.CHSCROLL_STAT_RANGE, BotGear::scroll, BotGear::scrollFits);
        return plan(me, worn, mk, play);
    }

    static List<Mob> mobs(int... ids) {
        List<Mob> out = new ArrayList<>();
        for (int id : ids) {
            out.add(Mob.of(id));
        }
        return out;
    }
}
