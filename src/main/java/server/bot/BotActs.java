package server.bot;

import server.bot.move.BotBody;

import client.inventory.InventoryType;
import net.packet.ByteBufOutPacket;
import net.packet.OutPacket;

import java.util.List;

/**
 * The bodies (no opcode) a client sends for item moves, scrolls, NPC shops, trade / player shop, chairs, emotes and pets, laid out as the
 * server's own handlers read them. Builders marked "unconfirmed" were never recorded from the real client: handler read order only.
 */
public final class BotActs {
    /** Player interaction modes (PlayerInteractionHandler.Action). */
    static final int PI_CREATE = 0, PI_INVITE = 2, PI_DECLINE = 3, PI_VISIT = 4, PI_CHAT = 6, PI_EXIT = 0xA, PI_OPEN_STORE = 0xB,
            PI_SET_ITEMS = 0xF, PI_SET_MESO = 0x10, PI_CONFIRM = 0x11, PI_ADD_ITEM = 0x16, PI_BUY = 0x17;

    private BotActs() {
    }

    private static OutPacket out() {
        return new ByteBufOutPacket();
    }

    private static OutPacket mode(int m) {
        OutPacket o = out();
        o.writeByte(m);
        return o;
    }

    /** Double-click on an NPC: NPCTalkHandler reads the object id. */
    public static OutPacket npcTalk(int oid) {
        OutPacket o = out();
        o.writeInt(oid);
        return o;
    }

