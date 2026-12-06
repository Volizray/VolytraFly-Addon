package com.volytrafly.hud;

import com.volytrafly.modules.movement.volytrafly.VolytraFly;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import meteordevelopment.meteorclient.events.game.GameLeftEvent;
import meteordevelopment.meteorclient.events.render.Render2DEvent;
import meteordevelopment.meteorclient.events.world.TickEvent;
import meteordevelopment.meteorclient.renderer.Renderer2D;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.render.NametagUtils;
import meteordevelopment.meteorclient.utils.render.color.Color;
import meteordevelopment.orbit.EventHandler;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.ArrayList;
import java.util.List;

import static meteordevelopment.meteorclient.MeteorClient.mc;

/** Mapping Mode visuals (mapping-mode-visual and exploration-visual) */
public final class MappingVisual {
    private static final int CORE_ALPHA = 235;
    private static final double HIGHLIGHT_HALF = 0.5;
    private static final int HIGHLIGHT_ALPHA = 200;
    private static final double HIGHLIGHT_WHITEN = 0.6;
    private static final double MIN_POINT_GAP = 0.75; // px, closer points get merged
    private static final double MAX_MITER = 2.0;

    // only draw this deep (blocks) in front of the camera
    private static final double NEAR_DEPTH = 0.35;
    // skip outlines further than this (blocks), keeps the maths finite
    private static final double EDGE_FAR_DEPTH = 100_000.0;

    private static final int SHADE_ALPHA = 44;              // fill alpha 0-255, plain fill, no CRT
    // way more than anyone will fly (4M chunks is ~32000 blocks across)
    private static final int MAX_SURVEYED_CHUNKS = 4_000_000;
    private static final int MAX_EDGE_POINTS = 40_000;
    private static final int SCAN_INTERVAL_TICKS = 4;
    private static final int LOADED_SCAN_INTERVAL_TICKS = 2;
    private static final double SCREEN_MARGIN = 64.0;
    private static final double MAX_SCREEN_COORD = 1.0E7;   // skip quads projecting further out than this

    private final CrtEffect edgeCrt = new CrtEffect();
    private final Color scratch = new Color(255, 255, 255, 255);
    private long lastFrameNanos;

    private double camX, camY, camZ, fwdX, fwdY, fwdZ;
    private final Vector3d projected = new Vector3d();

    // every chunk survey has mapped, stored in 16x16 chunk tiles (1 bit per chunk) so it can get huge
    // shading and outline are cached per tile and only redone when the tile changed
    private static final class Tile {
        final int tx, tz;
        final long[] bits = new long[4];
        boolean dirty = true;
        // computed from the bits when dirty: shading rects {x0, x1, z0, z1} in chunks, end exclusive
        final List<int[]> rects = new ArrayList<>();
        // outline pieces {startX, startZ, endX, endZ} in chunk corners
        final List<int[]> pieces = new ArrayList<>();

        Tile(int tx, int tz) {
            this.tx = tx;
            this.tz = tz;
        }

        boolean has(int lx, int lz) {
            int i = (lz << 4) | lx;
            return ((bits[i >> 6] >>> (i & 63)) & 1L) != 0;
        }

        // false if the chunk was already there
        boolean set(int lx, int lz) {
            int i = (lz << 4) | lx;
            long mask = 1L << (i & 63);
            if ((bits[i >> 6] & mask) != 0) return false;
            bits[i >> 6] |= mask;
            return true;
        }
    }

    private final Long2ObjectOpenHashMap<Tile> tiles = new Long2ObjectOpenHashMap<>();
    private int surveyedCount;
    // bumped when surveyed chunks change so caches rebuild
    private int surveyedVersion;
    // world the remembered chunks belong to
    private ClientLevel trackedWorld;
    private boolean surveyWasOn;
    private int scanTicks;
    private int loadedScanTicks;

