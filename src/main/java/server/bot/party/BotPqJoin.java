package server.bot.party;

import client.Character;
import net.server.world.Party;
import server.bot.Bot;
import server.bot.BotRoster;
import server.bot.BotTalk;
import server.bot.brain.BotBrain;
import server.bot.brain.BotVoice;

import java.util.regex.Pattern;

/**
 * A real player's "join pq" in a PQ lobby town (Kerning City, Eos Tower 100th floor, Henesys Park): a lobby bot leads a quick party of lobby
 * bots, invites him, asks "ready?" and on his yes takes the party in (BotKpqLead, BotHpqLead, BotPqLead for Ludi and Orbis, as their bot runs). Any other party
 * call there ("R > pq", "lfm", "invite me") still makes him the leader (BotRecruit).
 */
public final class BotPqJoin {
    static final long ACCEPT_MS = BotRecruit.WAIT_MS; // behaviour: an invite he never takes ends it after this
    static final long READY_MS = 5 * 60_000L;          // behaviour: in the party, his "ready" is waited for this long
    static final long ASK_MS = 45_000;                 // behaviour: "ready?" again this often
    static final long SETUP_MS = ACCEPT_MS + READY_MS; // a join run's form takes this much longer than a bot run's

    static final Pattern JOIN = Pattern.compile("(?i)^(?!.*\\b(?:my|guild|family|alliance)\\b).*(?:\\bj+o+i+n+\\w*|\\bjion\\b|\\blet me in\\b|\\btake me\\b|\\bcount me in\\b|\\bcan i come\\b|\\badd me\\b[^.?!]*\\b[a-z]?pq\\b)");
    // Maple slang: "J > pq" / "want pq" / "lf pq" / "pq?" join; "R >", "lfm", "need 2 more", "inv me", "who wants" recruit; "S >" / "B >" trade
    static final Pattern WANT = Pattern.compile("(?i)^(?!.*(?:\\b(?:my|guild|family|alliance|who|anyone|anybody|any ?1|someone|somebody|lfm|recruit\\w*|more|inv|invite|wts|wtb|wtt|sell\\w*|buy\\w*)\\b|\\b[rsb]\\s*>|\\b(?:lf|need|looking for)\\s+\\d))"
            + ".*(?:\\bj\\s*>.*\\b(?:[a-z]?pq|party)\\b|\\b(?:want|wanna|wana|need|lf|lfg|looking for)\\b[^.?!]*\\b[a-z]?pq\\b|\\b(?:lf|lfg|looking for)\\s+(?:a |any )?(?:party|pt)\\b|^\\W*[a-z]?pq\\s*\\?+\\W*$)");
    private static final String NOT = "\\b(?:not|no|nah|nope|wait|sec|brb|later|hold on|afk)\\b";
    static final Pattern NOT_READY = Pattern.compile("(?i)" + NOT);
    static final Pattern READY = Pattern.compile("(?i)^(?!.*" + NOT + ").*\\b(?:ready|rdy|r|go+|gogo|start|yes|yea|yeah|ya|y|yep|yup|ok|okay|k|kk|sure|lets|let'?s)\\b");

    static final int WAIT = 0, GO = 1, END = 2;

    /** The player of a join run, as the leader's form step sees him. */
    static final class Wait {
        final Character player;
        volatile Character lead;
        volatile boolean ready, reinvite;
        volatile long askedAt, readyAt;
        long invitedAt, joinedAt;

        Wait(Character player) {
            this.player = player;
        }
    }

    private BotPqJoin() {
    }

