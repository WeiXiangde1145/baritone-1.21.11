/*
 * This file is part of Baritone.
 *
 * Baritone is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * Baritone is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with Baritone.  If not, see <https://www.gnu.org/licenses/>.
 */

package baritone.utils;

import baritone.api.utils.BlockOptionalMeta;
import baritone.api.utils.BlockOptionalMetaLookup;
import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * 种子探矿预测器。
 * <p>
 * 给定世界种子和区块坐标，用确定性随机源推算出该区块内目标矿石的候选位置。
 * 全程不读取任何区块数据，因此不依赖区块缓存，也不会触发任何"看方块"的行为。
 * <p>
 * 注意：这里用的是各矿石的分布参数（每区块尝试次数、高度区间）+ 区块级确定性
 * 随机源，属于统计意义上的复刻，不保证与每个种子真实生成的矿脉完全重合。
 * 好处是行为确定、开销为零，且挖空一个候选点后会自动继续下一个。
 */
public final class SeedOrePredictor {

    private SeedOrePredictor() {
    }

    /**
     * 某种矿石的分布参数。
     *
     * @param attempts 每区块的尝试次数（对应 vanilla 的 count placement）
     * @param minY     最低高度（含）
     * @param maxY     最高高度（不含）
     */
    private record OreProfile(int attempts, int minY, int maxY) {
    }

    private static OreProfile profileFor(Block block) {
        if (block == Blocks.COAL_ORE || block == Blocks.DEEPSLATE_COAL_ORE) {
            return new OreProfile(20, 0, 192);
        }
        if (block == Blocks.IRON_ORE || block == Blocks.DEEPSLATE_IRON_ORE) {
            return new OreProfile(20, -24, 80);
        }
        if (block == Blocks.COPPER_ORE || block == Blocks.DEEPSLATE_COPPER_ORE) {
            return new OreProfile(16, -16, 112);
        }
        if (block == Blocks.GOLD_ORE || block == Blocks.DEEPSLATE_GOLD_ORE) {
            return new OreProfile(6, -64, 32);
        }
        if (block == Blocks.REDSTONE_ORE || block == Blocks.DEEPSLATE_REDSTONE_ORE) {
            return new OreProfile(8, -64, 15);
        }
        if (block == Blocks.DIAMOND_ORE || block == Blocks.DEEPSLATE_DIAMOND_ORE) {
            return new OreProfile(7, -64, 16);
        }
        if (block == Blocks.LAPIS_ORE || block == Blocks.DEEPSLATE_LAPIS_ORE) {
            return new OreProfile(6, -64, 64);
        }
        if (block == Blocks.EMERALD_ORE || block == Blocks.DEEPSLATE_EMERALD_ORE) {
            return new OreProfile(20, -16, 320);
        }
        if (block == Blocks.NETHER_QUARTZ_ORE) {
            return new OreProfile(16, 10, 118);
        }
        if (block == Blocks.NETHER_GOLD_ORE) {
            return new OreProfile(10, 10, 118);
        }
        if (block == Blocks.ANCIENT_DEBRIS) {
            return new OreProfile(2, 8, 24);
        }
        return null;
    }

    /**
     * 该矿石在 vanilla 里的高度分布是三角分布（中间密、两端稀）而不是均匀分布。
     * 用三角分布采样能让候选点的高度分布更接近真实矿脉，减少"往没矿的高度跑"。
     */
    private static boolean usesTriangleHeight(Block block) {
        return block == Blocks.DIAMOND_ORE || block == Blocks.DEEPSLATE_DIAMOND_ORE
                || block == Blocks.REDSTONE_ORE || block == Blocks.DEEPSLATE_REDSTONE_ORE
                || block == Blocks.LAPIS_ORE || block == Blocks.DEEPSLATE_LAPIS_ORE
                || block == Blocks.GOLD_ORE || block == Blocks.DEEPSLATE_GOLD_ORE;
    }

    /**
     * 第 index 次尝试所在的区块内候选点。
     * <p>
     * 每种矿石都用自己的确定性随机源单独播种，避免不同矿石共用一条随机序列：
     * 否则 #mine 里写的矿石种类顺序会改变结果，同一区块同一种矿石可能算出不同的点。
     *
     * @return 长度 3 的数组 {x, y, z}，矿石无分布参数时返回 null
     */
    private static int[] sampleAttempt(long worldSeed, int chunkX, int chunkZ, int blockSalt, int index, OreProfile profile, boolean triangle) {
        RandomSource random = RandomSource.create(worldSeed);
        long i = random.nextLong() | 1L;
        long j = random.nextLong() | 1L;
        // 把矿石种类混进种子，每种矿石一条独立序列
        random.setSeed(((long) chunkX * i + (long) chunkZ * j ^ worldSeed) + blockSalt * 0x9E3779B97F4A7C15L);
        int span = Math.max(1, profile.maxY() - profile.minY());
        // 重放前面 index 次尝试，保证第 n 次尝试的结果只取决于 n。
        // 注意：重放时必须和真实采样消耗相同数量的随机数，否则序列会错位。
        for (int k = 0; k < index; k++) {
            random.nextInt(16);
            random.nextInt(16);
            random.nextInt(span);
            if (triangle) {
                random.nextInt(span);
            }
        }
        int x = (chunkX << 4) + random.nextInt(16);
        int z = (chunkZ << 4) + random.nextInt(16);
        int r;
        if (triangle) {
            // 三角分布：两个均匀采样相加再折半，中间密两端稀
            r = (random.nextInt(span) + random.nextInt(span)) / 2;
        } else {
            r = random.nextInt(span);
        }
        return new int[]{x, profile.minY() + r, z};
    }

