import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import vexpath.core.*;
import vexpath.mc.*;
import vexpath.mc.mixin.*;
import java.util.*;

/** Exercises RouteAdapter against a fake VexNav field in VexNav's REAL layout: 81 x H x 81, index=(y*81+z)*81+x. */
public class AdapterTest {
    static final int W = 81, H = 33, FEET = 16;
    static final ServerLevel LEVEL = new ServerLevel();
    static int tick = 1000;

    static class TField implements VexNavFieldAccess {
        int[] dist = new int[W * W * H], next = new int[W * W * H]; byte[] cls = new byte[W * W * H];
        int ox, oy, oz; BlockPos goal; long built;
        public int[] vexpath$dist() { return dist; } public int[] vexpath$next() { return next; } public byte[] vexpath$cls() { return cls; }
        public int vexpath$ox() { return ox; } public int vexpath$oy() { return oy; } public int vexpath$oz() { return oz; } public int vexpath$h() { return H; }
        public BlockPos vexpath$goal() { return goal; } public ServerLevel vexpath$level() { return LEVEL; } public long vexpath$builtTick() { return built; }
    }
    static int idx(int x, int y, int z) { return (y * W + z) * W + x; }
    static final int[] DX = {1, -1, 0, 0, 1, 1, -1, -1}, DZ = {0, 0, 1, -1, 1, -1, 1, -1}, CO = {10, 10, 10, 10, 14, 14, 14, 14};

    /** world: flat floor at feet y=64; one wall (2 thick, 2 high) spanning world x in [-20,20], z in [12,13]; goal at world (0,64,0) */
    static TField build(int ox, int oz) {
        TField f = new TField(); f.ox = ox; f.oy = 64 - FEET; f.oz = oz; f.built = tick; f.goal = new BlockPos(0, 64, 0);
        for (int x = 0; x < W; x++) for (int z = 0; z < W; z++) f.cls[idx(x, FEET - 1, z)] = 1;
        for (int wx = -20; wx <= 20; wx++) for (int wz = 12; wz <= 13; wz++) { int x = wx - ox, z = wz - oz; f.cls[idx(x, FEET, z)] = 1; f.cls[idx(x, FEET + 1, z)] = 1; }
        Arrays.fill(f.dist, Integer.MAX_VALUE); Arrays.fill(f.next, -1);
        int gx = 0 - ox, gz = 0 - oz;
        PriorityQueue<int[]> q = new PriorityQueue<>(Comparator.comparingInt(a -> a[0]));
        f.dist[idx(gx, FEET, gz)] = 0; q.add(new int[]{0, gx, gz});
        while (!q.isEmpty()) { int[] c = q.poll(); if (c[0] > f.dist[idx(c[1], FEET, c[2])]) continue;
            for (int k = 0; k < 8; k++) { int nx = c[1] + DX[k], nz = c[2] + DZ[k];
                if (nx < 1 || nz < 1 || nx >= W - 1 || nz >= W - 1 || f.cls[idx(nx, FEET, nz)] != 0) continue;
                if (DX[k] != 0 && DZ[k] != 0 && (f.cls[idx(c[1] + DX[k], FEET, c[2])] != 0 || f.cls[idx(c[1], FEET, c[2] + DZ[k])] != 0)) continue;
                int nd = c[0] + CO[k]; if (nd < f.dist[idx(nx, FEET, nz)]) { f.dist[idx(nx, FEET, nz)] = nd; q.add(new int[]{nd, nx, nz}); } } }
        for (int x = 1; x < W - 1; x++) for (int z = 1; z < W - 1; z++) { int d = f.dist[idx(x, FEET, z)]; if (d == Integer.MAX_VALUE || d == 0) continue;
            int bd = d, bi = -1; for (int k = 0; k < 8; k++) { int nx = x + DX[k], nz = z + DZ[k]; if (nx < 0 || nz < 0 || nx >= W || nz >= W) continue;
                if (DX[k] != 0 && DZ[k] != 0 && (f.cls[idx(x + DX[k], FEET, z)] != 0 || f.cls[idx(x, FEET, z + DZ[k])] != 0)) continue;
                int nd = f.dist[idx(nx, FEET, nz)]; if (nd < bd) { bd = nd; bi = idx(nx, FEET, nz); } }
            f.next[idx(x, FEET, z)] = bi; }
        return f;
    }

    static int fails = 0;
    static void check(String n, boolean ok, String d) { System.out.printf("  [%s] %s  %s%n", ok ? "PASS" : "FAIL", n, d); if (!ok) fails++; }

