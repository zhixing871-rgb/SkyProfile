package com.skyprofile.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.skyprofile.L;
import com.skyprofile.SkyProfileClient;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 一个存档解析后的全部内容（后台线程生成，之后只读） */
public final class Profile {
    /** 一组格子（cols 列） */
    public record Section(String title, List<ItemStack> items, int cols) {}

    /** "背包"里的一页 */
    public record Page(String name, List<Section> sections) {}

    public record Valued(ItemStack stack, String name, double value, long count) {}

    /** 身价里的一类 */
    public static final class Category {
        public final String name;
        public double total;
        public final List<Valued> items = new ArrayList<>();

        Category(String name) { this.name = name; }
    }

    /** cap = 0 表示没有上限 */
    public record Skill(String name, double level, int cap, double xp, boolean cosmetic) {}

    public record Slayer(String name, int level, double xp, int[] kills) {}

    /** 时间单位毫秒，0 = 没有记录 */
    public record Floor(String name, int runs, long fastestSPlus, long fastest) {}

    public record Pet(ItemStack stack, int level, String tier, double value, boolean active) {}

    private static final Set<String> LVL200 = Set.of("GOLDEN_DRAGON", "JADE_DRAGON", "ROSE_DRAGON");
    private static final List<String> TIERS = List.of("COMMON", "UNCOMMON", "RARE", "EPIC", "LEGENDARY", "MYTHIC");

    // ---- 结果
    public boolean inventoryApi, bankApi, skillApi;
    public double purse, bank, personalBank, netWorth, tradable;
    public double sbLevel, skillAverage, cataLevel, hotm, hotf;
    public int magicalPower, fairySouls;
    public String selectedPower = "", selectedClass = "";
    public long secrets;
    /** 头、胸、腿、脚 */
    public List<ItemStack> armor = List.of();
    public List<ItemStack> equipment = List.of();
    public final List<Page> pages = new ArrayList<>();
    public final List<Category> categories = new ArrayList<>();
    public final List<Skill> skills = new ArrayList<>();
    public final List<Skill> classes = new ArrayList<>();
    public final List<Slayer> slayers = new ArrayList<>();
    public final List<Floor> floors = new ArrayList<>(), masterFloors = new ArrayList<>();
    public final List<Pet> pets = new ArrayList<>();
    public final List<Valued> sacks = new ArrayList<>();
    private final Map<ItemStack, Double> values = new IdentityHashMap<>();

    private final HolderLookup.Provider reg;

    private Profile(HolderLookup.Provider reg) { this.reg = reg; }

    /** 这一格的估价，不知道返回 0 */
    public double value(ItemStack s) { return values.getOrDefault(s, 0.0); }

    static Profile parse(JsonObject profile, String uuid, JsonObject museum, HolderLookup.Provider reg) {
        Profile p = new Profile(reg);
        JsonObject m = obj(obj(profile, "members"), uuid);
        p.coins(profile, m);
        p.items(m, museum);
        p.stats(m);
        p.categories.sort((a, b) -> Double.compare(b.total, a.total));
        double coins = p.purse + p.bank + p.personalBank;
        p.netWorth = coins;
        p.tradable += coins;
        for (Category c : p.categories) {
            c.items.sort((a, b) -> Double.compare(b.value, a.value));
            p.netWorth += c.total;
        }
        return p;
    }

    private void coins(JsonObject profile, JsonObject m) {
        purse = num(obj(m, "currencies"), "coin_purse");
        JsonObject banking = obj(profile, "banking");
        bankApi = banking.has("balance");
        bank = num(banking, "balance");
        personalBank = num(obj(m, "profile"), "bank_account");
    }

    // ---------------------------------------------------------------- 物品

