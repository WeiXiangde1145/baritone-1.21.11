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

package baritone.api.utils;

import baritone.api.BaritoneAPI;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 极简输出翻译。
 * <p>
 * 只翻译「聊天 / 提示」文本，不影响命令本身（命令名、参数始终英文）。
 * 语言由设置 {@code language} 决定，用 {@code #language} 切换。
 * 未收录的句子原样输出（英文），不会因为没翻译而丢消息。
 */
public final class Lang {

    private Lang() {
    }

    /** 当前是否中文输出。 */
    public static boolean isZh() {
        String l = BaritoneAPI.getSettings().language.value;
        if (l == null) {
            return false;
        }
        String s = l.trim().toLowerCase(Locale.ROOT);
        return s.equals("zh") || s.equals("chinese") || s.equals("cn")
                || s.equals("中文") || s.equals("汉语") || s.equals("简体中文");
    }

    /** 把一条输出文本翻成当前语言：先整句匹配，再短语替换；未命中返回原文。 */
    public static String tr(String s) {
        if (s == null || !isZh()) {
            return s;
        }
        String exact = EXACT.get(s);
        if (exact != null) {
            return exact;
        }
        String out = s;
        for (String[] p : PHRASES) {
            if (out.contains(p[0])) {
                out = out.replace(p[0], p[1]);
            }
        }
        return out;
    }

    // ------------------------------------------------------------ 词表

    private static final Map<String, String> EXACT = new HashMap<>();

    /** 短语替换表：长的放前面，避免被短词先吃掉。 */
    private static final String[][] PHRASES = {
            {", blacklisting presumably unreachable closest instances...", " 的路径，把最近的疑似不可达点加入黑名单……"},
            {", blacklisting presumably unreachable closest instance...", " 的路径，把最近的疑似不可达点加入黑名单……"},
            {"Unable to find any path to ", "找不到通往 "},
            {", canceling mine", " 的路径，取消挖矿"},
            {", canceling GetToBlock", " 的路径，取消获取方块"},
            {"No locations for ", "没有已知位置："},
            {" known, cancelling", "，取消"},
            {"times, searching for a safer landing spot nearby...", "次，正在附近寻找更安全的落点……"},
            {"Landing failed ", "降落失败 "},
            {"blocks, scanning for purpur (End Cities)...", "格，扫描紫珀（末地城）……"},
            {"Failed to compute path to destination", "无法计算到目标点的路径"},
            {"Failed to recompute segment", "无法重算路径段"},
            {"Failed to compute next segment", "无法计算下一段路径"},
            {"Stopped searching for End Cities.", "已停止搜索末地城。"},
            {"Emergency landing - almost out of elytra durability or fireworks", "紧急降落——鞘翅耐久或烟花快耗尽"},
            {"Path complete, searching for safe landing spot...", "路径完成，正在寻找安全落点……"},
            {"Above the landing spot, landing...", "已到落点上空，开始降落……"},
            {"Landed, but still moving, waiting for velocity to die down... ", "已落地但仍在移动，等待速度归零…… "},
            {"Nether seed changed, recalculating path", "下界种子变了，正在重新计算路径"},
            {"Hunting ", "正在狩猎 "},
            {"Couldn't find any ", "附近找不到 "},
            {" giving up the hunt.", "，放弃狩猎。"},
            {"Hunt timed out after ", "狩猎超时： "},
            {"moving in.", "，正在接近。"},
            {"Auto-defend: ", "自动防御： "},
            {"Found purpur at ", "发现紫珀方块： "},
            {"unable to land at ", "无法降落在 "},
            {"Pinned too long ", "被压制太久 "},
            {"retreating to reset.", "，后撤重置。"},
            {"Backing off ", "后撤 "},
            {"too dangerous.", "太危险。"},
            {"Healthy again ", "血量恢复 "},
            {"re-engaging.", "，重新交战。"},
            {"Threat cleared ", "威胁解除 "},
            {"Flying ", "正在飞行 "},
            {"Settings reloaded from ", "设置已从以下文件重载： "},
            {"Missing materials for at least:", "缺少材料，至少： "},
            {"Loaded ", "已加载 "},
            {" positions", " 个位置"},
    };

    static {
        EXACT.put("Paused", "已暂停");
        EXACT.put("Resumed", "已继续");
        EXACT.put("ok canceled", "已取消");
        EXACT.put("ok force canceled", "已强制取消");
        EXACT.put("Reloaded", "已重载");
        EXACT.put("Done :)", "完成 :)");
        EXACT.put("no fireworks", "没有烟花了");
        EXACT.put("Now pathing", "开始寻路");
        EXACT.put("No goal set", "未设置目标");
        EXACT.put("Cleared goal", "已清除目标");
        EXACT.put("There was no goal to clear", "没有可清除的目标");
        EXACT.put("Coming", "正在过来");
        EXACT.put("Hunt ended.", "狩猎结束。");
        EXACT.put("Target down.", "目标已击杀。");
        EXACT.put("Combat is disabled (combatEnabled = false).", "战斗已禁用（combatEnabled = false）。");
        EXACT.put("Farm failed", "种植/收割失败");
        EXACT.put("Farming", "正在种植/收割");
        EXACT.put("Explored all chunks", "已探索所有区块");
        EXACT.put("Failed", "失败");
        EXACT.put("Following these entities:", "正在跟随这些实体：");
        EXACT.put("Following these types of entities:", "正在跟随这些类型的实体：");
        EXACT.put("Picking up all items", "拾取全部物品");
        EXACT.put("Picking up these items:", "拾取这些物品：");
        EXACT.put("Already at surface", "已经在地表");
        EXACT.put("No higher location found", "没有找到更高的位置");
        EXACT.put("Settings saved", "设置已保存");
        EXACT.put("Blacklisted closest instances", "已把最近的实例加入黑名单");
        EXACT.put("Position 1 has been set", "已设置点 1");
        EXACT.put("Selection added", "已添加选择");
        EXACT.put("Selection copied", "已复制选择");
        EXACT.put("Filling now", "开始填充");
        EXACT.put("Building now", "开始建造");
        EXACT.put("Done building", "建造完成");
        EXACT.put("Found potential landing spot.", "找到了可能的落点。");
        EXACT.put("bad landing spot, trying again...", "落点不好，重试……");
        EXACT.put("No schematic currently open", "当前没有打开投影");
        EXACT.put("Right click timed out", "右键超时");
        EXACT.put("Arrived but failed to right click open", "已到达但未能右键打开");
        EXACT.put("Backfill cannot be used with allowParkour true", "allowParkour 为 true 时不能用 Backfill");
    }
}
