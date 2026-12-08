package client.command.commands.gm2;

import client.Client;
import client.command.Command;
import server.bot.Bot;

public class BotCommand extends Command {
    {
        setDescription("Spawn or remove your companion bot. Usage: !bot on|off");
    }

    @Override
    public void execute(Client c, String[] params) {
        if (params.length != 1 || !(params[0].equals("on") || params[0].equals("off"))) {
            c.getPlayer().yellowMessage("Syntax: !bot on|off");
        } else if (params[0].equals("on")) {
            String err = Bot.spawn(c.getPlayer());
            c.getPlayer().yellowMessage(err != null ? err : "Bot is on.");
        } else {
            Bot.despawn(Bot.BOT_CHAR_ID);
            c.getPlayer().yellowMessage("Bot is off.");
        }
    }
}
