package server.partyquest;

/** Tests of other packages: the prize pool's item ids. */
public final class KerningPqRewardTestAccess {
    private KerningPqRewardTestAccess() {
    }

    public static int[] pool() {
        return java.util.Arrays.stream(KerningPqReward.POOL).mapToInt(e -> e[0]).toArray();
    }
}