    // chunks inside render radius that actually loaded (outline follows these when survey isn't shown)
    private LongOpenHashSet loaded = new LongOpenHashSet();
    private LongOpenHashSet loadedScratch = new LongOpenHashSet();
    private int loadedVersion;
    private int loadedCentreX, loadedCentreZ, loadedRadius;

    // scratch for one rect
    private final double[] cornerX = new double[4], cornerZ = new double[4], cornerDepth = new double[4];
    private final double[] polyX = new double[8], polyZ = new double[8];
    private final double[] screenX = new double[8], screenY = new double[8];

    // edges ---- last live drawing, kept
    private boolean hasShown;
    private boolean shownWithSurvey;
    // traced outline, lines as x, z, x, z in blocks
    private final List<double[]> edgeChains = new ArrayList<>();
    private boolean edgeCacheValid;
    private int edgeCacheLoadedVersion, edgeCacheVersion;
    private boolean edgeCacheWithSurvey;
    // tracing scratch: boundary pieces, and which piece starts at each corner
    private final List<int[]> edgePieces = new ArrayList<>();
    private final Long2IntOpenHashMap pieceAtCorner = new Long2IntOpenHashMap();
    private final Long2IntOpenHashMap secondPieceAtCorner = new Long2IntOpenHashMap();
    // this frame's screen lines
    private final List<List<double[]>> strips = new ArrayList<>();
    private final double[] segA = new double[2], segB = new double[2];

    public MappingVisual() {
        pieceAtCorner.defaultReturnValue(-1);
        secondPieceAtCorner.defaultReturnValue(-1);
    }

    // survey bookkeeping, ticks not frames

    @SuppressWarnings("unused") // called by Meteor's event bus
    @EventHandler
    private void onTick(TickEvent.Post event) {
        VolytraFly module = Modules.get().get(VolytraFly.class);
        ClientLevel world = mc.level;
        Player self = mc.player;
        if (module == null || world == null || self == null) return;

        // new world (other dimension or new connection)
        if (world != trackedWorld) {
            clearSurveyed();
            clearLoaded();
            trackedWorld = world;
        }

        // loaded chunks in render radius, for the outline
        if (module.isActive() && module.mappingMode.get() && module.mappingVisual.get()
            && ++loadedScanTicks % LOADED_SCAN_INTERVAL_TICKS == 0) {
            updateLoadedChunks(module, world, self);
        }

        // chunks only get forgotten when survey is turned off
        if (module.exploration.get()) {
            surveyWasOn = true;
        } else {
            if (surveyWasOn) {
                surveyWasOn = false;
                clearSurveyed();
            }
            return;
        }

        // only map while shading is wanted and module runs
        if (!module.isActive() || !module.mappingMode.get() || !module.mappingVisual.get() || !module.explorationVisual.get()) return;
        if (++scanTicks % SCAN_INTERVAL_TICKS != 0) return;
        rememberLoadedChunks(module, world, self);
    }

    @SuppressWarnings("unused") // called by Meteor's event bus
    @EventHandler
    private void onGameLeft(GameLeftEvent event) {
        clearSurveyed();
        clearLoaded();
        trackedWorld = null;
        surveyWasOn = false;
        hasShown = false;
    }

    private void clearSurveyed() {
        tiles.clear();
        // clear() keeps the big table, give it back
        tiles.trim();
        surveyedCount = 0;
        surveyedVersion++;
    }

    private void clearLoaded() {
        loaded.clear();
        loadedScratch.clear();
        loadedVersion++;
    }

    private boolean surveyedContains(int chunkX, int chunkZ) {
        Tile tile = tiles.get(chunkKey(chunkX >> 4, chunkZ >> 4));
        return tile != null && tile.has(chunkX & 15, chunkZ & 15);
    }

