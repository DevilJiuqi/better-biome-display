package com.example.darksoulsstylepatch.domain;

import com.mojang.serialization.Codec;
import java.util.Collections;

import java.util.ArrayList;
import java.util.List;

/**
 * 领域矩形集合（不可变快照，操作后返回新集合）。
 * 支持并集、差集、合并，用于描述一个领域的不规则形状。
 */
public final class DomainBoxSet {
    private final List<DomainBox> boxes;

    public DomainBoxSet(List<DomainBox> boxes) {
        this.boxes = boxes == null ? List.of() : List.copyOf(boxes);
    }

    /** Codec 序列化。 */
    public static final Codec<DomainBoxSet> CODEC = Codec.list(DomainBox.CODEC)
            .xmap(DomainBoxSet::new, DomainBoxSet::getBoxes);

    public static DomainBoxSet empty() {
        return new DomainBoxSet(List.of());
    }

    /** 由单个矩形创建集合。 */
    public static DomainBoxSet ofSingle(DomainBox box) {
        return new DomainBoxSet(List.of(box));
    }

    public List<DomainBox> getBoxes() {
        return boxes;
    }

    public boolean isEmpty() {
        return boxes.isEmpty();
    }

    public int size() {
        return boxes.size();
    }

    /** 最大边长（所有矩形的最大单边）。 */
    public int getMaxEdgeLength() {
        int max = 0;
        for (DomainBox b : boxes) {
            max = Math.max(max, b.getMaxEdgeLength());
        }
        return max;
    }

    /**
     * **外接范围**的最长单轴长度（含中间未绘制的空隙）。
     *
     * 这是"领域占地多大"的度量：即使分成多块，只要整体跨度超限就算超。
     * 与服务端 createDomain/updateDomain 的校验口径一致。
     */
    public int getExtentLength() {
        if (boxes.isEmpty()) return 0;
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (DomainBox b : boxes) {
            if (b == null) continue;
            minX = Math.min(minX, b.minX); maxX = Math.max(maxX, b.maxX);
            minY = Math.min(minY, b.minY); maxY = Math.max(maxY, b.maxY);
            minZ = Math.min(minZ, b.minZ); maxZ = Math.max(maxZ, b.maxZ);
        }
        if (minX > maxX) return 0;
        return Math.max(maxX - minX + 1, Math.max(maxY - minY + 1, maxZ - minZ + 1));
    }

    /** 是否包含某个点。 */
    public boolean contains(int x, int y, int z) {
        for (DomainBox b : boxes) {
            if (b.contains(x, y, z)) return true;
        }
        return false;
    }

    /** 是否与另一个矩形集合有重叠。 */
    public boolean intersects(DomainBoxSet other) {
        for (DomainBox a : boxes) {
            for (DomainBox b : other.boxes) {
                if (a.intersects(b)) return true;
            }
        }
        return false;
    }

    /** 是否与某个矩形有重叠。 */
    public boolean intersects(DomainBox box) {
        for (DomainBox a : boxes) {
            if (a.intersects(box)) return true;
        }
        return false;
    }

    // ========== 并集 ==========
    /** 添加一个矩形（并集），返回新集合。 */
    public DomainBoxSet union(DomainBox newBox) {
        List<DomainBox> result = new ArrayList<>(boxes);
        result.add(newBox);
        return merge(result);
    }

    /** 添加多个矩形（并集）。 */
    public DomainBoxSet unionAll(List<DomainBox> newBoxes) {
        List<DomainBox> result = new ArrayList<>(boxes);
        result.addAll(newBoxes);
        return merge(result);
    }

    // ========== 差集 ==========
    /**
     * 减去一个矩形（差集），把受影响的矩形切割成多个小矩形。
     * 返回新集合，形状严格为"原集合 - 该矩形覆盖的区域"。
     */
    public DomainBoxSet subtract(DomainBox cut) {
        List<DomainBox> result = new ArrayList<>();
        for (DomainBox b : boxes) {
            if (!b.intersects(cut)) {
                result.add(b); // 无交集，保留
            } else {
                result.addAll(subtractBox(b, cut)); // 有交集，切割
            }
        }
        // 差集切割后产生的碎片可能仍可合并（水平/垂直相邻的碎片），合并以减小矩形数量
        return merge(result);
    }

