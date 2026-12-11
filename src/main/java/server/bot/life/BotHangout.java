package server.bot.life;

import client.Character;
import server.ItemInformationProvider;
import server.bot.BotActs;
import server.bot.BotClock;
import server.bot.party.BotKpq;
import server.bot.shop.BotItems;
import server.bot.shop.BotMarket;
import server.bot.shop.BotOrders;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import server.bot.shop.BotOrders.Target;
import server.bot.shop.BotTradeParse;
import server.bot.brain.BotSocial;
import server.bot.move.BotNav;

import java.awt.Point;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/** Town hangouts: 2-6 bots sit side by side at a social spot of the map (beside the NPCs players gather at), chatting and emoting now and then. */
public final class BotHangout {
    /** A place to sit: the platform and the seats along it, nearest the NPC first. */
    record Site(int plat, List<Point> slots) {
    }

    record Seat(int map, Point at, Group group, int slot) {
    }

    static final class Group {
        final Site site;
        final int cap;
        final Map<Integer, Integer> seated = new HashMap<>(); // charId -> slot

        Group(Site site, int cap) {
            this.site = site;
            this.cap = cap;
        }
    }

    // Behaviour constants, not game formulas:
    public static final int MIN_SIZE = 2, MAX_SIZE = 6, GAP_PX = 40; // a Relaxer is about this wide
    static final long CHAT_MIN_MS = 120_000, CHAT_MAX_MS = 360_000;
    static final long STAY_MIN_MS = 240_000, STAY_MAX_MS = 720_000;

    /** The NPCs (Npc.wz ids) the crowd gathers around, per map: Henesys town / Market / Park, Ellinia tree tops, Lith Harbor dock, Kerning subway entrance, FM entrance. */
    private static final Map<Integer, int[]> NPCS = Map.of(
            100000000, new int[]{1012108, 1012003},
            100000100, new int[]{1012002, 1012004},
            100000200, new int[]{1012005, 1012102},
            101000000, new int[]{1032002, 1032003, 1032005},
            104000000, new int[]{1002005, 9010000},
            103000000, new int[]{1052012, 9020000},
            910000000, new int[]{9030000});

    private static final String[] LINES = {
            "lf party", "lf party for ludi pq", "anyone want to pq?", "need 1 more for kerning pq", "just got my 3rd job!!", "gz on lvl up",
            "this hat looks so good on me", "what lvl are u", "lol", "omg", "brb", "back", "my pot supply is empty again",
            "got a maple weapon from the boss lol", "anybody know where to farm for ore", "fm is so crowded today", "who wants to chill here",
            "this chair is so comfy", "what gear u using", "i need a better glove", "my dex is too low :(", "scammers everywhere be careful",
            "haha jk", "can u gimme some mesos plz", "gl everyone"};

    private static final Map<Integer, List<Site>> SITES = new ConcurrentHashMap<>();
    private static final Map<Integer, List<Group>> GROUPS = new HashMap<>();
    private static final Map<Integer, Group> BY_BOT = new HashMap<>();

    private BotHangout() {
    }

    static final long ADVERT_MIN_MS = 180_000, ADVERT_MAX_MS = 480_000, SILENCE_MS = 900_000, MAP_GAP_MS = 20_000, ACTIVE_MS = 300_000;
    static final int MAP_BOTS = 3, PRICE_FORMS = 5;
    private static final String[][] PREFIX = {{"S>", "selling", "wts"}, {"B>", "buying", "wtb", "lf"}};
    private static final String[] TAIL = {"", "trade me", "come trade", "pm me"};

    /** One bot's habits: indexes into the parts tables (taken modulo their size). */
    record Style(int prefix, int item, int price, int tail) {
        static Style of(int botId) {
            Random r = new Random(botId * 0x9E3779B97F4A7C15L);
            return new Style(r.nextInt(12), r.nextInt(12), r.nextInt(PRICE_FORMS), r.nextInt(TAIL.length));
        }
    }

    /** What an advert says and the order it must parse back to. */
    record Ad(String text, boolean sell, int itemId, int qty, long price, boolean each) {
    }

    private static final class Rate {
        long nextAt, silentUntil;
        String last;
    }

