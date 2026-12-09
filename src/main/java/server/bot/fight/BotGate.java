package server.bot.fight;

import client.Disease;

import java.util.function.Predicate;

/** What the client lets a player do under the mob-skill debuffs the server put on him. */
public final class BotGate {
    public enum Action { MOVE, JUMP, ATTACK, SKILL }

    private BotGate() {
    }

    /** Stun: nothing. Seal: no skills, basic attack stays. Weakness: no jump. */
    public static boolean can(Action a, Predicate<Disease> has) {
        if (has.test(Disease.STUN)) {
            return false;
        }
        return switch (a) {
            case SKILL -> !has.test(Disease.SEAL);
            case JUMP -> !has.test(Disease.WEAKEN);
            default -> true;
        };
    }

    /** Reverse-input (confuse) swaps the left / right keys he holds. */
    public static int keys(int keys, int left, int right, boolean confused) {
        if (!confused || (keys & (left | right)) == 0) {
            return keys;
        }
        return (keys & ~(left | right)) | ((keys & left) != 0 ? right : 0) | ((keys & right) != 0 ? left : 0);
    }
}