    private void items(JsonObject m, JsonObject museum) {
        JsonObject inv = obj(m, "inventory"), bags = obj(inv, "bag_contents"), shared = obj(m, "shared_inventory");
        inventoryApi = inv.has("inv_contents");

        armor = new ArrayList<>(decode(inv, "inv_armor"));
        Collections.reverse(armor); // API 里是脚、腿、胸、头
        equipment = decode(inv, "equipment_contents");
        List<ItemStack> main = decode(inv, "inv_contents");
        // API 前 9 格是快捷栏，显示时放到最下面
        List<ItemStack> shown = new ArrayList<>(main);
        if (main.size() > 9) {
            shown = new ArrayList<>(main.subList(9, main.size()));
            shown.addAll(main.subList(0, 9));
        }
        String invName = L.t("物品栏", "Inventory"), armorName = L.t("盔甲", "Armor"), equipName = L.t("装备", "Equipment");
        add(armorName, armor);
        add(equipName, equipment);
        add(invName, main);
        page(invName, List.of(new Section(invName, shown, 9), new Section(armorName, armor, 4), new Section(equipName, equipment, 4)));

        List<ItemStack> ender = decode(inv, "ender_chest_contents");
        add(L.t("末影箱", "Ender Chest"), ender);
        List<Section> es = new ArrayList<>();
        for (int i = 0; i < ender.size(); i += 45) {
            es.add(new Section(L.t("第 " + (i / 45 + 1) + " 页", "Page " + (i / 45 + 1)), ender.subList(i, Math.min(ender.size(), i + 45)), 9));
        }
        page(L.t("末影箱", "Ender Chest"), es);

        List<Section> bp = new ArrayList<>();
        List<ItemStack> storage = new ArrayList<>();
        JsonObject backpacks = obj(inv, "backpack_contents");
        for (String k : numericKeys(backpacks)) {
            List<ItemStack> l = decode(backpacks, k);
            storage.addAll(l);
            bp.add(new Section(L.t("背包 ", "Backpack ") + (Integer.parseInt(k) + 1), l, 9));
        }
        JsonObject icons = obj(inv, "backpack_icons");
        for (String k : numericKeys(icons)) storage.addAll(decode(icons, k));
        add(L.t("仓库背包", "Storage"), storage);
        page(L.t("仓库背包", "Storage"), bp);

        wardrobe(m, inv, equipName);
        simple(L.t("饰品", "Accessories"), decode(bags, "talisman_bag"));
        simple(L.t("保险箱", "Vault"), decode(inv, "personal_vault_contents"));

        List<Section> other = new ArrayList<>();
        List<ItemStack> otherItems = new ArrayList<>();
        bag(other, otherItems, L.t("箭袋", "Quiver"), decode(bags, "quiver"));
        bag(other, otherItems, L.t("钓鱼袋", "Fishing Bag"), decode(bags, "fishing_bag"));
        bag(other, otherItems, L.t("药水袋", "Potion Bag"), decode(bags, "potion_bag"));
        bag(other, otherItems, L.t("袋子本身", "Sack Bag"), decode(bags, "sacks_bag"));
        bag(other, otherItems, L.t("糖果", "Candy"), decode(shared, "candy_inventory_contents"));
        bag(other, otherItems, L.t("狂欢节面具", "Carnival Masks"), decode(shared, "carnival_mask_inventory_contents"));
        bag(other, otherItems, L.t("农具箱", "Farming Toolkit"), toolkit(obj(obj(m, "garden_player_data"), "farming_toolkit")));
        bag(other, otherItems, L.t("猎具箱", "Hunting Toolkit"), toolkit(obj(obj(m, "foraging"), "hunting_toolkit")));
        add(L.t("其它", "Other"), otherItems);
        page(L.t("其它", "Other"), other);

        List<ItemStack> mus = new ArrayList<>();
        JsonObject mi = obj(museum, "items");
        for (String k : mi.keySet()) {
            JsonObject e = obj(mi, k);
            // 借出来的已经在背包里算过
            if (!bool(e, "borrowing")) mus.addAll(decode(e, "items"));
        }
        if (museum.get("special") instanceof JsonArray a) {
            for (JsonElement e : a) if (e.isJsonObject()) mus.addAll(decode(e.getAsJsonObject(), "items"));
        }
        mus.removeIf(ItemStack::isEmpty);
        simple(L.t("博物馆", "Museum"), mus);

        pets(m);
        sacks(m, inv);
    }

    /** 新版衣柜按套存在 loadout 里；没有时看旧的 wardrobe_contents */
    private void wardrobe(JsonObject m, JsonObject inv, String equipName) {
        List<ItemStack> ward = new ArrayList<>();
        List<Section> ws = new ArrayList<>();
        JsonObject sets = obj(obj(m, "loadout"), "armor");
        for (String k : numericKeys(sets)) {
            List<ItemStack> l = new ArrayList<>();
            for (String part : new String[]{"HELMET", "CHESTPLATE", "LEGGINGS", "BOOTS"}) l.add(first(decode(obj(sets, k), part)));
            if (blank(l)) continue;
            ward.addAll(l);
            ws.add(new Section(L.t("第 " + k + " 套", "Set " + k), l, 4));
        }
        if (ws.isEmpty()) {
            ward = decode(inv, "wardrobe_contents");
            if (!blank(ward)) ws.add(new Section(L.t("衣柜", "Wardrobe"), ward, 9));
        }
        add(L.t("衣柜", "Wardrobe"), ward);

        List<ItemStack> eq = new ArrayList<>();
        JsonObject esets = obj(obj(m, "loadout"), "equipment");
        for (String k : numericKeys(esets)) {
            List<ItemStack> l = new ArrayList<>();
            for (int i = 1; i <= 4; i++) l.add(first(decode(obj(esets, k), "EQUIPMENT_SLOT_" + i)));
            if (blank(l)) continue;
            eq.addAll(l);
            ws.add(new Section(equipName + " " + k, l, 4));
        }
        add(equipName, eq);
        page(L.t("衣柜", "Wardrobe"), ws);
    }