    /**
     * 从矩形 a 中减去矩形 cut（要求 a 与 cut 有交集）。
     * 返回切割后的一组矩形（可能是 0 或多个），它们的并集 = a - cut。
     */
    private static List<DomainBox> subtractBox(DomainBox a, DomainBox cut) {
        List<DomainBox> pieces = new ArrayList<>();
        int minX = a.minX, minY = a.minY, minZ = a.minZ;
        int maxX = a.maxX, maxY = a.maxY, maxZ = a.maxZ;

        // 左片（cut 左边，不包含 cut）
        if (cut.minX > minX) {
            pieces.add(new DomainBox(minX, minY, minZ, cut.minX - 1, maxY, maxZ));
        }
        // 右片（cut 右边）
        if (cut.maxX < maxX) {
            pieces.add(new DomainBox(cut.maxX + 1, minY, minZ, maxX, maxY, maxZ));
        }
        // 下片（在 cut 的 x 范围内，cut 之下）
        if (cut.minY > minY) {
            pieces.add(new DomainBox(Math.max(cut.minX, minX), minY, minZ, Math.min(cut.maxX, maxX), cut.minY - 1, maxZ));
        }
        // 上片（在 cut 的 x 范围内，cut 之上）
        if (cut.maxY < maxY) {
            pieces.add(new DomainBox(Math.max(cut.minX, minX), cut.maxY + 1, minZ, Math.min(cut.maxX, maxX), maxY, maxZ));
        }
        // 前片（在 cut 的 x,y 范围内，cut 之前）
        if (cut.minZ > minZ) {
            pieces.add(new DomainBox(Math.max(cut.minX, minX), Math.max(cut.minY, minY), minZ,
                    Math.min(cut.maxX, maxX), Math.min(cut.maxY, maxY), cut.minZ - 1));
        }
        // 后片（在 cut 的 x,y 范围内，cut 之后）
        if (cut.maxZ < maxZ) {
            pieces.add(new DomainBox(Math.max(cut.minX, minX), Math.max(cut.minY, minY), cut.maxZ + 1,
                    Math.min(cut.maxX, maxX), Math.min(cut.maxY, maxY), maxZ));
        }

        // 过滤无效矩形
        List<DomainBox> valid = new ArrayList<>();
        for (DomainBox p : pieces) {
            if (p.isValid()) valid.add(p);
        }
        return valid;
    }

    // ========== 合并 ==========
    /**
     * 合并可拼合为一个更大矩形的相邻矩形（形状严格不变）。
     * 迭代直到无法再合并，返回合并后的集合。
     */
    public static DomainBoxSet merge(List<DomainBox> input) {
        List<DomainBox> current = new ArrayList<>();
        for (DomainBox b : input) {
            if (b.isValid()) current.add(b);
        }
        boolean changed = true;
        int guard = 0;
        while (changed && guard++ < 100000) {
            changed = false;
            outer:
            for (int i = 0; i < current.size(); i++) {
                for (int j = i + 1; j < current.size(); j++) {
                    DomainBox merged = tryMerge(current.get(i), current.get(j));
                    if (merged != null) {
                        current.set(i, merged);
                        current.remove(j);
                        changed = true;
                        break outer;
                    }
                }
            }
        }
        return new DomainBoxSet(current);
    }

    /**
     * 把可能重叠的矩形集合做并集，输出互不重叠的矩形集合（形状严格不变）。
     * 用于选区预览：重叠区域只显示一次颜色面，而不是多个矩形颜色叠加。
     * 用 X 方向扫描线，每层对 YZ 平面做 2D 矩形并集，最后再 merge 合并相邻矩形。
     */
    public static DomainBoxSet unite(List<DomainBox> input) {
        List<DomainBox> valid = new ArrayList<>();
        for (DomainBox b : input) {
            if (b.isValid()) valid.add(b);
        }
        if (valid.isEmpty()) return empty();

        // X 方向分割点（半开区间 [x0, x1) 表示覆盖 minX..x1-1）
        List<Integer> xs = new ArrayList<>();
        for (DomainBox b : valid) {
            xs.add(b.minX);
            xs.add(b.maxX + 1);
        }
        Collections.sort(xs);
        List<Integer> xsUnique = new ArrayList<>();
        for (int x : xs) {
            if (xsUnique.isEmpty() || xsUnique.get(xsUnique.size() - 1) != x) xsUnique.add(x);
        }

        List<DomainBox> result = new ArrayList<>();
        for (int i = 0; i < xsUnique.size() - 1; i++) {
            int x0 = xsUnique.get(i), x1 = xsUnique.get(i + 1);
            if (x0 >= x1) continue;
            // 收集覆盖整个 [x0, x1) 的矩形在 YZ 平面的投影
            List<int[]> yzRects = new ArrayList<>();
            for (DomainBox b : valid) {
                if (b.minX <= x0 && b.maxX >= x1 - 1) {
                    yzRects.add(new int[]{b.minY, b.maxY, b.minZ, b.maxZ});
                }
            }
            if (yzRects.isEmpty()) continue;
            for (DomainBox yz : uniteYZ(yzRects)) {
                result.add(new DomainBox(x0, yz.minY, yz.minZ, x1 - 1, yz.maxY, yz.maxZ));
            }
        }
        // 合并可合并的相邻矩形
        return merge(result);
    }

