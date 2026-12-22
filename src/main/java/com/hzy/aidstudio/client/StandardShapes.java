package com.hzy.aidstudio.client;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.Half;
import net.minecraft.world.level.block.state.properties.SlabType;
import net.minecraft.world.level.block.state.properties.StairsShape;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 标准形态的几何来源：读取我方方块的实际 BlockState 属性，套到原版橡木半砖/楼梯的参照状态上取外轮廓，
 * 再体素化为 16³ 掩码。这样上下半砖、双半砖、楼梯的 facing/half/shape 组合与普通方块一致。
 */
final class StandardShapes {
    private StandardShapes() {}

    private static final int N = 16;
    private static final byte[] CUBE_MASK = cubeMask();
    private static final StudioGeometry.Mesh CUBE_MESH =
            StudioGeometry.build(CUBE_MASK, N, N, N, 1, 1.0 / N);
    private static final Map<String, StudioGeometry.Mesh> MESHES = new ConcurrentHashMap<>();

    static boolean isStandard(String variant) {
        return "full".equals(variant) || "slab".equals(variant) || "stairs".equals(variant);
    }

    static StudioGeometry.Mesh cubeMesh() {
        return CUBE_MESH;
    }

    /** 未知形态或缺属性时的标准网格；返回 null 表示 variant 不是标准形态。 */
    static StudioGeometry.Mesh mesh(String variant, BlockState state) {
        if (!isStandard(variant)) return null;
        if ("full".equals(variant)) return CUBE_MESH;
        String key = keyOf(variant, state);
        StudioGeometry.Mesh cached = MESHES.get(key);
        if (cached != null) return cached;
        StudioGeometry.Mesh built = build(variant, state);
        StudioGeometry.Mesh raced = MESHES.putIfAbsent(key, built);
        return raced != null ? raced : built;
    }

    private static String keyOf(String variant, BlockState state) {
        if ("slab".equals(variant)) {
            SlabType type = state != null && state.hasProperty(SlabBlock.TYPE)
                    ? state.getValue(SlabBlock.TYPE) : SlabType.BOTTOM;
            return "slab:" + type;
        }
        Direction facing = state != null && state.hasProperty(StairBlock.FACING)
                ? state.getValue(StairBlock.FACING) : Direction.NORTH;
        Half half = state != null && state.hasProperty(StairBlock.HALF)
                ? state.getValue(StairBlock.HALF) : Half.BOTTOM;
        StairsShape shape = state != null && state.hasProperty(StairBlock.SHAPE)
                ? state.getValue(StairBlock.SHAPE) : StairsShape.STRAIGHT;
        return "stairs:" + facing + ":" + half + ":" + shape;
    }

    private static StudioGeometry.Mesh build(String variant, BlockState state) {
        VoxelShape shape;
        if ("slab".equals(variant)) {
            SlabType type = state != null && state.hasProperty(SlabBlock.TYPE)
                    ? state.getValue(SlabBlock.TYPE) : SlabType.BOTTOM;
            shape = Blocks.OAK_SLAB.defaultBlockState().setValue(SlabBlock.TYPE, type)
                    .getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        } else {
            Direction facing = state != null && state.hasProperty(StairBlock.FACING)
                    ? state.getValue(StairBlock.FACING) : Direction.NORTH;
            Half half = state != null && state.hasProperty(StairBlock.HALF)
                    ? state.getValue(StairBlock.HALF) : Half.BOTTOM;
            StairsShape stairShape = state != null && state.hasProperty(StairBlock.SHAPE)
                    ? state.getValue(StairBlock.SHAPE) : StairsShape.STRAIGHT;
            shape = Blocks.OAK_STAIRS.defaultBlockState()
                    .setValue(StairBlock.FACING, facing)
                    .setValue(StairBlock.HALF, half)
                    .setValue(StairBlock.SHAPE, stairShape)
                    .getShape(EmptyBlockGetter.INSTANCE, BlockPos.ZERO);
        }
        return StudioGeometry.build(voxelize(shape), N, N, N, 1, 1.0 / N);
    }

    static byte[] voxelize(VoxelShape shape) {
        byte[] mask = new byte[N * N * N];
        for (AABB box : shape.toAabbs()) {
            int x0 = clamp16((int) Math.round(box.minX * N)), x1 = clamp16((int) Math.round(box.maxX * N));
            int y0 = clamp16((int) Math.round(box.minY * N)), y1 = clamp16((int) Math.round(box.maxY * N));
            int z0 = clamp16((int) Math.round(box.minZ * N)), z1 = clamp16((int) Math.round(box.maxZ * N));
            for (int y = y0; y < y1; y++) {
                for (int z = z0; z < z1; z++) {
                    for (int x = x0; x < x1; x++) mask[(y * N + z) * N + x] = 1;
                }
            }
        }
        return mask;
    }

    private static int clamp16(int v) {
        return v < 0 ? 0 : Math.min(v, N);
    }

    private static byte[] cubeMask() {
        byte[] mask = new byte[N * N * N];
        java.util.Arrays.fill(mask, (byte) 1);
        return mask;
    }
}
