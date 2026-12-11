package server.bot.shop;

import client.Character;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotTalk;
import server.bot.brain.BotVoice;
import server.bot.life.BotVisit;
import server.bot.shop.BotDealFsm.Intent;
import server.bot.shop.BotDealFsm.SayKey;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;

import java.util.Map;
import java.util.regex.Pattern;

/** A real player's own shop chat and "come buy it" lines, heard by the bots visiting him: answered from the bot's thread, and the shop visit it promises. */
public final class BotShopTalk {
    private BotShopTalk() {
    }

    /** The owner's line in his own shop: logged, and answered by one bot visitor (the one he named, else the newest asker). */
    public static void ownerSaid(PlayerShop shop, Character owner, String text) {
        Character bot = pick(shop, owner, text);
        BotTalk.emit(owner, bot, BotTalk.Kind.SAY, BotTalk.Chan.SHOP, 0, 0, 0, text, null);
        if (bot == null) {
            return;
        }
        BotVoice.prompted(bot, owner);
        BotThread th = asked(bot, owner);
        if (th == null) {
            BotDeal.go(() -> notLooking(bot, owner, shop, text));
        } else if (intent(bot, text) == Intent.COME_SHOP) {
            BotDeal.go(() -> buyHere(bot, owner, shop, th, true));
        } else {
            BotDeal.ownerLine(bot, owner, shop, text);
        }
    }

    /** The thread where this bot made the player an offer he has not given up on, else null. */
    private static BotThread asked(Character bot, Character player) {
        BotThread th = BotThread.live(bot.getId(), player.getId());
        return th == null || th.topic.side != BotThread.Side.BUY || th.topic.status == BotThread.Status.DEAD || th.topic.myOffer <= 0 ? null : th;
    }

    /** He names a listing the bot has no use for: one plain no (a dead topic remembers it), then nothing. */
    private static void notLooking(Character bot, Character owner, PlayerShop shop, String text) {
        BotDealIntent.Reading r = BotDealIntent.read(text, new BotDealIntent.Ctx(null, null, null, 0, 0, bot.getName()));
        if (r.slots() == null || r.slots().item() == null) {
            return;
        }
        for (PlayerShopItem it : shop.getItems()) {
            int id = it.getItem().getItemId();
            if (it.isExist() && it.getBundles() > 0 && BotDeal.names(id, r.slots())) {
                BotThread.Topic t = BotThread.topic(bot.getId(), owner.getId(), id, 1, null, BotThread.Side.BUY);
                if (t.status != BotThread.Status.DEAD && BotPlan.limit(bot, it.getItem(), Math.max(1, it.getItem().getQuantity()), it.getPrice(), owner.getId(), 0).why() == BotPlan.Why.NO_USE) {
                    t.status = BotThread.Status.DEAD;
                    BotDeal.say(bot, owner, SayKey.NOT_WANTED, BotTalk.Chan.SHOP, Map.of("item", BotDeal.name(id)));
                }
                return;
            }
        }
    }

    /** A whisper (or a line to his name) to a bot that has a thread with the sender. True = taken: "come buy it" sends him to the shop, the lines after it are not new talk. */
    public static boolean whispered(Bot b, Character speaker, String text, BotTalk.Chan chan) {
        Character bot = b.bot;
        BotThread th = bot == null || speaker.getClient() instanceof BotClient ? null : asked(bot, speaker);
        if (th == null) {
            return false;
        }
        Intent in = intent(bot, text);
        if (th.promise != null) {
            if (in == Intent.COME_SHOP || in == Intent.ASK_PAY) {
                BotDeal.say(bot, speaker, SayKey.OMW, chan, Map.of());
            }
            return in == Intent.COME_SHOP || in == Intent.ASK_PAY || in == Intent.OFFER || in == Intent.ACCEPT;
        }
        if (in != Intent.COME_SHOP) {
            return false;
        }
        PlayerShop here = bot.getPlayerShop();
        if (here != null && here.getOwner() == speaker) {
            BotDeal.go(() -> buyHere(bot, speaker, here, th, true));
            return true;
        }
        String blocker = BotVisit.go(b, speaker, th);
        if (blocker == null) {
            BotDeal.say(bot, speaker, SayKey.OMW, chan, Map.of());
        } else {
            BotVoice.whisper(bot, speaker, blocker, 0);
        }
        return true;
    }

    /** He is in the owner's shop and the price is agreed: buys at the listing when it is within the agreed price (or his limit); `said` = he tells the owner when it is not. */
    static void buyHere(Character bot, Character owner, PlayerShop shop, BotThread th, boolean said) {
        BotThread.Topic t = th.topic;
        if (t == null || bot.getPlayerShop() != shop) {
            return;
        }
        long agreed = t.agreed > 0 ? t.agreed : t.myOffer, max = Math.max(agreed, t.limit);
        if (BotVisit.buyHere(bot, shop, t.itemId, max)) {
            t.status = BotThread.Status.DONE;
            return;
        }
        long ask = shop.getItems().stream().filter(it -> it.isExist() && it.getBundles() > 0 && it.getItem().getItemId() == t.itemId).mapToLong(PlayerShopItem::getPrice).min().orElse(0);
        if (said && ask > max) {
            BotVoice.shop(bot, owner, "its up for " + ask + ", we said " + agreed, 0);
        } else if (said && ask == 0) {
            BotVoice.shop(bot, owner, "its not in ur shop", 0);
        }
    }

    /** The agreed price is in: when the listing is already at or under it he buys now, saying nothing. */
    static void agreedInShop(Character bot, Character owner, PlayerShop shop) {
        BotThread th = asked(bot, owner);
        if (th != null && th.topic.status == BotThread.Status.AGREED) {
            buyHere(bot, owner, shop, th, false);
        }
    }

    private static Intent intent(Character bot, String text) {
        return BotDealIntent.read(text, new BotDealIntent.Ctx(null, null, null, 0, 0, bot.getName())).intent();
    }

    private static Character pick(PlayerShop shop, Character owner, String text) {
        Character best = null;
        long at = -1;
        for (Character v : shop.getVisitors()) {
            if (v == null || !(v.getClient() instanceof BotClient)) {
                continue;
            }
            if (Pattern.compile("(?i)\\b" + Pattern.quote(v.getName()) + "\\b").matcher(text).find()) {
                return v;
            }
            BotThread th = asked(v, owner);
            if (th != null && th.topic.myOfferAt > at) {
                best = v;
                at = th.topic.myOfferAt;
            }
        }
        return best;
    }
}