    // false if already remembered
    private boolean surveyedAdd(int chunkX, int chunkZ) {
        int tx = chunkX >> 4, tz = chunkZ >> 4;
        long key = chunkKey(tx, tz);
        Tile tile = tiles.get(key);
        if (tile == null) {
            tile = new Tile(tx, tz);
            tiles.put(key, tile);
        }
        int lx = chunkX & 15, lz = chunkZ & 15;
        if (!tile.set(lx, lz)) return false;

        surveyedCount++;
        tile.dirty = true;
        // edge chunk changes the neighbouring tile's outline too
        if (lx == 0) markDirty(tx - 1, tz);
        if (lx == 15) markDirty(tx + 1, tz);
        if (lz == 0) markDirty(tx, tz - 1);
        if (lz == 15) markDirty(tx, tz + 1);
        return true;
    }

    private void markDirty(int tx, int tz) {
        Tile tile = tiles.get(chunkKey(tx, tz));
        if (tile != null) tile.dirty = true;
    }

    // redo a tile's shading rects and outline
    private void rebuildTile(Tile tile) {
        tile.rects.clear();
        tile.pieces.clear();
        int baseX = tile.tx << 4, baseZ = tile.tz << 4;

        List<int[]> previousRow = new ArrayList<>(), currentRow = new ArrayList<>();
        for (int lz = 0; lz < 16; lz++) {
            currentRow.clear();
            int lx = 0;
            while (lx < 16) {
                if (!tile.has(lx, lz)) {
                    lx++;
                    continue;
                }
                int start = lx;
                while (lx < 16 && tile.has(lx, lz)) lx++;

                int[] match = null;
                for (int[] rect : previousRow) {
                    if (rect[0] == baseX + start && rect[1] == baseX + lx) {
                        match = rect;
                        break;
                    }
                }
                if (match != null) {
                    match[3] = baseZ + lz + 1;
                    currentRow.add(match);
                } else {
                    int[] rect = {baseX + start, baseX + lx, baseZ + lz, baseZ + lz + 1};
                    tile.rects.add(rect);
                    currentRow.add(rect);
                }
            }
            List<int[]> swap = previousRow;
            previousRow = currentRow;
            currentRow = swap;
        }

        // sides go clockwise round each chunk
        for (int lz = 0; lz < 16; lz++) {
            for (int lx = 0; lx < 16; lx++) {
                if (!tile.has(lx, lz)) continue;
                int x = baseX + lx, z = baseZ + lz;
                if (!surveyedContains(x, z - 1)) tile.pieces.add(new int[]{x, z, x + 1, z});
                if (!surveyedContains(x + 1, z)) tile.pieces.add(new int[]{x + 1, z, x + 1, z + 1});
                if (!surveyedContains(x, z + 1)) tile.pieces.add(new int[]{x + 1, z + 1, x, z + 1});
                if (!surveyedContains(x - 1, z)) tile.pieces.add(new int[]{x, z + 1, x, z});
            }
        }
        tile.dirty = false;
    }

