package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.fml.ModList;

import java.lang.reflect.Method;
import java.util.List;

/**
 * 《女仆框架：权威血量》（女仆框架法术外模，modid = 女仆框架_spell，
 * 作者 对方作者）的**软兼容层**——让女仆在空袭过程中顺带释放法术。
 * 【为什么走反射，不编译期依赖】本模组的既定口径是"只保留通用武器联动、不做第三方专属
 * 硬联动"（见 CHANGELOG 里删软联动那两条），已有先例 {@link GunCompat}（枪械）、
 * {@link SlashBladeCompat}（拔刀剑）都是"能调就调、调不到就当没有"。法术模组同理：
 * 没装 / 换版本 / 内部改名都不该让 Promaid 起不来。
 * 【法术模组的施法链路（1.8.4-neoforge **源码级实证**，2026-09-18；行号对应
 *   `Touhou-Little-Maid-Spell` 仓库 `origin/1.21` 分支）】
 * <pre>
 *   {任务行为}.tick → SimplifiedSpellCaster.melee_tick/far_tick
 *        → 法术管理器#castSpell(女仆基类)          ← 我们接的就是这一层
 *        → ISpellBookProvider#castSpell(maid)
 *        → 法术外模法术外模Provider.initiateCasting → actualCasting forceLookAtTarget → setupSpellTargetData → checkPreCastConditions → magicData.initiateCast(...) → onServerPreCast → setCasting(true) </pre> 我们反射调用的六个方法全部是**公开 API**，逐条对应源码： <ul> <li>{@code 法术管理器#getOrCreateManager(女仆基类)} / {@code #getProviders()} / {@code #stopAllCasting()}（{@code spell/manager/法术管理器.java}）；</li> <li>{@code ISpellBookProvider#setTarget(女仆基类, LivingEntity)} / {@code #castSpell(女仆基类)} / {@code #isCasting(女仆基类)}（{@code api/ISpellBookProvider.java}）。</li> </ul> {@code castSpell} 的内部口径（{@code 法术外模法术外模Provider#initiateCasting}）： **先滤掉冷却中与黑名单里的法术，再从剩下的里随机挑一个**——没有距离判定， 所以"施法距离"这一道闸必须由调用方自己把关（见下面第 3 条）。 续施法（吟唱推进 / 连续施法 / 冷却恢复）**不依赖任务**：法术模组自己挂在 女仆框架 的 {@code 女仆 tick 事件} 上每 tick 调 {@code 法术管理器#tick()}， 所以"她的任务是不是法术任务"对施法链路没有影响——我们在自己的空袭任务里调 {@code castSpell} 是完整合法用法。 【已实证的三条关键事实】 <ol> <li>**空中无门槛**：整个施法链路（provider / manager / ISS 侧）没有任何 isFallFlying / onGround / isPassenger 判定——鞘翅滑翔中照样能放；</li> <li>**不看主手**：ISS 路径只要求女仆身上（背包 / curios 饰品栏 / 主手任一）有 {@code ISpellContainer.isSpellContainer(item)} 为真的物品，法术书放在**饰品栏** 完全没问题（这也是需求方的口径：法术书不是武器、不进武器位）。 收集入口见 {@code 法术管理器#initSpellBooks}（扫 {@code maid.getAvailableInv(true)}： 主手 + 背包可用格）与 {@code 法术外模法术外模Provider#collectSpellsFrom饰品栏外模Slots} （扫 curios 饰品栏）。注：女仆框架 的"可用背包格"由背包等级决定 （{@code BackpackLevel}：无背包 6 / 小 12 / 中 24 / 大 36），所以背包里的书要放在**可用格**内；</li> <li>**没有法力**：女仆走的是自有 MagicData(false)，ISS 的 {@code AbstractSpell.canBeCastedBy}（查蓝）与 {@code castSpell}（扣蓝）都不在这条 链路上；她只剩"法术冷却 + 黑名单"两道闸——两者都在 {@code initiateCasting} 里判， 我们调 {@code castSpell} 时法术模组自己会筛掉冷却中的法术。</li> </ol> 【我们负责什么、不负责什么】 - 不负责：选哪个法术（法术模组从她所有法术书里随机挑一个不在冷却、不在黑名单的）、 吟唱推进、冷却计时、目标数据（{@code TargetEntityCastData} 等）——全交给它； - 负责：**什么时候发起一次施法**（空袭的相位 + 间隔 + 距离），以及把当前空袭目标 同步给法术模组（{@code setTarget}，它的 {@code forceLookAtTarget} 与 {@code setupSpellTargetData} 都读这份数据，不设就会出现"施法但没目标"）。 【一个必须知道的副作用】法术模组在吟唱期间**每 tick** 把女仆的朝向拧向目标 （{@code forceLookAtTarget} 直接写 yaw/pitch）。原版鞘翅滑翔的转向力来自视线方向 （{@code LivingEntity.travel} 的滑翔分支把水平速度往视线拽），而 女仆框架 的 {@code 女仆 tick 事件} 在 {@code 女仆基类.tick()} 里**早于** brain tick 发出 （女仆框架 源码 {@code entity/passive/女仆基类.java#tick}：第一行就 post 事件、 之后才 {@code super.tick()}），所以**吟唱期间我们的盘旋/爬升 朝向会被它覆盖**。空袭这边因此只在"本来就该面向目标"的相位发起施法（见 {@link MaidFlightCombatBehavior#tryCastSpell}），把这份副作用压到最小。
 */
public final class MaidSpellCastCompat {

    private MaidSpellCastCompat() {
    }

    /** 法术模组 modid（mods.toml 实证） */
    public static final String MOD_ID = "touhou_little_maid_spell";

    /** R1961/R2037：切磋中的天使两次施法最小间隔（200 tick = 10 秒），施法后至少等待 10 秒再施下一次。 */
    public static final long DUEL_ANGEL_SPELL_INTERVAL_TICKS = 200L;

    private static final String MANAGER_CLASS =
            "com.github.yimeng261.maidspell.spell.manager.SpellBookManager";
    private static final String PROVIDER_CLASS =
            "com.github.yimeng261.maidspell.api.ISpellBookProvider";

    /** 探针结果缓存：null = 还没探过（探针只在第一次调用时跑一次） */
    private static Boolean available;
    private static Method mGetOrCreateManager;
    private static Method mGetProviders;
    private static Method mStopAllCasting;
    private static Method mSetTarget;
    private static Method mCastSpell;
    private static Method mIsCasting;
    /** R1858：SpellBookManager#initSpellBooks(EntityMaid)——重新扫她的背包/饰品栏书单。 */
    private static Method mInitSpellBooks;

    /**
     * 法术模组是否可用（装了 + 反射探针拿齐了我们要用的那几个公开方法）。
     * 探针失败一次就永久返回 false，避免每 tick 抛异常刷屏。
     */
    public static boolean available() {
        if (available != null) {
            return available;
        }
        try {
            if (!ModList.get().isLoaded(MOD_ID)) {
                available = Boolean.FALSE;
                return false;
            }
            Class<?> manager = Class.forName(MANAGER_CLASS);
            Class<?> provider = Class.forName(PROVIDER_CLASS);
            // 参数类型都用编译期就有的 女仆框架/MC 类，反射拿到的 Method 可直接 invoke 任意子类实例
            mGetOrCreateManager = manager.getMethod("getOrCreateManager", EntityMaid.class);
            mGetProviders = manager.getMethod("getProviders");
            // 早期内部五百七十五【版本差异兜底，必须放在 try 里单独吞】：插件包 1.21.1-1.8.4 是
            // `stopAllCasting()`（无参），1.20.1-1.8.2 是 `stopAllCasting(女仆基类)`。
            // 旧版探针写死无参 → 1.20.1 上直接 NoSuchMethodException → **整层（顺带施法 +
            // 位移法术）被一起关掉**（用户实测现场："饰品栏装着烈焰冲锋的书也不起飞"，
            // 日志里就一行「探针失败，空袭法术层关闭」）。现在两种签名都认；都没有时
            // 只把"中止施法"降级为不可用（那是个可选能力），绝不拖垮整层。
            mStopAllCasting = null;
            try {
                mStopAllCasting = manager.getMethod("stopAllCasting");
            } catch (NoSuchMethodException e1) {
                try {
                    mStopAllCasting = manager.getMethod("stopAllCasting", EntityMaid.class);
                } catch (NoSuchMethodException ignored) {
                    // 两版都没有 → 中止施法不可用（其余能力照常）
                }
            }
            mSetTarget = provider.getMethod("setTarget", EntityMaid.class, LivingEntity.class);
            mCastSpell = provider.getMethod("castSpell", EntityMaid.class);
            mIsCasting = provider.getMethod("isCasting", EntityMaid.class);
            mInitSpellBooks = manager.getMethod("initSpellBooks", EntityMaid.class);
            available = Boolean.TRUE;
            com.maidsmart.tool.PromaidLog.log("法术兼容",
                    "Touhou Little Maid: Spell 已就绪（空袭可在飞行中顺带施法）");
        } catch (Throwable t) {
            available = Boolean.FALSE;
            com.maidsmart.tool.PromaidLog.log("法术兼容",
                    "Touhou Little Maid: Spell 探针失败，空袭法术层关闭：" + t);
        }
        return available;
    }

    /**
     * 发起一次施法（目标同步 + 交给法术模组自己挑法术）。
     * 【为什么不用它的 {@code SimplifiedSpellCaster.melee_tick/far_tick}】源码实证
     * （{@code spell/SimplifiedSpellCaster.java#executeCombat}）：那两个方法在
     * 放法术之外**还会替女仆挥一记 {@code doHurtTarget}**（近战档、MELEE_RANGE 内），
     * 而空袭的伤害结算有自己的口径（收翅俯冲那一记 + 无敌帧清零，见
     * {@code MaidFlightCombatBehavior.smashHit}）——多出来的这一挥会打乱那套命中判定。 需求也是"用默认武器的同时施法"，所以这里只触发**法术**这一半。 @return true = 已经向她下达了施法指令（不代表法术一定成立：法术模组会按 "有没有法术书 / 是不是在吟唱 / 冷却 / 黑名单"自己决定收不收）
     */
    /** R1953：确保女仆 MagicData 的 syncedSpellData 已初始化（否则 maidspell initiateCast 空指针）。 */
    private static void ensureSyncedSpellData(EntityMaid maid) {
        if (maid == null || !dashAvailable() || mMagicGetSyncedData == null
                || mDataGetMagicData == null || mMaidDataGetOrCreate == null) {
            return;
        }
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            Object magic = data == null ? null : mDataGetMagicData.invoke(data);
            if (magic != null) {
                mMagicGetSyncedData.invoke(magic);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.syncedSpellData", t);
        }
    }