    private void simple(String name, List<ItemStack> l) {
        add(name, l);
        if (!blank(l)) page(name, List.of(new Section(name, l, 9)));
    }

    private static void bag(List<Section> s, List<ItemStack> all, String name, List<ItemStack> l) {
        if (blank(l)) return;
        all.addAll(l);
        s.add(new Section(name, l, 9));
    }

    private void page(String name, List<Section> s) {
        List<Section> keep = new ArrayList<>(s);
        keep.removeIf(x -> x.items.isEmpty());
        if (!keep.isEmpty()) pages.add(new Page(name, keep));
    }

    private Category category(String name) {
        for (Category c : categories) if (c.name.equals(name)) return c;
        Category c = new Category(name);
        categories.add(c);
        return c;
    }

    private void add(String cat, List<ItemStack> items) {
        for (ItemStack s : items) {
            if (s.isEmpty()) continue;
            double v = 0;
            try {
                ItemValuator.Result r = ItemValuator.evaluate(s);
                if (r != null) v = r.networth() * s.getCount();
            } catch (Exception e) {
                SkyProfileClient.LOGGER.warn("估价失败：{}", s.getHoverName().getString(), e);
            }
            if (v <= 0) continue;
            values.put(s, v);
            if (!soulbound(s)) tradable += v;
            Category c = category(cat);
            c.total += v;
            c.items.add(new Valued(s, s.getHoverName().getString(), v, s.getCount()));
        }
    }

    private static boolean soulbound(ItemStack s) {
        var lore = s.get(DataComponents.LORE);
        if (lore == null) return false;
        for (Component l : lore.lines()) if (l.getString().contains("Soulbound")) return true;
        return false;
    }

    private void pets(JsonObject m) {
        if (!(obj(m, "pets_data").get("pets") instanceof JsonArray list)) return;
        for (JsonElement el : list) {
            JsonObject o = el.getAsJsonObject();
            String type = str(o, "type"), tier = str(o, "tier"), held = str(o, "heldItem"), skin = str(o, "skin");
            int ti = TIERS.indexOf(tier);
            // Tier Boost 让宠物按高一级的稀有度显示和升级
            String shownTier = held.equals("PET_ITEM_TIER_BOOST") && ti >= 0 && ti < 5 ? TIERS.get(ti + 1) : tier;
            int lvl = Levels.pet(num(o, "exp"), type.equals("BINGO") ? "COMMON" : shownTier, LVL200.contains(type) ? 200 : 100);

            ItemStack s = ItemDecoder.petIcon(type, Math.max(0, TIERS.indexOf(shownTier)), skin);
            ItemDecoder.name(s, "§7[Lvl " + lvl + "] " + ItemDecoder.rarityColor(shownTier) + PriceData.prettify(type) + (skin.isEmpty() ? "" : " §d✦"));
            CompoundTag ex = new CompoundTag();
            ex.putString("id", "PET");
            ex.putString("petInfo", o.toString());
            s.set(DataComponents.CUSTOM_DATA, CustomData.of(ex));
            boolean active = bool(o, "active");
            List<String> lore = new ArrayList<>();
            lore.add(ItemDecoder.rarityColor(shownTier) + "§l" + shownTier);
            lore.add("§7" + L.t("经验：", "XP: ") + "§f" + String.format(Locale.ROOT, "%,.0f", num(o, "exp")));
            if (!held.isEmpty()) lore.add("§7" + L.t("携带：", "Held item: ") + "§f" + PriceData.displayName(held));
            if (!skin.isEmpty()) lore.add("§7" + L.t("皮肤：", "Skin: ") + "§d" + PriceData.displayName("PET_SKIN_" + skin));
            if (num(o, "candyUsed") > 0) lore.add("§7" + L.t("糖果：", "Candy used: ") + "§f" + (int) num(o, "candyUsed") + "/10");
            if (active) lore.add("§a" + L.t("正在使用", "Active"));
            ItemDecoder.lore(s, lore);

            add(L.t("宠物", "Pets"), List.of(s));
            pets.add(new Pet(s, lvl, shownTier, value(s), active));
        }
        pets.sort((a, b) -> a.active != b.active ? (a.active ? -1 : 1) : Double.compare(b.value, a.value));
    }

