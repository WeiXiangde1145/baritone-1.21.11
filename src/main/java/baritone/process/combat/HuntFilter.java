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

import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Phantom;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Which mobs to hunt. Built from a hunt request (a type name, "nearest", or "all").
 * Validated against {@link BuiltInRegistries#ENTITY_TYPE} so a typo fails cleanly.
 */
public sealed interface HuntFilter {

    /** The predicate to match candidate entities (already alive + living). */
    Predicate<Entity> predicate();

    /** Human-readable description for chat. */
    String describe();

    // ------------------------------------------------------------ variants

    /** A specific entity type: "zombie", "minecraft:zombie", "僵尸", ... */
    record ByType(EntityType<?> type) implements HuntFilter {
        @Override public Predicate<Entity> predicate() {
            return e -> e.getType() == type && e instanceof LivingEntity;
        }
        @Override public String describe() {
            return BuiltInRegistries.ENTITY_TYPE.getKey(type).toString();
        }
    }

    /**
     * Nearest hostile within range. Same hostility definition as auto-defend ({@link CombatTags}).
     * <p>
     * 幻翼（Phantom）默认排除：它常在主世界高空盘旋，看得见但打不到，会把目标"锁到空气上"。
     * 想打它就显式 {@code #hunt phantom}。
     */
    record Nearest() implements HuntFilter {
        @Override public Predicate<Entity> predicate() {
            return e -> CombatTags.isHostile(e) && !(e instanceof Phantom);
        }
        @Override public String describe() { return "nearest hostile"; }
    }

    /** Every hostile in range (clear an area). Same hostility definition as auto-defend. */
    record All() implements HuntFilter {
        @Override public Predicate<Entity> predicate() {
            return e -> CombatTags.isHostile(e) && !(e instanceof Phantom);
        }
        @Override public String describe() { return "all hostiles"; }
    }

    /** 指定种类的所有实例（攻击周围该种类的所有生物，不限敌对，如 #hunt all zombie）。 */
    record AllOfType(EntityType<?> type) implements HuntFilter {
        @Override public Predicate<Entity> predicate() {
            return e -> e.getType() == type && e instanceof LivingEntity;
        }
        @Override public String describe() {
            return "all " + BuiltInRegistries.ENTITY_TYPE.getKey(type);
        }
    }

    // ------------------------------------------------------------ parsing

    /**
     * 常见中文名 → 注册名。方便不打英文的玩家直接 {@code #hunt 僵尸}。
     */
    Map<String, String> ZH_ALIASES = Map.ofEntries(
            Map.entry("僵尸", "zombie"),
            Map.entry("尸壳", "husk"),
            Map.entry("溺尸", "drowned"),
            Map.entry("骷髅", "skeleton"),
            Map.entry("凋灵骷髅", "wither_skeleton"),
            Map.entry("苦力怕", "creeper"),
            Map.entry("爬行者", "creeper"),
            Map.entry("蜘蛛", "spider"),
            Map.entry("洞穴蜘蛛", "cave_spider"),
            Map.entry("末影人", "enderman"),
            Map.entry("小黑", "enderman"),
            Map.entry("女巫", "witch"),
            Map.entry("史莱姆", "slime"),
            Map.entry("岩浆怪", "magma_cube"),
            Map.entry("烈焰人", "blaze"),
            Map.entry("恶魂", "ghast"),
            Map.entry("幻翼", "phantom"),
            Map.entry("掠夺者", "pillager"),
            Map.entry("卫道士", "vindicator"),
            Map.entry("唤魔者", "evoker"),
            Map.entry("潜影贝", "shulker"),
            Map.entry("蠹虫", "silverfish"),
            Map.entry("末影螨", "endermite"),
            Map.entry("猪灵", "piglin"),
            Map.entry("僵尸猪灵", "zombified_piglin"),
            Map.entry("猪灵蛮兵", "piglin_brute"),
            Map.entry("疣猪兽", "hoglin"),
            Map.entry("僵尸疣猪兽", "zoglin"),
            Map.entry("监守者", "warden"),
            Map.entry("凋灵", "wither"),
            Map.entry("末影龙", "ender_dragon"),
            Map.entry("牛", "cow"),
            Map.entry("猪", "pig"),
            Map.entry("羊", "sheep"),
            Map.entry("鸡", "chicken"),
            Map.entry("村民", "villager")
    );

    /**
     * Parse a hunt argument into a filter. Accepts:
     * <ul>
     *   <li>{@code nearest} / {@code all}</li>
     *   <li>注册名：{@code zombie}、{@code minecraft:zombie}</li>
     *   <li>中文名：{@code 僵尸}、{@code 苦力怕}</li>
     *   <li>前缀：{@code zomb} → zombie / zombified_piglin 等（取第一个匹配）</li>
     * </ul>
     * Returns empty on an unknown entity type.
     */
    static Optional<HuntFilter> parse(String arg) {
        String s = arg.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty() || s.equals("nearest")) return Optional.of(new Nearest());
        if (s.equals("all")) return Optional.of(new All());
        return resolveType(s).map(t -> (HuntFilter) new ByType(t));
    }

    /** #hunt all <种类>：解析种类并返回“该种类全部”的过滤器。 */
    static Optional<HuntFilter> parseAllOfType(String name) {
        return resolveType(name).map(t -> (HuntFilter) new AllOfType(t));
    }

    /** 把名字（注册名/中文别名/不完整名）解析成 EntityType。 */
    static Optional<EntityType<?>> resolveType(String name) {
        String s = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return Optional.empty();
        String alias = ZH_ALIASES.get(s);
        if (alias != null) {
            s = alias;
        }
        Identifier id = s.contains(":")
                ? Identifier.tryParse(s)
                : Identifier.fromNamespaceAndPath("minecraft", s);
        if (id == null) return Optional.empty();
        Optional<EntityType<?>> exact = BuiltInRegistries.ENTITY_TYPE.getOptional(
                ResourceKey.create(Registries.ENTITY_TYPE, id));
        if (exact.isPresent()) {
            return exact;
        }
        String path = id.getPath();
        return BuiltInRegistries.ENTITY_TYPE.stream()
                .filter(t -> {
                    Identifier key = BuiltInRegistries.ENTITY_TYPE.getKey(t);
                    return key != null
                            && key.getNamespace().equals(id.getNamespace())
                            && key.getPath().contains(path);
                })
                .findFirst();
    }
}
