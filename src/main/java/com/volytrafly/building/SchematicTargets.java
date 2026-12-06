package com.volytrafly.building;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.ShulkerBoxBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;

@SuppressWarnings("resource")
public final class SchematicTargets {
    // ticks before a chunk scan is stale and redone
    private static final int RESCAN_TICKS = 100;
    // ticks a block is ignored after being unreachable
    private static final int SKIP_TICKS = 600;
    private static final int SHULKER_RESCAN_TICKS = 200;
    private static final int SHULKER_SCANS_PER_TICK = 4;
    private static final int INVENTORY_REFRESH_TICKS = 10;

    private static boolean lookedUp;
    private static Method getSchematicWorld;
    // litematica render layer range
    private static boolean layerLookedUp;
    private static Method getLayerRange;
    private static Class<?> layerRangeClass;
    private static Method layerRangeCheck;

    private final HashMap<Long, ChunkScan> scans = new HashMap<>();
    private final HashMap<Long, Integer> skipped = new HashMap<>();
    private final HashMap<Long, ShulkerScan> shulkerScans = new HashMap<>();
    private BlockPos shulkerTarget;
    private final HashSet<Item> inventoryItems = new HashSet<>();
    private int inventoryReadAt = -INVENTORY_REFRESH_TICKS;
    private int tick;
    private BlockPos target;
    private boolean scanFailed;
    // worlds the scans/target belong to
    private ClientLevel scannedWorld;
    private Level scannedSchematic;
    private Object layerRange;

    // block we're flying to, or null
    public BlockPos target() {
        return target;
    }

    // set once if reading a schematic chunk failed (litematica internals changed), so we can tell the user
    public boolean takeScanFailure() {
        boolean failed = scanFailed;
        scanFailed = false;
        return failed;
    }

    // schematic world, null if no litematica or nothing loaded
    public static Level world() {
        return schematicWorld();
    }

    // schematic has its own block at pos that we shouldn't fly into
    public static boolean occupies(Level schematic, BlockPos pos) {
        try {
            if (!schematic.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) return false;
            BlockState state = schematic.getBlockState(pos);
            return !state.isAir() && !(state.getBlock() instanceof LiquidBlock);
        } catch (Exception t) {
            return false;
        }
    }

    // litematica present with a schematic world loaded
    public static boolean schematicLoaded() {
        return schematicWorld() != null;
    }

    public void reset() {
        shulkerScans.clear();
        shulkerTarget = null;
        scans.clear();
        skipped.clear();
        inventoryItems.clear();
        inventoryReadAt = -INVENTORY_REFRESH_TICKS;
        target = null;
        scanFailed = false;
        scannedWorld = null;
        scannedSchematic = null;
    }

    // skip current target for a while (unreachable etc)
    public void skipTarget() {
        if (target == null) return;
        skipped.put(target.asLong(), tick + SKIP_TICKS);
        target = null;
    }

    // every tick while flying with schematic targeting on
    public BlockPos update(ClientLevel real, Player player, int chunkRadius) {
        tick++;

        Level schematic = schematicWorld();
        if (scannedWorld != real || (schematic != null && scannedSchematic != schematic)) {
            reset();
            scannedWorld = real;
            scannedSchematic = schematic;
        }

        if (schematic == null) {
            if (!scans.isEmpty() || target != null) reset();
            return null;
        }

        layerRange = currentLayerRange();

        // item of the block being flown to is rechecked each tick
        if (target != null || tick - inventoryReadAt >= INVENTORY_REFRESH_TICKS) readInventory(player);

        int playerChunkX = player.blockPosition().getX() >> 4;
        int playerChunkZ = player.blockPosition().getZ() >> 4;

        scanOneChunk(real, schematic, playerChunkX, playerChunkZ, chunkRadius);
        forgetFarChunks(playerChunkX, playerChunkZ, chunkRadius + 2);
        skipped.values().removeIf(until -> until <= tick);

        if (target != null && noLongerNeeded(real, schematic, target)) target = null;
        if (target == null) target = pickNearest(real, schematic, player.position());
        return target;
    }

    // shulker boxes (restocking)

    // forget the picked shulker
    public void clearShulker() {
        shulkerTarget = null;
    }

    // skip this shulker for a while, go to next nearest
    public void skipShulker() {
        if (shulkerTarget == null) return;
        skipped.put(shulkerTarget.asLong(), tick + SKIP_TICKS);
        shulkerTarget = null;
    }