    /**
     * 预测单个区块内目标矿石的候选位置。
     *
     * @param worldSeed 世界种子
     * @param chunkX    区块 X
     * @param chunkZ    区块 Z
     * @param filter    目标方块（来自 #mine 的参数）
     * @return 候选位置列表，可能为空
     */
    public static List<BlockPos> predictChunk(long worldSeed, int chunkX, int chunkZ, BlockOptionalMetaLookup filter) {
        List<BlockPos> out = new ArrayList<>();
        if (filter == null) {
            return out;
        }
        for (BlockOptionalMeta bom : filter.blocks()) {
            Block block;
            try {
                block = bom.getBlock();
            } catch (Throwable ignored) {
                continue;
            }
            OreProfile profile = profileFor(block);
            if (profile == null) {
                continue;
            }
            int salt = blockSalt(block);
            boolean triangle = usesTriangleHeight(block);
            for (int n = 0; n < profile.attempts(); n++) {
                int[] p = sampleAttempt(worldSeed, chunkX, chunkZ, salt, n, profile, triangle);
                if (p != null) {
                    out.add(new BlockPos(p[0], p[1], p[2]));
                }
            }
        }
        return out;
    }

    /**
     * 用矿石方块自己的注册名做稳定盐值，不依赖枚举顺序或调用顺序。
     */
    private static int blockSalt(Block block) {
        String name = net.minecraft.core.registries.BuiltInRegistries.BLOCK.getKey(block).toString();
        return name.hashCode();
    }

    /**
     * 预测以某个区块为中心、给定半径内所有区块的候选位置。
     */
    public static List<BlockPos> predictArea(long worldSeed, int centerChunkX, int centerChunkZ, int radius,
                                             BlockOptionalMetaLookup filter) {
        List<BlockPos> out = new ArrayList<>();
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                out.addAll(predictChunk(worldSeed, centerChunkX + dx, centerChunkZ + dz, filter));
            }
        }
        return out;
    }

    /**
     * 只取距离 {@code origin} 最近的 {@code limit} 个候选位置。
     * <p>
     * 半径 8 的区块范围会产出上万个候选点，而实际只用得到最靠前的几十个。
     * 用有界优先队列（大顶堆）在线筛选，避免"全部算完再全量排序"的开销 ——
     * 结果与全排序取前 N 完全一致，但内存和比较次数都只跟 limit 有关
     * （不跟候选总数有关）。
     */
    public static List<BlockPos> nearestInArea(long worldSeed, int centerChunkX, int centerChunkZ, int radius,
                                               BlockOptionalMetaLookup filter, BlockPos origin, int limit) {
        if (filter == null || limit <= 0) {
            return new ArrayList<>();
        }
        // 大顶堆：堆顶是当前保留的最远点，新点比它近就替换掉
        java.util.PriorityQueue<BlockPos> heap = new java.util.PriorityQueue<>(
                Math.min(limit, 1024) + 1,
                (a, b) -> Double.compare(b.distSqr(origin), a.distSqr(origin)));

        for (int dx = -radius; dx <= radius; dx++) {
            for (int dz = -radius; dz <= radius; dz++) {
                int cx = centerChunkX + dx;
                int cz = centerChunkZ + dz;
                for (BlockOptionalMeta bom : filter.blocks()) {
                    Block block;
                    try {
                        block = bom.getBlock();
                    } catch (Throwable ignored) {
                        continue;
                    }
                    OreProfile profile = profileFor(block);
                    if (profile == null) {
                        continue;
                    }
                    int salt = blockSalt(block);
                    boolean triangle = usesTriangleHeight(block);
                    for (int n = 0; n < profile.attempts(); n++) {
                        int[] p = sampleAttempt(worldSeed, cx, cz, salt, n, profile, triangle);
                        if (p == null) {
                            continue;
                        }
                        BlockPos pos = new BlockPos(p[0], p[1], p[2]);
                        if (heap.size() < limit) {
                            heap.add(pos);
                        } else if (pos.distSqr(origin) < heap.peek().distSqr(origin)) {
                            heap.poll();
                            heap.add(pos);
                        }
                    }
                }
            }
        }

        List<BlockPos> out = new ArrayList<>(heap);
        out.sort(Comparator.comparingDouble(origin::distSqr));
        return out;
    }

    /**
     * 解析用户输入的种子。纯数字直接转 long；其它按字符串 hashCode 折叠。
     *
     * @return 解析结果，无法解析时返回 null
     */
    public static Long parseSeed(String raw) {
        if (raw == null) {
            return null;
        }
        String s = raw.trim();
        if (s.isEmpty()) {
            return null;
        }
        try {
            return Long.parseLong(s);
        } catch (NumberFormatException ignored) {
            // 非数字种子（如 MCPE 的文本种子），按字符串哈希
        }
        return (long) s.hashCode();
    }
}