    public static void main(String[] a) {
        MinecraftServer server = new MinecraftServer();
        int n = 300; Random rnd = new Random(5);
        ServerPlayer[] bots = new ServerPlayer[n]; boolean[] done = new boolean[n]; Vec3[] wp = new Vec3[n]; long[] sig = new long[n];
        for (int i = 0; i < n; i++) { ServerPlayer p = new ServerPlayer(); p.lvl = LEVEL; p.px = rnd.nextInt(7) - 3 + 0.5; p.py = 64.0; p.pz = 38 + rnd.nextInt(5) + 0.5; bots[i] = p; }
        VexNavStatics.TEST_FIELDS.add(build(-40, -40));
        Vec3 goal = new Vec3(0.5, 64, 0.5);
        int overrides = 0, fallbacks = 0, badWp = 0, nonDownhill = 0, errors = 0, finished = 0; Set<Long> sigs = new HashSet<>();
        boolean swapped = false;
        for (int t = 0; t < 4000; t++) {
            tick++; VexPathRuntime.tick = tick; // emulate START_SERVER_TICK without a real server
            VexPathRuntime.GRID.beginTick(); VexPathRuntime.ENGAGED_GRID.beginTick(); VexPathRuntime.decisionsThisTick = 0;
            if (t == 150 && !swapped) { VexNavStatics.TEST_FIELDS.clear(); VexNavStatics.TEST_FIELDS.add(build(-37, -43)); swapped = true; } // rebuilt field, different origin
            boolean any = false;
            for (int i = 0; i < n; i++) { if (done[i]) continue; any = true; ServerPlayer p = bots[i];
                TField f = (TField) VexNavStatics.TEST_FIELDS.get(0);
                int cx = (int) Math.floor(p.px) - f.ox, cz = (int) Math.floor(p.pz) - f.oz;
                int dHere = f.dist[idx(cx, FEET, cz)];
                if (dHere <= 20) { done[i] = true; finished++; sigs.add(sig[i]); continue; }
                if (wp[i] == null || Math.hypot(wp[i].x - p.px, wp[i].z - p.pz) < 0.4) {
                    Vec3 w = null;
                    try { w = RouteAdapter.diversify(p, goal); } catch (Throwable e) { errors++; e.printStackTrace(); }
                    if (w != null) { overrides++;
                        int wx = (int) Math.floor(w.x) - f.ox, wz = (int) Math.floor(w.z) - f.oz;
                        if (f.cls[idx(wx, FEET, wz)] != 0 || f.cls[idx(wx, FEET + 1, wz)] != 0 || f.cls[idx(wx, FEET - 1, wz)] != 1 || Math.abs(w.y - 64.0) > 1e-9) badWp++;
                        if (f.dist[idx(wx, FEET, wz)] >= dHere) nonDownhill++;
                    } else { fallbacks++; int nx = f.next[idx(cx, FEET, cz)]; int x = nx % W, z = (nx / W) % W; w = new Vec3(f.ox + x + 0.5, 64, f.oz + z + 0.5); }
                    wp[i] = w; sig[i] = sig[i] * 31 + ((long) Math.floor(w.x) * 7919L + (long) Math.floor(w.z));
                }
                double dx = wp[i].x - p.px, dz = wp[i].z - p.pz, l = Math.hypot(dx, dz), m = Math.min(0.25, l); if (l > 1e-9) { p.px += dx / l * m; p.pz += dz / l * m; }
            }
            if (!any) break;
        }
        check("no exceptions escaped the adapter", errors == 0, "errors=" + errors);
        check("every override waypoint is a flat standable cell at feet level (no walls, no floating)", badWp == 0, "bad=" + badWp + " of " + overrides + " overrides");
        check("every override waypoint is strictly closer to the goal than the bot's own cell", nonDownhill == 0, "non-downhill=" + nonDownhill);
        check("all " + n + " bots reached the goal across a wall, including through a field rebuild with a shifted origin", finished == n, finished + "/" + n);
        check("adapter actually diversified (not just passing VexNav's step through)", overrides > fallbacks, "overrides=" + overrides + " fallbacks=" + fallbacks);
        check("bots took many distinct routes", sigs.size() > n / 3, sigs.size() + " distinct route signatures for " + n + " bots");
        check("brains created = bots, none leaked beyond that", VexPathRuntime.size() == n, "registry size=" + VexPathRuntime.size());
        for (ServerPlayer p : bots) VexPathRuntime.remove(p.getUUID());
        check("registry empty after all bots removed", VexPathRuntime.size() == 0, "size=" + VexPathRuntime.size());
        System.out.println(fails == 0 ? "\nADAPTER TEST PASSED" : "\n" + fails + " FAILED"); System.exit(fails == 0 ? 0 : 1);
    }
}
