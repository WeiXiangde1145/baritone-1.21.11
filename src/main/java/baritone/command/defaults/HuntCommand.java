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
import baritone.KeepName;
import baritone.api.IBaritone;
import baritone.api.command.Command;
import baritone.api.command.argument.IArgConsumer;
import baritone.api.command.exception.CommandException;
import baritone.api.command.helpers.TabCompleteHelper;
import baritone.api.process.AutoDefendMode;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import static baritone.api.command.IBaritoneChatControl.FORCE_COMMAND_PREFIX;

/**
 * Drives the combat process: {@code #hunt zombie}, {@code #hunt nearest}, {@code #hunt all},
 * {@code #hunt stop}, and {@code #hunt autodefend [off|task|always]}. The
 * {@link baritone.api.process.ICombatProcess#hunt(String)} does all the real work (validation,
 * logging, state-machine startup); this just routes the argument.
 */
public class HuntCommand extends Command {

    public HuntCommand(IBaritone baritone) {
        super(baritone, "hunt");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        String arg;
        if (args.hasAny()) {
            arg = args.getString();
        } else {
            arg = HuntKeyword.NEAREST.name().toLowerCase(Locale.US);
        }
        if (arg.equalsIgnoreCase("scan") || arg.equalsIgnoreCase("sence")
                || arg.equalsIgnoreCase("sense") || arg.equals("扫描")) {
            scanNearby();
            return;
        }
        if (arg.equalsIgnoreCase("all") && args.hasAny()) {
            arg = "all " + args.getString();
        }
        if (arg.equalsIgnoreCase(HuntKeyword.STOP.name())) {
            baritone.getCombatProcess().stop();
            return;
        }
        if (arg.equalsIgnoreCase(HuntKeyword.AUTODEFEND.name())) {
            if (args.hasAny()) {
                String mode = args.getString();
                AutoDefendMode parsed = parseMode(mode);
                if (parsed != null) {
                    baritone.getCombatProcess().autoDefendMode(parsed);
                } else {
                    logDirect("Usage: hunt autodefend [off|task|always]  ('on' = task)");
                }
            } else {
                logDirect("Auto-defend: " + baritone.getCombatProcess().getAutoDefendMode().name().toLowerCase(Locale.US)
                        + ". Use: hunt autodefend off | task | always");
            }
            return;
        }
        if (arg.equalsIgnoreCase(HuntKeyword.BOW.name())) {
            baritone.api.Settings settings = Baritone.settings();
            if (args.hasAny()) {
                String v = args.getString();
                if (v.equalsIgnoreCase("on") || v.equalsIgnoreCase("true")) {
                    settings.combatForceBow.value = true;
                    logDirect("Force-bow ON — will shoot at any range. Start a hunt to test.");
                } else if (v.equalsIgnoreCase("off") || v.equalsIgnoreCase("false")) {
                    settings.combatForceBow.value = false;
                    logDirect("Force-bow OFF.");
                } else {
                    logDirect("Usage: hunt bow [on|off]");
                }
            } else {
                logDirect("Force-bow: " + (settings.combatForceBow.value ? "on" : "off")
                        + ". Use: hunt bow on | off");
            }
            return;
        }
        baritone.getCombatProcess().hunt(arg);
    }

