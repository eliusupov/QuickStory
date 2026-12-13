package server.bot;

import client.Character;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import server.bot.brain.BotBrain;
import server.bot.brain.BotChatter;
import server.bot.brain.BotReact;
import server.bot.fight.BotHit;
import server.bot.fight.BotHurt;
import server.bot.life.BotWorld;
import server.bot.party.BotAlly;
import server.bot.party.BotFollow;
import server.bot.shop.BotOrders.Order;
import server.life.Monster;

import java.awt.Point;
import java.util.ArrayList;
import java.util.List;

/** Server-to-bot events: player moves and map changes, owner hit, mob attacks, party invites and chat. */
public final class BotHooks {
    public static final int SCREEN_W = 800; // behaviour: about one v84 800x600 screen picks the bot a map chat is meant for
    public static final int SCREEN_H = 600;

    private BotHooks() {
    }

    /** data is the movement bytes exactly as rebroadcast; the player's position/stance are already updated. */
    public static void onPlayerMove(Character chr, byte[] data) {
        if (Math.abs(chr.getStance()) >> 1 == 4) { // alert (combat) stance 8/9: do not copy it
            return;
        }
        for (Bot b : BotRoster.bots()) {
            if (b.leader() == chr) {
                b.follow.queue.add(new BotFollow.Move(BotClock.now(), chr.getMapId(), new Point(chr.getPosition()), chr.getStance(), data));
            }
        }
    }

    public static void onMapChange(Character chr) {
        if (chr.getClient() instanceof BotClient) {
            chr.setMapTransitionComplete(); // his client has loaded the map: a script or NPC warp too, not only his own portal
        }
        for (Bot b : BotRoster.bots()) {
            if (b.leader() == chr) {
                b.follow.followMapChange(chr);
            }
        }
    }

    public static void onOwnerHit(Character chr) {
        net.server.world.Party party = chr.getParty(); // only its members can follow him without having taken him as leader
        if (party != null) {
            for (net.server.world.PartyCharacter m : party.getMembers()) {
                Bot b = BotRoster.BOTS.get(m.getId());
                if (b != null && b.leader() == chr) {
                    b.ownerHitAt = BotClock.now();
                }
            }
        }
        for (Bot b : BotRoster.all()) {
            if (b.leader == chr && b.leader() == chr) {
                b.ownerHitAt = BotClock.now();
            }
        }
    }

    /** The mob's controlling client reported attackN (0-based): the hit is checked when its hit frame lands. */
    public static void onMobAttack(Monster m, int attack) {
        for (Bot b : BotRoster.bots()) {
            if (b.bot != null && m.getMap() == b.bot.getMap()) {
                b.hurt.swipes.add(new BotHurt.Swipe(BotClock.now() + BotHit.delay(m, attack), m, attack));
            }
        }
    }

    /** Accepts a party invite from anyone, whatever the levels (the owner leads bots of every level), unless he is in a party quest or a trade. */
    public static void acceptPartyInvite(Character invited, int partyId) {
        if (invited.getEventInstance() != null || !server.bot.shop.BotDeal.free(invited)) { // in a party quest or a trade: he says no, and why
            InviteCoordinator.InviteResult res = InviteCoordinator.answerInvite(InviteType.PARTY, invited.getId(), partyId, false);
            if (res.from != null) {
                res.from.sendPacket(tools.PacketCreator.partyStatusMessage(23, invited.getName()));
                server.bot.brain.BotVoice.prompted(invited, res.from);
                server.bot.brain.BotVoice.whisper(invited, res.from, invited.getEventInstance() != null ? "in a pq rn, sry" : "busy rn, sry", 0);
            }
            return;
        }
        InviteCoordinator.answerInvite(InviteType.PARTY, invited.getId(), partyId, true);
        Party.joinParty(invited, partyId, false);
        Party party = invited.getParty();
        PartyCharacter lead = party == null ? null : party.getLeader();
        BotEvents.emit(invited, BotEvents.Kind.PARTY, 1, lead == null ? 0 : lead.getId(), 0, 0);
        BotTalk.emit(invited, lead == null ? null : lead.getPlayer(), BotTalk.Kind.PARTY_ANSWER, BotTalk.Chan.PARTY, 1, 0, 0, "joined the party", "bots accept every invite");
        if (lead != null && lead.getPlayer() != null && !(lead.getPlayer().getClient() instanceof BotClient)) {
            BotWorld.invitedBy(invited.getId(), lead.getId());
            BotReact.joined(invited, lead.getPlayer());
            Bot b = BotRoster.BOTS.get(invited.getId());
            if (b != null) {
                b.shopper.restock(invited); // stocked before the party's quest
            }
        }
    }

