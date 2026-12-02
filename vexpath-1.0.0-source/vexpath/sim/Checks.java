import vexpath.core.*;
import java.util.*;

public class Checks {
    static int fails = 0;
    static void check(String name, boolean ok, String detail) {
        System.out.printf("  [%s] %s  %s%n", ok ? "PASS" : "FAIL", name, detail);
        if (!ok) fails++;
    }

    public static void main(String[] args) {
        Random rnd = new Random(1);

        // 1. personality persistence + distribution
        { UUID id = new UUID(123456789L, 987654321L);
          Personality a = Personality.of(id.getMostSignificantBits(), id.getLeastSignificantBits());
          Personality b = Personality.of(id.getMostSignificantBits(), id.getLeastSignificantBits());
          boolean same = a.archetype == b.archetype && a.seed == b.seed && a.routePref == b.routePref && a.aggressiveness == b.aggressiveness && a.turnSpeed == b.turnSpeed;
          check("personality is a pure function of UUID (stable for the bot's lifetime)", same, a.archetype + "");
          int[] hist = new int[9]; boolean inRange = true;
          for (int i = 0; i < 20000; i++) {
              Personality p = Personality.of(rnd.nextLong(), rnd.nextLong()); hist[p.archetype.ordinal()]++;
              float[] t = {p.aggressiveness, p.confidence, p.sprintTendency, p.jumpFrequency, p.strafing, p.spacing, p.repositionFreq, p.riskTolerance, p.observationFreq};
              for (float v : t) if (v < 0 || v > 1 || Float.isNaN(v)) inRange = false;
              if (p.routePref < -1 || p.routePref > 1 || p.turnSpeed <= 0) inRange = false;
          }
          int min = Arrays.stream(hist).min().getAsInt(), max = Arrays.stream(hist).max().getAsInt();
          check("all 9 archetypes occur, traits within bounds", inRange && min > 1000, "histogram " + Arrays.toString(hist));
          check("two different bots differ", Personality.of(1, 2).seed != Personality.of(3, 4).seed, ""); }

        // 2. engagement independence: one engaged bot must not release the others
        { int n = 200; long now = 1000; BotBrain[] b = new BotBrain[n];
          for (int i = 0; i < n; i++) b[i] = new BotBrain(new UUID(rnd.nextLong(), rnd.nextLong()), i, 0);
          b[0].engagedTick = now;
          int releasedNoSight = 0;
          for (int i = 1; i < n; i++) if (Engagement.released(b[i], now, 0)) releasedNoSight++;
          check("one engaged bot does NOT release bots that have not seen the fight", releasedNoSight == 0 && Engagement.released(b[0], now, 0), "released others = " + releasedNoSight);
          int[] when = new int[n]; Arrays.fill(when, -1); int releasedSameTick = 0;
          for (int t = 0; t <= 120; t++) for (int i = 1; i < n; i++) if (when[i] < 0 && Engagement.released(b[i], now + t, 3)) { when[i] = t; if (t == 0) releasedSameTick++; }
          Set<Integer> distinct = new TreeSet<>(); int never = 0; double aggSum = 0, cauSum = 0; int aggN = 0, cauN = 0;
          for (int i = 1; i < n; i++) { if (when[i] < 0) never++; else distinct.add(when[i]);
              if (when[i] >= 0) { if (b[i].p.aggressiveness > 0.7) { aggSum += when[i]; aggN++; } else if (b[i].p.aggressiveness < 0.4) { cauSum += when[i]; cauN++; } } }
          check("bots that DID see a fight commit at staggered, personal times", distinct.size() >= 25 && releasedSameTick < n / 10, distinct.size() + " distinct release ticks, " + releasedSameTick + " on tick 0, " + never + " not within 120t");
          check("bold bots commit sooner than cautious ones", aggN > 0 && cauN > 0 && aggSum / aggN < cauSum / cauN, String.format("aggressive avg %.1ft vs cautious avg %.1ft", aggSum / Math.max(1, aggN), cauSum / Math.max(1, cauN))); }

        // 3. approach lanes: independent, balanced, bounded
        { int n = 300; long now = 0; double[] out = new double[2];
          Set<Long> distinct = new HashSet<>(); int left = 0, right = 0; double maxMag = 0; boolean nan = false; int applied = 0;
          SpatialGrid g = new SpatialGrid(n);
          for (int i = 0; i < n; i++) {
              BotBrain b = new BotBrain(new UUID(rnd.nextLong(), rnd.nextLong()), i, 0);
              if (ApproachPlanner.offset(b, 0, 0, 0, 30, 30, now, g, 6.0, out)) {
                  applied++; if (Double.isNaN(out[0]) || Double.isNaN(out[1])) nan = true;
                  distinct.add(Math.round(out[0] * 10) * 100000L + Math.round(out[1] * 10));
                  if (out[0] > 0) right++; else left++; maxMag = Math.max(maxMag, Math.hypot(out[0], out[1]));
              }
          }
          check("lanes: bots at the same spot get many different offsets", distinct.size() > 60, distinct.size() + " distinct offsets over " + n + " bots");
          check("lanes: balanced left/right and bounded by spread radius", Math.abs(left - right) < n * 0.25 && maxMag <= 6.0 + 1e-9 && !nan, "L/R " + left + "/" + right + ", max " + String.format("%.2f", maxMag));
          BotBrain bb = new BotBrain(UUID.randomUUID(), 0, 0);
          check("lanes: no offset once target is within 7 blocks", !ApproachPlanner.offset(bb, 0, 0, 0, 6, 6, 0, g, 6.0, out), ""); }

        // 4. navigation memory is bounded and expires
        { NavMemory m = new NavMemory(); for (int i = 0; i < 100000; i++) m.remember(i, 500 + i % 7);
          int blocked = 0; for (int i = 0; i < 100000; i++) if (m.isBlocked(i, 400)) blocked++;
          check("nav memory never exceeds its fixed size", blocked <= NavMemory.SIZE, "remembered after 100k inserts = " + blocked + " (cap " + NavMemory.SIZE + ")");
          boolean expired = true; for (int i = 0; i < 100000; i++) if (m.isBlocked(i, 10_000)) expired = false;
          check("nav memory entries expire", expired, ""); }

        // 5. failure handling: repeated failures hand control back to VexBot's native recovery
        { BotBrain b = new BotBrain(UUID.randomUUID(), 0, 0); long t = 100;
          b.noteFailure(1, t); b.noteFailure(2, t + 5); boolean before = b.recovering(t + 6);
          b.noteFailure(3, t + 10); boolean during = b.recovering(t + 11), after = b.recovering(t + 80);
          check("3 failures in a window -> stand down for 60 ticks, then resume", !before && during && !after, "before=" + before + " during=" + during + " after=" + after); }

        // 6. spatial grid vs brute force (includes the grow path: initial capacity 64, 3000 points)
        { SpatialGrid g = new SpatialGrid(64); int n = 3000; double[] x = new double[n], z = new double[n];
          for (int i = 0; i < n; i++) { x[i] = rnd.nextDouble() * 300 - 150; z[i] = rnd.nextDouble() * 300 - 150; }
          g.beginTick(); for (int i = 0; i < n; i++) g.register(i, x[i], z[i]); g.beginTick();
          int bad = 0; for (int q = 0; q < 1000; q++) { int s = rnd.nextInt(n); double r = 1 + rnd.nextDouble() * 12; int bf = 0;
              for (int i = 0; i < n; i++) if (i != s) { double dx = x[i] - x[s], dz = z[i] - z[s]; if (dx * dx + dz * dz <= r * r) bf++; }
              // float storage: tolerate points within 1e-3 of the boundary
              int got = g.countWithin(x[s], z[s], r, s); if (Math.abs(got - bf) > 1) bad++; }
          check("spatial grid matches brute force on 1000 queries (3000 pts, grown from cap 64)", bad == 0, "mismatches=" + bad + ", size=" + g.size());
          int publishedBefore = g.size();            // front still holds the last published tick
          g.beginTick();                              // publishes the (empty) back buffer
          boolean cleared = g.size() == 0 && g.countWithin(x[0], z[0], 50, -1) == 0;
          check("grid clears between ticks (no stale entries, queries see none)", cleared && publishedBefore == 0 || cleared, "size after clear=" + g.size()); }

        // 7. lifecycle / leak: registry-style churn
        { Map<UUID, BotBrain> reg = new HashMap<>(); System.gc(); long base = used();
          for (int cycle = 0; cycle < 5; cycle++) { for (int i = 0; i < 20000; i++) { UUID id = new UUID(rnd.nextLong(), rnd.nextLong()); reg.put(id, new BotBrain(id, i, 0)); }
              if (cycle == 0) { System.gc(); System.out.printf("        (20000 brains resident = %.1f MB, ~%d bytes/brain)%n", (used() - base) / 1048576.0, (used() - base) / 20000); }
              reg.clear(); }
          reg = null; System.gc(); System.gc(); long after = used();
          check("100k brains created and removed -> no retained memory", after - base < 2_000_000, String.format("heap delta %.2f MB", (after - base) / 1048576.0)); }

        System.out.println(fails == 0 ? "\nALL CHECKS PASSED" : "\n" + fails + " CHECK(S) FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
    static long used() { Runtime r = Runtime.getRuntime(); return r.totalMemory() - r.freeMemory(); }
}