    /** 扫描周围 128 格内的实体种类，每种只列一次，点击即 #hunt all <种类> 攻击。 */
    private void scanNearby() {
        var player = baritone.getPlayerContext().player();
        if (player == null) {
            logDirect("没有玩家上下文");
            return;
        }
        final double R = 128.0;
        Map<EntityType<?>, Integer> counts = new HashMap<>();
        Map<EntityType<?>, Double> nearest = new HashMap<>();
        for (Entity e : baritone.getPlayerContext().entitiesStream().toList()) {
            if (!(e instanceof LivingEntity) || e == player || !e.isAlive() || e.isRemoved()) {
                continue;
            }
            double d2 = e.distanceToSqr(player);
            if (d2 > R * R) {
                continue;
            }
            EntityType<?> t = e.getType();
            counts.merge(t, 1, Integer::sum);
            nearest.merge(t, d2, Math::min);
        }
        if (counts.isEmpty()) {
            logDirect("附近 " + (int) R + " 格内没有实体");
            return;
        }
        List<EntityType<?>> list = new ArrayList<>(counts.keySet());
        list.sort(Comparator.<EntityType<?>>comparingInt(t -> -counts.get(t))
                .thenComparingDouble(t -> nearest.get(t)));
        logDirect("附近 " + (int) R + " 格内的实体种类（点击某行 = #hunt all <种类>）：");
        int shown = 0;
        for (EntityType<?> t : list) {
            if (shown++ >= 40) {
                break;
            }
            Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(t);
            String id = key == null ? t.toString() : key.toString();
            String label = "[" + counts.get(t) + "] " + id;
            MutableComponent c = Component.literal(label);
            c.setStyle(c.getStyle()
                    .withColor(ChatFormatting.AQUA)
                    .withClickEvent(new ClickEvent.RunCommand(FORCE_COMMAND_PREFIX + "hunt all " + id))
                    .withHoverEvent(new HoverEvent.ShowText(Component.literal("点击：#hunt all " + id))));
            logDirect(c);
        }
    }

    /** {@code on} maps to TASK for backward compatibility; {@code off}/{@code task}/{@code always} are direct. */
    private static AutoDefendMode parseMode(String s) {
        return switch (s.toLowerCase(Locale.US)) {
            case "off" -> AutoDefendMode.OFF;
            case "on", "task" -> AutoDefendMode.TASK;
            case "always" -> AutoDefendMode.ALWAYS;
            default -> null;
        };
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return new TabCompleteHelper()
                    .append(HuntKeyword.class)
                    .append("sence")
                    .append(BuiltInRegistries.ENTITY_TYPE.stream().map(Object::toString))
                    .filterPrefix(args.getString())
                    .sortAlphabetically()
                    .stream();
        }
        if (args.hasExactly(2) && args.peekString(0).equalsIgnoreCase(HuntKeyword.AUTODEFEND.name())) {
            return new TabCompleteHelper()
                    .append("off", "task", "always", "on")
                    .filterPrefix(args.peekString(1))
                    .stream();
        }
        if (args.hasExactly(2) && args.peekString(0).equalsIgnoreCase(HuntKeyword.ALL.name())) {
            return new TabCompleteHelper()
                    .append(BuiltInRegistries.ENTITY_TYPE.stream().map(Object::toString))
                    .filterPrefix(args.peekString(1))
                    .sortAlphabetically()
                    .stream();
        }
        if (args.hasExactly(2) && args.peekString(0).equalsIgnoreCase(HuntKeyword.BOW.name())) {
            return new TabCompleteHelper()
                    .append("on", "off")
                    .filterPrefix(args.peekString(1))
                    .stream();
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Hunt and fight nearby mobs";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "The hunt command tells Baritone to fight mobs.",
                "",
                "Usage:",
                "> hunt - Hunt the nearest hostile mob.",
                "> hunt nearest - Hunt the nearest hostile mob.",
                "> hunt all - Fight every hostile in range.",
                "> hunt <type> - Hunt a specific mob type (e.g. zombie, skeleton, creeper).",
                "> hunt stop - Stop hunting.",
                "> hunt autodefend [off|task|always] - Auto-defend mode.",
                "    off    - never self-defend (combat only via #hunt).",
                "    task   - self-defend only while another task is running (default-on behavior).",
                "    always - self-defend the moment a hostile is near, even when idle.",
                "> hunt bow [on|off] - Force bow usage at any range (for testing bow aim/draw).",
                "> hunt all <种类> - 攻击周围该种类所有生物（如 hunt all zombie / hunt all 僵尸）",
                "> hunt scan - 扫描周围128格实体种类（可点击直接 hunt all）"
        );
    }

    /** Keyword arguments. {@code @KeepName} so ProGuard preserves the constant names for tab-complete. */
    @KeepName
    private enum HuntKeyword {
        NEAREST,
        ALL,
        SCAN,
        STOP,
        AUTODEFEND,
        BOW
    }
}
