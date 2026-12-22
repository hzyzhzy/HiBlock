package com.hzy.aidstudio.client;

import com.hzy.aidstudio.AIStudio;
import com.hzy.aidstudio.DesignDef;
import com.hzy.aidstudio.DesignRuntime;
import com.hzy.aidstudio.StudioBlockEntity;
import com.hzy.aidstudio.client.hd.HdBlockKeys;
import com.hzy.aidstudio.client.hd.HdBlockRenderer;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * 所有 aidstudio 方块的客户端几何：标准整砖/半砖/楼梯按实际 BlockState 的普通形状绘制，
 * OBJECT 只画暴露面、以锚点为原点覆盖 width×height×depth 格；定义或贴图缺失时画紫黑棋盘格兜底。
 *
 * <p>v0.2：当 t8 独立纹理通道对某 mesh 的全部材质都已 READY（binding 非占位且 albedo native）时，
 * 交给 {@link HdBlockRenderer} 用统一 GLSL 直接采样 GL_TEXTURE_2D_ARRAY 的 albedo/normal/PBR（不经默认图集）；
 * 否则立即走原有原版管线：16×16 albedo 动态贴图 + 固定面亮度 + 世界光照图，PBR emissive 只做整材质全亮近似。
 * 每帧重新查询 binding，revision 更新/淘汰/登出后自动切换且瞬时降级回 16×16。
 */
public final class StudioRenderer implements BlockEntityRenderer<StudioBlockEntity> {
    private static final int[][] NORMALS = {
            {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}
    };

    public StudioRenderer(BlockEntityRendererProvider.Context context) {
    }

    @Override
    public int getViewDistance() {
        return 96;
    }

    /** 多格对象只挂在锚点 BE 上，离屏也交给全局列表再由 render() 内按实际包围盒裁剪。 */
    @Override
    public boolean shouldRenderOffScreen(StudioBlockEntity be) {
        return "object".equals(be.getVariant());
    }

    @Override
    public void render(StudioBlockEntity be, float partialTick, PoseStack poseStack, MultiBufferSource buffer,
                       int packedLight, int packedOverlay) {
        Level level = be.getLevel();
        if (level == null || poseStack == null || buffer == null) return;
        String variant = be.getVariant();
        if (variant == null) variant = "";
        if ("void".equals(variant)) return;

        DesignDef def = be.getDesign();
        if (def == null) {
            String id = be.getDesignId();
            if (id != null && !id.isEmpty()) def = DesignRuntime.find(id);
        }

        if (StandardShapes.isStandard(variant) || (variant.isEmpty() && be.isStandard())) {
            renderStandard(be, variant.isEmpty() ? "full" : variant, def, poseStack, buffer, packedLight, packedOverlay);
        } else {
            renderObject(be, def, level, poseStack, buffer, packedLight, packedOverlay);
        }
    }

    private void renderStandard(StudioBlockEntity be, String variant, DesignDef def, PoseStack poseStack,
                                MultiBufferSource buffer, int packedLight, int packedOverlay) {
        StudioGeometry.Mesh mesh;
        try {
            mesh = StandardShapes.mesh(variant, be.getBlockState());
        } catch (Throwable t) {
            AIStudio.LOGGER.error("标准形态 {} 的网格构建失败，退回整砖轮廓", variant, t);
            mesh = null;
        }
        if (mesh == null) mesh = StandardShapes.cubeMesh();

        if (def == null) {
            int slot = be.getMaterialSlot();
            if (slot >= 0) def = DesignRuntime.find("material_" + slot);
        }
        // HD 优先：通道未创建/未就绪/失败/淘汰/登出时 tryDraw 立即返回 false，下面照常走 16×16
        int slot = be.getMaterialSlot();
        if (slot >= 0) {
            String key = HdBlockKeys.standard(slot);
            if (HdBlockRenderer.tryDraw(mesh, new String[]{key}, poseStack, null, BlockPos.ZERO, packedLight)) return;
        }
        ClientDesignStore store = ClientDesignStore.get();
        ClientDesignStore.Entry entry = def != null ? store.entry(def) : store.fallback();
        if (entry == null || entry.def == null) entry = store.fallback();
        if (entry == null) return;
        drawMesh(mesh, entry, null, BlockPos.ZERO, poseStack, buffer, packedLight, packedOverlay);
    }

