package server.bot.shop;

import client.inventory.Item;
import constants.inventory.ItemConstants;
import net.server.channel.handlers.ScrollHandler;
import server.bot.brain.BotRelation;
import server.bot.life.BotBuild;
import server.ItemInformationProvider;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;

/** Trade and haggling: a state machine holding every limit; the LLM only reads the player's text into one move and words the reply. */
public final class BotTrade {
    /** Per-bot trading trait, separate from the play type. All fields are behaviour, not game data. */
    public enum Trader {
        //        floor of value, share of the gap conceded per round, max rounds, cap vs shop price, FM shop band of shop price, ceiling of value (items no shop sells), max regular discount,
        //        gift cap (anyone / buddy / party member), swap ratio (his item's value needed back)
        GENEROUS(0.60, 0.50, 6, 0.90, 0.70, 0.90, 1.15, 0.20, 20_000, 50_000, 50_000, 0.80),
        FAIR(0.70, 0.35, 5, 0.95, 0.80, 0.95, 1.30, 0.15, 10_000, 30_000, 30_000, 0.90),
        GREEDY(0.85, 0.15, 3, 0.98, 0.90, 0.98, 1.50, 0.05, 0, 10_000, 0, 1.05);

        final double floor, concede, shopCap, fmLo, fmHi, ceil, regMax, swapRatio;
        final int maxRounds;
        final long gift, giftBuddy, giftParty;

        Trader(double floor, double concede, int maxRounds, double shopCap, double fmLo, double fmHi, double ceil, double regMax,
               long gift, long giftBuddy, long giftParty, double swapRatio) {
            this.floor = floor;
            this.concede = concede;
            this.maxRounds = maxRounds;
            this.shopCap = shopCap;
            this.fmLo = fmLo;
            this.fmHi = fmHi;
            this.ceil = ceil;
            this.regMax = regMax;
            this.gift = gift;
            this.giftBuddy = giftBuddy;
            this.giftParty = giftParty;
            this.swapRatio = swapRatio;
        }
    }

    // behaviour, not game data
    static final double BUNDLE_DISCOUNT = 0.05; // off the sum of a bundle's asks
    static final double FRIEND_STEP = 0.05;     // a friend's extra discount, on top of the regular one
    static final double REGULAR_STEP = 0.03;    // discount per past deal, capped by the trader's regMax
    static final double LOWBALL_STEP = 0.5;     // an offer below floor moves his ask this share of a normal concession
    static final double UPGRADE_BONUS = 1.25;   // their item counts more in a swap when it upgrades his gear
    static final int HAGGLE_ROUNDS = 3;         // a haggle is at most this many rounds, then his final or he walks
    static final int FAIR_PCT = 60, TYPO_PCT = 10; // a seller's ask under this percent of fair is corrected; under the second one it is asked about first
    static final double INSULT = 0.7;           // an offer under this share of a seller's limit is a lowball
    static final double SMALL_GAP = 0.15;       // a gap this small (share of the price) is split
    static final int MAX_OFFERS = 5;            // items listed for "got anything for me?"
    static final long OPEN_MIN = 100_000;       // spare valuables total before he opens a Free Market shop

    enum In { ASK_PRICE, OFFER, COUNTER, ACCEPT, REJECT, ADD_ITEM, SWAP, ASK_GIFT, WANT_OFFERS, CANCEL, CHAT }

    enum Out { QUOTE, COUNTER, FINAL, ACCEPT, DECLINE, OFFER_LIST, GIFT, SMALLTALK }

    /** item: the item meant by ASK_PRICE / ADD_ITEM / SWAP (theirs) / ASK_GIFT, attached by the caller from the trade window. */
    record Move(In kind, long mesos, Item item, boolean upgrade) {
        static Move of(In kind) {
            return new Move(kind, 0, null, false);
        }

        static Move offer(long mesos) {
            return new Move(In.OFFER, mesos, null, false);
        }

        static Move item(In kind, Item item) {
            return new Move(kind, 0, item, false);
        }
    }

    public record Priced(Item item, long price) {
    }

    record Reply(Out kind, long price, List<Priced> items) {
        static Reply of(Out kind, long price) {
            return new Reply(kind, price, List.of());
        }
    }

    /** What he remembers of one player; the caller stores it. score and scams come from BotRelation. */
    record Memory(int deals, long mesos, long lastPrice, long gifted, boolean buddy, boolean party, int score, int scams) {
        static final Memory NONE = new Memory(0, 0, 0, 0, false, false);

