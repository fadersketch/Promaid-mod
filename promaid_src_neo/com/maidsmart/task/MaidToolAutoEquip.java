package com.maidsmart.task;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.PickaxeItem;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.items.IItemHandlerModifiable;

import java.util.function.Predicate;

/**
 * 任务工具自动装备（早期内部）。
 * 把"挖矿自动装备镐子"的机制推广到原 mod 的全部战斗任务：女仆主手没有当前
 * 任务需要的工具时，自动从背包（getMaidInv）换到主手：
 * - maid_smart:mine（挖矿）→ 镐（挑等级最高的一把：钻石 &gt; 铁 &gt; 石 &gt; 木/金）
 * - 女仆框架:attack（攻击）→ 近战武器（带攻击力属性的物品：剑/斧/三叉戟）
 * - 女仆框架:ranged_attack（弓）→ 弓
 * - 女仆框架:crossbow_attack（弩）→ 弩
 * - 女仆框架:trident_attack（三叉戟）→ 三叉戟
 * 【关键修复】早期内部 旧版 equipPickaxe 把镐写进了错误的位置：getMaidInv() 是
 * 36 格背包（MaidBackpackHandler），不是主手！女仆的主手/副手是独立的
 * getHandsInvWrapper()（Forge EntityHandsInvWrapper，slot 0 = 主手）。旧版把镐
 * 塞进背包 slot 0，真正的主手依然是空的 → "镐放背包没装备"依旧存在。
 * 本类统一通过 getHandsInvWrapper() 换装，主手原物品放回背包腾出的那格（1:1 互换）。
 */
public final class MaidToolAutoEquip {
    private MaidToolAutoEquip() {
    }

