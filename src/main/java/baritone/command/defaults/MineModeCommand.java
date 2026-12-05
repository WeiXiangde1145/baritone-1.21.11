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
import java.util.stream.Stream;

/**
 * {@code #minemode seed} 切换到种子探矿模式，{@code #minemode 0} 恢复普通模式。
 * <p>
 * 只影响 {@code #mine}，其他任务（goto/sel/elytra 等）完全不受影响。
 */
public class MineModeCommand extends Command {

    public MineModeCommand(IBaritone baritone) {
        super(baritone, "minemode");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        String mode = args.getString().toLowerCase();

        if (mode.equals("seed")) {
            Baritone.settings().mineModeSeed.value = true;
            String current = Baritone.settings().mineSeedValue.value;
            logDirect("已切换到【种子探矿】模式：不再扫描区块，改用种子推算矿物位置。");
            if (current == null || current.trim().isEmpty()) {
                logDirect("还没有设置种子，请用 #seed <种子> 设置世界种子，否则 #mine 不会工作。");
            } else {
                logDirect("当前种子: " + current);
            }
        } else if (mode.equals("0") || mode.equals("normal") || mode.equals("off")) {
            Baritone.settings().mineModeSeed.value = false;
            logDirect("已恢复【普通】挖掘模式。");
        } else {
            throw new CommandInvalidStateException("未知模式: " + mode + "（可用: seed / 0）");
        }
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return new TabCompleteHelper()
                    .append("seed")
                    .append("0")
                    .filterPrefix(args.getString())
                    .stream();
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "切换挖掘模式（普通 / 种子探矿）";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "在普通挖掘和种子探矿之间切换。",
                "",
                "用法:",
                "> #minemode seed - 启用种子探矿，不扫描区块，按种子推算矿物位置",
                "> #minemode 0    - 恢复普通模式",
                "",
                "种子用 #seed <种子> 设置。只影响 #mine。"
        );
    }
}