    private void sacks(JsonObject m, JsonObject inv) {
        Map<String, Double> amounts = new LinkedHashMap<>();
        JsonObject sc = inv.has("sacks_counts") ? obj(inv, "sacks_counts") : obj(m, "sacks_counts");
        for (String k : sc.keySet()) amounts.put(k, num(sc, k));
        JsonObject ess = obj(obj(m, "currencies"), "essence");
        for (String k : ess.keySet()) amounts.put("ESSENCE_" + k.toUpperCase(Locale.ROOT), num(obj(ess, k), "current"));
        for (Map.Entry<String, Double> e : amounts.entrySet()) {
            long n = Math.round(e.getValue());
            if (n <= 0) continue;
            boolean essence = e.getKey().startsWith("ESSENCE_");
            Price p = PriceData.networthPrice(e.getKey());
            double v = p.known() ? p.value() * n : 0;
            ItemStack s = ItemDecoder.fromId(e.getKey(), reg);
            values.put(s, v);
            Valued val = new Valued(s, s.getHoverName().getString(), v, n);
            sacks.add(val);
            if (v <= 0) continue;
            Category c = category(essence ? L.t("精华", "Essence") : L.t("袋子", "Sacks"));
            c.total += v;
            c.items.add(val);
            tradable += v;
        }
        sacks.sort((a, b) -> Double.compare(b.value, a.value));
    }

    /** 工具箱每格存的是单个物品的 ExtraAttributes，不是一整个容器 */
    private List<ItemStack> toolkit(JsonObject kit) {
        List<ItemStack> out = new ArrayList<>();
        if (!bool(kit, "IS_UNLOCKED")) return out;
        JsonObject use = obj(kit, "IN_USE");
        for (String cat : kit.keySet()) {
            if (cat.equals("IS_UNLOCKED") || cat.equals("IN_USE")) continue;
            Map<String, JsonElement> slots = new LinkedHashMap<>();
            if (kit.get(cat) instanceof JsonArray a) for (int i = 0; i < a.size(); i++) slots.put(String.valueOf(i), a.get(i));
            else if (kit.get(cat) instanceof JsonObject o) o.entrySet().forEach(e -> slots.put(e.getKey(), e.getValue()));
            for (Map.Entry<String, JsonElement> e : slots.entrySet()) {
                // 正拿在外面用的已经在背包里算过
                if (!e.getValue().isJsonObject() || bool(obj(use, cat), e.getKey())) continue;
                String data = str(e.getValue().getAsJsonObject(), "data");
                if (data.isEmpty()) continue;
                try {
                    CompoundTag ex = ItemDecoder.nbt(data);
                    String id = ex.getStringOr("id", "");
                    if (id.isEmpty()) continue;
                    ItemStack s = ItemDecoder.fromId(id, reg);
                    s.set(DataComponents.CUSTOM_DATA, CustomData.of(ex));
                    out.add(s);
                } catch (Exception ex) {
                    SkyProfileClient.LOGGER.warn("工具箱物品解析失败", ex);
                }
            }
        }
        return out;
    }

    private List<ItemStack> decode(JsonObject o, String key) {
        return ItemDecoder.decode(str(obj(o, key), "data"), reg);
    }

    private static ItemStack first(List<ItemStack> l) { return l.isEmpty() ? ItemStack.EMPTY : l.get(0); }

    private static boolean blank(List<ItemStack> l) { return l.stream().allMatch(ItemStack::isEmpty); }

    // ---------------------------------------------------------------- 等级

