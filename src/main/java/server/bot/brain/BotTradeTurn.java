package server.bot.brain;

import client.Character;
import server.bot.brain.BotBrain.Action;

import java.util.Set;

/** One model turn for a trade-window line the rules could not place: the same {"tool","args","say"} contract as chat, the same validated tools. */
public final class BotTradeTurn {
    /** The tools a trade window may run; anything else the model picks is read as plain chat. */
    public static final Set<String> TOOLS = Set.of("quote", "offer", "counter", "accept_deal", "decline", "put_item", "put_mesos", "open_trade", "ask_clarify");

    private BotTradeTurn() {
    }

    /** tool: what the model chose (say for chat); spoken: the trade driver already said the line; ok: the code accepted the call. */
    public record Out(String tool, String say, boolean spoken, boolean ok) {
    }

    /** The model's move for his line, null when it is down, late, over budget or unusable. facts: what the server says about the deal. */
    public static Action ask(Character bot, Character speaker, String text, String facts) throws Exception {
        String system = "You are in a Maple Story trade window with a real player, played as a person. " + BotVoice.describe(bot.getId())
                + " Answer his last line with " + BotLlmShared.CHAT_MARK + " ({\"tool\",\"args\",\"say\"}). Tools here: say (chit-chat; the default), " + String.join(", ", TOOLS.stream().sorted().toList())
                + ". Use a trade tool only when his line asks for exactly that; a price you name must be one from FACTS or his own words, never your own. Keep the deal on its item. "
                + "FACTS (true, from the server): " + facts;
        String content = BotBrainLlm.ask(BotLlmGateway.Prio.TRADE, bot.getId() + "/" + speaker.getId(), BotBrainLlm.TRADE_MS, BotBrainLlm.TRADE_EFFORT, system, text, BotBrainLlm.SHORT_TOKENS);
        return BotBrainLlm.parse(content);
    }

    /** Runs the move through the validated tool path; a call the code refuses comes back as its rule line. */
    public static Out run(Character bot, Character speaker, Action a) {
        String say = BotBrainLlm.noCodeNames(a.say().strip());
        if (say.matches("(?is).*\\b(ai|bot|assistant|language model)\\b.*") || BotVoice.rejects(say)) {
            say = "";
        }
        if (!TOOLS.contains(a.action())) {
            return new Out("say", say, false, true);
        }
        BotTools.Out out = BotTools.run(new BotToolHands(bot, speaker), a, say);
        return new Out(a.action(), out.say() == null ? "" : out.say(), out.spoken(), !out.how().contains("invalid"));
    }
}
