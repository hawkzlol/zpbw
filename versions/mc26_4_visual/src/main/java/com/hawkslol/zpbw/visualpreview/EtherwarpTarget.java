package com.hawkslol.zpbw.visualpreview;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.Pose;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.piston.PistonHeadBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.util.function.BiFunction;

/** The 26.3 EtherwarpPredictor and EtherwarpRaycast geometry, evaluated from the observed local pose. */
final class EtherwarpTarget {
    private EtherwarpTarget() {}

    static BlockPos observed(Minecraft client) {
        var player = client.player;
        var level = client.level;
        if (level == null || player == null || client.getCameraEntity() != player || player.isSpectator()) return null;
        boolean sneaking = player.isShiftKeyDown() || client.options.keyShift.isDown();
        int distance = range(player.getMainHandItem(), sneaking);
        if (distance == 0) return null;
        Pose pose = sneaking || player.isCrouching() ? Pose.CROUCHING : player.getPose();
        Vec3 start = player.position().add(0, player.getDimensions(pose).eyeHeight(), 0);
        Vec3 end = start.add(direction(player.getYRot(), player.getXRot()).scale(distance));
        return trace(level, level.getChunkSource()::getChunkNow, start, end);
    }

    static int range(ItemStack held, boolean sneaking) {
        if (held.isEmpty()) return 0;
        var custom = held.get(DataComponents.CUSTOM_DATA);
        if (custom == null) return 0;
        var data = custom.copyTag();
        var tag = data.getCompound("ExtraAttributes").orElse(data);
        String id = tag.getStringOr("id", "");
        boolean eligible = id.equals("ETHERWARP_CONDUIT") || (sneaking && tag.getIntOr("ethermerge", 0) == 1
                && (id.equals("ASPECT_OF_THE_END") || id.equals("ASPECT_OF_THE_VOID")));
        int tuning = tag.getIntOr("tuned_transmission", 0);
        return eligible && tuning >= 0 && tuning <= 4 ? 57 + tuning : 0;
    }

    static Vec3 direction(float yaw, float pitch) {
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        double horizontal = Math.cos(p);
        return new Vec3(-Math.sin(y) * horizontal, -Math.sin(p), Math.cos(y) * horizontal);
    }

    static BlockPos trace(BlockGetter level, BiFunction<Integer, Integer, ? extends BlockGetter> loadedChunks,
                          Vec3 start, Vec3 end) {
        if (!finite(start) || !finite(end)) return null;
        int x = floor(start.x), y = floor(start.y), z = floor(start.z);
        int endX = floor(end.x), endY = floor(end.y), endZ = floor(end.z);
        double dx = end.x - start.x, dy = end.y - start.y, dz = end.z - start.z;
        int sx = (int) Math.signum(dx), sy = (int) Math.signum(dy), sz = (int) Math.signum(dz);
        double tx = Math.abs(1.0 / dx), ty = Math.abs(1.0 / dy), tz = Math.abs(1.0 / dz);
        double mx = firstBoundary(x, start.x, sx, dx);
        double my = firstBoundary(y, start.y, sy, dy);
        double mz = firstBoundary(z, start.z, sz, dz);
        int chunkX = 0, chunkZ = 0;
        BlockGetter chunk = null;
        var cell = new BlockPos.MutableBlockPos();
        // A valid ability ray crosses at most 109 cells. Preserve the reference's boundary and tie ordering.
        for (int step = 0; step < 192; step++) {
            if (chunk == null || chunkX != (x >> 4) || chunkZ != (z >> 4)) {
                chunkX = x >> 4;
                chunkZ = z >> 4;
                chunk = loadedChunks.apply(chunkX, chunkZ);
                if (chunk == null) return null;
            }
            cell.set(x, y, z);
            BlockState state = chunk.getBlockState(cell);
            if (!passable(state.getBlock())) {
                double top = state.getCollisionShape(level, cell).max(Direction.Axis.Y);
                int feetY = y + Math.max(1, (int) Math.ceil(top));
                if (!clear(chunk.getBlockState(cell.set(x, feetY, z))) ||
                        !clear(chunk.getBlockState(cell.set(x, feetY + 1, z)))) return null;
                return new BlockPos(x, y, z);
            }
            if (x == endX && y == endY && z == endZ) return null;
            if (mx <= my && mx <= mz) { mx += tx; x += sx; }
            else if (my <= mz) { my += ty; y += sy; }
            else { mz += tz; z += sz; }
        }
        return null;
    }

    private static boolean finite(Vec3 pos) {
        return Double.isFinite(pos.x) && Double.isFinite(pos.y) && Double.isFinite(pos.z);
    }

    private static int floor(double value) { return (int) Math.floor(value); }

    private static double firstBoundary(int cell, double origin, int step, double delta) {
        return step == 0 ? Double.POSITIVE_INFINITY : Math.abs((cell + Math.max(step, 0) - origin) * (1.0 / delta));
    }

    private static boolean clear(BlockState state) {
        Block block = state.getBlock();
        if (block instanceof SignBlock || block instanceof BannerBlock || block instanceof WallBannerBlock
                || block instanceof TripWireHookBlock) return true;
        return passable(block) && !(block instanceof SkullBlock || block instanceof WallSkullBlock
                || block instanceof FlowerPotBlock || block instanceof LadderBlock || block instanceof ComparatorBlock
                || block instanceof RepeaterBlock);
    }

    private static boolean passable(Block b) {
        return b instanceof AirBlock || b == Blocks.PINK_PETALS || b == Blocks.WILDFLOWERS || b == Blocks.LEAF_LITTER
                || b instanceof FlowerBlock || b instanceof TallGrassBlock || b instanceof BushBlock
                || b instanceof TallFlowerBlock || b instanceof ShortDryGrassBlock || b instanceof TorchBlock
                || b instanceof RedstoneTorchBlock || b instanceof TripWireBlock || b instanceof RailBlock
                || b instanceof FireBlock || b instanceof VineBlock || b instanceof LiquidBlock || b instanceof SaplingBlock
                || b instanceof CropBlock || b instanceof StemBlock || b instanceof SeagrassBlock
                || b instanceof TallSeagrassBlock || b instanceof SugarCaneBlock || b instanceof MushroomBlock
                || b instanceof NetherWartBlock || b instanceof ComparatorBlock || b instanceof RepeaterBlock
                || b instanceof SmallDripleafBlock || b instanceof BigDripleafStemBlock || b instanceof DoublePlantBlock
                || b instanceof LeverBlock || b instanceof SnowLayerBlock || b instanceof BubbleColumnBlock
                || b instanceof GrowingPlantBlock || b instanceof PistonHeadBlock || b instanceof DryVegetationBlock
                || b instanceof ButtonBlock || b instanceof LanternBlock || b instanceof SkullBlock
                || b instanceof WallSkullBlock || b instanceof LadderBlock || b instanceof FlowerPotBlock
                || b instanceof WebBlock || b instanceof NetherPortalBlock || b instanceof RedstoneWireBlock;
    }
}
