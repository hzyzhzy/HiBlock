package com.hzy.aidstudio.client;

import com.hzy.aidstudio.AIStudio;
import com.hzy.aidstudio.DesignDef;
import com.hzy.aidstudio.DesignRuntime;
import com.hzy.aidstudio.StudioBlockItem;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

/**
 * 标准方块物品（整砖/半砖/楼梯）的动态 BEWLR：物品栏/创造栏/快捷栏的 GUI 平面图标、掉落物、展示框与第一/第三人称手持，
 * 全部使用 {@link ClientDesignStore} 已缓存的 16×16 albedo 动态贴图（独立 DynamicTexture，不走默认方块图集）。
 *
 * <p>每次渲染按 ItemStack 的材质槽现查 DesignRuntime.clientDesign("material_N") + ClientDesignStore.entry(def)：
 * revision 变化时 ClientDesignStore 释放旧 DynamicTexture 并新建，下一次渲染自动用新 albedo；登出/重载清空后回退紫黑占位。
 * 本类不持有 Entry/纹理引用，不新建 DynamicTexture、Geometry 或 RenderType；所有物品共用一个 BEWLR 单例与少量标准网格缓存。
 *
 * <p>GUI：纯 2D 平面轮廓（整砖方块、半砖下半矩形、楼梯 L 形台阶，见 {@link StudioItemIconLayout}），直接铺当前 albedo，
 * 受游戏内 item model display.gui 恒等变换影响（无旋转），由 ItemRenderer 的 GUI pose 缩放映射到槽位。
 * 手持/掉落/固定：复用 StandardShapes 的标准形态网格与 albedo 动态贴图，按面亮度 + packedLight 顶点渲染；emissive 材质用全亮近似。
 * 高清数组通道（GL_TEXTURE_2D_ARRAY / normal / PBR）暂未用于物品渲染：物品显示跟随 16×16 动态 albedo 与 revision，
 * 不以 HD 通道是否 READY 为条件（详见 docs/ITEM_DYNAMIC_RENDERING.md）。
 */
public final class StudioItemRenderer extends BlockEntityWithoutLevelRenderer {
    private static final int[][] NORMALS = {
            {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}
    };
    private static volatile String lastWarn;
    private static StudioItemRenderer instance;

    private StudioGeometry.Mesh fullMesh;
    private StudioGeometry.Mesh slabMesh;
    private StudioGeometry.Mesh stairsMesh;

    public static StudioItemRenderer instance() {
        if (instance == null) instance = new StudioItemRenderer();
        return instance;
    }

    private StudioItemRenderer() {
        super(Minecraft.getInstance().getBlockEntityRenderDispatcher(), Minecraft.getInstance().getEntityModels());
    }

    @Override
    public void renderByItem(ItemStack stack, ItemDisplayContext displayContext, PoseStack poseStack,
                             MultiBufferSource buffer, int packedLight, int packedOverlay) {
        if (stack == null || stack.isEmpty() || poseStack == null || buffer == null || displayContext == null) return;
        try {
            if (!(stack.getItem() instanceof StudioBlockItem item)) return;
            int slot = item.getMaterialSlot();
            String variant = item.getVariant();
            ClientDesignStore store = ClientDesignStore.get();
            DesignDef def = slot >= 0 ? DesignRuntime.clientDesign("material_" + slot) : null;
            ClientDesignStore.Entry entry = def != null ? store.entry(def) : store.fallback();
            if (entry == null || entry.def == null) entry = store.fallback();
            if (entry == null) return;
            RenderType type = entry.itemRenderType(0);
            if (type == null) return;
            if (displayContext == ItemDisplayContext.GUI) {
                drawGuiIcon(variant, type, poseStack, buffer, packedOverlay);
            } else {
                drawBlockModel(meshFor(variant), entry, type, poseStack, buffer, packedLight, packedOverlay);
            }
        } catch (Throwable t) {
            // 渲染线程不能因单件物品异常崩游戏；记录一次并在下一帧继续尝试（revision/资源恢复后可自愈）
            String message = t.toString();
            if (!message.equals(lastWarn)) {
                lastWarn = message;
                AIStudio.LOGGER.warn("[aidstudio][item] dynamic item render failed, icon/hand skipped: {}", message);
            }
        }
    }

    /** GUI/创造栏/快捷栏的平面图标：按 variant 的静态 L 形/半高/方形轮廓直接铺当前 albedo。 */
    private static void drawGuiIcon(String variant, RenderType type, PoseStack poseStack, MultiBufferSource buffer, int packedOverlay) {
        float[] layout = StudioItemIconLayout.layout(variant);
        if (layout.length == 0) return;
        PoseStack.Pose pose = poseStack.last();
        Matrix4f matrix = pose.pose();
        Matrix3f normalMatrix = pose.normal();
        VertexConsumer consumer = buffer.getBuffer(type);
        float z = StudioItemIconLayout.Z;
        for (int quad = 0; quad < layout.length; quad += 16) {
            for (int v = 0; v < 4; v++) {
                int at = quad + v * 4;
                consumer.vertex(matrix, layout[at], layout[at + 1], z)
                        .color(1.0f, 1.0f, 1.0f, 1.0f)
                        .uv(layout[at + 2], layout[at + 3])
                        .overlayCoords(packedOverlay)
                        .uv2(LightTexture.FULL_BRIGHT)
                        .normal(normalMatrix, 0.0f, 0.0f, 1.0f)
                        .endVertex();
            }
        }
    }

    /** 手持 / 掉落物 / 展示框：整砖/半砖/楼梯的不同三维轮廓，使用同一动态 albedo。 */
    private static void drawBlockModel(StudioGeometry.Mesh mesh, ClientDesignStore.Entry entry, RenderType type,
                                       PoseStack poseStack, MultiBufferSource buffer, int packedLight, int packedOverlay) {
        if (mesh == null) return;
        PoseStack.Pose pose = poseStack.last();
        Matrix4f matrix = pose.pose();
        Matrix3f normalMatrix = pose.normal();
        VertexConsumer consumer = buffer.getBuffer(type);
        boolean emissive = entry.isEmissive(0);
        int light = emissive ? LightTexture.FULL_BRIGHT : packedLight;
        for (int face = 0; face < StudioGeometry.FACE_COUNT; face++) {
            StudioGeometry.Part part = mesh.part(0, face);
            if (part == null || part.count == 0) continue;
            int[] normal = NORMALS[face];
            float shade = emissive ? 1.0f : part.shade;
            float[] data = part.data;
            for (int q = 0; q < part.count; q++) {
                int base = q * StudioGeometry.STRIDE;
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

    /** 标准形态网格只构建一次并复用 StandardShapes 的内部缓存；半砖取底半砖，楼梯取朝北直楼梯的下半。 */
    private StudioGeometry.Mesh meshFor(String variant) {
        if ("slab".equals(variant)) {
            if (slabMesh == null) slabMesh = safeMesh("slab");
            return slabMesh;
        }
        if ("stairs".equals(variant)) {
            if (stairsMesh == null) stairsMesh = safeMesh("stairs");
            return stairsMesh;
        }
        if (fullMesh == null) fullMesh = safeMesh("full");
        return fullMesh;
    }

    private static StudioGeometry.Mesh safeMesh(String variant) {
        try {
            StudioGeometry.Mesh mesh = StandardShapes.mesh(variant, null);
            if (mesh != null) return mesh;
        } catch (Throwable t) {
            AIStudio.LOGGER.error("[aidstudio][item] 构建物品三维形态 {} 失败，回退整砖轮廓", variant, t);
        }
        return StandardShapes.cubeMesh();
    }
}
