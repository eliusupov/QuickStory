package server.bot;

import client.Character;
import net.server.coordinator.world.InviteCoordinator;
import net.server.coordinator.world.InviteCoordinator.InviteType;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import server.bot.brain.BotBrain;
import server.bot.brain.BotReact;
import server.bot.fight.BotHit;
import server.bot.fight.BotHurt;
import server.bot.life.BotWorld;
import server.bot.party.BotAlly;
import server.bot.party.BotFollow;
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
        for (Bot b : BotRoster.bots()) {
            if (b.leader() == chr) {
                b.follow.followMapChange(chr);
            }
        }
    }

    public static void onOwnerHit(Character chr) {
        boolean party = chr.getParty() != null; // only then can he lead a bot that did not take him as leader
        for (Bot b : BotRoster.BOTS.values()) {
            if ((party || b.leader == chr) && b.leader() == chr) {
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

    /** Auto-accepts a party invite, from anyone. */
    public static void acceptPartyInvite(Character invited, int partyId) {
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

    private static boolean advertising(Bot b) {
        return server.bot.life.BotHangout.advertised(b.bot, BotClock.now()) != null;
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
            if (to.isEmpty() && chat == BotBrain.Chat.MAP) { // nobody follows him here: the nearest bot on this screen
                Bot best = null;
                for (Bot b : all) {
                    Character c = b.bot;
                    if (c != null && c != speaker && c.getMap() == speaker.getMap()
                            && Math.abs(c.getPosition().x - speaker.getPosition().x) <= SCREEN_W && Math.abs(c.getPosition().y - speaker.getPosition().y) <= SCREEN_H
                            && (best == null || (advertising(b) != advertising(best) ? advertising(b) : c.getPosition().distanceSq(speaker.getPosition()) < best.bot.getPosition().distanceSq(speaker.getPosition())))) {
                        best = b;
                    }
                }
                if (best != null) {
                    to.add(best);
                }
            }
        }
        if (target != null || chat == BotBrain.Chat.MAP || !to.isEmpty()) {
            BotTalk.emit(speaker, target, BotTalk.Kind.SAY, BotTalk.Chan.valueOf(chat.name()), 0, 0, 0, text, null);
        }
        boolean asked = false;
        for (Bot b : new ArrayList<>(to)) { // "give me X", "trade me": answered by code, with an action
            if (server.bot.party.BotParty.heard(b, speaker, text, chat) || server.bot.shop.BotRequests.heard(b, speaker, text, chat)) {
                BotWorld.answered(b.bot.getId(), speaker.getId());
                to.remove(b);
                asked = true;
            }
        }
        if (asked && to.isEmpty() || server.bot.shop.BotTradeChat.heard(speaker, text, chat, target)) {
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
        for (Bot b : to) {
            Character c = b.bot;
            if (c != null) {
                BotMood.onChat(c, text, BotMood.TO_ME_PCT);
                BotWorld.answered(c.getId(), speaker.getId());
            }
            b.strangers.told.add(speaker.getId());
            BotAlly.ask(b, speaker, text);
            if (!server.bot.party.BotParty.fallback(b, speaker, text, chat, () -> b.brain.onChat(speaker, text, chat)) && !server.bot.shop.BotRequests.fallback(b, speaker, text, chat, () -> b.brain.onChat(speaker, text, chat))) {
                b.brain.onChat(speaker, text, chat);
            }
        }
    }
}
