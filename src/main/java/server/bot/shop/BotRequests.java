package server.bot.shop;

import client.Character;
import client.inventory.Item;
import server.bot.Bot;
import server.bot.BotClock;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.brain.BotBrainLlm;
import server.bot.brain.BotLlmGateway;
import server.bot.brain.BotRelation;
import server.bot.brain.BotVoice;
import server.bot.shop.BotOrders.Order;
import server.bot.shop.BotOrders.Side;
import server.bot.shop.BotTrade.In;
import server.bot.shop.BotTrade.Out;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What a player asks a bot straight out, as one Intent and one dispatcher (act). Rules read the obvious phrasings at once; the model reads
 * the rest of the trade-sounding lines into the same Intent (slow, off-list or NONE: the brain gets the line). Code executes.
 */
public final class BotRequests {
    public enum Kind { TRADE_ME, GIVE, BUY, SELL, PRICE }

    /** item: what the words resolved to (null = none named); price: the mesos in the line, 0 = none. */
    public record Intent(Kind kind, BotOrders.Target item, long price) {
    }

    /** The model's one-word reading of a line; tests replace it. */
    interface Model {
        String read(String text) throws Exception;
    }

    // behaviour, not game data
    static final double STRANGER_GIVE = 0.2; // a stranger who asks for a free item is let through to his gift cap this often
    static final long MODEL_MS = 3_000;      // slower than this: the brain answers as before
    private static final String[] NO = {"no", "nope", "lol no", "why would i", "no way", "nah", "ask someone else", "i need it"};

    private static final Pattern GIVE = Pattern.compile("\\bgimme\\b|\\bgiv(?:e)?\\s+(?:me|us|some|a|an|my|ur)\\b|\\b(?:can|could|may) i (?:have|get)\\b|\\bspare\\b|\\bdonate\\b|\\bfor free\\b");
    private static final Pattern GIVE_WORDS = Pattern.compile("(?i)\\b(?:gimme|giv(?:e)?|spare|donate)\\b|\\bcan i (?:have|get)\\b");
    private static final Pattern MESOS = Pattern.compile("\\b(?:mesos?|money|cash|\\d+(?:\\.\\d+)?\\s*[kmb]\\b)");
    private static final Pattern TRADE = Pattern.compile("^\\W*(?:(?:hey|hi|yo|pls|plz|please|can|could|will|u|you|ya|we|lets|wanna|want to|do|open|a|now|real quick)\\s+)*(?:trade|trading)"
            + "(?:\\s+(?:me|us|with me|pls|plz|please|now|here|quick|real quick))*\\W*$");
    private static final Pattern TRADEISH = Pattern.compile("\\b(?:trade|trading|give|gimme|buy|buying|sell|selling|wts|wtb|price|how much|worth|spare|offer|swap|exchange|mesos?)\\b");
    private static final Pattern TAKE = Pattern.compile("\\b(?:ill|i will|i ll|ima|id)\\s*(?:buy|take|get)\\s+(?:that|it|this|them|one|ur|your)\\b|\\b(?:buying|taking)\\s+(?:that|it|this)\\b|^\\W*(?:ok |ya |yes |sure )?(?:i want|want|i need)\\s+(?:that|it|this)\\b");
    private static final Pattern KIND = Pattern.compile("\\b(TRADE_ME|GIVE|BUY|SELL|PRICE)\\b");
    private static final Pattern ITEM = Pattern.compile("\"item\"\\s*:\\s*\"([^\"]*)\"");