        Memory(int deals, long mesos, long lastPrice, long gifted, boolean buddy, boolean party) {
            this(deals, mesos, lastPrice, gifted, buddy, party, 0, 0);
        }

        boolean friend() {
            return score >= BotRelation.FRIEND && scams == 0;
        }

        boolean scammer() {
            return scams >= BotRelation.SCAMMER_STRIKES;
        }

        Memory deal(long price) {
            return new Memory(deals + 1, mesos + price, price, gifted, buddy, party, score, scams);
        }

        Memory gift(long worth) {
            return new Memory(deals, mesos, lastPrice, gifted + worth, buddy, party, score, scams);
        }
    }

    record Asker(int job, int level, List<Integer> worn) {
    }

    /** Item data the engine needs; tests inject their own. */
    public interface Values {
        int shopPrice(int id);

        long value(Item item, int job);

        boolean valuable(int id);

        int reqJob(int id);

        int reqLevel(int id);

        /** Stack size a rechargeable's price is for (stars, bullets); 1 elsewhere. */
        default int slotMax(int id) {
            return 1;
        }

        /** WZ price of recharging one missing star or bullet. */
        default double unitPrice(int id) {
            return 0;
        }
    }

    public static final Values REAL = new Values() {
        public int shopPrice(int id) {
            return BotValue.marketShopPrice(id);
        }

        public long value(Item item, int job) {
            return BotValue.value(item, job);
        }

        public boolean valuable(int id) {
            return BotValue.valuable(id);
        }

        public int reqJob(int id) {
            Map<String, Integer> s = ItemInformationProvider.getInstance().getEquipStats(id);
            return s == null ? 0 : s.get("reqJob");
        }

        public int reqLevel(int id) {
            return ItemInformationProvider.getInstance().getEquipLevelReq(id);
        }

        public int slotMax(int id) {
            return ItemInformationProvider.getInstance().getSlotMax(null, id);
        }

        public double unitPrice(int id) {
            return ItemInformationProvider.getInstance().getUnitPrice(id);
        }
    };

    private BotTrade() {
    }

    public static Trader trader(long seed) {
        int r = new Random(seed).nextInt(10);
        return r < 2 ? Trader.GENEROUS : r < 8 ? Trader.FAIR : Trader.GREEDY;
    }

    /** Two significant digits like a player would say it: 123,457 -> 120,000, 47 -> 40. Never rounds below 1. */
    static long roundDown(long p) {
        long step = step(p);
        return Math.max(1, p / step * step);
    }

    static long roundUp(long p) {
        long step = step(p);
        return Math.max(1, (p + step - 1) / step * step);
    }

    private static long step(long p) {
        long step = 1;
        while (p / step >= 100) {
            step *= 10;
        }
        return step;
    }

    /** A modest chance he needs the mesos now (more when he is broke) and takes up to this share off his asking price. */
    static boolean desperate(Random rng, long botMesos) {
        return rng.nextDouble() < (botMesos < 100_000 ? 0.25 : 0.08);
    }

    static final double DESPERATE_FLOOR = 0.5;

    public record Band(long floor, long ceil) {
    }

    /** Pieces of the item, or for stars and bullets the share of the full set's worth the stack keeps (BotWorth.share). */
    static double units(Values v, Item it) {
        return BotWorth.share(v.value(it, 0), it.getItemId(), it.getQuantity(), v.slotMax(it.getItemId()), v.unitPrice(it.getItemId()));
    }

    /** Per-stack floor and ceiling. A shop-sold item stays strictly under its shop price, whatever the value says. */
    public static Band band(Trader t, Values v, Item it, int job) {
        long unit = Math.max(1, v.value(it, job));
        long shop = BotWorth.overStore(it) ? -1 : v.shopPrice(it.getItemId());
        long ceil = shop > 0 ? Math.min(Math.round(t.shopCap * shop), shop - 1) : Math.round(unit * t.ceil);
        ceil = Math.max(1, ceil);
        long floor = Math.min(Math.max(1, Math.round(t.floor * unit)), ceil);
        if (ItemConstants.isRechargeable(it.getItemId())) {
            long missing = BotWorth.recharge(it.getQuantity(), v.slotMax(it.getItemId()), v.unitPrice(it.getItemId()));
            return new Band(Math.max(1, floor - missing), Math.max(1, ceil - missing));
        }
        double q = Math.max(1, it.getQuantity());
        return new Band(Math.round(floor * q), Math.round(ceil * q));
    }

