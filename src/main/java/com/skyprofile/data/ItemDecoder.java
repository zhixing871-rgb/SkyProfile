package com.skyprofile.data;

import com.google.common.collect.ImmutableMultimap;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.authlib.GameProfile;
import com.mojang.authlib.properties.Property;
import com.mojang.authlib.properties.PropertyMap;
import com.mojang.serialization.Dynamic;
import com.skyprofile.SkyProfileClient;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.NbtAccounter;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.util.datafix.fixes.References;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.DyedItemColor;
import net.minecraft.world.item.component.ItemLore;
import net.minecraft.world.item.component.ResolvableProfile;
import net.minecraft.world.item.component.TooltipDisplay;

import java.io.ByteArrayInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** 把 Hypixel API 里的物品（1.8 格式 NBT）变成现在版本能显示的 ItemStack */
public final class ItemDecoder {
    private static final int LEGACY_VERSION = 99;
    private static final int SKULL = 397;
    /** (数字 ID, 附加值) → 现在的物品；转换一次很慢，所以缓存 */
    private static final Map<Long, ItemStack> TEMPLATES = new ConcurrentHashMap<>();
    private static final Map<String, String> PET_HEADS = new HashMap<>();
    private static final Map<String, Integer> LEGACY_IDS = new HashMap<>();
    private static final TooltipDisplay HIDDEN = hidden();

    static {
        readJson("pet_heads").entrySet().forEach(e -> PET_HEADS.put(e.getKey(), e.getValue().getAsString()));
        readJson("legacy_ids").entrySet().forEach(e -> LEGACY_IDS.put(e.getKey(), e.getValue().getAsInt()));
    }

    /** 原版升级规则不认识的 1.8 数字 ID（这些物品是数字 ID 停用后才有转换规则的） */
    private static final Map<Integer, String> MISSING_IDS = missingIds();

    private static Map<Integer, String> missingIds() {
        Map<Integer, String> m = new HashMap<>();
        String[] from165 = {"slime", "barrier", "iron_trapdoor", "prismarine", "sea_lantern"};
        for (int i = 0; i < from165.length; i++) m.put(165 + i, from165[i]);
        String[] from179 = {"red_sandstone", "red_sandstone_stairs", "stone_slab2", "stone_slab2", "spruce_fence_gate", "birch_fence_gate",
                "jungle_fence_gate", "dark_oak_fence_gate", "acacia_fence_gate", "spruce_fence", "birch_fence", "jungle_fence",
                "dark_oak_fence", "acacia_fence"};
        for (int i = 0; i < from179.length; i++) m.put(179 + i, from179[i]);
        String[] from409 = {"prismarine_shard", "prismarine_crystals", "rabbit", "cooked_rabbit", "rabbit_stew", "rabbit_foot", "rabbit_hide",
                "armor_stand"};
        for (int i = 0; i < from409.length; i++) m.put(409 + i, from409[i]);
        String[] from423 = {"mutton", "cooked_mutton", "banner", "end_crystal", "spruce_door", "birch_door", "jungle_door", "acacia_door", "dark_oak_door"};
        for (int i = 0; i < from423.length; i++) m.put(423 + i, from423[i]);
        return m;
    }

    private ItemDecoder() {}

    private static JsonObject readJson(String name) {
        try (var in = ItemDecoder.class.getResourceAsStream("/assets/skyprofile/" + name + ".json")) {
            return JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            SkyProfileClient.LOGGER.warn("读取 {} 失败", name, e);
            return new JsonObject();
        }
    }

    private static TooltipDisplay hidden() {
        LinkedHashSet<DataComponentType<?>> s = new LinkedHashSet<>(List.of(DataComponents.ATTRIBUTE_MODIFIERS,
                DataComponents.DYED_COLOR, DataComponents.ENCHANTMENTS, DataComponents.UNBREAKABLE,
                DataComponents.POTION_CONTENTS, DataComponents.PROFILE, DataComponents.TRIM));
        return new TooltipDisplay(false, s);
    }

    static CompoundTag nbt(String base64) throws java.io.IOException {
        byte[] raw = Base64.getMimeDecoder().decode(base64);
        return NbtIo.readCompressed(new ByteArrayInputStream(raw), NbtAccounter.unlimitedHeap());
    }