    private static final Map<Integer, Rate> RATE = new HashMap<>();
    private static final Map<Integer, Map<Integer, Long>> ADS = new HashMap<>();
    private static final Map<Integer, Object[]> LAST = new ConcurrentHashMap<>();
    static final long AD_MS = 10 * 60_000L;
    private static final Map<Target, List<Integer>> FITTING = new ConcurrentHashMap<>();
    private static volatile List<String[]> slang;

    /** Also posts the order; null = nothing to say. */
    static String advert(Character bot, Random rng) {
        int map = bot.getMapId();
        long now = BotClock.now();
        if (!advertMap(map) || !due(bot.getId(), map, now, rng)) {
            return null;
        }
        List<Ad> ads = ads(bot, rng);
        Object[] prev = LAST.get(bot.getId());
        List<Ad> pool = ads.stream().filter(x -> prev == null || !x.text().equals(((Ad) prev[0]).text())).toList();
        pool = pool.isEmpty() ? ads : pool;
        Ad a = pool.isEmpty() ? null : pool.get(rng.nextInt(pool.size()));
        if (!speak(bot.getId(), map, a == null ? null : a.text(), now, rng)) {
            return null;
        }
        LAST.put(bot.getId(), new Object[]{a, now + AD_MS});
        return BotOrders.post(bot, a.text()).isEmpty() ? null : a.text();
    }

    /** What he is advertising now, {sell ? 1 : 0, item id}, or null: a player who opens a window with him gets that deal. */
    public static int[] advertised(Character bot, long now) {
        List<Ad> spam = BotSpam.advertising(bot, now);
        Object[] last = LAST.get(bot.getId());
        Ad a = !spam.isEmpty() ? spam.get(0) : last != null && now < (long) last[1] ? (Ad) last[0] : null;
        return a == null ? null : new int[]{a.sell() ? 1 : 0, a.itemId()};
    }

    /** What the bot really sells and wants, as adverts that parse back. */
    static List<Ad> ads(Character bot, Random rng) {
        BotMarket m = BotMarket.impl.get();
        Style st = Style.of(bot.getId());
        List<Ad> ads = new ArrayList<>();
        Set<Integer> sold = new HashSet<>();
        for (BotMarket.Offer o : m.sells(bot)) {
            ads.add(ad(st, true, o.item().getItemId(), o.qty(), o.ask()));
            sold.add(o.item().getItemId());
        }
        for (BotMarket.Want w : m.wants(bot)) {
            int id = w.target().ids().stream().anyMatch(sold::contains) ? 0 : pick(w.target(), rng);
            ads.add(id > 0 && !sold.contains(id) ? ad(st, false, id, w.qty(), w.open()) : null); // never asks for what he sells
        }
        ads.removeIf(a -> a == null);
        return ads;
    }

    private static boolean advertMap(int map) {
        return NPCS.containsKey(map) || map >= 910000000 && map <= 910000022 || map == BotKpq.kerning();
    }

    static int pick(Target t, Random rng) {
        if (!t.ids().isEmpty()) {
            return t.ids().stream().skip(rng.nextInt(t.ids().size())).findFirst().get();
        }
        List<Integer> ids = FITTING.computeIfAbsent(t, k -> ItemInformationProvider.getInstance().getAllItems().stream()
                .map(p -> p.getLeft()).filter(id -> id >= 1000000 && id / 1000000 != 5 && BotItems.exists(id) && t.fits(id)).toList());
        return ids.isEmpty() ? 0 : ids.get(rng.nextInt(ids.size()));
    }

    /** The bot's own style first; a line that does not parse back exactly falls back to the plain official form, else null. */
    static Ad ad(Style st, boolean sell, int itemId, int qty, long price) {
        Ad a = line(st, sell, itemId, qty, price);
        if (!parsesBack(a)) {
            a = line(new Style(st.prefix(), 0, 0, 0), sell, itemId, qty, price);
        }
        return parsesBack(a) ? a : null;
    }

    static boolean parsesBack(Ad a) {
        for (Order o : BotTradeParse.parse(a.text(), true)) {
            if (o.side() == (a.sell() ? Side.SELL : Side.BUY) && o.target().fits(a.itemId()) && o.price() == a.price() && o.each() == a.each()) {
                return true;
            }
        }
        return false;
    }

