package server.bot.life;

import constants.id.MapId;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import server.life.MonsterInformationProvider;
import server.quest.Quest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;

/**
 * The Maple Island quests, read once from Quest.wz (Check, Act) and the island's maps: every quest an island NPC gives and takes that a bot can do
 * without a conversation script. `exit` is the highest level any of them allows (their lvmax).
 */
final class BotQuestChain {
    /** A mob kill count or an item count a quest asks for. */
    record Obj(int id, int count) {
    }

    /** One quest: its NPCs and the island maps they stand on, what the end asks for (`mobs`, and `items` that only mob drops give), and whether it also waits on other quests. */
    record Entry(int id, int startNpc, int endNpc, List<Integer> startMaps, List<Integer> endMaps, List<Obj> mobs, List<Obj> items, boolean needsQuests) {
    }

    /** `mobMaps`: mob id to the island maps it spawns on; `itemMaps`: item id to the island maps whose mobs drop it; both in the order a walk from Mushroom Town meets them. */
    record Chain(List<Entry> entries, int exit, Map<Integer, List<Integer>> mobMaps, Map<Integer, List<Integer>> itemMaps) {
    }

    private static final int MAPLE_ISLAND_AREA = 20; // Etc.wz/QuestCategory.img: 20 is "Maple Island"
    private static volatile Chain chain;

    private BotQuestChain() {
    }

    static boolean island(int mapId) {
        return mapId / 1_000_000 <= 2;
    }

    static Chain get() {
        Chain c = chain;
        if (c == null) {
            synchronized (BotQuestChain.class) {
                if (chain == null) {
                    chain = build(mob -> MonsterInformationProvider.getInstance().retrieveDrop(mob).stream().map(d -> d.itemId).toList());
                }
                c = chain;
            }
        }
        return c;
    }

    static Chain build(IntFunction<List<Integer>> drops) {
        Map<Integer, List<Integer>> npcMaps = new HashMap<>(), mobMaps = new HashMap<>(), itemMaps = new HashMap<>();
        for (int m : BotTravelMap.reach(MapId.MUSHROOM_TOWN, false, false).keySet()) {
            if (!island(m)) {
                continue;
            }
            BotTravel.Node n = BotTravelMap.node(m);
            n.npcs().forEach(id -> npcMaps.computeIfAbsent(id, k -> new ArrayList<>()).add(m));
            n.mobs().forEach(id -> mobMaps.computeIfAbsent(id, k -> new ArrayList<>()).add(m));
        }
        mobMaps.forEach((mob, maps) -> {
            for (int item : drops.apply(mob)) {
                List<Integer> at = itemMaps.computeIfAbsent(item, k -> new ArrayList<>());
                maps.stream().filter(m -> !at.contains(m)).forEach(at::add);
            }
        });
        Data check = DataProviderFactory.getDataProvider(WZFiles.QUEST).getData("Check.img");
        Data act = DataProviderFactory.getDataProvider(WZFiles.QUEST).getData("Act.img");
        List<Entry> entries = new ArrayList<>();
        int exit = 0;
        Data info = DataProviderFactory.getDataProvider(WZFiles.QUEST).getData("QuestInfo.img");
        for (Data q : check.getChildren()) {
            Data s = q.getChildByPath("0"), e = q.getChildByPath("1");
            int id = Integer.parseInt(q.getName());
            if (DataTool.getIntConvert(id + "/area", info, 0) != MAPLE_ISLAND_AREA) {
                continue;
            }
            int start = s == null ? 0 : DataTool.getInt("npc", s, 0);
            int end = e == null || DataTool.getInt("npc", e, 0) == 0 ? start : DataTool.getInt("npc", e, 0);
            if (!npcMaps.containsKey(start) || !npcMaps.containsKey(end) || s.getChildByPath("startscript") != null || e != null && e.getChildByPath("endscript") != null
                    || s.getChildByPath("normalAutoStart") != null || Quest.getInstance(id).isAutoStart() || Quest.getInstance(id).isAutoComplete()) {
                continue;
            }
            Set<Integer> given = new LinkedHashSet<>(); // the quest's own start gives these: the bot already holds them
            Data gift = act.getChildByPath(id + "/0/item");
            if (gift != null) {
                gift.getChildren().stream().filter(i -> DataTool.getInt("count", i, 0) > 0).forEach(i -> given.add(DataTool.getInt("id", i, 0)));
            }
            List<Obj> mobs = objs(e == null ? null : e.getChildByPath("mob"), Set.of()), items = objs(e == null ? null : e.getChildByPath("item"), given);
            if (!mobs.stream().allMatch(o -> mobMaps.containsKey(o.id())) || !items.stream().allMatch(o -> itemMaps.containsKey(o.id()))) {
                continue; // an objective with nowhere on the island to do it
            }
            exit = Math.max(exit, DataTool.getInt("lvmax", s, 0));
            entries.add(new Entry(id, start, end, npcMaps.get(start), npcMaps.get(end), mobs, items, e != null && e.getChildByPath("quest") != null));
        }
        entries.sort(java.util.Comparator.comparingInt(Entry::id));
        return new Chain(List.copyOf(entries), exit, mobMaps, itemMaps);
    }

    private static List<Obj> objs(Data d, Set<Integer> skip) {
        List<Obj> out = new ArrayList<>();
        if (d != null) {
            for (Data o : d.getChildren()) {
                int id = DataTool.getInt("id", o, 0), count = DataTool.getInt("count", o, 0);
                if (count > 0 && !skip.contains(id)) {
                    out.add(new Obj(id, count));
                }
            }
        }
        return out;
    }
}