    private static final java.util.regex.Pattern KS = java.util.regex.Pattern.compile("(?i)\\bks+(?:ing|er|ed)?\\b|kill ?steal|\\bmy (?:mob|kill)\\b|stop (?:stealing|taking)");

    /** The bot nearest to `speaker` on his map (onScreen: within one screen, and an advertising bot first), else null. */
    private static Bot nearest(List<Bot> all, Character speaker, boolean onScreen) {
        Bot best = null;
        for (Bot b : all) {
            Character c = b.bot;
            if (c != null && c != speaker && c.getMap() == speaker.getMap()
                    && (!onScreen || Math.abs(c.getPosition().x - speaker.getPosition().x) <= SCREEN_W && Math.abs(c.getPosition().y - speaker.getPosition().y) <= SCREEN_H)
                    && (best == null || (onScreen && advertising(b) != advertising(best) ? advertising(b) : c.getPosition().distanceSq(speaker.getPosition()) < best.bot.getPosition().distanceSq(speaker.getPosition())))) {
                best = b;
            }
        }
        return best;
    }

    /** A guild or family invite to a bot: he turns it down in a whisper. */
    public static void declineInvite(Character bot, Character from, String line) {
        server.bot.brain.BotVoice.prompted(bot, from);
        server.bot.brain.BotVoice.whisper(bot, from, line, 0);
    }

    private static boolean advertising(Bot b) {
        return server.bot.life.BotHangout.advertised(b.bot, BotClock.now()) != null;
    }

    /** A super megaphone line: a world ad, answered by at most two bots. */
    public static void onMegaphone(Character speaker, String text) {
        onMegaphone(speaker, text, true);
    }

    /** Any megaphone line (world: super, item, triple; else his channel only), answered by at most two bots. */
    public static void onMegaphone(Character speaker, String text, boolean world) {
        if (!(speaker.getClient() instanceof BotClient)) {
            server.bot.shop.BotTradeChat.megaphone(speaker, text, world);
        }
    }

