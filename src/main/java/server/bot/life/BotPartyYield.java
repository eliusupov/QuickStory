package server.bot.life;

import client.Character;
import net.server.world.Party;
import net.server.world.PartyCharacter;
import server.bot.Bot;
import server.bot.BotClient;
import server.bot.BotClock;
import server.bot.BotRoster;
import server.bot.brain.BotBrain;
import server.bot.brain.BotVoice;
import server.bot.party.BotRecruit;
import server.life.Monster;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Real players first (I2). A real player asks a full bot party "open to party?" / "can i join": its member with the weakest ties leaves gracefully and the leader invites him.
 * A bot camping a map or a field boss gives it up to a real player who asks for it, or who is already hitting the boss: the map goes on his avoid list, which BotSolo already obeys.
 */
public final class BotPartyYield {
    // behaviour, not game data
    static final int FULL = 6;
    static final long YIELD_MS = 30 * 60_000L, KICK_GAP_MS = 5 * 60_000L;

    private static final Pattern OPEN = Pattern.compile("(?i)\\b(?:open (?:to|for) (?:party|pt|a party)|party open|open party|(?:can|could|may) (?:i|we) (?:join|get in|pt|party)|any (?:room|slot|space|spot)s?|room for (?:1|one|me)|(?:need|have|got) (?:1|one) (?:more|slot)|let me join|can i join)\\b");
    private static final Pattern BOSS = Pattern.compile("(?i)\\b(?:can|could|may) i (?:have|take|get|do|kill|hit) (?:this|the|that) (?:boss|map|spot)\\b|\\b(?:boss|map|spot)\\s*\\?|\\bmind if i (?:take|kill|hit|have)\\b|\\bis (?:this|the) (?:boss|map) (?:taken|free)\\b");

    /** One member of a party as the choice sees him. */
    record Member(int id, boolean leader, int tie, int level) {
    }

    private static final Map<Integer, Long> KICKED = new ConcurrentHashMap<>();

    private BotPartyYield() {
    }

    static boolean open(String text) {
        return OPEN.matcher(text).find();
    }

    static boolean bossAsk(String text) {
        return BOSS.matcher(text).find();
    }

    /** Who leaves a full party: never the leader, the one with the fewest ties to the others, then the lower level, then the lower id; -1 when there is no one. */
    static int lowestTie(List<Member> members) {
        return members.stream().filter(m -> !m.leader()).min(Comparator.comparingInt(Member::tie).thenComparingInt(Member::level).thenComparingInt(Member::id)).map(Member::id).orElse(-1);
    }

    private static final Map<BotPersona.Archetype, String[]> LEAVE = Map.of(
            BotPersona.Archetype.JOKER, new String[]{"lol rip me, gl", "fine fine, i'll go. gl"},
            BotPersona.Archetype.SHY, new String[]{"oh.. ok, gl", "ok.. np"},
            BotPersona.Archetype.VET, new String[]{"np kid, have fun", "sure, gl out there"},
            BotPersona.Archetype.GRINDER, new String[]{"k, gtg train solo", "np, gl"});
    private static final String[] LEAVE_ANY = {"np, gl", "ok np, have fun", "k gl"};
    private static final String[] INVITE = {"sure, inv sent", "yea sending inv", "ok come in, inv sent"};
    private static final String[] GO_AHEAD = {"go ahead", "its urs, ill find another", "np take it", "k all yours"};

    static String leaveLine(int botId, Random r) {
        String[] pool = LEAVE.getOrDefault(BotPersona.of(botId).type(), LEAVE_ANY);
        return BotSocialLife.pick(pool, r);
    }

    /** The map goes on the bot's avoid list: BotSolo walks him off it. */
    static void giveUp(Map<Integer, Long> avoid, int map, long now) {
        avoid.merge(map, now + YIELD_MS, Math::max);
    }

