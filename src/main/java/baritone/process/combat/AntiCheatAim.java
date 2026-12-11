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

package baritone.process.combat;

import baritone.api.utils.Rotation;
import net.minecraft.client.Minecraft;

/**
 * 反作弊友好的视角控制。
 * <p>
 * 现代反作弊（Grim / Vulcan / Matrix / AAC 等）在做视角检查，最核心的一条是
 * <b>鼠标灵敏度的 GCD 网格</b>：真实鼠标移动经过 {@code MouseHandler.turnPlayer}
 * 之后，每 tick 的 yaw/pitch 变化量必然是某个固定最小步长（gcd）的整数倍。
 * 直接 setYRot/setXRot 产生的角度增量一般不是它的整数倍，于是被标记为
 * "invalid rotation / aim snap"，攻击随之被判无效。
 * <p>
 * 这里做三件事：
 * <ol>
 *   <li>按当前灵敏度算出 gcd；</li>
 *   <li>把每次转角量化到 gcd 的整数倍；</li>
 *   <li>限制每 tick 最大转角，分多 tick 缓动，避免一 tick 瞬移式的转头。</li>
 * </ol>
 */
public final class AntiCheatAim {

    private AntiCheatAim() {
    }

    /**
     * 当前鼠标灵敏度对应的旋转步长（gcd）。
     * <p>
     * 算法与 MouseHandler 一致：{@code f = sensitivity * 0.6 + 0.2}，实际每单位鼠标位移
     * 对应的角度是 {@code f^3 * 8.0 * 0.15}，即 {@code f^3 * 1.2}。
     */
    public static float gcd(Minecraft mc) {
        try {
            double s = mc.options.sensitivity().get();
            double f = s * 0.6 + 0.2;
            float g = (float) (f * f * f * 1.2);
            return g > 1.0e-4f ? g : 0.001f;
        } catch (Throwable ignored) {
            return 0.001f;
        }
    }

    /** 把角度增量量化到 gcd 的整数倍；非整数倍在反作弊眼里就是不可能的鼠标轨迹。 */
    public static float align(float delta, float gcd) {
        if (gcd <= 0.0f) {
            return delta;
        }
        return Math.round(delta / gcd) * gcd;
    }

    /** yaw 差归一到 [-180, 180]。 */
    public static float wrapYaw(float deg) {
        deg %= 360.0f;
        if (deg >= 180.0f) {
            deg -= 360.0f;
        } else if (deg < -180.0f) {
            deg += 360.0f;
        }
        return deg;
    }

    /**
     * 从 current 朝 wanted 走一步，同时保证：
     * <ol>
     *   <li>每 tick 转角不超过 {@code maxStep}（缓动，不瞬移）；</li>
     *   <li>实际增量是 {@code gcd} 的整数倍（合法鼠标轨迹）；</li>
     *   <li>pitch 夹在 [-90, 90]。</li>
     * </ol>
     */
    public static Rotation step(Rotation current, Rotation wanted, float gcd, float maxStep) {
        float dYaw = wrapYaw(wanted.getYaw() - current.getYaw());
        float dPitch = wanted.getPitch() - current.getPitch();

        dYaw = clamp(dYaw, -maxStep, maxStep);
        dPitch = clamp(dPitch, -maxStep, maxStep);

        dYaw = align(dYaw, gcd);
        dPitch = align(dPitch, gcd);

        float yaw = current.getYaw() + dYaw;
        float pitch = clamp(current.getPitch() + dPitch, -90.0f, 90.0f);
        return new Rotation(yaw, pitch);
    }

    /**
     * 已对准判定：当前视角与目标方向的夹角是否已经足够小。
     * 用来保证"先转好再出手"——服务端处理攻击包时用的是最后收到的视角，
     * 视角还没同步过去就攻击，会被角度检查直接丢掉。
     */
    public static boolean isAimed(Rotation current, Rotation wanted, float tolerance) {
        float dYaw = Math.abs(wrapYaw(wanted.getYaw() - current.getYaw()));
        float dPitch = Math.abs(wanted.getPitch() - current.getPitch());
        return dYaw <= tolerance && dPitch <= tolerance;
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }
}