    /** `text` said by `speaker` in `chat` (target = whisper target, else null): to the bots it is meant for. */
    public static void onChat(Character speaker, String text, BotBrain.Chat chat, Character target) {
        if (speaker.getClient() instanceof BotClient) {
            return;
        }
        if (chat == BotBrain.Chat.MAP) {
            server.bot.life.BotSpam.said(speaker, text, BotClock.now());
        }
        List<Bot> all = BotRoster.bots();
        List<Bot> to = new ArrayList<>();
        for (Bot b : all) {
            Character c = b.bot;
            if (c != null && c != speaker && (target != null ? c == target
                    : java.util.regex.Pattern.compile("(?i)\\b" + java.util.regex.Pattern.quote(c.getName()) + "\\b").matcher(text).find())) {
                to.add(b);
            }
        }
        List<Bot> named = new ArrayList<>(to);
        boolean inSession = false;
        for (Bot b : all) { // a bot in a session with him hears him: whispered, named, or within a screen / a shared party
            Character c = b.bot;
            if (c != null && c != speaker && server.bot.shop.BotDeal.hasSession(c, speaker) && !to.contains(b) && target == null && named.isEmpty() && switch (chat) {
                case MAP -> c.getMap() == speaker.getMap() && Math.abs(c.getPosition().x - speaker.getPosition().x) <= SCREEN_W && Math.abs(c.getPosition().y - speaker.getPosition().y) <= SCREEN_H;
                case PARTY -> c.getParty() != null && speaker.getParty() != null && c.getParty().getId() == speaker.getParty().getId();
                default -> false;
            }) {
                to.add(b);
            }
            inSession |= to.contains(b) && c != null && server.bot.shop.BotDeal.hasSession(c, speaker);
        }
        to.forEach(b -> server.bot.brain.BotVoice.prompted(b.bot, speaker));
        if (to.isEmpty() && target == null) {
            for (Bot b : all) {
                Character c = b.bot;
                if (c == null || c == speaker) {
                    continue;
                }
                boolean heard = switch (chat) {
                    case PARTY -> c.getParty() != null && speaker.getParty() != null && c.getParty().getId() == speaker.getParty().getId();
                    case BUDDY, GUILD -> b.leader() == speaker;
                    case MAP -> c.getMap() == speaker.getMap() && b.leader() == speaker;
                    case WHISPER -> false;
                };
                if (heard) {
                    to.add(b);
                }
            }
            if (to.isEmpty() && chat == BotBrain.Chat.MAP) { // nobody follows him here: the nearest bot on this screen, else the nearest on the map
                Bot best = BotChatter.recent(speaker, all);
                best = best != null ? best : nearest(all, speaker, true);
                best = best != null ? best : nearest(all, speaker, false);
                if (best != null) {
                    to.add(best);
                }
            }
        }
        if (target != null || chat == BotBrain.Chat.MAP || !to.isEmpty()) {
            BotTalk.emit(speaker, target, BotTalk.Kind.SAY, BotTalk.Chan.valueOf(chat.name()), 0, 0, 0, text, null);
        }
        if (server.bot.life.BotSocialLife.heard(speaker, text, chat, named) || server.bot.party.BotRecruit.heard(speaker, text, chat, named)) {
            return;
        }
        if (chat == BotBrain.Chat.MAP && KS.matcher(text).find()) {
            Bot b = named.isEmpty() ? nearest(all, speaker, true) : named.get(0);
            if (b != null) {
                BotReact.sorry(b.bot, speaker);
                return;
            }
        }
        List<Order> posted = chat == BotBrain.Chat.MAP && !inSession ? server.bot.shop.BotTradeChat.board(speaker, text) : List.of();
        boolean asked = false;
        for (Bot b : new ArrayList<>(to)) { // party orders, then the trade router (3.1): an open session, a trade intent, QUEUE
            if (server.bot.party.BotParty.heard(b, speaker, text, chat) || server.bot.shop.BotTradeChat.heard(b, speaker, text, chat, named.contains(b) || target != null, posted)) {
                BotWorld.answered(b.bot.getId(), speaker.getId());
                to.remove(b);
                asked = true;
            }
        }
        if (asked && to.isEmpty() || !posted.isEmpty()) {
            return;
        }
        if (chat == BotBrain.Chat.MAP) {
            for (Bot b : all) {
                Character c = b.bot;
                if (c != null && c != speaker && !to.contains(b) && c.getMap() == speaker.getMap()
                        && Math.abs(c.getPosition().x - speaker.getPosition().x) <= SCREEN_W && Math.abs(c.getPosition().y - speaker.getPosition().y) <= SCREEN_H) {
                    BotMood.onChat(c, text, BotMood.AROUND_PCT);
                }
            }
        }
        boolean voiced = false;
        to.sort(java.util.Comparator.comparingDouble(b -> b.bot != null && b.bot.getMap() == speaker.getMap() ? b.bot.getPosition().distanceSq(speaker.getPosition()) : Double.MAX_VALUE));
        for (Bot b : to) {
            Character c = b.bot;
            if (c != null) {
                BotMood.onChat(c, text, BotMood.TO_ME_PCT);
                BotWorld.answered(c.getId(), speaker.getId());
            }
            b.strangers.told.add(speaker.getId());
            if (BotAlly.ask(b, speaker, text) && !server.bot.party.BotParty.mine(b, speaker)) {
                server.bot.party.BotRecruit.needParty(b, speaker, chat);
                continue;
            }
            if (server.bot.shop.BotTradeChat.queued(b, speaker, text, chat)) {
                continue;
            }
            if (voiced && named.isEmpty()) { // one real-player line costs one answer, not one per bot that heard it
                continue;
            }
            voiced = true;
            if (!server.bot.party.BotParty.fallback(b, speaker, text, chat, () -> b.brain.onChat(speaker, text, chat))) {
                b.brain.onChat(speaker, text, chat);
            }
        }
    }
}
