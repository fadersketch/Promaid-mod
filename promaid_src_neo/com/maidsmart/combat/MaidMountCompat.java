package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.List;
import java.util.UUID;

/**
 * <h2>
 * 「骑乘开始考虑兼容载具外模的和龙类外模的龙，这两类载具都具有攻击能力以及飞行能力，
 * 不能用通用的兼容。看看能不能给出一个通用解。还有一件事，龙类外模有普通版和社区版。
 * 看看关于骑乘方面能不能给一个通用的兼容。」
 * <h2>为什么"不能用通用兼容"，而我们仍然给得出通用解</h2>
 * 现有的 {@link MaidRideKit} 走的是**一个**通用判据——原版 {@code Saddleable && isSaddled}，
 * 然后把目的地喂给载具自己的 {@code PathNavigation}。这条路对马/猪/骆驼成立，是因为原版把它们
 * 做成了"玩家骑就走玩家驾驶、女仆骑就走普通 travel + 寻路"。
 * 而这两类模组载具**根本不走原版那一套**（javap / 反编译实证，jar 路径见各驱动注释）：
 * <ul>
 *   <li><b>载具外模（载具外模）</b>：座驾不是 {@code Saddleable}，也没有
 *       {@code PathNavigation}——它自己实现了一整套 {@code processInput(short)} 位掩码 +
 *       引擎类（Wheel/Track/Ship/Helicopter/Aircraft/AirShip 各自 {@code work()}）。</li> <li><b>龙类外模（Ice and Fire）的龙</b>：不是 {@code Saddleable}、**没有鞍**， 骑乘由"驯服 + 主人 + 阶段 &gt; 2"决定；飞行由 {@code IafDragonFlightManager} 驱动； 而 {@code getControllingPassenger()} 在原版/社区版 1.20.1 上**只认 Player**， 女仆永远拿不到操纵权。</li> </ul> 所以"通用"不能是"一条判据包打天下"，而应该是——**把"怎么开"抽象成可插拔的驱动（driver）**： 探测到是哪一类载具 → 派给对应的驱动；每个驱动只负责把同一个"意图"（去某点 / 停下 / 攻击某目标）翻译成那个模组自己的 API。见 {@link #drive} / {@link #stop} / {@link #tickAttack}。 <h2>通解的三条驱动（本类就是这张派发表）</h2> <ol> <li><b>通用兽（BEAST）</b>——{@code Saddleable && isSaddled}：原路不在此类，保留在 {@link MaidRideKit}（喂 {@code PathNavigation} / {@code MoveControl}）。</li> <li><b>载具外模载具（VEHICLE）</b>——{@code instanceof 载具实体}（反射，编译期不依赖 该模组）：驾驶走 {@code processInput} 位掩码 + 朝向/俯仰直接写；开火由模组自己那套 "Mob 乘客有目标就自动瞄准开火"接管（反编译实证，见 {@link #driveVehicle}）。</li> <li><b>龙类外模龙（DRAGON）</b>——类名 {@code EntityDragonBase}/{@code DragonBaseEntity} （反射）：<b>【早期内部七百二十三】降级方案下本类**不驱动它、不触发攻击**</b>——女仆只是 挂在 {@code getRiderPosition()} 那个玩家鞍位上（不是乘客），龙的飞行/跟随交给它自己 那套（我们只把它置到 {@code command=2} 跟随档）。见本类"悬空鞍位"那一节。</li> </ol> <h2>普通版 vs 社区版（同一个类，两套包名）</h2> 反编译三个 jar 对照：<b>结构相同、只有包名与个别内部名不同</b>—— 普通版 {@code com.github.alexthe666.iceandfire.entity.EntityDragonBase}、社区版 {@code com.iafenvoy.iceandfire.entity.EntityDragonBase}（1.21.1 上类名多了后缀： {@code DragonBaseEntity}）。本类用到的成员名（{@code getRiderPosition}、 {@code getDragonStage}、{@code getCommand}、{@code setCommand}）**四份 jar 逐字相同**。 所以这里**按类名探测、按同一套方法名调用**——普通版与社区版共用一条代码路径，无需分叉。 <h2>铁律（全类通用）</h2> <ul> <li>**全程反射**：没装 / 换版本 / 改包名 → {@code available()==false}，整条链路不激活， 一个字节都不碰原版（与 {@code GunCompat}/{@code Maid召唤术外模Compat} 同范式）。</li> <li>**只在"棍子绑了"时介入**：真正决定要不要调用本类的是 {@link MaidRideKit#isRideRider}， 它要求她身上带 {@code maid_smart_ride_mount} 痕迹（{@link RideBindManager} 写的）。 原版/别的模组让她坐上去的场合，本类一次都不会被调到。</li> <li>**异常吞掉、返回安全默认**：绝不因为对第三方模组的探测失败把她卡住或让游戏崩。</li> </ul>
 */
public final class MaidMountCompat {

    /* ==================== 模组 id ==================== */

    /** 载具外模（载具外模）。 */
    public static final String MOD_SWB = "superbwarfare";
    /** 龙类外模（含社区版，两者 modid 都是 iceandfire）。 */
    public static final String MOD_IAF = "iceandfire";

    /** 载具/坐骑种类。 */
    public enum Kind {
        /** 普通原版兽（Saddleable）——不走本类，由 {@link MaidRideKit} 处理。 */
        BEAST,
        /** 载具外模载具。 */
        VEHICLE,
        /** 龙类外模的龙。 */
        DRAGON
    }

    private MaidMountCompat() {
    }

    /* ==================== 反射缓存：载具外模 ==================== */

    private static boolean swbInited;
    private static boolean swbOk;
    private static Class<?> cVehicle;
    /** 反射句柄/成员组：字段名即目标方法名（javap 实证，两树同名同描述符）。 */
    private static Method mProcessInput;
    private static Method mSetForward;
    private static Method mSetBack;
    private static Method mSetLeft;
    private static Method mSetRight;
    private static Method mSetUp;
    private static Method mSetDown;
    private static Method mMouseInput;
    private static Method mComputed;
    private static Method mGetEngineType;
    private static Method mCanShoot;
    private static Method mVehicleShoot;
    private static Method mGetGunName;
    private static Method mGetSeatIndex;
    private static Method mGetMaxPassengers;
    private static Method mIsWreck;
    /* 【早期内部七百二十四】真刹车三件套（javap 实证 1.20.1 hotfix 与 1.21.1 同名同描述符）：
     * processInput(0) 只是"松油门"——引擎里 power 只按 0.96 衰减、地面摩擦系数才 0.54~0.79， 车会继续滑。要真停住必须把这三个量一起写零。 */
    private static Method mSetPower;
    private static Method mSetDeltaRot;
    private static Method mSetTargetSpeed;
    /* 【早期内部七百二十四】炮塔/武器位的 AI 目标（车自己那套瞄准开火读的就是这两个 UUID）。 */
    private static Method mSetAiTurretUUID;
    private static Method mSetAiWeaponUUID;
    private static Method mHasTurret;
    private static Method mHasWeaponStation;
    private static Method mGetTurretCtrlIdx;
    private static Method mGetWeaponCtrlIdx;
    private static Method mGetNthEntity;
    /* 【早期内部七百三十七·双人座】把**主人**放进副驾驶要用 载具外模 自己的逐座 API（反编译实证：
     * changeSeat(Entity,int) 公开；要求"目标座为空 + 该实体已是乘客"→ 先 startRiding 再 changeSeat）。 */
    private static Method mChangeSeat;
    /* 【早期内部七百二十五】直升机的转向/俯仰走的是**鼠标通道**（javap/反编译实证：
     * helicopterEngine 的 yaw/pitch/roll 三项都读 getMouseMoveSpeedX/Y，而不是左右位）。 所以驱动层必须能写这两个量 + 悬停开关。 */
    private static Method mGetMouseSpeedX;
    private static Method mGetMouseSpeedY;
    private static Method mSetMouseSpeedX;
    private static Method mSetMouseSpeedY;
    private static Method mSetHoverMode;
    private static Method mGetHoverMode;
    /* 【早期内部七百四十三】补三组：
     *   · {@code setLoiterParams/setLoiterActive}——固定翼（AC-130H）**唯一**的"停住并绕圈"通路。 反编译 {@code 载具实体.baseTick:3848} 实证：只有 {@code EngineType.AIRCRAFT && getLoiterActive()} 才会调 {@code 载具引擎工具.aircraftLoiter}，而那个方法自己写 mouseX/mouseY/power 绕一个 圆心+半径的圈——正是玩家要的"会盘旋、能停下"。 · {@code setLiftSpeed}——飞艇（极恶乐魂）的竖直轴。反编译 {@code airShipEngine} 实证： 有乘客时升力**只**来自上下位与 liftSpeed，且每拍 {@code liftSpeed*0.8} 衰减，所以 想稳高度必须直接写它（PD），光靠上下位是"冲一下掉一下"。 · {@code getPower}——TOM6 的 PD 要看当前推力（位掩码对它完全无效，见 tomEngine 反编译）。 */
    private static Method mSetLoiterParams;
    private static Method mSetLoiterActive;
    private static Method mSetLiftSpeed;
    private static Method mGetPower;
    /* 【早期内部七百八十】固定翼"强制滚转"的两个口（见 aircraftBank 的说明）：
     * {@code getRoll()} 读当前滚转角，{@code setZRot(float)} 写它——反编译实证这两个方法在 载具实体 上都有，且 {@code setZRot(rot)} 的实体就是 {@code setRoll(rot)}（1.20.1 / 1.21.1 两个版本的 载具外模 都一样）。滚转角直接进引擎的舵量上限 {@code rotSpeed = 0.3 + 3.2*|roll|/90}，所以"转弯半径"这件事只有它能定。 */
    private static Method mGetRoll;
    private static Method mSetRoll;
    /* 【早期内部七百六十】电量闸：反编译 载具引擎工具.helicopterEngine:1005-1058 实证——
     * 载具引擎**自己**有一条"没电就熄火"的闸（{@code energy <= energyCostRate*|power|} → setPower(power*0.995) + setForwardInputDown(false) + setEngineStart(false) + setEngineStartOver(false) + 直接返回）。但我们的飞行驱动每拍**直接写 power** （直升机高度 PD 的 setPower(0.045~0.12)、固定翼点火/loiter），下一拍就把它救活—— 这条闸被绕过了，于是"没电也能一直飞"。这两个反射用来把同一条闸在**写入之前**问一遍。 */
    private static Method mGetEnergy;
    private static Method mGetMaxEnergy;
    /* 【早期内部七百八十三】固定翼"安全降落"接地后清 crash 标记（javap/反编译实证 载具实体 上有
     * {@code setCrash(boolean)}）。载具一旦带 crash 标记又被摧毁，载具外模 会把乘客一次 114514 伤害打死 （{@code VehicleDestroyUtils.crashPassengers}）；而擦地会置 crash（{@code bounceVertical:596}）。 我们低速轻接地后再把它清掉，免得留一颗"以后再被打一下就连坐"的雷。 */
    private static Method mSetCrash;
    /* 【早期内部七百二十六·点6】女仆自己往载具里装弹：车的枪弹从**车自己的容器**取（反编译
     * ModCapabilities 实证：Capabilities.ItemHandler.ENTITY → getInventory()），她背包里的 子弹车看不见。这三组反射用来"读出这车要哪种子弹 + 把子弹从她背包搬进车容器"。 */
    private static Method mGetInventory;
    private static Method mGetGunDataMap;
    private static Method mGunUseBackpackAmmo;
    private static Method mGunSelectedAmmo;
    /* 【早期内部七百二十七·点3】七百二十六 那一版装弹一条都没搬（实机日志零行「模组坐骑·装弹」）。
     * 根因（反编译 ItemAmmoStrategy / PlayerAmmoStrategy 实证）：车的武器分两种吃弹方式—— ① `AmmoType: "superbwarfare:small_shell_he"`（普通物品 id）→ **ItemAmmoStrategy**， 它的 `getPlayerAmmoType()` **恒为 null**，子弹就是那个**物品**本身； ② `AmmoType: "@rifle"` 之类 → PlayerAmmoStrategy，才走 `Ammo` 枚举。 （普通 `Item`，见 ModItems.registerAmmo）**永远不匹配**。两道都错，所以一颗都搬不动。 正解：用 载具外模 自己的判据 `弹药消耗口.isAmmoItem(stack)`（= MinecraftUtil.isSameItemStack 比 `consumer.stack()`）——它对 ① ② **两种都成立**（PlayerAmmoStrategy.init 也会 `setStack(ammoType.getItemStack())`，反编译实证）。 */
    private static Method mConsumerIsAmmoItem;
    private static Method mConsumerStack;

    /* 【早期内部七百三十一·暴力后门】「完全就停不下来了」
     * 「多走一些后门，来强制稳定他的位移」。以下四组反射**不依赖引擎自己的判定**，直接写状态： ① 位移：直接改 {@code deltaMovement}（水平清零/限幅）——引擎的 setDeltaMovement 只在 **加速**时限幅，减速直通，所以写小值是安全的（反编译 载具实体:5474-5487）。 ② 炮弹：直接把炮塔方向**写死到目标**（{@code setTurretYRot} / {@code setTurretXRot}， 反编译 载具实体:3994 的 AI 瞄准最终就落在它俩上）+ 必要时给弹匣上弹 （{@code 枪械数据.reloadAmmo}）。 ③ 开火：直接调 {@code vehicleShoot(LivingEntity, UUID, Vec3)}——绕开引擎那道 "炮口必须在目标 4° 以内才开火"的闸（反编译 载具实体:4013-4024）。 */
    /** 反射句柄/成员组：字段名即目标方法名（javap 实证，两树同名同描述符）。 */
    private static Method mGetTurretYRot;
    private static Method mSetTurretYRot;
    private static Method mGetTurretXRot;
    private static Method mSetTurretXRot;
    private static Method mSetTurretYRotLock;
    private static Method mSetGunYRot;
    private static Method mSetGunXRot;
    private static Method mSetServerYaw;
    private static Method mVehicleShootAt;
    private static Method mGetGunDataSeat;
    private static Method mGunReloadAmmo;
    private static Method mGunReloading;
    private static Method mGunCurrentAmmo;
    private static Method mGunCanShoot;
    /* 【早期内部七百四十五·点4】"当前模式没弹 → 换一个有弹的模式"。
     * 「女仆在操纵载具进行攻击的时候，它只会检查当前模式下是否存在对应的弹药……应该在没有发现 链路之后，再检查一下其他模式有没有对应的弹药，然后考虑切换到那个模式。」 反编译实证（载具外模 的两级"模式"）： ① **逐座武器表**：一个座可以有**多门炮**，{@code getSelectedWeapon()} 是"每座选中的是哪门"。 {@code getWeaponIndex(int)} 读、{@code setWeaponIndex(int,int)} 写、 {@code getGunName(int,int)} 取第 int 门（反编译 载具实体:2795/2820/939）。 ——这正是。 ② **同一门炮内的弹药类型**：{@code 枪械数据.selectedAmmoType} 指向 {@code 枪械参数.AMMO_CONSUMER} 那张表里的第几项；{@code change弹药消耗口(int,Entity)} 切它（反编译 枪械数据:607）。有些车的"模式"是这一级。 我们两级都试：先在同一门炮里换弹种，不行再换到另一门炮。 */
    private static Method mGetWeaponIndex;
    private static Method mSetWeaponIndex;
    private static Method mGetGunNameAtSeatWeapon;
    private static java.lang.reflect.Field fGunPropAmmoConsumer;
    private static Method mGunGetProp;
    private static Method mChangeAmmoConsumer;
    private static Method mConsumerCount;
    /* 【早期内部七百七十七·点1】引擎自己的"无限弹"判据（见 vehicleHasInfiniteAmmo 的说明）：
     * 女仆背包工具.hasCreativeAmmoBox(Entity) -> boolean（反编译 女仆背包工具:296）。 */
    private static Method mHasCreativeAmmoBoxEntity;
    /* 【R1154】载具实体.modify枪械数据(String, Consumer<枪械数据>)：改完会 save() 并**强制同步**
     * GUN_DATA_MAP。我们直接写 枪械数据.ammo 只在服务端生效，玩家座舱 HUD 读的是同步下来的那份，
     * 于是一直显示 0——"武器上面没有弹药却还在开火"有一半就是这种显示脱节。 */
    private static Method mModifyGunData;
    /* 【早期内部七百七十七·点1】"直接把弹匣写满"所需的反射（见 force弹匣Full 的说明）：
     * 枪械数据.ammo（public IntValue）+ IntValue.get()/set(int) + 枪械参数.弹匣。 */
    private static java.lang.reflect.Field fGunAmmo;
    private static Method mIntValueGet;
    private static Method mIntValueSet;
    private static java.lang.reflect.Field fGunPropMagazine;

    /* 【早期内部七百七十九·点1】"这门炮自己设计的射速"所需的反射：
     * 枪械参数.EMPTY_RELOAD_TIME（打完一匣要多少拍）。配合上面那个 弹匣 一起算
     * "一匣打完 + 装满一匣"的**固有循环**——见 fireIntervalTicks 的说明。 */
    private static java.lang.reflect.Field fGunPropEmptyReload;

    /** 引擎"Mob 乘客自动开火"抑制表：{@code 车UUID|座位} → 原选中武器索引。
     * 载具外模 的 baseTick 另有按"选中炮 RPM"、不看弹匣循环的自动开火；把女仆座位选中项压成 -1
     * 可让 {@code get枪械数据(mob)} 为 null 从而跳过。我们按炮名逐门开火，不读该索引。
     * 解除绑定时还原，避免玩家接管该座位后没有选中炮。 */
    private static final java.util.Map<String, Integer> ENGINE_FIRE_SUPPRESSED =
            new java.util.concurrent.ConcurrentHashMap<>();

    /* 【早期内部七百八十六】"这炮的 json 到底写没写射速"所需的两个属性（见 fireIntervalTicks）：
     * 枪械参数.NORMAL_RELOAD_TIME（每发装填）与 枪械参数.HEAT_PER_SHOOT（每发积热）。
     * 引擎的 枪械参数.RPM **默认就是 600**（反编译 Default枪械数据:300），所以
     * "读不到 RPM" 这件事本身看不出来——得靠"连弹匣/装填/热度都没有"来推定"这炮什么都没写"。 */
    private static java.lang.reflect.Field fGunPropNormalReload;
    private static java.lang.reflect.Field fGunPropHeatPerShoot;

    /* 【早期内部七百七十八·点1】"检测到创造盒就强制允许开炮"这条后门所需的反射。
     * 根因（反编译实证）：载具武器的 {@code canShoot} 走的是 **Vehicle枪械物品 的覆写**， 它最后一关不是 {@code hasEnoughAmmoToShoot}，而是 {@code 载具实体.getAmmo(data) = useBackpackAmmo ? backupAmmoCount.get() : ammo.get()} （载具实体:5707）——无弹匣武器（机枪）读的是 **backupAmmoCount 这个"显示值"**， 有弹匣的（主炮）读 ammo。另外它前面还有五道闸：{@code PROJECTILE_AMOUNT>0}、 {@code !overHeat}、{@code heat<=100}、{@code !reloading()}、{@code !charging()}、 {@code !bolt.needed}——**任意一道不过就是"一点动静都没有"**。 所以这条后门要把"弹"和"状态"一起按到可开火： ① ammo := 弹匣（与 载具外模 对创造玩家同一手，枪械数据:631） ② backupAmmoCount := 大值（无弹匣武器 getAmmo 读它） ③ 枪械数据.resetStatus()（清装填/拉栓/蓄力，枪械数据:641） ④ overHeat := false、heat := 0.0（机枪连射过热那道闸）
     */
    /** 反射句柄/成员组：字段名即目标方法名（javap 实证，两树同名同描述符）。 */
    private static java.lang.reflect.Field fGunBackupAmmoCount;
    private static Method mGunResetStatus;
    private static java.lang.reflect.Field fGunOverHeat;
    private static java.lang.reflect.Field fGunHeat;
    private static Method mBoolValueGet;
    private static Method mBoolValueSet;
    private static Method mDoubleValueGet;
    private static Method mDoubleValueSet;
    private static java.lang.reflect.Field fGunBoltSub;
    private static java.lang.reflect.Field fBoltNeeded;
    private static Method mGunCharging;
    private static Method mVehicleGetAmmo;
    /* 后门写入 backupAmmoCount 的目标值：与 countBackupAmmo 的"无限"同一个量级（MAX_VALUE 会在
     * 界面上显示成天文数字，这里取一个"够大又不会溢出/显示异常"的值）。 */
    private static final int FORCE_BACKUP_AMMO = 9999;

    /* 【早期内部七百四十】弹道瞄准：把 731 那套"自己算角度"换成**引擎自己的弹道解算器**。
     * 反编译实证（VehicleWeaponUtils.turretAutoAimFromUuid / RangeTool.calculateFiringSolution）： 炮塔角是**相对车身**的、且要解重力下坠与目标提前量，自己画直线必然打偏。 */
    private static Method mTurretAutoAimFromVector;
    private static Method mPassengerWeaponAutoAimFromVector;
    private static Method mGetShootVecEntity;
    private static Method mGetShootPosEntity;
    private static Method mGetProjectileVelocity;
    private static Method mGetProjectileGravity;
    private static Method mRangeFiringSolution;

    /* 【早期内部七百四十一·点2/点3】按**炮名**取的四个重载（与上面按 Entity 那组一一对应）。
     * 为什么必须补这一组（反编译实证，是本批"直升机打不出炮弹 / 炮艇不装弹"的根因之一）： 上面那组 {@code getShootPos(Entity,float)} / {@code getShootVec(Entity,float)} 内部走的是 {@code get枪械数据(getSeatIndex(entity))}——**按"她坐哪个座"解析武器**。而载具外模的多座载具 里，主炮常常**不在她坐的那一座**： · Mi-28：炮塔控制器 = 座 1（30mm 机炮），驾驶座 0 的武器是火箭弹 → 瞄准算的是机炮、 扣扳机打的却是座 0 的火箭弹（"炮弹准度约等于 0"）。 · AC-130H：驾驶座 0 **一个武器都没有**，三门炮在座 1/2/3。 所以"瞄哪门炮"与"打哪门炮"必须用**同一个炮名**统一解析——这一组就是那个入口。 */
    /** 反射句柄/成员组：字段名即目标方法名（javap 实证，两树同名同描述符）。 */
    private static Method mGetShootPosName;
    private static Method mGetShootVecName;
    private static Method mGetProjectileVelocityName;
    private static Method mGetProjectileGravityName;
    private static Method mVehicleShootByName;
    private static Method mGetGunNameAtSeat;
    private static Method mHasWeaponSeat;
    private static Method mGetGunDataName;

    /* 【早期内部七百七十三·点3】"直瞄开火"（= 女仆枪械模式式瞄准）所需的反射：
     * 不再让炮弹等"炮塔/机头转到位"，而是**开火那一刻**把解算方向直接交给枪自己的 shoot——
     * 反编译 {@code 枪械物品.shootBullet} 实证：弹体逐字按传入的 {@code shootDirection} 生成， 中间没有任何机械环节。 · {@code ShootParameters(ammoSupplier, shooter, level, shootPos, shootDir, data, spread, zoom, uuid, targetPos)} · {@code 枪械数据.shoot(ShootParameters)}——弹药/冷却/音效/过热/后坐全由枪自己那条链处理。 各自单独 try：缺一个就整条退回引擎原路（{@code vehicleShoot}），绝不让它拖垮开火。 */
    private static Constructor<?> ctorShootParams;   // ShootParameters(...) 10 参构造
    private static Method mGunDataShootParams;       // 枪械数据.shoot(ShootParameters)
    private static java.lang.reflect.Field fGunPropSpread; // 枪械参数.SPREAD（这门炮自己的散布）
    private static Constructor<?> ctorVehicleShootMsg; // VehicleShootClientMessage(UUID,UUID,int,String)
    private static Method mSendPacketToAll;          // MinecraftUtil.sendPacketToAll(payload)

    /* 【早期内部七百七十四·点1】"她只认现成的弹药、不认弹药盒"所需的反射（见 {@link #stackIsWantedAmmo}）。
     * 反编译 {@code 女仆背包工具.countAmmoItem/consumeAmmoItem} 实证：车的枪在容器里认**三种**形态——
     *   ① 散装弹（{@code 弹药供给物品}，如 {@code rifle_ammo}）→ 旧判据 isAmmoItem 已覆盖； ② 盒装弹（{@code RifleAmmoBoxItem} 等，**继承 弹药供给物品**、{@code type} 相同、 每件 {@code ammoToAdd=30/12} 发）→ 物品 id 与散装弹**不同**，旧判据匹配不到； ③ 通用「弹药盒」（{@code AmmoBoxItem}，弹药存在物品自身的数据组件里， 用 {@code Ammo.get(stack)} 读、{@code Ammo.set(stack,n)} 写）→ 旧判据也匹配不到。 所以判据要按 载具外模 自己的"这盒弹是不是这门枪吃的型号"来问： · {@code 弹药消耗口.getPlayerAmmoType()}（枚举型武器才有，物品型恒 null）； · {@code 弹药供给物品.getType()}（盒装/散装弹自带型号）； · {@code Ammo.get(ItemStack)}（弹药盒里存了多少发）。 三者缺一就退回旧判据（至少散装弹照旧能搬）。 */
    private static Class<?> cAmmoBoxItem;            // ...item.ammo.AmmoBoxItem（通用「弹药盒」）
    private static Class<?> cAmmoSupplier;           // ...item.ammo.弹药供给物品（散装弹/盒装弹）
    private static Method mConsumerPlayerAmmoType;   // 弹药消耗口.getPlayerAmmoType() -> Ammo
    private static Method mSupplierGetType;          // 弹药供给物品.getType() -> Ammo
    private static Method mAmmoGetStack;             // Ammo.get(ItemStack) -> int
    private static Method mAmmoConsumerGetAmmo;      // 弹药消耗口.getAmmo() -> String（R1875 预过滤）

    /** R1875：按枪型缓存展开后的弹种判据，避免每 0.5 秒重解析 SBW 枪械数据、放大无效 id 警告。 */
    private static final java.util.Map<String, java.util.List<Object>> WANTED_AMMO_CACHE =
            new java.util.HashMap<>();
    private static final int WANTED_AMMO_CACHE_MAX = 128;

    /* 【早期内部七百七十四·点2/点3】"全车炮管一起开火 + 按各自 RPM 的射速"所需的反射：
     * {@code vehicleWeaponRpm(String)}——引擎自己算射速用的就是它（RPM / 60 = 每秒发数）。 */
    private static Method mVehicleWeaponRpmName;     // vehicleWeaponRpm(String) -> int

    /* 【早期内部七百七十五·点1/点2】多弹种装填 + 投弹安全高度=炸弹威力半径。
     *   · {@code 枪械参数.AMMO_CONSUMER}（745 已取到）——本批用它把每门炮的**全部弹种**都收进
     *     识弹判据：旧版只看"当前选中那一种"，于是 M1A2 主炮选着 AP、她带着 HE 时，那摞 HE
     *     永远搬不进车（实机日志：主炮打两发就再无 Cannon）。
     *   · {@code 枪械参数.EXPLOSION_RADIUS}——投弹安全高度按它算（
     * */
    private static java.lang.reflect.Field fGunPropExplosionRadius; // 枪械参数.EXPLOSION_RADIUS

    /* ==================== 反射缓存：龙类外模 ==================== */

    private static boolean iafInited;
    private static boolean iafOk;
    private static Class<?> cDragon;
    private static Method mGetDragonStage;    // getDragonStage()
    /** 【早期内部七百二十】{@code getRiderPosition()}——龙给**玩家**算的背上鞍位；723 起是悬空椅面。 */
    private static Method mGetRiderPosition;  // getRiderPosition()
    private static Method mStrike;            // strike(boolean)
    private static Method mRiderShootFire;    // riderShootFire(Entity)
    /** 【早期内部七百二十三】跟随档：{@code getCommand()}/{@code setCommand(int)}（0=站 1=坐 2=跟随）。 */
    private static Method mGetCommand;
    private static Method mSetCommand;

    /* ==================== 初始化（各一次，失败即"没有这个模组"） ==================== */

    private static synchronized void initSwb() {
        if (swbInited) {
            return;
        }
        swbInited = true;
        // TD-15：先在场地判断（ModList，零异常），再走反射探针——载具外模 单一发行版，modid 确定。
        if (!net.neoforged.fml.ModList.get().isLoaded(MOD_SWB)) {
            return;
        }
        try {
            cVehicle = Class.forName("com.atsuishio.superbwarfare.entity.vehicle.base.VehicleEntity");
            mProcessInput = cVehicle.getMethod("processInput", short.class);
            mSetForward = cVehicle.getMethod("setForwardInputDown", boolean.class);
            mSetBack = cVehicle.getMethod("setBackInputDown", boolean.class);
            mSetLeft = cVehicle.getMethod("setLeftInputDown", boolean.class);
            mSetRight = cVehicle.getMethod("setRightInputDown", boolean.class);
            mSetUp = cVehicle.getMethod("setUpInputDown", boolean.class);
            mSetDown = cVehicle.getMethod("setDownInputDown", boolean.class);
            mMouseInput = cVehicle.getMethod("mouseInput", double.class, double.class);
            mComputed = cVehicle.getMethod("computed");
            // 引擎类型：computed() 的返回类型上取 getEngineType()
            Class<?> dataCls = mComputed.getReturnType();
            mGetEngineType = dataCls.getMethod("getEngineType");
            // 以下都是"可选"：某版本没有也不该让驾驶失效，各自单独 try
            try {
                mIsWreck = cVehicle.getMethod("isWreck");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mIsWreck = null;
            }
            try {
                mCanShoot = cVehicle.getMethod("canShoot", LivingEntity.class);
                mVehicleShoot = cVehicle.getMethod("vehicleShoot", LivingEntity.class,
                        String.class, java.util.UUID.class, Vec3.class);
                mGetGunName = cVehicle.getMethod("getGunName", int.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mCanShoot = null;
                mVehicleShoot = null;
                mGetGunName = null;
            }
            try {
                mGetSeatIndex = cVehicle.getMethod("getSeatIndex", Entity.class);
                mGetMaxPassengers = cVehicle.getMethod("getMaxPassengers");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetSeatIndex = null;
                mGetMaxPassengers = null;
            }
            // 【早期内部七百二十四】真刹车三件套 + 炮塔/武器位 AI 目标：各自单独 try，
            // 某版本缺一个也不该让驾驶/开火整条失效。
            try {
                mSetPower = cVehicle.getMethod("setPower", float.class);
                mSetDeltaRot = cVehicle.getMethod("setDeltaRot", float.class);
                mSetTargetSpeed = cVehicle.getMethod("setTargetSpeed", double.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mSetPower = null;
                mSetDeltaRot = null;
                mSetTargetSpeed = null;
            }
            try {
                mSetAiTurretUUID = cVehicle.getMethod("setAiTurretTargetUUID", String.class);
                mSetAiWeaponUUID = cVehicle.getMethod("setAiPassengerWeaponTargetUUID", String.class);
                mHasTurret = cVehicle.getMethod("hasTurret");
                mHasWeaponStation = cVehicle.getMethod("hasPassengerWeaponStation");
                mGetTurretCtrlIdx = cVehicle.getMethod("getTurretControllerIndex");
                mGetWeaponCtrlIdx = cVehicle.getMethod("getPassengerWeaponStationControllerIndex");
                mGetNthEntity = cVehicle.getMethod("getNthEntity", int.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mSetAiTurretUUID = null;
                mSetAiWeaponUUID = null;
                mHasTurret = null;
                mHasWeaponStation = null;
                mGetTurretCtrlIdx = null;
                mGetWeaponCtrlIdx = null;
                mGetNthEntity = null;
            }
            // 【早期内部七百三十七·双人座】逐座移动：单独 try——缺了它只是"主人坐不进副驾"，
            // 不该把上面那组炮塔/武器位反射一起关掉。
            try {
                mChangeSeat = cVehicle.getMethod("changeSeat", Entity.class, int.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mChangeSeat = null;
            }
            // 【早期内部七百二十五】直升机的鼠标通道 + 悬停开关：各自单独 try，缺一个也不该让其余失效。
            try {
                mGetMouseSpeedX = cVehicle.getMethod("getMouseMoveSpeedX");
                mGetMouseSpeedY = cVehicle.getMethod("getMouseMoveSpeedY");
                mSetMouseSpeedX = cVehicle.getMethod("setMouseMoveSpeedX", float.class);
                mSetMouseSpeedY = cVehicle.getMethod("setMouseMoveSpeedY", float.class);
                mSetHoverMode = cVehicle.getMethod("setHoverMode", boolean.class);
                mGetHoverMode = cVehicle.getMethod("getHoverMode");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetMouseSpeedX = null;
                mGetMouseSpeedY = null;
                mSetMouseSpeedX = null;
                mSetMouseSpeedY = null;
                mSetHoverMode = null;
                mGetHoverMode = null;
            }
            // 【早期内部七百四十三】固定翼盘旋（loiter）/ 飞艇竖直轴（liftSpeed）/ TOM6 推力（power）。
            // 各自单独 try——某一版本缺一个只影响对应那一档，不该拖垮驾驶/开火/装弹。
            try {
                Class<?> quat = Class.forName("org.joml.Quaternionf");
                mSetLoiterParams = cVehicle.getMethod("setLoiterParams", quat);
                mSetLoiterActive = cVehicle.getMethod("setLoiterActive", boolean.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mSetLoiterParams = null;
                mSetLoiterActive = null;
            }
            try {
                mSetLiftSpeed = cVehicle.getMethod("setLiftSpeed", float.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mSetLiftSpeed = null;
            }
            try {
                mGetPower = cVehicle.getMethod("getPower");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetPower = null;
            }
            // 【早期内部七百八十】固定翼强制滚转：单独 try——拿不到就退回"借左右位"那套慢滚转
            // （只是转弯半径大些），绝不能连累上面任何一档。
            try {
                mGetRoll = cVehicle.getMethod("getRoll");
                mSetRoll = cVehicle.getMethod("setZRot", float.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetRoll = null;
                mSetRoll = null;
            }
            // 【早期内部七百六十】电量闸的两个读数（javap 实证 载具实体 上都有；
            // 各自单独 try——拿不到 = 不启用这道闸，绝不让它影响驾驶本身）。
            try {
                mGetEnergy = cVehicle.getMethod("getEnergy");
                mGetMaxEnergy = cVehicle.getMethod("getMaxEnergy");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetEnergy = null;
                mGetMaxEnergy = null;
            }
            // 【早期内部七百八十三】固定翼降落接地后清 crash 标记的写口（缺了只是"不清标记"）。
            try {
                mSetCrash = cVehicle.getMethod("setCrash", boolean.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mSetCrash = null;
            }
            // 【早期内部七百二十六·点6】装弹反射链：车的容器 + 这车这门枪要哪种子弹 + 子弹物品的类型。
            // 每一环各自 try（缺一环只是"装弹"这一档不生效，不影响驾驶/开火）。
            try {
                mGetInventory = cVehicle.getMethod("getInventory");
                mGetGunDataMap = cVehicle.getMethod("getGunDataMap");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetInventory = null;
                mGetGunDataMap = null;
            }
            try {
                Class<?> gdCls = Class.forName("com.atsuishio.superbwarfare.data.gun.GunData");
                mGunUseBackpackAmmo = gdCls.getMethod("useBackpackAmmo");
                mGunSelectedAmmo = gdCls.getMethod("selectedAmmoConsumer");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGunUseBackpackAmmo = null;
                mGunSelectedAmmo = null;
            }
            try {
                Class<?> acCls = Class.forName("com.atsuishio.superbwarfare.data.gun.AmmoConsumer");
                // 【早期内部七百二十七·点3】载具外模 自己的"这一格是不是这门枪要的弹"判据——对
                // 物品型（ItemAmmoStrategy）与枚举型（PlayerAmmoStrategy）**两种都成立**，是正解。
                mConsumerIsAmmoItem = acCls.getMethod("isAmmoItem",
                        net.minecraft.world.item.ItemStack.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mConsumerIsAmmoItem = null;
            }
            // 取代表物品的方法（{@code stack()}）：与上面分开 try——它缺了只是"没实体弹的武器判不出来"，
            // 不该把整条装弹链路一起关掉（各自独立是这一节所有反射的既定口径）。
            try {
                Class<?> acCls2 = Class.forName("com.atsuishio.superbwarfare.data.gun.AmmoConsumer");
                mConsumerStack = acCls2.getMethod("stack");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mConsumerStack = null;
            }
            // 【早期内部七百三十一·暴力后门】炮塔朝向直写 + 直接开火 + 弹匣补弹。各自 try。
            try {
                mGetTurretYRot = cVehicle.getMethod("getTurretYRot");
                mSetTurretYRot = cVehicle.getMethod("setTurretYRot", float.class);
                mGetTurretXRot = cVehicle.getMethod("getTurretXRot");
                mSetTurretXRot = cVehicle.getMethod("setTurretXRot", float.class);
                mSetTurretYRotLock = cVehicle.getMethod("setTurretYRotLock", float.class);
                // 武器位（直升机机炮常在驾驶位，走 gunYRot/gunXRot，与炮塔那对分开）。
                mSetGunYRot = cVehicle.getMethod("setGunYRot", float.class);
                mSetGunXRot = cVehicle.getMethod("setGunXRot", float.class);
                // 【早期内部七百三十三】直写机头要连 serverYaw 一起写（handleClientSync 会用
                // serverYaw 把 yRot 往回 lerp）。单独 try——缺了它只是"直写会被慢慢拽回"。
                try {
                    mSetServerYaw = cVehicle.getMethod("setServerYaw", float.class);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    mSetServerYaw = null;
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetTurretYRot = null;
                mSetTurretYRot = null;
                mGetTurretXRot = null;
                mSetTurretXRot = null;
                mSetTurretYRotLock = null;
                mSetGunYRot = null;
                mSetGunXRot = null;
            }
            try {
                mVehicleShootAt = cVehicle.getMethod("vehicleShoot", LivingEntity.class,
                        java.util.UUID.class, Vec3.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mVehicleShootAt = null;
            }
            try {
                mGetGunDataSeat = cVehicle.getMethod("getGunData", int.class);
                mAmmoSupplier = cVehicle.getMethod("getAmmoSupplier");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetGunDataSeat = null;
                mAmmoSupplier = null;
            }
            // 【早期内部七百四十】弹道瞄准所需的反射：自动瞄准入口 + 炮口/炮向 + 弹道参数 + 解算器。
            // 各自单独 try（缺某一个只是"瞄准这一档不生效"，不该拖垮驾驶/开火/装弹）。
            try {
                mTurretAutoAimFromVector = cVehicle.getMethod("turretAutoAimFromVector", Vec3.class);
                mPassengerWeaponAutoAimFromVector =
                        cVehicle.getMethod("passengerWeaponAutoAimFormVector", Vec3.class);
                mGetShootVecEntity = cVehicle.getMethod("getShootVec", Entity.class, float.class);
                mGetShootPosEntity = cVehicle.getMethod("getShootPos", Entity.class, float.class);
                mGetProjectileVelocity = cVehicle.getMethod("getProjectileVelocity", Entity.class);
                mGetProjectileGravity = cVehicle.getMethod("getProjectileGravity", Entity.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mTurretAutoAimFromVector = null;
                mPassengerWeaponAutoAimFromVector = null;
                mGetShootVecEntity = null;
                mGetShootPosEntity = null;
                mGetProjectileVelocity = null;
                mGetProjectileGravity = null;
            }
            try {
                Class<?> rt = Class.forName("com.atsuishio.superbwarfare.tools.RangeTool");
                mRangeFiringSolution = rt.getMethod("calculateFiringSolution",
                        Vec3.class, Vec3.class, Vec3.class, double.class, double.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mRangeFiringSolution = null;
            }
            // 【早期内部七百四十一·点2/点3】按**炮名**取的那一组（与上面按 Entity 那组一一对应）。
            // 各自单独 try——缺了它只是"多座载具的炮打不准/炮艇不装弹"，不该拖垮驾驶/开火。
            try {
                mGetShootPosName = cVehicle.getMethod("getShootPos", String.class, float.class);
                mGetShootVecName = cVehicle.getMethod("getShootVec", String.class, float.class);
                mGetProjectileVelocityName = cVehicle.getMethod("getProjectileVelocity", String.class);
                mGetProjectileGravityName = cVehicle.getMethod("getProjectileGravity", String.class);
                mVehicleShootByName = cVehicle.getMethod("vehicleShoot", LivingEntity.class,
                        String.class, java.util.UUID.class, Vec3.class);
                mGetGunNameAtSeat = cVehicle.getMethod("getGunName", int.class);
                mHasWeaponSeat = cVehicle.getMethod("hasWeapon", int.class);
                mGetGunDataName = cVehicle.getMethod("getGunData", String.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetShootPosName = null;
                mGetShootVecName = null;
                mGetProjectileVelocityName = null;
                mGetProjectileGravityName = null;
                mVehicleShootByName = null;
                mGetGunNameAtSeat = null;
                mHasWeaponSeat = null;
                mGetGunDataName = null;
            }
            try {
                Class<?> gdCls2 = Class.forName("com.atsuishio.superbwarfare.data.gun.GunData");
                mGunReloadAmmo = gdCls2.getMethod("reloadAmmo", Entity.class, boolean.class);
                mGunReloading = gdCls2.getMethod("reloading");
                mGunCurrentAmmo = gdCls2.getMethod("currentAvailableAmmo", Entity.class);
                mGunCanShoot = gdCls2.getMethod("canShoot", Entity.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGunReloadAmmo = null;
                mGunReloading = null;
                mGunCurrentAmmo = null;
                mGunCanShoot = null;
            }
            // 【早期内部七百七十三·点3】直瞄开火反射（见字段注释）。三段各自单独 try。
            try {
                Class<?> spCls = Class.forName("com.atsuishio.superbwarfare.data.gun.ShootParameters");
                Class<?> gdCls4 = Class.forName("com.atsuishio.superbwarfare.data.gun.GunData");
                ctorShootParams = spCls.getConstructor(Entity.class, Entity.class,
                        net.minecraft.server.level.ServerLevel.class, Vec3.class, Vec3.class,
                        gdCls4, double.class, boolean.class, java.util.UUID.class, Vec3.class);
                mGunDataShootParams = gdCls4.getMethod("shoot", spCls);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                ctorShootParams = null;
                mGunDataShootParams = null;
            }
            try {
                Class<?> gpCls2 = Class.forName("com.atsuishio.superbwarfare.data.gun.GunProp");
                fGunPropSpread = gpCls2.getField("SPREAD");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                fGunPropSpread = null;
            }
            // 枪口火光/音效的客户端同步包（引擎那条 vehicleShoot 里会发；我们直瞄绕过了它，
            // 这里自己补一发，免得"开炮没火光"）。**按名字+1 参找**：1.20.1 的形参是 Object、
            // 1.21.1 是 CustomPacketPayload，写死类型会在另一版上找不到。拿不到就不发——不影响命中。
            try {
                Class<?> msgCls = Class.forName(
                        "com.atsuishio.superbwarfare.network.message.receive.VehicleShootClientMessage");
                ctorVehicleShootMsg = msgCls.getConstructor(java.util.UUID.class, java.util.UUID.class,
                        int.class, String.class);
                Class<?> muCls = Class.forName("com.atsuishio.superbwarfare.tools.MinecraftUtil");
                for (Method m : muCls.getMethods()) {
                    if ("sendPacketToAll".equals(m.getName()) && m.getParameterCount() == 1) {
                        mSendPacketToAll = m;
                        break;
                    }
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                ctorVehicleShootMsg = null;
                mSendPacketToAll = null;
            }
            // 【早期内部七百四十五·点4】"这个模式没弹就换一个有弹的模式"所需的反射：逐座武器表 + 切换 +
            // 同一门炮内换弹药类型。各自单独 try（缺了只是"换模式"这一档不生效，不影响"有弹就打"）。
            try {
                mGetWeaponIndex = cVehicle.getMethod("getWeaponIndex", int.class);
                mSetWeaponIndex = cVehicle.getMethod("setWeaponIndex", int.class, int.class);
                mGetGunNameAtSeatWeapon = cVehicle.getMethod("getGunName", int.class, int.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mGetWeaponIndex = null;
                mSetWeaponIndex = null;
                mGetGunNameAtSeatWeapon = null;
            }
            try {
                Class<?> gdCls3 = Class.forName("com.atsuishio.superbwarfare.data.gun.GunData");
                Class<?> gpCls = Class.forName("com.atsuishio.superbwarfare.data.gun.GunProp");
                Class<?> acCls3 = Class.forName("com.atsuishio.superbwarfare.data.gun.AmmoConsumer");
                fGunPropAmmoConsumer = gpCls.getField("AMMO_CONSUMER");
                mGunGetProp = gdCls3.getMethod("get", gpCls);
                mChangeAmmoConsumer = gdCls3.getMethod("changeAmmoConsumer", int.class, Entity.class);
                mConsumerCount = acCls3.getMethod("count", gdCls3, Entity.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                fGunPropAmmoConsumer = null;
                mGunGetProp = null;
                mChangeAmmoConsumer = null;
                mConsumerCount = null;
            }
            // 【早期内部七百七十四·点1/点2/点3】弹药盒识别 + 全车炮管枚举 + 逐炮 RPM 射速所需的反射。
            // 一整段 try：缺任何一个都只是"那一档退回旧行为"（散装弹照搬、只打主炮、固定 5 拍节奏）。
            try {
                Class<?> ac774 = Class.forName("com.atsuishio.superbwarfare.data.gun.AmmoConsumer");
                mConsumerPlayerAmmoType = ac774.getMethod("getPlayerAmmoType");
                mAmmoConsumerGetAmmo = ac774.getMethod("getAmmo");
                Class<?> ammoCls774 = Class.forName("com.atsuishio.superbwarfare.data.gun.Ammo");
                mAmmoGetStack = ammoCls774.getMethod("get", net.minecraft.world.item.ItemStack.class);
                cAmmoBoxItem = Class.forName("com.atsuishio.superbwarfare.item.ammo.AmmoBoxItem");
                Class<?> supCls774 = Class.forName(
                        "com.atsuishio.superbwarfare.item.ammo.AmmoSupplierItem");
                mSupplierGetType = supCls774.getMethod("getType");
                cAmmoSupplier = supCls774;
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                cAmmoBoxItem = null;
                cAmmoSupplier = null;
                mConsumerPlayerAmmoType = null;
                mSupplierGetType = null;
                mAmmoGetStack = null;
                mAmmoConsumerGetAmmo = null;
            }
            try {
                mVehicleWeaponRpmName = cVehicle.getMethod("vehicleWeaponRpm", String.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mVehicleWeaponRpmName = null;
            }
            // 【早期内部七百七十七·点1】引擎自己的"无限弹"判据（静态方法，见 vehicleHasInfiniteAmmo）。
            try {
                Class<?> itCls777 = Class.forName("com.atsuishio.superbwarfare.tools.InventoryTool");
                mHasCreativeAmmoBoxEntity = itCls777.getMethod("hasCreativeAmmoBox", Entity.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mHasCreativeAmmoBoxEntity = null;
            }
            // 【R1154】改弹要跟着同步：见 mModify枪械数据 的说明。
            try {
                mModifyGunData = cVehicle.getMethod("modifyGunData", String.class,
                        java.util.function.Consumer.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mModifyGunData = null;
            }
            // 【早期内部七百七十七·点1】"直接把弹匣写满"的反射（见 force弹匣Full）。
            try {
                Class<?> gdCls777 = Class.forName("com.atsuishio.superbwarfare.data.gun.GunData");
                Class<?> ivCls777 = Class.forName("com.atsuishio.superbwarfare.data.gun.value.IntValue");
                Class<?> gpCls777 = Class.forName("com.atsuishio.superbwarfare.data.gun.GunProp");
                fGunAmmo = gdCls777.getField("ammo");
                mIntValueGet = ivCls777.getMethod("get");
                mIntValueSet = ivCls777.getMethod("set", int.class);
                fGunPropMagazine = gpCls777.getField("MAGAZINE");
                fGunPropEmptyReload = gpCls777.getField("EMPTY_RELOAD_TIME");
                // 【早期内部七百八十六】"这炮什么都没写"的判据要用它俩（见 gunDeclaresNoRateData）。
                fGunPropNormalReload = gpCls777.getField("NORMAL_RELOAD_TIME");
                fGunPropHeatPerShoot = gpCls777.getField("HEAT_PER_SHOOT");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                fGunAmmo = null;
                mIntValueGet = null;
                mIntValueSet = null;
                fGunPropMagazine = null;
                fGunPropEmptyReload = null;
                fGunPropNormalReload = null;
                fGunPropHeatPerShoot = null;
            }
            // 【早期内部七百七十八·点1】"强制允许开炮"那条后门所需的反射（见 forceAllowShoot）。
            try {
                Class<?> gdCls778 = Class.forName("com.atsuishio.superbwarfare.data.gun.GunData");
                Class<?> bvCls778 = Class.forName("com.atsuishio.superbwarfare.data.gun.value.BooleanValue");
                Class<?> dvCls778 = Class.forName("com.atsuishio.superbwarfare.data.gun.value.DoubleValue");
                Class<?> boltCls778 = Class.forName("com.atsuishio.superbwarfare.data.gun.subdata.Bolt");
                fGunBackupAmmoCount = gdCls778.getField("backupAmmoCount");
                mGunResetStatus = gdCls778.getMethod("resetStatus");
                mGunCharging = gdCls778.getMethod("charging");
                fGunOverHeat = gdCls778.getField("overHeat");
                fGunHeat = gdCls778.getField("heat");
                fGunBoltSub = gdCls778.getField("bolt");
                fBoltNeeded = boltCls778.getField("needed");
                mBoolValueGet = bvCls778.getMethod("get");
                mBoolValueSet = bvCls778.getMethod("set", boolean.class);
                mDoubleValueGet = dvCls778.getMethod("get");
                mDoubleValueSet = dvCls778.getMethod("set", double.class);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                fGunBackupAmmoCount = null;
                mGunResetStatus = null;
                mGunCharging = null;
                fGunOverHeat = null;
                fGunHeat = null;
                fGunBoltSub = null;
                fBoltNeeded = null;
                mBoolValueGet = null;
                mBoolValueSet = null;
                mDoubleValueGet = null;
                mDoubleValueSet = null;
            }
            // 载具实体.getAmmo(枪械数据)（Vehicle枪械物品.canShoot 的最后一关；只用于诊断留痕）。
            try {
                mVehicleGetAmmo = cVehicle.getMethod("getAmmo",
                        Class.forName("com.atsuishio.superbwarfare.data.gun.GunData"));
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                mVehicleGetAmmo = null;
            }
            // 【早期内部七百七十五·点2】投弹安全高度 = 这门炸弹自己的爆炸半径（枪械参数.EXPLOSION_RADIUS）。
            try {
                Class<?> gpCls775 = Class.forName("com.atsuishio.superbwarfare.data.gun.GunProp");
                fGunPropExplosionRadius = gpCls775.getField("EXPLOSION_RADIUS");
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                fGunPropExplosionRadius = null;
            }
            swbOk = true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            swbOk = false;
        }
    }

    private static synchronized void initIaf() {
        if (iafInited) {
            return;
        }
        iafInited = true;
        // TD-15：先在场地判断（普通版与社区版 modid 都是 iceandfire，故这一道不会误伤任一发行版）。
        if (!net.neoforged.fml.ModList.get().isLoaded(MOD_IAF)) {
            return;
        }
        // 普通版与社区版两个包名都试；1.21.1 社区版类名带 Entity 后缀
        String[] candidates = {
                "com.github.alexthe666.iceandfire.entity.EntityDragonBase", // 普通版（1.20.1）
                "com.iafenvoy.iceandfire.entity.EntityDragonBase",          // 社区版（1.20.1）
                "com.iafenvoy.iceandfire.entity.DragonBaseEntity",          // 社区版（1.21.1）
        };
        for (String cn : candidates) {
            try {
                Class<?> d = Class.forName(cn);
                Method stage = d.getMethod("getDragonStage");
                // 【早期内部七百二十】"玩家鞍位"也是公开方法，四份 jar 签名一致（返回 Vec3）
                Method riderPos = d.getMethod("getRiderPosition");
                // 【早期内部七百二十三】跟随档（0=站 1=坐 2=跟随）——四份 jar 同名
                Method getCmd = d.getMethod("getCommand");
                Method setCmd = d.getMethod("setCommand", int.class);
                // 【早期内部七百二十三】攻击两件（吐息位 + 以某实体为控制者喷一口）——保留原样
                Method strike = d.getMethod("strike", boolean.class);
                Method shoot = d.getMethod("riderShootFire", Entity.class);
                cDragon = d;
                mGetDragonStage = stage;
                mGetRiderPosition = riderPos;
                mGetCommand = getCmd;
                mSetCommand = setCmd;
                mStrike = strike;
                mRiderShootFire = shoot;
                iafOk = true;
                return;
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                // 换下一个类名
            }
        }
        iafOk = false;
    }

    /** 载具外模的载具反射链是否就绪（没装 / 换版本 → false）。 */
    public static boolean swbAvailable() {
        initSwb();
        return swbOk;
    }

    /** 龙类外模的龙反射链是否就绪（普通版与社区版任一命中即 true）。 */
    public static boolean iafAvailable() {
        initIaf();
        return iafOk;
    }

    /** 模组坐骑兼容总开关（配置 combat.ride.modMounts，默认开）。关掉 = 整类不介入。 */
    public static boolean modMountsEnabled() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_MOD_MOUNTS.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return true;
        }
    }

    /** 骑模组载具时要不要顺手开火（配置 combat.ride.modMountFire，默认开）。 */
    public static boolean modMountFireEnabled() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_MOD_MOUNT_FIRE.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return true;
        }
    }

    /* ==================== 种类探测 ==================== */

    /**
     * 这只实体是哪一类载具？不可驾 → {@code null}。
     *
     * <p>顺序有意义：先问两家模组（它们不是 Saddleable，落不进通用档），再交给
     * {@link MaidRideKit} 的通用档。
     */
    public static Kind kindOf(Entity e) {
        if (e == null) {
            return null;
        }
        if (!modMountsEnabled()) {
            return null;
        }
        if (isVehicle(e)) {
            return Kind.VEHICLE;
        }
        if (isDragon(e)) {
            return Kind.DRAGON;
        }
        return null;
    }

    /** 是不是载具外模的载具（类型判据，反射）。 */
    public static boolean isVehicle(Entity e) {
        try {
            initSwb();
            return swbOk && cVehicle != null && cVehicle.isInstance(e);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 是不是龙类外模的龙（普通版 / 社区版共用，类名判据）。 */
    public static boolean isDragon(Entity e) {
        try {
            initIaf();
            return iafOk && cDragon != null && cDragon.isInstance(e);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /* ==================== 早期内部九百一十九：不可驾名单已整体撤除 ==================== */

    /**
     * 早期内部九百一十九【不可驾名单·撤除】。名单本来只留两台（汤姆 F6F / 迷你快艇），理由是"引擎里油门与姿态整段写在乘客是玩家那一支里，女仆是 Mob 进不去"。【反编译复核】这个理由只对**输入通道**成立，对**能不能开**不成立：① 迷你快艇走 {@code shipEngine}，那个方法的第一道（也是唯一一道）闸是 {@code passenger0 == null}，之后读位掩码写 power / 转向，**没有任何 Player 判断**——同引擎的 {@code speedboat} 一直能开，两者一字不差；② 汤姆 F6F 走 {@code tomEngine}，输入那一段确实只在 Player 分支里，但方法**尾部**那段推力 / 升力是无条件的（{@code viewVector × 0.061 × speedRate × power} 加 {@code upVec × (dm·view) × 0.022 × lift}），直写 power 与姿态照样飞得起来——这正是本档汤姆6 分支在做的事。所以名单整体撤除，两台都交回正常驾驶链路：汤姆6 按固定翼口径接管（见 {@link #isFixedWingEngine}），迷你快艇与 {@code speedboat} 同路（水面物理照旧）。残留边界：汤姆6 的西瓜炸弹是 {@code AutoReload:false} 的弹药语义，女仆开得动，能不能自动装弹另说。
     */

    /**
     * 这只模组坐骑此刻能不能被女仆绑：载具要看是不是报废的（{@code isWreck}），
     * 龙要看阶段（{@code getDragonStage() &gt;= 2}——原版里 1 阶段的小龙是"被玩家抱着"，
     * 不能骑）。能驾 → {@code null}；否则给一句给玩家看的理由。
     */
    public static String denyReason(Entity e) {
        try {
            if (isVehicle(e)) {
                if (mIsWreck != null && Boolean.TRUE.equals(mIsWreck.invoke(e))) {
                    return "这辆载具已经报废了……";
                }
                int seats = maxPassengers(e);
                if (seats <= 0) {
                    return "这辆载具没有能坐的位子～";
                }
                return null;
            }
            if (isDragon(e)) {
                if (!isAlive(e)) {
                    return "它已经不在了……";
                }
                int stage = dragonStage(e);
                if (stage > 0 && stage < 2) {
                    return "它还太小，等它长大些再骑吧～";
                }
                return null;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return null;
    }

    /** 载具的座位数（拿不到 → 0）。 */
    public static int maxPassengers(Entity e) {
        try {
            if (mGetMaxPassengers != null && isVehicle(e)) {
                Object v = mGetMaxPassengers.invoke(e);
                if (v instanceof Integer i) {
                    return i;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return 0;
    }

    /** 龙此刻的成长阶段（拿不到 → -1）。 */
    public static int dragonStage(Entity e) {
        try {
            if (mGetDragonStage != null && isDragon(e)) {
                Object v = mGetDragonStage.invoke(e);
                if (v instanceof Integer i) {
                    return i;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return -1;
    }

    private static boolean isAlive(Entity e) {
        try {
            return e.isAlive();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /* ==================== 早期内部七百二十三：龙类外模龙 —— 悬空鞍位（降级方案） ==================== */

    /**
     * <h2>
     * 「关于龙方面的问题，还是没能解决。我采用降级方案，骑龙的话，那就仅仅是把女仆挂在
     * 玩家的骑乘位上，但并没有真正的骑在龙上。随后龙的行动逻辑自动转变为跟随玩家。玩家
     * 手动使用日程表进行传送那也仅仅是传送女仆不传送龙。也就是说移动的逻辑仍然是龙在进行
     * 移动。女仆相当于仅仅是坐在一把悬空的同位置的椅子上而已。这个处于是开后门的无奈之举。
     * 先将原有的代码删除掉，然后替换成这个就行。此时玩家对龙进行右击会显示已经占用了。 阻止一下右击骑龙的行为。」 <h2>为什么"真骑"这条路走不通（722 的结论，留档）</h2> 龙**覆写了**两参 {@code positionRider}，覆写体是「先 {@code super}、**返回之后**再判一次 乘客身份」，判据是 {@code getControllingPassenger()}——它只认"主人"（1.21.1 {@code DragonBaseEntity.getControllingPassenger()}）或"玩家"（1.20.1 {@code EntityDragonBase.m_6688_}）。女仆永远不满足 → 龙把她当**嘴里的猎物**： <pre> DragonBaseEntity.positionRider(passenger, callback): super.positionRider(passenger, callback); if (getControllingPassenger() == null || 不是这一位) { updatePreyInMouth(passenger);   // 摆到嘴边 + ANIMATION_SHAKEPREY（模型被带偏） // animationTick > 55 → 伤害×2 + stopRiding() } </pre> {@code ci.cancel()} 只取消**基类那一份**，覆写体在 {@code super} 返回之后照样写；722 试着 在乘客自己每 tick 的末尾再抢回鞍位（{@code m_6083_} / {@code rideTick} 的 TAIL），但龙的 状态机每拍都在跟她抢，结果是"横跳 / 模型只剩一块 / 被咬死"轮着来。玩家因此拍板走 **降级方案**——这一档就是那个方案。 <h2>降级方案的口径（逐条对应玩家的话）</h2> <ol> <li><b>不真骑</b>：{@code maid.startRiding(dragon)} 这一步**取消**。她不是乘客， 龙那条猎物分支**永远不会被走到**（那是 {@code positionRider} 里的代码，只有乘客 才进）——"被咬死 / 模型被带偏 / 横跳"三个症状从根上没有了。</li> <li><b>挂在骑乘位上</b>：每 tick 由 {@link #seatOnDragon} 把她 {@code setPos} 到 {@link #riderSeat}（龙给**玩家**算的那个鞍位，含俯仰/飞行补偿）+ 她的身高， 再过一道 {@link #freeSeatY}。——位置与 玩家骑龙时**逐字相同**。</li> <li><b>不会掉下来</b>：绑上时 {@code setNoGravity(true)}，解绑时还原。她不是乘客， 原版没有任何东西托着她，只能由我们负责——不设无重力就会被自己那一拍的重力拽下去。</li> <li><b>移动仍然由龙进行</b>：我们**不驱动龙**（旧的 {@code driveDragon} 已删）。龙自己 那一套飞行物理照常跑。</li> <li><b>龙的行动自动转为跟随玩家</b>：绑上时把龙置 {@code setCommand(2)}（原版语义： {@code DragonAIEscortGoal.canUse()} 要求 {@code getCommand() == 2} 才跟着主人走）。 解绑时还原成绑定前的值。</li> <li><b>传送只传女仆</b>：传送链路的"连人带坐骑一起搬"对龙**不再走**（她不是乘客， 原版 {@code teleportTo} 也不会 unRide 掉什么）。见 {@code RideBindManager} 里 {@code isDragonChairRider} 的分叉。</li> <li><b>右击龙提示"已被占用"、并且骑不上</b>：指挥棒右击时由 {@code RideBindManager} 认出"这条龙正被棍子链路占着"并回一句明确提示；原版登龙 那一下由 {@code denyMountForBatonHolder} 堵死。</li> </ol> <p><b>边界（一个字节都不碰的场合）</b>：只有 <b>有主女仆 + 龙类外模的龙 + 这一对在 链路表里</b>三者同时成立才介入。玩家本人骑龙、别的模组的生物当乘客、无主女仆——本类 一次都不会被调到（调用方 {@code RideBindManager} 就是按链路表调度的）。
     */

    /**
     * 龙背上的**玩家鞍位**（{@code getRiderPosition()}，四份 jar 成员名逐字一致）；拿不到 → null。
     *
     * <p>这是龙自己给玩家算的那个点（{@code getRiderPosition} 里含俯仰补偿、飞行/行走抬高），
     * 我们原样借用——所以她的位置与玩家骑龙时**逐字相同**（玩家那条路也是这个点 +
     * {@code getBbHeight()} 的竖直补偿，见 {@code DragonBaseEntity.positionRider} 的鞍位分支）。
     */
    public static Vec3 riderSeat(Entity dragon) {
        try {
            initIaf();
            if (!iafOk || mGetRiderPosition == null) {
                return null;
            }
            Object v = mGetRiderPosition.invoke(dragon);
            return v instanceof Vec3 vec ? vec : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /**
     * <h2>为什么需要它（实机日志实证）</h2>
     * 「会在背上反复横跳，**甚至直接陷到地里面窒息**」。日志里那一串
     * {@code [maidhurt] … 类型=inWall 位置=(…,-32,…)} 就是它：龙在**密闭空间**里（洞里 / 天花板
     * 很低的大厅里）时，{@code getRiderPosition()} 算出来的那个点落在方块里，而女仆
     * **没有把方块挤开的体格**（原版只有玩家/大体积生物会被"推出去"）——她就每 tick 吃
     * {@code in_wall} 窒息伤害（每秒 1 点）。降级方案里她不再是乘客、不受那条猎物分支管， 但**落点仍然必须过这一道**，否则还是会被摆进墙里。 <p>修法：把候选 Y 抬到**第一格"她放得下"的位置**：从候选点起逐格向上探（最多 {@link #SEAT_LIFT_MAX} 格），第一格"该格+上一格都没有碰撞方块/流体"就用它。 一格都不合格就用原候选（**绝不因此不落座**——宁可抬不上去也不能"卡在原点"）。 @return 落座用的 Y（拿不到世界 / 异常 → 原候选，调用方照常落座）
     */
    public static double freeSeatY(Entity passenger, double x, double y, double z) {
        try {
            if (passenger == null) {
                return y;
            }
            net.minecraft.world.level.Level level = passenger.level();
            if (level == null) {
                return y;
            }
            float h = Math.max(0.9f, passenger.getBbHeight());
            for (int dy = 0; dy <= SEAT_LIFT_MAX; dy++) {
                double cy = y + dy;
                if (freeCell(level, x, cy, z) && freeCell(level, x, cy + Math.min(h, 1.0), z)) {
                    return cy;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return y;
    }

    /** 鞍位最多往上抬这么多格去找空气（再高就不是"鞍位"了）。 */
    private static final int SEAT_LIFT_MAX = 6;

    /**
     * 这一格（脚位 / 头位）"她放得下"吗——判据与项目里其余落点判定**同源**
     * （{@code MaidChunkLoadManager.standableCell}）：该格的**碰撞形状为空**即算放得下
     * （草丛/火把/雪这类无碰撞方块不挡人），不额外要求"必须是最纯的空气"。
     */
    private static boolean freeCell(net.minecraft.world.level.Level level, double x, double y, double z) {
        try {
            net.minecraft.core.BlockPos p = net.minecraft.core.BlockPos.containing(x, y, z);
            return level.getBlockState(p).getCollisionShape(level, p,
                    net.minecraft.world.phys.shapes.CollisionContext.empty()).isEmpty();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 把她摆到龙的"玩家鞍位"上【降级方案的内核】，**并锁定她的渲染插值**。
     * <p>位置与玩家骑龙时逐字相同：{@code getRiderPosition()} + {@code getBbHeight()}，再过
     * {@link #freeSeatY}。她**不是乘客**（{@code startRiding} 那一步已取消），所以位置不由
     * 原版 {@code positionRider} 那条链条管——由我们每 tick 写一次。
     * <h2>【早期内部七百二十九·点3】为什么"每拍 setPos"仍然会漂——原版渲染插值走的是另一个字段</h2>
     * <p>反编译实证（javap {@code ClientLevel.tickEntities} / {@code EntityRenderer.render}）： 实体的**渲染位置不是 {@code getX()}**，而是 {@code getPosition(partialTick)} = {@code Mth.lerp(partialTick, xo, getX())}——其中 {@code xo/yo/zo} 是"上一拍的位置"， 在**每只实体自己 tick 的开头**由 {@code setOldPosAndRot()} 从"当时的当前位置"拍下来 （bytecode：{@code getX → putfield xo}）。 <p>于是两条曲线不同源： <ul> <li><b>龙</b>：{@code xo}=龙上一拍位置，{@code getX}=龙这一拍位置 → 龙模型平滑滑动。</li> <li><b>她</b>：{@code xo} 是"上一拍 <b>{@code setOldPosAndRot} 那一刻</b>她在哪"—— 服务端上这恰好等于上一拍的鞍位（没问题），可<b>客户端</b>上她在那一拍之前刚被 {@code lerpTo} 的位置包**限流平滑**（原版位置包每 2 tick 才发一次，客户端再 lerp 三拍），所以 {@code xo} 拿到的是"平滑到一半"的位置，而 {@code getX} 又被我们 硬写成这一拍的鞍位 → <b>两个端点一个来自插值中间态、一个来自最终态</b>， 她的曲线于是每拍都在"往回缩一下"，观感就是**相对龙体持续漂移**。</li> </ul> <p>修法（就是）：**她的两个插值端点直接由龙的这两个端点 推出来**——鞍位相对龙体的偏移量（{@code 鞍位 - 龙位置}）在一拍之内几乎不变，所以 <pre> 她的这一拍端点 = 龙的这一拍位置 + 偏移 她的上一拍端点 = 龙的上一拍位置 + 偏移 </pre> 两条曲线的**两端点逐拍同源**，插值中间态自然重合成同一条线，漂移消失。这个算法是 **无状态的**（偏移当场算、不缓存任何"上一拍"），因此它与本方法在一拍里被调几次无关—— 她自己的 tick 之后调一次、龙 tick 之后又调一次（谁后 tick 谁说了算，见 {@code RideBindManager.onEntityTickPost}），两次结果完全一样，不会"越推越远"。 <p>同时把她的**朝向**也镜像成龙这一拍的朝向（含 {@code yRotO}/{@code yBodyRot}）： 龙转身时她的模型跟着转，且转的插值曲线与龙同源（旧版压根不设她的朝向，龙一转 她就是"坐在原地不动"，看起来又像错位）。 @return true = 摆好了
     */
    public static boolean seatOnDragon(Entity dragon, Entity maid) {
        try {
            if (dragon == null || maid == null) {
                return false;
            }
            Vec3 seat = riderSeat(dragon);
            if (seat == null) {
                return false;
            }
            double bb = maid.getBbHeight();
            double y = freeSeatY(maid, seat.x, seat.y + bb, seat.z);
            Vec3 now = new Vec3(seat.x, y, seat.z);
            // 【只在客户端写插值字段】{@code xo/yo/zo} 唯一的消费者是**渲染**
            // （{@code getPosition(partialTick)} → 客户端渲染线程），服务端写它没有任何收益；
            // 而 {@code xOld/yOld/zOld} 还兼作服务端碰撞扫掠的"上一拍位置"，在服务端乱写反而
            // 有风险。所以这一档严格限定在客户端那一侧（{@link RideBindManager} 的客户端分支调到这里）。
            if (maid.level() != null && maid.level().isClientSide()) {
                Vec3 origin = dragon.position();
                // 鞍位相对龙体的偏移（含俯仰/飞行补偿与"抬出方块"的 y 修正）
                double offX = now.x - origin.x;
                double offY = now.y - origin.y;
                double offZ = now.z - origin.z;
                // 龙的"上一拍端点"（原版每只实体 tick 开头由 setOldPosAndRot 拍下，客户端亦然）
                maid.xo = dragon.xo + offX;
                maid.yo = dragon.yo + offY;
                maid.zo = dragon.zo + offZ;
                maid.xOld = maid.xo;
                maid.yOld = maid.yo;
                maid.zOld = maid.zo;
            }
            maid.setPos(now.x, now.y, now.z);
            maid.setDeltaMovement(Vec3.ZERO);
            // 朝向镜像（含"上一拍朝向"，让她的转身插值与龙同源）。朝向字段两侧都写：
            // 服务端写是为了下一次同步包里带的朝向就是龙这一拍朝向（客户端 lerpTo 也读它）。
            float dyaw = dragon.getYRot();
            float dyawO = dragon.yRotO;
            maid.yRotO = dyawO;
            maid.setYRot(dyaw);
            // yBodyRot/yBodyRotO 声明在 LivingEntity 上（javap 实证）——必须转成 LivingEntity
            // 才访问得到；她本来就是 女仆基类（LivingEntity 的子类），这个 instanceof 恒真。
            if (maid instanceof LivingEntity le) {
                le.yBodyRotO = dyawO;
                le.yBodyRot = dyaw;
            }
            maid.setYHeadRot(dyaw);
            // 【早期内部七百五十九·点3】俯仰也镜像——这是"真骑手"有、我们原来漏掉的一半。
            // 依据（javap 实证）：龙类外模给**控制乘客**摆位时，除偏航外连 xRot 一起同步
            // （1.21.1 {@code DragonBaseEntity.positionRider} 里 {@code setXRot(passenger.getXRot())}；
            // 1.20.1 {@code EntityDragonBase.m_19956_} 同款），也就是说"骑在龙上的那个人"的
            // **俯仰是跟着龙走的**。我们只镜像了 yaw / yBodyRot / yHeadRot，于是龙一俯冲、
            // 一抬头，她**直挺挺地杵着**——位置对、姿态却是脱开的，"人在龙背上飘"的观感有
            // 很大一部分来自这里（
            // xRotO（上一拍）一起写，是为了让她的**抬头插值**也与龙同源，与上面 yaw 的处理逐字同口径。
            maid.xRotO = dragon.xRotO;
            maid.setXRot(dragon.getXRot());
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 置/撤"无重力"（她不是乘客，原版没有东西托着她——绑上时必须无重力）。 */
    public static void setGravity(Entity e, boolean gravity) {
        try {
            if (e != null) {
                e.setNoGravity(!gravity); // setNoGravity(!gravity)
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * <p>她是**普通实体**（不是乘客），大脑/寻路仍然活跃——每拍都可能往外走/被别的东西推开，
     * 于是鞍位上"时不时抖一下、位置错"。723 只每 2 tick {@code setPos} 一次纠正，跟不上。
     * 724 起每 tick 摆位 + 这一档停导航（{@code getNavigation().stop()}）+ 清速度 +
     * 清 {@code WALK_TARGET}，她就老老实实待在鞍位上，位置与玩家骑龙时一致。
     * <p>【早期内部七百二十五·点1 补一条】顺手**每拍复述坐姿**：女仆框架 的坐姿标志会被别的任务/
     * 日程清掉（她不是真乘客时尤其容易），一旦掉了就变回站姿模型、看起来又"跟龙分离"。 这里由 {@link #setSitting} 每拍压一次，与摆位同频。
     */
    public static void freezeOnSeat(Entity maid) {
        try {
            if (maid == null) {
                return;
            }
            if (maid instanceof EntityMaid em) {
                setSitting(em, true);
            }
            if (maid instanceof net.minecraft.world.entity.Mob mob) {
                try {
                    mob.getNavigation().stop();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            maid.setDeltaMovement(Vec3.ZERO);
            if (maid instanceof net.minecraft.world.entity.LivingEntity le) {
                le.getBrain().eraseMemory(net.minecraft.world.entity.ai.memory.MemoryModuleType.WALK_TARGET);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /* ==================== 坐姿（早期内部七百二十五：骑乘时她应当是坐姿） ==================== */

    /**
     * <h2>
     * ①「女仆骑乘的时候应该是坐姿。」
     * ②「现在女仆跟龙之间还是有较大的分离关系。看着很不自然。为什么玩家坐在龙上面就不会出现
     * 这种情况呢？」
     * <h2>为什么她一直站着（反编译实证）</h2>
     * 女仆框架 的**可见坐姿**只有一个来源——实体自己的坐姿标志 {@code 女仆基类.isMaidInSittingPose()}（= {@code TamableAnimal.isInSittingPose()}， 读 {@code DATA_FLAGS_ID} 第 0 位）。两条渲染路径都问它： <ul> <li>Gecko 模型：{@code 女仆框架Binding} 把 molang 变量 {@code tlm.is_sitting} 绑到 {@code ((女仆基类)ctx.entity()).isMaidInSittingPose()}（反编译实证）。</li> <li>Bedrock(JS) 模型：{@code 女仆基类Wrapper.isSitting()} 返回同一个 {@code isMaidInSittingPose()}（反编译实证）。</li> </ul> 而**骑乘**这条路上她**从来不是坐姿**：原版只有 {@code AbstractHorse} 那一系 （马/骆驼/驴）在玩家骑上去时置坐姿；载具外模的载具与龙类外模的龙**都不是** {@code TamableAnimal} 的坐骑语义，压根没人替她置这个位。所以她骑在车上/龙上时 一直用**站立模型**——玩家看到的"站着骑"与"跟龙分离"（她站在鞍位上方一整格 = 身高） 都是这一个原因：站姿模型 + 按身高抬起的落点，看起来就是"悬空站着、没贴着鞍"。 <h2>这一档做什么</h2> 绑上（载具/龙/原版兽皆可）→ {@code setInSittingPose(true)}；解绑 → 还原成绑前的值 （原版"坐下"指令、玩家手动让她坐下等，一个字节不丢）。判据全走 女仆框架 自己的公开方法 {@code isMaidInSittingPose()/setInSittingPose(boolean)}——女仆框架 改名会编译期报错， 不会静默失效。 <p><b>为什么这条同时治了"跟龙分离"（ {@code positionRider} 摆的是「{@code getRiderPosition()} + {@code 乘客身高}」——**玩家** 坐在那个点上用的是**坐姿模型**，所以贴鞍；而女仆旧版用**站姿模型**落同一个点， 看起来就是"站在鞍位上方一整格、跟龙有段空档"。摆位公式与玩家逐字相同、只把模型换成 坐姿，观感即与玩家一致——所以本档**只动坐姿标志，不动落点公式**。
     */
    public static void setSitting(EntityMaid maid, boolean sitting) {
        try {
            if (maid == null) {
                return;
            }
            maid.setInSittingPose(sitting);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 她此刻是不是坐姿（= 女仆框架 渲染坐姿模型的那个标志）；拿不到 → false。 */
    public static boolean isSitting(EntityMaid maid) {
        try {
            return maid != null && maid.isMaidInSittingPose();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 龙当前的行动档（{@code getCommand()}：0=站 1=坐 2=跟随）；拿不到 → -1。 */
    public static int dragonCommand(Entity dragon) {
        try {
            if (mGetCommand != null && isDragon(dragon)) {
                Object v = mGetCommand.invoke(dragon);
                if (v instanceof Integer i) {
                    return i;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return -1;
    }

    /**
     * 把龙置成"跟随主人"（{@code setCommand(2)}）——。
     * 原版语义见 {@code DragonAIEscortGoal.canUse()}：{@code getCommand() == 2} 时它跟着主人走。
     */
    public static void setDragonFollow(Entity dragon) {
        try {
            if (mSetCommand != null && isDragon(dragon)) {
                mSetCommand.invoke(dragon, 2);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 把龙的行动档还原成绑上之前的值（解绑时用；原值 &lt; 0 = 没读到过，不动它）。 */
    public static void restoreDragonCommand(Entity dragon, int prev) {
        try {
            if (mSetCommand != null && isDragon(dragon) && prev >= 0) {
                mSetCommand.invoke(dragon, prev);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /* ==================== 多部件实体的"本体"解析（早期内部七百二十·点2） ==================== */

    /**
     * 【早期内部七百二十·点2】把龙类外模龙的**部位实体**还原成**龙本体**（翅膀/尾巴/头各是一个实体，
     * 准星常打中它们，而它们会把右击转发给本体）。完整口径见 1.20.1 树同名方法。
     */
    public static Entity resolveMount(Entity target) {
        try {
            if (target == null || !isMultipartPart(target)) {
                return target;
            }
            initPart();
            if (mPartGetParent == null) {
                return target;
            }
            Object p = mPartGetParent.invoke(target);
            return p instanceof Entity parent ? parent : target;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return target;
        }
    }

    /** 它是不是"多部件实体的一块部位"（龙类外模的龙部件）。判据走父类链上的类名。 */
    public static boolean isMultipartPart(Entity e) {
        try {
            if (e == null) {
                return false;
            }
            for (Class<?> c = e.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                String n = c.getName();
                if (n.endsWith("EntityMultipartPart") || n.endsWith("MultipartPartEntity")) {
                    return true;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    private static boolean partInited;
    private static Method mPartGetParent;   // MultipartPartEntity.getParent() / EntityMultipartPart.getParent()

    private static synchronized void initPart() {
        if (partInited) {
            return;
        }
        partInited = true;
        // TD-15：先在场地判断（龙类外模，普通版/社区版 modid 同为 iceandfire）。
        if (!net.neoforged.fml.ModList.get().isLoaded(MOD_IAF)) {
            return;
        }
        String[] candidates = {
                "com.iafenvoy.iceandfire.entity.MultipartPartEntity",        // 社区版 1.21.1
                "com.iafenvoy.iceandfire.entity.EntityMultipartPart",        // 社区版 1.20.1
                "com.github.alexthe666.iceandfire.entity.EntityMultipartPart", // 普通版
        };
        for (String cn : candidates) {
            try {
                mPartGetParent = Class.forName(cn).getMethod("getParent");
                return;
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                // 换下一个类名
            }
        }
        mPartGetParent = null;
    }

    /* ==================== 引擎/载具细分 ==================== */

    /** 载具的引擎类型名（大写，如 AIRCRAFT / HELICOPTER / AIRSHIP / WHEEL / TRACK / SHIP）；拿不到 → ""。 */
    public static String engineType(Entity e) {
        try {
            if (mComputed == null || mGetEngineType == null || !isVehicle(e)) {
                return "";
            }
            Object data = mComputed.invoke(e);
            if (data == null) {
                return "";
            }
            Object et = mGetEngineType.invoke(data);
            if (et instanceof Enum<?> en) {
                return en.name();
            }
            return et == null ? "" : String.valueOf(et);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return "";
        }
    }

    /* ==================== 驱动：把"去某点"翻译成各自的 API ==================== */

    /**
     * 驱动一只模组坐骑朝 {@code target} 走。返回 true = 本类接管了驱动
     * （{@link MaidRideKit#feedNavigation} 据此跳过通用档）。
     * <p>【早期内部七百二十三】新增第四参 {@code maid}：载具外模的**轮椅（WHEELCHAIR）**引擎的
     * 转向只读 {@code getFirstPassenger().getYHeadRot()}（反编译 {@code wheelChairEngine} 实证），
     * 不读左右位——所以驱动层必须拿到"她"才能把目标方位写成她的头朝向。
     * @param mount    坐骑（本类只处理 VEHICLE） @param target   目的地点 @param modifier 速度倍率（载具档用它缩放油门） @param maid     骑在上面的女仆（写头朝向用；可为 null）
     */
    public static boolean drive(Entity mount, Vec3 target, double modifier, Entity maid) {
        try {
            Kind k = kindOf(mount);
            if (k == Kind.VEHICLE) {
                return driveVehicle(mount, target, modifier, maid, false);
            }
            // 【早期内部七百二十三】DRAGON 不再由本类驱动（降级方案：她只是挂在鞍位上）。
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /**
     * "把它当成到达点"的收敛——停车带刹车、以及"没对准就不给油"。
     * <h2>
     * 「女仆骑车对敌人的绕圈堪称灾难。基本上就是往敌人身上一撞就完事了，根本绕不起来。
     * 也发挥不出车辆的速度」
     * <h2>根因（就是"到达点收敛"用错了地方）</h2>
     * {@link #driveVehicle} 里 {@code horiz <= stopBand(mount)} 就 {@code brakeVehicle}，而 {@code stopBand} 含**车速前瞻**（{@code 车体半宽+1 + |Δ|×10}）：车速 1 格/拍时停车带高达 **13 格**，而绕圈用的"胡萝卜"只挂在前方 4~6 格 → **每拍都判"到了"、每拍都真刹车**。 车于是"冲一下、刹一下"，永远起不来速，最后就是玩家看到的"一撞就完事"。 同理那句 {@code |err| < 40} 才给油也会在转弯时把油门掐掉。 <p>绕圈时目标点**本来就不是一个要停下来的点**，所以这一档：不刹车、只要没偏得太离谱就一直 给油（转弯靠转向位与机头兜底，不靠松油门）。停车/跟随那条路一个字节不变。
     */
    public static boolean driveOrbit(Entity mount, Vec3 target, double modifier, Entity maid) {
        try {
            if (kindOf(mount) == Kind.VEHICLE) {
                return driveVehicle(mount, target, modifier, maid, true);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /**
     * <p>为什么不能用固定半径：车的转弯能力是有限的。机头兜底每拍最多转
     * {@link #CAR_HEAD_MAX_STEP} 度，所以"能绕住的半径"下限 = {@code 车速 / 该角速度}：
     * 车速 1 格/拍时至少要 {@code 1 / 0.1745 ≈ 5.7} 格，再留一倍余量就是 ~11 格。半径给小了，
     * 车根本拐不过来 → 直直撞进敌人怀里（正是）；半径给足，它才能
     * **真的把速度跑起来**沿着圆走（"发挥不出车辆的速度"也随之解决）。
     * <p>下限还叠**车体尺寸**：坦克半宽 2 格，绕 5 格等于原地蹭。 @param configRadius 配置里的基础半径（{@code combat.ride.orbitRadius}）
     */
    public static double groundOrbitRadius(Entity mount, double configRadius) {
        double r = Math.max(GROUND_ORBIT_FLOOR, configRadius);
        try {
            double v = horizontalSpeed(mount);
            r = Math.max(r, v * GROUND_ORBIT_SPEED_GAIN);          // 开得越快，圈越大
            r = Math.max(r, mount.getBbWidth() * GROUND_ORBIT_WIDTH_GAIN); // 车越大，圈越大
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return clamp(r, GROUND_ORBIT_FLOOR, GROUND_ORBIT_MAX);
    }

    /** 绕圈半径下限（格）：任何地面载具都不该绕得比这更紧（转弯能力所限）。 */
    private static final double GROUND_ORBIT_FLOOR = 6.0;
    /** 绕圈半径上限（格）：再大就打不着了（武器射程/视野内）。 */
    private static final double GROUND_ORBIT_MAX = 28.0;
    /** 车速 → 半径系数：{@code 1 格/拍} 至少要 {@code 5.7} 格才能绕住，这里取 2 倍余量。 */
    private static final double GROUND_ORBIT_SPEED_GAIN = 11.0;
    /** 车体半宽 → 半径系数：坦克（半宽 2）自动拉到 6 格以上。 */
    private static final double GROUND_ORBIT_WIDTH_GAIN = 3.0;

    /** 停下（{@link MaidRideKit#stopNavigation} 的模组分叉）。 */
    public static void stop(Entity mount) {
        try {
            Kind k = kindOf(mount);
            if (k == Kind.VEHICLE) {
                stopVehicle(mount);
            }
            // 【早期内部七百二十三】DRAGON 无需"收手"：我们从没驱动过它。
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /* ---------- 载具外模：processInput 位掩码 ---------- */

    /**
     * 载具外模的驾驶面**只有一个入口**：{@code processInput(short)} 位掩码
     * （javap 实证 1.20.1 与 1.21.1 方法名/描述符逐字相同）：
     * <pre>
     *   0x001 左   0x002 右   0x004 前   0x008 后
     *   0x010 上   0x020 下   0x080 开火  0x100 冲刺
     * </pre> 各引擎（Wheel/Track/Ship/Helicopter/Aircraft/AirShip，见 {@code 载具引擎工具}）在 {@code travel()} 里读这些标志，驱动方式**逐字照抄玩家**： <pre> wheelEngine  (反编译实证): getFirstPassenger() == null → 全清输入 + power=0 前/后 累加 power（油门），左/右 累积 holdTick → setDeltaRot（转向） 与 airShipEngine 同构；直升机/固定翼同理，只是 前=总距/推力、上=悬停或起落架 </pre> <p><b>两条硬边界（都来自上面这段实证）</b>： <ol> <li>引擎的驾驶闸是 <b>{@code getFirstPassenger()}</b>（座位 0），**不是** {@code getControllingPassenger()}——后者在 载具外模 里压根没被覆写、对谁都返回 null。 所以女仆只要坐进<b>座位 0</b>（{@code startRiding(force)} 的默认落点）就能开， 无需她是 Player。这正是"能通用"的支点。</li> <li>**绝不能自己写 yaw**：引擎每 tick 用 {@code setDeltaRot} 改偏航，我们若同时直接 {@code setYRot} 就是两股力打架（画龙、抖）。所以朝向也走它自己的左右位， 与玩家按键完全同一条路径——本类只决定"按哪些位"。</li> </ol> <p>位语义按引擎不同（实证）：地面/船 前=油门、左右=转向；直升机 前=加总距（爬升）、 后=减总距、左右=偏航、上=悬停开关；固定翼 前=推力、上=起落架（俯仰由它自己按速度算）； 飞艇 上/下=升降（{@code setLiftSpeed}）。所以只有**飞艇**用上下位表达"想更高/更低"， 其余引擎把高度交给它自己的物理（地面载具本来就不该飞）。 <h2>【早期内部七百二十三】轮椅（WHEELCHAIR）：左右位**不被读**，转向只听乘客的头</h2> <pre> 位掩码=6 引擎=WHEELCHAIR 距目标=8格    6 = 0x002|0x004（右转 + 前进） 位掩码=1 引擎=WHEELCHAIR 距目标=15格   1 = 0x001（左转）—— 距目标反而涨了 位掩码=2 引擎=WHEELCHAIR 距目标=23格   2 = 0x002（右转）—— 一路涨到 23 格 </pre> 我们一直在送左右位，但它**原地打转**，因为 {@code 载具引擎工具.wheelChairEngine} 里跟方向有关的只有这一句（反编译实证）： <pre> diffY = clamp(-90, 90, wrapDegrees(passenger0.getYHeadRot() - this.getYRot())); this.setYRot(this.getYRot() + clamp(0.4f * diffY, -5*steeringSpeed, 5*steeringSpeed)); </pre> 也就是说：**它每 tick 把车头拉向"第一位乘客的头朝向"**，而左右位只在 {@code wheelEngine}（普通轮式车）里被读——轮椅这台引擎**根本没有那段**。女仆是 Mob， 头朝向由她自己那套决定；她一坐上车就不再走路（乘客位移被 rideTick 吃掉），头常常 停在原地不动 → 车头永远对着同一个方向 → 走几步就顶住。**骑马不会出现**正是因为它走的是 {@code GroundPathNavigation}（{@link MaidRideKit#feedNavigation} 的渠道一）。 <p>所以这一档**不再指望左右位**，改成两件事一起做：① 把目标方位角写进乘客的 {@code setYHeadRot}；② **同时按有限速率把车头 yaw 拽向目标**——引擎那一项被 {@code 5*steeringSpeed} 卡住（轮椅默认 0.1 → 只有 0.5°/拍 ≈ 10°/秒，太慢就是"走几步 就顶住"），我们按 {@link #HEAD_STEER_MAX_DEG_PER_TICK} 补上。两条同向叠加。 <p>判据：只有引擎名叫 {@code WHEELCHAIR} 走这一档。<b>为什么不含 TOM6</b>：它的转向/油门 整段写在 {@code passenger instanceof Player} 分支里（反编译实证），Mob 乘客压根进不去。 引擎名拿不到（反射失败）→ 照旧左右位，一个字节不变。
     */
    private static boolean driveVehicle(Entity mount, Vec3 target, double modifier, Entity maid,
                                        boolean orbit) {
        if (mProcessInput == null) {
            return false;
        }
        String eng = engineType(mount);
        double dx = target.x - mount.getX();
        double dz = target.z - mount.getZ();
        double dy = target.y - mount.getY();
        double horiz = Math.sqrt(dx * dx + dz * dz);

        float desiredYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float err = wrapDegrees(desiredYaw - mount.getYRot());

        // 【早期内部七百二十五】飞行载具（直升机/固定翼/飞艇）**换一整套**：它们的航向/俯仰在
        // 鼠标通道里，地面那套左右位表达不了。见 driveFlight 的注释。
        if (isFlyingEngine(eng)) {
            return driveFlight(mount, target, modifier, eng, dy, horiz, err, maid);
        }

        // 【早期内部七百二十三】轮椅：引擎只认乘客头朝向，左右位不被读。
        boolean headSteer = "WHEELCHAIR".equals(eng);
        // 【早期内部七百三十七·转向】车/坦克（轮式/履带）另有"直写机头"的兜底档（见 forceCarHeading）。
        boolean carSteer = "WHEEL".equals(eng) || "TRACK".equals(eng);
        if (headSteer) {
            if (maid != null) {
                try {
                    maid.setYHeadRot(desiredYaw); // 引擎唯一读的那个
                    maid.setYRot(desiredYaw);     // 模型/身体跟上，免得扭着走
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            // 车头自己按有限速率朝目标转（补上引擎那一项被 steeringSpeed 卡住的速率）
            // {@link #forceHeadingOnto} / 飞行档）直写机头 yaw 时都成对写它，因为 载具外模 的客户端同步
            // （{@code handleClientSync}）会按 {@code serverYaw} 把车身 yaw 往回 lerp：只写
            // {@code setYRot} 的那一下下一拍就被拽回去，而轮椅引擎又**只认**"乘客头朝向 − 车身 yaw"
            // 这个差值——车身 yaw 被拽回 = 差值归零 = 引擎不再转向，车就走两步顶住、看着就是
            // （1.20.1 实机复现）。补上之后与上面三处逐字同口径；
            // 同时按 {@link #forceCarHeading} 的写法过一遍 {@code wrapDegrees}，免得 yaw 一直无界累加。
            try {
                float step = (float) Math.max(-HEAD_STEER_MAX_DEG_PER_TICK,
                        Math.min(HEAD_STEER_MAX_DEG_PER_TICK, err));
                float yaw = wrapDegrees(mount.getYRot() + step);
                mount.setYRot(yaw);
                if (mSetServerYaw != null) {
                    try {
                        mSetServerYaw.invoke(mount, yaw);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
        }

        short bits = 0;
        boolean turning = Math.abs(err) > 8.0f;
        if (turning && !headSteer) {
            // 与玩家按键同一条路径：左右位 → 引擎自己累积 holdTick → setDeltaRot
            bits |= (err > 0) ? 0x002 : 0x001;
        }
        // 前进：够远就踩油门。头朝向档**不等转向**（引擎每拍都在把车头拉过来，
        // 站着不冲就是玩家看到的"走几步就停"）。
        // 【早期内部七百三十九·点3】绕圈档**永远给油**（只有偏得太离谱、快掉头时才收）：
        // 目标点是"前方的胡萝卜"不是"要停下的点"，松油就等于绕不起来。
        boolean gasGate = orbit ? Math.abs(err) < 100.0f
                                : (headSteer || !turning || Math.abs(err) < 40.0f);
        if ((orbit || horiz > stopBand(mount)) && gasGate) {
            bits |= 0x004;
        }
        // 升降：只有飞艇有真正的竖直轴；其余引擎的高度归它自己的物理
        if ("AIRSHIP".equals(eng)) {
            if (dy > 1.0) {
                bits |= 0x010;
            } else if (dy < -1.0) {
                bits |= 0x020;
            }
        }
        // 倍率 > 1 → 冲刺位（各引擎里 sprint 抬高速度上限）
        if (modifier > 1.05) {
            bits |= 0x100;
        }
        try {
            mProcessInput.invoke(mount, bits);
            // 【早期内部七百三十七·转向】地面机头兜底：引擎自己那条链（holdTick→deltaRot→rudderRot）
            // 慢速转不动、快速追不上（见 forceCarHeading 注释）。**在 processInput 之后**写，
            // 让引擎这一拍自己的 yaw 积分先落地，我们只纠残余；只写 yaw、不碰 deltaRot，
            // 输入位照旧发（两股力同向叠加，不打架）。判据与诊断一致：只接**轮式/履带**这两台
            // 引擎（引擎名拿不到/别的引擎一字不变）——轮椅有自己的头朝向档、飞艇有独立升降轴、
            // TOM6 的转向整段写在"乘客是玩家"分支里，都不该被这条兜底影响。
            if (carSteer) {
                forceCarHeading(mount, err);
            }
            // 【早期内部七百二十四】进了停车带就**真刹车**（旧版只清前进位，车靠摩擦慢慢滑）。
            // 【早期内部七百三十九·点3】绕圈档**不刹车**：目标点是前方的胡萝卜，停车带（含车速前瞻
            // 可达十几格）每拍都会命中它 → 每拍刹车 = 车永远起不来速、撞上去就完事。
            if (!orbit && horiz <= stopBand(mount)) {
                brakeVehicle(mount);
            }
            // 【早期内部七百四十一·点3】地面载具同样支持"炮随车体"那档的机头瞄准（最后写的赢）。
            // 判据天然最窄：只有 aimBallistic 登记了请求（这车有炮、有敌人、且没走炮塔/武器站）
            // 才会生效；其余一切情况 NOSE_AIM 里没有这一辆 → 本句是空操作。
            applyNoseAim(mount);
            logDrive(mount, (orbit ? "绕圈档 " : "") + "位掩码=" + bits + " 引擎=" + (eng.isEmpty() ? "?" : eng)
                    + (headSteer ? " 头朝向=" + Math.round(desiredYaw) : "")
                    + " 距目标=" + (long) horiz + "格");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return true;
    }

    /**
     * 【早期内部七百二十四】停车带（格）：载具在离目标多远就松油门并开始刹车。
     *
     * <p>
     * 旧版全世界共用 {@code STOP_SLACK = 1.5} 格——对半宽 2 格上下的坦克等于"顶到人身上才停"。
     * 这里按**车体半宽**放大：{@link #stopSlackFor} + 车速前瞻（{@code |Δ|×10}），
     * 越快的车越早松油/刹住，大车也再不会被主人塞进车头。
     */
    private static double stopBand(Entity mount) {
        double base = stopSlackFor(mount);
        try {
            return base + mount.getDeltaMovement().length() * 10.0;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return base;
        }
    }

    /**
     * 【早期内部七百二十四】跟随停下的基线距离（格）＝{@code max(1.5, 车体半宽 + 1)}。
     * 小载具（轮椅/摩托，半宽 &lt; 0.5）仍是 1.5 格；坦克（半宽 ≈ 2）自动拉到 ~3 格。
     * 给 {@code RideBindManager.drive} 的"够近就站住"判据共用，两处口径一致。
     */
    public static double stopSlackFor(Entity mount) {
        try {
            if (mount != null) {
                return Math.max(1.5, (double) mount.getBbWidth() + 1.0);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return 1.5;
    }

    /**
     * <p>为什么"清输入"不算刹车（反编译 {@code 载具引擎工具} 实证）：引擎里没有前进/后退
     * 位时只做 {@code setPower(power * 0.96)}，而地面每拍的摩擦系数只有 {@code 0.54~0.79}
     * （{@code wheelEngine:250-257}、{@code wheelChairEngine:996-999}）——power 从 1 衰减到
     * 0.1 要 ~55 拍，deltaMovement 也一路拖着走。这正是。
     * 把 {@code power/deltaRot/targetSpeed} 直接写零 + 每拍乘 0.45 阻尼，车就当场停住。
     * <p>阻尼安全：载具外模 的 {@code setDeltaMovement} 覆写体只在**加速**（{@code |新| > |旧|} 且 加速度 &gt; 8）时限幅，减速是直通的（反编译 {@code 载具实体:5474-5487}）。
     */
    static void brakeVehicle(Entity mount) {
        if (mount == null) {
            return;
        }
        try {
            if (mSetPower != null) {
                mSetPower.invoke(mount, 0.0f);
            }
            if (mSetDeltaRot != null) {
                mSetDeltaRot.invoke(mount, 0.0f);
            }
            if (mSetTargetSpeed != null) {
                mSetTargetSpeed.invoke(mount, 0.0d);
            }
            mount.setDeltaMovement(mount.getDeltaMovement().scale(0.45));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    private static void stopVehicle(Entity mount) {
        try {
            // 【早期内部七百二十五】飞行载具（直升机/固定翼/飞艇/汤姆6）**没有"刹车"**：空中把 power
            // 归零就是掉高度（引擎里直升机 power 靠总距维持升力，反编译实证）。所以飞行档只清输入位、
            // **不**调 brakeVehicle，并把鼠标通道也松手（偏航/俯仰回中，让它自己稳住姿态）。
            String eng = engineType(mount);
            if (isFlyingEngine(eng)) {
                if (mProcessInput != null) {
                    mProcessInput.invoke(mount, (short) 0);
                }
                mSetMouseX(mount, 0.0f);
                mSetMouseY(mount, 0.0f);
                // 【早期内部七百八十三】固定翼收手时把"降落落点缓存"清掉：收手后机头由引擎自动整平
                // （mouseY=0 会打开它），下次接手重新选址、姿态从头来。
                if (isAircraftEngine(eng)) {
                    resetAircraftLanding(mount);
                }
                // 【早期内部七百四十三·点2】固定翼收手时必须**关掉 loiter**，否则她会一直在原地绕圈
                // （loiter 是引擎自己跑的，与我们给不给目标点无关）。
                if (isAircraftEngine(eng) && mSetLoiterActive != null) {
                    try {
                        mSetLoiterActive.invoke(mount, false);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                }
                // 【早期内部七百四十三·点3】飞艇收手：liftSpeed 归零（引擎会自己把它按重力收敛回浮高）。
                if (isAirshipEngine(eng) && mSetLiftSpeed != null) {
                    try {
                        mSetLiftSpeed.invoke(mount, 0.0f);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                }
                if (mSetHoverMode != null && !isAirshipEngine(eng) && !isTomEngine(eng)) {
                    try {
                        mSetHoverMode.invoke(mount, true); // 站着不动 → 悬停（飞艇/汤姆6 没这个开关）
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                }
                // 【早期内部七百四十五·点2】收手时也要抹掉残余**水平**速度（竖直分量保留，空中不能失去升力）：
                // 旧版只清输入，飞艇/固定翼松油后按 0.9~0.96 衰减、还会滑出去很远（"漂移严重"）。
                killHorizontal(mount, FLIGHT_STOP_RETAIN);
                return;
            }
            if (mProcessInput != null) {
                mProcessInput.invoke(mount, (short) 0);
            }
            // 【早期内部七百二十四】地面停车 = 真刹车（旧版只清输入，车会继续滑）。
            brakeVehicle(mount);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /* ---------- 早期内部七百二十五：飞行载具（直升机/固定翼/飞艇）的驾驶 ---------- */

    /**
     * 这个引擎是不是走 {@link #driveFlight} 那一档的"飞行载具"。
     *
     * <p>含四种：{@code HELICOPTER}（鼠标通道 + 总距 PD）、{@code AIRCRAFT}（无竖直轴，靠引擎自带
     * loiter 停住盘旋）、{@code AIRSHIP}（竖直轴 = {@code setLiftSpeed} PD）、
     * {@code TOM6}（控制整段写在"乘客是 Player"里，必须直写 power + 姿态）。
     * 四种的竖直轴各不相同，所以 {@code driveFlight} 里是四条并列分支，不是一条。
     */
    private static boolean isFlyingEngine(String eng) {
        // 【早期内部七百四十三·点3/点4】AIRSHIP（飞艇：极恶乐魂/基洛夫/空中绵羊）与 TOM6（汤姆6）
        // 一并进本档，各走自己的专属分支：
        //   · AIRSHIP 的竖直轴是 {@code setLiftSpeed}（反编译实证：位掩码上下位只是它的积分器，
        //     且每拍 *0.8 衰减），用位掩码"冲一下掉一下"——必须直接写 liftSpeed 做 PD。
        //   · TOM6 的油门/姿态**整段**写在"乘客是 Player"分支里（反编译 {@code tomEngine:953}），
        //     位掩码与鼠标通道对 Mob 乘客**一个都不生效**，只能直写 power/XRot/YRot。
        return "HELICOPTER".equals(eng) || "AIRCRAFT".equals(eng)
                || "AIRSHIP".equals(eng) || "TOM6".equals(eng);
    }

    /**
     * 【早期内部七百四十三·点3】这只是不是"飞艇"（{@code AIRSHIP}：极恶乐魂 / 基洛夫 / 空中绵羊）。
     *
     * <p>它的竖直轴**只**写在 {@code setLiftSpeed} 上（反编译 {@code airShipEngine} 实证：
     * 有乘客时上下位改的是 liftSpeed，且它每拍 {@code *0.8} 衰减、再被竖直速度反调，
     * 最后 {@code deltaMovement += maxUpSpeedRate*0.06*liftSpeed}）。所以想稳高度必须直接写它。
     */
    private static boolean isAirshipEngine(String eng) {
        return "AIRSHIP".equals(eng);
    }

    /** 这只是不是"固定翼"（{@code AIRCRAFT}：AC-130H / A-10 / J-16 / Ju-87）。 */
    private static boolean isAircraftEngine(String eng) {
        return "AIRCRAFT".equals(eng);
    }

    /**
     * 【早期内部九百一十九】"按固定翼那套接管"的引擎：{@code AIRCRAFT} + {@code TOM6}。
     * <p>汤姆6 的气动与固定翼同源——推力在 {@code viewVector}、升力在 {@code upVec}、没有竖直
     * 输入轴、转弯靠姿态，所以那条"跑道 + 下滑道 + 复飞"的降落链路与固定翼的巡航口径都适用。
     * 差别只在**控制通道**：它的输入位与鼠标通道对 Mob 乘客整段不生效，只能直写 power 与姿态，
     * 所以降落链路里用 {@link #isTomEngine} 分出那几个直写点。
     */
    private static boolean isFixedWingEngine(String eng) {
        return isAircraftEngine(eng) || isTomEngine(eng);
    }

    /**
     * 【早期内部七百七十九·点2】这只是不是固定翼（对外公开的口径，给 {@code RideBindManager} 用）。
     *
     * <p>固定翼有两处与直升机/飞艇**必须分开**：① 接敌时的胡萝卜是"敌正上方"而不是"绕圈的圈上点"；
     * ② 它气动上转不过来小圈（最小转弯半径 ≈55~65 格，推导见 {@code driveFlight} 里
     * "固定翼巡航"那段注释），所以"主人离太远就收手"那道闸对它要放宽。
     */
    public static boolean isAircraft(Entity e) {
        return isFixedWingEngine(engineType(e));
    }

    /**
     * 侧射炮艇（AC-130H 这类）：武器全部朝侧面、没有前射炮。
     * 判据只认实体 id（{@code ac_130/gunship}）——按座位朝向判会误伤 Ju-87：它的
     * {@code Orientation=180} 是尾部自卫机枪，主机炮仍是前射。
     */
    public static boolean isGunship(Entity e) {
        try {
            if (!isAircraft(e)) {
                return false;
            }
            String p = entityPath(e);
            return p.contains("ac_130") || p.contains("gunship");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** A-10：maid-frontline 把它的索敌/保留半径单独放宽到 900 格。 */
    public static boolean isA10(Entity e) {
        return entityPath(e).contains("a_10");
    }

    /** 载具实体注册名（小写、去命名空间）；拿不到 → 空串。 */
    static String entityPath(Entity e) {
        try {
            if (e == null) {
                return "";
            }
            return net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                    .getKey(e.getType()).getPath().toLowerCase(java.util.Locale.ROOT);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return "";
        }
    }

    /**
     * <p>{@code RideBindManager} 有一条"主人超出接敌半径就放弃敌人、转去追主人"的闸，旧值复用
     * 索敌器的**发现半径** 50 格。那对直升机/扫帚合适，对固定翼**必然误伤**：它一次通场
     * （冲过去 + 拐大弯掉头）就要飞出 100~200 格，于是每一趟都在半路被判"主人不在场"、
     * 敌人被丢掉 —— 玩家看到的"飞机不支援战斗"有一半是这条闸造成的。
     * 这里给它一个与航程相称的上限：{@code 450} 格（≈ ingress 220 格 + egress 140 格 + 余量），
     * 直升机/扫帚/飞艇一个字节不变。
     */
    public static final double AIRCRAFT_ENGAGE_LEASH = 450.0;

    /**
     * 【R1078】非固定翼飞行载具（直升机 / 飞艇 / 扫帚）的接敌/跟随闸（格）：主人离她不超过
     * 这个距离就继续接敌。旧版复用 {@link FlightTargeting#RANGE}（50）——玩家实测"稍微飞远
     * 一点直升机就把敌人丢了、转去追主人"。100 格仍是"同一片战场"，但不会再因为护卫距离
     * 比索敌距离还紧而中途脱战。固定翼仍用 {@link #AIRCRAFT_ENGAGE_LEASH}。
     */
    public static final double FLY_ENGAGE_LEASH = 100.0;

    /** 这只是不是汤姆6（{@code TOM6} 专属引擎——它的油门/姿态整段写在"乘客是玩家"分支里）。 */
    private static boolean isTomEngine(String eng) {
        return "TOM6".equals(eng);
    }

    /**
     * 【早期内部七百四十三·点2/点3/点4】这只是不是"飞艇 / 固定翼"——{@link #isFlyingVehicle}
     * 的**扩集**：本批把 AIRSHIP（极恶乐魂）与 TOM6（汤姆6）一并并进空战那一档，
     * 它们从此也走"接敌升到敌上 / 跟随比主人高"的高度分档（
     *
     */
    private static boolean isAircraftLike(String eng) {
        return isHeliEngine(eng) || isAircraftEngine(eng) || isAirshipEngine(eng) || isTomEngine(eng);
    }

    /** 这只是不是直升机（{@code HELICOPTER}）。 */
    private static boolean isHeliEngine(String eng) {
        return "HELICOPTER".equals(eng);
    }

    /**
     * （{@link MaidAirCombat}）据此决定要不要接管"去哪"。判据与 {@link #isFlyingEngine} 同源。
     * <p>【七百四十三·扩集】原来**只含直升机与固定翼**，本批把**飞艇（极恶乐魂/基洛夫）与
     * 汤姆6**一并并进来——
     * "接敌升到敌上 / 跟随比主人高"的高度分档（各自的竖直轴不同，见 {@code driveFlight} 里
     * 分引擎的三条高度通路）。
     */
    public static boolean isFlyingVehicle(Entity e) {
        try {
            return isVehicle(e) && isAircraftLike(engineType(e));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * <h2>
     * 「女仆驾驶直升机的时候堪称灾难，完全不会左右移动和直上直下。」
     * <h2>根因（反编译 {@code 载具引擎工具.helicopterEngine} 实证）</h2> 直升机的**航向/俯仰/滚转**三项全都写在**鼠标通道**上，位掩码里根本没有对应位： <pre> setXRot(xRot + (onGround ? 0 : 1.5) * pitchSpeed * getMouseMoveSpeedY() * propeller)   // 俯仰 setYRot(yRot + yawSpeed * clamp(… * getMouseMoveSpeedX() * propeller, -10, 10))        // 偏航 setZRot(roll - rollSpeed * (deltaRot + (onGround ? 0 : 0.25) * getMouseMoveSpeedX()…)) // 滚转 </pre> 左右位（0x001/0x002）在直升机里**只**影响 {@code deltaRot}（滚转），**不改偏航**—— 所以旧版"送左右位"= 机头不转 = 原地打转/不动。升降同理：引擎没有竖直轴，高度全靠 <b>总距</b>（前位 0x004 加、后位/下位减，反编译 {@code up && EngineStartOver → power += …}）。 空中直接掉高度、反复"飞出去再被拉回来"。实机日志正是这一串： {@code 位掩码=5 引擎=HELICOPTER 距目标=11格 → 38格 → 42格}，然后每几秒一条 "距离超 48 格，已连人带坐骑传送回主人身边"。 <h2>玩家骑直升机时是怎么飞的</h2> ① 鼠标左右 → X 通道 → 偏航+滚转（转向）；② 鼠标上下 → Y 通道 → 俯仰（负值抬头 = 爬升， 正值低头 = 前飞）；③ 前进键 → 总距上升、后/下键 → 总距下降；④ 上键 → 切悬停。 <b>飞行载具没有"刹车"</b>——松手是缓慢衰减，我们绝不能在空中把总距归零。所以本档： <ul> <li><b>偏航/俯仰走鼠标通道</b>：直接写 X/Y（引擎唯一读的输入），与玩家推鼠标逐字同路径。</li> <li><b>升降走总距</b>：目标在头顶 → 前进位抬总距 + 抬头；在脚下 → 后位压总距 + 低头； 高度差进死区就松手（保持当前总距），<b>绝不调 brakeVehicle</b>。</li> <li><b>平飞</b>：够远就低头前倾＋抬总距，让它朝目标压过去。</li> <li><b>悬停</b>：贴到目标且高度对齐 → 开悬停（引擎自己摆平姿态、衰减速度）。</li> </ul> 固定翼同款（{@code aircraftEngine} 的偏航/俯仰也在鼠标通道；它的前/后位是推力、 高度靠俯仰+速度，所以这里只按高度差给俯仰、按远近给推力，不给竖直位）。 <p>写不出鼠标通道（反射失败）→ 退回地面那套位掩码（一个字节不变）。
     */
    /**
     * （反编译 {@code 载具引擎工具.helicopterEngine:1005-1058} 实证）： <pre> if (getEnergy() &lt;= energyCostRate * |getPower()|) { setPower(getPower() * 0.995f); setForwardInputDown(false); setBackInputDown(false); setEngineStart(false); setEngineStartOver(false);   // 熄火 } </pre> <p><b>为什么需要我们这一道</b>：引擎那条闸是"每拍自己检查"，可我们的飞行驱动 （{@link #driveFlight} 的直升机高度 PD {@code setPower(0.045~0.12)}、固定翼点火 {@code setPower(0.35)} 与 loiter）**每拍直接写 power**——引擎刚把它熄掉，下一拍我们就 又写回去，等于把这条闸整个绕过。玩家看到的就是「哪怕没有电，女仆仍然可以启动直升机」。 <p><b>判据</b>：{@code getEnergy() <= 0} = 电量见底，不驱动。引擎那一条还乘了每辆车的 {@code energyCostRate}（在 {@code EngineInfo} 数据里、实体上拿不到），这里取**最保守的 等价形式**「电量到底才拦」——绝不误伤还有电的车，也绝不会出现"满电被当成没电"。 <p>{@code hasEnergyStorage} 那条（{@code getMaxEnergy() <= 0} = 这车根本没有能量仓） 也照抄：没有能量仓的车（船/马车之类）**永不**被这道闸拦，与引擎的 {@code consumeEnergy} 里那句"hasEnergyStorage 为假就只打日志、照常跑"同口径。 @return true = 没电（不该驱动飞行）；拿不到读数 / 无能量仓 → false（不拦）
     */
    private static boolean outOfFuel(Entity mount) {
        if (mGetEnergy == null || mGetMaxEnergy == null || mount == null) {
            return false; // 反射拿不到 → 不启用这道闸（绝不能因为探测失败就锁死驾驶）
        }
        // 早期内部九百三十八【船与汤姆6 不吃电】：开发者口径——迷你快艇（SHIP）与汤姆6 不需要电就能开
        //   （船引擎 {@code shipEngine} 压根没有能量闸；汤姆6 的推力段无条件）。这两台一律不拦。
        String engFuel = engineType(mount);
        if ("SHIP".equals(engFuel) || isTomEngine(engFuel)) {
            return false;
        }
        try {
            int energy = ((Number) mGetEnergy.invoke(mount)).intValue();
            int max = ((Number) mGetMaxEnergy.invoke(mount)).intValue();
            if (max <= 0) {
                return false; // hasEnergyStorage() == false：这车没有能量仓 → 引擎那套闸本来也不生效
            }
            return energy <= 0; // 电量到底 → 与引擎"没电熄火"同口径
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 【R1124】给「飞过去」前置检查用：这辆飞行载具是不是已经没电（无能量仓的车按"不缺电"算）。 */
    public static boolean flightOutOfFuel(Entity mount) {
        return outOfFuel(mount);
    }

    /** 没电时这一拍的安全动作：清输入位 + 把总距/推力收到底（引擎自己还会按 0.995 继续衰减）。 */
    private static void brakeVehicleSafely(Entity mount) {
        try {
            if (mProcessInput != null) {
                mProcessInput.invoke(mount, (short) 0); // 清输入位
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        try {
            if (mSetPower != null) {
                mSetPower.invoke(mount, 0.0f); // 不写 power 引擎就一直"点火中"，写 0 才是松手
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        try {
            if (mSetMouseSpeedX != null) {
                mSetMouseSpeedX.invoke(mount, 0.0f);
            }
            if (mSetMouseSpeedY != null) {
                mSetMouseSpeedY.invoke(mount, 0.0f);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 电量闸拦下时的留痕（5 秒/车节流），日志搜「载具电量」。 */
    private static void logFuelBlocked(Entity mount, String eng) {
        try {
            long now = System.currentTimeMillis();
            String key = mount.getUUID().toString();
            Long last = FUEL_LOG_AT.get(key);
            if (last != null && now - last < 5000L) {
                return;
            }
            if (FUEL_LOG_AT.size() > 256) {
                FUEL_LOG_AT.clear();
            }
            FUEL_LOG_AT.put(key, now);
            com.maidsmart.tool.PromaidLog.log("载具电量", describeKind(mount) + " 引擎=" + eng
                    + " 电量不足 → 拒绝驱动飞行（与引擎自身那条\u201c没电熄火\u201d闸同口径；"
                    + "日志搜「载具电量」）");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 电量闸留痕节流表（每车 5 秒一条）。 */
    private static final java.util.Map<String, Long> FUEL_LOG_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean driveFlight(Entity mount, Vec3 target, double modifier, String eng,
                                       double dy, double horiz, float err, Entity maid) {
        if (mSetMouseSpeedX == null && mMouseInput == null) {
            return false; // 探测失败 → 交回地面档
        }
        // 【早期内部七百六十·电量闸】没电就别驱动飞行——见 {@link #outOfFuel} 的说明（同一条引擎闸）。
        // 放在最前：写 mouse/power 之前先问，否则我们那一写就把引擎自己那条"没电熄火"救活了。
        //
        // 【早期内部七百八十四·新效果】
        //
        // 模式的安全降落**（选平地 → 怠速 → 受控下沉 → 轻接地 → 停住）；直升机 / 飞艇 / 汤姆6
        // 仍是原来的"清输入位 + 收油门 + 留痕"（一个字节不变）。
        if (outOfFuel(mount)) {
            if (isFixedWingEngine(eng) && aircraftHomeLanding(mount, maid, "电量见底")) {
                return true;   // 降落链路自己会（按 5 秒节流）写「固定翼降落·下降 / 接地段 / 完成」
            }
            brakeVehicleSafely(mount);
            logFuelBlocked(mount, eng);
            return true; // 这一拍由我们接管（拒绝驱动），地面档也不要再来抢
        }
        try {
            boolean heli = "HELICOPTER".equals(eng);
            boolean airCombat = MaidAirCombat.enabled();
            double dead = airCombat ? FLIGHT_HOVER_DEADZONE : FLIGHT_ALT_DEADZONE;
            // 【早期内部七百二十八】只用于日志区分两档（高度本身已由目标点 Y 表达）。
            boolean fighting = airCombat && maid instanceof EntityMaid em && MaidAirCombat.inCombat(em);

            double hspeed = horizontalSpeed(mount);
            // 【R1127】航迹巡逻 / 减速点：巡逻时用**连续限速**代替 0.5 秒急停脉冲。
            // routeScale：减速区内降速（半径/倍率都走面板配置，默认 5 格 / ×0.1；1.0 = 不在减速点里）。
            final boolean patrol = !fighting && isPatrolRoute(maid);
            final double routeScale = patrol ? routeSpeedScale(maid, mount) : 1.0;

            // 【早期内部七百七十五·点4】载具环境避险——照搬"移动电路"里已经做过的那三条
            // （不贴地 / 不撞墙 / 不钻一格）。
            //
            // 做法：目标高度先过一道"避险抬升"——脚下离地太近就抬到净空线；前方 8 格内
            // （机身三层都算）有方块就再抬一截越过它。抬升只加在**期望高度**上，姿态/推力
            // 仍由下面各档自己的控制器写，所以对四种引擎是同一套、零副作用。
            double avoidLift = vehicleAvoidLift(mount, hspeed);
            if (avoidLift > 0.0) {
                dy += avoidLift;
                target = target.add(0.0, avoidLift, 0.0);
                logAvoid(mount, avoidLift);
            }

            // 【早期内部七百三十九·点1】悬停档：**机头锁住不动**（
            //
            // 根因：悬停时跟随目标点就压在她自己脚下（水平误差≈0），算出来的 `err` 是一个**退化方位**
            // （atan2(0,0) 或她的座位与目标点的微小抖动）——每拍都不同，机头就被这个抖动的方位
            // 一直拽着转。悬停本来就该是"停住"，航向自然也该停住。所以这一档**记下进档那一刻的
            // 机头并每拍写回**（连 serverYaw 一起写，否则 handleClientSync 会慢慢拽走），
            // 鼠标 X 通道也归零（它是引擎唯一能让机头自己转的输入）。退出悬停档立刻解冻。
            boolean holdYaw = heli && airCombat && horiz <= FLIGHT_ARRIVE && hspeed < FLIGHT_PARK_SPEED;
            if (holdYaw) {
                float held = hoverYawHold(mount);
                try {
                    mount.setYRot(held);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
                if (mSetServerYaw != null) {
                    try {
                        mSetServerYaw.invoke(mount, held);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                }
            } else {
                releaseHoverYaw(mount); // 不再悬停 → 解冻（下次进档重新采样）
            }

            // ① 偏航：写 X 通道（引擎里那一项被 clamp(…, -10, 10) 卡住，取值与玩家推鼠标同档）。
            // 【早期内部七百三十三】**只有近距/小误差时才走这条**——远距离改走下面的"直写机头"
            // 后门。原因见 forceHeadingOnto 的注释：这条通道的权限还不到玩家的一成。
            float yawCmd = holdYaw ? 0.0f : clamp(err, -FLIGHT_YAW_MAX, FLIGHT_YAW_MAX);
            mSetMouseX(mount, yawCmd);

            short bits = 0;
            float pitchCmd;

            if (heli) {
                // 【先把输入位清干净】本档**不再用位掩码**（俯仰走鼠标通道、总距走 power）。
                // 不清的话上一次残留的"抬总距位"会让引擎在 :638-641 又往 power 上加一笔、
                // 与我们下面的 PD 写值打架。清掉之后引擎走 :657-660 那条"按竖直速度自稳"的
                // 弱控制器（悬停档系数 0.01），正好当我们的慢速外环。
                try {
                    mProcessInput.invoke(mount, (short) 0);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
                // 【早期内部七百三十·点1·根因】直升机的**俯仰输入要乘一个很小的 propeller**：
                //   反编译 helicopterEngine:611 → xRot += 1.5 * pitchSpeed(0.75) * mouseY * propeller，
                //   而 propeller 由 power 决定、悬停时 power≈0.1（:638-641 上限也只有 0.12）→
                //   **即使 mouseY 拉满，每拍也只转 0.1° 出头**。727/729 两版都在这个通道里写 0.6~0.75
                //   的小量，等于没写，机头永远压不下去 → 水平推进（唯一来源是"低头 → 升力分出水平分量"）
                //   恒为零 → 玩家看到的「彻底失去前后左右移动能力，只会上下飞行」。
                //   再换算成**目标前倾角**；内环把"当前俯仰角 vs 目标角"的误差写进鼠标 Y 通道，
                //   量级提到玩家档（±8）。**与扫帚同一套速度包络、同一处口径。**
                double desired = clamp(horiz * FLIGHT_SPEED_PER_BLOCK, 0.0, FLIGHT_HMAX);
                // 【R1127】航迹巡航：连续限速 + 大转角平滑降速（见 FLIGHT_PATROL_HMAX）。
                // 不再用"每 0.5 秒急停"压速度——那种切分就是玩家看到的"飞一点停一下"。
                if (patrol) {
                    desired = Math.min(desired, FLIGHT_PATROL_HMAX);
                    desired *= clamp(1.0 - Math.abs(err) / 140.0, 0.35, 1.0);
                }
                desired *= routeScale;
                // 【早期内部七百三十三·根因】旧版这里有一句 `if (|err| >= 60) desired = 0`（"转向优先，
                // 没对准就不给速度"）。实机日志揭穿了它：`鼠标X=-6 期望=0.00 水平速度=0.00` 反复出现
                // —— 偏航通道权限太小、机头总是转不过来，于是**长期卡在"不给速度"分支里原地打转、
                // 一点不前进**，这正是。
                // 也就不需要靠"停住等转向"。给速度与转向从此解耦。
                // 摆平（顺带把发动机那点残余水平推力卸掉），再由下面的硬刹车抹掉动量。两者配合
                // 才能真正停住；只刹不摆平的话，机头还压着，下一拍水平速度又长回来。
                boolean hardBrake = shouldHardBrake(horiz, hspeed, fighting);
                // 【R1126】往目标/航路点的**巡航段**不做 0.5 秒周期急停：那条脉冲是给
                // 悬停防漂移用的，巡航时每 10 拍抹掉 75% 水平速度，玩家看到的就是
                // 「飞一点就停顿一下」。到位硬刹（≤3 格）与接敌盘旋的脉冲都保留。
                boolean cruise = !fighting && horiz > FLIGHT_ARRIVE;
                if (hardBrake) {
                    desired = 0.0;
                }
                // 外环：速度误差 → 目标俯仰角（度）。机头**下压为正**（引擎里 mouseY>0 → xRot+ → 低头）。
                float targetTilt = clamp((float) ((desired - hspeed) * FLIGHT_TILT_PER_SPEED),
                        -FLIGHT_TILT_MAX, FLIGHT_TILT_MAX);
                // 内环：姿态误差 → 鼠标 Y 通道。写满上限也只 8，与玩家推鼠标同档。
                float pitchCmdNow = clamp((targetTilt - mount.getXRot()) * FLIGHT_TILT_GAIN,
                        -FLIGHT_HELI_PITCH_MAX, FLIGHT_HELI_PITCH_MAX);
                pitchCmd = pitchCmdNow;
                // 【R1128】俯仰直写（与 forceHeadingOnto 同一套后门）。引擎那条鼠标通道的
                // 实际权限是 1.5 × 0.75 × propeller ≈ 0.1°/拍（propeller 只有 0.09~0.12），
                // 打满 8 也只有 0.8°/拍：速度环要从"低头加速"翻到"抬头减速"得两秒多，
                // 收不住就沿航线来回摆。这里按每拍 3° 直接把 xRot 写向目标角；写不到才退回鼠标通道。
                if (forcePitchOnto(mount, targetTilt)) {
                    mSetMouseY(mount, 0.0f); // 直写后不能再让引擎按 mouseY 叠一层
                } else {
                    mSetMouseY(mount, pitchCmdNow);
                }

                // ② 总距：**直接用 power 定高**（PD 控制器），不再按位掩码。
                //
                // 【为什么不能再用位掩码】反编译实证：抬总距那条路是
                //   {@code power += 7e-4 * powerAdd * min(holdPowerTick,10)}（:638-641），
                //   而 power 每次松手都按竖直速度反调（:657-660）。它是一台**很慢的**积分器
                //   （从 0 到悬停所需 power≈0.058 要约 54 拍 ≈ 2.7 秒），逐拍开关只会形成极限环
                //   ——实机日志 {@code 高差=3 → -4 → -1 → 2 → 0 → -4} 永远荡。本版直接把 power
                //   写成"按**当前竖直速度**预测落点算出来的值"，D 项把过冲吃掉。
                double vy = verticalSpeed(mount);
                double lead = dy - vy * FLIGHT_VY_LEAD;      // 预测落点（拍 × 格/拍）
                float powerCmd = -1.0f;                      // <0 = 反射拿不到，没写成功
                if (mSetPower != null) {
                    // 【基准怎么算出来的】反编译三处联立（mi_28：lift=1、gravity=0.06）：
                    //   ① 引擎每拍 {@code deltaMovement.y *= 0.95} 再 {@code += propeller*lift*0.66}（:558/:686）；
                    //   ② baseTick 末尾 {@code deltaMovement.y -= 0.06}（:4068）；
                    //   ③ {@code propeller} 稳态 ≈ {@code power}（:680 lerp）。
                    //   悬停（竖直速度=0）⇒ {@code 0.05·vy = 0.66·power − 0.06} ⇒ **power ≈ 0.091**。
                    // 所以基准取 0.091；按预测落点线性给量，钳制在[0.045, 0.12]——**下限不能低于
                    // 0.04**：引擎里 {@code power < 0.04} 会把发动机关掉（:687-693），那就变成"熄火坠机"。
                    float base = 0.091f;
                    double k = lead > 0.0 ? 0.010 : 0.014;   // 上升慢一点、接住下坠快一点
                    powerCmd = (float) clamp(base + lead * k, 0.045, 0.12);
                    try {
                        mSetPower.invoke(mount, powerCmd);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                        powerCmd = -1.0f;
                    }
                }
                // 悬停档：只在"真的停在目标点上"时开（727 的常开把它焊死了，见 CHANGELOG 729）。
                boolean parked = airCombat && horiz <= FLIGHT_ARRIVE && hspeed < FLIGHT_PARK_SPEED;
                if (mSetHoverMode != null) {
                    try {
                        mSetHoverMode.invoke(mount, parked);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                }
                // 【早期内部七百四十五·抽公共】"急停三件套"（硬刹 + 每 0.5 秒周期脉冲 + 水平速度硬上限）
                // 原本只写在直升机这一档里，现在提成 {@link #flightBrake} 由三种飞行档共用
                // （
                //
                int brake = flightBrake(mount, hardBrake, fighting, cruise, routeScale);
                boolean pulse = (brake & BRAKE_FLAG_PULSE) != 0;
                // 【早期内部七百三十三·直写机头】长距离不飞偏的正解：把机身航向直接写过去，
                // 只留一点点 mouseX 微调（见 forceHeadingOnto 的注释——那条通道权限不足两成，
                // 且与滚转耦合）。拿不到反射就退回纯鼠标通道（yawCmd 已在上面写过）。
                boolean headLock = forceHeadingOnto(mount, err);
                if (headLock) {
                    // 【R1128】直写机头后不再留 mouseX 微调：同一条通道还驱动滚转，
                    // 那点滚转会把升力掰向侧面，正是"飞着飞着侧移、再被拉回来"的来源之一。
                    mSetMouseX(mount, 0.0f);
                }
                // 【早期内部七百三十九·点1】悬停档里**机头锁死**：上面那两处（鼠标通道 + 直写机头）
                // 都会按抖动的 err 改朝向，正好是玩家看到的"原地不停旋转"。这里放在最后、
                // 把它们全部覆盖回进档那一刻的机头（顺序即优先级：最后写的赢）。
                if (holdYaw) {
                    float held = hoverYawHold(mount);
                    try {
                        mount.setYRot(held);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                    if (mSetServerYaw != null) {
                        try {
                            mSetServerYaw.invoke(mount, held);
                        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                        }
                    }
                    mSetMouseX(mount, 0.0f);
                }
                // 【早期内部七百四十三·点1·退掉 741 的机头瞄准】741 在这里调 {@code applyNoseAim}，
                // 把机头按"炮口对准敌人"逐拍掰过去——**对直升机是致命伤**：反编译
                // {@code helicopterEngine:536} 实证它的水平推力**全部**来自
                // {@code viewVector}（机头前倾分量），机头一被掰向敌人，飞行档刚算好的俯仰就被
                // 覆盖，高度环与水平环互相打架 → "刹不住车、滑出很远"（玩家实机反馈）。
                // 所以飞行档**不再写机头**：机头归飞行控制器，开火交给 {@code MaidShellHoming}
                // 的末制导把炮弹纠向目标（打不中问题由那条链路兜，不再拿姿态换命中）。
                logDrive(mount, "飞行档 引擎=" + eng + (parked ? " 悬停档(停住)" : "")
                        + (holdYaw ? " 机头锁死" : "")
                        + (hardBrake ? " 硬刹(水平清零)" : "")
                        + (pulse ? " 周期急停(0.5s)" : "")
                        + (headLock ? " 直写机头" : "")
                        + (airCombat ? (fighting ? " 接敌档(敌上" + (long) MaidAirCombat.fightAltCfg() + "格)"
                                : " 跟随档(比主人高" + (long) MaidAirCombat.followAltCfg() + "格)") : "")
                        + " 鼠标X=" + Math.round(yawCmd)
                        + " 鼠标Y=" + fmt2(pitchCmd)
                        + " 水平速度=" + fmt2(hspeed) + " 期望=" + fmt2(desired)
                        + " 竖直速度=" + fmt2(vy) + " power=" + fmt2(powerCmd)
                        + " 避险抬升=" + fmt2(avoidLift)
                        + " 距目标=" + (long) horiz + "格 高差=" + (long) dy);
                return true;
            }

            // ---------- 飞艇（AIRSHIP：极恶乐魂 / 基洛夫 / 空中绵羊）：走"直升机那一套电路" ----------
            // 根因：飞艇此前**不进本档**（`isFlyingVehicle` 只含直升机/固定翼），所以它走的是
            // `driveVehicle` 那条地面通路——接敌机动整个不生效，高度永远贴着敌人的 Y（玩家看到的
            // "不会自己升高"）。而它其实**有**一个真正的竖直轴：反编译 `airShipEngine:1221` 实证
            // `deltaMovement.y += maxUpSpeedRate * 0.06 * liftSpeed`——所以本档直接写 `liftSpeed`
            // 做高度 PD（同直升机的 power PD 一个道理），比位掩码准。
            // 偏航/推力仍走位掩码（airShip 的左右位→deltaRot→rudderRot，前/后位→power）。
            if (isAirshipEngine(eng)) {
                mSetMouseX(mount, 0.0f);   // 飞艇不读鼠标通道；清了免得残留
                mSetMouseY(mount, 0.0f);
                // 【早期内部七百四十五·点2】飞艇也要同款急停（
                //
                // 到点后引擎按 power*0.96 衰减（airShipEngine:1178）→ 还在滑。现在与直升机同一套：
                // 到位停推力 + 抹水平速度，未到位也每 0.5 秒收一次，并把水平速度钳进包络。
                boolean aHard = shouldHardBrake(horiz, horizontalSpeed(mount), fighting);
                short abits = 0;
                // 偏航：左右位（引擎自己积分 deltaRot → rudderRot）
                if (Math.abs(err) > 8.0f) {
                    abits |= (err > 0) ? 0x002 : 0x001;
                }
                // 推力：到点就松油（硬刹那一下由下面的 flightBrake 抹掉残余水平速度）
                if (!aHard && horiz > FLIGHT_ARRIVE) {
                    abits |= 0x004;
                }
                // 倍率 → 冲刺位（airShip 里是 sprintMultiply 抬高速度上限）
                if (modifier > 1.05) {
                    abits |= 0x100;
                }
                mProcessInput.invoke(mount, abits);
                // 高度：直接写 liftSpeed 的 PD（预测落点 + 阻尼），**不**用上下位。
                double avy = verticalSpeed(mount);
                double alead = dy - avy * FLIGHT_VY_LEAD;
                float liftCmd = Float.NaN;
                if (mSetLiftSpeed != null) {
                    // 反编译：稳态悬停要 liftSpeed≈0（引擎每拍把 liftSpeed 往"抵消竖直速度"收敛），
                    // 所以基准取 0，按预测落点给量，钳在 ±0.25（引擎自己的 clamp 也是这个域）。
                    liftCmd = (float) clamp(alead * AIRSHIP_LIFT_PER_BLOCK, -0.25, 0.25);
                    try {
                        mSetLiftSpeed.invoke(mount, liftCmd);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                        liftCmd = Float.NaN;
                    }
                }
                int aBrake = flightBrake(mount, aHard, fighting,
                    !fighting && horiz > FLIGHT_ARRIVE, routeScale);
                logDrive(mount, "飞艇档 引擎=" + eng + " 位掩码=" + abits
                        + (airCombat ? (fighting ? " 接敌档(敌上" + (long) MaidAirCombat.fightAltCfg() + "格)"
                                : " 跟随档(比主人高" + (long) MaidAirCombat.followAltCfg() + "格)") : "")
                        + ((aBrake & BRAKE_FLAG_HARD) != 0 ? " 硬刹(水平清零)" : "")
                        + ((aBrake & BRAKE_FLAG_PULSE) != 0 ? " 周期急停(0.5s)" : "")
                        + " 竖直速度=" + fmt2(avy)
                        + " liftSpeed=" + (Float.isNaN(liftCmd) ? "n/a" : fmt2(liftCmd))
                        + " 水平速度=" + fmt2(horizontalSpeed(mount))
                        + " 距目标=" + (long) horiz + "格 高差=" + (long) dy);
                return true;
            }

            // ---------- 汤姆6（TOM6）：直写 power / 姿态（位掩码与鼠标通道对它全不生效） ----------
            // 根因（反编译 tomEngine）：油门 / 俯仰 / 偏航**整段**写在"乘客是玩家"那一支里，女仆是 Mob 进不去；但同一方法**尾部**那段推力 / 升力是无条件的——
            // {@code deltamovement += viewvector × 0.061 × speedrate × power}，升力在 upVec 上。
            // 所以直写 power 与 XRot/YRot 就能开。【早期内部九百一十九】驾驶口径改成与固定翼同源：
            //   · 航向 forceHeadingOnto（直写 yaw + serverYaw，同直升机）；
            //   · 高度 aircraftHoldAltitude（写 XRot——它的推力在 viewVector 上，抬头就是爬升）；
            //   · 目标高度先过地形净空线 aircraftSafeTargetY（山抬头时不至于一头撞进去）；
            //   · 推力给**下限**而不是按距离比例：旧版一进停车带就把 power 归零，飞机没有升力会掉。
            if (isTomEngine(eng)) {
                mSetMouseX(mount, 0.0f);
                mSetMouseY(mount, 0.0f);
                try {
                    mProcessInput.invoke(mount, (short) 0); // 清输入位（引擎那两条 setPower(0) 分支别打架）
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
                forceHeadingOnto(mount, err);            // 机头对准目标（与直升机同源）
                boolean grounded;
                try {
                    grounded = mount.onGround();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    grounded = false;
                }
                boolean wantAir = horiz > FLIGHT_ARRIVE || Math.abs(dy) > FLIGHT_ALT_DEADZONE;
                if (grounded && !wantAir) {
                    if (mSetPower != null) {
                        try {
                            mSetPower.invoke(mount, 0.0f);
                        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                        }
                    }
                    logDrive(mount, "汤姆6待命（贴地、目标就在脚下，不强行起飞）");
                    return true;
                }
                if (grounded) {
                    // 起飞：抬头 35° + 推力顶满 + 直接补一点竖直速度，三条缺一不可——升力 ∝ 当前
                    // 速度（反编译 tomEngine 的升力项），停在原地抬机头也不产生升力；而地面推力在
                    // viewVector 上，机头不抬就全平推、起不来。补竖直速度与固定翼起飞是同一个物理
                    // 后门（见 AIRCRAFT_TAKEOFF_LIFT 的说明）。
                    try {
                        mount.setXRot(-TOM_TAKEOFF_PITCH);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                    try {
                        net.minecraft.world.phys.Vec3 tdm = mount.getDeltaMovement();
                        mount.setDeltaMovement(new net.minecraft.world.phys.Vec3(tdm.x,
                                Math.max(tdm.y, 0.0) + AIRCRAFT_TAKEOFF_LIFT, tdm.z));
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                    aircraftPowerAtLeast(mount, TOM_POWER_MAX);
                    logDrive(mount, "汤姆6起飞 引擎=" + eng + " 抬头=" + TOM_TAKEOFF_PITCH + "°"
                            + " 推力=" + powerText(mount)
                            + " 竖直速度=" + fmt2(verticalSpeed(mount))
                            + " 距目标=" + (long) horiz + "格 高差=" + (long) dy);
                    return true;
                }
                double carrotY = mount.getY() + dy;
                double safeY = aircraftSafeTargetY(mount, carrotY, err);
                aircraftHoldAltitude(mount, safeY - mount.getY(),
                        safeY > carrotY + 0.5 ? AIRCRAFT_VY_AVOID_MAX : AIRCRAFT_VY_CRUISE_MAX);
                aircraftPowerAtLeast(mount, TOM_POWER_MAX);
                int tBrake = flightBrake(mount, shouldHardBrake(horiz, horizontalSpeed(mount), fighting),
                        fighting, !fighting && horiz > FLIGHT_ARRIVE, routeScale);
                logDrive(mount, "汤姆6档 引擎=" + eng + " 推力=" + powerText(mount)
                        + " 俯仰=" + Math.round(mount.getXRot())
                        + ((tBrake & BRAKE_FLAG_HARD) != 0 ? " 硬刹(水平清零)" : "")
                        + ((tBrake & BRAKE_FLAG_PULSE) != 0 ? " 周期急停(0.5s)" : "")
                        + (airCombat ? (fighting ? " 接敌档(敌上" + (long) MaidAirCombat.fightAltCfg() + "格)"
                                : " 跟随档(比主人高" + (long) MaidAirCombat.followAltCfg() + "格)") : "")
                        + " 距目标=" + (long) horiz + "格 高差=" + (long) dy);
                return true;
            }

            // ---------- 固定翼（AC-130H / A-10 / J-16 等）：先用"起飞助跑"离地，再用引擎自带 loiter 盘旋 ----------
            // 根因（反编译实证，两条）：① 固定翼**没有竖直输入轴**——{@code aircraftEngine}
            // 的高度只由俯仰+速度决定，所以"到点悬停"这件事它做不到，旧版给目标点它只会**一直
            // 朝前飞**（实机日志：距目标 58 → 170 → 214 格，一路飞走）；② 它的"停住并绕圈"是
            // **引擎自带**的一档——{@code 载具实体.baseTick:3848} 实证：
            // {@code EngineType.AIRCRAFT && getLoiterActive()} 时每拍调
            // {@code 载具引擎工具.aircraftLoiter(this)}，而那个方法自己写
            // mouseX/mouseY/power 绕 {@code getLoiterParams()} 给的圆心+半径转圈（还带地形回避）。 也就是说：**正解不是我们继续喂目标点，而是把圆心/半径写进 loiter 参数并打开它**， 剩下的全交给引擎（它比我们的鼠标通道权限大得多）。 高度同理走 loiter 的 {@code altitude}（aircraftLoiter 里 {@code setXRot} 对着它收敛）。 写不出 loiter（反射失败）→ 退回旧口径，一个字节不变。 --------------------------------------------------------------- ① 俯仰只在**空中**才写：{@code :801 if (!onGround) setXRot(xRot + pitchSpeed*addX)} ⇒ 地面上写 mouseY 是空操作； ② 升力 ∝ **当前速度**：{@code :877 upVec * ... * speed * (0.008+liftOffset) * lift} ⇒ 静止时 speed=0 → 升力恒为 0； ③ 地面推力 ∝ {@code dotViewVector}（当前速度在视线上的投影）：{@code :702} 静止时也恒为 0；且地面摩擦 {@code f = 0.497 + 0.45*|dotView|}（:701）远大于 推力的 {@code 0.047*power*speedRate}（:879）。 三条合起来 = **它是一架需要"跑道助跑"的真飞机**：没有初速就永远起不来， 而 loiter（唯一能让她停住盘旋的东西）又要求 {@code !onGround}（baseTick:3845）—— 死锁。所以"写 loiter 参数"这条我们一直做对了，但它**读不到**。 正解：把这架飞机**从地面抬起来**这一步由我们在外部硬做出来（与本档其它 "暴力后门"同源——直升机的直写 power、TOM6 的起飞抬头角都是同一个道理）： 贴地时每拍写一个抬头角 + 直接补一点竖直速度，把 {@code onGround} 顶掉； 一旦离地就交回引擎自己的俯仰/loiter。这也解释了为什么"能大致跟随轨迹"—— 引擎的地面推力虽小，但目标点仍在逐拍喂，她在地面滑行时方向是对的。
            {
                boolean grounded;
                try {
                    grounded = mount.onGround();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    grounded = false;
                }
                // 只有"确实要去某处"才起飞助跑：目标就在脚下同高度时不该硬把炮艇从地面拔起来。
                boolean wantAir = horiz > FLIGHT_ARRIVE || Math.abs(dy) > FLIGHT_ALT_DEADZONE;
                // 【早期内部七百七十六·点2】爬升窗口：起飞那一拍开、之后每拍续，爬到 2 格以内或 15 秒
                // 超时为止。窗口内由我们接管竖直速度（见 aircraftClimbAssist 的说明）。
                long vnow = 0L;
                try {
                    vnow = mount.level().getGameTime();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
                Long climbUntil = AIRCRAFT_CLIMB.get(mount.getUUID());
                boolean climbing = climbUntil != null && vnow < climbUntil;
                if (grounded && wantAir) {
                    // 【早期内部七百七十五·点3】固定翼定制起飞三步（
                    //
                    //
                    //
                    //   ① 验平地：八向扫"助跑带"（28 格长 × 9 格宽）的地面落差，取最平的一条；
                    //      一条都不合格 → 报"环境不允许起飞"并钉在原地（不硬拔、不滑跑）；
                    //   ② 滑跑：机头锁在助跑方向、满推力，直到水平速度够；
                    //   ③ 抬头+补竖直（原来的物理后门），随后交给引擎 loiter 盘旋 + 照常开火。
                    double[] rw = aircraftRunway(mount);
                    if (rw == null) {
                        try {
                            mProcessInput.invoke(mount, (short) 0); // 清输入位（不滑跑）
                        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                        }
                        if (mSetPower != null) {
                            try {
                                mSetPower.invoke(mount, 0.0f);
                            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                            }
                        }
                        refuseTakeoff(mount, maid);
                        logDrive(mount, "固定翼起飞被拦：周围没有落差足够小的助跑地（环境不允许起飞）");
                        return true;
                    }
                    forceHeadingOnto(mount, wrapDegrees((float) rw[0] - mount.getYRot()));
                    mSetMouseY(mount, 0.0f);
                    // 【早期内部七百七十八·点2】助跑全程挂着冲刺位（引擎里 sprintInputDown 会把
                    // powerAdd×1.6、maxPower 放宽到 3），并**直接把推力顶到地面最大 3.0**——
                    // 旧版让引擎自己从 0 慢慢爬到 3（+0.006×powerAdd/拍）要等十几二十秒，
                    // 而且没等爬到就抬了机头（0.30 就起飞），升力根本不够。
                    short rbits = (short) (0x004 | 0x100);   // 满推力 + 冲刺
                    mProcessInput.invoke(mount, rbits);
                    aircraftPowerAtLeast(mount, AIRCRAFT_GROUND_MAX_POWER);
                    double rollSpeed = horizontalSpeed(mount);
                    if (rollSpeed < AIRCRAFT_TAKEOFF_SPEED) {
                        logDrive(mount, "固定翼滑跑 引擎=" + eng
                                + " 助跑方向=" + Math.round(rw[0]) + "° 助跑带落差=" + fmt2(rw[1]) + "格"
                                + " 水平速度=" + fmt2(rollSpeed) + "/" + fmt2(AIRCRAFT_TAKEOFF_SPEED)
                                + " 距目标=" + (long) horiz + "格 高差=" + (long) dy);
                        return true;
                    }
                    // ② 抬头（负 = 机头朝上）：让引擎的 viewVector 带上竖直分量
                    //    （地面推力 :879 是 viewVector × force，抬头才有爬升分量）。
                    try {
                        mount.setXRot(-AIRCRAFT_TAKEOFF_PITCH);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                    // ③ 直接补竖直速度，顶掉这条"必须助跑"的物理死锁。
                    //    量为什么取 0.25：地面每拍把 deltaMovement 三轴都乘 f（:707，f≈0.497），
                    //    再在 baseTick 末尾扣掉重力 0.06（DefaultVehicleData 默认 gravity=0.06）——
                    //    稳态 v = (0.497*add − 0.06)/0.503，add=0.25 ⇒ v≈0.128 格/拍（≈2.5 格/秒），
                    //    足以离地且不至于一飞冲天。竖直分量写的是"取当前与 0 的较大者再加"，
                    //    所以不会把已有的下坠叠成上冲。
                    try {
                        Vec3 tdm = mount.getDeltaMovement();
                        mount.setDeltaMovement(tdm.x, Math.max(tdm.y, 0.0) + AIRCRAFT_TAKEOFF_LIFT, tdm.z);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                    // ④ 推力拉满：先把 engineStart 点着（power > 0.2 → engineStartOver，:884，
                    //    那是 loiter 的另一个前置条件 baseTick:3845）。
                    //    【早期内部七百八十四】这里原本会自动"补能"（把能量仓填满）——本批**取消**：
                    //    玩家点名的新效果是"没电 = home 模式 → 立刻安全降落"，自动补能会把这个
                    //    效果整个抹掉。引擎那条"没电熄火"闸改由 {@link #outOfFuel} 在写入前问，
                    //    见 driveFlight 最前那一段（固定翼没电 → 走降落链路）。
                    if (mSetPower != null) {
                        try {
                            mSetPower.invoke(mount, 1.0f);
                        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                        }
                    }
                    // ⑤ 【早期内部七百七十九·点2】把引擎自己的 loiter 明确关掉：779 起固定翼的航向/
                    //    高度全由我们自己的巡航环接管（见下面"固定翼巡航"那段的推导），留着 loiter
                    //    会变成两套控制器打架。
                    aircraftLoiterOff(mount);
                    // 【早期内部七百七十六·点2】开"爬升窗口"：离地之后由我们继续接管竖直速度，直到真的
                    // 爬到目标高度（2 格以内）或 15 秒超时。旧版只在贴地这一拍补一下竖直速度就撒手，
                    // 实机日志里她的炮艇随后一直贴地 0.5 格/拍地滑行盘旋、高差十几格不降
                    //（loiter 被它自己的闸挡着没跑，见 aircraftClimbAssist 的反编译说明）。
                    AIRCRAFT_CLIMB.put(mount.getUUID(), vnow + AIRCRAFT_CLIMB_WINDOW_TICKS);
                    logDrive(mount, "固定翼起飞 引擎=" + eng
                            + " 抬头=" + AIRCRAFT_TAKEOFF_PITCH + "°"
                            + " 补竖直=" + fmt2(AIRCRAFT_TAKEOFF_LIFT)
                            + " 竖直速度=" + fmt2(verticalSpeed(mount))
                            + " 距目标=" + (long) horiz + "格 高差=" + (long) dy
                            + " 电量=" + energyText(mount));
                    return true;
                }
                // 【早期内部七百七十六·点2】离地后的"爬升窗口"：目标还在上方 → 每拍抬机头 + 垂直自驾
                // （见 aircraftClimbAssist 的说明）。爬到 2 格以内/窗口超时就撒手，交还引擎 loiter。
                if (!grounded && wantAir && dy > AIRCRAFT_CLIMB_STOP && climbing) {
                    AIRCRAFT_CLIMB.put(mount.getUUID(), vnow + AIRCRAFT_CLIMB_WINDOW_TICKS);
                    aircraftClimbAssist(mount, dy);
                    try {
                        mount.setXRot(-AIRCRAFT_TAKEOFF_PITCH);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                    // 【早期内部七百七十八·点2】爬升要的是"升力 ≥ 重力"，而升力 ∝ 速度 → 推力拉满
                    // （旧版只顶到 1.0：AC-130H 在 power=1 的空中稳态速度只有 ~0.7，
                    // 升力 ≈0.02/拍 < 重力 0.06/拍，所以"爬升窗口"里也爬不动）。
                    aircraftPowerAtLeast(mount, AIRCRAFT_GROUND_MAX_POWER);
                    try {
                        mProcessInput.invoke(mount, (short) (0x004 | 0x100));
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                    aircraftLoiterOff(mount);
                    // 【早期内部七百八十】爬升档也留一道硬上限（{@link #AIRCRAFT_HMAX}）：这一段推力是
                    // 满的 3.0，放开了她能冲到 ~3.7 格/拍（74 格/秒）——万一半路擦到山，
                    // 撞地伤害 {@code 18×(v−0.2)²} 就是 220 点。巡航速度环负责 0.80，这里只兜住上限。
                    aircraftCapOnly(mount);
                    logDrive(mount, "固定翼爬升 引擎=" + eng + " 抬头=" + AIRCRAFT_TAKEOFF_PITCH + "°"
                            + " 竖直速度=" + fmt2(verticalSpeed(mount)) + " 高差=" + (long) dy
                            + " 距目标=" + (long) horiz + "格 电量=" + energyText(mount));
                    return true;
                }
                if (!grounded && wantAir && dy <= AIRCRAFT_CLIMB_STOP) {
                    AIRCRAFT_CLIMB.remove(mount.getUUID());   // 到位了 → 收窗，交还引擎自己的 PD
                }
            }
            // ---------- 【早期内部七百七十九·点2】固定翼巡航：**我们自己的航向 / 速度 / 高度环** ----------
            // <h2>为什么不再交给引擎自己的 aircraftLoiter（反编译 + 实机日志双实证）</h2>
            // <ul>
            //   <li>它的舵量上限（{@code aircraftEngine:793-800}）：
            //       {@code rotSpeed = 0.3 + 3.2*|calculateY(roll)|}，而 {@code calculateY(x) = x/90}
            //       （VectorTool 实证，**不是** cos），{@code ClampRoll=45} ⇒ 满舵 1.9；
            //       {@code addY = clamp(0.24*speed*mouseX, ±rotSpeed)}，{@code yaw += yawSpeed*addY}。
            //       AC-130H 的 {@code YawSpeed=0.9} ⇒ 最大角速度 1.71°/拍 = 0.0298 弧度/拍， 即**转弯半径 r ≈ v/0.0298**（778/779 那两版按速度 2.2~2.6 飞 ⇒ 74~87 格）。 此处旧注释写的 "≤2.56 / 2.3°/拍 / 55~65 格" 是按 cos 反推的，780 已按 {@code x/90} 更正为 1.9 / 1.71°/拍 / r ≈ v/0.0298。</li> <li>而 loiter 的半径被我们钳在 8~60 格，**小于它实际转得过来的半径** ⇒ 它的径向 误差项每拍都把她往外推，永远收不拢、只会越飞越远。实机日志正是这个形状：跟随档 {@code 距目标 54→93→140→188→288 格、高差 -39→-141} —— 。</li> </ul> <h2>换成什么</h2> 玩家那句话的后半段本身就是正解：固定翼的本行不是画小圈，而是"一遍遍从目标头顶冲过去、 转个大弯再冲回来"。所以这里换成**盯住胡萝卜的纯航向环**： 接敌时胡萝卜在**敌正上方**（{@code RideBindManager} 给的），跟随在**主人上方**； 机头对着它飞，冲过头以后方位角自然翻到 ~180°，她就拐大弯掉头再来—— **不需要任何状态机**，"来回穿梭轰炸"是几何的自然结果（炸弹由 {@code tickAttack} 的 投弹链路在每次通场时照常丢）。 <h2>四层各管一件事（与直升机/飞艇/汤姆6 三档同一套"分工"口径）</h2> · 航向 —— 鼠标 X 通道（引擎用它算偏航，权限与玩家推鼠标同档；写满 {@link #AIRCRAFT_YAW_CMD}=12 才拿得到满舵量）；偏航误差大时**叠加左右位**。 · 滚转 —— 【早期内部七百八十】直接写滚转角（{@link #aircraftBank}）：舵量上限 {@code rotSpeed = 0.3 + 3.2*|roll|/90} 只由它决定，靠左右位让引擎自己滚 要几十拍，而转弯半径 {@code r ≈ v/0.0298} 是每拍都在算的。 · 速度 —— 推力下限 + 冲刺位（保速）+ **巡航速度环**（{@link #aircraftGovernSpeed}， 压速）：`r ≈ v/0.0298`，779 的 2.60 给了 87 格半径、撞地伤害还有 103 点/次。 · 高度 —— **直接写 {@code deltaMovement.y}**（776 那条爬升自驾的对称版）： 固定翼的高度是"速度 × 俯仰"积分出来的，用俯仰环去追一个高度点必然过冲 （778 实机：{@code 高差 -39→-141} 来回荡），直接拉竖直速度才收敛；而且目标高度 先过一道**地形净空线**（{@link #aircraftSafeTargetY}），不然山一抬头就撞。
            {
                boolean grounded;
                try {
                    grounded = mount.onGround();
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    grounded = false;
                }
                if (grounded) {
                    // 贴地又不需要去某处（目标就在脚下同高度）→ 别把飞机从地上拔起来
                    // （起飞助跑那一档只对"确实要去某处"开，见上面 wantAir）。
                    try {
                        mProcessInput.invoke(mount, (short) 0);
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                    if (mSetPower != null) {
                        try {
                            mSetPower.invoke(mount, 0.0f);
                        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                        }
                    }
                    logDrive(mount, "固定翼待命（贴地、目标就在脚下，不强行起飞）");
                    return true;
                }
                // 【早期内部七百八十一】目标高度再抬一档固定翼专属的 {@link #AIRCRAFT_ALT_BONUS}（15 格）：
                // 。胡萝卜（主人+3 / 敌+15）与地形净空线
                // **两个约束一起抬**——只抬胡萝卜的话，超平坦地面上实际管着她的仍是净空线（见常量注释）。
                double carrotY = target.y + aircraftAltBonus();
                double safeY = aircraftSafeTargetY(mount, carrotY, err);
                double dySafe = safeY - mount.getY();
                boolean terrain = safeY > carrotY + 0.5;
                aircraftCruise(mount, eng, dySafe, err, terrain);
                logDrive(mount, "固定翼巡航档 引擎=" + eng
                        + (airCombat ? (fighting ? " 接敌档(敌上" + (long) MaidAirCombat.fightAltCfg() + "格)"
                                : " 跟随档(比主人高" + (long) MaidAirCombat.followAltCfg() + "格)") : "")
                        + " 固定翼加高" + (long) aircraftAltBonus() + "格"
                        + (terrain ? " 地形净空(抬到地面上" + (long) (AIRCRAFT_TERRAIN_CLEAR + aircraftAltBonus()) + "格)"
                                : "")
                        + " 鼠标X=" + Math.round(clamp(err, -AIRCRAFT_YAW_CMD, AIRCRAFT_YAW_CMD))
                        + " 滚转=" + rollText(mount)
                        + " 俯仰=" + Math.round(mount.getXRot())
                        + " 推力=" + powerText(mount)
                        + " 水平速度=" + fmt2(horizontalSpeed(mount))
                        + " 竖直速度=" + fmt2(verticalSpeed(mount))
                        + " 距目标=" + (long) horiz + "格 高差=" + (long) dy
                        + (terrain ? "→" + (long) dySafe : ""));
                return true;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /* ---------- 早期内部七百四十三：飞艇（AIRSHIP）/ 汤姆6（TOM6）的驱动常量 ---------- */

    /** 飞艇高度 PD：每 1 格预测落点给多少 liftSpeed（引擎 clamp 域 ±0.25）。 */
    private static final double AIRSHIP_LIFT_PER_BLOCK = 0.04;
    /** 汤姆6 推力下限（= 引擎非冲刺档 maxPower；更高的推力要冲刺位，而冲刺位只在"乘客是玩家"那一支里被读）。 */
    private static final float TOM_POWER_MAX = 1.0f;
    /** 汤姆6 起飞抬头角（度，负 = 抬头）：与固定翼起飞同值。贴地时强制给这个角并补一点竖直速度。 */
    private static final float TOM_TAKEOFF_PITCH = 35.0f;

    /* ---------- 【早期内部七百七十九·点2】固定翼巡航：我们自己的航向 / 速度 / 高度环 ----------
     *
     * 旧版（743~778）这里是一个 {@code tryAircraftLoiter}——把"去某点"翻译成引擎自己的
     * {@code aircraftLoiter}（圆心 + 半径 + 高度）。779 起**整段删掉**：它要的半径只有 8~60 格，
     * 比这架飞机气动上转得过来的半径还小，于是它的径向误差项每拍把她往外推、永远收不拢——
     * 实机日志就是"越飞越远、只会在天上飞"。改由下面这几个方法自己管。 */

    /* ---------- 【早期内部七百八十】转弯半径 / 巡航速度 / 地形净空（三个数字定死一架固定翼） ----------
     * <h2>半径：r = v / ω，两个量都在引擎手里，所以必须一起动手</h2>
     * 反编译 {@code aircraftEngine:793-800} 是**唯一**的转向公式：
     * <pre>
     *   rotSpeed = 0.3 + 3.2 * |calculateY(roll)|       // calculateY(x) = x/90（VectorTool 实证）
     *   addY     = clamp(0.24 * speed * mouseX, ±rotSpeed)
     *   yRot    += yawSpeed * addY </pre> AC-130H 的 {@code ClampRoll=45}、{@code YawSpeed=0.9} ⇒ 满滚转时 {@code rotSpeed = 0.3+3.2*0.5 = 1.9}，即角速度 1.71°/拍 = 0.0298 弧度/拍。 于是**巡航半径 r ≈ v / 0.0298**： <ul> <li>779 那版巡航速度 2.60 ⇒ r ≈ 87 格（实机日志 {@code 距目标 50→288} 一次通场就是它）；</li> <li>本版 0.80 ⇒ r ≈ 27 格。</li> </ul> 注意"r 与速度成正比"只在舵量被 rotSpeed 卡住时才成立；速度再往下掉时 {@code addY ∝ speed} 会一起变小，半径反而收不动——所以**必须同时**把滚转顶到 45° （{@link #aircraftBank}）并把速度压到 {@link #AIRCRAFT_CRUISE_SPEED} （{@link #aircraftGovernSpeed}），缺一个都白搭。 <h2>高度：抬目标点解决不了，得"不许低于地形"</h2> 实机日志（05:12~05:15）里三次「坠机了」的共同形状是：{@code 竖直速度=-0.18~-0.27}、 {@code 高差=1~-16}——她跟的胡萝卜是**主人/敌人高度 + 3~15 格**，与脚下的山丘毫无关系， 山一抬头她就一头撞进去。撞地伤害（反编译 {@code 载具实体.move:6121}）是 {@code 18×(speed−0.2)²}：2.60 时 103 点/次、0.80 时 6.5 点/次——**"经常坠机"就是它**。 {@link #AIRCRAFT_TERRAIN_CLEAR} 格）与胡萝卜高度取大者；速度降下来后再擦一下也只剩零头伤害。
     */

    /** 固定翼航向通道写多少：引擎里 {@code addY = clamp(0.24*speed*mouseX, ±rotSpeed)}——
     *  要拿满舵量就得 {@code 0.24*v*mouseX ≥ rotSpeed}；0.80 巡航 + 满滚转时
     *  {@code 0.24*0.8*12 = 2.30 > 1.9} 还有余量，所以取 12（779 的 8 只有 1.54，拿不满）。 */
    private static final float AIRCRAFT_YAW_CMD = 12.0f;

    /** 转弯时"强制滚转"的目标角（度）——舵量上限只由它决定，45° 即满舵 1.9。 */
    private static final double AIRCRAFT_BANK_MAX = 45.0;

    /** 强制滚转的每拍变化上限（度）——别一拍横过来；从 0 滚到 45 约 1.2 秒。 */
    private static final double AIRCRAFT_BANK_RATE = 2.0;

    /**
     * 【早期内部一千零五十七】炮艇盘旋的坡度增益（度滚转 / 度航向误差）。
     * <p>84 格圈在巡航速度 0.8~1.3 格/拍下只需要约 15~25° 坡度；旧版是"误差一过 25°
     * 就顶满 45°、否则回正"的开关式控制，实机日志里 {@code 滚转=45 → -45 → 45}
     * 每个 5 秒档翻一次、同时 {@code 高差=-59~+41} 上下荡——45° 坡度把升力竖直分量
     * 砍掉近三成，爬升只能靠 25° 抬头硬顶，于是掉高/抬头来回救 = 诡异轨迹。
     * 只对侧射炮艇（{@link #isGunship}）走这条比例控制；前射固定翼保持原档。
     */
    static final double AIRCRAFT_BANK_PER_DEG = 1.2;

    /** 巡航水平速度（格/拍 ≈ 16 格/秒）——转弯半径 r ≈ v/0.0298 ⇒ 0.80 → 27 格。 */
    private static final double AIRCRAFT_CRUISE_SPEED = 0.80;

    /** 【R1077】俯冲段（ATTACK）的巡航目标速度：比巡航再慢一档，实现"一边减速一边射击"。
     *  0.60 ⇒ 转弯半径约 20 格，俯冲更稳、炮弹下坠更小。拉升段恢复 0.80。 */
    private static final double AIRCRAFT_DIVE_SPEED = 0.60;

    /** 巡航减速的每拍上限（格/拍）：从爬升/起飞档的 2.6 拉回 0.8 要 ~45 拍，别一脚急刹
     *  （急刹那一拍升力跟着掉，高度环还得额外补）。 */
    private static final double AIRCRAFT_SPEED_DECEL = 0.04;

    /** 【早期内部九百四十】巡航**硬**速度环的每拍上限（格/拍）：巡航段也用
     *  {@link #aircraftGovernSpeedHard} 真钳速度（软环压不住冲刺推力，见 {@link #aircraftCruise}）。
     *  0.15 ⇒ 2.6 → 0.8 约 12 拍（0.6 秒）收敛，比软环的 45 拍快得多、又不至于急刹。
     *  <p>【R1076】这个步长只留给侧射炮艇（AC-130H）：它的 84 格盘旋由前视角维持，
     *  不需要压速度。**前射固定翼**改用 {@link #AIRCRAFT_CRUISE_SPEED_STEP_STRICT}。 */
    private static final double AIRCRAFT_CRUISE_SPEED_STEP = 0.15;

    /** 【R1076】前射固定翼的巡航硬速度环步长（格/拍）。
     * 旧版 0.15 小于引擎每拍推力（{@code 0.047×power×speedRate + 0.04×dotView ≈ 0.18~0.24}），
     * 速度环每拍减掉的又被引擎加回来，实际巡航长期停在 ~2.0（日志 {@code 水平速度=1.41~2.10}），
     * 转弯半径 ≈67 格——主人护卫圈、敌我通场圈全是这个半径。
     * 步长必须大于引擎每拍最大推力：0.40 &gt; 0.24。收敛到 0.80 后速度稳定在 0.8~1.0，
     * 半径降到约 27~34 格。侧射炮艇仍用 {@link #AIRCRAFT_CRUISE_SPEED_STEP}。 */
    private static final double AIRCRAFT_CRUISE_SPEED_STEP_STRICT = 0.40;

    /** 固定翼最小离地净空（格）——机身底面到地面至少留这么多。 */
    private static final double AIRCRAFT_TERRAIN_CLEAR = 14.0;

    /**
     * <p>玩家七百八十一：「把盘旋高度和接敌再往上提 15 格左右」→ 本项 = 15；玩家七百八十二（实机复查后）：「高度还是低，可能至少得在此基础上再高 15 格」→ 本项 = 30。
     * <p>只作用在固定翼（{@code AIRCRAFT}）这一档，且**同时**抬两个约束（见巡航调用点）：① <b>胡萝卜高度</b>：跟随 = 主人 Y + {@code followAlt}(3) + 本项、接敌 = 敌人 Y + {@code fightAlt}(15) + 本项（30 ⇒ 主人 + 33 / 敌人 + 45）；② <b>地形净空线</b>：{@link #columnFloor} 用 {@code AIRCRAFT_TERRAIN_CLEAR + 本项}——超平坦上主人的胡萝卜比净空线低，真正管她的是这一条 ⇒ 她巡航在「地面上 {@code 14+30=44} 格」。
     * <p>780 的教训：只把胡萝卜抬够没用，地面那条线仍会把她按在低空（实机日志 {@code 高差=-10→0}＝她正卡在净空线上），两个约束必须一起抬。
      * <p>早期内部九百八十五：本常量只留作**配置读不到时的兜底值**——实际取值改读 {@code combat.ride.fixedWingAltBonus}（同默认 60，面板可调）。
     */
    private static final double AIRCRAFT_ALT_BONUS = 60.0;

    /**
     * 早期内部九百八十五：固定翼（滑翔式）的额外加高（格）——读配置
     * {@code combat.ride.fixedWingAltBonus}（面板「物品 → 骑乘指挥棒」）。
     * 数值口径与 781/782 那个常量一字不差，读不到 → 退回 {@link #AIRCRAFT_ALT_BONUS}。
     */
    static double aircraftAltBonus() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_FIXEDWING_ALT_BONUS.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return AIRCRAFT_ALT_BONUS;
        }
    }


    /** 前瞻多少拍的路（按当前水平速度换算成格）：0.80 格/拍 × 160 拍 = 128 格。
     *  【早期内部九百四十】100 → 160：地形净空线必须留够"爬得上去"的距离——抬 Δh 格需要
     *  {@code v·Δh/vy_avoid ≈ 2.7·Δh} 格（v=0.80、vy=0.30），44 格的净空线就是 ~118 格；
     *  80 格只够爬 30 格，山一抬头照样撞（实机日志 高差=-21→37 之后 `air_crash`）。 */
    private static final int AIRCRAFT_LOOKAHEAD_TICKS = 160;
    /** 前瞻距离的上下限（格）——太快/太慢时都不至于扫得太离谱。 */
    private static final double AIRCRAFT_LOOKAHEAD_MIN = 24.0;
    private static final double AIRCRAFT_LOOKAHEAD_MAX = 140.0;
    /** 前瞻扫描时"往上多扫"的格数：用来发现**比机身还高**的山坡（见 {@link #columnFloor}）。 */
    private static final int AIRCRAFT_SCAN_UP = 20;

    /**
     * 【早期内部七百七十九·点2】把引擎自己的固定翼 loiter 关掉。
     *
     * <p>779 起固定翼的航向/速度/高度由 {@link #aircraftCruise} 自己管；loiter 若还开着，
     * 它每拍会往 {@code mouseMoveSpeedX/Y} 与 {@code power} 上写它自己那一套，变成两套控制器
     * 打架（而且它要的盘旋半径这架飞机气动上转不过来）。反射拿不到 → 什么都不做
     * （那种情况下 loiter 本来也不会自己开，一个字节不变）。
     */
    private static void aircraftLoiterOff(Entity mount) {
        if (mSetLoiterActive == null) {
            return;
        }
        try {
            mSetLoiterActive.invoke(mount, false);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 偏航误差超过这个角才滚转（{@code aircraftEngine} 里左右位会累积 {@code deltaRot} → 滚转
     *  → {@code rotSpeed = 0.3 + 3.2*|roll|/90} 变大 → 转得更快）。 */
    private static final float AIRCRAFT_BANK_ERR = 25.0f;

    /** 高度环：每 1 格高差给多少目标竖直速度（格/拍）。 */
    private static final double AIRCRAFT_VY_PER_BLOCK = 0.08;

    /** 高度环的目标竖直速度上限（格/拍）。【早期内部七百八十四】0.18 → 0.30（与地形避险同一档）：
     *  0.18 那一档实机里对应的就是"高差挂着、竖直速度 0.00"的爬不上去，因为内环俯仰权限
     *  被这个上限锁死（见 {@link #AIRCRAFT_PITCH_PER_VY}）。固定翼要的是"能持续爬"的权限。 */
    private static final double AIRCRAFT_VY_CRUISE_MAX = 0.30;

    /** 地形避险时的爬升率上限（格/拍）：比巡航大一截，山抬头时来得及抬。
     *  0.30 格/拍 @ 0.80 前进 ⇒ 约 20° 爬升角。 */
    private static final double AIRCRAFT_VY_AVOID_MAX = 0.30;

    /**
     * {@code driveFlight} 的注释）。
     * @param dy      高差（目标高度 − 机身 y，正 = 目标更高）。780 起这里传的是
     *                {@link #aircraftSafeTargetY} 之后的**安全高度**——地形净空线与胡萝卜高度取大者。
     * @param err     到 carrot 的偏航误差（{@code wrapDegrees(目标方位 − 机头)}，正 = 该右转）
     * @param terrain 这一拍的高度是不是**被地形净空线顶起来的**（是 → 允许更陡的爬升率）
     */
    private static void aircraftCruise(Entity mount, String eng, double dy, float err, boolean terrain) {
        // 引擎自己的 loiter 每拍会写 mouse/power，与下面四层打架（而且它要的半径它转不过来）
        aircraftLoiterOff(mount);
        // ① 航向：鼠标 X 通道 + 左右位（左右位仍留着：它累积 deltaRot，是引擎自己的滚转来源，
        //    也是 aircraftBank 拿不到反射时的退路）
        mSetMouseX(mount, clamp(err, -AIRCRAFT_YAW_CMD, AIRCRAFT_YAW_CMD));
        // 俯仰通道**不再归零**：【早期内部七百八十三】高度改走引擎自己的俯仰通道（见 ③ 与
        // {@link #aircraftHoldAltitude}）。归零反而会把引擎的"机头自动整平"打开
        // （{@code aircraftEngine:818}：{@code |xRot|<20 && |mouseY|<0.001} 才生效），
        // 与我们写下去的抬头角对拉。mouseY 由 aircraftHoldAltitude 按高差写。
        // （这里不再写 mouseY；该通道的写入点唯一化，避免两处打架。）
        // 前进 + 冲刺（空中 power>1 必须靠冲刺位）
        short bits = (short) (0x004 | 0x100);
        // 【R1078】能直写滚转时**不再借左右位**：引擎对左右位的积分（deltaRot）不受
        // ClampRoll 约束，长时间同向转弯会把滚转累过 45°、一路翻到 ±180°（重进后第一段
        // 大转弯必现）。左右位只留作反射失败时的退路。
        if ((mSetRoll == null || mGetRoll == null) && Math.abs(err) > AIRCRAFT_BANK_ERR) {
            bits |= (err > 0) ? (short) 0x002 : (short) 0x001;
        }
        try {
            mProcessInput.invoke(mount, bits);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        aircraftPowerAtLeast(mount, AIRCRAFT_MIN_CRUISE_POWER);
        // ② 滚转：直接写滚转角（舵量上限的唯一来源，见 780 那段的推导）
        //    炮艇走比例坡度（见 AIRCRAFT_BANK_PER_DEG）；前射固定翼仍用原来的开关式。
        aircraftBank(mount, err, isGunship(mount));
        // ③ 高度：**引擎原生俯仰通道**（783 起）——地形顶起来时允许更陡。
        //    为什么不再"直接写 deltaMovement.y"：看 aircraftHoldAltitude 的推导（那条路被引擎
        //    每拍的阻尼乘掉，只能抵消下沉、永远爬不上去，实机日志 高差+41 而 竖直速度恒 0.00）。
        aircraftHoldAltitude(mount, dy, terrain ? AIRCRAFT_VY_AVOID_MAX : AIRCRAFT_VY_CRUISE_MAX);
        // ④ 水平速度：巡航速度环（转弯半径 r ≈ v/0.0298 里的那个 v）
        // 【早期内部九百四十】改用**硬**环：软的每拍只削 AIRCRAFT_SPEED_DECEL(0.04)、压不住引擎的
        // 冲刺推力——实机日志巡航段 水平速度=2.79 / 推力=3.00（设计值 0.80 等于没有），于是
        // 转弯半径 ≈94 格、撞地 `air_crash` 直接秒杀。
        // 【R1076】前射机必须用**严格**步长（0.40）：引擎每拍给 0.18~0.24 推力，
        // 旧的 0.15 步长压不住，实际速度一直是 ~2.0（半径 ≈67 格）。炮艇保持旧步长，
        // 它的 84 格盘旋不靠压速度。
        // 【R1077】俯冲段（ATTACK）再把目标速度压到 0.60：慢下来打，拉升段回 0.80。
        double cruise = com.maidsmart.combat.MaidAirCombat.aircraftDiveActive(mount)
                ? AIRCRAFT_DIVE_SPEED : AIRCRAFT_CRUISE_SPEED;
        double speedStep = isGunship(mount)
                ? AIRCRAFT_CRUISE_SPEED_STEP : AIRCRAFT_CRUISE_SPEED_STEP_STRICT;
        aircraftGovernSpeedHard(mount, cruise, speedStep);
    }

    /**
     * <h2>为什么非做不可</h2>
     * 转向能力**完全**由滚转角决定（反编译 {@code aircraftEngine:793}）：
     * {@code rotSpeed = 0.3 + 3.2*|roll|/90}。不滚的时候 {@code rotSpeed} 只有 0.3 —— 角速度
     * 0.27°/拍，半径是**几百格**（实机日志里"越飞越远"就是这个形状）；滚满 45° 才有 1.9。
     * 光靠左右位让引擎自己滚要几十拍才到位（实机日志反推滚转角长期只在 20~30°），
     * 而转弯半径按 {@code r = v/(0.9×rotSpeed×π/180)} 算，25° 时是 48 格、45° 时 27 格。 <h2>方向怎么定（不猜）</h2> 引擎自己的约定是"右位 → {@code deltaRot} 变负 → 滚转角变正"，与它自己的偏航同源。 所以这里**保留引擎当前滚转角的正负号**（{@code |roll|>5} 时），只在它已经选定的方向上 把幅度补到 45°；只有在引擎还没滚起来（≈0）时才用偏航误差的符号开局。 这样即使我们的符号约定与引擎相反，也不会把升力的水平分量推到圈外。 <p>反射拿不到 → 什么都不做（退路就是上面那条"借左右位"，只是半径大些）。
     */
    private static void aircraftBank(Entity mount, float err) {
        aircraftBank(mount, err, false);
    }

    /** {@code proportional=true} 只给侧射炮艇：坡度 ∝ 航向误差，不再"过 25° 就顶满 45°"。 */
    private static void aircraftBank(Entity mount, float err, boolean proportional) {
        if (mSetRoll == null || mGetRoll == null) {
            return;
        }
        try {
            float cur = wrapDegrees(((Number) mGetRoll.invoke(mount)).floatValue());
            // 【R1078】滚转越界（> 60°）说明已经翻过去了：不再按 ±2°/拍慢慢拧，直接摆平。
            // 引擎对左右位的 deltaRot 积分不受 ClampRoll 约束（`aircraftEngine:826` 的钳位
            // 对某些机型=180 甚至默认 514），长时间同向转弯会把 roll 一路累到 176°——实机日志
            // 重进后的第一段大转弯正是 `滚转=176/-170/132`，表现为"飞机彻底失衡"。
            if (Math.abs(cur) > AIRCRAFT_BANK_MAX + 15.0) {
                mSetRoll.invoke(mount, 0.0f);
                return;
            }
            float want;
            if (proportional) {
                float mag = (float) clamp(Math.abs(err) * AIRCRAFT_BANK_PER_DEG,
                        0.0, AIRCRAFT_BANK_MAX);
                if (Math.abs(err) < 2.0f) {
                    mag = 0.0f;   // 已经对正 → 回正，免得在零误差附近抖
                }
                want = err >= 0.0f ? mag : -mag;
            } else if (Math.abs(err) > AIRCRAFT_BANK_ERR) {
                float sign = Math.abs(cur) > 5.0f ? Math.signum(cur)
                        : (err > 0.0f ? 1.0f : -1.0f);
                want = sign * (float) AIRCRAFT_BANK_MAX;
            } else {
                want = 0.0f;   // 不用转弯了 → 回正（引擎自己也在回正，同向不打架）
            }
            float step = (float) clamp(want - cur, -AIRCRAFT_BANK_RATE, AIRCRAFT_BANK_RATE);
            // 【R1078】**硬钳**写回值：即使引擎把 roll 推到 46°，这一拍也压回 ±45，
            // 绝不允许滚转在巡航段外溢（旧版只钳目标、不钳结果）。
            float next = (float) clamp(cur + step, -AIRCRAFT_BANK_MAX, AIRCRAFT_BANK_MAX);
            if (Math.abs(next - cur) > 1.0E-4f) {
                mSetRoll.invoke(mount, next);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 降落滚转：坡度 ∝ 航向误差、上限 {@link #AIRCRAFT_LAND_BANK_MAX}（参考实现的 ±10° 进近姿态）。 */
    private static void aircraftBankLanding(Entity mount, float err) {
        if (mSetRoll == null || mGetRoll == null) {
            return;
        }
        try {
            float cur = wrapDegrees(((Number) mGetRoll.invoke(mount)).floatValue());
            if (Math.abs(cur) > AIRCRAFT_BANK_MAX + 15.0) {
                mSetRoll.invoke(mount, 0.0f);   // 同巡航档：已经翻过去了先摆平
                return;
            }
            double mag = clamp(Math.abs(err) * 0.7, 0.0, AIRCRAFT_LAND_BANK_MAX);
            if (Math.abs(err) < 2.0f) {
                mag = 0.0;
            }
            float want = (float) (err >= 0.0f ? mag : -mag);
            float step = (float) clamp(want - cur, -AIRCRAFT_BANK_RATE, AIRCRAFT_BANK_RATE);
            float next = (float) clamp(cur + step, -AIRCRAFT_LAND_BANK_MAX, AIRCRAFT_LAND_BANK_MAX);
            if (Math.abs(next - cur) > 1.0E-4f) {
                mSetRoll.invoke(mount, next);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 把高度拉向 {@code dy=0}（dy = 目标高度 − 机身 y，**正 = 目标在头顶**）。
     * <p>执行器是"**写俯仰角**"（不是直接写 {@code deltaMovement.y}）：后者被引擎每拍的阻尼乘掉、
     * 只能抵消下沉；前者（沿视线的推力竖直分量）才是引擎每拍真正重新给的竖直力。完整推导见方法体。
     * <p>控制律是**串级**，**负 XRot = 抬头**：
     * <pre>
     *   高差 dy →（外环，{@link #AIRCRAFT_VY_PER_BLOCK}，限幅 maxVy）→ 期望竖直速度 →（内环，{@link #AIRCRAFT_PITCH_PER_VY}，限幅 -{@link #AIRCRAFT_PITCH_MAX_UP} ~ +{@link #AIRCRAFT_PITCH_MAX_DOWN}）→ 目标俯仰角 </pre> 高差越大 ⇒ 期望竖直速度越大 ⇒ 抬头角越大，所以她**真的会为了追主人/敌人的高度而抬头**； 竖直速度一跟上，内环误差归零、自动回正（恒速逼近、不过冲）。 <p>{@code maxVy} 由调用方给：巡航与地形避险 0.30、降落下降段 0.20、接地段 0.10 （见 {@link #AIRCRAFT_VY_CRUISE_MAX} / {@link #AIRCRAFT_VY_AVOID_MAX} 与降落那几个常量）。
     */
    private static void aircraftHoldAltitude(Entity mount, double dy, double maxVy) {
        aircraftHoldAltitude(mount, dy, maxVy, AIRCRAFT_PITCH_MAX_UP, AIRCRAFT_PITCH_MAX_DOWN, 1.0);
    }

    /** 降落姿态：参考 maid-frontline 把进近/接地俯仰夹在「抬头 5° / 低头 7°」，不再大角度压机头。 */
    private static void aircraftHoldAltitudeLanding(Entity mount, double dy, double maxVy) {
        aircraftHoldAltitude(mount, dy, maxVy, AIRCRAFT_LAND_PITCH_UP, AIRCRAFT_LAND_PITCH_DOWN, 0.45);
    }

    private static void aircraftHoldAltitude(Entity mount, double dy, double maxVy,
            double pitchUp, double pitchDown, double mouseMax) {
        try {
            // ① 【早期内部七百八十三·根因】高度改走**引擎自己的俯仰通道**。
            //  782 之前这里只写 {@code deltaMovement.y}（每拍最多 ±{@link #AIRCRAFT_VY_STEP}）。
            //  实机日志（06:20 段）揭穿了那条路的天花板：目标高差恒为 {@code +41} 格，
            //  而她每拍的 {@code 竖直速度=0.00}——每拍写进去的 +0.12 被引擎当拍抹平，于是她
            //  只能"刚好抵消下沉"、永远贴在净空线下方一大截。
            //  为什么会被抹平：固定翼的竖直速度不是我们攒的，而是引擎每拍**重新算**出来的
            //  （反编译 {@code aircraftEngine}）：先 {@code deltaMovement *= f}（:707，f 由阻力×
            //  速度平方决定，可低到 0.01），再加**升力**（:877，∝ 速度）与**沿视线的推力** （:879，{@code 0.047*power*speedRate}），最后 baseTick 末尾扣重力 0.06（:3953）。 我们写进 deltaMovement 的冲量落在 :707 那一次乘法**之前**，于是被整拍乘掉—— 加的力是"存量"，而引擎要的是"每拍重新给的力"。 唯一每拍重新给、且不被抹掉的竖直来源就是**沿视线的推力**：把机头抬起 θ， 竖直分量 {@code 0.047*power*speedRate*sin θ} 每拍都有。这正是引擎自己 {@code aircraftLoiter:1333-1338} 定高度的办法（它也用 {@code setXRot}/{@code mouseY}）， 也正是我们起飞档 {@code setXRot(-25)} 能真的离地的原因。 控制律 = **串级**（位置 → 速度 → 俯仰），负 XRot = 抬头（起飞档同一约定）： 外环：高差 dy → 期望竖直速度（复用巡航的 VY_PER_BLOCK，限幅 maxVy）； 内环：竖直速度误差 → 目标俯仰角。先限速再控角 ⇒ 恒速逼近、不冲过头。 实机表现就是"高差一直挂着、竖直速度恒 0.00、越飞越低"。本拍的两条修正都在 下面几行里：① 内环输出改写成"目标 XRot"（**负 = 抬头**），不再是"正 = 抬头" 的自定义角；② 增益 12 → 80、限幅 12/8 → 30/12、步进 0.30 → 1.0。 详见 {@link #AIRCRAFT_PITCH_PER_VY} 的说明。
            Vec3 dm = mount.getDeltaMovement();
            double vy = dm.y;
            double desiredVy = clamp(dy * AIRCRAFT_VY_PER_BLOCK, -maxVy, maxVy);
            double errV = desiredVy - vy;
            // 想爬（errV>0）⇒ 目标俯仰角为**负**（负 XRot = 抬头，与起飞档 / 引擎 loiter 同约定）。
            // 【早期内部七百八十四】783 这里写的是 +errV*K（= 想爬却压低头），把整个回路变成正反馈。
            double wantXrot = clamp(-errV * AIRCRAFT_PITCH_PER_VY,
                    -pitchUp, pitchDown);
            float cur = mount.getXRot();
            float stepPitch = (float) clamp(wantXrot - cur, -AIRCRAFT_PITCH_STEP, AIRCRAFT_PITCH_STEP);
            if (Math.abs(stepPitch) > 1.0E-4f) {
                mount.setXRot(cur + stepPitch);
            }
            // ② 俯仰的鼠标 Y 通道**同号**叠加（负 = 抬头）。它同时**关掉引擎的自动整平**
            //    （那一条只在 {@code |mouseY|<0.001} 时才跑），否则它会把我们写的角往回压。
            double mY = clamp(-errV * AIRCRAFT_MOUSE_PER_VY, -mouseMax, mouseMax);
            if (Math.abs(mY) < 0.02 && Math.abs(wantXrot) > 0.5) {
                mY = Math.signum(wantXrot) * 0.02;   // 必须大于自动整平那道 0.001 门限
            }
            mSetMouseY(mount, (float) mY);
            // ③ 竖直速度**微调**（低速/接地段阻尼接近 0.96，这一项有效；高速时被阻尼抹掉，无害）。
            //    它的量级小、只做阻尼，主升力仍来自 ①。
            double step = clamp(errV, -AIRCRAFT_VY_STEP, AIRCRAFT_VY_STEP);
            mount.setDeltaMovement(dm.x, clamp(dm.y + step, -0.30, 0.30), dm.z);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /* ======================================================================================
     * 做法（只作用于固定翼 AIRCRAFT 这一档）：
     *   ① **在地面** → {@link #stop}（清输入、抹水平速度）＝ 与别的坐骑一样"停住不动"；
     *   ② **在空中** → 规划一条"能落下去的跑道"（条带选址 → 对准进近 → 下滑道 → 接地，见下面「九百一十八」那一区）；
     *      距接地点 {@link #AIRCRAFT_LAND_TOUCH_D} 格内、离地 ≤ {@link #AIRCRAFT_LAND_FLARE_ALT} 格才转"接地段"：压平、收油门、
     *      下沉率压到 ≤ {@link #AIRCRAFT_LAND_VY_MAX} 轻轻接地；八向条带全不合格就原地盘旋等下一轮规划（见 {@link #holdAircraftPattern}）。
     * 为什么不能"关油门让它自己掉"：载具一旦带 crash 标记又被摧毁，载具外模 会把乘客**一次
     * 114514 伤害**打死（反编译 {@code VehicleDestroyUtils.crashPassengers}）；而擦地会置 crash （{@code VehicleMotionUtils.bounceVertical:596}）。所以唯一安全的路是"低速、小下沉率接地"， 让撞击伤害 {@code 18×(v−0.2)²}（{@code 载具实体:6005}）小到不致命；接地后再把 crash 标记清掉（{@link #mSetCrash}），免得留一颗"以后再被打一下就连坐"的雷。 ==================================================================================== */

    /** 落点选址半径（格）——在这个方框内找一块够平的地面。 */
    private static final int AIRCRAFT_LAND_RADIUS = 48;
    /** 选址扫描步长（格）。 */
    private static final int AIRCRAFT_LAND_STEP = 4;
    /** 【早期内部九百二十六】规划好的跑道钉住多久（拍）——6000 拍 = 5 分钟。
     *  旧版跑道规划只活 100 拍（5 秒），一过期就绕着她当前位置重挑，于是「5 秒换一条跑道」，
     *  一条都对准不了（实机日志里三次复飞恰好间隔 5 秒）；她真被带走很远时由
     *  {@link #AIRCRAFT_LAND_PLAN_KEEP_D} 兜底作废。 */
    private static final long AIRCRAFT_LAND_PLAN_KEEP_TICKS = 6000L;
    /** 下降段的目标离地高度（格）。 */
    private static final double AIRCRAFT_LAND_MIN_ALT = 2.0;
    /** 转"接地段"的离地高度（格）。 */
    private static final double AIRCRAFT_LAND_FLARE_ALT = 6.0;
    /** 接地段的目标离地高度（格）。 */
    private static final double AIRCRAFT_LAND_TOUCH_ALT = 1.2;
    /** 下降段 / 接地段的最大下沉率（格/拍）：下降 0.30（≈6 格/秒，
     *  早期内部九百三十五 由 0.20 抬高、配合"先下压"缩短降落）、接地 0.10（≈2 格/秒）。 */
    private static final double AIRCRAFT_LAND_DESCENT_VY_MAX = 0.30;
    private static final double AIRCRAFT_LAND_VY_MAX = 0.10;
    /** 降落期间的怠速推力。 */
    private static final float AIRCRAFT_LAND_IDLE_POWER = 0.08f;
    /** 降落期间每拍的水平速度保留系数（下降段 / 接地段）——越小减速越快。 */
    private static final double AIRCRAFT_LAND_RETAIN = 0.94;
    private static final double AIRCRAFT_LAND_FLARE_RETAIN = 0.88;
    /** 【早期内部九百三十四】降落链路的**硬**限速每拍允许的减速量（格/拍）：0.15 > 引擎每拍给的
     *  速度增量（0.04 那个量级的削量压不住它），于是每拍都把速度真的钳回落，又远小于"一拍急停"。
     *  （旧的 {@link #AIRCRAFT_SPEED_DECEL}=0.04 只用于巡航档。） */
    private static final double AIRCRAFT_LAND_SPEED_STEP = 0.15;
    /* ---------- 【早期内部九百一十八】固定翼降落：跑道条带选址 + 对准进近 + 下滑道 + 复飞 ----------
     * <p>九百一十八之前只有"朝最平的那个点压高度"：代码里的目标高度是常数 {@code groundY + MIN_ALT}（本区上面那段注释当年写的"距离 × 0.30"从没落进代码），于是**不管离落点多远，目标高度都是地面 + 2 格**——离得远时等于一路平飞过去，到了跟前才垂直往下扎。固定翼没有悬停能力，垂直下扎只有两个结局：擦地置 crash（→ 乘客被连坐，见本区顶部），或者速度掉到失速线以下掉下去；实机表现就是"降落很难看、常常落不住"。
     * <p>这里补的是**进近**这件事本身（思路取自另一个让女仆开载具外模载具的模组，代码全部自写）：
     * <p>① **条带选址**：先按 3×3 落差把候选点排序，再对靠前的几个候选点试八向"跑道条带"（{@link #AIRCRAFT_LAND_STRIP_HALF} 格半长 × {@link #AIRCRAFT_LAND_STRIP_HALF_W} 格半宽），要求整条带落差 ≤ {@link #AIRCRAFT_LAND_STRIP_RELIEF}、无悬空、无水面/岩浆；
     * <p>② **对准进近**：以条带方向为跑道中线，追中线前方一点（横向偏了会被拉回中线），前视距离随横向偏离放大——固定翼纯追踪收敛的条件是"转弯半径 < 前视距离的一半"；机头朝反了就改成直接瞄接地点，先把方向拧回来；
     * <p>③ **下滑道**：目标高度 = 接地点 + 距接地点距离 × {@link #AIRCRAFT_LAND_GLIDE_SLOPE}，再上抬到"脚下与去路上的地面 + {@link #AIRCRAFT_LAND_MIN_ALT}"之上防钻地；距离上限 {@link #AIRCRAFT_LAND_GLIDE_MAX_D} 格，免得进近还没开始就得先爬升；
     * <p>④ **进场 / 接地**（九百二十六补）：没对准（横向出走廊或航向差过大）就沿跑道轴线飞出去重建距离（太近/过站/反着飞）或追中线前方一点，**并且一路压机头降高度**（目标 = 下滑道，早期内部九百三十五 起；不再钉在 {@link #AIRCRAFT_LAND_PATTERN_ALT} 之上）；对准了才走下滑道，距接地点 {@link #AIRCRAFT_LAND_TOUCH_D} 格内且降到 {@link #AIRCRAFT_LAND_FLARE_ALT} 以下才压平机翼、收油门轻轻接地。低空歪着撞地这条死路因此在结构上不存在；一条进近航道两分钟都进不了场（够不着、或高度一直压不下来）才拉黑换一条；一条条带都选不出来 → 原地盘旋等下一轮规划（见 {@link #holdAircraftPattern}），绝不交回巡航档。
     * ========================================================================================= */

    /** 进近下滑道斜率（格高 / 格远）：参考 maid-frontline 的 0.12（≈ 6.8°，比 0.18 缓，
     *  入口 160 格外约 19 格高，压得下又不至于俯冲）。 */
    private static final double AIRCRAFT_LAND_GLIDE_SLOPE = 0.12;
    /** 下滑道的参考距离上限（格）：入口在 160～200 格，取 220 让整条进近都有下滑道。 */
    private static final double AIRCRAFT_LAND_GLIDE_MAX_D = 220.0;
    /** 进近段开始收油门的距离（格）：从 120 格起把速度收向 0，太早收会把舵效一起收没。 */
    /** 追中线的前视距离（格）与其上限：中间随横向偏离线性放大。 */
    private static final double AIRCRAFT_LAND_LOOKAHEAD = 24.0;
    private static final double AIRCRAFT_LAND_LOOKAHEAD_MAX = 80.0;
    /** 进场段：进近区最短距离（格）——离接地点近于它又没对准，就先沿跑道轴线飞出去重建距离。 */
    private static final double AIRCRAFT_LAND_OUT_D = 90.0;
    /** 飞出去重建距离的那一段长度（格）：重入瞄准点钉在「接地点外 {@link #AIRCRAFT_LAND_OUT_D} + 它」格的中线点上。
     *  早期内部九百三十五 90 → 60：缩短那段外飞腿，少离主人一截。 */
    private static final double AIRCRAFT_LAND_OUT_LEG = 60.0;
    /** 规划好的跑道允许她漂多远（格）：超过就作废重规划（否则她会掉头飞几百格去落旧跑道）。
     *  <p>早期内部九百二十九：窗口必须装得下进场段几何（重入点在中线外 150 格，转向还有外扩），
     *  旧值 200 一往外飞就踩线 → 每拍作废重建。R1072 起还要从接地点附近掉头飞向 200 格外的
     *  入口（半径上限 120 → 路径最远约 440 格），窗口统一放到 560。
     */
    private static final double AIRCRAFT_LAND_PLAN_KEEP_D = 560.0;
    /** 还没对准时的参考高度（接地点以上格数）：用于「是否太高」判据与进圈目标高度。
     *  早期内部九百三十五 起不再「钉住」——太高也照下滑道往下压。 */
    private static final double AIRCRAFT_LAND_PATTERN_ALT = 24.0;
    /** 「太高」判据的容差（格）：超过 {@link #AIRCRAFT_LAND_PATTERN_ALT} + 它就还算进场段，
     *  但早期内部九百三十五 起也一路下降（不再盘旋降高度）。 */
    private static final double AIRCRAFT_LAND_PATTERN_TOL = 10.0;
    /** 连续这么多拍都进不了场（够不着 / 一直太高）= 这条航道没戏 → 拉黑换一条。2400 拍 = 2 分钟。 */
    private static final long AIRCRAFT_LAND_PATTERN_LIMIT = 2400L;
    /** 近端的横向走廊半宽（格）与航向偏差上限（度）。 */
    private static final double AIRCRAFT_LAND_CORRIDOR = 14.0;
    private static final double AIRCRAFT_LAND_MAX_BEARING = 40.0;
    /** 选跑道方向时的"顺机头"优先角（度）：先只在机头这一侧挑方向，挑不到才放宽到八向。 */
    private static final double AIRCRAFT_LAND_ALIGN_DEG = 45.0;
    /** 航向偏差超过它（度）就当"机头朝反了"：不再追中线，直接瞄接地点把方向拧回来。 */
    private static final double AIRCRAFT_LAND_WRONGWAY_DEG = 90.0;
    /** 距接地点近于这么多格（格）就转"接地段"。 */
    private static final double AIRCRAFT_LAND_TOUCH_D = 12.0;
    /** 【R1071】参考 maid-frontline：没从入口捕获时，接地点前至少还要有这么多格才准进下滑道。 */
    private static final double AIRCRAFT_LAND_APPROACH_ALONG_MIN = 65.0;
    /** 同上：越过接地点或从跑道后方来（before 太大）也算没捕获，回去飞进场航线。 */
    private static final double AIRCRAFT_LAND_APPROACH_ALONG_MAX = 260.0;
    /** 接地段最后收尾的恒定微下沉指令（格）：已经到接地区就别再"保持高度"了，让重力把最后一截收掉。 */
    private static final double AIRCRAFT_LAND_SINK_CMD = 0.4;
    /** 没有可用跑道时的原地盘旋半径（格）——以她侧向 R 格为圆心、追切向点绕圈。 */
    private static final double AIRCRAFT_LAND_HOLD_R = 60.0;
    /** 跑道条带的半长 / 半宽（格）与整条带的落差上限（格）：比起飞助跑道（6.0）略严，因为接地后还要能滚。 */
    private static final int AIRCRAFT_LAND_STRIP_HALF = 24;
    private static final int AIRCRAFT_LAND_STRIP_HALF_W = 4;
    private static final double AIRCRAFT_LAND_STRIP_RELIEF = 5.0;
    /** 条带选址：候选点按"3×3 落差 ×4 + 距离"排序后，最多试这么多个。 */
    private static final int AIRCRAFT_LAND_TRY = 3;
    /** 复飞拉黑这条跑道（候选点 + 方向）的时长（拍）：1200 拍 = 1 分钟。 */
    private static final long AIRCRAFT_LAND_REJECT_TICKS = 1200L;

    /**
     * <h2>为什么需要它（原代码是"注释说 A、代码做 B"）</h2>
     * {@code RideBindManager.drive} 里原本**每拍无条件**调 {@link #resetAircraftLanding}
     * （注释写的是"离开 home 档 → 丢掉缓存"，却没有任何条件）。于是**降落期间**跑道规划每拍被清：
     * {@link #aircraftLandPlan} 每拍重扫 48 格方框（25×25=625 列 × 每列 9 次高度图 ≈ 5600 次查询/拍），
     * 而且跑道会随她移动逐拍改选。
     * <p>心跳让"清缓存"只发生在**从降到不降**的过渡那一次：{@link #aircraftHomeLanding} 每拍 接管时都记一笔，调用方改用 {@link #endAircraftLanding}——它只在"上一拍没接过"时才真清。 时间基准而不是顺序基准，所以与调用方是在清之前还是之后接管无关。
     */
    private static final java.util.Map<UUID, Long> AIRCRAFT_LAND_BEAT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 规划好的跑道（UUID → {接地点x, 接地点y, 接地点z, 方向x, 方向z, 方向序号, 到期gameTime}）。 */
    private static final java.util.Map<UUID, double[]> AIRCRAFT_LAND_PLAN =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 早期内部九百二十九：刚扫过、没挑出跑道的重试时刻（UUID → gameTime）。失败那一档旧版**不缓存**
     * （缓存的是成功），于是每拍重扫整个 625 列方框——R928 日志里每 100 毫秒一条「定跑道」就是
     * 它 + 漂移作废叠出来的。这里给它一个 20 拍（1 秒）的重试间隔。
     */
    private static final java.util.Map<java.util.UUID, Long> AIRCRAFT_LAND_RETRY =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 挑不出跑道的重试间隔（拍）。 */
    private static final long AIRCRAFT_LAND_RETRY_TICKS = 20L;

    /**
     * 早期内部九百二十八：这一场降落里"主人那侧挑不出跑道、已退回以她自己为圆心"的载具。
     * 成功落一次 / 收手即清（{@link #endAircraftLanding} / {@link #resetAircraftLanding}）。
     */
    private static final java.util.Set<java.util.UUID> AIRCRAFT_LAND_SELF_CENTER =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /**
     * 复飞拉黑表（UUID → {候选点 + 方向的打包键 → 到期gameTime}）。
     * <p>只在一次降落会话内有效：{@link #endAircraftLanding} / {@link #resetAircraftLanding} 一并清空，
     * 免得她下次进降落档还记着一分钟前的账。
     */
    private static final java.util.Map<UUID, java.util.Map<Long, Long>> AIRCRAFT_LAND_REJECT =
            new java.util.concurrent.ConcurrentHashMap<>();
    /**
     * 进场计时（UUID → 连续「没对准」的拍数）：判「这条进近航道是不是根本够不着」。
     * 到 {@link #AIRCRAFT_LAND_PATTERN_LIMIT} 就拉黑这条换一条；对准一次即清零。
     */
    private static final java.util.Map<UUID, Long> AIRCRAFT_LAND_PATTERN =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 进场航线（一场降落一份）：按 {@code 接地点+方向} 作键，存一条 Dubins 路径
     * {@code {x,y,z}}。参考 maid-frontline 的 RunwayApproach：先飞到跑道入口
     * （接地点外 160～200 格、高 28 格），入口这条线对准了才压下滑道。
     * 旧版没有这一段，没对准时只朝跑道正前方一点飞，转弯半径一大就永远切不进走廊。
     */
    private static final class LandApproach {
        long planKey = Long.MIN_VALUE;
        long stageStart;
        long plannedAt;
        long nextTryAt;
        int failures;
        /** 【R1071】是否已从跑道入口捕获（捕获后才准进下滑段）。 */
        boolean captured;
        java.util.List<double[]> points = new java.util.ArrayList<>();
    }

    private static final java.util.Map<UUID, LandApproach> AIRCRAFT_LAND_APPROACH =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 这只载具所在世界的 gameTime（拿不到 → 0，此时心跳判据恒"仍在降"，缓存留着最坏只是不刷新）。 */
    private static long gameTimeOf(Entity e) {
        try {
            return e.level().getGameTime();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 0L;
        }
    }

    /** 记一次"本拍仍由降落链路接管"（{@link #aircraftHomeLanding} 的每个接管出口前面的那一笔）。 */
    private static void beatAircraftLanding(Entity mount) {
        try {
            AIRCRAFT_LAND_BEAT.put(mount.getUUID(), gameTimeOf(mount));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 【早期内部七百九十四】上一拍她**没**走降落链路 → 丢掉跑道规划缓存（只在过渡那一次真清）。
     *
     * <p>语义与 {@link #resetAircraftLanding} 不同：那个是"无条件清"，这个是"确认不再降了才清"。
     * {@code RideBindManager.drive} 每拍的开头调它，取代原来那句无条件清。
     */
    public static void endAircraftLanding(Entity mount) {
        try {
            if (mount == null) {
                return;
            }
            UUID id = mount.getUUID();
            Long last = AIRCRAFT_LAND_BEAT.get(id);
            if (last != null && gameTimeOf(mount) - last <= 2L) {
                return; // 两拍内还接管过 → 这一档还在降，缓存留着（免得每拍重扫 625 列）
            }
            if (AIRCRAFT_LAND_PLAN.get(id) != null) {
                logLand(mount, "作废（这一拍不再走降落档）", "丢掉手上的跑道与进场/复飞状态");
            }
            AIRCRAFT_LAND_BEAT.remove(id);
            AIRCRAFT_LAND_PLAN.remove(id);
            AIRCRAFT_LAND_SELF_CENTER.remove(id);
            AIRCRAFT_LAND_RETRY.remove(id);
            AIRCRAFT_LAND_REJECT.remove(id);
            AIRCRAFT_LAND_PATTERN.remove(id);
            AIRCRAFT_LAND_APPROACH.remove(id);
            AIRCRAFT_LAND_SPOT_LEGACY.remove(id);   // 旧链路那两张表同口径清掉
            AIRCRAFT_LAND_SPOT_AT_LEGACY.remove(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 固定翼的"降落一拍"。返回 {@code true} = 本拍已接管（调用方不要再驱动）。
     * <p>只认固定翼（{@link #isAircraftEngine}）；拿不到驱动口 → 返回 {@code false}（交回调用方原口径）。
     * 规划不出跑道 → 不返回 {@code false}（那等于交回巡航档飞走，见下面的注释），而是原地盘旋等下一轮。
     * <p>两处入口共用同一条链路（红线"口径只有一处"）：
     * <ul>
     *   <li><b>home 模式</b>（早期内部七百八十三）——落地就停住不动；</li> <li><b>机上有人且周围没敌人</b>（早期内部七百九十四，{@code RideBindManager} 那一支）—— 玩家坐副驾时不再平飞漂走，而是自己慢慢降落，敌人一出现就照常起飞接敌。</li> </ul>
     */
    public static boolean aircraftHomeLanding(Entity mount, Entity maid) {
        return aircraftHomeLanding(mount, maid, "home 模式");
    }

    /**
     * {@link #aircraftHomeLanding(Entity, Entity)} 的三参版：{@code why} 只进日志，说明这一档
     * 是**谁**触发的（"home 模式" / "机上有人且周围无敌人" / "电量见底"），排查时一眼能分辨。
     */
    public static boolean aircraftHomeLanding(Entity mount, Entity maid, String why) {
        if (mount == null || !isFixedWingEngine(engineType(mount))) {
            return false;
        }
        if (mSetMouseSpeedX == null && mMouseInput == null) {
            return false;
        }
        // 早期内部【拟真降落：开关在「物品 → 骑乘指挥棒」页，R1071 起默认开】关着 = 回到上一个
        // 版本的降落方式（"最平点"那条链路，见 {@link #aircraftHomeLandingLegacy}）；开着 = 本区
        // 下面那条"跑道条带 + 进场航线 + 下滑道"的拟真链路（早期内部九百一十八 起）。
        if (!realisticLanding()) {
            return aircraftHomeLandingLegacy(mount, maid, why);
        }
        beatAircraftLanding(mount);
        try {
            if (mount.onGround()) {
                // ① 已接地 → 与别的坐骑一样停住不动（顺带清 crash 标记，见本区注释）
                resetAircraftLanding(mount);
                clearCrash(mount);
                stop(mount);
                if (mSetPower != null) {
                    try {
                        mSetPower.invoke(mount, 0.0f);   // 贴地怠速，免得一直往前蹭
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                }
                // 早期内部九百三十六【落地后别再往下沉】：接地那一拍起她可能还留着一点向下的竖直速度，
                // 引擎贴地时不管这个分量，机腹会继续往地里钻（"嵌到地里"）。已接地就把向下分量清掉。
                try {
                    Vec3 dmG = mount.getDeltaMovement();
                    if (dmG.y < 0.0) {
                        mount.setDeltaMovement(dmG.x, 0.0, dmG.z);
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
                // 早期内部九百三十八【落地后逐渐收速】：已接地就每拍按硬限速环往 0 收（同接地段口径），
                //   不是一下子抹零——直到完全停住。
                aircraftGovernSpeedHard(mount, 0.0, AIRCRAFT_SPEED_DECEL);
                logLand(mount, "完成", "已接地 → 停住不动（" + why + "）");
                return true;
            }
            // 【早期内部七百八十四】电量见底不再是"刹住不管"，而是照常走完这套安全降落（
            // 「如果骑乘的飞机没电了，那就等于开了 home 模式。也就是说会执行缓慢降落。」）。
            // 怠速推力仍每拍写下去（引擎那条"没电熄火"每拍把它乘 0.995，我们每拍写回）——目的是
            // "受控滑降 + 轻接地"，不是继续巡航。直升机/飞艇那一档仍走 driveFlight 里的
            // brakeVehicleSafely（本方法只服务固定翼，见开头的 isAircraftEngine 闸）。
            boolean fuelDead = outOfFuel(mount);
            if (fuelDead) {
                logLand(mount, "电量见底", "→ 安全降落（" + why + "）");
            }
            // 【早期内部九百一十八】先规划一条"能落下去的跑道"（条带校验 + 对准进近 + 下滑道 + 复飞）。
            // 【早期内部九百二十七】规划不出来（八向条带全不合格）时**一律原地盘旋等下一轮**——旧版只有
            // 汤姆6 这么做，别的固定翼落到下面那条旧"最平点"口径，而那条口径的终点是 return false
            //（交回调用方 = 巡航档）：实机日志「固定翼巡航档 … 距目标=1009 格」一路往外飞，也就是
            //"飞走、一去不复回"；它还只靠鼠标 / 位掩码 / 滚转角三个通道，对 Mob 乘客整段不生效。
            // 盘旋的这 60 格圈子高度不掉、位置不跑，规划出来（或拉黑的条带解禁）就接着进场。
            long landNow = gameTimeOf(mount);
            // 早期内部九百二十九【不在圈内先飞进圈】：跑道圈以**主人**为圆心（见 aircraftLandPlan）。
            // 手上钉着跑道时一律照走（进场段本身就要她飞出圈去重建距离，不能被这条闸抢走）；
            // 没有跑道、人又在圈外时**不找跑道、不进近**——先朝圈心（主人）飞进去，进圈再规划。
            // 旧版这一档没闸：跑道钉在主人脚下、她在两百格开外，那条 180 格的远端腿一飞就把
            // KEEP_D 踩爆 → 每拍重建跑道、方向每拍换 → 实机「直接没有办法降落」。
            if (AIRCRAFT_LAND_PLAN.get(mount.getUUID()) == null && aircraftOutsideLandCircle(mount, maid)) {
                aircraftFlyToCircle(mount, maid, why);
                return true;
            }
            double[] plan = aircraftLandPlan(mount, maid, landNow);
            if (plan != null) {
                return aircraftLandFinal(mount, why, fuelDead, plan, landNow);
            }
            holdAircraftPattern(mount, why, isTomEngine(engineType(mount)), mount.getY());
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        } finally {
            // 【R1073】降落期间每拍强制下压 1 格，直到接地；水平运动仍由上面各段接管。
            try {
                if (!mount.onGround()) {
                    aircraftForceDescent(mount);
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
        }
    }

    /**
     * 【早期内部九百一十八】固定翼降落的"进场 + 对准 + 下滑道 + 接地"一拍（跑道规划见 {@link #aircraftLandPlan}）。
     * <p>【早期内部九百二十六】补了"进场段"：没对准或还太高时**先不往下降着冲**——绕圈降高度 / 沿跑道轴线
     * 飞出去重建距离 / 追中线捕获，高度钉在 {@link #AIRCRAFT_LAND_PATTERN_ALT} 之上；对准且低到
     * pattern 高度才开始走下滑道。旧版没有这一段，复飞就是"拉起 + 拉黑 + 换跑道"（见方法体注释）。
     * <p>几何口径：把她的位置投影到跑道坐标系——{@code s} = 沿跑道坐标（正 = 已过接地点）、
     * {@code cross} = 横向偏离。本拍仍由降落链路接管（返回 {@code true}）；来龙去脉见本区顶部那段。
     */
    private static boolean aircraftLandFinal(Entity mount, String why, boolean fuelDead,
                                             double[] plan, long now) {
        double tdX = plan[0];
        double tdY = plan[1];
        double tdZ = plan[2];
        double dirX = plan[3];
        double dirZ = plan[4];
        double px = mount.getX();
        double pz = mount.getZ();
        double s = (px - tdX) * dirX + (pz - tdZ) * dirZ;            // 沿跑道坐标（正 = 已过接地点）
        double before = -s;                                         // 正 = 还在接地点这一侧（进近区）
        double cross = (px - tdX) * (-dirZ) + (pz - tdZ) * dirX;     // 横向偏离（只看绝对值）
        boolean tom = isTomEngine(engineType(mount));                // 汤姆6：控制通道只能直写
        float runwayYaw = (float) (Math.toDegrees(Math.atan2(dirZ, dirX)) - 90.0);
        float hdgErr = wrapDegrees(runwayYaw - mount.getYRot());
        double aboveRunway = mount.getY() - tdY;
        double look = clamp(Math.abs(cross) * 1.5, AIRCRAFT_LAND_LOOKAHEAD, AIRCRAFT_LAND_LOOKAHEAD_MAX);
        // 早期内部九百二十六【没对准、或者还太高 → 都不许一边降高度一边往场里冲】。对准判据 = 横向进
        // 走廊 + 航向差在上限内；旧的"近端没对准 → 复飞 + 拉黑 + 换跑道"整段由此删掉：她本来就贴着
        // 跑道、机头朝反（实机日志 航向误差=168度 距接地点=0格），而每条新跑道 5 秒就被拉黑，三条
        // 候选点用完 → plan 为 null → 交回巡航档飞走。黑名单只留给"一条跑道两分钟都进不了场"。
        LandApproach la = AIRCRAFT_LAND_APPROACH.get(mount.getUUID());
        boolean captured = la != null && la.captured;
        // 【R1071】参考 maid-frontline：下滑段只能从跑道入口捕获后进入。接地点就在脚下
        // （超平坦地形常见）时 before≈0，旧判据会当场判"已对准"而垂直下沉；这里要求没
        // 捕获时接地点前至少还有 65 格，否则一律先飞进场航线到入口再回来。
        if (Math.abs(cross) > AIRCRAFT_LAND_CORRIDOR || Math.abs(hdgErr) > AIRCRAFT_LAND_MAX_BEARING
                || aboveRunway > AIRCRAFT_LAND_PATTERN_ALT + AIRCRAFT_LAND_PATTERN_TOL
                || (!captured && (before < AIRCRAFT_LAND_APPROACH_ALONG_MIN
                        || before > AIRCRAFT_LAND_APPROACH_ALONG_MAX))) {
            aircraftLoiterOff(mount);
            // 【R1067】参考 maid-frontline：没对准时先走 Dubins 进场航线到跑道入口，
            // 不再直接朝跑道正前方一点飞（转弯半径一大就永远切不进走廊）。
            if (aircraftFollowApproach(mount, plan, now)) {
                return true;
            }
            long patternFor = AIRCRAFT_LAND_PATTERN.merge(mount.getUUID(), 1L, Long::sum);
            if (patternFor >= AIRCRAFT_LAND_PATTERN_LIMIT) {
                AIRCRAFT_LAND_PATTERN.remove(mount.getUUID());
                aircraftLandReject(mount, plan, now);
                com.maidsmart.tool.PromaidLog.log("模组坐骑", describeKind(mount)
                        + " 固定翼降落·换跑道（" + why + "）这条进近航道两分钟都没能进场 → 拉黑换一条"
                        + " 距接地点=" + (long) Math.abs(before) + "格"
                        + " 横向=" + (long) Math.abs(cross) + "格"
                        + " 航向误差=" + (long) Math.abs(hdgErr) + "度"
                        + " 离地=" + fmt2(aboveRunway) + "格");
                return true;
            }
            // 早期内部九百三十五【先下压 · 删掉"太高就盘旋降高度"】：旧版这一段把"太高"单独拦去绕圈，
            // 实机要十几秒、且中途飞离主人很远。现在太高也**直接走下面的"压机头降高度"**——速度
            // 已被九百三十四 钳到 0.80，"降率追不上航程"那条老顾虑不再成立。
            // 早期内部九百三十七【删掉"飞出去重建距离"】：旧版没对准就朝"接地点外 OUT_D+OUT_LEG 格"的固定
            //   点飞出去掉头，实机（汤姆6）就是"总是要先飞得特别远"。滑翔/固定翼要的是**顺着原来的航迹
            //   一路压机头往下**（开发者口径），不再外飞——直接追接地点前方一点（与对准段同一纯追踪），
            //   配合下滑道与速度环，落点自然收在接地点一带。
            double aimS = s + look;
            float aimErr = wrapDegrees((float) (Math.toDegrees(Math.atan2(
                    tdZ + dirZ * aimS - pz, tdX + dirX * aimS - px)) - 90.0) - mount.getYRot());
            if (tom) {
                forceHeadingOnto(mount, aimErr);
            } else {
                mSetMouseX(mount, clamp(aimErr, -AIRCRAFT_YAW_CMD, AIRCRAFT_YAW_CMD));
                aircraftBankLanding(mount, aimErr);
            }
            aircraftPowerAtLeast(mount, AIRCRAFT_MIN_CRUISE_POWER);
            if (!tom) {
                aircraftGovernSpeed(mount, AIRCRAFT_CRUISE_SPEED);
            }
            // 早期内部九百三十四【硬限速】：没对准这一段也必须真的把速度压到巡航值，否则转弯半径
            // 一百多格、她永远转不进走廊（见 aircraftGovernSpeedHard 的推导）。
            aircraftGovernSpeedHard(mount, AIRCRAFT_CRUISE_SPEED, AIRCRAFT_LAND_SPEED_STEP);
            // 早期内部九百三十五【先下压】：没对准也照样压机头降高度——目标 = 下滑道本身（与进近段同
            // 一公式），地形净空线在下面兜底。于是从点 home 那一拍起她就一路往下压。
            double glideY = tdY + clamp(Math.max(before, 0.0), 0.0, AIRCRAFT_LAND_GLIDE_MAX_D)
                    * AIRCRAFT_LAND_GLIDE_SLOPE;
            if (!captured) {
                // 【R1071】还没从入口捕获：复飞/进场途中不低于进场高度，别在接地点头顶往下扎。
                glideY = Math.max(glideY, tdY + AIRCRAFT_LAND_PATTERN_ALT);
            }
            // 早期内部九百三十六【只降不抬】：飞出去重建距离时 before 变大、下滑道目标随之抬高——旧版
            //   max(下滑道, 净空线) 会把她"抬"回去追下滑道（实机 7.4 → 15.6 又升回去）。这里再夹一道
            //   "不高于当前高度"：低于下滑道就保持，绝不为了追下滑道往回爬（净空线仍可抬升＝防撞）。
            double targetY = Math.max(Math.min(glideY, mount.getY()), aircraftLandFloor(mount));
            double pdy = targetY - mount.getY();
            aircraftHoldAltitudeLanding(mount, pdy,
                    pdy > 0.0 ? AIRCRAFT_VY_CRUISE_MAX : AIRCRAFT_LAND_DESCENT_VY_MAX);
            logLand(mount, "进场（" + why + "）", "还没对准 → 飞出去重新对正"
                    + (fuelDead ? " 电量见底" : "")
                    + " 距接地点=" + (long) Math.abs(before) + "格"
                    + " 横向=" + (long) Math.abs(cross) + "格"
                    + " 航向误差=" + (long) Math.abs(hdgErr) + "度"
                    + " 离地=" + fmt2(aboveRunway) + "格"
                    + " 竖直速度=" + fmt2(verticalSpeed(mount)));
            return true;
        }
        AIRCRAFT_LAND_PATTERN.remove(mount.getUUID());                 // 对准了 → 进场计时清零
        if (la == null) {
            la = AIRCRAFT_LAND_APPROACH.computeIfAbsent(mount.getUUID(), k -> new LandApproach());
        }
        // 【R1073】已经进入对齐下滑段 → 记成已捕获，别在 65 格处再触发一次复飞。
        la.captured = true;
        if (la != null) {
            la.points.clear();   // 已进入下滑段，进场航线作废（下次没对准再重规划）
        }
        // 对准了才走这一段：追中线前方一点（横向偏了会被拉回中线；前视距离随横向偏离放大——
        // 固定翼纯追踪收敛的条件是「转弯半径 < 前视距离的一半」）。
        double aimS = s + look;
        float aimErr = wrapDegrees((float) (Math.toDegrees(Math.atan2(
                tdZ + dirZ * aimS - pz, tdX + dirX * aimS - px)) - 90.0) - mount.getYRot());
        aircraftLoiterOff(mount);
        if (tom) {
            forceHeadingOnto(mount, aimErr);
        } else {
            mSetMouseX(mount, clamp(aimErr, -AIRCRAFT_YAW_CMD, AIRCRAFT_YAW_CMD));
        }
        // 【R1068】参考 maid-frontline 的进近姿态：坡度 ∝ 航向误差、上限 10°，
        // 不再"误差过 25° 就顶满 45°"——后者看着像战斗机急转，不像在落跑道。
        if (!tom) {
            aircraftBankLanding(mount, aimErr);
        }
        // 早期内部九百二十四【接地段必须"又到点、又到底"】。旧口径只按"沿跑道方向进了 TOUCH_D 圈"就
        // 切进接地段（下面的 if 只看 before）。可玩家实测 Tom6 是在【离地 79 格】时进的接地段：
        // 接地段会把油门收到怠速、水平速度收到≈0，而固定翼的升力/舵效 ∝ 速度——速度没了，俯仰
        // 通道就再也压不下去，她就吊在 79 格高、竖直速度 -0.10、"原地不动、永远不降落"（日志
        // 「接地段 距接地点=0格 离地=79.78 竖直速度=-0.10 水平速度=0.00」逐 5 秒重复）。现在加一道
        // 高度闸：只有真降到低空（离地 ≤ FLARE_ALT）才进接地段；还高着就走下面那条进近段
        // （保巡航推力 → 沿下滑道继续下降），到低空再压平、收油、轻接地。
        // 早期内部九百三十七【够低就落】：不再要求"进 TOUCH_D 圈"，只要离地 ≤ FLARE_ALT（或 ≤ TOUCH_ALT+1）就收油门压平接地。
        if (aboveRunway <= AIRCRAFT_LAND_FLARE_ALT
                && (before <= AIRCRAFT_LAND_TOUCH_D || aboveRunway <= AIRCRAFT_LAND_TOUCH_ALT + 1.0)) {
            // 接地段：压平机翼、收油门、把水平速度收到亚音速以下再轻轻接地（撞击伤害 18×(v−0.2)²）
            if (!tom) {
                aircraftBank(mount, 0.0f);
            }
            // 【R1070】接地前不做任何减速：拉平段仍给前进+冲刺位、保住推力环与巡航速度，
            // 真正贴地后才由上面的 onGround 分支把速度逐渐收到 0。
            try {
                mProcessInput.invoke(mount, (short) (0x004 | 0x100));
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
            aircraftPowerAtLeast(mount, AIRCRAFT_MIN_CRUISE_POWER);
            if (!tom) {
                aircraftGovernSpeed(mount, AIRCRAFT_CRUISE_SPEED);
            }
            aircraftGovernSpeedHard(mount, AIRCRAFT_CRUISE_SPEED, AIRCRAFT_LAND_SPEED_STEP);
            // 早期内部九百三十六【别压进土里】：落地高度旧版只认规划里的 tdY —— 可她漂到条带里别处落点时，
            // 脚下真实地面可能与 tdY 差几格（条带允许 ≤ AIRCRAFT_LAND_STRIP_RELIEF 的落差），照 tdY 收
            // 就把机腹压进土里（实机"嵌到地里"）。取 max(规划落点, 脚下滑行道净空线)：既不悬空也不入土。
            double landFloorY = aircraftLandFloor(mount);
            double restY = Math.max(tdY + AIRCRAFT_LAND_TOUCH_ALT,
                    landFloorY == Double.NEGATIVE_INFINITY ? tdY + AIRCRAFT_LAND_TOUCH_ALT : landFloorY);
            if (before <= 0.0) {
                // 已经进了接地区（过站那一点点也算）：仍朝 restY 收最后一截，但绝不再往下钻
                restY = Math.max(restY, mount.getY() - AIRCRAFT_LAND_SINK_CMD);
            }
            aircraftHoldAltitudeLanding(mount, restY - mount.getY(), AIRCRAFT_LAND_VY_MAX);
            logLand(mount, "接地段（" + why + "）", ""
                    + (fuelDead ? " 电量见底" : "")
                    + " 距接地点=" + (long) Math.abs(before) + "格"
                    + " 离地=" + fmt2(aboveRunway) + "格"
                    + " 竖直速度=" + fmt2(verticalSpeed(mount))
                    + " 水平速度=" + fmt2(horizontalSpeed(mount)));
            return true;
        }
        // 进近段：**保巡航推力**（固定翼的升力 ∝ 速度，收了油门既没升力也没舵效），
        // 高度交给下滑道（俯仰通道，见 aircraftHoldAltitude），速度交给速度环只压不拉。
        try {
            mProcessInput.invoke(mount, (short) (0x004 | 0x100));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        aircraftPowerAtLeast(mount, AIRCRAFT_MIN_CRUISE_POWER);
        if (!tom) {
            aircraftGovernSpeed(mount, AIRCRAFT_CRUISE_SPEED);
        }
        // 【R1069】参考 maid-frontline：进近全程保持着陆速度，不做"越近越慢"的距离限速。
        //   旧版把水平速度按 before/120 收到接近 0，最后一段只剩竖直下沉——看起来就是"垂直掉下来"。
        //   真正的降落是带前向速度擦地，贴地后再由 onGround 分支逐渐刹停。
        double landSpeedCap = AIRCRAFT_CRUISE_SPEED;
        aircraftGovernSpeedHard(mount, landSpeedCap, AIRCRAFT_LAND_SPEED_STEP);
        double glideY = tdY + clamp(Math.max(before, 0.0), 0.0, AIRCRAFT_LAND_GLIDE_MAX_D)
                * AIRCRAFT_LAND_GLIDE_SLOPE;
        // 早期内部九百三十六【只降不抬 · 同进场段】：不为了追下滑道往上爬（净空线仍可抬升＝防撞）。
        double targetY = Math.max(Math.min(glideY, mount.getY()), aircraftLandFloor(mount));
        // 早期内部九百二十六：上限提到巡航档那一档——0.20 撑不起 0.10 的下滑道（进近开头还挂着
        // 2~3 格/拍的速度，需要的下沉率比 0.20 大），旧值下她一路高于下滑道、冲过接地点才落地。
        // 接地段仍走 0.10（见上面那个 if），所以最后贴地那一段照旧轻。
        aircraftHoldAltitudeLanding(mount, targetY - mount.getY(), AIRCRAFT_VY_CRUISE_MAX);
        logLand(mount, "进近（" + why + "）", ""
                + (fuelDead ? " 电量见底" : "")
                + " 距接地点=" + (long) Math.abs(before) + "格"
                + " 横向=" + (long) Math.abs(cross) + "格"
                + " 限速=" + fmt2(landSpeedCap)
                + " 离地=" + fmt2(aboveRunway) + "格"
                + " 竖直速度=" + fmt2(verticalSpeed(mount))
                + " 水平速度=" + fmt2(horizontalSpeed(mount)));
        return true;
    }

    /** 早期内部九百二十九：她到**圈心（主人脚下）**的水平距离是否已超出跑道圈（{@link #AIRCRAFT_LAND_RADIUS}）。
     *  主人不在场 / 不同维度（{@link #ownerLandAnchor} 给不出锚点）→ 不拦，交给原口径（以她自己为圆心规划）。 */
    private static boolean aircraftOutsideLandCircle(Entity mount, Entity maid) {
        if (!(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
            return false;
        }
        double[] o = ownerLandAnchor(maid, sl);
        if (o == null) {
            return false;
        }
        double dx = mount.getX() - o[0];
        double dz = mount.getZ() - o[2];
        return dx * dx + dz * dz > (double) AIRCRAFT_LAND_RADIUS * (double) AIRCRAFT_LAND_RADIUS;
    }

    /**
     * 早期内部九百二十九【不在圈内先飞进圈】：朝圈心（主人）飞过去——执行器与巡航 / 跟随档同一套（{@link #aircraftCruise}：航向 + 滚转 + 高度环 + 速度环），
     * 只是目标点换成主人的水平位置、高度按进场高度 {@link #AIRCRAFT_LAND_PATTERN_ALT} 压；进了圈就交回规划 / 进场那条链路。
     * <p>为什么不"交回调用方"（返回 false）：home 档里那一条落到的是"飞行载具悬停"
     * （{@link MaidAirCombat#holdHere}）或直接停住（{@link MaidRideKit#stopNavigation}），都不带她
     * 去主人那边——九百二十六 的"飞走、一去不复返"就是当年把固定翼交给巡航档的结果。
     */
    private static void aircraftFlyToCircle(Entity mount, Entity maid, String why) {
        if (!(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
            return;
        }
        double[] o = ownerLandAnchor(maid, sl);
        if (o == null) {
            return;
        }
        try {
            float err = wrapDegrees((float) (Math.toDegrees(
                    Math.atan2(o[2] - mount.getZ(), o[0] - mount.getX())) - 90.0) - mount.getYRot());
            // 早期内部九百三十六【进圈不再往上抬】：旧版目标 = 主人 + PATTERN_ALT(24)，她比这低就得先爬
            //   上去——明明是来降落的，却被"抬到 24 格再降"（实机 TOM6 进圈 12 秒里 -37.6 → -15.9
            //   一路爬）。现在目标取 min(当前高度, 主人 + 24)：比它高才降过去，比它低就保持——只降不抬；
            //   地形净空也换成**降落档**的 aircraftLandFloor（地面 + LAND_MIN_ALT），不用巡航那 45 格。
            double carrotY = Math.min(mount.getY(), o[1] + AIRCRAFT_LAND_PATTERN_ALT);
            double safeY = Math.max(carrotY, aircraftLandFloor(mount));
            aircraftCruise(mount, engineType(mount), safeY - mount.getY(), err, safeY > carrotY + 0.5);
            // 早期内部九百三十四【硬限速】：进圈这一段也压到巡航值（见 aircraftGovernSpeedHard）。
            aircraftGovernSpeedHard(mount, AIRCRAFT_CRUISE_SPEED, AIRCRAFT_LAND_SPEED_STEP);
            double dx = mount.getX() - o[0];
            double dz = mount.getZ() - o[2];
            logLand(mount, "进圈（" + why + "）", "还没进跑道圈 → 先朝主人飞"
                    + " 距主人=" + (long) Math.sqrt(dx * dx + dz * dz) + "格"
                    + " 高度=" + fmt2(mount.getY()) + "格"
                    + " 竖直速度=" + fmt2(verticalSpeed(mount))
                    + " 水平速度=" + fmt2(horizontalSpeed(mount)));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }
    /**
     * 【早期内部九百二十六】等待 / 降高度盘旋：以「她当前位置往侧向 {@link #AIRCRAFT_LAND_HOLD_R} 格」为
     * 圆心，追切向瞄准点绕圈（起步就与机头相切，不会有折角），高度拉向 {@code targetY}（传"她当前
     * 高度"=原地等下一轮规划；传"接地点 + {@link #AIRCRAFT_LAND_PATTERN_ALT}"=盘旋降高度），速度交回
     * 巡航档。用它取代汤姆6 那条 {@code return false}：交回巡航档 = 她掉头飞去主人那边（实机表现
     * 就是「飞走、一去不复回」）。盘旋方向按 UUID 定死，免得来回翻。
     */
    private static void holdAircraftPattern(Entity mount, String why, boolean tom, double targetY) {
        try {
            aircraftLoiterOff(mount);
            float yaw = mount.getYRot();
            double fx = -Math.sin(Math.toRadians(yaw));
            double fz = Math.cos(Math.toRadians(yaw));
            int dir = (mount.getUUID().hashCode() & 1) == 0 ? 1 : -1;
            double cx = mount.getX() - fz * AIRCRAFT_LAND_HOLD_R * dir;
            double cz = mount.getZ() + fx * AIRCRAFT_LAND_HOLD_R * dir;
            double ux = (mount.getX() - cx) / AIRCRAFT_LAND_HOLD_R;
            double uz = (mount.getZ() - cz) / AIRCRAFT_LAND_HOLD_R;
            double tx = cx + (dir > 0 ? -uz : uz) * AIRCRAFT_LAND_HOLD_R;
            double tz = cz + (dir > 0 ? ux : -ux) * AIRCRAFT_LAND_HOLD_R;
            float aimErr = wrapDegrees((float) (Math.toDegrees(
                    Math.atan2(tz - mount.getZ(), tx - mount.getX())) - 90.0) - yaw);
            if (tom) {
                forceHeadingOnto(mount, aimErr);
            } else {
                mSetMouseX(mount, clamp(aimErr, -AIRCRAFT_YAW_CMD, AIRCRAFT_YAW_CMD));
                short bits = 0;
                // 【R1078】与巡航档同口径：能直写滚转就不借左右位（见 aircraftCruise）。
                if (mSetRoll == null || mGetRoll == null) {
                    if (Math.abs(aimErr) > AIRCRAFT_BANK_ERR) {
                        bits |= (aimErr > 0) ? (short) 0x002 : (short) 0x001;
                    }
                } else {
                    aircraftBankLanding(mount, aimErr);
                }
                try {
                    mProcessInput.invoke(mount, bits);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            aircraftPowerAtLeast(mount, AIRCRAFT_MIN_CRUISE_POWER);
            if (!tom) {
                aircraftGovernSpeed(mount, AIRCRAFT_CRUISE_SPEED);
            }
            // 早期内部九百三十四【硬限速】：盘旋降高度这一段同样压到巡航值（见 aircraftGovernSpeedHard）。
            aircraftGovernSpeedHard(mount, AIRCRAFT_CRUISE_SPEED, AIRCRAFT_LAND_SPEED_STEP);
            double floor = aircraftLandFloor(mount);
            double holdY = Math.max(targetY, floor + AIRCRAFT_LAND_MIN_ALT);
            double hdy = holdY - mount.getY();
            aircraftHoldAltitude(mount, hdy, hdy > 0.0 ? AIRCRAFT_VY_CRUISE_MAX : AIRCRAFT_LAND_DESCENT_VY_MAX);
            logLand(mount, "盘旋（" + why + "）", "绕圈等：高度拉向 " + fmt2(targetY) + " 格"
                    + " 当前高度=" + fmt2(mount.getY()) + "格"
                    + " 竖直速度=" + fmt2(verticalSpeed(mount))
                    + " 水平速度=" + fmt2(horizontalSpeed(mount)));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 进场航线跟随（参考 maid-frontline 的 RunwayApproach）：把飞机沿着一条 Dubins 路径送到
     * 跑道入口（接地点外 {@code range} 格、高 28 格）。到入口附近且航向/高度都对上 → 返回
     * false，交给下面的对准/下滑段；规划失败则退回旧口径（朝跑道正前方飞）。
     */
    private static boolean aircraftFollowApproach(Entity mount, double[] plan, long now) {
        try {
            if (!(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
                return false;
            }
            UUID id = mount.getUUID();
            double tdX = plan[0];
            double tdY = plan[1];
            double tdZ = plan[2];
            double dirX = plan[3];
            double dirZ = plan[4];
            int dirIdx = (int) plan[5];
            long key = rejectKey(net.minecraft.util.Mth.floor(tdX), net.minecraft.util.Mth.floor(tdZ), dirIdx);
            LandApproach a = AIRCRAFT_LAND_APPROACH.computeIfAbsent(id, k -> new LandApproach());
            double speed = horizontalSpeed(mount);
            // 固定翼转弯半径：参考实现按 v / 角速度算，最小 65 格；这里用速度线性估计并夹住。
            double radius = clamp(speed * 80.0, 60.0, 120.0);
            double range = clamp(radius * 1.5, 160.0, 200.0);
            double entryAlt = tdY + Math.max(28.0, range * 0.10);
            double ex = tdX - dirX * range;
            double ez = tdZ - dirZ * range;
            if (a.planKey != key) {
                a.points.clear();
                a.planKey = key;
                a.stageStart = now;
                a.nextTryAt = 0L;
                a.failures = 0;
                a.captured = false;
            }
            // 参考实现的 stage 超时：同一条跑道 90 秒还进不了入口 → 拉黑换一条。
            if (now - a.stageStart > 1800L) {
                aircraftLandReject(mount, plan, now);
                return true;
            }
            if (a.points.isEmpty() && now >= a.nextTryAt) {
                a.points = planLandingApproach(mount, sl, ex, ez, entryAlt, dirIdx, radius);
                a.captured = false;   // 重新规划 = 重新从入口进
                a.plannedAt = now;
                if (a.points.isEmpty()) {
                    a.nextTryAt = now + 20L;
                    if (++a.failures >= 3) {
                        a.failures = 0;
                        aircraftLandReject(mount, plan, now);
                        return true;
                    }
                    return false;
                }
                a.failures = 0;
                logLand(mount, "进场航线", "入口=(" + (long) ex + "," + (long) entryAlt + "," + (long) ez
                        + ") 航点数=" + a.points.size() + " 转弯半径=" + (long) radius + "格");
            }
            if (a.points.isEmpty()) {
                return false;
            }
            // 【R1072】进场航线本身可能六百多格（掉头 + 进近），0.8 格/拍要飞七百多拍；
            //   旧版 240 拍就作废重规划 → 掉头永远飞不完、每 12 秒从头开始。与 stage 超时同口径。
            if (now - a.plannedAt > 1800L) {
                a.points.clear();
                a.captured = false;
                a.nextTryAt = now + 20L;
                return false;
            }
            // 丢弃已经飞过的点（到达半径随速度放大，避免高速时在点上打转）
            double arrival = Math.max(12.0, speed * 7.0);
            while (a.points.size() > 1) {
                double[] p = a.points.get(0);
                double dx = mount.getX() - p[0];
                double dy = mount.getY() - p[1];
                double dz = mount.getZ() - p[2];
                if (dx * dx + dy * dy + dz * dz >= arrival * arrival) {
                    break;
                }
                a.points.remove(0);
            }
            float runwayYaw = (float) (Math.toDegrees(Math.atan2(dirZ, dirX)) - 90.0);
            float hdgErr = wrapDegrees(runwayYaw - mount.getYRot());
            double dEntry = Math.hypot(mount.getX() - ex, mount.getZ() - ez);
            if (dEntry < 25.0 && Math.abs(hdgErr) < 20.0 && Math.abs(mount.getY() - entryAlt) < 12.0) {
                a.points.clear();   // 从入口捕获 → 才准进下滑段（R1071）
                a.captured = true;
                a.plannedAt = now;
                return false;
            }
            int look = Math.max(1, (int) Math.ceil(speed * 2.0));
            double[] aim = a.points.get(Math.min(look, a.points.size() - 1));
            float aimErr = wrapDegrees((float) (Math.toDegrees(Math.atan2(
                    aim[2] - mount.getZ(), aim[0] - mount.getX())) - 90.0) - mount.getYRot());
            boolean tom = isTomEngine(engineType(mount));
            if (tom) {
                forceHeadingOnto(mount, aimErr);
            } else {
                mSetMouseX(mount, clamp(aimErr, -AIRCRAFT_YAW_CMD, AIRCRAFT_YAW_CMD));
                aircraftBankLanding(mount, aimErr);
            }
            try {
                mProcessInput.invoke(mount, (short) (0x004 | 0x100));
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
            aircraftPowerAtLeast(mount, AIRCRAFT_MIN_CRUISE_POWER);
            if (!tom) {
                aircraftGovernSpeed(mount, AIRCRAFT_CRUISE_SPEED);
            }
            aircraftGovernSpeedHard(mount, AIRCRAFT_CRUISE_SPEED, AIRCRAFT_LAND_SPEED_STEP);
            double targetY = Math.max(aim[1], aircraftLandFloor(mount));
            aircraftHoldAltitudeLanding(mount, targetY - mount.getY(), AIRCRAFT_VY_CRUISE_MAX);
            logLand(mount, "进场航线", "入口距=" + (long) dEntry + "格 航向误差=" + (long) Math.abs(hdgErr)
                    + "度 目标高=" + fmt2(aim[1]) + " 距接地点=" + fmt2(Math.hypot(mount.getX() - tdX, mount.getZ() - tdZ)) + "格");
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 规划一条从当前位置到跑道入口的 Dubins 路径。四个候选里取最短且前 10 个航点所在区块
     * 已加载的那条；高度从当前高度线性降到入口高度，并按地形净空逐点抬高。富余高度先绕圈。
     */
    private static java.util.List<double[]> planLandingApproach(Entity mount,
            net.minecraft.server.level.ServerLevel sl, double ex, double ez, double entryAlt,
            int dirIdx, double radius) {
        try {
            double vx = mount.getDeltaMovement().x;
            double vz = mount.getDeltaMovement().z;
            double speed = Math.hypot(vx, vz);
            double heading;
            if (speed < 0.5) {
                float yaw = mount.getYRot();
                heading = Math.atan2(Math.cos(Math.toRadians(yaw)), -Math.sin(Math.toRadians(yaw)));
            } else {
                heading = Math.atan2(vz, vx);
            }
            // 【R1072】跑道方向 = (-sin(yaw), cos(yaw))（yaw 0 = +Z）；Dubins 的角度约定是
            // atan2(dz, dx)，所以入口切向必须是 atan2(cos, -sin)。旧版写反成 atan2(-sin, cos)，
            // 入口航向差 90°~180°，进场航线会绕到跑道外圈越飞越远、永远捕获不了。
            double endHeading = Math.atan2(Math.cos(Math.toRadians(dirIdx * 45.0)),
                    -Math.sin(Math.toRadians(dirIdx * 45.0)));
            int holds = (int) Math.ceil((mount.getY() - entryAlt - 10.0) * Math.max(speed, 0.4)
                    / 0.25 / (Math.PI * 2.0 * radius));
            holds = Math.max(0, Math.min(3, holds));
            java.util.List<double[]> best = null;
            int bestSize = Integer.MAX_VALUE;
            for (int option = 0; option < 4; option++) {
                java.util.List<double[]> raw = dubinsPoints(mount.getX(), mount.getZ(), heading,
                        ex, ez, endHeading, radius, 8.0, holds, option);
                if (raw == null || raw.size() < 2 || raw.size() >= bestSize) {
                    continue;
                }
                if (!landingPathLoaded(sl, raw, 10)) {
                    continue;
                }
                best = raw;
                bestSize = raw.size();
            }
            java.util.ArrayList<double[]> out = new java.util.ArrayList<>();
            if (best == null) {
                return out;
            }
            int n = best.size();
            for (int i = 0; i < n; i++) {
                double[] p = best.get(i);
                double t = n <= 1 ? 1.0 : (double) i / (double) (n - 1);
                double y = mount.getY() + (entryAlt - mount.getY()) * t;
                int g = groundAt(sl, net.minecraft.util.Mth.floor(p[0]), net.minecraft.util.Mth.floor(p[1]));
                if (g != Integer.MIN_VALUE) {
                    y = Math.max(y, g + AIRCRAFT_TERRAIN_CLEAR + 4.0);
                }
                out.add(new double[]{p[0], y, p[1]});
            }
            return out;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return new java.util.ArrayList<>();
        }
    }

    /** 前 {@code n} 个航点周围 {@code span} 格内的区块是否都已加载（未加载 → 这条路要等）。 */
    private static boolean landingPathLoaded(net.minecraft.server.level.ServerLevel sl,
            java.util.List<double[]> pts, int n) {
        try {
            int span = 8;
            int end = Math.min(n, pts.size());
            for (int i = 1; i < end; i++) {
                double[] p = pts.get(i);
                for (double dx : new double[]{-span, span}) {
                    for (double dz : new double[]{-span, span}) {
                        if (!sl.isLoaded(net.minecraft.core.BlockPos.containing(
                                p[0] + dx, 64.0, p[1] + dz))) {
                            return false;
                        }
                    }
                }
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** Dubins 曲线四种解里取第 {@code option} 短的一条；返回 {@code {x,z,heading,curvature}} 航点。 */
    private static java.util.List<double[]> dubinsPoints(double x, double z, double heading,
            double endX, double endZ, double endHeading, double radius, double spacing,
            int holdCircles, int option) {
        double theta = Math.atan2(endZ - z, endX - x);
        double d = Math.hypot(endX - x, endZ - z) / radius;
        double a = dubinsPositive(heading - theta);
        double b = dubinsPositive(endHeading - theta);
        double sa = Math.sin(a);
        double sb = Math.sin(b);
        double ca = Math.cos(a);
        double cb = Math.cos(b);
        double ab = Math.cos(a - b);
        java.util.List<double[]> sols = new java.util.ArrayList<>();
        double squared;
        if ((squared = 2.0 + d * d - 2.0 * ab + 2.0 * d * (sa - sb)) >= 0.0) {
            double phi = Math.atan2(cb - ca, d + sa - sb);
            sols.add(new double[]{Math.sqrt(squared), dubinsPositive(-a + phi),
                    dubinsPositive(b - phi), 0.0});
        }
        if ((squared = 2.0 + d * d - 2.0 * ab + 2.0 * d * (sb - sa)) >= 0.0) {
            double phi = Math.atan2(ca - cb, d - sa + sb);
            sols.add(new double[]{Math.sqrt(squared), dubinsPositive(a - phi),
                    dubinsPositive(-b + phi), 1.0});
        }
        if ((squared = -2.0 + d * d + 2.0 * ab + 2.0 * d * (sa + sb)) >= 0.0) {
            double p = Math.sqrt(squared);
            double phi = Math.atan2(-ca - cb, d + sa + sb) - Math.atan2(-2.0, p);
            sols.add(new double[]{p, dubinsPositive(-a + phi), dubinsPositive(-b + phi), 2.0});
        }
        if ((squared = d * d - 2.0 + 2.0 * ab - 2.0 * d * (sa + sb)) >= 0.0) {
            double p = Math.sqrt(squared);
            double phi = Math.atan2(ca + cb, d - sa - sb) - Math.atan2(2.0, p);
            sols.add(new double[]{p, dubinsPositive(a - phi), dubinsPositive(b - phi), 3.0});
        }
        if (sols.isEmpty()) {
            return new java.util.ArrayList<>();
        }
        sols.sort((u, v) -> Double.compare(u[0], v[0]));
        double[] best = sols.get(option % sols.size());
        String modes = switch ((int) best[3]) {
            case 0 -> "LSL";
            case 1 -> "RSR";
            case 2 -> "LSR";
            default -> "RSL";
        };
        java.util.List<double[]> pts = new java.util.ArrayList<>();
        pts.add(new double[]{x, z, heading, 0.0});
        if (holdCircles > 0) {
            for (int i = 0; i < holdCircles; i++) {
                dubinsAppend(pts, modes.charAt(0), Math.PI * 2.0 * radius, radius, spacing);
            }
        }
        dubinsAppend(pts, modes.charAt(0), best[1] * radius, radius, spacing);
        dubinsAppend(pts, modes.charAt(1), best[0] * radius, radius, spacing);
        dubinsAppend(pts, modes.charAt(2), best[2] * radius, radius, spacing);
        return pts;
    }

    private static void dubinsAppend(java.util.List<double[]> pts, char mode, double length,
            double radius, double spacing) {
        int count = Math.max(1, (int) Math.ceil(length / spacing));
        double step = length / count;
        double k = mode == 'L' ? 1.0 / radius : (mode == 'R' ? -1.0 / radius : 0.0);
        for (int i = 0; i < count; i++) {
            double[] at = pts.get(pts.size() - 1);
            double angle = at[2] + k * step;
            double nx = k == 0.0 ? at[0] + step * Math.cos(angle)
                    : at[0] + (Math.sin(angle) - Math.sin(at[2])) / k;
            double nz = k == 0.0 ? at[1] + step * Math.sin(angle)
                    : at[1] + (-Math.cos(angle) + Math.cos(at[2])) / k;
            pts.add(new double[]{nx, nz, angle, k});
        }
    }

    private static double dubinsPositive(double x) {
        return (x % (Math.PI * 2.0) + Math.PI * 2.0) % (Math.PI * 2.0);
    }

    /**
     * 进近段的地面下限（格）：脚下那一列 + 沿**机头方向**前方三列的地面高度取最大，再加
     * {@link #AIRCRAFT_LAND_MIN_ALT}。下滑道在跑道前方本该是净空，但进近那一段可能压着一座山
     * ——没有这条线时，下滑道就变成"照着坡往山里扎"。取不到 → 负无穷（不设约束）。
     */
    private static double aircraftLandFloor(Entity mount) {
        if (!(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
            return Double.NEGATIVE_INFINITY;
        }
        double px = mount.getX();
        double pz = mount.getZ();
        double best = groundAt(sl, net.minecraft.util.Mth.floor(px), net.minecraft.util.Mth.floor(pz));
        double len = clamp(horizontalSpeed(mount) * AIRCRAFT_LAND_LOOKAHEAD,
                AIRCRAFT_LAND_LOOKAHEAD, AIRCRAFT_LAND_LOOKAHEAD_MAX);
        float yaw = mount.getYRot();
        double vx = -Math.sin(Math.toRadians(yaw));
        double vz = Math.cos(Math.toRadians(yaw));
        for (int i = 1; i <= 3; i++) {
            double d = len * i / 3.0;
            best = Math.max(best, groundAt(sl, net.minecraft.util.Mth.floor(px + vx * d), net.minecraft.util.Mth.floor(pz + vz * d)));
        }
        return best == Integer.MIN_VALUE ? Double.NEGATIVE_INFINITY : best + AIRCRAFT_LAND_MIN_ALT;
    }

    /**
     * 【早期内部九百一十八】规划一条能落下去的跑道（缓存 {@link #AIRCRAFT_LAND_PLAN_KEEP_TICKS} 拍；漂太远见 {@link #AIRCRAFT_LAND_PLAN_KEEP_D} 作废）：
     * 候选点按"3×3 落差 ×4 + 到圆心距离"排序，靠前 {@link #AIRCRAFT_LAND_TRY} 个试八向条带（{@link #stripRelief}），
     * 落差 ≤ {@link #AIRCRAFT_LAND_STRIP_RELIEF} 且无悬空/水/岩浆者胜出，全不合格 → {@code null}（原地盘旋等下一轮）。
     * <p>【早期内部九百二十八·落点认主人】圆心优先取<b>主人脚下</b>（旧版取她自己 → 实机"降下来了、可离主人几十上百
     * 格"）；主人那侧挑不出条带（屋里/山里/跨维度/没主人）→ 下一轮退回她自己（{@link #AIRCRAFT_LAND_SELF_CENTER} 标记）。
     * @return {@code {接地点x, 接地点y, 接地点z, 方向x, 方向z, 方向序号, 到期gameTime}}
     */
    private static double[] aircraftLandPlan(Entity mount, Entity maid, long now) {
        if (!(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
            return null;
        }
        UUID id = mount.getUUID();
        double[] cached = AIRCRAFT_LAND_PLAN.get(id);
        if (cached != null && now <= cached[6]) {
            // 早期内部九百二十六：一场降落钉同一条跑道（旧版 100 拍就作废，5 秒换一条，一条都对准不了）。
            double ddx = mount.getX() - cached[0];
            double ddz = mount.getZ() - cached[2];
            if (ddx * ddx + ddz * ddz <= AIRCRAFT_LAND_PLAN_KEEP_D * AIRCRAFT_LAND_PLAN_KEEP_D) {
                return cached;
            }
            logLand(mount, "跑道作废（漂出钉住窗口）", "距接地点=" + (long) Math.sqrt(ddx * ddx + ddz * ddz)
                    + "格 > 窗口=" + (long) AIRCRAFT_LAND_PLAN_KEEP_D + "格 → 重规划");
        }
        if (AIRCRAFT_LAND_PLAN.size() > 256) {
            AIRCRAFT_LAND_PLAN.clear();
        }
        Long retryAt = AIRCRAFT_LAND_RETRY.get(id);
        if (retryAt != null && now < retryAt) {
            logLand(mount, "规划退避（1 秒内不重扫）", "剩余=" + (retryAt - now) + " 拍");
            return null;   // 这一框刚扫过、挑不出跑道 → 到点前不再重扫
        }
        // 早期内部九百二十八【落点认主人】：圆心先取主人脚下；主人那侧挑不出条带 → 下一轮退回她自己
        //（AIRCRAFT_LAND_SELF_CENTER 标记，成功落一次即清）。
        double[] ownerAnchor = ownerLandAnchor(maid, sl);
        boolean tryOwner = ownerAnchor != null && !AIRCRAFT_LAND_SELF_CENTER.contains(id);
        int cx = net.minecraft.util.Mth.floor(tryOwner ? ownerAnchor[0] : mount.getX());
        int cz = net.minecraft.util.Mth.floor(tryOwner ? ownerAnchor[2] : mount.getZ());
        int minY = sl.getMinBuildHeight();
        java.util.List<double[]> cands = new java.util.ArrayList<>();
        for (int ox = -AIRCRAFT_LAND_RADIUS; ox <= AIRCRAFT_LAND_RADIUS; ox += AIRCRAFT_LAND_STEP) {
            for (int oz = -AIRCRAFT_LAND_RADIUS; oz <= AIRCRAFT_LAND_RADIUS; oz += AIRCRAFT_LAND_STEP) {
                int x = cx + ox;
                int z = cz + oz;
                int h = groundAt(sl, x, z);
                int relief = relief3x3(sl, x, z);
                // 高度图在未加载区块给的是"世界底面"那个数 → 那不是平地、是没数据，必须剔掉
                if (h == Integer.MIN_VALUE || h <= minY + 1 || relief == Integer.MIN_VALUE) {
                    continue;
                }
                double d = Math.sqrt((double) ox * ox + (double) oz * oz);
                cands.add(new double[]{x, z, h, relief * 4.0 + d});
            }
        }
        cands.sort((a, b) -> Double.compare(a[3], b[3]));
        java.util.Map<Long, Long> black = AIRCRAFT_LAND_REJECT.get(id);
        // 早期内部九百二十七【顺着头选跑道】：先只在"与她当前机头相差 ≤ AIRCRAFT_LAND_ALIGN_DEG 度"的朝向里
        // 挑，挑得到就直接用——旧版只按落差最小选方向，常常选中"她背后那条"，于是她得先拐一个 180°
        // 大弯；固定翼的转弯半径 r ≈ v/0.0298 格（2.5 格/拍时 ≈ 84 格），实机上就是"围着机场绕、越绕
        // 越远，最后交回巡航档飞走"。机头那几个朝向真跑不过去（落差超标 / 刚复飞拉黑）才放宽到八向。
        float headingNow = mount.getYRot();
        int tries = Math.min(AIRCRAFT_LAND_TRY, cands.size());
        for (int ci = 0; ci < tries; ci++) {
            double[] c = cands.get(ci);
            int bx = (int) c[0];
            int bz = (int) c[1];
            int bestI = -1;
            double bestRelief = Double.MAX_VALUE;
            for (int pass = 0; pass < 2 && bestI < 0; pass++) {
                for (int i = 0; i < 8; i++) {
                    double yaw = i * 45.0;
                    if (pass == 0 && Math.abs(wrapDegrees((float) (yaw - headingNow))) > AIRCRAFT_LAND_ALIGN_DEG) {
                        continue;
                    }
                    if (black != null) {
                        Long until = black.get(rejectKey(bx, bz, i));
                        if (until != null && now < until) {
                            continue;   // 这条跑道上刚复飞过 → 换个方向
                        }
                    }
                    double relief = stripRelief(sl, bx, bz,
                            -Math.sin(Math.toRadians(yaw)), Math.cos(Math.toRadians(yaw)));
                    if (relief < bestRelief) {
                        bestRelief = relief;
                        bestI = i;
                    }
                }
                if (bestI >= 0 && bestRelief > AIRCRAFT_LAND_STRIP_RELIEF) {
                    bestI = -1;                 // 机头这一侧没有合格的条带 → 放宽到八向再来一遍
                    bestRelief = Double.MAX_VALUE;
                }
            }
            if (bestI >= 0 && bestRelief <= AIRCRAFT_LAND_STRIP_RELIEF) {
                double yaw = bestI * 45.0;
                double[] p = new double[]{bx + 0.5, c[2], bz + 0.5,
                        -Math.sin(Math.toRadians(yaw)), Math.cos(Math.toRadians(yaw)),
                        bestI, now + AIRCRAFT_LAND_PLAN_KEEP_TICKS};
                if (tryOwner) {
                    AIRCRAFT_LAND_SELF_CENTER.remove(id);               // 主人那侧落成了 → 标记清掉
            AIRCRAFT_LAND_RETRY.remove(id);
                }
                AIRCRAFT_LAND_RETRY.remove(id);   // 挑出来了 → 重试闸清掉
                AIRCRAFT_LAND_PLAN.put(id, p);
                logLand(mount, "定跑道", " 接地点=(" + (long) p[0] + "," + (long) p[1] + ","
                        + (long) p[2] + ") 方向=" + (long) (bestI * 45) + "度"
                        + (ownerAnchor == null ? "（没主人：以她自己为圆心）"
                        : " 距主人=" + (long) Math.sqrt((p[0] - ownerAnchor[0]) * (p[0] - ownerAnchor[0])
                        + (p[2] - ownerAnchor[2]) * (p[2] - ownerAnchor[2])) + "格"));
                return p;
            }
        }
        if (tryOwner) {
            AIRCRAFT_LAND_SELF_CENTER.add(id);   // 主人那侧没跑道 → 下一轮退回以她自己为圆心（老口径）
        }
        logLand(mount, tryOwner ? "规划失败（主人那一侧挑不出跑道）" : "规划失败（以她自己为圆心也挑不出跑道）",
                "候选点=" + cands.size() + " 条带半长=" + AIRCRAFT_LAND_STRIP_HALF
                        + "格 落差上限=" + fmt2(AIRCRAFT_LAND_STRIP_RELIEF) + "格");
        AIRCRAFT_LAND_RETRY.put(id, now + AIRCRAFT_LAND_RETRY_TICKS);   // 早期内部九百二十九：失败也节流
        return null;
    }

    /** 早期内部九百二十八：跑道圆心的"主人锚点"——主人与她在同一维度时返回 {@code {x,y,z}}，否则 null。 */
    private static double[] ownerLandAnchor(Entity maid, net.minecraft.server.level.ServerLevel sl) {
        try {
            if (maid instanceof EntityMaid em) {
                net.minecraft.world.entity.LivingEntity o = em.getOwner();
                if (o != null && o.level() == sl) {
                    return new double[]{o.getX(), o.getY(), o.getZ()};
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return null;
    }

    /**
     * 一条跑道条带的落差（整条带内地面高度的 max−min）；任一处不可用就直接否决、返回
     * {@code Double.MAX_VALUE}：高度图取不到（悬空 / 未加载）或那一列是水面 / 岩浆
     * （{@link #isLandingFluid}）。横向按 {@link #AIRCRAFT_LAND_STEP} 取几列。
     */
    private static double stripRelief(net.minecraft.server.level.ServerLevel sl, int bx, int bz,
                                      double hx, double hz) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int d = -AIRCRAFT_LAND_STRIP_HALF; d <= AIRCRAFT_LAND_STRIP_HALF; d += 2) {
            for (int w = -AIRCRAFT_LAND_STRIP_HALF_W; w <= AIRCRAFT_LAND_STRIP_HALF_W; w += 2) {
                int x = net.minecraft.util.Mth.floor(bx + hx * d - hz * w);
                int z = net.minecraft.util.Mth.floor(bz + hz * d + hx * w);
                int g = groundAt(sl, x, z);
                if (g == Integer.MIN_VALUE || isLandingFluid(sl, x, g, z)) {
                    return Double.MAX_VALUE;
                }
                min = Math.min(min, g);
                max = Math.max(max, g);
            }
        }
        return max - min;
    }

    /**
     * 这一列能不能落：地表那一格与它下面那一格里只要有一个是水 / 岩浆就算不能落。
     * <p>为什么单拎出来：湖面是**平的**，落差判据拦不住它，而固定翼落水会当场置 crash（见本区顶部）。
     * 世界高度图（MOTION_BLOCKING）把水也算作阻挡，所以水面就落在地表那一格。
     */
    private static boolean isLandingFluid(net.minecraft.server.level.ServerLevel sl,
                                          int x, int g, int z) {
        return landingFluidAt(sl, x, g, z) || landingFluidAt(sl, x, g - 1, z);
    }

    /** 这一格是不是水或岩浆（读不到 → 不算，宁可漏判也不误杀）。 */
    private static boolean landingFluidAt(net.minecraft.server.level.ServerLevel sl,
                                          int x, int y, int z) {
        try {
            net.minecraft.world.level.material.FluidState fs =
                    sl.getBlockState(new net.minecraft.core.BlockPos(x, y, z)).getFluidState();
            return fs.is(net.minecraft.tags.FluidTags.WATER) || fs.is(net.minecraft.tags.FluidTags.LAVA);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 复飞拉黑表的键：候选点（4 格粒度）+ 方向序号打包进一个 long。 */
    private static long rejectKey(int bx, int bz, int i) {
        return (((long) (bx >> 2) & 0xFFFFFFL) << 40)
                | (((long) (bz >> 2) & 0xFFFFFFL) << 16)
                | ((long) i & 0xFL);
    }

    /**
     * 拉黑一条进近航道（候选点 + 方向）{@link #AIRCRAFT_LAND_REJECT_TICKS} 拍，并作废本拍规划——
     * 下一拍 {@link #aircraftLandPlan} 就改选别的方向或别的候选点。
     * <p>早期内部九百二十六：只有「一条跑道两分钟都进不了场」（够不着、或高度一直压不下来）才走这里；
     * 普通的没对准只走进场段，不再拉黑（旧版每次复飞都拉黑一条，三条候选点用完就彻底没跑道了 →
     * 交回巡航档飞走）。
     */
    private static void aircraftLandReject(Entity mount, double[] plan, long now) {
        try {
            UUID id = mount.getUUID();
            AIRCRAFT_LAND_REJECT.computeIfAbsent(id, k -> new java.util.HashMap<>())
                    .put(rejectKey(net.minecraft.util.Mth.floor(plan[0]), net.minecraft.util.Mth.floor(plan[2]), (int) plan[5]),
                            now + AIRCRAFT_LAND_REJECT_TICKS);
            logLand(mount, "拉黑跑道（两分钟进不了场）", "接地点=(" + (long) plan[0] + "," + (long) plan[1]
                    + "," + (long) plan[2] + ") 方向=" + ((int) plan[5] * 45) + "度 → 换一条");
            AIRCRAFT_LAND_PLAN.remove(id);
            AIRCRAFT_LAND_SELF_CENTER.remove(id);
            AIRCRAFT_LAND_RETRY.remove(id);
            AIRCRAFT_LAND_APPROACH.remove(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }


    /**
     * 【R1073】开发者口径：降落期间每拍强制下压 1 格，直到接地。
     * <p>只改竖直位移，水平操控、航向、速度、姿态一概不动；俯仰/升力压不动高度时由这一手兜底。
     */
    private static void aircraftForceDescent(Entity mount) {
        mount.move(net.minecraft.world.entity.MoverType.SELF,
                new net.minecraft.world.phys.Vec3(0.0, -1.0, 0.0));
    }

    /** 拟真降落开着吗（读不到 → 开：R1071 起固定翼默认走参考模组的进场/下滑链路）。 */
    private static boolean realisticLanding() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_REALISTIC_LANDING.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return true;
        }
    }

    /* ======================================================================================
     * 【早期内部 · 上一个版本的降落方式】——「拟真降落」关着时整段走这里（从上一个版本原样搬回，
     * 只把两个后来被拟真链路改过值的常量与两张缓存表改名为 *_LEGACY，行为一字不差）：扫一块
     * 「够平」的地面当落点（3×3 落差 ×4 + 距离打分），机头朝它：远时按受控下沉率往下压、进到
     * {@link #AIRCRAFT_LAND_FLARE_ALT} 格内就压平机翼、收油门、轻接地；找不到平地 → 返回 false
     * 交回调用方原本口径。
     * ====================================================================================== */

    /** 上一个版本：下降段的最大下沉率（拟真链路把它提到 0.30，旧值 0.20 留在这里）。 */
    private static final double AIRCRAFT_LAND_DESCENT_VY_MAX_LEGACY = 0.20;
    /** 上一个版本：落点选址缓存有效期（拍）——拟真链路把这个名字借去做"规划失败的重试间隔"（20）。 */
    private static final long AIRCRAFT_LAND_SPOT_TTL_LEGACY = 100L;
    /** 上一个版本的落点缓存（UUID → 世界坐标，y = 该列地面高度）。 */
    private static final java.util.Map<java.util.UUID, Vec3> AIRCRAFT_LAND_SPOT_LEGACY =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 上一个版本的落点选址时刻（UUID → gameTime），用来判缓存过期。 */
    private static final java.util.Map<java.util.UUID, Long> AIRCRAFT_LAND_SPOT_AT_LEGACY =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 上一个版本的"降落一拍"：{@link #aircraftHomeLanding} 在「拟真降落」关着时整段交给它
     *（找到平地就落、找不到就 {@code false} 交回调用方）。正文从上一个版本原样搬回。
     */
    private static boolean aircraftHomeLandingLegacy(Entity mount, Entity maid, String why) {
        beatAircraftLanding(mount);
        try {
            if (mount.onGround()) {
                // ① 已接地 → 与别的坐骑一样停住不动（顺带清 crash 标记，见本区注释）
                resetAircraftLanding(mount);
                clearCrash(mount);
                stop(mount);
                if (mSetPower != null) {
                    try {
                        mSetPower.invoke(mount, 0.0f);   // 贴地怠速，免得一直往前蹭
                    } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                }
                logDrive(mount, "固定翼降落完成·旧式：已接地 → 停住不动（" + why + "）");
                return true;
            }
            // 【早期内部七百八十四】电量见底不再是"刹住不管"，而是照常走完这套安全降落（
            // 「如果骑乘的飞机没电了，那就等于开了 home 模式。也就是说会执行缓慢降落。」）。
            // 怠速推力仍每拍写下去（引擎那条"没电熄火"每拍把它乘 0.995，我们每拍写回）——目的是
            // "受控滑降 + 轻接地"，不是继续巡航。直升机/飞艇那一档仍走 driveFlight 里的
            // brakeVehicleSafely（本方法只服务固定翼，见开头的 isAircraftEngine 闸）。
            boolean fuelDead = outOfFuel(mount);
            if (fuelDead) {
                logDrive(mount, "固定翼电量见底 → 安全降落（" + why + "）");
            }
            Vec3 spot = landingSpotLegacy(mount);
            if (spot == null) {
                return false;   // 找不到平地：不硬往下扎，交回 home 档原本口径
            }
            double dx = spot.x - mount.getX();
            double dz = spot.z - mount.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            double groundY = spot.y;
            double aboveGround = mount.getY() - groundY;
            // 目标方位角（与 driveVehicle 的算式同口径：yaw 0 = +Z、南；90 = -X、西）
            float err = wrapDegrees((float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0) - mount.getYRot());
            // 引擎自己的 loiter 也会写鼠标/推力，降落期间必须关掉
            aircraftLoiterOff(mount);
            // 航向：朝落点（平地）；偏离大了再借左右位滚转（与巡航同口径）
            mSetMouseX(mount, clamp(err, -AIRCRAFT_YAW_CMD, AIRCRAFT_YAW_CMD));
            short bits = 0;
            // 【R1078】同巡航档：直写滚转可用时不再叠加左右位（否则引擎的 deltaRot 会把滚转积翻）。
            if ((mSetRoll == null || mGetRoll == null) && Math.abs(err) > AIRCRAFT_BANK_ERR) {
                bits |= (err > 0) ? (short) 0x002 : (short) 0x001;
            }
            try {
                mProcessInput.invoke(mount, bits);   // **不给前进/冲刺位**：让阻力把她减速
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
            aircraftBank(mount, err);
            // 收油门到怠速：这是减速的唯一来源。固定翼的升力 ∝ 速度，减速=下沉，
            // 而"受控地下沉"正是降落要的——下沉率由下面的 aircraftHoldAltitude 每拍钉住。
            if (mSetPower != null) {
                try {
                    mSetPower.invoke(mount, AIRCRAFT_LAND_IDLE_POWER);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            boolean flare = aboveGround <= AIRCRAFT_LAND_FLARE_ALT;
            // 额外水平阻尼：光靠引擎阻力（≈0.96/拍）减速太慢，会带着 2.8 格/拍的水平速度
            // 飞出去老远。下降段每拍乘 0.94、接地段乘 0.88 ⇒ 约 2 秒收到亚音速以下，
            // 落点就在附近，接地那一刻的水平速度也小（撞击伤害 18×(v−0.2)² 趋近 0）。
            killHorizontal(mount, flare ? AIRCRAFT_LAND_FLARE_RETAIN : AIRCRAFT_LAND_RETAIN);
            if (flare) {
                // ②b 接地段：压平、最小下沉率
                aircraftBank(mount, 0.0f);
                aircraftHoldAltitude(mount, (groundY + AIRCRAFT_LAND_TOUCH_ALT) - mount.getY(),
                        AIRCRAFT_LAND_VY_MAX);
                logDrive(mount, "固定翼降落·接地段·旧式（" + why + "）"
                        + (fuelDead ? " 电量见底" : "")
                        + " 距落点=" + (long) dist + "格"
                        + " 离地=" + fmt2(aboveGround) + "格"
                        + " 竖直速度=" + fmt2(verticalSpeed(mount))
                        + " 水平速度=" + fmt2(horizontalSpeed(mount)));
                return true;
            }
            // ②a 下降段：保持航向、怠速、按受控下沉率往地面压
            aircraftHoldAltitude(mount, (groundY + AIRCRAFT_LAND_MIN_ALT) - mount.getY(),
                    AIRCRAFT_LAND_DESCENT_VY_MAX_LEGACY);
            logDrive(mount, "固定翼降落·下降·旧式（" + why + "）"
                    + (fuelDead ? " 电量见底" : "")
                    + " 距落点=" + (long) dist + "格"
                    + " 离地=" + fmt2(aboveGround) + "格"
                    + " 竖直速度=" + fmt2(verticalSpeed(mount))
                    + " 水平速度=" + fmt2(horizontalSpeed(mount)));
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 上一个版本：选一块"够平"的地面当落点——扫描 {@link #AIRCRAFT_LAND_RADIUS} 方框、步长
     * {@link #AIRCRAFT_LAND_STEP}，对每列取 3×3 地面落差与到她的水平距离，打分 {@code 落差×4 + 距离}
     * 取最小者，带 {@link #AIRCRAFT_LAND_SPOT_TTL_LEGACY} 拍缓存；全不合格 → {@code null}。
     */
    private static Vec3 landingSpotLegacy(Entity mount) {
        if (!(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
            return null;
        }
        UUID id = mount.getUUID();
        long now = 0L;
        try {
            now = sl.getGameTime();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        Vec3 cached = AIRCRAFT_LAND_SPOT_LEGACY.get(id);
        Long at = AIRCRAFT_LAND_SPOT_AT_LEGACY.get(id);
        if (cached != null && at != null && now - at < AIRCRAFT_LAND_SPOT_TTL_LEGACY) {
            return cached;
        }
        int cx = net.minecraft.util.Mth.floor(mount.getX());
        int cz = net.minecraft.util.Mth.floor(mount.getZ());
        Vec3 best = null;
        double bestScore = Double.MAX_VALUE;
        for (int ox = -AIRCRAFT_LAND_RADIUS; ox <= AIRCRAFT_LAND_RADIUS; ox += AIRCRAFT_LAND_STEP) {
            for (int oz = -AIRCRAFT_LAND_RADIUS; oz <= AIRCRAFT_LAND_RADIUS; oz += AIRCRAFT_LAND_STEP) {
                int x = cx + ox;
                int z = cz + oz;
                int h = groundAt(sl, x, z);
                int relief = relief3x3(sl, x, z);
                if (h == Integer.MIN_VALUE || relief == Integer.MIN_VALUE) {
                    continue;
                }
                double d = Math.sqrt((double) ox * ox + (double) oz * oz);
                double score = relief * 4.0 + d;
                if (score < bestScore) {
                    bestScore = score;
                    best = new Vec3(x + 0.5, h, z + 0.5);
                }
            }
        }
        if (best != null) {
            AIRCRAFT_LAND_SPOT_LEGACY.put(id, best);
            AIRCRAFT_LAND_SPOT_AT_LEGACY.put(id, now);
        }
        return best;
    }

    /** 清掉这只固定翼的降落缓存（离开 home 档 / 落成 / 收手时都要调）。 */
    public static void resetAircraftLanding(Entity mount) {
        try {
            if (mount == null) {
                return;
            }
            UUID id = mount.getUUID();
            AIRCRAFT_LAND_PLAN.remove(id);
            AIRCRAFT_LAND_SELF_CENTER.remove(id);
            AIRCRAFT_LAND_REJECT.remove(id);
            AIRCRAFT_LAND_PATTERN.remove(id);
            AIRCRAFT_LAND_APPROACH.remove(id);
            AIRCRAFT_LAND_SPOT_LEGACY.remove(id);   // 旧链路那两张表一并清（一场降落只走其中一条）
            AIRCRAFT_LAND_SPOT_AT_LEGACY.remove(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 载具被「一键传送」（战术地图 / 召回道具 / 命令）整体搬走后的飞行状态重对齐。
     * <p>下面的表存的都是**世界坐标或旧地形的结论**：降落跑道（最长 6000 拍）、起飞助跑带
     * （40 拍）、地面调头的符号、悬停机头、刹车脉冲、炮弹纠向记录……载具瞬移后它们全部指向
     * 旧位置，驱动会先按旧坐标飞回去、或按旧地形起降——玩家看到的就是「飞行链路彻底混乱」。
     * 这里一次清空，下一拍全部按新位置重新采样。
     * <p>只清**缓存**：链路、电量、当前姿态与速度都不动（瞬移该保留的动量归引擎管）。
     */
    public static void resetAfterTeleport(Entity mount) {
        try {
            if (mount == null) {
                return;
            }
            UUID id = mount.getUUID();
            resetAircraftLanding(mount);
            AIRCRAFT_LAND_BEAT.remove(id);
            AIRCRAFT_LAND_RETRY.remove(id);
            RUNWAY_CACHE.remove(id);
            RUNWAY_REFUSE_AT.remove(id.toString());
            GROUND_LAST.remove(id);
            GROUND_STALL.remove(id);
            GROUND_SIGN.remove(id);
            AVOID_AT.remove(id);
            HOVER_YAW.remove(id);
            BRAKE_PULSE.remove(id);
            AIM_STALL.remove(id);
            LAST_DESIRED.remove(id);
            NOSE_AIM.remove(id);
            AIRCRAFT_CLIMB.remove(id);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 接地后清掉 载具外模 的 crash 标记（拿不到写口 → 什么都不做）。见本区注释。 */
    private static void clearCrash(Entity mount) {
        if (mSetCrash == null) {
            return;
        }
        try {
            mSetCrash.invoke(mount, false);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 这一列的地面高度（世界高度图，与 {@link #columnFloor} 同源）；取不到 → {@code Integer.MIN_VALUE}。 */
    private static int groundAt(net.minecraft.server.level.ServerLevel sl, int x, int z) {
        try {
            return sl.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, x, z);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return Integer.MIN_VALUE;
        }
    }

    /** 3×3 列的地面高度落差（格）；任取不到 → {@code Integer.MIN_VALUE}。 */
    private static int relief3x3(net.minecraft.server.level.ServerLevel sl, int x, int z) {
        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                int h = groundAt(sl, x + dx, z + dz);
                if (h == Integer.MIN_VALUE) {
                    return Integer.MIN_VALUE;
                }
                if (h < min) {
                    min = h;
                }
                if (h > max) {
                    max = h;
                }
            }
        }
        return max - min;
    }

    /**
     * <h2>为什么必须这么做（三次「坠机了」的根因）</h2>
     * 胡萝卜的高度来自**实体**（跟随 = 主人 Y + {@code followAlt}、接敌 = 敌人 Y +
     * {@code requiredAbove}），与地形毫无关系。她巡航在 80 格外的山头上方时，胡萝卜可能
     * 指着一个山谷底（高差 -16），竖直环就会一路把她往山里压——实机日志
     * {@code 竖直速度=-0.18~-0.27 高差=-16 → 坠机了} 正是这个形状。
     * 所以目标高度必须先跟"脚下的地 + 前瞻路径上最高的地"取大者。 <p>净空 {@link #AIRCRAFT_TERRAIN_CLEAR} 只作用在**高度目标**上（姿态/推力照旧）， 所以这是一条与四种引擎共用的"避险抬升"同源、但专门给固定翼的**前瞻版**： {@code vehicleAvoidLift} 只看正前方 8 格（那是给每秒几格的直升机用的）， 对 0.80 格/拍（16 格/秒）的固定翼不够，这里按**速度换算的前瞻距离**扫。 @param carrotY 胡萝卜（主人/敌人 + 各自高度）的高度 @param err     这一拍朝目标的偏航误差（度）——前瞻时"目标那一侧"也要扫，原因见下 @return 安全高度（格）；这一带地面远在下方时原样返回 {@code carrotY}
     */
    private static double aircraftSafeTargetY(Entity mount, double carrotY, float err) {
        try {
            double floor = aircraftTerrainFloor(mount, err);
            return floor == Double.NEGATIVE_INFINITY ? carrotY : Math.max(carrotY, floor);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return carrotY;
        }
    }

    /** 地形净空线（格）：脚下 + 前瞻路径上所有采样列里"最高的地 + CLEAR"；无约束 → 负无穷。 */
    private static double aircraftTerrainFloor(Entity mount, float err) {
        if (!(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
            return Double.NEGATIVE_INFINITY;
        }
        int from = net.minecraft.util.Mth.floor(mount.getY()) + AIRCRAFT_SCAN_UP;
        // ① 脚下那一列（她现在就在这上面）
        double best = columnFloor(sl, mount.getX(), mount.getZ(), from);
        // ② 前瞻：沿"当前行进方向"与"目标方位"各扫 3 列（0.33L / 0.67L / L）
        double len = clamp(horizontalSpeed(mount) * AIRCRAFT_LOOKAHEAD_TICKS,
                AIRCRAFT_LOOKAHEAD_MIN, AIRCRAFT_LOOKAHEAD_MAX);
        double vx = 0.0;
        double vz = 0.0;
        Vec3 dm = mount.getDeltaMovement();
        double h = Math.sqrt(dm.x * dm.x + dm.z * dm.z);
        if (h > 1.0E-3) {
            vx = dm.x / h;
            vz = dm.z / h;
        } else {
            float yaw = mount.getYRot();
            vx = -Math.sin(Math.toRadians(yaw));
            vz = Math.cos(Math.toRadians(yaw));
        }
        for (int i = 1; i <= 3; i++) {
            double d = len * i / 3.0;
            best = Math.max(best, columnFloor(sl, mount.getX() + vx * d, mount.getZ() + vz * d, from));
            // 目标那一侧也要扫：她正在转弯时，去路是"速度方向"与"目标方向"之间那一片，
            // 只扫速度方向的话，转弯内侧的山头会漏掉。方位 = 行进方向再转 err
            // （MC 约定 yaw 0 = +Z、yaw 增大朝 -X，与这里用的 2D 旋转矩阵同式）。
            double rad = Math.toRadians(err);
            double tx = vx * Math.cos(rad) - vz * Math.sin(rad);
            double tz = vx * Math.sin(rad) + vz * Math.cos(rad);
            best = Math.max(best, columnFloor(sl, mount.getX() + tx * d, mount.getZ() + tz * d, from));
        }
        return best;
    }

    /**
     * 某一列的地面净空线：这一列的地表高度 + 1 + CLEAR + 固定翼 ALT_BONUS。
     * <p>【早期内部七百八十一】地表高度改用**世界的高度图**（{@code Heightmap.Types.MOTION_BLOCKING}）——
     * **悄悄消失**，于是她停在"胡萝卜高度"（地面 + 18）而非我们要的"地面上 29 格"。高度图是 O(1)
     * 且**没有深度限制**，正是 载具外模 自己 {@code VehicleMotionUtils.getHeightAboveGround} 用的那一个。
     * 拿不到高度图（未加载的区块等）→ 退回 {@link #surfaceY} 的老口径（行为不变）。
     */
    private static double columnFloor(net.minecraft.server.level.ServerLevel sl,
                                     double x, double z, int from) {
        int bx = net.minecraft.util.Mth.floor(x);
        int bz = net.minecraft.util.Mth.floor(z);
        int g = surfaceY(sl, bx, from, bz);
        try {
            g = sl.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.MOTION_BLOCKING, bx, bz);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        // 【早期内部七百八十一】净空 = CLEAR + 固定翼专属 ALT_BONUS（只这条路用，别处不碰）。
        return g == Integer.MIN_VALUE ? Double.NEGATIVE_INFINITY
                : g + 1.0 + AIRCRAFT_TERRAIN_CLEAR + aircraftAltBonus();
    }

    /**
     * <p><b>为什么需要</b>（反编译 + 实机日志双实证）：引擎自己的 loiter 要**同时**满足
     * {@code !onGround && getEngineStartOver() && getEnergy() > 1024 && !isWreck()}
     * 且车上有乘客、车型是 AIRCRAFT、{@code getLoiterActive()}（baseTick 实证），任何一道没过
     * 它就完全不写俯仰/推力。玩家日志（早期内部七百七十六）里她的 AC-130H 能"跳"起来（起飞那一拍
     * 补的竖直速度），但随后一直贴地 0.5 格/拍地滑行盘旋、目标高差十几格从不下降——就是 loiter
     * 没跑，而旧版只在贴地那一拍给过一次补偿。这里每拍直接拉 {@code deltaMovement.y}： 目标爬升率 = {@code clamp(高差 × 0.06, 0.06, 0.22)}，每拍最多拉 0.06（≥ 重力量级，才顶得住）。 <p><b>为什么不是"把角度抬更高"</b>（）： 抬头角只决定推力/升力分出多少竖直分量，而玩家看到的"飞不起来"的直接量是**爬升率**—— 25° 的抬头角 + 每拍 0.2 格的竖直速度才是真的在爬。窗口一到（爬到位/15 秒超时）就撒手， 交还引擎自己的 loiter（它接管后会写俯仰与推力，与我们同向，不打架）。
     */
    private static void aircraftClimbAssist(Entity mount, double dy) {
        try {
            double want = clamp(dy * 0.06, 0.06, AIRCRAFT_VY_MAX);
            Vec3 dm = mount.getDeltaMovement();
            double step = clamp(want - dm.y, -AIRCRAFT_VY_STEP, AIRCRAFT_VY_STEP);
            mount.setDeltaMovement(dm.x, clamp(dm.y + step, -0.30, 0.30), dm.z);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 固定翼日志用的电量读数（拿不到 → "?"）。 */
    private static String energyText(Entity mount) {
        try {
            if (mGetEnergy == null) {
                return "?";
            }
            return String.valueOf(((Number) mGetEnergy.invoke(mount)).intValue());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return "?";
        }
    }

    /** 固定翼日志用的推力读数（拿不到 → "?"）。 */
    private static String powerText(Entity mount) {
        try {
            if (mGetPower != null) {
                Object p = mGetPower.invoke(mount);
                if (p instanceof Number n) {
                    return fmt2(n.doubleValue());
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return "?";
    }

    /** 【早期内部七百八十】固定翼日志用的滚转读数（度；拿不到 → "?"）——转弯半径就看它。 */
    private static String rollText(Entity mount) {
        try {
            if (mGetRoll != null) {
                Object r = mGetRoll.invoke(mount);
                if (r instanceof Number n) {
                    return String.valueOf(Math.round(n.doubleValue()));
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return "?";
    }

    /**
     * <p>为什么需要：地面推力是 {@code viewVector × 0.047 × power × speedRate}（反编译
     * {@code aircraftEngine:879}），不抬头就没有爬升分量；而引擎自己的俯仰只在空中才写
     * （{@code :801}），地面上写 mouseY 是空操作。所以贴地这一段由我们直接写 {@code XRot}。
     * <p>【早期内部七百七十六·点2】20° → 25°（）；
     * 低于净空线十几到四十格——正是"抬头角不够 ⇒ 推力的竖直分量不够 ⇒ 爬不上去"。
     * 35° 仍在引擎自己的 {@code ClampPitch}（AC-130H 为 40°）以内；别的机型若限得更小， 引擎自己会限位，不会翻车。
     */
    private static final float AIRCRAFT_TAKEOFF_PITCH = 35.0f;

    /**
     * 【早期内部七百四十五·点3】固定翼起飞助跑每拍补的竖直速度（格/拍）。
     *
     * <p>稳态推算（见调用处注释）：地面摩擦 f≈0.497、重力 0.06 ⇒ {@code v ≈ 0.128 格/拍}
     * （≈2.5 格/秒），足够顶掉 {@code onGround()}、又不至于一飞冲天。它只在**贴地**时补，
     * 离地后由 {@link #aircraftClimbAssist}（起飞那一口气）与 {@link #aircraftHoldAltitude}
     * （巡航高度）接力。
     */
    private static final double AIRCRAFT_TAKEOFF_LIFT = 0.25;

    /* ---------- 【早期内部七百七十六·点2 / 七百八十四】固定翼"真的飞起来"：爬升窗口 + 垂直自驾 ---------- */

    /** 爬升窗口（UUID → 到期 gameTime）：窗口内我们接管竖直速度，爬到/超时交还引擎。 */
    private static final java.util.Map<UUID, Long> AIRCRAFT_CLIMB =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 爬升窗口的滑动超时（拍）：15 秒还爬不到位就不再硬接管（避免与引擎无限对拉）。 */
    private static final long AIRCRAFT_CLIMB_WINDOW_TICKS = 300L;
    /** 目标高差缩到这么多格以内就算"爬到了" → 收窗，交还引擎自己的 loiter/PD。 */
    private static final double AIRCRAFT_CLIMB_STOP = 2.0;
    /** 爬升窗口内每拍的最大爬升率（格/拍 ≈ 4.4 格/秒）。 */
    private static final double AIRCRAFT_VY_MAX = 0.22;
    /** 竖直速度每拍最多拉多少（格/拍），必须**显著大于**重力量级（0.06），否则顶不住。
     *  【早期内部七百八十二】原值 0.06 恰好等于重力（载具外模 每拍末尾统一扣 0.06 再整体乘阻尼），
     *  于是竖直通道存在一个**死点**：低速/停滞时升力≈0，写进去的 0.06 被重力整拍抹平 ⇒
     *  她卡在 {@code 竖直速度=0.00}、怎么都不往上升（实机日志 06:10 的
     *  {@code 高差=1→27 竖直速度=0.00 水平速度=0.08} 就是这个形状）。抬到 0.12 后每拍净增
     *  ≈0.06 > 0，能真正爬向目标高度（配合本次把目标抬到地面上 44 格）。 */
    private static final double AIRCRAFT_VY_STEP = 0.12;

    /* ---------- 【早期内部七百八十三 / 七百八十四】固定翼高度环：引擎原生俯仰通道（串级） ---------- */

    /**
     * 高度环内环增益（度 / (格/拍)）：竖直速度差每 0.1 格/拍改多少度俯仰。
     * <p>控制律是**串级**（位置 → 速度 → 俯仰），**负 XRot = 抬头**：
     * <pre>
     *   高差 dy →（外环，{@link #AIRCRAFT_VY_PER_BLOCK}，限幅 maxVy）→ 期望竖直速度
     *          →（内环，本项）→ 目标俯仰角
     * </pre> <p>【早期内部七百八十四·两处修正】783 这一档有两处错，实机日志（10-03 06:20~06:47）里合起来 就是玩家看到的现象——「盘旋飞行的时候没有检测距离主人高度的差值，高度低了以后也不会自己 慢慢抬头把高度抬上去，盘旋圈数多了以后还是会坠机」： <ol> <li><b>符号反了</b>：783 往 {@code XRot} 写的是 {@code +errV*K}、往 {@code mouseY} 写的是 {@code +errV}，而引擎的约定是**负 = 抬头**（引擎自己的 loiter 用 {@code clamp(altError*-0.15)} 写 {@code XRot}、{@code clamp(altError*-0.02)} 写 {@code mouseY}，反编译 {@code aircraftLoiter:1333-1338} 实证）。于是"想爬"时它反而 压低头 —— 一个**正反馈**：越低越低头 ⇒ 越飞越低、最后坠机。</li> <li><b>权限太小</b>：外环限幅后 {@code |errV| ≤ maxVy=0.18}，乘 12 只有 2.2°；再被 {@link #AIRCRAFT_PITCH_MAX_UP} 一夹，实际给的抬头角常年 2~4°。实机日志里 「高差 +2~+40 而 竖直速度 0.00」正是这个形状（对比：起飞档那 25° 一给，竖直速度 立刻到 0.30）。现在增益 12 → 80：{@code errV=0.30} 时给满 24° 抬头。</li> </ol> <p>回路增益复核：竖直速度对俯仰的静态增益约 {@code 0.012 格/拍/度}（实机反推：25°≈0.30）， 位置支路 = {@code 0.08(外环) × 80(内环) × 0.012 ≈ 0.077}，速度支路（{@code -80×vy}）就是 阻尼项 —— 位置支路远小于 1、阻尼又远大于它，所以"能爬但不振荡"。
     */
    private static final double AIRCRAFT_PITCH_PER_VY = 80.0;
    /** 抬头（爬升）角上限（度）。**负 XRot = 抬头**（起飞档 {@code setXRot(-35)} 同一约定）。
     *  【早期内部七百八十四】12° → 30°：12° 在实机里连"抵消下沉"都不够；30° 与起飞档同量级，
     *  仍在 AC-130H 的 {@code ClampPitch=40°} 以内（别的机型更小的话引擎自己会限位）。 */
    private static final double AIRCRAFT_PITCH_MAX_UP = 30.0;
    /** 低头（下降）角上限（度）。【早期内部七百八十四】8° → 12°：要压得住"爬过头"那一下。 */
    private static final double AIRCRAFT_PITCH_MAX_DOWN = 12.0;
    /** 降落姿态（参考 maid-frontline）：进近/接地只允许抬头 5°、低头 7°，不再大角度压机头。 */
    private static final double AIRCRAFT_LAND_PITCH_UP = 5.0;
    private static final double AIRCRAFT_LAND_PITCH_DOWN = 7.0;
    /** 降落滚转上限（度）：参考实现进近/接地只给 ±10°，看起来才是"客机落跑道"而不是战斗机急转。 */
    private static final double AIRCRAFT_LAND_BANK_MAX = 10.0;
    /** 俯仰角每拍最多改多少度（防姿态抖）。【早期内部七百八十四】0.30 → 1.0：0.30°/拍 从 -25° 走回
     *  0° 要 80 多拍（4 秒），大高差时"来不及抬头"。1.0°/拍 ≈ 20°/秒，一个满抬头约 0.6 秒到位。 */
    private static final double AIRCRAFT_PITCH_STEP = 1.0;
    /** 俯仰走 mouseY 通道的系数（**负 = 抬头**，与 XRot 同号约定）。量小是有意的：那条通道是个
     *  **积分器**（引擎每拍把 mouseY 累加进 XRot），给大了等于给回路再加一个积分环节；它的主职
     *  是把引擎"机头自动整平"那道 {@code |mouseY|<0.001} 门限顶开，姿态主体仍由 setXRot 给。
     *  【早期内部七百八十四】符号改回与 XRot 一致（783 是反的，等于在替引擎踩低头）。 */
    private static final double AIRCRAFT_MOUSE_PER_VY = 0.5;

    /* ---------- 【早期内部七百七十五·点3】固定翼定制起飞：验平地 → 加速 → 抬机头 ---------- */

    /** 助跑带长度（格，从机头正前方扫出去）。 */
    private static final int AIRCRAFT_RUNWAY_LEN = 28;
    /** 助跑带半宽（格，左右各扫这么多列）。 */
    private static final int AIRCRAFT_RUNWAY_HALF = 4;
    /** 助跑带允许的最大落差（格）——。 */
    private static final double AIRCRAFT_RUNWAY_MAX_RELIEF = 6.0;
    /**
     * 起飞离地所需的最小水平速度（格/拍）——"加速到一定程度"的"一定程度"。
     * <p>【早期内部七百七十八·点2】原值 0.30 是**远远不够**的（
     * {@code upVec × (1-|n·up|) × speed × (0.008+liftOffset) × LiftSpeed × 襟翼项(≈4)}，
     * 即**升力 ∝ 当前速度**；而每拍重力约 0.06（{@code baseTick} 末尾）。取 AC-130H
     * （LiftSpeed=1.0）代入：速度 0.30 时升力只有 ≈0.01/拍、0.70 时 ≈0.02/拍，
     * **都远小于 0.06**——所以旧版"一到 0.30 就抬机头"等于刚离地就往下掉， 实机日志「固定翼滑跑 水平速度=0.00/0.30」之后立刻「盘旋档 高差=1」正是这个形状。 要升力 ≈ 重力需要 speed ≈ 0.06/(0.032×LiftSpeed) ≈ 1.9（LiftSpeed=1.0）； 这里取 1.20 作为"可以抬机头"的门槛，剩下的差额由 {@link #AIRCRAFT_GROUND_MAX_POWER}（地面满推力 3.0）+ 爬升窗口的竖直自驾一起顶住。
     */
    private static final double AIRCRAFT_TAKEOFF_SPEED = 1.20;

    /**
     * <p>旧版这一档用的是 {@code FLIGHT_HMAX × FLIGHT_SPEED_CAP_SLACK} = 0.75×1.25 = 0.9375
     * ——那是**扫帚/直升机**那套包络。对固定翼是致命的：升力 ∝ 速度，
     * 0.9375 的升力（≈0.03/拍）仍然 < 重力 0.06/拍，等于**上限本身就把飞机锁在"飞不起来"的区间**。
     * 引擎自己的空气阻力（{@code f = 0.96 - 0.0017×R×v²}）会把速度自然收敛，
     * 这里只留一个"防超速"的粗上限（2.6 格/拍 ≈ 52 格/秒）。
     */
    private static final double AIRCRAFT_HMAX = 2.60;

    /**
     * 【早期内部七百七十八·点2】固定翼在地面的最大推力。
     *
     * <p>反编译实证 {@code aircraftEngine:753}：{@code sprintInputDown() || onGround()} 时
     * {@code maxPower = 3}（空中不按冲刺则封顶 1）。助跑阶段直接给它顶到 3，
     * 省掉引擎那条 {@code +0.006×powerAdd}/拍 的缓慢爬升（原地等 15~22 秒才到 3）。
     */
    private static final float AIRCRAFT_GROUND_MAX_POWER = 3.0f;

    /**
     * <p>为什么必须有下限（778 实证）：引擎自己的盘旋会把 {@code power} 收敛到 {@code 0.5~0.9}
     * （反编译 {@code aircraftLoiter:1337}），对应的速度只有 ~0.6 格/拍 → 升力 ≈0.02/拍
     * < 重力 0.06/拍——**盘旋就等于"慢慢往下沉"**。所以每拍给一个推力下限
     * （引擎空中每拍只把多余推力衰减 0.012，压不过我们）。
     * <p>【780】值从 2.40 收回 1.20：779 的 2.40 是按"用推力把速度顶到 2.60"设计的，
     * 而 780 已经把巡航速度**改由速度环直接压到 0.80**（{@link #aircraftGovernSpeed}）， 推力再顶到 2.60 只会被速度环每拍削掉——那是白烧油，也让"急刹感"来自两处对抗。 1.20 的稳态速度在各家阻力系数下都仍是 1.2 格/拍以上（{@code v³ ≈ 16.6×P/R}）， 依然足够让速度环"只压不拉"，同时把多余推力的量级降到 1/4。 <p>空中要让 {@code power} 停在 1 以上，必须**带冲刺位**（引擎 {@code maxPower = sprint||onGround ? 3 : (power>1 ? power−0.012 : 1)}，反编译实证）， 所以巡航档的输入位里始终带着 {@code 0x100}。
     */
    private static final float AIRCRAFT_MIN_CRUISE_POWER = 1.20f;
    /** 助跑带扫描的缓存拍数（2 秒；地面不会两秒一变，且扫描本身是几十次方块查询）。 */
    private static final long AIRCRAFT_RUNWAY_CACHE_TICKS = 40L;

    /** 每台固定翼的助跑带缓存：UUID → {方向yaw, 落差, 到期gameTime, 合格1/不合格0}。 */
    private static final java.util.Map<UUID, double[]> RUNWAY_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * <p>八向各扫一条 {@link #AIRCRAFT_RUNWAY_LEN} 格长 × {@link #AIRCRAFT_RUNWAY_HALF}
     * 格半宽的带子，取每条带内地面高度的 max−min 作为落差；取落差最小的一条。
     * 最小落差超过 {@link #AIRCRAFT_RUNWAY_MAX_RELIEF}（或有整列悬空）→ 返回 {@code null}
     * （调用方报"环境不允许起飞"）。
     * @return {@code {方向yaw, 落差}}；一条都不合格 → null
     */
    private static double[] aircraftRunway(Entity mount) {
        try {
            if (mount == null || !(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
                return null;
            }
            UUID id = mount.getUUID();
            long now = sl.getGameTime();
            double[] c = RUNWAY_CACHE.get(id);
            if (c != null && now <= c[2]) {
                return c[3] > 0.5 ? new double[]{c[0], c[1]} : null;
            }
            if (RUNWAY_CACHE.size() > 256) {
                RUNWAY_CACHE.clear();
            }
            int my = net.minecraft.util.Mth.floor(mount.getY());
            double bestRelief = Double.MAX_VALUE;
            double bestYaw = 0.0;
            for (int i = 0; i < 8; i++) {
                double yaw = i * 45.0;
                double hx = -Math.sin(Math.toRadians(yaw));
                double hz = Math.cos(Math.toRadians(yaw));
                double min = Double.MAX_VALUE, max = -Double.MAX_VALUE;
                int voids = 0;
                for (int d = 2; d <= AIRCRAFT_RUNWAY_LEN; d += 2) {
                    for (int w = -AIRCRAFT_RUNWAY_HALF; w <= AIRCRAFT_RUNWAY_HALF; w++) {
                        int bx = net.minecraft.util.Mth.floor(mount.getX() + hx * d - hz * w);
                        int bz = net.minecraft.util.Mth.floor(mount.getZ() + hz * d + hx * w);
                        int gy = surfaceY(sl, bx, my, bz);
                        if (gy == Integer.MIN_VALUE) {
                            voids++;
                            continue;
                        }
                        min = Math.min(min, gy);
                        max = Math.max(max, gy);
                    }
                }
                if (min == Double.MAX_VALUE) {
                    continue; // 这条带子全悬空
                }
                // 【早期内部一千零五十八】除了"地面平"，还要"前方别顶着树/墙"：沿中心线每 3 格
                // 看机身上方 2~12 格有没有非空气方块（树冠/建筑/山壁）。每挡一处折算 0.8 格
                // 落差惩罚——不改"八向里挑最平"的口径，只在同样平的几条里优先选净空的。
                int obstacles = 0;
                for (int d = 3; d <= AIRCRAFT_RUNWAY_LEN; d += 3) {
                    int bx = net.minecraft.util.Mth.floor(mount.getX() + hx * d);
                    int bz = net.minecraft.util.Mth.floor(mount.getZ() + hz * d);
                    for (int yy = my + 2; yy <= my + 12; yy += 2) {
                        if (!sl.getBlockState(new net.minecraft.core.BlockPos(bx, yy, bz)).isAir()) {
                            obstacles++;
                            break; // 这一列已经算挡了，别重复计
                        }
                    }
                }
                double relief = (max - min) + voids * 0.5 + obstacles * 0.8;
                if (relief < bestRelief) {
                    bestRelief = relief;
                    bestYaw = yaw;
                }
            }
            boolean ok = bestRelief != Double.MAX_VALUE && bestRelief <= AIRCRAFT_RUNWAY_MAX_RELIEF;
            if (!ok) {
                bestRelief = bestRelief == Double.MAX_VALUE ? 99.0 : bestRelief;
            }
            RUNWAY_CACHE.put(id, new double[]{bestYaw, bestRelief, now + AIRCRAFT_RUNWAY_CACHE_TICKS,
                    ok ? 1.0 : 0.0});
            return ok ? new double[]{bestYaw, bestRelief} : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /** 某一列的地面高度（从 {@code fromY+4} 往下最多 40 格找第一格非空气）；找不到（悬空/太高）→ {@code Integer.MIN_VALUE}。 */
    private static int surfaceY(net.minecraft.server.level.ServerLevel sl, int x, int fromY, int z) {
        try {
            net.minecraft.core.BlockPos.MutableBlockPos p = new net.minecraft.core.BlockPos.MutableBlockPos();
            int floor = Math.max(sl.getMinBuildHeight() + 1, fromY + 4 - 40); // 有界向下扫，别把整列世界翻一遍
            for (int y = fromY + 4; y > floor; y--) {
                if (!sl.getBlockState(p.set(x, y, z)).isAir()) {
                    return y;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return Integer.MIN_VALUE;
    }

    /** 起飞被环境拦下时的留痕 + 给主人的一句话（5 秒/车，日志搜「环境不允许起飞」）。 */
    private static void refuseTakeoff(Entity mount, Entity maid) {
        try {
            long now = System.currentTimeMillis();
            String key = mount.getUUID().toString();
            Long last = RUNWAY_REFUSE_AT.get(key);
            if (last != null && now - last < 5000L) {
                return;
            }
            if (RUNWAY_REFUSE_AT.size() > 256) {
                RUNWAY_REFUSE_AT.clear();
            }
            RUNWAY_REFUSE_AT.put(key, now);
            com.maidsmart.tool.PromaidLog.log("环境不允许起飞", describeKind(mount)
                    + " 周围没有落差足够小的助跑地（需要一条 28×9 格、落差 ≤ "
                    + (long) AIRCRAFT_RUNWAY_MAX_RELIEF + " 格的平地）→ 拒绝起飞");
            try {
                if (maid instanceof EntityMaid em
                        && em.getOwner() instanceof net.minecraft.world.entity.player.Player p) {
                    p.displayClientMessage(net.minecraft.network.chat.Component.literal(
                            "[女仆助手] 环境不允许起飞：周围没有足够平整的助跑道（落差要 ≤ "
                                    + (long) AIRCRAFT_RUNWAY_MAX_RELIEF + " 格）"), true);
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 「环境不允许起飞」留痕节流表（车 → 上次毫秒）。 */
    private static final java.util.Map<String, Long> RUNWAY_REFUSE_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 【早期内部七百二十九·点1】实测竖直速度（格/拍）——PD 高度控制的 D 项。
     *
     * <p>直升机的竖直速度**是**引擎每拍用升力积分出来的 {@code deltaMovement.y}（反编译
     * {@code helicopterEngine:686}：{@code deltaMovement.add(getUpVec().scale(propeller*lift*0.66))}），
     * 所以读它就是把"当前正在往上还是往下、多快"拿到手——这正是旧版死区开关缺的那一项。
     * 拿不到 → 0（退化成纯 P，仍比旧版好）。
     */
    private static double verticalSpeed(Entity mount) {
        try {
            if (mount == null) {
                return 0.0;
            }
            return mount.getDeltaMovement().y;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 0.0;
        }
    }

    /**
     * 【早期内部七百二十九·点1】实测水平速度（格/拍）——用来判断"她是不是真的停住了"，
     * 见 {@code parked} 那一段。只取 xz 分量（竖直速度归 {@link #verticalSpeed}）。
     */
    private static double horizontalSpeed(Entity mount) {
        try {
            if (mount == null) {
                return 0.0;
            }
            Vec3 dm = mount.getDeltaMovement();
            return Math.sqrt(dm.x * dm.x + dm.z * dm.z);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 0.0;
        }
    }

    /* ---------- 【早期内部七百七十五·点4】载具环境避险（照搬"移动电路"：不贴地/不撞墙/不钻一格） ---------- */

    /** 载具的最小离地净空（格）——"不贴地"。低于它就把期望高度抬上来。 */
    private static final double VEH_MIN_CLEAR = 3.0;
    /** 前方有方块时一次抬升的格数——"不撞墙 / 不钻一格"（机身三层任一被挡就抬）。 */
    private static final double VEH_AVOID_LIFT = 6.0;
    /** 前方探测距离（格）：机身高度起连续三层都算。 */
    private static final int VEH_PROBE_LEN = 8;
    /** 早期内部九百三十八：竖直往机身上方探这么多层（防高墙探不到顶）。 */
    private static final int VEH_PROBE_UP = 4;
    /** 早期内部九百三十八：单次避险抬升的上限（格）——按障碍高度抬，但也别抬到天上。 */
    private static final double VEH_AVOID_LIFT_MAX = 16.0;

    /**
     * 这一拍该给期望高度加多少"避险抬升"（格）；不需要 → 0。
     * <p>两条判据（与扫帚/滑翔那一套"移动电路"同口径）：
     * <ol>
     *   <li><b>不贴地</b>：从机身往下找地面，净空 &lt; {@link #VEH_MIN_CLEAR} 就抬到净空线
     *       （避免擦地/蹭树冠，也给"投弹安全高度/接敌高度"之外再加一道最低保险）；</li>
     *   <li><b>不撞墙 / 不钻一格</b>：沿**当前水平行进方向**（慢到看不出方向时用机头）探 {@link #VEH_PROBE_LEN} 格，机身高度起三层只要有一格非空气 → 抬 {@link #VEH_AVOID_LIFT} 格从顶上过（不横向绕——载具不像扫帚那样灵活，往上让开是唯一稳的走法）。</li> </ol> 只有"真的在动"（水平速度 &gt; 0.03）才算前方障碍：原地悬停在墙边不该被永久抬升。
     */
    private static double vehicleAvoidLift(Entity mount, double hspeed) {
        try {
            if (mount == null || !(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
                return 0.0;
            }
            double lift = 0.0;
            // ① 不贴地
            int gy = surfaceY(sl, net.minecraft.util.Mth.floor(mount.getX()),
                    net.minecraft.util.Mth.floor(mount.getY()) - 1,
                    net.minecraft.util.Mth.floor(mount.getZ()));
            if (gy != Integer.MIN_VALUE) {
                double clear = mount.getY() - (gy + 1.0);
                if (clear < VEH_MIN_CLEAR) {
                    lift = Math.max(lift, Math.min(VEH_MIN_CLEAR - clear, VEH_AVOID_LIFT));
                }
            }
            // ② 不撞墙 / 不钻一格（只在真在动时判）
            if (hspeed > 0.03) {
                Vec3 dm = mount.getDeltaMovement();
                double len = Math.sqrt(dm.x * dm.x + dm.z * dm.z);
                double hx, hz;
                if (len > 1.0E-4) {
                    hx = dm.x / len;
                    hz = dm.z / len;
                } else {
                    float yaw = mount.getYRot();
                    hx = -Math.sin(Math.toRadians(yaw));
                    hz = Math.cos(Math.toRadians(yaw));
                }
                int by = net.minecraft.util.Mth.floor(mount.getY());
                // 早期内部九百三十八【前瞻按速度加长 + 按障碍高度抬够】：旧版只看正前方 8 格、一次抬 6 格、
                //   且只探机身上方三层——飞得快时她撞上才反应、高墙也探不到顶，看着像"完全不躲障碍"。
                //   现在前瞻 = 8 + 速度×10（封顶 28 格）、竖直探到机身上方 5 层、抬升量取"从障碍顶上过
                //   + 1 格余量"（不足 6 格也抬 6）。过了障碍前瞻自然归 0，她回落到原高度（与扫帚同款）。
                int probe = VEH_PROBE_LEN + (int) Math.min(20.0, hspeed * 10.0);
                for (int d = 1; d <= probe; d++) {
                    int bx = net.minecraft.util.Mth.floor(mount.getX() + hx * d);
                    int bz = net.minecraft.util.Mth.floor(mount.getZ() + hz * d);
                    int topBlock = Integer.MIN_VALUE;
                    for (int up = 0; up <= VEH_PROBE_UP; up++) {
                        if (!sl.getBlockState(new net.minecraft.core.BlockPos(bx, by + up, bz)).isAir()) {
                            topBlock = by + up;
                        }
                    }
                    if (topBlock != Integer.MIN_VALUE) {
                        double need = (topBlock + 2.0) - mount.getY();
                        lift = Math.max(lift, clamp(need, VEH_AVOID_LIFT, VEH_AVOID_LIFT_MAX));
                        break;
                    }
                }
            }
            return lift;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 0.0;
        }
    }

    /** 避险抬升的留痕（5 秒/车，日志搜「载具避险」）。 */
    private static void logAvoid(Entity mount, double lift) {
        try {
            long now = System.currentTimeMillis();
            UUID id = mount.getUUID();
            Long last = AVOID_AT.get(id);
            if (last != null && now - last < 5000L) {
                return;
            }
            if (AVOID_AT.size() > 256) {
                AVOID_AT.clear();
            }
            AVOID_AT.put(id, now);
            com.maidsmart.tool.PromaidLog.log("载具避险", describeKind(mount)
                    + " 贴地/前方有方块 → 期望高度抬升 " + fmt2(lift) + " 格越过");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 载具避险留痕节流表（车 → 上次毫秒）。 */
    private static final java.util.Map<UUID, Long> AVOID_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 【早期内部七百二十九·点1】"停住了"的水平速度阈值（格/拍）——低于它才允许进悬停档。
     * 取 0.05 ≈ 每秒 1 格（直升机巡航速度是每秒 10 格上下的量级），所以这一条只拦住"真在原地"，
     * 不会误判缓慢修正。
     */
    private static final double FLIGHT_PARK_SPEED = 0.05;

    /** 小工具：保留两位（日志用）。 */
    private static String fmt2(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    /**
     * "再飞这么多拍会到哪"，用那个预测落点决定此刻该不该给总距。
     * <p>取值依据：引擎的总距从按下到升力见效要经过
     * {@code power → propellerRot}（{@code lerp(0.18f, …, power)}，{@code :680}）这一层一阶滞后，
     * 时间常数约 1/0.18 ≈ 5.5 拍；再叠加 {@code deltaMovement} 自己一拍的积分——所以提前量取
     * {@code 10} 拍（约半秒）刚好覆盖"给油 → 见效"这条链，既压得住冲过头、又不至于抖。
     */
    private static final double FLIGHT_VY_LEAD = 10.0;

    /**
     * 飞行档的偏航上限（写进鼠标 X 通道的值）。引擎里那一项被 {@code clamp(…, -10, 10)}
     * 卡住，所以这里的量级与玩家推鼠标同一档：取 6 ≈ 中速转向，不至于瞬转画龙。
     * 俯仰同理见 {@link #FLIGHT_PITCH_MAX}。
     */
    private static final float FLIGHT_YAW_MAX = 6.0f;
    /** **固定翼**的前倾/抬头角上限（相对引擎那一项的钳制区间，取保守值）。 */
    private static final float FLIGHT_PITCH_MAX = 0.6f;
    /** 每 1 格高度差给多少俯仰输入（固定翼收敛用）。 */
    private static final float FLIGHT_PITCH_PER_BLOCK = 0.04f;

    /* ---------- 【早期内部七百三十】直升机：速度环 + 玩家量级俯仰 ---------- */

    /**
     * <p>反编译 {@code helicopterEngine:611}：{@code xRot += (onGround?0:1.5) * pitchSpeed *
     * getMouseMoveSpeedY() * propeller}。mi_28 的 {@code pitchSpeed=0.75}、{@code propeller≈power}
     * 悬停时只有 {@code ≈0.1} → 每拍俯仰变化 = {@code 1.125 × mouseY × 0.1}。旧版上限 0.6
     * 只做出 {@code 0.067°/拍 ≈ 1.3°/秒}——**机头根本压不下去**。
     * <p>而玩家推鼠标时这个通道是**个位数**量级（客户端 {@code ClientMouseHandler}：{@code speedY =
     * mouseSensitivity(0.35) × 鼠标位移}，再 lerp 进 {@code lerpSpeedY}），所以取 8 与玩家同档。
     */
    private static final float FLIGHT_HELI_PITCH_MAX = 8.0f;
    /**
     * 【早期内部七百三十·点1】期望水平速度上限（格/拍）——**照搬扫帚那套包络 {@code 0.75}**
     * （{@code MaidBroomDrive.MAX_H_SPEED}，来源是 女仆框架 给玩家驾驶写的 {@code 玩家扫帚控制}），
     * 一分不加。玩家点名"扫帚的移动速度只能照搬原版"。
     */
    private static final double FLIGHT_HMAX = 0.75;
    /**
     * 【R1127】航迹巡逻的连续巡航上限（格/拍）。
     * <p>旧版靠每 0.5 秒一次的"周期急停脉冲"把平均速度压下来，航迹跟得稳但一顿一顿。
     * 现在脉冲在巡航段关掉，改成一个**连续**上限：约 0.42 ≈ 8.4 格/秒。这个速度下
     * 纯追踪的转弯半径与 6~8 格前视匹配，既不停顿，也不会高速切弯后在航线两侧来回摆。
     */
    private static final double FLIGHT_PATROL_HMAX = 0.42;
    /** 每 1 格剩余水平距离给多少期望速度（格/拍）：7.5 格差就吃满 {@link #FLIGHT_HMAX}。 */
    private static final double FLIGHT_SPEED_PER_BLOCK = 0.10;
    /**
     * 【早期内部七百三十·点1】**串级**控制的外环→内环换算：速度误差（格/拍）→ 目标俯仰角（度）。
     *
     * <p>为什么必须串级（数值仿真实证）：先前那版把俯仰写成 {@code k*(期望速度−实际速度) − xRot*回中}，
     * 稳态时 {@code mouseY→0} 意味着 {@code xRot = k*(误差)/回中系数}——**机头角度被误差项与回中项
     * 卡死在 ~13°**，水平速度只能到 0.21 格/拍（不到扫帚的三分之一）。改成"先算目标姿态角、
     * 再用内环把姿态打过去"就没有这个稳态下垂：角度由外环直接指定、内环只负责追上它。
     */
    private static final float FLIGHT_TILT_PER_SPEED = 50.0f;
    /**
     * 巡航最大前倾角（度）。反编译实证水平推力 = {@code 升力 × sin(俯仰角)}
     * （{@code helicopterEngine:686} 的 {@code getUpVec().scale(prop*lift*0.66)}，机头一低就分出
     * 水平分量），而竖直阻尼 {@code f≈0.935} → 稳态 {@code 0.065·v ≈ 0.060·sinθ} → 35° 约对应
     * {@code 0.5 格/拍}（10 格/秒，与扫帚同量级）。
     */
    private static final float FLIGHT_TILT_MAX = 35.0f;
    /** 内环：姿态角误差（度）→ 写进鼠标 Y 通道的量。1° 误差给 0.5，钳到 {@link #FLIGHT_HELI_PITCH_MAX}。 */
    private static final float FLIGHT_TILT_GAIN = 0.5f;
    /**
     * 到达判据（格）：水平距离进这个带就不再前倾，改去对齐高度/悬停。
     * 【早期内部七百二十七·点1】从 6.0 收到 3.0——盘旋半径本身就可能是 3~6 格，旧值等于
     * "还没到盘旋圈就判定到达、不再给前飞输入"，圈会松。
     */
    private static final double FLIGHT_ARRIVE = 3.0;
    /** 高度死区（格，非悬停档）：竖直差进这个带就不动总距。 */
    private static final double FLIGHT_ALT_DEADZONE = 2.0;
    /**
     * <p>0.75 是**目标值**——玩家要"稳稳悬停/同高度盘旋"，死区大了就会在带里晃。
     * <p>【七百二十九 的关键区别】旧版把它当**死区开关**用（差超过 0.75 就一路顶总距到上限），
     * 于是形成极限环（实机日志 {@code 高差=3 → -4 → -1 → 2 → 0 → -4}，永远荡）。本版起这个数
     * 只当**PD 控制器的容差**——`lead = 高差 - 竖直速度 × 提前量` 进这个带才松手，靠 D 项
     * 提前量把过冲吃掉。见 {@code driveFlight} 里那一段。
     */
    private static final double FLIGHT_HOVER_DEADZONE = 0.75;

    /** 写鼠标 X 通道（引擎的偏航/滚转输入）；拿不到方法 → 不动。 */
    private static void mSetMouseX(Entity mount, float v) {
        try {
            if (mSetMouseSpeedX != null) {
                mSetMouseSpeedX.invoke(mount, v);
            } else if (mMouseInput != null) {
                mMouseInput.invoke(mount, (double) v, 0.0d);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 写鼠标 Y 通道（引擎的俯仰输入）；拿不到方法 → 不动。 */
    private static void mSetMouseY(Entity mount, float v) {
        try {
            if (mSetMouseSpeedY != null) {
                mSetMouseSpeedY.invoke(mount, v);
            } else if (mMouseInput != null) {
                mMouseInput.invoke(mount, 0.0d, (double) v);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /* ==================== 早期内部七百三十一·暴力后门 ==================== */

    /**
     * <h2>为什么必须走这个后门</h2>
     * 而 {@code 水平速度=0.83}，下一拍又 {@code 1.82}——发动机的惯性远大于我们那点俯仰权限，
     * 光靠"松油门 + 悬停开关"收不住。
     * <h2>为什么直接写 {@code deltaMovement} 是安全的</h2>
     * 反编译 {@code 载具实体.setDeltaMovement}（:5474-5487）只在**加速**（新速度比旧速度大
     * 且加速度 &gt; 8）时限幅，**减速是直通**的——所以把水平分量按比例缩小、或直接置零， 引擎不会"又给你乘回去"。竖直分量**保留**（不然空中就是自由落体）。 @param retain 保留系数（0 = 当场停死；0.2 = 一拍掉八成，用来做软刹）
     */
    static void killHorizontal(Entity mount, double retain) {
        try {
            if (mount == null) {
                return;
            }
            Vec3 dm = mount.getDeltaMovement();
            mount.setDeltaMovement(dm.x * retain, dm.y, dm.z * retain);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * <p>与 {@link #killHorizontal} 同源（都是直写 deltaMovement 的"减速"方向，载具外模 的
     * {@code setDeltaMovement} 覆写体对减速是直通的——见 killHorizontal 的注释），区别只在于
     * 这里是"封顶"而不是"按比例衰减"：她只要没超上限就一个字都不改，所以巡航/绕圈不受影响。
     * <p>
     * @param max 水平速度上限（格/拍）；{@code <= 0} 或拿不到 → 不动
     */
    static void capHorizontal(Entity mount, double max) {
        try {
            if (mount == null || max <= 0.0) {
                return;
            }
            Vec3 dm = mount.getDeltaMovement();
            double hs = Math.sqrt(dm.x * dm.x + dm.z * dm.z);
            if (hs <= max || hs < 1.0E-6) {
                return;
            }
            double k = max / hs;
            mount.setDeltaMovement(dm.x * k, dm.y, dm.z * k);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 这一拍她是不是"该停住"（已到目标点）——停住档的判据。
     * <p>【早期内部七百三十一·为什么不再看速度】旧判据还要求 {@code hspeed < 0.6}，可实机日志里
     * 到点时 {@code 水平速度} 常在 0.7~1.8（发动机惯性），于是**闸门根本不打开**、她冲过目标点
     * 再慢慢荡回来。玩家要的是"强制刹车"，所以这里**只看距离**：进到点就刹，多快都刹。
     * @param fighting 她此刻在接敌盘旋——**盘旋中绝不刹死**，否则每绕到胡萝卜附近就顿一下，
     *                 圈直接顿成碎步。盘旋结束（丢目标/回到跟随）后自然会刹。
     */
    static boolean shouldHardBrake(double horiz, double hspeed, boolean fighting) {
        return !fighting && horiz <= FLIGHT_ARRIVE;
    }

    /** 【R1127】这一拍她是不是在沿绑定航迹巡逻（巡逻才吃连续巡航限速）。 */
    private static boolean isPatrolRoute(Entity maid) {
        try {
            return maid instanceof EntityMaid em
                    && com.maidsmart.patrol.PatrolFlight.effective(em) != null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 【R1127/R1151】减速点倍率：在绑定航迹的减速区内返回 {@code PatrolFlight.slowScale()}（默认 0.1），否则 1。 */
    private static double routeSpeedScale(Entity maid, Entity mount) {
        try {
            if (!(maid instanceof EntityMaid em) || mount == null) {
                return 1.0;
            }
            return com.maidsmart.patrol.PatrolFlight.speedScale(em,
                    new net.minecraft.world.phys.Vec3(mount.getX(), mount.getY(), mount.getZ()));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 1.0;
        }
    }

    /* ---------- 早期内部七百四十五：三种飞行档共用的"急停三件套" ---------- */

    /** {@link #flightBrake} 返回值的位：本拍打了"到位硬刹"。 */
    static final int BRAKE_FLAG_HARD = 1;
    /** {@link #flightBrake} 返回值的位：本拍打了"周期急停脉冲"。 */
    static final int BRAKE_FLAG_PULSE = 2;
    /** {@link #flightBrake} 返回值的位：本拍把水平速度钳到了上限。 */
    static final int BRAKE_FLAG_CAP = 4;

    /**
     * 【早期内部七百四十五·点2】收手（{@link #stopVehicle}）时抹水平速度的保留系数：0.15 = 一拍掉八成半。
     * 比到位硬刹的 0.25 更狠一点——"收手"是彻底不管了，让她当场止住，别滑出视线。
     */
    private static final double FLIGHT_STOP_RETAIN = 0.15;

    /**
     * <h2>为什么抽出来</h2>
     * （{@code driveFlight} 的 {@code if (heli)} 块），于是飞艇（极乐恶魂/基洛夫）与固定翼/汤姆6
     * 全程没有急停：它们松油后引擎每拍按 0.9~0.96 衰减（airShipEngine:1117、:1178），
     * 到点后还会滑出很远，正是玩家看到的"漂移严重"。
     * <h2>为什么对所有飞行档都安全</h2>
     * 三件套只动**水平分量** {@code deltaMovement.x/z}，竖直分量一个字不碰（空中失去升力 = 掉高度）； 且减速方向对 载具外模 的 {@code setDeltaMovement} 覆写体是**直通**的（只有加速且加速度 &gt; 8 才限幅， 反编译 {@code 载具实体:5474-5487}）——所以写小值安全（见 {@link #killHorizontal}）。 @param hardBrake 这一拍是不是"到位了该刹死"（{@link #shouldHardBrake}）。飞艇档没有"到位"概念时可传 {@code horiz <= FLIGHT_ARRIVE} @param fighting  她此刻在接敌盘旋——盘旋中绝不用 0.25 那种狠的（会把圈顿成碎步） @return 三个 {@code BRAKE_FLAG_*} 的位或（调用方据此打日志）
     */
    static int flightBrake(Entity mount, boolean hardBrake, boolean fighting, boolean cruise,
                           double speedScale) {
        int flags = 0;
        try {
            if (hardBrake) {
                killHorizontal(mount, HARD_BRAKE_RETAIN);
                flags |= BRAKE_FLAG_HARD;
            }
            // 周期急停脉冲：悬停/近点防漂移用。巡航段（cruise）跳过——见 driveFlight 的说明。
            if (!hardBrake && !cruise && brakePulseDue(mount)) {
                killHorizontal(mount, fighting ? BRAKE_PULSE_RETAIN_FIGHT : BRAKE_PULSE_RETAIN);
                flags |= BRAKE_FLAG_PULSE;
            }
            // 水平速度硬上限：只拦"超过设计包络的冲量"，正常巡航/绕圈不受影响。
            capHorizontal(mount, FLIGHT_HMAX * FLIGHT_SPEED_CAP_SLACK * clamp(speedScale, 0.05, 1.0));
            flags |= BRAKE_FLAG_CAP;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return flags;
    }

    /**
     * <p>为什么要单独抽一个：{@link #flightBrake} 的三件套是给**悬停型**飞行器（直升机/飞艇）
     * 定的——它们悬停时靠"急停"防漂移；而固定翼的升力 ∝ 速度，任何减速都是掉高度。
     * 玩家的）。
     * <p>【早期内部七百七十八·点2】上限也从扫帚那套 0.9375 换成固定翼自己的
     * {@link #AIRCRAFT_HMAX}（2.60）——0.9375 的升力仍小于重力，等于上限本身就不让飞机飞起来。
     */
    static int aircraftCapOnly(Entity mount) {
        try {
            capHorizontal(mount, AIRCRAFT_HMAX);
            return BRAKE_FLAG_CAP;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 0;
        }
    }

    /**
     * <h2>为什么不是"把推力调小"</h2>
     * 推力→速度的稳态关系要除以引擎的阻力系数 {@code R}（{@code f = 0.96 − 0.0017×R×v²}），
     * 而 {@code R} 没写在车辆 json 里（AC-130H 的 EngineInfo 只有 Increment/SpeedRate 那几项，
     * 反编译实证），所以"给多少推力能落在 0.80"这件事**算不准**。直接写 {@code deltaMovement}
     * 则与 {@code R} 无关：超了就按比例缩回来（载具外模 的 {@code setDeltaMovement} 覆写体对**减速**
     * 是直通的——见 {@link #killHorizontal} 的注释），每拍都是我们要的那个数。 <h2>为什么带 {@link #AIRCRAFT_SPEED_DECEL} 的缓降</h2> 起飞/爬升档为了升力把速度顶到 {@link #AIRCRAFT_HMAX}（2.60）。切进巡航那一拍如果直接 缩到 0.80，等于一瞬间损失 70% 的速度、升力跟着掉（虽然竖直环会补，但看着像急刹）。 每拍最多掉 0.04 ⇒ 2.60→0.80 约 45 拍（2.3 秒）的平缓减速。 <p>注意这里**只压不拉**：低于目标时一个字不改（推力下限才是保速的那一端）。
     */
    static int aircraftGovernSpeed(Entity mount, double target) {
        try {
            Vec3 dm = mount.getDeltaMovement();
            double hs = Math.sqrt(dm.x * dm.x + dm.z * dm.z);
            if (hs < 1.0E-6) {
                return BRAKE_FLAG_CAP;
            }
            double cap = Math.max(target, hs - AIRCRAFT_SPEED_DECEL);
            if (hs <= cap) {
                return BRAKE_FLAG_CAP;
            }
            double k = cap / hs;
            mount.setDeltaMovement(dm.x * k, dm.y, dm.z * k);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return BRAKE_FLAG_CAP;
    }

    /**
     * 【早期内部九百三十四】降落链路专用的**硬**速度环：形如 {@link #aircraftGovernSpeed}，只把每拍
     *  允许的减速量从巡航的 {@link #AIRCRAFT_SPEED_DECEL}（0.04）换成 {@link #AIRCRAFT_LAND_SPEED_STEP}
     *  （0.15）。巡航那个环"只压不拉"、每拍只削 0.04，压不住引擎的冲刺推力（实机日志降落全程
     *  {@code 水平速度=2.8~3.2}、{@code 推力=3.00}），设计值 0.80 等于没有；而转弯半径 {@code r ≈ v/0.0298}
     *  随 v 线性变大，v≈3 时 ≈100 格，她根本转不进 14 格宽的进近走廊。这里每拍都把速度真的钳回
     *  {@code max(target, 当前值 − step)}；进近段 target 随距离收敛到 0（见调用点），于是她是**逐渐**减速到零。
     */
    static int aircraftGovernSpeedHard(Entity mount, double target, double step) {
        try {
            Vec3 dm = mount.getDeltaMovement();
            double hs = Math.sqrt(dm.x * dm.x + dm.z * dm.z);
            if (hs < 1.0E-6) {
                return BRAKE_FLAG_CAP;
            }
            double cap = Math.max(target, hs - step);
            if (hs <= cap) {
                return BRAKE_FLAG_CAP;
            }
            double k = cap / hs;
            mount.setDeltaMovement(dm.x * k, dm.y, dm.z * k);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return BRAKE_FLAG_CAP;
    }

    /**
     * <p>固定翼这一整条链上，有两处会主动把 {@code power} 往下拉：
     * 引擎自己的盘旋（{@code aircraftLoiter:1337}，收敛到 0.5~0.9）与空中每拍 0.012 的衰减
     * （{@code aircraftEngine:753}）。而 {@code power} 直接决定推力
     * （{@code :878 force = 0.047×power×speedRate}），进而决定速度、进而决定升力
     * （{@code :877}）。所以"保住速度"这件事落到代码上就是**每拍给一个推力下限**。
     * 取"至少"的写法：引擎/规避逻辑想推更高时我们不压它。
     */
    private static void aircraftPowerAtLeast(Entity mount, float floor) {
        if (mSetPower == null) {
            return;
        }
        try {
            double now = 0.0;
            if (mGetPower != null) {
                Object p = mGetPower.invoke(mount);
                if (p instanceof Number n) {
                    now = n.doubleValue();
                }
            }
            if (now < floor) {
                mSetPower.invoke(mount, floor);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 悬停/停住档每拍把水平速度乘掉的系数（0 = 一次停死）。0.25 → 两拍内基本停住。 */
    private static final double HARD_BRAKE_RETAIN = 0.25;

    /**
     * 【早期内部七百四十三·点1】速度硬上限相对速度环包络的余量：{@code 1.25} 倍。
     *
     * <p>取 {@link #FLIGHT_HMAX}（0.75 格/拍）的 1.25 倍是**刻意留的余量**：巡航/绕圈都在包络内，
     * 一点不受影响；只有发动机惯性把她冲过包络两成半以上才动手——那正是。
     */
    private static final double FLIGHT_SPEED_CAP_SLACK = 1.25;

    /* ==================== 早期内部七百三十三：直写机头朝向（长距离不飞偏） ==================== */

    /**
     * 【早期内部七百三十三】把机身航向**直接写过去**，不再靠那条只有约一成权限的鼠标偏航通道。
     * <h2>
     * 「女仆控制不好方向感的方向，短距离还行，但是长距离如果要往主人的方向飞很容易飞偏。」
     * <h2>根因（反编译实证）</h2>
     * 引擎 {@code helicopterEngine:613} 的偏航：
     * <pre> setYRot(yRot + yawSpeed * clamp(2.0 * mouseX * propeller, -10, 10)) </pre> 而 {@code propeller} 稳态 ≈ {@code power} ≈ 0.09（悬停所需值）——也就是说这个通道的 实际权限只有 {@code 2.0 × 0.09 = 0.18} 倍，**不到玩家推鼠标的两成**。更糟的是同一条 {@code mouseX} 在 :612 还**驱动滚转**：她为了纠航向持续压 mouseX（实机日志 {@code 鼠标X=-6} 长期打满），机体一路滚转，升力矢量（{@code getUpVec}）随之歪向侧方——水平推力被掰成 横向分量，既飞偏、又抵消前推（这正是「中途失速」）。 <h2>本方法</h2> 直接把 {@code setYRot} 写到目标方位（并按每拍上限平滑，免得瞬转画龙），同时把 {@code serverYaw} 一起写上——反编译 {@code 载具实体.handleClientSync:5443-5445} 服务端每拍会用 {@code serverYaw} 把 {@code yRot} 往回 lerp，不写它就会被拽回去。 通道里只留**很小一点** mouseX 做微调；【R1128】直写成功后调用方直接把 mouseX 归零（那条通道同时驱动滚转，留着就会带来侧向漂移）。 @param yawErr 目标方位 - 当前机头（已 wrap 到 [-180,180)） @return true = 真的写了（反射拿不到 → false，调用方退回鼠标通道）
     */
    static boolean forceHeadingOnto(Entity mount, float yawErr) {
        try {
            if (mount == null) {
                return false;
            }
            float step = clamp(yawErr, -FLIGHT_HEAD_MAX_DEG, FLIGHT_HEAD_MAX_DEG);
            float yaw = wrapDegrees(mount.getYRot() + step);
            mount.setYRot(yaw);
            if (mSetServerYaw != null) {
                try {
                    mSetServerYaw.invoke(mount, yaw);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 【R1128】直写俯仰角（与 {@link #forceHeadingOnto} 同一套后门）。引擎的俯仰通道
     * {@code xRot += 1.5 * pitchSpeed(0.75) * mouseY * propeller} 里 propeller 稳态只有
     * 0.09~0.12 → 鼠标 Y 打满 8 也只有 0.8°/拍；速度环要在"低头加速"与"抬头减速"之间
     * 来回切，靠它每次要两秒以上，收不住就摆。这里按 {@link #FLIGHT_PITCH_MAX_DEG}
     * 每拍把 {@code xRot} 写向目标角（机头下压为正）。
     * @return true = 真的写了（异常 → false，调用方退回鼠标 Y 通道）
     */
    static boolean forcePitchOnto(Entity mount, float target) {
        try {
            if (mount == null) {
                return false;
            }
            float cur = mount.getXRot();
            float step = clamp(target - cur, -FLIGHT_PITCH_MAX_DEG, FLIGHT_PITCH_MAX_DEG);
            mount.setXRot(cur + step);
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 直写机头的每拍最大转角（度）。10 ≈ 200°/秒——比引擎那条通道（约 1.6°/拍 上限，
     * 且被 propeller 缩到不足两成）**快十倍以上**，又远低于瞬转，长距离能一路咬住方位。
     */
    private static final float FLIGHT_HEAD_MAX_DEG = 10.0f;

    /* ==================== 早期内部七百三十九·点1：悬停机头锁死（不原地打转） ==================== */

    /**
     * <h2>
     * 「女仆驾驶直升机在空中悬停的时候，总是在原地进行不停的旋转。没有什么实际影响，就是观感不好。
     * 能不能让它的头在悬停期间朝向不要发生变化呢？」
     * <h2>根因</h2>
     * 悬停档（跟随、且已贴到目标点）时，跟随目标点就压在她**自己脚下**——水平分量≈0。于是
     * {@code driveVehicle} 算出来的 {@code err} 是一个**退化方位**：{@code atan2(Δx, Δz)} 的两个 参数都是座位与目标点之间的浮点抖动，每拍符号/量级都在变 → 鼠标 X 通道与直写机头都跟着它 改朝向 → 机头原地慢慢转。这不是"故障"，是"把噪声当指令"。 <h2>修法</h2> 进入悬停档的那一刻**采样一次机头**存起来，此后每拍写回这个值（{@code setYRot} + {@code setServerYaw}，后者不写会被 {@code handleClientSync} 的 lerp 慢慢拽走）， 并把鼠标 X 通道归零。退出悬停档（有目标要绕圈 / 要移动 / 下鞍）立刻解冻， 下一次进档重新采样——**接敌盘旋完全不受影响**（那一档永远不满足悬停判据）。 @return 要锁定的机头角（度）；首次调用采样当前机头
     */
    static float hoverYawHold(Entity mount) {
        try {
            if (mount == null) {
                return 0.0f;
            }
            UUID id = mount.getUUID();
            Double held = HOVER_YAW.get(id);
            if (held == null) {
                float cur = mount.getYRot();
                if (HOVER_YAW.size() > 512) {
                    HOVER_YAW.clear(); // 兜底：表不会无限涨（与其它几张表同口径）
                }
                HOVER_YAW.put(id, (double) cur);
                return cur;
            }
            return held.floatValue();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 0.0f;
        }
    }

    /** 退出悬停档 → 丢掉锚定角（下次进档重新采样当前机头）。 */
    static void releaseHoverYaw(Entity mount) {
        try {
            if (mount != null) {
                HOVER_YAW.remove(mount.getUUID());
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 载具 UUID → 悬停期间锁定的机头角（度）。见 {@link #hoverYawHold}。 */
    private static final java.util.Map<UUID, Double> HOVER_YAW =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * <p>
     * 载具外模 引擎自己的 {@code holdTick → deltaRot → rudderRot} 那条链。反编译实证那条链有两个
     * 死结：① 转向量按 {@code holdTick} 慢慢累积（每拍 {@code steeringSpeed*0.12*min(holdTick,10)}），
     * ② 转率正比于**车速**（{@code 12*horizSpeed}）且 {@code rudderRot} 被夹在 ±0.8。于是"起步/慢速
     * 时几乎转不动、快起来又追不上"，就是。
     * <p>本方法与直升机那条 {@link #forceHeadingOnto} 同源（直写 {@code setYRot} + 一起写 {@code setServerYaw}，否则客户端 {@code handleClientSync} 的 10%/拍 lerp 会把机头拽回去）， 但**有三处地面专属的收敛**，都是"两股力别打架"的必然取舍： <ul> <li><b>死区更大</b>（{@link #CAR_HEAD_DEADBAND} = 25°）：引擎每拍自己也在改 yaw， 小误差时让引擎自己收（避免画龙）；只有"确实偏了"才插手；</li> <li><b>每拍上限随车速缩放</b>（{@code clamp(err, ±k*|速度|, ±floor)}）：引擎自己的 yaw 积分 正比于车速，固定步长在慢速时会过冲、快速时又杯水车薪。缩放后快慢都咬得住；</li> <li><b>只写 yaw，绝不碰 deltaRot</b>：{@code rudderRot} 是从 {@code deltaRot} 积分出来的， 在这里清它等于把引擎自己的转向冻死（轮子永远不转）。输入位照旧发，本方法只当**偏置**。</li> </ul> @param mount   地面载具 @param yawErr  目标方位 - 当前机头（已 wrap 到 [-180,180)） @return true = 真的写了（反射/类型不满足 → false，调用方退回纯输入位）
     */
    static boolean forceCarHeading(Entity mount, float yawErr) {
        try {
            if (mount == null) {
                return false;
            }
            float abs = Math.abs(yawErr);
            if (abs <= CAR_HEAD_DEADBAND) {
                return false; // 死区内：交给引擎自己的转向链，别跟它抢
            }
            // 每拍上限随车速缩放：慢速给一个下限（不然永远转不动），快速按速度放开（不然追不上）。
            double speed = 0.0;
            try {
                Vec3 dm = mount.getDeltaMovement();
                speed = Math.sqrt(dm.x * dm.x + dm.z * dm.z);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
            float cap = (float) Math.max(CAR_HEAD_MIN_STEP, CAR_HEAD_SPEED_GAIN * speed);
            cap = Math.min(cap, CAR_HEAD_MAX_STEP);
            // 去掉死区再夹（死区内不动，出死区按"超出部分"给步长，靠近时自然收敛不抖）
            float eff = Math.copySign(abs - CAR_HEAD_DEADBAND, yawErr);
            float step = clamp(eff, -cap, cap);
            float yaw = wrapDegrees(mount.getYRot() + step);
            mount.setYRot(yaw);
            if (mSetServerYaw != null) {
                try {
                    mSetServerYaw.invoke(mount, yaw);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 地面机头兜底的死区（度）：偏得比这少就不插手（见 {@link #forceCarHeading}）。 */
    private static final float CAR_HEAD_DEADBAND = 25.0f;
    /** 地面机头兜底每拍步长随车速的增益（度/格每拍）：引擎自身转率也是正比车速，同源缩放。 */
    private static final double CAR_HEAD_SPEED_GAIN = 6.0;
    /** 地面机头兜底每拍步长下限（度）：停车/起步时引擎几乎转不动，给个地板保证能转起来。 */
    private static final float CAR_HEAD_MIN_STEP = 4.0f;
    /** 地面机头兜底每拍步长上限（度）：仍远低于瞬转，留出客户端 lerp 的跟随余量。 */
    private static final float CAR_HEAD_MAX_STEP = 10.0f;

    /** 直写俯仰每拍最大转角（度）。3 ≈ 60°/秒：比鼠标通道的 0.8°/拍快约四倍，又不至于瞬转。 */
    private static final float FLIGHT_PITCH_MAX_DEG = 3.0f;

    /**
     * 【早期内部七百三十二】急停脉冲的间隔（拍）：
     *
     */
    private static final int BRAKE_PULSE_TICKS = 10;

    /**
     * 脉冲急停的**保留系数**（跟随/接近档）：每 {@link #BRAKE_PULSE_TICKS} 拍把水平分量打到
     * 这个比例。——所以这里照做，把到位时那记"急停"
     * 变成周期性的。
     * <p>【为什么不是"封顶"】先试过只在超速时砍回上限（更平滑），但那不叫"急停"、对
     * "用力过猛"的削峰也不够狠。按实机数据估算：她 1 秒能从 0 冲到 1.83，所以每 0.5 秒
     * 砍到 0.25 会形成 **0.3~1.1** 的有界锯齿、均值 ≈ 0.7（正好在速度环 0.75 的包络内）—— 既压住了过冲，又没把她拖慢。竖直分量不动（空中不能失去升力）。
     */
    private static final double BRAKE_PULSE_RETAIN = 0.25;

    /**
     * 接敌盘旋档的保留系数——**比跟随档温和**。绕圈要靠水平速度维持，用 0.25 会把圈顿成
     * 一步一停；0.55 只压速度峰值、圈照绕。
     */
    private static final double BRAKE_PULSE_RETAIN_FIGHT = 0.55;

    /** 每只车的脉冲计数（每拍 +1，到 {@link #BRAKE_PULSE_TICKS} 归零并触发一次）。 */
    private static final java.util.Map<java.util.UUID, Integer> BRAKE_PULSE =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 这一拍该不该打一次"急停脉冲"（每 {@link #BRAKE_PULSE_TICKS} 拍一次）。
     *
     * @return true = 本拍触发脉冲（调用方据此调 {@link #killHorizontal}）
     */
    static boolean brakePulseDue(Entity mount) {
        try {
            if (mount == null) {
                return false;
            }
            Integer n = BRAKE_PULSE.get(mount.getUUID());
            int v = (n == null ? 0 : n) + 1;
            if (BRAKE_PULSE.size() > 512) {
                BRAKE_PULSE.clear(); // 兜底：表不会无限涨（与其它几张频限表同口径）
            }
            if (v >= BRAKE_PULSE_TICKS) {
                BRAKE_PULSE.put(mount.getUUID(), 0);
                return true;
            }
            BRAKE_PULSE.put(mount.getUUID(), v);
            return false;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * <p>反编译 {@code 枪械数据}：弹匣 {@code ammo} 为空且 {@code useBackpackAmmo()} 为假时，
     * {@code canShoot} 直接返回 false——而"从容器补弹"（{@code shouldStartReloading}→
     * {@code reloadAmmo}）是**玩家开火键**那条链在调，女仆没有开火键。所以每拍检查一次。
     * <p>【早期内部七百四十】原来这个方法还顺带"自己算角度写炮塔"，那条已删（角度写法根本是错的，
     * 见 {@link #aimBallistic}）；这里只留"保证有弹"这一件事。
     */
    static void ensureAmmo(Entity mount, EntityMaid maid) {
        try {
            int seat = seatIndexOf(mount, maid);
            if (seat >= 0) {
                ensureMagazineLoaded(mount, seat);
            }
            // 【早期内部七百四十一·点2b/点3】她自己那一座没武器（AC-130H 的座 0）时，上面那句
            // 什么也问不出来——补一发"把**这一场要用的那门炮**的弹匣装满"。这就是炮艇
            // "会填充炮弹"的那一半（另一半是 feedVehicleAmmo 把弹搬进车容器）。
            String gun = gunNameFor(mount, maid);
            if (gun != null) {
                int gs = seatOfGun(mount, gun);
                if (gs >= 0 && gs != seat) {
                    ensureMagazineLoaded(mount, gs);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * <h2>
     * 「假设模式 A 可以发射 A 弹药，模式 B 可以发射 B 弹药，玩家初始给直升机的状态为模式 A，
     * 但是只有 B 的子弹。那么女仆就不会操纵直升机发射弹药，必须要玩家手动调整到模式 B……应该
     * 在没有发现链路之后，再检查一下其他模式有没有对应的弹药，然后考虑切换到那个模式。」
     * <h2>载具外模 的"模式"是两级（反编译实证）</h2>
     * <ol> <li><b>逐座武器</b>：一个座可挂多门炮，{@code getSelectedWeapon()} 记录每座选中的是哪门 （{@code getWeaponIndex/setWeaponIndex/getGunName(int,int)}，载具实体:2795/2820/939）；</li> <li><b>同一门炮的弹种</b>：{@code selectedAmmoType} 指向 {@code 枪械参数.AMMO_CONSUMER} 表里 第几项（{@code change弹药消耗口}，枪械数据:607）。</li> </ol> 两级都试：先换弹种（同一门炮）、再换炮。判据用 {@code 弹药消耗口.count(gunData, supplier)} 与 {@code currentAvailableAmmo}——它们与引擎 {@code canShoot} 内部用的是同一套账 （{@code selected弹药消耗口().count()}），所以"我们说有弹"必然等于"引擎愿意开火"。 @return true = 真的切了（调用方据此写日志）；false = 当前模式就有弹 / 切不动
     */
    static boolean ensureUsableAmmoMode(Entity mount, EntityMaid maid) {
        try {
            if (mount == null || mChangeAmmoConsumer == null || mGunGetProp == null
                    || fGunPropAmmoConsumer == null) {
                return false;
            }
            Entity supplier = mount;
            if (mAmmoSupplier != null) {
                try {
                    Object s = mAmmoSupplier.invoke(mount);
                    if (s instanceof Entity e) {
                        supplier = e;
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            final Entity sup = supplier;
            // ---- ① 当前这一门炮：先看它自己有没有弹，没有就在它的弹种表里找一个有弹的 ----
            String cur = gunNameFor(mount, maid);
            if (cur == null) {
                return false;
            }
            Object gd = gunDataOf(mount, cur);
            if (gd == null) {
                return false;
            }
            if (ammoAvailable(gd, sup)) {
                return false; // 当前模式就有弹 → 一个字不改
            }
            Object consumers = mGunGetProp.invoke(gd, fGunPropAmmoConsumer.get(null));
            int n = sizeOf(consumers);
            for (int i = 0; i < n; i++) {
                try {
                    mChangeAmmoConsumer.invoke(gd, i, sup);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    continue;
                }
                if (ammoAvailable(gd, sup)) {
                    ensureAmmo(mount, maid); // 换完顺手把弹匣装满
                    com.maidsmart.tool.PromaidLog.log("模组坐骑·弹种", "「" + cur + "」当前弹种无弹 → 切到弹种 #" + i);                    return true;
                }
            }
            // ---- ② 同一座里换一门炮（多半是这一级）----
            int seat = -1;
            if (maid != null) {
                seat = seatIndexOf(mount, maid);
            }
            if (seat < 0) {
                seat = seatOfGun(mount, cur);
            }
            if (seat < 0 || mGetWeaponIndex == null || mSetWeaponIndex == null
                    || mGetGunNameAtSeatWeapon == null) {
                return false;
            }
            int curIdx = asInt(mGetWeaponIndex.invoke(mount, seat), -1);
            if (curIdx < 0) {
                // 正在抑制引擎自动开火（选中武器 = -1）。这时**不要**再切选中炮：
                // 切回一个有效索引会让 载具外模 的 Mob 自动开火链重新按 RPM 乱打；
                // 我们本来就是按炮名逐门开火，第一门没弹不影响第二门。
                return false;
            }
            int count = seatWeaponCount(mount, seat);
            for (int w = 0; w < count; w++) {
                if (w == curIdx) {
                    continue;
                }
                String other = asString(mGetGunNameAtSeatWeapon.invoke(mount, seat, w));
                if (other == null) {
                    continue;
                }
                Object ogd = gunDataOf(mount, other);
                if (ogd == null || !ammoAvailable(ogd, sup)) {
                    continue;
                }
                mSetWeaponIndex.invoke(mount, seat, w);
                ensureAmmo(mount, maid);
                com.maidsmart.tool.PromaidLog.log("模组坐骑·换炮", "座 " + seat + " 当前武器「" + cur
                        + "」无弹 → 切到「" + other + "」（第 " + w + " 门）");
                return true;
            }
            return false;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 这门炮**当前模式**下有没有可用弹药（与引擎 canShoot 同一套账）。
     * <p>【为什么必须用 {@code selected弹药消耗口().count()} 而不是 {@code currentAvailableAmmo}】
     * 反编译 {@code 枪械数据:809} 实证：{@code currentAvailableAmmo} 在"不背包取弹"时返回的是
     * **弹匣里现有几发**（{@code ammo.get()}），不是"这个模式配得上的弹药有多少"。而我们要判的是
     * **"这个模式有没有对得上的弹药来源"**——弹匣空了但容器里有对得上的弹，那是"该装填"、
     * 不是"该换模式"（装填由 {@link #ensure弹匣Loaded} 负责）。所以这里读 {@code selected弹药消耗口()} 这个**当模式所用的 consumer** 再问它 {@code count()}—— 与引擎 {@code hasEnoughAmmoToShoot → countBackupAmmo → countBackupAmmoItem} 完全同源。 弹匣现成有弹也算（{@code currentAvailableAmmo > 0}），两者取或。
     */
    private static boolean ammoAvailable(Object gd, Entity supplier) {
        try {
            if (gd == null) {
                return false;
            }
            // 【早期内部七百七十七·点1】车容器里有创造盒 → 载具外模 自己按无限后备弹算（countBackupAmmo
            // 返回 MAX_VALUE、consume 不扣，反编译实证）。这里必须**提前认它**，否则：
            //   · 有弹匣的炮（Cannon/机枪）弹匣一空，currentAvailableAmmo(=ammo.get())=0、
            //     而 selected弹药消耗口().count() 只数实弹（创造盒不是 弹药供给物品）→
            //     我们判"没弹" → 换弹种/换炮白折腾 + 打「缺弹」日志，玩家看到的正是
            //     「塞进去了但主炮一点动静都没有」。
            if (vehicleHasInfiniteAmmo(supplier)) {
                return true;
            }
            if (mGunCurrentAmmo != null) {
                Object cur = mGunCurrentAmmo.invoke(gd, supplier);
                if (cur instanceof Integer i && i > 0) {
                    return true; // 弹匣/背包里现成有
                }
            }
            if (mGunSelectedAmmo != null && mConsumerCount != null) {
                Object consumer = mGunSelectedAmmo.invoke(gd);
                if (consumer != null) {
                    Object c = mConsumerCount.invoke(consumer, gd, supplier);
                    if (c instanceof Integer i && i > 0) {
                        return true; // 这个模式配得上的弹药存在（可装填）
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /** 某一座上挂了几门炮（{@code computed().seats().get(seat).weapons().size()}）。 */
    private static int seatWeaponCount(Entity mount, int seat) {
        try {
            if (mComputed == null || seat < 0) {
                return 0;
            }
            Object seats = seatsOf(mComputed.invoke(mount));
            if (seats instanceof java.util.List<?> list && seat < list.size()) {
                Object weapons = weaponsOf(list.get(seat));
                if (weapons instanceof java.util.List<?> wl) {
                    return wl.size();
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return 0;
    }

    private static Object seatsOf(Object computed) {
        try {
            java.lang.reflect.Method m = computed.getClass().getMethod("seats");
            return m.invoke(computed);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    private static Object weaponsOf(Object seatInfo) {
        try {
            if (seatInfo == null) {
                return null;
            }
            java.lang.reflect.Method m = seatInfo.getClass().getMethod("weapons");
            return m.invoke(seatInfo);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    private static int sizeOf(Object list) {
        return list instanceof java.util.Collection<?> c ? c.size() : 0;
    }

    /** 取列表第 i 项（{@code List} 专用；拿不到 → null）。逐弹种枚举用（775·点1）。 */
    private static Object listGet(Object list, int i) {
        try {
            return list instanceof java.util.List<?> l && i >= 0 && i < l.size() ? l.get(i) : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    private static int asInt(Object v, int dflt) {
        return v instanceof Integer i ? i : dflt;
    }

    private static String asString(Object v) {
        return v instanceof String s && !s.isEmpty() ? s : null;
    }

    /** 这门炮挂在哪个座上（反查）；找不到 → -1。 */
    private static int seatOfGun(Entity mount, String gunName) {
        try {
            if (gunName == null) {
                return -1;
            }
            int n = maxPassengers(mount);
            for (int i = 0; i < n; i++) {
                if (gunName.equals(gunNameAt(mount, i))) {
                    return i;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return -1;
    }

    /**
     * 【早期内部七百四十一·点2b/点3】她该操作**哪一门炮**——全车唯一的那次"选炮"。
     * <h2>为什么必须有这个方法（本批"直升机打不出炮弹 / 炮艇完全不装弹"的共同根因）</h2>
     * 反编译实证：{@code getShootPos/getShootVec/getProjectileVelocity/getProjectileGravity}
     * 的 **{@code Entity} 重载**内部一律走 {@code get枪械数据(getSeatIndex(entity))}——**按"她坐哪座"
     * 解析武器**。可载具外模的多座载具里主炮常常**不在她坐的那一座**：
     * <ul> <li><b>Mi-28</b>：{@code TurretControllerIndex = 1}，30mm 机炮在**座 1**；她（驾驶员） 在座 0，座 0 的武器是火箭弹。于是 740 那一版"瞄准算的是机炮、扣扳机打的却是火箭弹" → 。</li> <li><b>AC-130H</b>：座 0（驾驶位）**一门武器都没有**，三门炮在座 1/2/3。 {@code get枪械数据(0)} 恒为 null → 连"该搬什么弹"都问不出来 → 一颗都不装、 引擎那条"Mob 乘客自动开火"也因 {@code get枪械数据(mob) == null} 直接跳过 → 。</li> </ul> 所以"瞄哪门炮"和"打哪门炮"必须由**同一个炮名**统一解析。优先级： <ol> <li><b>车上的炮塔</b>（{@code hasTurret}，且炮塔位上没有玩家在手动瞄）→ 用炮塔那门炮。 <b>这一条排最前</b>，因为它才是"能被瞄准的炮"：Mi-28 的 30mm 机炮（座 1）是 "那个炮弹"，炮塔能逐拍转到位（740 那一版瞄的就是它，却把扳机扣在了座 0 的火箭弹上）。</li> <li>否则<b>她自己座位上的武器</b>（Mi-28 座 0 的火箭弹、prism_tank 座 0 的激光——单座/ 炮塔归驾驶位的车全部走这一条，与旧行为完全一致）；</li> <li>否则<b>武器站</b>（{@code hasPassengerWeaponStation}，且该位没有玩家）；</li> <li>否则<b>车上第一门有武器的座</b>（AC-130H：座 0 空 → 落到座 1 的 M61）——炮艇靠这一条。</li> </ol> 全都没有 → {@code null}（这车确实没炮，调用方照旧不做任何事）。 @return 炮名（{@code getGunName(int)} 的返回值，可直接喂给按名取的各个重载）；没有 → null
     */
    static String gunNameFor(Entity mount, EntityMaid maid) {
        try {
            if (mount == null || !isVehicle(mount) || mGetGunNameAtSeat == null) {
                return null;
            }
            // ① 炮塔（真正的"可瞄准的炮"）——玩家没占着这个位才归我们
            int turretSeat = controllerIndex(mount, mHasTurret, mGetTurretCtrlIdx);
            if (turretSeat >= 0 && !seatHasPlayer(mount, turretSeat)) {
                String g = gunNameAt(mount, turretSeat);
                if (g != null) {
                    return g;
                }
            }
            // ② 她自己那一座（旧行为，保住已经能用的单座车）
            if (maid != null) {
                int ownSeat = seatIndexOf(mount, maid);
                String own = gunNameAt(mount, ownSeat);
                if (own == null) {
                    // 抑制引擎自动开火后"选中武器"被写成 -1，这里回退到她座上的第一门炮，
                    // 保证单座载具（坦克那类）仍能由我们逐炮瞄/打。
                    own = gunNameAtWeapon(mount, ownSeat, 0);
                }
                if (own != null) {
                    return own;
                }
            }
            // ③ 武器站
            int stationSeat = controllerIndex(mount, mHasWeaponStation, mGetWeaponCtrlIdx);
            if (stationSeat >= 0 && !seatHasPlayer(mount, stationSeat)) {
                String g = gunNameAt(mount, stationSeat);
                if (g != null) {
                    return g;
                }
            }
            // ④ 兜底：从 0 号座起找第一门有武器的座（AC-130H：座 0 空 → 落到座 1 的 M61）
            int n = maxPassengers(mount);
            for (int i = 0; i < n; i++) {
                // 【R1082】玩家坐着的位不抢：旧版①跳过了炮塔位，④又从 0 号座捞回来，
                // 等于"玩家在瞄主炮，AI 还在替他扣扳机"。
                if (seatHasPlayer(mount, i)) {
                    continue;
                }
                String g = gunNameAt(mount, i);
                if (g != null) {
                    return g;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return null;
    }

    /**
     * <h2>
     * 「像坦克这种，它拥有多种攻击方式，而这个时候又有多种炮管。如果多种炮管都满足，
     * 应该一起开火，而不是单选择一种。」
     * <h2>旧口径为什么只打一门</h2>
     * {@link #gunNameFor} 取的是**每座当前选中那门**（{@code getGunName(座)}），于是 M1A2 的
     * 座 0 挂着 {@code Cannon + 机枪} 两门炮、永远只打选中的那一门（实机日志里 {@code 炮=Cannon} 与 {@code 炮=机枪} 交替出现，正是"玩家手动切换模式"的结果）。 <h2>本方法</h2> 按 {@code getGunName(座, 位)} 把**每个座位的每一门炮**都收进来（反编译实证： {@code SeatInfo.weapons()} 就是逐座武器表）。玩家坐着的那一座**整座跳过**——那一座的 武器归玩家手动操作，我们不抢。 @return 炮名列表（顺序稳定：座 0 的炮在前）；这车没炮 → 空表
     */
    static java.util.List<String> gunsFor(Entity mount, EntityMaid maid) {
        java.util.List<String> out = new java.util.ArrayList<>(4);
        try {
            if (mount == null || !isVehicle(mount) || mGetGunNameAtSeatWeapon == null) {
                return out;
            }
            int n = maxPassengers(mount);
            for (int seat = 0; seat < n; seat++) {
                if (seatHasPlayer(mount, seat)) {
                    continue; // 玩家占着这一座 → 他的武器归他
                }
                for (int w = 0; w < 8; w++) {
                    String g = asString(mGetGunNameAtSeatWeapon.invoke(mount, seat, w));
                    if (g == null) {
                        break; // 这个位没炮了（武器表已到尾）
                    }
                    if (!out.contains(g)) {
                        out.add(g);
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return out;
    }

    /** 炮名里带 Bomb 的 = 往下丢的航空炸弹（基洛夫/斯图卡那几门），走引擎投弹链路与最小间隔。 */
    private static boolean isBombGun(String gun) {
        return gun != null && gun.toLowerCase(java.util.Locale.ROOT).contains("bomb");
    }

    /**
     * <h2>
     * 「我发现向上20格似乎不行。还是很容易被炸到。应该把上升高度调整为那个炸弹所能波及的
     *  半径的大小。保证全身而退。」
     * <h2>为什么 20 格不够（算术）</h2>
     * 基洛夫那颗航空炸弹 {@code ExplosionRadius=42}（vehicle json 实证），而旧版安全高度是
     * 配置里的固定 20 格、还是从**目标**算起的：炸弹落点就在目标脚下，机身却在爆心正上方 20 格 → 距离 20 < 42，等于**自己站在爆心顶部**（飞船还吃 {@code "@#superbwarfare:aerial_bomb * 3"} 三倍航空炸弹伤害）。 <p>读法：逐门炸弹读 {@code 枪械参数.EXPLOSION_RADIUS}，取最大；读不到 → 0 （调用方退回配置值，一个字节不变）。
     */
    static double bombBlastRadius(Entity mount, EntityMaid maid) {
        double best = 0.0;
        try {
            if (mount == null || fGunPropExplosionRadius == null || mGunGetProp == null) {
                return 0.0;
            }
            java.util.List<String> guns = gunsFor(mount, maid);
            if (guns.isEmpty()) {
                String one = gunNameFor(mount, maid);
                if (one != null) {
                    guns = java.util.Collections.singletonList(one);
                }
            }
            for (String g : guns) {
                if (!isBombGun(g)) {
                    continue;
                }
                Object gd = gunDataOf(mount, g);
                if (gd == null) {
                    continue;
                }
                Object v = mGunGetProp.invoke(gd, fGunPropExplosionRadius.get(null));
                if (v instanceof Number n) {
                    best = Math.max(best, n.doubleValue());
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return best;
    }

    /** 这个位上坐的是不是玩家（玩家在瞄 → 我们让开）。 */
    public static boolean seatHasPlayer(Entity mount, int seat) {
        try {
            if (seat < 0 || mGetNthEntity == null) {
                return false;
            }
            return mGetNthEntity.invoke(mount, seat) instanceof net.minecraft.world.entity.player.Player;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 【R1082】是不是 FH-77BW「弓箭手」自行火炮（按类名认，不引入编译期依赖）。 */
    public static boolean isFh77bw(Entity mount) {
        try {
            return mount != null && "com.atsuishio.superbwarfare.entity.vehicle.Fh77bwEntity"
                    .equals(mount.getClass().getName());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 某一座上**当前选中**那门炮的名字；该座没武器 / 问不出来 → null。 */
    private static String gunNameAt(Entity mount, int seat) {
        try {
            if (seat < 0 || mGetGunNameAtSeat == null) {
                return null;
            }
            Object v = mGetGunNameAtSeat.invoke(mount, seat);
            return v instanceof String s && !s.isEmpty() ? s : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /** 某一座第 {@code w} 门炮的名字（不读"当前选中"；抑制引擎自动开火后靠它取回主炮）。 */
    private static String gunNameAtWeapon(Entity mount, int seat, int w) {
        try {
            if (seat < 0 || w < 0 || mGetGunNameAtSeatWeapon == null) {
                return null;
            }
            Object v = mGetGunNameAtSeatWeapon.invoke(mount, seat, w);
            return v instanceof String s && !s.isEmpty() ? s : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /**
     * 把女仆所在座的"选中武器"写成 -1，掐掉 载具外模 自带的 Mob 乘客自动开火（见
     * {@link #ENGINE_FIRE_SUPPRESSED}）。每拍调用；已经 -1 时是空操作。
     */
    private static void suppressEngineAutoFire(Entity mount, EntityMaid maid) {
        try {
            if (mount == null || maid == null || mGetWeaponIndex == null || mSetWeaponIndex == null) {
                return;
            }
            int seat = seatIndexOf(mount, maid);
            if (seat < 0) {
                return;
            }
            int cur = asInt(mGetWeaponIndex.invoke(mount, seat), -1);
            if (cur < 0) {
                return; // 已经是"无选中武器"
            }
            if (ENGINE_FIRE_SUPPRESSED.size() > 256) {
                ENGINE_FIRE_SUPPRESSED.clear();
            }
            ENGINE_FIRE_SUPPRESSED.putIfAbsent(mount.getUUID() + "|" + seat, cur);
            mSetWeaponIndex.invoke(mount, seat, -1);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 解除绑定时把这条车上被我们抑制过的选中武器索引全部还原。 */
    public static void restoreEngineAutoFire(Entity mount) {
        try {
            if (mount == null || mSetWeaponIndex == null) {
                return;
            }
            String prefix = mount.getUUID() + "|";
            for (String key : new java.util.ArrayList<>(ENGINE_FIRE_SUPPRESSED.keySet())) {
                if (!key.startsWith(prefix)) {
                    continue;
                }
                Integer prev = ENGINE_FIRE_SUPPRESSED.remove(key);
                if (prev == null) {
                    continue;
                }
                try {
                    int seat = Integer.parseInt(key.substring(prefix.length()));
                    if (seat >= 0) {
                        mSetWeaponIndex.invoke(mount, seat, prev);
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 某个"控制位"（炮塔/武器站）的座号；这车没这个位 → -1。 */
    private static int controllerIndex(Entity mount, Method hasSlot, Method ctrlIdx) {
        try {
            if (hasSlot == null || ctrlIdx == null) {
                return -1;
            }
            if (!Boolean.TRUE.equals(hasSlot.invoke(mount))) {
                return -1;
            }
            Object idx = ctrlIdx.invoke(mount);
            return idx instanceof Integer i ? i : -1;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return -1;
        }
    }

    /** 这门炮在车容器里吃的那种弹（{@code 枪械数据}）；拿不到 → null。喂给装弹链路用。 */
    private static Object gunDataOf(Entity mount, String gunName) {
        try {
            if (mGetGunDataName == null || gunName == null) {
                return null;
            }
            return mGetGunDataName.invoke(mount, gunName);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /** 【早期内部七百四十一起未使用】按座位的炮口位置入口——已被按炮名的 {@link #shootPosOfGun} 取代。 */
    private static Method mGetShootPosSeat;
    @SuppressWarnings("unused")
    private static Vec3 shootPosOf(Entity mount, int seat) {
        try {
            if (mGetShootPosSeat == null) {
                mGetShootPosSeat = cVehicle.getMethod("getShootPos", int.class, float.class);
            }
            Object v = mGetShootPosSeat.invoke(mount, seat, 1.0f);
            return v instanceof Vec3 vec ? vec : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /**
     * <h2>
     * 「女仆驾驶直升机在空中的时候，发射的炮弹准度约等于 0。因为前几个版本打的还挺准的，
     * 能不能走后门让那个炮弹强制射向敌方？」
     * <h2>根因（反编译实证，见 {@code _dec/…/载具实体.java} 与 {@code VehicleWeaponUtils.java}）</h2>
     * 七百三十一 那一版是**自己动手算角度**写进 {@code setTurretYRot/setTurretXRot}：
     * {@code yaw = atan2(dz,dx)-90}、{@code pitch = -atan2(dy,flat)}。两处根本错误： <ol> <li><b>炮塔角是"相对车身"的</b>——引擎的 {@code getBarrelVector} 是 {@code 车身变换 × turretYRot/turretXRot}（{@code VehicleVecUtils.getTurretTransform}）。 我们写进去的却是**世界绝对方位**，等于把相对角当绝对角用 → 车一转，炮口就乱指。</li> <li><b>完全没算弹道</b>——引擎那条链（{@code VehicleWeaponUtils.turretAutoAimFromUuid}） 用 {@code RangeTool.calculateFiringSolution} 解**重力下坠 + 目标提前量**， 我们只对着目标画直线。炮弹是纯抛物线的（{@code CannonShellEntity}，无制导、 无追踪），画直线就是打偏。</li> </ol> <p>而且 {@code vehicleShoot} 的 {@code targetPos} 参数对炮弹**毫无作用**——反编译 {@code 枪械物品.shoot} 实证：只有 {@code MissileProjectile}（制导导弹）读它， 炮弹只按 {@code getShootVec()}（炮管当前朝向）飞。所以"强行让炮弹射向敌方"这件事 **只能靠发射前把炮管摆对**，没有第二条路。 <h2>本方法</h2> 逐字照搬引擎自己那条链（口径只有一处）：① 按引擎公式取炮位；② {@code calculateFiringSolution}（重力 + 提前量）；③ 交给引擎的 {@code turretAutoAimFromVector} / {@code passengerWeaponAutoAimFormVector} 转炮塔—— 它们负责"相对角换算 + 转速限幅 + 俯仰/偏航限位"这些我们不该自己重写的东西。 炮塔是**逐拍转过**去的（M1A2 3.3°/拍、Mi-28 15°/拍），所以返回"这一拍是否已经对准"， 调用方**只在对准时才开火**（与引擎那道 4° 闸同精神，只是我们自己算得出这个角）。 @return true = 炮口已经对准解算方向（可以开火）
     */
    static boolean aimBallistic(Entity mount, EntityMaid maid, LivingEntity target) {
        try {
            if (mount == null || maid == null || target == null || !target.isAlive()) {
                return false;
            }
            if (mRangeFiringSolution == null) {
                return false;
            }
            ensureAmmo(mount, maid); // 弹匣空就自己上弹（不然 canShoot 为假、永远打不响）
            // 【早期内部七百四十五·点4】当前模式（炮/弹种）没弹时，自动换到**有弹的那个模式**——
            //
            //
            ensureUsableAmmoMode(mount, maid);
            // 【早期内部七百四十一·点2b/点3】全车只在这里选一次炮，后面"瞄"与"打"共用同一个名字。
            String gun = gunNameFor(mount, maid);
            if (gun == null) {
                return false; // 这车真的没有炮（或反射拿不到）→ 交回旧行为
            }
            Vec3 desired = firingSolution(mount, gun, maid, target);
            if (desired == null) {
                return false;
            }
            boolean aimed = false;
            // 【谁在瞄】炮塔 / 武器站两条链各自只在该位"由 Mob 控制"时才动手。
            // 【早期内部七百四十一】判据从"控制位坐着 Mob"放宽到"控制位坐着**我们的**这名乘客"：
            // 控制位索引对应的座若是她 → 当然该走；若控制位索引**根本没坐在人**（AC-130H 那两个
            // 索引只是默认值、炮手在别的座），炮塔/武器站那条链本来就没意义，此时改用
            // **直接写炮塔角**那条后门（见下）——炮艇靠这一条。
            boolean turretMob = isControllerEntity(mount, mHasTurret, mGetTurretCtrlIdx, maid);
            boolean stationMob = isControllerEntity(mount, mHasWeaponStation, mGetWeaponCtrlIdx, maid);
            if (mTurretAutoAimFromVector != null && turretMob) {
                try {
                    mTurretAutoAimFromVector.invoke(mount, desired);
                    aimed = true;
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            if (mPassengerWeaponAutoAimFromVector != null && stationMob) {
                try {
                    mPassengerWeaponAutoAimFromVector.invoke(mount, desired);
                    aimed = true;
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            if (!aimed) {
                // 没有可用的自动瞄准链（炮艇：AC-130H 既无炮塔也无武器站）→ 自己把机头摆过去。
                // 侧射炮艇不能摆机头：一摆就离开盘旋切线、圈越绕越大，侧炮也没法持续压住目标。
                aimed = !isGunship(mount) && pointBarrelAt(mount, gun, desired);
            }
            if (!aimed) {
                return false; // 确实没有可瞄的炮 → 交回旧行为
            }
            return alignedWith(mount, gun, desired);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 炮口方向与解算方向的夹角小于这个值就算"对准了"（度）。引擎自己那道闸是 4°。 */
    private static final double AIM_ALIGN_DEG = 3.0;

    /**
     * 【早期内部七百四十二·点2】"对不准也必须打"的宽限拍数。
     * <p>为什么需要它：{@link #aimBallistic} 只在炮口真的掰到 {@link #AIM_ALIGN_DEG} 以内时
     * 才返回 true，而"炮管方向写在车体坐标里、不能独立转"的车（AC-130H 三门炮、AH-6 机炮、
     * 飞艇炸弹）**只有机头正对敌人**才能达标——机头是被飞行档逐拍控制的，未必掰得到。
     * 玩家要的是"弹药能发射"（），不是"必须完美对正"。
     * 所以：连续这么多拍没对准就直接开火（打出去的那发由 {@link MaidShellHoming} 纠向目标， 所以"歪着打"也不会白打）。数值取 40 拍 = 2 秒——够机头/炮塔转一个来回。
     */
    private static final int AIM_FORCE_TICKS = 40;

    /** 连续"没对准"的拍数（按车记；一对准立刻清零）。见 {@link #AIM_FORCE_TICKS}。 */
    private static final java.util.Map<UUID, Integer> AIM_STALL =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 【早期内部七百四十二·点2】这辆车的炮**能不能自己转**（有炮塔或武器站）。
     * <p>为什么要问它：{@link #AIM_FORCE_TICKS} 那条"对不准也硬打"的保底**只该给不能自己转的炮**
     * ——AC-130H / AH-6 / 飞艇这些炮管方向写死在车体坐标里的固定炮，不硬打就一辈子不开火。
     * 而能转的炮（M1A2/Mi-28 的炮塔、有武器站的车）只是**转得慢**，多等几拍就能对正；
     * 它们**不该**被硬打（硬打就是把炮弹打进地里，的那一档
     * 就是"等它转到位再打"的结果）。所以判据是：**没有可转的炮架**才允许硬打。
     */
    private static boolean hasSlewableMount(Entity mount) {
        try {
            if (mount == null) {
                return false;
            }
            return Boolean.TRUE.equals(mHasTurret == null ? null : mHasTurret.invoke(mount))
                    || Boolean.TRUE.equals(mHasWeaponStation == null ? null
                            : mHasWeaponStation.invoke(mount));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 瞄准诊断日志的独立频限表（与其它几条日志互不顶掉）。 */
    private static final java.util.Map<UUID, Long> AIMLOG_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 当前炮口方向与期望方向的夹角（度）；拿不到 → -1。 */
    private static double aimErrorDeg(Entity mount, String gun, Vec3 desired) {
        try {
            Vec3 cur = shootVecOfGun(mount, gun);
            if (cur == null || desired == null
                    || cur.lengthSqr() < 1.0E-8 || desired.lengthSqr() < 1.0E-8) {
                return -1.0;
            }
            double dot = clamp(cur.normalize().dot(desired.normalize()), -1.0, 1.0);
            return Math.toDegrees(Math.acos(dot));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return -1.0;
        }
    }

    /**
     * 记/取"连续没对准"的拍数。
     *
     * @param reset true = 这一拍对准了 → 清零；false = 没对准 → +1
     * @return 累加后的拍数（{@code reset=true} 时为 0）
     */
    private static int aimStalledTicks(Entity mount, boolean reset) {
        try {
            if (mount == null) {
                return 0;
            }
            UUID id = mount.getUUID();
            if (reset) {
                AIM_STALL.remove(id);
                return 0;
            }
            Integer n = AIM_STALL.get(id);
            int v = (n == null ? 0 : n) + 1;
            if (AIM_STALL.size() > 512) {
                AIM_STALL.clear(); // 兜底：表不会无限涨（与其它几张表同口径）
            }
            AIM_STALL.put(id, v);
            return v;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 0;
        }
    }

    /**
     * 瞄准诊断留痕（节流 5 秒/车）：日志搜「模组坐骑·瞄准」看"到底有没有在瞄、差多少度"。
     *
     * <p>只读——不动 {@link #AIM_STALL}（那个计数只由 {@code tickAttack} 推进，见
     * {@link #aimStalledTicks}），免得诊断日志把"连续没对准"的拍数刷成假的。
     */
    private static void logAim(Entity mount, String gun, boolean aimed, double deg) {
        try {
            long now = System.currentTimeMillis();
            Long last = AIMLOG_AT.get(mount.getUUID());
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            AIMLOG_AT.put(mount.getUUID(), now);
            if (AIMLOG_AT.size() > 512) {
                AIMLOG_AT.clear();
            }
            Integer stall = AIM_STALL.get(mount.getUUID());
            com.maidsmart.tool.PromaidLog.log("模组坐骑·瞄准", describeKind(mount)
                    + " 炮=" + gun + (aimed ? " 已对准" : " 未对准")
                    + " 夹角=" + (long) deg + "°"
                    + " 累计未对准=" + (stall == null ? 0 : stall) + "拍");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 当前炮口方向与期望方向是否已对准（{@link #AIM_ALIGN_DEG}）。 */
    private static boolean alignedWith(Entity mount, String gun, Vec3 desired) {
        try {
            Vec3 cur = shootVecOfGun(mount, gun);
            if (cur == null || cur.lengthSqr() < 1.0E-8) {
                return false;
            }
            Vec3 a = cur.normalize();
            Vec3 b = desired.normalize();
            double dot = clamp(a.dot(b), -1.0, 1.0);
            double deg = Math.toDegrees(Math.acos(dot));
            return deg <= AIM_ALIGN_DEG;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 解算"炮口要朝哪打"——**逐字照搬** {@code VehicleWeaponUtils.turretAutoAimFromUuid}：
     * <pre>
     *   vec3 = getShootPos(她) − getShootVec(她) × |getShootPos(她) − 她的位置|
     *   targetVel = 目标速度 + (0, 目标重力, 0)          // 提前量；玩家再 ×(2,1,2)
     *   return calculateFiringSolution(vec3, 目标包围盒中心, targetVel, 初速, 重力)
     * </pre> 那个 {@code vec3} 不是笔误：引擎把炮口沿炮管**反投影回车身**当作发射点（消除"炮口已经 领先目标一点"的偏差）。我们照抄，才能和引擎自己开火时算得一模一样的解。 <p>【早期内部七百四十一·点2b/点3】四个量全部改走**按炮名**的重载（{@code getShootPos(String,float)} 等）——740 那一版走的是 {@code Entity} 重载，内部按"她坐哪座"解析武器，于是多座载具 （Mi-28 炮在座 1、AC-130H 炮在座 1/2/3）里"瞄的炮"与"打的炮"不是同一门。 反投影的距离基准改用**炮口到载具原点**（引擎用的是"炮口到她"；她是乘客时两者只差座位偏移， 但用载具原点更稳——她若是乘客，{@code position()} 就是座位，与载具原点差那一截座位偏移）。
     */
    private static Vec3 firingSolution(Entity mount, String gun, EntityMaid maid, LivingEntity target) {
        return firingSolution(mount, gun, maid, target, false);
    }

    /**
     * @param fromMuzzle true = 直接用真实炮口当发射点。直瞄路径必须用它：
     *     载具外模 的机枪 {@code ShootPos.Directions=["Passenger"]}，无乘客时 {@code getShootVec}
     *     并不是炮管实际指向；再按引擎公式反投影，发射点会横向偏出几格。近距离时几格
     *     横向偏移就是几十度（实机日志：FH-77BW 机枪距敌 5.5 格、解算方向偏 30°）。
     *     瞄准诊断仍走 false，保持与引擎 {@code turretAutoAimFromUuid} 同口径。
     */
    private static Vec3 firingSolution(Entity mount, String gun, EntityMaid maid, LivingEntity target,
                                       boolean fromMuzzle) {
        try {
            if (gun == null) {
                return null;
            }
            Vec3 muzzle = shootPosOfGun(mount, gun);
            Vec3 dir = shootVecOfGun(mount, gun);
            if (muzzle == null || dir == null) {
                return null;
            }
            double back = muzzle.distanceTo(mount.position());
            // 【早期内部一千零五十五】炮管朝向与车头相反时（FH-77BW/Type 63 这类后置炮，
            // 或炮塔转到车后），muzzle − dir×back 会落到车体另一侧，解出的方向整体偏一截。
            // 这种情形直接拿真实炮口当发射点；正常前射仍沿用引擎的"反投影"。
            Vec3 fwd = Vec3.directionFromRotation(0.0F, mount.getYRot());
            boolean backward = dir.normalize().dot(fwd.normalize()) < 0.0;
            Vec3 launch = (fromMuzzle || backward) ? muzzle : muzzle.subtract(dir.scale(back));
            Vec3 targetPos = target.getBoundingBox().getCenter();
            Vec3 targetVel = target.getDeltaMovement();
            try {
                double g = target.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.GRAVITY);
                targetVel = targetVel.add(0.0, g, 0.0);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
            if (target instanceof net.minecraft.world.entity.player.Player) {
                targetVel = targetVel.multiply(2.0, 1.0, 2.0);
            }
            double velocity = projectileVelocityOfGun(mount, gun);
            double gravity = projectileGravityOfGun(mount, gun);
            Object sol = mRangeFiringSolution.invoke(null, launch, targetPos, targetVel, velocity, gravity);
            Vec3 out = sol instanceof Vec3 v ? v : null;
            if (out != null) {
                // 【早期内部七百四十二】把"这一拍算出来该朝哪"留在按车的表里——诊断日志要用它报
                // "炮口离期望方向还差几度"（{@link #lastDesired}）。纯记录，不影响任何决策。
                LAST_DESIRED.put(mount.getUUID(), out);
                if (LAST_DESIRED.size() > 512) {
                    LAST_DESIRED.clear();
                }
            }
            return out;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /** 载具 UUID → 最近一次 {@link #firingSolution} 算出的期望炮口方向。只给诊断日志用。 */
    private static final java.util.Map<UUID, Vec3> LAST_DESIRED =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 最近一次算出的期望炮口方向；没有 → null。 */
    private static Vec3 lastDesired(Entity mount) {
        try {
            return mount == null ? null : LAST_DESIRED.get(mount.getUUID());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /* ---------- 按**炮名**取炮位/炮向/弹道参数（多座载具正解；见 gunNameFor 的注释） ---------- */

    /** {@code getShootPos(String, float)}——**这门炮**的炮口世界位置。 */
    private static Vec3 shootPosOfGun(Entity mount, String gun) {
        try {
            if (mGetShootPosName == null) {
                return null;
            }
            Object v = mGetShootPosName.invoke(mount, gun, 1.0f);
            return v instanceof Vec3 vec ? vec : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /** {@code getShootVec(String, float)}——**这门炮**炮管的当前朝向。 */
    private static Vec3 shootVecOfGun(Entity mount, String gun) {
        try {
            if (mGetShootVecName == null) {
                return null;
            }
            Object v = mGetShootVecName.invoke(mount, gun, 1.0f);
            return v instanceof Vec3 vec ? vec : null;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /** {@code getProjectileVelocity(String)}（这门炮的初速；拿不到退回引擎默认 20）。 */
    private static double projectileVelocityOfGun(Entity mount, String gun) {
        try {
            Object v = mGetProjectileVelocityName.invoke(mount, gun);
            if (v instanceof Number n && n.doubleValue() > 0.0) {
                return n.doubleValue();
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return 20.0;
    }

    /** {@code getProjectileGravity(String)}（这门炮的重力；拿不到退回引擎默认 0.05）。 */
    private static double projectileGravityOfGun(Entity mount, String gun) {
        try {
            Object v = mGetProjectileGravityName.invoke(mount, gun);
            if (v instanceof Number n && n.doubleValue() > 0.0) {
                return n.doubleValue();
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return 0.05;
    }

    /* ---------- 按炮名那一组是唯一路径；下面这些"按乘客/按座位"的旧入口已在 741 删除 ---------- */

    /**
     * 【早期内部七百三十一】弹匣补弹：弹匣空 + 车容器里有对得上的弹 → 自己装。
     * 反编译 {@code 枪械数据.reloadAmmo(Entity,boolean)}：从 {@code countBackupAmmo} 取、
     * 扣容器、写 {@code ammo}。{@code Entity} 参传**车自己**（{@code getAmmoSupplier()}）。
     */
    private static void ensureMagazineLoaded(Entity mount, int seat) {
        try {
            if (mGetGunDataSeat == null) {
                return;
            }
            ensureGunLoaded(mount, mGetGunDataSeat.invoke(mount, seat));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 【早期内部七百七十四·点2】按**炮名**补弹匣——全车炮管一起开火时，每一门都要能自己装填
     * （旧版只补"她坐那一座 + 主炮"两门，别的炮打空弹匣后永远哑火）。
     */
    private static void ensureGunLoaded(Entity mount, String gun) {
        try {
            if (gun == null) {
                return;
            }
            ensureGunLoaded(mount, gunDataOf(mount, gun));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 补弹匣的共用实现（枪械数据 已取到）：空匣 + 车容器里有对得上的弹 → reloadAmmo。 */
    private static void ensureGunLoaded(Entity mount, Object gd) {        try {
            if (gd == null || mGunReloadAmmo == null) {
                return;
            }
            if (mGunReloading != null) {
                Object rel = mGunReloading.invoke(gd);
                if (Boolean.TRUE.equals(rel)) {
                    return; // 正在装填 → 别打断
                }
            }
            Entity supplier = mount;
            if (mAmmoSupplier != null) {
                try {
                    Object s = mAmmoSupplier.invoke(mount);
                    if (s instanceof Entity e) {
                        supplier = e;
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            if (mGunCurrentAmmo != null) {
                Object cur = mGunCurrentAmmo.invoke(gd, supplier);
                if (cur instanceof Integer i && i > 0) {
                    return; // 还有弹 → 不用补
                }
            }
            mGunReloadAmmo.invoke(gd, supplier, false);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * <h2>为什么需要"直接写"</h2>
     * 实机日志（777 那一局）实证：创造盒在 TRACK 车容器里，
     * {@code Passenger机枪}（无弹匣型）每 5 秒稳定开火——说明引擎的
     * {@code countBackupAmmo} **认**这个盒（返回 MAX_VALUE）；而 {@code Cannon}/{@code 机枪}
     * （弹匣&gt;0 的弹匣型）全程「弹匣空、全部弹种都换不出余弹」——因为它们的
     * {@code hasEnoughAmmoToShoot} 只读 {@code ammo.get()}，**弹匣得有人装**： · 引擎自己的 autoReload 依赖 {@code 枪械参数.AUTO_RELOAD}（载具武器 json 没写， 默认为假/空 ⇒ {@code autoReload} 直接 return，车上没有任何人按键装填）； · 我们调 {@code reloadAmmo} 时，它内部先查 {@code useBackpackAmmo()}（弹匣型为假， 可继续）再取 {@code countBackupAmmo}——理论上能装，但实机表现为没装上 （装填状态/时序与节点判断纠缠，见 775/776 两轮的反复）。 所以这里用最直白、与「创造盒=无限弹」语义完全一致的做法：**直接把弹匣值写成满** （{@code 枪械数据.ammo} 是 public 的 {@code IntValue}，载具外模 自己在创造模式玩家身上 也是这么干的——反编译 {@code 枪械数据.change弹药消耗口:630-632}： {@code if (ammoSupplier instanceof Player && isCreative) ammo.set(弹匣)}）。 <p>弹药消耗照旧走引擎（弹匣型在 {@code afterShoot} 里 {@code ammo -= cost}）——我们只在 每次开火前把它补回满值，**不产生任何物品**，也不碰背包/容器。
     */
    private static void forceMagazineFull(Object gd) {
        try {
            if (gd == null || fGunAmmo == null || mIntValueGet == null || mIntValueSet == null
                    || mGunGetProp == null || fGunPropMagazine == null) {
                return;
            }
            Object magObj = mGunGetProp.invoke(gd, fGunPropMagazine.get(null));
            if (!(magObj instanceof Number magNum)) {
                return;
            }
            int mag = magNum.intValue();
            if (mag <= 0) {
                return; // 无弹匣武器（背包弹型）：它的无限弹由 forceBackupAmmoFull / countBackupAmmo 负责
            }
            Object ammoVal = fGunAmmo.get(gd);
            if (ammoVal == null) {
                return;
            }
            Object curObj = mIntValueGet.invoke(ammoVal);
            int cur = curObj instanceof Number n ? n.intValue() : 0;
            if (cur < mag) {
                mIntValueSet.invoke(ammoVal, mag);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * <p>为什么必须写它：{@code Vehicle枪械物品.canShoot} 的最后一关是
     * {@code 载具实体.getAmmo(data) >= AMMO_COST_PER_SHOOT}，而
     * {@code getAmmo = useBackpackAmmo() ? backupAmmoCount.get() : ammo.get()}
     * （{@code 载具实体:5707}，反编译实证）——**机枪/乘客机枪这类无弹匣武器，判的是
     * backupAmmoCount 这个值**，不是 {@code ammo}、也不是实时的 {@code countBackupAmmo}。
     */
    private static void forceBackupAmmoFull(Object gd) {
        try {
            if (gd == null || fGunBackupAmmoCount == null || mIntValueGet == null || mIntValueSet == null) {
                return;
            }
            Object bv = fGunBackupAmmoCount.get(gd);
            if (bv == null) {
                return;
            }
            Object curObj = mIntValueGet.invoke(bv);
            int cur = curObj instanceof Number n ? n.intValue() : 0;
            if (cur < FORCE_BACKUP_AMMO) {
                mIntValueSet.invoke(bv, FORCE_BACKUP_AMMO);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * <p>反编译实证：{@code Vehicle枪械物品.canShoot} 除弹量外还有五道闸——
     * {@code !overHeat}、{@code heat <= 100}、{@code !reloading()}、{@code !charging()}、
     * {@code !bolt.needed}。任意一道为真，主炮就是"一点动静都没有"。
     * <ul>
     *   <li>①② 装填中 / 拉栓中 / 蓄力中：直接调 载具外模 自己的 {@code 枪械数据.resetStatus()}
     *       （{@code 枪械数据:641}，它一手清掉 reload / bolt / charge / fireIndex）；</li> <li>③ 过热 / 热度：把 {@code overHeat} 置 false、{@code heat} 归零（机枪连射的闸）。</li> </ul> 只在"车容器里有创造盒"（{@link #vehicleHasInfiniteAmmo}）时调用——也就是玩家要的 "检测到创造弹药盒就强制允许开炮"，不碰正常实弹玩法。
     */
    private static void forceReadyState(Object gd) {
        try {
            if (gd == null) {
                return;
            }
            if (mGunResetStatus != null) {
                mGunResetStatus.invoke(gd);
            }
            if (fGunOverHeat != null && mBoolValueGet != null && mBoolValueSet != null) {
                Object ov = fGunOverHeat.get(gd);
                if (ov != null && Boolean.TRUE.equals(mBoolValueGet.invoke(ov))) {
                    mBoolValueSet.invoke(ov, false);
                }
            }
            if (fGunHeat != null && mDoubleValueGet != null && mDoubleValueSet != null) {
                Object hv = fGunHeat.get(gd);
                if (hv != null) {
                    Object h = mDoubleValueGet.invoke(hv);
                    if (h instanceof Number n && n.doubleValue() > 0.0) {
                        mDoubleValueSet.invoke(hv, 0.0);
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 【早期内部七百七十八·点1】这条后门的唯一入口：检测到创造盒 → 把这一门炮按到"可以开火"。
     *
     * <p>玩家定的口径：「只需要直接走个后门，一检测到创造弹药盒让他强制允许开炮就可以了，
     * 完全不需要做任何的审查」。所以这里不做任何"弹种/换炮"判断，只把
     * {@code Vehicle枪械物品.canShoot} 那六道闸逐一按到通过：弹匣值、后备弹显示值、状态位、过热度。
     */
    private static void forceAllowShoot(Object gd) {
        forceMagazineFull(gd);
        forceBackupAmmoFull(gd);
        forceReadyState(gd);
    }

    /** 这门炮此刻过不了 {@code canShoot} 时，把每一道闸的值打出来（只给"无限弹"那条后门用）。 */
    private static String shootGateText(Entity mount, Object gd, Entity supplier) {
        StringBuilder sb = new StringBuilder();
        try {
            if (mVehicleGetAmmo != null) {
                sb.append("车侧弹量=").append(mVehicleGetAmmo.invoke(mount, gd)).append(' ');
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        sb.append("ammo=").append(intValueText(fGunAmmo, gd, mIntValueGet));
        sb.append(" 后备=").append(intValueText(fGunBackupAmmoCount, gd, mIntValueGet));
        try {
            if (mGunReloading != null) {
                sb.append(" 装填中=").append(Boolean.TRUE.equals(mGunReloading.invoke(gd)));
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        try {
            if (mGunCharging != null) {
                sb.append(" 蓄力中=").append(Boolean.TRUE.equals(mGunCharging.invoke(gd)));
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        sb.append(" 拉栓=").append(boolValueText(fGunBoltSub, fBoltNeeded, gd, mBoolValueGet));
        sb.append(" 过热=").append(boolValueText(fGunOverHeat, null, gd, mBoolValueGet));
        sb.append(" 热度=").append(doubleValueText(fGunHeat, gd, mDoubleValueGet));
        try {
            if (mGunCanShoot != null) {
                sb.append(" canShoot=").append(Boolean.TRUE.equals(mGunCanShoot.invoke(gd, supplier)));
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return sb.toString();
    }

    private static String intValueText(java.lang.reflect.Field holder, Object gd, Method get) {
        try {
            if (holder == null || get == null) {
                return "?";
            }
            Object v = holder.get(gd);
            if (v == null) {
                return "?";
            }
            Object n = get.invoke(v);
            return n instanceof Number num ? String.valueOf(num.intValue()) : "?";
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return "?";
        }
    }

    private static String boolValueText(java.lang.reflect.Field holder, java.lang.reflect.Field inner,
                                        Object gd, Method get) {
        try {
            if (holder == null || get == null) {
                return "?";
            }
            Object v = holder.get(gd);
            if (inner != null) {
                v = v == null ? null : inner.get(v);
            }
            if (v == null) {
                return "?";
            }
            return String.valueOf(get.invoke(v));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return "?";
        }
    }

    private static String doubleValueText(java.lang.reflect.Field holder, Object gd, Method get) {
        try {
            if (holder == null || get == null) {
                return "?";
            }
            Object v = holder.get(gd);
            if (v == null) {
                return "?";
            }
            Object n = get.invoke(v);
            return n instanceof Number num ? fmt2(num.doubleValue()) : "?";
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return "?";
        }
    }

    /**
     * <h2>实机日志（774 那一版，01:51:52 / 01:51:57）</h2>
     * 坦克主炮 {@code Cannon} 只打了两发（弹匣 1 + 装填 100 拍 = 5 秒，正好两发），此后
     * 78 秒里每一轮都只有 {@code 机枪} / {@code Passenger机枪}——
     * 主炮"打空车里那两发就再也没响过"。
     * <h2>为什么（与点1的"弹药盒"是同一个病根的另一半）</h2>
     * M1A2 主炮的 {@code AmmoType} 是**一张表**（{@code large_shell_ap} / {@code large_shell_he} / {@code large_shell_gs}，vehicle json 实证），而 {@code 枪械数据} 同时只有**一个** {@code selected弹药消耗口}。旧版装填判据只看当前选中那一种、也从不换弹种： 她带着 HE、炮上选着 AP → HE 搬不进车（识弹失败）、炮也没人会去切到 HE → 这门炮就永远"没有对得上的弹"。 <h2>本方法</h2> ① {@link #ensureGunLoaded(Entity, String)}——弹匣空了先从车容器补； ② 仍不能射（{@code canShoot=false}）→ 在这门炮**自己的弹种表**里换一个真有余弹的弹种 （与 745 的 {@code ensureUsableAmmoMode} 同一套账：{@code count(gd, supplier) > 0}）； ③ 换完再补一次弹匣。 三步之后仍不能射 → 记一条「模组坐骑·缺弹」（5 秒/车/炮）：下次日志里直接能看出"是没弹 还是别的原因"，不用再猜。 <p>【早期内部七百七十七·点1】在最前面加"创造盒 = 无限弹"一条：车容器里有创造盒时 （{@link #vehicleHasInfiniteAmmo}），**每轮开火前直接 {@link #force弹匣Full 把弹匣写满}** ——实机日志（777 那一局）里 {@code Passenger机枪}（无弹匣型）能一直响、 {@code Cannon}/{@code 机枪}（弹匣型）永远「弹匣空」的病根就在这里：弹匣型武器的 {@code hasEnoughAmmoToShoot} 只读 {@code ammo.get()}，而车上没有任何人会替它装填 （引擎 autoReload 依赖的 {@code AUTO_RELOAD} 载具 json 没开）。写满之后照旧走引擎开火 （消耗由 {@code afterShoot} 正常扣），所以这是"引擎原账上的无限弹"，不是虚拟弹药。
     */
    private static void prepareGun(Entity mount, String gun) {
        try {
            if (mount == null || gun == null) {
                return;
            }
            // 【R1154】只认**车容器里**的创造盒。引擎的 hasCreativeAmmoBox(车) 还会把任何乘客
            // （包括玩家的整个背包）里的盒子算进来——玩家在创造模式随手带一个，女仆就对着空炮
            // 一直扣扳机。容器里没盒时走正常装填；且"车容器里没有真弹"就绝不装填，
            // 否则 reloadAmmo 会从那个虚拟源把弹匣灌满，下一拍又变成"有弹"。
            if (vehicleContainerHasCreativeAmmoBox(mount)) {
                // 【早期内部七百七十八·点1】后门（玩家口径：「一检测到创造弹药盒让他强制允许开炮就可以了，
                // 完全不需要做任何的审查」）：这里**不再**走 ensureGunLoaded / 换弹种 / 换炮 / 缺弹留痕，
                // 只把这一门炮按到可开火就返回。
                Object infGd = gunDataOf(mount, gun);
                if (infGd != null) {
                    forceAllowShoot(infGd);
                    Entity sup = ammoSupplierOf(mount);
                    if (mGunCanShoot == null || Boolean.TRUE.equals(mGunCanShoot.invoke(infGd, sup))) {
                        logInfiniteReload(mount);
                    } else {
                        // 走到这里说明还有一道我们没料到的闸（把每一道的值打出来，便于下次一眼定位）。
                        logInfiniteBlocked(mount, gun, infGd, sup);
                    }
                    return;
                }
            }
            if (gunHasLiveAmmo(mount, gunDataOf(mount, gun))) {
                ensureGunLoaded(mount, gun);
            }
            Object gd = gunDataOf(mount, gun);
            if (gd == null || mGunCanShoot == null) {
                return;
            }
            Entity supplier = ammoSupplierOf(mount);
            if (Boolean.TRUE.equals(mGunCanShoot.invoke(gd, supplier))) {
                return;
            }
            if (switchGunAmmoType(gd, supplier, gun)) {
                Object switched = gunDataOf(mount, gun);
                if (gunHasLiveAmmo(mount, switched)) {
                    ensureGunLoaded(mount, switched);
                }
                if (Boolean.TRUE.equals(mGunCanShoot.invoke(gd, supplier))) {
                    return;
                }
            }
            logGunDry(mount, gun);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 补弹/开火共用的弹药来源实体：{@code mount.getAmmoSupplier()}（反编译返回车自己）。 */
    private static Entity ammoSupplierOf(Entity mount) {
        try {
            if (mAmmoSupplier != null) {
                Object s = mAmmoSupplier.invoke(mount);
                if (s instanceof Entity e) {
                    return e;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return mount;
    }

    /**
     * 这门炮此刻**能不能真的打出一发**（弹匣/后备弹、装填/拉栓/蓄力/过热），走引擎自己的
     * {@code 枪械数据.canShoot}（载具武器是 {@code Vehicle枪械物品.canShoot} 覆写，最后一关是
     * {@code getAmmo(data) >= AMMO_COST_PER_SHOOT}）。引擎的 {@code vehicleShoot} 只扣扳机、
     * 不查弹匣；直瞄失败回退到它时不回查就会"武器空了还在打"。反射拿不到 → true（不锁死）。
     */
    private static boolean canGunShoot(Entity mount, String gun) {
        try {
            if (mount == null || gun == null || mGunCanShoot == null) {
                return true;
            }
            Object gd = gunDataOf(mount, gun);
            if (gd == null) {
                return false;
            }
            // 【R1154】引擎的 canShoot 会被"乘客背包里的创造盒"骗过（见 gunHasLiveAmmo），
            // 先用我们自己的"车容器/弹匣里真有弹"把一道关，再问引擎的装填/过热/拉栓。
            if (!gunHasLiveAmmo(mount, gd)) {
                return false;
            }
            return Boolean.TRUE.equals(mGunCanShoot.invoke(gd, ammoSupplierOf(mount)));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return true;
        }
    }

    /**
     * 这门炮在**车自己的容器/弹匣**里有没有真弹（不吃"乘客背包里的创造盒"）。
     * <p>载具外模 的 {@code hasCreativeAmmoBox(车)} 把任何乘客（含玩家整个背包）的盒子都算成
     * 这辆车的无限弹——玩家创造模式随手带一个，女仆就对着空炮扣扳机。这里只认：车容器里
     * 真有的创造盒，或 {@code selected弹药消耗口().count(gd, 车) > 0} 的实弹（只扫车容器）。
     */
    private static boolean gunHasLiveAmmo(Entity mount, Object gd) {
        try {
            if (mount == null || gd == null) {
                return false;
            }
            if (vehicleContainerHasCreativeAmmoBox(mount)) {
                return true; // 车容器里的创造盒：玩家明确放进来的无限弹
            }
            // 弹匣型：只有 弹匣 > 0 时才读 ammo（背包弹型的 ammo 不参与判据）。
            if (fGunAmmo != null && mIntValueGet != null && fGunPropMagazine != null && mGunGetProp != null) {
                Object magObj = mGunGetProp.invoke(gd, fGunPropMagazine.get(null));
                if (magObj instanceof Number magNum && magNum.intValue() > 0) {
                    Object v = fGunAmmo.get(gd);
                    Object n = v == null ? null : mIntValueGet.invoke(v);
                    if (n instanceof Number num && num.intValue() > 0) {
                        return true; // 弹匣里现成的
                    }
                }
            }
            // 车容器里的实弹（不含乘客背包/客座创造盒）。
            if (mGunSelectedAmmo != null && mConsumerCount != null) {
                Object consumer = mGunSelectedAmmo.invoke(gd);
                if (consumer != null) {
                    Object c = mConsumerCount.invoke(consumer, gd, ammoSupplierOf(mount));
                    if (c instanceof Integer i && i > 0) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /**
     * 【R1154】把"强制写弹"通过车自己的 {@code modify枪械数据(gun, Consumer)} 落地：它会
     * {@code save()} 并强制同步 {@code GUN_DATA_MAP}。直接写 {@code 枪械数据.ammo} 只有服务端知道，
     * 玩家座舱 HUD 一直显示 0，看起来就是"武器没弹也能开火"。
     */
    private static void forceAllowShootSynced(Entity mount, String gun, Object gd) {
        forceAllowShoot(gd); // 服务端先按平：保证这一发能打，不依赖同步是否成功
        if (mModifyGunData == null || mount == null || gun == null) {
            return;
        }
        try {
            long now = System.currentTimeMillis();
            String key = mount.getUUID() + "|" + gun;
            Long last = FORCE_SYNC_AT.get(key);
            if (last != null && now - last < FORCE_SYNC_INTERVAL_MS) {
                return; // 连射时不必每一发都 save+sync，HUD 半秒内刷新一次就够
            }
            FORCE_SYNC_AT.put(key, now);
            if (FORCE_SYNC_AT.size() > 256) {
                FORCE_SYNC_AT.clear();
            }
            java.util.function.Consumer<Object> noop = data -> { };
            mModifyGunData.invoke(mount, gun, noop);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** {@link #forceAllowShootSynced} 的同步频限（车+炮，毫秒）。 */
    private static final java.util.Map<String, Long> FORCE_SYNC_AT =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final long FORCE_SYNC_INTERVAL_MS = 500L;

    /**
     * 在这门炮自己的弹种表里换一个"真有余弹"的弹种（775·点1）。
     *
     * <p>判据与引擎 {@code canShoot} 同源：{@link #ammoAvailable}（现成弹匣或
     * {@code selected弹药消耗口().count(gd, supplier) > 0}）。一个都换不出来 → 把弹种
     * **还原成原来那个**（不替玩家改选择）并返回 false。
     */
    private static boolean switchGunAmmoType(Object gd, Entity supplier, String gun) {
        try {
            if (gd == null || mChangeAmmoConsumer == null || mGunGetProp == null
                    || fGunPropAmmoConsumer == null) {
                return false;
            }
            Object list = mGunGetProp.invoke(gd, fGunPropAmmoConsumer.get(null));
            int n = sizeOf(list);
            if (n <= 0) {
                return false;
            }
            // 当前选中的是第几项（用于"换不出来就还原"）
            int orig = -1;
            if (mGunSelectedAmmo != null) {
                Object sel = mGunSelectedAmmo.invoke(gd);
                for (int i = 0; i < n; i++) {
                    if (listGet(list, i) == sel) {
                        orig = i;
                        break;
                    }
                }
            }
            for (int i = 0; i < n; i++) {
                try {
                    mChangeAmmoConsumer.invoke(gd, i, supplier);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    continue;
                }
                if (ammoAvailable(gd, supplier)) {
                    com.maidsmart.tool.PromaidLog.log("模组坐骑·弹种",
                            "「" + gun + "」当前弹种无弹 → 切到弹种 #" + i);
                    return true;
                }
            }
            if (orig >= 0) {
                try {
                    mChangeAmmoConsumer.invoke(gd, orig, supplier); // 还原：不替玩家改选中的弹种
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /** 这一门炮"彻底没弹"时的留痕（5 秒/车/炮，日志搜「模组坐骑·缺弹」）。 */
    private static void logGunDry(Entity mount, String gun) {
        try {
            long now = System.currentTimeMillis();
            String key = mount.getUUID() + "|" + gun;
            Long last = ADRY_AT.get(key);
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            if (ADRY_AT.size() > 512) {
                ADRY_AT.clear();
            }
            ADRY_AT.put(key, now);
            com.maidsmart.tool.PromaidLog.log("模组坐骑·缺弹", describeKind(mount)
                    + " 炮「" + gun + "」弹匣空、全部弹种都换不出余弹（车容器与她背包都没有对得上的弹）");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 「缺弹」留痕节流表（车+炮 → 上次毫秒）。 */
    private static final java.util.Map<String, Long> ADRY_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** {@code getAmmoSupplier()}（反编译：返回车自己）——补弹时作为弹药来源实体。 */
    private static Method mAmmoSupplier;

    /**
     * <p>【为什么 targetPos 传 null】反编译实证：{@code 枪械物品.shoot} 里那个位置参数**只有
     * {@code MissileProjectile}（制导导弹）读**——它被翻成 {@code setTargetVec} 当航路点；
     * 炮/炮弹一律不读，只按 {@code getShootVec()}（炮管朝向）飞。所以"打中"这件事完全由
     * {@link #aimBallistic} 把炮管摆对来负责，这里不需要再传位置（传了也是白传）。
     * <p>【为什么不再传 UUID】UUID 同样只对制导导弹有用（{@code setTargetUuid}）。传它无害，
     * 但为保持"炮弹/导弹都正确"这里仍传目标 UUID：导弹会因此进入制导，炮弹忽略它。 @return true = 这一拍真的把开火调用发出去了
     */
    static boolean fireAt(Entity mount, EntityMaid maid, LivingEntity target) {
        return fireAt(mount, maid, target, null);
    }

    /**
     * 【早期内部七百七十四·点2】按**指定炮名**开火（{@code gun==null} 时退回"本车主炮"）。
     *
     * <p>全车炮管一起开火时，每一门都走这个入口：先直瞄（{@link #directFireAt}），直瞄不可用
     * 或这门炮是投弹时退回引擎那条 {@code vehicleShoot}。
     */
    static boolean fireAt(Entity mount, EntityMaid maid, LivingEntity target, String gun) {
        try {
            if (mount == null || maid == null || target == null || !target.isAlive()) {
                return false;
            }
            // 【早期内部七百七十三·点3】优先走**直瞄**（女仆枪械模式式瞄准）——见 {@link #directFireAt}。
            // 反射不可用 / 这门炮取不到时返回 false，下面原样走引擎那条路。
            if (directFireAt(mount, maid, target, gun)) {
                return true;
            }
            // 【早期内部七百四十一·点2b/点3】按**炮名**开火（{@code vehicleShoot(LivingEntity,String,UUID,Vec3)}）。
            // 为什么不能用按乘客的那个重载：它走 {@code getSeatIndex(maid)} → {@code get枪械数据(座号)}
            // → 打的是**她那座**的武器。Mi-28 上她在座 0、炮在座 1，于是"瞄炮塔、打火箭弹"；
            // AC-130H 上座 0 压根没武器，那个重载会在 Kotlin 的 {@code checkNotNull(gunData)} 上
            // **抛 IllegalStateException**（反编译实证）。按炮名则两头都对齐，且它对没有炮塔的车
            // 同样有效（AC-130H 的三门炮就是靠这一条打出去的）。
            // 【为什么 targetPos 仍传 null】反编译 {@code 枪械物品.shoot} 实证：那个位置参数**只有
            // {@code MissileProjectile}（制导导弹）读**，炮弹一律按炮管当前朝向飞。UUID 照传 （导弹因此制导；炮弹忽略）。
            String use = gun != null ? gun : gunNameFor(mount, maid);
            if (use == null || mVehicleShootByName == null) {
                return false;
            }
            // 【早期内部一千一百零九】引擎那条 vehicleShoot 不看弹匣——Mob 自动开火链的旧口径
            // （它只按 RPM 扣扳机）。没弹/正在装填/过热时若放它进去，就是"武器明明空了
            // 还在开火"。直瞄那条已经查过 canShoot，这里给引擎回退补同一道闸。
            if (!canGunShoot(mount, use)) {
                logShotHeld(mount, use, "没有可用弹药 / 正在装填或过热");
                return false;
            }
            mVehicleShootByName.invoke(mount, maid, use, target.getUUID(), null);
            logShot(mount, maid, use, shootPosOfGun(mount, use),
                    firingSolution(mount, use, maid, target), target, false);
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /* ==================== 早期内部七百七十三·点3：直瞄开火（女仆枪械模式式瞄准） ==================== */

    /**
     * 【早期内部七百七十三·点3】"直瞄开火"这条后门此刻可用吗（反射齐）。
     *
     * <p>供 {@code tickAttack} 的开火闸用：可用时**不再等炮塔转到 {@code AIM_ALIGN_DEG} 以内**——
     * 方向由 {@link #directFireAt} 自己给，打出去的弹不依赖炮塔转到哪。
     */
    static boolean directFireReady() {
        return ctorShootParams != null && mGunDataShootParams != null;
    }

    /** 炮口到目标这条线至少要先空出这么多格，才允许扣扳机（见 {@link #directFireAt}）。 */
    private static final double MUZZLE_PROBE = 16.0;
    /** 直瞄时允许保留的最大散布：FH-77BW 机枪 json 写 0.25（约 14°），原样照发必然打空。 */
    private static final double AI_DIRECT_FIRE_MAX_SPREAD = 0.02;

    /** 「炮管没对准 / 炮口被挡 → 这一拍按住」的留痕节流（车|炮 → 毫秒）。 */
    private static final java.util.Map<String, Long> HELD_FIRE_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 为什么这一拍没开火（日志搜「模组坐骑·按住」；2 秒/车/炮）。 */
    private static void logShotHeld(Entity mount, String gun, String why) {
        try {
            long now = System.currentTimeMillis();
            String key = mount.getUUID() + "|" + gun;
            Long last = HELD_FIRE_AT.get(key);
            if (last != null && now - last < 2000L) {
                return;
            }
            if (HELD_FIRE_AT.size() > 256) {
                HELD_FIRE_AT.clear();
            }
            HELD_FIRE_AT.put(key, now);
            com.maidsmart.tool.PromaidLog.log("模组坐骑·按住", describeKind(mount)
                    + " 炮=" + gun + " " + why + " → 这一拍不发射");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 从炮口沿解算方向探 {@code probe} 格，没有任何方块阻挡 → true（拿不到世界/异常 → 不拦）。 */
    private static boolean muzzlePathClear(Entity mount, Vec3 muzzle, Vec3 dir, double probe) {
        try {
            if (mount == null || muzzle == null || dir == null || dir.lengthSqr() < 1.0E-8) {
                return true;
            }
            Vec3 to = muzzle.add(dir.normalize().scale(probe));
            net.minecraft.world.phys.BlockHitResult hit = mount.level().clip(
                    new net.minecraft.world.level.ClipContext(muzzle, to,
                            net.minecraft.world.level.ClipContext.Block.COLLIDER,
                            net.minecraft.world.level.ClipContext.Fluid.NONE, mount));
            return hit.getType() == net.minecraft.world.phys.HitResult.Type.MISS;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return true;
        }
    }

    /**
     * <h2>
     * 「让外模单独开载具，子弹好像从车底打出来的。然后子弹让方块吃了。空中载具好像也一样，
     *  子弹散布很乱，并且都集中在脚下。……女仆使用载具上的武器进行攻击时命中率堪忧。
     *  哪怕走强制的后门也都没有用。能不能改成跟女仆枪械模式一样的瞄准机制呢？」
     * <h2>女仆枪械模式为什么准（反编译实证）</h2>
     * {@code 枪械物品.shoot(ShootParameters)} → {@code shootBullet}：弹体用传入的 {@code shootPosition} 生成、逐字沿传入的 {@code shootDirection} 飞——"往哪打"就是开火 那一刻算出来的方向，中间**没有**"炮塔要慢慢转过去 / 机头要掰过来"的机械环节。 载具那条 {@code vehicleShoot} 用的却是 {@code getShootVec(炮名)} 的**当前**朝向， 于是"没转到位就打 / 转到位了车却又动了"都会让炮弹飞偏——这就是玩家看到的 "从车底打出来、打在脚下"。 <h2>本方法</h2> 逐字照做：炮口取 {@code getShootPos(炮名)}（与引擎开火同一处），方向取 {@link #firingSolution}（引擎自己的 {@code calculateFiringSolution}：重力下坠 + 提前量）， 用 载具外模 自己的 {@code ShootParameters} 构造后调 {@code 枪械数据.shoot(...)}——弹药扣除、 冷却、过热、音效、后坐全部仍由枪自己那条链处理（与 {@code vehicleShoot} 后半段同源）。 打出去的这一发**一定**沿解算方向飞；炮塔照旧由 {@link #aimBallistic} 慢慢转（纯观感）。 <p>投弹（炮名含 Bomb）不走这条：它的物理是"往下丢"，引擎那条 {@code Directions=["Bomb"]} 的口径 + 投弹安全高度那一套更合适，保持原路。 @return true = 已按直瞄路径把开火调用发出去了；false = 反射不可用/这门炮取不到/没弹 → 交回引擎原路（{@link #vehicleShootByName}）
     */
    static boolean directFireAt(Entity mount, EntityMaid maid, LivingEntity target) {
        return directFireAt(mount, maid, target, null);
    }

    /**
     * 【早期内部七百七十四·点2】按**指定炮名**直瞄开火（{@code gun==null} → 退回"本车主炮"）。
     *
     * <p>多炮齐射时每一门都单独走一遍：炮口/弹道参数/散布全按这一门自己的数据取，
     * 所以"哪一门打哪一门的"不会串。
     */
    static boolean directFireAt(Entity mount, EntityMaid maid, LivingEntity target, String gun) {
        try {
            if (mount == null || maid == null || target == null || !target.isAlive()
                    || !directFireReady()) {
                return false;
            }            String use = gun != null ? gun : gunNameFor(mount, maid);
            if (use == null) {
                return false;
            }
            if (isBombGun(use)) {
                return false; // 投弹保持引擎原路（见方法注释）
            }
            Object gd = gunDataOf(mount, use);
            if (gd == null) {
                return false;
            }
            // 【早期内部七百七十八·点1 / R1154】只认**车容器里**的创造盒 → 先把这门炮按到可开火：
            // 弹匣/后备弹写足 + 清装填·拉栓·蓄力 + 过热度归零，见 forceAllowShoot。
            // 走 modify枪械数据 同步到客户端，座舱 HUD 才不会一直显示 0。
            if (vehicleContainerHasCreativeAmmoBox(mount)) {
                forceAllowShootSynced(mount, use, gd);
            }
            Entity supplier = mount;
            if (mAmmoSupplier != null) {
                try {
                    Object s = mAmmoSupplier.invoke(mount);
                    if (s instanceof Entity e) {
                        supplier = e;
                    }
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            // 【R1154】乘客背包里的创造盒不算这辆车的弹——引擎 canShoot 会被它骗过，
            // 这里先用"车容器/弹匣里真有弹"关一道，杜绝空炮发射。
            if (!gunHasLiveAmmo(mount, gd)) {
                return false;
            }
            // 没弹/没拉栓 → 交回原路：它会去装弹 / 换一个"有弹的模式"（ensureAmmo/ensureUsableAmmoMode）。
            if (mGunCanShoot != null) {
                Object ok = mGunCanShoot.invoke(gd, supplier);
                if (!Boolean.TRUE.equals(ok)) {
                    return false;
                }
            }
            Vec3 muzzle = shootPosOfGun(mount, use);
            Vec3 dir = firingSolution(mount, use, maid, target, true);
            if (muzzle == null || dir == null || dir.lengthSqr() < 1.0E-8
                    || !(mount.level() instanceof net.minecraft.server.level.ServerLevel sl)) {
                return false;
            }
            Vec3 sol = dir.normalize();
            // 【早期内部一千〇六十四】炮口到目标这条线的前段必须没有方块。上一版还加过"目标必须
            // 在炮管正面"的闸——AC-130H 的炮写死在侧舷，目标正常就在 90° 侧方，那道闸把
            // 正常侧射全按住了（日志 67 次按住、射速掉一半以上）。直瞄的初始方向本来就取
            // 炮口→目标连线，与炮管当前朝向无关，所以这里只看炮口前段净空。
            // 探测长度夹到"目标距离 - 1"：目标在 10 格内时，16 格的探测会越过目标继续扎进
            // 地面，把本来能命中的近距离开火误判成"炮口被挡"。
            double probe = MUZZLE_PROBE;
            if (target != null) {
                probe = Math.min(MUZZLE_PROBE, Math.max(1.0,
                        target.getBoundingBox().getCenter().distanceTo(muzzle) - 1.0));
            }
            if (!muzzlePathClear(mount, muzzle, sol, probe)) {
                logShotHeld(mount, use, "炮口前方 " + (long) probe + " 格内有方块");
                return false;
            }
            Object params = ctorShootParams.newInstance(supplier, maid, sl, muzzle, sol,
                    gd, Math.min(gunSpreadOf(gd), AI_DIRECT_FIRE_MAX_SPREAD),
                    true, target.getUUID(), null);
            mGunDataShootParams.invoke(gd, params);
            sendVehicleShootFx(mount, maid, use);
            logShot(mount, maid, use, muzzle, dir, target, true);
            // 【早期内部一千〇六十三】这一发当场登记"炮口 + 目标"：多门炮/多目标切换时，
            // 靠旧版"一只女仆一个 pending 槽"会在扫描到弹体之前被下一拍的目标覆盖。
            com.maidsmart.combat.MaidShellHoming.noteSpawned(maid, mount, target, muzzle);
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 读这门炮自己的 {@code 枪械参数.SPREAD}（保持武器手感）；拿不到 → 0（只影响散布，不影响方向）。 */
    private static double gunSpreadOf(Object gd) {
        try {
            if (fGunPropSpread != null && mGunGetProp != null) {
                Object v = mGunGetProp.invoke(gd, fGunPropSpread.get(null));
                if (v instanceof Number n) {
                    return n.doubleValue();
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return 0.0;
    }

    /**
     * 补一发"某座开火了"的客户端同步包（枪口火光/动画用的那一条）——引擎的
     * {@code vehicleShoot} 里会发，我们直瞄绕过了它。**尽力而为**：反射拿不到就不发（不影响命中）。
     *
     * <p>炮位索引固定传 0（多炮管武器只是火光位置不轮流；命中与弹药账走的是枪自己那条链）。
     */
    private static void sendVehicleShootFx(Entity mount, EntityMaid maid, String gun) {
        try {
            if (ctorVehicleShootMsg == null || mSendPacketToAll == null) {
                return;
            }
            Object msg = ctorVehicleShootMsg.newInstance(maid.getUUID(), mount.getUUID(), 0, gun);
            mSendPacketToAll.invoke(null, msg);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 读的就是这两个 UUID（反编译 {@code 载具实体.baseTick:3751-3768} →
     * {@code turretAutoAimFromUuid} / {@code passengerWeaponAutoAimFormUuid}）。
     * <p>
     * {@code getTarget}**：它读的是 {@code getAiTurretTargetUUID()}（炮塔控制位是 Mob 时走
     * {@code turretAutoAimFromUuid}）与 {@code getAiPassengerWeaponTargetUUID()}（武器位同理）。
     * 两个 UUID 一直是空 → 炮塔恒无目标 → 从不算弹道、从不开炮。这里把目标 UUID 补上。 <p>有炮塔/武器位且控制位确实坐着 Mob 时才写；没人坐的那一路写 {@code ""} 清掉， 免得留在车上的旧 UUID 让空位炮塔自己乱瞄。
     */
    public static void applyVehicleAiTargets(Entity mount, LivingEntity target) {
        try {
            if (!isVehicle(mount)) {
                return;
            }
            String uuid = (target == null) ? "" : target.getStringUUID();
            if (mSetAiTurretUUID != null && isControllerMob(mount, mHasTurret, mGetTurretCtrlIdx)) {
                mSetAiTurretUUID.invoke(mount, uuid);
            }
            if (mSetAiWeaponUUID != null && isControllerMob(mount, mHasWeaponStation, mGetWeaponCtrlIdx)) {
                mSetAiWeaponUUID.invoke(mount, uuid);
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 这辆车有没有这个位 / 该位上此刻坐的是不是 Mob（反编译实证：只有 Mob 控制位才走 AI 瞄准）。 */
    private static boolean isControllerMob(Entity mount, Method hasSlot, Method ctrlIdx) {
        try {
            if (hasSlot == null || ctrlIdx == null) {
                return false;
            }
            Object has = hasSlot.invoke(mount);
            if (!Boolean.TRUE.equals(has)) {
                return false;
            }
            Object idxObj = ctrlIdx.invoke(mount);
            int idx = idxObj instanceof Integer i ? i : -1;
            if (idx < 0) {
                return false;
            }
            Object nth = mGetNthEntity == null ? null : mGetNthEntity.invoke(mount, idx);
            return nth instanceof net.minecraft.world.entity.Mob;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 【早期内部七百四十一·点2b/点3】这个位能不能由**我们**接管瞄准——比 {@link #isControllerMob}
     * 宽一档：位存在、索引有效、且**没有玩家坐在那里手动瞄**。
     * <p>为什么要放宽：引擎自己只在"控制位坐着 Mob"时才自动瞄准（{@code 载具实体.baseTick}
     * 那条 {@code instanceof Mob}）。可载具外模的多座载具里，炮塔控制位常常**空着**——
     * Mi-28 的炮塔控制器是座 1 而她（驾驶员）在座 0，座 1 没人。照引擎那道闸，炮塔永远没人瞄，
     * 正是"炮弹准度约等于 0"的另一半。我们算得出弹道解，所以这一档由我们接管；唯一必须让开的是 **玩家正坐在那个位上手动瞄**（那种情况我们插手就是跟玩家抢炮塔）。
     */
    private static boolean isControllerEntity(Entity mount, Method hasSlot, Method ctrlIdx, EntityMaid maid) {
        try {
            if (hasSlot == null || ctrlIdx == null) {
                return false;
            }
            if (!Boolean.TRUE.equals(hasSlot.invoke(mount))) {
                return false;
            }
            Object idxObj = ctrlIdx.invoke(mount);
            int idx = idxObj instanceof Integer i ? i : -1;
            if (idx < 0) {
                return false;
            }
            Object nth = mGetNthEntity == null ? null : mGetNthEntity.invoke(mount, idx);
            if (nth instanceof net.minecraft.world.entity.player.Player) {
                return false; // 玩家在这个位上手动瞄 → 让开
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * <h2>为什么炮艇只能这样瞄（反编译实证）</h2>
     * AC-130H 既没有 {@code TurretPos} 也没有 {@code PassengerWeaponStationPos}，所以引擎那两条
     * 自动瞄准链**都不存在**。更要紧的是它的三门炮（M61/Bofors/M102）的
     * {@code ShootPos.Directions = ["Passenger"]}，而按炮名取的 {@code getShootVec(String,float)}
     * 走的是 **2 参** {@code getVectorFromString(String,float)}——查的是 {@code vectorTransform}
     * 那张表，表里**没有 "Passenger"**，于是落到 {@code "Default"} = {@code getViewVector()} = **载具自己的机头方向**（反编译 {@code registerTransforms} 与 {@code getVectorFromString} 实证）。 也就是说：**炮艇的炮弹沿机头飞**——想打中，只能把机头对准敌人。同一条判据也覆盖 AH-6 / A-10 这类"机炮挂在车体、方向是 {@code Vehicle} 变换"的固定炮。 <h2>【为什么只"登记"、不在本方法里写】</h2> 调用顺序是 {@code RideBindManager.drive()}：先 {@code tickAttack}（本方法在这里被调）， **之后**才 {@code feedNavigation → driveVehicle/driveFlight}——后者每拍都会自己写 {@code setYRot}（直升机那档的直写机头、固定翼那档的鼠标通道）。在这里直接写会被下一句 覆盖掉。所以这里只把"该朝哪"登记下来（带几拍时效），由飞行档在**它自己写完之后的最后** 调 {@link #applyNoseAim} 落地（顺序即优先级：最后写的赢）。 @return true = 已经登记了瞄准请求
     */
    static boolean pointBarrelAt(Entity mount, String gun, Vec3 desired) {
        try {
            if (mount == null || desired == null || desired.lengthSqr() < 1.0E-8) {
                return false;
            }
            Vec3 n = desired.normalize();
            float wantYaw = (float) Math.toDegrees(Math.atan2(-n.x, n.z));
            float wantPitch = (float) Math.toDegrees(-Math.asin(clamp(n.y, -1.0, 1.0)));
            if (NOSE_AIM.size() > 512) {
                NOSE_AIM.clear(); // 兜底：表不会无限涨（与其它几张表同口径）
            }
            NOSE_AIM.put(mount.getUUID(), new double[]{wantYaw, wantPitch,
                    (double) (NOW_TICK + NOSE_AIM_TTL_TICKS)});
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 飞行/驾驶档在**自己写完机头之后**调：若这一拍有活的瞄准请求，就把机头按限速摆过去
     * （并连 {@code serverYaw} 一起写，否则被 {@code handleClientSync} 的 lerp 拽回），
     * 同时把鼠标 X/Y 通道归零——否则引擎那一拍还会按旧通道值再转一点，与我们对冲。
     *
     * <p>时效很短（{@link #NOSE_AIM_TTL_TICKS} 拍）：目标一没，{@code aimBallistic} 不再登记，
     * 请求自动过期，飞行档**立刻回到原来的行为**（跟随/盘旋一个字节都不变）。
     */
    static void applyNoseAim(Entity mount) {
        try {
            if (mount == null) {
                return;
            }
            double[] req = NOSE_AIM.get(mount.getUUID());
            if (req == null) {
                return;
            }
            if ((double) nowTick() > req[2]) {
                NOSE_AIM.remove(mount.getUUID()); // 过期 → 交回飞行档自己控
                return;
            }
            float wantYaw = (float) req[0];
            float wantPitch = (float) req[1];
            float yaw = wrapDegrees(mount.getYRot()
                    + clamp(wrapDegrees(wantYaw - mount.getYRot()), -NOSE_AIM_MAX_DEG, NOSE_AIM_MAX_DEG));
            float pitch = clamp(mount.getXRot()
                    + clamp(wantPitch - mount.getXRot(), -NOSE_AIM_MAX_DEG, NOSE_AIM_MAX_DEG),
                    -NOSE_AIM_PITCH_LIMIT, NOSE_AIM_PITCH_LIMIT);
            mount.setYRot(yaw);
            mount.setXRot(pitch);
            if (mSetServerYaw != null) {
                try {
                    mSetServerYaw.invoke(mount, yaw);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            mSetMouseX(mount, 0.0f); // 清掉飞行档刚写的鼠标通道，免得它这一拍再转一点与我们对冲
            mSetMouseY(mount, 0.0f);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 载具 UUID → [期望 yaw, 期望 pitch, 过期 tick]。见 {@link #pointBarrelAt}。 */
    private static final java.util.Map<UUID, double[]> NOSE_AIM =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 机头瞄准请求的时效（拍）：够盖住"登记→飞行档落地"这一拍，又不足以在脱战后继续抢机头。 */
    private static final int NOSE_AIM_TTL_TICKS = 3;

    /** 当前游戏刻（拿不到就退化成毫秒/50，只用于时效比较，两种口径内部自洽）。 */
    private static long nowTick() {
        return NOW_TICK;
    }

    /**
     * 由调用方（{@code RideBindManager.drive}）每拍刷新的"当前刻"。用它而不是各自读世界时间，
     * 是为了在"客户端/服务端都加载本类"的前提下不依赖任何一侧的 level 状态。
     */
    private static volatile long NOW_TICK = 0L;

    /** 刷新"当前刻"（{@code RideBindManager.drive} 每拍调一次）。 */
    public static void markTick(long tick) {
        NOW_TICK = tick;
    }

    /** 机头瞄准每拍最大转角（度）：8 ≈ 160°/秒，够追上目标又不瞬转。 */
    private static final float NOSE_AIM_MAX_DEG = 8.0f;
    /** 机头瞄准的俯仰限幅（度）：别让"追一个脚下的目标"把飞机压成俯冲。 */
    private static final float NOSE_AIM_PITCH_LIMIT = 45.0f;

    /**
     * 头朝向档每拍最多把车头转多少度（{@link #driveVehicle}）。12 ≈ 240°/秒，
     * 比引擎自己那 10°/秒 快得多（这就是"能转弯"与"顶住不动"的差别），又不至于瞬转画龙。
     */
    private static final double HEAD_STEER_MAX_DEG_PER_TICK = 12.0;

    /* ==================== 早期内部七百二十六·点6：女仆自己把子弹搬进载具弹药容器 ==================== */

    /** 装弹开关（配置 combat.ride.ammoFeed，默认开）。 */
    public static boolean ammoFeedEnabled() {
        try {
            return com.maidsmart.config.MaidSmartConfig.COMBAT_RIDE_AMMO_FEED.get();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return true;
        }
    }

    /**
     * <h2>
     * <h2>根因（反编译实证）</h2>
     * 车的枪弹从 {@code 枪械数据.countBackupAmmo(getAmmoSupplier())} / {@code withdrawAmmo} 取， 而 {@code 载具实体.getAmmoSupplier()} 返回的是**车自己**；车又注册了 {@code Capabilities.ItemHandler.ENTITY} → {@code getInventory()}（{@code VehicleContainerHandler}， 反编译 {@code ModCapabilities$registerCapabilities$9} 实证）——也就是说车的"备用弹药" 只在**车自己的容器**里找。她背包里的子弹在**她**身上，车根本看不见（ {@code 女仆背包工具.countAmmoItem(载具实体)} 走的是车那个 capability）。 所以旧版她身上带再多对得上的子弹，也一枪都打不出来。 <h2>本方法做什么</h2> 找出**这辆车当前武器实际吃的那种子弹类型**（从车里那门枪的 {@code selected弹药消耗口()} 的 {@code getPlayerAmmoType()} 读出来，读不到就用 {@code getAmmo()} 名字反查）， 然后把她背包里**属于这一种**的弹药搬进车的容器（{@code insertItem}）。 对不上的子弹一件都不动。 <p>节流：调用方（{@code RideBindManager}）每 0.5 秒调一次就够——弹药消耗远慢于此。 @return 这一次搬进去的**件数**（0 = 没搬 / 没有对得上的 / 车装满了）
     */
    /**
     * <h2> （七百二十七 复报：「扫描女仆的背包换弹机制似乎没能实现。」） <h2>为什么"备用弹药"必须搬进车容器（七百二十六 已定位）</h2> 车的枪弹从 {@code 枪械数据.countBackupAmmo(getAmmoSupplier())} / {@code withdrawAmmo} 取， 而 {@code 载具实体.getAmmoSupplier()} 返回的是**车自己**；车又注册了 {@code Capabilities.ItemHandler.ENTITY} → {@code getInventory()}（{@code VehicleContainerHandler}， 反编译实证）——车的"备用弹药"只在**车自己的容器**里找。她背包里的子弹在**她**身上， 车根本看不见。所以必须把子弹搬进车的容器。 <h2>为什么七百二十六 一颗都没搬（这一版修的根因，反编译双实证）</h2> 七百二十六 是**按 {@code Ammo} 枚举**去匹配她的子弹的，而 载具外模 的车武器分两条完全不同的路 （{@code AmmoConsumeStrategy} 实证）： <ol> <li><b>物品型</b>（{@code ItemAmmoStrategy}）——配置写 {@code "AmmoType": "superbwarfare:small_shell_he"} 这种**普通物品 id**（AH-6 的机炮/火箭弹都是这一类）。它的 {@code getPlayerAmmoType()} <b>恒为 null</b>，弹就是那个物品本身。旧版读 null → 直接 {@code return 0}，一颗都不搬。</li> <li><b>枚举型</b>（{@code PlayerAmmoStrategy}）——配置写 {@code "@rifle"} 这种。它才有 {@code getPlayerAmmoType()}。而旧版判物品用的是 {@code 弹药供给物品} （只有步枪弹那种"弹药补给物品"才是这个类）——对物品型的武器**永远不匹配**。</li> </ol> 两道都错，所以实机日志里一条「模组坐骑·装弹」都没有。 <h2>正解（本版）</h2> 不问"这是什么类型"，直接问 载具外模 自己：{@code 弹药消耗口.isAmmoItem(stack)} （= {@code MinecraftUtil.isSameItemStack(stack, consumer.stack())}，反编译实证）。 它对物品型（stack 就是那个物品）与枚举型（{@code PlayerAmmoStrategy.init} 也会 {@code setStack(ammoType.getItemStack())}）**两种都成立**，而且顺带把 NBT/组件差异也判掉—— 这是"这门枪吃不吃这一格"的唯一权威判据。把车上**每一门吃背包弹的武器**的 consumer 都收进来， 她背包里**命中任意一门**的子弹就搬进去。 <p>节流：调用方（{@code RideBindManager}）每 0.5 秒调一次就够——弹药消耗远慢于此。 @return 这一次搬进去的**件数**（0 = 没搬 / 没有对得上的 / 车装满了）
     */
    public static int feedVehicleAmmo(Entity mount, EntityMaid maid) {
        try {
            if (!ammoFeedEnabled() || mount == null || maid == null) {
                return 0;
            }
            if (!isVehicle(mount) || mGetInventory == null || mGetGunDataMap == null) {
                return 0;
            }
            java.util.List<Object> consumers = wantedConsumers(mount);
            if (consumers.isEmpty()) {
                return 0; // 这车没有任何"吃背包弹"的武器 → 无事可做
            }
            Object container = mGetInventory.invoke(mount);
            if (!(container instanceof net.neoforged.neoforge.items.IItemHandler inv)) {
                return 0;
            }
            // 【R1081】先把精妙背包/旅行者背包里对得上的弹（含创造弹药盒）请 女仆框架 搬进她自己的
            // 背包——getAvailableBackpackInv 只覆盖她自己那格，额外容器要走 MaidExtraContainer。
            com.maidsmart.tool.MaidExtraContainer.pull(maid,
                    s -> stackIsWantedAmmo(s, consumers), -1);
            // 从她身上取对得上的子弹：主手 → 副手 → 背包。抽出来立刻塞进车容器；塞不下的原样还回。
            int moved = 0;
            moved += moveFrom(maid.getHandsInvWrapper(), consumers, inv);
            moved += moveFrom(availableInv(maid), consumers, inv);
            if (moved > 0) {
                logVehicleAmmo(mount, moved);
            }
            // 【早期内部七百七十六·点1】创造模式弹药盒留痕：它一进车容器，载具外模 自己就把这辆车当
            // "有无限弹"（见 stackIsWantedAmmo 的说明），不需要我们再搬任何实弹。
            if (containerHasCreativeAmmoBox(inv)) {
                logCreativeAmmo(mount);
            }
            return moved;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 0;
        }
    }

    /**
     * 收起这辆车上**每一门武器的弹药判据**（{@code 弹药消耗口} 实例）。
     * <p>【早期内部七百四十一·点3】过滤条件从"只看 {@code useBackpackAmmo()} 的枪"放宽到**所有枪**。
     * <h2>为什么（）</h2>
     * 反编译 {@code 枪械数据.countBackupAmmo(Entity)} / {@code reloadAmmo(Entity,boolean)} 实证：
     * **两类枪的弹都来自"车的容器"**——
     * <ul> <li><b>背包弹型</b>（{@code 弹匣 <= 0}，{@code useBackpackAmmo() == true}）： 每发都直接 {@code countBackupAmmo} 从容器数（AC-130H 的 M61、Mi-28 的 Cannon）；</li> <li><b>弹匣型</b>（{@code 弹匣 > 0}）：打完由 {@code reloadAmmo} 从 {@code countBackupAmmo}（**同一个容器**）扣物品填进 {@code ammo}—— AC-130H 的 Bofors（弹匣 12）、M102（弹匣 1）都是这一类。</li> </ul> 那两门炮**永远装不进弹**。现在两类都收：只要 {@code selected弹药消耗口().stack()} 是 一件**真实的物品**（能量/空判据自然是空 stack，会被挡掉）就收进来。
     */
    private static java.util.List<Object> wantedConsumers(Entity mount) {
        java.util.List<Object> out = new java.util.ArrayList<>(4);
        try {
            Object mapObj = mGetGunDataMap.invoke(mount);
            if (!(mapObj instanceof java.util.Map<?, ?> map) || map.isEmpty()) {
                return out;
            }
            for (java.util.Map.Entry<?, ?> entry : map.entrySet()) {
                Object gd = entry.getValue();
                if (gd == null || mGunSelectedAmmo == null) {
                    continue;
                }
                String gunKey = entry.getKey() == null ? null : String.valueOf(entry.getKey());
                java.util.List<Object> cached = gunKey == null ? null : WANTED_AMMO_CACHE.get(gunKey);
                if (cached != null) {
                    for (Object c : cached) {
                        if (c != null && !out.contains(c)) {
                            out.add(c);
                        }
                    }
                    continue;
                }
                java.util.List<Object> expanded = new java.util.ArrayList<>(4);
                Object consumer = mGunSelectedAmmo.invoke(gd);
                if (consumer != null && mConsumerIsAmmoItem != null
                        && !ammoIdMissing(consumer)) {
                    // 没实体弹的判据（EMPTY/INVALID/ENERGY）直接跳过——它们的 stack() 是空的，
                    // 搬进去也没意义。（isAmmoItem 对空 stack 的语义各家实现不一，这里显式挡一道。）
                    Object st = consumerStack(consumer);
                    if (st instanceof net.minecraft.world.item.ItemStack iss
                            && !iss.isEmpty() && !expanded.contains(consumer)) {
                        expanded.add(consumer);
                    }
                }
                // 【早期内部七百七十五·点1】把这一门炮的**全部弹种**也收进来（不只是当前选中的那个）。
                // 旧版只收 selected弹药消耗口：M1A2 主炮选着 AP、她带着 HE 时，那摞 HE 永远
                // 搬不进车（实机日志：主炮打两发就再无 Cannon——车里原有的打光了，她的 HE 进不来）。
                if (mGunGetProp != null && fGunPropAmmoConsumer != null) {
                    Object list = mGunGetProp.invoke(gd, fGunPropAmmoConsumer.get(null));
                    int n = sizeOf(list);
                    for (int i = 0; i < n; i++) {
                        Object c = listGet(list, i);
                        if (c == null || expanded.contains(c) || ammoIdMissing(c)) {
                            continue;
                        }
                        Object st2 = consumerStack(c);
                        if (st2 instanceof net.minecraft.world.item.ItemStack is2
                                && !is2.isEmpty() && !expanded.contains(c)) {
                            expanded.add(c);
                        }
                    }
                }
                for (Object c : expanded) {
                    if (!out.contains(c)) {
                        out.add(c);
                    }
                }
                if (gunKey != null) {
                    if (WANTED_AMMO_CACHE.size() >= WANTED_AMMO_CACHE_MAX) {
                        WANTED_AMMO_CACHE.clear();
                    }
                    WANTED_AMMO_CACHE.put(gunKey, expanded);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return out;
    }

    /** 取某个 {@code 弹药消耗口} 的代表物品（{@code stack()}）；拿不到 → null。 */
    private static Object consumerStack(Object consumer) {
        try {
            if (mConsumerStack == null) {
                return null;
            }
            return mConsumerStack.invoke(consumer);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /**
     * R1875：弹药消耗口声明的物品 id 是否在本版本已不存在。
     *
     * <p>SBW 的 {@code ItemAmmoStrategy.init} 会对每个 {@code AmmoType} 做注册表解析，
     * 物品被删除/改名时打 {@code invalid item: <id>} 并把 consumer 标成 INVALID。
     * 本模组补弹每 0.5 秒展开全部弹种，会反复触发解析，于是变成刷屏。
     * 在 {@link #consumerStack}（会调 {@code init()}）之前先用原始 {@code getAmmo()}
     * 查一次注册表，缺失的直接跳过，既不触发日志，也不把无效 consumer 带进补弹链。
     *
     * <p>只认带命名空间的物品型写法；{@code @rifle} / {@code FE} 等枚举/能量写法不拦。
     * 反射不可用时返回 false，退回原行为，绝不误杀有效弹药。
     */
    private static boolean ammoIdMissing(Object consumer) {
        if (consumer == null || mAmmoConsumerGetAmmo == null) {
            return false;
        }
        try {
            Object raw = mAmmoConsumerGetAmmo.invoke(consumer);
            if (!(raw instanceof String text)) {
                return false;
            }
            String s = text.trim();
            // SBW 支持前导数量（如 "2 superbwarfare:small_shell"），与原 init 的 extractCount 同口径。
            int i = 0;
            while (i < s.length()
                    && (Character.isDigit(s.charAt(i)) || Character.isWhitespace(s.charAt(i)))) {
                i++;
            }
            String rest = s.substring(i);
            int brace = rest.indexOf('{');
            String id = (brace >= 0 ? rest.substring(0, brace) : rest).trim();
            if (id.isEmpty() || id.startsWith("@") || id.indexOf(':') < 0) {
                return false;
            }
            net.minecraft.resources.ResourceLocation rl =
                    net.minecraft.resources.ResourceLocation.tryParse(id);
            return rl != null
                    && !net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(rl);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 她自己那格背包（额外容器已在 {@link #feedVehicleAmmo} 里先拉取）；拿不到 → null。 */
    private static net.neoforged.neoforge.items.IItemHandler availableInv(EntityMaid maid) {
        try {
            return maid.getAvailableBackpackInv();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /**
     * 从一个物品栏里把"这车上任意一门武器吃得下的子弹"搬进车容器。命中一件就抽 1 件、立刻塞；
     * 塞不下（返回的剩余非空）就把它原样还回同一个格子。
     *
     * <p>为什么抽 1 件而不是整摞：{@code ItemHandlerHelper.insertItem} 会自己按上限合并，
     * 抽 1 件最省事、也最难出错（一次调用只动一格）。循环上限 = 该栏格数，绝不死锁。
     */
    private static int moveFrom(net.neoforged.neoforge.items.IItemHandler from,
                                java.util.List<Object> consumers,
                                net.neoforged.neoforge.items.IItemHandler into) {
        if (from == null || into == null || consumers.isEmpty()) {
            return 0;
        }
        int moved = 0;
        try {
            int slots = from.getSlots();
            for (int i = 0; i < slots; i++) {
                net.minecraft.world.item.ItemStack stack = from.getStackInSlot(i);
                if (!stackIsWantedAmmo(stack, consumers)) {
                    continue;
                }
                net.minecraft.world.item.ItemStack one = from.extractItem(i, 1, false);
                if (one.isEmpty()) {
                    continue;
                }
                // ItemHandlerHelper.insertItem 会自己找空位/合并；返回的剩余非空 = 塞不下
                net.minecraft.world.item.ItemStack rest =
                        net.neoforged.neoforge.items.ItemHandlerHelper.insertItem(into, one, false);
                if (!rest.isEmpty()) {
                    from.insertItem(i, rest, false); // 车装满了 → 原样退回，别吞她的东西
                    break;
                }
                moved++;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return moved;
    }

    /**
     * 这一格物品是不是"这车上某门武器吃得下的弹"——判据走 载具外模 自己的
     * {@code 弹药消耗口.isAmmoItem(stack)}（对物品型与枚举型**两种都成立**，见
     * {@link #feedVehicleAmmo} 的说明）。
     * <p>【早期内部七百七十四·点1】在旧判据之上补**盒装弹**与**弹药盒**（
     * <ul>
     *   <li><b>盒装弹</b>（{@code RifleAmmoBoxItem} 等，继承 {@code 弹药供给物品}、自带型号）： 问 {@code getType()} 是不是某个 consumer 的 {@code getPlayerAmmoType()}；</li> <li><b>通用弹药盒</b>（{@code AmmoBoxItem}，弹药存在物品自身数据里）：问 {@code Ammo.get(stack) > 0} 且型号对得上。</li> </ul> 两类搬进车容器后都由 载具外模 自己的 {@code 女仆背包工具.countAmmoItem/consumeAmmoItem} 计数与消耗（反编译实证），所以"搬进去"这一步就够了，不需要我们替它拆盒。 <p>【早期内部七百七十六·点1】再加一类：**创造模式弹药盒**（ {@code 女仆背包工具.hasCreativeAmmoBox}：{@code hasItem(车, 创造弹药盒)} 为真时， {@code 枪械数据.countBackupAmmo} 直接返回 {@code Integer.MAX_VALUE}、 {@code consumeBackupAmmo} 直接不扣）。所以"正解"与实弹完全一样：**把它搬进车容器** ——搬进去那一刻起，这辆车所有武器就是无限弹。
     */
    private static boolean stackIsWantedAmmo(net.minecraft.world.item.ItemStack stack,
                                             java.util.List<Object> consumers) {
        try {
            if (stack == null || stack.isEmpty() || consumers.isEmpty()) {
                return false;
            }
            // ⓪ 创造模式弹药盒（不受型号限制，见方法注释）
            if (isCreativeAmmoBox(stack)) {
                return true;
            }
            // ① 散装弹 / 枚举型武器的代表弹（旧判据，原样保留）
            if (mConsumerIsAmmoItem != null) {
                for (Object consumer : consumers) {
                    Object ok = mConsumerIsAmmoItem.invoke(consumer, stack);
                    if (Boolean.TRUE.equals(ok)) {
                        return true;
                    }
                }
            }
            // ② 盒装弹 / ③ 弹药盒：按"型号 + 里面有没有弹"判（见方法注释）
            net.minecraft.world.item.Item item = stack.getItem();
            boolean boxed = cAmmoSupplier != null && cAmmoSupplier.isInstance(item);
            boolean box = cAmmoBoxItem != null && cAmmoBoxItem.isInstance(item);
            if (!boxed && !box) {
                return false;
            }
            for (Object consumer : consumers) {
                Object want = playerAmmoTypeOf(consumer);
                if (want == null) {
                    continue; // 物品型武器（炮弹类）：没有 Ammo 型号，盒装弹对它无意义
                }
                if (boxed && mSupplierGetType != null) {
                    Object type = mSupplierGetType.invoke(item);
                    if (want.equals(type)) {
                        return true;
                    }
                }
                if (box && mAmmoGetStack != null) {
                    Object n = mAmmoGetStack.invoke(want, stack);
                    if (n instanceof Number num && num.intValue() > 0) {
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /** {@code 弹药消耗口.getPlayerAmmoType()}（枚举型武器才有；物品型恒 null）→ Ammo 或 null。 */
    private static Object playerAmmoTypeOf(Object consumer) {
        try {
            return mConsumerPlayerAmmoType == null ? null : mConsumerPlayerAmmoType.invoke(consumer);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /**
     * 【早期内部七百七十六·点1】是不是载具外模的「创造模式弹药盒」。
     *
     * <p>判据用**物品类名**而不是 id/注册表：{@code CreativeAmmoBoxItem} 是 载具外模 自己的类名，
     * 两个版本（1.21.1 / 1.20.1）的 载具外模 0.8.9.1 都是这个名字，跨加载器也稳
     * （id 反而可能被整合包改命名空间）。
     */
    private static boolean isCreativeAmmoBox(net.minecraft.world.item.ItemStack stack) {
        try {
            return stack != null && !stack.isEmpty()
                    && stack.getItem().getClass().getName().contains("CreativeAmmoBoxItem");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * <h2>
     * 「我给女仆的是创造模式弹药盒。但是他还是不会使用主炮。」
     * <h2>为什么 776 那版"把盒子搬进车容器"还不够（反编译实证）</h2>
     * 载具外模 的 {@code 枪械数据} 里有**两套弹量账**，创造盒只挂在其中一套上：
     * <ul>
     *   <li>{@code countBackupAmmo(entity)}：认创造盒（{@code 女仆背包工具.hasCreativeAmmoBox → hasItem(车, 创造盒)} ⇒ {@code Integer.MAX_VALUE}），{@code consumeBackupAmmo} 直接 return 不扣——但**只有 {@code countBackupAmmo} 这一族**认它；</li> <li>{@code hasEnoughAmmoToShoot(entity)}（= {@code 枪械物品.canShoot} 的最后一关）： 对有弹匣的武器（{@code useBackpackAmmo()=弹匣<=0} 为假）**只看 {@code ammo.get()}** ——弹匣里现在有几发。创造盒一枪都不会替它把弹匣填上。</li> </ul> 也就是说：盒在车里 ⇒ **装填（reloadAmmo）时能拿到无限后备弹**（它走的是 {@code countBackupAmmo}），而**装填这件事得有人做**。实机日志（777 那一局）正是这个形状： 创造盒搬进 TRACK 车容器后 {@code Passenger机枪}（无弹匣型，直接走 countBackupAmmo） 一直能响，而 {@code Cannon} / {@code 机枪}（有弹匣型）永远「弹匣空、全部弹种都换不出 余弹」——装填判据 {@code ammoAvailable} 只数实弹、看不见盒子。 <h2>本方法</h2> 判据直接用**引擎自己的** {@code 女仆背包工具.hasCreativeAmmoBox(车)}（反编译 {@code 女仆背包工具:296}，它内部走 {@code hasCreativeAmmoBoxForVehicle}，会读乘客手持 + 车容器）；反射拿不到就退回扫车容器（{@link #containerHasCreativeAmmoBox}）。为真时： {@link #ensureGunLoaded} 直接补满弹匣、{@link #ammoAvailable} 恒真——两者都走引擎的原账， 没有我们自己造的"虚拟弹药"。
     */
    private static boolean vehicleHasInfiniteAmmo(Entity mount) {
        try {
            if (mount == null) {
                return false;
            }
            if (mHasCreativeAmmoBoxEntity != null) {
                Object ok = mHasCreativeAmmoBoxEntity.invoke(null, mount);
                if (Boolean.TRUE.equals(ok)) {
                    return true;
                }
                return false; // 引擎的判据就是权威（含"乘客手持盒 + 车型开关"那一支）
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        try {
            if (mGetInventory != null) {
                Object inv = mGetInventory.invoke(mount);
                if (inv instanceof net.neoforged.neoforge.items.IItemHandler handler) {
                    return containerHasCreativeAmmoBox(handler);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /** 车容器里有没有创造模式弹药盒（有 = 载具外模 按"无限弹"算，见 {@link #stackIsWantedAmmo}）。 */
    private static boolean containerHasCreativeAmmoBox(net.neoforged.neoforge.items.IItemHandler inv) {
        try {
            if (inv == null) {
                return false;
            }
            for (int i = 0; i < inv.getSlots(); i++) {
                if (isCreativeAmmoBox(inv.getStackInSlot(i))) {
                    return true;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /**
     * 【R1154】只看**车自己的容器**里有没有创造盒（不含乘客背包）。
     *
     * <p>引擎的 {@code hasCreativeAmmoBox(车)} 会把乘客（玩家的整个背包算一个 item handler）
     * 的盒子也算成这辆车的无限弹；玩家在创造模式随手带一个，女仆就会对着一门空炮开火。
     * 只有玩家**明确放进车容器**的盒子才该是"这辆车无限弹"（见 {@link #gunHasLiveAmmo}）。
     */
    private static boolean vehicleContainerHasCreativeAmmoBox(Entity mount) {
        try {
            if (mount == null || mGetInventory == null) {
                return false;
            }
            Object inv = mGetInventory.invoke(mount);
            return inv instanceof net.neoforged.neoforge.items.IItemHandler handler
                    && containerHasCreativeAmmoBox(handler);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 创造弹药盒进车留痕（节流 5 秒/车）：日志搜「创造弹药盒」。 */
    private static void logCreativeAmmo(Entity mount) {
        try {
            long now = System.currentTimeMillis();
            Long last = ACRE_AT.get(mount.getUUID());
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            ACRE_AT.put(mount.getUUID(), now);
            if (ACRE_AT.size() > 256) {
                ACRE_AT.clear();
            }
            com.maidsmart.tool.PromaidLog.log("创造弹药盒", describeKind(mount)
                    + " 车容器里有创造模式弹药盒 → 全车武器按\u201c无限弹\u201d算"
                    + "（SWB 自己的判据 InventoryTool.hasCreativeAmmoBox：不消耗、也不用再搬实弹）");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 创造弹药盒日志的独立频限表（与其它几条日志互不顶掉）。 */
    private static final java.util.Map<UUID, Long> ACRE_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * <p>它专门回答这一局里最费解的那个现象：盒在车里、炮却一直不响——如果下次日志里
     * **看不到**这一行、却看到「模组坐骑·缺弹」，就说明后门那一段反射没拿到口子，
     * 而不是"引擎没认盒子"。
     */
    /**
     * <p>它回答"后门到底有没有把炮按响"：看到它 + 主炮有火光/音效 = 修好； 若只看到「无限弹受阻」，那一行会把每道闸的值都带出来（见 {@link #shootGateText}）。
     */
    private static void logInfiniteReload(Entity mount) {
        try {
            long now = System.currentTimeMillis();
            Long last = AINF_AT.get(mount.getUUID());
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            AINF_AT.put(mount.getUUID(), now);
            if (AINF_AT.size() > 256) {
                AINF_AT.clear();
            }
            com.maidsmart.tool.PromaidLog.log("无限弹开炮", describeKind(mount)
                    + " 检测到创造模式弹药盒 → 强制允许开炮"
                    + "（弹匣/后备弹写足 + 清装填·拉栓·蓄力 + 过热度归零，不走任何缺弹审查）");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 「无限弹开炮」日志的独立频限表。 */
    private static final java.util.Map<UUID, Long> AINF_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 【早期内部七百七十八·点1】后门按不动时的留痕（节流 5 秒/车+炮）：日志搜「无限弹受阻」。
     *
     * <p>它只在"我们已经把弹量和状态位都按平了、{@code canShoot} 仍然是 false"时出现，
     * 并把 {@link #shootGateText} 的逐闸读数贴在后面——下次日志里一眼就能看出还剩哪一道闸。
     */
    private static void logInfiniteBlocked(Entity mount, String gun, Object gd, Entity supplier) {
        try {
            long now = System.currentTimeMillis();
            String key = mount.getUUID() + "|" + gun;
            Long last = ABLK_AT.get(key);
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            ABLK_AT.put(key, now);
            if (ABLK_AT.size() > 256) {
                ABLK_AT.clear();
            }
            com.maidsmart.tool.PromaidLog.log("无限弹受阻", describeKind(mount)
                    + " 炮「" + gun + "」已按平弹量/状态位，canShoot 仍为假：" + shootGateText(mount, gd, supplier));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 「无限弹受阻」日志的独立频限表（车+炮）。 */
    private static final java.util.Map<String, Long> ABLK_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 装弹留痕（节流 5 秒/车）：日志搜「模组坐骑·装弹」。 */
    private static void logVehicleAmmo(Entity mount, int moved) {
        try {
            long now = System.currentTimeMillis();
            Long last = AFEED_AT.get(mount.getUUID());
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            AFEED_AT.put(mount.getUUID(), now);
            if (AFEED_AT.size() > 512) {
                AFEED_AT.clear();
            }
            com.maidsmart.tool.PromaidLog.log("模组坐骑·装弹", describeKind(mount)
                    + " 女仆把对得上的子弹搬进载具弹药容器：+" + moved + " 发");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 装弹日志的独立频限表（与其它几条日志互不顶掉）。 */
    private static final java.util.Map<java.util.UUID, Long> AFEED_AT = new java.util.concurrent.ConcurrentHashMap<>();

    /* ==================== R1129：载具接敌闸 ==================== */

    /**
     * 【R1129】她此刻该不该让载具去索敌/接敌：① 任务必须是攻击类（{@code 攻击任务接口}，含扫帚/空袭）；
     * ② 她自己打得了（各模式自己的武器+弹药门禁）**或**车里有能打响的炮。两条都成立才放行；
     * 否则索敌器清锁、brain 清目标，载具只走跟随/巡逻——"没有攻击能力却追着怪跑"到此为止。
     * 没骑载具外模载具（扫帚/鞘翅/步行）时一律返回 true，本闸一个字都不碰。
     */
    public static boolean riderEngageAllowed(EntityMaid maid) {
        try {
            if (maid == null) {
                return false;
            }
            Entity mount = maid.getVehicle();
            if (mount == null || kindOf(mount) != Kind.VEHICLE) {
                return true;
            }
            if (!(maid.getTask() instanceof com.github.tartaricacid.touhoulittlemaid.api.task.IAttackTask)) {
                return false;
            }
            return maidCanAttackHere(maid) || mountCanFight(mount, maid);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 她自己这个模式能不能打（与各模式自己的门禁同源：扫帚/空袭/枪械/近战各自回答）。 */
    private static boolean maidCanAttackHere(EntityMaid maid) {
        try {
            if (MaidBroomKit.isBroomTask(maid)) {
                return MaidBroomKit.isModeActive(maid);
            }
            if (MaidFlightKit.isFlightTask(maid)) {
                return MaidFlightKit.isModeActive(maid);
            }
            if ("touhou_little_maid:gun_attack".equals(String.valueOf(maid.getTask().getUid()))) {
                return GunCompat.hasGunAndAmmo(maid);
            }
            return AutoCombatPools.hasWeaponForTask(maid, maid.getTask());
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /** 车里此刻有没有能打响的炮：任一炮位当前模式有弹 / 车容器里有对得上的备用弹 / 无限弹盒。 */
    public static boolean mountCanFight(Entity mount, EntityMaid maid) {
        try {
            if (mount == null || kindOf(mount) != Kind.VEHICLE) {
                return false;
            }
            if (vehicleHasInfiniteAmmo(mount)) {
                return true;
            }
            for (String gun : gunsFor(mount, maid)) {
                if (ammoAvailable(gunDataOf(mount, gun), mount)) {
                    return true;
                }
            }
            if (mGetInventory != null) {
                Object inv = mGetInventory.invoke(mount);
                if (inv instanceof net.neoforged.neoforge.items.IItemHandler handler) {
                    for (int i = 0; i < handler.getSlots(); i++) {
                        if (GunCompat.isAmmo(handler.getStackInSlot(i))) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /* ==================== 攻击：让载具/龙去打她的目标 ==================== */

    /**
     * 每 tick（与驱动同频）问一次："她要打谁，让坐骑去打。"
     * <ul>
     *   <li><b>载具外模载具</b>：反编译实证，{@code 载具实体.baseTick} 里已经内置了
     *       "**Mob 乘客** + {@code canShoot(它)} + 它自己有 {@code getTarget()} → 自动瞄准并
     *       {@code vehicleShoot}"那条链路（每 tick 对齐炮口、按 RPM 开火）。所以女仆只要
     *       **坐进武器位、自己的 brain 里有目标**，载具就会替她打——本类只需把她的目标 传给它（{@code setTarget} 是 Mob 的公开方法，走 Entity 类型即可，无需反射）。</li> <li><b>龙类外模的龙</b>：<b>【早期内部七百二十三】不再由本类触发吐息</b>。降级方案里女仆 不是乘客（只是挂在鞍位上），龙有自己的 AI 目标与 {@code riderShootFire} 的 "控制者"语义——她不再是控制者，硬喷只会在她旁边凭空吐火。交还原版。</li> </ul>
     */
    public static void tickAttack(Entity mount, EntityMaid maid) {
        try {
            if (!modMountFireEnabled() || maid == null) {
                return;
            }
            // 【R1174】「飞过去」期间不允许攻击（玩家口径：飞过去是第一要务，整条索敌链让位）。
            // 这里连着目标一起清：载具外模的"Mob 乘客有目标就自动开火"读的是 getTarget/炮塔 AI 目标。
            if (com.maidsmart.patrol.MaidTravelTarget.active(maid)) {
                try {
                    com.maidsmart.angel.AngelRules.setTargetAuthorized(maid, null);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
                if (kindOf(mount) == Kind.VEHICLE) {
                    applyVehicleAiTargets(mount, null);
                }
                return;
            }
            // 【R1129】没有攻击能力（任务不是攻击类 / 她打不了且车里没弹）→ 这一拍不锁敌、
            // 不开火，并把她与炮塔的目标清空（引擎"Mob 乘客自动开火"读的就是这两处）。
            if (!riderEngageAllowed(maid)) {
                try {
                    com.maidsmart.angel.AngelRules.setTargetAuthorized(maid, null);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
                if (kindOf(mount) == Kind.VEHICLE) {
                    applyVehicleAiTargets(mount, null);
                    suppressEngineAutoFire(mount, maid);
                }
                return;
            }
            Kind k = kindOf(mount);
            // 【早期内部七百二十七·点5】"什么时候她才会让载具开火"——玩家的口径是
            //
            // 所以这里把判据收敛成**一条**：她此刻有没有活的攻击目标（= 她在攻击状态）。
            // 有 → 把目标同时写到①她自己的 getTarget（载具外模 内置的"Mob 乘客自动开火"读的就是它，
            // 见反编译 载具实体:4014）与②车上的炮塔/武器位 AI 目标 UUID（坦克那种走它）；
            // **没有 → 两处都显式清空**（旧版只在有目标时才写，于是她脱战后车还在对着
            // 上一个目标开火——"到底什么时候才会让载具攻击"就不确定了）。
            LivingEntity target = targetOf(maid);
            // 【早期内部一千零五十八】固定翼的**开火目标必须与飞行目标同一只**：
            //   RideBindManager 用 FlightTargeting.resolve 决定往哪飞（锁定/维持/视线/包络），
            //   而 tickAttack 过去直接读 brain。女仆框架 的 StartAttacking 会在同一拍里把
            //   ATTACK_TARGET 改成另一只远处的敌人，于是实机日志出现"飞机绕着近处目标转、
            //   炮弹却追着 400+ 格外的 boss 飞"。这里改成同一次 resolve，两边不再分叉。
            boolean aircraft = isAircraft(mount);
            // 【R1081】地面载具也走同一次索敌：RideBindManager 的绕圈目标是 FlightTargeting
            // 给的，而 女仆框架 会在同一拍擦掉 brain 里的 ATTACK_TARGET——旧版 tickAttack 只读
            // brain，于是出现"绕圈档有目标、炮塔目标=无"（实机日志 12:49:41）。
            // 固定翼仍以索敌器为唯一权威（没目标就是没目标）；地面载具取不到时保留 brain 兜底。
            if (k == Kind.VEHICLE && MaidAirCombat.enabled()) {
                LivingEntity resolved = FlightTargeting.resolve(maid);
                if (resolved != null || aircraft) {
                    target = resolved;
                }
            }
            // 【早期内部七百五十七】开火闸：只打"活敌人"（见 {@link LiveThreat}）——女仆框架 的 canAttack
            // 对中立生物是**永久记仇**（原版"最近打过谁"的字段一旦写上就不清空），于是主人很久
            // 以前打过一下的马永远合法。玩家实测：车上的女仆对着场上的马开炮
            // （日志 `模组坐骑·炮位 炮塔目标=horse` / `模组坐骑·开火 → horse`）。
            if (target != null && !LiveThreat.live(maid, target)) {
                target = null;
            }
            // 【早期内部一千零五十八】固定翼开火距离/视线闸：没进 224 格、或中间隔着地形，
            // 这一拍只飞不打。旧版没有距离闸，400+ 格外每 5 秒照打，炮弹飞 20+ 拍后
            // 因下坠/地形全部落在目标前方（玩家看到的"子弹一直打在地上"）。
            if (k == Kind.VEHICLE && aircraft && MaidAirCombat.enabled() && target != null) {
                if (!MaidAirCombat.fixedWingInFireRange(mount, target)
                        || !SelfPreservationBehavior.hasSight(maid, target)) {
                    target = null;
                }
            }
            if (k == Kind.VEHICLE) {
                // 【多武器射速】先掐掉 载具外模 自带的 Mob 乘客自动开火：它只按选中炮的 RPM 扣扳机、
                // 不看弹匣/装填循环，会和我们的逐炮开火叠加（坦克主炮被打成同轴机枪的射速）。
                // 选中武器写成 -1 → get枪械数据(maid) 为 null → 引擎那条链跳过。
                suppressEngineAutoFire(mount, maid);
                // 【早期内部七百四十一·点2b/点3】这一拍由谁开火——**判据只有一条**：
                // 该用的那门炮（gunNameFor）是不是**就在她坐的那一座**上。
                //   · 是（prism_tank 座 0 的激光、M1A2 座 0 的 120mm、AH-6 座 0 的机炮）→
                //     载具外模 内置那条"Mob 乘客自动开火"打的正是这门炮，**它与我们瞄的是同一门**，
                //     一个字都不用改（就是这一档），
                //     所以我们**不抢**、也不重复开火。
                //   · 不是（Mi-28 的炮塔在座 1、她在座 0；AC-130H 三门炮在座 1/2/3、座 0 没武器）
                //     → 引擎要么打**别的一门**（Mi-28：瞄机炮打火箭弹）、要么**压根打不出** （AC-130H：座 0 没 gun → 引擎那条循环直接跳过）。这一档由我们接管： 先把她的 `getTarget` **清掉**（那是引擎自动开火的唯一开关，不清就是两门炮 各打各的），再按炮名统一"瞄 + 打"。 内置的"Mob 乘客自动开火"；不是 → 我们接管。实机日志证明这一劈是错的： **741 那份 jar（2026-09-30 17:2x 那一局）里「模组坐骑·开火」一行都没有**， 而同一辆车在 740 那份 jar 下（同一天 06:18~13:08）每 5 秒都在打。 根因在引擎那条链自己的一道闸：反编译 {@code 载具实体.baseTick:3765-3775}， 它要求 {@code angleTo(炮管当前朝向, 炮口→目标) < 4.0} 才开火；而**机炮挂车体、 没有炮塔**的车（AH-6 的 Cannon、飞艇的 Bomb、AC-130H 的三门炮）炮管方向是 写死的车体坐标（{@code Directions} 不是 {@code "Barrel"} 而是具体向量/字符串）， 它**不能独立转**——除非机头恰好正对敌人，那道 4° 闸永远不过。 也就是说"炮正好在她座上"这一档其实**一枪不发**（ 现在恢复并固化 740 的口径：**不分档**。一律把她的 {@code getTarget} 清掉 （原意是掐掉引擎自动开火的开关；【早期内部七百七十四·更正】这招对 女仆框架 其实无效， 见下面 setTarget 那几行——引擎那条链一直开着，这里只是"能清就清"）， 瞄准与开火都走我们这条路——每一门炮我们都能给出发射解：有塔的转塔、没塔的转机头 （见 {@link #aimBallistic} → {@link #pointBarrelAt}）。
                String gun = gunNameFor(mount, maid);
                // 【早期内部七百七十四·更正】这行 setTarget(null) 对 女仆框架 **不起作用**：javap 实证
                // {@code 女仆基类.getTarget()} 被覆写成"读 brain 的 ATTACK_TARGET 记忆"，
                // 不读实体自身那个 target 字段——所以引擎那条"Mob 乘客自动开火"其实一直开着
                // （它按 RPM 打她那一座**当前选中**的炮，且要求炮口与目标夹角 < 4°）。
                // 保留这行只为兼容"别的实现读实体 target"的场合，清不掉引擎那条链；
                // 多炮齐射（本类）与它是并行关系，主炮偶尔会两侧各打一发（RPM 节流后不失控）。
                try {
                    com.maidsmart.angel.AngelRules.setTargetAuthorized(maid, null);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
                // 【R1083】FH-77BW 主炮位上坐着玩家：炮塔/机头瞄准归玩家，AI 不写任何角度，
                // 否则 `pointBarrelAt` 每拍把炮管掰回 AI 目标，玩家自己瞄哪都打不准。
                boolean playerMainGun = isFh77bw(mount) && seatHasPlayer(mount, 1);
                // 【早期内部七百二十四】再把目标写进炮塔/武器位的 **AI 目标 UUID**——车自己那套
                // **瞄准**读的是它（它只瞄、不开火，与我们算的是同一个解，互补不冲突）。
                if (!playerMainGun) {
                    applyVehicleAiTargets(mount, target);
                }
                logVehicleFire(mount, target);
                // 【早期内部七百三十一 → 七百四十 → 七百四十一 → 七百四十二】开火链路
                // 731 那条后门是"自己算方位角写死炮塔 + 不看角度直接开火"——反编译实证它有两处
                // 根本错误：① 炮塔角是**相对车身**的，我们写的却是世界绝对方位；② 完全没解
                // 重力下坠与提前量（炮弹是纯抛物线，无制导，`targetPos` 参数对它毫无作用）。
                // 740 换成**引擎自己的弹道解算器**。本版沿用"瞄与打统一到同一个炮名"，
                // 并保证"一定能打出去"：① **对不准也打**——机头/炮塔迟迟掰不到 3° 以内（炮艇、AH-6 那类）时，连续 {@link #AIM_FORCE_TICKS} 拍没对准就直接开火；② 打出去的每一发都由 {@code MaidShellHoming} 记下目标并逐拍纠向。
                // 【早期内部一千零五十四】前射固定翼只在 ATTACK 通场开火；侧射炮艇在盘旋里持续开火，不受此闸。
                // 只闸主驾（座位 0）：玩家开飞机、女仆坐后座机枪时，她的自卫火力照旧。
                boolean piloting = mount.getFirstPassenger() == maid;
                boolean holdFire = piloting && isAircraft(mount) && !isGunship(mount)
                        && com.maidsmart.combat.MaidAirCombat.enabled()
                        && !com.maidsmart.combat.MaidAirCombat.fixedWingFireAllowed(maid);
                if (target != null && gun != null && !holdFire) {
                    // 【早期内部七百七十四·点2】"多种炮管都满足就一起开火"：把全车每一门炮都列出来，
                    // 一门一条扳机（玩家占着的座整座跳过）。取不到（反射缺）就退回只有主炮那一门。
                    java.util.List<String> guns = gunsFor(mount, maid);
                    if (guns.isEmpty()) {
                        guns = java.util.Collections.singletonList(gun);
                    }
                    // 瞄准（观感 + 引擎原路的对准闸）只对**主炮**做一次：直瞄那一档每一门炮
                    // 都有自己的解算方向（directFireAt 内部按炮名算），不需要等炮塔转到位。
                    boolean aimed = playerMainGun || aimBallistic(mount, maid, target);
                    // aimBallistic 内部的 ensureUsableAmmoMode 可能为了找有弹的炮而切回有效索引；
                    // 这里再压一次，保证这一拍剩余时间引擎不会自己开火。
                    suppressEngineAutoFire(mount, maid);
                    Vec3 want = lastDesired(mount);
                    if (!playerMainGun) {
                        logAim(mount, gun, aimed, aimErrorDeg(mount, gun, want));
                    }
                    if (aimed) {
                        aimStalledTicks(mount, true);
                    }
                    // 【早期内部七百四十二·点2】"对不准也必须打"的保底：只服务**引擎原路**
                    //（投弹 / 直瞄反射不可用）。有可转炮架的车继续等它对正。
                    boolean force = !aimed && !hasSlewableMount(mount)
                            && aimStalledTicks(mount, false) >= AIM_FORCE_TICKS;
                    StringBuilder fired = new StringBuilder();
                    boolean engineShot = false;
                    for (String g : guns) {
                        boolean bomb = isBombGun(g);
                        // 【早期内部七百四十七】投弹安全高度闸：没爬到位就**只按住炸弹这一门**，
                        // 车上别的炮（机炮/机枪）照打；非飞行载具这门闸恒不拦。
                        if (bomb && com.maidsmart.combat.MaidAirCombat.holdDropForStandoff(maid, target)) {
                            continue;
                        }
                        // 【早期内部七百七十四·点3】逐炮按自己的 RPM 定节奏（fireTickDue 内部算间隔）；
                        // 投弹那一门在 RPM 之上还加 2 秒最小间隔（见 BOMB_MIN_INTERVAL_TICKS）。
                        if (!fireTickDue(mount, g)) {
                            continue;
                        }
                        boolean ok;
                        if (!bomb && directFireReady()) {
                            // 【早期内部一千〇六十四】直瞄：炮口→目标连线本身就是炮弹的初始方向，
                            // 不等炮塔/机头转到位（旧版直瞄本来就不等）。上一版在这里加的对准闸
                            // 把 AC-130H 的侧射全按住了（炮管朝左、目标在正侧方，夹角 90°+），
                            // 射速掉到原来的一小半；方向既然是直接给的，就没有等的必要。
                            prepareGun(mount, g);
                            ok = directFireAt(mount, maid, target, g);
                        } else {
                            // 引擎原路：投弹 / 直瞄反射不可用。照旧等"对准或保底硬打"。
                            if (!aimed && !force) {
                                continue;
                            }
                            prepareGun(mount, g);
                            ok = fireAt(mount, maid, target, g);
                            if (ok) {
                                engineShot = true; // 这条路的弹体是延迟生成的，仍用 note 兜底
                            }
                        }
                        if (ok) {
                            if (fired.length() > 0) {
                                fired.append('+');
                            }
                            fired.append(g);
                        }
                    }
                    if (fired.length() > 0) {
                        logForceFire(mount, fired.toString(), target);
                        // 【早期内部七百四十二·点3】记下"这一发该打谁"，由 MaidShellHoming
                        // 逐拍把她的炮弹纠向目标（末制导后门）。直瞄那一档已在 directFireAt
                        // 里按炮口当场登记（noteSpawned）；这里只服务延迟生成的引擎原路。
                        if (engineShot) {
                            com.maidsmart.combat.MaidShellHoming.note(maid, mount, target);
                        }
                    }
                }
                // prepareGun / 换弹链路可能又写回有效索引；收尾再压一次（下一拍开始也压）。
                suppressEngineAutoFire(mount, maid);
                return;
            }
            // 【早期内部七百二十三】DRAGON：本类不再触发（她不是乘客/控制者）——见上面那段。
            // 所以这一档不做任何逐模组适配：只要它是 {@link net.minecraft.world.entity.Mob}，
            // 就把她的攻击目标**原样无条件**写到它的 target 上，它自己那套（原版）优先级里
            // 的攻击/目标 AI 会接着完成"瞄准、接近、开火、用坐骑自己的攻击方式"。null 也照写
            // （她没目标 = 坐骑也没目标），这样"服从"是双向且即时的。
            // 原版马/猪/骆驼这些没有攻击目标 AI → 写了也没有任何副作用。
            // 区间"——行动逻辑全归它自己的 AI（含它自己的锁敌 SummonTargetGoal），本模组只赋速度，
            // **不再替它写目标**（写了反而会覆盖它自己选的敌人）。见 MaidRideKit.servantAutoEnabled。
            if (mount instanceof net.minecraft.world.entity.Mob mob) {
                try {
                    if (MaidRideKit.servantAutoEnabled() && MaidRideKit.isNoSaddleRideable(mob)) {
                        return;
                    }
                    // 【早期内部七百六十六·后门】先把诡厄仆从的"目标优先闸"打开（只在诡厄仆从上有：
                    // 见 Maid召唤术外模Compat.openPriorityGate 的完整口径）——不开的话，守区仆从的
                    // setTarget 会把区域外的目标**静默吞掉**，它自己的战斗 AI 从此一片死寂。
                    com.maidsmart.goety.MaidGoetyCompat.openPriorityGate(mob);
                    mob.setTarget(target);
                    logAttackGeneric(mount, target);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 女仆当前的攻击目标（brain 的 ATTACK_TARGET 优先，退回实体层 target）。 */
    private static LivingEntity targetOf(EntityMaid maid) {
        try {
            java.util.Optional<LivingEntity> mem = maid.getBrain().getMemory(
                    net.minecraft.world.entity.ai.memory.MemoryModuleType.ATTACK_TARGET);
            if (mem != null && mem.isPresent()) {
                LivingEntity le = mem.get();
                if (le != null && le.isAlive()) {
                    return le;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        try {
            return maid.getTarget();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /* ==================== 日志/诊断 ==================== */

    /** 给日志与拒绝理由用的短描述（"载具外模载具(AIRCRAFT)" / "龙类外模龙(阶段4)"）。 */
    public static String describeKind(Entity e) {
        try {
            Kind k = kindOf(e);
            if (k == Kind.VEHICLE) {
                String eng = engineType(e);
                return "卓越前线载具" + (eng.isEmpty() ? "" : "(" + eng + ")");
            }
            if (k == Kind.DRAGON) {
                int st = dragonStage(e);
                return "冰火传说龙" + (st > 0 ? "(阶段" + st + ")" : "");
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return "";
    }

    /** 诊断用：两家反射链的状态（写进只读核对/日志）。 */
    public static String diag() {
        return "swb=" + swbAvailable() + " iaf=" + iafAvailable()
                + " enabled=" + modMountsEnabled() + " fire=" + modMountFireEnabled();
    }

    /** 日志节流：同一只坐骑 5 秒最多一行（与全工程惯例一致）。 */
    private static final java.util.Map<java.util.UUID, Long> LOG_AT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long LOG_INTERVAL_MS = 5000L;

    /**
     * 一行诊断日志（节流 5 秒/只）：被接管的模组坐骑、类型、引擎/阶段、位掩码。
     * 日志搜「模组坐骑」就能确认兼容层有没有真的在驾驶。
     */
    static void logDrive(Entity mount, String detail) {
        try {
            long now = System.currentTimeMillis();
            Long last = LOG_AT.get(mount.getUUID());
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            LOG_AT.put(mount.getUUID(), now);
            if (LOG_AT.size() > 512) {
                LOG_AT.clear(); // 兜底：表不会无限涨
            }
            com.maidsmart.tool.PromaidLog.log("模组坐骑", describeKind(mount) + " " + detail);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 【早期内部九百三十一】降落链路的独立日志节流（按"种类"分开限频：{@code uuid|种类} → 上次打印毫秒）。 */
    private static final java.util.Map<String, Long> LAND_AT = new java.util.concurrent.ConcurrentHashMap<>();

    /** 【早期内部九百三十一】降落链路每条"种类"的限频间隔（毫秒）：1000 = 1 秒/种类。 */
    private static final long LAND_LOG_INTERVAL_MS = 1000L;

    /**
     * 【早期内部九百三十一】降落链路专用留痕：{@code kind} = 种类（定跑道 / 进圈 / 进场 / 接地段 / 进近 /
     * 盘旋 / 完成 / 电量见底 / 规划失败 / 规划退避 / 跑道作废 / 拉黑跑道），{@code detail} = 现场值。
     * <p>为什么另开一条：旧版全部走 {@link #logDrive}，那是**每只载具一个 5 秒槽、所有降落行共用**
     * ——实机日志里正好每 5 秒只出现一条，`定跑道`（到底有没有找到跑道）被整个饿死，九百三十 之前
     * 的降落排查全是猜。现在按种类分开限频 1 秒，每一种都看得见。
     */
    private static void logLand(Entity mount, String kind, String detail) {
        try {
            long now = System.currentTimeMillis();
            String key = mount.getUUID() + "|" + kind;
            Long last = LAND_AT.get(key);
            if (last != null && now - last < LAND_LOG_INTERVAL_MS) {
                return;
            }
            LAND_AT.put(key, now);
            if (LAND_AT.size() > 1024) {
                LAND_AT.clear(); // 兜底：表不会无限涨
            }
            com.maidsmart.tool.PromaidLog.log("模组坐骑", describeKind(mount) + " 固定翼降落·" + kind + " " + detail);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 通用攻击档的日志节流表（与 {@link #LOG_AT} 分开，免得两条日志互相顶掉对方的限频）。 */
    private static final java.util.Map<java.util.UUID, Long> ATK_AT = new java.util.concurrent.ConcurrentHashMap<>();

    /** 载具炮塔目标写入的日志节流表（第三条独立频限，避免互相顶掉）。 */
    private static final java.util.Map<java.util.UUID, Long> VFIRE_AT = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 【早期内部七百二十四】载具炮塔/武器位目标写入的一行留痕（节流 5 秒/只）。
     * 日志搜「模组坐骑·炮位」就能确认坦克的炮塔有没有拿到目标（= 会不会用自己的炮弹开火）。
     */
    private static void logVehicleFire(Entity mount, LivingEntity target) {
        try {
            long now = System.currentTimeMillis();
            Long last = VFIRE_AT.get(mount.getUUID());
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            VFIRE_AT.put(mount.getUUID(), now);
            if (VFIRE_AT.size() > 512) {
                VFIRE_AT.clear();
            }
            com.maidsmart.tool.PromaidLog.log("模组坐骑·炮位", describeKind(mount)
                    + " 炮塔目标=" + (target == null ? "无"
                            : String.valueOf(target.getType()).replace("entity.minecraft.", "")));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /* 【早期内部七百七十四·点3】开火节流：**按每一门炮自己的 RPM** 算间隔（不再是固定 5 拍）。
     * 5 拍 = 4 发/秒，与武器无关；而引擎自己那条（Mob 乘客自动开火）用的是
     * {@code tickCount % ceil(20 / (rpm/60))}（反编译 {@code 载具实体:3903}）。于是
     * RPM=600 的车载机枪被压到 4/s（M1A2 的 机枪 真实 10/s、AC-130H 的 M61 真实 20/s），
     * 而"枪械模式"下她自己的手持枪不受这条节流 → 看起来"只有枪械模式最快"。
     * <p>现在逐字照搬引擎公式：{@code interval = ceil(20 / (rpm / 60)) = ceil(1200 / rpm)} 拍，
     * rpm 取 {@code vehicleWeaponRpm(炮名)}（缺 RPM 的炮按引擎 Entity 重载同口径退 60）。
     * 投弹（炮名含 Bomb）另加一道最小间隔（见 {@link #BOMB_MIN_INTERVAL_TICKS}）。 */
    private static final java.util.Map<String, Integer> GFIRE_TICK =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * 连 {@code vehicleWeaponRpm(炮名)} 都调不到时的退路（反射缺失）。
     * <p>【早期内部七百八十六·更正 779 的一句错话】779 在这里写的是"与反编译
     * {@code vehicleWeaponRpm(Entity)} 的 {@code return 60} 同口径"——**这句话是错的、
     * 也从来没生效过**：{@code vehicleWeaponRpm(Entity)}({@code VEntity:2544}) 那条 60 兜底只在
     * {@code RPM <= 0} 时触发，而 {@code 枪械参数.RPM} 的默认值就是 600（{@code Default枪械数据:300}），
     * 于是"json 没写 RPM"的炮读到的**是 600**、永远走不到 60。按 600 算 ⇒ 2 拍 = 每 0.1 秒一发
     * （779 的本意是 1 秒）。真正的兜底见 {@link #ENGINE_DEFAULT_RPM} 与 {@link #gunDeclaresNoRateData}。本常量只在反射整体拿不到时用（那时 RPM 也读不到）。 */
    private static final int FIRE_RPM_FALLBACK = 60;

    /** 【早期内部七百七十四·点4】投弹最小间隔（拍）= 40 拍 = 2 秒。
     *
     * <p>
     *
     * {@code DamageModifiers} 里对航空炸弹是 {@code *3}（反编译数据实证）——旧版 5 拍一发，
     * 1.75 秒把 7 发全丢光，飞船还在原地就被自己炸死。现在两发之间至少隔 2 秒（飞机会飞离上一发
     * 的落点），弹匣打空后照旧走引擎自己的 5 秒装填。 */
    private static final int BOMB_MIN_INTERVAL_TICKS = 40;

    /** 这门炮两发之间至少要等几拍（RPM → 拍；投弹再加最小间隔）。
     * <p>【早期内部七百七十九·点1】再加一道**这门炮自己设计的循环**：
     * ——完全正确。创造盒那条后门每拍都会 {@code resetStatus()}（清装填）把弹匣写满，于是
     * 「打一发 → 装填 100 拍」这段**引擎自己的战车炮循环被抹掉了**，只剩 RPM 那一道：
     * 而 M1A2 / T-90A / ZTZ-99A 的 {@code Cannon} **vehicle json 里压根没有 RPM 字段**
     * （只有 {@code "弹匣": 1, "EmptyReloadTime": 100}，m_1a_2.json 实证），缺 RPM 时 退到引擎自己的 60 ⇒ 20 拍 = **1 秒一发**——主炮看起来就是"一点间隔都没有"。 <p>所以这里把**炮自己的属性**并进来：一匣 {@code 弹匣} 发、打完要 {@code EmptyReloadTime} 拍 ⇒ 它自己设计的持续射速上限是 {@code EmptyReloadTime / 弹匣} 拍一发（主炮 = 100/1 = 100 拍 = 5 秒，与它 "打一发装 5 秒"的设计完全一致）。与 RPM 那道**取大**：Bofors（弹匣 12 / EmptyReloadTime 40 / RPM 180）仍由 RPM 的 7 拍说了算，机枪（无 弹匣） 仍是 RPM 600 → 2 拍。两值都拿不到（默认 0）→ 一个字节不变。 <p>注意：玩家给的**实弹**玩法里引擎自己的装填闸还在，本项只会是"更慢的那一个"， 不会凭空加速——它补的是后门把装填抹掉之后**丢掉的那半条循环**。 */
    /** 【早期内部七百八十六】引擎 {@code 枪械数据} 里 {@code RPM} 的**默认值**（反编译
     *  {@code Default枪械数据:300 = 600}）。vehicle json 没写 {@code "RPM"} 时， {@code vehicleWeaponRpm(炮名)} 返回的**就是它**（{@code VEntity:2560} 只做 {@code coerceAtLeast(RPM, 1)}、没有别的兜底）——所以它**不能**当成"这炮每分 600 发"。 <p>779 的注释里写的"缺 RPM 退到引擎自己的 60"是**错的**：引擎只在 {@code vehicleWeaponRpm(Entity)}（按座位取炮，自瞄链路用）里写了 60 兜底，而那条 只在 {@code RPM <= 0} 时才触发——默认 600 让它永远不触发。按 600 算 ⇒ {@code ceil(1200/600) = 2 拍 = 每 0.1 秒一发}，比 779 的本意（1 秒）**快 10 倍**。 */
    private static final int ENGINE_DEFAULT_RPM = 600;

    /** 【早期内部七百八十六】"json 一点射速数据都没写"的炮，两发之间兜底多少拍 = 20 拍 = 1 秒。 */
    private static final int NO_RATE_INTERVAL_TICKS = 20;

    /** "这炮的 json 有没有射速数据"的缓存（uuid|炮名 → 有没有；开车过程中不变）。 */
    private static final java.util.Map<String, Boolean> GFIRE_NODATA =
            new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * <p>
     * 实机可查的证据链：创造盒让炮不再掉弹（{@code useBackpackAmmo()} 由
     * {@code 弹匣 <= 0} 决定——{@code 枪械数据:569} 实证），于是**无弹匣**的炮
     * （{@code 弹匣} 为 0）连引擎自己的"打完一匣装填"循环都没有：既不掉弹、也不装填，
     * 只剩 {@code RPM} 一道；而 {@code RPM} 缺省 = {@link #ENGINE_DEFAULT_RPM}（600）⇒ 2 拍一发。
     * 例子（载具外模 0.8.9.1 的 vehicle json 实证）：{@code type_63.Main} / {@code mortar.Main} / {@code sodayo_pick_up_rocket.Main} 的条目里**只有** {@code Velocity/Gravity/Spread}， 既没有 {@code RPM}、也没有 {@code 弹匣}/{@code EmptyReloadTime}/{@code HeatPerShoot}。 <p>判据（四条全 0 才算"什么都没写"）：{@code 弹匣 <= 0 && EMPTY_RELOAD_TIME <= 0 && NORMAL_RELOAD_TIME <= 0 && HEAT_PER_SHOOT <= 0}。两条保护： <ul> <li>只要写了 {@code HeatPerShoot}（真实机枪/机炮都有，例如 {@code bmp_2.机枪} RPM 600 + HeatPerShoot 4）就**不算**无数据 → 它们的 RPM 照旧生效（10 发/秒是本意）；</li> <li>只要写了 {@code 弹匣}（含 {@code SwarmDrone} 这类"600 RPM + 弹匣 14"）也不算 （弹匣循环那道 max 会盖住 RPM）。</li> </ul> 任一反射缺失 → 返回 false（一个字节都不改，回到 779 的行为）。
     */
    private static boolean gunDeclaresNoRateData(Entity mount, String gun) {
        if (mount == null || gun == null) {
            return false;
        }
        String key = mount.getUUID() + "|" + gun;
        Boolean cached = GFIRE_NODATA.get(key);
        if (cached != null) {
            return cached;
        }
        boolean no = false;
        try {
            if (mGunGetProp != null && fGunPropMagazine != null && fGunPropEmptyReload != null
                    && fGunPropNormalReload != null && fGunPropHeatPerShoot != null) {
                Object gd = gunDataOf(mount, gun);
                no = gd != null
                        && propNumber(gd, fGunPropMagazine) <= 0.0
                        && propNumber(gd, fGunPropEmptyReload) <= 0.0
                        && propNumber(gd, fGunPropNormalReload) <= 0.0
                        && propNumber(gd, fGunPropHeatPerShoot) <= 0.0;
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
        if (GFIRE_NODATA.size() > 512) {
            GFIRE_NODATA.clear();
        }
        GFIRE_NODATA.put(key, no);
        return no;
    }

    /** 读一个 {@code 枪械参数} 的数值（拿不到 → 0，与 {@link #gunDeclaresNoRateData} 的"全 0"同口径）。 */
    private static double propNumber(Object gd, java.lang.reflect.Field prop) {
        try {
            Object v = mGunGetProp.invoke(gd, prop.get(null));
            return v instanceof Number n ? n.doubleValue() : 0.0;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 0.0;
        }
    }

    /** 「模组坐骑·射速」日志的频限表（车+炮 → 上次打印毫秒）；节流 5 秒。 */
    private static final java.util.Map<String, Long> RATEFLOOR_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** 【早期内部七百八十六】兜底生效时留一行，搜「模组坐骑·射速」就能看出是哪门炮、兜到了多少拍。 */
    private static void logRateFloor(Entity mount, String gun, int ticks) {
        try {
            long now = System.currentTimeMillis();
            String key = mount.getUUID() + "|" + gun;
            Long last = RATEFLOOR_AT.get(key);
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            RATEFLOOR_AT.put(key, now);
            if (RATEFLOOR_AT.size() > 512) {
                RATEFLOOR_AT.clear();
            }
            com.maidsmart.tool.PromaidLog.log("模组坐骑·射速", describeKind(mount)
                    + " 炮「" + gun + "」的 vehicle json 没写射速数据（RPM/弹匣/装填/热度全缺，"
                    + "引擎 RPM 默认 " + ENGINE_DEFAULT_RPM + " 会让它 0.1 秒一发）→ 兜底 "
                    + ticks + " 拍/发（" + fmt2(ticks / 20.0) + " 秒）");
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    private static int fireIntervalTicks(Entity mount, String gun) {
        int rpm = FIRE_RPM_FALLBACK;
        try {
            if (mVehicleWeaponRpmName != null && gun != null) {
                Object v = mVehicleWeaponRpmName.invoke(mount, gun);
                if (v instanceof Integer i && i > 0) {
                    rpm = i;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        int t = (int) Math.ceil(1200.0 / Math.max(1, rpm));
        t = Math.max(1, Math.min(t, 1200));
        // 【早期内部七百七十九·点1】这门炮自己的"一匣 + 装填"循环（见上）。
        int cycle = gunMagazineCycleTicks(mount, gun);
        if (cycle > t) {
            t = cycle;
        }
        // 【早期内部七百八十六】没有任何"这炮自己设计的射速"可依据的炮（连弹匣循环都没有、
        // 读到的 RPM 又正好是引擎默认值）→ 兜底 1 秒一发。见 {@link #gunDeclaresNoRateData}。
        if (cycle <= 0 && rpm == ENGINE_DEFAULT_RPM && gunDeclaresNoRateData(mount, gun)) {
            if (t < NO_RATE_INTERVAL_TICKS) {
                t = NO_RATE_INTERVAL_TICKS;
                logRateFloor(mount, gun, t);
            }
        }
        if (isBombGun(gun)) {
            t = Math.max(t, BOMB_MIN_INTERVAL_TICKS);
        }
        return t;
    }

    /**
     * （{@code ceil(EmptyReloadTime / 弹匣)}）；这门炮没有弹匣/装填属性 → 0。
     * <p>读的是 {@code 枪械数据.get(枪械参数.弹匣 / EMPTY_RELOAD_TIME)}——与
     * {@link #force弹匣Full} 读 弹匣 是同一个口径（那两处必须一致：后门写满的是
     * 同一个 弹匣 值）。结果按 {@code uuid|炮名} 缓存：这两个值由 vehicle json 决定、
     * 开车过程中不会变，而 fireIntervalTicks 是**每拍每炮**都要问一次的。
     */
    private static int gunMagazineCycleTicks(Entity mount, String gun) {
        if (mount == null || gun == null) {
            return 0;
        }
        String key = mount.getUUID() + "|" + gun;
        Integer cached = GFIRE_CYCLE.get(key);
        if (cached != null) {
            return cached;
        }
        int cycle = 0;
        try {
            Object gd = gunDataOf(mount, gun);
            if (gd != null && mGunGetProp != null && fGunPropMagazine != null
                    && fGunPropEmptyReload != null) {
                Object magObj = mGunGetProp.invoke(gd, fGunPropMagazine.get(null));
                Object loadObj = mGunGetProp.invoke(gd, fGunPropEmptyReload.get(null));
                int mag = magObj instanceof Number m ? m.intValue() : 0;
                int load = loadObj instanceof Number l ? l.intValue() : 0;
                if (mag > 0 && load > 0) {
                    cycle = (int) Math.ceil(load / (double) mag);
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        if (GFIRE_CYCLE.size() > 512) {
            GFIRE_CYCLE.clear(); // 兜底：表不会无限涨（与其它几张表同口径）
        }
        GFIRE_CYCLE.put(key, cycle);
        return cycle;
    }

    /** 【早期内部七百七十九·点1】"炮自己的循环拍数"缓存（uuid|炮名 → 拍）。 */
    private static final java.util.Map<String, Integer> GFIRE_CYCLE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static boolean fireTickDue(Entity mount, String gun) {
        try {
            String key = mount.getUUID() + "|" + gun;
            Integer n = GFIRE_TICK.get(key);
            int interval = fireIntervalTicks(mount, gun);
            int v = (n == null ? 0 : n) + 1;
            if (v >= interval) {
                GFIRE_TICK.put(key, 0);
                return true;
            }
            if (GFIRE_TICK.size() > 512) {
                GFIRE_TICK.clear(); // 兜底：表不会无限涨（与其它几张表同口径）
            }
            GFIRE_TICK.put(key, v);
            return false;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * 【早期内部一千〇六十一】每一发的发射参数留痕（节流 0.5 秒/车）——日志搜「模组坐骑·发射」。
     *
     * <p>要回答的是"子弹到底从哪、朝哪飞"：炮口世界坐标、相对车体的偏移、解算方向、
     * 目标方位（相对机头的左/右偏角）、距离，以及这条射线是否贴着载具自身（AC-130H 侧炮
     * 在目标绕到另一侧时会从机身穿过去，正是"子弹乱打/打到自己"的头号嫌疑）。
     */
    private static final java.util.Map<java.util.UUID, Long> SHOTLOG_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void logShot(Entity mount, EntityMaid maid, String gun, Vec3 muzzle, Vec3 dir,
                                LivingEntity target, boolean direct) {
        try {
            long now = System.currentTimeMillis();
            java.util.UUID id = mount.getUUID();
            Long last = SHOTLOG_AT.get(id);
            if (last != null && now - last < 500L) {
                return;
            }
            SHOTLOG_AT.put(id, now);
            if (SHOTLOG_AT.size() > 512) {
                SHOTLOG_AT.clear();
            }
            Vec3 mp = mount.position();
            Vec3 tp = target.getBoundingBox().getCenter();
            Vec3 toT = tp.subtract(mp);
            double dist = toT.length();
            double bearing = Math.toDegrees(Math.atan2(toT.x, toT.z) - Math.toRadians(mount.getYRot()));
            bearing = ((bearing % 360.0) + 540.0) % 360.0 - 180.0;
            String mz = muzzle == null ? "?"
                    : String.format(java.util.Locale.ROOT, "(%.2f,%.2f,%.2f)", muzzle.x, muzzle.y, muzzle.z);
            String off = muzzle == null ? "?"
                    : String.format(java.util.Locale.ROOT, "(%.2f,%.2f,%.2f)",
                    muzzle.x - mp.x, muzzle.y - mp.y, muzzle.z - mp.z);
            String dv = dir == null ? "?"
                    : String.format(java.util.Locale.ROOT, "(%.3f,%.3f,%.3f)", dir.x, dir.y, dir.z);
            String near = "";
            if (muzzle != null && dir != null && dir.lengthSqr() > 1.0E-8) {
                // 点到射线的最短距离 < 2 格 → 这一发几乎贴着车体出去（侧炮打另一侧时就是穿机身）
                Vec3 n = dir.normalize();
                double along = Math.max(0.0, muzzle.subtract(mp).dot(n));
                Vec3 closest = muzzle.add(n.scale(along));
                if (closest.distanceTo(mp) < 2.0) {
                    near = " 射线贴近载具";
                }
            }
            com.maidsmart.tool.PromaidLog.log("模组坐骑·发射", describeKind(mount)
                    + " 炮=" + gun + (direct ? " 直瞄" : " 引擎")
                    + " 目标=" + target.getDisplayName().getString()
                    + " 目标坐标=" + String.format(java.util.Locale.ROOT, "(%.1f,%.1f,%.1f)", tp.x, tp.y, tp.z)
                    + " 距=" + String.format(java.util.Locale.ROOT, "%.1f", dist) + "格"
                    + " 方位=" + (long) bearing + "°"
                    + " 炮口=" + mz + " 偏移=" + off + " 方向=" + dv + near);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /** 【早期内部七百三十一·后门】直接开火的一条留痕（节流 5 秒/只）——日志搜「模组坐骑·开火」。 */
    private static final java.util.Map<java.util.UUID, Long> FLOG_AT =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void logForceFire(Entity mount, String guns, LivingEntity target) {
        try {
            long now = System.currentTimeMillis();
            Long last = FLOG_AT.get(mount.getUUID());
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            FLOG_AT.put(mount.getUUID(), now);
            if (FLOG_AT.size() > 512) {
                FLOG_AT.clear();
            }
            com.maidsmart.tool.PromaidLog.log("模组坐骑·开火", describeKind(mount)
                    + " 开火[" + guns + "] → "
                    + String.valueOf(target.getType()).replace("entity.minecraft.", ""));
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /**
     * 通用档写目标时的一行留痕（节流 5 秒/只）。
     * 日志搜「模组坐骑·目标」就能确认通用兜底有没有真的把她的 target 传下去。
     * <p>【早期内部七百六十六】补上"**它自己**的目标"：这一行原先打的只是**女仆的目标**，
     * 于是"目标=husk"看着一切正常、而它一招不出。反编译实证诡厄 {@code Summoned.setTarget}
     * 对守区仆从会静默丢弃区域外目标 → 它的 {@code getTarget()} 其实是 null。
     * 两栏并排（女仆的 / 它自己的）以后，这类"写丢了"一眼可见。
     */
    private static void logAttackGeneric(Entity mount, LivingEntity target) {
        try {
            long now = System.currentTimeMillis();
            Long last = ATK_AT.get(mount.getUUID());
            if (last != null && now - last < LOG_INTERVAL_MS) {
                return;
            }
            ATK_AT.put(mount.getUUID(), now);
            if (ATK_AT.size() > 512) {
                ATK_AT.clear(); // 兜底：表不会无限涨
            }
            String mine = "-";
            if (mount instanceof net.minecraft.world.entity.Mob m2) {
                LivingEntity own = m2.getTarget();
                mine = own == null ? "无" : String.valueOf(own.getType()).replace("entity.minecraft.", "");
            }
            com.maidsmart.tool.PromaidLog.log("模组坐骑·目标",
                    String.valueOf(mount.getType()).replace("entity.minecraft.", "") + " 女仆目标="
                            + (target == null ? "无"
                                    : String.valueOf(target.getType()).replace("entity.minecraft.", ""))
                            + " 它自己=" + mine);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
    }

    /* ==================== 小工具 ==================== */

    /** 角度归一到 [-180,180)。 */
    private static float wrapDegrees(float deg) {
        deg = deg % 360.0f;
        if (deg >= 180.0f) {
            deg -= 360.0f;
        }
        if (deg < -180.0f) {
            deg += 360.0f;
        }
        return deg;
    }

    private static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static float clamp(float v, float lo, float hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    /** 保留：给未来驱动用的座位查询（当前未接线，留作诊断）。 */
    static int seatIndexOf(Entity mount, Entity passenger) {
        try {
            if (mGetSeatIndex != null && isVehicle(mount)) {
                Object v = mGetSeatIndex.invoke(mount, passenger);
                if (v instanceof Integer i) {
                    return i;
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return -1;
    }

    /**
     * 绑定前的一道保险：载具外模的引擎只认<b>座位 0</b>（{@code getFirstPassenger()}）——
     * 女仆若落在别的座位（比如座舱里已被玩家占了驾驶位），她能开火但**开不动**。
     * 所以绑定时若她被排到座位 0 以外，就把她挪到座位 0（用模组自己的 {@code getSeatIndex}
     * 判断；挪动走原版 {@code startRiding} 的自然规则——先下再上，落点必是空出来的座位 0）。
     *
     * @return true = 她已经在座位 0（或不需要处理）
     */
    public static boolean ensureDriverSeat(Entity mount, Entity maid) {
        try {
            if (!isVehicle(mount) || mGetSeatIndex == null) {
                return true;
            }
            Object v = mGetSeatIndex.invoke(mount, maid);
            int idx = v instanceof Integer i ? i : -1;
            if (idx <= 0) {
                return true; // 座位 0 或问不出来 → 不折腾
            }
            // 她被排在别的座位 → 先下再上，原版会把她放进空出来的座位 0
            try {
                if (maid.getVehicle() == mount) {
                    maid.stopRiding();
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
            // R1386：本模组自己的座位修正，给天使开放行条
            com.maidsmart.angel.AngelRidePermit.begin();
            try {
                return maid.startRiding(mount, true);
            } finally {
                com.maidsmart.angel.AngelRidePermit.end();
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return true; // 探测失败不拦路（她照常坐上去，只是可能开不动）
        }
    }

    /** 未使用，避免 import 警告。 */
    @SuppressWarnings("unused")
    private static List<Entity> unused() {
        return null;
    }

    /* ==================== 早期内部七百四十一·点1：指挥棒左击换座（主驾 ↔ 副驾） ==================== */

    /**
     * <h2>
     * 「如果玩家处于副座，可以通过手持骑乘指挥棒进行左击，从而把自己交换到主座位。
     *  再左击一下再换回去。」
     * <h2>为什么是"主人与女仆互换"而不是"主人随便挪个空座"</h2>
     * 719 那条口径（反编译实证）是：**载具外模的引擎只认座位 0**（{@code getFirstPassenger()}）——
     * 座位 0 是谁，谁在开这辆车。所以"主人坐主驾"这件事，本质就是"把女仆从 0 号座换下来、 把主人放上去"；再按一次就反过来。于是： <ol> <li><b>主人在座位 0</b>（女仆被挤到别的座）→ 换回来：主人挪到**女仆那一个空座**（她原本 在的那个非 0 座在互换前是空的？不——先看下面那条顺序），女仆回 0。</li> <li><b>主人在副驾</b>（女仆在 0）→ 主人上 0、女仆下到主人让出来的副驾。</li> </ol> {@code changeSeat(Entity,int)} 要求"目标座为空 + 该实体已是乘客"（反编译实证）， 所以互换必须**两段走**，且中间不能有"两人抢同一个座位"的窗口： <pre> seatA = 主人当前座, seatB = 女仆当前座 changeSeat(女仆, 空座?)   ← 这一步不行：她若先动，主人还在 seatA </pre> 正确顺序（永远先动"要去别人让出来的那座"的那一位）： <pre> ① changeSeat(主人, seatB)  → 失败（seatB 被女仆占着） </pre> 所以真正的做法是——**先让一位下到"第三方空座"再各就各位**；但多座载具（AC-130H 六座） 一定有第三方空座，而两座车（Mi-28）没有。于是本方法对**两座车**走"先下再上"： <pre> ① player.stopRiding()          // 主人下车（座位空出来） ② changeSeat(女仆, 主人原来的座) // 女仆挪过去 ③ player.startRiding(mount) + changeSeat(player, 女仆让出来的 0 号座) </pre> 这样两座 / 多座**同一条路**，且不存在"两人抢座"的中间态。 @return 给玩家看的一行提示（动作栏）；不满足条件 → null（调用方不提示）
     */
    public static String swapOwnerSeat(Entity mount, net.minecraft.world.entity.player.Player player,
                                       Entity maid) {
        try {
            if (mount == null || player == null || maid == null || mChangeSeat == null) {
                return null;
            }
            int ownerSeat = seatIndexOf(mount, player);
            int maidSeat = seatIndexOf(mount, maid);
            if (ownerSeat < 0 || maidSeat < 0) {
                return null; // 两人必须都在这辆车上
            }
            if (ownerSeat == maidSeat) {
                return null;
            }
            // 目标：主人去女仆那一座，女仆来主人这一座（**就是互换**——不管谁在 0 号座）
            int ownerWants = maidSeat;
            int maidWants = ownerSeat;
            // ① 主人先下车（把他的座位让出来）
            player.stopRiding();
            // ② 女仆挪进主人刚才那一座（changeSeat 要求"目标座为空 + 她已是乘客"）
            try {
                mChangeSeat.invoke(mount, maid, maidWants);
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            }
            boolean maidMoved = seatIndexOf(mount, maid) == maidWants;
            // ③ 主人重新上车。**这里必须先开一张"重上车放行条"**——
            //    玩家手里正拿着指挥棒（左击是靠它触发的），而我们自己那两道登乘闸
            //    （{@code EntityBatonMountGateMixin} 拦 startRiding + {@code onMount} 拦
            //    EntityMountEvent）会把"拿指挥棒的人"一律拦下。741 那一版没开这张条，
            //    于是 {@code startRiding} 恒返回 false → 每次都走"换座失败：坐不回去了"。
            //    这正是的根因。
            RideBindManager.grantRemount(player, mount);
            boolean remounted;
            try {
                remounted = player.startRiding(mount, true);
            } finally {
                RideBindManager.revokeRemount(player);
            }
            // 原版 {@code startRiding} 会把他放进**第一个空座**，而那里往往就是他想要的那座
            // （她刚挪走）——此时 {@code changeSeat} 会因"目标座已被自己占着"返回 false，
            // 但那不是失败。所以**判成功一律看最终座号**，不看返回值。
            if (!remounted || seatIndexOf(mount, player) < 0) {
                return "\u00a7c换座失败：坐不回去了……";
            }
            if (seatIndexOf(mount, player) != ownerWants) {
                try {
                    mChangeSeat.invoke(mount, player, ownerWants);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            boolean ownerMoved = seatIndexOf(mount, player) == ownerWants;
            if (ownerMoved && maidMoved) {
                return ownerWants == 0
                        ? "\u00a7a换到驾驶位了\u00a7f（她现在坐副驾）"
                        : "\u00a7a换回副驾了\u00a7f（她回去开车）";
            }
            if (ownerMoved) {
                return "\u00a7a你换过来了\u00a7f（她那座没动，再按一次左击试试）";
            }
            return "\u00a7e换座只成功了一半\u00a7f（再按一次左击试试）";
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return null;
        }
    }

    /* ==================== 早期内部七百三十七·双人座：主人坐副驾 ==================== */

    /**
     * 这辆载具**除了某位乘客之外**的第一个空座（座位号；没有则 -1）。
     *
     * <p>口径：座位数组是"有序 + 可为 null"的（载具外模 的 {@code orderedPassengers}，反编译实证
     * {@code getSeatIndex(Entity) = indexOf}、{@code getNthEntity(int)} 取某座乘客）。
     * 这里从 0 号座起逐个问"这座有人吗"，跳过 {@code exclude}（女仆自己）所占的那座，
     * 返回第一个空座——正是主人该坐的副驾。
     */
    public static int firstFreeSeatExcept(Entity mount, Entity exclude) {
        try {
            if (!isVehicle(mount) || mGetNthEntity == null) {
                return -1;
            }
            int excludeSeat = seatIndexOf(mount, exclude);
            int n = maxPassengers(mount);
            if (n <= 0) {
                return -1;
            }
            for (int i = 0; i < n; i++) {
                if (i == excludeSeat) {
                    continue; // 女仆自己那座，跳过
                }
                Object nth = mGetNthEntity.invoke(mount, i);
                if (nth == null) {
                    return i; // 空座
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return -1;
    }

    /**
     * <p>
     * 那一支；当第一乘客**不是玩家**（我们的女仆）时它走"把第一乘客踢下来、主人自己坐座位 0"
     * 的那一支（反编译实证），正是"女仆被顶下车"的根因。所以我们不走它那条路，改成：
     * <ol>
     *   <li>先 {@code player.startRiding(mount, true)}（原版规则：落进第一个空座——女仆在 0 号，
     *       所以主人落 1 号）；</li> <li>再用 载具外模 自己的 {@code changeSeat(player, 目标座)} 把主人**钉到副驾**——这样即使 原版把它排在别处也能挪过来（{@code changeSeat} 要求"目标座为空 + 该实体已是乘客"， 上面那一步正好满足）。</li> </ol> 全程不碰女仆的座位（她稳在 0 号 = 引擎唯一认的驾驶位），于是"她开、主人坐副驾"。 @return true = 主人已在这辆载具上（坐上副驾，或本来就在车上）
     */
    public static boolean boardOwnerAsPassenger(Entity mount, net.minecraft.world.entity.player.Player player,
                                                Entity maid) {
        try {
            if (mount == null || player == null) {
                return false;
            }
            if (player.getVehicle() == mount) {
                return true; // 已经在车上（可能正被我们挪座），不重复动
            }
            int seat = firstFreeSeatExcept(mount, maid);
            if (seat < 0) {
                return false; // 没有空座（单座车 / 已满）——调用方据此拒绝
            }
            if (!player.startRiding(mount, true)) {
                return false;
            }
            if (mChangeSeat != null) {
                try {
                    mChangeSeat.invoke(mount, player, seat);
                } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                }
            }
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /* ==================== 早期内部七百三十八：地面载具接敌 + 玩家在机上 ==================== */

    /**
     * <h2>
     * 「玩家坐副驾驶时如果换到其它位置（如3、4号位），再左键与女仆换位，玩家虽坐在主驾驶
     *  却不能控制载具。」
     * <h2>根因（反编译实证）</h2>
     * 载具外模的引擎只认**座位 0** 是驾驶位：{@code wheelEngine} 那一路第一句就是
     * {@code getFirstPassenger() == null → 全清输入 + power = 0}——"谁在开"看的是 {@code getFirstPassenger()}（0 号座），**不是** {@code getControllingPassenger()} （载具外模 压根没覆写它、对谁都返回 null）。左击换座把主人换进 0 号座之后，**玩家与我们的 驱动每拍都在写同一组输入状态**（{@code processInput} 位掩码 / 鼠标通道 / 机头 yaw）， 玩家按什么都没用——这就是"坐在主驾却不能控制载具"。 <h2>与 {@link #hasPlayerAboard} 的区别（别合并）</h2> {@code hasPlayerAboard} = "机上有人"（副驾也算）——那一档我们**照旧要开**（女仆开、 主人坐副驾，738 起的高度档就是这么设计的）。本判据只认**驾驶位**：副驾坐着玩家时它 返回 false，方向盘还在女仆手里。两者用途不同，不能互相替换。 <p>只对载具外模载具成立（{@code isVehicle}）：原版马/猪只有一个鞍位，玩家骑上去时 本来就该由玩家开，那种情况下我们根本没在驱动。
     */
    public static boolean playerHoldsDriverSeat(Entity mount) {
        try {
            if (mount == null || !isVehicle(mount)) {
                return false;
            }
            Entity first = mount.getFirstPassenger();
            return first instanceof net.minecraft.world.entity.player.Player;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return false;
        }
    }

    /**
     * <p>
     * 直升机是这台机器，机上有玩家就该稳在原地（见 {@code MaidAirCombat.holdHere}）。
     * <p>为什么用 {@code instanceof Player} 而不是比 UUID：这一档的语义是"这架飞机上有人"，
     * 与"是不是主人"无关（别人坐进来也一样该悬停，否则同样会顶着玩家往上飞）。
     */
    public static boolean hasPlayerAboard(Entity mount) {
        try {
            if (mount == null) {
                return false;
            }
            for (Entity p : mount.getPassengers()) {
                if (p instanceof net.minecraft.world.entity.player.Player) {
                    return true;
                }
            }
            // 【R1117】载具外模的 载具实体 重写了 addPassenger：乘客只写进它自己的
            // orderedPassengers，**原版 getPassengers() 一直是空的**（javap 实证 addPassenger
            // 不调 super.addPassenger）。于是"主人坐副驾"在这一档恒为 false，驱动落回
            // "跟随主人"——主人 Y 随载具一起涨，目标 = 自己高度 + 3，形成永久爬升。
            // 用它的 getNthEntity(i) 逐座查（与 firstFreeSeatExcept 同一个入口）。
            if (isVehicle(mount) && mGetNthEntity != null) {
                int n = maxPassengers(mount);
                for (int i = 0; i < n; i++) {
                    try {
                        Object o = mGetNthEntity.invoke(mount, i);
                        if (o instanceof net.minecraft.world.entity.player.Player) {
                            return true;
                        }
                    } catch (Throwable ignored) {
                        com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
                    }
                }
            }
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
        }
        return false;
    }

    /**
     * <p>——引擎自己不会掉头：它只会照着我们的输入位死顶，
     * 于是车卡在墙边原地磨。这里按"位置几乎没动"来判卡住：连续 {@link #GROUND_STALL_TICKS} 拍
     * 位移小于 {@link #GROUND_STALL_EPS} 格就翻一次号，绕圈方向随之调头，她就从墙边绕出去。
     * <p>为什么用"位移"而不是引擎的碰撞标志：载具外模 载具的 {@code horizontalCollision} 在它自己的
     * {@code travel} 里被改写、且被我们每拍的 {@code setDeltaMovement} 干扰，判不稳；位移是最终
     * 事实，且对"顶墙 / 顶在别的实体上 / 被地形卡住"三种情形一视同仁。 <p>表按 UUID 记，与其它频限表同口径（超限整表清）。
     */
    public static double groundReverse(Entity mount) {
        try {
            if (mount == null) {
                return 1.0;
            }
            java.util.UUID id = mount.getUUID();
            double x = mount.getX();
            double z = mount.getZ();
            double[] prev = GROUND_LAST.get(id);
            int stall = GROUND_STALL.getOrDefault(id, 0);
            double sign = GROUND_SIGN.getOrDefault(id, 1.0);
            if (prev != null) {
                double mv = Math.sqrt((x - prev[0]) * (x - prev[0]) + (z - prev[1]) * (z - prev[1]));
                if (mv < GROUND_STALL_EPS) {
                    stall++;
                } else {
                    stall = 0;
                }
                if (stall >= GROUND_STALL_TICKS) {
                    stall = 0;
                    sign = -sign;
                    logDrive(mount, "地面接敌：连续 " + GROUND_STALL_TICKS
                            + " 拍几乎没动（撞墙/卡住）→ 绕圈方向调头 " + (sign > 0 ? "逆时针" : "顺时针"));
                }
            }
            if (GROUND_LAST.size() > 512) {
                GROUND_LAST.clear();
                GROUND_STALL.clear();
                GROUND_SIGN.clear();
            }
            GROUND_LAST.put(id, new double[]{x, z});
            GROUND_STALL.put(id, stall);
            GROUND_SIGN.put(id, sign);
            return sign;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("MaidMountCompat", ignored);
            return 1.0;
        }
    }

    /** 撞墙判据：连续这么多拍位移小于 {@link #GROUND_STALL_EPS} 格 → 调头。0.5 秒。 */
    private static final int GROUND_STALL_TICKS = 10;
    /** "几乎没动"的每拍位移阈值（格）：0.02 ≈ 每秒 0.4 格，只有真卡住才会低于它。 */
    private static final double GROUND_STALL_EPS = 0.02;

    private static final java.util.Map<java.util.UUID, double[]> GROUND_LAST =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Integer> GROUND_STALL =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Map<java.util.UUID, Double> GROUND_SIGN =
            new java.util.concurrent.ConcurrentHashMap<>();
}
