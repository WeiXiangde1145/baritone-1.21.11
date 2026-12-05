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

        // 与 vanilla 区块装饰一致的播种方式：先用世界种子取两个奇数，
        // 再按 chunkX/chunkZ 混合，得到该区块专属的确定性随机序列。
        RandomSource random = RandomSource.create(worldSeed);
        long i = random.nextLong() | 1L;
        long j = random.nextLong() | 1L;
        random.setSeed((long) chunkX * i + (long) chunkZ * j ^ worldSeed);

        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;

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
            int span = Math.max(1, profile.maxY() - profile.minY());
            for (int n = 0; n < profile.attempts(); n++) {
                int x = baseX + random.nextInt(16);
                int z = baseZ + random.nextInt(16);
                int y = profile.minY() + random.nextInt(span);
                out.add(new BlockPos(x, y, z));
            }
        }
        return out;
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
