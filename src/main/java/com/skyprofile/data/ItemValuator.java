package com.skyprofile.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 把一个 SkyBlock 物品拆成所有附加组件并估价。
 *
 * 综合估值的规则移植自 SkyHelper-Networth（sky.shiiyu.moe 使用的同一套算法）：
 * https://github.com/Altpapier/SkyHelper-Networth — MIT License, Copyright (c) 2022 Altpapier
 */
public final class ItemValuator {

    // ================================================================ 常量（来自 SkyHelper-Networth）

    /** APPLICATION_WORTH：附加物应用到物品后的折算系数 */
    static final class W {
        static final double ENRICHMENT = 0.5, FARMING_FOR_DUMMIES = 0.5, OVERCLOCKER = 0.9, POWER_SCROLL = 0.5,
                WOOD_SINGULARITY = 0.5, ART_OF_WAR = 0.6, FUMING = 0.6, GEM_SLOTS = 0.6, RUNES = 0.6,
                TUNED_TRANSMISSION = 0.7, POCKET_SACK = 0.7, ESSENCE = 0.75, SILEX = 0.75, ART_OF_PEACE = 0.8,
                DIVAN_COATING = 0.8, ENCHANT_UPGRADES = 0.8, JALAPENO = 0.8, MANA_DISINTEGRATOR = 0.8,
                RECOMB = 0.8, THUNDER = 0.8, ENCHANTMENTS = 0.85, BOOSTER = 0.8, DYE = 0.9, GEM_CHAMBERS = 0.9,
                ONE = 1.0, PET_CANDY = 0.65, SOULBOUND_SKIN = 0.8;
    }

    private static final Map<String, Double> ENCHANTMENTS_WORTH = Map.of(
            "COUNTER_STRIKE", 0.2, "BIG_BRAIN", 0.35, "ULTIMATE_INFERNO", 0.35,
            "OVERLOAD", 0.35, "ULTIMATE_SOUL_EATER", 0.35, "ULTIMATE_FATAL_TEMPO", 0.65);

    private static final Map<String, Set<String>> BLOCKED_ENCHANTMENTS = Map.of(
            "BONE_BOOMERANG", Set.of("OVERLOAD", "POWER", "ULTIMATE_SOUL_EATER"),
            "DEATH_BOW", Set.of("OVERLOAD", "POWER", "ULTIMATE_SOUL_EATER"),
            "GARDENING_AXE", Set.of("REPLENISH"), "GARDENING_HOE", Set.of("REPLENISH"),
            "ADVANCED_GARDENING_AXE", Set.of("REPLENISH"), "ADVANCED_GARDENING_HOE", Set.of("REPLENISH"));

    private static final Map<String, Integer> IGNORED_ENCHANTMENTS = Map.of("SCAVENGER", 5);

    /** 靠使用/经验自动升级的附魔：按 1 级书计价 */
    private static final Set<String> STACKING_ENCHANTMENTS = Set.of(
            "EXPERTISE", "COMPACT", "ABSORB", "CULTIVATING", "CHAMPION", "HECATOMB", "TOXOPHILITE");

    private static final Set<String> IGNORE_SILEX = Set.of("PROMISING_SPADE", "PROMISING_AXE");

    private record Upgrade(String item, int tier) {}