    static Model model = text -> BotBrainLlm.ask(BotLlmGateway.Prio.DIRECT, null, MODEL_MS, "You read one chat line a Maple Story player says to another player and say what he wants from that player. "
            + "Answer with ONE JSON object only: {\"intent\": X, \"item\": \"the item name as said, or empty\"}. X is exactly one of: "
            + "TRADE_ME (wants a trade window opened), GIVE (asks for a free item), BUY (wants to buy something from him), SELL (wants to sell something to him), "
            + "PRICE (asks what something costs or is worth), NONE (anything else).", text, 60);
    static Executor pool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "bot-requests");
        t.setDaemon(true);
        return t;
    });

    private BotRequests() {
    }

    private static boolean mine(Bot b, Character speaker, BotBrain.Chat chat) {
        return b.bot != null && b.leader() != speaker && (chat == BotBrain.Chat.MAP || chat == BotBrain.Chat.WHISPER);
    }

    /** Rules: the obvious phrasings, answered now. True = the brain never sees the line. */
    public static boolean heard(Bot b, Character speaker, String text, BotBrain.Chat chat) {
        Intent i = mine(b, speaker, chat) ? read(text) : null;
        if (i == null && chat == BotBrain.Chat.MAP && mine(b, speaker, chat) && TAKE.matcher(text.toLowerCase().replace("'", "")).find()
                && server.bot.life.BotHangout.advertised(b.bot, BotClock.now()) != null) {
            i = new Intent(Kind.TRADE_ME, null, 0); // "ill buy that" to a bot that is advertising
        }
        if (i == null || i.kind() == Kind.TRADE_ME && BotTradeChat.talking(b.bot, speaker)) {
            return false;
        }
        return act(b.bot, speaker, chat, text, i);
    }

    /** The model reads a trade-sounding line the rules and the order parser left; the brain gets it when there is no intent. True = taken (the brain is told by us). */
    public static boolean fallback(Bot b, Character speaker, String text, BotBrain.Chat chat, Runnable brain) {
        if (!mine(b, speaker, chat) || !TRADEISH.matcher(text.toLowerCase()).find()) {
            return false;
        }
        pool.execute(() -> {
            Intent i = null;
            try {
                String out = CompletableFuture.supplyAsync(() -> {
                    try {
                        return model.read(text);
                    } catch (Exception e) {
                        throw new IllegalStateException(e);
                    }
                }).get(MODEL_MS, TimeUnit.MILLISECONDS);
                i = fromModel(out, text);
            } catch (Exception e) {
                // slow or down: the brain
            }
            Intent got = i;
            if (got == null) {
                brain.run();
            } else {
                BotDeal.run.execute(() -> act(b.bot, speaker, chat, text, got));
            }
        });
        return true;
    }

    /** null = none. */
    static Intent read(String text) {
        String s = text.toLowerCase().replace("'", "");
        if (TRADE.matcher(s).matches()) {
            return new Intent(Kind.TRADE_ME, null, 0);
        }
        if (!GIVE.matcher(s).find()) {
            return null;
        }
        BotOrders.Target item = null;
        long mesos = MESOS.matcher(s).find() ? 1 : 0;
        for (Order o : BotTradeParse.parse("wtb " + GIVE_WORDS.matcher(text).replaceAll(" "), false)) {
            if (o.price() > 0 && !o.target().ids().isEmpty()) {
                return null; // a priced ask is a buy order, the haggle's
            }
            item = o.target();
            mesos = Math.max(mesos, o.price());
            break;
        }
        return new Intent(Kind.GIVE, item, mesos);
    }

    /** The model's word and item name; the item and the amount are resolved by code. null = none or off-list. */
    static Intent fromModel(String out, String text) {
        Matcher k = KIND.matcher(out.replaceAll("(?s)<think>.*?</think>", "").toUpperCase());
        if (!k.find()) {
            return null;
        }
        Matcher it = ITEM.matcher(out);
        String name = it.find() ? it.group(1).strip() : "";
        BotOrders.Target item = null;
        long price = 0;
        for (Order o : BotTradeParse.parse("wtb " + (name.isEmpty() ? text : name), false)) {
            item = o.target();
            break;
        }
        for (Order o : BotTradeParse.parse(text, false)) {
            price = Math.max(price, o.price());
        }
        return new Intent(Kind.valueOf(k.group(1)), item, price);
    }

    /** The one place a request becomes an action. */
    static boolean act(Character bot, Character who, BotBrain.Chat chat, String text, Intent i) {
        switch (i.kind()) {
            case TRADE_ME -> open(bot, who, chat);
            case GIVE -> give(bot, who, chat, i);
            default -> {
                BotOrders.Target t = i.item();
                int[] ad = chat == BotBrain.Chat.MAP ? server.bot.life.BotHangout.advertised(bot, BotClock.now()) : null;
                if (ad != null && (t == null || t.ids().isEmpty() || t.fits(ad[1]))) { // he stands there advertising: the deal is in a window
                    open(bot, who, chat);
                } else if (t == null || t.ids().isEmpty() && (t.cat() == BotOrders.Cat.NONE || t.cat() == BotOrders.Cat.UNKNOWN)) {
                    say(bot, who, chat, "which one?");
                } else {
                    BotTradeChat.order(bot, who, chat == BotBrain.Chat.MAP, new Order(0, who.getId(), who.getName(), false,
                            i.kind() == Kind.BUY ? Side.BUY : i.kind() == Kind.SELL ? Side.SELL : Side.PRICE_CHECK, t, 0, i.price(), false, false,
                            who.getClient().getChannel(), who.getMapId(), BotClock.now(), text));
                }
            }
        }
        return true;
    }

    /** "trade me": a window, when he can. */
    private static void open(Character bot, Character who, BotBrain.Chat chat) {
        if (BotRelation.get(bot.getId(), who.getId()).scammer()) {
            say(bot, who, chat, BotRelation.refusal(Bot.rng()));
        } else if (!BotDeal.free(bot)) {
            say(bot, who, chat, BotTradeChat.busyLine(bot));
        } else if (bot.getMap() != who.getMap()) {
            say(bot, who, chat, away(bot));
        } else if (who.getTrade() != null) {
            say(bot, who, chat, "busy, 1 sec");
        } else {
            BotDeal.invite(bot, who);
        }
    }

    /** "give me X": his stock, his relation to the asker and his gift cap decide; the item goes over in a trade window. */
    private static void give(Character bot, Character who, BotBrain.Chat chat, Intent i) {
        BotOrders.Target want = i.item();
        boolean named = want != null && (!want.ids().isEmpty() || want.cat() != BotOrders.Cat.NONE && want.cat() != BotOrders.Cat.UNKNOWN);
        if (!named && i.price() > 0) { // mesos
            say(bot, who, chat, NO[Bot.rng().nextInt(NO.length)]);
            return;
        }
        BotTrade.Talk talk = BotDeal.talk(bot, who);
        if (talk.mem.scammer()) {
            say(bot, who, chat, BotRelation.refusal(Bot.rng()));
            return;
        }
        boolean kin = talk.mem.buddy() || talk.mem.party() || talk.mem.friend();
        if (!kin && Bot.rng().nextDouble() >= STRANGER_GIVE) {
            say(bot, who, chat, NO[Bot.rng().nextInt(NO.length)]);
            return;
        }
        Item asked = null;
        if (named) {
            for (Item it : talk.stock) {
                if (want.fits(it.getItemId())) {
                    asked = it;
                    break;
                }
            }
            if (asked == null) {
                say(bot, who, chat, "dont have that");
                return;
            }
        }
        BotTrade.Reply r = talk.move(BotTrade.Move.item(In.ASK_GIFT, asked));
        if (r.kind() != Out.GIFT) {
            say(bot, who, chat, NO[Bot.rng().nextInt(NO.length)]);
        } else if (bot.getMap() != who.getMap()) {
            say(bot, who, chat, away(bot));
        } else {
            BotDeal.remember(bot, who, talk);
            BotDeal.meet(bot, who, new BotDeal.Terms(Side.SELL, r.items().get(0).item().getItemId(), 1, 0));
        }
    }

    private static String away(Character bot) {
        return "im in " + bot.getMap().getMapName().toLowerCase() + " ch" + bot.getClient().getChannel();
    }

    /** In the chat he was asked in. */
    private static void say(Character bot, Character to, BotBrain.Chat chat, String text) {
        BotTalk.how("rules");
        if (chat == BotBrain.Chat.MAP) {
            BotVoice.map(bot, to, to.getName() + " " + text);
        } else {
            BotVoice.whisper(bot, to, text, 0);
        }
    }
}
