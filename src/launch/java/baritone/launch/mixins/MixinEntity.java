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

package baritone.launch.mixins;

import baritone.api.BaritoneAPI;
import baritone.api.event.events.RotationMoveEvent;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class MixinEntity {

    @Shadow
    private float yRot;

    @Shadow
    private float xRot;

    @Shadow
    protected abstract void setSharedFlag(int flag, boolean set);

    @Unique
    private RotationMoveEvent motionUpdateRotationEvent;

    @Unique
    private int baritone$stuckGlideTicks;

    /**
     * 落地后或长时间水平速度为零（卡死）时强制清除 FALL_FLYING 标志。
     * 不这么做的话，玩家会锁在滑翔姿态：即使胸甲已经换掉、头顶没有遮挡，
     * 也会趴在地上动不了。
     */
    @Inject(
            method = "tick",
            at = @At("HEAD")
    )
    private void baritone$stopStuckGlide(CallbackInfo ci) {
        // noinspection ConstantConditions
        if (!LocalPlayer.class.isInstance(this)) {
            return;
        }
        LocalPlayer player = (LocalPlayer) (Object) this;
        if (!player.isFallFlying()) {
            this.baritone$stuckGlideTicks = 0;
            return;
        }
        if (player.onGround()) {
            this.setSharedFlag(7, false);
            this.baritone$stuckGlideTicks = 0;
            return;
        }
        if (player.getDeltaMovement().horizontalDistanceSqr() < 1.0E-4) {
            if (++this.baritone$stuckGlideTicks > 20) {
                this.setSharedFlag(7, false);
                this.baritone$stuckGlideTicks = 0;
            }
        } else {
            this.baritone$stuckGlideTicks = 0;
        }
    }

    @Inject(
            method = "moveRelative",
            at = @At("HEAD")
    )
    private void moveRelativeHead(CallbackInfo info) {
        // noinspection ConstantConditions
        if (!LocalPlayer.class.isInstance(this) || BaritoneAPI.getProvider().getBaritoneForPlayer((LocalPlayer) (Object) this) == null) {
            return;
        }
        this.motionUpdateRotationEvent = new RotationMoveEvent(RotationMoveEvent.Type.MOTION_UPDATE, this.yRot, this.xRot);
        BaritoneAPI.getProvider().getBaritoneForPlayer((LocalPlayer) (Object) this).getGameEventHandler().onPlayerRotationMove(motionUpdateRotationEvent);
        this.yRot = this.motionUpdateRotationEvent.getYaw();
        this.xRot = this.motionUpdateRotationEvent.getPitch();
    }

    @Inject(
            method = "moveRelative",
            at = @At("RETURN")
    )
    private void moveRelativeReturn(CallbackInfo info) {
        if (this.motionUpdateRotationEvent != null) {
            this.yRot = this.motionUpdateRotationEvent.getOriginal().getYaw();
            this.xRot = this.motionUpdateRotationEvent.getOriginal().getPitch();
            this.motionUpdateRotationEvent = null;
        }
    }
}