    /** 附魔升级道具：附魔等级 >= tier 时额外计入该道具 */
    private static final Map<String, List<Upgrade>> ENCHANTMENT_UPGRADES = new HashMap<>();
    static {
        ENCHANTMENT_UPGRADES.put("SCAVENGER", List.of(new Upgrade("GOLDEN_BOUNTY", 6)));
        ENCHANTMENT_UPGRADES.put("PESTERMINATOR", List.of(new Upgrade("PESTHUNTING_GUIDE", 6)));
        ENCHANTMENT_UPGRADES.put("LUCK_OF_THE_SEA", List.of(new Upgrade("GOLD_BOTTLE_CAP", 7)));
        ENCHANTMENT_UPGRADES.put("PISCARY", List.of(new Upgrade("TROUBLED_BUBBLE", 7)));
        ENCHANTMENT_UPGRADES.put("FRAIL", List.of(new Upgrade("SEVERED_PINCER", 7)));
        ENCHANTMENT_UPGRADES.put("SPIKED_HOOK", List.of(new Upgrade("OCTOPUS_TENDRIL", 7)));
        ENCHANTMENT_UPGRADES.put("CHARM", List.of(new Upgrade("CHAIN_END_TIMES", 6)));
        ENCHANTMENT_UPGRADES.put("SMITE", List.of(new Upgrade("SEVERED_HAND", 7)));
        ENCHANTMENT_UPGRADES.put("ENDER_SLAYER", List.of(new Upgrade("ENDSTONE_IDOL", 7)));
        ENCHANTMENT_UPGRADES.put("BANE_OF_ARTHROPODS", List.of(new Upgrade("ENSNARED_SNAIL", 7)));
        ENCHANTMENT_UPGRADES.put("VENOMOUS", List.of(new Upgrade("FATEFUL_STINGER", 7)));
        ENCHANTMENT_UPGRADES.put("THORNS", List.of(new Upgrade("PRICKLY_CREEPER", 4)));
        ENCHANTMENT_UPGRADES.put("SCUBA", List.of(new Upgrade("VIBRANT_CORAL", 6)));
        ENCHANTMENT_UPGRADES.put("FOREST_PLEDGE", List.of(new Upgrade("WATER_HYACINTH", 6)));
        ENCHANTMENT_UPGRADES.put("KARMA", List.of(new Upgrade("FORESTS_FAVOR", 6)));
        ENCHANTMENT_UPGRADES.put("STEALTH", List.of(new Upgrade("DISTANT_ECHO", 6)));
        for (String crop : new String[]{"WHEAT", "CARROT", "POTATO", "PUMPKIN", "MELON", "MUSHROOMS", "COCOA",
                "CACTI", "CANE", "WARTS", "SUNFLOWER", "MOONFLOWER", "ROSE"}) {
            ENCHANTMENT_UPGRADES.put("TURBO_" + crop,
                    List.of(new Upgrade("TURBO_GOURD", 6), new Upgrade("ENCHANTED_TURBO_GOURD", 7)));
        }
    }

    private static final String[] MASTER_STARS =
            {"FIRST_MASTER_STAR", "SECOND_MASTER_STAR", "THIRD_MASTER_STAR", "FOURTH_MASTER_STAR", "FIFTH_MASTER_STAR"};
    private static final Set<String> ALLOWED_RECOMB_CATEGORIES =
            Set.of("ACCESSORY", "NECKLACE", "GLOVES", "BRACELET", "BELT", "CLOAK", "VACUUM");
    private static final Set<String> ALLOWED_RECOMB_IDS = Set.of(
            "DIVAN_HELMET", "DIVAN_CHESTPLATE", "DIVAN_LEGGINGS", "DIVAN_BOOTS",
            "FERMENTO_HELMET", "FERMENTO_CHESTPLATE", "FERMENTO_LEGGINGS", "FERMENTO_BOOTS",
            "SHADOW_ASSASSIN_CLOAK", "STARRED_SHADOW_ASSASSIN_CLOAK");
    private static final String[] ENRICHMENTS = {
            "TALISMAN_ENRICHMENT_CRITICAL_CHANCE", "TALISMAN_ENRICHMENT_CRITICAL_DAMAGE", "TALISMAN_ENRICHMENT_DEFENSE",
            "TALISMAN_ENRICHMENT_HEALTH", "TALISMAN_ENRICHMENT_INTELLIGENCE", "TALISMAN_ENRICHMENT_MAGIC_FIND",
            "TALISMAN_ENRICHMENT_WALK_SPEED", "TALISMAN_ENRICHMENT_STRENGTH", "TALISMAN_ENRICHMENT_ATTACK_SPEED",
            "TALISMAN_ENRICHMENT_FEROCITY", "TALISMAN_ENRICHMENT_SEA_CREATURE_CHANCE"};
    private static final Set<String> GEMSTONE_SLOTS = Set.of("COMBAT", "OFFENSIVE", "DEFENSIVE", "MINING", "UNIVERSAL", "CHISEL");
    private static final Pattern DIVAN = Pattern.compile("^DIVAN_(HELMET|CHESTPLATE|LEGGINGS|BOOTS|PENDANT)$");
    private static final Pattern KUUDRA = Pattern.compile(
            "^((HOT|FIERY|BURNING|INFERNAL)_)?(AURORA|CRIMSON|TERROR|HOLLOW|FERVOR)_(HELMET|CHESTPLATE|LEGGINGS|BOOTS)$");
    private static final String[] PET_TIERS =
            {"COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC", "DIVINE", "SPECIAL", "VERY_SPECIAL", "ULTIMATE"};
    private static final Set<String> SOULBOUND_PETS = Set.of("GRANDMA_WOLF", "KUUDRA", "BINGO");
    private static final Set<String> BLOCKED_CANDY_PETS =
            Set.of("ENDER_DRAGON", "GOLDEN_DRAGON", "SCATHA", "JADE_DRAGON", "ROSE_DRAGON");
    private static final Set<String> LVL200_PETS = Set.of("GOLDEN_DRAGON", "JADE_DRAGON", "ROSE_DRAGON");
    private static final Pattern PET_LEVEL = Pattern.compile("\\[Lvl (\\d+)]");
    private static final String[] ROMAN = {"0", "I", "II", "III", "IV", "V", "VI", "VII", "VIII", "IX", "X"};

