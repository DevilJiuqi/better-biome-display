package com.example.darksoulsstylepatch.domain.client;

import com.example.darksoulsstylepatch.domain.DomainBox;
import com.example.darksoulsstylepatch.domain.item.DomainItems;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.world.WorldRenderEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.RenderPipelines;
import net.minecraft.client.render.LayeringTransform;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.RenderSetup;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;

/**
 * 领域选区 3D 世界渲染：在世界方块上绘制角点/选区线框 + 待确认半透明填充。
 *
 * 方案 A：改用 MC 标准渲染路径（WorldRenderContext.consumers() + RenderLayer），
 * 顶点写入 MC 的 VertexConsumerProvider，缓冲区的上传/复用/释放全部由 MC 管理，
 * 不再手动创建/关闭任何 GpuBuffer，从根本上消除选区渲染导致的堆破坏崩溃。
 */
public class DomainSelectionWorldRenderer {

    private DomainSelectionWorldRenderer() {}

    // 用 MC 标准 RenderLayer 包装现有管线（1.21.11 的 RenderLayer 重构为 of(name, RenderSetup)）
    // layeringTransform=VIEW_OFFSET_Z：给贴合方块表面的顶点加微小多边形偏移，消除 z-fighting 抖动
    private static final RenderLayer LINES_LAYER =
            RenderLayer.of("dsp_selection_lines", RenderSetup.builder(RenderPipelines.LINES)
                    .layeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING).build());
    private static final RenderLayer FILLED_LAYER =
            RenderLayer.of("dsp_selection_filled", RenderSetup.builder(RenderPipelines.DEBUG_FILLED_BOX)
                    .translucent().layeringTransform(LayeringTransform.VIEW_OFFSET_Z_LAYERING).build());

    public static void register() {
        WorldRenderEvents.BEFORE_TRANSLUCENT.register(DomainSelectionWorldRenderer::render);
    }

    private static void render(WorldRenderContext context) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player == null || mc.world == null) return;
        if (mc.player.getMainHandStack().getItem() != DomainItems.DOMAIN_WAND) return;
        DomainSelection sel = DomainInputHandler.getSelection();
        if (sel == null) return;

        VertexConsumerProvider consumers = context.consumers();
        if (consumers == null) return;

        MatrixStack matrices = context.matrices();
        Vec3d camPos = mc.gameRenderer.getCamera().getCameraPos();

        try {
            matrices.push();
            matrices.translate(-camPos.x, -camPos.y, -camPos.z);
            Matrix4f worldToCam = matrices.peek().getPositionMatrix();

            // 手持法杖时显示附近已创建的领域范围（线框 + 低透明度填充，淡金色）
            renderNearbyDomains(consumers, worldToCam, mc);

            // 累积选区（已确认的选区部分）：青色固定色线框 + 半透明填充
            // 渲染前做并集（重叠矩形拆分 + 相邻矩形合并），视觉上重叠区域只显示一层颜色面，
            // 贴合部分合成大矩形（而不是每个小方块一个矩形）
            com.example.darksoulsstylepatch.domain.DomainBoxSet acc = sel.getAccumulated();
            if (acc != null && !acc.isEmpty()) {
                com.example.darksoulsstylepatch.domain.DomainBoxSet united =
                        com.example.darksoulsstylepatch.domain.DomainBoxSet.unite(acc.getBoxes());
                for (DomainBox b : united.getBoxes()) {
                    drawWireframe(consumers, worldToCam, b.minX - 0.02f, b.minY - 0.02f, b.minZ - 0.02f,
                            b.maxX + 1.02f, b.maxY + 1.02f, b.maxZ + 1.02f, 0xFF00FFFF);
                    drawFilledBox(consumers, worldToCam, b.minX, b.minY, b.minZ,
                            b.maxX + 1, b.maxY + 1, b.maxZ + 1, 0x3000FFFF);
                }
            }

            // 当前正在绘制的 workingBox：线框 + 半透明填充（颜色随模式：NEW白/ADD绿/SUBTRACT红）
            DomainBox box = sel.getWorkingBox();
            if (box != null) {
                int modeColor = sel.getPreviewColor();
                drawWireframe(consumers, worldToCam, box.minX - 0.02f, box.minY - 0.02f, box.minZ - 0.02f,
                        box.maxX + 1.02f, box.maxY + 1.02f, box.maxZ + 1.02f, modeColor);
                // 填充色跟随模式色（只把不透明度换成填充用的半透明）：
                // NEW=白、ADD=绿、SUBTRACT=红、待确认=蓝 —— 与线框颜色一致
                int fillArgb = (0x35 << 24) | (modeColor & 0x00FFFFFF);
                // 外扩 0.01：填充面如果和方块表面完全共面，会 z-fighting（视角一动就闪）
                drawFilledBox(consumers, worldToCam, box.minX - 0.01f, box.minY - 0.01f, box.minZ - 0.01f,
                        box.maxX + 1.01f, box.maxY + 1.01f, box.maxZ + 1.01f, fillArgb);
            }

            matrices.pop();
        } catch (Exception e) {
            System.err.println("[BBD/World] 选区渲染异常：" + e);
        }
    }

    /** 手持法杖：显示玩家附近的已创建领域范围（线框 + 低透明度填充，淡金色）。 */
    private static void renderNearbyDomains(VertexConsumerProvider consumers, Matrix4f worldToCam, MinecraftClient mc) {
        java.util.List<com.example.darksoulsstylepatch.domain.Domain> all = DomainManager.getAll();
        if (all == null || all.isEmpty()) return;
        net.minecraft.util.math.BlockPos playerPos = mc.player.getBlockPos();
        int px = playerPos.getX(), py = playerPos.getY(), pz = playerPos.getZ();
        // 附近范围：玩家周围 48 格
        int range = 48;

        java.util.UUID me = mc.player != null ? mc.player.getUuid() : null;

        for (com.example.darksoulsstylepatch.domain.Domain d : all) {
            if (d.shape == null || d.shape.isEmpty()) continue;
            // 状态色：他人正在编辑（锁定）=深蓝灰；自己的=金；别人授权给我=橙；无权限=灰
            int domainLineColor;
            int domainFillColor;
            if (d.editingBy != null && (me == null || !d.editingBy.equals(me))) {
                domainLineColor = 0xFF3A4A5C;
                domainFillColor = 0x243A4A5C;
            } else if (DomainManager.isOwner(d, me)) {
                domainLineColor = 0xFFFFD700;
                domainFillColor = 0x24FFD700;
            } else if (DomainManager.isGranted(d, me)) {
                domainLineColor = 0xFFFF8C00;
                domainFillColor = 0x24FF8C00;
            } else {
                domainLineColor = 0xFF9E9E9E;
                domainFillColor = 0x249E9E9E;
            }
            // 渲染前做并集：重叠矩形拆分 + 相邻矩形合并，视觉上无重叠
            com.example.darksoulsstylepatch.domain.DomainBoxSet united =
                    com.example.darksoulsstylepatch.domain.DomainBoxSet.unite(d.shape.getBoxes());
            for (DomainBox b : united.getBoxes()) {
                // 距离过滤
                if (b.maxX < px - range || b.minX > px + range
                        || b.maxY < py - range || b.minY > py + range
                        || b.maxZ < pz - range || b.minZ > pz + range) {
                    continue;
                }
                drawWireframe(consumers, worldToCam, b.minX - 0.02f, b.minY - 0.02f, b.minZ - 0.02f,
                        b.maxX + 1.02f, b.maxY + 1.02f, b.maxZ + 1.02f, domainLineColor);
                // 同样外扩 0.01，避免半透明填充面和方块表面共面导致闪烁
                drawFilledBox(consumers, worldToCam, b.minX - 0.01f, b.minY - 0.01f, b.minZ - 0.01f,
                        b.maxX + 1.01f, b.maxY + 1.01f, b.maxZ + 1.01f, domainFillColor);
            }
        }
    }

    /** 画一个 AABB 的 12 条边框线（LINES 管线）。 */
    private static void drawWireframe(VertexConsumerProvider consumers, Matrix4f mat,
                                      float minX, float minY, float minZ, float maxX, float maxY, float maxZ,
                                      int color) {
        VertexConsumer line = consumers.getBuffer(LINES_LAYER);
        float[] c = argbToFloats(color);
        float r = c[0], g = c[1], b = c[2], a = c[3];

        edge(line, mat, minX, minY, minZ, maxX, minY, minZ, r, g, b, a);
        edge(line, mat, maxX, minY, minZ, maxX, minY, maxZ, r, g, b, a);
        edge(line, mat, maxX, minY, maxZ, minX, minY, maxZ, r, g, b, a);
        edge(line, mat, minX, minY, maxZ, minX, minY, minZ, r, g, b, a);
        edge(line, mat, minX, maxY, minZ, maxX, maxY, minZ, r, g, b, a);
        edge(line, mat, maxX, maxY, minZ, maxX, maxY, maxZ, r, g, b, a);
        edge(line, mat, maxX, maxY, maxZ, minX, maxY, maxZ, r, g, b, a);
        edge(line, mat, minX, maxY, maxZ, minX, maxY, minZ, r, g, b, a);
        edge(line, mat, minX, minY, minZ, minX, maxY, minZ, r, g, b, a);
        edge(line, mat, maxX, minY, minZ, maxX, maxY, minZ, r, g, b, a);
        edge(line, mat, maxX, minY, maxZ, maxX, maxY, maxZ, r, g, b, a);
        edge(line, mat, minX, minY, maxZ, minX, maxY, maxZ, r, g, b, a);
    }

    private static void edge(VertexConsumer line, Matrix4f mat,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float r, float g, float b, float a) {
        line.vertex(mat, x1, y1, z1).color(r, g, b, a).normal(0, 1, 0).lineWidth(1.0f);
        line.vertex(mat, x2, y2, z2).color(r, g, b, a).normal(0, 1, 0).lineWidth(1.0f);
    }

    /** 画一个 AABB 的 6 面半透明填充（DEBUG_FILLED_BOX 管线，顶点颜色含透明度）。 */
    private static void drawFilledBox(VertexConsumerProvider consumers, Matrix4f mat,
                                      float minX, float minY, float minZ, float maxX, float maxY, float maxZ,
                                      int argb) {
        VertexConsumer buffer = consumers.getBuffer(FILLED_LAYER);
        float[] c = argbToFloats(argb);
        float r = c[0], g = c[1], b = c[2], a = c[3];

        // 底面
        quad(buffer, mat, minX, minY, minZ, maxX, minY, minZ, maxX, minY, maxZ, minX, minY, maxZ, r, g, b, a, 0, -1, 0);
        quad(buffer, mat, minX, minY, minZ, minX, minY, maxZ, maxX, minY, maxZ, maxX, minY, minZ, r, g, b, a, 0, 1, 0);
        // 顶面
        quad(buffer, mat, minX, maxY, minZ, minX, maxY, maxZ, maxX, maxY, maxZ, maxX, maxY, minZ, r, g, b, a, 0, 1, 0);
        quad(buffer, mat, minX, maxY, minZ, maxX, maxY, minZ, maxX, maxY, maxZ, minX, maxY, maxZ, r, g, b, a, 0, -1, 0);
        // 北面 (z = minZ)
        quad(buffer, mat, minX, minY, minZ, maxX, minY, minZ, maxX, maxY, minZ, minX, maxY, minZ, r, g, b, a, 0, 0, -1);
        quad(buffer, mat, minX, minY, minZ, minX, maxY, minZ, maxX, maxY, minZ, maxX, minY, minZ, r, g, b, a, 0, 0, 1);
        // 南面 (z = maxZ)
        quad(buffer, mat, minX, minY, maxZ, maxX, minY, maxZ, maxX, maxY, maxZ, minX, maxY, maxZ, r, g, b, a, 0, 0, 1);
        quad(buffer, mat, minX, minY, maxZ, minX, maxY, maxZ, maxX, maxY, maxZ, maxX, minY, maxZ, r, g, b, a, 0, 0, -1);
        // 西面 (x = minX)
        quad(buffer, mat, minX, minY, minZ, minX, minY, maxZ, minX, maxY, maxZ, minX, maxY, minZ, r, g, b, a, -1, 0, 0);
        quad(buffer, mat, minX, minY, minZ, minX, maxY, minZ, minX, maxY, maxZ, minX, minY, maxZ, r, g, b, a, 1, 0, 0);
        // 东面 (x = maxX)
        quad(buffer, mat, maxX, minY, minZ, maxX, maxY, minZ, maxX, maxY, maxZ, maxX, minY, maxZ, r, g, b, a, 1, 0, 0);
        quad(buffer, mat, maxX, minY, minZ, maxX, minY, maxZ, maxX, maxY, maxZ, maxX, maxY, minZ, r, g, b, a, -1, 0, 0);
    }

    private static void quad(VertexConsumer buffer, Matrix4f mat,
                             float x1, float y1, float z1, float x2, float y2, float z2,
                             float x3, float y3, float z3, float x4, float y4, float z4,
                             float r, float g, float b, float a, int nx, int ny, int nz) {
        buffer.vertex(mat, x1, y1, z1).color(r, g, b, a).normal(nx, ny, nz);
        buffer.vertex(mat, x2, y2, z2).color(r, g, b, a).normal(nx, ny, nz);
        buffer.vertex(mat, x3, y3, z3).color(r, g, b, a).normal(nx, ny, nz);
        buffer.vertex(mat, x4, y4, z4).color(r, g, b, a).normal(nx, ny, nz);
    }

    private static float[] argbToFloats(int argb) {
        return new float[]{
                ((argb >> 16) & 0xFF) / 255f,
                ((argb >> 8) & 0xFF) / 255f,
                (argb & 0xFF) / 255f,
                ((argb >> 24) & 0xFF) / 255f
        };
    }
}
