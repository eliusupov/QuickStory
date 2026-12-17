package server.bot.shop;

import client.Character;
import server.ItemInformationProvider;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.BotTalk;
import server.bot.BotUptime;
import server.bot.brain.BotBrain;
import server.bot.brain.BotRelation;
import server.bot.shop.BotDealFsm.Act;
import server.bot.shop.BotDealFsm.ActType;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.SayKey;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** One voice: the lines one machine step says become one line, the model is told the bot's own thread, a timer never talks over an unanswered player, a free-chat price is the thread's. */
public final class BotReply {
    private BotReply() {
    }

    private static final Set<SayKey> BLOCKER = EnumSet.of(SayKey.WRONG_ITEM, SayKey.OVERPUT, SayKey.TYPO_CHECK, SayKey.SHORT_MESOS, SayKey.SHORT_QTY, SayKey.BROKE, SayKey.CAP_LV15,
            SayKey.INV_FULL_ME, SayKey.INV_FULL_YOU, SayKey.UNIQUE_HELD, SayKey.CANT_HOLD, SayKey.NOT_HAVE, SayKey.SOLD_ALREADY, SayKey.ALL_GONE, SayKey.CANT_TRADE_THAT);
    private static final Set<SayKey> DECISION = EnumSet.of(SayKey.ACCEPT, SayKey.FINAL, SayKey.COUNTER, SayKey.NAME_AND_BID, SayKey.DECLINE_PRICE, SayKey.NOT_WANTED, SayKey.MY_NUMBER,
            SayKey.WORTH_MORE, SayKey.FOUND_CHEAPER);
    private static final Set<SayKey> SILENT = EnumSet.of(SayKey.THANKS_DONE, SayKey.GIFT_THANKS);
    /** Lines the clock says, not the player: nudges and pings. */
    private static final Set<SayKey> TIMER = EnumSet.of(SayKey.IDLE_PING, SayKey.STILL_WANT, SayKey.ASK_WHAT, SayKey.CONFIRM_PLS, SayKey.PUT_ITEM_PLS, SayKey.BYE_IDLE);
    /** Intents the machine may leave unanswered: the brain answers them. */
    private static final Set<Intent> TO_BRAIN = EnumSet.of(Intent.COME_SHOP, Intent.ASK_PAY, Intent.ASK_FACT, Intent.ASK_MORE);

    private static int rank(SayKey k) {
        return BLOCKER.contains(k) ? 0 : DECISION.contains(k) ? 1 : 2;
    }

    /** All SAY acts of one step as one: the most important key leads, the next different one rides along as alsoKey / alsoVars. */
    static List<Act> merge(List<Act> acts) {
        Act main = null, also = null;
        int first = -1;
        for (int i = 0; i < acts.size(); i++) {
            Act a = acts.get(i);
            if (a.type() != ActType.SAY || SILENT.contains(a.key())) {
                continue;
            }
            first = first < 0 ? i : first;
            if (main == null) {
                main = a;
            } else if (rank(a.key()) < rank(main.key()) && a.key() != main.key()) {
                also = also == null || main.key() != also.key() ? main : also;
                main = a;
            } else if (a.key() != main.key() && (also == null || rank(a.key()) < rank(also.key()))) {
                also = a;
            }
        }
        if (also == null) {
            return acts;
        }
        Map<String, Object> v = new HashMap<>(main.vars());
        v.put("alsoKey", also.key());
        v.put("alsoVars", also.vars());
        Act one = new Act(ActType.SAY, main.key(), v, main.chan(), main.line(), main.mesos());
        List<Act> out = new ArrayList<>();
        for (int i = 0; i < acts.size(); i++) {
            Act a = acts.get(i);
            if (a.type() != ActType.SAY || SILENT.contains(a.key())) {
                out.add(a);
            } else if (i == first) {
                out.add(one);
            }
        }
        return out;
    }

    /** A line the clock would say while he is owed an answer, or while the bot owes him a blocker: dropped. */
    static boolean held(Character bot, Character player, SayKey key) {
        if (!TIMER.contains(key)) {
            return false;
        }
        BotThread t = BotThread.of(bot.getId(), player.getId());
        return BotThread.owed(bot.getId(), player.getId()) || t != null && t.promise != null;
    }

    /** The machine had nothing to say to a line it does not move on: true = the brain answers it. */
    static boolean toBrain(Intent in) {
        return TO_BRAIN.contains(in);
    }

    /** The brain answers a line the deal ignored, in the chat it came on. */
    static void brain(Character bot, Character player, String text, BotTalk.Chan chan) {
        BotBrain.Chat chat = chan == BotTalk.Chan.WHISPER ? BotBrain.Chat.WHISPER : chan == BotTalk.Chan.MAP ? BotBrain.Chat.MAP : null;
        server.bot.Bot b = BotRoster.BOTS.get(bot.getId());
        if (chat != null && b != null) {
            b.brain.answer(player, text, chat);
        }
    }