    static double regularDiscount(Trader t, Memory m) {
        return Math.min(t.regMax, m.deals() * REGULAR_STEP) + (m.friend() ? FRIEND_STEP : 0);
    }

    static long ask(Trader t, Values v, Memory m, Item it, int job) {
        Band b = band(t, v, it, job);
        return Math.max(roundUp(b.floor()), roundDown(Math.round(b.ceil() * (1 - regularDiscount(t, m)))));
    }

    public static boolean shouldOpenShop(long spareValue, Trader t) {
        return spareValue >= OPEN_MIN;
    }

    /** Free Market shop: each kept item priced inside the type's band, shop-sold ones under the shop price, nothing under the floor. */
    public static List<Priced> shopList(List<Item> keep, Trader t, Values v, int job, Random rng) {
        List<Priced> out = new ArrayList<>();
        for (Item it : keep) {
            Band b = band(t, v, it, job);
            long shop = BotWorth.overStore(it) ? -1 : v.shopPrice(it.getItemId());
            long q = Math.max(1, it.getQuantity());
            long p;
            if (shop > 0) {
                p = Math.round((t.fmLo + rng.nextDouble() * (t.fmHi - t.fmLo)) * shop * q);
                p = Math.min(p, (shop - 1) * q);
            } else {
                p = Math.round(b.floor() / t.floor * (1 + rng.nextDouble() * (t.ceil - 1)));
            }
            long r = roundDown(p);
            out.add(new Priced(it, r >= b.floor() ? r : roundUp(b.floor())));
        }
        return out;
    }

    public enum Walk { ACCEPT, COUNTER, FINAL, DECLINE, HOLD }

    /** price is the number to say or take; 0 for DECLINE. lowball: first insult of the session (a seller bot only). */
    public record Step(Walk kind, long price, boolean lowball) {
        Step(Walk kind, long price) {
            this(kind, price, false);
        }
    }

    /**
     * The haggle walk of one session, pure arithmetic: it never decides to speak or to place. Selling, his numbers are bids and ours fall to limit;
     * buying, his numbers are asks and ours rise to limit. Numbers move only toward him and never past limit (H1, H2); a final is stated once (H6, H10).
     */
    public static final class Haggler {
        public final boolean buying;
        public long open, limit, mine, hisLast;
        public final int maxRounds;
        public final double concede;
        public int rounds, backwards;
        public boolean myFinal, midUsed, lowballed;

        public Haggler(boolean buying, long open, long limit, int patience, double concede) {
            this.buying = buying;
            this.open = open;
            this.limit = limit;
            this.maxRounds = Math.min(Math.max(1, patience), HAGGLE_ROUNDS);
            this.concede = concede;
            this.mine = buying ? Math.min(limit, roundDown(open)) : Math.max(limit, roundDown(open));
        }

        /** Higher is better for the bot. */
        private long gain(long x) {
            return buying ? -x : x;
        }

        private boolean within(long a) {
            return gain(a) >= gain(limit);
        }

        private long round(long x) {
            return buying ? roundDown(x) : roundUp(x);
        }

        /** Halfway between two numbers, rounded to the bot's side and kept between them. */
        private long mid(long x, long y) {
            return Math.max(Math.min(x, y), Math.min(Math.max(x, y), round((x + y) / 2)));
        }

        private Step accept(long a) {
            return new Step(Walk.ACCEPT, buying ? a : mine);
        }

        private Step finalAt(long price) {
            price = buying ? Math.min(limit, Math.max(mine, price)) : Math.max(limit, Math.min(mine, price));
            myFinal = true;
            mine = price;
            return new Step(Walk.FINAL, price);
        }

        /** A concession of `share` of the gap to target, at least one rounding step, else the bot's final. */
        private Step counter(long target, double share) {
            long raw = buying ? mine + Math.round(share * (target - mine)) : mine - Math.round(share * (mine - target));
            long next = buying ? Math.min(limit, Math.max(mine, round(raw))) : Math.max(limit, Math.min(mine, round(raw)));
            if (Math.abs(next - mine) < step(Math.min(next, mine)) || rounds >= maxRounds) {
                return finalAt(mid(mine, target));
            }
            rounds++;
            mine = next;
            return new Step(Walk.COUNTER, next);
        }