    /** 一整个容器；空格子是 ItemStack.EMPTY */
    public static List<ItemStack> decode(String base64, HolderLookup.Provider reg) {
        List<ItemStack> out = new ArrayList<>();
        if (base64 == null || base64.isEmpty()) return out;
        try {
            ListTag list = nbt(base64).getListOrEmpty("i");
            for (Tag t : list) {
                ItemStack s = ItemStack.EMPTY;
                try {
                    if (t instanceof CompoundTag c && !c.isEmpty()) s = item(c, reg);
                } catch (Exception e) {
                    SkyProfileClient.LOGGER.warn("物品解析失败", e);
                }
                out.add(s);
            }
        } catch (Exception e) {
            SkyProfileClient.LOGGER.warn("容器解析失败", e);
        }
        return out;
    }

    private static ItemStack item(CompoundTag c, HolderLookup.Provider reg) {
        int id = c.getIntOr("id", 0);
        if (id == 0) return ItemStack.EMPTY;
        ItemStack s = template(id, c.getIntOr("Damage", 0), reg);
        s.setCount(Math.max(1, c.getIntOr("Count", 1)));
        CompoundTag tag = c.getCompoundOrEmpty("tag");
        CompoundTag display = tag.getCompoundOrEmpty("display");

        String name = display.getStringOr("Name", "");
        if (!name.isEmpty()) name(s, name);
        ListTag lore = display.getListOrEmpty("Lore");
        if (!lore.isEmpty()) {
            List<String> lines = new ArrayList<>();
            for (Tag l : lore) lines.add(l.asString().orElse(""));
            lore(s, lines);
        }
        if (display.contains("color")) s.set(DataComponents.DYED_COLOR, new DyedItemColor(display.getIntOr("color", 0)));
        if (tag.contains("ench")) s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        if (id == SKULL) {
            ListTag tex = tag.getCompoundOrEmpty("SkullOwner").getCompoundOrEmpty("Properties").getListOrEmpty("textures");
            if (!tex.isEmpty()) skull(s, tex.getCompoundOrEmpty(0).getStringOr("Value", ""));
        }
        CompoundTag ex = tag.getCompoundOrEmpty("ExtraAttributes");
        if (!ex.isEmpty()) s.set(DataComponents.CUSTOM_DATA, CustomData.of(ex));
        CompoundTag comps = c.getCompoundOrEmpty("components");
        model(s, comps.getStringOr("minecraft:item_model", tag.getStringOr("ItemModel", "")));
        s.set(DataComponents.TOOLTIP_DISPLAY, HIDDEN);
        return s;
    }

    /** 用原版的存档升级规则把 1.8 数字 ID 换成现在的物品 */
    private static ItemStack template(int id, int damage, HolderLookup.Provider reg) {
        return TEMPLATES.computeIfAbsent(((long) id << 32) | (damage & 0xFFFFFFFFL), k -> {
            CompoundTag t = new CompoundTag();
            if (MISSING_IDS.containsKey(id)) t.putString("id", "minecraft:" + MISSING_IDS.get(id));
            else t.putInt("id", id);
            t.putShort("Damage", (short) damage);
            t.putByte("Count", (byte) 1);
            Dynamic<Tag> fixed = DataFixers.getDataFixer().update(References.ITEM_STACK, new Dynamic<>(NbtOps.INSTANCE, t),
                    LEGACY_VERSION, SharedConstants.getCurrentVersion().dataVersion().version());
            return ItemStack.CODEC.parse(reg.createSerializationContext(NbtOps.INSTANCE), fixed.getValue())
                    .resultOrPartial(e -> SkyProfileClient.LOGGER.warn("未知物品 {}:{}（{}）", id, damage, e))
                    .orElseGet(() -> new ItemStack(Items.BARRIER));
        }).copy();
    }

    /** 资源包里没有这个模型（例如关了服务器材质包）就用原版图标，避免紫黑方块 */
    private static void model(ItemStack s, String model) {
        Identifier id = model.isEmpty() ? null : Identifier.tryParse(model);
        if (id == null) return;
        var mm = Minecraft.getInstance().getModelManager();
        if (mm.getItemModel(id) != mm.getItemModel(Identifier.fromNamespaceAndPath("skyprofile", "missing"))) {
            s.set(DataComponents.ITEM_MODEL, id);
        }
    }

