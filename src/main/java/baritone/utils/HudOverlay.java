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

import baritone.api.BaritoneAPI;
import baritone.api.IBaritone;
import baritone.api.process.IBaritoneProcess;
import baritone.process.CustomGoalProcess;
import baritone.process.BuilderProcess;
import baritone.process.ElytraProcess;
import baritone.process.MineProcess;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.Fireworks;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;

/**
 * Bottom-right HUD overlay that mirrors the active process state:
 * idle, mining (sel), elytra flight, or goto pathing.
 */
public final class HudOverlay {

    // 欣欣客户端风格的配色：青色标题栏 + 深蓝黑半透明主体 + 发光边框
    private static final int TITLE_BAR_COLOR = 0xB000AAAA;      // 顶部标题栏（半透明青）
    private static final int TITLE_BAR_ACCENT = 0xFF00FFFF;     // 标题栏高亮青
    private static final int BG_COLOR = 0xD60A0A16;             // 主体深蓝黑
    private static final int BORDER_GLOW = 0x4400FFAA;          // 外圈发光
    private static final int BORDER_COLOR = 0xFF00FFFF;         // 内边框亮青
    private static final int TITLE_COLOR = 0xFFFFFFFF;          // 标题白
    private static final int LABEL_COLOR = 0xFF55FFFF;          // 标签青
    private static final int VALUE_COLOR = 0xFFE0E0E0;          // 数值浅灰白
    private static final int SEPARATOR_COLOR = 0x5500FFFF;      // 分隔线

    private HudOverlay() {
    }

    public static void render(GuiGraphics g, int screenWidth, int screenHeight) {
        IBaritone baritone = BaritoneAPI.getProvider().getPrimaryBaritone();
        if (baritone == null || baritone.getPlayerContext().world() == null || baritone.getPlayerContext().player() == null) {
            return;
        }

        List<String> lines = new ArrayList<>();

        // 直接按优先级问各 process 是否在干活。
        // 之前用 mostRecentInControl()，它经常返回 PathingBehavior 而不是具体任务进程，
        // 导致 #sel 挖方块 / #mine 时 HUD 一直显示"无任务"。
        if (baritone.getElytraProcess().isActive()) {
            lines.addAll(elytraLines(baritone));
        } else if (baritone.getMineProcess().isActive()) {
            lines.addAll(mineLines(baritone));
        } else if (baritone.getBuilderProcess().isActive()) {
            lines.addAll(builderLines(baritone));
        } else if (baritone.getCustomGoalProcess().isActive()) {
            lines.addAll(gotoLines(baritone));
        } else {
            lines.add("无任务");
        }

        drawPanel(g, screenWidth, screenHeight, lines);
    }

    private static List<String> mineLines(IBaritone baritone) {
        List<String> lines = new ArrayList<>();
        lines.add("挖掘任务");
        int remaining = 0;
        if (baritone.getMineProcess() instanceof MineProcess mine) {
            remaining = mine.getKnownOreCount();
        }
        lines.add("剩余挖掘方块: " + remaining);
        appendToolDurability(baritone, lines);
        return lines;
    }

    /**
     * #sel 挖方块 / 区域填充走的是 BuilderProcess，不是 MineProcess。
     * Builder 没有"剩余方块"的公开计数，这里给出区域规模作为进度参考。
     */
    private static List<String> builderLines(IBaritone baritone) {
        List<String> lines = new ArrayList<>();
        lines.add("区域任务 (sel)");
        if (baritone.getBuilderProcess() instanceof BuilderProcess bp) {
            var schematic = bp.getSchematic();
            if (schematic != null) {
                int w = schematic.widthX();
                int h = schematic.heightY();
                int l = schematic.lengthZ();
                long total = (long) w * h * l;
                lines.add("区域大小: " + w + "×" + h + "×" + l);
                lines.add("总方块数: " + total);
            }
        }
        appendToolDurability(baritone, lines);
        return lines;
    }

    private static void appendToolDurability(IBaritone baritone, List<String> lines) {
        ItemStack held = baritone.getPlayerContext().player().getMainHandItem();
        if (held.isEmpty() || held.getMaxDamage() <= 0) {
            lines.add("当前工具耐久: 无");
        } else {
            lines.add("当前工具耐久: " + (held.getMaxDamage() - held.getDamageValue()) + "/" + held.getMaxDamage());
        }
    }

