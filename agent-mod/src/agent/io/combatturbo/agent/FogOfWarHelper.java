package io.combatturbo.agent;

/** Hot-loop replacement. Java 17 strict float operations, including the original sqrt / round. */
public final class FogOfWarHelper {
    private FogOfWarHelper() {}
    public static void revealGrid(boolean[][] grid, int ox, int oy, float x, float y, float radius) {
        float r2 = (float)Math.ceil((double)(radius / 500f)) * 500f;
        float minX = x-r2, minY = y-r2, maxX = x+r2, maxY = y+r2;
        for (float fx=minX; fx<=maxX; fx+=500f) {
            int ix = ox + (int)(fx/500f);
            if (ix<0) continue;
            float dx = fx-x, dx2 = dx*dx;
            for (float fy=minY; fy<=maxY; fy+=500f) {
                int iy = oy + (int)(fy/500f);
                // Preserve vanilla short-circuit and malformed-grid exception timing.
                if (ix>=grid.length || iy<0 || iy>=grid[0].length) continue;
                boolean[] row = grid[ix];
                if (row[iy]) continue;
                float dy = fy-y, d2 = dx2 + dy*dy;
                float d = (float)Math.sqrt((double)d2);
                if (!(d>radius)) row[iy]=true;
            }
        }
    }
}
