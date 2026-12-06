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

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 输出翻译（混合模式：本地词表优先，查不到再异步在线翻译并缓存）。
 * 只翻译聊天/提示文本，命令本身始终英文。语言由设置 language 决定，用 #language 切换。
 * 在线兜底只在本地词表/短语都没命中时触发；请求在守护线程里跑，绝不阻塞游戏线程；
 * 结果按原文缓存，所以同一句第一次可能显示英文、之后就是中文。断网/失败则保持英文。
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

    /** 本地整句/短语 → 缓存 → 在线兜底（异步）。未命中先返回原文，在线结果回来后缓存供下次使用。 */
    public static String tr(String s) {
        if (s == null || !isZh()) {
            return s;
        }
        String hit = CACHE.get(s);
        if (hit != null) {
            return hit;
        }
        String out = s;
        boolean changed = false;
        for (String[] p : PHRASES) {
            if (out.contains(p[0])) {
                out = out.replace(p[0], p[1]);
                changed = true;
            }
        }
        if (changed) {
            return out;
        }
        if (BaritoneAPI.getSettings().languageOnline.value && looksEnglish(s)) {
            scheduleTranslation(s);
        }
        return s;
    }

    // ------------------------------------------------------------ 在线翻译

    private static final Set<String> PENDING = ConcurrentHashMap.newKeySet();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "baritone-lang-translate");
        t.setDaemon(true);
        return t;
    });

    private static void scheduleTranslation(final String source) {
        if (!PENDING.add(source)) {
            return;
        }
        POOL.submit(() -> {
            try {
                String zh = fetchTranslation(source);
                if (zh != null && !zh.isBlank() && !zh.equalsIgnoreCase(source)) {
                    CACHE.put(source, zh);
                }
            } catch (Throwable ignored) {
                // 断网/限流/解析失败：保持英文
            } finally {
                PENDING.remove(source);
            }
        });
    }

    private static String fetchTranslation(final String source) throws Exception {
        String template = BaritoneAPI.getSettings().languageApiUrl.value;
        if (template == null || template.isEmpty() || !template.contains("%s")) {
            return null;
        }
        final String encoded = URLEncoder.encode(source, StandardCharsets.UTF_8.name());
        final String urlStr = template.replace("%s", encoded);
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(8000);
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "Baritone-Lang/1.0");
        try {
            if (conn.getResponseCode() != 200) {
                return null;
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line);
                }
            }
            return extract(sb.toString());
        } finally {
            conn.disconnect();
        }
    }

    /** 从返回体取译文：兼容 MyMemory（translatedText）与 Google gtx（[[["..."]]]）。 */
    private static String extract(final String body) {
        Matcher m = Pattern.compile("\"translatedText\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"").matcher(body);
        if (m.find()) {
            return unescape(m.group(1));
        }
        Matcher g = Pattern.compile("\\[\\[\\[\"((?:\\\\.|[^\"\\\\])*)\"").matcher(body);
        if (g.find()) {
            return unescape(g.group(1));
        }
        return null;
    }

    private static String unescape(String in) {
        StringBuilder sb = new StringBuilder(in.length());
        for (int i = 0; i < in.length(); i++) {
            char c = in.charAt(i);
            if (c == '\\' && i + 1 < in.length()) {
                char n = in.charAt(++i);
                switch (n) {
                    case 'n' -> sb.append('\n');
                    case 't' -> sb.append('\t');
                    case 'r' -> sb.append('\r');
                    case '"' -> sb.append('"');
                    case '\\' -> sb.append('\\');
                    case 'u' -> {
                        if (i + 4 < in.length()) {
                            try {
                                sb.append((char) Integer.parseInt(in.substring(i + 1, i + 5), 16));
                                i += 4;
                            } catch (NumberFormatException ex) {
                                sb.append("\\u");
                            }
                        } else {
                            sb.append("\\u");
                        }
                    }
                    default -> sb.append(n);
                }
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** 粗略判断是否英文句子：有 ASCII 字母且无中日韩字符。 */
    private static boolean looksEnglish(String s) {
        boolean hasLetter = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 0x4E00 && c <= 0x9FFF) {
                return false;
            }
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) {
                hasLetter = true;
            }
        }
        return hasLetter;
    }

    // ------------------------------------------------------------ 词表 / 缓存

    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();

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
        CACHE.put("Paused", "已暂停");
        CACHE.put("Resumed", "已继续");
        CACHE.put("ok canceled", "已取消");
        CACHE.put("ok force canceled", "已强制取消");
        CACHE.put("Reloaded", "已重载");
        CACHE.put("Done :)", "完成 :)");
        CACHE.put("no fireworks", "没有烟花了");
        CACHE.put("Now pathing", "开始寻路");
        CACHE.put("No goal set", "未设置目标");
        CACHE.put("Cleared goal", "已清除目标");
        CACHE.put("There was no goal to clear", "没有可清除的目标");
        CACHE.put("Coming", "正在过来");
        CACHE.put("Hunt ended.", "狩猎结束。");
        CACHE.put("Target down.", "目标已击杀。");
        CACHE.put("Combat is disabled (combatEnabled = false).", "战斗已禁用（combatEnabled = false）。");
        CACHE.put("Farm failed", "种植/收割失败");
        CACHE.put("Farming", "正在种植/收割");
        CACHE.put("Explored all chunks", "已探索所有区块");
        CACHE.put("Failed", "失败");
        CACHE.put("Following these entities:", "正在跟随这些实体：");
        CACHE.put("Following these types of entities:", "正在跟随这些类型的实体：");
        CACHE.put("Picking up all items", "拾取全部物品");
        CACHE.put("Picking up these items:", "拾取这些物品：");
        CACHE.put("Already at surface", "已经在地表");
        CACHE.put("No higher location found", "没有找到更高的位置");
        CACHE.put("Settings saved", "设置已保存");
        CACHE.put("Blacklisted closest instances", "已把最近的实例加入黑名单");
        CACHE.put("Position 1 has been set", "已设置点 1");
        CACHE.put("Selection added", "已添加选择");
        CACHE.put("Selection copied", "已复制选择");
        CACHE.put("Filling now", "开始填充");
        CACHE.put("Building now", "开始建造");
        CACHE.put("Done building", "建造完成");
        CACHE.put("Found potential landing spot.", "找到了可能的落点。");
        CACHE.put("bad landing spot, trying again...", "落点不好，重试……");
        CACHE.put("No schematic currently open", "当前没有打开投影");
        CACHE.put("Right click timed out", "右键超时");
        CACHE.put("Arrived but failed to right click open", "已到达但未能右键打开");
        CACHE.put("Backfill cannot be used with allowParkour true", "allowParkour 为 true 时不能用 Backfill");
    }
}
