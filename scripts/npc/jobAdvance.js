/* @jobadvance: pick the job when there is a choice. Logic lives in client.JobAdvance. */

var status;
var target;

function start() {
    status = -1;
    action(1, 0, 0);
}

function action(mode, type, selection) {
    const JobAdvance = Java.type('client.JobAdvance');
    const Job = Java.type('client.Job');
    if (mode != 1) {
        cm.dispose();
        return;
    }
    status++;

    if (status == 0) {
        var options = JobAdvance.options(cm.getPlayer());
        if (options.isEmpty()) {
            cm.sendOk(JobAdvance.blocker(cm.getJobId()));
            cm.dispose();
            return;
        }
        var menu = "Which job do you want to advance to?#b";
        for (var i = 0; i < options.size(); i++) {
            menu += "\r\n#L" + options.get(i).getId() + "#" + JobAdvance.name(options.get(i)) + "#l";
        }
        cm.sendSimple(menu);
    } else if (status == 1) {
        target = Job.getById(selection);
        if (!JobAdvance.options(cm.getPlayer()).contains(target)) {
            cm.dispose();
            return;
        }
        cm.sendYesNo("Become a #b" + JobAdvance.name(target) + "#k? You can't change this choice afterwards.");
    } else {
        var refusal = JobAdvance.advance(cm.getPlayer(), target);
        cm.sendOk(refusal != null ? refusal : "You are now a #b" + JobAdvance.name(target) + "#k.");
        cm.dispose();
    }
}