    // ================================================================ 数据结构

    public static final class Component {
        public final String category;
        public final String label;
        public final String tag;
        public final double count;
        /** 折算系数；0 表示只在"分解"里显示，不计入综合估值 */
        public final double weight;
        private final Price unit;

        Component(String category, String label, String tag, double count, double weight, Price unit) {
            this.category = category;
            this.label = label;
            this.tag = tag;
            this.count = count;
            this.weight = weight;
            this.unit = unit;
        }

        public Price unitPrice() { return unit; }

        /** 原价小计（拆下来按市价卖的总和） */
        public double total() { return unit.known() ? unit.value() * count : 0; }

        /** 计入综合估值的部分 */
        public double weightedTotal() { return total() * weight; }

        public double weight() { return weight; }
    }

    public static final class Result {
        public String id;
        /** 用于查询自身 BZ / Cofl 市场价的 tag */
        public String marketTag;
        /** NEU 风格 key（宠物、符文） */
        public String neuKey;
        /** 综合估值里本体价使用的 key（可能是 _SKINNED_ / _SHINY / RUNE_X_N / LVL_100_...） */
        public String baseKey;
        public double basePrice = -1;
        /** 宠物糖果等对本体价的扣减（负数） */
        public double baseAdjust = 0;
        public final List<Component> components = new ArrayList<>();

        public double breakdownTotal() {
            double s = 0;
            for (Component c : components) s += c.total();
            return s;
        }

        public double weightedTotal() {
            double s = 0;
            for (Component c : components) s += c.weightedTotal();
            return s;
        }

        /** 综合估值 = 本体价 + Σ 附加物 × 折算；本体价未知时只算附加物 */
        public double networth() {
            return Math.max(0, Math.max(0, basePrice) + baseAdjust) + weightedTotal();
        }

        public int unknownCount() {
            int n = 0;
            for (Component c : components) if (!c.unitPrice().known()) n++;
            return n;
        }
    }

    private ItemValuator() {}

