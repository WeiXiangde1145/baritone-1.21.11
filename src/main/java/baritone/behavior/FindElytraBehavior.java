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

package baritone.behavior;

import baritone.Baritone;
import baritone.api.event.events.ChunkEvent;
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalNear;
import baritone.api.utils.Helper;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

import java.util.HashSet;
import java.util.Set;

/**
 * Scans newly loaded chunks for purpur blocks (the signature of an End City / End Ship).
 * When one is found while searching, it notifies the player and stops the search so the
 * command layer can set a landing goal.
 */
public final class FindElytraBehavior extends Behavior implements Helper {

    private boolean searching = false;
    private final Set<Long> scannedChunks = new HashSet<>();
    private BlockPos foundPos = null;

    public FindElytraBehavior(Baritone baritone) {
        super(baritone);
    }

    public void startSearch() {
        this.searching = true;
        this.scannedChunks.clear();
        this.foundPos = null;
    }

    public void stopSearch() {
        this.searching = false;
        this.scannedChunks.clear();
    }

    public boolean isSearching() {
        return searching;
    }

    public BlockPos getFoundPos() {
        return foundPos;
    }

    @Override
    public void onChunkEvent(ChunkEvent event) {
        if (!searching || !event.isPostPopulate()) {
            return;
        }
        long key = (((long) event.getX()) << 32) ^ (event.getZ() & 0xFFFFFFFFL);
        if (!scannedChunks.add(key)) {
            return;
        }
        LevelChunk chunk = ctx.world().getChunk(event.getX(), event.getZ());
        if (chunk == null) {
            return;
        }
        BlockPos hit = scanChunkForPurpur(event.getX(), event.getZ());
        if (hit != null) {
            foundPos = hit;
            searching = false;
            logDirect("Found purpur at " + hit.getX() + ", " + hit.getY() + ", " + hit.getZ()
                    + " (End City / Ship nearby!)", ChatFormatting.GREEN);
            logNotification("Found End City / Ship at " + hit.getX() + " " + hit.getY() + " " + hit.getZ(), false);
            // fly to the find and let elytra's own landing logic bring us down
            try {
                Goal landingGoal = new GoalNear(hit, 12);
                if (baritone.getElytraProcess().isLoaded()) {
                    baritone.getElytraProcess().pathTo(landingGoal);
                } else {
                    baritone.getCustomGoalProcess().setGoalAndPath(landingGoal);
                }
            } catch (IllegalArgumentException ignored) {
                // not in a dimension elytra can handle; leave the goal for the player
            }
        }
    }

    private BlockPos scanChunkForPurpur(int chunkX, int chunkZ) {
        int baseX = chunkX << 4;
        int baseZ = chunkZ << 4;
        int minY = ctx.world().dimensionType().minY();
        int maxY = minY + ctx.world().dimensionType().height();
        BlockPos.MutableBlockPos mut = new BlockPos.MutableBlockPos();
        for (int y = minY; y < maxY; y++) {
            for (int dx = 0; dx < 16; dx++) {
                for (int dz = 0; dz < 16; dz++) {
                    mut.set(baseX + dx, y, baseZ + dz);
                    BlockState state = ctx.world().getBlockState(mut);
                    if (isPurpur(state)) {
                        return mut.immutable();
                    }
                }
            }
        }
        return null;
    }

    private static boolean isPurpur(BlockState state) {
        return state.is(Blocks.PURPUR_BLOCK)
                || state.is(Blocks.PURPUR_PILLAR)
                || state.is(Blocks.PURPUR_SLAB)
                || state.is(Blocks.PURPUR_STAIRS);
    }
}
