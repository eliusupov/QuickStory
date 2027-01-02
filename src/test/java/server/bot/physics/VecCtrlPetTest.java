package server.bot.physics;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The pet against a real client's: the owner's recorded MOVE_PLAYER packets drive him, the pet must go where his recorded MOVE_PET packets say (logs/client-truth.log). */
class VecCtrlPetTest {
    private static final int WINDOW = 2040; // four packets

    /** One recorded fragment ending at `t`. */
    record Frag(long t, int type, int x, int y, int vx, int vy, int fh, int stance, int ms) {
    }

    private static List<Frag> read(byte[] b, int at, long end) {
        ByteBuffer in = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).position(at);
        int n = in.get();
        List<int[]> raw = new ArrayList<>();
        int sum = 0;
        for (int i = 0; i < n; i++) {
            int type = in.get(), x = 0, y = 0, vx = 0, vy = 0, fh = 0;
            if (type == 10) {
                in.get();
                continue;
            }
            switch (type) {
                case 1, 2, 6 -> {
                    vx = in.getShort();
                    vy = in.getShort();
                }
                case 3, 4, 7, 8, 9, 11 -> {
                    x = in.getShort();
                    y = in.getShort();
                    fh = in.getShort();
                }
                case 14 -> {
                    vx = in.getShort();
                    vy = in.getShort();
                    fh = in.getShort();
                }
                default -> {
                    x = in.getShort();
                    y = in.getShort();
                    vx = in.getShort();
                    vy = in.getShort();
                    fh = in.getShort();
                    if (type == 15) {
                        in.getShort();
                    }
                }
            }
            int stance = in.get(), ms = in.getShort();
            sum += ms;
            raw.add(new int[]{type, x, y, vx, vy, fh, stance, ms});
        }
        long t = end - sum;
        List<Frag> out = new ArrayList<>();
        for (int[] f : raw) {
            t += f[7];
            if (f[0] == 0 || f[0] == 1 || f[0] == 5 || f[0] == 15) {
                out.add(new Frag(t, f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7]));
            }
        }
        return out;
    }

    private static int[] at(List<Frag> l, long t, int[] hint) {
        int i = hint[0];
        while (i + 1 < l.size() && l.get(i).t() < t) {
            i++;
        }
        hint[0] = i;
        Frag b = l.get(i), a = i == 0 ? b : l.get(i - 1);
        double k = b.ms() == 0 ? 1 : Math.max(0, Math.min(1, 1 - (b.t() - t) / (double) b.ms()));
        return new int[]{(int) (a.x() + (b.x() - a.x()) * k), (int) (a.y() + (b.y() - a.y()) * k), b.vx(), b.vy(), b.fh(), b.stance(), b.t() < t ? 1 : 0};
    }

    /** He goes for a drop (a side key that is not toward his owner 80 px off), or leaves a rope (the side is the owner's last rope jump, not in the packets). */
    private static boolean elsewhere(List<Frag> owner, List<Frag> pet, int i) {
        int[] ho = {0};
        long end = pet.get(i).t() + WINDOW;
        for (int j = i; j < pet.size() && pet.get(j).t() - pet.get(j).ms() < end; j++) {
            Frag p = pet.get(j);
            int d = at(owner, p.t(), ho)[0] - p.x();
            if (p.fh() > 0 && Math.abs(p.vx()) > 30 && (p.stance() & ~1) == 2 && (Math.abs(d) < 60 || Integer.signum(d) != Integer.signum(p.vx())) || p.fh() < 0 && (p.stance() & ~1) == 6) {
                return true;
            }
        }
        return false;
    }

    /** The speed of the jump nearest in time, his own or the pet's. */
    private static int jumpSpeed(List<Frag> jumps, long t) {
        return jumps.stream().filter(j -> j.vy() <= -555 && j.vy() >= -683).min(java.util.Comparator.comparingLong(j -> Math.abs(j.t() - t))).map(j -> -j.vy()).orElse(555);
    }

    private static int fastest(List<Frag> l, long t) {
        return l.stream().filter(o -> o.fh() > 0 && o.t() > t - WINDOW && o.t() < t + 2 * WINDOW).mapToInt(o -> Math.abs(o.vx())).max().orElse(100);
    }

    /** One map's stretch: how far off the pet is after WINDOW ms, started from each recorded packet's end. */
    private static void replay(int map, List<Frag> owner, List<Frag> pet, List<Frag> jumps, List<Integer> errors) {
        BotPhysics.Field f = BotPhysics.load(map);
        for (int i = 0; i + 1 < pet.size(); i++) {
            Frag p = pet.get(i);
            if (p.type() != 0 || p.t() + WINDOW > pet.get(pet.size() - 1).t() || p.t() < owner.get(0).t()) {
                continue;
            }
            if (elsewhere(owner, pet, i)) {
                continue;
            }
            BotPhysics me = new BotPhysics(f);
            int speed = Math.max(fastest(owner, p.t()), fastest(pet, p.t()));
            me.setStats((int) Math.round(speed / 1.25), (int) Math.round(jumpSpeed(jumps, p.t()) / 5.55));
            VecCtrlUser u = me.ctrl();
            VecCtrlPet v = new VecCtrlPet(f.space, me, new int[]{1320, 1250}, p.x(), p.y());
            v.pfh = p.fh() > 0 ? f.space.getFoothold(p.fh()) : null;
            if (v.pfh != null) {
                v.zmass = v.pfh.zMass;
            }
            v.ladder = p.fh() < 0 ? f.space.getLadderOrRopeBySN(-p.fh()) : null;
            v.apVx = p.vx();
            v.apVy = p.vy();
            if (v.pfh != null) {
                v.setRelFromAbs(v.pfh);
            }
            v.inputX = (p.stance() & ~1) == 2 || p.fh() == 0 ? Integer.signum(p.vx()) : 0;
            int[] ho = {0}, hp = {i};
            owner.stream().filter(o -> o.fh() > 0 && o.t() - o.ms() <= p.t()).reduce((a, b) -> b).ifPresent(o -> u.zmass = f.space.getFoothold(o.fh()).zMass);
            int worst = 0;
            for (long t = p.t() + 30; t <= p.t() + WINDOW; t += 30) {
                int[] o = at(owner, t, ho);
                u.apX = o[0];
                u.apY = o[1];
                u.pfh = o[4] > 0 ? f.space.getFoothold(o[4]) : null;
                u.ladder = o[4] < 0 ? f.space.getLadderOrRopeBySN(-o[4]) : null;
                u.zmass = u.pfh != null ? u.pfh.zMass : u.ladder != null ? 0 : u.zmass;
                u.inputY = u.ladder == null || o[6] == 1 ? 0 : Integer.signum(at(owner, t + 30, new int[]{ho[0]})[1] - at(owner, t - 30, new int[]{0})[1]);
                u.inputX = o[6] == 1 ? 0 : Integer.signum(o[2]);
                v.step();
                int[] q = at(pet, t, hp);
                worst = Math.max(worst, Math.max(Math.abs(q[0] - (int) v.apX), q[4] > 0 && v.pfh != null ? Math.abs(q[1] - (int) v.apY) : 0));
            }
            errors.add(worst);
        }
    }

    @Test
    void goesWhereTheRecordedPetWent() throws Exception {
        List<Integer> errors = new ArrayList<>();
        int map = -1;
        List<Frag> owner = new ArrayList<>(), pet = new ArrayList<>(), jumps = new ArrayList<>();
        for (String l : Files.readAllLines(Path.of("src/test/resources/bot/pet-follow.tsv"))) {
            String[] s = l.split("\t");
            int m = Integer.parseInt(s[2]);
            if (m != map) {
                if (owner.size() > 1 && pet.size() > 1) {
                    replay(map, owner, pet, jumps, errors);
                }
                owner = new ArrayList<>();
                pet = new ArrayList<>();
                map = m;
            }
            byte[] b = HexFormat.of().parseHex(s[3]);
            for (Frag f : read(b, s[1].equals("P") ? 12 : 33, Long.parseLong(s[0]))) {
                (f.type() == 1 ? jumps : s[1].equals("P") ? pet : owner).add(f);
            }
        }
        replay(map, owner, pet, jumps, errors);
        int[] e = errors.stream().mapToInt(x -> x).sorted().toArray();
        assertTrue(e.length > 500, "windows compared: " + e.length);
        int median = e[e.length / 2], p75 = e[e.length * 3 / 4];
        assertTrue(median <= 6 && p75 <= 20, "px off two seconds later: median " + median + ", three quarters within " + p75);
    }

    @Test
    void standingCostsNothingToTheViewers() {
        BotPhysics me = new BotPhysics(BotPhysics.Field.of(new int[][]{{1, -1000, 0, 1000, 0, 0, 0}}, new int[0][], false, 1, null));
        me.place(0, 0);
        VecCtrlPet v = new VecCtrlPet(me.ctrl().space, me, new int[]{1_000_000, 1_000_000}, 30, 0);
        for (int i = 0; i < 17; i++) {
            v.step();
        }
        assertEquals(MovePath.SEND_MS, v.path.queued());
        assertNull(v.path.take(0, 0), "a pet that stands where it stood sends no packet, as the recorded one");
    }

    @Test
    void aBirdStaysAroundItsOwnerAtTheClientsFlySpeed() {
        BotPhysics.Field f = BotPhysics.Field.of(new int[][]{{1, -2000, 500, 2000, 500, 0, 0}}, new int[0][], false, 1, null);
        VecCtrlFlyer b = new VecCtrlFlyer(f.space, 0, 300);
        int far = 0, lo = 0, hi = 0;
        for (int i = 0; i < 4000; i++) {
            b.step(0, 300, false);
            assertTrue(Math.abs(b.vx()) <= 200.001, "fly speed " + b.vx());
            far = Math.max(far, Math.abs((int) b.y() - 300));
            lo = Math.min(lo, (int) b.x());
            hi = Math.max(hi, (int) b.x());
        }
        assertTrue(lo < -30 && lo > -120 && hi > 30 && hi < 120 && far < 120, "drifts about him: x " + lo + ".." + hi + ", y within " + far);
        double x = b.x();
        b.step(0, 300, true);
        assertEquals(x, b.x(), "it stops while it attacks");
        b.step(1000, 300, false);
        assertTrue(b.path.frags().stream().anyMatch(p -> p[0] == 4 && p[1] == 1000), "too far behind: a type 4 fragment at the owner");
    }
}
