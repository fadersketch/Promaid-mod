package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * <h2>为什么必须有它（玩家实机 + 日志实证）</h2>
 * 日志（2026-10-02 同一局）里是同一件事反复出现：
 * <pre>
 * [模组坐骑·炮位] 载具外模载具(WHEEL) 炮塔目标=horse
 * [模组坐骑·开火] 载具外模载具(WHEEL) 直连开火 → horse
 * </pre>
 * 车上的女仆把**场上的马**当成敌人、对着它开炮。
 * <h2>根因（女仆框架 的口径 + 原版字段语义）</h2>
 * 合法性的类型闸走的是 女仆框架 的 {@code DefaultMonsterType.canAttack}：
 * <ul>
 *   <li>{@code Enemy} → 能打；</li>
 *   <li>{@code TamableAnimal} / {@code Npc} → 友方，不打；</li>
 *   <li><b>其余一律 NEUTRAL</b>，而中立能不能打只看"它是不是 {@code getLastHurtByMob()} / {@code getLastHurtMob()} 里的那一个"。</li> </ul> 关键在**马不是 {@code TamableAnimal}**（{@code AbstractHorse} 继承 {@code Animal}）， 所以马落在 NEUTRAL；而原版那两个"最近打过谁"的字段**一旦写上就不再清空**——主人很久 以前随手打过一下那匹马，它就**永远**过 canAttack。平时没人拿 canAttack 大范围扫（女仆框架 自己的索敌半径很小），但**本模组的 50 格自动索敌**（{@link FlightTargeting}：扫帚 / 飞行载具 / 地面载具绕圈那一整套）把它当唯一类型闸，于是"很久以前被打过一次的马"成了 永远合法的猎物。 <h2>本模组其实早有这条口径</h2> {@code NeutralThreatDriver.ownerEnemy} 早就把同一组字段**加了 100 tick（5 秒）时间窗** （见那里类内注释 ①：「他们读主人的 getLastHurtByMob/getLastHurtMob 不看时间……本模组一并查时间戳」）。本类是那条口径的**公共件**：自动索敌与载具开火共用一份，不许各写一份。
 */
@Mod.EventBusSubscriber(modid = "promaid")
public final class LiveThreat {
    private LiveThreat() {
    }

    /** "最近交手"的窗口（tick）：与 {@code NeutralThreatDriver.OWNER_COMBAT_TICKS} 同口径（5 秒）。 */
    public static final int WINDOW = 100;

    /**
     * R1363：**空中**的"最近交手"窗口（tick，12 秒）。
     * <p>地面 5 秒够用：双方贴着脸，伤害往来密集。空袭不一样——尤其面对**只有两格高的目标**：
     * 她俯冲一轮往往只擦到一两下，随后拉高、盘旋、再俯冲，两次命中之间很容易超过 5 秒。
     * 一旦 {@code recent()} 过期，中立/模组生物（不是原版 {@code Enemy}）就从"活敌人"里掉出去，
     * 表现为"在空中莫名其妙丢掉锁敌、开始飘走"。空中把窗口放宽到 240 拍，落地立刻回到 100。
     */
    public static final int AIR_WINDOW = 240;

    /**
     * 这一拍它算不算**活敌人**：仍然过 女仆框架 的类型/友军口径，且满足下面任意一条——
     * <ol>
     *   <li>真敌对（{@code Enemy}）；</li>
     *   <li>刚刚真的交过手（5 秒内：她打过它 / 它打过她 / 主人打过它 / 它打过主人）；</li>
     *   <li>它此刻正锁着我们这边（她或主人）——模组 boss 不一定实现 {@code Enemy}，
     *       这一条保证"正在打的仗"不会被误判成"陈年旧账"。</li> </ol> 三条都不满足 = 只剩"很久以前那点旧账" → 不当敌人。
     */
    public static boolean live(EntityMaid maid, LivingEntity e) {
        return live(maid, e, WINDOW);
    }

