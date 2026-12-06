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

    /** 是否正在自救（供自动吃等让路）。 */
    public boolean isRescuing() {
        return rescuing;
    }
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

        // ★ 只有 Baritone 真的在跑任务时才允许自救。
        // 之前无任务时，玩家自己跳两下（fallDistance >= 4）就会掏出水桶举着不放，
        // 表现为"莫名其妙拿出水桶却不用"。
        if (!baritone.getPathingBehavior().isPathing()) {
            if (rescuing) {
                reset();
            }
            return;
        }

        // 落地或卡死时把胸甲换回来。FALL_FLYING 标志由 MixinEntity 统一清除
        // （setSharedFlag 是 protected，只能从 Entity 的 mixin 内部调用）。
        boolean stuckGliding = player.isFallFlying()
                && player.getDeltaMovement().horizontalDistanceSqr() < 1.0E-4;
        if (player.onGround() || stuckGliding) {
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

        // 只保留水桶落地水。鞘翅自救和末影珍珠自救已按需求移除：
        // 前者会卡滑翔姿态、还会和任务抢胸甲，后者落点不可控。
        if (ctx.world().dimension() != Level.NETHER
                && Baritone.settings().allowWaterBucketFall.value
                && Inventory.isHotbarSlot(inv.findSlotMatchingItem(STACK_BUCKET_WATER))) {
            return RescueMethod.WATER_BUCKET;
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

        // 找落点：向下扫第一块固体，决定"还有多远落地"。
        // 范围给足 32 格，否则高空坠落时前 20 多格都扫不到地面，表现为
        // 举着水桶一直不动作，直到快贴地才开始处理。
        BlockPos ground = findGroundBelow(32);
        int groundDist = ground == null ? -1 : ctx.playerFeet().getY() - ground.getY();

        if (ground == null) {
            // 下面没有固体，放水也没用
            return;
        }

        // 瞄准落点，并把俯仰压到垂直向下
        Rotation rot = RotationUtils.calcRotationFromVec3d(
                ctx.playerHead(), VecUtils.getBlockPosCenter(ground), ctx.playerRotations());
        Rotation lookAt = new Rotation(rot.getYaw(), 90.0F);
        baritone.getLookBehavior().updateTarget(lookAt, true);

        // 放宽放水条件：原来要求准星精确命中脚下那一格，但下落时脚下就是空气，
        // isLookingAt 永远为 false，所以只会掏出水桶举着、永远不落地水。
        // 现在只要"已经快落地(<=3格)"并且"视线大致朝下"就右键。
        Rotation cur = ctx.playerRotations();
        float dPitch = Math.abs(90.0F - cur.getPitch());
        float dYaw = Math.abs(normalizeYawDiff(cur.getYaw(), rot.getYaw()));
        boolean aimed = dPitch < 35.0F && dYaw < 35.0F;

        if (groundDist >= 0 && groundDist <= 3 && aimed) {
            baritone.getInputOverrideHandler().setInputForceState(Input.CLICK_RIGHT, true);
        }
    }

    /** 向下找第一块固体方块，最多找 range 格 */
    private BlockPos findGroundBelow(int range) {
        BlockPos feet = ctx.playerFeet();
        for (int dy = 1; dy <= range; dy++) {
            BlockPos p = feet.below(dy);
            var state = ctx.world().getBlockState(p);
            if (!state.isAir() && state.getFluidState().isEmpty() && state.isSolid()) {
                return p;
            }
        }
        return null;
    }

    private static float normalizeYawDiff(float a, float b) {
        float d = (a - b) % 360.0F;
        if (d >= 180.0F) {
            d -= 360.0F;
        } else if (d < -180.0F) {
            d += 360.0F;
        }
        return d;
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