    public static CompoundTag extra(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) return null;
        CompoundTag tag = data.copyTag();
        if (!tag.contains("id") && tag.contains("ExtraAttributes")) tag = tag.getCompoundOrEmpty("ExtraAttributes");
        return tag.contains("id") ? tag : null;
    }

    // ================================================================ 入口

    public static Result evaluate(ItemStack stack) {
        CompoundTag ex = extra(stack);
        if (ex == null) return null;
        Result r = new Result();
        r.id = ex.getStringOr("id", "");
        r.marketTag = r.id;
        Ctx c = new Ctx(r, ex);

        if (r.id.equals("PET") && ex.contains("petInfo")) {
            pet(c, stack.getHoverName().getString());
        } else {
            baseItem(c);
            if (r.id.equals("ENCHANTED_BOOK")) enchantedBook(c);
            else enchantments(c);
            simpleUpgrades(c);
            runes(c);
            potatoBooks(c);
            recombobulator(c);
            gemstones(c);
            reforge(c);
            stars(c);
            scrollsAndParts(c);
            cosmetics(c);
            extrasNotInNetworth(c);
        }
        r.components.sort((a, b) -> Double.compare(b.total(), a.total()));
        return r;
    }

    /** 估值上下文 */
    private static final class Ctx {
        final Result r;
        final CompoundTag ex;
        final PriceData.ItemInfo info;
        final Map<String, Component> agg = new LinkedHashMap<>();

        Ctx(Result r, CompoundTag ex) {
            this.r = r;
            this.ex = ex;
            this.info = PriceData.item(r.id);
        }

        String category() { return info != null && info.category() != null ? info.category() : ""; }

        void add(String cat, String label, String tag, double count, double weight) {
            add(cat, label, tag, count, weight, PriceData.networthPrice(tag));
        }

        void add(String cat, String label, String tag, double count, double weight, Price unit) {
            String key = cat + "|" + tag;
            Component old = agg.get(key);
            Component c = old == null ? new Component(cat, label, tag, count, weight, unit)
                    : new Component(cat, old.label, tag, old.count + count, weight, unit);
            agg.put(key, c);
            r.components.removeIf(x -> x == old);
            r.components.add(c);
        }
    }

    // ================================================================ 本体价

    private static void baseItem(Ctx c) {
        Result r = c.r;
        String id = r.id;
        String key = id;
        String skin = c.ex.getStringOr("skin", "");
        if (!skin.isEmpty() && PriceData.sh(id + "_SKINNED_" + skin) > PriceData.sh(id)) key = id + "_SKINNED_" + skin;

        CompoundTag runes = c.ex.getCompoundOrEmpty("runes");
        if ((id.equals("RUNE") || id.equals("UNIQUE_RUNE")) && !runes.isEmpty()) {
            String type = runes.keySet().iterator().next();
            int tier = runes.getIntOr(type, 0);
            key = ("RUNE_" + type + "_" + tier).toUpperCase(Locale.ROOT);
            r.marketTag = "RUNE_" + type.toUpperCase(Locale.ROOT);
            r.neuKey = type.toUpperCase(Locale.ROOT) + "_RUNE;" + tier;
        }
        if (id.equals("NEW_YEAR_CAKE") && c.ex.contains("new_years_cake")) key = "NEW_YEAR_CAKE_" + c.ex.getIntOr("new_years_cake", 0);
        String color = c.ex.getStringOr("party_hat_color", "");
        if (!color.isEmpty() && Set.of("PARTY_HAT_CRAB", "PARTY_HAT_CRAB_ANIMATED", "BALLOON_HAT_2024", "BALLOON_HAT_2025").contains(id)) {
            key = id + "_" + color.toUpperCase(Locale.ROOT);
        }
        if (c.ex.getIntOr("is_shiny", 0) > 0 && PriceData.sh(id + "_SHINY") > 0) key = id + "_SHINY";
        if (id.startsWith("STARRED_") && PriceData.sh(id) <= 0 && PriceData.sh(id.substring(8)) > 0) key = id.substring(8);

        r.baseKey = key;
        double p = PriceData.sh(key);
        if (p <= 0) {
            Price fallback = PriceData.price(key);
            if (fallback.known()) p = fallback.value();
        }
        r.basePrice = p;

        // Midas：中标价达到上限时用对应的满价版本
        int bid = c.ex.getIntOr("winning_bid", 0) + c.ex.getIntOr("additional_coins", 0);
        String midas = switch (id) {
            case "MIDAS_SWORD" -> bid >= 50_000_000 ? "MIDAS_SWORD_50M" : null;
            case "STARRED_MIDAS_SWORD" -> bid >= 250_000_000 ? "STARRED_MIDAS_SWORD_250M" : null;
            case "MIDAS_STAFF" -> bid >= 100_000_000 ? "MIDAS_STAFF_100M" : null;
            case "STARRED_MIDAS_STAFF" -> bid >= 500_000_000 ? "STARRED_MIDAS_STAFF_500M" : null;
            default -> null;
        };
        if (midas != null && PriceData.sh(midas) > 0) { r.baseKey = midas; r.basePrice = PriceData.sh(midas); }

        // Crown of Avarice：按已收集金币在两档价格间插值
        long collected = (long) c.ex.getDoubleOr("collected_coins", 0);
        if (collected > 0) {
            double coins = Math.min(collected, 1e9);
            double p0 = Math.max(0, PriceData.sh("CROWN_OF_AVARICE")), p1 = Math.max(0, PriceData.sh("CROWN_OF_AVARICE_1B"));
            r.basePrice = p0 + (p1 - p0) * coins / 1e9;
        }

        // Shen's Auction：成交价 × 0.85 若高于本体价则替代
        if (c.ex.contains("price") && c.ex.contains("auction") && c.ex.contains("bid")) {
            double paid = c.ex.getDoubleOr("price", 0) * 0.85;
            if (paid > r.basePrice) r.basePrice = paid;
        }

        // Pickonimbus 耐久折价
        if (id.equals("PICKONIMBUS") && c.ex.contains("pickonimbus_durability")) {
            int dur = c.ex.getIntOr("pickonimbus_durability", 2000);
            if (dur < 2000) r.baseAdjust += r.basePrice * (dur / 2000.0 - 1);
        }
    }

    // ================================================================ 附魔

    private static void enchantedBook(Ctx c) {
        CompoundTag ench = c.ex.getCompoundOrEmpty("enchantments");
        Set<String> names = ench.keySet();
        double sum = 0;
        for (String n : names) {
            int lvl = ench.getIntOr(n, 0);
            String tag = "ENCHANTMENT_" + n.toUpperCase(Locale.ROOT) + "_" + lvl;
            Price p = PriceData.networthPrice(tag);
            double w = names.size() == 1 ? 1.0 : W.ENCHANTMENTS;
            c.add("附魔", PriceData.prettify(n) + " " + roman(lvl), tag, 1, 0, p); // 书本身就是本体，不重复计入
            if (p.known()) sum += p.value() * w;
        }
        if (names.size() == 1) {
            String n = names.iterator().next();
            c.r.marketTag = "ENCHANTMENT_" + n.toUpperCase(Locale.ROOT) + "_" + ench.getIntOr(n, 0);
        }
        if (sum > 0) c.r.basePrice = sum;
    }

    private static void enchantments(Ctx c) {
        CompoundTag ench = c.ex.getCompoundOrEmpty("enchantments");
        Set<String> blocked = BLOCKED_ENCHANTMENTS.getOrDefault(c.r.id, Set.of());
        Set<String> seenUpgrades = new java.util.HashSet<>();
        for (String raw : ench.keySet()) {
            String name = raw.toUpperCase(Locale.ROOT);
            int value = ench.getIntOr(raw, 0);
            if (value <= 0 || blocked.contains(name)) continue;
            Integer ignored = IGNORED_ENCHANTMENTS.get(name);
            if (ignored != null && ignored == value) continue;

            String label = PriceData.prettify(raw.replace("ultimate_", "")) + " " + roman(value);
            int priced = STACKING_ENCHANTMENTS.contains(name) ? 1 : value;

            // Silex：Efficiency 6+ 的超出部分按 SIL_EX 计
            if (name.equals("EFFICIENCY") && value >= 6 && !IGNORE_SILEX.contains(c.r.id)) {
                int silex = value - (c.r.id.equals("STONK_PICKAXE") ? 6 : 5);
                if (silex > 0) c.add("强化", "Silex", "SIL_EX", silex, W.SILEX);
            }

            String tag = "ENCHANTMENT_" + name + "_" + priced;
            c.add("附魔", label, tag, 1, ENCHANTMENTS_WORTH.getOrDefault(name, W.ENCHANTMENTS));

            for (Upgrade up : ENCHANTMENT_UPGRADES.getOrDefault(name, List.of())) {
                if (value >= up.tier() && seenUpgrades.add(up.item())) {
                    c.add("附魔", PriceData.displayName(up.item()), up.item(), 1, W.ENCHANT_UPGRADES);
                }
            }
        }
    }

    // ================================================================ 各类附加物

    private static void simpleUpgrades(Ctx c) {
        CompoundTag ex = c.ex;
        count(c, "sack_pss", "POCKET_SACK_IN_A_SACK", W.POCKET_SACK);
        count(c, "wood_singularity_count", "WOOD_SINGULARITY", W.WOOD_SINGULARITY);
        count(c, "jalapeno_count", "JALAPENO_BOOK", W.JALAPENO);
        count(c, "tuned_transmission", "TRANSMISSION_TUNER", W.TUNED_TRANSMISSION);
        count(c, "mana_disintegrator_count", "MANA_DISINTEGRATOR", W.MANA_DISINTEGRATOR);
        count(c, "art_of_war_count", "THE_ART_OF_WAR", W.ART_OF_WAR);
        count(c, "farming_for_dummies_count", "FARMING_FOR_DUMMIES", W.FARMING_FOR_DUMMIES);
        count(c, "polarvoid", "POLARVOID_BOOK", W.ONE);
        count(c, "levelable_overclocks", "OVERCLOCKER_3000", W.OVERCLOCKER);
        if (ex.getIntOr("artOfPeaceApplied", ex.getIntOr("art_of_peace_applied", 0)) > 0) {
            c.add("强化", PriceData.displayName("THE_ART_OF_PEACE"), "THE_ART_OF_PEACE", 1, W.ART_OF_PEACE);
        }
        if (ex.getIntOr("divan_powder_coating", 0) > 0) {
            c.add("强化", PriceData.displayName("DIVAN_POWDER_COATING"), "DIVAN_POWDER_COATING", 1, W.DIVAN_COATING);
        }
        if (c.r.id.equals("PULSE_RING")) {
            int upgrades = (int) Math.floor(Math.min(ex.getIntOr("thunder_charge", 0), 5_000_000) / 50_000.0);
            if (upgrades > 0) c.add("强化", "Thunder in a Bottle", "THUNDER_IN_A_BOTTLE", upgrades, W.THUNDER);
        }
        if (ex.getByteOr("ethermerge", (byte) 0) > 0 || ex.getIntOr("ethermerge", 0) > 0) {
            c.add("强化", PriceData.displayName("ETHERWARP_CONDUIT"), "ETHERWARP_CONDUIT", 1, W.ONE);
        }
        // 饰品强化：取所有强化里最便宜的价格（SkyHelper 口径）
        String enrich = ex.getStringOr("talisman_enrichment", "");
        if (!enrich.isEmpty()) {
            double min = Double.MAX_VALUE;
            for (String e : ENRICHMENTS) {
                double p = PriceData.sh(e);
                if (p > 0) min = Math.min(min, p);
            }
            String t = "TALISMAN_ENRICHMENT_" + enrich.toUpperCase(Locale.ROOT);
            Price unit = min < Double.MAX_VALUE ? new Price(min, Price.Source.AH) : PriceData.networthPrice(t);
            c.add("强化", PriceData.displayName(t), t, 1, W.ENRICHMENT, unit);
        }
        // Booster
        CompoundTag tiers = ex.getCompoundOrEmpty("booster_tiers");
        for (String b : tiers.keySet()) {
            String base = b.toUpperCase(Locale.ROOT) + "_BOOSTER";
            String first = PriceData.sh(base) > 0 ? base : base + "_COMMON";
            c.add("强化", PriceData.displayName(first), first, 1, W.BOOSTER);
            int tier = tiers.getIntOr(b, 0);
            for (int t = 1; t < tier && t < PET_TIERS.length; t++) {
                String id = base + "_" + PET_TIERS[t];
                c.add("强化", PriceData.displayName(id), id, 1, W.BOOSTER);
            }
        }
        // 新年蛋糕袋
        ListTag years = ex.getListOrEmpty("new_year_cake_bag_years");
        for (int i = 0; i < years.size(); i++) {
            String y = years.get(i).asString().orElse("");
            if (!y.isEmpty()) c.add("强化", "New Year Cake " + y, "NEW_YEAR_CAKE_" + y, 1, W.ONE);
        }
    }

    private static void count(Ctx c, String key, String item, double weight) {
        int n = c.ex.getIntOr(key, 0);
        if (n > 0) c.add("强化", PriceData.displayName(item), item, n, weight);
    }

    private static void runes(Ctx c) {
        if (c.r.id.startsWith("RUNE") || c.r.id.equals("UNIQUE_RUNE")) return;
        CompoundTag runes = c.ex.getCompoundOrEmpty("runes");
        for (String type : runes.keySet()) {
            int tier = runes.getIntOr(type, 0);
            String key = ("RUNE_" + type + "_" + tier).toUpperCase(Locale.ROOT);
            Price p = PriceData.networthPrice(key);
            if (!p.known()) {
                double a = PriceData.ah(type.toUpperCase(Locale.ROOT) + "_RUNE;" + tier);
                if (a > 0) p = new Price(a, Price.Source.AH);
            }
            c.add("符文", PriceData.prettify(type) + " Rune " + roman(tier), key, 1, W.RUNES, p);
        }
    }

    private static void potatoBooks(Ctx c) {
        int n = c.ex.getIntOr("hot_potato_count", 0);
        if (n <= 0) return;
        c.add("强化", "Hot Potato Book", "HOT_POTATO_BOOK", Math.min(n, 10), W.ONE);
        if (n > 10) c.add("强化", "Fuming Potato Book", "FUMING_POTATO_BOOK", n - 10, W.FUMING);
    }

    private static void recombobulator(Ctx c) {
        if (c.ex.getIntOr("rarity_upgrades", 0) <= 0 || c.ex.contains("item_tier")) return;
        boolean allowed = !c.ex.getCompoundOrEmpty("enchantments").isEmpty()
                || ALLOWED_RECOMB_CATEGORIES.contains(c.category())
                || ALLOWED_RECOMB_IDS.contains(c.r.id);
        double w = c.r.id.equals("BONE_BOOMERANG") ? W.RECOMB * 0.5 : W.RECOMB;
        // SkyHelper 不计入的情况：仍在分解里显示，但折算为 0
        c.add("强化", "Recombobulator 3000", "RECOMBOBULATOR_3000", 1, allowed ? w : 0);
    }

    private static void gemstones(Ctx c) {
        CompoundTag gems = c.ex.getCompoundOrEmpty("gems");
        if (gems.isEmpty()) return;
        ListTag unlockedList = gems.getListOrEmpty("unlocked_slots");
        Set<String> unlocked = new java.util.HashSet<>();
        for (int i = 0; i < unlockedList.size(); i++) unlocked.add(unlockedList.get(i).asString().orElse(""));

        for (String key : gems.keySet()) {
            if (key.equals("unlocked_slots") || key.endsWith("_gem")) continue;
            Tag v = gems.get(key);
            String quality = v instanceof CompoundTag ct ? ct.getStringOr("quality", "") : v == null ? "" : v.asString().orElse("");
            if (quality.isEmpty()) continue;
            int us = key.lastIndexOf('_');
            String slotType = us > 0 ? key.substring(0, us) : key;
            String type = GEMSTONE_SLOTS.contains(slotType) ? gems.getStringOr(key + "_gem", "") : slotType;
            if (type.isEmpty()) continue;
            String tag = (quality + "_" + type + "_GEM").toUpperCase(Locale.ROOT);
            c.add("宝石", PriceData.prettify(quality) + " " + PriceData.prettify(type), tag, 1, W.ONE);
        }

        // 开槽费：只有 Divan 与 Kuudra 套装计入
        double w = DIVAN.matcher(c.r.id).matches() ? W.GEM_CHAMBERS : KUUDRA.matcher(c.r.id).matches() ? W.GEM_SLOTS : 0;
        if (w == 0 || c.info == null || c.info.gemstoneSlots() == null) return;
        Map<String, Integer> counter = new HashMap<>();
        for (JsonElement el : c.info.gemstoneSlots()) {
            JsonObject slot = el.getAsJsonObject();
            String st = slot.get("slot_type").getAsString();
            int n = counter.merge(st, 1, Integer::sum) - 1;
            if (!slot.has("costs") || !unlocked.contains(st + "_" + n)) continue;
            for (JsonElement ce : slot.getAsJsonArray("costs")) {
                JsonObject cost = ce.getAsJsonObject();
                String t = cost.has("type") ? cost.get("type").getAsString() : "";
                if (t.equals("COINS")) {
                    c.add("宝石槽", com.skyprofile.L.t("开槽金币", "Slot Unlock Coins"), "COINS", cost.get("coins").getAsDouble(), w, new Price(1, Price.Source.BZ));
                } else if (t.equals("ITEM")) {
                    String item = cost.get("item_id").getAsString().toUpperCase(Locale.ROOT);
                    c.add("宝石槽", PriceData.displayName(item), item, cost.get("amount").getAsInt(), w);
                }
            }
        }
    }

    private static void reforge(Ctx c) {
        String modifier = c.ex.getStringOr("modifier", "");
        if (modifier.isEmpty() || c.category().equals("ACCESSORY")) return;
        String stone = PriceData.reforgeStone(modifier);
        if (stone != null) c.add("重铸", PriceData.displayName(stone) + " (" + PriceData.prettify(modifier) + ")", stone, 1, W.ONE);
    }

    private static void stars(Ctx c) {
        int level = Math.max(c.ex.getIntOr("dungeon_item_level", 0), c.ex.getIntOr("upgrade_level", 0));
        if (level <= 0 || c.info == null || c.info.upgradeCosts() == null || c.info.upgradeCosts().isEmpty()) return;
        JsonArray costs = c.info.upgradeCosts();
        for (int i = 0; i < Math.min(level, costs.size()); i++) {
            JsonElement step = costs.get(i);
            JsonArray arr = step.isJsonArray() ? step.getAsJsonArray() : new JsonArray();
            if (!step.isJsonArray()) arr.add(step);
            for (JsonElement ce : arr) {
                JsonObject cost = ce.getAsJsonObject();
                if (cost.has("essence_type")) {
                    String et = cost.get("essence_type").getAsString().toUpperCase(Locale.ROOT);
                    c.add("升星", PriceData.prettify(et) + " Essence", "ESSENCE_" + et, cost.get("amount").getAsInt(), W.ESSENCE);
                } else if (cost.has("item_id")) {
                    String item = cost.get("item_id").getAsString();
                    c.add("升星", PriceData.displayName(item), item, cost.has("amount") ? cost.get("amount").getAsInt() : 1, W.ONE);
                }
            }
        }
        if (level > 5 && costs.size() <= 5) {
            for (int i = 0; i < Math.min(level - 5, 5); i++) {
                c.add("升星", PriceData.displayName(MASTER_STARS[i]), MASTER_STARS[i], 1, W.ONE);
            }
        }
    }

    private static void scrollsAndParts(Ctx c) {
        String power = c.ex.getStringOr("power_ability_scroll", "");
        if (!power.isEmpty()) c.add("卷轴", PriceData.displayName(power), power, 1, W.POWER_SCROLL);

        ListTag scrolls = c.ex.getListOrEmpty("ability_scroll");
        for (int i = 0; i < scrolls.size(); i++) {
            String s = scrolls.get(i).asString().orElse("").toUpperCase(Locale.ROOT);
            if (!s.isEmpty()) c.add("卷轴", PriceData.displayName(s), s, 1, W.ONE);
        }
        for (String k : new String[]{"drill_part_upgrade_module", "drill_part_fuel_tank", "drill_part_engine"}) {
            String part = c.ex.getStringOr(k, "");
            if (!part.isEmpty()) {
                String t = part.toUpperCase(Locale.ROOT);
                c.add("部件", PriceData.displayName(t), t, 1, W.ONE);
            }
        }
        for (String k : new String[]{"line", "hook", "sinker"}) {
            String part = c.ex.getCompoundOrEmpty(k).getStringOr("part", "");
            if (!part.isEmpty()) {
                String t = part.toUpperCase(Locale.ROOT);
                c.add("部件", PriceData.displayName(t), t, 1, W.ONE);
            }
        }
    }

    private static void cosmetics(Ctx c) {
        String dye = c.ex.getStringOr("dye_item", "");
        if (!dye.isEmpty()) c.add("染料", PriceData.displayName(dye.toUpperCase(Locale.ROOT)), dye.toUpperCase(Locale.ROOT), 1, W.DYE);

        // 皮肤：非灵魂绑定时已包含在本体价（_SKINNED_）里；灵魂绑定的皮肤 ×0.8 单独计
        String skin = c.ex.getStringOr("skin", "");
        if (!skin.isEmpty() && !c.r.id.contains(skin)) {
            boolean soulbound = c.ex.contains("donated_museum");
            boolean inBase = c.r.baseKey != null && c.r.baseKey.contains("_SKINNED_");
            c.add("皮肤", PriceData.displayName(skin), skin, 1, soulbound && !inBase ? W.SOULBOUND_SKIN : 0);
        }
    }

    /** SkyHelper 不计入、但属于可分解物品的东西：只在"分解"里显示 */
    private static void extrasNotInNetworth(Ctx c) {
        if (c.ex.contains("stats_book")) c.add("强化", PriceData.displayName("BOOK_OF_STATS"), "BOOK_OF_STATS", 1, 0);
        int wet = c.ex.getIntOr("wet_book_count", 0);
        if (wet > 0) c.add("强化", PriceData.displayName("WET_BOOK"), "WET_BOOK", wet, 0);
    }

    // ================================================================ 宠物

    private static void pet(Ctx c, String hoverName) {
        Result r = c.r;
        JsonObject pi;
        try {
            pi = JsonParser.parseString(c.ex.getStringOr("petInfo", "")).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        String type = str(pi, "type"), tier = str(pi, "tier"), skin = str(pi, "skin"), held = str(pi, "heldItem");
        r.marketTag = "PET_" + type;
        for (int i = 0; i < PET_TIERS.length; i++) if (PET_TIERS[i].equals(tier)) r.neuKey = type + ";" + i;

        // 等级：从物品名 "[Lvl 87] ..." 读取（SkyHelper 用经验插值，这里按等级线性近似）
        int level = 1;
        Matcher m = PET_LEVEL.matcher(hoverName);
        if (m.find()) level = Integer.parseInt(m.group(1));
        int maxLevel = LVL200_PETS.contains(type) ? 200 : 100;

        String suffix = tier + "_" + type;
        double l1 = petPrice("LVL_1_" + suffix, skin), l100 = petPrice("LVL_100_" + suffix, skin), l200 = petPrice("LVL_200_" + suffix, skin);
        double base;
        if (level >= 200 && l200 > 0) base = l200;
        else if (level > 100 && l100 > 0 && l200 > 0) base = l100 + (l200 - l100) * (level - 100) / 100.0;
        else if (level >= 100 && l100 > 0) base = l100;
        else if (l1 > 0 && l100 > 0) base = l1 + (l100 - l1) * (level - 1) / 99.0;
        else base = Math.max(l1, l100);
        r.baseKey = (level >= 100 ? "LVL_100_" : "LVL_1_") + suffix;
        if (base <= 0) {
            double a = PriceData.ah(r.neuKey);
            if (a > 0) base = a;
        }
        r.basePrice = base > 0 ? base : -1;

        if (!held.isEmpty()) c.add("宠物", PriceData.displayName(held), held, 1, W.ONE);
        if (!skin.isEmpty()) {
            boolean soulbound = SOULBOUND_PETS.contains(type);
            c.add("皮肤", PriceData.displayName("PET_SKIN_" + skin), "PET_SKIN_" + skin, 1, soulbound ? W.SOULBOUND_SKIN : 0);
        }
        // 宠物糖果：未满级时扣减本体价
        int candy = pi.has("candyUsed") ? pi.get("candyUsed").getAsInt() : 0;
        if (candy > 0 && !BLOCKED_CANDY_PETS.contains(type) && level < maxLevel && base > 0) {
            r.baseAdjust -= Math.min(base * (1 - W.PET_CANDY), level >= 100 ? 5_000_000 : 2_500_000);
        }
    }

    private static double petPrice(String key, String skin) {
        double p = PriceData.sh(key);
        if (!skin.isEmpty()) p = Math.max(p, PriceData.sh(key + "_SKINNED_" + skin));
        return p;
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : "";
    }

    private static String roman(int n) {
        return n >= 0 && n < ROMAN.length ? ROMAN[n] : String.valueOf(n);
    }
}
