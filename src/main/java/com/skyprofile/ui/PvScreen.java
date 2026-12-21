package com.skyprofile.ui;

import com.mojang.authlib.GameProfile;
import com.skyprofile.Config;
import com.skyprofile.L;
import com.skyprofile.SkyProfileClient;
import com.skyprofile.data.Api;
import com.skyprofile.data.ItemDecoder;
import com.skyprofile.data.Profile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.RemotePlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ResolvableProfile;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** /pvf 的界面 */
public final class PvScreen extends RobustScreen {
    private static final int BG = 0xF0141414, HEADER = 0xFF1C1C1C, SIDE = 0xFF181818, BORDER = 0xFF3A3A3A, CARD = 0xFF202020,
            SLOT = 0xFF2B2B2B, TEXT = 0xFFE8E8E8, DIM = 0xFF9A9A9A, ACCENT = 0xFFE8B33A, GREEN = 0xFF6FCF6F;
    private static final int HEADER_H = 28, SIDE_W = 56;

    private enum Tab {
        OVERVIEW("总览", "Overview"), ITEMS("背包", "Items"), WORTH("身价", "Worth"), PETS("宠物", "Pets"),
        SKILLS("技能", "Skills"), DUNGEONS("地牢", "Dungeons"), SACKS("袋子", "Sacks");

        final String cn, en;

        Tab(String cn, String en) {
            this.cn = cn;
            this.en = en;
        }
    }

    private record Click(int x0, int y0, int x1, int y1, Runnable run) {}

    private String name;
    private Api.Player player;
    private int profileIndex;
    private Profile profile;
    private Api.Failure error;
    private String keyMessage = "";
    private FakePlayer model;
    private ResolvableProfile face;
    /** 换了玩家 / 存档后，旧请求的结果作废 */
    private int request;

    private Tab tab = Tab.OVERVIEW;
    private int page, category = -1;
    private double scroll;
    private int contentHeight;

    private final List<Click> clicks = new ArrayList<>();
    private ItemStack hovered = ItemStack.EMPTY;
    private EditBox search;
    private int px0, py0, px1, py1, cx0, cy0, cx1, cy1, mx, my;

    public PvScreen(String name) {
        super(Component.literal("SkyProfile"));
        lookup(name);
    }

    // ---------------------------------------------------------------- 加载

    private void lookup(String n) {
        name = n;
        player = null;
        profile = null;
        model = null;
        face = null;
        error = null;
        int id = ++request;
        Api.find(n).whenComplete((p, t) -> Minecraft.getInstance().execute(() -> {
            if (id != request) return;
            if (t != null) {
                error = Api.failure(t);
                return;
            }
            player = p;
            name = p.name();
            face = ResolvableProfile.createUnresolved(p.uuid());
            select(p.selected());
        }));
    }

