package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

/**
 * 早期内部四百零三【触发口径收紧】：仅【致死伤害且无保命物品】时收符——低血量不再
 * 触发（否则自保的喝药/搭高/珍珠全成小丑）；有绀珠之药/不死图腾等保命物品时
 * 让保命物品生效，不抢收。
 * 机制：
 * - 女仆受到【致死伤害】（伤害 ≥ 当前血量）且【没有保命物品】（绀珠之药/不死
 *   图腾，SelfPreservationBehavior.hasDeathSaveItem 同口径）→ 尝试收进主人背包
 *   的空魂符（女仆框架 SMART_SLAB_EMPTY），成功则取消伤害；
 * - 触发条件：女仆存活/未移除/未骑乘 + 冷却未到 + 主人是同维度 ServerPlayer 且
 *   在半径内（默认 24 格）+ 主人背包（主手/副手/物品栏）有空魂符；
 * - 动作：新建 SMART_SLAB_HAS_MAID 魂符 → 自己拍快照并校验 Owner（早期内部一千〇七，
 *   issue #40）→ 魂符打自动标记（冷却）→ 放入主人背包空槽 → 主人收到提示 +
 *   再生药水效果（时长=冷却）+ 升级音效 → 女仆实体从世界移除（m_146870_ discard）；
 * - 冷却：成功收符后女仆 persistentData 写冷却时间戳（默认 180 秒），期间不再触发； - 防收放循环：魂符右键释放（MaidAndItemTransformEvent.ToMaid）时把冷却写回女仆 ForgeData，并清掉魂符上的自动标记——释放后冷却期内不会立刻又被收回去。 与自保的关系：自保是"活着保命"（喝药/搭高/珍珠），本功能是"保不住（要死了） 才收符"的兜底——低血量交给自保，只有必死一击且没有保命物品才收。玩家手动用 魂符收/放女仆不受影响（只认自动标记的魂符）。
 */
public final class MaidSoulSpellGuard {

    private static final String AUTO_SAVED_TAG = "maid_hp_low_protect_auto_saved";
    private static final String COOLDOWN_UNTIL_TAG = "maid_hp_low_protect_cooldown_until";
    /** 【R1281】本次冷却的总秒数：HUD 按它画进度条，玩家中途改配置也不会让条子停住。 */
    private static final String COOLDOWN_TOTAL_TAG = "maid_hp_low_protect_cooldown_total";
    /** 早期内部四百三十三：魂符上记录的女仆名——HUD 在女仆还在符里时也能显示"回魂符 · 名字" */
    private static final String AUTO_SAVED_NAME_TAG = "maid_hp_low_protect_auto_name";
    private static final String MAID_INFO_TAG = "MaidInfo";
    private static final String FORGE_DATA_TAG = "ForgeData";
    /** R1507：死亡链路收符时快照的保底血量——0 血快照放出来会当场再死。 */
    private static final float DEATH_SNAPSHOT_HEALTH = 6.0F;
    /** issue #40：废符清扫节流（UUID → 上次清扫的 gameTime）；首次进服没有记录 → 立刻扫一次 */
    private static final java.util.Map<java.util.UUID, Long> LAST_SWEEP =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final net.minecraft.network.chat.Component SUCCESS_MESSAGE =
            net.minecraft.network.chat.Component.m_237113_("你的女仆受到致命伤害，已回到魂符中。");

    private MaidSoulSpellGuard() {
    }

