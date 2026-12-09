package server.bot;

import server.bot.fight.BotFight;

import client.BuffStat;
import client.Character;
import client.inventory.Equip;
import client.inventory.InventoryType;
import client.inventory.Item;

import net.opcodes.RecvOpcode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** Records what real players' clients send (combat, damage taken, regen, potions) to logs/combat-truth.log as TSV, to check the bot against. */
public final class BotTruth {
    public static final Path FILE = Path.of("logs", "combat-truth.log");
    public static final Path PACKETS = Path.of("logs", "client-truth.log");
    private static final Map<Integer, Long> LAST_HEAL = new ConcurrentHashMap<>();

    private static final java.util.Set<Integer> WHOLE = java.util.stream.Stream.of(RecvOpcode.ITEM_MOVE, RecvOpcode.USE_UPGRADE_SCROLL,
            RecvOpcode.NPC_SHOP, RecvOpcode.PLAYER_INTERACTION, RecvOpcode.USE_CHAIR, RecvOpcode.CANCEL_CHAIR, RecvOpcode.FACE_EXPRESSION,
            RecvOpcode.SPAWN_PET, RecvOpcode.MOVE_PET, RecvOpcode.PET_LOOT, RecvOpcode.PET_FOOD, RecvOpcode.PET_AUTO_POT,
            RecvOpcode.CASHSHOP_OPERATION).map(RecvOpcode::getValue).collect(java.util.stream.Collectors.toSet());

    private BotTruth() {
    }

    public static boolean real(Character c) {
        return c != null && !(c.getClient() instanceof BotClient) && System.getProperty("surefire.test.class.path") == null;
    }

    /** Columns after the timestamp: kind first, then its fields. */
    public static void log(String... cols) {
        append(FILE, cols);
    }

    /** Every packet a real client sends: opcode name, payload length (after the opcode), first 32 bytes in hex (all of a MOVE_PLAYER or attack), map. */
    public static void packet(Character c, int opcode, byte[] payload) {
        if (!real(c)) {
            return;
        }
        StringBuilder hex = new StringBuilder();
        boolean whole = opcode == RecvOpcode.MOVE_PLAYER.getValue() || opcode == RecvOpcode.CLOSE_RANGE_ATTACK.getValue()
                || opcode == RecvOpcode.RANGED_ATTACK.getValue() || opcode == RecvOpcode.MAGIC_ATTACK.getValue()
                || WHOLE.contains(opcode);
        int shown = whole ? payload.length : Math.min(32, payload.length);
        for (int i = 0; i < shown; i++) {
            hex.append(String.format("%02X", payload[i]));
        }
        String name = String.valueOf(opcode);
        for (RecvOpcode o : RecvOpcode.values()) {
            if (o.getValue() == opcode) {
                name = o.name();
            }
        }
        append(PACKETS, name, String.valueOf(payload.length), hex.toString(), String.valueOf(c.getMapId()));
    }

    private static synchronized void append(Path file, String... cols) {
        try {
            Files.createDirectories(file.getParent());
            Files.writeString(file, System.currentTimeMillis() + "\t" + String.join("\t", cols) + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException ignored) {
        }
    }

    public static String stats(Character c) {
        return c.getTotalStr() + "," + c.getTotalDex() + "," + c.getTotalInt() + "," + c.getTotalLuk()
                + "," + c.getTotalWatk() + "," + c.getTotalMagic() + "," + BotFight.accuracy(c, BotFight.masterySkill(c, weaponId(c))[1]);
    }

    /** wdef,mdef,avoid summed over worn equipment. */
    public static String defense(Character c) {
        int w = 0, m = 0, a = 0;
        var worn = c.getInventory(InventoryType.EQUIPPED);
        for (Item it : worn == null ? List.<Item>of() : worn) {
            if (it instanceof Equip e) {
                w += e.getWdef();
                m += e.getMdef();
                a += e.getAvoid();
            }
        }
        return w + "," + m + "," + a;
    }

    public static String buffs(Character c) {
        StringBuilder sb = new StringBuilder();
        for (BuffStat s : BuffStat.values()) {
            Integer v = c.getBuffedValue(s);
            if (v != null) {
                sb.append(sb.length() > 0 ? "," : "").append(s.name()).append('=').append(v);
            }
        }
        return sb.toString();
    }

    public static String weapon(Character c) {
        var worn = c.getInventory(InventoryType.EQUIPPED);
        Item w = worn == null ? null : worn.getItem((short) -11);
        return String.valueOf(w == null ? 0 : w.getItemId());
    }

    /** Milliseconds since this character's previous heal tick (0 for the first). */
    public static long sinceLastHeal(Character c) {
        long now = System.currentTimeMillis();
        Long prev = LAST_HEAL.put(c.getId(), now);
        return prev == null ? 0 : now - prev;
    }


    private static int weaponId(Character c) {
        client.inventory.Item w = c.getInventory(client.inventory.InventoryType.EQUIPPED).getItem((short) -11);
        return w == null ? 0 : w.getItemId();
    }
}