    public static boolean castSpell(EntityMaid maid, LivingEntity target) {
        if (maid == null || target == null) {
            return false;
        }
        // R1793：被玩家法术打中后的 10 秒沉默——所有施法入口统一在这里挡掉
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel && angel.isSilenced()) {
            return false;
        }
        // R1798：格挡奖励停手窗口不发起施法（停手只停攻击，移动/索敌照常）
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel pauseAngel
                && pauseAngel.duelAttackPaused()) {
            return false;
        }
        // R1786：白名单内的魔女不是天使的施法目标——不把她的位置交给法术模组，
        // 避免锁定/自中心 AOE 以她为轴心。玩家女仆不受这条限制。
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel
                && com.maidsmart.angel.AngelRules.isWitchImmune(target)) {
            return false;
        }
        // R2017：万法皆通不可用时，天使改走内置原生施法引擎（同一套 8 式结算）。
        if (!available()) {
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                    && hasSpellBook(maid)
                    && angel.level() instanceof net.minecraft.server.level.ServerLevel server) {
                return com.maidsmart.angel.AngelNativeSpells.castRandom(server, angel, target);
            }
            return false;
        }
        try {
            ensureSyncedSpellData(maid);
            Object manager = mGetOrCreateManager.invoke(null, maid);
            if (manager == null) {
                return false;
            }
            Object providers = mGetProviders.invoke(manager);
            if (providers instanceof List<?> list) {
                for (Object provider : list) {
                    if (provider == null) {
                        continue;
                    }
                    // 目标必须先同步：它的 forceLookAtTarget / setupSpellTargetData 读的都是这份
                    mSetTarget.invoke(provider, maid, target);
                    mCastSpell.invoke(provider, maid);
                    // R1729：这一发允许锁定玩家（默认只有白名单法术可以）
                    allowPlayerTarget(maid);
                }
                return true;
            }
            return false;
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", t); return false;
        }
    }

    // ================= R1666：她到底有没有书 =================

    /**
     * R1666：她身上（背包 / 饰品栏 / 主手）到底有没有法术书。
     * 法术模组 {@code initiateCasting} 的第一道早退就是书单为空——它会静默拒收，
     * 而 {@link #castSpell} 只要拿到 provider 就返回 true。于是"指令已下达"被当成
     * "她施法了"：日志照打、魔法补伤照算，玩家看到没施法却掉血（第 4 段天启羽化
     * 本来没配法术书，实机就是这样掉的血）。读不到书单时返回 true，保持旧行为。
     */
    public static boolean hasSpellBook(EntityMaid maid) {
        if (maid == null) {
            return false;
        }
        // R2017：万法皆通缺失时以背包里的内置替代法术书为准。
        if (!available()) {
            return maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                    && com.maidsmart.angel.AngelAddonSupport.hasFallbackSpellBook(angel);
        }
        // 书单句柄由位移法术探针一并拿到（不另开新探针）；探针没就绪 → 按旧口径放行
        if (!dashAvailable()) {
            return true;
        }
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            Object books = data == null ? null : mGetSpellBooks.invoke(data);
            if (!(books instanceof List<?> list)) {
                return true;
            }
            for (Object book : list) {
                if (book instanceof net.minecraft.world.item.ItemStack stack && !stack.isEmpty()) {
                    return true;
                }
            }
            return false;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", t);
            return true;
        }
    }

    /**
     * R1858：本模组把法术书直接塞进 Curios 时，法术模组收不到装备事件，它自己的书单
     * 仍是空的（castSpell 会静默 early-return）。这里让它按当前背包/饰品栏重扫一次。
     */
    public static void refreshSpellBooks(EntityMaid maid) {
        if (maid == null || !available() || mInitSpellBooks == null) {
            return;
        }
        try {
            Object manager = mGetOrCreateManager.invoke(null, maid);
            if (manager != null) {
                mInitSpellBooks.invoke(manager, maid);
            }
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", t);
        }
    }

    /** R1858：诊断用——法术书条数；-1 = 位移探针不可用（不能据此判空）。 */
    public static int spellBookCount(EntityMaid maid) {
        if (maid == null) {
            return -1;
        }
        if (!available()) {
            return maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                    ? com.maidsmart.angel.AngelAddonSupport.countFallbackSpellBooks(angel) : 0;
        }
        if (!dashAvailable()) {
            return -1;
        }
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            Object books = data == null ? null : mGetSpellBooks.invoke(data);
            return books instanceof java.util.List<?> list ? list.size() : -1;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", t);
            return -1;
        }
    }

    // ================= R1634：扫帚模式的骑乘施法 =================

    /** R1634：每只女仆下一次可发起施法的时刻（扫帚与空袭各一张表，两边的节奏互不干扰）。 */
    private static final java.util.Map<java.util.UUID, Long> RIDE_NEXT =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** R1634：扫帚施法日志限频。 */
    private static final java.util.Map<java.util.UUID, Long> RIDE_LAST_LOG =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long RIDE_LOG_INTERVAL = 100L;

    /**
     * R1634：扫帚模式里顺带施法——走与空袭**同一条**通道（{@link #castSpell}），闸门也同款：
     * 总开关 / 间隔 / 3D 距离 / 视线。**不看任务、不看坐骑**：附属的 castSpell 只读它自己那份
     * 法术书数据（javap 实证：{@code getSpellBooks().isEmpty()} 就直接 return，没有
     * isPassenger 与主手门槛），所以在扫帚上施法本身就是合法用法。
     * @return true = 这一拍向她下达了施法指令（成不成立由附属按冷却/黑名单自己决定）
     */
    public static boolean tryCastInRide(EntityMaid maid, LivingEntity target, long gameTime) {
        // R1635：骑乘施法只在「带法术射表 + 专属槽位有书」时成立——没有射表就不认，
        // 与附属自己 isRidePoseSpellcastingEnabled 的口径一致（扫帚上也不能例外）。
        if (maid == null || target == null || !target.isAlive() || !available()
                || !MaidBroomKit.isSpellCaster(maid)) {
            return false;
        }
        if (!com.maidsmart.config.MaidSmartConfig.COMBAT_FLIGHT_SPELL_CAST.get()) {
            return false;
        }
        java.util.UUID id = maid.getUUID();
        boolean isAngel = maid instanceof com.maidsmart.angel.EntityBulletAngel;
        boolean duelAngel = isAngel
                && com.maidsmart.angel.AngelRules.duelProtectionFor(
                (com.maidsmart.angel.EntityBulletAngel) maid);
        long castInterval = duelAngel
                ? DUEL_ANGEL_SPELL_INTERVAL_TICKS
                : com.maidsmart.config.MaidSmartConfig.COMBAT_FLIGHT_SPELL_CAST_INTERVAL.get();
        if (isAngel && isCasting(maid)) {
            if (duelAngel) {
                RIDE_NEXT.put(id, gameTime + castInterval);
            }
            return false;
        }
        if (gameTime < RIDE_NEXT.getOrDefault(id, 0L)) {
            return false;
        }
        double range = com.maidsmart.config.MaidSmartConfig.COMBAT_FLIGHT_SPELL_CAST_RANGE.get();
        if (maid.distanceToSqr(target) > range * range) {
            return false;
        }
        if (!SelfPreservationBehavior.hasSight(maid, target)) {
            return false;
        }
        if (!castSpell(maid, target)) {
            return false;
        }
        RIDE_NEXT.put(id, gameTime + castInterval);
        if (gameTime - RIDE_LAST_LOG.getOrDefault(id, Long.MIN_VALUE / 2) >= RIDE_LOG_INTERVAL) {
            RIDE_LAST_LOG.put(id, gameTime);
            com.maidsmart.tool.PromaidLog.log("扫帚·法术",
                    com.maidsmart.tool.PromaidLog.nameOf(maid) + " 骑乘施法（目标 "
                            + String.format(java.util.Locale.ROOT, "%.1f",
                                    Math.sqrt(maid.distanceToSqr(target))) + " 格）");
        }
        return true;
    }

    /** 她是不是正在吟唱/施法（空袭据此决定"这轮先别俯冲，让她把法术放完"） */
    public static boolean isCasting(EntityMaid maid) {
        if (maid == null) {
            return false;
        }
        if (!available()) {
            return maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                    && com.maidsmart.angel.AngelNativeSpells.isCasting(angel);
        }
        try {
            Object manager = mGetOrCreateManager.invoke(null, maid);
            Object providers = manager == null ? null : mGetProviders.invoke(manager);
            if (providers instanceof List<?> list) {
                for (Object provider : list) {
                    if (provider != null && Boolean.TRUE.equals(mIsCasting.invoke(provider, maid))) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
        }
        return false;
    }


    /**
     * R2065：切磋 6~8 段进入阶段时，把她的全部法术强制推入冷却（而不是满额/开局全亮）。
     * 先枚举她当前书单里的每一个法术并按各自冷却写回；随后用天使圣咏八式兜底，
     * 保证书单尚未同步时也不会漏掉。
     * @return 实际写入冷却的条数
     */
    public static int forceAngelSpellsOnCooldown(EntityMaid maid) {
        if (maid == null || !dashAvailable()) {
            return 0;
        }
        int applied = 0;
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            if (data == null) {
                return 0;
            }
            java.util.Set<String> ids = new java.util.LinkedHashSet<>();
            try {
                Object books = mGetSpellBooks.invoke(data);
                if (books instanceof java.util.List<?> list) {
                    for (Object book : list) {
                        if (!(book instanceof net.minecraft.world.item.ItemStack stack) || stack.isEmpty()) {
                            continue;
                        }
                        Object container = mContainerGet.invoke(null, stack);
                        Object slots = container == null ? null : mContainerGetActiveSpells.invoke(container);
                        if (!(slots instanceof java.util.List<?> slotList)) {
                            continue;
                        }
                        for (Object slot : slotList) {
                            if (slot == null) {
                                continue;
                            }
                            Object spell = mSlotGetSpell.invoke(slot);
                            if (spell == null) {
                                continue;
                            }
                            Object idObj = mSpellGetId.invoke(spell);
                            if (idObj instanceof String sid && !sid.isBlank()) {
                                ids.add(sid);
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.forceAngelSpellsOnCooldown.books", ignored);
            }
            for (String raw : AngelSpellSchool.spellIds()) {
                ids.add("maid_smart:" + raw);
            }
            for (String id : ids) {
                int cd = 0;
                if (id.startsWith("maid_smart:")) {
                    cd = AngelSpellSchool.cooldownTicks(id.substring("maid_smart:".length()));
                }
                if (cd <= 0) {
                    cd = spellCooldownTicks(id);
                }
                cd = Math.max(20, cd);
                try {
                    mDataSetSpellCooldown.invoke(data, id, cd, maid);
                    applied++;
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.forceAngelSpellsOnCooldown.set", ignored);
                }
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.forceAngelSpellsOnCooldown", ignored);
        }
        return applied;
    }

    // ================= 早期内部五百七十二：位移类法术（冲刺加速 / 平地起飞） =================
    // 【需求】位移类法术（如法术外模的 `法术外模:burning_dash`「烈焰冲锋」）也用起来：
    // ① **飞行途中加速**；② **平地起飞**（没有烟花也能上天）。
    // 【机制（ISS 源码实证，两条都是 CastType.INSTANT，直接改施法者速度）】
    // - `BurningDashSpell#onCast`：`entity.setDeltaMovement(旧速度 + 前向脉冲)`——**沿视线方向**冲刺；
    // - `AscensionSpell#onCast`：`motion = 视线水平分量 + (0,5,0)`（再 ×0.125）加进速度——**给向上初速**。
    // 也就是说：法术自己会推她，我们只负责"什么时候放、放之前把朝向摆对"。
    // 【为什么不用 castSpell（随机法术）】那条路径从她书里**随机**挑一个不在冷却的法术， 拿来当"冲刺"用不成立（可能放出一个火球）。所以这里走**指定法术**的施法路径—— 与法术模组自己的 `/权威血量模组 iron_cast <spell> [level]` 命令同一套序列（见 `MaidSpellCommand#castSpellOnMaid`），只是我们全程走反射保持软依赖。 【一个必须知道的坑】法术模组的 `actualCasting` 会先 `forceLookAtTarget`（把朝向拧向 它的 data.target）再施法。**起飞那一枪会因此被掰平**（`AscensionSpell` 取的是 `getLookAngle()`，朝向一平就变成了"向前扑"而不是"窜上天"）。所以起飞前我们 **把它的目标清空**（`setTarget(maid, null)` → `forceLookAtTarget` 里 target==null 直接跳过）， 自己把俯仰角摆到抬头；冲刺那一枪则照常让它对着目标（方向一致，不冲突）。

    /** 早期内部五百七十二：「提供高度」的位移法术默认表——用于**起飞**与**补高**。
     *  ascension（升腾）自带 80 tick 悬浮效果，是"平地起飞并爬上去"的主力；
     *  burning_dash（烈焰冲锋）沿视线冲刺且垂直分量保留、站地上时还会先抬高 1.5 格，
     *  所以**抬头瞄着放也能顶一下**（但只跳得动一下，没有持续升力）——放进来是为了
     *  "只带烈焰冲锋的女仆也能起飞"（默认表顺序 = 优先级，见 findDashSpell）。 */
    public static final String[] DEFAULT_CLIMB_SPELLS = {
            "irons_spellbooks:ascension",
            "irons_spellbooks:burning_dash",
    };
    /** 早期内部五百七十二：「提供速度」的位移法术默认表——用于**飞行加速**（沿视线冲刺） */
    public static final String[] DEFAULT_BOOST_SPELLS = {
            "irons_spellbooks:burning_dash",
    };

    /**
     * 【为什么提到兼容层】原先取这张表的代码只在空袭里（{@code MaidFlightCombatBehavior
     * .climbSpellIds}），飞行跟随也要用同一张表——表面上是"两处各写四行"，实际的风险在**兜底**：
     * 配置读不出来时回落到 {@link #DEFAULT_CLIMB_SPELLS} 这一步若各写一份，改默认表就会出现
     * "空袭认、飞行跟随不认"的分裂。表只有一份（{@code combat.flightDashClimbSpells}），
     * 取法也只能有一份。空袭那边现在只是转发到这里（行为一字不变）。
     */
    public static String[] climbSpellIds() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_FLIGHT_DASH_CLIMB_SPELLS.get()
                    .toArray(new String[0]);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
            return DEFAULT_CLIMB_SPELLS;
        }
    }

    /**
     * 早期内部六百一十三：按她书里**铭刻的等级**施法，读不到就用
     * {@link #DASH_SPELL_FALLBACK_LEVEL}（与空袭 {@code dashSpellLevel} 完全同口径——
     * 冲量随等级走，见 {@link #spellLevelInBooks} 的注释）。
     */
    public static int spellLevelOrDefault(EntityMaid maid, String spellId) {
        int lvl = spellLevelInBooks(maid, spellId);
        return lvl > 0 ? lvl : DASH_SPELL_FALLBACK_LEVEL;
    }

    /**
     * 早期内部六百一十四【取自粉丝 外模作者 的「鞘翅赶路」分支】：取「提供速度」的法术 id 表。
     *
     * 【为什么提到这里（与 {@link #climbSpellIds} 同一理由）】原先这张表只写在
     * {@code MaidFlightCombatBehavior.boostSpellIds} 里；本批要给两张表都做"id 认不出来"的诊断
     * （见 {@link #checkSpellTables}），诊断若各自读一次配置，就会出现"诊断读的是 A、施法读的是 B"。
     * 空袭那边现在只转发到这里（行为一字不变）。
     */
    public static String[] boostSpellIds() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_FLIGHT_DASH_BOOST_SPELLS.get()
                    .toArray(new String[0]);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
            return DEFAULT_BOOST_SPELLS;
        }
    }

    /** 已经报过"认不出这个 id"的法术（避免每 tick 刷屏） */
    private static final java.util.Set<String> WARNED_IDS = new java.util.HashSet<>();

    /**
     * 「鞘翅赶路」分支，两树的接入口径由本类统一）。
     * 【为什么需要】id 写错（少个 s、写成 {@code irons_spellbook:} 少了复数、或者照抄了别的模组
     * 的名字）时，表现是"这张表里排第一的法术永远不被使用、只有第二个在工作"——极难自查：
     * 挑法术的链路对认不出的 id 只是"跳过"，一声不响。这里在每次挑法术之前顺手校验一遍，
     * 认不出的报一条 {@code [法术兼容]} 日志（同一个 id 只报一次）。
     * 【判定口径（这条是粉丝用字节码钉出来的）】ISS 的 {@code SpellRegistry.getSpell} 对未知 id **不返回 null**，而是返回共享的 {@code noneSpell} 实例——所以"判 null"永远不会触发。 改判"**解析回来的法术 id 与请求的 id 不一致** = 这个 id 认不出来"（本仓 {@link #spellLevelInBooks} 早就在用同一个判据挑她书里的法术）。
     */
    public static void warnUnknownSpellIds(String[] ids) {
        if (ids == null || !dashAvailable()) {
            return;
        }
        for (String id : ids) {
            if (id == null || id.isBlank() || WARNED_IDS.contains(id)) {
                continue;
            }
            try {
                Object spell = mSpellRegistryGetSpell.invoke(null,
                        net.minecraft.resources.ResourceLocation.parse(id));
                if (spell == null || !id.equals(String.valueOf(mSpellGetId.invoke(spell)))) {
                    WARNED_IDS.add(id);
                    com.maidsmart.tool.PromaidLog.log("法术兼容",
                            "配置里的法术 id 认不出来，已被跳过：" + id
                                    + "（检查拼写；ISS 的命名空间是 irons_spellbooks:，复数 s）");
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
                WARNED_IDS.add(id);
                com.maidsmart.tool.PromaidLog.log("法术兼容",
                        "配置里的法术 id 认不出来，已被跳过：" + id + "（检查拼写）");
            }
        }
    }

    /**
     * 早期内部六百一十四：给**两张法术表**都跑一遍 {@link #warnUnknownSpellIds}。
     *
     * 调用点就是"要挑法术"的那几处（空袭的起飞/补高、飞行跟随的补推）：一共两处出口，
     * 每次都是常数级开销（{@link #WARNED_IDS} 命中即返回），比在配置加载时挂钩子稳当
     * ——面板改配置不需要重启，这里下次挑法术就跟得上。
     */
    public static void checkSpellTables() {
        warnUnknownSpellIds(climbSpellIds());
        warnUnknownSpellIds(boostSpellIds());
    }
    /**
     * 位移法术的**兜底等级**——只在读不到书里铭刻等级时使用（正常路径见
     * {@link #spellLevelInBooks}）。
     *
     * 【纠错：等级确实影响冲量】本常量旁边原来写着"1 级足够、等级只影响伤害"——**那是错的**：
     * 烈焰冲锋的冲量系数就是 `(15 + 法术强度) / 12`（1 级 1.33、10 级 2.08），
     * 升腾的强度也进它自己的公式。所以正常路径一律按书里铭刻的等级放，这个常量只是兜底。
     */
    public static final int DASH_SPELL_FALLBACK_LEVEL = 1;

    private static Class<?> cMaidData;
    private static Method mMaidDataGetOrCreate;
    private static Method mGetSpellBooks;
    private static Method mDataSetTarget;
    private static Method mDataSetCasting;
    private static Method mDataSetSpellCooldown;
    private static Method mDataIsSpellOnCooldown;
    private static Method mDataSetCurrentCastingSpell;
    private static Method mDataSetCachedCastSource;
    private static Method mDataResetCastingState;
    private static Method mDataGetMagicData;
    /** R1729：当前的吟唱 + 「这一发可以锁定玩家」（女仆法术默认只对白名单生效） */
    private static Method mDataGetCurrentCastingSpell;
    private static Method mDataSetCanTargetPlayer;
    private static Method mSpellRegistryGetSpell;
    private static Method mContainerGet;
    private static Method mContainerGetActiveSpells;
    private static Method mSlotGetSpell;
    /** R1856：1.9.4.2 的 getCurrentCastingSpell() 返回 SpellData，不是 SpellSlot。 */
    private static Method mSpellDataGetSpell;
    private static Class<?> cSpellSlotType;
    private static Method mSlotGetLevel;
    private static Method mSpellGetId;
    private static Method mSpellCheckPreCast;
    private static Method mSpellEffectiveCastTime;
    private static Method mSpellOnServerPreCast;
    private static Method mSpellOnCast;
    private static Method mSpellOnServerCastComplete;
    private static Method mMagicInitiateCast;
    /** R1953：Iron's MagicData#getSyncedData——确保 maidspell initiateCast 不因 syncedSpellData 为空抛 NPE。 */
    private static Method mMagicGetSyncedData;
    private static java.lang.reflect.Constructor<?> cSpellData;
    private static java.lang.reflect.Constructor<?> cSpellSlot;
    private static Object oCastSourceCommand;

    /** 位移法术所需的额外反射句柄（与主探针分开，缺了只关掉冲刺、不影响普通施法） */
    private static Boolean dashReady;

    private static boolean dashAvailable() {
        if (dashReady != null) {
            return dashReady;
        }
        try {
            if (!available()) {
                dashReady = Boolean.FALSE;
                return false;
            }
            cMaidData = Class.forName("com.github.yimeng261.maidspell.spell.data.MaidIronsSpellData");
            Class<?> cData = Class.forName("com.github.yimeng261.maidspell.api.IMaidSpellData");
            Class<?> cContainer = Class.forName("io.redspace.ironsspellbooks.api.spells.ISpellContainer");
            Class<?> cSlot = Class.forName("io.redspace.ironsspellbooks.api.spells.SpellSlot");
            Class<?> cSpell = Class.forName("io.redspace.ironsspellbooks.api.spells.AbstractSpell");
            Class<?> cMagic = Class.forName("io.redspace.ironsspellbooks.api.magic.MagicData");
            Class<?> cRegistry = Class.forName("io.redspace.ironsspellbooks.api.registry.SpellRegistry");
            Class<?> cCastSource = Class.forName("io.redspace.ironsspellbooks.api.spells.CastSource");
            Class<?> spellDataCls = Class.forName("io.redspace.ironsspellbooks.api.spells.SpellData");

            mMaidDataGetOrCreate = cMaidData.getMethod("getOrCreate", EntityMaid.class);
            mGetSpellBooks = cData.getMethod("getSpellBooks");
            mDataSetTarget = cData.getMethod("setTarget", LivingEntity.class);
            mDataSetCasting = cData.getMethod("setCasting", boolean.class);
            mDataSetSpellCooldown = cData.getMethod("setSpellCooldown", String.class, int.class, EntityMaid.class);
            mDataIsSpellOnCooldown = cData.getMethod("isSpellOnCooldown", String.class);
            mDataGetMagicData = cMaidData.getMethod("getMagicData");
            // 早期内部五百七十五【同款版本差异】：1.21.1-1.8.4 是
            // `setCurrentCastingSpell(SpellSlot)`，1.20.1-1.8.2 是
            // `setCurrentCastingSpell(SpellData)`——两种都认（调用侧按形参类型传对对象，
            // 见 castSpecific；SpellSlot 在 1.20.1 依旧存在，读她书单槽位还要用）。
            try {
                mDataSetCurrentCastingSpell = cMaidData.getMethod("setCurrentCastingSpell", cSlot);
            } catch (NoSuchMethodException e1) {
                mDataSetCurrentCastingSpell = cMaidData.getMethod("setCurrentCastingSpell", spellDataCls);
            }
            mDataSetCachedCastSource = cMaidData.getMethod("setCachedCastSource", cCastSource);
            // R1729：女仆法术默认不允许把玩家当目标（法术外模 UtilsMixin 判
            // canCurrentSpellTargetPlayer）；她是对手 Boss，只对「当前这一发」放行。
            mDataGetCurrentCastingSpell = cMaidData.getMethod("getCurrentCastingSpell");
            mDataSetCanTargetPlayer = cMaidData.getMethod(
                    "setCurrentSpellCanTargetPlayer", String.class, boolean.class);
            mDataResetCastingState = cMaidData.getMethod("resetCastingState");
            mSpellRegistryGetSpell = cRegistry.getMethod("getSpell", net.minecraft.resources.ResourceLocation.class);
            mContainerGet = cContainer.getMethod("get", net.minecraft.world.item.ItemStack.class);
            mContainerGetActiveSpells = cContainer.getMethod("getActiveSpells");
            mSlotGetSpell = cSlot.getMethod("getSpell");
            // R1856：新老版本同时兼容——老版 getCurrentCastingSpell() 返回 SpellSlot，
            // 走上面的 mSlotGetSpell；1.9.4.2 返回 SpellData，走这里。探针缺失只关掉新分支，
            // 不能让整个 dashAvailable 失败。
            try {
                mSpellDataGetSpell = spellDataCls.getMethod("getSpell");
            } catch (NoSuchMethodException ignored) {
                mSpellDataGetSpell = null;
            }
            cSpellSlotType = cSlot;
            mSlotGetLevel = cSlot.getMethod("getLevel");
            mSpellGetId = cSpell.getMethod("getSpellId");
            mSpellCheckPreCast = cSpell.getMethod("checkPreCastConditions", net.minecraft.world.level.Level.class,
                    int.class, LivingEntity.class, cMagic);
            mSpellEffectiveCastTime = cSpell.getMethod("getEffectiveCastTime", int.class, LivingEntity.class);
            mSpellOnServerPreCast = cSpell.getMethod("onServerPreCast", net.minecraft.world.level.Level.class,
                    int.class, LivingEntity.class, cMagic);
            mSpellOnCast = cSpell.getMethod("onCast", net.minecraft.world.level.Level.class, int.class,
                    LivingEntity.class, cCastSource, cMagic);
            mSpellOnServerCastComplete = cSpell.getMethod("onServerCastComplete",
                    net.minecraft.world.level.Level.class, int.class, LivingEntity.class, cMagic, boolean.class);
            mMagicInitiateCast = cMagic.getMethod("initiateCast", cSpell, int.class, int.class, cCastSource,
                    String.class);
            // R1953：maidspell 的 initiateCast 直接写 syncedSpellData 字段，首次为空会 NPE；
            // 独立探针，缺失也不拖垮位移链。
            try {
                mMagicGetSyncedData = cMagic.getMethod("getSyncedData");
            } catch (NoSuchMethodException ignored) {
                mMagicGetSyncedData = null;
            }
            cSpellData = spellDataCls.getConstructor(cSpell, int.class);
            cSpellSlot = cSlot.getConstructor(spellDataCls, int.class);
            oCastSourceCommand = Enum.valueOf((Class) cCastSource, "COMMAND");
            dashReady = Boolean.TRUE;
            com.maidsmart.tool.PromaidLog.log("法术兼容", "位移法术（冲刺/起飞）反射链就绪");
        } catch (Throwable t) {
            dashReady = Boolean.FALSE;
            com.maidsmart.tool.PromaidLog.log("法术兼容", "位移法术反射链不可用：" + t);
        }
        return dashReady;
    }


    // ── 早期内部五百七十二：法术自身冷却 + 书里铭刻的等级 ──

    private static Method mSpellGetCooldown;

    /**
     * 某个法术**自身**的冷却（tick）——读 ISS 的 `AbstractSpell#getSpellCooldown()`。
     * 【为什么要它】"提供速度/提供高度"这两类法术在原版都是有冷却的输出手段（烈焰冲锋 10 秒、
     * 升腾 15 秒）；写回冷却时若只按我们的间隔（默认 2 秒）写，等于让她比玩家频繁好几倍。
     * 默认口径 `max(空袭位移间隔, 法术自身冷却)`；想让她窜得更勤可关掉"尊重法术自身冷却"。
     * 把它的返回值当成"秒"、又乘了一次 20（`Math.max(0, i) * 20`）——而 ISS 的
     * `AbstractSpell#getSpellCooldown()` **返回的本来就是 tick**： `(int) (SpellConfigManager.getSpellConfigValue(this, COOLDOWN_IN_SECONDS) * 20)`。 于是烈焰冲锋（真实 10 秒 = 200 tick）被写成 **4000 tick = 200 秒**，"提供速度" 第一次放过之后两百秒再也不放（面板与日志都看不出来，像是"法术推进偶尔不工作"）； 这个错误值还会被 `castSpecific` 写回 ISS 冷却表，并让 `findAvailableDashSpell(..., ready)` 长时间挑不到它。报告者实测：改回原样返回后同一条日志从"每 4000 tick 一记"变成 "每 200 tick 一记"。现在原样返回。 @return 冷却 tick；读不到返回 0（调用方按自己的间隔处理）
     */
    public static int spellCooldownTicks(String spellId) {
        if (spellId == null || !dashAvailable()) {
            return 0;
        }
        try {
            if (mSpellGetCooldown == null) {
                mSpellGetCooldown = Class.forName("io.redspace.ironsspellbooks.api.spells.AbstractSpell")
                        .getMethod("getSpellCooldown");
            }
            Object spell = mSpellRegistryGetSpell.invoke(null,
                    net.minecraft.resources.ResourceLocation.parse(spellId));
            if (spell == null) {
                return 0;
            }
            Object ticks = mSpellGetCooldown.invoke(spell); // 已经是 tick（见方法头 早期内部五百九十七）
            if (ticks instanceof Integer i) {
                return Math.max(0, i);
            }
            return 0;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
            return 0;
        }
    }

    /**
     * 她书里那个法术**铭刻的等级**（找不到返回 0）。
     *
     * 【为什么要按铭刻等级放】ISS 位移法术的推力随等级走（烈焰冲锋的冲量系数 =
     * `(15 + 法术强度) / 12`：1 级 1.33、10 级 2.08），原先一律按 1 级施法等于把玩家
     * 升级过的法术书降级用。现在按书里实际等级放，与玩家自己施法一致。
     */
    public static int spellLevelInBooks(EntityMaid maid, String spellId) {
        if (maid == null || spellId == null || !dashAvailable()) {
            return 0;
        }
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            Object books = data == null ? null : mGetSpellBooks.invoke(data);
            if (!(books instanceof java.util.List<?> list)) {
                return 0;
            }
            for (Object book : list) {
                if (!(book instanceof net.minecraft.world.item.ItemStack stack) || stack.isEmpty()) {
                    continue;
                }
                Object container = mContainerGet.invoke(null, stack);
                Object slots = container == null ? null : mContainerGetActiveSpells.invoke(container);
                if (!(slots instanceof java.util.List<?> slotList)) {
                    continue;
                }
                for (Object slot : slotList) {
                    if (slot == null) {
                        continue;
                    }
                    Object spell = mSlotGetSpell.invoke(slot);
                    if (spell == null || !spellId.equals(mSpellGetId.invoke(spell))) {
                        continue;
                    }
                    Object lvl = mSlotGetLevel.invoke(slot);
                    if (lvl instanceof Integer i && i > 0) {
                        return i;
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
        }
        return 0;
    }

    /** 位移法术（冲刺/起飞）是否可用 */
    public static boolean dashUsable() {
        return dashAvailable();
    }

    /**
     * 在她书里找一个"可用的"位移法术（在候选列表里、且不在冷却）——找不到返回 null。
     * 注意这里读的是**法术模组维护的书单**（`IMaidSpellData#getSpellBooks`），
     * 与它自己施法时看的是同一份，所以"她带了这本书"与"它认这本书"永远一致。
     */
    public static String findAvailableDashSpell(EntityMaid maid, String[] candidates) {
        return findDashSpell(maid, candidates, true);
    }

    /**
     * 早期内部五百七十二【起飞/补高专用】：找"提供高度"里能用的法术，**不看它的冷却**。
     *
     * 依据：本模组对位移手段一向让女仆比玩家宽松——激流三叉戟那一套就是忽略原版
     * "必须在水中/雨中"的限制；而"平地起飞"要求她没烟花也能持续飞（若卡 15 秒冷却，
     * 升腾一记只抬约 6 格后缓降，需求等于没满足）。空中**冲刺加速**那一类仍然尊重冷却。
     */
    public static String findClimbSpellIgnoringCooldown(EntityMaid maid, String[] candidates) {
        return findDashSpell(maid, candidates, false);
    }

    /**
     * 早期内部五百七十二【套件判定专用】：她书里**有没有**起飞法术——**不看冷却**。
     *
     * 【为什么必须分开】"有没有这件装备"与"现在能不能放"是两件事：
     * 套件判定若把冷却中的法术算作"缺件"，那么每次冲刺（写回 2 秒冷却）之后模式都会
     * 掉回未激活——她会当场停掉空袭、顺惯性飘走（本地实测就是这个现象）。
     */
    public static boolean hasDashSpell(EntityMaid maid, String[] candidates) {
        return findDashSpell(maid, candidates, false) != null;
    }

    private static String findDashSpell(EntityMaid maid, String[] candidates, boolean requireReady) {
        if (maid == null || candidates == null || candidates.length == 0 || !dashAvailable()) {
            return null;
        }
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            if (data == null) {
                return null;
            }
            Object books = mGetSpellBooks.invoke(data);
            if (!(books instanceof java.util.List<?> list)) {
                return null;
            }
            for (Object book : list) {
                if (!(book instanceof net.minecraft.world.item.ItemStack stack) || stack.isEmpty()) {
                    continue;
                }
                Object container = mContainerGet.invoke(null, stack);
                if (container == null) {
                    continue;
                }
                Object slots = mContainerGetActiveSpells.invoke(container);
                if (!(slots instanceof java.util.List<?> slotList)) {
                    continue;
                }
                // 【顺序口径】外层走**候选表**、内层走她的书单槽位 —— "配置表里排前面的优先"。
                // 旧版按槽位顺序返回，结果"提供高度"表里排第一的升腾永远被书里排在前面的
                // 烈焰冲锋抢掉（实测症状：她只跳 1 格、爬不上去）。
                for (String want : candidates) {
                    if (want == null) {
                        continue;
                    }
                    for (Object slot : slotList) {
                        if (slot == null) {
                            continue;
                        }
                        Object spell = mSlotGetSpell.invoke(slot);
                        if (spell == null) {
                            continue;
                        }
                        Object idObj = mSpellGetId.invoke(spell);
                        if (!(idObj instanceof String id) || !want.equals(id)) {
                            continue;
                        }
                        if (requireReady && Boolean.TRUE.equals(mDataIsSpellOnCooldown.invoke(data, id))) {
                            continue; // 只在"真要放"时看冷却（套件判定不看，见 hasDashSpell 注释）
                        }
                        return id;
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
        }
        return null;
    }

    /**
     * 放一个**指定**法术（瞬发路径）——与法术模组的 `/权威血量模组 iron_cast` 同一序列。
     * 不在施法前设目标（`IMaidSpellData#setTarget` 由调用方决定）：起飞那一枪必须让她的
     * 视线朝上，一旦有目标，它施法前会把朝向拧平（见类注释里那个坑）。
     * @param cooldownTicks 写回它自己的冷却表（避免与我们这边节流打架；失败忽略）
     * @return true = 已施放（不代表法术一定产生位移：由所放法术自己决定）
     */
    public static boolean castSpecific(EntityMaid maid, String spellId, int level, int cooldownTicks) {
        if (maid == null || spellId == null || !dashAvailable()) {
            return false;
        }
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel && angel.isSilenced()) {
            return false;
        }
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            if (data == null) {
                return false;
            }
            Object magic = mDataGetMagicData.invoke(data);
            if (magic != null && mMagicGetSyncedData != null) {
                mMagicGetSyncedData.invoke(magic);
            }
            Object spell = mSpellRegistryGetSpell.invoke(null, net.minecraft.resources.ResourceLocation.parse(spellId));
            if (spell == null) {
                return false;
            }
            if (!Boolean.TRUE.equals(mSpellCheckPreCast.invoke(spell, maid.level(), level, maid, magic))) {
                return false; // 前置条件不过（本组法术恒 true，失败说明环境不允许）
            }
            int castTime = (Integer) mSpellEffectiveCastTime.invoke(spell, level, maid);
            mMagicInitiateCast.invoke(magic, spell, level, castTime, oCastSourceCommand, "offhand");
            mSpellOnServerPreCast.invoke(spell, maid.level(), level, maid, magic);
            Object spellData = cSpellData.newInstance(spell, level);
            // 早期内部五百七十五：按目标方法的形参类型决定传什么——1.21.1 要 SpellSlot(spellData, 0)，
            // 1.20.1 要裸 SpellData（它的 setter 就收这个）。
            Object slotArg = mDataSetCurrentCastingSpell.getParameterTypes()[0].isInstance(spellData)
                    ? spellData : cSpellSlot.newInstance(spellData, 0);
            mDataSetCurrentCastingSpell.invoke(data, slotArg);
            mDataSetCachedCastSource.invoke(data, oCastSourceCommand);
            mDataSetCasting.invoke(data, true);
            // 位移法术都是 INSTANT：立刻结算，不留吟唱
            mSpellOnCast.invoke(spell, maid.level(), level, maid, oCastSourceCommand, magic);
            mSpellOnServerCastComplete.invoke(spell, maid.level(), level, maid, magic, false);
            mDataResetCastingState.invoke(data);
            try {
                mDataSetSpellCooldown.invoke(data, spellId, cooldownTicks, maid);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
            return false;
        }
    }

    /**
     * R1729：放行「这一发法术可以锁定玩家」。
     * <p>女仆法术默认只有装了白名单饰品、且法术在白名单里的才能以玩家为目标（法术外模
     * {@code UtilsMixin.preCastTargetHelper} 会问 {@code canCurrentSpellTargetPlayer}）。
     * 她是对手 Boss、施法目标就是挑战者，这条闸门必须放开——只标她**当前正在唱的这一发**，
     * 不动书单、不动冷却，也不影响别的女仆。
     */
    public static void allowPlayerTarget(EntityMaid maid) {
        if (maid == null || !dashAvailable() || mDataGetCurrentCastingSpell == null
                || mDataSetCanTargetPlayer == null) {
            return;
        }
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            if (data == null) {
                return;
            }
            Object current = mDataGetCurrentCastingSpell.invoke(data);
            if (current == null) {
                return; // 还没开始吟唱 / 瞬发法术已结算完
            }
            // R1856：1.8.x 返回 SpellSlot，1.9.4.2 返回 SpellData——按实际类型取 getSpell，
            // 否则拿 SpellSlot.getSpell 去调 SpellData 会 ClassCastException（表现为「不施法」）。
            Object spell;
            if (cSpellSlotType != null && cSpellSlotType.isInstance(current)) {
                spell = mSlotGetSpell.invoke(current);
            } else if (mSpellDataGetSpell != null) {
                spell = mSpellDataGetSpell.invoke(current);
            } else {
                return;
            }
            if (spell == null) {
                return;
            }
            mDataSetCanTargetPlayer.invoke(data, String.valueOf(mSpellGetId.invoke(spell)), true);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
        }
    }

    /** 清掉法术模组那份"施法目标"（起飞前用：让它的 forceLookAtTarget 不再掰朝向） */
    public static boolean clearCastTarget(EntityMaid maid) {
        if (maid == null || !available()) {
            return false;
        }
        try {
            Object manager = mGetOrCreateManager.invoke(null, maid);
            Object providers = manager == null ? null : mGetProviders.invoke(manager);
            if (providers instanceof java.util.List<?> list) {
                for (Object provider : list) {
                    if (provider != null) {
                        mSetTarget.invoke(provider, maid, null);
                    }
                }
                return true;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
        }
        return false;
    }

    /**
     * 中止当前施法（法术模组自己的 {@code stopAllCasting}：会给她正在吟唱的那个法术
     * 记上冷却，但**不会**结算伤害——即"打断成功、法术作废"）。
     *
     * 空袭不用它做常规让位（吟唱都发生在面向目标的相位），保留给"她必须立刻收翅俯冲"
     * 这类需要抢飞行权的场合（见 MaidFlightCombatBehavior 的用法说明）。
     */
    public static void stopCasting(EntityMaid maid) {
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel) {
            try {
                com.maidsmart.angel.AngelSpellAnimations.clear(angel);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.stopCasting.castAnim", t);
            }
        }
        if (maid == null || !available()) {
            return;
        }
        try {
            AngelSpellSchool.clearCasterAim(maid.getUUID());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.stopCasting.clearAim", ignored);
        }
        if (mStopAllCasting == null) {
            return; // 两版签名都没探到 → 该能力不可用（静默降级）
        }
        try {
            Object manager = mGetOrCreateManager.invoke(null, maid);
            if (manager != null) {
                if (mStopAllCasting.getParameterCount() == 0) {
                    mStopAllCasting.invoke(manager);            // 1.21.1：stopAllCasting()
                } else {
                    mStopAllCasting.invoke(manager, maid);      // 1.20.1：stopAllCasting(maid)
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", ignored);
        }
    }

    /**
     * R1865：硬重置吟唱状态——法术模组的 {@code stopAllCasting} 在
     * {@code currentCastingSpell == null} 时直接 return（实机就是这么卡住的：isCasting 一直为真、
     * 当前法术却是 null，stopCasting 永远清不掉）。这里直接调
     * {@code MaidIronsSpellData#resetCastingState}，它会同时清 data 标志、recast 会话与
     * MagicData 的 synced isCasting。
     * @return true = 确实执行了重置
     */
    public static boolean hardResetCast(EntityMaid maid) {
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel) {
            try {
                com.maidsmart.angel.AngelSpellAnimations.clear(angel);
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.hardResetCast.castAnim", t);
            }
        }
        if (maid == null || !dashAvailable() || mDataResetCastingState == null) {
            return false;
        }
        try {
            AngelSpellSchool.clearCasterAim(maid.getUUID());
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.hardResetCast.clearAim", ignored);
        }
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            if (data == null) {
                return false;
            }
            mDataResetCastingState.invoke(data);
            return true;
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.hardResetCast", t);
            return false;
        }
    }

    /** R1865：诊断用——当前吟唱的法术 id；没有当前法术时返回 "无"，探针不可用返回 "?"。 */
    public static String castingSpellId(EntityMaid maid) {
        if (maid == null || !dashAvailable() || mDataGetCurrentCastingSpell == null
                || mSlotGetSpell == null || mSpellGetId == null) {
            return "?";
        }
        try {
            Object data = mMaidDataGetOrCreate.invoke(null, maid);
            Object current = data == null ? null : mDataGetCurrentCastingSpell.invoke(data);
            if (current == null) {
                return "无";
            }
            Object spell;
            try {
                spell = mSlotGetSpell.invoke(current);
            } catch (Throwable wrongType) {
                spell = mSpellDataGetSpell == null ? null : mSpellDataGetSpell.invoke(current);
            }
            return spell == null ? "无" : String.valueOf(mSpellGetId.invoke(spell));
        } catch (Throwable t) {
            com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.castingSpellId", t);
            return "?";
        }
    }

    /**
     * R1793：玩家法术命中后，清掉她在场上已经放出去的法术实体。
     * 只处理法术模组自己的实体、且主人/施法者是她；其他玩家或女仆的法术不碰。
     */
    public static int clearAngelSpells(EntityMaid maid) {
        if (!(maid instanceof com.maidsmart.angel.EntityBulletAngel angel)
                || !(angel.level() instanceof net.minecraft.server.level.ServerLevel server)) {
            return 0;
        }
        com.maidsmart.angel.AngelNativeSpells.clearCasting(angel.getUUID());
        clearSkillFieldsFor(angel);
        int removed = 0;
        for (net.minecraft.world.entity.Entity entity : server.getEntitiesOfClass(
                net.minecraft.world.entity.Entity.class,
                angel.getBoundingBox().inflate(64.0D))) {
            if (entity == null || entity == angel || entity.isRemoved()) {
                continue;
            }
            String name = entity.getClass().getName();
            if (!name.startsWith("io.redspace.ironsspellbooks.")
                    && !name.startsWith("com.github.yimeng261.maidspell.")) {
                continue;
            }
            if (!ownedBy(entity, angel)) {
                continue;
            }
            entity.discard();
            removed++;
        }
        return removed;
    }

    /** R2017：清掉某个施法者的内置技能场（原生施法被玩家打断 / 收场时）。 */
    static void clearSkillFieldsFor(net.minecraft.world.entity.Entity caster) {
        if (caster == null) {
            return;
        }
        for (java.util.Map.Entry<net.minecraft.server.level.ServerLevel,
                java.util.List<SkillField>> entry : SKILL_FIELDS.entrySet()) {
            java.util.List<SkillField> fields = entry.getValue();
            if (fields == null) {
                continue;
            }
            for (SkillField field : new java.util.ArrayList<>(fields)) {
                if (field.caster == caster) {
                    field.done = true;
                    try {
                        field.end(entry.getKey());
                    } catch (Throwable t) {
                        com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.clearSkillField", t);
                    }
                    fields.remove(field);
                }
            }
        }
    }

    /** 法术实体的主人判定：Projectile.getOwner / getCaster / 常见字段（含 casterUuid）。 */
    private static boolean ownedBy(net.minecraft.world.entity.Entity entity,
                                   net.minecraft.world.entity.Entity owner) {
        if (entity instanceof net.minecraft.world.entity.projectile.Projectile projectile
                && projectile.getOwner() == owner) {
            return true;
        }
        for (String name : new String[]{"getOwner", "getCaster", "getSummoner"}) {
            try {
                Method method = entity.getClass().getMethod(name);
                if (method.getParameterCount() == 0 && method.invoke(entity) == owner) {
                    return true;
                }
            } catch (Throwable ignored) {
                // 没有这个方法 / 方法不可访问：继续试字段
                com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.ownedByMethod", ignored);
            }
        }
        for (Class<?> type = entity.getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            for (String name : new String[]{"owner", "caster", "summoner", "cachedCaster",
                    "casterUuid", "ownerUuid"}) {
                try {
                    java.lang.reflect.Field field = type.getDeclaredField(name);
                    field.setAccessible(true);
                    Object value = field.get(entity);
                    if (value == owner
                            || (value instanceof java.util.UUID id && id.equals(owner.getUUID()))) {
                        return true;
                    }
                } catch (NoSuchFieldException missing) {
                    // 下一个字段 / 父类
                } catch (Throwable ignored) {
                    // 字段不可访问：跳过这个字段
                    com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat.ownedByField", ignored);
                }
            }
        }
        return false;
    }

    // ---------------------------------------------------------------- R1738：她的技能——玩家的法术卷轴

    /**
     * R1738：ISS 在场时由 ProMaidMod 调用——注册她自己的四门技能（龙卷风 / 天降火焰 /
     * 随机落雷 / 风灵），并挂上推进这些技能的世界 tick。
     * <p>ISS 类型全部关在 {@link IssSpellKit} 里：没装铁魔法的整合包不会加载这个嵌套类，
     * 启动期碰不到缺失的类。
     */
    public static void registerIssSpells(net.neoforged.bus.api.IEventBus bus) {
        IssSpellKit.register(bus);
        AngelSpellSchool.register(bus);
        registerSkillTicker();
    }

    private static boolean skillTickerRegistered;

    /** R2017：法术场推进与清理始终注册，不再依赖铁魔法/万法皆通在场。 */
    public static void registerSkillTicker() {
        if (skillTickerRegistered) {
            return;
        }
        skillTickerRegistered = true;
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.event.tick.LevelTickEvent.Post event) -> {
                    if (event.getLevel() instanceof net.minecraft.server.level.ServerLevel server) {
                        tickSkillFields(server);
                    }
                });
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.addListener(
                (net.neoforged.neoforge.event.server.ServerStoppedEvent event) -> clearAllSkillState());
    }

    private static void clearAllSkillState() {
        SKILL_FIELDS.clear();
        SPELL_PINS.clear();
        AngelSpellSchool.clearAllCasterAims();
        com.maidsmart.angel.AngelRules.clearPlayerCastSpirits();
        com.maidsmart.angel.AngelNativeSpells.clearAll();
    }

    /** R1738：四张「她的技能」卷轴（1 级）。调用方必须先用 ModList 判定 ISS 在场。 */
    public static java.util.List<net.minecraft.world.item.ItemStack> issScrolls() {
        java.util.List<net.minecraft.world.item.ItemStack> out =
                new java.util.ArrayList<>(IssSpellKit.scrolls());
        if (com.maidsmart.angel.AngelTuning.spellSchoolEnable()) {
            out.addAll(AngelSpellSchool.scrolls());
        }
        return out;
    }

    /** R1846：卷轴说明行——照铁魔法 ui.* 的「标签：数值」口径，由各法术按当前等级填值。 */
    static net.minecraft.network.chat.MutableComponent info(String key, Object... args) {
        return net.minecraft.network.chat.Component.translatable(key, args);
    }

    /** R1738：铁魔法的注册与卷轴——所有 ISS 类型都收在这里，按需加载。 */
    private static final class IssSpellKit {
        private static final net.neoforged.neoforge.registries.DeferredRegister<
                io.redspace.ironsspellbooks.api.spells.AbstractSpell> SPELLS =
                net.neoforged.neoforge.registries.DeferredRegister.create(
                        io.redspace.ironsspellbooks.api.registry.SpellRegistry.SPELL_REGISTRY_KEY,
                        "maid_smart");

        private IssSpellKit() {
        }

        static void register(net.neoforged.bus.api.IEventBus bus) {
            SPELLS.register("tornado", TornadoSpell::new);
            SPELLS.register("sky_fire", SkyFireSpell::new);
            SPELLS.register("sky_lightning", SkyLightningSpell::new);
            SPELLS.register("wind_spirit", WindSpiritSpell::new);
            SPELLS.register(bus);
        }

        /** R1738：四张卷轴——铁魔法卷轴本体 + 写进 1 级法术。 */
        static java.util.List<net.minecraft.world.item.ItemStack> scrolls() {
            java.util.List<net.minecraft.world.item.ItemStack> out = new java.util.ArrayList<>(4);
            addScroll(out, TornadoSpell.SPELL_ID);
            addScroll(out, SkyFireSpell.SPELL_ID);
            addScroll(out, SkyLightningSpell.SPELL_ID);
            addScroll(out, WindSpiritSpell.SPELL_ID);
            return out;
        }

        private static void addScroll(java.util.List<net.minecraft.world.item.ItemStack> out,
                                      net.minecraft.resources.ResourceLocation id) {
            net.minecraft.world.item.ItemStack stack = new net.minecraft.world.item.ItemStack(
                    io.redspace.ironsspellbooks.registries.ItemRegistry.SCROLL.get());
            io.redspace.ironsspellbooks.api.spells.AbstractSpell spell =
                    io.redspace.ironsspellbooks.api.registry.SpellRegistry.getSpell(id);
            if (spell != null) {
                io.redspace.ironsspellbooks.api.spells.ISpellContainer
                        .createScrollContainer(spell, 1, stack);
                out.add(stack);
            }
        }

        /** R1738：落点——视线射线 24 格；打空就落在自己脚下。 */
        static net.minecraft.world.phys.Vec3 center(net.minecraft.world.level.Level level,
                                                    net.minecraft.world.entity.LivingEntity caster) {
            net.minecraft.world.phys.HitResult hit = io.redspace.ironsspellbooks.api.util.Utils
                    .raycastForEntity(level, caster, 24.0F, true);
            return hit != null ? hit.getLocation() : caster.position();
        }
    }

    /** R1738：龙卷风——她那样的风涡：把敌人往风眼里拽、往高处卷，持续结算魔法伤害。 */
    private static final class TornadoSpell
            extends io.redspace.ironsspellbooks.api.spells.AbstractSpell {
        static final net.minecraft.resources.ResourceLocation SPELL_ID =
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("maid_smart", "tornado");
        private final io.redspace.ironsspellbooks.api.config.DefaultConfig config =
                new io.redspace.ironsspellbooks.api.config.DefaultConfig()
                        .setMinRarity(io.redspace.ironsspellbooks.api.spells.SpellRarity.RARE)
                        .setSchoolResource(io.redspace.ironsspellbooks.api.registry.SchoolRegistry
                                .LIGHTNING_RESOURCE)
                        .setMaxLevel(5)
                        .setCooldownSeconds(20.0D)
                        .build();

        TornadoSpell() {
            this.baseManaCost = 40;
            this.manaCostPerLevel = 10;
            this.baseSpellPower = 5;
            this.spellPowerPerLevel = 1;
            this.castTime = 0;
        }

        @Override
        public io.redspace.ironsspellbooks.api.config.DefaultConfig getDefaultConfig() {
            return this.config;
        }

        @Override
        public io.redspace.ironsspellbooks.api.spells.CastType getCastType() {
            return io.redspace.ironsspellbooks.api.spells.CastType.INSTANT;
        }

        @Override
        public net.minecraft.resources.ResourceLocation getSpellResource() {
            return SPELL_ID;
        }

        /** R1846：卷轴说明——10 点/发、8 发一轮、随等级增大的范围/牵引/持续时间。 */
        @Override
        public java.util.List<net.minecraft.network.chat.MutableComponent> getUniqueInfo(
                int spellLevel, net.minecraft.world.entity.LivingEntity caster) {
            int level = Math.max(1, Math.min(5, spellLevel));
            int phase = 4 + level;
            double shellRadius = 1.2D + phase * 0.85D;
            double range = Math.min(55.0D, 26.0D + phase * 3.6D);
            int volleyTicks = Math.max(24, 84 - phase * 6);
            int lifeTicks = 240 + (level - 1) * 60;
            return java.util.List.of(
                    info("spell.maid_smart.tornado.info.damage", 10),
                    info("spell.maid_smart.tornado.info.area",
                            io.redspace.ironsspellbooks.api.util.Utils.stringTruncation(shellRadius, 1),
                            io.redspace.ironsspellbooks.api.util.Utils.stringTruncation(range, 1)),
                    info("spell.maid_smart.tornado.info.duration",
                            io.redspace.ironsspellbooks.api.util.Utils.timeFromTicks(lifeTicks, 1),
                            io.redspace.ironsspellbooks.api.util.Utils.timeFromTicks(volleyTicks, 1)),
                    info("spell.maid_smart.common.spell_power", 100),
                    info("spell.maid_smart.common.attack_damage", 0),
                    info("spell.maid_smart.common.mana_cost", getManaCost(level)),
                    info("spell.maid_smart.tornado.info.control"),
                    info("spell.maid_smart.tornado.info.suppress"));
        }

        @Override
        public void onCast(net.minecraft.world.level.Level level, int spellLevel,
                           net.minecraft.world.entity.LivingEntity caster,
                           io.redspace.ironsspellbooks.api.spells.CastSource castSource,
                           io.redspace.ironsspellbooks.api.magic.MagicData magicData) {
            try {
                if (!level.isClientSide && level instanceof net.minecraft.server.level.ServerLevel server
                        && caster != null) {
                    addSkillField(new TornadoField(server, caster,
                            IssSpellKit.center(level, caster), 4 + spellLevel, spellLevel));
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("龙卷风", t);
            }
            super.onCast(level, spellLevel, caster, castSource, magicData);
        }
    }

    /** R1738：天降火焰——落点周围连落七颗陨火，每颗砸地范围伤害并点燃。 */
    private static final class SkyFireSpell
            extends io.redspace.ironsspellbooks.api.spells.AbstractSpell {
        static final net.minecraft.resources.ResourceLocation SPELL_ID =
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("maid_smart", "sky_fire");
        private final io.redspace.ironsspellbooks.api.config.DefaultConfig config =
                new io.redspace.ironsspellbooks.api.config.DefaultConfig()
                        .setMinRarity(io.redspace.ironsspellbooks.api.spells.SpellRarity.RARE)
                        .setSchoolResource(io.redspace.ironsspellbooks.api.registry.SchoolRegistry
                                .FIRE_RESOURCE)
                        .setMaxLevel(5)
                        .setCooldownSeconds(16.0D)
                        .build();

        SkyFireSpell() {
            this.baseManaCost = 35;
            this.manaCostPerLevel = 8;
            this.baseSpellPower = 4;
            this.spellPowerPerLevel = 1;
            this.castTime = 0;
        }

        @Override
        public io.redspace.ironsspellbooks.api.config.DefaultConfig getDefaultConfig() {
            return this.config;
        }

        @Override
        public io.redspace.ironsspellbooks.api.spells.CastType getCastType() {
            return io.redspace.ironsspellbooks.api.spells.CastType.INSTANT;
        }

        @Override
        public net.minecraft.resources.ResourceLocation getSpellResource() {
            return SPELL_ID;
        }

        /** R1846：卷轴说明——每颗初始 2 点、同目标翻倍，波数随等级增加。 */
        @Override
        public java.util.List<net.minecraft.network.chat.MutableComponent> getUniqueInfo(
                int spellLevel, net.minecraft.world.entity.LivingEntity caster) {
            int level = Math.max(1, Math.min(5, spellLevel));
            int lifeTicks = level * 20 + 60;
            return java.util.List.of(
                    info("spell.maid_smart.sky_fire.info.damage", 2),
                    info("spell.maid_smart.sky_fire.info.area",
                            io.redspace.ironsspellbooks.api.util.Utils.stringTruncation(6.5D, 1)),
                    info("spell.maid_smart.sky_fire.info.waves", level,
                            io.redspace.ironsspellbooks.api.util.Utils.timeFromTicks(lifeTicks, 1)),
                    info("spell.maid_smart.common.spell_power", 100),
                    info("spell.maid_smart.common.attack_damage", 0),
                    info("spell.maid_smart.common.mana_cost", getManaCost(level)),
                    info("spell.maid_smart.sky_fire.info.burn"));
        }

        @Override
        public void onCast(net.minecraft.world.level.Level level, int spellLevel,
                           net.minecraft.world.entity.LivingEntity caster,
                           io.redspace.ironsspellbooks.api.spells.CastSource castSource,
                           io.redspace.ironsspellbooks.api.magic.MagicData magicData) {
            try {
                if (!level.isClientSide && level instanceof net.minecraft.server.level.ServerLevel server
                        && caster != null) {
                    addSkillField(new MeteorRainField(server, caster,
                            IssSpellKit.center(level, caster), spellLevel));
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("天降火焰", t);
            }
            super.onCast(level, spellLevel, caster, castSource, magicData);
        }
    }

    /** R1738：随机落雷——落点周围随机劈下六道她那样的金色闪电。 */
    private static final class SkyLightningSpell
            extends io.redspace.ironsspellbooks.api.spells.AbstractSpell {
        static final net.minecraft.resources.ResourceLocation SPELL_ID =
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                        "maid_smart", "sky_lightning");
        private final io.redspace.ironsspellbooks.api.config.DefaultConfig config =
                new io.redspace.ironsspellbooks.api.config.DefaultConfig()
                        .setMinRarity(io.redspace.ironsspellbooks.api.spells.SpellRarity.RARE)
                        .setSchoolResource(io.redspace.ironsspellbooks.api.registry.SchoolRegistry
                                .LIGHTNING_RESOURCE)
                        .setMaxLevel(5)
                        .setCooldownSeconds(12.0D)
                        .build();

        SkyLightningSpell() {
            this.baseManaCost = 30;
            this.manaCostPerLevel = 8;
            this.baseSpellPower = 5;
            this.spellPowerPerLevel = 1;
            this.castTime = 0;
        }

        @Override
        public io.redspace.ironsspellbooks.api.config.DefaultConfig getDefaultConfig() {
            return this.config;
        }

        @Override
        public io.redspace.ironsspellbooks.api.spells.CastType getCastType() {
            return io.redspace.ironsspellbooks.api.spells.CastType.INSTANT;
        }

        @Override
        public net.minecraft.resources.ResourceLocation getSpellResource() {
            return SPELL_ID;
        }

        /** R1846：卷轴说明——14 点魔法 + 非玩家额外 14 点生命，落雷次数随等级增加。 */
        @Override
        public java.util.List<net.minecraft.network.chat.MutableComponent> getUniqueInfo(
                int spellLevel, net.minecraft.world.entity.LivingEntity caster) {
            int level = Math.max(1, Math.min(5, spellLevel));
            int strikes = level * 2;
            int lifeTicks = 10 * strikes + 2;
            return java.util.List.of(
                    info("spell.maid_smart.sky_lightning.info.damage", 14, 14),
                    info("spell.maid_smart.sky_lightning.info.strikes", strikes,
                            io.redspace.ironsspellbooks.api.util.Utils.timeFromTicks(lifeTicks, 1)),
                    info("spell.maid_smart.common.spell_power", 100),
                    info("spell.maid_smart.common.attack_damage", 0),
                    info("spell.maid_smart.common.mana_cost", getManaCost(level)),
                    info("spell.maid_smart.sky_lightning.info.area",
                            io.redspace.ironsspellbooks.api.util.Utils.stringTruncation(4.5D, 1), 28),
                    info("spell.maid_smart.sky_lightning.info.control",
                            io.redspace.ironsspellbooks.api.util.Utils.timeFromTicks(30, 1)));
        }

        @Override
        public void onCast(net.minecraft.world.level.Level level, int spellLevel,
                           net.minecraft.world.entity.LivingEntity caster,
                           io.redspace.ironsspellbooks.api.spells.CastSource castSource,
                           io.redspace.ironsspellbooks.api.magic.MagicData magicData) {
            try {
                if (!level.isClientSide && level instanceof net.minecraft.server.level.ServerLevel server
                        && caster != null) {
                    addSkillField(new BoltField(server, caster,
                            IssSpellKit.center(level, caster), spellLevel));
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("随机落雷", t);
            }
            super.onCast(level, spellLevel, caster, castSource, magicData);
        }
    }

    /** R1738：风灵——召出三只替玩家追敌的风灵，撞上目标咬一口。 */
    private static final class WindSpiritSpell
            extends io.redspace.ironsspellbooks.api.spells.AbstractSpell {
        static final net.minecraft.resources.ResourceLocation SPELL_ID =
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                        "maid_smart", "wind_spirit");
        private final io.redspace.ironsspellbooks.api.config.DefaultConfig config =
                new io.redspace.ironsspellbooks.api.config.DefaultConfig()
                        .setMinRarity(io.redspace.ironsspellbooks.api.spells.SpellRarity.RARE)
                        .setSchoolResource(io.redspace.ironsspellbooks.api.registry.SchoolRegistry
                                .NATURE_RESOURCE)
                        .setMaxLevel(5)
                        .setCooldownSeconds(25.0D)
                        .build();

        WindSpiritSpell() {
            this.baseManaCost = 45;
            this.manaCostPerLevel = 10;
            this.baseSpellPower = 4;
            this.spellPowerPerLevel = 1;
            this.castTime = 0;
        }

        @Override
        public io.redspace.ironsspellbooks.api.config.DefaultConfig getDefaultConfig() {
            return this.config;
        }

        @Override
        public io.redspace.ironsspellbooks.api.spells.CastType getCastType() {
            return io.redspace.ironsspellbooks.api.spells.CastType.INSTANT;
        }

        @Override
        public net.minecraft.resources.ResourceLocation getSpellResource() {
            return SPELL_ID;
        }

        /** R1846：卷轴说明——数量/伤害/定身随等级提高；L1 3~5 只、6 点、1.2 秒，L5 7~9 只、10 点、2 秒。 */
        @Override
        public java.util.List<net.minecraft.network.chat.MutableComponent> getUniqueInfo(
                int spellLevel, net.minecraft.world.entity.LivingEntity caster) {
            int level = Math.max(1, Math.min(5, spellLevel));
            return java.util.List.of(
                    info("spell.maid_smart.wind_spirit.info.count", 2 + level, 4 + level),
                    info("spell.maid_smart.wind_spirit.info.damage", 5 + level,
                            io.redspace.ironsspellbooks.api.util.Utils.timeFromTicks(20 + level * 4, 1)),
                    info("spell.maid_smart.wind_spirit.info.range", 32,
                            io.redspace.ironsspellbooks.api.util.Utils.timeFromTicks(400, 1)),
                    info("spell.maid_smart.common.spell_power", 100),
                    info("spell.maid_smart.common.attack_damage", 0),
                    info("spell.maid_smart.common.mana_cost", getManaCost(level)));
        }

        @Override
        public void onCast(net.minecraft.world.level.Level level, int spellLevel,
                           net.minecraft.world.entity.LivingEntity caster,
                           io.redspace.ironsspellbooks.api.spells.CastSource castSource,
                           io.redspace.ironsspellbooks.api.magic.MagicData magicData) {
            try {
                if (!level.isClientSide && level instanceof net.minecraft.server.level.ServerLevel server
                        && caster != null) {
                    summonSpellSpirits(server, caster, spellLevel);
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("风灵", t);
            }
            super.onCast(level, spellLevel, caster, castSource, magicData);
        }
    }

    // ---------------------------------------------------------------- R1738：玩家技能场（龙卷 / 天火 / 落雷 / 风灵）

    /** R1738：每个世界一份技能场列表——用身份表，换世界直接丢弃引用。 */
    private static final java.util.Map<net.minecraft.server.level.ServerLevel,
            java.util.List<SkillField>> SKILL_FIELDS = new java.util.IdentityHashMap<>();

    /** R1738：一条会自己推进的玩家技能场。 */
    abstract static class SkillField {
        final net.minecraft.server.level.ServerLevel level;
        final net.minecraft.world.entity.LivingEntity caster;
        final int power;
        int age;
        final int life;
        boolean done;

        SkillField(net.minecraft.server.level.ServerLevel level,
                   net.minecraft.world.entity.LivingEntity caster, int power, int life) {
            this.level = level;
            this.caster = caster;
            this.power = power;
            this.life = life;
        }

        abstract void tick(net.minecraft.server.level.ServerLevel server);

        void end(net.minecraft.server.level.ServerLevel server) {
        }
    }

    static void addSkillField(SkillField field) {
        SKILL_FIELDS.computeIfAbsent(field.level, key -> new java.util.ArrayList<>()).add(field);
    }

    /** R1738：世界 tick——推进本世界的所有技能场；施法者没了 / 超时就收尾。 */
    static void tickSkillFields(net.minecraft.server.level.ServerLevel server) {
        releaseSpellPins(server);
        java.util.List<SkillField> fields = SKILL_FIELDS.get(server);
        if (fields == null || fields.isEmpty()) {
            return;
        }
        // R1748：快照遍历——陨星连波会在字段 tick 里 addSkillField 衍生下一颗陨星场，
        // 直接在原表上迭代会 ConcurrentModificationException 把服务端打崩；
        // 新开的场从下一拍开始 tick
        for (SkillField field : new java.util.ArrayList<>(fields)) {
            try {
                if (field.level != server || field.caster == null || field.caster.isRemoved()
                        || !field.caster.isAlive()) {
                    field.done = true;
                } else {
                    field.age++;
                    if (field.age > field.life) {
                        field.done = true;
                    }
                    if (!field.done) {
                        field.tick(server);
                    }
                }
                if (field.done) {
                    field.end(server);
                    fields.remove(field);
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("玩家技能场", t);
                fields.remove(field);
            }
        }
        if (fields.isEmpty()) {
            SKILL_FIELDS.remove(server);
        }
    }

    /** R1738：会不会误伤自己人——主人、同队、主人名下的女仆 / 宠物、旁观模式都不吃。 */
    static boolean skillFriendly(net.minecraft.world.entity.Entity caster,
                                 net.minecraft.world.entity.LivingEntity target) {
        if (target == caster || target.isAlliedTo(caster)) {
            return true;
        }
        if (target instanceof net.minecraft.world.entity.player.Player player
                && (player.isCreative() || player.isSpectator())) {
            return true;
        }
        net.minecraft.world.entity.Entity cursor = target;
        for (int depth = 0; depth < 4
                && cursor instanceof net.minecraft.world.entity.OwnableEntity ownable; depth++) {
            net.minecraft.world.entity.Entity owner = ownable.getOwner();
            if (owner == null || owner == cursor) {
                break;
            }
            if (owner == caster) {
                return true;
            }
            cursor = owner;
        }
        return target instanceof com.maidsmart.angel.AngelRegistry.WindSpirit;
    }

    /**
     * R1867：非切磋时狐之梦焰的叠层跨施法持续累计——施法者 UUID → 目标 UUID →
     * {层数, 最后命中 tick}。1200 拍（60 秒）没再命中就清掉；切磋仍走单次释放表。
     */
    private static final java.util.Map<java.util.UUID,
            java.util.Map<java.util.UUID, long[]>> FOX_STACKS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long FOX_STACK_IDLE_TICKS = 1200L;

    /** 非切磋（或关闭切磋保护）天使的持久叠层表；玩家施法/受保护切磋返回 null。 */
    static java.util.Map<java.util.UUID, long[]> foxStacksFor(
            net.minecraft.world.entity.LivingEntity caster, long now) {
        if (!(caster instanceof com.maidsmart.angel.EntityBulletAngel angel)
                || com.maidsmart.angel.AngelRules.duelProtectionFor(angel)) {
            return null;
        }
        java.util.Map<java.util.UUID, long[]> map = FOX_STACKS.computeIfAbsent(
                angel.getUUID(), k -> new java.util.concurrent.ConcurrentHashMap<>());
        map.entrySet().removeIf(e -> now - e.getValue()[1] > FOX_STACK_IDLE_TICKS);
        return map;
    }

    /** R1867：回 0 态 / 收场时清掉这只天使的持久叠层。 */
    public static void clearFoxStacks(java.util.UUID caster) {
        if (caster != null) {
            FOX_STACKS.remove(caster);
        }
    }

    /** R1738：技能伤害一律归因到施法者——不是无主伤害，死亡文案与切磋留手都认得出。 */
    static void skillHurt(net.minecraft.world.entity.LivingEntity caster,
                          net.minecraft.world.entity.LivingEntity target, float amount) {
        target.hurt(caster.damageSources().indirectMagic(caster, caster), amount);
    }

    /** R1877：同一法术按施法者取天使/玩家两份基础伤害，互不影响。 */
    static float spellDamage(net.minecraft.world.entity.LivingEntity caster,
                             float angelBase, float playerBase) {
        return caster instanceof EntityMaid ? angelBase : playerBase;
    }

    /** R1846：玩家的风灵——数量/伤害/定身随等级提高（L1 3~5 只、6 点、4 秒 → L5 7~9 只、10 点、5.5 秒）。 */
    static void summonSpellSpirits(net.minecraft.server.level.ServerLevel server,
                                   net.minecraft.world.entity.LivingEntity caster, int power) {
        int level = Math.max(1, Math.min(5, power));
        int count = 2 + level + server.random.nextInt(3);
        for (int i = 0; i < count; i++) {
            double a = server.random.nextDouble() * Math.PI * 2.0D;
            double r = 12.0D + server.random.nextDouble() * 8.0D;
            double x = caster.getX() + Math.cos(a) * r;
            double z = caster.getZ() + Math.sin(a) * r;
            int y = server.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING,
                    (int) Math.floor(x), (int) Math.floor(z)) + 2;
            com.maidsmart.angel.AngelRegistry.WindSpirit spirit =
                    new com.maidsmart.angel.AngelRegistry.WindSpirit(server, x, y, z);
            spirit.setSpiritState(2);
            server.addFreshEntity(spirit);
            com.maidsmart.angel.AngelRules.markPlayerCastSpirit(spirit);
            addSkillField(new SpiritField(server, caster, spirit, level));
        }
    }

    /** R1740：风灵定身——时间到 / 目标没了就还原 AI。 */
    private static final java.util.Map<java.util.UUID, PinnedMob> SPELL_PINS =
            new java.util.HashMap<>();

    private static final class PinnedMob {
        final net.minecraft.world.entity.Mob body;
        final boolean noAi;
        final long until;

        PinnedMob(net.minecraft.world.entity.Mob body, boolean noAi, long until) {
            this.body = body;
            this.noAi = noAi;
            this.until = until;
        }
    }

    /** R1953：定身持久标签——重载后静态表丢失时，AngelRules 入世界恢复原始 AI。 */
    private static void markSpellPinTag(net.minecraft.world.entity.Mob mob, boolean originalNoAi) {
        net.minecraft.nbt.CompoundTag tag =
                ((net.neoforged.neoforge.common.extensions.IEntityExtension) mob).getPersistentData();
        tag.putBoolean("PromaidSpellPinNoAi", true);
        tag.putBoolean("PromaidSpellPinWasNoAi", originalNoAi);
    }

    private static void clearSpellPinTag(net.minecraft.world.entity.Mob mob) {
        net.minecraft.nbt.CompoundTag tag =
                ((net.neoforged.neoforge.common.extensions.IEntityExtension) mob).getPersistentData();
        tag.remove("PromaidSpellPinNoAi");
        tag.remove("PromaidSpellPinWasNoAi");
    }

    private static void releaseSpellPins(net.minecraft.server.level.ServerLevel server) {
        long now = server.getGameTime();
        java.util.Iterator<java.util.Map.Entry<java.util.UUID, PinnedMob>> it =
                SPELL_PINS.entrySet().iterator();
        while (it.hasNext()) {
            PinnedMob pin = it.next().getValue();
            if (pin.body != null && pin.body.isAlive() && now < pin.until) {
                continue;
            }
            if (pin.body != null) {
                if (pin.body.isAlive()) {
                    pin.body.setNoAi(pin.noAi);
                }
                clearSpellPinTag(pin.body);
            }
            it.remove();
        }
    }

    /** R1740：离某点最近、且不是自己人的活体。 */
    static net.minecraft.world.entity.LivingEntity nearestEnemy(
            net.minecraft.server.level.ServerLevel server,
            net.minecraft.world.entity.LivingEntity caster,
            double x, double y, double z, double radius) {
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                x - radius, y - radius, z - radius, x + radius, y + radius, z + radius);
        net.minecraft.world.entity.LivingEntity best = null;
        double bestDistance = radius * radius;
        for (net.minecraft.world.entity.LivingEntity entity : server.getEntitiesOfClass(
                net.minecraft.world.entity.LivingEntity.class, box)) {
            if (!entity.isAlive() || skillFriendly(caster, entity)) {
                continue;
            }
            double d = entity.distanceToSqr(x, y, z);
            if (d <= bestDistance) {
                bestDistance = d;
                best = entity;
            }
        }
        return best;
    }

    /** R1759：范围内全部敌人（非自己人活体）按距离排序、cap 封顶——陨星雨按敌方数量放弹。 */
    static java.util.List<net.minecraft.world.entity.LivingEntity> enemiesAround(
            net.minecraft.server.level.ServerLevel server,
            net.minecraft.world.entity.LivingEntity caster,
            double x, double y, double z, double radius, int cap) {
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                x - radius, y - radius, z - radius, x + radius, y + radius, z + radius);
        java.util.List<net.minecraft.world.entity.LivingEntity> list =
                new java.util.ArrayList<>();
        for (net.minecraft.world.entity.LivingEntity entity : server.getEntitiesOfClass(
                net.minecraft.world.entity.LivingEntity.class, box)) {
            if (!entity.isAlive() || skillFriendly(caster, entity)) {
                continue;
            }
            list.add(entity);
        }
        list.sort(java.util.Comparator.comparingDouble(
                (net.minecraft.world.entity.LivingEntity e) -> e.distanceToSqr(x, y, z)));
        if (list.size() > cap) {
            list.subList(cap, list.size()).clear();
        }
        return list;
    }

    /** R1740：玩家炮弹——直线飞向发射瞬间的落点，落点范围结算（连击 ×2）。 */
    private static final class PlayerShell {
        final double sx;
        final double sy;
        final double sz;
        final double ex;
        final double ey;
        final double ez;
        final int flight;
        int age;

        PlayerShell(double sx, double sy, double sz, double ex, double ey, double ez,
                    int flight) {
            this.sx = sx;
            this.sy = sy;
            this.sz = sz;
            this.ex = ex;
            this.ey = ey;
            this.ez = ez;
            this.flight = flight;
        }
    }

    /** R1740：玩家小龙卷——她的四只小风弹，捕到人驮回大龙卷。 */
    private static final class MiniTornado {
        double x;
        double y;
        double z;
        double heading;
        int life;
        boolean carrying;
    }

    /** R1740：她的非切磋龙卷风——跟人、百格吸附、卷起甩出、炮弹齐射、高段四只小龙卷。 */
    private static final class TornadoField extends SkillField {
        private static final double PULL_RADIUS = 100.0D;
        private final int phase;
        private double x;
        private double y;
        private double z;
        private int volleyCd;
        private int volleys;
        private final java.util.Map<java.util.UUID, Integer> spin = new java.util.HashMap<>();
        private final java.util.Map<java.util.UUID, Long> flingUntil = new java.util.HashMap<>();
        private final java.util.List<PlayerShell> shells = new java.util.ArrayList<>();
        private final java.util.List<MiniTornado> minis = new java.util.ArrayList<>();
        /** R1742：白金共鸣——施法者此刻站进了漏斗（粒子转白金 + 续吸收 / 再生）。 */
        private boolean empowered;

        TornadoField(net.minecraft.server.level.ServerLevel level,
                     net.minecraft.world.entity.LivingEntity caster,
                     net.minecraft.world.phys.Vec3 center, int phase, int spellLevel) {
            // R1816：持续时间随法术等级走（1 级 12 秒，每级 +3 秒，5 级 24 秒）。
            super(level, caster, phase, TornadoTuning.tornadoLifeTicks(spellLevel));
            this.x = center.x;
            this.y = center.y;
            this.z = center.z;
            this.phase = phase;
            this.volleyCd = 20;
        }

        @Override
        void tick(net.minecraft.server.level.ServerLevel server) {
            this.followCaster();
            this.empower(server);
            com.maidsmart.angel.AngelVfx.playerTornado(server, this.x, this.y, this.z,
                    this.phase, this.empowered);
            this.suction(server);
            if (this.phase >= 6) {
                this.lift(server);
            }
            // R1815：龙卷风本体接触也挂 5 秒禁疗；天使进风清自身负面
            if (server.getGameTime() % 10L == 0L) {
                this.hexFunnel(server);
                this.cleanseTornadoAngels(server);
                // R1816：施法者站在自己的风里同样清空负面效果（与天使进风对称）。
                if (this.empowered) {
                    TornadoSuppression.clearHarmful(this.caster);
                }
            }
            // R1742：主漏斗拦停弹射物（她的 R1486 口径）
            this.tickProjectiles(server, this.x, this.y, this.z,
                    com.maidsmart.angel.AngelVfx.tornadoPullRadius(this.phase),
                    com.maidsmart.angel.AngelVfx.tornadoFunnelRadius(this.phase),
                    com.maidsmart.angel.AngelVfx.tornadoHeight(this.phase));
            if (--this.volleyCd <= 0) {
                this.volleyCd = com.maidsmart.angel.AngelVfx.tornadoVolleyInterval(this.phase);
                this.volleys++;
                this.fireVolley(server);
                if (this.phase >= 8 && this.volleys % 3 == 0 && this.minis.isEmpty()) {
                    this.spawnMinis();
                }
            }
            this.tickShells(server);
            this.tickMinis(server);
        }

        /** 非切磋时她的风眼会跟着她走；玩家版跟着施法者。 */
        private void followCaster() {
            double dx = this.caster.getX() - this.x;
            double dz = this.caster.getZ() - this.z;
            double d = Math.sqrt(dx * dx + dz * dz);
            if (d > 2.0D) {
                double step = Math.min(d, 0.18D);
                this.x += dx / d * step;
                this.z += dz / d * step;
                this.y = this.caster.getY();
            }
        }

        /** R1742：白金共鸣——施法者站进漏斗时持续吸收 II / 再生 II（她 R1485 口径，
         * 离开后 buff 走完剩余时长自然结束）。 */
        private void empower(net.minecraft.server.level.ServerLevel server) {
            double radius = com.maidsmart.angel.AngelVfx.tornadoFunnelRadius(this.phase) + 1.5D;
            double height = com.maidsmart.angel.AngelVfx.tornadoHeight(this.phase) + 2.0D;
            double dx = this.caster.getX() - this.x;
            double dz = this.caster.getZ() - this.z;
            this.empowered = dx * dx + dz * dz <= radius * radius
                    && this.caster.getY() >= this.y - 1.0D
                    && this.caster.getY() <= this.y + height;
            if (!this.empowered || server.getGameTime() % 20L != 0L) {
                return;
            }
            this.caster.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.ABSORPTION, 120, 1, false, true));
            this.caster.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.REGENERATION, 120, 1, false, true));
        }

        /** R1742：拦停弹射物——她的 R1486 口径：施法者阵营（本人 / 女仆 / 宠物 / 同队）
         * 的弹不拦，其余弹在漏斗范围内被卷进风眼打转、升到顶端悬停。 */
        private void tickProjectiles(net.minecraft.server.level.ServerLevel server,
                                     double cx, double cy, double cz,
                                     double catchRadius, double funnelRadius, double height) {
            double boxR = catchRadius + 1.0D;
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    cx - boxR, cy - 2.0D, cz - boxR,
                    cx + boxR, cy + height + 2.0D, cz + boxR);
            for (net.minecraft.world.entity.projectile.Projectile p : server.getEntitiesOfClass(
                    net.minecraft.world.entity.projectile.Projectile.class, box)) {
                if (!p.isAlive() || p.isRemoved()) {
                    continue;
                }
                net.minecraft.world.entity.Entity owner = p.getOwner();
                if (owner == this.caster
                        || (owner instanceof net.minecraft.world.entity.LivingEntity living
                        && skillFriendly(this.caster, living))) {
                    continue; // 施法者本人与友军的子弹照常飞
                }
                double dx = cx - p.getX();
                double dz = cz - p.getZ();
                double horiz = Math.sqrt(dx * dx + dz * dz);
                double py = p.getY();
                if (horiz > catchRadius || py < cy - 1.0D || py > cy + height + 1.0D) {
                    continue;
                }
                double angle = Math.atan2(dz, dx) + 0.42D;
                double orbitR = Math.max(0.6D,
                        Math.min(Math.max(0.8D, funnelRadius - 0.3D), horiz * 0.92D));
                double mx = Math.cos(angle) * orbitR - dx;
                double mz = Math.sin(angle) * orbitR - dz;
                double vy = py < cy + height - 0.8D ? 0.18D : 0.02D;
                p.setDeltaMovement(new net.minecraft.world.phys.Vec3(mx * 0.55D, vy, mz * 0.55D));
                p.hurtMarked = true;
            }
        }

        /** 100 格吸附：远处吸力更强；高空目标走位置牵引（她的 R1618 口径）。 */
        private void suction(net.minecraft.server.level.ServerLevel server) {
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    this.x - PULL_RADIUS, this.y - PULL_RADIUS, this.z - PULL_RADIUS,
                    this.x + PULL_RADIUS, this.y + PULL_RADIUS + 512.0D,
                    this.z + PULL_RADIUS);
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                // R1745：她的位移不受玩家龙卷风影响——吸附整条豁免她本人
                if (!e.isAlive() || e == this.caster || skillFriendly(this.caster, e)
                        || e instanceof com.maidsmart.angel.EntityBulletAngel) {
                    continue;
                }
                double dx = this.x - e.getX();
                double dy = this.y - e.getY();
                double dz = this.z - e.getZ();
                double dist = Math.max(1.0E-4D, Math.sqrt(dx * dx + dy * dy + dz * dz));
                boolean high = e.getY() > this.y + PULL_RADIUS;
                if (dist < 0.35D || dist > PULL_RADIUS + (high ? 512.0D : 0.0D)) {
                    continue;
                }
                if (e instanceof net.minecraft.world.entity.Mob mob) {
                    mob.getNavigation().stop();
                }
                double ux = dx / dist;
                double uy = dy / dist;
                double uz = dz / dist;
                if (high) {
                    double step = Math.min(4.0D, 0.4D + (dist - PULL_RADIUS) * 0.05D);
                    e.setPos(e.getX() + ux * step, e.getY() + uy * step * 1.8D,
                            e.getZ() + uz * step);
                    e.setDeltaMovement(0.0D, Math.min(e.getDeltaMovement().y, -0.12D), 0.0D);
                    e.hurtMarked = true;
                    continue;
                }
                double pull = 0.06D + Math.min(1.0D, dist / PULL_RADIUS) * 0.34D;
                e.setDeltaMovement(ux * pull, uy * pull, uz * pull);
                e.hurtMarked = true;
            }
        }

        /** 第 6 段起的卷起 / 旋出：漏斗内螺旋上升，转满就松手。 */
        private void lift(net.minecraft.server.level.ServerLevel server) {
            double radius = com.maidsmart.angel.AngelVfx.tornadoFunnelRadius(this.phase);
            double height = com.maidsmart.angel.AngelVfx.tornadoHeight(this.phase);
            int spinLimit = 40 + Math.max(0, this.phase - 4) * 6;
            long now = server.getGameTime();
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    this.x - radius, this.y - 2.0D, this.z - radius,
                    this.x + radius, this.y + height + 4.0D, this.z + radius);
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                // R1745：卷起 / 旋出同样豁免她本人——龙卷风不动她的位置
                if (!e.isAlive() || e == this.caster || skillFriendly(this.caster, e)
                        || e instanceof com.maidsmart.angel.EntityBulletAngel) {
                    this.spin.remove(e.getUUID());
                    continue;
                }
                Long until = this.flingUntil.get(e.getUUID());
                if (until != null) {
                    this.spin.remove(e.getUUID());
                    if (now < until) {
                        continue;
                    }
                    this.flingUntil.remove(e.getUUID());
                }
                double dx = e.getX() - this.x;
                double dz = e.getZ() - this.z;
                double horiz = Math.sqrt(dx * dx + dz * dz);
                if (e.getY() < this.y - 1.0D || e.getY() > this.y + height + 2.0D
                        || horiz > radius) {
                    this.spin.remove(e.getUUID());
                    continue;
                }
                int spins = this.spin.getOrDefault(e.getUUID(), 0) + 1;
                this.spin.put(e.getUUID(), spins);
                double angle = Math.atan2(dz, dx) + 0.42D;
                double speed = Math.max(0.6D, Math.min(radius - 0.3D, horiz * 0.92D));
                double mx = Math.cos(angle) * speed - dx;
                double mz = Math.sin(angle) * speed - dz;
                if (e instanceof net.minecraft.world.entity.Mob mob) {
                    mob.getNavigation().stop();
                }
                double vy = e.getY() < this.y + height - 0.8D ? 0.22D : 0.02D;
                e.setDeltaMovement(mx * 0.55D, vy, mz * 0.55D);
                e.hurtMarked = true;
                if (spins >= spinLimit) {
                    e.setDeltaMovement(0.0D, -0.08D, 0.0D);
                    e.hurtMarked = true;
                    this.flingUntil.put(e.getUUID(), now + 45L);
                    this.spin.remove(e.getUUID());
                }
            }
        }

        /** 齐射：最多锁定 8 个目标各发一炮；没目标就朝八个方向打满射程。 */
        private void fireVolley(net.minecraft.server.level.ServerLevel server) {
            double range = com.maidsmart.angel.AngelVfx.tornadoRange(this.phase);
            double cy = this.y + 1.0D;
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    this.x - range, this.y - 8.0D, this.z - range,
                    this.x + range,
                    this.y + com.maidsmart.angel.AngelVfx.tornadoHeight(this.phase) + 8.0D,
                    this.z + range);
            java.util.List<net.minecraft.world.entity.LivingEntity> targets =
                    new java.util.ArrayList<>();
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                if (e.isAlive() && !skillFriendly(this.caster, e)
                        && e.distanceToSqr(this.x, cy, this.z) <= range * range) {
                    targets.add(e);
                }
            }
            targets.sort(java.util.Comparator.comparingDouble(
                    e -> e.distanceToSqr(this.x, cy, this.z)));
            if (!targets.isEmpty()) {
                // R1752：不改索敌——8 发照旧全打目标；每发按自己的层数独立算伤、逐发叠层
                int n = Math.min(8, targets.size());
                for (int i = 0; i < 8; i++) {
                    this.addShell(server, targets.get(i % n));
                }
            } else {
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * 2.0D * i / 8.0D;
                    this.addShellDir(server, Math.cos(a), Math.sin(a));
                }
            }
        }

        private void addShell(net.minecraft.server.level.ServerLevel server,
                              net.minecraft.world.entity.LivingEntity target) {
            double sx = this.x;
            double sy = this.y + com.maidsmart.angel.AngelVfx.tornadoHeight(this.phase) * 0.5D;
            double sz = this.z;
            double ex = target.getX();
            double ey = target.getY() + target.getBbHeight() * 0.5D;
            double ez = target.getZ();
            double d = Math.sqrt((ex - sx) * (ex - sx) + (ey - sy) * (ey - sy)
                    + (ez - sz) * (ez - sz));
            int flight = Math.max(4, Math.min(20, (int) Math.ceil(d / 1.5D)));
            this.shells.add(new PlayerShell(sx, sy, sz, ex, ey, ez, flight));
        }

        private void addShellDir(net.minecraft.server.level.ServerLevel server,
                                 double ux, double uz) {
            double sx = this.x;
            double sy = this.y + com.maidsmart.angel.AngelVfx.tornadoHeight(this.phase) * 0.5D;
            double sz = this.z;
            double range = com.maidsmart.angel.AngelVfx.tornadoRange(this.phase);
            int flight = Math.max(8, Math.min(30, (int) Math.ceil(range / 1.5D)));
            this.shells.add(new PlayerShell(sx, sy, sz, sx + ux * range, sy, sz + uz * range,
                    flight));
        }

        private void tickShells(net.minecraft.server.level.ServerLevel server) {
            java.util.Iterator<PlayerShell> it = this.shells.iterator();
            while (it.hasNext()) {
                PlayerShell s = it.next();
                s.age++;
                if (s.age > s.flight + 20) {
                    it.remove();
                    continue;
                }
                double t = Math.min(1.0D, s.age / (double) s.flight);
                double px = s.sx + (s.ex - s.sx) * t;
                double py = s.sy + (s.ey - s.sy) * t;
                double pz = s.sz + (s.ez - s.sz) * t;
                net.minecraft.core.BlockPos pos = net.minecraft.core.BlockPos.containing(px, py, pz);
                if (!server.getBlockState(pos).getCollisionShape(server, pos).isEmpty()) {
                    this.shellImpact(server, px, py, pz);
                    it.remove();
                    continue;
                }
                com.maidsmart.angel.AngelVfx.playerShellTrail(server, s.sx, s.sy, s.sz,
                        s.ex, s.ey, s.ez, t);
                if (t >= 1.0D) {
                    this.shellImpact(server, px, py, pz);
                    it.remove();
                }
            }
        }

        /** R1757 / R1758：落点结算——每发固定 10 点 + 随机一种原版伤害类型
         * （指令 / 虚空除外；另排她免疫的坠落 / 撞墙）+ 随机一种负面效果；不再有叠层。 */
        private void shellImpact(net.minecraft.server.level.ServerLevel server,
                                 double px, double py, double pz) {
            double radius = com.maidsmart.angel.AngelVfx.tornadoShellRadius(this.phase);
            com.maidsmart.angel.AngelVfx.playerShellBurst(server, px, py, pz, radius);
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    px - radius, py - radius, pz - radius,
                    px + radius, py + radius, pz + radius);
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                if (!e.isAlive() || e == this.caster || skillFriendly(this.caster, e)) {
                    continue;
                }
                if (e.distanceToSqr(px, py, pz) > radius * radius) {
                    continue;
                }
                // R1859：禁疗按「接触」结算，不再要求 hurt 返回 true——脚本 Boss 会取消
                // 伤害并直接 setHealth 回满，按命中结算就永远挂不上。
                TornadoSuppression.apply(e);
                // R1877：炮弹伤害走 [angel] 配置（默认 10）——叠层机制整体删除（指数叠层挪去狐之梦焰），
                // 伤害类型每发随机抽一种原版类型（指令 / 虚空除外）
                if (e.hurt(randomShellDamage(server, this.caster),
                        spellDamage(this.caster, com.maidsmart.angel.AngelTuning.spellAngelTornadoDamage(), com.maidsmart.angel.AngelTuning.spellPlayerTornadoDamage()))) {
                    if (e.isAlive()) {
                        // R1742：段位专属弹效照她搬——打中才附效，打不中不附
                        this.applyShellEffect(e);
                    }
                }
            }
        }

        /** R1757：龙卷火球的随机原版伤害类型池——每发独立抽一种（排除指令 / 虚空 /
         *  边界，另排她免疫的坠落 / 撞墙，保证对她也是固定 10 点）；按 registryAccess 缓存。 */
        private static Object shellTypeOwner;
        private static final java.util.List<net.minecraft.core.Holder<net.minecraft.world.damagesource.DamageType>>
                SHELL_TYPE_POOL = new java.util.ArrayList<>();

        private static net.minecraft.world.damagesource.DamageSource randomShellDamage(
                net.minecraft.server.level.ServerLevel server,
                net.minecraft.world.entity.LivingEntity caster) {
            try {
                var access = server.registryAccess();
                if (access != shellTypeOwner || SHELL_TYPE_POOL.isEmpty()) {
                    SHELL_TYPE_POOL.clear();
                    var registry = access.registryOrThrow(
                            net.minecraft.core.registries.Registries.DAMAGE_TYPE);
                    for (var holder : registry.holders().toList()) {
                        var loc = holder.unwrapKey()
                                .map(key -> key.location()).orElse(null);
                        if (loc == null || !"minecraft".equals(loc.getNamespace())) {
                            continue;
                        }
                        String path = loc.getPath();
                        if (path.equals("out_of_world") || path.equals("outside_border")
                                || path.equals("generic_kill") || path.equals("fall")
                                || path.equals("fly_into_wall")) {
                            continue;
                        }
                        SHELL_TYPE_POOL.add(holder);
                    }
                    shellTypeOwner = access;
                }
                if (!SHELL_TYPE_POOL.isEmpty()) {
                    var type = SHELL_TYPE_POOL.get(server.random
                            .nextInt(SHELL_TYPE_POOL.size()));
                    return new net.minecraft.world.damagesource.DamageSource(type, caster, caster);
                }
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("MaidSpellCastCompat", t);
            }
            return caster.damageSources().indirectMagic(caster, caster);
        }

        /** R1758：段位弹效改随机负面池——每一发从原版负面效果里随机抽一种（5 秒），
         *  玩家目标仍不吃药水（shellEffect 的 R1528 口径保留）。 */
        private static final String[] SHELL_DEBUFFS = {"slowness", "weakness",
                "mining_fatigue", "nausea", "blindness", "hunger", "poison",
                "wither", "darkness"};

        private void applyShellEffect(net.minecraft.world.entity.LivingEntity e) {
            String path = SHELL_DEBUFFS[this.caster.getRandom()
                    .nextInt(SHELL_DEBUFFS.length)];
            this.shellEffect(e, path, 100, 0);
        }

        /** 药水段效——她的 R1528 口径：玩家只吃点燃，不吃段位药水。 */
        private void shellEffect(net.minecraft.world.entity.LivingEntity e, String path,
                                 int ticks, int amplifier) {
            if (e instanceof net.minecraft.world.entity.player.Player) {
                return;
            }
            var effect = net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                    .get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(
                            "minecraft", path));
            if (effect != null) {
                e.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                        net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT
                                .wrapAsHolder(effect),
                        ticks, amplifier, false, true));
            }
        }

        private void spawnMinis() {
            for (int i = 0; i < 4; i++) {
                MiniTornado m = new MiniTornado();
                m.x = this.x + com.maidsmart.angel.AngelVfx.miniOffsetX(i);
                m.z = this.z + com.maidsmart.angel.AngelVfx.miniOffsetZ(i);
                m.y = this.y;
                m.heading = Math.atan2(m.z - this.z, m.x - this.x);
                this.minis.add(m);
            }
        }

        private void tickMinis(net.minecraft.server.level.ServerLevel server) {
            double radius = com.maidsmart.angel.AngelVfx.miniTornadoFunnelRadius(this.phase);
            double height = com.maidsmart.angel.AngelVfx.miniTornadoHeight(this.phase);
            java.util.Iterator<MiniTornado> it = this.minis.iterator();
            while (it.hasNext()) {
                MiniTornado m = it.next();
                if (++m.life > com.maidsmart.angel.AngelVfx.MINI_LIFE_TICKS) {
                    it.remove();
                    continue;
                }
                net.minecraft.world.entity.LivingEntity chase =
                        m.carrying ? null : this.nearestMiniTarget(server, m);
                double homeDx = m.x - this.x;
                double homeDz = m.z - this.z;
                double homeD = Math.sqrt(homeDx * homeDx + homeDz * homeDz);
                boolean outbound = chase == null && !m.carrying
                        && m.life < com.maidsmart.angel.AngelVfx.MINI_OUT_TICKS
                        && homeD < com.maidsmart.angel.AngelVfx.MINI_OUT_RADIUS;
                if (chase != null) {
                    m.heading = Math.atan2(chase.getZ() - m.z, chase.getX() - m.x);
                } else if (!outbound) {
                    m.heading = Math.atan2(this.z - m.z, this.x - m.x);
                }
                boolean returning = chase == null && !outbound;
                double speed = returning ? com.maidsmart.angel.AngelVfx.MINI_HOME_SPEED
                        : com.maidsmart.angel.AngelVfx.MINI_TORNADO_SPEED;
                m.x += Math.cos(m.heading) * speed;
                m.z += Math.sin(m.heading) * speed;
                m.y = this.y;
                double dx = m.x - this.x;
                double dz = m.z - this.z;
                double d = Math.sqrt(dx * dx + dz * dz);
                boolean release = d <= com.maidsmart.angel.AngelVfx.MINI_RELEASE_DIST;
                int caught = this.miniBurn(server, m, radius, height, speed, release);
                m.carrying = caught > 0 && !release;
                com.maidsmart.angel.AngelVfx.playerMiniTornado(server, m.x, m.y, m.z,
                        this.phase);
                // R1742：小龙卷也拦弹（她的口径：吸附半径 = 漏斗 + 3 格）
                this.tickProjectiles(server, m.x, m.y, m.z, radius + 3.0D, radius, height);
                if (release) {
                    it.remove();
                }
            }
        }

        private net.minecraft.world.entity.LivingEntity nearestMiniTarget(
                net.minecraft.server.level.ServerLevel server, MiniTornado m) {
            double r = com.maidsmart.angel.AngelVfx.MINI_CHASE_RADIUS;
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    m.x - r, m.y - 12.0D, m.z - r, m.x + r, m.y + 12.0D, m.z + r);
            net.minecraft.world.entity.LivingEntity best = null;
            double bestD = r * r;
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                if (!e.isAlive() || skillFriendly(this.caster, e)) {
                    continue;
                }
                double d = e.distanceToSqr(m.x, m.y, m.z);
                if (d <= bestD) {
                    bestD = d;
                    best = e;
                }
            }
            return best;
        }

        /** 小龙卷的狐火帧伤——她非切磋的小龙卷同款：炮弹伤害的 10%/拍 + 点燃 3 秒 + 驮着走。 */
        private int miniBurn(net.minecraft.server.level.ServerLevel server, MiniTornado m,
                             double radius, double height, double speed, boolean release) {
            int caught = 0;
            double boxR = radius + 1.0D;
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    m.x - boxR, m.y - 2.0D, m.z - boxR,
                    m.x + boxR, m.y + height + 2.0D, m.z + boxR);
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                // R1745：小龙卷不捕她——不打、不烧、更不驮回（位移不受影响）
                if (!e.isAlive() || skillFriendly(this.caster, e)
                        || e instanceof com.maidsmart.angel.EntityBulletAngel) {
                    continue;
                }
                double dx = e.getX() - m.x;
                double dz = e.getZ() - m.z;
                double horiz = Math.sqrt(dx * dx + dz * dz);
                if (horiz > radius || e.getY() < m.y - 1.0D
                        || e.getY() > m.y + height + 2.0D) {
                    continue;
                }
                caught++;
                e.setRemainingFireTicks(60);
                e.hurt(this.caster.damageSources().indirectMagic(this.caster, this.caster),
                        spellDamage(this.caster, com.maidsmart.angel.AngelTuning.spellAngelTornadoDamage() * 0.1F, com.maidsmart.angel.AngelTuning.spellPlayerTornadoDamage() * 0.1F));
                // R1815：小龙卷每拍伤害刷新禁疗
                TornadoSuppression.apply(e);
                if (e instanceof net.minecraft.world.entity.Mob mob) {
                    mob.getNavigation().stop();
                }
                if (release) {
                    continue;
                }
                double angle = Math.atan2(dz, dx) + 0.42D;
                double orbitR = Math.max(0.6D, Math.min(radius - 0.3D, horiz * 0.92D));
                double vy = e.getY() < m.y + height - 0.8D ? 0.16D : 0.02D;
                e.setDeltaMovement(new net.minecraft.world.phys.Vec3(
                        (Math.cos(angle) * orbitR - dx) * 0.55D + Math.cos(m.heading) * speed,
                        vy,
                        (Math.sin(angle) * orbitR - dz) * 0.55D + Math.sin(m.heading) * speed));
                e.hurtMarked = true;
            }
            return caught;
        }

        /** R1815：大漏斗接触结算——只处理漏斗内的敌对单位，施法者/友军不碰。 */
        private void hexFunnel(net.minecraft.server.level.ServerLevel server) {
            double radius = com.maidsmart.angel.AngelVfx.tornadoFunnelRadius(this.phase) + 0.5D;
            double height = com.maidsmart.angel.AngelVfx.tornadoHeight(this.phase) + 1.0D;
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    this.x - radius, this.y - 1.0D, this.z - radius,
                    this.x + radius, this.y + height, this.z + radius);
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                if (!e.isAlive() || e == this.caster || skillFriendly(this.caster, e)) {
                    continue;
                }
                double dx = e.getX() - this.x;
                double dz = e.getZ() - this.z;
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                if (e.getY() < this.y - 1.0D || e.getY() > this.y + height) {
                    continue;
                }
                TornadoSuppression.apply(e);
            }
        }

        /** R1815：天使进入玩家龙卷漏斗——清空她自身的负面效果（护佑面）。 */
        private void cleanseTornadoAngels(net.minecraft.server.level.ServerLevel server) {
            double radius = com.maidsmart.angel.AngelVfx.tornadoFunnelRadius(this.phase) + 1.5D;
            double height = com.maidsmart.angel.AngelVfx.tornadoHeight(this.phase) + 2.0D;
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    this.x - radius, this.y - 1.0D, this.z - radius,
                    this.x + radius, this.y + height, this.z + radius);
            for (com.maidsmart.angel.EntityBulletAngel angel : server.getEntitiesOfClass(
                    com.maidsmart.angel.EntityBulletAngel.class, box)) {
                double dx = angel.getX() - this.x;
                double dz = angel.getZ() - this.z;
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                if (angel.getY() < this.y - 1.0D || angel.getY() > this.y + height) {
                    continue;
                }
                TornadoSuppression.clearHarmful(angel);
            }
        }

        @Override
        void end(net.minecraft.server.level.ServerLevel server) {
            com.maidsmart.angel.AngelVfx.skillTornadoPoof(server, this.x, this.y, this.z);
            this.shells.clear();
            this.minis.clear();
        }
    }

    /** R1740 / R1759：她的非切磋陨星雨——每波按敌方数量放陨石（每个敌人头顶一颗，
     *  上限 8），没有敌人才随机撒。 */
    private static final class MeteorRainField extends SkillField {
        private final double x;
        private final double y;
        private final double z;
        private int volleys;
        private int timer;
        /** R1866：至少 3 波——1 级卷轴也要能吃到「同目标翻倍」，否则只有一颗陨石、永远不叠层 */
        private final int maxVolleys;
        /** R1765：本次释放内的叠层表——目标 UUID → 层数；释放结束随雨一起销毁 */
        /** R1765：叠层表——目标 UUID → {层数, 最后命中 tick}；R1867 非切磋跨施法持续累计 */
        final java.util.Map<java.util.UUID, long[]> stacks;

        MeteorRainField(net.minecraft.server.level.ServerLevel level,
                        net.minecraft.world.entity.LivingEntity caster,
                        net.minecraft.world.phys.Vec3 center, int power) {
            super(level, caster, power, Math.max(3, power) * 20 + 60);
            this.maxVolleys = Math.max(3, power);
            java.util.Map<java.util.UUID, long[]> shared =
                    foxStacksFor(caster, level.getGameTime());
            this.stacks = shared != null ? shared : new java.util.concurrent.ConcurrentHashMap<>();
            this.x = center.x;
            this.y = center.y;
            this.z = center.z;
        }

        @Override
        void tick(net.minecraft.server.level.ServerLevel server) {
            if (this.volleys >= this.maxVolleys) {
                return;
            }
            if (--this.timer > 0) {
                return;
            }
            this.timer = 20;
            this.volleys++;
            // R1759：敌方数量决定弹量——每个敌人头顶一颗全程追踪的陨石（上限 8），
            // 没有敌人才随机撒
            java.util.List<net.minecraft.world.entity.LivingEntity> enemies =
                    enemiesAround(server, this.caster, this.x, this.y, this.z, 32.0D, 8);
            if (!enemies.isEmpty()) {
                for (net.minecraft.world.entity.LivingEntity e : enemies) {
                    addSkillField(new MeteorField(server, this.caster, this.stacks, e,
                            e.getY() + 0.55D, 0));
                }
                return;
            }
            double a = server.random.nextDouble() * Math.PI * 2.0D;
            double r = 5.0D + server.random.nextDouble() * 10.0D;
            addSkillField(new MeteorField(server, this.caster, this.stacks, this.x + Math.cos(a) * r,
                    this.z + Math.sin(a) * r, this.y + 0.55D, 0));
        }
    }

    /** R1740 / R1759：一颗会下落的陨星，落点 6.5 格 + 点燃 5 秒；魔法伤对同一目标
     *  指数叠加且只在**单次释放内**累计（R1765：初始 2、每挨一发 ×2，封顶 ×512，
     *  释放结束清零）；对群 +2/目标（上限 +12）。 */
    private static final class MeteorField extends SkillField {
        private static final int FALL_TICKS = 22;
        /** R1749：锁敌目标——下落全程追踪它的落点；随机弹为 null */
        private final net.minecraft.world.entity.LivingEntity track;
        /** R1765：所属那次释放的叠层表（单次释放内多个陨星的 AOE 互叠） */
        private final java.util.Map<java.util.UUID, long[]> stacks;
        private double x;
        private double z;
        private final double impactY;
        private final double topY;
        private final int delay;
        private boolean impacted;

        MeteorField(net.minecraft.server.level.ServerLevel level,
                    net.minecraft.world.entity.LivingEntity caster,
                    java.util.Map<java.util.UUID, long[]> stacks,
                    double x, double z, double impactY, int delay) {
            super(level, caster, 0, delay + FALL_TICKS + 30);
            this.stacks = stacks;
            this.track = null;
            this.x = x;
            this.z = z;
            this.impactY = impactY;
            this.topY = impactY + 18.0D;
            this.delay = delay;
        }

        /** R1749：锁敌弹——每拍把落点跟着目标走，跑不掉 */
        MeteorField(net.minecraft.server.level.ServerLevel level,
                    net.minecraft.world.entity.LivingEntity caster,
                    java.util.Map<java.util.UUID, long[]> stacks,
                    net.minecraft.world.entity.LivingEntity track,
                    double impactY, int delay) {
            super(level, caster, 0, delay + FALL_TICKS + 30);
            this.stacks = stacks;
            this.track = track;
            this.x = track.getX();
            this.z = track.getZ();
            this.impactY = impactY;
            this.topY = impactY + 18.0D;
            this.delay = delay;
        }

        @Override
        void tick(net.minecraft.server.level.ServerLevel server) {
            int fallAge = this.age - this.delay;
            if (fallAge < 0) {
                return;
            }
            double t = Math.min(1.0D, fallAge / (double) FALL_TICKS);
            if (this.track != null && this.track.isAlive() && !this.track.isRemoved()) {
                // R1749：全程追踪目标当前位置
                this.x = this.track.getX();
                this.z = this.track.getZ();
            }
            double py = this.impactY + (this.topY - this.impactY) * (1.0D - t);
            if (t < 1.0D) {
                com.maidsmart.angel.AngelVfx.playerMeteorTrail(server, this.x, py, this.z,
                        fallAge);
                if (fallAge > 2 && this.hitsSomeone(server, this.x, py, this.z)) {
                    this.impact(server, this.x, py, this.z);
                }
                return;
            }
            if (!this.impacted) {
                this.impact(server, this.x, this.impactY, this.z);
            }
        }

        private boolean hitsSomeone(net.minecraft.server.level.ServerLevel server,
                                     double x, double y, double z) {
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    x - 1.4D, y - 1.4D, z - 1.4D, x + 1.4D, y + 1.4D, z + 1.4D);
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                if (e.isAlive() && !skillFriendly(this.caster, e)) {
                    return true;
                }
            }
            return false;
        }

        private void impact(net.minecraft.server.level.ServerLevel server,
                            double x, double y, double z) {
            this.impacted = true;
            this.done = true;
            com.maidsmart.angel.AngelVfx.playerMeteorImpact(server, x, y, z);
            // R1756：范围 4.5 → 6.5；对群收益——落点内每多一个目标，全体伤害 +2（上限 +12）
            double radius = 6.5D;
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    x - radius, y - radius, z - radius, x + radius, y + radius, z + radius);
            java.util.List<net.minecraft.world.entity.LivingEntity> victims =
                    new java.util.ArrayList<>();
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                if (!e.isAlive() || e == this.caster || skillFriendly(this.caster, e)) {
                    continue;
                }
                victims.add(e);
            }
            float meteorBase = spellDamage(this.caster,
                    com.maidsmart.angel.AngelTuning.spellAngelMeteorDamage(),
                    com.maidsmart.angel.AngelTuning.spellPlayerMeteorDamage());
            float bonus = Math.min(victims.size() - 1, 6) * meteorBase;
            long now = server.getGameTime();
            for (net.minecraft.world.entity.LivingEntity e : victims) {
                // R1765：单次释放内多个陨星 AOE 互叠；R1867：非切磋天使改用跨施法持久表，
                // 只有玩家/切磋才随这场雨销毁。初始伤害 2，每再挨一发 ×2（封顶 ×512）。
                long[] rec = this.stacks.computeIfAbsent(e.getUUID(), k -> new long[2]);
                int hits = (int) Math.min(rec[0], 20);
                // R1866：切磋里对玩家不叠层——玩家挑战者只吃固定 2 + 对群加成，
                // 否则 2→4→8 会在第二、三颗陨石就把挑战者秒了。
                boolean duelPlayer = this.caster instanceof com.maidsmart.angel.EntityBulletAngel angel
                        && com.maidsmart.angel.AngelRules.duelProtectionFor(angel)
                        && e instanceof net.minecraft.world.entity.player.Player;
                float magic = duelPlayer
                        ? meteorBase + bonus
                        : meteorBase * (float) Math.pow(2.0D, Math.min(hits, 9)) + bonus;
                e.hurt(this.caster.damageSources().indirectMagic(this.caster, this.caster),
                        magic);
                if (!(e instanceof net.minecraft.world.entity.player.Player) && e.isAlive()) {
                    e.setRemainingFireTicks(100);
                }
                if (!duelPlayer) {
                    rec[0] = Math.min(rec[0] + 1, 20);
                    rec[1] = now;
                }
            }
        }
    }

    /** R1740：她的非切磋雷暴——锁最近的敌人或随机落点，4.5 格 10 点 + 削血 + 点火。 */
    private static final class BoltField extends SkillField {
        private static final int INTERVAL = 10;
        private final double x;
        private final double y;
        private final double z;
        private final int total;
        private int strikes;

        BoltField(net.minecraft.server.level.ServerLevel level,
                  net.minecraft.world.entity.LivingEntity caster,
                  net.minecraft.world.phys.Vec3 center, int power) {
            super(level, caster, power, INTERVAL * (power * 2) + 2);
            this.x = center.x;
            this.y = center.y;
            this.z = center.z;
            this.total = power * 2;
        }

        @Override
        void tick(net.minecraft.server.level.ServerLevel server) {
            if (this.age % INTERVAL != 0 || this.strikes >= this.total) {
                return;
            }
            this.strikes++;
            net.minecraft.world.entity.LivingEntity target = nearestEnemy(server, this.caster,
                    this.x, this.y, this.z, 28.0D);
            double bx;
            double bz;
            if (target != null) {
                bx = target.getX();
                bz = target.getZ();
            } else {
                double a = server.random.nextDouble() * Math.PI * 2.0D;
                double r = 6.0D + server.random.nextDouble() * 9.0D;
                bx = this.x + Math.cos(a) * r;
                bz = this.z + Math.sin(a) * r;
            }
            com.maidsmart.angel.AngelVfx.harmlessBoltAt(server, bx, this.y, bz);
            double radius = 4.5D;
            net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(
                    bx - radius, this.y - 2.0D, bz - radius,
                    bx + radius, this.y + 4.0D, bz + radius);
            for (net.minecraft.world.entity.LivingEntity e : server.getEntitiesOfClass(
                    net.minecraft.world.entity.LivingEntity.class, box)) {
                if (!e.isAlive() || e == this.caster || skillFriendly(this.caster, e)) {
                    continue;
                }
                float lightning = spellDamage(this.caster, com.maidsmart.angel.AngelTuning.spellAngelLightningDamage(), com.maidsmart.angel.AngelTuning.spellPlayerLightningDamage());
                e.hurt(this.caster.damageSources().indirectMagic(this.caster, this.caster),
                        lightning);
                if (!(e instanceof net.minecraft.world.entity.player.Player) && e.isAlive()) {
                    e.setHealth(Math.max(0.0F, e.getHealth() - lightning));
                }
                if (e.isAlive()) {
                    // R1749：落雷差异化——高爆发 + 1.5 秒麻痹（缓速 IV），不再点火（燃烧归狐之梦焰）
                    e.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                            net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN, 30, 3,
                            false, true));
                }
            }
        }
    }

    /** R1740/R1846：她非切磋召的风灵——追 32 格内最近的敌人，伤害与定身随卷轴等级提高。 */
    private static final class SpiritField extends SkillField {
        private final com.maidsmart.angel.AngelRegistry.WindSpirit body;

        SpiritField(net.minecraft.server.level.ServerLevel level,
                    net.minecraft.world.entity.LivingEntity caster,
                    com.maidsmart.angel.AngelRegistry.WindSpirit body, int power) {
            super(level, caster, power, 400);
            this.body = body;
        }

        @Override
        void tick(net.minecraft.server.level.ServerLevel server) {
            if (this.body == null || this.body.isRemoved() || !this.body.isAlive()) {
                this.done = true;
                return;
            }
            net.minecraft.world.entity.LivingEntity foe = nearestEnemy(server, this.caster,
                    this.caster.getX(), this.caster.getY(), this.caster.getZ(), 32.0D);
            if (foe == null) {
                return;
            }
            double dx = foe.getX() - this.body.getX();
            double dy = foe.getY() + foe.getBbHeight() * 0.5D - this.body.getY();
            double dz = foe.getZ() - this.body.getZ();
            double d = Math.sqrt(dx * dx + dy * dy + dz * dz);
            if (d > 2.5D) {
                double step = Math.min(d, 2.4D);
                this.body.setPos(this.body.getX() + dx / d * step,
                        this.body.getY() + dy / d * step,
                        this.body.getZ() + dz / d * step);
                float yaw = (float) (Math.atan2(dz, dx) * 180.0D / Math.PI) - 90.0F;
                this.body.setYRot(yaw);
                this.body.setYBodyRot(yaw);
                return;
            }
            // R1846：伤害 6→10；单只定身 1.2→2 秒（20+4×等级），多只命中可叠加
            skillHurt(this.caster, foe,
                    spellDamage(this.caster, com.maidsmart.angel.AngelTuning.spellAngelWindSpiritDamage() + this.power, com.maidsmart.angel.AngelTuning.spellPlayerWindSpiritDamage() + this.power));
            int pinTicks = 20 + this.power * 4;
            if (foe instanceof com.maidsmart.angel.EntityBulletAngel angel) {
                // R1749：她身上 R1465 每拍清 NoAI——原始 setNoAi(true) 撑不过一拍；
                // 走她自己的定身链（orbStunTicks 闸），并且按 R1846 改成叠加而不是取最大值
                angel.stackDuelStun(pinTicks);
            } else if (foe instanceof net.minecraft.world.entity.Mob mob) {
                // R1846：多只风灵连续命中在剩余时间上叠加；原始 NoAI 取第一次定身前保存的值，
                // 避免第二次把「已定身」当成原始状态、解控后永久宕机
                PinnedMob prev = SPELL_PINS.get(mob.getUUID());
                boolean originalNoAi = prev != null ? prev.noAi : mob.isNoAi();
                long now = server.getGameTime();
                long base = prev != null && prev.until > now ? prev.until : now;
                if (prev == null) {
                    markSpellPinTag(mob, originalNoAi);
                }
                SPELL_PINS.put(mob.getUUID(), new PinnedMob(mob, originalNoAi,
                        base + pinTicks));
                mob.setNoAi(true);
                mob.setDeltaMovement(0.0D, 0.0D, 0.0D);
            }
            this.body.discard();
            this.done = true;
        }

        @Override
        void end(net.minecraft.server.level.ServerLevel server) {
            com.maidsmart.angel.AngelRules.unmarkPlayerCastSpirit(this.body);
            if (this.body != null && !this.body.isRemoved()) {
                this.body.discard();
            }
        }
    }
}
