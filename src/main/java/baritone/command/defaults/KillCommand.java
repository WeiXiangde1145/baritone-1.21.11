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
import baritone.api.command.datatypes.NearbyPlayer;
import baritone.api.command.exception.CommandException;
import baritone.api.command.exception.CommandInvalidStateException;
import baritone.api.command.helpers.TabCompleteHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public class KillCommand extends Command {

    public KillCommand(IBaritone baritone) {
        super(baritone, "kill");
    }

    @Override
    public void execute(String label, IArgConsumer args) throws CommandException {
        args.requireMax(2);

        Baritone b = (Baritone) baritone;
        LivingEntity target = null;

        if (args.hasAny()) {
            String sub = args.getString();
            switch (sub.toLowerCase()) {
                case "player" -> {
                    args.requireMax(1);
                    if (args.hasAny()) {
                        String name = args.getString();
                        target = findPlayerByName(name);
                    } else {
                        // kill nearest player
                        target = nearestPlayer();
                    }
                }
                case "reach" -> {
                    args.requireMax(0);
                    target = entityUnderCrosshair();
                }
                default -> throw new CommandInvalidStateException("Unknown kill target: " + sub);
            }
        } else {
            // no args: kill entity under crosshair by default
            target = entityUnderCrosshair();
        }

        if (target == null) {
            throw new CommandInvalidStateException("No target found");
        }

        b.getCombatBehavior().forceTarget(target);
        logDirect("Attacking " + target.getName().getString());
    }

    private LivingEntity findPlayerByName(String name) {
        for (Player p : ctx.world().players()) {
            if (p.getName().getString().equalsIgnoreCase(name)) {
                return p;
            }
        }
        return null;
    }

    private LivingEntity nearestPlayer() {
        LivingEntity best = null;
        double bestDist = Double.MAX_VALUE;
        for (Player p : ctx.world().players()) {
            if (p == ctx.player()) continue;
            double dist = p.distanceToSqr(ctx.player());
            if (dist < bestDist) {
                bestDist = dist;
                best = p;
            }
        }
        return best;
    }

    private LivingEntity entityUnderCrosshair() {
        HitResult hit = ctx.objectMouseOver();
        if (hit instanceof EntityHitResult ehr) {
            Entity e = ehr.getEntity();
            if (e instanceof LivingEntity living) {
                return living;
            }
        }
        return null;
    }

    @Override
    public Stream<String> tabComplete(String label, IArgConsumer args) throws CommandException {
        if (args.hasExactlyOne()) {
            return new TabCompleteHelper()
                    .append("player")
                    .append("reach")
                    .filterPrefix(args.getString())
                    .stream();
        }
        return Stream.empty();
    }

    @Override
    public String getShortDesc() {
        return "Attack a player or the entity under your crosshair";
    }

    @Override
    public List<String> getLongDesc() {
        return Arrays.asList(
                "The kill command makes Baritone attack a specific target.",
                "",
                "Usage:",
                "> kill reach - Attack the entity under your crosshair",
                "> kill player <name> - Attack a nearby player by name",
                "> kill player - Attack the nearest player"
        );
    }
}
