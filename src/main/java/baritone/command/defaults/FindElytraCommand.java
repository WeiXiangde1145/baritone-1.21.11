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
import baritone.api.pathing.goals.Goal;
import baritone.api.pathing.goals.GoalXZ;
import net.minecraft.core.BlockPos;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

/**
 * #findelytra &lt;direction&gt; [distance]
 * Cruises in a direction with elytra while scanning loaded chunks for purpur blocks
 * (End City / End Ship). Stops and notifies when one is found.
 */
public class FindElytraCommand extends Command {

    public FindElytraCommand(IBaritone baritone) {
        super(baritone, "findelytra");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        args.requireMax(2);
        Baritone b = (Baritone) baritone;

        if (args.hasAny() && args.peekString().equalsIgnoreCase("stop")) {
            args.getString();
            b.getFindElytraBehavior().stopSearch();
            baritone.getPathingBehavior().cancelEverything();
            logDirect("Stopped searching for End Cities.");
            return;
        }

        if (!args.hasAny()) {
            throw new CommandInvalidStateException("Usage: findelytra <north|south|east|west> [distance] | findelytra stop");
        }

        if (!baritone.getElytraProcess().isLoaded()) {
            throw new CommandInvalidStateException("Elytra is not supported on this system");
        }

        String dir = args.getString().toLowerCase();
        int distance = 10000;
        if (args.hasAny()) {
            try {
                distance = Integer.parseInt(args.getString());
            } catch (NumberFormatException ex) {
                throw new CommandInvalidStateException("Distance must be a number");
            }
        }

        int dx = 0;
        int dz = 0;
        switch (dir) {
            case "north" -> dz = -distance;
            case "south" -> dz = distance;
            case "east" -> dx = distance;
            case "west" -> dx = -distance;
            default -> throw new CommandInvalidStateException("Unknown direction: " + dir + " (use north/south/east/west)");
        }

        BlockPos feet = ctx.playerFeet();
        Goal goal = new GoalXZ(feet.getX() + dx, feet.getZ() + dz);
        try {
            baritone.getElytraProcess().pathTo(goal);
        } catch (IllegalArgumentException ex) {
            throw new CommandInvalidStateException(ex.getMessage());
        }

        b.getFindElytraBehavior().startSearch();
        logDirect("Flying " + dir + " for " + distance + " blocks, scanning for purpur (End Cities)...");
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return new TabCompleteHelper()
                    .append("north", "south", "east", "west", "stop")
                    .filterPrefix(args.getString())
                    .stream();
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Fly in a direction and look for End Cities / Ships";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "Cruises in a direction using elytra while scanning loaded chunks for purpur blocks.",
                "When purpur is found it stops searching, notifies you, and flies to the spot.",
                "",
                "Usage:",
                "> findelytra <north|south|east|west> [distance] - Fly that way (default 10000 blocks)",
                "> findelytra stop - Stop searching"
        );
    }
}