    /** 主手没有当前任务需要的工具时，从背包装备一把；换好/已是合适工具返回 true。
     *  早期内部：换武器按【任务词条匹配】——主手物品符合当前任务类型（攻击=近战
     *  武器、弓=弓、弩=弩、三叉戟=三叉戟、弹幕=御币）就不换（玩家战术安排优先）；
     *  不符合词条（攻击模式拿弓 / 弓模式拿剑）→ 从背包挑评分最高的一把换。
     *  早期内部：评分统一为武器评分（weaponScore）——DPS（最终结算，算不出则
     *  DPH）> 耐久 > 附魔词条数，所有战斗任务共用。挖矿机制不变
     *  （ensurePickaxeIfEmpty + ensureForTarget 按目标矿升级，评分=耐久>附魔）。 */
    public static boolean ensureForTask(EntityMaid maid) {
        try {
            ResourceLocation uid = maid.getTask().getUid();
            // 早期内部c：SRG 实测（javap 字节码）：getNamespace = getNamespace（返回
            // 构造器参数 1 存入的 namespace），getPath = getPath。旧版颠倒 →
            // ns 拿到 path、path 拿到 namespace → 任何任务都匹配不上 → 自动装备
            // 从未生效（"挖矿不装备镐/攻击不装备武器"的另一重根因）。
            String ns = uid.getNamespace(); // getNamespace（SRG）
            String path = uid.getPath(); // getPath（SRG）
            Predicate<ItemStack> need;
            java.util.function.ToLongFunction<ItemStack> scorer;
            if ("maid_smart".equals(ns) && "mine".equals(path)) {
                // 早期内部：挖矿【只保证主手有镐】——空手/非镐才从背包装一把，绝不追求
                // 背包最高级（无条件切最高级 = 反馈的换镐问题，由每 tick 的
                // MaidToolAutoEquipBehavior 反复触发）。按目标矿换镐交给
                // MaidMineBehavior.ensureForTarget：手中够用不换、不够才换能挖的。
                // 早期内部：挖矿【不再任务级自动换镐】——反馈"一切换到挖矿模式
                // 就判定换镐太心急"：换镐完全改为【发现矿石后】由
                // MaidMineBehavior.ensureForTarget 判定（找到目标矿时检查手中镐能否
                // 挖，不够才从背包装备能挖的）；空手状态等发现矿石再说
                return false;
            } else if ("touhou_little_maid".equals(ns)) {
                switch (path) {
                    case "attack" -> {
                        need = MaidToolAutoEquip::isMeleeWeapon;
                        // 早期内部：近战评分 = 武器评分（DPS>耐久>附魔）——旧版
                        // meleeScore 只看攻击力（满耐久无附魔的剑压过半耐久锋利剑）。
                        scorer = MaidToolAutoEquip::weaponScore;
                    }
                    case "ranged_attack" -> {
                        need = s -> s.getItem() instanceof BowItem;
                        scorer = MaidToolAutoEquip::weaponScore;
                    }
                    case "crossbow_attack" -> {
                        need = s -> s.getItem() instanceof CrossbowItem;
                        scorer = MaidToolAutoEquip::weaponScore;
                    }
                    case "trident_attack" -> {
                        // 【R1275】激流三叉戟不进来：它压根投不出去（原版字节码实证，
                        // 见 MaidFlightKit.isRiptide），换到主手只是举起来又放下。
                        need = s -> s.getItem() instanceof TridentItem
                                && !com.maidsmart.combat.MaidFlightKit.isRiptide(s);
                        scorer = MaidToolAutoEquip::weaponScore;
                    }
                    case "danmaku_attack" -> {
                        // 早期内部：弹幕任务自动装备御币——主手不是御币就从背包
                        // 掏一把（旧版 default 直接 return false：弹幕女仆空手/拿剑
                        // 时永远不掏出御币，弹幕任务形同虚设）
                        need = com.github.tartaricacid.touhoulittlemaid.item.ItemHakureiGohei::isGohei;
                        scorer = MaidToolAutoEquip::weaponScore;
                    }
                    case "fishing" -> {
                        // 早期内部 终审二（反馈：钓鱼也不会自己换钓鱼竿，优先级应与武器一致）：
                        // 女仆框架 TaskFishing 的条件就是主手 FISHING_ROD_CAST（javap 实证）——
                        // 主手不是钓鱼竿时任务根本不开始。词条匹配与武器同款：符合不换、
                        // 不符合从背包装一把（评分按武器评分：耐久>附魔）。
                        need = s -> s.getItem() instanceof net.minecraft.world.item.FishingRodItem;
                        scorer = MaidToolAutoEquip::weaponScore;
                    }
                    case "gun_attack" -> {
                        // 早期内部：枪械任务（枪械外模/载具外模）自动装枪——主手不是枪就从
                        // 背包掏一把（开枪/换弹由 女仆框架 gun_attack 任务负责，这里只管装备）。
                        // 评分 = 武器评分 + 背包有弹药的枪加成（同分时优先弹药充足的枪）；
                        // 早期内部 终审二：能量枪（二次灾变等）自带充能不吃弹药——加分判定
                        // 对能量枪恒真，否则评分垫底永远装不上（"二次灾变用不了"的一环）
                        final EntityMaid gunMaid = maid;
                        need = com.maidsmart.combat.GunCompat::isGun;
                        scorer = stack -> {
                            long base = weaponScore(stack);
                            // 早期内部六百六十六：改成**按这把枪**判"喂得上弹吗"（旧版是
                            // "背包里有任意弹药就算"——于是对得上弹的那把和对不上的那把同分，
                            // 甚至装了打不响的那把，见 GunCompat.isGunReady 的类注释；
                            // 能量武器的免检由枪械 mod 自己的判定回答，不再这里另写一份）
                            // 早期内部一千〇三：判据升为 isGunReady——弹药只在精妙背包里
                            // （可从额外容器补给）的那把枪也享受加成，保证"补得上弹的那把"
                            // 被换到主手（她拿的就是我们供得上的那把）。
                            boolean ready = com.maidsmart.combat.GunCompat.isGunReady(gunMaid, stack);
                            return base + (ready ? 1_000_000L : 0L);
                        };
                        // 早期内部一千〇三【精妙背包弹药桥】：枪任务期间持续盯着——哪把枪
                        // 喂不上也换不上、而弹药在她的额外容器（饰品栏里的精妙背包/旅行者背包）
                        // 里时，请 女仆框架 搬一组进她自己的背包（枪械外模/SBW 的换弹只扫她自己背包那一份，
                        // javap 实证）。本行为是 core 行为、任何 activity 每 tick 都跑
                        // （见 MaidToolAutoEquipBehavior），枪打空后很快补上。
                        ensureGunAmmoFromExtra(maid);
                    }
                    case "shears" -> {
                        // 早期内部一百八十四（反馈："剪刀模式下，女仆不会尝试拿起
                        // 包里面的剪刀。这边替换的逻辑应该跟挖矿模式是一样的"）：
                        // 女仆框架 TaskShears 的换装只在 onFunctionCallSwitch（任务切换瞬间）
                        // 触发（javap 实证：主手不能执行 SHEARS_HARVEST ToolAction →
                        // tryEquipFromBackpack，装不上 → MISSING_REQUIRED_ITEM）——排班
                        // 直接 setTask、背包装剪刀后再切任务等路径全漏掉，表现为"剪刀
                        // 模式不拿背包里的剪刀"。补每 tick 词条（与挖矿"保证主手有镐"
                        // 同构）：主手能剪（forge:shears 标签）→ 不换；不能 → 从背包挑 一把。评分走武器评分——剪刀无攻击力自动落到 附魔>耐久 段。
                        need = MaidToolAutoEquip::isShearsLike;
                        scorer = MaidToolAutoEquip::weaponScore;
                    }
                    default -> {
                        return false; // 其他任务（待命/工作）不需要工具
                    }
                }
            } else if (com.maidsmart.combat.MaidSpearTask.UID.equals(uid)) {
                // 【R1275】长矛作战的评分不能走通用 weaponScore：那是"伤害 × 攻速"的
                // DPS。长矛的伤害来自 长矛外模 的蓄力结算（基础伤害 + 相对速度），
                // 攻速只是挥砍节奏——金矛攻速最高、基础伤害最低（SpearStats：金
                // 0.0 / 铁 2.0 / 钻石 3.0 / 下界合金 4.0），按 DPS 排会把金矛顶到最
                // 前面（实测反馈"拿了金矛不用下界合金矛"）。主手那把长矛符合同类
                // 词条时照旧不换（尊重玩家安排），只有主手不是长矛才进背包挑。
                need = com.maidsmart.combat.SpearCoreCompat::isSpear;
                scorer = MaidToolAutoEquip::spearScore;
            } else if (com.maidsmart.combat.MaidSpellCompat.isSpellTask(maid)) {
                // 早期内部五百五十九 → 早期内部六百三十二【法术任务下完全不动主手】。
                // 【五百五十九当时改了什么】权威血量的两个法术任务（近战法术/远程法术）
                // isWeapon **恒 true**（javap 实证: 方法体只有 iconst_1; ireturn）——走"任务自带
                // 判据"对我们等于"万物皆武器"，旧路径会把背包里最高 DPS 的冷兵器（剑/斧）塞进
                // 法术模式的主手。当时收紧为两条：① 她得**真的带着法术装备**才开放切换；
                // ② 换也只换**法术装备**（附属 provider 认的法术书/法器）。
                // 【六百三十二：② 这一条本身就是干涉】反馈原文：「法术战斗模式会把诡厄巫法的
                // 聚晶袋当作主武器，把剑放主手他会自己换成聚晶袋」。聚晶袋（召唤术外模 `FocusBag`） 正是附属 `召唤术外模Provider` 认的"法术书"（反编译实证：`isSpellBook = item instanceof FocusBag`）——于是"只换法术装备"落到 召唤术外模 上就是"每 tick 把玩家的 剑换成袋子"。为什么这只有坏处： ① 施法**不需要**她主手拿东西：召唤术外模 走附属自己的数据 （`Maid召唤术外模SpellData.getSpellBook()/getCurrentStaff()/getCurrentFocus()`） + `FocusBagItemHandler` 读袋内容，法杖由 `findSpellStaff` 扫 `maid.getAvailableInv(true)` 得到，附属还有 `WandUtilMixin` 把 召唤术外模 的 `findWand/findFocus` 直接替换成她数据里那两件；ISS 那条我们更早就实证 "不看主手"（法术书放饰品栏照样放）。⇒ 把袋子塞进主手是**零收益**动作。 ② 主手却是"近战那一半"的伤害来源：`SimplifiedSpellCaster.executeCombat` （近战法术任务每 tick 的入口）施法之后紧跟着 `doHurtTarget` + `swing(MAIN_HAND)`——主手拿什么就打什么伤害。换成聚晶袋 = 她的近战掉到 拳头级，玩家放剑的意图被每 tick 抹掉。 ③ 主手还是某些 provider 的**施法前提**：`SlashBladeProvider .processContinuousCasting` 取 `maid.getMainHandItem()`，不是拔刀剑就直接 return（现场日志 "continuous aborted: mainHand is not slashblade"）， `initiateCasting` 也拿主手那把刀做连段。而拔刀剑默认在 `combat.spellGearIgnore` 里 → 它不符合我们的"法术装备"词条 → 只要她背包里 还有**别的** provider 的装备，我们就会把刀从她手里换走 → 附属吟唱当场断。 ④ 附属从不写她的手：整个 jar `setItemInHand` 零引用，只有 4 处**读**主手 （SlashBladeProvider ×3、SimplifiedSpellCaster ×1）——"主手拿什么"是玩家 与附属的事，不是我们的。 【所以】法术任务下本方法一律返回 false：不换武器、也不介入她的换装节奏。 这个分支**必须显式留着**——法术任务实现了 `攻击任务接口`（`IRangedAttackTask`）， 少了它就会落到下面的"模组战斗任务"分支，走附属恒真的 `isWeapon` → 又变成 "万物皆武器"（五百五十九 之前的老毛病）。`maidHasSpells` 仍由自主参战闸门 （`AutoCombatPools`）使用，不因本条失去消费者。
                return false;
            } else {
                // 早期内部一百零三：模组战斗任务（拔刀剑/slashblade/ef_tlm/truepower
                // 等）自动装备武器——旧版只处理 女仆框架 命名空间，模组任务
                // 全部 return false → 拔刀剑模式不会自动装到主手。修复：检测任务是否
                // 实现 攻击任务接口，若是则用任务自带的 isWeapon 方法匹配武器。
                if (maid.getTask() instanceof com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask atk) {
                    // 早期内部一百四十八：走兼容判定（CombatTaskCompat.isWeapon）——
                    // ef_tlm:fight_mode_task 未覆写 isWeapon（默认恒 false），必须用
                    // isWeaponCap 反射，否则战斗动画外模武器永远不会被自动装备
                    need = s -> !s.isEmpty()
                            && com.maidsmart.combat.CombatTaskCompat.isWeapon(maid, atk, s);
                    scorer = MaidToolAutoEquip::weaponScore;
                } else {
                    return false;
                }
            }
            // 早期内部：按任务词条匹配——符合不换，不符合才换（挑最高分）
            return equipIfMismatched(maid, need, scorer);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", ignored);
            return false;
        }
    }