    /**
     * R1507：两个开关拆成两条独立链路——
     * · 致死伤害保护（SOUL_SPELL_LETHAL_GUARD）：伤害结算时的「取消伤害 + 收符」，比死亡快一步；
     * · 致死伤害自动回魂符（SOUL_SPELL_ENABLE）：死亡瞬间的兜底——绕过伤害事件的路
     *   （直接改血/处决技/kill 等）真把她打死了，也在这里拦下收符，免去神龛复活。
     * 各自独立生效，都开时通常走不到死亡链路（伤害链先收走）。
     */
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onMaidDeath(net.minecraftforge.event.entity.living.LivingDeathEvent event) {
        if (!com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_ENABLE.get()) {
            return;
        }
        if (!(event.getEntity() instanceof EntityMaid maid)
                || maid instanceof com.maidsmart.angel.EntityBulletAngel
                || maid.m_9236_().f_46443_) {
            return;
        }
        // 保命物品的触发窗口在伤害/图腾阶段已经过去——能走到死亡就是没保住，收符兜底
        if (tryReturnToSoulSpell(maid, true)) {
            event.setCanceled(true);
        }
    }

    /** 致死伤害保护：伤害 ≥ 当前血量 且 无保命物品 → 尝试收魂符（成功则取消伤害） */
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onMaidDamage(net.minecraftforge.event.entity.living.LivingDamageEvent event) {
        if (!com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_LETHAL_GUARD.get()) {
            return;
        }
        if (!(event.getEntity() instanceof EntityMaid maid)) {
            return;
        }
        // R1463：枪弹天使有自己的复活链，绝不收进魂符（外模 discard 会让登记自愈反复重建）。
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            return;
        }
        if (event.getAmount() < maid.m_21223_()) {
            return; // 非致死
        }
        // 早期内部四百零三：有保命物品（绀珠之药/不死图腾）→ 让保命物品生效，不抢收
        if (SelfPreservationBehavior.hasDeathSaveItem(maid)) {
            return;
        }
        if (tryReturnToSoulSpell(maid, false)) {
            event.setCanceled(true);
            event.setAmount(0.0f);
        }
    }

    /** 魂符释放（ToMaid）→ 把冷却写回女仆数据 + 清自动标记，防收放循环。
     *  早期内部四百零四【冷却起算点修正】：旧版把魂符里存的 until（=收符时刻+180s）
     *  原样写回女仆——释放时剩余冷却 ≈ 175 秒，放下来作战第二次致死必然还在
     *  冷却内 → "第二次正常死亡不收符"的根因。改为【从释放时刻重新起算】：
     *  释放后给足冷却窗口防"放出即死→又收又放"抖振，过了窗口正常作战再死可再收。 */
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onSoulSpellToMaid(
            com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent.ToMaid event) {
        if (event.getMaid().m_9236_().f_46443_) {
            return;
        }
        ItemStack item = event.getItem();
        net.minecraft.nbt.CompoundTag tag = item.m_41783_();
        if (tag == null || !tag.m_128471_(AUTO_SAVED_TAG)) {
            return; // 只处理本功能自动收的魂符
        }
        net.minecraft.nbt.CompoundTag data = event.getData();
        long totalSec = Math.max(1L,
                com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get());
        long until = event.getMaid().m_9236_().m_46467_() + totalSec * 20L;
        writeCooldownToMaidData(data, until, totalSec);
        // 早期内部四百三十九 双保险：若 女仆框架 在事件之后才把 data 应用到实体，直接写实体也能生效
        writeCooldownToMaid(event.getMaid(), until, totalSec);
        // 早期内部【放出即摔死】：收符时存的死亡快照带着"坠落中"状态（FallDistance /
        // 下坠速度 Motion / 着火 Fire / 死亡计时 DeathTime），女仆框架 释放时原样 load →
        // 她以"还在下坠"的姿态出现在落点，落地首 tick 就再吃一次摔落伤害 → 再收符
        // → 再放出，死循环。这里在 女仆框架 load 之前把死亡瞬间状态清干净（data 就是
        // 即将应用给实体的那份 NBT）。
        com.maidsmart.protect.MasterDeathTeleportHandler.sanitizeDeathState(data);
        // 同一份清洗也作用到物品里的女仆数据，防止 女仆框架 从物品读取
        try {
            net.minecraft.nbt.CompoundTag maidInfo = item.m_41698_(MAID_INFO_TAG);
            com.maidsmart.protect.MasterDeathTeleportHandler.sanitizeDeathState(maidInfo);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSoulSpellGuard", ignored);
        }
        tag.m_128473_(AUTO_SAVED_TAG);
    }

    /** 早期内部四百四十一【收符期间冷却条消失修复】：任何"女仆 → 魂符"转换都把女仆当前
     *  仍在计时的回魂符冷却与名字盖到魂符物品上。
     *
     *  旧版的魂符冷却标记只由自动收符路径写入；玩家【手动】用空魂符收女仆时，魂符是
     *  女仆框架 自己 new 的、不带任何标记 → HUD 扫背包查不到 → 冷却条消失（而冷却其实还
     *  记在女仆数据里继续计时，反馈："虽然实际上还在计时，但那样子观感不太好"）。
     *  女仆框架 的 storeMaidData 会发 MaidAndItemTransformEvent.ToItem（反编译实证），在事件
     *  里补标记即可同时覆盖手动/自动两条收符路径；女仆没在冷却时不标记。 */
    @net.minecraftforge.eventbus.api.SubscribeEvent
    public static void onSoulSpellToItem(
            com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent.ToItem event) {
        try {
            EntityMaid maid = event.getMaid();
            if (maid == null || maid.m_9236_().f_46443_) {
                return;
            }
            long until = maid.getPersistentData().m_128454_(COOLDOWN_UNTIL_TAG);
            if (until <= maid.m_9236_().m_46467_()) {
                return; // 女仆没在冷却 → 不标记
            }
            ItemStack item = event.getItem();
            // ToItem 也被相机/胶卷等"存女仆物品"共用——只认魂符，避免在别的物品上留标记
            if (!item.m_150930_(com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_HAS_MAID.get())) {
                return;
            }
            net.minecraft.nbt.CompoundTag tag = item.m_41784_();
            writeCooldown(tag, until, maidCooldownTotalSeconds(maid));
            tag.m_128359_(AUTO_SAVED_NAME_TAG, com.maidsmart.tool.PromaidLog.nameOf(maid));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSoulSpellGuard", ignored);
        }
    }

    /** 核心：尝试把女仆收进主人背包的空魂符。成功返回 true。
     *  R1507：fromDeath=true（死亡链路）时血量已归零——放行「已死」检查，其余照旧。 */
    private static boolean tryReturnToSoulSpell(EntityMaid maid, boolean fromDeath) {
        try {
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
                return false;
            }
            if (maid.m_9236_().f_46443_) {
                return false;
            }
            if (!(maid.m_9236_() instanceof ServerLevel level)) {
                return false;
            }
            if ((!fromDeath && !maid.m_6084_()) || maid.m_213877_() || maid.m_20159_()) {
                return false; // 已死（伤害链路）/已移除/骑乘中不收
            }
            if (isOnCooldown(maid, level)) {
                return false;
            }
            net.minecraft.world.entity.LivingEntity owner = maid.m_269323_();
            if (!(owner instanceof ServerPlayer player)) {
                return false; // 主人不在线/非玩家
            }
            if (player.m_9236_() != maid.m_9236_()) {
                return false; // 不同维度不收（魂符在主人背包，跨维放不进去）
            }
            double radius = com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_OWNER_RADIUS.get();
            if (player.m_20280_(maid) > radius * radius) {
                return false; // 主人太远
            }
            SoulSpellSlot slot = findEmptySoulSpell(player);
            if (slot == null) {
                return false; // 主人背包没有空魂符
            }
            long until = level.m_46467_()
                    + com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get() * 20L;
            ItemStack slab = new ItemStack(
                    com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_HAS_MAID.get());
            // 早期内部一千〇七（issue #40，1.21.1 反馈、两树同修）：不再经过 女仆框架 的
            // storeMaidData，自己拍快照 + 自己校验 Owner。1.21.1 那版 storeMaidData
            // 在物品已有 maid_info 组件时静默不写 → 产出快照为空的废符 → 释放时
            // 女仆框架 读 Owner 崩客户端（javap + 崩溃栈实证）。这里写不进去就不收符，
            // 绝不给玩家发点了就崩的废符。
            net.minecraft.nbt.CompoundTag snapshot = new net.minecraft.nbt.CompoundTag();
            maid.m_20240_(snapshot); // saveWithoutId（与魂符/女仆框架 取回同源）
            if (fromDeath) {
                // R1507：死亡瞬间拍的快照 Health=0、还带着死亡计时——放出来会当场再死
                snapshot.m_128350_("Health", DEATH_SNAPSHOT_HEALTH);
                snapshot.m_128473_("DeathTime");
            }
            // 1.20.1 的 女仆框架 是先 getOrCreateTagElement("MaidInfo") + save、再 post ToItem
            // （javap 实证）——这里保持同一顺序：事件处理器改的就是栈上这一份快照
            slab.m_41784_().m_128365_(MAID_INFO_TAG, snapshot);
            net.minecraftforge.common.MinecraftForge.EVENT_BUS.post(
                    new com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent.ToItem(
                            maid, slab, snapshot));
            if (snapshot.m_128456_() || !snapshot.m_128425_("Owner", 11)) {
                com.maidsmart.tool.PromaidLog.log("回魂符",
                        "快照" + (snapshot.m_128456_() ? "为空" : "缺失 Owner")
                                + "，放弃收符（防发废符）："
                                + com.maidsmart.tool.PromaidLog.nameOf(maid));
                return false;
            }
            // 冷却在快照校验通过后才写：放弃收符时女仆身上不会留下冷却
            long totalSec = Math.max(1L,
                    com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get());
            writeCooldownToMaid(maid, until, totalSec);
            markAutoSaved(slab, until, totalSec);
            // 早期内部四百三十三：把女仆名写进魂符本身——HUD 在"女仆还在符里"的冷却窗口也能显示
            slab.m_41784_().m_128359_(AUTO_SAVED_NAME_TAG, com.maidsmart.tool.PromaidLog.nameOf(maid));
            slot.set(player, slab);
            // 早期内部一千〇八（issue #40 新日志）：先确认她真的离开了世界，再发提示与特效。
            // 现场里"已回到魂符"的提示和符都出现了、她却继续战斗了 50 秒——收符必须
            // "移除成功才算成功"；失败就把符换回空符并清冷却，绝不留下可释放的符 +
            // 还活着的那只（否则之后右键放符会凭空多出一只）。
            boolean removed = false;
            try {
                maid.m_146870_(); // discard：从世界移除（收进魂符）
                removed = maid.m_213877_();
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("MaidSoulSpellGuard", t);
            }
            if (!removed) {
                slot.set(player, new ItemStack(
                        com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_EMPTY.get()));
                maid.getPersistentData().m_128473_(COOLDOWN_UNTIL_TAG);
                com.maidsmart.tool.PromaidLog.log("回魂符",
                        "收符未完成（女仆未被移除）→ 已退回空魂符、不取消伤害："
                                + com.maidsmart.tool.PromaidLog.nameOf(maid));
                return false;
            }
            // 早期内部四百一十二：提示语带上当前 CD 值——玩家不知道冷却机制的
            // 常反馈"第二次就死了不收"，文案点明（0 = 无冷却，措辞区分）
            int cdSec = com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get();
            player.m_5661_(cdSec > 0
                    ? net.minecraft.network.chat.Component.m_237113_(
                    "你的女仆受到致命伤害，已回到魂符中。（存在CD，CD为 " + cdSec + " 秒）")
                    : SUCCESS_MESSAGE, false);
            player.m_7292_(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.f_19590_,
                    com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get() * 20, 0));
            level.m_5594_(null, maid.m_20183_(), net.minecraft.sounds.SoundEvents.f_11778_,
                    net.minecraft.sounds.SoundSource.NEUTRAL, 0.65f, 1.0f);
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSoulSpellGuard", ignored);
            return false;
        }
    }

    private static boolean isOnCooldown(EntityMaid maid, ServerLevel level) {
        return maid.getPersistentData().m_128454_(COOLDOWN_UNTIL_TAG) > level.m_46467_();
    }

    /** 【R1281】把「到期 tick + 本次冷却总秒数」一起写进一份 NBT。 */
    private static void writeCooldown(net.minecraft.nbt.CompoundTag tag, long until, long totalSec) {
        if (tag == null) {
            return;
        }
        tag.m_128356_(COOLDOWN_UNTIL_TAG, until);
        if (totalSec > 0L) {
            tag.m_128356_(COOLDOWN_TOTAL_TAG, totalSec);
        } else {
            tag.m_128473_(COOLDOWN_TOTAL_TAG);
        }
    }

    /** 【R1281】写进女仆 persistentData（收符 / 放符两条路径共用）。 */
    private static void writeCooldownToMaid(EntityMaid maid, long until, long totalSec) {
        if (maid == null) {
            return;
        }
        writeCooldown(maid.getPersistentData(), until, totalSec);
    }

    /** 【R1281】读总秒数；老存档没有这个键 → 0（调用方回退到配置值）。 */
    public static long cooldownTotalSeconds(net.minecraft.nbt.CompoundTag tag) {
        return tag != null && tag.m_128471_(COOLDOWN_TOTAL_TAG)
                ? tag.m_128454_(COOLDOWN_TOTAL_TAG) : 0L;
    }

    /** 【R1281】女仆身上那轮冷却的总秒数（HUD 用）。 */
    public static long maidCooldownTotalSeconds(EntityMaid maid) {
        return maid == null ? 0L : cooldownTotalSeconds(maid.getPersistentData());
    }

    /** 【R1281】魂符物品上那轮冷却的总秒数（HUD 用）。 */
    public static long charmCooldownTotalSeconds(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return 0L;
        }
        return cooldownTotalSeconds(stack.m_41783_());
    }

    // ================== HUD 查询（早期内部四百二十一） ==================

    /**
     * 返回 {剩余秒, 总秒}；未在冷却返回 null。
     * 冷却写入口径与本类一致：收符时写进女仆 persistentData（m_128356_），
     * 释放时（ToMaid）从释放刻重新起算后经 女仆框架 load 回写到 persistentData——
     * 所以只需扫存活女仆的 persistentData 即可覆盖"放出后处于冷却窗口"这一
     * 玩家最需要看到的状态（在符里时本就安全，不显示）。
     */
    public static long[] hudCooldownSeconds(EntityMaid maid, long nowTick) {
        if (maid == null || !com.maidsmart.config.MaidSmartConfig.MISC_COOLDOWN_HUD.get()) {
            return null;
        }
        long until = maid.getPersistentData().m_128454_(COOLDOWN_UNTIL_TAG);
        if (until <= nowTick) {
            return null;
        }
        // 【R1281】总秒数优先读"写冷却那一刻"记下的值：玩家在手册里改了 CD，
        // 已经在计时的那一轮仍按原时长画进度条（否则分母突变，条子会直接停在满格）。
        long totalSec = cooldownTotalSeconds(maid.getPersistentData());
        if (totalSec <= 0L) {
            totalSec = Math.max(1L,
                    com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get());
        }
        long remainSec = (until - nowTick + 19L) / 20L;
        if (remainSec > totalSec) {
            remainSec = totalSec; // 重启后 tickCount 归零的极端情形：显示不超过配置值
        }
        return new long[]{remainSec, totalSec};
    }

    // ================== HUD 查询 · 手上的魂符（早期内部四百三十三） ==================

    /**
     * HUD 用：这枚【自动魂符】自身的冷却到期 tick（0 = 不是自动魂符 / 无冷却）。
     * 覆盖"女仆已被收进符里、实体不存在"这段窗口——旧实现只扫存活女仆的
     * persistentData，收符瞬间就没有任何条目可显示。
     *
     * 早期内部四百四十一：不再要求 AUTO_SAVED_TAG——手动收符的魂符也由 ToItem 钩子盖了
     * 冷却戳，只要带 COOLDOWN_UNTIL_TAG 就该显示。
     */
    public static long charmCooldownUntil(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return 0L;
        }
        net.minecraft.nbt.CompoundTag tag = stack.m_41783_();
        if (tag == null || !tag.m_128471_(COOLDOWN_UNTIL_TAG)) {
            return 0L;
        }
        return tag.m_128454_(COOLDOWN_UNTIL_TAG);
    }

    /** HUD 用：魂符上记录的女仆名（没有则 null） */
    public static String charmMaidName(ItemStack stack) {
        if (stack == null || stack.m_41619_()) {
            return null;
        }
        net.minecraft.nbt.CompoundTag tag = stack.m_41783_();
        if (tag == null || !tag.m_128471_(AUTO_SAVED_NAME_TAG)) {
            return null;
        }
        String s = tag.m_128461_(AUTO_SAVED_NAME_TAG);
        return s == null || s.isBlank() ? null : s;
    }

    /** 魂符打自动标记：冷却时间戳（对齐 maid_survival 结构，用于 HUD 与防收放循环） */
    private static void markAutoSaved(ItemStack slab, long until, long totalSec) {
        net.minecraft.nbt.CompoundTag tag = slab.m_41784_();
        tag.m_128379_(AUTO_SAVED_TAG, true);
        writeCooldown(tag, until, totalSec);
        net.minecraft.nbt.CompoundTag maidInfo = slab.m_41698_(MAID_INFO_TAG);
        if (maidInfo != null) {
            writeCooldownToMaidData(maidInfo, until, totalSec);
        }
    }

    /** 把冷却写进女仆数据（ForgeData 子标签——女仆框架 释放时读 persistentData 的路径） */
    private static void writeCooldownToMaidData(net.minecraft.nbt.CompoundTag data, long until,
                                                 long totalSec) {
        net.minecraft.nbt.CompoundTag forge = data.m_128469_(FORGE_DATA_TAG);
        writeCooldown(forge, until, totalSec);
        data.m_128365_(FORGE_DATA_TAG, forge);
    }

    /** 快照里必须带 Owner（原版 UUID 写成 int 数组）：女仆框架 释放时
     *  {@code getUUID("Owner")} 在键缺失时直接 NPE（javap 实证）——issue #40 的
     *  崩溃点。1.20.1 用根标签下的 MaidInfo 子标签。 */
    private static boolean snapshotHasOwner(ItemStack slab) {
        net.minecraft.nbt.CompoundTag tag = slab.m_41783_();
        if (tag == null || !tag.m_128425_(MAID_INFO_TAG, 10)) {
            return false;
        }
        net.minecraft.nbt.CompoundTag maidInfo = tag.m_128469_(MAID_INFO_TAG);
        return !maidInfo.m_128456_() && maidInfo.m_128425_("Owner", 11);
    }

    // ================== 废符兜底（issue #40） ==================

    /**
     * 每 100 tick 扫一次（首次进服立刻扫一次）玩家背包：把「有 MaidInfo 快照、但快照里没有 Owner」的魂符
     * 换成空魂符。这类符是旧版自动收符可能留下的——女仆框架 释放时读 Owner 必 NPE，
     * 客户端当场崩溃；快照本身已经不可用（空/缺 Owner 都无法还原女仆），换回空符
     * 是唯一安全的回收方式。三个条件同时成立才动：物品是 SMART_SLAB_HAS_MAID、
     * MaidInfo 存在、Owner 缺失或快照为空。
     */
    public static void sweepBrokenSlabs(ServerPlayer player) {
        try {
            long now = player.m_9236_().m_46467_();
            Long last = LAST_SWEEP.get(player.m_20148_());
            if (last != null && now - last < 100L) {
                return;
            }
            LAST_SWEEP.put(player.m_20148_(), now);
            net.minecraft.world.entity.player.Inventory inv = player.m_150109_();
            int fixed = 0;
            for (int i = 0; i < inv.f_35974_.size(); i++) {
                if (isBrokenSlab(inv.f_35974_.get(i))) {
                    inv.f_35974_.set(i, new ItemStack(
                            com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_EMPTY.get()));
                    fixed++;
                }
            }
            if (isBrokenSlab(inv.f_35976_.get(0))) {
                inv.f_35976_.set(0, new ItemStack(
                        com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_EMPTY.get()));
                fixed++;
            }
            if (fixed > 0) {
                com.maidsmart.tool.PromaidLog.log("回魂符", "清理废符 " + fixed
                        + " 枚（快照缺 Owner，释放会崩客户端）→ 已还原为空魂符："
                        + player.m_5446_().getString());
                player.m_5661_(net.minecraft.network.chat.Component.m_237113_(
                        "检测到无法释放的魂符（女仆快照为空），已还原为空魂符。"), false);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSoulSpellGuard", ignored);
        }
    }

    private static boolean isBrokenSlab(ItemStack stack) {
        if (stack == null || stack.m_41619_()
                || !stack.m_150930_(com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_HAS_MAID.get())) {
            return false;
        }
        net.minecraft.nbt.CompoundTag tag = stack.m_41783_();
        if (tag == null || !tag.m_128425_(MAID_INFO_TAG, 10)) {
            return false; // 没有快照：女仆框架 走"无数据"安全分支，不崩
        }
        return !snapshotHasOwner(stack);
    }

    /** 找主人背包里的空魂符（主手 → 副手 → 物品栏） */
    private static SoulSpellSlot findEmptySoulSpell(ServerPlayer player) {
        net.minecraft.world.entity.player.Inventory inv = player.m_150109_();
        if (isEmptySoulSpell(player.m_21205_())) {
            return SoulSpellSlot.mainHand(inv.f_35977_);
        }
        if (isEmptySoulSpell(player.m_21206_())) {
            return SoulSpellSlot.offhand();
        }
        for (int i = 0; i < inv.f_35974_.size(); i++) {
            if (isEmptySoulSpell(inv.f_35974_.get(i))) {
                return SoulSpellSlot.inventory(i);
            }
        }
        return null;
    }

    private static boolean isEmptySoulSpell(ItemStack stack) {
        return stack.m_150930_(com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_EMPTY.get());
    }

    /** 魂符槽位（主手/副手/物品栏下标） */
    private static final class SoulSpellSlot {
        private final int type; // 0=主手 1=副手 2=物品栏
        private final int index;

        private SoulSpellSlot(int type, int index) {
            this.type = type;
            this.index = index;
        }

        static SoulSpellSlot mainHand(int selected) {
            return new SoulSpellSlot(0, selected);
        }

        static SoulSpellSlot offhand() {
            return new SoulSpellSlot(1, -1);
        }

        static SoulSpellSlot inventory(int index) {
            return new SoulSpellSlot(2, index);
        }

        void set(ServerPlayer player, ItemStack stack) {
            net.minecraft.world.entity.player.Inventory inv = player.m_150109_();
            if (this.type == 0) {
                // 早期内部四百四十一：主手 = items[selected]——旧版恒写 items[0]，玩家选中的
                // 不是 0 号槽时会把 0 号槽的东西直接顶掉（物品丢失）而手里的空符还在
                inv.f_35974_.set(this.index, stack);
            } else if (this.type == 1) {
                inv.f_35976_.set(0, stack); // 副手 = offhand[0]（旧版误写 armor 顶掉靴子）
            } else {
                inv.f_35974_.set(this.index, stack);
            }
        }
    }
}
