package server.bot.life;

import constants.id.MapId;
import provider.Data;
import provider.DataProviderFactory;
import provider.DataTool;
import provider.wz.WZFiles;
import scripting.reactor.ReactorScriptManager;
import server.life.MonsterInformationProvider;
import server.maps.ReactorDropEntry;
import server.quest.Quest;

import java.awt.Point;
import java.awt.Rectangle;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Maple Island tutorial quests, read once from Quest.wz (Check, Act), the island's maps and the scripts: the 26 quests the server's real players have
 * completed, in the order they did them. A quest whose objective has no place to be done is left out.
 */
final class BotQuestChain {
    /** The quests in the order the real players (queststatus of Snag, Basher, Naruto) completed them; 1040 is started right after 1038 and turned in after 1045. */
    static final int[] IDS = {1031, 1021, 1032, 1033, 1034, 1036, 1009, 1010, 1011, 1012, 1013, 1014, 1015, 1037, 1038, 1008, 1020}; // owner: no Todd (1035), Yoona (1039), Bari (1045) or Mai (1041-1044), so no Biggs (1046, after Bari) or Lucas (1040, after Mai); Pio's boxes and chair last; Shanks takes him off

    /** A mob kill count or an item count a quest asks for. */
    record Obj(int id, int count) {
    }

    /**
     * One quest: its NPCs and the maps they stand on, what the end asks for (`mobs`, and `items` only mob drops or boxes give), and whether it also waits on
     * other quests. A scripted start or end is a conversation (QUEST_ACTION 4 / 5); `hpMin` is the HP the end script asks for and `eat` the items it lets him
     * recover with.
     */
    record Entry(int id, int startNpc, int endNpc, List<Integer> startMaps, List<Integer> endMaps, List<Obj> mobs, List<Obj> items, boolean needsQuests,
                 boolean scriptStart, boolean scriptEnd, int hpMin, List<Integer> eat) {
    }

    /** A reactor on a map whose break drops an item. */
    record Box(int map, int reactor) {
    }

    /** The Adventurer Training Center: the portal `portal` of map `from` (script entertraining) takes a player who has started `quest` to `map`. */
    record Training(int quest, int map, int from, String portal) {
    }

    /** `mobMaps`: mob id to the maps it spawns on; `itemMaps`: item id to the maps whose mobs drop it; `boxes`: item id to the reactors that drop it; `training`: map id to its entrance. */
    record Chain(List<Entry> entries, Map<Integer, List<Integer>> mobMaps, Map<Integer, List<Integer>> itemMaps, Map<Integer, List<Box>> boxes, Map<Integer, Training> training) {
    }