    /** prefix x item form x price form x tail; price forms: 0 total, 1 each, 2 offer, 3 pm offer, 4 none. */
    static Ad line(Style st, boolean sell, int itemId, int qty, long price) {
        String[] pre = PREFIX[sell ? 0 : 1];
        StringBuilder sb = new StringBuilder(pre[st.prefix() % pre.length]).append(' ').append(itemText(itemId, st.item()));
        int form = st.price() % PRICE_FORMS;
        long shown = 0;
        boolean each = false;
        if (qty > 1) {
            sb.append(" x").append(qty);
        }
        if (form == 1 && qty > 1 && money(price / qty) != null) {
            shown = round2(price / qty);
            each = true;
            sb.append(' ').append(money(price / qty)).append(" ea");
        } else if (form <= 1 && money(price) != null) {
            shown = round2(price);
            sb.append(' ').append(money(price));
        } else if (form == 3 || form <= 1) {
            sb.append(" pm offer");
        } else if (form == 2) {
            sb.append(" offer");
        }
        String tail = TAIL[st.tail() % TAIL.length];
        sb.append(tail.isEmpty() ? "" : " " + tail);
        return new Ad(sb.toString(), sell, itemId, qty, shown, each);
    }

    static String itemText(int itemId, int form) {
        String name = ItemInformationProvider.getInstance().getName(itemId);
        if (form % 2 == 1 && name != null) {
            String n = name.toLowerCase(Locale.ROOT);
            List<String> phrases = new ArrayList<>();
            for (String[] row : slang()) {
                if (row[1].startsWith("~") ? n.contains(row[1].substring(1)) : n.equals(row[1])) {
                    phrases.add(row[0]);
                }
            }
            if (!phrases.isEmpty()) {
                return phrases.get(form / 2 % phrases.size());
            }
        }
        return name;
    }

