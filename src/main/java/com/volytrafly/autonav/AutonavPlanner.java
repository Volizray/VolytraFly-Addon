package com.volytrafly.autonav;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.PriorityQueue;

// detour planning for autonav
public final class AutonavPlanner {
    private AutonavPlanner() {}

    // world view the planner uses
    public interface Grid {
        boolean isChunkUnloaded(int chunkX, int chunkZ);

        // player fits here?
        boolean isPassable(int x, int y, int z, int clearance);

        // straight flight between the two cell centres is clear
        boolean lineClear(int x0, int y0, int z0, int x1, int y1, int z1);

        // cost of a cell when we're already stuck inside something
        int escapeCost(int x, int y, int z);

        // blocks short of the wanted height above ground
        default int groundDeficit(int x, int y, int z) {
            return 0;
        }

        // plan is stale, stop working on it
        default boolean cancelled() {
            return false;
        }

        default boolean outOfTime() {
            return false;
        }

        int minY();
        int maxY();
    }

    public enum Status {
        REACHED_DESTINATION,
        REACHED_FRONTIER,
        // out of budget, heads for the most promising cell
        BEST_EFFORT,
        SEALED,
        ESCAPING
    }

    // route ranks, best first
    public static final int RANK_DESTINATION = 0;
    // progresses, right side, not banned
    public static final int RANK_PREFERRED = 1;
    // retreats, wrong side or banned
    public static final int RANK_FALLBACK = 2;
    // out of budget, best guess
    public static final int RANK_BEST_EFFORT = 3;
    public static final int RANK_NONE = 4;

    // detour memory between plans
    public static final class Commit {
        public static final Commit NONE = new Commit(false, 0, 0, 0, 0, 0, false, false, 0, List.of());

        public final boolean active;
        public final double originX, originZ, destX, destZ;
        // 0 = unchosen, +1/-1 = side of the origin->dest line
        public final int side;
        public final boolean flipped;
        public final boolean bothFailed;
        // dead ends met on this side, flips at STRIKES_TO_FLIP
        public final int strikes;
        // {x, z, radius}
        public final List<double[]> bans;

        Commit(boolean active, double originX, double originZ, double destX, double destZ, int side,
               boolean flipped, boolean bothFailed, int strikes, List<double[]> bans) {
            this.active = active;
            this.originX = originX;
            this.originZ = originZ;
            this.destX = destX;
            this.destZ = destZ;
            this.side = side;
            this.flipped = flipped;
            this.bothFailed = bothFailed;
            this.strikes = strikes;
            this.bans = bans;
        }

        // start with known bans ({x, z, radius}), eg after a restart
        public static Commit seeded(double originX, double originZ, double destX, double destZ, List<double[]> bans) {
            return new Commit(true, originX, originZ, destX, destZ, 0, false, false, 0, List.copyOf(bans));
        }

        static Commit begin(double originX, double originZ, double destX, double destZ) {
            return new Commit(true, originX, originZ, destX, destZ, 0, false, false, 0, List.of());
        }

        Commit with(int side, boolean flipped, boolean bothFailed) {
            return new Commit(active, originX, originZ, destX, destZ, side, flipped, bothFailed,
                side == this.side ? strikes : 0, bans);
        }

        boolean matches(double dx, double dz) {
            return active && Math.abs(dx - destX) < 1.0 && Math.abs(dz - destZ) < 1.0;
        }

        // copy plus one more ban (oldest dropped past MAX_BANS)
        public Commit withBan(double x, double z, double radius) {
            if (!active) return this;
            ArrayList<double[]> next = new ArrayList<>(bans);
            next.add(new double[]{x, z, radius});
            while (next.size() > MAX_BANS) next.removeFirst();
            return new Commit(true, originX, originZ, destX, destZ, side, flipped, bothFailed, strikes + 1, List.copyOf(next));
        }
    }

    public static final int MAX_BANS = 8;

    public static final class Result {
        public final Status status;
        // start to end, start included
        public final List<int[]> cells;
        public final int expanded;
        // detour state afterwards
        public final Commit commit;
        public final int rank;
        // route to closest non-banned cell reached, whatever else it settled for
        public List<int[]> closest;

        Result(Status status, List<int[]> cells, int expanded, Commit commit, int rank) {
            this.status = status;
            this.cells = cells;
            this.expanded = expanded;
            this.commit = commit;
            this.rank = rank;
        }
    }

    private static final double HEURISTIC_WEIGHT = 2.0;
    private static final double LEVEL_BIAS = 0.05;
    private static final double GROUND_COST = 1.5;