        /** His number a (0 = none: a plain no, "last price?"), flagged final, or asking to meet in the middle. */
        public Step walk(long a, boolean fin, boolean split) {
            if (a <= 0) {
                return myFinal ? new Step(Walk.DECLINE, 0) : mine == limit ? finalAt(limit) : counter(limit, concede);
            }
            if (myFinal) {
                return gain(a) >= gain(mine) ? accept(a) : new Step(Walk.DECLINE, 0);
            }
            if (gain(a) >= gain(mine)) {
                hisLast = a;
                return accept(a);
            }
            if (hisLast > 0 && gain(a) < gain(hisLast)) {
                return ++backwards == 1 ? new Step(Walk.HOLD, mine) : new Step(Walk.DECLINE, 0);
            }
            fin |= a == hisLast && !split;
            hisLast = a;
            boolean low = !buying && !lowballed && a < Math.round(INSULT * limit);
            lowballed |= low;
            Step r = decide(a, fin, split);
            return low ? new Step(r.kind(), r.price(), true) : r;
        }

        private Step decide(long a, boolean fin, boolean split) {
            boolean in = within(a);
            if (fin) {
                return in ? new Step(Walk.ACCEPT, a) : finalAt(limit);
            }
            if (!midUsed && (split || Math.abs(mine - a) <= SMALL_GAP * mine)) {
                long m = mid(mine, a);
                if (within(m)) {
                    midUsed = true;
                    return new Step(Walk.ACCEPT, m);
                }
            }
            if (in && rounds >= maxRounds) {
                return new Step(Walk.ACCEPT, a);
            }
            if (rounds >= maxRounds || mine == limit) {
                return finalAt(mid(mine, in ? a : limit));
            }
            return counter(in ? a : limit, concede * (in ? 1 : LOWBALL_STEP));
        }

        /** A changed bundle or quantity: the share of the gap already conceded carries over to the new totals; rounds and finals stay (H9). */
        public void reprice(long newOpen, long newLimit) {
            double share = open == limit ? 0 : (double) (mine - open) / (limit - open);
            if (hisLast > 0 && limit > 0) {
                hisLast = Math.round(hisLast * (double) newLimit / limit);
            }
            long x = Math.round(newOpen + share * (newLimit - newOpen));
            open = newOpen;
            limit = newLimit;
            mine = buying ? Math.min(limit, Math.max(open, roundDown(x))) : Math.max(limit, Math.min(open, roundUp(x)));
        }
    }

    /** One conversation with one player. */
    static final class Talk {
        final Trader t;
        final Values v;
        final int botJob;
        final Asker asker;
        final List<Item> keep, stock;
        final List<Item> bundle = new ArrayList<>();
        Memory mem;
        long ask, floor, limit, open;
        double concede;
        int rounds;
        boolean done, desperate, buying;
        /** The player called his price final (the caller reads the words); a price he repeats counts too. */
        boolean playerFinal;
        long theirLast, myFinal;

        Talk(Trader t, Values v, Memory mem, int botJob, Asker asker, List<Item> keep, List<Item> stock) {
            this.t = t;
            this.v = v;
            this.mem = mem;
            this.botJob = botJob;
            this.asker = asker;
            this.keep = keep;
            this.stock = stock;
            this.concede = t.concede;
        }

        /** Buy mode: `ask` is his bid, from `open` up to `limit`, never above it. A second call keeps the rounds, his final and the price he said last. */
        void buy(long open, long limit) {
            boolean again = buying;
            buying = true;
            this.limit = limit;
            long first = Math.min(limit, roundDown(open));
            ask = myFinal > 0 ? myFinal : again ? Math.min(limit, Math.max(ask, first)) : first;
            if (!again) {
                rounds = 0;
                myFinal = theirLast = 0;
            }
            done = false;
        }

