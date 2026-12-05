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
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * Auto-eat behavior: when hunger drops below a threshold, eat food from the hotbar.
 * Enchanted golden apples are never eaten. Normal golden apples are only eaten
 * during combat (PvP). All other foods are eaten whenever hungry.
 */
public final class AutoEatBehavior extends Behavior {

    private static final int HUNGER_THRESHOLD = 16;
    /** 挖方块/建造进行中只在这个饥饿值以下才吃，避免抢物品栏和右键 */
    private static final int CRITICAL_HUNGER_THRESHOLD = 6;
    private int eatCooldown = 0;
    private boolean eating = false;

    public AutoEatBehavior(Baritone baritone) {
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

        // ★ 只在 Baritone 有任务在跑时自动进食，避免手动游玩时抢槽位
        if (!isTaskActive()) {
            eating = false;
            return;
        }

        if (eatCooldown > 0) {
            eatCooldown--;
        }

        // already eating, wait for it to finish
        if (eating) {
            if (player.getUseItem().isEmpty()) {
                // finished eating (or interrupted)
                eating = false;
                eatCooldown = 10;
            }
            return;
        }

        // 挖掘/建造任务进行中不抢物品栏和右键：只在快要饿死时才吃，
        // 否则会和挖方块的切换工具、右键交互打架。
        boolean busyBreaking = baritone.getMineProcess().isActive()
                || baritone.getBuilderProcess().isActive();
        int threshold = busyBreaking ? CRITICAL_HUNGER_THRESHOLD : HUNGER_THRESHOLD;

        // not hungry enough
        int foodLevel = player.getFoodData().getFoodLevel();
        if (foodLevel >= threshold) {
            return;
        }

        boolean inCombat = isInCombat();
        int foodSlot = findFoodSlot(inCombat);
        if (foodSlot == -1) {
            return;
        }

        // start eating: select food and right-click once (vanilla keeps eating until done)
        Inventory inv = player.getInventory();
        inv.setSelectedSlot(foodSlot);
        ctx.playerController().processRightClick(player, ctx.world(), InteractionHand.MAIN_HAND);
        eating = true;
    }

    private boolean isTaskActive() {
        // 与 CombatBehavior 保持一致：只有真的在寻路/移动才算有任务
        return baritone.getPathingBehavior().isPathing();
    }

    private boolean isInCombat() {
        // if the player recently took damage or is targeting a hostile entity, treat as combat
        var player = ctx.player();
        if (player.getLastHurtByMob() != null && player.getLastHurtByMob().isAlive()) {
            return true;
        }
        // also treat as combat if the player is currently attacking something (swing)
        return player.attackAnim > 0.1f;
    }

    private int findFoodSlot(boolean inCombat) {
        var player = ctx.player();
        Inventory inv = player.getInventory();
        for (int i = 0; i < 9; i++) {
            ItemStack stack = inv.getItem(i);
            if (stack.isEmpty()) {
                continue;
            }
            // must be food
            if (!stack.has(DataComponents.FOOD)) {
                continue;
            }
            var item = stack.getItem();
            // never eat enchanted golden apple
            if (item == Items.ENCHANTED_GOLDEN_APPLE) {
                continue;
            }
            // normal golden apple only during combat
            if (item == Items.GOLDEN_APPLE) {
                if (!inCombat) {
                    continue;
                }
            }
            return i;
        }
        return -1;
    }
}