    /** True = taken: his "join pq" in a lobby town, or his answer to a join run's "ready?" (a "wait" is no stay order then). */
    public static boolean heard(Character speaker, String text, BotBrain.Chat chat) {
        Wait w = waiting(speaker.getId());
        if (w != null && w.askedAt != 0 && w.readyAt == 0) {
            if (READY.matcher(text).find()) {
                w.ready = true;
                return true;
            }
            Character lead = w.lead;
            if (lead != null && NOT_READY.matcher(text).find()) {
                party(lead, "k, say ready when u are");
                return true;
            }
        }
        if (chat != BotBrain.Chat.MAP && chat != BotBrain.Chat.WHISPER || !(JOIN.matcher(text).find() || speaker.getParty() == null && WANT.matcher(text).find())) {
            return false;
        }
        int town = speaker.getMapId();
        String why;
        if (town == BotKpq.kerning()) {
            why = BotKpqLead.join(speaker, Bot.rng());
        } else if (town == BotLpq.TOWN) {
            why = BotLpqLead.RUN.join(speaker, Bot.rng());
        } else if (town == BotOpq.TOWN) {
            why = BotOpq.RUN.join(speaker, Bot.rng());
        } else if (town == BotHpq.PARK) {
            why = BotHpqLead.join(speaker, Bot.rng());
        } else {
            return false;
        }
        if (why == null || why.isEmpty()) {
            return true;
        }
        Bot near = nearest(speaker);
        if (near == null) {
            return false;
        }
        BotTalk.how("pq join: refused");
        BotVoice.map(near.bot, speaker, why);
        return true;
    }

    static Wait waiting(int playerId) {
        Wait w = BotKpqLead.waiting(playerId);
        w = w != null ? w : BotLpqLead.RUN.waiting(playerId);
        w = w != null ? w : BotOpq.RUN.waiting(playerId);
        return w != null ? w : BotHpqLead.waiting(playerId);
    }

    private static Bot nearest(Character to) {
        Bot best = null;
        double bestD = Double.MAX_VALUE;
        for (Bot b : BotRoster.on(to.getMap())) {
            double d = b.bot.getPosition().distanceSq(to.getPosition());
            if (d < bestD) {
                best = b;
                bestD = d;
            }
        }
        return best;
    }

    /** Why he cannot join this PQ now (in his words), "" = say nothing, null = he can. */
    static String why(Character p, int minLevel, String pq) {
        if (p.getLevel() < minLevel) {
            return "u need lvl " + minLevel + " for " + pq;
        }
        return p.getParty() != null ? "leave ur party first" : null;
    }

    /**
     * The leader's form step for a join run, once his bots are in the party: the invite, the wait for it, "ready?" and the wait for the yes.
     * GO once he said ready on the leader's map; END when he never comes, leaves or logs off.
     */
    static int step(Wait w, Bot lead, long now) {
        Character me = lead.bot, p = w.player;
        w.lead = me;
        Party party = me.getParty();
        if (party == null || !p.isLoggedin()) {
            return END;
        }
        if (party.getMemberById(p.getId()) == null) {
            if (w.joinedAt != 0 || p.getParty() != null) { // he left, or took another party
                return END;
            }
            if (w.invitedAt == 0 || w.reinvite) {
                w.reinvite = false;
                if (!BotRecruit.send(me, p)) {
                    return END;
                }
                if (w.invitedAt == 0) {
                    BotTalk.how("pq join: invited");
                    BotVoice.map(me, p, "ok inv sent, accept");
                }
                w.invitedAt = now;
            }
            return now - w.invitedAt > ACCEPT_MS ? END : WAIT;
        }
        if (w.joinedAt == 0) {
            w.joinedAt = now;
        }
        if (w.readyAt != 0) {
            return GO;
        }
        if (w.ready) {
            w.ready = false;
            if (p.getMapId() != me.getMapId()) {
                party(me, "come back here first");
                return WAIT;
            }
            w.readyAt = now;
            party(me, "ok lets go");
            return GO;
        }
        if (now - w.joinedAt > READY_MS) {
            party(me, "nvm, next time");
            return END;
        }
        if (w.askedAt == 0 || now - w.askedAt >= ASK_MS) {
            w.askedAt = now;
            party(me, "ready?");
        }
        return WAIT;
    }

    /** One line in party chat. */
    private static void party(Character me, String line) {
        BotVoice.deliver(me.getId(), line, 0, s -> {
            Party p = me.getParty();
            if (p != null && me.getWorldServer() != null) {
                me.getWorldServer().partyChat(p, s, me.getName());
            }
            BotTalk.emit(me, null, BotTalk.Kind.SAY, BotTalk.Chan.PARTY, 0, 0, 0, s, "pq join");
        });
    }
}