    /** 早期内部一千〇三【精妙背包弹药桥】：枪械任务每 tick 的补弹入口——把"额外容器
     *  （饰品栏里的精妙背包/旅行者背包）里的弹药"搬进她自己的背包。唯一实现在
     *  {@code GunCompat#fetchAmmoIfNeeded}（与飞行/扫帚的枪械状态机共用，不各写一份）；
     *  没装枪械 mod / 没额外容器 / 弹药本来就够时不产生任何行为。 */
    private static void ensureGunAmmoFromExtra(EntityMaid maid) {
        for (ItemStack gun : com.maidsmart.combat.GunCompat.gunsOf(maid)) {
            if (com.maidsmart.combat.GunCompat.fetchAmmoIfNeeded(maid, gun)) {
                return; // 搬来一组就够；剩下的交给枪械 mod 自己的换弹链路
            }
        }
    }

    /** 早期内部：词条匹配——主手物品符合任务类型 → 不换；不符合 → 从背包装备最高分。
     *  早期内部：主手符合词条但【即将用坏】（剩余耐久 ≤10%）→ 不算"正在使用"，
     *  自动从背包装备下一把（equip 内部把快坏主手视为零分强制让位）。 */
    private static boolean equipIfMismatched(EntityMaid maid, Predicate<ItemStack> need,
                                             java.util.function.ToLongFunction<ItemStack> scorer) {
        IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
        ItemStack cur = hands.getStackInSlot(0);
        if (!cur.isEmpty() && need.test(cur) && !isNearlyBroken(cur)) {
            return true; // 主手符合词条且未即将用坏 → 不换（玩家战术安排优先）
        }
        return equip(maid, need, scorer);
    }

