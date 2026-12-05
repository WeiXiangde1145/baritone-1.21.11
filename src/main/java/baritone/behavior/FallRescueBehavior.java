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
import baritone.api.event.events.PlayerUpdateEvent;
import baritone.api.event.events.type.EventState;
import baritone.api.utils.Rotation;
import baritone.api.utils.RotationUtils;
import baritone.api.utils.VecUtils;
import baritone.api.utils.input.Input;
import baritone.utils.BlockStateInterface;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Auto-rescue behavior: when the player is falling, recover using, in order of preference:
 * 1. Water bucket (disabled in the Nether)
 * 2. Elytra glide (swap in an elytra, glide down, swap the original chest armor back)
 * 3. Ender pearl thrown at a safe landing spot (avoids lava)
 */
public final class FallRescueBehavior extends Behavior {

    private static final ItemStack STACK_BUCKET_WATER = new ItemStack(Items.WATER_BUCKET);
    private static final ItemStack STACK_ENDER_PEARL = new ItemStack(Items.ENDER_PEARL);

    // state machine
    private boolean rescuing = false;
    private RescueMethod method = RescueMethod.NONE;
    private ItemStack originalChestplate = null;
    // 落地后延迟若干 tick 再换回胸甲：滑翔中/刚落地的 windowClick 会被服务端拒绝，
    // 导致物品错位或胸甲换不回来
    private boolean needSwapBack = false;
    private int swapBackDelay = 0;

    private enum RescueMethod {
        NONE, WATER_BUCKET, ELYTRA, ENDER_PEARL
    }

    public FallRescueBehavior(Baritone baritone) {
        super(baritone);
    }

    @Override
    public void onPlayerUpdate(PlayerUpdateEvent event) {
        if (event.getState() != EventState.PRE) {
            return;
        }
        if (!Baritone.settings().fallRescueEnabled.value) {
            reset();
            return;
        }
        var player = ctx.player();
        if (player == null || ctx.world() == null) {
            return;
        }

        // ★ 落地后立刻停止滑翔。否则 isFallFlying() 卡在 true，玩家会锁成
        //   FALL_FLYING 趴地姿势，即使换了胸甲也动不了。
        //   另外把"滑翔中但水平速度几乎为零"也视为卡死，直接解锁。
        boolean stuckGliding = player.isFallFlying()
                && player.getDeltaMovement().horizontalDistanceSqr() < 1.0E-4;
        if (player.onGround() || stuckGliding) {
            if (player.isFallFlying()) {
                player.setSharedFlag(7, false);
            }
            if (needSwapBack) {
                if (swapBackDelay > 0) {
                    swapBackDelay--;
                } else {
                    swapBackChestplate();
                    needSwapBack = false;
                    originalChestplate = null;
                }
            }
        }

        boolean falling = !player.onGround() && player.fallDistance >= Baritone.settings().fallRescueThreshold.value
                && player.getDeltaMovement().y < 0;

        if (!falling) {
            // landed or no longer falling
            if (rescuing && method == RescueMethod.ELYTRA && originalChestplate != null) {
                // 延后几 tick 再换甲，等落地状态同步，否则 windowClick 会被服务端拒绝
                needSwapBack = true;
                swapBackDelay = 3;
            }
            reset();
            return;
        }

        // currently falling
        if (!rescuing) {
            // choose a method
            rescuing = true;
            method = chooseMethod();
            if (method == RescueMethod.NONE) {
                reset();
                return;
            }
            if (method == RescueMethod.ELYTRA) {
                originalChestplate = player.getItemBySlot(EquipmentSlot.CHEST).copy();
            }
        }

        switch (method) {
            case WATER_BUCKET -> tickWaterBucket();
            case ELYTRA -> tickElytra();
            case ENDER_PEARL -> tickEnderPearl();
            default -> { }
        }
    }

    private RescueMethod chooseMethod() {
        var player = ctx.player();
        Inventory inv = player.getInventory();

        // 1. water bucket (not in nether)
        if (ctx.world().dimension() != Level.NETHER
                && Baritone.settings().allowWaterBucketFall.value
                && Inventory.isHotbarSlot(inv.findSlotMatchingItem(STACK_BUCKET_WATER))) {
            return RescueMethod.WATER_BUCKET;
        }

        // 2. elytra
        if (hasElytra(inv)) {
            return RescueMethod.ELYTRA;
        }

        // 3. ender pearl
        if (Inventory.isHotbarSlot(inv.findSlotMatchingItem(STACK_ENDER_PEARL))) {
            return RescueMethod.ENDER_PEARL;
        }

        return RescueMethod.NONE;
    }

    private boolean hasElytra(Inventory inv) {
        for (ItemStack stack : inv.getNonEquipmentItems()) {
            if (stack.getItem() == Items.ELYTRA) {
                return true;
            }
        }
        return false;
    }

