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
import baritone.utils.SeedOrePredictor;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * {@code #seed <种子>} 设置种子探矿用的世界种子。
 */
public class SeedCommand extends Command {

    public SeedCommand(IBaritone baritone) {
        super(baritone, "seed");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        String raw = args.getString().trim();
        Long seed = SeedOrePredictor.parseSeed(raw);
        if (seed == null) {
            throw new CommandInvalidStateException("种子不能为空");
        }

        Baritone.settings().mineSeedValue.value = raw;
        logDirect("世界种子已设置为: " + seed + (raw.equals(String.valueOf(seed)) ? "" : "（由 \"" + raw + "\" 折算）"));

        if (!Baritone.settings().mineModeSeed.value) {
            logDirect("提示：当前是普通模式。用 #minemode seed 开启种子探矿后才会生效。");
        }
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "设置种子探矿使用的世界种子";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "设置种子探矿使用的世界种子。",
                "",
                "用法:",
                "> #seed 1234567890        - 数字种子",
                "> #seed \"my world\"        - 文本种子（按字符串哈希折算）",
                "",
                "配合 #minemode seed 使用。"
        );
    }
}