        Reply move(Move m) {
            if (buying) {
                return switch (m.kind()) {
                    case OFFER, COUNTER -> done || m.mesos() <= 0 ? Reply.of(Out.SMALLTALK, 0) : bid(m.mesos());
                    case ACCEPT -> done ? Reply.of(Out.SMALLTALK, 0) : close(ask);
                    case REJECT -> done ? Reply.of(Out.SMALLTALK, 0) : bid(Long.MAX_VALUE);
                    default -> Reply.of(Out.SMALLTALK, 0);
                };
            }
            switch (m.kind()) {
                case ASK_PRICE:
                    if (m.item() != null) {
                        bundle.clear();
                        bundle.add(m.item());
                        reprice();
                    }
                    return bundle.isEmpty() ? Reply.of(Out.SMALLTALK, 0) : Reply.of(Out.QUOTE, ask);
                case ADD_ITEM:
                    if (m.item() == null) {
                        return Reply.of(Out.SMALLTALK, 0);
                    }
                    bundle.add(m.item());
                    reprice();
                    return Reply.of(Out.QUOTE, ask);
                case OFFER:
                case COUNTER:
                    return bundle.isEmpty() || done || m.mesos() <= 0 ? Reply.of(Out.SMALLTALK, 0) : offer(m.mesos());
                case ACCEPT:
                    return bundle.isEmpty() || done ? Reply.of(Out.SMALLTALK, 0) : close(ask);
                case REJECT:
                    return bundle.isEmpty() || done ? Reply.of(Out.SMALLTALK, 0) : offer(0);
                case SWAP:
                    return m.item() == null || bundle.isEmpty() ? Reply.of(Out.SMALLTALK, 0) : swap(m.item(), m.upgrade());
                case ASK_GIFT:
                    return gift(m.item());
                case WANT_OFFERS:
                    return offers();
                case CANCEL:
                    bundle.clear();
                    done = false;
                    return Reply.of(Out.SMALLTALK, 0);
                default:
                    return Reply.of(Out.SMALLTALK, 0);
            }
        }

        /** Gifts of mesos or items worth `worth`: always taken, remembered. */
        Reply receive(long worth) {
            mem = new Memory(mem.deals(), mem.mesos() + worth, mem.lastPrice(), mem.gifted(), mem.buddy(), mem.party(), mem.score(), mem.scams());
            return Reply.of(Out.ACCEPT, 0);
        }

        /** A changed bundle: the share of the gap already conceded carries over; rounds, his final and his last price stay. */
        private void reprice() {
            long askSum = 0, floorSum = 0;
            for (Item it : bundle) {
                askSum += ask(t, v, mem, it, asker.job());
                floorSum += band(t, v, it, asker.job()).floor();
            }
            double share = open > floor && ask < open ? (double) (open - ask) / (open - floor) : 0;
            floor = roundUp(floorSum);
            open = bundle.size() > 1 ? Math.max(floor, roundDown(Math.round(askSum * (1 - BUNDLE_DISCOUNT)))) : Math.max(floor, roundDown(askSum));
            if (desperate) {
                floor = Math.min(floor, roundUp(Math.round(open * DESPERATE_FLOOR)));
                open = Math.max(open, floor);
            }
            ask = share > 0 ? Math.min(open, Math.max(floor, roundUp(Math.round(open - share * (open - floor))))) : open;
            if (myFinal > 0) {
                myFinal = ask;
            }
            done = false;
        }

        private Reply close(long price) {
            mem = mem.deal(price);
            done = true;
            return Reply.of(Out.ACCEPT, price);
        }

        private int rounds() {
            return Math.min(t.maxRounds, HAGGLE_ROUNDS);
        }

        /** True when this price is the player's last word: said so, or the same price again. */
        private boolean theirFinal(long m) {
            boolean fin = playerFinal || m > 0 && m == theirLast;
            theirLast = m;
            playerFinal = false;
            return fin;
        }

        private Reply decline() {
            done = true;
            return Reply.of(Out.DECLINE, 0);
        }

        /** He states his final once: from then on nothing moves. */
        private Reply stateFinal(long price) {
            myFinal = price;
            ask = price;
            return Reply.of(Out.FINAL, price);
        }

        private Reply offer(long m) {
            boolean fin = theirFinal(m);
            rounds++;
            if (myFinal > 0) {
                return m >= myFinal ? close(m) : decline();
            }
            if (m >= ask) {
                return close(ask);
            }
            if (fin) {
                return m >= floor ? close(m) : decline();
            }
            if (m >= floor && ask - m <= SMALL_GAP * ask) {
                return close(Math.max(m, roundUp((ask + m) / 2)));
            }
            if (m >= floor && rounds >= rounds()) {
                return close(m);
            }
            if (rounds >= rounds() || ask <= floor) {
                return stateFinal(Math.max(floor, ask <= floor ? floor : roundUp(Math.round((ask + Math.max(m, floor)) / 2.0))));
            }
            double share = concede * (m >= floor ? 1 : LOWBALL_STEP);
            long next = ask - Math.round(share * (ask - (m >= floor ? m : floor)));
            next = Math.max(next, Math.max(floor, m + 1));
            ask = Math.min(ask, roundUp(next));
            return Reply.of(Out.COUNTER, ask);
        }

