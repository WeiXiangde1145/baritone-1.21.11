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

package baritone.process;

import baritone.Baritone;
import baritone.api.process.PathingCommand;
import baritone.api.process.PathingCommandType;
import baritone.utils.BaritoneProcessHelper;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 自动进食，做成“临时进程”：
 * <ul>
 *   <li>饿到阈值时以很高优先级接管，临时冻结当前任务（寻路暂停），吃完再交还，
 *       从而不再和挖矿/建造等任务抢快捷栏和右键；</li>
 *   <li>鞘翅巡航/滑翔中、以及坠落自救进行时不接管（让烟花转向与自救优先）；</li>
 *   <li>与旧 {@code AutoEatBehavior} 相比，进食时自己占着控制权，别的任务不会来换工具。</li>
 * </ul>
 */
public final class AutoEatProcess extends BaritoneProcessHelper {

    private static final int HUNGER_THRESHOLD = 16;
    /** 挖矿/建造进行中只在这个饥饿值以下才吃 */
    private static final int CRITICAL_HUNGER_THRESHOLD = 6;

    private boolean eating = false;
    private int foodSlot = -1;
    private int eatCooldown = 0;

    public AutoEatProcess(Baritone baritone) {
        super(baritone);
    }

    @Override
    public boolean isActive() {
        if (ctx.player() == null || ctx.world() == null) {
            return false;
        }
        // 鞘翅巡航/滑翔中让路（烟花靠主手，吃东西会打断）
        if (isElytraCruising()) {
            eating = false;
            foodSlot = -1;
            return false;
        }
        // 坠落自救优先
        if (isRescuing()) {
            eating = false;
            foodSlot = -1;
            return false;
        }
        // 正在吃 / 刚吃完冷却：保持激活（哪怕任务已暂停）
        if (eating || eatCooldown > 0) {
            return true;
        }
        // 只有真有任务在跑时才自动吃，避免手动游玩抢槽位
        if (!isTaskActive()) {
            return false;
        }
        int threshold = (baritone.getMineProcess().isActive() || baritone.getBuilderProcess().isActive())
                ? CRITICAL_HUNGER_THRESHOLD : HUNGER_THRESHOLD;
        if (ctx.player().getFoodData().getFoodLevel() >= threshold) {
            return false;
        }
        return findFoodSlot(isInCombat()) != -1;
    }

    @Override
    public PathingCommand onTick(boolean calcFailed, boolean isSafeToCancel) {
        if (eating) {
            // 吃完（或被打断）就收工，交还控制权
            if (ctx.player().getUseItem().isEmpty()) {
                eating = false;
                foodSlot = -1;
                eatCooldown = 10;
                return new PathingCommand(null, PathingCommandType.DEFER);
            }
            // 边吃边把食物槽按住，防止别的逻辑把主手换走
            if (foodSlot >= 0 && ctx.player().getInventory().getSelectedSlot() != foodSlot) {
                ctx.player().getInventory().setSelectedSlot(foodSlot);
            }
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        if (eatCooldown > 0) {
            eatCooldown--;
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        // 先暂停任务，等安全再动手
        if (!isSafeToCancel) {
            return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
        }
        int slot = findFoodSlot(isInCombat());
        if (slot == -1) {
            return new PathingCommand(null, PathingCommandType.DEFER);
        }
        Inventory inv = ctx.player().getInventory();
        inv.setSelectedSlot(slot);
        foodSlot = slot;
        ctx.playerController().processRightClick(ctx.player(), ctx.world(), InteractionHand.MAIN_HAND);
        eating = true;
        return new PathingCommand(null, PathingCommandType.REQUEST_PAUSE);
    }

    @Override
    public void onLostControl() {
        eating = false;
        foodSlot = -1;
    }

    @Override
    public String displayName0() {
        return "AutoEat";
    }

    /** 比常规任务(=-1)、战斗(1)、物品栏暂停(5.1) 都高；鞘翅/自救已在 isActive 里让路。 */
    @Override
    public double priority() {
        return 10.0;
    }

    @Override
    public boolean isTemporary() {
        return true;
    }

    private boolean isTaskActive() {
        return baritone.getPathingBehavior().isPathing()
                || baritone.getMineProcess().isActive()
                || baritone.getBuilderProcess().isActive()
                || baritone.getFarmProcess().isActive();
    }

    private boolean isElytraCruising() {
        var ep = baritone.getElytraProcess();
        return (ep != null && ep.isActive()) || ctx.player().isFallFlying();
    }

    private boolean isRescuing() {
        var fr = baritone.getFallRescueBehavior();
        return fr != null && fr.isRescuing();
    }

    private boolean isInCombat() {
        var player = ctx.player();
        if (player.getLastHurtByMob() != null && player.getLastHurtByMob().isAlive()) {
            return true;
        }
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
            if (!stack.has(DataComponents.FOOD)) {
                continue;
            }
            var item = stack.getItem();
            if (item == Items.ENCHANTED_GOLDEN_APPLE) {
                continue;
            }
            if (item == Items.GOLDEN_APPLE && !inCombat) {
                continue;
            }
            return i;
        }
        return -1;
    }
}