    private void select(int i) {
        profileIndex = i;
        profile = null;
        model = null;
        error = null;
        page = 0;
        category = -1;
        scroll = 0;
        int id = ++request;
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null) return;
        player.profiles().get(i).load(mc.level.registryAccess()).whenComplete((p, t) -> mc.execute(() -> {
            if (id != request) return;
            if (t != null) {
                error = Api.failure(t);
                return;
            }
            profile = p;
            if (mc.level != null) model = new FakePlayer(mc.level, player, face, p);
        }));
    }

    @Override
    protected void init() {
        layout();
        String old = search == null ? "" : search.getValue();
        search = new EditBox(font, px1 - 100, py0 + 7, 92, 14, Component.literal("IGN"));
        search.setMaxLength(16);
        search.setHint(Component.literal("§8" + L.t("查别的玩家", "Look up IGN")));
        search.setValue(old);
        addRenderableWidget(search);
    }

    private void layout() {
        int w = Math.min(width - 12, 470), h = Math.min(height - 12, 280);
        px0 = (width - w) / 2;
        py0 = (height - h) / 2;
        px1 = px0 + w;
        py1 = py0 + h;
        cx0 = px0 + SIDE_W + 8;
        cy0 = py0 + HEADER_H + 7;
        cx1 = px1 - 10;
        cy1 = py1 - 7;
    }

    // ---------------------------------------------------------------- 输入

    @Override
    public boolean keyPressed(KeyEvent e) {
        if (search != null && search.isFocused() && e.isConfirmation()) {
            String n = search.getValue().trim();
            if (SkyProfileClient.isName(n)) {
                search.setValue("");
                lookup(n);
            }
            return true;
        }
        return super.keyPressed(e);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent e, boolean dbl) {
        if (super.mouseClicked(e, dbl)) return true;
        clearFocus();
        for (Click c : List.copyOf(clicks)) {
            if (e.x() >= c.x0 && e.x() < c.x1 && e.y() >= c.y0 && e.y() < c.y1) {
                c.run.run();
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean mouseScrolled(double x, double y, double sx, double sy) {
        scroll -= sy * 22;
        clampScroll();
        return true;
    }

    private void clampScroll() {
        scroll = Math.max(0, Math.min(scroll, Math.max(0, contentHeight - (cy1 - cy0))));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---------------------------------------------------------------- 绘制

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        mx = mouseX;
        my = mouseY;
        layout();
        clicks.clear();
        hovered = ItemStack.EMPTY;
        box(g, px0, py0, px1, py1, BORDER);
        box(g, px0 + 1, py0 + 1, px1 - 1, py1 - 1, BG);
        g.fill(px0 + 2, py0 + 2, px1 - 2, py0 + HEADER_H, HEADER);
        g.fill(px0 + 2, py0 + HEADER_H, px0 + SIDE_W, py1 - 2, SIDE);
        header(g);
        if (error != null) failure(g);
        else if (profile == null) {
            g.centeredText(font, L.t("正在查询 ", "Loading ") + name + " …", (cx0 + cx1) / 2, (cy0 + cy1) / 2 - 4, DIM);
        } else {
            sidebar(g);
            switch (tab) {
                case OVERVIEW -> overview(g);
                case ITEMS -> items(g);
                case WORTH -> worth(g);
                case PETS -> pets(g);
                case SKILLS -> skills(g);
                case DUNGEONS -> dungeons(g);
                case SACKS -> sacks(g);
            }
        }
        super.extractRenderState(g, mouseX, mouseY, delta);
        if (!hovered.isEmpty()) tooltip(g);
    }

    private void header(GuiGraphicsExtractor g) {
        int x = px0 + 8;
        if (face != null) PlayerFaceExtractor.extractRenderState(g, face, x, py0 + 7, 16);
        x += 21;
        g.text(font, "§l" + name, x, py0 + 6, TEXT);
        if (profile != null) {
            g.text(font, "§7SB §b" + (int) profile.sbLevel + "  §7" + L.t("身价 ", "NW ") + "§6" + coins(profile.netWorth), x, py0 + 17, TEXT);
        }
        if (player == null) return;
        Api.Entry e = player.profiles().get(profileIndex);
        String mode = switch (e.mode) {
            case "ironman" -> " ♲";
            case "island" -> " ☀";
            case "bingo" -> " Ⓑ";
            default -> "";
        };
        int n = player.profiles().size();
        String label = e.cuteName + mode + (n > 1 ? " §8(" + (profileIndex + 1) + "/" + n + ")" : "");
        int w = font.width(label) + 12, bx = px1 - 108 - w;
        button(g, bx, py0 + 7, w, 14, label, false, n > 1 ? () -> select((profileIndex + 1) % n) : null);
    }

    private void sidebar(GuiGraphicsExtractor g) {
        int y = py0 + HEADER_H + 6;
        for (Tab t : Tab.values()) {
            boolean on = t == tab, hov = in(px0 + 2, y, px0 + SIDE_W, y + 18);
            if (on || hov) g.fill(px0 + 2, y, px0 + SIDE_W, y + 18, on ? 0xFF2A2A2A : 0xFF222222);
            if (on) g.fill(px0 + 2, y, px0 + 4, y + 18, ACCENT);
            g.text(font, L.t(t.cn, t.en), px0 + 10, y + 5, on ? ACCENT : TEXT);
            clicks.add(new Click(px0 + 2, y, px0 + SIDE_W, y + 18, () -> {
                tab = t;
                scroll = 0;
            }));
            y += 20;
        }
    }

    private void failure(GuiGraphicsExtractor g) {
        int cx = (cx0 + cx1) / 2, y = cy0 + 40;
        g.centeredText(font, "§c" + error.getMessage(), cx, y, TEXT);
        if (!error.needKey) return;
        y += 18;
        g.centeredText(font, L.t("看别人的背包要用你自己的 Hypixel API key（免费）", "Viewing profiles needs your own (free) Hypixel API key"), cx, y, DIM);
        y += 11;
        g.centeredText(font, L.t("到 developer.hypixel.net 登录后申请，复制后点下面的按钮", "Get one at developer.hypixel.net, copy it, then click below"), cx, y, DIM);
        y += 18;
        button(g, cx - 90, y, 180, 16, L.t("1. 打开 developer.hypixel.net", "1. Open developer.hypixel.net"), false,
                () -> clickUrlAction(minecraft, this, java.net.URI.create("https://developer.hypixel.net/dashboard")));
        y += 20;
        button(g, cx - 90, y, 180, 16, L.t("2. 使用剪贴板里的 key", "2. Use the key in my clipboard"), true,
                () -> useKey(minecraft.keyboardHandler.getClipboard()));
        y += 20;
        if (hasSkyPriceKey()) {
            button(g, cx - 90, y, 180, 16, L.t("沿用 SkyPrice 里填过的 key", "Use the key from SkyPrice"), false, () -> useKey(Config.skyPriceKey()));
            y += 20;
        }
        g.centeredText(font, keyMessage, cx, y + 2, TEXT);
    }

    private Boolean skyPriceKey;

    private boolean hasSkyPriceKey() {
        if (skyPriceKey == null) {
            String k = Config.skyPriceKey();
            skyPriceKey = !k.isEmpty() && !k.equals(Config.get().apiKey);
        }
        return skyPriceKey;
    }

    private void useKey(String key) {
        skyPriceKey = null;
        if (key == null || !SkyProfileClient.setKey(key)) {
            keyMessage = "§c" + L.t("剪贴板里不是 API key", "That is not an API key");
            return;
        }
        keyMessage = "";
        lookup(name);
    }

    // ---------------------------------------------------------------- 总览

    private void overview(GuiGraphicsExtractor g) {
        Profile p = profile;
        contentHeight = 0;
        int x = cx0, y = cy0;
        // 左：人物 + 盔甲 + 装备
        int bw = 108, bh = 118;
        box(g, x, y, x + bw, y + bh, CARD);
        for (int i = 0; i < 4; i++) {
            slot(g, x + 4, y + 6 + i * 20, i < p.armor.size() ? p.armor.get(i) : ItemStack.EMPTY);
            slot(g, x + bw - 22, y + 6 + i * 20, i < p.equipment.size() ? p.equipment.get(i) : ItemStack.EMPTY);
        }
        if (model != null) {
            InventoryScreen.extractEntityInInventoryFollowsMouse(g, x + 24, y + 4, x + bw - 24, y + 90, 38, 0.0625F, mx, my, model);
        }
        if (!p.pets.isEmpty() && p.pets.get(0).active()) {
            Profile.Pet pet = p.pets.get(0);
            slot(g, x + 4, y + 95, pet.stack());
            // 名字格式是 "[Lvl 100] 名字"，分两行放
            String full = pet.stack().getHoverName().getString();
            g.text(font, "§7Lv " + pet.level(), x + 25, y + 95, TEXT);
            g.text(font, trim(full.substring(full.indexOf(']') + 2), bw - 28), x + 25, y + 105, TEXT);
        } else {
            g.text(font, "§8" + L.t("没有带宠物", "No active pet"), x + 8, y + 100, TEXT);
        }

        // 右：身价
        int rx = x + bw + 8;
        box(g, rx, y, cx1, y + 50, CARD);
        g.text(font, "§7" + L.t("总身价", "Networth"), rx + 7, y + 6, TEXT);
        g.pose().pushMatrix();
        g.pose().translate(rx + 7, y + 17);
        g.pose().scale(1.6f, 1.6f);
        g.text(font, "§6§l" + coins(p.netWorth), 0, 0, TEXT);
        g.pose().popMatrix();
        g.text(font, "§7" + L.t("不含绑定物品 ", "Without soulbound ") + "§e" + coins(p.tradable), rx + 7, y + 37, TEXT);
        String purse = "§7" + L.t("钱包 ", "Purse ") + "§6" + coins(p.purse);
        String bank = "§7" + L.t("银行 ", "Bank ") + (p.bankApi ? "§6" + coins(p.bank + p.personalBank) : "§8" + L.t("未公开", "hidden"));
        g.text(font, purse, cx1 - 7 - font.width(purse), y + 6, TEXT);
        g.text(font, bank, cx1 - 7 - font.width(bank), y + 17, TEXT);

        // 数据小格
        String[][] st = {
                {L.t("SB 等级", "SB Level"), String.format(Locale.ROOT, "%.1f", p.sbLevel)},
                {L.t("技能平均", "Skill Avg"), p.skillApi ? String.format(Locale.ROOT, "%.1f", p.skillAverage) : "?"},
                {L.t("地牢", "Catacombs"), String.format(Locale.ROOT, "%.1f", p.cataLevel)},
                {"Magical Power", String.valueOf(p.magicalPower)},
                {"HotM", String.valueOf((int) p.hotm)},
                {L.t("秘密", "Secrets"), String.format(Locale.ROOT, "%,d", p.secrets)}};
        int cw = (cx1 - rx - 8) / 3;
        for (int i = 0; i < st.length; i++) {
            int sx = rx + i % 3 * (cw + 4), sy = y + 56 + i / 3 * 32;
            box(g, sx, sy, sx + cw, sy + 28, CARD);
            g.text(font, "§7" + trim(st[i][0], cw - 8), sx + 5, sy + 5, TEXT);
            g.text(font, "§f" + st[i][1], sx + 5, sy + 16, TEXT);
        }

        // 下：最值钱的东西
        int ty = y + bh + 8;
        if (!p.inventoryApi) {
            g.text(font, "§c" + L.t("这个玩家没有公开背包 API，身价只算了看得到的部分", "Inventory API is off: networth only covers what is visible"), x, ty, TEXT);
            ty += 13;
        }
        List<Profile.Valued> top = new ArrayList<>();
        for (Profile.Category c : p.categories) top.addAll(c.items.subList(0, Math.min(30, c.items.size())));
        top.sort((a, b) -> Double.compare(b.value(), a.value()));
        g.text(font, "§7" + L.t("最值钱的物品", "Most valuable items"), x, ty, TEXT);
        ty += 12;
        int cell = 42, cols = (cx1 - x) / cell;
        for (int i = 0; i < top.size(); i++) {
            int sx = x + i % cols * cell, sy = ty + i / cols * 31;
            if (sy + 29 > cy1) break;
            slot(g, sx + 11, sy, top.get(i).stack());
            String v = coins(top.get(i).value());
            g.text(font, "§6" + v, sx + 20 - font.width(v) / 2, sy + 20, TEXT);
        }
    }

    // ---------------------------------------------------------------- 背包

    private void items(GuiGraphicsExtractor g) {
        List<Profile.Page> pages = profile.pages;
        if (pages.isEmpty()) {
            g.centeredText(font, "§c" + L.t("这个玩家没有公开背包 API", "This player's inventory API is off"), (cx0 + cx1) / 2, cy0 + 60, TEXT);
            return;
        }
        page = Math.min(page, pages.size() - 1);
        int x = cx0, y = cy0;
        for (int i = 0; i < pages.size(); i++) {
            int w = font.width(pages.get(i).name()) + 10, k = i;
            if (x + w > cx1) {
                x = cx0;
                y += 17;
            }
            button(g, x, y, w, 14, pages.get(i).name(), i == page, () -> {
                page = k;
                scroll = 0;
            });
            x += w + 3;
        }
        int top = y + 20, start = cy0;
        begin(g, top);
        // 从左到右排，放不下换行
        int sx = cx0, sy = top - (int) scroll, rowH = 0;
        for (Profile.Section s : pages.get(page).sections()) {
            int rows = (s.items().size() + s.cols() - 1) / s.cols(), w = s.cols() * 18, h = rows * 18 + 18;
            if (sx > cx0 && sx + w > cx1) {
                sx = cx0;
                sy += rowH;
                rowH = 0;
            }
            g.text(font, "§7" + s.title(), sx, sy, TEXT);
            for (int i = 0; i < s.items().size(); i++) {
                int ix = sx + i % s.cols() * 18, iy = sy + 11 + i / s.cols() * 18;
                if (iy + 18 > top && iy < cy1) slot(g, ix, iy, s.items().get(i), top);
            }
            sx += w + 10;
            rowH = Math.max(rowH, h);
        }
        end(g, sy + rowH + (int) scroll - start);
    }

    // ---------------------------------------------------------------- 身价

    private void worth(GuiGraphicsExtractor g) {
        Profile p = profile;
        int lw = 128, y = cy0;
        y = worthRow(g, y, lw, L.t("全部", "Total"), p.netWorth, -1);
        y = worthRow(g, y, lw, L.t("钱包 + 银行", "Coins"), p.purse + p.bank + p.personalBank, -2);
        for (int i = 0; i < p.categories.size(); i++) {
            y = worthRow(g, y, lw, p.categories.get(i).name, p.categories.get(i).total, i);
        }
        List<Profile.Valued> list = new ArrayList<>();
        if (category >= 0 && category < p.categories.size()) list = p.categories.get(category).items;
        else {
            for (Profile.Category c : p.categories) list.addAll(c.items);
            list.sort((a, b) -> Double.compare(b.value(), a.value()));
        }
        valued(g, list, cx0 + lw + 8, cx1, 1);
    }

    private int worthRow(GuiGraphicsExtractor g, int y, int w, String label, double v, int id) {
        boolean on = category == id, hov = id != -2 && in(cx0, y, cx0 + w, y + 14);
        box(g, cx0, y, cx0 + w, y + 14, on ? 0xFF3A3320 : hov ? 0xFF2A2A2A : CARD);
        g.fill(cx0 + 1, y + 13, cx0 + 1 + (int) ((w - 2) * Math.min(1, v / Math.max(1, profile.netWorth))), y + 14, ACCENT);
        g.text(font, label, cx0 + 4, y + 3, TEXT);
        String s = coins(v);
        g.text(font, "§6" + s, cx0 + w - 4 - font.width(s), y + 3, TEXT);
        if (id != -2) clicks.add(new Click(cx0, y, cx0 + w, y + 14, () -> {
            category = id;
            scroll = 0;
        }));
        return y + 16;
    }

    /** 图标 + 名字 + 数量 + 价格的列表 */
    private void valued(GuiGraphicsExtractor g, List<Profile.Valued> list, int x0, int x1, int cols) {
        begin(g, cy0);
        int w = (x1 - x0 - (cols - 1) * 6) / cols;
        for (int i = 0; i < list.size(); i++) {
            int x = x0 + i % cols * (w + 6), y = cy0 + i / cols * 20 - (int) scroll;
            if (y + 20 <= cy0 || y >= cy1) continue;
            Profile.Valued v = list.get(i);
            slot(g, x, y, v.stack());
            String price = v.value() > 0 ? "§6" + coins(v.value()) : "§8-";
            int pw = font.width(price);
            String count = v.count() > 1 ? " §7x" + amount(v.count()) : "";
            g.text(font, trim(v.name(), w - 28 - pw - font.width(count)) + count, x + 22, y + 5, TEXT);
            g.text(font, price, x + w - pw, y + 5, TEXT);
        }
        end(g, (list.size() + cols - 1) / cols * 20);
    }

    private void sacks(GuiGraphicsExtractor g) {
        if (profile.sacks.isEmpty()) {
            g.centeredText(font, L.t("没有袋子数据（可能没公开 API）", "No sack data (API may be off)"), (cx0 + cx1) / 2, cy0 + 60, DIM);
            return;
        }
        valued(g, profile.sacks, cx0, cx1, 2);
    }

    // ---------------------------------------------------------------- 宠物

    private void pets(GuiGraphicsExtractor g) {
        List<Profile.Pet> l = profile.pets;
        double total = 0;
        for (Profile.Pet p : l) total += p.value();
        g.text(font, "§7" + L.t("宠物 ", "Pets ") + "§f" + l.size() + "   §7" + L.t("总价值 ", "Value ") + "§6" + coins(total), cx0, cy0, TEXT);
        int top = cy0 + 14, cell = 42, cols = (cx1 - cx0) / cell;
        begin(g, top);
        for (int i = 0; i < l.size(); i++) {
            Profile.Pet p = l.get(i);
            int x = cx0 + i % cols * cell, y = top + i / cols * 32 - (int) scroll;
            if (y + 32 <= top || y >= cy1) continue;
            box(g, x + 1, y, x + cell - 2, y + 30, p.active() ? 0xFF2C3A24 : CARD);
            slot(g, x + 11, y + 1, p.stack(), top);
            String s = ItemDecoder.rarityColor(p.tier()) + "Lv" + p.level();
            g.text(font, s, x + 20 - font.width(s) / 2, y + 20, TEXT);
        }
        end(g, 14 + (l.size() + cols - 1) / cols * 32);
    }

    // ---------------------------------------------------------------- 技能 / 地牢

    private void skills(GuiGraphicsExtractor g) {
        Profile p = profile;
        begin(g, cy0);
        int y = cy0 - (int) scroll, w = (cx1 - cx0 - 8) / 2;
        g.text(font, "§7" + L.t("技能平均 ", "Skill average ") + "§f" + (p.skillApi ? String.format(Locale.ROOT, "%.2f", p.skillAverage)
                : "§c" + L.t("未公开", "API off")) + "   §7HotM §f" + (int) p.hotm + "   §7HotF §f" + (int) p.hotf, cx0, y, TEXT);
        y += 13;
        for (int i = 0; i < p.skills.size(); i++) bar(g, cx0 + i % 2 * (w + 8), y + i / 2 * 18, w, p.skills.get(i));
        y += (p.skills.size() + 1) / 2 * 18 + 4;
        g.text(font, "§7Slayer", cx0, y, TEXT);
        y += 12;
        for (int i = 0; i < p.slayers.size(); i++) {
            Profile.Slayer s = p.slayers.get(i);
            int x = cx0 + i % 2 * (w + 8), sy = y + i / 2 * 28;
            box(g, x, sy, x + w, sy + 25, CARD);
            g.text(font, s.name() + " §e" + s.level(), x + 5, sy + 4, TEXT);
            String xp = "§7" + String.format(Locale.ROOT, "%,.0f", s.xp()) + " XP";
            g.text(font, xp, x + w - 5 - font.width(xp), sy + 4, TEXT);
            StringBuilder k = new StringBuilder("§8");
            for (int t = 0; t < 5; t++) if (s.kills()[t] > 0) k.append("T").append(t + 1).append(" §7").append(s.kills()[t]).append("  §8");
            g.text(font, trim(k.toString(), w - 8), x + 5, sy + 14, TEXT);
        }
        end(g, y + (int) scroll - cy0 + (p.slayers.size() + 1) / 2 * 28);
    }

    private void dungeons(GuiGraphicsExtractor g) {
        Profile p = profile;
        begin(g, cy0);
        int y = cy0 - (int) scroll, w = 140;
        g.text(font, "§7" + L.t("地牢等级 ", "Catacombs ") + "§c" + String.format(Locale.ROOT, "%.2f", p.cataLevel)
                + "   §7" + L.t("秘密 ", "Secrets ") + "§f" + String.format(Locale.ROOT, "%,d", p.secrets)
                + (p.selectedClass.isEmpty() ? "" : "   §7" + L.t("职业 ", "Class ") + "§f" + p.selectedClass), cx0, y, TEXT);
        y += 14;
        double avg = 0;
        for (int i = 0; i < p.classes.size(); i++) {
            bar(g, cx0, y + i * 18, w, p.classes.get(i));
            avg += Math.min(50, p.classes.get(i).level()) / p.classes.size();
        }
        g.text(font, "§7" + L.t("职业平均 ", "Class average ") + "§f" + String.format(Locale.ROOT, "%.2f", avg), cx0, y + 94, TEXT);
        int tx = cx0 + w + 12, tw = (cx1 - tx - 8) / 2;
        floors(g, tx, y, tw, p.floors);
        floors(g, tx + tw + 8, y, tw, p.masterFloors);
        end(g, 14 + 12 + 8 * 13);
    }

    private void floors(GuiGraphicsExtractor g, int x, int y, int w, List<Profile.Floor> l) {
        g.text(font, "§8" + L.t("次数", "Runs"), x + 18, y, TEXT);
        String h = "§8" + L.t("最快 S+", "Best S+");
        g.text(font, h, x + w - font.width(h), y, TEXT);
        for (Profile.Floor f : l) {
            y += 13;
            g.text(font, "§e" + f.name(), x, y, TEXT);
            g.text(font, f.runs() > 0 ? String.format(Locale.ROOT, "%,d", f.runs()) : "§8-", x + 18, y, TEXT);
            String t = f.fastestSPlus() > 0 ? "§a" + time(f.fastestSPlus()) : f.fastest() > 0 ? "§7" + time(f.fastest()) : "§8-";
            g.text(font, t, x + w - font.width(t), y, TEXT);
        }
    }

    private void bar(GuiGraphicsExtractor g, int x, int y, int w, Profile.Skill s) {
        boolean max = s.cap() > 0 && s.level() >= s.cap();
        g.text(font, (s.cosmetic() ? "§7" : "") + s.name() + " §e" + (int) s.level(), x, y, TEXT);
        String xp = "§8" + coins(s.xp()) + " XP";
        g.text(font, xp, x + w - font.width(xp), y, TEXT);
        double f = max ? 1 : s.level() - Math.floor(s.level());
        g.fill(x, y + 10, x + w, y + 13, 0xFF333333);
        g.fill(x, y + 10, x + (int) (w * f), y + 13, max ? ACCENT : GREEN);
    }

    // ---------------------------------------------------------------- 小工具

    private void begin(GuiGraphicsExtractor g, int top) {
        clampScroll();
        g.enableScissor(cx0 - 2, top, cx1 + 8, cy1);
    }

    /** height：从 cy0 算起的内容总高 */
    private void end(GuiGraphicsExtractor g, int height) {
        g.disableScissor();
        contentHeight = height;
        int view = cy1 - cy0;
        if (height <= view) return;
        int h = Math.max(12, view * view / height), y = cy0 + (int) ((view - h) * scroll / (height - view));
        g.fill(cx1 + 4, cy0, cx1 + 6, cy1, 0xFF1F1F1F);
        g.fill(cx1 + 4, y, cx1 + 6, y + h, 0xFF606060);
    }

    private void slot(GuiGraphicsExtractor g, int x, int y, ItemStack s) {
        slot(g, x, y, s, cy0);
    }

    /** top：可见区域上沿，滚出去的格子不响应鼠标 */
    private void slot(GuiGraphicsExtractor g, int x, int y, ItemStack s, int top) {
        boolean hov = in(x, y, x + 18, y + 18) && my >= top && my < cy1;
        g.fill(x, y, x + 17, y + 17, hov ? 0xFF454545 : SLOT);
        if (s.isEmpty()) return;
        g.item(s, x + 1, y + 1);
        g.itemDecorations(font, s, x + 1, y + 1);
        if (hov) hovered = s;
    }

    private void tooltip(GuiGraphicsExtractor g) {
        List<Component> lines = new ArrayList<>(Screen.getTooltipFromItem(minecraft, hovered));
        double v = profile == null ? 0 : profile.value(hovered);
        if (v > 0) {
            lines.add(Component.empty());
            lines.add(Component.literal("§7" + L.t("估价：", "Value: ") + "§6" + coins(v)));
        }
        g.setComponentTooltipForNextFrame(font, lines, mx, my);
    }

    private void button(GuiGraphicsExtractor g, int x, int y, int w, int h, String label, boolean on, Runnable run) {
        boolean hov = run != null && in(x, y, x + w, y + h);
        box(g, x, y, x + w, y + h, on ? 0xFF5A4720 : hov ? 0xFF3A3A3A : 0xFF2A2A2A);
        g.centeredText(font, label, x + w / 2, y + (h - 8) / 2, TEXT);
        if (run != null) clicks.add(new Click(x, y, x + w, y + h, run));
    }

    private static void box(GuiGraphicsExtractor g, int x0, int y0, int x1, int y1, int c) {
        g.fill(x0 + 1, y0, x1 - 1, y1, c);
        g.fill(x0, y0 + 1, x0 + 1, y1 - 1, c);
        g.fill(x1 - 1, y0 + 1, x1, y1 - 1, c);
    }

    private boolean in(int x0, int y0, int x1, int y1) {
        return mx >= x0 && mx < x1 && my >= y0 && my < y1;
    }

    private String trim(String s, int w) {
        return font.width(s) <= w ? s : font.plainSubstrByWidth(s, Math.max(0, w - 6)) + "…";
    }

    private static String amount(long n) {
        return n >= 100_000 ? coins(n) : String.format(Locale.ROOT, "%,d", n);
    }

    private static String time(long ms) {
        return String.format(Locale.ROOT, "%d:%02d", ms / 60_000, ms / 1000 % 60);
    }

    static String coins(double v) {
        if (v >= 1e9) return String.format(Locale.ROOT, "%.2fB", v / 1e9);
        if (v >= 1e6) return String.format(Locale.ROOT, "%.1fM", v / 1e6);
        if (v >= 999_950) return "1.0M";
        if (v >= 1e3) return String.format(Locale.ROOT, "%.1fk", v / 1e3);
        return String.format(Locale.ROOT, "%.0f", v);
    }

    /** 开发自测用：依次切到每个画面，没有更多时返回 false */
    public boolean devView(int step) {
        scroll = 0;
        if (step < Tab.values().length) {
            tab = Tab.values()[step];
            return true;
        }
        int p = step - Tab.values().length + 1;
        tab = Tab.ITEMS;
        page = p;
        return profile != null && p < profile.pages.size();
    }

    /** 只用来在界面里画人物，不会加进世界 */
    private static final class FakePlayer extends RemotePlayer {
        private final ResolvableProfile face;

        FakePlayer(ClientLevel level, Api.Player p, ResolvableProfile face, Profile profile) {
            super(level, new GameProfile(p.uuid(), p.name()));
            this.face = face;
            setId(-871_000); // 渲染需要一个 ID；没加进世界，不会冲突
            EquipmentSlot[] slots = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
            for (int i = 0; i < 4 && i < profile.armor.size(); i++) setItemSlot(slots[i], profile.armor.get(i));
            setPos(0, 100_000, 0); // 离镜头很远，就不会画名字牌
        }

        @Override
        public PlayerSkin getSkin() {
            return Minecraft.getInstance().playerSkinRenderCache().getOrDefault(face).playerSkin();
        }
    }
}