    private void tickWaterBucket() {
        var player = ctx.player();
        Inventory inv = player.getInventory();
        int bucketSlot = inv.findSlotMatchingItem(STACK_BUCKET_WATER);
        if (!Inventory.isHotbarSlot(bucketSlot)) {
            reset();
            return;
        }
        inv.setSelectedSlot(bucketSlot);

        // aim straight down at feet
        BlockPos below = ctx.playerFeet().below();
        Rotation rot = RotationUtils.calcRotationFromVec3d(ctx.playerHead(), VecUtils.getBlockPosCenter(below), ctx.playerRotations());
        baritone.getLookBehavior().updateTarget(new Rotation(rot.getYaw(), 90.0F), true);

        if (ctx.isLookingAt(below) || ctx.playerRotations().isReallyCloseTo(new Rotation(rot.getYaw(), 90.0F))) {
            baritone.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, true);
        }
    }

    private void tickElytra() {
        var player = ctx.player();

        // ensure elytra is in chest slot
        if (player.getItemBySlot(EquipmentSlot.CHEST).getItem() != Items.ELYTRA) {
            swapInElytra();
            return;
        }

        if (!player.isFallFlying()) {
            // 脚下 2 格内有固体说明马上要落地了，此时启动滑翔只会贴地卡成趴地姿势
            if (hasGroundWithin(2)) {
                return;
            }
            // start gliding
            if (player.tryToStartFallFlying()) {
                // glide forward, level pitch
                baritone.getInputOverrideHandler().setInputForceState(Input.MOVE_FORWARD, true);
            }
        } else {
            // keep gliding level
            baritone.getInputOverrideHandler().setInputForceState(Input.MOVE_FORWARD, true);
        }
    }

    private boolean hasGroundWithin(int range) {
        BlockPos feet = ctx.playerFeet();
        for (int dy = 1; dy <= range; dy++) {
            BlockState state = ctx.world().getBlockState(feet.below(dy));
            if (state.isSolid() && state.getFluidState().isEmpty()) {
                return true;
            }
        }
        return false;
    }

    private void swapInElytra() {
        var player = ctx.player();
        Inventory inv = player.getInventory();
        int elytraSlot = -1;
        for (int i = 0; i < inv.getNonEquipmentItems().size(); i++) {
            if (inv.getNonEquipmentItems().get(i).getItem() == Items.ELYTRA) {
                elytraSlot = i;
                break;
            }
        }
        if (elytraSlot == -1) {
            reset();
            return;
        }
        final int CHEST_SLOT = 6; // armor chest slot id in the container
        final int slotId = elytraSlot < 9 ? elytraSlot + 36 : elytraSlot;
        ctx.playerController().windowClick(player.inventoryMenu.containerId, slotId, 0, ClickType.PICKUP, player);
        ctx.playerController().windowClick(player.inventoryMenu.containerId, CHEST_SLOT, 0, ClickType.PICKUP, player);
        ctx.playerController().windowClick(player.inventoryMenu.containerId, slotId, 0, ClickType.PICKUP, player);
    }

    private void swapBackChestplate() {
        var player = ctx.player();
        if (originalChestplate == null) {
            return;
        }
        // Find the original chestplate in the inventory (it was swapped to the elytra's old slot)
        int originalSlot = -1;
        Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getNonEquipmentItems().size(); i++) {
            ItemStack stack = inv.getNonEquipmentItems().get(i);
            if (!stack.isEmpty() && stack.getItem() == originalChestplate.getItem()) {
                originalSlot = i;
                break;
            }
        }
        if (originalSlot == -1) {
            // chestplate lost somehow, just leave the elytra on
            originalChestplate = null;
            return;
        }
        final int CHEST_SLOT = 6;
        final int origSlotId = originalSlot < 9 ? originalSlot + 36 : originalSlot;
        // symmetric 3-click swap: chest(e) <-> original chestplate slot
        ctx.playerController().windowClick(player.inventoryMenu.containerId, CHEST_SLOT, 0, ClickType.PICKUP, player);
        ctx.playerController().windowClick(player.inventoryMenu.containerId, origSlotId, 0, ClickType.PICKUP, player);
        ctx.playerController().windowClick(player.inventoryMenu.containerId, CHEST_SLOT, 0, ClickType.PICKUP, player);
        originalChestplate = null;
    }

    private void tickEnderPearl() {
        var player = ctx.player();
        Inventory inv = player.getInventory();
        int pearlSlot = inv.findSlotMatchingItem(STACK_ENDER_PEARL);
        if (!Inventory.isHotbarSlot(pearlSlot)) {
            reset();
            return;
        }
        inv.setSelectedSlot(pearlSlot);

        // find a safe landing spot below (not lava)
        BlockPos safe = findSafeLandingBelow();
        if (safe == null) {
            // aim straight down as fallback
            Rotation down = RotationUtils.calcRotationFromVec3d(ctx.playerHead(), ctx.playerHead().add(0, -10, 0), ctx.playerRotations());
            baritone.getLookBehavior().updateTarget(down, true);
        } else {
            Rotation rot = RotationUtils.calcRotationFromVec3d(ctx.playerHead(), VecUtils.getBlockPosCenter(safe), ctx.playerRotations());
            baritone.getLookBehavior().updateTarget(rot, true);
        }

        // throw once the angle is roughly set
        baritone.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, true);
    }

    private BlockPos findSafeLandingBelow() {
        BlockPos feet = ctx.playerFeet();
        BlockStateInterface bsi = new BlockStateInterface(ctx);
        for (int y = feet.getY() - 1; y >= ctx.world().dimensionType().minY() + 1; y--) {
            BlockPos pos = new BlockPos(feet.getX(), y, feet.getZ());
            BlockState state = bsi.get0(pos);
            if (isLava(state)) {
                // skip lava, keep scanning for a solid safe spot
                continue;
            }
            if (!state.isAir() && state.isSolid() && state.getFluidState().isEmpty()) {
                // solid block, aim at its top
                return pos.above();
            }
        }
        return null;
    }

    private static boolean isLava(BlockState state) {
        var fluid = state.getFluidState().getType();
        return fluid == net.minecraft.world.level.material.Fluids.LAVA
                || fluid == net.minecraft.world.level.material.Fluids.FLOWING_LAVA;
    }

    private void reset() {
        rescuing = false;
        method = RescueMethod.NONE;
        // needSwapBack 时保留 originalChestplate，等落地延迟换甲用
        if (!needSwapBack) {
            originalChestplate = null;
        }
        baritone.getInputOverrideHandler().clearAllKeys();
    }
}