        /** The seller asks `m`: take it when it is at or under his bid or a final within his limit; else the midpoint, then his final at the limit. */
        private Reply bid(long m) {
            boolean fin = theirFinal(m);
            rounds++;
            if (myFinal > 0) {
                return m <= myFinal ? close(m) : decline();
            }
            if (m <= ask) {
                return close(m);
            }
            if (fin) {
                return m <= limit ? close(m) : decline();
            }
            if (m <= limit && m - ask <= SMALL_GAP * m) {
                return close(Math.min(m, Math.max(ask, roundDown((ask + m) / 2))));
            }
            if (m <= limit && rounds >= rounds()) {
                return close(m);
            }
            if (rounds >= rounds() || ask >= limit) {
                return stateFinal(Math.min(limit, Math.max(ask, roundDown(Math.min(m, limit)))));
            }
            long next = ask + Math.round(concede * (Math.min(m, limit) - ask));
            long step = roundDown(next) > ask ? roundDown(next) : roundUp(next); // a small concession must still move the bid
            ask = Math.min(limit, Math.max(ask, step));
            return Reply.of(Out.COUNTER, ask);
        }

        private Reply swap(Item theirs, boolean upgrade) {
            long his = 0;
            for (Item it : bundle) {
                his += Math.round(Math.max(1, v.value(it, asker.job())) * units(v, it));
            }
            double worth = v.value(theirs, botJob) * units(v, theirs) * (upgrade ? UPGRADE_BONUS : 1);
            double need = his * t.swapRatio;
            if (worth >= need) {
                return close(0);
            }
            ask = roundUp((long) Math.ceil(need - worth));
            floor = desperate ? roundUp(Math.round(ask * DESPERATE_FLOOR)) : roundUp(Math.max(1, Math.round(t.floor * ask)));
            open = ask;
            rounds = 0;
            done = false;
            return Reply.of(Out.COUNTER, ask);
        }

        private Reply gift(Item asked) {
            if (mem.scammer()) {
                return Reply.of(Out.DECLINE, 0);
            }
            long cap = mem.buddy() || mem.friend() ? t.giftBuddy : mem.party() ? t.giftParty : t.gift;
            Item pick = null;
            long pickWorth = -1;
            for (Item it : stock) {
                long w = v.value(it, botJob);
                if (v.valuable(it.getItemId()) || mem.gifted() + w > cap) {
                    continue;
                }
                if (asked != null ? it.getItemId() == asked.getItemId() : w > pickWorth) {
                    pick = it;
                    pickWorth = w;
                    if (asked != null) {
                        break;
                    }
                }
            }
            if (pick == null) {
                return Reply.of(Out.DECLINE, 0);
            }
            mem = mem.gift(pickWorth);
            return new Reply(Out.GIFT, 0, List.of(new Priced(new Item(pick.getItemId(), (short) 0, (short) 1), 0)));
        }

        private Reply offers() {
            List<Item> fit = new ArrayList<>();
            for (Item it : keep) {
                if (fits(it.getItemId())) {
                    fit.add(it);
                }
            }
            fit.sort(Comparator.comparingLong((Item it) -> v.value(it, asker.job())).reversed());
            List<Priced> out = new ArrayList<>();
            for (Item it : fit.subList(0, Math.min(MAX_OFFERS, fit.size()))) {
                out.add(new Priced(it, ask(t, v, mem, it, asker.job())));
            }
            return new Reply(Out.OFFER_LIST, 0, out);
        }

        boolean fits(int id) {
            if (!BotItems.exists(id)) {
                return false;
            }
            if (id / 10000 == 204) {
                if (asker.worn() != null && !asker.worn().isEmpty()) {
                    return asker.worn().stream().anyMatch(w -> ScrollHandler.canScroll(id, w));
                }
                return classWeapons(asker.job()).stream().anyMatch(w -> ScrollHandler.canScroll(id, w * 10000));
            }
            int rj = v.reqJob(id);
            int bit = server.bot.JobFamily.reqBit(asker.job());
            if (constants.inventory.ItemConstants.isDragonItem(id) && !constants.game.GameConstants.isEvan(asker.job())) {
                return false;
            }
            return (rj == 0 || (rj & bit) != 0) && v.reqLevel(id) <= asker.level();
        }
    }

    static List<Integer> classWeapons(int job) {
        List<Integer> out = new ArrayList<>();
        int bit = server.bot.JobFamily.reqBit(job);
        if (bit != 0) {
            for (BotBuild.Gear g : BotBuild.GEAR.values()) {
                if (g.reqJob() == bit) {
                    for (int w : g.weapons()) {
                        out.add(w);
                    }
                }
            }
        }
        return out;
    }
}