    /** trade-slang.tsv "name" rows as {phrase, lowercase WZ name}. */
    private static List<String[]> slang() {
        if (slang == null) {
            List<String[]> rows = new ArrayList<>();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(BotHangout.class.getResourceAsStream("/bot/trade-slang.tsv"), StandardCharsets.UTF_8))) {
                for (String l; (l = r.readLine()) != null; ) {
                    String[] f = l.split("\t");
                    if (f.length >= 3 && f[1].trim().equals("name") && !f[2].contains(";")) {
                        rows.add(new String[]{f[0].trim().toLowerCase(Locale.ROOT), f[2].trim().toLowerCase(Locale.ROOT)});
                    }
                }
            } catch (IOException e) {
                slang = List.of();
                return slang;
            }
            slang = rows;
        }
        return slang;
    }

    private static long gap(Random r, long lo, long hi) {
        return lo + (long) (r.nextDouble() * (hi - lo));
    }

    private static long round2(long p) {
        return new BigDecimal(p).round(new MathContext(2)).longValue();
    }

    /** "5m", "850k", "1.2m" (two significant digits); null under 1k, which chat does not read as a price. */
    static String money(long p) {
        long r = round2(p);
        if (r < 1000) {
            return null;
        }
        boolean m = r >= 1_000_000;
        return BigDecimal.valueOf(r).divide(BigDecimal.valueOf(m ? 1_000_000 : 1000)).stripTrailingZeros().toPlainString() + (m ? "m" : "k");
    }

    static synchronized boolean due(int bot, int map, long now, Random rng) {
        Rate r = RATE.computeIfAbsent(bot, k -> {
            Rate n = new Rate();
            n.nextAt = now + gap(rng, ADVERT_MIN_MS, ADVERT_MAX_MS);
            return n;
        });
        if (now < r.nextAt || now < r.silentUntil) {
            return false;
        }
        Map<Integer, Long> ads = ADS.getOrDefault(map, Map.of());
        int others = 0;
        for (Map.Entry<Integer, Long> e : ads.entrySet()) {
            if (now - e.getValue() < MAP_GAP_MS) {
                return false;
            }
            others += e.getKey() != bot && now - e.getValue() < ACTIVE_MS ? 1 : 0;
        }
        Long mine = ads.get(bot);
        return others < MAP_BOTS || mine != null && now - mine < ACTIVE_MS;
    }

    /** Spends the attempt; true when the line may be said (not a repeat of the last). */
    static synchronized boolean speak(int bot, int map, String line, long now, Random rng) {
        Rate r = RATE.get(bot);
        r.nextAt = now + gap(rng, ADVERT_MIN_MS, ADVERT_MAX_MS);
        if (line == null) {
            return false;
        }
        if (line.equals(r.last)) { // never the same line twice in a row
            r.silentUntil = now + SILENCE_MS;
            r.last = null;
            return false;
        }
        r.last = line;
        ADS.computeIfAbsent(map, k -> new HashMap<>()).put(bot, now);
        return true;
    }

    /** The sites of a map from its NPC spots; the seats lie on the NPC's platform only. */
    static List<Site> sites(int mapId, BotNav nav, List<BotTown.Spot> spots) {
        return SITES.computeIfAbsent(mapId, m -> {
            List<Site> out = new ArrayList<>();
            for (int npc : NPCS.getOrDefault(m, new int[0])) {
                for (BotTown.Spot s : spots) {
                    Point g = s.kind() == BotTown.Kind.NPC && s.seat() == npc ? nav.groundNear(s.x(), s.y(), 40) : null;
                    if (g == null) {
                        continue;
                    }
                    int plat = nav.platformAt(g);
                    List<Point> slots = new ArrayList<>();
                    for (int k = 0; k < MAX_SIZE; k++) {
                        int off = (k + 1) / 2 * GAP_PX * (k % 2 == 1 ? 1 : -1);
                        Point q = nav.groundNear(g.x + off, g.y, 40);
                        if (q != null && nav.platformAt(q) == plat) {
                            slots.add(q);
                        }
                    }
                    if (slots.size() >= MIN_SIZE) {
                        out.add(new Site(plat, List.copyOf(slots)));
                    }
                }
            }
            return List.copyOf(out);
        });
    }

    /** Takes a seat in an open hangout of the map (on a platform `reach` accepts), else starts one at a site nobody sits at; null when there is none. */
    static synchronized Seat join(int map, int charId, Random r, List<Site> sites, IntPredicate reach) {
        leave(charId);
        List<Group> groups = GROUPS.computeIfAbsent(map, m -> new ArrayList<>());
        Group g = groups.stream().filter(o -> o.seated.size() < o.cap && reach.test(o.site.plat())).findFirst().orElse(null);
        if (g == null) {
            List<Site> free = sites.stream().filter(s -> reach.test(s.plat()) && groups.stream().noneMatch(o -> o.site == s)).toList();
            if (free.isEmpty()) {
                return null;
            }
            Site s = free.get(r.nextInt(free.size()));
            g = new Group(s, MIN_SIZE + r.nextInt(s.slots().size() - MIN_SIZE + 1));
            groups.add(g);
        }
        int slot = 0;
        while (g.seated.containsValue(slot)) {
            slot++;
        }
        g.seated.put(charId, slot);
        BY_BOT.put(charId, g);
        return new Seat(map, g.site.slots().get(slot), g, slot);
    }

    /** Frees his seat; an empty hangout is gone. */
    static synchronized void leave(int charId) {
        Group g = BY_BOT.remove(charId);
        if (g != null) {
            g.seated.remove(charId);
            if (g.seated.isEmpty()) {
                GROUPS.values().forEach(l -> l.remove(g));
            }
        }
    }

    static long stay(Random r) {
        return STAY_MIN_MS + (long) (r.nextDouble() * (STAY_MAX_MS - STAY_MIN_MS));
    }

    /** When one seated bot next speaks; the caller asks once a tick. */
    static final class Talk {
        private long chatAt;

        Talk(long now, Random r) {
            chatAt = now + gap(r, 0, CHAT_MAX_MS);
        }

        String chat(long now, Random r) {
            if (now < chatAt) {
                return null;
            }
            chatAt = now + gap(r, CHAT_MIN_MS, CHAT_MAX_MS);
            int i = r.nextInt(LINES.length + 2);
            return i < LINES.length ? LINES[i] : BotSocial.text(i == LINES.length ? BotSocial.Intent.GREET : BotSocial.Intent.ASK_PARTY, r);
        }

        private static long gap(Random r, long lo, long hi) {
            return lo + (long) (r.nextDouble() * (hi - lo));
        }
    }
}
