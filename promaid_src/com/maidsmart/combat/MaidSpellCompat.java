package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.api.task.IMaidTask;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.lang.reflect.Method;
import java.util.List;

/**
 * 【为什么需要它】该附属给女仆加了两个法术战斗任务
 * （`权威血量模组:spell_combat_melee` 近战法术 / `权威血量模组:spell_combat_far` 远程法术），
 * 而它们的 `isWeapon(maid, stack)` **恒返回 true**（javap 反汇编实证：方法体只有
 * `iconst_1; ireturn`）。我们所有"武器"判定都走"任务自带判据"（{@link CombatTaskCompat}），
 * 于是对这两个任务等于**万物皆武器**：
 * - 自动换武器：主手空/快坏时会把背包里**最高 DPS 的冷兵器**（剑/斧）塞进法术模式的主手；
 * - 自主参战：法术任务只凭"背包里任意一件非原版物品"就进候选池（早期内部三百七十九的兜底）——
 *   等于带个模组食物也算"会用魔法"。
 * 用户要求收紧：**必须保证女仆真的会用法术（随身带着法术装备）才开放切换，否则不进列表。**
 * 【软依赖】全部走反射 + 一次性缓存：附属没装 / 版本不符 → 所有判定恒 false，
 * 调用方按"没有法术任务"处理，行为与旧版完全一致（与 {@link GunCompat} 同一套路，
 * 不给本模组增加任何前置或硬链接）。
 * 【判据口径】 - "法术装备" = 附属自己认的法术书/法器（`ISpellBookProvider.isSpellBook`：法术外模的法术书、 新生魔艺的法器…）——法术本体就存在这些物品里（法术外模一本法术书 = 一个法术）， 所以"随身有法术装备"就是"学过法术、用得出法术"；**早期内部六百二十五 起再排掉 两个 provider**（`slashblade` 认拔刀剑、`youkaishomecoming` 认弹幕/激光/符卡——它们 本身就是武器、且各自已有专属战斗模式），见 {@link #spellProviderOf} 与配置 `combat.spellGearIgnore`。 - "会不会用法术" = 主手/副手/背包/饰品栏里有法术装备，或者附属自己的数据里已经有她的 法术书（各 provider 数据类 {@code get(uuid).getSpellBooks()} 非空——法术外模 / 新生魔艺 / Psi / 召唤术外模 / 魔法与技艺 / 电魔术 / 夜雀 / 拔刀剑，忽略表内的仍按武器算，见 {@link #DATA_PROVIDERS}）， 覆盖附属收进"末影口袋"等特殊位置的情况）。
 */
public final class MaidSpellCompat {
    /** 附属 modId（其 mods.toml 实证：女仆框架_spell） */
    private static final String MOD_ID = "touhou_little_maid_spell";
    /** 两个法术任务的 UID——注意附属的 namespace 用的是 权威血量模组，不是它的 modId */
    private static final ResourceLocation UID_MELEE = new ResourceLocation("maidspell:spell_combat_melee");
    private static final ResourceLocation UID_FAR = new ResourceLocation("maidspell:spell_combat_far");
    /** 类名兜底：附属换 UID / 以后新增法术任务时仍能命中（按包名前缀） */
    private static final String TASK_CLASS_PREFIX = "com.github.yimeng261.maidspell.task.SpellCombat";

