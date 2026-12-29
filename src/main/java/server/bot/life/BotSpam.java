package server.bot.life;

import client.Character;
import constants.game.GameConstants;
import constants.id.MapId;
import server.bot.move.BotNav;
import server.bot.shop.BotOrders;
import server.maps.MapleMap;

import java.awt.Point;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

/** Free Market standers who spam the map chat the classic way (bursts, then a pause: BotBurst), from what they really sell and want; each keeps one style for the visit. */
public final class BotSpam {
    enum Style { REPEAT, ALTERNATE, CAPS, PRICE_CHECK, BURST }

    /** hold = he stands still while spamming; say = a line for the map chat now; to = he first steps to this x (a free slot). */
    record Out(boolean hold, String say, Integer to) {
        static final Out NONE = new Out(false, null, null);
    }

    static final int SPAM_PCT = 40, MAX_CHARS = 70;
    static final long MAP_GAP_MS = 600, SPELL_MIN_MS = 120_000, SPELL_SPAN_MS = 180_000, GONE_MS = 60_000, ADS_MS = 60_000;
    /** A human posts an ad every 1-3 minutes; a spell lasts at most SPELL_MIN_MS + SPELL_SPAN_MS, so it ends after MAX_ADS ads. */
    public static final long AD_MIN_MS = 60_000, AD_MAX_MS = 180_000;
    public static final int MAX_ADS = (int) ((SPELL_MIN_MS + SPELL_SPAN_MS) / AD_MIN_MS);
    private static final String[] SELL = {"S>", "S>", "s>", "WTS"}, BUY = {"B>", "B>", "b>", "WTB"};
    private static final String[] TAIL = {"", "", "trade me", "come trade", "trade me pls", "@ROOM", "@ROOM", "obo", "c/o", "pm me", "cheap!!"};
    private static final String[] FACE = {":)", "^^", "xD", ":D", ";)", ":P"};
    private static final String[] WRAP = {"~~~ %s ~~~", "@@@ %s @@@", "*** %s ***", "<<< %s >>>", "!!! %s !!!"};
    private static final String[] HYPE = {"<<< TRADE ME >>>", "~~~ TRADE ME FOR DEALS ~~~", "SELLING CHEAP SCROLLS!!!", "$$$ CHEAP CHEAP CHEAP $$$", "@@@ BUYING EVERYTHING @@@"};
    private static final String[] CALL = {"trade me", "trade me pls", "come trade for deals", "trade me :)"};

    private static final Map<Integer, Spammer> SPAMMERS = new ConcurrentHashMap<>();
    private static final Map<Long, Long> MAP_NEXT = new HashMap<>();

    private BotSpam() {
    }

    /** The one entry point, called every town tick of a bot standing in the Free Market. */
    static Out tick(Character c, long now, Random rng) {
        int map = c.getMapId();
        if (map != MapId.FM_ENTRANCE && !GameConstants.isFreeMarketRoom(map) || c.getPlayerShop() != null) {
            return Out.NONE;
        }
        Spammer s = SPAMMERS.get(c.getId());
        if (s == null || now - s.seen > GONE_MS) {
            s = new Spammer(rng.nextInt(100) < SPAM_PCT, Style.values()[rng.nextInt(Style.values().length)], now, rng);
            SPAMMERS.put(c.getId(), s);
        }
        s.seen = now;
        s.where = map == MapId.FM_ENTRANCE ? null : "@ room " + (map - MapId.FM_ENTRANCE) + " ch" + c.getClient().getChannel();
        if (!s.on || now >= s.endAt) {
            return Out.NONE;
        }
        if (now >= s.adsAt) {
            s.setAds(BotHangout.ads(c, rng), now + ADS_MS);
        }
        if (s.ads.isEmpty()) {
            return Out.NONE;
        }
        if (!s.due(now) || !s.place.ready(c, now) || !allow((long) c.getClient().getChannel() << 32 | map, now)) {
            return new Out(true, null, s.place.to);
        }
        String say = s.say(now, rng);
        if (say != null) {
            BotOrders.post(c, say);
        }
        s.place.spoke(c, say, now);
        return new Out(true, say, null);
    }

    /** The ads of a bot spamming now (empty = not). */
    static List<BotHangout.Ad> advertising(Character c, long now) {
        Spammer s = SPAMMERS.get(c.getId());
        return s != null && s.on && now < s.endAt && now - s.seen <= GONE_MS ? s.ads : List.of();
    }

    /** At most one line per MAP_GAP_MS in a map. */
    static boolean allow(long mapKey, long now) {
        return allow(mapKey, now, MAP_GAP_MS);
    }

    public static synchronized boolean allow(long mapKey, long now, long gapMs) {
        if (now < MAP_NEXT.getOrDefault(mapKey, 0L)) {
            return false;
        }
        MAP_NEXT.put(mapKey, now + gapMs);
        return true;
    }

