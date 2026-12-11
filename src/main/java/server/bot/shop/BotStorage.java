package server.bot.shop;

import client.Character;
import client.Client;
import client.inventory.InventoryType;
import client.inventory.Item;
import client.processor.npc.StorageProcessor;
import provider.Data;
import provider.DataProviderFactory;
import provider.wz.WZFiles;
import server.ItemInformationProvider;
import server.Storage;
import server.bot.BotActs;
import server.bot.BotPackets;
import server.maps.MapObject;
import server.maps.MapObjectType;
import server.life.NPC;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.ToIntFunction;

/** The storage NPC through the real storage packets and its own fee: valuables he cannot carry wait there instead of going to an NPC for a fraction, and come back when the bag has room. */
public final class BotStorage {
    static final int MIN_LEVEL = 15;
    /** Spare slots above the shop-visit room he needs before he takes anything out, so a withdrawal never jams the bag again. */
    static final int SPARE = 2;
    /** Most items taken out on one visit. */
    static final int TAKE = 3;
    private static final InventoryType[] TABS = {InventoryType.EQUIP, InventoryType.USE, InventoryType.SETUP, InventoryType.ETC};
    private static final Map<Integer, Boolean> KEEPERS = new ConcurrentHashMap<>();
    /** The storage NPC on his map (0 = none); tests swap it. */
    static volatile ToIntFunction<Character> keeper = BotStorage::find;

    private BotStorage() {
    }

    static int find(Character bot) {
        for (MapObject o : bot.getMap().getMapObjects()) {
            if (o.getType() == MapObjectType.NPC && o instanceof NPC n && KEEPERS.computeIfAbsent(n.getId(), BotStorage::isKeeper)) {
                return n.getId();
            }
        }
        return 0;
    }

    private static boolean isKeeper(int npcId) {
        Data npc = DataProviderFactory.getDataProvider(WZFiles.NPC).getData(npcId + ".img");
        return npc != null && npc.getChildByPath("info/trunkPut") != null;
    }

    /** Stores the least valuable of his valuables in this tab that he does not wear soon (not at `keep`), and says whether a slot freed. */
    static boolean stash(Character bot, InventoryType t, Set<Short> keep) {
        int npc = bot.getLevel() < MIN_LEVEL || bot.getStorage() == null ? 0 : keeper.applyAsInt(bot);
        if (npc == 0) {
            return false;
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        int job = bot.getJob().getId();
        Item pick = null;
        long lowest = 0;
        for (Item it : bot.getInventory(t)) {
            long v = BotValue.value(it, job) * Math.max(1, it.getQuantity());
            if (!keep.contains(it.getPosition()) && BotValue.fate(bot, it) == BotValue.Fate.KEEP && !it.isUntradeable() && !ii.isCash(it.getItemId())
                    && !ii.isQuestItem(it.getItemId()) && !ii.isPartyQuestItem(it.getItemId()) && (pick == null || v < lowest)) {
                pick = it;
                lowest = v;
            }
        }
        if (pick == null) {
            return false;
        }
        Client c = bot.getClient();
        bot.getStorage().sendStorage(c, npc);
        short slot = pick.getPosition();
        StorageProcessor.storageAction(BotPackets.in(BotActs.storageStore(slot, pick.getItemId(), pick.getQuantity())), c);
        close(bot);
        return bot.getInventory(t).getItem(slot) != pick;
    }

    /** Takes his best stored valuables back while the bag has room beyond what a shop visit needs; the stall lists them next. */
    static int withdraw(Character bot) {
        Storage storage = bot.getStorage();
        int npc = bot.getLevel() < MIN_LEVEL || storage == null || storage.getItems().isEmpty() ? 0 : keeper.applyAsInt(bot);
        if (npc == 0) {
            return 0;
        }
        int job = bot.getJob().getId();
        int taken = 0;
        for (InventoryType t : TABS) {
            int spare = bot.getInventory(t).getNumFreeSlot() - BotSupply.ROOM - SPARE;
            List<Item> held = new ArrayList<>(storage.getItems().stream().filter(it -> it.getInventoryType() == t).toList());
            held.sort(Comparator.comparingLong((Item it) -> BotValue.value(it, job) * Math.max(1, it.getQuantity())).reversed());
            for (int i = 0; i < held.size() && i < spare && taken < TAKE; i++) {
                storage.sendStorage(bot.getClient(), npc);
                int index = storage.getItems().indexOf(held.get(i));
                if (index >= 0) {
                    StorageProcessor.storageAction(BotPackets.in(BotActs.storageTakeOut(t.getType(), index)), bot.getClient());
                    taken++;
                }
            }
        }
        close(bot);
        return taken;
    }

    private static void close(Character bot) {
        StorageProcessor.storageAction(BotPackets.in(BotActs.storageClose()), bot.getClient());
    }
}
