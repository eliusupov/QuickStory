package client.command.commands.gm0;

import client.Character;
import client.Client;
import client.Job;
import client.JobAdvance;
import client.QuestGrants;
import client.command.Command;
import constants.id.NpcId;

import java.util.List;

public class JobAdvanceCommand extends Command {
    {
        setDescription("Advance to your next job when your level allows. Optional: @jobadvance <job>.");
    }

    @Override
    public void execute(Client c, String[] params) {
        Character chr = c.getPlayer();
        QuestGrants.Granted granted = QuestGrants.claim(chr);
        List<Job> options = JobAdvance.options(chr);
        if (options.isEmpty()) {
            chr.yellowMessage(JobAdvance.blocker(chr.getJob().getId()) + rewards(granted));
            return;
        }

        Job target = options.size() == 1 ? options.get(0) : null;
        if (params.length > 0) {
            target = JobAdvance.match(options, String.join(" ", params));
            if (target == null) {
                chr.yellowMessage("Pick one: " + String.join(", ", options.stream().map(JobAdvance::name).toList()));
                return;
            }
        }

        if (target == null) {
            c.getAbstractPlayerInteraction().openNpc(NpcId.MAPLE_ADMINISTRATOR, "jobAdvance");
            return;
        }
        String refusal = JobAdvance.advance(chr, target, granted);
        chr.yellowMessage(refusal != null ? refusal + rewards(granted) : "You are now a " + JobAdvance.name(target) + "." + rewards(granted));
    }

    private static String rewards(QuestGrants.Granted granted) {
        return granted.isEmpty() ? "" : " Quest rewards: " + granted + ".";
    }
}