    // ---- chat balloon slots: a talker takes about his text's width over his head, so two talkers stand apart ----

    static final int CHAR_PX = 6, MAX_BALLOON_PX = 200, OVERLAP_OK_PX = 24, STEP_PX = 24, MAX_STEPS = 8, SAME_PLAT_Y = 30, ARRIVE_PX = 8;
    static final long BALLOON_MS = 10_000, WALK_MS = 6000;

    record Balloon(int x, int y, int w) {
    }

    private record Talk(Character who, int w, long until) {
    }

    private static final Map<Integer, Talk> TALKS = new ConcurrentHashMap<>();

    static int width(String text) {
        return Math.min(MAX_BALLOON_PX, text.length() * CHAR_PX);
    }

    /** `c` just spoke `text` on the map (a bot here, a real player from BotHooks.onChat). */
    public static void said(Character c, String text, long now) {
        TALKS.put(c.getId(), new Talk(c, width(text), now + BALLOON_MS));
    }

    /** Where `c`, about to speak a balloon `width` wide, should stand to be read: null when his spot is clear, else a free x a few steps along his platform. */
    static Integer slot(Character c, int width, long now) {
        TALKS.values().removeIf(t -> t.until() < now);
        MapleMap map = c.getMap();
        List<Balloon> others = new ArrayList<>();
        for (Talk t : TALKS.values()) {
            if (t.who() != c && t.who().getMap() == map) {
                others.add(new Balloon(t.who().getPosition().x, t.who().getPosition().y, t.w()));
            }
        }
        BotNav nav = BotNav.of(map);
        Point at = c.getPosition();
        int plat = nav == null ? -1 : nav.platformAt(at);
        return pick(at.x, at.y, width, others, x -> plat >= 0 && nav.groundNear(x, at.y, 10) != null && nav.platformAt(new Point(x, at.y)) == plat && nav.standable(plat, x));
    }

    static Integer pick(int x, int y, int width, List<Balloon> others, IntPredicate ground) {
        Balloon first = null;
        for (Balloon o : others) {
            if (clash(x, y, width, o)) {
                first = first == null ? o : first;
            }
        }
        if (first == null) {
            return null;
        }
        int away = x >= first.x() ? 1 : -1;
        for (int k = 1; k <= MAX_STEPS; k++) {
            for (int dir : new int[]{away, -away}) {
                int to = x + dir * k * STEP_PX;
                if (ground.test(to) && others.stream().noneMatch(o -> clash(to, y, width, o))) {
                    return to;
                }
            }
        }
        return null;
    }

    private static boolean clash(int x, int y, int width, Balloon o) {
        return Math.abs(y - o.y()) <= SAME_PLAT_Y && Math.abs(x - o.x()) < (width + o.w()) / 2 - OVERLAP_OK_PX;
    }

    /** One spammer's walk to a free slot before each line. */
    static final class Place {
        Integer to;
        private boolean placed;
        private int width = MAX_BALLOON_PX * 3 / 4;
        private long since, spokeAt;

        /** True when he may speak now; false while he walks to `to` (the caller moves him there). */
        boolean ready(Character c, long now) {
            if (placed && to == null && spokeAt >= since && now - spokeAt >= BotBurst.PAUSE_MIN_MS) { // a new burst: one look for a clear spot, then he stands through it (also while his line waits its turn)
                placed = false;
            }
            if (to != null) {
                if (Math.abs(c.getPosition().x - to) > ARRIVE_PX && now - since < WALK_MS) {
                    return false;
                }
                to = null;
                return true;
            }
            if (!placed) {
                placed = true;
                since = now;
                to = slot(c, width, now);
                return to == null;
            }
            return true;
        }

        void spoke(Character c, String say, long now) {
            spokeAt = now;
            if (say != null) {
                width = width(say);
                said(c, say, now);
            }
        }
    }

    static final class Spammer {
        final boolean on;
        final Style style;
        final long endAt;
        long seen, nextAt, adsAt;
        final Place place = new Place();
        List<BotHangout.Ad> ads = List.of();
        String where;
        private String fixed;
        private int step;
        private String last;

        Spammer(boolean on, Style style, long now, Random rng) {
            this.on = on;
            this.style = style;
            this.seen = now;
            this.endAt = now + SPELL_MIN_MS + (long) (rng.nextDouble() * SPELL_SPAN_MS);
            this.nextAt = now + (long) (rng.nextDouble() * 4000);
        }

        void setAds(List<BotHangout.Ad> ads, long until) {
            this.ads = ads;
            this.adsAt = until;
            this.fixed = null;
        }

        boolean due(long now) {
            return now >= nextAt;
        }