    /** 2D（YZ 平面）矩形并集：输入 {minY, maxY, minZ, maxZ}，输出不重叠的 DomainBox（x 用 0 占位）。 */
    private static List<DomainBox> uniteYZ(List<int[]> yzRects) {
        List<Integer> ys = new ArrayList<>();
        for (int[] r : yzRects) {
            ys.add(r[0]);
            ys.add(r[1] + 1);
        }
        Collections.sort(ys);
        List<Integer> ysUnique = new ArrayList<>();
        for (int y : ys) {
            if (ysUnique.isEmpty() || ysUnique.get(ysUnique.size() - 1) != y) ysUnique.add(y);
        }

        List<DomainBox> out = new ArrayList<>();
        for (int i = 0; i < ysUnique.size() - 1; i++) {
            int y0 = ysUnique.get(i), y1 = ysUnique.get(i + 1);
            if (y0 >= y1) continue;
            // 覆盖 [y0, y1) 的 z 区间
            List<int[]> zs = new ArrayList<>();
            for (int[] r : yzRects) {
                if (r[0] <= y0 && r[1] >= y1 - 1) {
                    zs.add(new int[]{r[2], r[3]});
                }
            }
            if (zs.isEmpty()) continue;
            zs.sort((a, b) -> Integer.compare(a[0], b[0]));
            // 合并重叠/相邻的 z 区间
            int cur0 = zs.get(0)[0], cur1 = zs.get(0)[1];
            for (int k = 1; k < zs.size(); k++) {
                int z0 = zs.get(k)[0], z1 = zs.get(k)[1];
                if (z0 <= cur1 + 1) {
                    cur1 = Math.max(cur1, z1);
                } else {
                    out.add(new DomainBox(0, y0, cur0, 0, y1 - 1, cur1));
                    cur0 = z0;
                    cur1 = z1;
                }
            }
            out.add(new DomainBox(0, y0, cur0, 0, y1 - 1, cur1));
        }
        return out;
    }

    /**
     * 尝试合并两个矩形。若它们能拼合成一个完整矩形（共享完整面且边缘对齐）则返回合并结果，否则返回 null。
     * 形状严格不变：两个矩形的并集必须恰好是一个矩形。
     */
    private static DomainBox tryMerge(DomainBox a, DomainBox b) {
        // 快速边界检查：整体并集必须能恰好包含两者
        int minX = Math.min(a.minX, b.minX), minY = Math.min(a.minY, b.minY), minZ = Math.min(a.minZ, b.minZ);
        int maxX = Math.max(a.maxX, b.maxX), maxY = Math.max(a.maxY, b.maxY), maxZ = Math.max(a.maxZ, b.maxZ);
        DomainBox outer = new DomainBox(minX, minY, minZ, maxX, maxY, maxZ);
        // 合并后矩形体积 = 两个矩形体积之和，且两者都不重叠，且并集=外接矩形
        long outerVol = (long) outer.getSizeX() * outer.getSizeY() * outer.getSizeZ();
        long aVol = (long) a.getSizeX() * a.getSizeY() * a.getSizeZ();
        long bVol = (long) b.getSizeX() * b.getSizeY() * b.getSizeZ();
        if (outerVol != aVol + bVol) return null; // 有重叠或不能恰好拼合
        if (a.intersects(b)) return null;         // 不允许重叠合并
        return outer;
    }
}
