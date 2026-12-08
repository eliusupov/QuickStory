package server.bot;

import client.inventory.Item;
import constants.inventory.ItemConstants;
import net.server.channel.handlers.ScrollHandler;
import server.ItemInformationProvider;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Trade and haggling: a state machine holding every limit; the LLM only reads the player's text into one move and words the reply. */
final class BotTrade {
    /** Per-bot trading trait, separate from the play type. All fields are behaviour, not game data. */
    enum Trader {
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
    static final double REGULAR_STEP = 0.03;    // discount per past deal, capped by the trader's regMax
    static final double LOWBALL_STEP = 0.5;     // an offer below floor moves his ask this share of a normal concession
    static final double UPGRADE_BONUS = 1.25;   // their item counts more in a swap when it upgrades his gear
    static final int MAX_OFFERS = 5;            // items listed for "got anything for me?"
    static final long OPEN_MIN = 200_000;       // spare valuables total before he opens a Free Market shop

    enum In { ASK_PRICE, OFFER, COUNTER, ACCEPT, REJECT, ADD_ITEM, SWAP, ASK_GIFT, WANT_OFFERS, CANCEL, CHAT }

    enum Out { QUOTE, COUNTER, ACCEPT, DECLINE, OFFER_LIST, GIFT, SMALLTALK }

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

    record Priced(Item item, long price) {
    }

    record Reply(Out kind, long price, List<Priced> items) {
        static Reply of(Out kind, long price) {
            return new Reply(kind, price, List.of());
        }
    }

    /** What he remembers of one player; the caller stores it. */
    record Memory(int deals, long mesos, long lastPrice, long gifted, boolean buddy, boolean party) {
        static final Memory NONE = new Memory(0, 0, 0, 0, false, false);

        Memory deal(long price) {
            return new Memory(deals + 1, mesos + price, price, gifted, buddy, party);
        }

        Memory gift(long worth) {
            return new Memory(deals, mesos, lastPrice, gifted + worth, buddy, party);
        }
    }

    record Asker(int job, int level, List<Integer> worn) {
    }

    /** Item data the engine needs; tests inject their own. */
    interface Values {
        int shopPrice(int id);

        long value(Item item, int job);

        boolean valuable(int id);

        int reqJob(int id);

        int reqLevel(int id);
    }