    private static final String CLS_MANAGER = "com.github.yimeng261.maidspell.spell.manager.SpellBookManager";
    private static final String CLS_PROVIDER = "com.github.yimeng261.maidspell.api.ISpellBookProvider";
    private static final String CLS_DATA = "com.github.yimeng261.maidspell.api.IMaidSpellData";
    /**
     * 各法术前置的"女仆法术数据"类——每个 provider 一个：静态 {@code get(UUID)} 拿数据，
     * 再 {@code getSpellBooks()} 看书单（覆盖法术书被收进末影口袋等特殊位置的情况）。
     * 元素 = {provider id（与 {@code getLoadedMods()} 同一口径）, 数据类名}。
     * 早期内部一千〇一十六：表里是权威血量 1.9.x 两个平台 provider 表的并集
     * （Forge 有魔法与技艺/电魔术，Neo 有实用魔法）；本平台没有的类解析成 null 自动跳过。
     */
    private static final String[][] DATA_PROVIDERS = {
            {"irons_spellbooks", "com.github.yimeng261.maidspell.spell.data.MaidIronsSpellData"},
            {"ars_nouveau", "com.github.yimeng261.maidspell.spell.data.MaidArsNouveauSpellData"},
            {"psi", "com.github.yimeng261.maidspell.spell.data.MaidPsiSpellData"},
            {"goety", "com.github.yimeng261.maidspell.spell.data.MaidGoetySpellData"},
            {"usefulmagic", "com.github.yimeng261.maidspell.spell.data.MaidUsefulMagicSpellData"},
            {"mna", "com.github.yimeng261.maidspell.spell.data.MaidManaAndArtificeSpellData"},
            {"ebwizardry", "com.github.yimeng261.maidspell.spell.data.MaidWizardrySpellData"},
            {"youkaishomecoming", "com.github.yimeng261.maidspell.spell.data.MaidYHSpellData"},
            {"slashblade", "com.github.yimeng261.maidspell.spell.data.MaidSlashBladeData"},
    };

    private static boolean resolved;
    private static boolean present;
    private static Method mLoadedMods;    // static List<String> 法术管理器.getLoadedMods()
    private static Method mGetProvider;   // static ISpellBookProvider 法术管理器.getProvider(String)
    private static Method mIsSpellBook;   // boolean ISpellBookProvider.isSpellBook(ItemStack)
    private static Method mGetSpellBooks; // List<ItemStack> IMaidSpellData.getSpellBooks()
    private static Method[] mDataGet = new Method[0]; // static <Data> get(UUID)
    private static String[] mDataProvider = new String[0]; // 与 mDataGet 平行：provider id

    private MaidSpellCompat() {
    }

    /** 附属是否在场（不在场 → 本类所有判定恒 false） */
    public static boolean isLoaded() {
        try {
            return net.minecraftforge.fml.ModList.get().isLoaded(MOD_ID);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
            return false;
        }
    }

