package com.maidsmart.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.ai.behavior.Behavior;

import java.util.Collections;

/**
 * 任务工具自动装备行为（早期内部）——core 行为，任何 activity 都运行。
 *
 * 在 canUse 里直接执行换工具并返回 false：行为从不占用运行槽位，每 tick 被
 * 调度器评估一次，换完即停，不影响任何其他行为。行为幂等——主手已是合适
 * 工具时零开销（一次物品判断）。覆盖任务：攻击/弓/弩/三叉戟/挖矿（见
 * MaidToolAutoEquip.ensureForTask 的任务 UID 映射）。
 */
public class MaidToolAutoEquipBehavior extends Behavior<EntityMaid> {
    public MaidToolAutoEquipBehavior() {
        super(Collections.emptyMap());
    }

    @Override
    protected boolean checkExtraStartConditions(ServerLevel level, EntityMaid maid) {
        // 【早期内部一千〇二十】长矛被玩家从手槽拿走/换掉后，原版 useItem 仍指着旧对象
        // → 视觉上"举着拿不下来的矛"、后续耐久还扣在玩家背包那份上。本行为是 core
        // 行为、任何 activity 每 tick 都跑，放这里兜住所有玩法（含空袭/扫帚/跟随）。
        com.maidsmart.combat.SpearCoreCompat.guardStaleUse(maid);
        // 早期内部九百八十二：无目标静默窗口的"切空闲 / 切回工作"由常驻 core 行为驱动
        // （她切到空闲任务后，挖矿/伐木行为本身已经不再 tick，必须挂在"任何 activity 都跑"的地方）
        com.maidsmart.task.MaidWorkBehavior.tickWorkIdleSwitch(maid, level.getGameTime());
        // 早期内部一千〇六【指标石·最高优先级】：临时搭建期间移动钉死 + 任务被改走就抓回——
        // 她的建造行为只在 WORK 活动评估，活动空档与任务被劫都要靠这个常驻 core 行为兜住
        com.maidsmart.build.IndexStoneService.tickPriority(maid, level.getGameTime());
        // 早期内部五百九十一【炸弹动作的归收入口】：放置/充能/投掷/起爆那一刻副手会短暂举起
        // 正在用的那件（黑曜石 / 末地水晶 / 重生锚 / 床 / TNT，见 BombPose），到点在这里原样还回去——
        // 本行为是 core 行为、任何 activity 都跑、每 tick 一次，所以即使动作链路被强杀（切任务/死亡），
        // 最迟十几 tick 后也会自动还原，不会把盾牌/食物顶掉。无记录时零开销。
        com.maidsmart.combat.BombPose.tick(maid);
        // 【R1281】"持续喝"的音效节奏（每 4 拍一声，与手里的瓶子同步走完）
        com.maidsmart.combat.MaidDrinkFx.tick(maid);
        // R1462：喝药姿势倒计时移到 女仆 tick 事件；脑重建不会再把它丢成永久使用态。
        // 早期内部六百〇八：本句原先在下面"飞行作战任务"分支里（早期内部五百一十一），
        // 只有空袭/远战任务才跑到 —— 而 六百〇八 的【飞行跟随】根本不是飞行任务，
        // 于是她挂着烟花追主人的整段时间里，副手一直顶着那枚烟花模型收不回来。
        // 挪到 BombPose 旁边这个**无条件区域**：任何玩法（含飞行跟随）、甚至行为被强杀，
        // 最迟 10 tick 都会把盾牌/食物原样换回去。无记录时零开销（先判空 Map）。
        com.maidsmart.combat.FlightFireworkPose.tick(maid);
        // R1463：天使复活/入场/退场期间禁止任何自动换装——她刚主动清空全部装备，
        // 这里再补回主手/鞘翅会让复活演出与空战状态互相拉扯。
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                && (angel.isReviving() || angel.isIntro() || angel.isDying() || angel.isFarewell())) {
            return false;
        }
        // 早期内部五百九十：傀儡模式（第三方玩法）期间【不自动换装】——她的主手要一直
        // 拿着那个模组的道具（万能手杖），换掉就等于把她的玩法拆了
        if (com.maidsmart.compat.MaidModeCompat.isPuppetMode(maid)) {
            return false;
        }
        if (!com.maidsmart.config.MaidSmartConfig.MISC_TOOL_AUTO_EQUIP.get()) {
            return false; // 早期内部八百五十九：关 = 回原版（主手完全听玩家）
        }
        // 早期内部「扫帚模式」：**照远程空袭一样自己换武器**。
        // 【为什么必须自动换】玩家实测反馈："女仆虽然可以骑上扫帚，但是没有办法给她更换武器，
        // 毕竟一个右击就坐上去了"——她骑在扫帚上时玩家右键就是上/下扫帚，打不开她的背包界面，
        // 于是"自动换装"成了骑乘期间唯一的主手武器入口。。
        // 【怎么换】只调 MaidToolAutoEquip.ensureForTask：扫帚任务的 UID 不在它的特殊表里，
        // 于是落到末尾那条"实现了 攻击任务接口 的模组战斗任务 → 用任务自带的 isWeapon 匹配"
        // 分支，而 MaidBroomTask.isWeapon 就是 MaidFlightKit.isRangedWeapon —— 即"从背包里挑
        // 一把远程武器换到主手"，与远程空袭同一口径、同一份实现（不是抄一份）。 顺带把主手那把扫帚腾出来（她掏出扫帚物品时主手会空，换装再从背包取武器）。 **刻意不并进下面那个飞行分支**：那个分支会给她穿鞘翅、跑空袭索敌探针与牵引绳 （equip / FlightTargetProbe / MaidFlightRecall / notifyNotReady），而扫帚模式 既不背鞘翅也不滑翔——并进去等于凭空给她长出翅膀。这里只做"换武器"这一件事。
        if (com.maidsmart.combat.MaidBroomKit.isBroomTask(maid)) {
            // R1634：专属槽位里有法术书、身上又没有任何实体远程武器时，法术就是唯一武器；
            // 别把背包里的弓弩硬塞进主手（换装判据会把"没有可用远程武器"当成缺件反复折腾）。
            if (com.maidsmart.combat.MaidBroomKit.isSpellCaster(maid)
                    && !com.maidsmart.combat.MaidFlightKit.hasRangedWeaponOnly(maid)) {
                return false;
            }
            MaidToolAutoEquip.ensureForTask(maid);
            // 【早期内部七百一十二】主手那把打不响（弹药/能量耗尽）时**先翻背包换一把能接着打的**
            // ——
            //
            // 上面 ensureForTask 只按武器评分挑"最好的一把"（不看弹药）；这一行补上"打得响"
            // 这一条，与空袭 equip() 走的是**同一个方法**（口径只有一处）。
            com.maidsmart.combat.MaidFlightKit.ensureUsableRangedWeapon(maid);
            return false;
        }
        // 早期内部：飞行作战（近战/远战）下【不自动切换武器/盾】——玩家指定什么就是什么；
        // 换装只由 MaidFlightKit.equip 负责"补齐三件套"，不做主手武器择优替换
        if (com.maidsmart.combat.MaidFlightKit.isFlightTask(maid)) {
            // 早期内部四百九十六【一穿上就渲染鞘翅】：
            // 行为要【先有攻击目标】才会 tick（currentTarget == null 直接 return）。于是切到
            // 空袭任务后、还没遇到敌人时，鞘翅根本没被穿到胸甲槽，而渲染层的显示条件正是
            // "胸甲槽穿着可用鞘翅"（LayerMaidElytra 判 isUsableElytra(chest)）——玩家看到
            // 的现象就是"必须起飞（=接敌）一次，鞘翅才出现"。反馈原文即此。
            // 修法：在【本 core 行为】里也补齐三件套。本行为任何 activity 都跑、每 tick 一次，
            // 且 equip() 是幂等的（主手已是本任务合法武器、胸甲已有可用鞘翅、且烟花在身上
            // 任意位置时零操作、零开销），所以放在这里是安全的，与行为里的那次调用互不冲突、重复调用无副作用。 发射路径自己造弹体、不需要手持）——副手留给盾牌/食物。 这样"切到任务即穿戴整齐、立刻渲染"，与玩家背上鞘翅的表现一致。
            com.maidsmart.combat.MaidFlightKit.equip(maid);
            // 早期内部五百一十一【放烟花时副手亮一下烟花模型】的**回收入口**：
            // 本行为是 core 行为、任何 activity 都跑、每 tick 一次，所以把"到点归还原副手物品"
            // 放在这里最可靠——即使飞行行为被强杀（切任务/目标丢失/死亡），最迟 10 tick 后
            // 也会自动把盾牌/食物换回去，绝不永久占用副手。无记录时零开销（先判空 Map）。
            // 原先挂在这个分支里她收不回副手）。
            // 没有攻击目标时，按 女仆框架 原版那条链逐环计数（候选/存活/可攻击/
            // 活动范围内/有视线）并落盘，用来定位"到底哪一环把目标滤掉了"。
            // 挂在本 core 行为上（任何 activity 都跑、每 tick 一次）是为了拿到 真实的排班活动字段——搜索盒子正是按它分流的。有目标时静默。 配置 combat.flightRecallDistance，0=关闭）的球内找不到主人 → 立刻传送回主人身边 （与排班表的人工传送同一条强制链路）。 挂在本 core 行为上的理由：① 任何 activity 都跑、每 tick 一次 = "立即"； ② 空袭行为本身要"有攻击目标"才 tick，而本条要管的恰恰是**目标已经死了**之后 "她还挂在几百格高空"的那段（旧版那段谁都不拉她：同维度拉回/跨维度跟随/ 女仆框架 原版 teleportToOwner 三条链路全都主动放行"飞行作战空中"）。 详细口径（为什么不查 home、为什么只在空中生效、为什么跨维度不抢）见 MaidFlightRecall 的类注释。
            com.maidsmart.combat.MaidFlightRecall.tick(maid);
            // 早期内部四百八十八【缺装备提示改为"进入即报"】：本行为是 core 行为
            // （任何 activity 都跑、每 tick 一次），而飞行作战行为要等有敌人才启动——
            // 旧版把提示写在那里面，于是"没有敌人时缺装备永远不报，只有遇到敌人才说一句"
            // （反馈："应该是一进入到这个模式就发现缺乏了然后发一条系统消息"）。
            // 在这里检查 = 切到该任务立刻报；三件齐备时该方法会清冷却（补齐→又缺能立刻再报）。
            com.maidsmart.combat.MaidFlightCombatBehavior.notifyNotReady(
                    maid, level.getGameTime());
            return false;
        }
        if (maid instanceof com.maidsmart.angel.EntityBulletAngel) {
            return false; // Boss 的主手/副手由 AngelLoadout 按段指定，禁止自动择优替换
        }
        MaidToolAutoEquip.ensureForTask(maid);
        // 早期内部：战斗状态自动装备副手盾牌（空手才换、爆盾自动补）
        MaidToolAutoEquip.ensureShieldForCombat(maid);
        // 早期内部：建造模式强制坐下（core 行为每 tick 触发——玩家无法让她站起，
        // 建造不再被跟随传送拉走；切任务自动站起）
        com.maidsmart.build.MaidBuildBehavior.tickBuildSit(maid);
        return false; // 永不启动——只在 canUse 里换工具，不占行为槽
    }
}
