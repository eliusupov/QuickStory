package server.bot.life;

import client.Character;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.brain.BotBrain;
import server.bot.brain.BotRelation;

import server.TimerManager;
import server.bot.BotTalk;
import server.bot.shop.BotDeal;
import server.bot.shop.BotOrders;
import server.bot.shop.BotTradeParse;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A real player begs a bot for mesos ("1k plz", "can i have 5k"): some give, by his generosity, how he sees the player and how much is asked, by dropping mesos he owns
 * (the MesoDropHandler path: 10..50000, taken from his own purse). Items he owns go through BotDeal: a trade window, his item put in, nothing asked back. Nothing is ever created.
 */
public final class BotCharity {
    // behaviour, not game data
    static final int DEFAULT_ASK = 1000, MIN = 10, MAX = 50_000, PURSE_DIV = 10;
    static final long PAIR_GAP_MS = 30 * 60_000L;
    static final double STRANGER = 0.3, KNOWN = 0.6, FRIEND = 0.9;

    private static final Pattern AMOUNT = Pattern.compile("(?i)(\\d+(?:[.,]\\d+)?)\\s*([km])?\\b");
    private static final Pattern BEG = Pattern.compile("(?i)^\\W*(?:(?:hey|hi|yo|pls|plz|please)\\s+)*(?:(?:can|could|may) (?:i|u|you) (?:have|get|spare|give(?: me)?)|gimme|give me|spare(?: me)?|any spare|got any|pls give|plz give|u got)\\b.*"
            + "\\b(?:mesos?|money|\\d+(?:[.,]\\d+)?\\s*[km])\\b.*|^\\W*\\d+(?:[.,]\\d+)?\\s*[km]\\s*(?:mesos?\\s*)?(?:pls|plz|please)\\W*$|^\\W*(?:pls|plz)\\s+(?:give|spare)\\b.*\\b(?:mesos?|money|\\d+\\s*[km])\\b.*");

    /** What the bot has and can do right now; tests stub it. */
    interface Hands {
        int mesos();

        boolean near();

        void drop(int mesos);

        /** The first of these items he owns (a stackable, not gear), 0 when none. */
        int owned(Set<Integer> ids);

        /** Units of it he has. */
        int count(int itemId);

        /** Opens the trade and puts the item in once the window is up; false when no trade can be opened. */
        boolean gift(int itemId, int qty);
    }

    private static final Map<Long, Long> GAVE = new ConcurrentHashMap<>();

    private BotCharity() {
    }

    static void clear() {
        GAVE.clear();
    }

    /** The mesos he asked for, 0 when the line is not a plea for mesos. */
    static int asked(String text) {
        if (!BEG.matcher(text).matches()) {
            return 0;
        }
        Matcher m = AMOUNT.matcher(text);
        if (!m.find()) {
            return DEFAULT_ASK;
        }
        double n = Double.parseDouble(m.group(1).replace(',', '.'));
        String u = m.group(2) == null ? "" : m.group(2).toLowerCase();
        double v = n * (u.equals("k") ? 1_000 : u.equals("m") ? 1_000_000 : 1);
        return (int) Math.min(Integer.MAX_VALUE, Math.round(v));
    }

    private static final Pattern ITEM_BEG = Pattern.compile("(?i)^\\W*(?:(?:hey|hi|yo|pls|plz|please)\\s+)*(?:(?:can|could|may) (?:i|u|you) (?:have|get|spare|give(?: me)?)|gimme|give me|spare(?: me)?|any spare|got any|u got|do u have)\\s+(?:some |a |an |the |any )?(.+?)(?:\\s+(?:pls|plz|please))?\\W*$");
    static final int ITEM_DIV = 10;
    static final long GIFT_WAIT_MS = 90_000, GIFT_POLL_MS = 2_000;
    static volatile Function<String, Set<Integer>> lexicon = phrase -> {
        Set<Integer> ids = new LinkedHashSet<>();
        for (BotOrders.Order o : BotTradeParse.parse("wtb " + phrase, true)) {
            ids.addAll(o.target().ids());
        }
        return ids;
    };

    /** The item words of a plea for an item ("can i have steelies"), null when the line is not one (a plea for mesos is not). */
    static Set<Integer> itemAsked(String text) {
        Matcher m = ITEM_BEG.matcher(text);
        if (asked(text) > 0 || !m.matches()) {
            return Set.of();
        }
        return lexicon.apply(m.group(1));
    }

    private static double sizeFactor(int amount) {
        return amount <= 1_000 ? 1 : amount <= 5_000 ? 0.6 : amount <= 20_000 ? 0.25 : 0.05;
    }

    /** Mesos to drop: 0 = no. */
    static boolean willing(int botId, int playerId, BotSocialLife.Rel rel, int amount, long now, Random r) {
        Long last = GAVE.get(BotSocialLife.key(botId, playerId));
        if (rel.scammer() || rel.score() < 0 || last != null && now - last < PAIR_GAP_MS) {
            return false;
        }
        double base = rel.friend() ? FRIEND : rel.known() ? KNOWN : STRANGER;
        return r.nextDouble() < BotPersona.of(botId).generous() / 100.0 * base * sizeFactor(amount);
    }

    static int decide(int botId, int playerId, BotSocialLife.Rel rel, int amount, int purse, long now, Random r) {
        int cap = Math.min(MAX, purse / PURSE_DIV);
        if (cap < MIN || !willing(botId, playerId, rel, amount, now, r)) {
            return 0;
        }
        return Math.max(MIN, Math.min(amount, cap));
    }