    private static final Pattern WARP = Pattern.compile("isQuestStarted\\((\\d+)\\)\\)\\s*\\{[^}]*?warp\\((\\d+)");
    private static final Pattern FRAME = Pattern.compile("<canvas name=\"0\" width=\"(\\d+)\" height=\"(\\d+)\">\\s*<vector name=\"origin\" x=\"(\\d+)\" y=\"(\\d+)\"");
    private static final Map<Integer, Rectangle> FRAMES = new java.util.concurrent.ConcurrentHashMap<>();
    private static final Pattern HP = Pattern.compile("getHp\\(\\)\\s*<\\s*(\\d+)");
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
                    chain = build(mob -> MonsterInformationProvider.getInstance().retrieveDrop(mob).stream().map(d -> d.itemId).toList(),
                            box -> ReactorScriptManager.getInstance().getDrops(box).stream().filter(d -> d.questid > 0).map(d -> d.itemId).toList());
                }
                c = chain;
            }
        }
        return c;
    }

    static Chain build(IntFunction<List<Integer>> mobDrops, IntFunction<List<Integer>> boxDrops) {
        Map<Integer, List<Integer>> npcMaps = new HashMap<>(), mobMaps = new HashMap<>(), itemMaps = new HashMap<>();
        Map<Integer, List<Box>> boxes = new HashMap<>();
        Map<Integer, Training> training = new HashMap<>();
        List<Integer> maps = new ArrayList<>(BotTravelMap.reach(MapId.MUSHROOM_TOWN, false, false).keySet().stream().filter(BotQuestChain::island).toList());
        maps.add(BotTravel.SHANKS.dest()); // Olaf, who ends 1046, stands in the harbour Shanks sails to
        for (int m : maps) {
            BotTravel.Node n = BotTravelMap.node(m);
            n.npcs().forEach(id -> put(npcMaps, id, m));
            n.mobs().forEach(id -> put(mobMaps, id, m));
            Data life = BotTravelMap.map(m);
            Data reactors = life == null ? null : life.getChildByPath("reactor");
            for (Data r : reactors == null ? List.<Data>of() : reactors) {
                int id = Integer.parseInt(DataTool.getString("id", r, "0").trim());
                for (int item : boxDrops.apply(id)) {
                    List<Box> at = boxes.computeIfAbsent(item, k -> new ArrayList<>());
                    Box box = new Box(m, id);
                    if (!at.contains(box)) {
                        at.add(box);
                    }
                }
            }
            Data portals = life == null ? null : life.getChildByPath("portal");
            for (Data p : portals == null ? List.<Data>of() : portals) {
                if ("entertraining".equals(DataTool.getString("script", p, ""))) {
                    trainingMaps(m, DataTool.getString("pn", p, ""), training);
                }
            }
        }
        training.forEach((map, t) -> BotTravelMap.node(map).mobs().forEach(id -> put(mobMaps, id, map)));
        mobMaps.forEach((mob, at) -> {
            for (int item : mobDrops.apply(mob)) {
                List<Integer> to = itemMaps.computeIfAbsent(item, k -> new ArrayList<>());
                at.stream().filter(m -> !to.contains(m)).forEach(to::add);
            }
        });
        Data check = DataProviderFactory.getDataProvider(WZFiles.QUEST).getData("Check.img");
        Data act = DataProviderFactory.getDataProvider(WZFiles.QUEST).getData("Act.img");
        List<Entry> entries = new ArrayList<>();
        for (int id : IDS) {
            Data q = check.getChildByPath(Integer.toString(id));
            Data s = q == null ? null : q.getChildByPath("0"), e = q == null ? null : q.getChildByPath("1");
            if (s == null) {
                continue;
            }
            int start = DataTool.getInt("npc", s, 0);
            int end = e == null || DataTool.getInt("npc", e, 0) == 0 ? start : DataTool.getInt("npc", e, 0);
            if (!npcMaps.containsKey(start) || !npcMaps.containsKey(end)) {
                continue;
            }
            Set<Integer> given = new LinkedHashSet<>(); // the quest's own start gives these: the bot already holds them
            Data gift = act.getChildByPath(id + "/0/item");
            if (gift != null) {
                gift.getChildren().stream().filter(i -> DataTool.getInt("count", i, 0) > 0).forEach(i -> given.add(DataTool.getInt("id", i, 0)));
            }
            List<Obj> mobs = objs(e == null ? null : e.getChildByPath("mob"), Set.of()), items = objs(e == null ? null : e.getChildByPath("item"), given);
            if (!mobs.stream().allMatch(o -> mobMaps.containsKey(o.id())) || !items.stream().allMatch(o -> itemMaps.containsKey(o.id()) || boxes.containsKey(o.id()))) {
                continue; // an objective with nowhere to do it
            }
            boolean scriptEnd = e != null && e.getChildByPath("endscript") != null;
            List<Integer> eat = new ArrayList<>();
            Data need = e == null ? null : e.getChildByPath("item");
            for (Data i : need == null ? List.<Data>of() : need) {
                if (DataTool.getInt("count", i, 0) <= 0) {
                    eat.add(DataTool.getInt("id", i, 0));
                }
            }
            entries.add(new Entry(id, start, end, npcMaps.get(start), npcMaps.get(end), mobs, items, e != null && e.getChildByPath("quest") != null,
                    s.getChildByPath("startscript") != null, scriptEnd, scriptEnd ? hpMin(id) : 0, eat));
        }
        return new Chain(List.copyOf(entries), mobMaps, itemMaps, boxes, training);
    }

    private static void put(Map<Integer, List<Integer>> to, int key, int map) {
        List<Integer> at = to.computeIfAbsent(key, k -> new ArrayList<>());
        if (!at.contains(map)) {
            at.add(map);
        }
    }

    /** The box a reactor's first frame covers around its position (Reactor.wz: the canvas and its origin), where a swing has to reach it; the reactor stats carry none for the island boxes. */
    static Rectangle frame(int reactor, Point at) {
        Rectangle f = FRAMES.computeIfAbsent(reactor, id -> {
            try {
                Matcher m = FRAME.matcher(Files.readString(WZFiles.REACTOR.getFile().resolve(String.format("%07d.img.xml", id))));
                return m.find() ? new Rectangle(-Integer.parseInt(m.group(3)), -Integer.parseInt(m.group(4)), Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2))) : new Rectangle(0, 0, 0, 0);
            } catch (IOException e) {
                return new Rectangle(0, 0, 0, 0);
            }
        });
        return new Rectangle(at.x + f.x, at.y + f.y, f.width, f.height);
    }

    /** What scripts/portal/entertraining.js warps each started quest to. */
    private static void trainingMaps(int from, String portal, Map<Integer, Training> out) {
        try {
            Matcher m = WARP.matcher(Files.readString(Path.of("scripts", "portal", "entertraining.js")));
            while (m.find()) {
                out.put(Integer.parseInt(m.group(2)), new Training(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)), from, portal));
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The HP below which the quest's end script refuses to complete it, 0 when it has no such check. */
    private static int hpMin(int quest) {
        try {
            Matcher m = HP.matcher(Files.readString(Path.of("scripts", "quest", quest + ".js")));
            return m.find() ? Integer.parseInt(m.group(1)) : 0;
        } catch (IOException e) {
            return 0;
        }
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