    /** What the model may know about this pair, last in the prompt: who, where, the deal as the thread holds it, the last lines. Never the limit, never an id. "" = nothing to say. */
    public static String context(Character bot, Character player) {
        BotThread t = BotThread.of(bot.getId(), player.getId());
        if (t == null) {
            return "";
        }
        StringBuilder b = new StringBuilder();
        server.bot.Bot me = BotRoster.BOTS.get(bot.getId());
        String mode = me == null ? "" : me.mode();
        b.append("YOU: ").append(bot.getName()).append(", lv ").append(bot.getLevel()).append(' ').append(server.bot.JobFamily.display(bot.getJob())).append(". Map ").append(BotBrain.where(bot))
                .append(", ch ").append(bot.getClient().getChannel()).append(". Doing: ").append(mode.isEmpty() ? "hunting here" : mode).append(". Mesos: ").append(BotMerchant.num(bot.getMeso())).append(".\n");
        b.append("HIM: ").append(player.getName()).append(", lv ").append(player.getLevel()).append(' ').append(server.bot.JobFamily.display(player.getJob())).append(", ").append(BotBrain.where(player))
                .append(", ch ").append(player.getClient() == null ? 0 : player.getClient().getChannel()).append(player.getPlayerShop() != null ? ", has a shop open" : "").append(". ")
                .append(BotRelation.get(bot.getId(), player.getId()).line(BotUptime.now())).append('\n');
        BotThread.Topic o = t.topic;
        if (o != null) {
            long now = BotClock.now();
            b.append("DEAL: you ").append(o.side == BotThread.Side.BUY ? "buy " : "sell ").append(ItemInformationProvider.getInstance().getName(o.itemId)).append(" x").append(Math.max(1, o.qty)).append('.');
            if (o.myOffer > 0) {
                b.append(" Your last offer ").append(BotMerchant.num(o.myOffer)).append(" (").append(chan(o.myOfferChan)).append(", ").append(Math.max(0, (now - o.myOfferAt) / 60_000)).append(" min ago)")
                        .append(o.myFinal ? ", final" : "").append('.');
            }
            if (o.hisAsk > 0) {
                b.append(" His price ").append(BotMerchant.num(o.hisAsk)).append(" (").append(chan(o.hisAskChan)).append(").");
            }
            if (o.agreed > 0) {
                b.append(" Agreed ").append(BotMerchant.num(o.agreed)).append('.');
            }
            b.append(" Status: ").append(o.status.name().toLowerCase()).append('.');
            if (t.promise != null && t.promise.blocker != null) {
                b.append(" Blocker: ").append(t.promise.blocker).append('.');
            }
            b.append('\n');
        }
        List<BotThread.Said> said = t.lines();
        if (!said.isEmpty()) {
            b.append("SAID:\n");
            BotTalk.Chan last = null;
            for (BotThread.Said s : said) {
                b.append(s.chan() != last ? "[" + chan(s.chan()) + "] " : "").append(s.me() ? "me" : "him").append(": ").append(s.text()).append('\n');
                last = s.chan();
            }
        }
        return b.toString();
    }

    private static String chan(BotTalk.Chan c) {
        return c == null ? "?" : c.name().toLowerCase();
    }

    private static final Pattern BIG = Pattern.compile("\\d{4,}");

    /** A price in a free-chat line must be one the thread knows (his, the bot's last, the agreed, or one in his last lines); else the thread's own number in a plain line. */
    public static String vet(Character bot, Character player, String say) {
        BotThread t = BotThread.live(bot.getId(), player.getId());
        BotThread.Topic o = t == null ? null : t.topic;
        if (o == null || o.myOffer <= 0 && o.hisAsk <= 0 && o.agreed <= 0) {
            return say;
        }
        Set<Long> known = new HashSet<>(Set.of(o.myOffer, o.hisAsk, o.agreed));
        for (BotThread.Said s : t.lines()) {
            if (!s.me()) {
                numbers(s.text(), known);
            }
        }
        Set<Long> said = new HashSet<>();
        numbers(say, said);
        if (known.containsAll(said)) {
            return say;
        }
        server.bot.BotTalk.how("rule: thread");
        return o.agreed > 0 ? "we said " + BotMerchant.num(o.agreed) : o.myOffer > 0 ? "my offer is " + BotMerchant.num(o.myOffer) : "ur price is " + BotMerchant.num(o.hisAsk);
    }

    private static void numbers(String text, Set<Long> into) {
        Matcher m = BIG.matcher(BotTradeText.expand(text));
        while (m.find()) {
            into.add(Long.parseLong(m.group()));
        }
    }
}
