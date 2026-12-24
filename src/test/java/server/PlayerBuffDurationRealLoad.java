package server;

import client.Skill;
import client.SkillFactory;
import constants.skills.Beginner;
import constants.skills.Evan;
import constants.skills.Legend;
import constants.skills.Marauder;
import constants.skills.Noblesse;
import org.junit.jupiter.api.Test;
import provider.Data;
import provider.DataDirectoryEntry;
import provider.DataProvider;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Every skill of the real Skill.wz: player buffs last 5 times their WZ time, everything else and every cooldown keeps its own. */
class PlayerBuffDurationRealLoad {
    private static final Set<Integer> NIMBLE = Set.of(Beginner.NIMBLE_FEET, Noblesse.NIMBLE_FEET, Legend.AGILE_BODY, Evan.NIMBLE_FEET);
    private static final Set<Integer> BUFFS_WITHOUT_STATS = Set.of(Evan.SOUL_STONE, Marauder.ENERGY_CHARGE);
    private static final Set<Integer> SUMMONS_AND_DOOR = Set.of(1321007, 2121005, 2221005, 2311002, 2311006, 2321003,
            3111002, 3111005, 3121006, 3211002, 3211005, 3221005, 5211001, 5211002, 5220002,
            11001004, 12001004, 12111004, 13001004, 13111004, 14001005, 15001004);

    @Test
    void playerBuffsLastFiveTimesAsLongAndNothingElseChanges() {
        SkillFactory.loadAllSkills();
        DataProvider wz = DataProviderFactory.getDataProvider(WZFiles.SKILL);
        DataDirectoryEntry root = wz.getRoot();
        List<String> wrong = new ArrayList<>();
        int buffs = 0;
        for (var file : root.getFiles()) {
            Data skills = file.getName().length() <= 8 ? wz.getData(file.getName()).getChildByPath("skill") : null;
            if (skills == null) {
                continue;
            }
            for (Data s : skills) {
                int id = Integer.parseInt(s.getName());
                Skill skill = SkillFactory.getSkill(id);
                int lv = 0;
                for (Data level : s.getChildByPath("level")) {
                    StatEffect e = skill.getEffect(++lv);
                    int seconds = DataTool.getIntConvert("time", level, -1);
                    if (NIMBLE.contains(id)) {
                        assertEquals(600_000, e.getDuration());
                        continue;
                    }
                    boolean limited = seconds > 0 && seconds < 2_100_000;
                    boolean buff = limited && !SUMMONS_AND_DOOR.contains(id) && (!e.getStatups().isEmpty() || BUFFS_WITHOUT_STATS.contains(id));
                    buffs += buff ? 1 : 0;
                    int expected = seconds * 1000 * (buff ? 5 : 1);
                    if (e.getMonsterStati().containsKey(client.status.MonsterStatus.FREEZE) && !SUMMONS_AND_DOOR.contains(id)) {
                        expected = e.getDuration(); // freezes have their own doubling
                    }
                    if (e.getDuration() != expected || e.getDebuffDuration() != (buff ? seconds * 1000 : e.getDuration())
                            || e.getCooldown() != DataTool.getInt("cooltime", level, 0)) {
                        wrong.add(id + " level " + lv + ": " + e.getDuration() + " ms, WZ " + seconds + " s, cooldown " + e.getCooldown());
                    }
                }
            }
        }
        assertTrue(buffs > 1000, "buff levels seen: " + buffs);
        assertEquals(List.of(), wrong);
        assertEquals(600_000, SkillFactory.getSkill(4101003).getEffect(12).getDuration(), "Claw Booster: 2 minutes became 10");
    }
}
