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
import baritone.api.utils.input.Input;

/**
 * Jump Reset：受到击退伤害的瞬间起跳，用跳跃的向上动量抵消一部分水平击退，
 * 让角色更快恢复控制、不至于被一路推开。
 * <p>
 * 原理：原版受击时服务端下发 {@code ClientboundSetEntityMotionPacket}，客户端得到一个
 * 水平速度增量。此时若立刻起跳，跳跃的 +0.42 垂直速度与击退的水平速度合成，
 * 角色表现为"斜向上弹起"，落地后水平位移明显小于纯粹被推走的情况。
 * 这就是竞技圈说的 jump reset。
 * <p>
 * 实现上不拦截网络包，而是用 {@code hurtTime} 的增量判断"这一 tick 刚挨打"：
 * 服务端设置 hurtTime 的同时玩家就拿到了击退速度，两件事在同一 tick 内完成，
 * 所以按 hurtTime 触发和拦截击退包在时序上是等价的，而且不需要动 mixin。
 */
public final class JumpResetBehavior extends Behavior {

    /** 上一 tick 的 hurtTime，用来识别"新一轮受伤"。 */
    private int lastHurtTime = 0;

    /** 还需要按住跳跃键的 tick 数。 */
    private int jumpTicks = 0;

    /** 是否正由本行为按住跳跃键（用于收尾时清掉，避免和寻路抢输入）。 */
    private boolean jumpHeld = false;

    /** 触发后的冷却，防止连击时疯狂起跳。 */
    private int cooldown = 0;

    public JumpResetBehavior(Baritone baritone) {
        super(baritone);
    }

    @Override
    public void onPlayerUpdate(PlayerUpdateEvent event) {
        if (event.getState() != EventState.PRE) {
            return;
        }
        if (!Baritone.settings().jumpResetEnabled.value) {
            releaseJump();
            reset();
            return;
        }
        var player = ctx.player();
        if (player == null) {
            return;
        }

        // 只有 Baritone 真的在跑任务时才介入，手动游玩完全不管
        if (!baritone.getPathingBehavior().isPathing()) {
            releaseJump();
            reset();
            return;
        }

        if (cooldown > 0) {
            cooldown--;
        }

        // hurtTime 递增 = 这一 tick 刚被打（或者被重新打了一次）
        boolean newlyHurt = player.hurtTime > lastHurtTime;
        lastHurtTime = player.hurtTime;

        // 只在地面起跳才有意义：空中再按跳跃不会产生 jump reset 的合成效果，
        // 而且会和寻路自己的空气控制打架
        if (newlyHurt && player.onGround() && cooldown == 0) {
            jumpTicks = Baritone.settings().jumpResetTicks.value;
            cooldown = Baritone.settings().jumpResetCooldown.value;
        }

        if (jumpTicks > 0) {
            baritone.getInputOverrideHandler().setInputForceState(Input.JUMP, true);
            jumpHeld = true;
            jumpTicks--;
        } else {
            releaseJump();
        }
    }

    /** 松开本行为按住的跳跃键。寻路自己需要的跳跃不受影响，它每 tick 会重新设置。 */
    private void releaseJump() {
        if (jumpHeld) {
            baritone.getInputOverrideHandler().setInputForceState(Input.JUMP, false);
            jumpHeld = false;
        }
    }

    private void reset() {
        jumpTicks = 0;
        cooldown = 0;
        lastHurtTime = 0;
    }
}