    static void name(ItemStack s, String name) {
        s.set(DataComponents.CUSTOM_NAME, text(name));
    }

    static void lore(ItemStack s, List<String> lines) {
        List<Component> l = new ArrayList<>();
        for (String x : lines) l.add(text(x));
        s.set(DataComponents.LORE, new ItemLore(l.size() > ItemLore.MAX_LINES ? l.subList(0, ItemLore.MAX_LINES) : l));
    }

    private static Component text(String s) {
        return Component.literal(s).withStyle(st -> st.withItalic(false));
    }

    private static void skull(ItemStack s, String value) {
        if (value.isEmpty()) return;
        GameProfile p = new GameProfile(UUID.nameUUIDFromBytes(value.getBytes(StandardCharsets.UTF_8)), "",
                new PropertyMap(ImmutableMultimap.of("textures", new Property("textures", value))));
        s.set(DataComponents.PROFILE, ResolvableProfile.createResolved(p));
    }

    // ---------------------------------------------------------------- 只有 ID 的物品（袋子、精华、宠物、工具包）

    private static final Map<String, String> ESSENCE_ICON = Map.of("WITHER", "WITHER_SKELETON_SKULL", "SPIDER", "SPIDER_EYE",
            "UNDEAD", "ROTTEN_FLESH", "DRAGON", "DRAGON_BREATH", "GOLD", "GOLD_INGOT", "DIAMOND", "DIAMOND", "ICE", "ICE", "CRIMSON", "NETHER_WART");

    public static ItemStack fromId(String id, HolderLookup.Provider reg) {
        PriceData.ItemInfo info = PriceData.item(id);
        ItemStack s;
        if (info == null) {
            s = new ItemStack(id.startsWith("ESSENCE_") ? essence(id.substring(8)) : id.startsWith("RUNE_") ? Items.MAGMA_CREAM
                    : id.endsWith("_GEM") ? Items.EMERALD : Items.PAPER);
        } else {
            s = template(LEGACY_IDS.getOrDefault(info.material(), 339), info.durability(), reg);
            if (!info.skin().isEmpty()) skull(s, info.skin());
            if (info.glowing()) s.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
            model(s, info.model());
        }
        name(s, rarityColor(info == null ? "COMMON" : info.tier()) + PriceData.displayName(id));
        s.set(DataComponents.TOOLTIP_DISPLAY, HIDDEN);
        return s;
    }

    private static net.minecraft.world.item.Item essence(String type) {
        String n = ESSENCE_ICON.getOrDefault(type, "NETHER_STAR").toLowerCase(java.util.Locale.ROOT);
        return net.minecraft.core.registries.BuiltInRegistries.ITEM.getValue(Identifier.withDefaultNamespace(n));
    }

    static ItemStack petIcon(String type, int tierIndex, String skin) {
        ItemStack s = new ItemStack(Items.PLAYER_HEAD);
        PriceData.ItemInfo si = skin.isEmpty() ? null : PriceData.item("PET_SKIN_" + skin);
        if (si != null && !si.skin().isEmpty()) {
            skull(s, si.skin());
        } else {
            String hash = PET_HEADS.getOrDefault(type + ";" + tierIndex, PET_HEADS.get(type));
            if (hash != null) {
                String json = "{\"textures\":{\"SKIN\":{\"url\":\"http://textures.minecraft.net/texture/" + hash + "\"}}}";
                skull(s, Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8)));
            } else {
                s = new ItemStack(Items.BONE);
            }
        }
        s.set(DataComponents.TOOLTIP_DISPLAY, HIDDEN);
        return s;
    }

    public static String rarityColor(String tier) {
        return switch (tier) {
            case "UNCOMMON" -> "§a";
            case "RARE" -> "§9";
            case "EPIC" -> "§5";
            case "LEGENDARY" -> "§6";
            case "MYTHIC" -> "§d";
            case "DIVINE" -> "§b";
            case "SPECIAL", "VERY_SPECIAL", "SUPREME" -> "§c";
            case "ULTIMATE" -> "§4";
            default -> "§f";
        };
    }
}
