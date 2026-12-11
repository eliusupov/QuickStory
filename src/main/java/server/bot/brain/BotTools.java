package server.bot.brain;

import server.bot.brain.BotBrain.Action;

import java.util.Set;

/**
 * The tools the model may call for a real player's line. Code validates every call against what the bot really has and can do (item in his bag, same map, party room, an open
 * trade window); an invalid call becomes a short rule line or a clarifying question, never silence and never a state change. Numbers in a trade reply come from the trade driver, not from the model.
 */
final class BotTools {
    static final Set<String> TOOLS = Set.of("invite_party", "accept_party", "leave_party", "add_buddy", "open_trade", "quote", "offer", "counter", "accept_deal",
            "decline", "put_item", "put_mesos", "ask_clarify");

    private BotTools() {
    }

    /** ok = false: the driver refused; line is what he says (may be empty: then a question is asked). */
    record Result(boolean ok, String reason, String line) {
    }

    /** The trade driver (BotDeal). Every method returns a Result and never throws. */
    interface Trade {
        Result openTrade();

        Result quote(int item, String variant);

        Result offer(int item, long mesos);

        Result counter(long mesos);

        Result acceptDeal();

        Result decline(String reason);

        Result putItem(int item, int qty);

        Result putMesos(long mesos);

        Result askClarify(String slot);
    }

    /** What the bot really has and can do right now; tests stub it. */
    interface Hands {
        boolean sameMap();

        boolean busy();

        boolean speakerInParty();

        boolean botInParty();

        boolean partyRoom();

        boolean pendingInvite();

        boolean invite();

        boolean acceptInvite();

        boolean leaveParty();

        boolean addBuddy();

        /** Item id of a bag item named or numbered like this, else -1 (give_item keeps its own bag check in BotBrain). */
        int bagItem(String nameOrId);

        int have(int itemId);

        /** Item id of a catalog item named like this (what he may quote or buy), else -1. */
        int catalogItem(String name);

        /** The trade driver, null while there is none: trade tools then answer with a rule line. */
        Trade trade();
    }

    /** say: his reply (the model's, or the rule line when the call was invalid); how: what to write in bot_talk.note; spoken: the trade driver already delivered say, the caller must not say it again. */
    record Out(String say, String how, boolean spoken) {
    }

    private static Out ok(String tool, String say) {
        return new Out(say, "llm tool=" + tool, false);
    }

    private static Out rule(String tool, String why, String line) {
        return new Out(line, "llm tool=" + tool + " invalid: " + why, false);
    }

    private static Out driver(String tool, String why, String line) {
        return new Out(line, "llm tool=" + tool + (why == null ? "" : " invalid: " + why), true);
    }

    static Out run(Hands h, Action a, String say) {
        String t = a.action();
        switch (t) {
            case "invite_party":
                if (!h.sameMap()) {
                    return rule(t, "far", "where r u");
                }
                if (h.busy()) {
                    return rule(t, "busy", "busy rn, sry");
                }
                if (h.speakerInParty()) {
                    return rule(t, "he has a party", "u r already in a pt");
                }
                if (!h.partyRoom()) {
                    return rule(t, "no room", "my pt is full");
                }
                return h.invite() ? ok(t, say.isBlank() ? "inv sent" : say) : rule(t, "invite failed", "cant inv rn");
            case "accept_party":
                if (!h.pendingInvite()) {
                    return rule(t, "no invite", "inv me and ill join");
                }
                if (h.busy()) {
                    return rule(t, "busy", "busy rn, sry");
                }
                return h.acceptInvite() ? ok(t, say.isBlank() ? "ok joining" : say) : rule(t, "accept failed", "cant join rn");
            case "leave_party":
                if (!h.botInParty()) {
                    return rule(t, "no party", "im not in a pt");
                }
                return h.leaveParty() ? ok(t, say.isBlank() ? "ok bye" : say) : rule(t, "leave failed", "cant leave rn");
            case "add_buddy":
                return h.addBuddy() ? ok(t, say.isBlank() ? "added u" : say) : rule(t, "buddy failed", "cant add u rn");
            case "ask_clarify": {
                String q = a.arg().isBlank() ? say : a.arg();
                Trade tr = h.trade();
                Result r = tr == null ? null : tr.askClarify(q);
                if (r != null && r.ok() && !r.line().isBlank()) {
                    return driver(t, null, r.line());
                }
                return ok(t, q.isBlank() ? "wat do u mean?" : q);
            }
            default:
                return trade(h, a, say);
        }
    }

    private static Out trade(Hands h, Action a, String say) {
        String t = a.action();
        Trade tr = h.trade();
        if (tr == null) {
            return rule(t, "no trade driver", "trade me and ill look");
        }
        Result r;
        switch (t) {
            case "open_trade":
                r = tr.openTrade();
                break;
            case "accept_deal":
                r = tr.acceptDeal();
                break;
            case "decline":
                r = tr.decline(a.arg().isBlank() ? "no" : a.arg());
                break;
            case "counter": {
                long m = mesos(a.arg());
                if (m <= 0) {
                    return rule(t, "bad price: " + a.arg(), "how much?");
                }
                r = tr.counter(m);
                break;
            }
            case "put_mesos": {
                long m = mesos(a.arg());
                if (m <= 0) {
                    return rule(t, "bad amount: " + a.arg(), "how much?");
                }
                r = tr.putMesos(m);
                break;
            }
            case "quote":
            case "offer":
            case "put_item": {
                boolean mine = t.equals("put_item");
                int id = mine ? h.bagItem(a.arg()) : h.catalogItem(a.arg());
                if (id < 0) {
                    return rule(t, "unknown item: " + a.arg(), mine ? "which one? dont have that" : "which item?");
                }
                if (t.equals("quote")) {
                    r = tr.quote(id, a.arg("variant"));
                } else if (mine) {
                    r = tr.putItem(id, Math.max(1, Math.min(a.qty(), h.have(id))));
                } else {
                    long m = mesos(a.arg("price"));
                    if (m <= 0) {
                        return rule(t, "bad price: " + a.arg("price"), "how much?");
                    }
                    r = tr.offer(id, m);
                }
                break;
            }
            default:
                return rule(t, "unknown tool", "");
        }
        if (r.ok()) {
            return r.line().isBlank() ? ok(t, say) : driver(t, null, r.line());
        }
        Result q = r.line().isBlank() ? tr.askClarify(r.reason()) : null;
        String line = !r.line().isBlank() ? r.line() : q != null && q.ok() && !q.line().isBlank() ? q.line() : null;
        return line != null ? driver(t, r.reason(), line) : rule(t, r.reason(), say.isBlank() || say.matches("(?s).*\\d.*") ? "hm? what do u mean" : say);
    }

    /** "58k", "1.2m", "1,500,000", "half a mil" -> mesos; -1 when it is not an amount. */
    static long mesos(String s) {
        String x = s.toLowerCase().replace(",", "").strip().replaceAll("(?i)^half\\s*(?:a\\s*)?(?:mil|mill|million|m)$", "500k");
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d+(?:\\.\\d+)?)\\s*(k|m|mil|mill|million)?$").matcher(x);
        if (!m.find()) {
            return -1;
        }
        double n = Double.parseDouble(m.group(1)) * (m.group(2) == null ? 1 : m.group(2).equals("k") ? 1_000 : 1_000_000);
        return n < 1 || n > 2_000_000_000L ? -1 : Math.round(n);
    }
}