    private void renderObject(StudioBlockEntity be, DesignDef def, Level level, PoseStack poseStack,
                              MultiBufferSource buffer, int packedLight, int packedOverlay) {
        BlockPos pos = be.getBlockPos();
        LevelRenderer levelRenderer = Minecraft.getInstance().levelRenderer;
        Frustum frustum = levelRenderer != null ? levelRenderer.getFrustum() : null;
        if (frustum != null && !frustum.isVisible(be.getRenderBoundingBox())) return;

        ClientDesignStore store = ClientDesignStore.get();
        if (def != null && def.kind == DesignDef.Kind.OBJECT) {
            ClientDesignStore.Entry entry = store.entry(def);
            if (entry != null && entry.def != null) {
                StudioGeometry.Mesh mesh = entry.objectMesh();
                if (mesh != null) {
                    if (mesh.quadCount() > 0) {
                        String[] keys = HdBlockKeys.forMesh(true, def.id, -1, mesh.materials);
                        if (!HdBlockRenderer.tryDraw(mesh, keys, poseStack, level, pos, packedLight)) {
                            drawMesh(mesh, entry, level, pos, poseStack, buffer, packedLight, packedOverlay);
                        }
                    }
                    return;
                }
            }
        }
        // 定义未同步、已被删除或网格构建失败：在锚点留一个棋盘格整砖，避免世界中出现不可见方块
        ClientDesignStore.Entry fallback = store.fallback();
        if (fallback != null) {
            drawMesh(StandardShapes.cubeMesh(), fallback, null, pos, poseStack, buffer, packedLight, packedOverlay);
        }
    }

    private static void drawMesh(StudioGeometry.Mesh mesh, ClientDesignStore.Entry entry, Level level, BlockPos pos,
                                 PoseStack poseStack, MultiBufferSource buffer, int packedLight, int packedOverlay) {
        PoseStack.Pose pose = poseStack.last();
        Matrix4f matrix = pose.pose();
        Matrix3f normalMatrix = pose.normal();
        for (int material = 0; material < mesh.materials; material++) {
            VertexConsumer consumer = null;
            for (int face = 0; face < StudioGeometry.FACE_COUNT; face++) {
                StudioGeometry.Part part = mesh.part(material, face);
                if (part == null || part.count == 0) continue;
                if (consumer == null) {
                    RenderType type = entry.renderType(material);
                    if (type == null) break;
                    consumer = buffer.getBuffer(type);
                }
                int[] normal = NORMALS[face];
                boolean emissive = entry.isEmissive(material);
                float shade = emissive ? 1.0f : part.shade;
                float[] data = part.data;
                for (int q = 0; q < part.count; q++) {
                    int base = q * StudioGeometry.STRIDE;
                    int light = emissive ? LightTexture.FULL_BRIGHT : packedLight;
                    if (!emissive && level != null) {
                        BlockPos sample = BlockPos.containing(pos.getX() + data[base + 20],
                                pos.getY() + data[base + 21], pos.getZ() + data[base + 22]);
                        int sampled = LevelRenderer.getLightColor(level, sample);
                        if (sampled != 0) light = sampled;
                    }
                    for (int v = 0; v < 4; v++) {
                        int p = base + v * 3;
                        int t = base + 12 + v * 2;
                        consumer.vertex(matrix, data[p], data[p + 1], data[p + 2])
                                .color(shade, shade, shade, 1.0f)
                                .uv(data[t], data[t + 1])
                                .overlayCoords(packedOverlay)
                                .uv2(light)
                                .normal(normalMatrix, normal[0], normal[1], normal[2])
                                .endVertex();
                    }
                }
            }
        }
    }
}