    /** R1363：指定"最近交手"窗口的版本——空中传 {@link #AIR_WINDOW}，其余一律 {@link #WINDOW} */
    public static boolean live(EntityMaid maid, LivingEntity e, int window) {
        try {
            if (maid == null || e == null || !e.m_6084_()) {
                return false;
            }
            if (FriendlyFireGuard.isFriendly(maid, e)) {
                return false;
            }
            if (!maid.m_6779_(e)) {
                return false; // 类型口径（玩家 / 盔甲架 / 宠物 / 村民…）一个都不放宽
            }
            // 枪弹天使：切磋对手（挑战者本人 / 挑战者名下的女仆与召唤物）永远算活敌人。
            // 她是场景 Boss，既没有原版 Enemy 标记、开打前也没有伤害往来；不放行的话空袭索敌
            // 第一击之前恒为空 → 第 4 段的飞行行为根本不启动（实机：拿重锤站着不动）。
            if (maid instanceof com.maidsmart.angel.EntityBulletAngel angel
                    && angel.isBattleTarget(e)) {
                return true;
            }
            if (e instanceof Enemy) {
                return true;
            }
            return recent(maid, e, window) || targetsUs(maid, e);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LiveThreat", ignored);
            return false;
        }
    }

    /** 5 秒内真的交过手（四个方向都查，时间戳全部取**各实体自己的**）。 */
    public static boolean recent(EntityMaid maid, LivingEntity e) {
        return recent(maid, e, WINDOW);
    }

    /** R1363：指定窗口的版本（空中用 {@link #AIR_WINDOW}） */
    public static boolean recent(EntityMaid maid, LivingEntity e, int window) {
        try {
            if (hurtFresh(e, maid, window)) {
                return true; // 她打过它
            }
            if (hurtFresh(maid, e, window)) {
                return true; // 它打过她
            }
            LivingEntity owner = maid.m_269323_();
            if (owner != null) {
                if (hurtFresh(e, owner, window)) {
                    return true; // 主人打过它
                }
                if (hurtFresh(owner, e, window)) {
                    return true; // 它打过主人
                }
            }
            return false;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LiveThreat", ignored);
            return false;
        }
    }

    /** {@code victim} 的"最近被谁打"是不是 {@code attacker}，且在窗口内，且这一记**真的见了血**。 */
    private static boolean hurtFresh(LivingEntity victim, LivingEntity attacker) {
        return hurtFresh(victim, attacker, WINDOW);
    }

    private static boolean hurtFresh(LivingEntity victim, LivingEntity attacker, int window) {
        try {
            if (victim.m_21188_() != attacker) {
                return false;
            }
            if (victim.f_19797_ - victim.m_21213_() >= window) {
                return false;
            }
            // 早期内部八百一十九（）：
            // 原版 hurt() 里 setLastHurtByMob **写在伤害值判断之前**——0 伤害的命中（雪球 /
            // 鸡蛋这类娱乐弹射物）照样把他写进"最近打我的人"。只看旧账字段的话，
            // "A 朝我们扔了个雪球" 会被读成 "A 在打我们"。这里再要一条正伤害台账记录兜住。
            return positiveHitFresh(victim, attacker, window);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LiveThreat", ignored);
            return false;
        }
    }

    // ==================== 「伤害 > 0」台账（早期内部八百一十九） ====================

    /**
     * 台账容量上限（超出即清过期项；纯防御性，正常一局远达不到）。
     */
    private static final int LEDGER_MAX = 8192;