    private static final class Node {
        final int x, y, z;
        double g, f, h;
        int ground;
        Node parent;
        boolean closed;
        boolean blocked;

        Node(int x, int y, int z) {
            this.x = x;
            this.y = y;
            this.z = z;
        }
    }

    private record Entry(Node node, double f) {}

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFFL) << 38 | ((long) z & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
    }

    private static final int CHECK_MASK = 255;

    private static final int[][] DIRECTIONS = {{1, 0, 0}, {-1, 0, 0}, {0, 0, 1}, {0, 0, -1}, {0, 1, 0}, {0, -1, 0}};

    // touches an unloaded chunk, so unknown world past it
    public static boolean isFrontier(Grid grid, int x, int z) {
        return isFrontier(grid, x, z, 1);
    }

    // same but looks this many blocks out (coarse cells)
    public static boolean isFrontier(Grid grid, int x, int z, int reach) {
        return grid.isChunkUnloaded((x + reach) >> 4, z >> 4)
            || grid.isChunkUnloaded((x - reach) >> 4, z >> 4)
            || grid.isChunkUnloaded(x >> 4, (z + reach) >> 4)
            || grid.isChunkUnloaded(x >> 4, (z - reach) >> 4);
    }

    // search tuning

    // coarse stage spacing, they run before the 1 block ones
    public static final int COARSE_STEP = 4;
    // how far the "near" stages can stray from flight height
    public static final int NEAR_BAND = 12;
    // this far behind start (toward dest) = retreat
    private static final double RETREAT_SLACK = 8.0;
    // this close to the origin-dest line = no side
    private static final double SIDE_DEAD_ZONE = 4.0;
    // four stages per pass, in order
    private static final int[] STAGE_STEP = {COARSE_STEP, COARSE_STEP, 1, 1};
    private static final int[] STAGE_BAND = {0, Integer.MAX_VALUE, NEAR_BAND, Integer.MAX_VALUE};
    private static final double[] STAGE_SHARE = {0.35, 0.25, 0.20, 1.0};
    // side with this many banned dead ends and nothing else gets dropped
    public static final int STRIKES_TO_FLIP = 2;

    // which frontiers are worth ending on, and which are last resorts
    private static final class Criteria {
        final boolean free;
        // nothing counts as worth ending on (see closestReachable)
        boolean never;
        final int side;
        final Commit commit;
        final double startX, startZ, towardX, towardZ, lineX, lineZ;

        Criteria(Commit commit, int side, boolean free, double startX, double startZ, double destX, double destZ) {
            this.commit = commit;
            this.side = side;
            this.free = free;
            this.startX = startX;
            this.startZ = startZ;
            double len = Math.max(Math.hypot(destX - startX, destZ - startZ), 1.0E-6);
            this.towardX = (destX - startX) / len;
            this.towardZ = (destZ - startZ) / len;
            double lineLen = Math.max(Math.hypot(destX - commit.originX, destZ - commit.originZ), 1.0E-6);
            this.lineX = (destX - commit.originX) / lineLen;
            this.lineZ = (destZ - commit.originZ) / lineLen;
        }

        boolean banned(double x, double z) {
            for (double[] ban : commit.bans) {
                if (Math.hypot(x - ban[0], z - ban[1]) <= ban[2]) return true;
            }
            return false;
        }

        // -1, 0 (on the line / no side) or +1
        int sideOf(double x, double z) {
            double cross = lineX * (z - commit.originZ) - lineZ * (x - commit.originX);
            return Math.abs(cross) < SIDE_DEAD_ZONE ? 0 : (cross > 0 ? 1 : -1);
        }

        boolean preferred(double x, double z) {
            if (never || banned(x, z)) return false;
            if (free) return true;
            double progress = (x - startX) * towardX + (z - startZ) * towardZ;
            if (progress < -RETREAT_SLACK) return false;
            if (side == 0) return true;
            int s = sideOf(x, z);
            return s == 0 || s == side;
        }
    }

    // result of one search
    private static final class Search {
        List<int[]> destination;     // route reaching the destination
        List<int[]> preferred;       // route to a preferred frontier
        List<int[]> fallback;
        List<int[]> bestEffort;
        boolean exhausted;
        int expanded;
    }

    private static Search search(Grid grid, int[] start, double destX, double destZ, double destY, double arrivalRadius,
                                 int levelY, int clearance, int maxNodes, int band, int step, Criteria criteria) {
        Search out = new Search();
        HashMap<Long, Node> nodes = new HashMap<>();
        PriorityQueue<Entry> open = new PriorityQueue<>(
            Comparator.comparingDouble((Entry e) -> e.f).thenComparingDouble(e -> e.node.h));

        Node startNode = new Node(start[0], start[1], start[2]);
        startNode.h = goalDistance(startNode, destX, destZ, destY);
        startNode.f = HEURISTIC_WEIGHT * startNode.h;
        nodes.put(key(start[0], start[1], start[2]), startNode);
        open.add(new Entry(startNode, startNode.f));

        Node bestEffort = null;
        double reach = arrivalRadius + (step > 1 ? step : 0);
        while (!open.isEmpty()) {
            Entry entry = open.poll();
            Node cur = entry.node;
            if (cur.closed || entry.f != cur.f) continue;
            cur.closed = true;

            if (cur.h <= reach) {
                out.destination = path(cur);
                return out;
            }
            // start doesn't count, only cells actually reached
            if (cur.parent != null && isFrontier(grid, cur.x, cur.z, step)) {
                if (criteria.preferred(cur.x + 0.5, cur.z + 0.5)) {
                    out.preferred = path(cur);
                    return out;
                }
                if (out.fallback == null) out.fallback = path(cur);
            }
            if (cur.parent != null && !criteria.banned(cur.x + 0.5, cur.z + 0.5)
                && (bestEffort == null || cur.h < bestEffort.h)) {
                bestEffort = cur;
            }

            if (++out.expanded > maxNodes) {
                if (bestEffort != null) out.bestEffort = path(bestEffort);
                return out;
            }
            // now and then check if the plan is still wanted
            if ((out.expanded & CHECK_MASK) == 0) {
                if (grid.cancelled()) return out;
                if (bestEffort != null && grid.outOfTime()) {
                    out.bestEffort = path(bestEffort);
                    return out;
                }
            }

            for (int[] d : DIRECTIONS) {
                int nx = cur.x + d[0] * step, ny = cur.y + d[1] * step, nz = cur.z + d[2] * step;
                if (ny < grid.minY() || ny > grid.maxY()) continue;
                if (band != Integer.MAX_VALUE && Math.abs(ny - levelY) > band && Math.abs(ny - start[1]) > band) continue;

                long k = key(nx, ny, nz);
                Node next = nodes.get(k);
                if (next == null) {
                    next = new Node(nx, ny, nz);
                    next.blocked = grid.isChunkUnloaded(nx >> 4, nz >> 4) || !grid.isPassable(nx, ny, nz, clearance);
                    next.h = goalDistance(next, destX, destZ, destY);
                    // only for usable cells, it's the pricier check
                    if (!next.blocked) next.ground = grid.groundDeficit(nx, ny, nz);
                    nodes.put(k, next);
                }
                if (next.blocked || next.closed) continue;

                double g = cur.g + step + LEVEL_BIAS * Math.abs(ny - levelY) + GROUND_COST * next.ground * step;
                if (next.parent == null || g < next.g) {
                    // coarse step skips cells so the line between has to be flyable
                    if (step > 1 && !grid.lineClear(cur.x, cur.y, cur.z, nx, ny, nz)) continue;
                    next.parent = cur;
                    next.g = g;
                    next.f = g + HEURISTIC_WEIGHT * next.h;
                    open.add(new Entry(next, next.f));
                }
            }
        }

        out.exhausted = true;
        if (bestEffort != null) out.bestEffort = path(bestEffort);
        return out;
    }

    // result of one pass (all four stages)
    private static final class Pass {
        List<int[]> cells;       // destination or preferred frontier, when found
        boolean toDestination;
        boolean deadEnd;
        List<int[]> fallback;
        List<int[]> bestEffort;
        int expanded;
    }

    private static Pass pass(Grid grid, int[] start, double destX, double destZ, double destY, double arrivalRadius,
                             int levelY, int clearance, int budget, Criteria criteria) {
        Pass pass = new Pass();
        int[] steps = STAGE_STEP;
        int[] bands = STAGE_BAND;
        int remaining = Math.max(1, budget);
        // coarse stage: up to COARSE_STEP short of the arrival radius counts as arrived
        boolean close = Math.hypot(start[0] + 0.5 - destX, start[2] + 0.5 - destZ) <= arrivalRadius + COARSE_STEP;
        for (int i = 0; i < steps.length && remaining > 0; i++) {
            if (close && steps[i] > 1) continue;
            // flat stage only looks at one layer
            if (!Double.isNaN(destY) && bands[i] == 0) continue;
            int stageBudget = i == steps.length - 1 ? remaining : Math.max(1, Math.min(remaining, (int) (budget * STAGE_SHARE[i])));
            Search s = search(grid, start, destX, destZ, destY, arrivalRadius, levelY, clearance, stageBudget, bands[i], steps[i], criteria);
            remaining -= s.expanded;
            pass.expanded += s.expanded;

            if (s.destination != null) {
                pass.cells = s.destination;
                pass.toDestination = true;
                return pass;
            }
            if (s.preferred != null) {
                pass.cells = s.preferred;
                return pass;
            }
            if (pass.fallback == null) pass.fallback = s.fallback;
            if (s.bestEffort != null) pass.bestEffort = s.bestEffort;
            // only the fine full-height search running dry proves anything
            if (i == steps.length - 1 && s.exhausted) pass.deadEnd = true;
        }
        return pass;
    }

    // plan a detour from start toward (destX, destZ) at a goal height
    public static Result planCommitted(Grid grid, int[] start, double destX, double destZ, double destY, double arrivalRadius,
                                       int levelY, int clearance, int maxNodes, Commit commit) {
        double sx = start[0] + 0.5, sz = start[2] + 0.5;
        Commit c = commit != null && commit.matches(destX, destZ) ? commit : Commit.begin(sx, sz, destX, destZ);

        int used = 0;
        List<int[]> fallback = null, bestEffort = null;
        int side = c.side;
        boolean flipped = c.flipped, bothFailed = c.bothFailed;

        if (!bothFailed) {
            Criteria criteria = new Criteria(c, side, false, sx, sz, destX, destZ);
            // side already struck twice only gets a quick look
            int firstBudget = c.strikes >= STRIKES_TO_FLIP ? Math.max(1, maxNodes / 4) : budgetLeft(maxNodes, used);
            Pass p = pass(grid, start, destX, destZ, destY, arrivalRadius, levelY, clearance, firstBudget, criteria);
            used += p.expanded;
            if (p.cells != null) return found(p, used, c, criteria, side, flipped);
            fallback = p.fallback;
            bestEffort = p.bestEffort;

            if (!p.deadEnd && c.strikes < STRIKES_TO_FLIP) return settle(fallback, bestEffort, used, c.with(side, flipped, false));

            if (side != 0 && !flipped) {
                side = -side;
                flipped = true;
                criteria = new Criteria(c, side, false, sx, sz, destX, destZ);
                p = pass(grid, start, destX, destZ, destY, arrivalRadius, levelY, clearance, budgetLeft(maxNodes, used), criteria);
                used += p.expanded;
                if (p.cells != null) return found(p, used, c, criteria, side, true);
                if (fallback == null) fallback = p.fallback;
                if (bestEffort == null) bestEffort = p.bestEffort;
                if (!p.deadEnd) return settle(fallback, bestEffort, used, c.with(side, true, false));
            }
        }

        // both sides dead, or no side yet
        Criteria free = new Criteria(c, 0, true, sx, sz, destX, destZ);
        Pass p = pass(grid, start, destX, destZ, destY, arrivalRadius, levelY, clearance, budgetLeft(maxNodes, used), free);
        used += p.expanded;
        if (p.cells != null) {
            Commit next = c.with(free.sideOf(endX(p.cells), endZ(p.cells)), false, false);
            return result(p, used, next);
        }
        if (fallback == null) fallback = p.fallback;
        if (bestEffort == null) bestEffort = p.bestEffort;
        return settle(fallback, bestEffort, used, c.with(side, flipped, true));
    }

    // loaded world only
    public static Result closestReachable(Grid grid, int[] start, double destX, double destZ, double destY,
                                          double arrivalRadius, int levelY, int clearance, int maxNodes) {
        Criteria criteria = new Criteria(Commit.NONE, 0, true, start[0] + 0.5, start[2] + 0.5, destX, destZ);
        criteria.never = true;
        Pass p = pass(grid, start, destX, destZ, destY, arrivalRadius, levelY, clearance, maxNodes, criteria);
        if (p.cells != null && p.toDestination) {
            return new Result(Status.REACHED_DESTINATION, p.cells, p.expanded, Commit.NONE, RANK_DESTINATION);
        }
        return settle(p.fallback, p.bestEffort, p.expanded, Commit.NONE);
    }

    private static int budgetLeft(int maxNodes, int used) {
        return Math.max(maxNodes - used, maxNodes / 3);
    }

    private static double endX(List<int[]> cells) {
        return cells.getLast()[0] + 0.5;
    }

    private static double endZ(List<int[]> cells) {
        return cells.getLast()[2] + 0.5;
    }

    private static Result found(Pass p, int used, Commit c, Criteria criteria, int side, boolean flipped) {
        int chosen = side != 0 ? side : criteria.sideOf(endX(p.cells), endZ(p.cells));
        return result(p, used, c.with(chosen, flipped, false));
    }

    private static Result result(Pass p, int used, Commit next) {
        return p.toDestination
            ? new Result(Status.REACHED_DESTINATION, p.cells, used, next, RANK_DESTINATION)
            : new Result(Status.REACHED_FRONTIER, p.cells, used, next, RANK_PREFERRED);
    }

    private static Result settle(List<int[]> fallback, List<int[]> bestEffort, int used, Commit next) {
        Result result;
        if (fallback != null) result = new Result(Status.REACHED_FRONTIER, fallback, used, next, RANK_FALLBACK);
        else if (bestEffort != null) result = new Result(Status.BEST_EFFORT, bestEffort, used, next, RANK_BEST_EFFORT);
        else result = new Result(Status.SEALED, Collections.emptyList(), used, next, RANK_NONE);
        result.closest = bestEffort;
        return result;
    }

    // cheapest way out of whatever we're stuck in
    public static Result escape(Grid grid, int[] start, int radius, int maxNodes) {
        HashMap<Long, Node> nodes = new HashMap<>();
        PriorityQueue<Entry> open = new PriorityQueue<>(Comparator.comparingDouble((Entry e) -> e.f));

        // Node.h = escape cost here
        Node startNode = new Node(start[0], start[1], start[2]);
        nodes.put(key(start[0], start[1], start[2]), startNode);
        open.add(new Entry(startNode, 0));

        int expanded = 0;
        while (!open.isEmpty()) {
            Entry entry = open.poll();
            Node cur = entry.node;
            if (cur.closed || entry.f != cur.f) continue;
            cur.closed = true;

            if (cur.parent != null && cur.h == 0 && freeNeighbours(grid, cur) >= 2) {
                return new Result(Status.ESCAPING, path(cur), expanded, Commit.NONE, RANK_FALLBACK);
            }
            if (++expanded > maxNodes) break;

            for (int[] d : DIRECTIONS) {
                int nx = cur.x + d[0], ny = cur.y + d[1], nz = cur.z + d[2];
                if (ny < grid.minY() || ny > grid.maxY()) continue;
                if (Math.abs(nx - start[0]) > radius || Math.abs(ny - start[1]) > radius || Math.abs(nz - start[2]) > radius) continue;

                long k = key(nx, ny, nz);
                Node next = nodes.get(k);
                if (next == null) {
                    next = new Node(nx, ny, nz);
                    int cost = grid.escapeCost(nx, ny, nz);
                    next.blocked = cost < 0;
                    next.h = Math.max(cost, 0);
                    nodes.put(k, next);
                }
                if (next.blocked || next.closed) continue;

                double g = cur.g + 1 + next.h;
                if (next.parent == null || g < next.g) {
                    next.parent = cur;
                    next.g = g;
                    next.f = g;
                    open.add(new Entry(next, g));
                }
            }
        }

        return new Result(Status.SEALED, Collections.emptyList(), expanded, Commit.NONE, RANK_NONE);
    }

    private static int freeNeighbours(Grid grid, Node n) {
        int free = 0;
        for (int[] d : DIRECTIONS) {
            if (grid.escapeCost(n.x + d[0], n.y + d[1], n.z + d[2]) == 0) free++;
        }
        return free;
    }

    private static double goalDistance(Node n, double destX, double destZ, double destY) {
        double across = horizontalDistance(n, destX, destZ);
        return Double.isNaN(destY) ? across : across + Math.abs(n.y - destY);
    }

    private static double horizontalDistance(Node n, double destX, double destZ) {
        return Math.hypot(n.x + 0.5 - destX, n.z + 0.5 - destZ);
    }

    private static List<int[]> path(Node end) {
        ArrayList<int[]> cells = new ArrayList<>();
        for (Node n = end; n != null; n = n.parent) cells.add(new int[]{n.x, n.y, n.z});
        Collections.reverse(cells);
        return cells;
    }

    // trims corners off a single-block-step route
    public static List<int[]> smooth(Grid grid, List<int[]> cells, int lookahead) {
        if (cells.size() <= 2) return cells;

        ArrayList<int[]> out = new ArrayList<>();
        int i = 0;
        out.add(cells.getFirst());
        while (i < cells.size() - 1) {
            int j = Math.min(cells.size() - 1, i + lookahead);
            while (j > i + 1) {
                int[] a = cells.get(i), b = cells.get(j);
                if (grid.lineClear(a[0], a[1], a[2], b[0], b[1], b[2])) break;
                j--;
            }
            out.add(cells.get(j));
            i = j;
        }
        return out;
    }
}
