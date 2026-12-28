package server;

import client.Character;
import client.Client;
import net.packet.Packet;
import net.server.world.World;
import server.maps.AbstractMapObject;
import server.maps.HiredMerchant;
import server.maps.PlayerShop;
import server.maps.PlayerShopItem;
import tools.PacketCreator;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** The MTS screen as a meso auction house over open player shops and hired merchants. */
public final class AuctionHouse {
    public static final int PAGE_SIZE = 16;
    private static final int LISTED_DAYS = 7;
    private static final Map<Integer, List<Listing>> SNAPSHOTS = new ConcurrentHashMap<>();

    public record Listing(AbstractMapObject shop, PlayerShopItem item, int slot, String seller) {
    }

    private AuctionHouse() {
    }

    public static List<Listing> listings(World w, int invType, String itemName, String seller) {
        List<Listing> out = new ArrayList<>();
        for (HiredMerchant hm : w.getActiveMerchants()) {
            collect(out, hm, hm.getItems(), hm.getOwner(), invType, itemName, seller);
        }
        for (PlayerShop ps : w.getActivePlayerShops()) {
            if (ps.isOpen()) {
                collect(out, ps, ps.getItems(), ps.getOwner().getName(), invType, itemName, seller);
            }
        }
        out.sort(Comparator.<Listing>comparingInt(l -> l.item().getItem().getItemId())
                .thenComparingInt(l -> l.item().getPrice()));
        return out;
    }

    private static void collect(List<Listing> out, AbstractMapObject shop, List<PlayerShopItem> items, String owner,
                                int invType, String itemName, String seller) {
        if (seller != null && !owner.toLowerCase().contains(seller.toLowerCase())) {
            return;
        }
        ItemInformationProvider ii = ItemInformationProvider.getInstance();
        for (int slot = 0; slot < items.size(); slot++) {
            PlayerShopItem p = items.get(slot);
            if (!p.isExist() || p.getBundles() <= 0) {
                continue;
            }
            if (invType != 0 && p.getItem().getInventoryType().getType() != invType) {
                continue;
            }
            if (itemName != null) {
                String n = ii.getName(p.getItem().getItemId());
                if (n == null || !named(n, itemName)) {
                    continue;
                }
            }
            out.add(new Listing(shop, p, slot, owner));
        }
    }

    /** Every searched word is in the name: "topwear luk" finds "Scroll for Topwear for LUK". */
    private static boolean named(String name, String search) {
        String n = name.toLowerCase();
        return Arrays.stream(search.toLowerCase().trim().split("\\s+")).allMatch(n::contains);
    }

    /** Rebuilds the character's snapshot; a listing's packet id is its index + 1 in this list. */
    public static List<Listing> build(Character chr, int type, String search, int cOi) {
        boolean any = search != null && !search.isEmpty();
        List<Listing> all = listings(chr.getWorldServer(), type, any && cOi != 0 ? search : null, any && cOi == 0 ? search : null);
        snapshot(chr, all);
        return all;
    }

    public static void snapshot(Character chr, List<Listing> l) {
        SNAPSHOTS.put(chr.getId(), l);
    }

    public static void drop(int chrId) {
        SNAPSHOTS.remove(chrId);
    }

    public static Packet page(Character chr, int tab, int type, int page, String search, int cOi) {
        List<Listing> all = tab == 1 ? build(chr, type, search, cOi) : List.of();
        int pages = (all.size() + PAGE_SIZE - 1) / PAGE_SIZE;
        String ends = LocalDate.now().plusDays(LISTED_DAYS).toString();
        List<MTSItemInfo> items = new ArrayList<>();
        for (int i = Math.max(page, 0) * PAGE_SIZE; i < Math.min(all.size(), (Math.max(page, 0) + 1) * PAGE_SIZE); i++) {
            Listing l = all.get(i);
            items.add(new MTSItemInfo(l.item().getItem().copy(), l.item().getPrice(), i + 1, 0, l.seller(), ends, 0));
        }
        return PacketCreator.sendMTS(items, tab, type, page, pages);
    }

    public static boolean buy(Client c, int id) {
        Character chr = c.getPlayer();
        List<Listing> all = SNAPSHOTS.get(chr.getId());
        if (all == null || id < 1 || id > all.size()) {
            return false;
        }
        Listing l = all.get(id - 1);
        if (l.shop() instanceof PlayerShop ps) {
            if (!ps.isOpen() || ps.getOwner().getId() == chr.getId() || !live(ps.getItems(), l)) {
                return false;
            }
            if (!ps.buy(c, l.slot(), (short) 1, true)) {
                return false;
            }
            ps.broadcast(PacketCreator.getPlayerShopItemUpdate(ps));
            return true;
        }
        if (l.shop() instanceof HiredMerchant hm) {
            if (!hm.isOpen() || hm.getOwnerId() == chr.getId() || !live(hm.getItems(), l)) {
                return false;
            }
            if (!hm.buy(c, l.slot(), (short) 1)) {
                return false;
            }
            hm.broadcastToVisitorsThreadsafe(PacketCreator.updateHiredMerchant(hm, chr));
            return true;
        }
        return false;
    }

    private static boolean live(List<PlayerShopItem> items, Listing l) {
        return l.slot() < items.size() && items.get(l.slot()) == l.item() && l.item().isExist() && l.item().getBundles() > 0;
    }
}
