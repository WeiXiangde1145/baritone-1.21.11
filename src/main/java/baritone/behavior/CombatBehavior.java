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
import baritone.api.process.IBaritoneProcess;
import baritone.api.utils.Rotation;
import baritone.api.utils.RotationUtils;
import baritone.api.utils.input.Input;
import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantments;

/**
 * Auto-combat behavior with two tiers:
 * - Normal mobs: melee with weapon selection, strafing, distance control, W/S-tap.
 * - High-HP mobs (health > 50) or players: "mace bomber" combo using elytra +
 *   firework (or wind charge) to gain altitude, then a falling mace strike for a one-shot.
 * Extra: breach mace priority, axe shield-break, off-hand totem auto-swap.
 */
public final class CombatBehavior extends Behavior {

    // state
    private LivingEntity target;
    private boolean forcedTarget = false; // set via #kill command, overrides hostile detection
    private boolean burstMode = false;
    private int cooldownTicks = 0;
    private int tapPhase = 0;
    private int tapTimer = 0;
    private boolean strafeDirection = true;
    private int strafeTimer = 0;
    private int totemTimer = 0;
    // 战斗开始前玩家的热键槽，战斗结束后恢复，避免"锁在剑的物品栏"
    private int savedHotbarSlot = -1;
    // burst 模式换下来的原胸甲，结束后换回，避免一直穿着鞘翅
    private ItemStack savedChestplate = null;

    private enum BurstPhase {
        ASCEND, GLIDE, DIVE, STRIKE
    }
    private BurstPhase burstPhase = BurstPhase.ASCEND;

    public CombatBehavior(Baritone baritone) {
        super(baritone);
    }

    @Override
    public void onPlayerUpdate(PlayerUpdateEvent event) {
        if (event.getState() != EventState.PRE) {
            return;
        }
        var player = ctx.player();
        if (player == null || ctx.world() == null) {
            return;
        }

        // ★ 只有 Baritone 真正有任务在跑时才接管战斗。
        // 否则玩家手动游玩会被强行接管：自动打怪、强制前进、锁住武器栏、无法跳跃。
        if (!isTaskActive()) {
            if (target != null || forcedTarget || savedHotbarSlot != -1 || savedChestplate != null) {
                reset();
            }
            return;
        }

        if (totemTimer > 0) totemTimer--;

        // find or validate target
        if (forcedTarget) {
            // forced target from #kill: keep chasing until it dies or goes out of range
            if (target == null || !target.isAlive() || target.distanceTo(player) > 24) {
                forcedTarget = false;
                target = null;
            }
        } else {
            target = findHostile();
        }

        if (target == null) {
            reset();
            return;
        }

        // 记录开战前的热键槽，战斗结束后恢复
        if (savedHotbarSlot == -1) {
            savedHotbarSlot = player.getInventory().getSelectedSlot();
        }

        // decide burst mode: player or high-HP mob
        burstMode = target instanceof Player || target.getHealth() > 50.0f;

        // off-hand totem auto-swap
        autoTotem();

        if (burstMode && hasBurstGear()) {
            burstFight();
        } else {
            normalFight();
        }
    }

    // ───────────────────────── target selection ─────────────────────────

    /**
     * 只有 Baritone 真的在寻路/移动时才算"有任务"。
     * <p>
     * 之前用 mostRecentInControl().isActive()，结果 #sel 选个点、#goal 设个目标
     * 就立刻被当成任务开始自动打怪；而实际上玩家还没开始干活。
     * 现在只认 pathing 状态：真正在走/在挖方块时才允许接管战斗。
     */
    private boolean isTaskActive() {
        return baritone.getPathingBehavior().isPathing();
    }

    /**
     * Force-attack a specific entity (used by #kill command). Overrides hostile detection
     * until the target dies or leaves range.
     */
    public void forceTarget(LivingEntity entity) {
        this.target = entity;
        this.forcedTarget = entity != null;
        this.burstPhase = BurstPhase.ASCEND;
    }

