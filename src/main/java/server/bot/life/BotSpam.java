package server.bot.life;

import client.Character;
import constants.game.GameConstants;
import constants.id.MapId;
import server.bot.shop.BotOrders;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

/** Free Market standers who spam the map chat the classic way, from what they really sell and want; each keeps one style for the visit. */
final class BotSpam {
    enum Style { REPEAT, ALTERNATE, CAPS, PRICE_CHECK, BURST }

    /** hold = he stands still while spamming; say = a line for the map chat now. */
    record Out(boolean hold, String say) {
        static final Out NONE = new Out(false, null);
    }

    static final int SPAM_PCT = 40, MAX_CHARS = 70;
    static final long MAP_GAP_MS = 600, SPELL_MIN_MS = 120_000, SPELL_SPAN_MS = 180_000, GONE_MS = 60_000, ADS_MS = 60_000;
    private static final String[] SELL = {"S>", "S>", "s>", "WTS"}, BUY = {"B>", "B>", "b>", "WTB"};
    private static final String[] TAIL = {"", "", "pm me", "pm me plz", "pm", "obo", "c/o", "pls pm", "cheap!!", "chaep, pm me"};
    private static final String[] FACE = {":)", "^^", "xD", ":D", ";)", ":P"};
    private static final String[] WRAP = {"~~~ %s ~~~", "@@@ %s @@@", "*** %s ***", "<<< %s >>>", "!!! %s !!!"};
    private static final String[] HYPE = {"<<< TRADE ME >>>", "~~~ PM ME FOR DEALS ~~~", "SELLING CHEAP SCROLLS!!!", "$$$ CHEAP CHEAP CHEAP $$$", "@@@ BUYING EVERYTHING @@@"};
    private static final String[] CALL = {"pm/trade me", "trade me pls", "pm me for deals", "pm me :)"};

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
        if (!s.on || now >= s.endAt) {
            return Out.NONE;
        }
        if (now >= s.adsAt) {
            s.setAds(BotHangout.ads(c, rng), now + ADS_MS);
        }
        if (s.ads.isEmpty()) {
            return Out.NONE;
        }
        if (!s.due(now) || !allow((long) c.getClient().getChannel() << 32 | map, now)) {
            return new Out(true, null);
        }
        String say = s.say(now, rng);
        if (say != null) {
            BotOrders.post(c, say);
        }
        return new Out(true, say);
    }

    /** At most one line per MAP_GAP_MS in a map. */
    static synchronized boolean allow(long mapKey, long now) {
        if (now < MAP_NEXT.getOrDefault(mapKey, 0L)) {
            return false;
        }
        MAP_NEXT.put(mapKey, now + MAP_GAP_MS);
        return true;
    }

    static final class Spammer {
        final boolean on;
        final Style style;
        final long endAt;
        long seen, nextAt, adsAt;
        List<BotHangout.Ad> ads = List.of();
        private String fixed;
        private int step, burst;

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

        /** The next line (null = skip); schedules the one after. Needs ads. */
        String say(long now, Random rng) {
            String say;
            switch (style) {
                case REPEAT -> {
                    say = fixed(rng);
                    nextAt = now + gap(rng, 4000, 8000);
                }
                case ALTERNATE -> {
                    say = switch (step++ % 3) {
                        case 0 -> trade(ads, true, 1, rng);
                        case 1 -> trade(ads, false, 1, rng);
                        default -> CALL[rng.nextInt(CALL.length)];
                    };
                    nextAt = now + gap(rng, 5000, 9000);
                }
                case CAPS -> {
                    say = caps(rng);
                    nextAt = now + gap(rng, 4000, 8000);
                }
                case PRICE_CHECK -> {
                    say = priceCheck(rng);
                    nextAt = now + gap(rng, 6000, 12_000);
                }
                default -> {
                    if (burst == 0) {
                        burst = 3 + rng.nextInt(2);
                        fixed = null;
                    }
                    say = fixed(rng);
                    burst--;
                    nextAt = now + (burst == 0 ? gap(rng, 20_000, 40_000) : gap(rng, 1500, 2500));
                }
            }
            return say != null && say.length() <= MAX_CHARS ? say : null;
        }

        private String fixed(Random rng) {
            if (fixed == null) {
                fixed = trade(ads, rng.nextBoolean(), 2, rng);
            }
            return fixed;
        }

        private String caps(Random rng) {
            if (rng.nextInt(5) == 0) {
                return HYPE[rng.nextInt(HYPE.length)];
            }
            String t = trade(ads, rng.nextBoolean(), 1, rng);
            return t == null ? null : String.format(WRAP[rng.nextInt(WRAP.length)], t.toUpperCase(Locale.ROOT));
        }

        private String priceCheck(Random rng) {
            BotHangout.Ad a = ads.get(rng.nextInt(ads.size()));
            String name = BotHangout.itemText(a.itemId(), rng.nextInt(2));
            switch (name == null ? 3 : rng.nextInt(3)) {
                case 0:
                    String w = "W> " + name + (a.price() > 0 ? ", paying " + price(a) : "");
                    return !a.sell() && ok(w, List.of(a)) ? w : a.text();
                case 1:
                    return "PC " + name + "?";
                case 2:
                    return "anyone selling " + name + "?";
                default:
                    return a.text();
            }
        }
    }

    private static long gap(Random rng, long lo, long hi) {
        return lo + (long) (rng.nextDouble() * (hi - lo));
    }

    private static String price(BotHangout.Ad a) {
        return BotHangout.money(a.price()) + (a.each() ? " ea" : "");
    }

    /** "S> Ilbi 4m, Steely 1.2m, pm me": up to n real ads of one side (the other if none); never worse than one plain advert. */
    static String trade(List<BotHangout.Ad> ads, boolean sell, int n, Random rng) {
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