    // notes loaded chunks in render radius, bumps version on change
    private void updateLoadedChunks(VolytraFly module, ClientLevel world, Player self) {
        int radius = Math.max(0, module.mappingRenderRadius.get());
        int radiusSq = radius * radius;
        int centreX = (int) Math.floor(self.getX()) >> 4;
        int centreZ = (int) Math.floor(self.getZ()) >> 4;

        loadedScratch.clear();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radiusSq) continue;
                int chunkX = centreX + dx, chunkZ = centreZ + dz;
                if (world.getChunkSource().hasChunk(chunkX, chunkZ)) loadedScratch.add(chunkKey(chunkX, chunkZ));
            }
        }

        loadedCentreX = centreX;
        loadedCentreZ = centreZ;
        loadedRadius = radius;
        if (!loadedScratch.equals(loaded)) {
            LongOpenHashSet swap = loaded;
            loaded = loadedScratch;
            loadedScratch = swap;
            loadedVersion++;
        }
    }

    // remembers loaded chunks in render radius not yet remembered
    private void rememberLoadedChunks(VolytraFly module, ClientLevel world, Player self) {
        int radius = Math.max(0, module.mappingRenderRadius.get());
        int radiusSq = radius * radius;
        // same centre Mapping Mode uses when waiting for chunks
        int centreX = (int) Math.floor(self.getX()) >> 4;
        int centreZ = (int) Math.floor(self.getZ()) >> 4;

        boolean added = false;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                if (dx * dx + dz * dz > radiusSq) continue;
                if (surveyedCount >= MAX_SURVEYED_CHUNKS) {
                    if (added) surveyedVersion++;
                    return;
                }

                int chunkX = centreX + dx, chunkZ = centreZ + dz;
                if (surveyedContains(chunkX, chunkZ)) continue;
                if (!world.getChunkSource().hasChunk(chunkX, chunkZ)) continue;
                if (surveyedAdd(chunkX, chunkZ)) added = true;
            }
        }
        if (added) surveyedVersion++;
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    // frame

    @SuppressWarnings("unused") // called by Meteor's event bus
    @EventHandler
    private void onRender2D(Render2DEvent event) {
        long now = System.nanoTime();
        double dt = lastFrameNanos == 0 ? 0 : (now - lastFrameNanos) / 1.0e9;
        lastFrameNanos = now;

        VolytraFly module = Modules.get().get(VolytraFly.class);
        Player self = mc.player;
        ClientLevel world = mc.level;
        if (module == null || self == null || world == null) return;

        boolean active = module.isActive();
        boolean overlay = module.crtOverlay.get();

        boolean edgesLive = active && module.mappingMode.get() && module.mappingVisual.get();
        // shading is a plain fill, no CRT, just there while wanted
        boolean drawShade = edgesLive && module.exploration.get() && module.explorationVisual.get() && surveyedCount > 0;

        if (edgesLive) {
            // what the outline follows while live (and for power-off anim)
            shownWithSurvey = module.exploration.get() && module.explorationVisual.get();
            hasShown = true;
        }
        edgeCrt.update(dt, edgesLive, overlay);
        if (!edgeCrt.visible()) hasShown = false;

        boolean drawEdges = edgeCrt.visible() && hasShown;
        if (!drawEdges && !drawShade) return;

        Entity cameraEntity = mc.getCameraEntity() != null ? mc.getCameraEntity() : self;
        double yaw = Math.toRadians(cameraEntity.getViewYRot(event.tickDelta));
        double pitch = Math.toRadians(cameraEntity.getViewXRot(event.tickDelta));
        Vec3 eye = cameraEntity.getEyePosition(event.tickDelta);
        camX = eye.x();
        camY = eye.y();
        camZ = eye.z();
        fwdX = -Math.sin(yaw) * Math.cos(pitch);
        fwdY = -Math.sin(pitch);
        fwdZ = Math.cos(yaw) * Math.cos(pitch);

        // flat surface everything sits on: bottom of the world
        double planeY = world.getMinY();

        Color setting = module.speedometerColor.get();
        int r = setting.r, g = setting.g, b = setting.b;

        Renderer2D.COLOR.begin();
        if (drawShade) drawShading(planeY, r, g, b);
        if (drawEdges) drawEdges(planeY, r, g, b);
        Renderer2D.COLOR.render();
    }

    // survey shading

    private void drawShading(double planeY, int r, int g, int b) {
        scratch.set(r, g, b, SHADE_ALPHA);

        double maxX = mc.getWindow().getWidth() + SCREEN_MARGIN, maxY = mc.getWindow().getHeight() + SCREEN_MARGIN;
        for (Tile tile : tiles.values()) {
            if (tile.dirty) rebuildTile(tile);
            for (int[] rect : tile.rects) shadeRect(rect[0] * 16.0, rect[2] * 16.0, rect[1] * 16.0, rect[3] * 16.0, planeY, maxX, maxY);
        }
    }

    // one rect of the surface
    private void shadeRect(double x0, double z0, double x1, double z1, double y, double maxX, double maxY) {
        cornerX[0] = x0; cornerZ[0] = z0;
        cornerX[1] = x1; cornerZ[1] = z0;
        cornerX[2] = x1; cornerZ[2] = z1;
        cornerX[3] = x0; cornerZ[3] = z1;

        boolean anyInFront = false;
        for (int i = 0; i < 4; i++) {
            cornerDepth[i] = depth(cornerX[i], y, cornerZ[i]);
            if (cornerDepth[i] >= NEAR_DEPTH) anyInFront = true;
        }
        if (!anyInFront) return;

        // cut to the part in front of the near plane
        int n = 0;
        for (int i = 0; i < 4; i++) {
            int j = (i + 1) & 3;
            boolean inI = cornerDepth[i] >= NEAR_DEPTH, inJ = cornerDepth[j] >= NEAR_DEPTH;
            if (inI) {
                polyX[n] = cornerX[i];
                polyZ[n] = cornerZ[i];
                n++;
            }
            if (inI != inJ) {
                double t = (NEAR_DEPTH - cornerDepth[i]) / (cornerDepth[j] - cornerDepth[i]);
                polyX[n] = cornerX[i] + (cornerX[j] - cornerX[i]) * t;
                polyZ[n] = cornerZ[i] + (cornerZ[j] - cornerZ[i]) * t;
                n++;
            }
        }
        if (n < 3) return;

        double minSX = Double.MAX_VALUE, minSY = Double.MAX_VALUE, maxSX = -Double.MAX_VALUE, maxSY = -Double.MAX_VALUE;
        for (int i = 0; i < n; i++) {
            if (cannotProject(polyX[i], y, polyZ[i], null)) return;
            screenX[i] = projected.x;
            screenY[i] = projected.y;
            minSX = Math.min(minSX, screenX[i]);
            maxSX = Math.max(maxSX, screenX[i]);
            minSY = Math.min(minSY, screenY[i]);
            maxSY = Math.max(maxSY, screenY[i]);
        }
        if (maxSX < -SCREEN_MARGIN || minSX > maxX || maxSY < -SCREEN_MARGIN || minSY > maxY) return;
        if (Math.max(Math.abs(minSX), Math.max(Math.abs(maxSX), Math.max(Math.abs(minSY), Math.abs(maxSY)))) > MAX_SCREEN_COORD) return;

        for (int i = 1; i < n - 1; i++) {
            plainTriangle(screenX[0], screenY[0], screenX[i], screenY[i], screenX[i + 1], screenY[i + 1]);
        }
    }

    // one shading triangle, plain but wound the way the renderer wants
    private void plainTriangle(double x1, double y1, double x2, double y2, double x3, double y3) {
        double cross = (x2 - x1) * (y3 - y1) - (y2 - y1) * (x3 - x1);
        if (cross > 0) Renderer2D.COLOR.triangle(x1, y1, x3, y3, x2, y2, scratch);
        else Renderer2D.COLOR.triangle(x1, y1, x2, y2, x3, y3, scratch);
    }

    // edges

    private void drawEdges(double planeY, int r, int g, int b) {
        if (!edgeCacheValid || edgeCacheLoadedVersion != loadedVersion
            || edgeCacheVersion != surveyedVersion || edgeCacheWithSurvey != shownWithSurvey) {
            rebuildEdgeChains();
            edgeCacheValid = true;
            edgeCacheLoadedVersion = loadedVersion;
            edgeCacheVersion = surveyedVersion;
            edgeCacheWithSurvey = shownWithSurvey;
        }

        double maxX = mc.getWindow().getWidth() + SCREEN_MARGIN, maxY = mc.getWindow().getHeight() + SCREEN_MARGIN;
        strips.clear();
        for (double[] chain : edgeChains) {
            List<double[]> current = null;
            boolean continues = false; // previous segment ended uncut
            for (int i = 0; i + 3 < chain.length; i += 2) {
                double ax = chain[i], az = chain[i + 1], bx = chain[i + 2], bz = chain[i + 3];
                double dA = depth(ax, planeY, az), dB = depth(bx, planeY, bz);

                double t0, t1;
                if (Math.abs(dB - dA) < 1.0E-9) {
                    if (dA < NEAR_DEPTH || dA > EDGE_FAR_DEPTH) { continues = false; continue; }
                    t0 = 0;
                    t1 = 1;
                } else {
                    double tNear = (NEAR_DEPTH - dA) / (dB - dA);
                    double tFar = (EDGE_FAR_DEPTH - dA) / (dB - dA);
                    t0 = Math.max(0, Math.min(tNear, tFar));
                    t1 = Math.min(1, Math.max(tNear, tFar));
                    if (t0 >= t1) { continues = false; continue; }
                }

                if (cannotProject(ax + (bx - ax) * t0, planeY, az + (bz - az) * t0, segA)
                    || cannotProject(ax + (bx - ax) * t1, planeY, az + (bz - az) * t1, segB)) {
                    continues = false;
                    continue;
                }

                // skip segments fully off one side of the screen
                if ((segA[0] < -SCREEN_MARGIN && segB[0] < -SCREEN_MARGIN) || (segA[0] > maxX && segB[0] > maxX)
                    || (segA[1] < -SCREEN_MARGIN && segB[1] < -SCREEN_MARGIN) || (segA[1] > maxY && segB[1] > maxY)) {
                    continues = false;
                    continue;
                }

                if (current == null || !continues || t0 > 0) {
                    current = new ArrayList<>();
                    strips.add(current);
                    current.add(segA.clone());
                }
                current.add(segB.clone());
                continues = t1 >= 1;
            }
        }
        strips.removeIf(strip -> strip.size() < 2);
        if (strips.isEmpty()) return;

        double[] box = boundsOf(strips);
        edgeCrt.begin(Renderer2D.COLOR::triangle, box[0], box[1], box[2] - box[0], box[3] - box[1]);
        for (List<double[]> strip : strips) drawNeonLine(dedupe(strip), r, g, b);
        edgeCrt.end(r, g, b);
    }

    private void rebuildEdgeChains() {
        edgeChains.clear();
        edgePieces.clear();
        pieceAtCorner.clear();
        secondPieceAtCorner.clear();

        if (shownWithSurvey) {
            // outline of everything survey mapped (loaded chunks only)
            for (Tile tile : tiles.values()) {
                if (tile.dirty) rebuildTile(tile);
                for (int[] piece : tile.pieces) addPiece(piece);
            }
        } else {
            // outline of loaded chunks in render radius
            int xMin = loadedCentreX - loadedRadius, xMax = loadedCentreX + loadedRadius;
            int zMin = loadedCentreZ - loadedRadius, zMax = loadedCentreZ + loadedRadius;
            for (int z = zMin; z <= zMax; z++) {
                for (int x = xMin; x <= xMax; x++) {
                    if (!loaded.contains(chunkKey(x, z))) continue;
                    if (!loaded.contains(chunkKey(x, z - 1))) addPiece(new int[]{x, z, x + 1, z});
                    if (!loaded.contains(chunkKey(x + 1, z))) addPiece(new int[]{x + 1, z, x + 1, z + 1});
                    if (!loaded.contains(chunkKey(x, z + 1))) addPiece(new int[]{x + 1, z + 1, x, z + 1});
                    if (!loaded.contains(chunkKey(x - 1, z))) addPiece(new int[]{x, z + 1, x, z});
                }
            }
        }

        traceChains();

        edgePieces.clear();
        pieceAtCorner.clear();
        secondPieceAtCorner.clear();
    }

    // joins boundary pieces into continuous lines
    private void traceChains() {
        boolean[] used = new boolean[edgePieces.size()];
        int points = 0;
        for (int i = 0; i < used.length && points < MAX_EDGE_POINTS; i++) {
            if (used[i]) continue;
            used[i] = true;
            int[] first = edgePieces.get(i);

            ArrayList<int[]> line = new ArrayList<>();
            line.add(new int[]{first[0], first[1]});
            line.add(new int[]{first[2], first[3]});
            int cornerX = first[2], cornerZ = first[3];
            while (true) {
                long key = chunkKey(cornerX, cornerZ);
                int next = pieceAtCorner.get(key);
                if (next < 0 || used[next]) next = secondPieceAtCorner.get(key);
                if (next < 0 || used[next]) break;
                used[next] = true;
                int[] piece = edgePieces.get(next);
                line.add(new int[]{piece[2], piece[3]});
                cornerX = piece[2];
                cornerZ = piece[3];
            }

            ArrayList<int[]> merged = new ArrayList<>();
            for (int[] p : line) {
                int n = merged.size();
                if (n >= 2) {
                    int[] a = merged.get(n - 2), c = merged.get(n - 1);
                    if ((long) (c[0] - a[0]) * (p[1] - c[1]) - (long) (c[1] - a[1]) * (p[0] - c[0]) == 0) {
                        merged.set(n - 1, p);
                        continue;
                    }
                }
                merged.add(p);
            }
            if (merged.size() < 2) continue;

            int[] head = merged.getFirst(), tail = merged.getLast();
            boolean closed = merged.size() >= 4 && head[0] == tail[0] && head[1] == tail[1];
            int count = merged.size() - (closed ? 1 : 0) + (closed ? 2 : 0);
            double[] chain = new double[count * 2];
            int k = 0;
            if (closed) {
                // start mid first segment and come back to it at the end
                int[] second = merged.get(1);
                chain[k++] = (head[0] + second[0]) * 8.0;
                chain[k++] = (head[1] + second[1]) * 8.0;
                for (int j = 1; j < merged.size(); j++) {
                    chain[k++] = merged.get(j)[0] * 16.0;
                    chain[k++] = merged.get(j)[1] * 16.0;
                }
                chain[k++] = chain[0];
                chain[k] = chain[1];
            } else {
                for (int[] p : merged) {
                    chain[k++] = p[0] * 16.0;
                    chain[k++] = p[1] * 16.0;
                }
            }
            edgeChains.add(chain);
            points += count;
        }
    }

    private void addPiece(int[] piece) {
        int index = edgePieces.size();
        edgePieces.add(piece);
        long key = chunkKey(piece[0], piece[1]);
        if (pieceAtCorner.get(key) < 0) pieceAtCorner.put(key, index);
        else secondPieceAtCorner.put(key, index);
    }

    // CRT box: bounds of everything on screen, clamped to screen (minX, minY, maxX, maxY)
    private static double[] boundsOf(List<List<double[]>> pieces) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE;
        for (List<double[]> strip : pieces) {
            for (double[] p : strip) {
                minX = Math.min(minX, p[0]);
                minY = Math.min(minY, p[1]);
                maxX = Math.max(maxX, p[0]);
                maxY = Math.max(maxY, p[1]);
            }
        }
        double screenW = mc.getWindow().getGuiScaledWidth();
        double screenH = mc.getWindow().getGuiScaledHeight();
        double pad = 40;
        minX = Math.max(0, minX - pad);
        minY = Math.max(0, minY - pad);
        maxX = Math.min(screenW, maxX + pad);
        maxY = Math.min(screenH, maxY + pad);
        if (maxX - minX < 8 || maxY - minY < 8) {
            minX = 0;
            minY = 0;
            maxX = screenW;
            maxY = screenH;
        }
        return new double[]{minX, minY, maxX, maxY};
    }

    // projection

    private double depth(double x, double y, double z) {
        return (x - camX) * fwdX + (y - camY) * fwdY + (z - camZ) * fwdZ;
    }

    // world point to screen, true when it can't be projected (off camera)
    private boolean cannotProject(double x, double y, double z, double[] out) {
        projected.set(x, y, z);
        if (!NametagUtils.to2D(projected, 1, false, false)) return true;
        if (out != null) {
            out[0] = projected.x;
            out[1] = projected.y;
        }
        return false;
    }

    // neon drawing, same layering as the route line

    private void drawNeonLine(List<double[]> pts, int r, int g, int b) {
        if (pts.size() < 2) return;

        double half = Glow.LINE_THICKNESS / 2;
        for (int i = 0; i < Glow.RADII.length; i++) ribbon(pts, half + Glow.RADII[i], r, g, b, Glow.ALPHA[i]);
        ribbon(pts, half, r, g, b, CORE_ALPHA);
        ribbon(pts, HIGHLIGHT_HALF, whiten(r), whiten(g), whiten(b), HIGHLIGHT_ALPHA);
    }

    private static List<double[]> dedupe(List<double[]> strip) {
        ArrayList<double[]> out = new ArrayList<>(strip.size());
        for (double[] p : strip) {
            if (out.isEmpty() || Math.hypot(p[0] - out.getLast()[0], p[1] - out.getLast()[1]) >= MIN_POINT_GAP) out.add(p);
        }
        return out;
    }

    // band of half-width along the points, mitred joints
    private void ribbon(List<double[]> pts, double half, int r, int g, int b, int a) {
        int n = pts.size();
        double[] lx = new double[n], ly = new double[n], rx = new double[n], ry = new double[n];

        for (int i = 0; i < n; i++) {
            double[] p = pts.get(i);
            double nx0 = 0, ny0 = 0, nx1 = 0, ny1 = 0;
            boolean hasPrev = i > 0, hasNext = i < n - 1;
            if (hasPrev) {
                double[] q = pts.get(i - 1);
                double dx = p[0] - q[0], dy = p[1] - q[1];
                double len = Math.hypot(dx, dy);
                nx0 = -dy / len;
                ny0 = dx / len;
            }
            if (hasNext) {
                double[] q = pts.get(i + 1);
                double dx = q[0] - p[0], dy = q[1] - p[1];
                double len = Math.hypot(dx, dy);
                nx1 = -dy / len;
                ny1 = dx / len;
            }
            double nx, ny, scale = 1;
            if (hasPrev && hasNext) {
                double mx = nx0 + nx1, my = ny0 + ny1;
                double mlen = Math.hypot(mx, my);
                if (mlen < 1.0E-6) {
                    nx = nx1;
                    ny = ny1;
                } else {
                    nx = mx / mlen;
                    ny = my / mlen;
                    scale = Math.min(MAX_MITER, 1.0 / Math.max(0.5, nx * nx0 + ny * ny0));
                }
            } else if (hasNext) {
                nx = nx1;
                ny = ny1;
            } else {
                nx = nx0;
                ny = ny0;
            }
            lx[i] = p[0] + nx * half * scale;
            ly[i] = p[1] + ny * half * scale;
            rx[i] = p[0] - nx * half * scale;
            ry[i] = p[1] - ny * half * scale;
        }

        scratch.set(r, g, b, a);
        for (int i = 0; i < n - 1; i++) {
            edgeCrt.triangle(lx[i], ly[i], rx[i], ry[i], rx[i + 1], ry[i + 1], scratch);
            edgeCrt.triangle(lx[i], ly[i], rx[i + 1], ry[i + 1], lx[i + 1], ly[i + 1], scratch);
        }
    }

    // channel pulled towards white by the highlight amount
    private static int whiten(int channel) {
        return (int) Math.round(channel + (255 - channel) * HIGHLIGHT_WHITEN);
    }
}