    // nearest shulker in loaded chunks, for when nothing is left to place
    public BlockPos updateShulker(ClientLevel real, Player player, int chunkRadius) {
        if (shulkerTarget != null && shulkerGone(real, shulkerTarget)) shulkerTarget = null;

        int centreX = player.blockPosition().getX() >> 4;
        int centreZ = player.blockPosition().getZ() >> 4;
        scanShulkerChunks(real, centreX, centreZ, chunkRadius);
        shulkerScans.keySet().removeIf(key ->
            Math.abs((int) (key >> 32) - centreX) > chunkRadius + 2 || Math.abs(key.intValue() - centreZ) > chunkRadius + 2);

        if (shulkerTarget == null) shulkerTarget = pickNearestShulker(real, player.position());
        return shulkerTarget;
    }

    private boolean shulkerGone(ClientLevel real, BlockPos pos) {
        if (skipped.containsKey(pos.asLong())) return true;
        if (real.isOutsideBuildHeight(pos) || !real.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4)) return true;
        return !(real.getBlockState(pos).getBlock() instanceof ShulkerBoxBlock);
    }

    private void scanShulkerChunks(ClientLevel real, int centreX, int centreZ, int radius) {
        for (int n = 0; n < SHULKER_SCANS_PER_TICK; n++) {
            long bestKey = 0;
            int bestScore = Integer.MAX_VALUE;
            boolean found = false;

            for (int dx = -radius; dx <= radius; dx++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    int chunkX = centreX + dx, chunkZ = centreZ + dz;
                    if (!real.getChunkSource().hasChunk(chunkX, chunkZ)) continue;

                    ShulkerScan scan = shulkerScans.get(chunkKey(chunkX, chunkZ));
                    int score;
                    if (scan == null) score = dx * dx + dz * dz;
                    else if (tick - scan.scannedAt >= SHULKER_RESCAN_TICKS) score = 100_000 - (tick - scan.scannedAt);
                    else continue;

                    if (score < bestScore) {
                        bestScore = score;
                        bestKey = chunkKey(chunkX, chunkZ);
                        found = true;
                    }
                }
            }

            if (!found) return;
            shulkerScans.put(bestKey, scanShulkers(real, (int) (bestKey >> 32), (int) bestKey));
        }
    }

    private ShulkerScan scanShulkers(ClientLevel real, int chunkX, int chunkZ) {
        ShulkerScan scan = new ShulkerScan(tick);

        try {
            ChunkAccess chunk = real.getChunk(chunkX, chunkZ);
            LevelChunkSection[] sections = chunk.getSections();

            for (int index = 0; index < sections.length; index++) {
                LevelChunkSection section = sections[index];
                if (section == null || section.hasOnlyAir()) continue;
                if (!section.maybeHas(state -> state.getBlock() instanceof ShulkerBoxBlock)) continue;

                int baseY = (chunk.getMinSectionY() + index) << 4;
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            if (section.getBlockState(x, y, z).getBlock() instanceof ShulkerBoxBlock) {
                                scan.shulkers.add(BlockPos.asLong((chunkX << 4) + x, baseY + y, (chunkZ << 4) + z));
                            }
                        }
                    }
                }
            }
        } catch (Exception t) {
            scanFailed = true;
        }

        return scan;
    }

    private BlockPos pickNearestShulker(ClientLevel real, Vec3 from) {
        BlockPos best = null;
        double bestSq = Double.MAX_VALUE;

        for (Map.Entry<Long, ShulkerScan> entry : shulkerScans.entrySet()) {
            ShulkerScan scan = entry.getValue();
            if (scan.shulkers.size == 0 || chunkDistanceSq(entry.getKey(), from) >= bestSq) continue;

            for (int i = 0; i < scan.shulkers.size; i++) {
                BlockPos pos = BlockPos.of(scan.shulkers.values[i]);
                double dx = pos.getX() + 0.5 - from.x(), dy = pos.getY() + 0.5 - from.y(), dz = pos.getZ() + 0.5 - from.z();
                double distanceSq = dx * dx + dy * dy + dz * dz;
                if (distanceSq >= bestSq) continue;
                if (shulkerGone(real, pos)) continue;

                bestSq = distanceSq;
                best = pos;
            }
        }

        return best;
    }

    // Litematica

    private static Level schematicWorld() {
        if (!lookedUp) {
            lookedUp = true;
            try {
                Class<?> handler = Class.forName("fi.dy.masa.litematica.world.SchematicWorldHandler");
                getSchematicWorld = handler.getMethod("getSchematicWorld");
            } catch (ReflectiveOperationException | LinkageError notInstalled) {
                getSchematicWorld = null;
            }
        }
        if (getSchematicWorld == null) return null;

        try {
            return getSchematicWorld.invoke(null) instanceof Level level ? level : null;
        } catch (Exception t) {
            return null;
        }
    }

    private static Object currentLayerRange() {
        if (!layerLookedUp) {
            layerLookedUp = true;
            try {
                Class<?> data = Class.forName("fi.dy.masa.litematica.data.DataManager");
                getLayerRange = data.getMethod("getRenderLayerRange");
            } catch (ReflectiveOperationException | LinkageError notThere) {
                getLayerRange = null;
            }
        }
        if (getLayerRange == null) return null;

        try {
            Object range = getLayerRange.invoke(null);
            if (range == null) return null;
            if (layerRangeClass != range.getClass()) {
                layerRangeClass = range.getClass();
                layerRangeCheck = null;
                for (Method method : layerRangeClass.getMethods()) {
                    Class<?>[] types = method.getParameterTypes();
                    if (method.getName().equals("isPositionWithinRange") && types.length == 3
                        && types[0] == int.class && types[1] == int.class && types[2] == int.class) {
                        layerRangeCheck = method;
                        break;
                    }
                }
            }
            return layerRangeCheck == null ? null : range;
        } catch (Exception t) {
            return null;
        }
    }

    private boolean inLayerRange(BlockPos pos) {
        if (layerRange == null || layerRangeCheck == null) return true;
        try {
            return !(layerRangeCheck.invoke(layerRange, pos.getX(), pos.getY(), pos.getZ()) instanceof Boolean shown) || shown;
        } catch (Exception t) {
            return true;
        }
    }

    private void readInventory(Player player) {
        inventoryReadAt = tick;
        inventoryItems.clear();
        int size = player.getInventory().getContainerSize();
        for (int slot = 0; slot < size; slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!stack.isEmpty()) inventoryItems.add(stack.getItem());
        }
    }

    // scanning

    private void scanOneChunk(ClientLevel real, Level schematic, int centreX, int centreZ, int radius) {
        long bestKey = 0;
        int bestScore = Integer.MAX_VALUE;
        boolean found = false;

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                // loaded area is a square, corners count too
                int distanceSq = dx * dx + dz * dz;

                int chunkX = centreX + dx, chunkZ = centreZ + dz;
                if (!schematic.getChunkSource().hasChunk(chunkX, chunkZ)) continue;
                if (!real.getChunkSource().hasChunk(chunkX, chunkZ)) continue;

                ChunkScan scan = scans.get(chunkKey(chunkX, chunkZ));
                int score;
                if (scan == null) score = distanceSq;
                else if (tick - scan.scannedAt >= RESCAN_TICKS) score = 100_000 - (tick - scan.scannedAt);
                else continue;

                if (score < bestScore) {
                    bestScore = score;
                    bestKey = chunkKey(chunkX, chunkZ);
                    found = true;
                }
            }
        }

        if (found) scans.put(bestKey, scanChunk(real, schematic, (int) (bestKey >> 32), (int) bestKey));
    }

    private ChunkScan scanChunk(ClientLevel real, Level schematic, int chunkX, int chunkZ) {
        ChunkScan scan = new ChunkScan(tick);

        try {
            ChunkAccess chunk = schematic.getChunk(chunkX, chunkZ);
            LevelChunkSection[] sections = chunk.getSections();
            BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();

            for (int index = 0; index < sections.length; index++) {
                LevelChunkSection section = sections[index];
                if (section == null || section.hasOnlyAir()) continue;

                int baseY = (chunk.getMinSectionY() + index) << 4;
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            BlockState wanted = section.getBlockState(x, y, z);
                            if (wanted.isAir()) continue;

                            Item item = wanted.getBlock().asItem();
                            if (item == Items.AIR) continue;

                            pos.set((chunkX << 4) + x, baseY + y, (chunkZ << 4) + z);
                            // outside world height reads as void air
                            if (real.isOutsideBuildHeight(pos)) continue;
                            BlockState existing = real.getBlockState(pos);
                            if (!existing.canBeReplaced() || existing.is(wanted.getBlock())) continue;

                            scan.add(item, pos.asLong());
                        }
                    }
                }
            }
        } catch (Exception t) {
            scanFailed = true;
        }

        return scan;
    }

    private void forgetFarChunks(int centreX, int centreZ, int radius) {
        Iterator<Long> keys = scans.keySet().iterator();
        while (keys.hasNext()) {
            long key = keys.next();
            int chunkX = (int) (key >> 32), chunkZ = (int) key;
            if (Math.abs(chunkX - centreX) > radius || Math.abs(chunkZ - centreZ) > radius) keys.remove();
        }
    }

    // picking

    private boolean noLongerNeeded(ClientLevel real, Level schematic, BlockPos pos) {
        if (skipped.containsKey(pos.asLong())) return true;

        // unloaded chunk reads as void air = replaceable
        if (real.isOutsideBuildHeight(pos)) return true;
        int chunkX = pos.getX() >> 4, chunkZ = pos.getZ() >> 4;
        if (!real.getChunkSource().hasChunk(chunkX, chunkZ)) return true;
        if (!schematic.getChunkSource().hasChunk(chunkX, chunkZ)) return true;

        BlockState wanted = schematic.getBlockState(pos);
        if (wanted.isAir()) return true;

        // layers litematica isn't showing
        if (!inLayerRange(pos)) return true;

        Item item = wanted.getBlock().asItem();
        if (item == Items.AIR || !inventoryItems.contains(item)) return true;

        BlockState existing = real.getBlockState(pos);
        return !existing.canBeReplaced() || existing.is(wanted.getBlock());
    }

    private BlockPos pickNearest(ClientLevel real, Level schematic, Vec3 from) {
        ArrayList<Map.Entry<Long, ChunkScan>> ordered = new ArrayList<>(scans.entrySet());
        ordered.removeIf(entry -> entry.getValue().isEmpty());
        ordered.sort(Comparator.comparingDouble(entry -> chunkDistanceSq(entry.getKey(), from)));

        BlockPos best = null;
        double bestSq = Double.MAX_VALUE;

        for (Map.Entry<Long, ChunkScan> entry : ordered) {
            if (chunkDistanceSq(entry.getKey(), from) >= bestSq) break;

            for (Map.Entry<Item, LongList> items : entry.getValue().byItem.entrySet()) {
                if (!inventoryItems.contains(items.getKey())) continue;

                LongList blocks = items.getValue();
                for (int i = 0; i < blocks.size; i++) {
                    BlockPos pos = BlockPos.of(blocks.values[i]);
                    double dx = pos.getX() + 0.5 - from.x(), dy = pos.getY() + 0.5 - from.y(), dz = pos.getZ() + 0.5 - from.z();
                    double distanceSq = dx * dx + dy * dy + dz * dz;
                    if (distanceSq >= bestSq) continue;
                    if (noLongerNeeded(real, schematic, pos)) continue;

                    bestSq = distanceSq;
                    best = pos;
                }
            }
        }

        return best;
    }

    private static double chunkDistanceSq(long key, Vec3 from) {
        int minX = ((int) (key >> 32)) << 4, minZ = ((int) key) << 4;
        double dx = Math.max(Math.max(minX - from.x(), 0), from.x() - (minX + 16));
        double dz = Math.max(Math.max(minZ - from.z(), 0), from.z() - (minZ + 16));
        return dx * dx + dz * dz;
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    // storage

    private static final class ChunkScan {
        final int scannedAt;
        final HashMap<Item, LongList> byItem = new HashMap<>();

        ChunkScan(int scannedAt) {
            this.scannedAt = scannedAt;
        }

        void add(Item item, long pos) {
            LongList list = byItem.get(item);
            if (list == null) {
                list = new LongList();
                byItem.put(item, list);
            }
            list.add(pos);
        }

        boolean isEmpty() {
            return byItem.isEmpty();
        }
    }

    private static final class ShulkerScan {
        final int scannedAt;
        final LongList shulkers = new LongList();

        ShulkerScan(int scannedAt) {
            this.scannedAt = scannedAt;
        }
    }

    private static final class LongList {
        long[] values = new long[16];
        int size;

        void add(long value) {
            if (size == values.length) values = Arrays.copyOf(values, size * 2);
            values[size++] = value;
        }
    }
}