    /** DAMAGE_REACTOR as the v84 client sends it after a swing at a reactor (logs/client-truth.log): object id, 0, stance, 0, the swing's hit delay in ms, skill 0. */
    public static OutPacket reactorHit(int oid, int stance, int delayMs) {
        OutPacket o = out();
        o.writeInt(oid);
        o.writeInt(0);
        o.writeShort(stance);
        o.writeShort(0);
        o.writeShort(delayMs);
        o.writeInt(0);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket equip(int tick, short src, short eqSlot, boolean cash) {
        return itemMove(tick, InventoryType.EQUIP, src, (short) (cash ? eqSlot - 100 : eqSlot), (short) 1);
    }

    // unconfirmed: handler read order only
    public static OutPacket unequip(int tick, short eqSlot, short dst) {
        return itemMove(tick, InventoryType.EQUIP, eqSlot, dst, (short) 1);
    }

    // unconfirmed: handler read order only
    public static OutPacket move(int tick, InventoryType type, short src, short dst) {
        return itemMove(tick, type, src, dst, (short) 1);
    }

    // unconfirmed: handler read order only (MesoDropHandler: tick, mesos)
    public static OutPacket mesoDrop(int tick, int mesos) {
        OutPacket o = out();
        o.writeInt(tick);
        o.writeInt(mesos);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket drop(int tick, InventoryType type, short src, short qty) {
        return itemMove(tick, type, src, (short) 0, qty);
    }

    private static OutPacket itemMove(int tick, InventoryType type, short src, short dst, short qty) {
        OutPacket o = out();
        o.writeInt(tick);
        o.writeByte(type.getType());
        o.writeShort(src);
        o.writeShort(dst);
        o.writeShort(qty);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket scroll(int tick, short scrollSlot, short equipSlot, boolean whiteScroll) {
        OutPacket o = out();
        o.writeInt(tick);
        o.writeShort(scrollSlot);
        o.writeShort(equipSlot);
        o.writeShort(whiteScroll ? 2 : 0);
        return o;
    }

    /** Recorded: 13 bytes `00 0A00 E06E1F00 E803 02000000`; the handler ignores the trailing int, its meaning is unconfirmed (recorded as 2). */
    public static OutPacket shopBuy(short slot, int itemId, short qty) {
        OutPacket o = out();
        o.writeByte(0);
        o.writeShort(slot);
        o.writeInt(itemId);
        o.writeShort(qty);
        o.writeInt(2);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket shopSell(short slot, int itemId, short qty) {
        OutPacket o = out();
        o.writeByte(1);
        o.writeShort(slot);
        o.writeInt(itemId);
        o.writeShort(qty);
        return o;
    }

    /** StorageProcessor modes: 5 store (slot, item, quantity), 4 take out (tab, index in the storage), 8 close. */
    public static OutPacket storageStore(short slot, int itemId, short qty) {
        OutPacket o = out();
        o.writeByte(5);
        o.writeShort(slot);
        o.writeInt(itemId);
        o.writeShort(qty);
        return o;
    }

    public static OutPacket storageTakeOut(int tab, int index) {
        OutPacket o = out();
        o.writeByte(4);
        o.writeByte(tab);
        o.writeByte(index);
        return o;
    }

    public static OutPacket storageClose() {
        OutPacket o = out();
        o.writeByte(8);
        return o;
    }

    /** The gather button: InventoryMergeHandler reads the timestamp, then the tab. */
    public static OutPacket merge(int tick, int tab) {
        OutPacket o = out();
        o.writeInt(tick);
        o.writeByte(tab);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket shopRecharge(short slot) {
        OutPacket o = out();
        o.writeByte(2);
        o.writeShort(slot);
        return o;
    }

    /** Mastery book (SkillBookHandler): tick, slot, item id. Unconfirmed: handler read order only. */
    public static OutPacket skillBook(int tick, short slot, int itemId) {
        OutPacket o = out();
        o.writeInt(tick);
        o.writeShort(slot);
        o.writeInt(itemId);
        return o;
    }

    /** Recorded: `03`. */
    public static OutPacket shopLeave() {
        return mode(3);
    }

    // unconfirmed: handler read order only
    public static OutPacket tradeCreate() {
        OutPacket o = mode(PI_CREATE);
        o.writeByte(3);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket tradeInvite(int cid) {
        OutPacket o = mode(PI_INVITE);
        o.writeInt(cid);
        return o;
    }

    /** Accepts a pending trade invite (no body). */
    // unconfirmed: handler read order only
    public static OutPacket tradeAccept() {
        return mode(PI_VISIT);
    }

    // unconfirmed: handler read order only
    static OutPacket tradeDecline() {
        return mode(PI_DECLINE);
    }

    // unconfirmed: handler read order only
    public static OutPacket tradeItem(InventoryType type, short pos, short qty, int tradeSlot) {
        OutPacket o = mode(PI_SET_ITEMS);
        o.writeByte(type.getType());
        o.writeShort(pos);
        o.writeShort(qty);
        o.writeByte(tradeSlot);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket tradeMeso(int meso) {
        OutPacket o = mode(PI_SET_MESO);
        o.writeInt(meso);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket tradeConfirm() {
        return mode(PI_CONFIRM);
    }

    // unconfirmed: handler read order only
    public static OutPacket tradeChat(String text) {
        OutPacket o = mode(PI_CHAT);
        o.writeString(text);
        return o;
    }

    /** Cancels a trade, closes a player shop. */
    // unconfirmed: handler read order only
    public static OutPacket miniRoomExit() {
        return mode(PI_EXIT);
    }

    /** `permitId` is the 514xxxx item in the CASH inventory; the 3 bytes after the description are unconfirmed (zeros). */
    // unconfirmed: handler read order only
    public static OutPacket shopCreate(String desc, int permitId) {
        OutPacket o = mode(PI_CREATE);
        o.writeByte(4);
        o.writeString(desc);
        o.writeByte(0);
        o.writeByte(0);
        o.writeByte(0);
        o.writeInt(permitId);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket shopAddItem(InventoryType type, short slot, short bundles, short perBundle, int price) {
        OutPacket o = mode(PI_ADD_ITEM);
        o.writeByte(type.getType());
        o.writeShort(slot);
        o.writeShort(bundles);
        o.writeShort(perBundle);
        o.writeInt(price);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket shopOpen() {
        OutPacket o = mode(PI_OPEN_STORE);
        o.writeByte(1);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket shopVisit(int oid) {
        OutPacket o = mode(PI_VISIT);
        o.writeInt(oid);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket shopBuyItem(int index, short qty) {
        OutPacket o = mode(PI_BUY);
        o.writeByte(index);
        o.writeShort(qty);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket useChair(int itemId) {
        OutPacket o = out();
        o.writeInt(itemId);
        return o;
    }

    /** -1 stands up, 0..seats-1 sits on the map seat. */
    // unconfirmed: handler read order only
    public static OutPacket cancelChair(int id) {
        OutPacket o = out();
        o.writeShort(id);
        return o;
    }

    /** Recorded only as 0 (the server ignores it); ids in BotMood. */
    public static OutPacket emote(int id) {
        OutPacket o = out();
        o.writeInt(id);
        return o;
    }

    /** Recorded: a zero, the portal's name, where he stands, where its target portal is. */
    public static OutPacket innerPortal(String name, int x, int y, int toX, int toY) {
        OutPacket o = out();
        o.writeByte(0);
        o.writeString(name);
        o.writeShort(x);
        o.writeShort(y);
        o.writeShort(toX);
        o.writeShort(toY);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket spawnPet(int tick, int cashSlot, boolean lead) {
        OutPacket o = out();
        o.writeInt(tick);
        o.writeByte(cashSlot);
        o.writeByte(0);
        o.writeByte(lead ? 1 : 0);
        return o;
    }

    /**
     * Recorded header (long SN with the pet id in the low int, origin x/y, then the fragments); the 9 trailing bytes the client sends after
     * the fragments (50 = 12 + 1 + 2 x 14 + 9 in a real 2-fragment packet) are unconfirmed, sent as zeros; the handler ignores them.
     */
    public static OutPacket movePet(int petId, int x, int y, List<int[]> frags) {
        OutPacket o = out();
        o.writeLong(petId);
        o.writeShort(x);
        o.writeShort(y);
        for (byte b : BotBody.encode(frags)) {
            o.writeByte(b);
        }
        for (int i = 0; i < 9; i++) {
            o.writeByte(0);
        }
        return o;
    }

    /** MOVE_DRAGON (v84 0xBA): the origin x/y, then the fragments; CVecCtrlDragon::EndUpdateActive writes nothing else (0x9ff057). */
    public static OutPacket moveDragon(int x, int y, List<int[]> frags) {
        OutPacket o = out();
        o.writeShort(x);
        o.writeShort(y);
        for (byte b : BotBody.encode(frags)) {
            o.writeByte(b);
        }
        return o;
    }

    /** MOVE_SUMMON (v84 0xB4): the summon's object id, the origin x/y, then the fragments (0xa0fd89). */
    public static OutPacket moveSummon(int oid, int x, int y, List<int[]> frags) {
        OutPacket o = out();
        o.writeInt(oid);
        o.writeShort(x);
        o.writeShort(y);
        for (byte b : BotBody.encode(frags)) {
            o.writeByte(b);
        }
        return o;
    }

    /** Recorded: petId, SN high int 0, fieldKey, tick, x, y, oid, crc, then `00 01 01` (the handler ignores crc and the last 3 bytes; their meaning is unconfirmed). */
    public static OutPacket petLoot(int petId, int fieldKey, int tick, int x, int y, int oid, int crc) {
        OutPacket o = out();
        o.writeInt(petId);
        o.writeInt(0);
        o.writeByte(fieldKey);
        o.writeInt(tick);
        o.writeShort(x);
        o.writeShort(y);
        o.writeInt(oid);
        o.writeInt(crc);
        o.writeByte(0);
        o.writeByte(1);
        o.writeByte(1);
        return o;
    }

    /** UseCashItemHandler: slot, item id (pet food needs nothing more). */
    public static OutPacket cashItem(short slot, int itemId) {
        OutPacket o = out();
        o.writeShort(slot);
        o.writeInt(itemId);
        return o;
    }

    // unconfirmed: handler read order only
    public static OutPacket petFood(int tick, short useSlot, int itemId) {
        OutPacket o = out();
        o.writeInt(tick);
        o.writeShort(useSlot);
        o.writeInt(itemId);
        return o;
    }

    /** Recorded (19 bytes): first byte = the pet id's low byte (every sample 0x1A, as in MOVE_PET), 8 zero bytes (the handler's long), tick, slot, itemId. */
    static OutPacket petAutoPot(int petByte, int tick, short slot, int itemId) {
        OutPacket o = out();
        o.writeByte(petByte);
        o.writeLong(0);
        o.writeInt(tick);
        o.writeShort(slot);
        o.writeInt(itemId);
        return o;
    }
}