    /**
     * 正伤害台账：受害者 UUID → (攻击者 UUID, 记录刻)。**只写 {@code amount > 0} 的命中。**
     * <h3>为什么必须有它（
     * 「判断依据里面还要再加一个伤害大于 0，防止误伤。」
     * <h3>根因（原版 {@code hurt()} 实证，两树同构）</h3>
     * {@code LivingEntity.hurt()} 里 {@code setLastHurtByMob(source.getEntity())} 写在
     * **任何伤害值判断之前**：0 伤害的命中（雪球 / 鸡蛋 / 娱乐性弹射物）照样把"最近打我的人" 写成投掷者。于是只看那两个旧账字段的 {@link #hurtFresh} 会把"A 朝我们扔了个雪球" 读成"A 在打我们"→ 女仆拔刀还击。本模组早就吃过这口亏：{@code AutoCombatSwitch} 三处监听器都有 {@code event.getAmount() <= 0.0f → return}（早期内部三百二十， 雪地打雪仗后女仆冲主人跳劈）。这里是同一条口径挪到索敌侧。 <h3>怎么补（与 AutoCombatSwitch 同款：三事件都听）</h3> 受伤链的三个事件（Attack / Hurt / Damage）任一先到且 {@code getAmount() > 0} 就记一条 ——模组枪械伤害可能取消或不发 {@code LivingHurtEvent}（SBW 实证），只听一个会漏真仗， 故与 {@code AutoCombatSwitch} 一致三处齐听。0 伤害的雪球 / 鸡蛋因此一条都进不来。 <p>【范围】**只收紧"它打我们/我们打它"这类伤害往来判据**（{@link #hurtFresh}）， 也就是 {@link #attackingUs} 与 {@link #recent} 共用的那个"真的交过手"。这不是放宽、 是收紧：0 伤害的挑逗不再算交手。{@link #targetsUs}（它此刻锁着谁）不属"伤害"， 不受影响。
     */
    private static final java.util.Map<java.util.UUID, long[]> POSITIVE_HITS = new java.util.HashMap<>();
    /** 台账条目：{攻击者高 64 位, 攻击者低 64 位, 记录刻}——避免为每次命中新建对象。 */
    private static void recordPositiveHit(LivingEntity victory, LivingEntity aggressor) {
        try {
            if (victory == null || aggressor == null || victory == aggressor) {
                return;
            }
            java.util.UUID vid = victory.m_20148_();
            java.util.UUID aid = aggressor.m_20148_();
            if (vid == null || aid == null) {
                return;
            }
            // 与 hurtFresh 读的旧账时间戳同源（f_19797_ = tickCount）——同一台钟，
            // 免得两个时间基准在跨维度/重登时对不上。
            long now = victory.f_19797_;
            if (POSITIVE_HITS.size() > LEDGER_MAX) {
                POSITIVE_HITS.values().removeIf(v -> now - v[2] >= WINDOW);
            }
            POSITIVE_HITS.put(vid, new long[]{aid.getMostSignificantBits(), aid.getLeastSignificantBits(), now});
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LiveThreat", ignored);
        }
    }

    /** 台账里是否存在"{@code attacker} 在窗口内对 {@code victim} 造成过正伤害"的记录。 */
    private static boolean positiveHitFresh(LivingEntity victim, LivingEntity attacker) {
        return positiveHitFresh(victim, attacker, WINDOW);
    }

    private static boolean positiveHitFresh(LivingEntity victim, LivingEntity attacker, int window) {
        try {
            long[] rec = POSITIVE_HITS.get(victim.m_20148_());
            if (rec == null) {
                return false;
            }
            java.util.UUID aid = attacker.m_20148_();
            if (aid == null || rec[0] != aid.getMostSignificantBits() || rec[1] != aid.getLeastSignificantBits()) {
                return false;
            }
            // 与 recordPositiveHit 同源（都是 f_19797_ = tickCount；原版
            // lastHurtByMobTimestamp 也是 tickCount，见 LivingEntity.setLastHurtByMob）。
            return victim.f_19797_ - rec[2] < window;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LiveThreat", ignored);
            return false;
        }
    }

    /** 受伤链最上游：在任何模组取消 {@code LivingHurtEvent} 之前必经（{@code amount > 0} 才记）。 */
    @SubscribeEvent
    public static void onPositiveHitAttack(net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        if (event != null && event.getAmount() > 0.0f) {
            recordPositiveHit(event.getEntity(), causeOf(event.getSource()));
        }
    }

    /** 受伤事件（{@code amount > 0} 才记）。 */
    @SubscribeEvent
    public static void onPositiveHitHurt(LivingHurtEvent event) {
        if (event != null && event.getAmount() > 0.0f) {
            recordPositiveHit(event.getEntity(), causeOf(event.getSource()));
        }
    }

    /** 结算层兜底（部分模组自定义管线只走到这层；{@code amount > 0} 才记）。 */
    @SubscribeEvent
    public static void onPositiveHitDamage(LivingDamageEvent event) {
        if (event != null && event.getAmount() > 0.0f) {
            recordPositiveHit(event.getEntity(), causeOf(event.getSource()));
        }
    }

    /** 这一记伤害**算谁头上**（{@code getEntity} 造成者；没有则退回直接实体，如箭矢）。 */
    private static LivingEntity causeOf(DamageSource source) {
        try {
            if (source == null) {
                return null;
            }
            Entity e = source.m_7639_();
            if (e instanceof LivingEntity le) {
                return le;
            }
            Entity d = source.m_7640_();
            return d instanceof LivingEntity le ? le : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LiveThreat", ignored);
            return null;
        }
    }

