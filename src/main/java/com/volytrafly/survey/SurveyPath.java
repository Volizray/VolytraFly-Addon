package com.volytrafly.survey;

import java.util.ArrayList;

// route the mapping survey flies
public final class SurveyPath {
    private static final int RINGS_PER_BATCH = 6;
    // more than the world has room for anyway
    private static final int MAX_RINGS = 4000;

    private final int radius;
    private final int laneSpacing;
    private final int innerHalfSize;
    private final int stubLength;

    private final ArrayList<int[]> corners = new ArrayList<>();
    private int ringsBuilt;

    public SurveyPath(int renderRadius) {
        this.radius = Math.max(1, renderRadius);
        this.laneSpacing = 2 * radius;
        this.innerHalfSize = Math.max(1, (int) Math.ceil(0.3 * radius));
        this.stubLength = Math.max(1, (int) Math.ceil(0.3 * radius));
        build(RINGS_PER_BATCH);
    }

    public int radius() {
        return radius;
    }

    // corners built so far, corner() extends it lazily
    public int size() {
        return corners.size();
    }

    // {x, z} in chunks from the start chunk
    public int[] corner(int index) {
        while (index + 16 >= corners.size() && ringsBuilt < MAX_RINGS) build(ringsBuilt + RINGS_PER_BATCH);
        return corners.get(Math.min(index, corners.size() - 1));
    }

    private void build(int rings) {
        ringsBuilt = Math.min(rings, MAX_RINGS);

        ArrayList<int[]> base = new ArrayList<>();
        base.add(new int[]{0, 0});
        base.add(new int[]{innerHalfSize, -innerHalfSize});
        for (int k = 0; k < ringsBuilt; k++) {
            int a = innerHalfSize + k * laneSpacing;
            int b = innerHalfSize + (k + 1) * laneSpacing;
            base.add(new int[]{a, a});     // east side
            base.add(new int[]{-a, a});    // north
            base.add(new int[]{-a, -a});   // west
            base.add(new int[]{b, -a});
        }

        corners.clear();
        corners.add(base.getFirst());
        for (int i = 1; i < base.size() - 1; i++) {
            int[] previous = base.get(i - 1), here = base.get(i), next = base.get(i + 1);
            corners.add(here);

            if (i < 2) continue;
            int inX = Integer.signum(here[0] - previous[0]), inZ = Integer.signum(here[1] - previous[1]);
            int outX = Integer.signum(next[0] - here[0]), outZ = Integer.signum(next[1] - here[1]);
            boolean turnsLeft = inX * outZ - inZ * outX > 0;
            if (!turnsLeft) continue;

            // little detour out past the corner and back
            corners.add(new int[]{here[0] + stubLength * (inX - outX), here[1] + stubLength * (inZ - outZ)});
            corners.add(here);
        }
        corners.add(base.getLast());
    }
}