    private void stats(JsonObject m) {
        sbLevel = num(obj(m, "leveling"), "experience") / 100;
        JsonObject acc = obj(m, "accessory_bag_storage");
        magicalPower = (int) num(acc, "highest_magical_power");
        selectedPower = str(acc, "selected_power").isEmpty() ? "" : PriceData.prettify(str(acc, "selected_power"));
        fairySouls = (int) num(obj(m, "fairy_soul"), "total_collected");

        JsonObject xp = obj(obj(m, "player_data"), "experience");
        skillApi = !xp.keySet().isEmpty();
        int farmCap = 50 + (int) num(obj(obj(m, "jacobs_contest"), "perks"), "farming_level_cap");
        int tameCap = 50 + (obj(obj(m, "pets_data"), "pet_care").get("pet_types_sacrificed") instanceof JsonArray a ? Math.min(10, a.size()) : 0);
        Object[][] defs = {
                {"FARMING", "农业", farmCap}, {"MINING", "采矿", 60}, {"COMBAT", "战斗", 60}, {"FORAGING", "伐木", 57},
                {"FISHING", "钓鱼", 50}, {"ENCHANTING", "附魔", 60}, {"ALCHEMY", "炼药", 50}, {"TAMING", "驯宠", tameCap},
                {"CARPENTRY", "木工", 50}, {"HUNTING", "狩猎", 50}, {"RUNECRAFTING", "符文", 25}, {"SOCIAL", "社交", 25}};
        double sum = 0;
        int n = 0;
        for (Object[] d : defs) {
            String id = (String) d[0];
            boolean cosmetic = id.equals("RUNECRAFTING") || id.equals("SOCIAL");
            double x = num(xp, "SKILL_" + id);
            int cap = (int) d[2];
            double lvl = Levels.of(x, id.equals("SOCIAL") ? Levels.SOCIAL : cosmetic ? Levels.RUNE : Levels.SKILL, cap);
            skills.add(new Skill(L.t((String) d[1], PriceData.prettify(id)), lvl, cap, x, cosmetic));
            if (!cosmetic) {
                sum += Math.floor(lvl);
                n++;
            }
        }
        skillAverage = sum / n;

        JsonObject tree = obj(obj(m, "skill_tree"), "experience");
        hotm = Levels.of(tree.has("mining") ? num(tree, "mining") : num(obj(m, "mining_core"), "experience"), Levels.HOTM, 10);
        hotf = Levels.of(num(tree, "foraging"), Levels.HOTF, 7);

        JsonObject dg = obj(m, "dungeons"), types = obj(dg, "dungeon_types");
        JsonObject cata = obj(types, "catacombs"), master = obj(types, "master_catacombs");
        cataLevel = Levels.dungeon(num(cata, "experience"));
        secrets = (long) num(dg, "secrets");
        selectedClass = str(dg, "selected_dungeon_class").isEmpty() ? "" : PriceData.prettify(str(dg, "selected_dungeon_class"));
        for (String c : new String[]{"healer", "mage", "berserk", "archer", "tank"}) {
            double x = num(obj(obj(dg, "player_classes"), c), "experience");
            classes.add(new Skill(PriceData.prettify(c), Levels.dungeon(x), 0, x, false));
        }
        for (int i = 0; i <= 7; i++) {
            floors.add(floor(i == 0 ? "E" : "F" + i, cata, i));
            if (i > 0) masterFloors.add(floor("M" + i, master, i));
        }

        JsonObject bosses = obj(obj(m, "slayer"), "slayer_bosses");
        String[][] sl = {{"zombie", "僵尸", "Zombie"}, {"spider", "蜘蛛", "Spider"}, {"wolf", "狼", "Wolf"},
                {"enderman", "末影人", "Enderman"}, {"blaze", "烈焰人", "Blaze"}, {"vampire", "吸血鬼", "Vampire"}};
        for (String[] s : sl) {
            JsonObject b = obj(bosses, s[0]);
            int[] kills = new int[5];
            for (int i = 0; i < 5; i++) kills[i] = (int) num(b, "boss_kills_tier_" + i);
            slayers.add(new Slayer(L.t(s[1], s[2]), Levels.slayer(s[0], num(b, "xp")), num(b, "xp"), kills));
        }
    }

    private static Floor floor(String name, JsonObject d, int i) {
        String k = String.valueOf(i);
        return new Floor(name, (int) num(obj(d, "tier_completions"), k), (long) num(obj(d, "fastest_time_s_plus"), k),
                (long) num(obj(d, "fastest_time"), k));
    }

    // ---------------------------------------------------------------- JSON 工具（缺字段当作空）

    static JsonObject obj(JsonObject o, String k) {
        return o.get(k) instanceof JsonObject r ? r : new JsonObject();
    }

    static double num(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsJsonPrimitive().isNumber() ? e.getAsDouble() : 0;
    }

    static String str(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    static boolean bool(JsonObject o, String k) {
        JsonElement e = o.get(k);
        return e != null && e.isJsonPrimitive() && e.getAsBoolean();
    }

    private static List<String> numericKeys(JsonObject o) {
        List<String> l = new ArrayList<>();
        for (String k : o.keySet()) if (k.matches("[0-9]{1,4}")) l.add(k);
        l.sort(Comparator.comparingInt(Integer::parseInt));
        return l;
    }
}