    /** 交换工具：主手原物品放回背包腾出的那格，工具换到主手。
     *  钻石矿直接报"需要钻石镐"而不换装（反馈）
     *  挖矿按镐评分（耐久>附魔），彻底分离，互不干扰。
     *  （黑名单保护——剩余耐久 ≤10% 不切换，耐久恢复自动解除）。
     *  背包无合格品时保持现状继续用。 */
    private static boolean equip(EntityMaid maid, Predicate<ItemStack> need,
                                 java.util.function.ToLongFunction<ItemStack> scorer) {
        IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
        ItemStack cur = hands.getStackInSlot(0);
        long curScore = (!cur.isEmpty() && need.test(cur) && !isNearlyBroken(cur))
                ? scorer.applyAsLong(cur) : Long.MIN_VALUE;
        // 背包里挑：评分最高的一把（战斗按 DPS>附魔>耐久、镐按 等级对标/质量>附魔>耐久）
        // 早期内部六百三十九【先判背包，再判精妙背包】（issue #20 的正题：自动选取
        // 武器/工具与精妙背包的适配）——她自己的背包里没有符合词条的 → 先请 女仆框架 的额外容器
        // 系统从精妙背包/旅行者背包搬一组进来（pull 先扫她自己的背包，有就什么都不做）。
        // 没装在饰品栏/没开女仆饰品时不产生任何行为（extraContainers 返回 null 直接早退）。
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> need.test(s)
                && !isNearlyBroken(s) && !brokeByDurability(maid, s), -1);
        IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
        int bestSlot = -1;
        long bestScore = Long.MIN_VALUE;
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack stack = inv.getStackInSlot(i);
            if (stack.isEmpty() || !need.test(stack)) {
                continue;
            }
            if (brokeByDurability(maid, stack)) {
                continue; // 早期内部九百八十二：刚被耐久用爆过的这一种先不再补给她
            }
            if (isNearlyBroken(stack)) {
                continue; // 早期内部：黑名单保护——即将用坏的物品不切（耐久恢复自动解除）
            }
            long score = scorer.applyAsLong(stack);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        if (bestSlot < 0) {
            return !cur.isEmpty() && need.test(cur); // 背包无同种工具：主手已有即算合格
        }
        if (curScore >= bestScore) {
            return true; // 主手已是背包里最高级，零开销
        }
        hands.setStackInSlot(0, inv.getStackInSlot(bestSlot));
        inv.setStackInSlot(bestSlot, cur);
        return true;
    }

    /**
     * - 手中镐能挖目标矿且未即将用坏 → 零开销不换（不再无条件切背包最高级镐）——
     *   人工调整不造成影响：玩家亲手放的镐（高耐久/高附魔/高等级都行）
     *   只要能挖目标矿就绝不触发女仆切换
     * - 手中镐能挖但【即将用坏】（≤10%）→ 自动从背包装备下一把能挖的
     * - 手中镐挖不动 → 从背包装备一把【能挖目标】的镐，评分 = 挖掘等级对标
     *   （最低够用的镐最"贴近"该矿物，最高优先）> 附魔词条数 > 剩余耐久； 即将用坏的镐由黑名单保护直接跳过 - 手 + 背包都没有能挖的镐 → 返回 false（调用方播报"需要更高镐"） 优先于铁镐（tier 2 多出 1 级）；其中附魔的石镐再优先；附魔石镐若只剩 1 点耐久 → 黑名单跳过，换下一把。
     */
    public static boolean ensureForTarget(EntityMaid maid, BlockState target) {
        try {
            if (maid == null) {
                return false;
            }
            IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
            ItemStack cur = hands.getStackInSlot(0);
            if (isPickaxe(cur) && canHarvest(cur, target) && !isNearlyBroken(cur)) {
                return true; // 手中够用且未即将用坏，不换
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：同上——换镐前先问一次精妙背包
            com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> isPickaxe(s) && canHarvest(s, target)
                    && !isNearlyBroken(s) && !brokeByDurability(maid, s), -1);
            IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
            int bestSlot = -1;
            long bestScore = Long.MIN_VALUE;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || !isPickaxe(stack) || !canHarvest(stack, target)) {
                    continue;
                }
                if (brokeByDurability(maid, stack)) {
                    continue; // 早期内部九百八十二：刚被耐久用爆过的这一种先不再补给她
                }
                if (isNearlyBroken(stack)) {
                    continue; // 早期内部：黑名单保护——即将用坏的镐不切（耐久恢复自动解除）
                }
                long score = targetPickaxeScore(stack);
                if (score > bestScore) {
                    bestScore = score;
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return isPickaxe(cur) && canHarvest(cur, target); // 没得换：保持现状
            }
            // R2056：GUI 关闭后恢复挖矿时槽位可能刚被玩家移动过；先复制再换，
            // 异常一律吞掉返回 false（最多这一轮不换镐，绝不能把异常抛出实体 tick）。
            ItemStack picked = inv.getStackInSlot(bestSlot).copy();
            if (picked.isEmpty()) {
                return isPickaxe(cur) && canHarvest(cur, target);
            }
            ItemStack old = cur == null || cur.isEmpty() ? ItemStack.EMPTY : cur.copy();
            hands.setStackInSlot(0, picked);
            inv.setStackInSlot(bestSlot, old);
            return true;
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip.ensureForTarget", ignored);
            return false;
        }
    }

    /** 主手或背包中是否有能挖目标矿的镐（findOre 过滤用——手中镐不够但背包有可换镐时不算"挖不动"） */
    public static boolean canHarvestWithHandOrBackpack(EntityMaid maid, BlockState target) {
        try {
            IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
            ItemStack cur = hands.getStackInSlot(0);
            if (isPickaxe(cur) && canHarvest(cur, target)) {
                return true;
            }
            // 早期内部九百七十七：副手也算「手上」——镐临时挂在副手（换手 / 骨粉施肥）时不再误判
            if (isPickaxe(maid.getOffhandItem()) && canHarvest(maid.getOffhandItem(), target)) {
                return true;
            }
            IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (!s.isEmpty() && isPickaxe(s) && canHarvest(s, target)) {
                    return true;
                }
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：自己背包里没有能挖的镐 →
            // 再看精妙背包/旅行者背包（只读探针，不搬动；真换镐时由 ensureForTarget 搬）
            return com.maidsmart.tool.MaidExtraContainer.contains(maid,
                    s -> isPickaxe(s) && canHarvest(s, target));
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", ignored);
        }
        return false;
    }

    /** 早期内部八百六十九【没镐不启动】：手/背包（含精妙背包）里是否有任意一把镐——挖矿入口闸用。
     *  只看物品类型，不看能不能挖某种矿（那是 canHarvestWithHandOrBackpack）。 */
    public static boolean hasAnyPickaxe(EntityMaid maid) {
        try {
            IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
            if (isPickaxe(hands.getStackInSlot(0))) {
                return true;
            }
            // 早期内部九百七十七：副手也探一遍（主手为空但副手挂镐 = 有镐）
            if (isPickaxe(maid.getOffhandItem())) {
                return true;
            }
            IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (!s.isEmpty() && isPickaxe(s)) {
                    return true;
                }
            }
            return com.maidsmart.tool.MaidExtraContainer.contains(maid, MaidToolAutoEquip::isPickaxe);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", ignored);
        }
        return false;
    }

    /** 镐能否挖该方块（DiggerItem.isCorrectToolForDrops，与 MaidMineBehavior.canHarvest 同判据） */
    private static boolean canHarvest(ItemStack stack, BlockState state) {
        if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.DiggerItem digger)) {
            return false;
        }
        return digger.isCorrectToolForDrops(stack, state);
    }

    /** 早期内部：是否为斧（伐木任务用） */
    private static boolean isAxe(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof net.minecraft.world.item.AxeItem;
    }

    /** 早期内部：女仆背包是否有任意枪械弹药（枪械评分加成用——弹药充足的枪优先装备）。
     *  早期内部五百六十八：弹药箱也算——这里只是同分排序偏好，粗判即可
     *  （真正的可用性判定在 GunCompat.hasGunAndAmmo，那边才做"箱对得上枪"的精判） */
    private static boolean gunHasAmmoInBackpack(EntityMaid maid) {
        try {
            IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (!s.isEmpty() && (com.maidsmart.combat.GunCompat.isAmmo(s)
                        || com.maidsmart.combat.GunCompat.isAmmoBox(s))) {
                    return true;
                }
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：弹药也认精妙背包里的
            //（同一套口径——"她带了多少弹药"不该因为装在精妙背包里就归零）
            return com.maidsmart.tool.MaidExtraContainer.contains(maid,
                    s -> com.maidsmart.combat.GunCompat.isAmmo(s)
                            || com.maidsmart.combat.GunCompat.isAmmoBox(s));
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", ignored);
        }
        return false;
    }

    /** 早期内部：主手或背包中是否有能砍该木材的斧（findWood 过滤用——与镐判定同构） */
    public static boolean canHarvestWoodWithHandOrBackpack(EntityMaid maid, BlockState target) {
        try {
            IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
            ItemStack cur = hands.getStackInSlot(0);
            if (isAxe(cur) && canHarvest(cur, target)) {
                return true;
            }
            // R1125：副手也算"手上有斧"——玩家手动把斧放到副手时，不能还说她没有斧头
            ItemStack off = maid.getOffhandItem();
            if (isAxe(off) && canHarvest(off, target)) {
                return true;
            }
            IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack s = inv.getStackInSlot(i);
                if (!s.isEmpty() && isAxe(s) && canHarvest(s, target)) {
                    return true;
                }
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：同上（斧）
            return com.maidsmart.tool.MaidExtraContainer.contains(maid,
                    s -> isAxe(s) && canHarvest(s, target));
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", ignored);
        }
        return false;
    }

    /**
     * 早期内部 终审三：该木材女仆到底能不能挖——空手也能挖（木材无挖掘等级）。
     * 保守起见对"模组木材带挖掘等级 tag（mineable/axe 之外还挂了 needs_X_tool）"
     * 的极端情况仍要求手/背包有斧；原版全部木材/竹永远 true（空手慢挖）。
     * 注：BlockState.requiresCorrectToolForDrops 的 SRG 名在编译环境不可考
     * （m_60847_ 实测不是），这里改用行为等价判定：原版木材硬度都远低于
     * 需要工具的门槛，直接按"木材恒可挖"处理——只在斧判定异常时从宽放行。
     */
    public static boolean canHarvestWoodOrBareHand(EntityMaid maid, BlockState target) {
        // 早期内部 终审三：空手也能挖——木材（logs/bamboo 标签 + 名单）不设工具门槛。
        // 本方法保留为扫描层的"极端情况闸门"：日后遇到确实需要斧的模组木材，
        // 在这里补挖掘等级判定即可；当前一律放行（与玩家空手砍原木一致）。
        return true;
    }

    /**
     * 早期内部：主手任意换一把斧（不看目标——伐木找树前用：树无挖掘等级，
     * 任何斧都能砍任何树）。主手已是斧且未快坏 → 不换；背包有斧（评分最高、
     * 跳过快坏的）→ 装备。返回是否现在"手上有斧"。
     * 早期内部 终审三（反馈：空手也能挖，不因空手拒绝工作）——本方法只负责
     * "有斧就用斧"的提速决策，调用方对 false（没斧）继续空手干活即可。
     */
    public static boolean ensureAnyAxe(EntityMaid maid) {
        IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
        ItemStack cur = hands.getStackInSlot(0);
        if (isAxe(cur) && !isNearlyBroken(cur)) {
            return true;
        }
        // R1125：主手不是斧、但副手挂着斧（玩家手动换到副手的）→ 换回主手直接用，
        // 不再对着副手那把斧报"我没有斧头"。
        ItemStack off = maid.getOffhandItem();
        if (isAxe(off) && !isNearlyBroken(off) && !brokeByDurability(maid, off)) {
            hands.setStackInSlot(0, off);
            maid.setItemSlot(EquipmentSlot.OFFHAND, cur);
            return true;
        }
        // 早期内部六百三十九【先判背包，再判精妙背包】：换斧前先问一次精妙背包
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> isAxe(s) && !isNearlyBroken(s)
                && !brokeByDurability(maid, s), -1);
        IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
        int bestSlot = -1;
        long bestScore = Long.MIN_VALUE;
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack stack = inv.getStackInSlot(i);
            if (stack.isEmpty() || !isAxe(stack) || isNearlyBroken(stack)
                    || brokeByDurability(maid, stack)) {
                continue;
            }
            long score = targetAxeScore(stack);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        if (bestSlot < 0) {
            return isAxe(cur); // 背包没斧：手上有（可能快坏）也算有
        }
        hands.setStackInSlot(0, inv.getStackInSlot(bestSlot));
        inv.setStackInSlot(bestSlot, cur);
        return true;
    }

    /**
     * 早期内部：伐木【按需换斧】——手持斧能砍目标木材且未即将用坏 → 零开销不换
     * （玩家亲手放的斧只要能砍就绝不触发切换，与挖矿换镐同规则）；
     * 空手/非斧/砍不动 → 从背包装备一把能砍的斧。
     */
    public static boolean ensureAxeForTarget(EntityMaid maid, BlockState target) {
        IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
        ItemStack cur = hands.getStackInSlot(0);
        if (isAxe(cur) && canHarvest(cur, target) && !isNearlyBroken(cur)) {
            return true; // 手中够用且未即将用坏，不换
        }
        // 早期内部六百三十九【先判背包，再判精妙背包】：换斧前先问一次精妙背包
        com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> isAxe(s) && canHarvest(s, target)
                && !isNearlyBroken(s) && !brokeByDurability(maid, s), -1);
        IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
        int bestSlot = -1;
        long bestScore = Long.MIN_VALUE;
        for (int i = 0; i < inv.getSlots(); i++) {
            ItemStack stack = inv.getStackInSlot(i);
            if (stack.isEmpty() || !isAxe(stack) || !canHarvest(stack, target)) {
                continue;
            }
            if (brokeByDurability(maid, stack)) {
                continue; // 早期内部九百八十二：刚被耐久用爆过的这一种先不再补给她
            }
            if (isNearlyBroken(stack)) {
                continue; // 黑名单保护——即将用坏的斧不切
            }
            long score = targetAxeScore(stack);
            if (score > bestScore) {
                bestScore = score;
                bestSlot = i;
            }
        }
        if (bestSlot < 0) {
            return isAxe(cur) && canHarvest(cur, target); // 没得换：保持现状
        }
        hands.setStackInSlot(0, inv.getStackInSlot(bestSlot));
        inv.setStackInSlot(bestSlot, cur);
        return true;
    }

    /** 早期内部：斧评分（伐木场景）——附魔词条数 > 剩余耐久（斧对木材无挖掘等级差异） */
    private static long targetAxeScore(ItemStack stack) {
        if (stack.isEmpty()) {
            return Long.MIN_VALUE;
        }
        try {
            return enchantCount(stack) * 10_000L + durabilityScore(stack);
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return Long.MIN_VALUE;
        }
    }

    /**
     * 早期内部：挖矿【只保证主手有镐】——手中已是镐则零开销不换（无论背包有没有
     * 更高级的）；空手/非镐才从背包装一把。按目标矿升级由 ensureForTarget 负责。
     * 早期内部：空手时没有目标矿可对标 → 按【质量】选：挖掘等级最高 > 附魔 > 耐久
     * （与 ensureForTarget 的"等级对标"评分分开，避免空手拿最低级镐）。
     * 早期内部：手中镐【即将用坏】→ 自动从背包装备下一把（equip 内部让位）。
     */
    private static boolean ensurePickaxeIfEmpty(EntityMaid maid) {
        IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
        ItemStack cur = hands.getStackInSlot(0);
        if (isPickaxe(cur) && !isNearlyBroken(cur)) {
            return true; // 手中已有镐且未即将用坏 → 不换
        }
        return equip(maid, MaidToolAutoEquip::isPickaxe, MaidToolAutoEquip::pickaxeScore);
    }

    /**
     *   ① DPS（最终结算后；算不出 DPS 则用 DPH）② 附魔词条数 ③ 剩余耐久。
     * - DPS = 最终伤害 × 攻速：
     *   最终伤害 = 空手基础 1 + 攻击力属性修饰符 + 附魔最终结算（锋利
     *   1+0.5×(级-1)；亡灵杀手/节肢杀手 2.5×级，三者取最大；火焰附加
     *   4×级 总伤害——1.20.1 原版附魔公式）；
     *   攻速 = 4.0 基础 + 攻速属性修饰符（剑 1.6、斧 1.0、三叉戟 1.1 等）。 - 算不出 DPS（无攻击力属性修饰符——弓/弩/纯工具）→ 退化为 DPH： DPH 同样拿不到 → 0 分段，同白名单内全部 0 分 → 落到附魔/耐久比。 弓弩伤害取决于箭矢与蓄力，无法从武器本身结算，按附魔/耐久择优合理。 - 附魔 = 词条数目；耐久 = 剩余耐久比例（无限耐久物品按满 1.0）。 10% 以上的耐久差异不再压过附魔）。 分层权重：DPS 段 ×1e6（0.001 DPS = 1000 分），附魔段 ×1e4（1 词条 = 1 万分）， 耐久段 ×1（千分比）——任意 DPS 差 > 任意附魔差 > 任意耐久差。
     */
    private static long weaponScore(ItemStack stack) {
        if (stack.isEmpty()) {
            return Long.MIN_VALUE;
        }
        try {
            double dmg = 1.0; // 空手基础伤害
            boolean hasDamage = false;
            double speed = 4.0; // 原版基础攻速
            for (net.minecraft.world.entity.ai.attributes.AttributeModifier m :
                    attributeModifiers(stack, Attributes.ATTACK_DAMAGE)) {
                dmg += m.amount(); // 攻击力修饰符累计
                hasDamage = true;
            }
            for (net.minecraft.world.entity.ai.attributes.AttributeModifier m :
                    attributeModifiers(stack, Attributes.ATTACK_SPEED)) {
                speed += m.amount(); // 攻速修饰符累计（剑 1.6 / 斧 1.0 / 三叉戟 1.1）
            }
            if (!hasDamage) {
                // 算不出 DPS（无攻击力属性——弓/弩等）→ DPH 也拿不到 → 0 分段，
                // 同白名单内全部 0 分，落到附魔/耐久段比
                return enchantCount(stack) * 10_000L + durabilityScore(stack);
            }
            // 附魔最终结算（1.20.1 原版公式）：
            // 锋利 = 1 + 0.5×(级-1)；亡灵杀手/节肢杀手 = 2.5×级（对特定生物，
            // 取三者最大）；火焰附加 = 4×级 总伤害（每秒 1 点 × 4×级 秒）
            double enchBonus = enchantDamageBonus(stack);
            double dph = dmg + enchBonus;
            // 算不出攻速（无攻速修饰符且速度无效）→ 退化为 DPH
            double dps = speed > 0.05 ? dph * speed : dph;
            long score = (long) Math.floor(dps * 1000.0) * 1_000_000L;
            // 早期内部：附魔段 1e4 权重 > 耐久段 ×1（黑名单已兜底即将用坏）
            score += enchantCount(stack) * 10_000L + durabilityScore(stack);
            return score;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return Long.MIN_VALUE;
        }
    }

    /**
     * 【R1275】长矛评分：基础伤害（长矛核心的 attackDamageBonus）&gt; 附魔加成 &gt; 附魔
     * 词条数 &gt; 剩余耐久。刻意**不算攻速**——见 ensureForTask 里长矛那一段。
     */
    private static long spearScore(ItemStack stack) {
        if (stack.isEmpty()) {
            return Long.MIN_VALUE;
        }
        try {
            double dmg = 1.0;
            boolean hasDamage = false;
            for (net.minecraft.world.entity.ai.attributes.AttributeModifier m :
                    attributeModifiers(stack, Attributes.ATTACK_DAMAGE)) {
                dmg += m.amount();
                hasDamage = true;
            }
            if (!hasDamage) {
                return enchantCount(stack) * 10_000L + durabilityScore(stack);
            }
            long score = (long) Math.floor((dmg + enchantDamageBonus(stack)) * 1000.0) * 1_000_000L;
            score += enchantCount(stack) * 10_000L + durabilityScore(stack);
            return score;
        } catch (Exception e) {
            com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e);
            return Long.MIN_VALUE;
        }
    }

    /**
     *   ① 挖掘等级对标：在能挖目标矿的镐里，等级【最低】的最"贴近"该矿物
     *      （恰好够用优先，不浪费高级镐）——例：铁矿前 10 把石镐（tier 1 恰好
     *      对标）+ 1 把铁镐（tier 2 多出 1 级）→ 优先石镐
     *   ② 附魔词条数（附魔石镐优先）
     *   ③ 剩余耐久（附魔相同比耐久）
     *   即将用坏的镐（≤10%）由黑名单保护跳过，不参与评分。
     */
    private static long targetPickaxeScore(ItemStack stack) {
        if (stack.isEmpty()) {
            return Long.MIN_VALUE;
        }
        try {
            long score = (10L - tierLevel(stack)) * 1_000_000L; // 等级越低越贴近
            score += enchantCount(stack) * 10_000L; // 附魔词条数
            score += durabilityScore(stack); // 剩余耐久
            return score;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return Long.MIN_VALUE;
        }
    }

    /**
     * 早期内部：镐评分（空手装备场景，ensurePickaxeIfEmpty 用）——严格分层：
     *   ① 挖掘等级最高（没有目标矿可对标，拿最好的）② 附魔词条数 ③ 剩余耐久。
     */
    private static long pickaxeScore(ItemStack stack) {
        if (stack.isEmpty()) {
            return Long.MIN_VALUE;
        }
        try {
            long score = tierLevel(stack) * 1_000_000L; // 等级越高越好
            score += enchantCount(stack) * 10_000L; // 附魔词条数
            score += durabilityScore(stack); // 剩余耐久
            return score;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return Long.MIN_VALUE;
        }
    }

    /** 镐的材质等级（Tier.getLevel：木/金 0、石 1、铁 2、钻石 3、下界合金 4；
     *  非 TieredItem 的 mod 镐保底 1 分——至少与石镐同级，不会因未知等级而
     *  输给原版石镐） */
    private static int tierLevel(ItemStack stack) {
        try {
            if (stack.getItem() instanceof net.minecraft.world.item.TieredItem) {
                return tierLevelOf(((net.minecraft.world.item.TieredItem) stack.getItem()).getTier());
            }
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); // fallthrough
        }
        return 1;
    }

    /** 早期内部：即将用坏阈值——剩余耐久 ≤ 总耐久的 10% 视为"即将用坏"（黑名单保护） */
    private static final double BROKEN_SOON_RATIO = 0.1;

    /** 早期内部九百八十二：刚刚被耐久用爆的工具类型（她 → 物品注册名 → 时刻）。
     *  补给/换装链路据此不再把这一种递给她——旧版会把快坏的家伙一件件补上来，
     *  她一件件用爆，看上去就是"一个坏掉的道具被无限补"。 */
    private static final java.util.Map<Integer, java.util.Map<String, Long>> BROKEN_BY_DURABILITY =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long BROKEN_SUPPLY_BLOCK_TICKS = 600L;

    /** 碎裂那一下之前调用：这一下真会把主手工具用爆 → 记下它的类型 */
    public static void recordDurabilityBreak(EntityMaid maid, ItemStack stack) {
        try {
            if (maid == null || stack == null || stack.isEmpty() || !stack.isDamageableItem()) {
                return;
            }
            if (stack.getDamageValue() + 1 < stack.getMaxDamage()) {
                return; // 这一下还爆不了
            }
            net.minecraft.resources.ResourceLocation id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (id == null) {
                return;
            }
            long now = maid.level().getGameTime();
            java.util.Map<String, Long> m = BROKEN_BY_DURABILITY.computeIfAbsent(
                    maid.getId(), k -> new java.util.HashMap<>());
            m.entrySet().removeIf(e -> now - e.getValue() > BROKEN_SUPPLY_BLOCK_TICKS);
            m.put(id.toString(), now);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", ignored);
        }
    }

    /** 这一种是不是"刚被耐久用爆"（窗口内不再补；过了窗口自动作废） */
    private static boolean brokeByDurability(EntityMaid maid, ItemStack stack) {
        try {
            java.util.Map<String, Long> m = BROKEN_BY_DURABILITY.get(maid.getId());
            if (m == null || m.isEmpty()) {
                return false;
            }
            net.minecraft.resources.ResourceLocation id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (id == null) {
                return false;
            }
            Long t = m.get(id.toString());
            return t != null && maid.level().getGameTime() - t <= BROKEN_SUPPLY_BLOCK_TICKS;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", ignored);
            return false;
        }
    }

    /** 早期内部：黑名单保护判定——即将用坏的物品不参与任何背包切换选择；
     *  无限耐久物品（maxDamage ≤ 0）永不保护；耐久恢复（>10%）后自动解除
     *  （动态判定，无需持久化）。
     *  早期内部：主手正在使用的物品【快坏时】由调用方处理——equipIfMismatched/
     *  ensureForTarget 判主手快坏即触发换装（curScore 视为零分强制让位），
     *  背包无合格品时才保持现状继续用；黑名单只管"不被选中"，不保主手。 */
    private static boolean isNearlyBroken(ItemStack stack) {
        try {
            int max = stack.getMaxDamage(); // getMaxDamage
            if (max <= 0) {
                return false; // 无限耐久
            }
            return max - stack.getDamageValue() <= max * BROKEN_SOON_RATIO;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return false;
        }
    }

    /**
     * 早期内部 旧 toolScore（耐久>附魔）已被 早期内部 拆分为：
     * - targetPickaxeScore（有目标矿：等级对标 > 附魔 > 耐久）
     * - pickaxeScore（空手：等级最高 > 附魔 > 耐久）
     */

    /** 剩余耐久比例（0.0~1.0；不可损坏/无限耐久物品按满 1.0） */
    private static double durabilityRatio(ItemStack stack) {
        try {
            int max = stack.getMaxDamage(); // getMaxDamage
            if (max <= 0) {
                return 1.0; // 无限耐久（鞘翅等）
            }
            int dmg = stack.getDamageValue(); // getDamageValue
            return Math.max(0.0, Math.min(1.0, 1.0 - (double) dmg / (double) max));
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return 0.0;
        }
    }

    /** 耐久层分数（0~1000，千分比） */
    private static long durabilityScore(ItemStack stack) {
        return (long) Math.floor(durabilityRatio(stack) * 1000.0);
    }

    /** 附魔 NBT 列表（Enchantments ListTag；无附魔/无 NBT 返回 null。
     *  SRG 实证：m_41783_ = getTag、contains = contains、getList = getList） */
    private static net.minecraft.nbt.ListTag enchantList(ItemStack stack) {
        try {
            net.minecraft.nbt.CompoundTag tag = stack.getOrDefault(
                    net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                    net.minecraft.world.item.component.CustomData.EMPTY).copyTag(); // 1.21.1 数据组件
            if (tag == null || !tag.contains("Enchantments")) {
                return null;
            }
            return tag.getList("Enchantments", 9); // getList，类型 9 = ListTag
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return null;
        }
    }

    /** 附魔词条数（Enchantments list 条目数） */
    private static long enchantCount(ItemStack stack) {
        net.minecraft.nbt.ListTag list = enchantList(stack);
        return list == null ? 0 : list.size();
    }

    /** 附魔最终结算加成：锋利/亡灵杀手/节肢杀手（取最大）+ 火焰附加总伤 */
    private static double enchantDamageBonus(ItemStack stack) {
        try {
            double best = 0.0;
            double fire = 0.0;
            net.minecraft.nbt.ListTag list = enchantList(stack);
            if (list == null) {
                return 0.0;
            }
            for (net.minecraft.nbt.Tag tag : list) {
                if (!(tag instanceof net.minecraft.nbt.CompoundTag ct)) {
                    continue;
                }
                String id = ct.getString("id"); // getString（SRG 实证）
                int lvl = ct.getInt("lvl"); // getInt（SRG 实证）
                switch (id) {
                    case "minecraft:sharpness" -> best = Math.max(best, 1.0 + 0.5 * Math.max(0, lvl - 1));
                    case "minecraft:smite", "minecraft:bane_of_arthropods" ->
                            best = Math.max(best, 2.5 * lvl);
                    case "minecraft:fire_aspect" -> fire = 4.0 * lvl; // 每秒 1 点 × 4×级 秒
                    default -> {
                    }
                }
            }
            return best + fire;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return 0.0;
        }
    }

    private static boolean isPickaxe(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof PickaxeItem;
    }

    /**
     * 早期内部一百八十四：剪刀判定——forge:shears 标签（Forge 47.4.21 的
     * Tags.Items.SHEARS，javap 实证存在）。原版剪刀 + 模组剪切工具统一口径
     * （对齐 女仆框架 TaskShears 的 canPerformAction(SHEARS_HARVEST) 语义与范围——
     * class instanceof ShearsItem 会漏掉模组剪切工具）。
     */
    private static boolean isShearsLike(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        try {
            return stack.getItem().builtInRegistryHolder().tags().anyMatch(
                    t -> net.neoforged.neoforge.common.Tags.Items.TOOLS_SHEAR.equals(t));
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return false;
        }
    }

    /** 对齐 攻击任务.isWeapon：主手装备槽带攻击力属性的物品（剑/斧/三叉戟等）。
     *  早期内部：攻击模式排除 镐/弓/弩（玩家指定——攻击模式不能拿这三样）；
     *  三叉戟/斧/剑等保留（三叉戟投掷近战双用、斧高伤害）。
     *  早期内部：再排除御币——御币是 ProjectileWeaponItem 子类（弹幕武器），
     *  攻击模式下自动装备机制会把御币当"合格近战武器"留下不换，女仆拿着御币
     *  在攻击任务里打不出弹幕（弹幕走弹幕任务），等于拿根弱棍打架。
     *  早期内部：放宽为 public——飞行作战的"三件套"里武器位改成"任意近战武器"，
     *  复用这里的同一判据，保证与自动装备口径一致（镐/弓/弩/御币照样排除）。 */
    public static boolean isMeleeWeapon(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        net.minecraft.world.item.Item item = stack.getItem();
        if (item instanceof PickaxeItem || item instanceof BowItem
                || item instanceof CrossbowItem
                || com.github.tartaricacid.touhoulittlemaid.item.ItemHakureiGohei.isGohei(stack)) {
            return false; // 镐/弓/弩/御币不是近战武器
        }
        // 「长矛核心」长矛走它自己的蓄力/冲锋结算，必须算合格近战武器（未安装时恒 false）
        if (com.maidsmart.combat.SpearCoreCompat.isSpear(stack)) {
            return true;
        }
        return hasAttributeModifier(stack, Attributes.ATTACK_DAMAGE);
    }

    /**
     * - 只在战斗任务（攻击/弓/弩/三叉戟/弹幕）下生效
     * - 副手【空手】时才从背包装盾——副手已有任何非盾物品（包括 mod 的副手
     *   装备）一律不动，尊重玩家/模组的副手搭配
     * - 早期内部：与主手武器同一规则——副手已装备的盾【即将用坏】（剩余耐久
     *   ≤10%）→ 自动从背包装备下一把；未快坏 → 不触发切换
     * - 盾牌爆掉后副手变空 → 下个 tick 自动补新盾（与换武器同一轮询节奏） - 背包扫描统一走黑名单保护（快坏的盾不装）+ 评分 附魔词条数 > 剩余耐久 - 无盾/背包无可用盾 → 零开销返回
     */
    public static void ensureShieldForCombat(EntityMaid maid) {
        try {
            if (!MaidWorkTags.isCombatTask(maid)) {
                return;
            }
            // 早期内部八百二十七【拆刷怪笼期间副手锁定】：她正借副手那把镐拆笼（副手锁定中）→
            // 别往副手塞盾牌，直到刷怪笼被拆掉（）。
            // 没有借副手（主手拆 / 没镐）时本判据恒 false，原行为一字不动。
            if (com.maidsmart.combat.MaidSpawnerTorchBehavior.isLockedOffhand(maid)) {
                return;
            }
            IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
            ItemStack cur = hands.getStackInSlot(1);
            if (!cur.isEmpty() && !(cur.getItem() instanceof net.minecraft.world.item.ShieldItem)) {
                return; // 副手已有非盾物品 → 不动（尊重搭配）
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：盾牌也认精妙背包/旅行者背包
            //（副手本来就没盾才走到这里，所以这一问不会打断玩家自己的搭配）
            com.maidsmart.tool.MaidExtraContainer.pull(maid,
                    s -> s.getItem() instanceof net.minecraft.world.item.ShieldItem
                            && !isNearlyBroken(s) && !brokeByDurability(maid, s), -1);
            IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
            int best = -1;
            long bestScore = Long.MIN_VALUE;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || !(stack.getItem() instanceof net.minecraft.world.item.ShieldItem)) {
                    continue;
                }
                if (brokeByDurability(maid, stack)) {
                    continue; // 早期内部九百八十二：刚被耐久用爆过的盾先不再补
                }
                if (isNearlyBroken(stack)) {
                    continue; // 早期内部：黑名单保护——即将用坏的盾不装
                }
                long score = shieldScore(stack);
                if (score > bestScore) {
                    bestScore = score;
                    best = i;
                }
            }
            if (best < 0) {
                return; // 背包没有可用盾（全是快坏/没有）→ 保持现状
            }
            ItemStack picked = inv.getStackInSlot(best);
            // 副手已是盾且未即将用坏 → 不换（与主手武器同一规则）
            if (!cur.isEmpty() && !isNearlyBroken(cur)) {
                return;
            }
            hands.setStackInSlot(1, picked);
            // 副手原本空 → 背包格直接清空；原本是快坏的盾 → 放回背包
            inv.setStackInSlot(best, cur.isEmpty() ? ItemStack.EMPTY : cur);
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", ignored);
        }
    }

    /** 早期内部：盾牌评分（副手）——附魔词条数 > 剩余耐久（与武器/镐一致） */
    private static long shieldScore(ItemStack stack) {
        if (stack.isEmpty()) {
            return Long.MIN_VALUE;
        }
        try {
            return enchantCount(stack) * 10_000L + durabilityScore(stack);
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return Long.MIN_VALUE;
        }
    }

    /** 早期内部二百七十六（反馈："农场功能加强——判定周围土块曾经是否为耕地，
     *  是则把包内锄头放主手锄好，放主手优先级与挖矿模式矿镐一致，并消耗对应耐久"）：
     *  锄头装备（农场锄地场景）——与挖矿"保证主手有镐"同构：
     *  - 主手已是锄头且未即将用坏 → 零开销不换（玩家亲手放的锄头不触发切换）
     *  - 空手/非锄头/即将用坏 → 从背包装备评分最高的一把（附魔词条数 > 剩余耐久，
     *    锄头对耕地无挖掘等级差异，与斧评分同构）；快坏锄头由黑名单保护跳过
     *  - 背包无锄头 → 返回 false（调用方跳过锄地，不空手硬锄） */
    public static boolean ensureHoeForFarm(EntityMaid maid) {
        try {
            IItemHandlerModifiable hands = (IItemHandlerModifiable) maid.getHandsInvWrapper();
            ItemStack cur = hands.getStackInSlot(0);
            if (isHoe(cur) && !isNearlyBroken(cur)) {
                return true; // 手中已有锄头且未即将用坏 → 不换
            }
            // 早期内部六百三十九【先判背包，再判精妙背包】：锄头也认精妙背包/旅行者背包
            com.maidsmart.tool.MaidExtraContainer.pull(maid, s -> isHoe(s) && !isNearlyBroken(s)
                && !brokeByDurability(maid, s), -1);
            IItemHandlerModifiable inv = maid.getAvailableBackpackInv();
            int bestSlot = -1;
            long bestScore = Long.MIN_VALUE;
            for (int i = 0; i < inv.getSlots(); i++) {
                ItemStack stack = inv.getStackInSlot(i);
                if (stack.isEmpty() || !isHoe(stack) || isNearlyBroken(stack)
                    || brokeByDurability(maid, stack)) {
                    continue;
                }
                long score = hoeScore(stack);
                if (score > bestScore) {
                    bestScore = score;
                    bestSlot = i;
                }
            }
            if (bestSlot < 0) {
                return isHoe(cur); // 背包没锄头：手上有（可能快坏）也算有
            }
            hands.setStackInSlot(0, inv.getStackInSlot(bestSlot));
            inv.setStackInSlot(bestSlot, cur);
            return true;
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return false;
        }
    }

    /** 锄头判定（HoeItem 及其子类——模组锄头同口径） */
    private static boolean isHoe(ItemStack stack) {
        return !stack.isEmpty() && stack.getItem() instanceof net.minecraft.world.item.HoeItem;
    }

    /** 锄头评分（农场场景）——附魔词条数 > 剩余耐久（锄头对耕地无挖掘等级差异） */
    private static long hoeScore(ItemStack stack) {
        if (stack.isEmpty()) {
            return Long.MIN_VALUE;
        }
        try {
            return enchantCount(stack) * 10_000L + durabilityScore(stack);
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", e); return Long.MIN_VALUE;
        }
    }
    /** 1.21.1：属性修饰符改由数据组件承载（旧 getAttributeModifiers(EquipmentSlot) 已移除）。 */
    private static boolean hasAttributeModifier(ItemStack stack,
                                                net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute) {
        try {
            return stack.getOrDefault(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS,
                            net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY).modifiers().stream()
                    .anyMatch(en -> en.attribute().is(attribute));
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", t); return false;
        }
    }

    /** 1.21.1：取物品在指定属性上的全部修饰符（数据组件）。 */
    private static java.util.List<net.minecraft.world.entity.ai.attributes.AttributeModifier> attributeModifiers(
            ItemStack stack, net.minecraft.core.Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute) {
        try {
            return stack.getOrDefault(net.minecraft.core.component.DataComponents.ATTRIBUTE_MODIFIERS,
                            net.minecraft.world.item.component.ItemAttributeModifiers.EMPTY).modifiers().stream()
                    .filter(en -> en.attribute().is(attribute))
                    .map(net.minecraft.world.item.component.ItemAttributeModifiers.Entry::modifier)
                    .toList();
        } catch (Throwable t) {
             com.maidsmart.diag.Diag.swallow("MaidToolAutoEquip", t); return java.util.List.of();
        }
    }

    /** 1.21.1：Tier 接口无 getLevel()，按材质枚举还原等级（木/金 0、石 1、铁 2、钻 3、合金 4）。 */
    private static int tierLevelOf(net.minecraft.world.item.Tier tier) {
        if (tier == net.minecraft.world.item.Tiers.WOOD || tier == net.minecraft.world.item.Tiers.GOLD) {
            return 0;
        }
        if (tier == net.minecraft.world.item.Tiers.STONE) {
            return 1;
        }
        if (tier == net.minecraft.world.item.Tiers.IRON) {
            return 2;
        }
        if (tier == net.minecraft.world.item.Tiers.DIAMOND) {
            return 3;
        }
        if (tier == net.minecraft.world.item.Tiers.NETHERITE) {
            return 4;
        }
        return 1;
    }

}