    /** 该任务是不是附属的"近战法术 / 远程法术"任务 */
    public static boolean isSpellTask(IMaidTask task) {
        if (task == null) {
            return false;
        }
        try {
            ResourceLocation uid = task.getUid();
            if (UID_MELEE.equals(uid) || UID_FAR.equals(uid)) {
                return true;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
        }
        try {
            return task.getClass().getName().startsWith(TASK_CLASS_PREFIX);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
            return false;
        }
    }

    /** 女仆当前任务是不是法术任务 */
    public static boolean isSpellTask(EntityMaid maid) {
        try {
            return maid != null && isSpellTask(maid.getTask());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
            return false;
        }
    }

    /**
     * 这件物品是不是"法术装备"（附属各 provider 认的法术书/法器）。
     * 附属没装 / 反射失败 / 命中的 provider 在忽略表里 → false。
     * 已整个停用（见 {@code MaidToolAutoEquip.ensureForTask}）。原因正是这个口径本身
     * ——附属认的"法术书"里有一类根本不是武器（召唤术外模 的聚晶袋就是袋子），
     * 按它换主手等于把玩家放的剑每 tick 换走。保留此方法只作口径定义与诊断用。
     */
    public static boolean isSpellWeapon(ItemStack stack) {
        return spellProviderOf(stack) != null;
    }

    /**
     * 这件物品命中了哪个附属 provider 的"法术装备"判定（没命中 / 被忽略 → null）。
     * 【忽略表，早期内部六百二十五】为什么不能"附属说什么就是什么"：附属把"法术装备"
     * 的定义交给各前置附属自己的 provider，而其中两个 provider 认的"法术装备"
     * **本身就是武器/投掷物**，且它们在 女仆框架 侧各自已有**专属战斗模式**（javap 反编译实证）：
     * - {@code slashblade}：{@code isSpellBook} = {@code item instanceof
     *   mods.flammpfeil.slashblade.item.ItemSlashBlade} → 拔刀剑； - {@code youkaishomecoming}：{@code instanceof DanmakuItem/LaserItem} 或附属自己的 符卡 → 弹幕/激光/符卡（女仆框架 原版任务里就有 {@code 女仆框架:danmaku_attack}）。 于是"背包里有把拔刀剑"＝"她带着法术书"：法术任务进候选池 →「模组任务优先让位」 再把原版任务挤掉 → 玩家看到的正是"我明明只给了她一把刀，她怎么自己切去法术了" （早期内部三百七十九 同款反馈再临）。默认把这两个 provider 排除在"法术装备"之外； 想还原旧口径就把 id 从配置 {@code combat.spellGearIgnore} 里删掉。
     */
    private static String spellProviderOf(ItemStack stack) {
        if (stack == null || stack.m_41619_() || !resolve()) {
            return null;
        }
        java.util.Set<String> ignore = ignoreProviders();
        try {
            Object mods = mLoadedMods.invoke(null);
            if (!(mods instanceof List<?> list)) {
                return null;
            }
            for (Object id : list) {
                if (!(id instanceof String s)) {
                    continue;
                }
                if (ignore.contains(s.trim().toLowerCase(java.util.Locale.ROOT))) {
                    continue; // 忽略表里的 provider：它认的"法术装备"本身是武器
                }
                Object provider = mGetProvider.invoke(null, s);
                if (provider == null) {
                    continue;
                }
                Object r = mIsSpellBook.invoke(provider, stack);
                if (r instanceof Boolean b && b) {
                    return s;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
        }
        return null;
    }

    /**
     * 忽略表（配置 {@code combat.spellGearIgnore}，默认 {@code slashblade, youkaishomecoming}）。
     * 与 {@link CombatModeTable} 同款缓存：缓存键就是配置内容本身（{@code equals} 比内容），
     * 面板/toml 一改自动重建，不需要失效逻辑；配置还没建好（极早期调用）→ 按默认两条处理。
     */
    private static volatile java.util.List<? extends String> cachedIgnoreRaw = null;
    private static volatile java.util.Set<String> cachedIgnore = java.util.Set.of();

    private static java.util.Set<String> ignoreProviders() {
        java.util.List<? extends String> raw;
        try {
            raw = com.maidsmart.config.MaidSmartConfig.COMBAT_SPELL_GEAR_IGNORE.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
            return java.util.Set.of("slashblade", "youkaishomecoming");
        }
        if (raw != null && raw.equals(cachedIgnoreRaw)) {
            return cachedIgnore;
        }
        java.util.Set<String> out = new java.util.TreeSet<>();
        if (raw != null) {
            for (String s : raw) {
                out.addAll(splitIgnore(s));
            }
        }
        cachedIgnoreRaw = raw;
        cachedIgnore = out;
        return out;
    }

    /** 一整串（逗号/顿号/空白分隔，大小写不计）→ provider id 列表；空 token 丢掉 */
    private static java.util.List<String> splitIgnore(String raw) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (raw == null) {
            return out;
        }
        for (String part : raw.split("[,，、\\s]+")) {
            String id = part.trim().toLowerCase(java.util.Locale.ROOT);
            if (!id.isEmpty() && !out.contains(id)) {
                out.add(id);
            }
        }
        return out;
    }

    /** 面板显示用：忽略表的规范写法（按字母序、逗号分隔） */
    public static String spellGearIgnorePretty() {
        return String.join(", ", ignoreProviders());
    }

    /** 面板输入框的一整串 → 规范列表（任何非空 token 都收；空串 = 清空忽略表 = 旧口径） */
    public static java.util.List<String> normalizeIgnoreList(String text) {
        return splitIgnore(text);
    }

    /** 女仆身上（主手/副手/背包/饰品栏）有没有法术装备 */
    public static boolean hasSpellGear(EntityMaid maid) {
        return gearDetail(maid) != null;
    }

    /**
     * 诊断用：让"法术闸门"放行的**第一件**东西，写成 {@code provider:物品注册名}
     * （{@code addon-data} = 随身没有、但附属数据里已经存着她的法术书）；什么都没放行 → null。
     * 只在 latest.log 的 {@code combat pools} 那条里露面——专门用来回答
     * "她明明没有法术书，为什么还会被切去法术模式"（答案会是比如
     * {@code slashblade:slashblade:slashblade}）。
     */
    public static String spellGearDetail(EntityMaid maid) {
        String hit = gearDetail(maid);
        if (hit != null) {
            return hit;
        }
        if (maid == null || !isLoaded()) {
            return null;
        }
        return addonDataHasSpellBook(maid) ? "addon-data" : null;
    }

    /** 她身上第一件命中"法术装备"的东西（provider:物品）；没有 → null */
    private static String gearDetail(EntityMaid maid) {
        if (maid == null || !isLoaded()) {
            return null;
        }
        try {
            String hit = weaponDetail(maid.m_21205_());
            if (hit != null) {
                return hit;
            }
            hit = weaponDetail(maid.m_21206_());
            if (hit != null) {
                return hit;
            }
            var inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                hit = weaponDetail(inv.getStackInSlot(i));
                if (hit != null) {
                    return hit;
                }
            }
            var bauble = maid.getMaidBauble();
            for (int i = 0; i < bauble.getSlots(); i++) {
                hit = weaponDetail(bauble.getStackInSlot(i));
                if (hit != null) {
                    return hit;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
        }
        return null;
    }

    /** 单件物品 → {@code provider:物品注册名}（没命中 / 被忽略表排除 → null） */
    private static String weaponDetail(ItemStack stack) {
        String provider = spellProviderOf(stack);
        if (provider == null) {
            return null;
        }
        try {
            return provider + ":" + net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(stack.m_41720_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
            return provider + ":?";
        }
    }

    /** R1634：专属槽位判定的单拍缓存（UUID → {tickCount, 结果}）。 */
    private static final java.util.Map<java.util.UUID, long[]> ADDON_BOOK_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** R1633：万法皆通的「法术射表」——附属口径里"坐下/骑乘也能施法"的唯一饰品。 */
    public static boolean hasRideCastBauble(EntityMaid maid) {
        if (maid == null) {
            return false;
        }
        try {
            var baubles = maid.getMaidBauble();
            for (int i = 0; i < baubles.getSlots(); i++) {
                ItemStack s = baubles.getStackInSlot(i);
                if (s.m_41619_()) {
                    continue;
                }
                if (com.maidsmart.angel.AngelAddonSupport.isFallbackTrinket(s, "spell_range_table")) {
                    return true;
                }
                net.minecraft.resources.ResourceLocation id =
                        net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(s.m_41720_());
                if (id != null
                        && "touhou_little_maid_spell".equals(id.m_135827_())
                        && "spell_range_table".equals(id.m_135815_())) {
                    return true;
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCompat.rideCastBauble", ignored);
        }
        return false;
    }

    /**
     * 女仆"用得出法术"吗——自动换武器/自主参战对法术任务的收紧闸门。
     * ① 随身有法术装备（主手/副手/背包/饰品栏）→ 会；② 或附属数据里已有她的法术书 → 会。
     */
    public static boolean maidHasSpells(EntityMaid maid) {
        if (maid == null || !isLoaded()) {
            return false;
        }
        if (hasSpellGear(maid)) {
            return true;
        }
        return addonDataHasSpellBook(maid);
    }

    /**
     * R1634：她的法术书在不在**万法自己的专属槽位**（附属数据 {@code IMaidSpellData.spellBooks}）。
     * 这是附属施法链路唯一真正读取的那份存储（javap：{@code ISpellBookProvider#castSpell} 开头就是
     * {@code getData(maid).getSpellBooks().isEmpty()} → 直接 return），主手/背包里的书它当场不看。
     * 【缓存一拍】每 tick 会被问好几次（激活 / 缺件 / 弹药 / 换装），别每次都去翻配置表。
     */
    public static boolean hasAddonSpellBook(EntityMaid maid) {
        if (maid == null || !isLoaded()) {
            return false;
        }
        int tick = maid.f_19797_;
        long[] hit = ADDON_BOOK_CACHE.get(maid.m_20148_());
        if (hit != null && hit[0] == tick) {
            return hit[1] != 0L;
        }
        boolean yes = addonDataHasSpellBook(maid);
        ADDON_BOOK_CACHE.put(maid.m_20148_(), new long[]{tick, yes ? 1L : 0L});
        return yes;
    }

    /** 附属自己的数据有没有她的法术书——R1634 起这就是"她会不会法术"的唯一来源。 */
    private static boolean addonDataHasSpellBook(EntityMaid maid) {
        if (!resolve() || mDataGet.length == 0) {
            return false;
        }
        try {
            java.util.UUID id = maid.m_20148_();
            java.util.Set<String> ignore = ignoreProviders();
            for (int i = 0; i < mDataGet.length; i++) {
                Method get = mDataGet[i];
                if (get == null) {
                    continue;
                }
                // 忽略表里的 provider（默认拔刀剑/夜雀）本身是武器，不按"会法术"算——
                // 与 hasSpellGear 的忽略口径保持一致，避免从数据这条后门绕回来。
                if (i < mDataProvider.length && ignore.contains(mDataProvider[i])) {
                    continue;
                }
                Object data = get.invoke(null, id);
                if (data == null) {
                    continue;
                }
                Object books = mGetSpellBooks.invoke(data);
                if (books instanceof List<?> l && !l.isEmpty()) {
                    return true;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
        }
        return false;
    }

    /**
     * 反射句柄一次性解析（含缓存）。任何一环失败 → present=false，之后每次直接短路 false，
     * 不再重复尝试（附属中途被卸载/热重载的极端情况也只会退化成"不认法术任务"）。
     */
    private static synchronized boolean resolve() {
        if (resolved) {
            return present;
        }
        resolved = true;
        try {
            ClassLoader cl = MaidSpellCompat.class.getClassLoader();
            Class<?> manager = Class.forName(CLS_MANAGER, false, cl);
            Class<?> provider = Class.forName(CLS_PROVIDER, false, cl);
            Class<?> data = Class.forName(CLS_DATA, false, cl);
            mLoadedMods = manager.getMethod("getLoadedMods");
            mGetProvider = manager.getMethod("getProvider", String.class);
            mIsSpellBook = provider.getMethod("isSpellBook", ItemStack.class);
            mGetSpellBooks = data.getMethod("getSpellBooks");
            mDataGet = new Method[DATA_PROVIDERS.length];
            mDataProvider = new String[DATA_PROVIDERS.length];
            for (int i = 0; i < DATA_PROVIDERS.length; i++) {
                mDataProvider[i] = DATA_PROVIDERS[i][0];
                try {
                    mDataGet[i] = Class.forName(DATA_PROVIDERS[i][1], false, cl)
                            .getMethod("get", java.util.UUID.class);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
                    mDataGet[i] = null; // 该前置魔法模组没装（附属只启用其中一部分）
                }
            }
            present = true;
            // 早期内部一千〇一十六：把它认到的法术前置记一行——新版本加/换魔法时，
            // 一眼能确认我们这边看到的是不是同一批（空袭的通用施法会自动跟随这份名单）。
            try {
                Object mods = mLoadedMods.invoke(null);
                if (mods instanceof List<?> l && !l.isEmpty()) {
                    java.util.List<String> names = new java.util.ArrayList<>();
                    for (Object o : l) {
                        names.add(String.valueOf(o));
                    }
                    com.maidsmart.tool.PromaidLog.log("法术兼容",
                            "法术前置已就绪：" + String.join(", ", names));
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCompat", ignored);
            present = false;
        }
        return present;
    }
}
