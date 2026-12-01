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
 *   再生药水效果（时长=冷却）+ 升级音效 → 女仆实体从世界移除（discard discard）；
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
    /** R1507：死亡链路收符时快照的保底血量——0 血快照放出来会当场再死。 */
    private static final float DEATH_SNAPSHOT_HEALTH = 6.0F;
    /**
     * 实体持久化数据的子标签名。早期内部四百三十九：**1.21.1 NeoForge 的键是
     * `NeoForgeData`，不是 Forge 1.20.1 的 `ForgeData`**（javap 补丁版 Entity 实证：
     * `getPersistentData()` 读写的就是 `NeoForgeData`）。旧版把回魂符冷却写进
     * `ForgeData` → 释放女仆后这个值谁也读不到 → 冷却失效、HUD 也消失（反馈）。
     */
    private static final String FORGE_DATA_TAG = "NeoForgeData";
    /** issue #40：废符清扫节流（UUID → 上次清扫的 gameTime）；首次进服没有记录 → 立刻扫一次 */
    private static final java.util.Map<java.util.UUID, Long> LAST_SWEEP =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static final net.minecraft.network.chat.Component SUCCESS_MESSAGE =
            net.minecraft.network.chat.Component.literal("你的女仆受到致命伤害，已回到魂符中。");

    private MaidSoulSpellGuard() {
    }

    /**
     * R1507：两个开关拆成两条独立链路——
     * · 致死伤害保护（SOUL_SPELL_LETHAL_GUARD）：伤害结算时的「取消伤害 + 收符」，比死亡快一步；
     * · 致死伤害自动回魂符（SOUL_SPELL_ENABLE）：死亡瞬间的兜底——绕过伤害事件的路
     *   （直接改血/处决技/kill 等）真把她打死了，也在这里拦下收符，免去神龛复活。
     * 各自独立生效，都开时通常走不到死亡链路（伤害链先收走）。
     */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onMaidDeath(net.neoforged.neoforge.event.entity.living.LivingDeathEvent event) {
        if (!com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_ENABLE.get()) {
            return;
        }
        if (!(event.getEntity() instanceof EntityMaid maid)
                || maid instanceof com.maidsmart.angel.EntityBulletAngel
                || maid.level().isClientSide) {
            return;
        }
        // 保命物品的触发窗口在伤害/图腾阶段已经过去——能走到死亡就是没保住，收符兜底
        if (tryReturnToSoulSpell(maid, true)) {
            event.setCanceled(true);
        }
    }

    /** 致死伤害保护：伤害 ≥ 当前血量 且 无保命物品 → 尝试收魂符（成功则取消伤害） */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onMaidDamage(net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent event) {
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
        if (event.getAmount() < maid.getHealth()) {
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
    @net.neoforged.bus.api.SubscribeEvent
    public static void onSoulSpellToMaid(
            com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent.ToMaid event) {
        if (event.getMaid().level().isClientSide) {
            return;
        }
        ItemStack item = event.getItem();
        net.minecraft.nbt.CompoundTag tag = item.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        if (tag == null || !tag.getBoolean(AUTO_SAVED_TAG)) {
            return; // 只处理本功能自动收的魂符
        }
        net.minecraft.nbt.CompoundTag data = event.getData();
        long totalSec = Math.max(1L,
                com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get());
        long until = event.getMaid().level().getGameTime() + totalSec * 20L;
        writeCooldownToMaidData(data, until, totalSec);
        // 早期内部四百三十九 双保险：若 女仆框架 在事件之后才把 data 应用到实体，直接写实体
        // 也能生效（getPersistentData() 读的就是 NeoForgeData；值相同，无副作用）
        writeCooldownToMaid(event.getMaid(), until, totalSec);
        // 早期内部【放出即摔死】：收符时存的死亡快照带着"坠落中"状态（FallDistance /
        // 下坠速度 Motion / 着火 Fire / 死亡计时 DeathTime），女仆框架 释放时原样 load →
        // 她以"还在下坠"的姿态出现在落点，落地首 tick 就再吃一次摔落伤害 → 再收符
        // → 再放出，死循环。这里在 女仆框架 load 之前把死亡瞬间状态清干净（data 就是
        // 即将应用给实体的那份 NBT）。
        com.maidsmart.protect.MasterDeathTeleportHandler.sanitizeDeathState(data);
        // 同一份清洗也作用到物品里存的 MaidInfo 子标签，防止 女仆框架 从物品读取
        com.maidsmart.protect.MasterDeathTeleportHandler.sanitizeDeathState(
                tag.getCompound(MAID_INFO_TAG));
        tag.remove(AUTO_SAVED_TAG);
        item.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
    }

    /** 早期内部四百四十一【收符期间冷却条消失修复】：任何"女仆 → 魂符"转换都把女仆当前
     *  仍在计时的回魂符冷却与名字盖到魂符物品上。
     *  女仆框架 自己 new 的、不带任何标记 → HUD 扫背包查不到 → 冷却条消失（而冷却其实还
     *  记在女仆数据里继续计时，反馈："虽然实际上还在计时，但那样子观感不太好"）。
     *  女仆框架 的 storeMaidData 会发 MaidAndItemTransformEvent.ToItem（反编译实证：1.21.1 在
     *  AbstractStoreMaidItem、1.20.1 在 ItemSmartSlab），在事件里补标记即可同时覆盖
     *  手动/自动两条收符路径；女仆没在冷却时不标记（手动收符不该凭空出现冷却条）。 */
    @net.neoforged.bus.api.SubscribeEvent
    public static void onSoulSpellToItem(
            com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent.ToItem event) {
        try {
            EntityMaid maid = event.getMaid();
            if (maid == null || maid.level().isClientSide) {
                return;
            }
            long until = ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid)
                    .getPersistentData().getLong(COOLDOWN_UNTIL_TAG);
            if (until <= maid.level().getGameTime()) {
                return; // 女仆没在冷却 → 不标记
            }
            ItemStack item = event.getItem();
            // ToItem 也被相机/胶卷等"存女仆物品"共用——只认魂符，避免在别的物品上留标记
            if (!item.is(com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_HAS_MAID.get())) {
                return;
            }
            net.minecraft.nbt.CompoundTag tag = item.getOrDefault(
                    net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
            writeCooldown(tag, until, maidCooldownTotalSeconds(maid));
            tag.putString(AUTO_SAVED_NAME_TAG, com.maidsmart.tool.PromaidLog.nameOf(maid));
            item.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.of(tag));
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
            if (maid.level().isClientSide) {
                return false;
            }
            if (!(maid.level() instanceof ServerLevel level)) {
                return false;
            }
            if ((!fromDeath && !maid.isAlive()) || maid.isRemoved() || maid.isPassenger()) {
                return false; // 已死（伤害链路）/已移除/骑乘中不收
            }
            if (isOnCooldown(maid, level)) {
                return false;
            }
            net.minecraft.world.entity.LivingEntity owner = maid.getOwner();
            if (!(owner instanceof ServerPlayer player)) {
                return false; // 主人不在线/非玩家
            }
            if (player.level() != maid.level()) {
                return false; // 不同维度不收（魂符在主人背包，跨维放不进去）
            }
            double radius = com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_OWNER_RADIUS.get();
            if (player.distanceToSqr(maid) > radius * radius) {
                return false; // 主人太远
            }
            SoulSpellSlot slot = findEmptySoulSpell(player);
            if (slot == null) {
                return false; // 主人背包没有空魂符
            }
            long until = level.getGameTime()
                    + com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get() * 20L;
            ItemStack slab = new ItemStack(
                    com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_HAS_MAID.get());
            // 早期内部一千〇七（issue #40）：不再经过 女仆框架 的 storeMaidData。1.21.1 那一版
            // 只在物品的 MAID_INFO 组件为 null 时才写快照（javap 实证）；一旦拿到一枚
            // 自带空组件的符，它就静默跳过 → 符里 maid_info={} → 释放时 女仆框架
            // spawnFromStore 读 Owner 直接 NPE 崩客户端。这里自己拍快照、自己写组件，
            // 写完当场校验 Owner：不通过就【放弃收符】——宁可女仆正常死亡，也绝不给
            // 玩家发一枚点了就崩的废符。
            net.minecraft.nbt.CompoundTag snapshot = new net.minecraft.nbt.CompoundTag();
            maid.saveWithoutId(snapshot);
            if (fromDeath) {
                // R1507：死亡瞬间拍的快照 Health=0、还带着死亡计时——放出来会当场再死
                snapshot.putFloat("Health", DEATH_SNAPSHOT_HEALTH);
                snapshot.remove("DeathTime");
            }
            net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(
                    new com.github.tartaricacid.touhoulittlemaid.api.event.MaidAndItemTransformEvent.ToItem(
                            maid, slab, snapshot));
            slab.set(com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent.MAID_INFO.get(),
                    net.minecraft.world.item.component.CustomData.of(snapshot));
            if (!snapshotHasOwner(slab)) {
                com.maidsmart.tool.PromaidLog.log("回魂符",
                        "快照" + (snapshot.isEmpty() ? "为空" : "缺失 Owner")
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
            net.minecraft.nbt.CompoundTag nameTag = slab.getOrDefault(
                    net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
            nameTag.putString(AUTO_SAVED_NAME_TAG, com.maidsmart.tool.PromaidLog.nameOf(maid));
            slab.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.of(nameTag));
            slot.set(player, slab);
            // 早期内部一千〇八（issue #40 新日志）：先确认她真的离开了世界，再发提示与特效。
            // 现场里"已回到魂符"的提示和符都出现了、她却继续战斗了 50 秒——收符必须
            // "移除成功才算成功"；失败就把符换回空符并清冷却，绝不留下可释放的符 +
            // 还活着的那只（否则之后右键放符会凭空多出一只）。
            boolean removed = false;
            try {
                maid.discard(); // 从世界移除（收进魂符）
                removed = maid.isRemoved();
            } catch (Throwable t) {
                com.maidsmart.diag.Diag.swallow("MaidSoulSpellGuard", t);
            }
            if (!removed) {
                slot.set(player, new ItemStack(
                        com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_EMPTY.get()));
                ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid)
                        .getPersistentData().remove(COOLDOWN_UNTIL_TAG);
                com.maidsmart.tool.PromaidLog.log("回魂符",
                        "收符未完成（女仆未被移除）→ 已退回空魂符、不取消伤害："
                                + com.maidsmart.tool.PromaidLog.nameOf(maid));
                return false;
            }
            // 早期内部四百一十二：提示语带上当前 CD 值——玩家不知道冷却机制的
            // 常反馈"第二次就死了不收"，文案点明（0 = 无冷却，措辞区分）
            int cdSec = com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get();
            player.displayClientMessage(cdSec > 0
                    ? net.minecraft.network.chat.Component.literal(
                    "你的女仆受到致命伤害，已回到魂符中。（存在CD，CD为 " + cdSec + " 秒）")
                    : SUCCESS_MESSAGE, false);
            player.addEffect(new net.minecraft.world.effect.MobEffectInstance(
                    net.minecraft.world.effect.MobEffects.UNLUCK,
                    com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get() * 20, 0));
            level.playSound(null, maid.blockPosition(), net.minecraft.sounds.SoundEvents.BUCKET_EMPTY,
                    net.minecraft.sounds.SoundSource.NEUTRAL, 0.65f, 1.0f);
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSoulSpellGuard", ignored);
            return false;
        }
    }

    private static boolean isOnCooldown(EntityMaid maid, ServerLevel level) {
        return ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData().getLong(COOLDOWN_UNTIL_TAG) > level.getGameTime();
    }

    /** 【R1281】把「到期 tick + 本次冷却总秒数」一起写进一份 NBT。 */
    private static void writeCooldown(net.minecraft.nbt.CompoundTag tag, long until, long totalSec) {
        if (tag == null) {
            return;
        }
        tag.putLong(COOLDOWN_UNTIL_TAG, until);
        if (totalSec > 0L) {
            tag.putLong(COOLDOWN_TOTAL_TAG, totalSec);
        } else {
            tag.remove(COOLDOWN_TOTAL_TAG);
        }
    }

    /** 【R1281】写进女仆 persistentData（收符 / 放符两条路径共用）。 */
    private static void writeCooldownToMaid(EntityMaid maid, long until, long totalSec) {
        if (maid == null) {
            return;
        }
        writeCooldown(((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData(), until, totalSec);
    }

    /** 【R1281】读总秒数；老存档没有这个键 → 0（调用方回退到配置值）。 */
    public static long cooldownTotalSeconds(net.minecraft.nbt.CompoundTag tag) {
        return tag != null && tag.contains(COOLDOWN_TOTAL_TAG)
                ? tag.getLong(COOLDOWN_TOTAL_TAG) : 0L;
    }

    /** 【R1281】女仆身上那轮冷却的总秒数（HUD 用）。 */
    public static long maidCooldownTotalSeconds(EntityMaid maid) {
        return maid == null ? 0L : cooldownTotalSeconds(((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData());
    }

    /** 【R1281】魂符物品上那轮冷却的总秒数（HUD 用）。 */
    public static long charmCooldownTotalSeconds(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0L;
        }
        return cooldownTotalSeconds(stack.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY).copyTag());
    }

    // ================== HUD 查询（早期内部四百二十一） ==================

    /**
     * 早期内部四百二十一【冷却可视化】：HUD 用——该女仆的回魂符冷却是否未到。
     * 返回 {剩余秒, 总秒}；未在冷却返回 null。冷却写入口径与本类一致（收符时写
     * 女仆 persistentData，释放时从释放刻重新起算后经 女仆框架 load 回写）。
     */
    public static long[] hudCooldownSeconds(EntityMaid maid, long nowTick) {
        if (maid == null || !com.maidsmart.config.MaidSmartConfig.MISC_COOLDOWN_HUD.get()) {
            return null;
        }
        long until = ((net.neoforged.neoforge.common.extensions.IEntityExtension) maid)
                .getPersistentData().getLong(COOLDOWN_UNTIL_TAG);
        if (until <= nowTick) {
            return null;
        }
        // 【R1281】总秒数优先写冷却那一刻记下的值：手册里改 CD 不会把进度条的分母带偏。
        long totalSec = cooldownTotalSeconds(((net.neoforged.neoforge.common.extensions.IEntityExtension) maid).getPersistentData());
        if (totalSec <= 0L) {
            totalSec = Math.max(1L,
                    com.maidsmart.config.MaidSmartConfig.SOUL_SPELL_COOLDOWN_SECONDS.get());
        }
        long remainSec = (until - nowTick + 19L) / 20L;
        if (remainSec > totalSec) {
            remainSec = totalSec;
        }
        return new long[]{remainSec, totalSec};
    }

    // ================== HUD 查询 · 手上的魂符（早期内部四百三十三） ==================

    /**
     * HUD 用：这枚【自动魂符】自身的冷却到期 tick（0 = 不是自动魂符 / 无冷却）。
     * 覆盖"女仆已被收进符里、实体不存在"这段窗口——旧实现只扫存活女仆的
     * persistentData，收符瞬间就没有任何条目可显示。
     * 冷却戳，只要带 COOLDOWN_UNTIL_TAG 就该显示（AUTO_SAVED_TAG 仍只用于"是否在
     * 释放时重算冷却"的语义）。
     */
    public static long charmCooldownUntil(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return 0L;
        }
        net.minecraft.nbt.CompoundTag tag = stack.getOrDefault(
                net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        if (!tag.contains(COOLDOWN_UNTIL_TAG)) {
            return 0L;
        }
        return tag.getLong(COOLDOWN_UNTIL_TAG);
    }

    /** HUD 用：魂符上记录的女仆名（没有则 null） */
    public static String charmMaidName(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return null;
        }
        net.minecraft.nbt.CompoundTag tag = stack.getOrDefault(
                net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        if (!tag.contains(AUTO_SAVED_NAME_TAG)) {
            return null;
        }
        String s = tag.getString(AUTO_SAVED_NAME_TAG);
        return s == null || s.isBlank() ? null : s;
    }

    /** 魂符打自动标记：冷却时间戳（对齐 maid_survival 结构，用于 HUD 与防收放循环） */
    private static void markAutoSaved(ItemStack slab, long until, long totalSec) {
        net.minecraft.nbt.CompoundTag tag = slab.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
        tag.putBoolean(AUTO_SAVED_TAG, true);
        writeCooldown(tag, until, totalSec);
        net.minecraft.nbt.CompoundTag maidInfo = tag.getCompound(MAID_INFO_TAG);
        if (!maidInfo.isEmpty()) {
            writeCooldownToMaidData(maidInfo, until, totalSec);
            tag.put(MAID_INFO_TAG, maidInfo);
        }
        slab.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(tag));
    }

    /** 把冷却写进女仆数据（持久化子标签 NeoForgeData——女仆框架 释放时读 persistentData 的路径） */
    private static void writeCooldownToMaidData(net.minecraft.nbt.CompoundTag data, long until,
                                                 long totalSec) {
        net.minecraft.nbt.CompoundTag forge = data.getCompound(FORGE_DATA_TAG);
        writeCooldown(forge, until, totalSec);
        data.put(FORGE_DATA_TAG, forge);
    }

    /** 快照里必须带 Owner（原版 UUID 写成 int 数组）：女仆框架 释放时
     *  {@code CompoundTag.getUUID("Owner")} 在键缺失时直接 NPE（javap 实证），
     *  这就是 issue #40 的崩溃点。 */
    private static boolean snapshotHasOwner(ItemStack slab) {
        net.minecraft.world.item.component.CustomData data = slab.get(
                com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent.MAID_INFO.get());
        if (data == null) {
            return false;
        }
        net.minecraft.nbt.CompoundTag tag = data.copyTag();
        return !tag.isEmpty() && tag.contains("Owner", net.minecraft.nbt.Tag.TAG_INT_ARRAY);
    }

    // ================== 废符兜底（issue #40） ==================

    /**
     * 每 100 tick 扫一次（首次进服立刻扫一次）玩家背包：把「有 maid_info 组件、但快照里没有 Owner」的魂符
     * 换成空魂符。这类符是旧版自动收符可能留下的——女仆框架 1.21.1 释放时读 Owner 必
     * NPE，客户端当场崩溃；快照本身已经不可用（空/缺 Owner 都无法还原女仆），换回
     * 空符是唯一安全的回收方式。三个条件同时成立才动：物品是 SMART_SLAB_HAS_MAID、
     * 组件存在、Owner 缺失或快照为空。
     */
    public static void sweepBrokenSlabs(ServerPlayer player) {
        try {
            long now = player.level().getGameTime();
            Long last = LAST_SWEEP.get(player.getUUID());
            if (last != null && now - last < 100L) {
                return;
            }
            LAST_SWEEP.put(player.getUUID(), now);
            net.minecraft.world.entity.player.Inventory inv = player.getInventory();
            int fixed = 0;
            for (int i = 0; i < inv.items.size(); i++) {
                if (isBrokenSlab(inv.items.get(i))) {
                    inv.items.set(i, new ItemStack(
                            com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_EMPTY.get()));
                    fixed++;
                }
            }
            if (isBrokenSlab(inv.offhand.get(0))) {
                inv.offhand.set(0, new ItemStack(
                        com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_EMPTY.get()));
                fixed++;
            }
            if (fixed > 0) {
                com.maidsmart.tool.PromaidLog.log("回魂符", "清理废符 " + fixed
                        + " 枚（快照缺 Owner，释放会崩客户端）→ 已还原为空魂符："
                        + player.getName().getString());
                player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                        "检测到无法释放的魂符（女仆快照为空），已还原为空魂符。"), false);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidSoulSpellGuard", ignored);
        }
    }

    private static boolean isBrokenSlab(ItemStack stack) {
        if (stack.isEmpty()
                || !stack.is(com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_HAS_MAID.get())) {
            return false;
        }
        net.minecraft.world.item.component.CustomData data = stack.get(
                com.github.tartaricacid.touhoulittlemaid.init.InitDataComponent.MAID_INFO.get());
        if (data == null) {
            return false; // 没组件：女仆框架 走"无数据"安全分支，不崩
        }
        return !snapshotHasOwner(stack);
    }

    /** 找主人背包里的空魂符（主手 → 副手 → 物品栏） */
    private static SoulSpellSlot findEmptySoulSpell(ServerPlayer player) {
        net.minecraft.world.entity.player.Inventory inv = player.getInventory();
        if (isEmptySoulSpell(player.getMainHandItem())) {
            return SoulSpellSlot.mainHand(inv.selected);
        }
        if (isEmptySoulSpell(player.getOffhandItem())) {
            return SoulSpellSlot.offhand();
        }
        for (int i = 0; i < inv.items.size(); i++) {
            if (isEmptySoulSpell(inv.items.get(i))) {
                return SoulSpellSlot.inventory(i);
            }
        }
        return null;
    }

    private static boolean isEmptySoulSpell(ItemStack stack) {
        return stack.is(com.github.tartaricacid.touhoulittlemaid.init.InitItems.SMART_SLAB_EMPTY.get());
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
            net.minecraft.world.entity.player.Inventory inv = player.getInventory();
            if (this.type == 0) {
                // 早期内部四百四十一：主手 = items[selected]——旧版恒写 items[0]，玩家选中的
                // 不是 0 号槽时会把 0 号槽的东西直接顶掉（物品丢失）而手里的空符还在
                inv.items.set(this.index, stack);
            } else if (this.type == 1) {
                inv.offhand.set(0, stack); // 副手 = offhand[0]（旧版误写 armor[0] 顶掉靴子）
            } else {
                inv.items.set(this.index, stack);
            }
        }
    }
}
