package com.maidsmart.angel;

import com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BackpackManager;
import com.github.tartaricacid.touhoulittlemaid.entity.backpack.BigBackpack;
import com.github.tartaricacid.touhoulittlemaid.entity.task.TaskManager;
import com.github.tartaricacid.touhoulittlemaid.inventory.handler.BaubleItemHandler;
import com.maidsmart.ProMaidMod;
import com.maidsmart.box.CompressionBoxData;
import com.maidsmart.box.CompressionBoxMaidInv;
import com.maidsmart.combat.MaidFlightKit;
import com.maidsmart.combat.MaidSpellCastCompat;
import com.maidsmart.combat.SpearCoreCompat;
import com.maidsmart.tool.PromaidLog;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ElytraItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.level.ItemLike;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.items.IItemHandler;
import net.minecraftforge.items.IItemHandlerModifiable;
import net.minecraftforge.items.ItemStackHandler;
import net.minecraftforge.registries.ForgeRegistries;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * R1344：九段编排的装备表（1 长矛 · 2 激流三叉戟 · 3 重锤 · 4 鞘翅重锤 · 5 空中长矛 ·
 * 6 加特林 · 7 法术外模 · 8 原版饰品 · 9 权威血量）。
 *
 * <p>每段只做四件事：换主手、胸甲穿不穿鞘翅、切 女仆框架 任务、按段补齐消耗品与压缩盒。
 * 之后的长矛 / 重锤 / 空袭 / 轰炸 / 举盾 / 吃饭全部由女仆自己的 core 行为接管。
 * 需要额外模组的段由 {@link #requiredMod(int)} 给出；缺模组时用 {@link #isFallback(int)}
 * 切到原版替代套，段位照常推进。
 *
 * <p><b>换段先清空再发</b>：每一段都从「上一段发了什么就收回什么」开始——否则第 1 段的金苹果
 * 会一直留到第 9 段、第 5 段的 TNT 盒会跟着她进第 6 段。清空只碰真正的 36 格背包，
 * 压缩盒的虚拟槽位（{@link CompressionBoxMaidInv#baseSlots()} 之后）不动，避免写坏盒内 NBT。
 */
public final class AngelLoadout {

    private static final ResourceLocation TASK_ATTACK = new ResourceLocation("touhou_little_maid", "attack");
    private static final ResourceLocation TASK_SPEAR = new ResourceLocation("maid_smart", "spear_attack");
    private static final ResourceLocation TASK_FLIGHT = new ResourceLocation("maid_smart", "flight_combat");
    private static final ResourceLocation TASK_RANGED = new ResourceLocation("maid_smart", "flight_ranged");

    private static final String[][] ENCHANTS = {
            {"sharpness", "5"}, {"smite", "5"}, {"bane_of_arthropods", "5"},
            {"looting", "3"}, {"fire_aspect", "2"}, {"knockback", "2"},
            {"sweeping_edge", "3"}, {"unbreaking", "3"}, {"mending", "1"},
            {"density", "5"}, {"breach", "4"}, {"wind_burst", "3"},
            {"impaling", "5"}, {"loyalty", "3"}, {"channeling", "1"},
            {"piercing", "4"}, {"thorns", "3"}, {"riptide", "3"}};

    /**
     * 女仆饰品（女仆框架 原版）：第 1 段给 3 件（闪避布 + 爆炸/弹射物保护），
     * 第 2~7 段保持 3 件；第 8 段「百器共鸣」一次补齐全部 7 件。
     */
    private static final String[] TRINKETS = {
            "nimble_fabric", "explosion_protect_bauble", "projectile_protect_bauble",
            "fire_protect_bauble", "fall_protect_bauble", "magic_protect_bauble",
            "drown_protect_bauble"};

    /**
     * R1364 第 8 段「原版饰品全开」：女仆框架 的战斗向饰品全带上（7 件）。
     * R1466：绀珠之药（ultramarine_orb_elixir）对天使无用，已移除。
     * 静音饰品（mute_bauble）会让她一句台词都说不出、无线 IO（wireless_io）只是连玩家背包的
     * 工具件，都刻意不给；不死图腾（minecraft:totem_of_undying）不是 女仆框架 饰品本体，也不给。
     */
    private static final String[] TLM_TRINKETS = {
            "nimble_fabric",
            "explosion_protect_bauble", "projectile_protect_bauble",
            "fire_protect_bauble", "fall_protect_bauble",
            "magic_protect_bauble", "drown_protect_bauble"};

    /**
     * R1364 第 9 段「权威血量饰品全开」：战斗 / 施法向的 21 件（与上面 7 件共 28 格，留两格空位）。
     * 发簪（伤害转给主人，她只有哨兵主人）/ 幻化项链（光环外观）/ 末影腰包（远程开她背包）/
     * 馥郁巧思（喂食好感）这 4 件要么外观、要么生活向，塞进来只会挤掉战斗件。
     */
    private static final String[] MAIDSPELL_TRINKETS = {
            "spell_enhancement_core", "spell_overlimit_core", "spell_range_table", "blue_note",
            "quick_chant_ring", "arc_cross", "chaos_book", "soul_book", "flow_core",
            "spring_ring", "double_heart_chain", "bleeding_heart", "rock_crystal",
            "sliver_cercis", "floating_fox_leaf", "molten_fox_leaf", "wound_rime_blade",
            "anchor_core", "staranchor_pearl", "dream_cat_crystal", "spring_bloom_return"};

    /** R1666：切磋保护不给的饰品（弹射物保护会让她对玩家枪械几乎免疫）。 */
    private static final String PROJECTILE_PROTECT = "projectile_protect_bauble";

    /** R1666：切磋保护下最终段只发梦云水晶（万法皆通其余 20 件不发）。 */
    private static final String[] DUEL_MAIDSPELL_TRINKETS = {"dream_cat_crystal"};

    /** R1468：百器共鸣要一起点亮的本段「原版饰品」身份。 */
    public static boolean isVanillaTrinket(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        if (id == null || !"touhou_little_maid".equals(id.m_135827_())) {
            return false;
        }
        for (String trinket : TLM_TRINKETS) {
            if (trinket.equals(id.m_135815_())) {
                return true;
            }
        }
        return false;
    }

    /** 末段法术书的物品 id：从 饰品栏外模 通用栏收手时只认这两件，别动玩家自己的饰品 */
    private static final Set<String> CURIOS_BOOKS = Set.of(
            "irons_spellbooks:netherite_spell_book", "irons_spellbooks:iron_spell_book",
            "maid_smart:fallback_spell_book");

    private AngelLoadout() {
    }

    public static boolean usesFrostwing(int phase) {
        // R2029：6~9 段主手永远是专武霜翼（7 段仍按 R1967 优先满配弓）；
        // TACZ 附属枪包只替换浮游炮池，不再替换主手武器。
        return phase >= 6 && phase <= 9;
    }

    /** R1967：7 阶段（禁忌咒言）切磋与非切磋都持满配弓；非切磋箭矢走机枪箭。 */
    public static boolean usesPhase7Bow(int phase) {
        return phase == 7;
    }

    /**
     * R1967/R1971：机枪箭——7 阶段持弓且不处于受保护的玩家切磋时启用。
     * 每 1 拍一发（R1970）；切磋保护关闭时按非切磋口径启用，开启时维持普通单发弓。
     */
    public static boolean usesMachineGunBow(EntityBulletAngel angel, int phase) {
        return usesPhase7Bow(phase) && angel != null
                && !AngelRules.duelProtectionFor(angel);
    }

    /** R2044：9 段全部使用本模组内置武器与替代品，不再依赖外部附属武器模组。 */
    public static String requiredMod(int phase) {
        return null;
    }

    /**
     * R2044：默认配装已切换为内置专武（破晓之矛 / 宣判之锤 / 圣咏之弓）与霜翼，
     * 不再因为缺少外部附属模组而走替代套；保留方法供既有调用与日志口径复用。
     */
    public static boolean isFallback(int phase) {
        return false;
    }

    /** 9 段都有可打的套（有附属用附属武器，没附属用原版替代），因此永远不跳段 */
    public static boolean available(int phase) {
        return phase >= 1 && phase <= AngelRules.LAST_PHASE;
    }

    /** 换段：先收回上一段的补给，再发这一段的 */
    public static void apply(EntityBulletAngel angel, ServerLevel level, int phase) {
        ensureBigBackpack(angel);
        clearKits(angel);
        giveKits(angel, level, phase);
        boolean phase7Bow = usesPhase7Bow(phase);
        boolean frostwing = usesFrostwing(phase) && !phase7Bow;
        ItemStack main;
        if (frostwing) {
            main = ItemStack.f_41583_;
        } else {
            // R1364：7/8/9 一律主手拿枪（远程空袭「拿枪扫」），法术书走 饰品栏外模 / 背包，绝不占武器位
            main = weapon(level, phase, angel.m_20148_());
            // R1667 / R1967：第 7 段（禁忌咒言）不分切磋/非切磋都改用满配弓 + 箭——这一段拼的是“咒”，不是弹幕
            if (phase7Bow) {
                main = bowItem();
            }
        }
        angel.m_21008_(InteractionHand.MAIN_HAND, main);
        AngelFrostwing.setActive(angel, frostwing);
        if (frostwing) {
            angel.m_21008_(InteractionHand.OFF_HAND, ItemStack.f_41583_);
        } else {
            // R1359：掏出枪以后盾牌不再渲染（副手直接空着）；没枪的段照旧给盾
            angel.m_21008_(InteractionHand.OFF_HAND, isGun(main) ? ItemStack.f_41583_ : shield());
            // R1667 / R1967：第 7 段拿弓——副手留空，别挂盾牌抢动作
            if (phase7Bow) {
                angel.m_21008_(InteractionHand.OFF_HAND, ItemStack.f_41583_);
            }
        }
        setElytra(angel, phase >= 4);
        setTask(angel, phase);
        // R1439：主手必须被**当前任务**认成武器——认不出就换本段的后备近战/远程武器。
        // 这是「移植重锤拿着站着不动」的最后一道保险：属性校验、任务校验、实装校验三层，
        // 任何一层失败都不会把一件任务不认的武器留在她手上。
        main = verifyArmed(angel, level, phase, main);
        fill(angel);
        // R1860：换上来的武器/盾/护甲/鞘翅当拍就标不可破坏，不等下一轮 20 拍巡检。
        sweepUnbreakable(angel);
        PromaidLog.log("枪弹天使", "换段 phase=" + phase
                + " 主手=" + (frostwing ? AngelFrostwing.WEAPON_NAME : main.m_41720_()) + " 任务="
                + (angel.getTask() == null ? "无" : angel.getTask().getUid())
                + " 替代=" + (isFallback(phase) ? "是" : "否")
                + " 武器认可=" + (weaponAccepted(angel, main) ? "是" : "否")
                + " 苹果=" + count(angel, apple())
                + " 图腾=" + angel.getTotems()
                + " 槽=" + usedSlots(angel) + "/" + angel.getMaidInv().getSlots()
                + " 包=" + angel.getMaidBackpackType().getId()
                + " 饰品=" + trinketCount(angel)
                + (phase >= 4 ? " 飞行缺=" + Objects.toString(MaidFlightKit.missingParts(angel), "无")
                : ""));
    }

    /**
     * R1789：切磋 6~8 段临时姿态——只换主手、副手、鞘翅与攻击任务，
     * 不动背包、饰品、补给盒；龙卷风/法术/浮游炮等由实体侧继续运行。
     */
    public static void applyStyleSwap(EntityBulletAngel angel, ServerLevel level, int phase) {
        if (angel == null || level == null || phase < 1 || phase > 3) {
            return;
        }
        ItemStack main = weapon(level, phase, angel.m_20148_());
        angel.m_21008_(InteractionHand.MAIN_HAND, main);
        AngelFrostwing.setActive(angel, false);
        angel.m_21008_(InteractionHand.OFF_HAND,
                isGun(main) ? ItemStack.f_41583_ : shield());
        setTask(angel, phase);
        verifyArmed(angel, level, phase, main);
        setElytra(angel, false); // 姿态要下地；饰品与背包保留
    }

    /** R1789：姿态结束——恢复当前 6~8 段主手/副手/鞘翅/任务，同样不动背包与饰品。 */
    public static void restoreStyleSwap(EntityBulletAngel angel, ServerLevel level) {
        if (angel == null || level == null) {
            return;
        }
        int phase = angel.getPhase().index();
        if (phase < 1 || phase > AngelRules.LAST_PHASE) {
            return;
        }
        boolean phase7Bow = usesPhase7Bow(phase);
        boolean frostwing = usesFrostwing(phase) && !phase7Bow;
        ItemStack main = frostwing ? ItemStack.f_41583_ : weapon(level, phase, angel.m_20148_());
        if (!frostwing && phase7Bow) {
            main = bowItem();
        }
        angel.m_21008_(InteractionHand.MAIN_HAND, main);
        AngelFrostwing.setActive(angel, frostwing);
        angel.m_21008_(InteractionHand.OFF_HAND,
                frostwing || isGun(main) || phase7Bow
                        ? ItemStack.f_41583_ : shield());
        setElytra(angel, phase >= 4);
        setTask(angel, phase);
        verifyArmed(angel, level, phase, main);
    }

    /**
     * R1422：下一段要带的装备样本（复活绕体用，只读，不改任何栏位）。
     * 从第 1 段一路累计到当前段：之前展示过的继续展示，同一件只出现一次，不设上限。
     * 第 9 段把万法饰品也纳入绕体；旧版上限锁在 8，导致 21 件饰品既不显示也不亮光标。
     */
    public static List<ItemStack> preview(ServerLevel level, int phase,
                                        java.util.UUID angel) {
        List<ItemStack> out = new ArrayList<>();
        Set<String> seen = new java.util.HashSet<>();
        try {
            int last = Math.min(Math.max(phase, 1), AngelRules.LAST_PHASE);
            for (int p = 1; p <= last; p++) {
                addPhaseItems(level, p, out, seen, angel);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelLoadout.preview", ignored);
        }
        // R1622：女仆框架 会把捡到的经验装成附魔之瓶塞进她背包；绕体/鞠躬里那一瓶毫无信息量
        out.removeIf(AngelLoadout::isDisplayJunk);
        // R1974：玩家切磋一律不展示弹射物保护；万法皆通过滤仍按切磋保护开关。
        EntityBulletAngel holder = duelHolder(level, angel);
        if (holder != null && holder.isPlayerDuel()) {
            out.removeIf(AngelLoadout::isProjectileProtect);
        }
        if (holder != null && AngelRules.duelProtectionFor(holder)) {
            out.removeIf(AngelLoadout::duelHiddenItem);
        }
        return out;
    }

    /** R1974：这一场的绕体展示按天使实体当前场次过滤。 */
    private static EntityBulletAngel duelHolder(ServerLevel level, java.util.UUID angel) {
        try {
            return level.m_8791_(angel) instanceof EntityBulletAngel holder ? holder : null;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelLoadout.duelHolder", ignored);
            return null;
        }
    }

    private static boolean isProjectileProtect(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        ResourceLocation id = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        return id != null && "touhou_little_maid".equals(id.m_135827_())
                && PROJECTILE_PROTECT.equals(id.m_135815_());
    }

    /** R1684：切磋里不展示的饰品（弹射物保护 / 万法皆通除梦云水晶）。 */
    private static boolean duelHiddenItem(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return false;
        }
        ResourceLocation id = net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        if (id == null) {
            return false;
        }
        if ("touhou_little_maid".equals(id.m_135827_())
                && PROJECTILE_PROTECT.equals(id.m_135815_())) {
            return true;
        }
        if ("touhou_little_maid_spell".equals(id.m_135827_())) {
            return !"dream_cat_crystal".equals(id.m_135815_());
        }
        return "maid_smart".equals(id.m_135827_())
                && id.m_135815_().startsWith(AngelAddonSupport.FALLBACK_TRINKET_PREFIX)
                && !AngelAddonSupport.isFallbackDreamCatCrystal(stack);
    }

    /**
     * R1480：本段绕体展示应该亮黄标的物品——固定按段位算，不再依赖“上一场展示过什么”。
     * 取相邻两段 preview 的差集；第 7 段补法术书与十二式图标，第 8 段补全部原版饰品与加特林。
     */
    public static Set<String> phaseHighlights(ServerLevel level, int phase,
                                            java.util.UUID angel) {
        Set<String> out = new java.util.HashSet<>();
        try {
            int cur = Math.min(Math.max(phase, 1), AngelRules.LAST_PHASE);
            Set<String> before = cur > 1 ? keySet(preview(level, cur - 1, angel)) : Set.of();
            for (ItemStack stack : preview(level, cur, angel)) {
                String key = itemKey(stack);
                if (!before.contains(key)) {
                    out.add(key);
                }
            }
            if (cur == 7) {
                ItemStack book = previewSpellbook(cur);
                if (!book.m_41619_()) {
                    out.add(itemKey(book));
                    int total = com.maidsmart.combat.MaidSpellBookKit.LATE_SPELLS.length;
                    for (int i = 0; i < total; i++) {
                        ItemStack icon = new ItemStack(com.maidsmart.ProMaidMod.SPELL_ICON.get());
                        icon.m_41784_().m_128405_("CustomModelData", i + 1);
                        out.add(itemKey(icon));
                    }
                }
            }
            if (cur == 8) {
                for (String id : TLM_TRINKETS) {
                    ItemStack trinket = item("touhou_little_maid", id);
                    if (!trinket.m_41619_()) {
                        out.add(itemKey(trinket));
                    }
                }
                ItemStack gun = weapon(level, 8, angel);
                if (isGun(gun)) {
                    out.add(itemKey(gun));
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelLoadout.phaseHighlights", ignored);
        }
        return out;
    }

    private static Set<String> keySet(List<ItemStack> stacks) {
        Set<String> keys = new java.util.HashSet<>();
        if (stacks != null) {
            for (ItemStack stack : stacks) {
                if (stack != null && !stack.m_41619_()) {
                    keys.add(itemKey(stack));
                }
            }
        }
        return keys;
    }

    /** R1480：物品身份键（绕体发光/去重/存档同一口径）。 */
    public static String itemKey(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return "";
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        String key = id == null ? String.valueOf(stack.m_41720_()) : id.toString();
        CompoundTag tag = stack.m_41784_();
        if (tag.m_128441_("Potion")) {
            key += "#" + tag.m_128461_("Potion");
        }
        if (tag.m_128441_("CustomModelData")) {
            key += "#cmd" + tag.m_128451_("CustomModelData");
        }
        if (tag.m_128441_("GunId")) {
            key += "#" + tag.m_128461_("GunId");
        }
        return key;
    }

    /** R1622 / R1700：展示里要剔除的物品——附魔之瓶（女仆框架 把她的经验装成瓶）没有任何展示价值；
     *  R1700 起把改名/换命名空间的经验瓶变体和玻璃瓶也一并拦掉，绕体、鞠躬里不再出现任何「瓶子」。 */
    public static boolean isDisplayJunk(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return true;
        }
        if (stack.m_41720_() instanceof net.minecraft.world.item.ExperienceBottleItem) {
            return true;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        if (id == null) {
            return false;
        }
        String path = id.m_135815_();
        return "experience_bottle".equals(path) || "xp_bottle".equals(path)
                || "glass_bottle".equals(path);
    }

    private static void addPhaseItems(ServerLevel level, int phase, List<ItemStack> out,
                                      Set<String> seen, java.util.UUID angel) {
        boolean phase7Bow = usesPhase7Bow(phase);
        ItemStack main = phase7Bow ? bowItem() : weapon(level, phase, angel);
        addUnique(out, seen, main);
        if (!isGun(main) && !usesFrostwing(phase) && !phase7Bow) {
            addUnique(out, seen, shield());
        }
        if (phase >= 2) {
            addUnique(out, seen, item("minecraft", "totem_of_undying"));
        }
        if (phase >= 4) {
            addUnique(out, seen, unbreakable(item("minecraft", "elytra")));
        }
        // R1429：饰品按这一段的实际发放量进绕体（之前少了一大截）
        // R1469：第 1~7 段固定 3 件；第 8 段一次补齐全部 7 件。
        if (phase < 8) {
            int count = Math.min(3, TRINKETS.length);
            for (int i = 0; i < count; i++) {
                addUnique(out, seen, item("touhou_little_maid", TRINKETS[i]));
            }
        } else {
            for (String id : TLM_TRINKETS) {
                addUnique(out, seen, item("touhou_little_maid", id));
            }
            if (phase >= 9) {
                for (String id : MAIDSPELL_TRINKETS) {
                    addUnique(out, seen, trinketItem(id));
                }
            }
        }
        addSupplyItems(phase, out, seen);
    }

    /** R1429：这一段背包里实际会有的补给也一起进绕体展示。 */
    private static void addSupplyItems(int phase, List<ItemStack> out, Set<String> seen) {
        // R1516：1.20.1 不再给水桶/细雪桶（摔伤改由实体侧 fall 免伤兜底），绕体也不再展示
        addUnique(out, seen, phase == 1 ? item("minecraft", "golden_apple") : apple());
        addUnique(out, seen, potion(phase == 1 ? "strong_swiftness" : "strong_regeneration"));
        addUnique(out, seen, potion("strong_healing"));
        addUnique(out, seen, potion("strong_strength"));
        if (phase >= 3) {
            addUnique(out, seen, windCharge());
        }
        if (phase >= 4) {
            addUnique(out, seen, firework());
        }
        if (phase >= 5) {
            addUnique(out, seen, item("minecraft", "tnt"));
            addUnique(out, seen, item("minecraft", "fire_charge"));
            addUnique(out, seen, item("minecraft", "white_bed"));
        }
        if (phase >= 6) {
            addUnique(out, seen, item("minecraft", "glowstone"));
            addUnique(out, seen, item("minecraft", "respawn_anchor"));
            addUnique(out, seen, item("minecraft", "end_crystal"));
            addUnique(out, seen, item("minecraft", "obsidian"));
            addUnique(out, seen, creativeAmmoBox());
        }
        addUnique(out, seen, new ItemStack((ItemLike) ProMaidMod.COMPRESSION_BOX.get()));
    }

    /** R1429：复活绕体的法术书，单独一环旋转；没装法术外模返回空。 */
    public static ItemStack previewSpellbook(int phase) {
        if (phase < 7) {
            return ItemStack.f_41583_;
        }
        ItemStack book = item("irons_spellbooks", "netherite_spell_book");
        if (book.m_41619_()) {
            book = item("irons_spellbooks", "iron_spell_book");
        }
        if (book.m_41619_()) {
            book = item("maid_smart", AngelAddonSupport.FALLBACK_SPELL_BOOK_PATH);
        }
        return book;
    }

    /** 按注册名去重：同一件饰品在 TRINKETS 里出现两次也只展示一次。 */
    private static void addUnique(List<ItemStack> list, Set<String> seen, ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return;
        }
        // R1700：瓶子类根本不许进展示名单（附魔之瓶 / 经验瓶变体 / 玻璃瓶）
        if (isDisplayJunk(stack)) {
            return;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        String key = id == null ? stack.m_41720_().toString() : id.toString();
        if (stack.m_41782_() && stack.m_41784_().m_128441_("Potion")) {
            key = key + "#" + stack.m_41784_().m_128461_("Potion");
        }
        // R1467：枪械外模 所有枪共用一个物品 id，带上 GunId 才不会把加特林和别的枪去重掉
        if (stack.m_41782_() && stack.m_41784_().m_128441_("GunId")) {
            key = key + "#" + stack.m_41784_().m_128461_("GunId");
        }
        if (seen.add(key)) {
            list.add(stack);
        }
    }

    /**
     * 默认给她装 女仆框架 的大背包。
     * <p>空背包（{@code EmptyBackpack}）的 {@code getAvailableMaxContainerIndex()} 只有 6：
     * 36 格的 handler 一直在，但任务侧（拾取 / 进食 / 飞行取烟花…）只看得见前 6 格，
     * 后 30 格写了也等于「物品栏位不足」。大背包把可用格数开到 36。
     * <p>换段时会强制回到大背包：她是九段编排的 Boss，36 格是补给表的前提，不跟随玩家换包。
     */
    public static void ensureBigBackpack(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        try {
            if (angel.getMaidBackpackType() instanceof BigBackpack) {
                return;
            }
            BackpackManager.findBackpack(BigBackpack.ID).ifPresent(angel::setMaidBackpackType);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelLoadout", ignored);
        }
    }


    private static ItemStack weapon(ServerLevel level, int phase,
                                    java.util.UUID angel) {
        if (usesFrostwing(phase)) {
            return ItemStack.f_41583_;
        }
        return switch (phase) {
            // R2015：1/5 段缺长矛核心时用内置替代长矛（同样走长矛蓄力+内置命中），
            // 不再退化成无蓄力剑或没有长矛行为的三叉戟。
            case 1, 5 -> spear(level);
            case 2 -> riptideTrident(level);
            // R2029：6~9 段主手固定为专武霜翼（7 段由 apply 覆盖为满配弓），
            // 这里只保留显式空栈，避免任何路径退回附属枪/加特林。
            case 6, 7, 8, 9 -> ItemStack.f_41583_;
            default -> mace(level);
        };
    }

    /** R1386：本段应有的 女仆框架 任务 UID（setTask 与实体侧完整性自检共用同一条判据） */
    public static ResourceLocation expectedTaskUid(int phase, boolean hasSpear) {
        return switch (phase) {
            case 1 -> hasSpear ? TASK_SPEAR : TASK_ATTACK;
            case 2, 3 -> TASK_ATTACK;
            // R1364：后三段（7/8/9）全是远程空袭，跟 6 段一样用 flight_ranged（拿枪扫）
            case 6, 7, 8, 9 -> TASK_RANGED;
            default -> TASK_FLIGHT;
        };
    }

    private static void setTask(EntityBulletAngel angel, int phase) {
        ResourceLocation uid = expectedTaskUid(phase,
                SpearCoreCompat.isSpear(angel.m_21120_(InteractionHand.MAIN_HAND)));
        TaskManager.findTask(uid).ifPresent(task -> {
            if (angel.getTask() != task) {
                angel.setTask(task);
            }
        });
    }

    /** 按段发装备：苹果 / 药水 / 图腾 / 压缩盒 / 饰品 / 后段法术书 */
    private static void giveKits(EntityBulletAngel angel, ServerLevel level, int phase) {
        angel.setTotems(phase >= 2 ? 1 : 0);
        // R1516：1.20.1 不再给水桶/细雪桶——摔落伤害由 EntityBulletAngel 的 fall 免伤兜底；
        // 旧存档里 32 槽那盒桶也一并收走，否则「不再给予」对老档不生效。
        dropBucketBox(angel, 32);
        if (phase >= 5 && !hasBoxAt(angel, 31)) {
            putBox(angel, 31, list(amount(item("minecraft", "tnt"), 114514),
                    amount(item("minecraft", "fire_charge"), 114514),
                    // R1385：第 5 段起带床——数量照第 6 段重生锚那一档（114514）
                    amount(item("minecraft", "white_bed"), 114514)));
        }
        if (phase >= 3 && !hasBoxAt(angel, 30)) {
            putBox(angel, 30, list(amount(windCharge(), 114514)));
        }
        if (phase >= 6 && !hasBoxAt(angel, 29)) {
            putBox(angel, 29, list(amount(item("minecraft", "glowstone"), 114514),
                    amount(item("minecraft", "respawn_anchor"), 114514),
                    amount(item("minecraft", "end_crystal"), 114514),
                    amount(item("minecraft", "obsidian"), 114514)));
            put(angel, 28, creativeAmmoBox());
        }
        giveTrinkets(angel, phase);
        purgeTrinketsFromBag(angel);
        // R1364：7/8/9 三段都带同一本十二式法术书（空袭途中顺带施法）。
        // 优先 饰品栏外模 书格；放不进去就塞背包——主手永远留给加特林。
        if (phase >= 7) {
            giveCuriosBook(angel, level, phase);
            // R1859：万法皆通 1.9.x 的 SpellBookManager#initSpellBooks 只扫
            // EntityMaid#getAvailableInv(true)（背包 + 双手），**不扫 Curios**。
            // 书只放饰品栏时它的书单永远为空，castSpell 第一道早退就静默拒收。
            // 所以无论 Curios 是否放进去了，背包里都再保底一份（老版本同样认背包）。
            stashSpellbook(angel, level, phase);
        }
    }

    /** 背包里的保底法术书；只扫背包可用区（与法术模组 {@code getAvailableInv(true)} 同范围）。 */
    private static void stashSpellbook(EntityBulletAngel angel, ServerLevel level, int phase) {
        IItemHandler bag = inv(angel);
        int limit = Math.min(bag.getSlots(),
                angel.getMaidBackpackType().getAvailableMaxContainerIndex());
        for (int i = 0; i < limit; i++) {
            if (isCuriosBook(bag.getStackInSlot(i))) {
                // 包里已经有书：只让法术模组重扫一次书单。
                com.maidsmart.combat.MaidSpellCastCompat.refreshSpellBooks(angel);
                return;
            }
        }
        ItemStack book = spellbook(level, phase);
        if (!isCuriosBook(book)) {
            return;
        }
        for (int i = 0; i < limit; i++) {
            if (bag.getStackInSlot(i).m_41619_()) {
                put(angel, i, book);
                com.maidsmart.combat.MaidSpellCastCompat.refreshSpellBooks(angel);
                PromaidLog.log("枪弹天使", "法术书已放背包槽 " + i
                        + "（新万法只扫背包/主手），书单="
                        + com.maidsmart.combat.MaidSpellCastCompat.spellBookCount(angel));
                return;
            }
        }
        PromaidLog.log("枪弹天使", "背包没有空位放法术书（书单可能为空）");
    }

    /**
     * 饰品只应该待在女仆饰品栏里：背包（36 格）里如果还躺着饰品——
     * 旧版本发错的、玩家自己塞进去的——一律收走，避免「饰品全给到背包」的观感。
     * 判据直接用 女仆框架 自己的 {@code BaubleItemHandler#isItemValid}，女仆框架 原版饰品与
     * 权威血量饰品共用这一份登记表。
     */
    private static void purgeTrinketsFromBag(EntityBulletAngel angel) {
        ItemStackHandler bag = angel.getMaidInv();
        IItemHandlerModifiable mod = bag;
        BaubleItemHandler baubles = angel.getMaidBauble();
        int base = bag instanceof CompressionBoxMaidInv box ? box.baseSlots() : bag.getSlots();
        for (int i = 0; i < base && i < bag.getSlots(); i++) {
            ItemStack stack = bag.getStackInSlot(i);
            if (!stack.m_41619_() && baubles.isItemValid(0, stack)) {
                mod.setStackInSlot(i, ItemStack.f_41583_);
            }
        }
    }

    /**
     * 女仆饰品：清空 30 个饰品槽后按段位发放。
     * 1~7 段固定 3 件；8 段一次补齐 女仆框架 全部 7 件战斗饰品；
     * 9 段在 8 段基础上再叠权威血量的 21 件（7 + 21 = 28，留两格空位）。
     */
    private static void giveTrinkets(EntityBulletAngel angel, int phase) {
        BaubleItemHandler baubles = angel.getMaidBauble();
        for (int i = 0; i < baubles.getSlots(); i++) {
            if (!baubles.getStackInSlot(i).m_41619_()) {
                baubles.setStackInSlot(i, ItemStack.f_41583_);
            }
        }
        // R1974：玩家切磋一律不给弹射物保护（不受切磋保护总开关影响）；万法皆通仍按切磋保护开关。
        boolean playerDuel = angel.isPlayerDuel();
        boolean duel = AngelRules.duelProtectionFor(angel);
        if (phase < 8) {
            // R1469：第 1~7 段固定 3 件；第 8 段一次补齐全部 7 件。
            int slot = 0;
            for (int i = 0; i < TRINKETS.length && slot < 3 && slot < baubles.getSlots(); i++) {
                if (playerDuel && PROJECTILE_PROTECT.equals(TRINKETS[i])) {
                    continue;
                }
                ItemStack trinket = item("touhou_little_maid", TRINKETS[i]);
                if (!trinket.m_41619_()) {
                    baubles.setStackInSlot(slot++, trinket);
                }
            }
            return;
        }
        int slot = putAll(baubles, 0, "touhou_little_maid", TLM_TRINKETS,
                playerDuel ? PROJECTILE_PROTECT : null);
        if (phase >= 9) {
            putAll(baubles, slot, "touhou_little_maid_spell",
                    duel ? DUEL_MAIDSPELL_TRINKETS : MAIDSPELL_TRINKETS);
        }
    }

    /** 从 {@code slot} 起把一整套饰品塞进女仆饰品栏，返回下一个空槽位 */
    private static int putAll(BaubleItemHandler baubles, int slot, String namespace, String[] ids) {
        return putAll(baubles, slot, namespace, ids, null);
    }

    /** R1666：同上，可跳过一件（切磋不给弹射物保护） */
    private static int putAll(BaubleItemHandler baubles, int slot, String namespace,
                              String[] ids, String skipId) {
        for (String id : ids) {
            if (slot >= baubles.getSlots()) {
                return slot;
            }
            if (skipId != null && skipId.equals(id)) {
                continue;
            }
            ItemStack trinket = item(namespace, id);
            if (trinket.m_41619_() && "touhou_little_maid_spell".equals(namespace)) {
                trinket = item("maid_smart", AngelAddonSupport.fallbackTrinketPath(id));
            }
            if (!trinket.m_41619_()) {
                baubles.setStackInSlot(slot++, trinket);
            }
        }
        return slot;
    }

    /** R2017：优先原附属饰品，缺失时用内嵌贴图的同名内置替代品。 */
    private static ItemStack trinketItem(String id) {
        ItemStack nativeStack = item("touhou_little_maid_spell", id);
        return nativeStack.m_41619_()
                ? item("maid_smart", AngelAddonSupport.fallbackTrinketPath(id)) : nativeStack;
    }

    /** 收走她身上全部女仆饰品（收手 / 退场时） */
    public static void clearTrinkets(EntityBulletAngel angel) {
        BaubleItemHandler baubles = angel.getMaidBauble();
        for (int i = 0; i < baubles.getSlots(); i++) {
            if (!baubles.getStackInSlot(i).m_41619_()) {
                baubles.setStackInSlot(i, ItemStack.f_41583_);
            }
        }
    }

    /** R1974：玩家切磋期间禁止弹射物保护饰品留在饰品栏与背包（不受切磋保护总开关影响）。 */
    public static void stripDuelProjectileProtect(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        BaubleItemHandler baubles = angel.getMaidBauble();
        for (int i = 0; i < baubles.getSlots(); i++) {
            ItemStack stack = baubles.getStackInSlot(i);
            if (!stack.m_41619_() && isProjectileProtect(stack)) {
                baubles.setStackInSlot(i, ItemStack.f_41583_);
            }
        }
        ItemStackHandler bag = angel.getMaidInv();
        IItemHandlerModifiable mod = bag;
        int base = bag instanceof CompressionBoxMaidInv box ? box.baseSlots() : bag.getSlots();
        for (int i = 0; i < base && i < bag.getSlots(); i++) {
            ItemStack stack = bag.getStackInSlot(i);
            if (!stack.m_41619_() && isProjectileProtect(stack)) {
                mod.setStackInSlot(i, ItemStack.f_41583_);
            }
        }
    }

    /** R1974：外模把任务改成 idle/乞求后，战斗段按当前段位恢复应执行的任务。 */
    public static void restorePhaseTask(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        int phase = angel.getPhase().index();
        if (phase >= 1 && phase <= AngelRules.LAST_PHASE) {
            setTask(angel, phase);
        }
    }

    private static int trinketCount(EntityBulletAngel angel) {
        BaubleItemHandler baubles = angel.getMaidBauble();
        int used = 0;
        for (int i = 0; i < baubles.getSlots(); i++) {
            if (!baubles.getStackInSlot(i).m_41619_()) {
                used++;
            }
        }
        return used;
    }

    /** 36 格里被占用的格数（压缩盒本身算 1 格，盒内虚拟格不计） */
    private static int usedSlots(EntityBulletAngel angel) {
        ItemStackHandler bag = angel.getMaidInv();
        int base = bag instanceof CompressionBoxMaidInv box ? box.baseSlots() : bag.getSlots();
        int used = 0;
        for (int i = 0; i < base && i < bag.getSlots(); i++) {
            if (!bag.getStackInSlot(i).m_41619_()) {
                used++;
            }
        }
        return used;
    }

    /**
     * 收走上一段发的全部补给：只清真正的 36 格背包（压缩盒本身就住在这里，
     * 清掉即连它的虚拟 5 格一起失效）。{@code baseSlots()} 之后是盒内视图，
     * 绝不能往里写空栈——那会把盒子内容改坏。
     */
    private static void clearKits(EntityBulletAngel angel) {
        ItemStackHandler bag = angel.getMaidInv();
        int base = bag instanceof CompressionBoxMaidInv box ? box.baseSlots() : bag.getSlots();
        IItemHandlerModifiable mod = bag;
        for (int i = 0; i < base && i < bag.getSlots(); i++) {
            if (!bag.getStackInSlot(i).m_41619_()) {
                mod.setStackInSlot(i, ItemStack.f_41583_);
            }
        }
    }

    /**
     * R1444：本段主手每 20 拍「对表」。8/9 段实测出现过加特林被换成法术书，
     * R1631 又实测到 1 段主手被清成空手后一直空着——外部行为换走/清掉的装备
     * 不会被任何人换回来，这里兜底：主手与本段 {@link #weapon} 不是同一件时当场换回
     * （吟唱期间不动手，避免打断 ISS 的施法链）。
     */

    /** R1648：同一件枪还要同一个 GunId——加特林与附属枪都是 modern_kinetic_gun。 */
    private static boolean sameWeapon(ItemStack a, ItemStack b) {
        if (a.m_41619_() || b.m_41619_() || a.m_41720_() != b.m_41720_()) {
            return false;
        }
        if (!isGun(a)) {
            return true;
        }
        return a.m_41784_().m_128461_("GunId")
                .equals(b.m_41784_().m_128461_("GunId"));
    }

    /** R1719：主手对表也走 5 秒节流——外部容器秒取秒补能刷枪，限频后速度降两个数量级。 */
    private static final java.util.Map<java.util.UUID, Long> REASSERT_AT = new java.util.HashMap<>();

    public static void reassertWeapon(EntityBulletAngel angel, ServerLevel level) {
        long assertNow = level.m_46467_();
        Long lastAssert = REASSERT_AT.get(angel.m_20148_());
        if (lastAssert != null && assertNow - lastAssert < 100L) {
            return;
        }
        REASSERT_AT.put(angel.m_20148_(), assertNow);
        int phase = angel.combatStylePhase();
        if (phase < 1 || phase > AngelRules.LAST_PHASE) {
            return;
        }
        // 复活/入场/退场期间她主动清空全部装备，这里补回去会打断演出
        if (angel.isReviving() || angel.isIntro() || angel.isDying() || angel.isFarewell()) {
            return;
        }
        if (MaidSpellCastCompat.isCasting(angel)) {
            return;
        }
        boolean phase7Bow = usesPhase7Bow(phase);
        if (usesFrostwing(phase) && !phase7Bow) {
            AngelFrostwing.setActive(angel, true);
            if (!angel.m_21120_(InteractionHand.MAIN_HAND).m_41619_()) {
                angel.m_21008_(InteractionHand.MAIN_HAND, ItemStack.f_41583_);
            }
            if (!angel.m_21120_(InteractionHand.OFF_HAND).m_41619_()) {
                angel.m_21008_(InteractionHand.OFF_HAND, ItemStack.f_41583_);
            }
            return;
        }
        AngelFrostwing.setActive(angel, false);
        // R1667 / R1967：第 7 段的对表目标也得是弓，否则这里会把她手上的弓换回枪
        ItemStack expected = phase7Bow ? bowItem() : weapon(level, phase, angel.m_20148_());
        if (expected.m_41619_()) {
            return;
        }
        ItemStack now = angel.m_21120_(InteractionHand.MAIN_HAND);
        if (sameWeapon(now, expected)) {
            if (phase7Bow && !angel.m_21120_(InteractionHand.OFF_HAND).m_41619_()) {
                angel.m_21008_(InteractionHand.OFF_HAND, ItemStack.f_41583_);
            }
            return;
        }
        angel.m_21008_(InteractionHand.MAIN_HAND, expected);
        // R1768：盾牌全段常备——7 阶段持弓副手留空，避免盾牌抢拉弓动作
        angel.m_21008_(InteractionHand.OFF_HAND,
                phase7Bow ? ItemStack.f_41583_ : shield());
        PromaidLog.log("枪弹天使", "主手对表：" + (now.m_41619_() ? "空手" : now.m_41720_())
                + " → " + expected.m_41720_() + "（phase=" + phase + "）");
    }

    /** R1442：每段都塞一遍的增益药水（取最强/最长变体；隐身、迟缓等功能性/负面不做）。 */
    private static final String[] BUFF_POTIONS = {
            "strong_swiftness", "strong_strength", "strong_leaping",
            "strong_regeneration", "strong_healing", "long_water_breathing"
    };

    /** 补齐本段消耗品：苹果 / 治疗 / 再生 / 力量 / 烟花 / 全部增益药水 */
    private static void fill(EntityBulletAngel angel) {
        int phase = angel.getPhase().index();
        if (phase == 1) {
            topUp(angel, item("minecraft", "golden_apple"), 10);
            topUp(angel, potion("strong_swiftness"), 1);
            topUp(angel, potion("strong_healing"), 1);
        } else {
            topUp(angel, apple(), AngelSupplyPolicy.appleTarget(phase));
            topUp(angel, potion("strong_healing"), 5);
            topUp(angel, potion("strong_regeneration"), 5);
        }
        topUp(angel, potion("strong_strength"), 10);
        // R1442：每段把全部增益药水补一遍（喝掉后每 20 拍自动补货）
        for (String effect : BUFF_POTIONS) {
            topUpPotion(angel, effect, 1);
        }
        if (phase >= 4) {
            topUp(angel, firework(), 64);
        }
        // R1439：原版替代套的弹药。按主手实际武器补，而不是按段位猜——
        // 6~9 段缺 枪械外模 时主手统一是多重弩，同样需要箭。
        ItemStack held = angel.m_21120_(InteractionHand.MAIN_HAND);
        if (held.m_41720_() instanceof net.minecraft.world.item.CrossbowItem) {
            topUp(angel, arrow(), 64);
        } else if (held.m_41720_() instanceof net.minecraft.world.item.BowItem) {
            // R1667：切磋第 7 段的弓——箭管够，别让她打到一半空弦
            topUp(angel, arrow(), 192);
        }
    }

    /**
     * R1767：战斗中补给——烟花（空中补给三件套的燃料）会在一场长局里打空，
     * 打空之后她再也起不来。战斗段每秒回填一次到 64；箭矢按主手武器补。
     */
    public static void restockCombatSupplies(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        int phase = angel.getPhase().index();
        if (phase >= 4) {
            topUp(angel, firework(), 64);
        }
        ItemStack held = angel.m_21120_(InteractionHand.MAIN_HAND);
        if (held.m_41720_() instanceof net.minecraft.world.item.CrossbowItem) {
            topUp(angel, arrow(), 64);
        } else if (held.m_41720_() instanceof net.minecraft.world.item.BowItem) {
            topUp(angel, arrow(), 192);
        }
    }

    private static ItemStack potion(String effect) {
        ItemStack stack = item("minecraft", "potion");
        if (!stack.m_41619_()) {
            stack.m_41784_().m_128359_("Potion", "minecraft:" + effect);
        }
        return stack;
    }

    private static ItemStack riptideTrident(ServerLevel level) {
        // R2065：默认配装优先内置专武三叉戟（逆潮之戟 · 涅瑞尔）。
        ItemStack custom = item("maid_smart", AngelAddonSupport.CUSTOM_TRIDENT_PATH);
        if (!custom.m_41619_()) {
            return enchanted(custom);
        }
        ItemStack trident = enchanted(item("minecraft", "trident"));
        Enchantment riptide = ForgeRegistries.ENCHANTMENTS.getValue(new ResourceLocation("minecraft", "riptide"));
        if (riptide != null) {
            trident.m_41663_(riptide, 3);
        }
        return trident;
    }

    private static ItemStack taczGun(ServerLevel level, String gunId) {
        ItemStack gun = item("tacz", "modern_kinetic_gun");
        if (gun.m_41619_()) {
            return mace(level);
        }
        CompoundTag tag = gun.m_41784_();
        tag.m_128359_("GunId", gunId);
        tag.m_128379_("HasBulletInBarrel", true);
        tag.m_128405_("DummyAmmo", 9999);
        tag.m_128405_("MaxDummyAmmo", 9999);
        return gun;
    }

    private static ItemStack minigun(ServerLevel level) {
        ItemStack gun = taczGun(level, "tacz:minigun");
        if (gun.m_41619_()) {
            return gun;
        }
        // R1444：给加特林装枪口配件（消音器）——minigun 模型只有 MUZZLE 槽位
        //（refit_muzzle_view），配件 id 在默认枪包里，缺枪包时 枪械外模 会自行回退内置件。
        CompoundTag tag = gun.m_41784_();
        CompoundTag attachments = new CompoundTag();
        attachments.m_128359_("MUZZLE", "tacz:muzzle_silencer_phantom_s1");
        tag.m_128365_("Attachment", attachments);
        return gun;
    }

    private static ItemStack creativeAmmoBox() {
        ItemStack box = item("tacz", "ammo_box");
        if (!box.m_41619_()) {
            CompoundTag tag = box.m_41784_();
            tag.m_128379_("Creative", true);
            tag.m_128379_("AllTypeCreative", true);
            tag.m_128405_("AmmoCount", 9999);
        }
        return box;
    }

    /** R1359：手里是不是 枪械外模 枪（判断「掏出枪了」的副手盾牌规则） */
    private static boolean isGun(ItemStack stack) {
        if (stack.m_41619_()) {
            return false;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        return id != null && "tacz:modern_kinetic_gun".equals(id.toString());
    }

    private static ItemStack spellbook(ServerLevel level, int phase) {
        ItemStack book = item("irons_spellbooks", "netherite_spell_book");
        if (book.m_41619_()) {
            book = item("irons_spellbooks", "iron_spell_book");
        }
        if (book.m_41619_()) {
            book = item("maid_smart", AngelAddonSupport.FALLBACK_SPELL_BOOK_PATH);
        }
        if (book.m_41619_()) {
            return spear(level);
        }
        boolean fallbackBook = AngelAddonSupport.isFallbackSpellBook(book);
        // R1364：空白书写不了法术——把十二式与对应等级铭刻进去，后段空袭才有法术层
        int written = fallbackBook ? 0 : com.maidsmart.combat.MaidSpellBookKit.inscribe(book, phase);
        PromaidLog.log("枪弹天使", "法术书 phase=" + phase
                + (fallbackBook ? " 使用内置替代法术书+原生施法" : " 铭刻=" + written + " 条（十二式）"));
        return enchanted(book);
    }

    /** 第 4 段起：胸前挂一件不渲染、不掉耐久的鞘翅 */
    private static void setElytra(EntityBulletAngel angel, boolean wear) {
        ItemStack chest = angel.m_6844_(EquipmentSlot.CHEST);
        if (wear) {
            if (chest.m_41720_() instanceof net.minecraft.world.item.ElytraItem
                    || MaidFlightKit.isElytraLike(chest, angel)) {
                // R1860：原版鞘翅与模组「鞘翅胸甲」都保留原物，只加不可破坏并修满耐久。
                makeUnbreakable(chest);
                return;
            }
            angel.m_8061_(EquipmentSlot.CHEST, unbreakable(item("minecraft", "elytra")));
        } else if (chest.m_41720_() instanceof ElytraItem
                || MaidFlightKit.isElytraLike(chest, angel)) {
            angel.m_8061_(EquipmentSlot.CHEST, ItemStack.f_41583_);
        }
    }

    /**
     * R1860：把一件有耐久上限的物品标成不可破坏，并把当前耐久修满。
     *
     * <p>长期作战（尤其切磋 20 秒一轮、空袭动辄十几分钟）里武器/盾/枪/护甲/鞘翅
     * 都可能被打到耐久见底。需求方要求「天使的所有物品都不可破坏」——这里只处理
     * 真正有耐久上限的物品（{@code getMaxDamage() > 0}）；方块、食物、药水、图腾
     * 没有耐久，原样跳过。已带 Unbreakable 的不重复写 NBT。
     */
    public static void makeUnbreakable(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return;
        }
        if (stack.m_41776_() <= 0) {
            return;
        }
        CompoundTag tag = stack.m_41784_();
        if (!tag.m_128471_("Unbreakable")) {
            tag.m_128379_("Unbreakable", true);
        }
        if (stack.m_41773_() > 0) {
            stack.m_41721_(0);
        }
    }

    /** R1860：把她的全部装备与背包物品统一标成不可破坏（每 20 拍一次，开销很小）。 */
    public static void sweepUnbreakable(EntityBulletAngel angel) {
        if (angel == null) {
            return;
        }
        try {
            ItemStackHandler bag = angel.getMaidInv();
            for (int i = 0; i < bag.getSlots(); i++) {
                makeUnbreakable(bag.getStackInSlot(i));
            }
            BaubleItemHandler baubles = angel.getMaidBauble();
            for (int i = 0; i < baubles.getSlots(); i++) {
                makeUnbreakable(baubles.getStackInSlot(i));
            }
            IItemHandlerModifiable hands = (IItemHandlerModifiable) angel.getHandsInvWrapper();
            for (int i = 0; i < hands.getSlots(); i++) {
                makeUnbreakable(hands.getStackInSlot(i));
            }
            for (EquipmentSlot slot : EquipmentSlot.values()) {
                if (slot.m_20743_() == EquipmentSlot.Type.ARMOR) {
                    makeUnbreakable(angel.m_6844_(slot));
                }
            }
            ItemStackHandler taskInv = angel.getTaskInv();
            for (int i = 0; i < taskInv.getSlots(); i++) {
                makeUnbreakable(taskInv.getStackInSlot(i));
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("AngelLoadout.sweepUnbreakable", t);
        }
    }

    /** R1719：装备补发的节流——同一只 5 秒最多补一次。
     *  <p>补发是「按当前状态判缺件」的：外部容器秒取一次就能秒补一件（鞘翅 / 主手武器也一样），
     *  所以这里限频，把可刷速度压到原来的 1/100。 */
    private static final java.util.Map<java.util.UUID, Long> REPAIR_AT = new java.util.HashMap<>();

    /**
     * R1380：姿势缺件时的就地补发——只补"这一段该有的两件"：鞘翅（第 4 段起）与本段主手武器。
     * <p>与 {@link #apply} 的区别：不动背包 / 饰品 / 补给盒，不会把玩家塞给她的东西清掉，
     * 所以可以随时被看门狗调用。段位是 0 时什么都不做。
     */
    public static void repairPoseParts(EntityBulletAngel angel, ServerLevel level) {
        if (angel == null) {
            return;
        }
        long repairNow = level.m_46467_();
        Long lastRepair = REPAIR_AT.get(angel.m_20148_());
        if (lastRepair != null && repairNow - lastRepair < 100L) {
            return;
        }
        REPAIR_AT.put(angel.m_20148_(), repairNow);
        int phase = angel.getPhase().index();
        if (phase <= 0) {
            return;
        }
        try {
            setElytra(angel, phase >= 4);
            boolean phase7Bow = usesPhase7Bow(phase);
            if (usesFrostwing(phase) && !phase7Bow) {
                AngelFrostwing.setActive(angel, true);
                if (!angel.m_21120_(InteractionHand.MAIN_HAND).m_41619_()) {
                    angel.m_21008_(InteractionHand.MAIN_HAND, ItemStack.f_41583_);
                }
                if (!angel.m_21120_(InteractionHand.OFF_HAND).m_41619_()) {
                    angel.m_21008_(InteractionHand.OFF_HAND, ItemStack.f_41583_);
                }
                return;
            }
            AngelFrostwing.setActive(angel, false);
            if (angel.m_21120_(InteractionHand.MAIN_HAND).m_41619_()) {
                ItemStack main = phase7Bow ? bowItem() : weapon(level, phase, angel.m_20148_());
                angel.m_21008_(InteractionHand.MAIN_HAND, main);
                angel.m_21008_(InteractionHand.OFF_HAND,
                        phase7Bow || isGun(main) ? ItemStack.f_41583_ : shield());
            } else {
                // R1753：主手还在但副手盾掉过一次也能单独补回——旧版只修空主手，
                // 盾掉一次就整场没盾（R1667 / R1967：7 段对表弓副手留空，不补）
                ItemStack main = angel.m_21120_(InteractionHand.MAIN_HAND);
                if (phase7Bow) {
                    if (!angel.m_21120_(InteractionHand.OFF_HAND).m_41619_()) {
                        angel.m_21008_(InteractionHand.OFF_HAND, ItemStack.f_41583_);
                    }
                } else if (!isGun(main)
                        && angel.m_21120_(InteractionHand.OFF_HAND).m_41619_()) {
                    angel.m_21008_(InteractionHand.OFF_HAND, shield());
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("AngelLoadout", ignored);
        }
    }

    // ---------------------------------------------------------------- 物品

    private static ItemStack spear(ServerLevel level) {
        // R2044：默认配装优先内置移植长矛（破晓之矛 · 赫莱昂）。
        ItemStack custom = item("maid_smart", AngelAddonSupport.CUSTOM_SPEAR_PATH);
        if (!custom.m_41619_()) {
            return enchanted(custom);
        }
        ItemStack spear = SpearCoreCompat.iconStack();
        return enchanted(spear.m_41619_() ? item("minecraft", "trident") : spear.m_41777_());
    }

    /**
     * R1439：缺长矛核心时的替代**近战**武器——附魔下界合金剑。
     * <p>为什么不是三叉戟：长矛在 p1/p5 都是近战（p1 地面接敌、p5 近战空袭），
     * 而三叉戟会被 {@code MaidFlightKit.isRangedWeapon} 认成远程武器、被
     * {@code chargesUseSlot} 当成占使用槽的蓄力武器——p5 会从「近战空袭」滑成
     * 「远程空袭」，p1 的接战距离/走位也会跟着变。剑没有这些歧义。
     * <p>附魔走统一的 {@link #ENCHANTS}（锋利/横扫/火附/击退都已在内），不再重复叠加。
     */
    private static ItemStack blade(ServerLevel level) {
        return enchanted(item("minecraft", "netherite_sword"));
    }

    /** R1439：缺 枪械外模 时的「弹雨」替代——多重射击 + 快速装填的弩，弹药是普通箭 */
    private static ItemStack crossbow(ServerLevel level) {
        ItemStack stack = enchanted(item("minecraft", "crossbow"));
        enchantExtra(stack, "multishot", 1);
        enchantExtra(stack, "quick_charge", 3);
        return stack;
    }

    /** R1667 / R1967：第 7 段的满配弓（力量 V / 冲击 II / 无限 / 耐久 III；R2059 去火矢） */
    private static ItemStack bowItem() {
        // R2044：默认配装使用内置圣咏之弓（瑟弥雅），保留原有满配附魔。
        ItemStack custom = item("maid_smart", AngelAddonSupport.CUSTOM_BOW_PATH);
        ItemStack stack = enchanted(custom.m_41619_() ? item("minecraft", "bow") : custom);
        enchantExtra(stack, "power", 5);
        enchantExtra(stack, "punch", 2);
        enchantExtra(stack, "infinity", 1);
        enchantExtra(stack, "unbreaking", 3);
        return stack;
    }

    private static void enchantExtra(ItemStack stack, String id, int level) {
        if (stack.m_41619_()) {
            return;
        }
        Enchantment enchantment = ForgeRegistries.ENCHANTMENTS.getValue(
                new ResourceLocation("minecraft", id));
        if (enchantment != null
                && net.minecraft.world.item.enchantment.EnchantmentHelper.m_44843_(enchantment, stack) < level) {
            stack.m_41663_(enchantment, level);
        }
    }

    private static ItemStack arrow() {
        return item("minecraft", "arrow");
    }

    private static ItemStack mace(ServerLevel level) {
        // R2044：默认配装优先内置移植重锤（宣判之锤 · 迦铎尔）。
        ItemStack custom = item("maid_smart", AngelAddonSupport.CUSTOM_MACE_PATH);
        if (!custom.m_41619_()) {
            custom = enchanted(custom);
            if (ensureAttackDamage(custom)) {
                return custom;
            }
        }
        // 内置重锤缺失或属性不可用时，退回既有原版/移植重锤链。
        // R1439：优先原版重锤（1.21），1.20.1 没有时才用「试炼密室」移植版的 trials:mace。
        ItemStack mace = item("minecraft", "mace");
        if (mace.m_41619_()) {
            mace = item("trials", "mace");
        }
        if (mace.m_41619_()) {
            // R2017：缺 Trials 时优先用内嵌贴图的内置替代重锤；属性补不上再退标记斧。
            ItemStack fallback = enchanted(item("maid_smart", AngelAddonSupport.FALLBACK_MACE_PATH));
            if (!fallback.m_41619_() && ensureAttackDamage(fallback)) {
                return AngelAddonSupport.markFallbackMace(fallback);
            }
            return AngelAddonSupport.markFallbackMace(enchanted(item("minecraft", "netherite_axe")));
        }
        mace = enchanted(mace);
        if (!ensureAttackDamage(mace)) {
            // 移植重锤连属性都补不上（物品被别的模组换过/覆盖过）→ 用替代重锤/斧，绝不把
            // 「没有攻击力属性」的武器交给她（女仆框架 会判成没拿武器，目标每拍被清空）。
            PromaidLog.log("枪弹天使", "重锤属性不可用 → 改用内置替代重锤");
            ItemStack fallback = enchanted(item("maid_smart", AngelAddonSupport.FALLBACK_MACE_PATH));
            if (!fallback.m_41619_() && ensureAttackDamage(fallback)) {
                return AngelAddonSupport.markFallbackMace(fallback);
            }
            return AngelAddonSupport.markFallbackMace(enchanted(item("minecraft", "netherite_axe")));
        }
        return mace;
    }

    /** 1.20.1 的重锤来自 trials 移植；两个注册名都查一遍，判断这一段是不是替代套 */
    private static boolean hasMaceItem() {
        return AngelAddonSupport.hasNativeMace();
    }

    /**
     * R1439：当前任务认不认这把主手武器。
     * <p>女仆框架 的战斗任务各自覆写 {@code isWeapon}；认不出时 {@code StopAttackingIfTargetInvalid}
     * 每拍清 ATTACK_TARGET，表现就是站着不动。这里问的就是 女仆框架 自己那一条判据，
     * 不再另写一份「什么算武器」。
     */
    private static boolean weaponAccepted(EntityBulletAngel angel, ItemStack stack) {
        if (AngelFrostwing.isActive(angel)) {
            return true;
        }
        if (stack.m_41619_()) {
            return false;
        }
        try {
            if (angel.getTask() instanceof IAttackTask attackTask) {
                return attackTask.isWeapon(angel, stack);
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelLoadout.weaponAccepted", ignored);
        }
        return stack.m_41638_(EquipmentSlot.MAINHAND)
                .containsKey(net.minecraft.world.entity.ai.attributes.Attributes.f_22281_);
    }

    /**
     * 主手不被任务认成武器时的后备：只对**近战段**（1/3/4/5）生效，换成下界合金斧。
     * <p>为什么不覆盖 6~9：远程空袭任务的 {@code StopAttackingIfTargetInvalid} 用的是
     * 恒 false 谓词，武器认不认都不清目标；把空袭段换成近战斧反而会把远程改成近身。
     * 6~9 段主手统一是 枪械外模 加特林（缺 枪械外模 时退回多重弩），两者都走 {@code flight_ranged}。
     * 近战段则相反：女仆框架 的 {@code 攻击任务} 就是靠 {@code isWeapon} 维持目标，
     * 认不出会每拍清空——那才是「拿着重锤站着不动」的机制。
     */
    private static ItemStack verifyArmed(EntityBulletAngel angel, ServerLevel level, int phase, ItemStack main) {
        if (phase != 1 && phase != 3 && phase != 4 && phase != 5) {
            return main;
        }
        if (weaponAccepted(angel, main)) {
            return main;
        }
        ItemStack rescue = null;
        if ((phase == 3 || phase == 4) && !AngelAddonSupport.hasNativeMace()) {
            rescue = enchanted(item("maid_smart", AngelAddonSupport.FALLBACK_MACE_PATH));
            if (!rescue.m_41619_() && ensureAttackDamage(rescue)) {
                AngelAddonSupport.markFallbackMace(rescue);
            } else {
                rescue = AngelAddonSupport.markFallbackMace(
                        enchanted(item("minecraft", "netherite_axe")));
            }
        }
        if (rescue == null) {
            rescue = enchanted(item("minecraft", "netherite_axe"));
        }
        if (rescue.m_41619_()) {
            return main;
        }
        angel.m_21008_(InteractionHand.MAIN_HAND, rescue);
        angel.m_21008_(InteractionHand.OFF_HAND, isGun(rescue) ? ItemStack.f_41583_ : shield());
        PromaidLog.log("枪弹天使", "主手不被任务认作武器：" + main.m_41720_()
                + " → 换 " + rescue.m_41720_() + "（phase=" + phase + "）");
        return rescue;
    }

    /**
     * R1439：保证主手重锤真的带 ATTACK_DAMAGE。
     * <p>1.20.1 的 {@code ItemStack.m_41638_} 只要 NBT 里有 {@code AttributeModifiers}，
     * 就整份改用 NBT、不再读 {@code Item.m_7167_} 的默认表；移植重锤的攻击力会被盖掉，
     * 女仆框架 的 {@code 攻击任务.isWeapon} 判不出武器，目标每拍被清空 → 站着不动。
     * <p>已有 → true；缺 → 复制现有条目进 NBT，补一条攻击力并重读确认；
     * 仍缺 → false，由 {@link #mace} 换成下界合金斧。
     */
    private static boolean ensureAttackDamage(ItemStack stack) {
        try {
            var slot = EquipmentSlot.MAINHAND;
            var attr = net.minecraft.world.entity.ai.attributes.Attributes.f_22281_;
            if (stack.m_41638_(slot).containsKey(attr)) {
                return true;
            }
            // 先复制现有条目（可能是物品默认表，也可能是残缺的 NBT 覆盖表）
            for (var entry : new ArrayList<>(stack.m_41638_(slot).entries())) {
                stack.m_41643_(entry.getKey(), entry.getValue(), slot);
            }
            stack.m_41643_(attr,
                    new net.minecraft.world.entity.ai.attributes.AttributeModifier(
                            java.util.UUID.nameUUIDFromBytes(
                                    "promaid:mace_attack".getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                            "promaid_mace_attack", 8.0D,
                            net.minecraft.world.entity.ai.attributes.AttributeModifier.Operation.ADDITION),
                    slot);
            return stack.m_41638_(slot).containsKey(attr);
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelLoadout", ignored);
            return false;
        }
    }

    private static ItemStack shield() {
        // R1753：她的盾不可破坏——格挡吃耐久不会把盾吃没（盾丢失的源头之一）
        // R2106：换成守望之盾·萨赫利尔；注册表缺失时退回原版盾。
        ItemStack stack = item("maid_smart", "angel_shield");
        if (stack.m_41619_()) {
            stack = item("minecraft", "shield");
        }
        return unbreakable(enchanted(stack));
    }

    private static ItemStack apple() {
        return item("minecraft", "enchanted_golden_apple");
    }

    private static ItemStack windCharge() {
        ItemStack charge = item("trials", "wind_charge");
        if (!charge.m_41619_()) {
            return charge;
        }
        charge = item("minecraft", "wind_charge");
        if (!charge.m_41619_()) {
            return charge;
        }
        // R2017：缺 Trials 时优先用内嵌贴图的内置风弹；缺失再退标记雪球。
        ItemStack fallback = item("maid_smart", AngelAddonSupport.FALLBACK_WIND_CHARGE_PATH);
        if (!fallback.m_41619_()) {
            return AngelAddonSupport.markFallbackWindCharge(fallback);
        }
        return AngelAddonSupport.markFallbackWindCharge(item("minecraft", "snowball"));
    }

    private static ItemStack firework() {
        ItemStack rocket = item("minecraft", "firework_rocket");
        if (!rocket.m_41619_()) {
            CompoundTag fireworks = new CompoundTag();
            fireworks.m_128344_("Flight", (byte) 3);
            rocket.m_41784_().m_128365_("Fireworks", fireworks);
        }
        return rocket;
    }

    private static ItemStack item(String namespace, String path) {
        Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(namespace, path));
        return item == null ? ItemStack.f_41583_ : new ItemStack(item);
    }

    private static ItemStack amount(ItemStack stack, int count) {
        ItemStack copy = stack.m_41777_();
        if (!copy.m_41619_()) {
            copy.m_41764_(count);
        }
        return copy;
    }

    private static List<ItemStack> list(ItemStack... stacks) {
        List<ItemStack> result = new ArrayList<>();
        for (ItemStack stack : stacks) {
            if (!stack.m_41619_()) {
                result.add(stack);
            }
        }
        return result;
    }

    private static ItemStack unbreakable(ItemStack stack) {
        if (!stack.m_41619_()) {
            stack.m_41784_().m_128379_("Unbreakable", true);
        }
        return stack;
    }

    /**
     * R1631：这条附魔配不配这件物品。旧版把整张表无脑堆到每件武器上，弩也跟着拿到
     * 激流/忠诚/引雷/穿刺——带激流的弩会被 {@code MaidFlightKit.isRangedWeapon}
     * 判成近战（远程空袭直接瘫痪：不起飞、不开火）。三叉戟专属附魔只给三叉戟/长矛。
     */
    private static boolean enchantFits(ItemStack stack, String id) {
        net.minecraft.world.item.Item item = stack.m_41720_();
        switch (id) {
            case "riptide", "loyalty", "channeling", "impaling":
                if ("riptide".equals(id)
                        && com.maidsmart.combat.SpearCoreCompat.isFallbackSpear(stack)) {
                    return false;
                }
                return item instanceof net.minecraft.world.item.TridentItem
                        || com.maidsmart.combat.SpearCoreCompat.isSpear(stack);
            case "piercing":
                return item instanceof net.minecraft.world.item.CrossbowItem
                        || item instanceof net.minecraft.world.item.BowItem;
            default:
                return true;
        }
    }

    private static ItemStack enchanted(ItemStack stack) {
        if (stack.m_41619_()) {
            return stack;
        }
        if (com.maidsmart.combat.AngelWeaponEnchants.isAngelWeapon(stack)
                || com.maidsmart.combat.AngelWeaponEnchants.isShield(stack)) {
            com.maidsmart.combat.AngelWeaponEnchants.ensureFullEnchants(stack);
            return unbreakable(stack);
        }
        for (String[] entry : ENCHANTS) {
            Enchantment enchantment = ForgeRegistries.ENCHANTMENTS.getValue(
                    new ResourceLocation("minecraft", entry[0]));
            if (enchantment == null) {
                enchantment = ForgeRegistries.ENCHANTMENTS.getValue(
                        new ResourceLocation("trials", entry[0]));
            }
            if (enchantment != null && enchantFits(stack, entry[0])) {
                stack.m_41663_(enchantment, Integer.parseInt(entry[1]));
            }
        }
        return unbreakable(stack);
    }

    // ---------------------------------------------------------------- 背包

    private static IItemHandler inv(EntityBulletAngel angel) {
        return angel.getMaidInv();
    }

    private static boolean hasBoxAt(EntityBulletAngel angel, int slot) {
        IItemHandler bag = inv(angel);
        return slot < bag.getSlots() && CompressionBoxData.isBox(bag.getStackInSlot(slot));
    }

    private static void putBox(EntityBulletAngel angel, int slot, List<ItemStack> items) {
        ItemStackHandler bag = angel.getMaidInv();
        if (slot < 0 || slot >= bag.getSlots() || items.isEmpty()) {
            return;
        }
        ItemStack box = new ItemStack((ItemLike) ProMaidMod.COMPRESSION_BOX.get());
        CompressionBoxData.write(box, items);
        bag.setStackInSlot(slot, box);
    }

    /**
     * R1516：收走槽位上的「桶补给盒」——只认盒内非空格全是水桶/细雪桶的旧盒子，
     * 玩家自己放进去、混着别的物品的压缩盒一律不动。
     */
    private static void dropBucketBox(EntityBulletAngel angel, int slot) {
        ItemStackHandler bag = angel.getMaidInv();
        if (slot < 0 || slot >= bag.getSlots()) {
            return;
        }
        ItemStack box = bag.getStackInSlot(slot);
        if (!CompressionBoxData.isBox(box)) {
            return;
        }
        List<ItemStack> items = CompressionBoxData.read(box);
        boolean any = false;
        for (ItemStack stack : items) {
            if (stack == null || stack.m_41619_()) {
                continue;
            }
            ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
            String key = id == null ? "" : id.toString();
            if (!"minecraft:water_bucket".equals(key) && !"minecraft:powder_snow_bucket".equals(key)) {
                return;
            }
            any = true;
        }
        if (any) {
            bag.setStackInSlot(slot, ItemStack.f_41583_);
        }
    }

    private static void put(EntityBulletAngel angel, int slot, ItemStack stack) {
        if (stack.m_41619_()) {
            return;
        }
        ItemStackHandler bag = angel.getMaidInv();
        if (slot >= 0 && slot < bag.getSlots()) {
            bag.setStackInSlot(slot, stack);
        }
    }

    private static int count(EntityBulletAngel angel, ItemStack want) {
        IItemHandler bag = inv(angel);
        int total = 0;
        for (int i = 0; i < bag.getSlots(); i++) {
            ItemStack stack = bag.getStackInSlot(i);
            if (!stack.m_41619_() && stack.m_41720_() == want.m_41720_()) {
                total += stack.m_41613_();
            }
        }
        return total;
    }

    /** 把某样东西补到至少 {@code minimum} 个（整叠整叠地塞进 36 格） */
    private static void topUp(EntityBulletAngel angel, ItemStack want, int minimum) {
        if (want.m_41619_()) {
            return;
        }
        IItemHandler bag = inv(angel);
        int have = 0;
        for (int i = 0; i < bag.getSlots(); i++) {
            ItemStack stack = bag.getStackInSlot(i);
            if (!stack.m_41619_() && stack.m_41720_() == want.m_41720_()) {
                have += stack.m_41613_();
            }
        }
        int missing = minimum - have;
        while (missing > 0) {
            ItemStack batch = want.m_41777_();
            batch.m_41764_(Math.min(missing, batch.m_41741_()));
            int before = batch.m_41613_();
            for (int i = 0; i < bag.getSlots() && !batch.m_41619_(); i++) {
                batch = bag.insertItem(i, batch, false);
            }
            int added = before - batch.m_41613_();
            missing -= added;
            if (added <= 0) {
                break;
            }
        }
    }

    /**
     * R1442：按「药水效果」补货——同物品不同效果要分开算，不能用按物品的 {@link #topUp}。
     * 背包格塞不下时并进压缩盒的虚拟格；没有能装的盒子且有空格时，放一个新盒子。
     */
    private static void topUpPotion(EntityBulletAngel angel, String effect, int minimum) {
        ItemStack want = potion(effect);
        if (want.m_41619_()) {
            return;
        }
        int missing = minimum - countPotion(angel, want);
        if (missing <= 0) {
            return;
        }
        ItemStackHandler bag = angel.getMaidInv();
        while (missing > 0) {
            ItemStack batch = want.m_41777_();
            batch.m_41764_(1); // 药水在原版里不可堆叠，一格一支
            int before = batch.m_41613_();
            for (int i = 0; i < bag.getSlots() && !batch.m_41619_(); i++) {
                batch = bag.insertItem(i, batch, false);
            }
            int added = before - batch.m_41613_();
            if (added <= 0) {
                break;
            }
            missing -= added;
        }
        if (missing <= 0) {
            return;
        }
        int base = bag instanceof CompressionBoxMaidInv box ? box.baseSlots() : bag.getSlots();
        for (int i = 0; i < base && missing > 0; i++) {
            ItemStack slot = bag.getStackInSlot(i);
            if (!CompressionBoxData.isBox(slot)) {
                continue;
            }
            List<ItemStack> items = CompressionBoxData.read(slot);
            ItemStack left = CompressionBoxData.merge(items, want.m_41777_().m_255036_(missing));
            CompressionBoxData.write(slot, items);
            missing = left.m_41619_() ? 0 : left.m_41613_();
        }
        if (missing <= 0) {
            return;
        }
        for (int i = 0; i < base; i++) {
            if (!bag.getStackInSlot(i).m_41619_()) {
                continue;
            }
            ItemStack boxStack = new ItemStack((ItemLike) ProMaidMod.COMPRESSION_BOX.get());
            List<ItemStack> items = CompressionBoxData.empty();
            CompressionBoxData.merge(items, want.m_41777_().m_255036_(missing));
            CompressionBoxData.write(boxStack, items);
            bag.setStackInSlot(i, boxStack);
            return;
        }
    }

    /** 药水计数：同物品 + 同 Potion 效果才算同一支。 */
    private static int countPotion(EntityBulletAngel angel, ItemStack want) {
        IItemHandler bag = inv(angel);
        int total = 0;
        for (int i = 0; i < bag.getSlots(); i++) {
            ItemStack stack = bag.getStackInSlot(i);
            if (!stack.m_41619_() && ItemStack.m_150942_(stack, want)) {
                total += stack.m_41613_();
            }
        }
        return total;
    }

    /** 收手：清主副手、脱鞘翅、摘饰品、回待命任务；背包交给下一段清空 */
    public static void standDown(EntityBulletAngel angel) {
        AngelFrostwing.setActive(angel, false);
        AngelFrostwing.clear(angel);
        setElytra(angel, false);
        angel.m_21008_(InteractionHand.MAIN_HAND, ItemStack.f_41583_);
        angel.m_21008_(InteractionHand.OFF_HAND, ItemStack.f_41583_);
        TaskManager.findTask(TaskManager.getIdleTask().getUid())
                .ifPresent(task -> angel.setTask(task));
        angel.setTotems(0);
        // R1358：先摘书、再收槽位（顺序反了会把书挤在正要删掉的额外格里）
        clearCuriosBook(angel);
        clearTrinkets(angel);
        if (angel.m_9236_() instanceof ServerLevel) {
            clearKits(angel);
        }
    }

    // ---------------------------------------------------------------- 饰品栏外模（可选）

    /**
     * R1357：装了 **饰品栏外模 + 权威血量** 才把后段法术书放进 饰品栏外模 通用饰品栏。
     * 只装 饰品栏外模 时女仆身上并没有「魔法书栏位」（那是权威血量的 饰品栏外模 兼容给的），
     * 所以两个模组缺一个就整段跳过。女仆自己的饰品栏仍然只放 女仆框架 饰品。
     */
    private static boolean giveCuriosBook(EntityBulletAngel angel, ServerLevel level, int phase) {
        if (!ModList.get().isLoaded("curios") || !ModList.get().isLoaded("touhou_little_maid_spell")) {
            return false;
        }
        ItemStack book = spellbook(level, phase);
        if (!isCuriosBook(book)) {
            return false; // 没装法术外模时 spellbook() 会回退成长矛，别把长矛塞进饰品栏
        }
        try {
            // R1606：不再给 Curios 打「每个槽型 +1」的瞬时补丁——它只加在服务端，
            // 客户端槽数少 1：写书时 curios:sync_stack 越界、开女仆界面容器槽数对不上，都会崩客户端。
            // 书只往两边都存在的槽里放，放不进就走背包兜底。
            Object handler = curiosHandler(angel);
            if (handler == null) {
                PromaidLog.log("枪弹天使", "Curios 已装但这个实体没有通用饰品栏");
                return false;
            }
            Object curios = handler.getClass().getMethod("getCurios").invoke(handler);
            if (!(curios instanceof Map<?, ?> map)) {
                return false;
            }
            List<IItemHandler> others = new ArrayList<>();
            IItemHandler spellbookSlot = null;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                IItemHandler stacks = curiosStacks(entry.getValue());
                if (stacks == null) {
                    continue;
                }
                // 女仆框架 给女仆登记的 饰品栏外模 槽型里就有 spellbook 这一格（权威血量再 +1）
                if ("spellbook".equals(String.valueOf(entry.getKey()))) {
                    spellbookSlot = stacks;
                } else {
                    others.add(stacks);
                }
            }
            if (spellbookSlot != null && insertAnywhere(spellbookSlot, book)) {
                com.maidsmart.combat.MaidSpellCastCompat.refreshSpellBooks(angel);
                PromaidLog.log("枪弹天使", "Curios 通用栏：末段法术书已放入 spellbook 最后一格");
                return true;
            }
            // 没有 spellbook 槽型时，退回从最后一个槽型的最后一格往前找
            for (int h = others.size() - 1; h >= 0; h--) {
                if (insertAnywhere(others.get(h), book)) {
                    com.maidsmart.combat.MaidSpellCastCompat.refreshSpellBooks(angel);
                    PromaidLog.log("枪弹天使", "Curios 通用栏：末段法术书已放入最后一格");
                    return true;
                }
            }
            PromaidLog.log("枪弹天使", "Curios 通用栏没有能放法术书的槽位");
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelLoadout.curios", ignored);
        } finally {
            // R1858：书已经在槽位里时 insert 会失败，也必须让法术模组重扫一次书单。
            com.maidsmart.combat.MaidSpellCastCompat.refreshSpellBooks(angel);
        }
        return false;
    }

    /** 收手时把末段法术书从 饰品栏外模 通用栏摘掉（只认 CURIOS_BOOKS 里的两件） */
    private static void clearCuriosBook(EntityBulletAngel angel) {
        if (!ModList.get().isLoaded("curios") || !ModList.get().isLoaded("touhou_little_maid_spell")) {
            return;
        }
        try {
            Object handler = curiosHandler(angel);
            if (handler == null) {
                return;
            }
            Object curios = handler.getClass().getMethod("getCurios").invoke(handler);
            if (!(curios instanceof Map<?, ?> map)) {
                return;
            }
            for (Object stacksHandler : map.values()) {
                if (!(curiosStacks(stacksHandler) instanceof IItemHandlerModifiable mod)) {
                    continue;
                }
                boolean cleared = false;
                for (int i = 0; i < mod.getSlots(); i++) {
                    if (isCuriosBook(mod.getStackInSlot(i))) {
                        mod.setStackInSlot(i, ItemStack.f_41583_);
                        cleared = true;
                    }
                }
                if (cleared) {
                    com.maidsmart.combat.MaidSpellCastCompat.refreshSpellBooks(angel);
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("AngelLoadout.curios.clear", ignored);
        }
    }

    private static boolean isCuriosBook(ItemStack stack) {
        if (stack.m_41619_()) {
            return false;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        return id != null && CURIOS_BOOKS.contains(id.toString());
    }

    /** 饰品栏外模Api.get饰品栏外模Inventory(entity)：1.20.1 是 LazyOptional，1.21.1 是 Optional */
    private static Object curiosHandler(EntityBulletAngel angel) throws Exception {
        Class<?> api = Class.forName("top.theillusivec4.curios.api.CuriosApi");
        Object raw = api.getMethod("getCuriosInventory", LivingEntity.class).invoke(null, angel);
        if (raw instanceof Optional<?> optional) {
            return optional.orElse(null);
        }
        if (raw instanceof LazyOptional<?> lazy) {
            return lazy.resolve().orElse(null);
        }
        return raw;
    }

    /** 从 ICurioStacksHandler 取它的 IItemHandler（两个版本的取值方法名不同） */
    private static IItemHandler curiosStacks(Object stacksHandler) {
        if (stacksHandler == null) {
            return null;
        }
        for (String name : new String[]{"getStacks", "getStacksHandler"}) {
            try {
                Object stacks = stacksHandler.getClass().getMethod(name).invoke(stacksHandler);
                if (stacks instanceof IItemHandler handler) {
                    return handler;
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("AngelLoadout.curios.stacks", ignored);
            }
        }
        return null;
    }

    /** 从最后一格往前试着插（权威血量的额外格在末尾），插不进就落到最后一个空槽 */
    private static boolean insertAnywhere(IItemHandler stacks, ItemStack book) {
        for (int i = stacks.getSlots() - 1; i >= 0; i--) {
            ItemStack rest = stacks.insertItem(i, book.m_41777_(), true);
            if (rest.m_41619_()) {
                stacks.insertItem(i, book.m_41777_(), false);
                return true;
            }
        }
        if (stacks instanceof IItemHandlerModifiable mod) {
            for (int i = stacks.getSlots() - 1; i >= 0; i--) {
                if (stacks.getStackInSlot(i).m_41619_()) {
                    mod.setStackInSlot(i, book);
                    return true;
                }
            }
        }
        return false;
    }
}