    private static List<String> elytraLines(IBaritone baritone) {
        List<String> lines = new ArrayList<>();
        lines.add("鞘翅飞行");

        var player = baritone.getPlayerContext().player();
        ItemStack chest = player.getItemBySlot(EquipmentSlot.CHEST);
        lines.add("鞘翅耐久: " + (chest.getMaxDamage() - chest.getDamageValue()) + "/" + chest.getMaxDamage());

        int l1 = 0;
        int l2 = 0;
        int l3 = 0;
        for (ItemStack stack : player.getInventory().getNonEquipmentItems()) {
            if (stack.getItem() == Items.FIREWORK_ROCKET) {
                Fireworks fw = stack.get(DataComponents.FIREWORKS);
                if (fw != null && fw.explosions().isEmpty()) {
                    int fd = fw.flightDuration();
                    if (fd == 1) {
                        l1 += stack.getCount();
                    } else if (fd == 2) {
                        l2 += stack.getCount();
                    } else if (fd == 3) {
                        l3 += stack.getCount();
                    }
                }
            }
        }
        lines.add("烟花剩余");
        lines.add("1级: " + l1);
        lines.add("2级: " + l2);
        lines.add("3级: " + l3);

        BlockPos dest = baritone.getElytraProcess().currentDestination();
        double speed = player.getDeltaMovement().length() * 20.0;
        if (dest != null) {
            double dist = player.position().distanceTo(new Vec3(dest.getX() + 0.5, player.position().y, dest.getZ() + 0.5));
            lines.add("距离: " + String.format("%.1f", dist) + "m");
            lines.add("预计时间: " + (speed > 0.5 ? String.format("%.1f", dist / speed) + "s" : "--"));
        } else {
            lines.add("距离: --");
            lines.add("预计时间: --");
        }
        lines.add("高度: " + String.format("%.1f", player.position().y));
        lines.add("速度: " + String.format("%.1f", speed) + " m/s");
        return lines;
    }

    private static List<String> gotoLines(IBaritone baritone) {
        List<String> lines = new ArrayList<>();
        lines.add("寻路 (goto)");

        var player = baritone.getPlayerContext().player();
        var exec = baritone.getPathingBehavior().getCurrent();
        if (exec != null && exec.getPath() != null) {
            BlockPos dest = exec.getPath().getDest();
            double dist = player.position().distanceTo(new Vec3(dest.getX() + 0.5, player.position().y, dest.getZ() + 0.5));
            lines.add("距离: " + String.format("%.1f", dist) + "m");
            var eta = baritone.getPathingBehavior().estimatedTicksToGoal();
            lines.add("预计时间: " + (eta.isPresent() ? String.format("%.1f", eta.get() / 20.0) + "s" : "--"));
        } else {
            lines.add("距离: --");
            lines.add("预计时间: --");
        }
        double speed = player.getDeltaMovement().length() * 20.0;
        lines.add("速度: " + String.format("%.1f", speed) + " m/s");
        return lines;
    }

    private static void drawPanel(GuiGraphics g, int screenWidth, int screenHeight, List<String> lines) {
        Minecraft mc = Minecraft.getInstance();
        int lineHeight = mc.font.lineHeight + 2;
        int padding = 8;
        int titleBarHeight = lineHeight + padding;

        // 第一行是标题，单独渲染到标题栏
        String title = lines.get(0);
        List<String> body = lines.subList(1, lines.size());

        int maxTextWidth = mc.font.width(title);
        for (String line : body) {
            maxTextWidth = Math.max(maxTextWidth, mc.font.width(line));
        }
        int panelWidth = maxTextWidth + padding * 2;
        int panelHeight = titleBarHeight + body.size() * lineHeight + padding;

        int x = screenWidth - panelWidth - 12;
        int y = screenHeight - panelHeight - 12;

        // 外圈发光
        g.fill(x - 1, y - 1, x + panelWidth + 1, y + panelHeight + 1, BORDER_GLOW);
        // 主体背景
        g.fill(x, y, x + panelWidth, y + panelHeight, BG_COLOR);
        // 顶部标题栏
        g.fill(x, y, x + panelWidth, y + titleBarHeight, TITLE_BAR_COLOR);
        g.fill(x, y + titleBarHeight - 1, x + panelWidth, y + titleBarHeight, TITLE_BAR_ACCENT);
        // 边框（亮青）
        g.fill(x, y, x + panelWidth, y + 1, BORDER_COLOR);
        g.fill(x, y + panelHeight - 1, x + panelWidth, y + panelHeight, BORDER_COLOR);
        g.fill(x, y, x + 1, y + panelHeight, BORDER_COLOR);
        g.fill(x + panelWidth - 1, y, x + panelWidth, y + panelHeight, BORDER_COLOR);

        // 标题居中
        int titleWidth = mc.font.width(title);
        g.drawString(mc.font, title, x + (panelWidth - titleWidth) / 2, y + (titleBarHeight - mc.font.lineHeight) / 2, TITLE_COLOR);

        // 主体：标签青色 + 数值白色
        int textY = y + titleBarHeight + padding / 2;
        for (int i = 0; i < body.size(); i++) {
            String line = body.get(i);
            int color = VALUE_COLOR;
            int colon = line.indexOf(':');
            if (colon > 0) {
                // 冒号前是标签（青），冒号后是值（白）
                String label = line.substring(0, colon + 1);
                String value = line.substring(colon + 1);
                g.drawString(mc.font, label, x + padding, textY + i * lineHeight, LABEL_COLOR);
                g.drawString(mc.font, value, x + padding + mc.font.width(label), textY + i * lineHeight, VALUE_COLOR);
            } else {
                g.drawString(mc.font, line, x + padding, textY + i * lineHeight, color);
            }
        }
    }
}