    static final Values REAL = new Values() {
        public int shopPrice(int id) {
            return BotValue.shopPrice(id);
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
    };

    private BotTrade() {
    }

    static Trader trader(long seed) {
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

    record Band(long floor, long ceil) {
    }

    /** Per-stack floor and ceiling. A shop-sold item stays strictly under its shop price, whatever the value says. */
    static Band band(Trader t, Values v, Item it, int job) {
        long unit = Math.max(1, v.value(it, job));
        long shop = v.shopPrice(it.getItemId());
        long ceil = shop > 0 ? Math.min(Math.round(t.shopCap * shop), shop - 1) : Math.round(unit * t.ceil);
        ceil = Math.max(1, ceil);
        long floor = Math.min(Math.max(1, Math.round(t.floor * unit)), ceil);
        long q = Math.max(1, it.getQuantity());
        return new Band(floor * q, ceil * q);
    }

    static double regularDiscount(Trader t, Memory m) {
        return Math.min(t.regMax, m.deals() * REGULAR_STEP);
    }

    static long ask(Trader t, Values v, Memory m, Item it, int job) {
        Band b = band(t, v, it, job);
        return Math.max(roundUp(b.floor()), roundDown(Math.round(b.ceil() * (1 - regularDiscount(t, m)))));
    }

    static boolean shouldOpenShop(long spareValue, Trader t) {
        return spareValue >= OPEN_MIN;
    }

    /** Free Market shop: each kept item priced inside the type's band, shop-sold ones under the shop price, nothing under the floor. */
    static List<Priced> shopList(List<Item> keep, Trader t, Values v, int job, Random rng) {
        List<Priced> out = new ArrayList<>();
        for (Item it : keep) {
            Band b = band(t, v, it, job);
            long shop = v.shopPrice(it.getItemId());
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

    /** One conversation with one player. */
    static final class Talk {
        final Trader t;
        final Values v;
        final int botJob;
        final Asker asker;
        final List<Item> keep, stock;
        final List<Item> bundle = new ArrayList<>();
        Memory mem;
        long ask, floor;
        int rounds;
        boolean done, desperate;

        Talk(Trader t, Values v, Memory mem, int botJob, Asker asker, List<Item> keep, List<Item> stock) {
            this.t = t;
            this.v = v;
            this.mem = mem;
            this.botJob = botJob;
            this.asker = asker;
            this.keep = keep;
            this.stock = stock;
        }

        Reply move(Move m) {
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
                    return bundle.isEmpty() || done ? Reply.of(Out.SMALLTALK, 0) : offer(m.mesos());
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
            mem = new Memory(mem.deals(), mem.mesos() + worth, mem.lastPrice(), mem.gifted(), mem.buddy(), mem.party());
            return Reply.of(Out.ACCEPT, 0);
        }

        private void reprice() {
            long askSum = 0, floorSum = 0;
            for (Item it : bundle) {
                askSum += ask(t, v, mem, it, asker.job());
                floorSum += band(t, v, it, asker.job()).floor();
            }
            floor = roundUp(floorSum);
            ask = bundle.size() > 1 ? Math.max(floor, roundDown(Math.round(askSum * (1 - BUNDLE_DISCOUNT)))) : Math.max(floor, roundDown(askSum));
            if (desperate) {
                floor = Math.min(floor, roundUp(Math.round(ask * DESPERATE_FLOOR)));
            }
            rounds = 0;
            done = false;
        }

        private Reply close(long price) {
            mem = mem.deal(price);
            done = true;
            return Reply.of(Out.ACCEPT, price);
        }

        private Reply offer(long m) {
            rounds++;
            if (m >= ask) {
                return close(ask);
            }
            if (m >= floor && rounds >= t.maxRounds) {
                return close(m);
            }
            if (m < floor && rounds >= t.maxRounds) {
                done = true;
                return Reply.of(Out.DECLINE, 0);
            }
            double share = t.concede * (m >= floor ? 1 : LOWBALL_STEP);
            long next = ask - Math.round(share * (ask - (m >= floor ? m : floor)));
            next = Math.max(next, Math.max(floor, m + 1));
            ask = Math.min(ask, roundUp(next));
            return Reply.of(Out.COUNTER, ask);
        }

        private Reply swap(Item theirs, boolean upgrade) {
            long his = 0;
            for (Item it : bundle) {
                his += Math.max(1, v.value(it, asker.job())) * Math.max(1, it.getQuantity());
            }
            double worth = v.value(theirs, botJob) * Math.max(1, theirs.getQuantity()) * (upgrade ? UPGRADE_BONUS : 1);
            double need = his * t.swapRatio;
            if (worth >= need) {
                return close(0);
            }
            ask = roundUp((long) Math.ceil(need - worth));
            floor = desperate ? roundUp(Math.round(ask * DESPERATE_FLOOR)) : roundUp(Math.max(1, Math.round(t.floor * ask)));
            rounds = 0;
            done = false;
            return Reply.of(Out.COUNTER, ask);
        }

        private Reply gift(Item asked) {
            long cap = mem.buddy() ? t.giftBuddy : mem.party() ? t.giftParty : t.gift;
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
            if (id / 10000 == 204) {
                if (asker.worn() != null && !asker.worn().isEmpty()) {
                    return asker.worn().stream().anyMatch(w -> ScrollHandler.canScroll(id, w));
                }
                return classWeapons(asker.job()).stream().anyMatch(w -> ScrollHandler.canScroll(id, w * 10000));
            }
            int rj = v.reqJob(id);
            int bit = asker.job() >= 100 ? 1 << (asker.job() / 100 - 1) : 0;
            return (rj == 0 || (rj & bit) != 0) && v.reqLevel(id) <= asker.level();
        }
    }

    static List<Integer> classWeapons(int job) {
        List<Integer> out = new ArrayList<>();
        if (job >= 100) {
            for (BotBuild.Gear g : BotBuild.GEAR.values()) {
                if (g.reqJob() == 1 << (job / 100 - 1)) {
                    for (int w : g.weapons()) {
                        out.add(w);
                    }
                }
            }
        }
        return out;
    }

    // ---- LLM: text -> one move, reply wording. The numbers always come from code. ----

    private static final Pattern MESOS = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(k|m)?(?![a-z])", Pattern.CASE_INSENSITIVE);

    /** First amount in the text ("50k", "1.5m", "50,000"), -1 if none. */
    static long mesosIn(String text) {
        Matcher m = MESOS.matcher(text.replace(",", ""));
        if (!m.find()) {
            return -1;
        }
        double n = Double.parseDouble(m.group(1));
        String s = m.group(2);
        return Math.round(n * (s == null ? 1 : s.equalsIgnoreCase("k") ? 1_000 : 1_000_000));
    }

    /** Keyword reading, used when the model's answer is not a valid move. */
    static In readKeywords(String text) {
        String s = text.toLowerCase();
        boolean num = mesosIn(s) >= 0;
        if (s.matches("(?s).*\\b(cancel|never ?mind|bye|forget it)\\b.*")) {
            return In.CANCEL;
        }
        if (s.matches("(?s).*\\b(got anything|anything for me|what do you (have|sell)|selling)\\b.*")) {
            return In.WANT_OFFERS;
        }
        if (s.matches("(?s).*\\b(swap|exchange|trade you|trade for)\\b.*")) {
            return In.SWAP;
        }
        if (s.matches("(?s).*\\b(free|gift|spare|donat\\w*|can i have|please give)\\b.*") && !num) {
            return In.ASK_GIFT;
        }
        if (s.matches("(?s).*\\b(also|and the|add)\\b.*") && !num) {
            return In.ADD_ITEM;
        }
        if (num && s.matches("(?s).*\\b(offer|give|pay|how about|for|final|last)\\b.*|\\s*[\\d.,]+\\s*[km]?\\s*\\??")) {
            return s.contains("?") || s.contains("how about") ? In.COUNTER : In.OFFER;
        }
        if (s.matches("(?s).*\\b(deal|ok|okay|fine|accept|yes|yep|sure|done)\\b.*")) {
            return In.ACCEPT;
        }
        if (s.matches("(?s).*\\b(no|nah|nope|too much|too expensive|pass)\\b.*")) {
            return In.REJECT;
        }
        if (s.matches("(?s).*\\b(price|how much|cost|worth)\\b.*")) {
            return In.ASK_PRICE;
        }
        return In.CHAT;
    }

    static In readLlm(String text) throws Exception {
        String system = "You read one chat message from a player in a Maple Story trade with another player and output exactly one move name, nothing else. Moves: "
                + "ASK_PRICE (asks the price), OFFER (offers an amount of mesos), COUNTER (answers your price with a different amount), ACCEPT (agrees to your price), REJECT (refuses, no amount), "
                + "ADD_ITEM (wants another item added), SWAP (offers their item for yours), ASK_GIFT (asks politely for a free item), WANT_OFFERS (asks what you have for them), CANCEL (leaves the deal), CHAT (anything else).";
        for (int i = 0; i < 2; i++) {
            In in = parseMove(BotBrainLlm.ask(system, text));
            if (in != null) {
                return in;
            }
        }
        return null;
    }

    static In parseMove(String content) {
        String s = content.replaceAll("(?s)<think>.*?</think>", "").toUpperCase();
        Matcher m = Pattern.compile("[A-Z_]+").matcher(s);
        while (m.find()) {
            for (In in : In.values()) {
                if (in.name().equals(m.group())) {
                    return in;
                }
            }
        }
        return null;
    }

    /** The player's text as one move; the amount is always read from the text, never from the model. Attach item context with a new Move afterwards. */
    static Move read(String text) {
        In in = null;
        try {
            in = readLlm(text);
        } catch (Exception e) {
            // model down: keywords
        }
        if (in == null) {
            in = readKeywords(text);
        }
        long mesos = mesosIn(text);
        if ((in == In.OFFER || in == In.COUNTER) && mesos < 0) {
            in = In.CHAT;
        }
        return new Move(in, Math.max(mesos, 0), null, false);
    }

    /** The bot's reply as chat text. The model words it from the move and numbers; any number it changes sends us to the plain template. */
    static String say(Reply r, Trader t, String playerText) {
        String plain = template(r);
        if (r.kind() == Out.SMALLTALK) {
            plain = null;
        }
        try {
            String system = "You are a Maple Story player with a " + t.name().toLowerCase() + " trading style, chatting casually in one short line (max 12 words), no emoji. "
                    + "State your move exactly as given and use ONLY the numbers given, which are already round; never round differently or invent a price. Never mention being an AI or bot. Output only the line.";
            String user = "Player said: " + playerText + "\nYour move: " + (plain != null ? plain : "just chat back, no prices");
            String out = BotBrainLlm.ask(system, user).replaceAll("(?s)<think>.*?</think>", "").trim();
            if (!out.isEmpty() && numbersOk(out, r)) {
                return out;
            }
        } catch (Exception e) {
            // model down: template
        }
        return plain != null ? plain : "hm ok";
    }

    private static boolean numbersOk(String out, Reply r) {
        List<String> allowed = new ArrayList<>();
        allowed.add(String.valueOf(r.price()));
        for (Priced p : r.items()) {
            allowed.add(String.valueOf(p.price()));
            allowed.add(String.valueOf(p.item().getItemId()));
        }
        Matcher m = Pattern.compile("\\d[\\d,]*").matcher(out);
        boolean any = false;
        while (m.find()) {
            any = true;
            if (!allowed.contains(m.group().replace(",", ""))) {
                return false;
            }
        }
        return any || (r.price() <= 0 && r.items().isEmpty());
    }

    static String template(Reply r) {
        return switch (r.kind()) {
            case QUOTE -> String.format("%,d mesos for it", r.price());
            case COUNTER -> String.format("how about %,d mesos", r.price());
            case ACCEPT -> r.price() > 0 ? String.format("deal, %,d mesos", r.price()) : "deal";
            case DECLINE -> "sorry, no deal";
            case OFFER_LIST -> r.items().isEmpty() ? "nothing for you right now" : "I have: " + String.join(", ", r.items().stream().map(p -> name(p.item().getItemId()) + " " + String.format("%,d", p.price())).toList());
            case GIFT -> "sure, here, take it";
            case SMALLTALK -> "hm ok";
        };
    }

    private static String name(int id) {
        try {
            return ItemInformationProvider.getInstance().getName(id);
        } catch (Exception e) {
            return String.valueOf(id);
        }
    }
}
