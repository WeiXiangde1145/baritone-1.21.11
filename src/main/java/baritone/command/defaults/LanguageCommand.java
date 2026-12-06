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

package baritone.command.defaults;

import baritone.Baritone;
import baritone.api.IBaritone;
import baritone.api.command.Command;
import baritone.api.command.argument.IArgConsumer;
import baritone.api.command.exception.CommandException;
import baritone.api.command.exception.CommandInvalidStateException;
import baritone.api.command.helpers.TabCompleteHelper;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * {@code #language en|zh}：切换输出语言。
 * <p>
 * 只影响聊天/提示文本（{@link baritone.api.utils.Lang} 在 Helper 里统一翻译），
 * 命令本身仍用英文。
 */
public class LanguageCommand extends Command {

    public LanguageCommand(IBaritone baritone) {
        super(baritone, "language", "lang");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        if (!args.hasAny()) {
            boolean zh = "zh".equalsIgnoreCase(Baritone.settings().language.value);
            logDirect((zh ? "当前输出语言：中文" : "Current language: English")
                    + "  (用法: language en | zh)");
            return;
        }
        String v = args.getString().trim().toLowerCase(Locale.ROOT);
        String norm;
        switch (v) {
            case "en", "english", "英文", "英语" -> norm = "en";
            case "zh", "chinese", "cn", "中文", "汉语", "简体中文" -> norm = "zh";
            default -> throw new CommandInvalidStateException("语言只能是 en（English）或 zh（中文）");
        }
        Baritone.settings().language.value = norm;
        logDirect(norm.equals("zh")
                ? "输出语言已切换为中文（命令仍用英文）"
                : "Output language set to English. (commands remain English)");
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return new TabCompleteHelper()
                    .append("en", "zh")
                    .filterPrefix(args.getString())
                    .stream();
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Switch output language (en / zh)";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "切换 Baritone 的输出语言，只影响聊天/提示文本，命令本身仍然用英文。",
                "",
                "用法:",
                "> language en - English output",
                "> language zh - 中文输出",
                "> language    - 查看当前语言"
        );
    }
}