        /** The next line (null = skip); schedules the one after. Needs ads. Never the line he said last. */
        String say(long now, Random rng) {
            nextAt = now + AD_MIN_MS + (long) (rng.nextDouble() * (AD_MAX_MS - AD_MIN_MS));
            String say = null;
            for (int k = 0; k < 3 && (say == null || say.equalsIgnoreCase(last)); k++) {
                fixed = null;
                say = line(rng);
            }
            say = say != null && say.length() <= MAX_CHARS && !say.equalsIgnoreCase(last) ? say : null;
            last = say != null ? say : last;
            return say;
        }

        private String line(Random rng) {
            String say;
            switch (style) {
                case REPEAT -> {
                    say = fixed(rng);
                }
                case ALTERNATE -> {
                    say = switch (step++ % 3) {
                        case 0 -> trade(ads, true, 1, rng, where);
                        case 1 -> trade(ads, false, 1, rng, where);
                        default -> CALL[rng.nextInt(CALL.length)];
                    };
                }
                case CAPS -> {
                    say = caps(rng);
                }
                case PRICE_CHECK -> {
                    say = priceCheck(rng);
                }
                default -> {
                    say = fixed(rng);
                }
            }
            return say;
        }

        private String fixed(Random rng) {
            if (fixed == null) {
                fixed = trade(ads, rng.nextBoolean(), 2, rng, where);
            }
            return fixed;
        }

        private String caps(Random rng) {
            if (rng.nextInt(5) == 0) {
                return HYPE[rng.nextInt(HYPE.length)];
            }
            String t = trade(ads, rng.nextBoolean(), 1, rng, where);
            return t == null ? null : String.format(WRAP[rng.nextInt(WRAP.length)], t.toUpperCase(Locale.ROOT));
        }

        private String priceCheck(Random rng) {
            List<BotHangout.Ad> wanted = ads.stream().filter(x -> !x.sell()).toList(); // he asks about what he wants, never what he sells
            if (wanted.isEmpty()) {
                return ads.get(rng.nextInt(ads.size())).text();
            }
            BotHangout.Ad a = wanted.get(rng.nextInt(wanted.size()));
            String name = BotHangout.itemText(a.itemId(), rng.nextInt(2));
            switch (name == null ? 3 : rng.nextInt(3)) {
                case 0:
                    String w = "W> " + name + (a.price() > 0 ? ", paying " + price(a) : "");
                    return ok(w, List.of(a)) ? w : a.text();
                case 1, 2:
                    return "anyone selling " + name + "?"; // owner: no "PC x?" price-check lines
                default:
                    return a.text();
            }
        }
    }

    private static String price(BotHangout.Ad a) {
        return BotHangout.money(a.price()) + (a.each() ? " ea" : "");
    }

    /** "S> Ilbi 4m, Steely 1.2m, pm me": up to n real ads of one side (the other if none); never worse than one plain advert. */
    static String trade(List<BotHangout.Ad> ads, boolean sell, int n, Random rng) {
        return trade(ads, sell, n, rng, null);
    }

    /** where = "@ room 3 ch1": a stander says where he is, since he is right there. */
    static String trade(List<BotHangout.Ad> ads, boolean sell, int n, Random rng, String where) {
        if (ads.isEmpty()) {
            return null;
        }
        List<BotHangout.Ad> pool = new ArrayList<>();
        for (BotHangout.Ad a : ads) {
            if (a.sell() == sell) {
                pool.add(a);
            }
        }
        if (pool.isEmpty()) {
            sell = !sell;
            pool.addAll(ads);
        }
        Collections.shuffle(pool, rng);
        for (int k = Math.min(n, pool.size()); k >= 1; k--) {
            List<BotHangout.Ad> use = pool.subList(0, k);
            StringBuilder sb = new StringBuilder(pick(sell ? SELL : BUY, rng));
            String sep = " ";
            for (BotHangout.Ad a : use) {
                sb.append(sep).append(BotHangout.itemText(a.itemId(), rng.nextInt(2)));
                sb.append(a.qty() > 1 ? " x" + a.qty() : "");
                sb.append(a.price() > 0 ? " " + price(a) : "");
                sep = ", ";
            }
            String tail = pick(TAIL, rng);
            tail = tail.equals("@ROOM") ? where == null ? "trade me" : where : tail;
            sb.append(tail.isEmpty() ? "" : ", " + tail);
            sb.append(rng.nextInt(4) == 0 ? " " + pick(FACE, rng) : "");
            if (sb.length() <= MAX_CHARS && ok(sb.toString(), use)) {
                return sb.toString();
            }
        }
        return pool.get(0).text();
    }

    private static String pick(String[] a, Random rng) {
        return a[rng.nextInt(a.length)];
    }

    /** The parser reads the line back as these ads' orders. */
    static boolean ok(String text, List<BotHangout.Ad> ads) {
        for (BotHangout.Ad a : ads) {
            if (!BotHangout.parsesBack(new BotHangout.Ad(text, a.sell(), a.itemId(), a.qty(), a.price(), a.each()))) {
                return false;
            }
        }
        return true;
    }
}