    private static final String[] NO = {"nope", "no lol", "i need it", "sry cant", "ask someone else"};
    private static final String[] BROKE = {"im broke too", "i have no mesos lol", "sry im poor"};
    private static final String[] AGAIN = {"i just gave u some", "i already gave u"};
    private static final String[] YES = {"here u go", "sure, dropped", "np, take it", "k dropped some"};
    private static final String[] LESS = {"only got a bit, take it", "here, that's all i can spare", "dropped what i can"};

    static String line(int given, int amount, boolean again, int purse, Random r) {
        if (again) {
            return BotSocialLife.pick(AGAIN, r);
        }
        return given > 0 ? BotSocialLife.pick(given < amount ? LESS : YES, r) : BotSocialLife.pick(purse / PURSE_DIV < MIN ? BROKE : NO, r);
    }

    private static final String[] ITEM_YES = {"sure, open a trade", "k trade me, ill give some", "np, accept the trade"};

    /** An item plea: a share of what he owns of it goes through a trade, nothing asked back; null when he has none of it (the trade driver answers that). */
    static String actItem(int botId, int playerId, BotSocialLife.Rel rel, Set<Integer> ids, Hands h, long now, Random r) {
        int id = h.owned(ids);
        if (id == 0 || !h.near()) {
            return null;
        }
        boolean give = willing(botId, playerId, rel, 1_000, now, r);
        int qty = Math.max(1, h.count(id) / ITEM_DIV);
        if (!give || !h.gift(id, qty)) {
            return give ? null : BotSocialLife.pick(NO, r);
        }
        GAVE.put(BotSocialLife.key(botId, playerId), now);
        return BotSocialLife.pick(ITEM_YES, r);
    }

    /** The whole move for one bot and one plea: decide, drop, answer. Returns the line. */
    static String act(int botId, int playerId, BotSocialLife.Rel rel, String text, Hands h, long now, Random r) {
        int amount = asked(text);
        boolean again = GAVE.containsKey(BotSocialLife.key(botId, playerId)) && now - GAVE.get(BotSocialLife.key(botId, playerId)) < PAIR_GAP_MS;
        int give = h.near() ? decide(botId, playerId, rel, amount, h.mesos(), now, r) : 0;
        if (give > 0) {
            h.drop(give);
            GAVE.put(BotSocialLife.key(botId, playerId), now);
        }
        return line(give, amount, again && give == 0, h.mesos(), r);
    }

    static boolean heard(Character speaker, String text, BotBrain.Chat chat, List<Bot> named) {
        Set<Integer> items = itemAsked(text);
        if (asked(text) <= 0 && items.isEmpty()) {
            return false;
        }
        Bot b = BotSocialLife.nearest(speaker, named);
        if (b == null || b.bot() == null) {
            return false;
        }
        Character bot = b.bot();
        BotRelation.Row row = BotRelation.get(bot.getId(), speaker.getId());
        BotSocialLife.Rel rel = new BotSocialLife.Rel(row.known(), row.friend(), row.scammer(), row.score());
        Hands hands = new Hands() {
            public int mesos() {
                return bot.getMeso();
            }

            public boolean near() {
                return bot.getMap() == speaker.getMap() && bot.getPosition().distance(speaker.getPosition()) <= server.bot.BotHooks.SCREEN_W / 2.0;
            }

            public void drop(int mesos) {
                bot.gainMeso(-mesos, false, true, false);
                bot.getMap().spawnMesoDrop(mesos, bot.getPosition(), bot, speaker, false, (byte) 0, (short) 0);
                server.bot.BotTalk.emit(bot, speaker, server.bot.BotTalk.Kind.GIFT, server.bot.BotTalk.Chan.WORLD, 0, mesos, 0, "dropped " + mesos + " mesos", "asked in chat");
            }

            public int owned(Set<Integer> ids) {
                for (client.inventory.Item it : bot.getInventory(client.inventory.InventoryType.USE)) {
                    if (ids.contains(it.getItemId()) && it.getQuantity() > 0) {
                        return it.getItemId();
                    }
                }
                return 0;
            }

            public int count(int itemId) {
                return bot.getInventory(client.inventory.InventoryType.USE).countById(itemId);
            }

            public boolean gift(int itemId, int qty) {
                return BotCharity.gift(bot, speaker, itemId, qty);
            }
        };
        String line = items.isEmpty() ? act(bot.getId(), speaker.getId(), rel, text, hands, BotClock.now(), Bot.rng()) : actItem(bot.getId(), speaker.getId(), rel, items, hands, BotClock.now(), Bot.rng());
        if (line == null) {
            return false;
        }
        BotSocialLife.say(bot, speaker, chat, line, items.isEmpty() ? "begged for mesos" : "begged for an item");
        return true;
    }

    /** BotDeal opens the trade; the item goes in as soon as the player has accepted it and the window is up. */
    static boolean gift(Character bot, Character to, int itemId, int qty) {
        if (!BotDeal.openTrade(bot, to, BotTalk.Chan.MAP).ok()) {
            return false;
        }
        long end = BotClock.now() + GIFT_WAIT_MS;
        ScheduledFuture<?>[] poll = new ScheduledFuture<?>[1];
        poll[0] = TimerManager.getInstance().register(() -> {
            try {
                BotDeal.Result r = BotDeal.putItem(bot, to, itemId, qty);
                if (r.ok() || BotClock.now() > end || !r.reason().equals("phase") && !r.reason().equals("no_session")) {
                    poll[0].cancel(false);
                }
            } catch (RuntimeException e) {
                poll[0].cancel(false);
            }
        }, GIFT_POLL_MS, GIFT_POLL_MS);
        return true;
    }
}