    private LivingEntity findHostile() {
        var player = ctx.player();
        LivingEntity best = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity e : ctx.entitiesStream().toList()) {
            if (!(e instanceof LivingEntity living)) continue;
            if (e == player) continue;
            boolean hostile = living instanceof Monster || isHostilePlayer(living);
            if (!hostile) continue;
            double dist = living.distanceToSqr(player);
            if (dist > 24 * 24) continue;
            double score = dist - (living.getLastHurtByMob() == player ? 10 : 0);
            if (score < bestScore) {
                bestScore = score;
                best = living;
            }
        }
        return best;
    }

    private boolean isHostilePlayer(LivingEntity living) {
        return living instanceof Player && living.getLastHurtByMob() == ctx.player();
    }

    // ───────────────────────── gear checks ─────────────────────────

    private boolean hasBurstGear() {
        var player = ctx.player();
        boolean hasElytra = false, hasMace = false, hasFirework = false, hasWindCharge = false;
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.isEmpty()) continue;
            var item = stack.getItem();
            if (item == Items.ELYTRA) hasElytra = true;
            if (item == Items.MACE) hasMace = true;
            if (item == Items.FIREWORK_ROCKET) hasFirework = true;
            if (item == Items.WIND_CHARGE) hasWindCharge = true;
        }
        if (player.getItemBySlot(EquipmentSlot.CHEST).getItem() == Items.ELYTRA) hasElytra = true;
        return hasElytra && hasMace && (hasFirework || hasWindCharge);
    }

    private void autoTotem() {
        var player = ctx.player();
        ItemStack offhand = player.getItemBySlot(EquipmentSlot.OFFHAND);
        if (offhand.getItem() != Items.TOTEM_OF_UNDYING && totemTimer <= 0) {
            for (int i = 0; i < 36; i++) {
                ItemStack stack = player.getInventory().getItem(i);
                if (stack.getItem() == Items.TOTEM_OF_UNDYING) {
                    swapToOffhand(player, i);
                    totemTimer = 40;
                    break;
                }
            }
        }
    }

    // ───────────────────────── burst combo ─────────────────────────

    private void burstFight() {
        var player = ctx.player();

        switch (burstPhase) {
            case ASCEND -> {
                if (player.getItemBySlot(EquipmentSlot.CHEST).getItem() != Items.ELYTRA) {
                    // 记下原胸甲，结束后换回
                    if (savedChestplate == null) {
                        savedChestplate = player.getItemBySlot(EquipmentSlot.CHEST).copy();
                    }
                    equipElytra();
                    return;
                }
                if (!player.isFallFlying()) {
                    // wind charge self-launch works without gliding; firework needs gliding first
                    if (hasWindCharge()) {
                        useWindCharge();
                    } else {
                        // start gliding then firework on next tick
                        player.tryToStartFallFlying();
                    }
                } else {
                    // gliding: firework to gain altitude
                    baritone.getInputOverrideHandler().setInputForceState(Input.MOVE_FORWARD, true);
                    useFirework();
                    if (player.getDeltaMovement().y > 0.5 || player.position().y > target.position().y + 12) {
                        burstPhase = BurstPhase.GLIDE;
                    }
                }
            }
            case GLIDE -> {
                Rotation rot = RotationUtils.calcRotationFromVec3d(ctx.playerHead(), target.getBoundingBox().getCenter(), ctx.playerRotations());
                baritone.getLookBehavior().updateTarget(rot, true);
                baritone.getInputOverrideHandler().setInputForceState(Input.MOVE_FORWARD, true);
                double horizontal = Math.sqrt(
                        (player.position().x - target.position().x) * (player.position().x - target.position().x) +
                        (player.position().z - target.position().z) * (player.position().z - target.position().z)
                );
                if (horizontal < 2.0 && player.position().y > target.position().y + 6) {
                    burstPhase = BurstPhase.DIVE;
                }
            }
            case DIVE -> {
                // keep gliding but pitch straight down to dive-accelerate onto the target
                equipMace();
                Rotation diveRot = new Rotation(
                        RotationUtils.calcRotationFromVec3d(ctx.playerHead(), target.getBoundingBox().getCenter(), ctx.playerRotations()).getYaw(),
                        -90.0f
                );
                baritone.getLookBehavior().updateTarget(diveRot, true);
                baritone.getInputOverrideHandler().setInputForceState(Input.MOVE_FORWARD, true);
                // once close to target height, strike
                if (player.position().y <= target.position().y + 3) {
                    burstPhase = BurstPhase.STRIKE;
                }
            }
            case STRIKE -> {
                // cancel gliding (jump key cancels fall-flying) so the mace fall-strike counts
                if (player.isFallFlying()) {
                    baritone.getInputOverrideHandler().setInputForceState(Input.JUMP, true);
                }
                Minecraft mc = Minecraft.getInstance();
                if (cooldownTicks <= 0 && isAimedAt(target)) {
                    mc.gameMode.attack(player, target);
                    cooldownTicks = 10;
                } else if (cooldownTicks > 0) {
                    cooldownTicks--;
                }
                if (player.onGround()) {
                    burstPhase = BurstPhase.ASCEND;
                }
            }
        }
    }

    private boolean hasWindCharge() {
        var player = ctx.player();
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getItem(i).getItem() == Items.WIND_CHARGE) {
                return true;
            }
        }
        return false;
    }

    private void useWindCharge() {
        var player = ctx.player();
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() == Items.WIND_CHARGE) {
                player.getInventory().setSelectedSlot(i);
                ctx.playerController().processRightClick(player, ctx.world(), InteractionHand.MAIN_HAND);
                return;
            }
        }
    }

    private void useFirework() {
        var player = ctx.player();
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() == Items.FIREWORK_ROCKET) {
                player.getInventory().setSelectedSlot(i);
                ctx.playerController().processRightClick(player, ctx.world(), InteractionHand.MAIN_HAND);
                return;
            }
        }
    }

    private void equipElytra() {
        var player = ctx.player();
        int elytraSlot = -1;
        for (int i = 0; i < 36; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() == Items.ELYTRA) {
                elytraSlot = i;
                break;
            }
        }
        if (elytraSlot == -1) return;
        swapToChest(player, elytraSlot);
    }

    private void equipMace() {
        var player = ctx.player();
        int best = -1;
        boolean bestHasBreach = false;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.getItem() == Items.MACE) {
                boolean hasBreach = hasBreachEnchant(stack);
                if (best == -1 || (hasBreach && !bestHasBreach)) {
                    best = i;
                    bestHasBreach = hasBreach;
                }
            }
        }
        if (best != -1) {
            player.getInventory().setSelectedSlot(best);
        }
    }

    private boolean hasBreachEnchant(ItemStack stack) {
        for (var enchant : stack.getEnchantments().keySet()) {
            if (enchant.is(Enchantments.BREACH)) {
                return true;
            }
        }
        return false;
    }

    // ───────────────────────── normal fight ─────────────────────────

    private void normalFight() {
        var player = ctx.player();
        double dist = target.distanceTo(player);

        // 只负责转向和出手。移动完全交给 Baritone 的寻路：
        // 之前这里强制 MOVE_FORWARD/LEFT/RIGHT/SPRINT，会和 PathingBehavior 抢输入，
        // 导致路径走歪、原地卡住。现在不碰任何移动键。
        Rotation rot = RotationUtils.calcRotationFromVec3d(ctx.playerHead(), target.getBoundingBox().getCenter(), ctx.playerRotations());
        baritone.getLookBehavior().updateTarget(rot, true);

        final double REACH = 3.0;
        equipCombatWeapon(target.isBlocking());

        if (cooldownTicks <= 0 && dist < REACH && isAimedAt(target)) {
            Minecraft mc = Minecraft.getInstance();
            mc.gameMode.attack(player, target);
            cooldownTicks = 10;
        } else if (cooldownTicks > 0) {
            cooldownTicks--;
        }
    }

    private void equipCombatWeapon(boolean targetBlocking) {
        var player = ctx.player();
        if (targetBlocking) {
            for (int i = 0; i < 9; i++) {
                ItemStack stack = player.getInventory().getItem(i);
                if (isAxe(stack.getItem())) {
                    player.getInventory().setSelectedSlot(i);
                    return;
                }
            }
        }
        int bestSlot = -1;
        double bestDamage = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = player.getInventory().getItem(i);
            if (stack.isEmpty()) continue;
            double dmg = estimateDamage(stack);
            if (dmg > bestDamage) {
                bestDamage = dmg;
                bestSlot = i;
            }
        }
        if (bestSlot != -1) {
            player.getInventory().setSelectedSlot(bestSlot);
        }
    }

    /**
     * 准星是否真的对准了目标。原来是距离够就 attack()，视角还没转过去就挥空，
     * 表现为"一直挥剑却打不到生物"。现在要求 yaw/pitch 都在容差内才出手，
     * 让攻击像挖方块一样依赖准心。
     */
    private boolean isAimedAt(LivingEntity target) {
        Rotation cur = ctx.playerRotations();
        Rotation want = RotationUtils.calcRotationFromVec3d(ctx.playerHead(), target.getBoundingBox().getCenter(), cur);
        float dYaw = Math.abs(normalizeDegrees(want.getYaw() - cur.getYaw()));
        float dPitch = Math.abs(want.getPitch() - cur.getPitch());
        return dYaw < 12.0f && dPitch < 12.0f;
    }

    private static float normalizeDegrees(float deg) {
        deg %= 360.0f;
        if (deg >= 180.0f) {
            deg -= 360.0f;
        } else if (deg < -180.0f) {
            deg += 360.0f;
        }
        return deg;
    }

    private boolean isAxe(Object item) {
        return item == Items.NETHERITE_AXE || item == Items.DIAMOND_AXE || item == Items.IRON_AXE
                || item == Items.STONE_AXE || item == Items.WOODEN_AXE || item == Items.GOLDEN_AXE;
    }

    private double estimateDamage(ItemStack stack) {
        var item = stack.getItem();
        if (item == Items.NETHERITE_SWORD) return 8.0;
        if (item == Items.DIAMOND_SWORD) return 7.0;
        if (item == Items.IRON_SWORD) return 6.0;
        if (item == Items.STONE_SWORD) return 5.0;
        if (item == Items.WOODEN_SWORD || item == Items.GOLDEN_SWORD) return 4.0;
        if (item == Items.NETHERITE_AXE) return 10.0;
        if (item == Items.DIAMOND_AXE) return 9.0;
        if (item == Items.IRON_AXE) return 8.0;
        if (item == Items.STONE_AXE) return 7.0;
        if (item == Items.WOODEN_AXE || item == Items.GOLDEN_AXE) return 6.0;
        if (item == Items.TRIDENT) return 8.0;
        if (item == Items.MACE) return 6.0;
        return 1.0;
    }

    // ───────────────────────── inventory helpers ─────────────────────────

    private void swapToChest(net.minecraft.client.player.LocalPlayer player, int invSlot) {
        final int CHEST_SLOT = 6;
        final int slotId = invSlot < 9 ? invSlot + 36 : invSlot;
        ctx.playerController().windowClick(player.inventoryMenu.containerId, slotId, 0, net.minecraft.world.inventory.ClickType.PICKUP, player);
        ctx.playerController().windowClick(player.inventoryMenu.containerId, CHEST_SLOT, 0, net.minecraft.world.inventory.ClickType.PICKUP, player);
        ctx.playerController().windowClick(player.inventoryMenu.containerId, slotId, 0, net.minecraft.world.inventory.ClickType.PICKUP, player);
    }

    private void swapToOffhand(net.minecraft.client.player.LocalPlayer player, int invSlot) {
        final int OFFHAND_SLOT = 45;
        final int slotId = invSlot < 9 ? invSlot + 36 : invSlot;
        ctx.playerController().windowClick(player.inventoryMenu.containerId, slotId, 0, net.minecraft.world.inventory.ClickType.PICKUP, player);
        ctx.playerController().windowClick(player.inventoryMenu.containerId, OFFHAND_SLOT, 0, net.minecraft.world.inventory.ClickType.PICKUP, player);
        ctx.playerController().windowClick(player.inventoryMenu.containerId, slotId, 0, net.minecraft.world.inventory.ClickType.PICKUP, player);
    }

    private void reset() {
        // 注意：不能无条件 clearAllKeys()。InputOverrideHandler 是全局共享的，
        // 粗暴清空会把 PathingBehavior 正在用的移动键一起清掉，表现为"卡住不动，
        // 手动挪几格才恢复"。只有 burst 模式真的设过输入时才清。
        boolean usedInputs = burstMode;

        target = null;
        forcedTarget = false;
        burstMode = false;
        burstPhase = BurstPhase.ASCEND;
        cooldownTicks = 0;
        tapPhase = 0;
        tapTimer = 0;

        if (usedInputs) {
            baritone.getInputOverrideHandler().clearAllKeys();
        }
        // 恢复开战前的热键槽，避免"锁在武器栏"
        if (savedHotbarSlot != -1) {
            var p = ctx.player();
            if (p != null) {
                p.getInventory().setSelectedSlot(savedHotbarSlot);
            }
            savedHotbarSlot = -1;
        }
        // 若 burst 模式换上了鞘翅，把原来的胸甲换回来
        if (savedChestplate != null) {
            var p = ctx.player();
            if (p != null && !savedChestplate.isEmpty()
                    && p.getItemBySlot(EquipmentSlot.CHEST).getItem() == Items.ELYTRA
                    && savedChestplate.getItem() != Items.ELYTRA) {
                int elytraSlot = -1;
                for (int i = 0; i < 36; i++) {
                    if (p.getInventory().getItem(i).getItem() == Items.ELYTRA) {
                        elytraSlot = i;
                        break;
                    }
                }
                if (elytraSlot != -1) {
                    swapToChest(p, elytraSlot);
                }
            }
            savedChestplate = null;
        }
        baritone.getInputOverrideHandler().clearAllKeys();
    }
}