    /**
     * 【护主/自卫扩宽】这只生物此刻是不是**正在打我们这一边**——不看类型，只看行为。
     * <h2>为什么必须有它（
     * 「ALEX 的生物（Alex's Mobs）攻击主人时，不会触发女仆的护主与攻击行为」。
     * <h2>根因（javap 实证，两树同构）</h2>
     * 女仆框架 的索敌链有三道类型闸，全部走同一条路：{@code 攻击任务接口.findFirstValidAttackTarget}
     * →{@code maid.canAttack}→{@code 攻击任务接口.canAttack}→{@code DefaultMonsterType}。 而 {@code DefaultMonsterType.getMonsterType} 只认三档：{@code Enemy}→HOSTILE、 {@code TamableAnimal}/{@code Npc}→FRIENDLY（**直接 false**）、其余→NEUTRAL（只有它出现在 "最近打过谁"的旧账字段里才放行）。ALEX 的生物**没有一个是 {@code Enemy}**： 虎/狮/犀牛 extends {@code Animal}（NEUTRAL）、灰熊/鳄鱼/大猩猩/大象 extends {@code TamableAnimal}（FRIENDLY）——于是它们扑上来咬主人时，女仆的索敌闸一律判"不是敌人"， 切了战斗任务也选不到目标（"一点反应都没"）。这与 {@link com.maidsmart.combat.NeutralThreatDriver} 当初修"发狂的狼"是同一类结构性盲区，只是狼落在 NEUTRAL、ALEX 生物还多一层 FRIENDLY。 <h2>与 {@link #live} 的关系（绝不可混用）</h2> {@code live()} <b>先过类型闸</b>（{@code maid.canAttack}），本方法<b>刻意不查类型</b>—— 正是给"类型闸判不出威胁"的模组生物用的。所以本方法<b>绝不能回调 {@code canAttack}</b> （它自己被 {@link com.maidsmart.mixin.MaidCanAttackDefenseMixin} 挂在 {@code canAttack} 的返回处，回调即无限递归）；只用行为信号：它锁着我们、或它刚打过我们。 <p>判据（任一成立即"正在打我们"）： <ol> <li>{@link #targetsUs}：它此刻的 {@code getTarget()} 正是她或主人（行为化锁定，与 {@code NeutralThreatDriver.perceivable} 同口径）；</li> <li>{@code hurtFresh(e, maid)}：它刚打过她（5 秒窗口，**且造成了正伤害**）；</li> <li>{@code hurtFresh(e, owner)}：它刚打过主人——"护主"最核心的那一条（同为正伤害口径）。</li> </ol> <b>刻意不含</b>"我们打过它"两个方向（{@code owner.getLastHurtMob} 那半边）： 那会顺带把"主人随手打了一下的牛羊"也放进来——本方法只负责"它打我们"这个防御方向。 <p>【早期内部八百一十九·伤害 &gt; 0】上面第 ②③ 条走的是 {@code getLastHurtByMob} 旧账字段， 而原版 {@code hurt()} 把这个字段**写在伤害值判断之前**——朝我们扔个雪球/鸡蛋（伤害恒 0） 也会把他写成"最近打我的人"。所以两条 hurt 判据都再要一条**正伤害台账**记录兜底 （见 {@link #hurtFresh} / {@code POSITIVE_HITS}）：0 伤害的挑逗不再算"在打我们"。 第 ① 条是"锁定"不是"伤害"，不受此限。
     */
    public static boolean attackingUs(EntityMaid maid, LivingEntity e) {
        try {
            if (maid == null || e == null || !e.m_6084_()) {
                return false;
            }
            if (FriendlyFireGuard.isFriendly(maid, e)) {
                return false; // 主人 / 同主女仆 / 友军：无论它在干什么都不打（防误伤总闸）
            }
            if (!(e instanceof Mob)) {
                return false; // 本扩宽只针对 Mob（能 getTarget 的生物）
            }
            if (targetsUs(maid, e)) {
                return true; // 它此刻锁着她或主人
            }
            if (hurtFresh(e, maid)) {
                return true; // 它刚打过她
            }
            LivingEntity owner = maid.m_269323_();
            return owner != null && hurtFresh(e, owner); // 它刚打过主人（护主）
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LiveThreat", ignored);
            return false;
        }
    }

    /** 它此刻正锁着她或主人。 */
    public static boolean targetsUs(EntityMaid maid, LivingEntity e) {
        try {
            if (!(e instanceof Mob mob)) {
                return false;
            }
            LivingEntity t = mob.m_5448_();
            return t == maid || (maid.m_269323_() != null && t == maid.m_269323_());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("LiveThreat", ignored);
            return false;
        }
    }
}