    /** A full party of bots only (leader a bot too) near the speaker; null when the bot is not in one. */
    private static List<Character> fullBotParty(Character bot, Character speaker) {
        Party p = bot.getParty();
        if (p == null || p.getMembers().size() != FULL || speaker.getParty() != null || bot.getMap() != speaker.getMap()) {
            return null;
        }
        List<Character> out = new ArrayList<>();
        for (PartyCharacter pc : p.getMembers()) {
            Character c = pc.getPlayer();
            if (c == null || !(c.getClient() instanceof BotClient) || !BotRoster.BOTS.containsKey(c.getId()) || c.getEventInstance() != null) {
                return null;
            }
            out.add(c);
        }
        return p.getLeader() != null && p.getLeader().getPlayer() != null && out.contains(p.getLeader().getPlayer()) ? out : null;
    }

    static boolean heard(Character speaker, String text, BotBrain.Chat chat, List<Bot> named) {
        if (open(text)) {
            return partyRoom(speaker, text, chat, named);
        }
        if (chat == BotBrain.Chat.MAP && bossAsk(text)) {
            return bossAsked(speaker, chat, named);
        }
        return false;
    }

    private static boolean partyRoom(Character speaker, String text, BotBrain.Chat chat, List<Bot> named) {
        long now = BotClock.now();
        Long last = KICKED.get(speaker.getId());
        Bot ask = null;
        List<Character> party = null;
        for (Bot b : named.isEmpty() ? BotRoster.bots() : named) {
            Character c = b.bot();
            if (c != null && c.getMap() == speaker.getMap() && (party = fullBotParty(c, speaker)) != null) {
                ask = b;
                break;
            }
        }
        if (ask == null || last != null && now - last < KICK_GAP_MS) {
            return false;
        }
        KICKED.put(speaker.getId(), now);
        Character leader = ask.bot().getParty().getLeader().getPlayer();
        List<Member> ms = new ArrayList<>();
        for (Character c : party) {
            ms.add(new Member(c.getId(), c == leader, BotCircles.tie(c.getId(), party.stream().map(Character::getId).toList()), c.getLevel()));
        }
        int out = lowestTie(ms);
        Character gone = party.stream().filter(c -> c.getId() == out).findFirst().orElse(null);
        if (gone == null) {
            return false;
        }
        Random r = Bot.rng();
        Party.expelFromParty(leader.getParty(), leader.getClient(), out);
        BotSocialLife.say(gone, speaker, BotBrain.Chat.MAP, leaveLine(out, r), "left the party for a real player");
        boolean sent = BotRecruit.send(leader, speaker);
        BotSocialLife.say(leader, speaker, chat, sent ? BotSocialLife.pick(INVITE, r) : "inv me pls", "party room for a real player");
        return true;
    }

    private static boolean bossAsked(Character speaker, BotBrain.Chat chat, List<Bot> named) {
        Bot b = BotSocialLife.nearest(speaker, named);
        if (b == null || b.bot() == null || BotSocialLife.inParty(b.bot(), speaker) || !camping(b.bot())) {
            return false;
        }
        giveUp(b.avoid, b.bot().getMapId(), BotClock.now());
        BotSocialLife.say(b.bot(), speaker, chat, BotSocialLife.pick(GO_AHEAD, Bot.rng()), "yielded the map to a real player");
        return true;
    }

    /** The bot is holding a boss map: a live boss is on it. */
    private static boolean camping(Character bot) {
        return bot.getMap().getAllMonsters().stream().anyMatch(m -> m.isBoss() && m.isAlive());
    }

    /** Sweep: a real player already hitting a field boss here has it; every other bot on the map leaves it to him, once. */
    static void bossFirst(Character p, List<Bot> here) {
        long now = BotClock.now();
        boolean his = false;
        for (Monster m : p.getMap().getAllMonsters()) {
            his |= m.isBoss() && m.isAlive() && m.damageTaken().getOrDefault(p.getId(), 0L) > 0;
        }
        if (!his) {
            return;
        }
        for (Bot b : here) {
            Character c = b.bot();
            if (c != null && !BotSocialLife.inParty(c, p) && b.avoid.getOrDefault(c.getMapId(), 0L) <= now) {
                giveUp(b.avoid, c.getMapId(), now);
                if (Bot.rng().nextInt(100) < 40) {
                    BotVoice.map(c, p, BotSocialLife.pick(GO_AHEAD, Bot.rng()));
                }
            }
        }
    }
}
