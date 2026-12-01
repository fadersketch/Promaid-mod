package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;
import net.neoforged.bus.api.SubscribeEvent;

/**
 * 女仆着火不传主人。场景：女仆踩进火/岩浆烧起来后贴着主人（跟随贴身），主人也跟着烧起来。原版
 * 没有"实体接触传火"事件可拦，防护做两层：
 * ① 【攻击路径】燃烧的女仆对主人造成任何伤害（最上游可取消的攻击事件）→ 直接取消——"以燃烧女仆为
 * 来源"的攻击是唯一能把火以女仆为媒介挂到主人身上的显式路径。
 * ② 【接触路径】每 10 tick 扫一遍燃烧的自己的女仆——主人身上有火、但主人自己并没站在火/岩浆里
 * （脚下与身体格无火焰方块、无非空流体）→ 判定火来自贴身的燃烧女仆，直接给主人灭火。主人自己站在
 * 火/岩浆里（或浸在水中）则不干预——那是玩家自己的火，贸然灭火就成了作弊外挂。
 * 火状态读取用原版方法（getRemainingFireTicks / clearFire / setRemainingFireTicks）。
 * 总开关：maidFireGuard（默认开，手册配置面板「贴身辅助」小节可关）。
 */
public class MaidFireGuard {
    /** 每 10 tick（0.5 秒）扫一轮接触传火 */
    private int throttle = 0;

    @SubscribeEvent
    public void onOwnerAttackedByMaid(LivingIncomingDamageEvent event) {
        if (!com.maidsmart.config.MaidSmartConfig.MAID_FIRE_GUARD.get()) {
            return;
        }
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }
        net.minecraft.world.damagesource.DamageSource src = event.getSource();
        if (src == null || !(src.getEntity() instanceof EntityMaid maid)) {
            return;
        }
        if (maid.getRemainingFireTicks() <= 0) {
            return; // 女仆没烧着，与本病无关
        }
        if (maid.getOwner() != player) {
            return; // 只护主人本人（其他玩家被女仆打走 女仆框架 正常仇恨/管教体系）
        }
        event.setCanceled(true);
    }

    @SubscribeEvent
    public void onServerTick(ServerTickEvent.Post event) {
if (++this.throttle < 10) {
            return;
        }
        this.throttle = 0;
        if (!com.maidsmart.config.MaidSmartConfig.MAID_FIRE_GUARD.get()) {
            return;
        }
        for (ServerLevel level : event.getServer().getAllLevels()) {
            // 早期内部八百三十九：来源改 MaidRoster（只收女仆、按 20 tick 复用）；零女仆时零成本
            for (EntityMaid maid : com.maidsmart.tool.MaidRoster.in(event.getServer(), level)) {
                if (!maid.isAlive() || maid.getRemainingFireTicks() <= 0) {
                    continue; // 只看烧着的女仆
                }
                if (!(maid.getOwner() instanceof ServerPlayer owner) || owner.isDeadOrDying()) {
                    continue;
                }
                if (owner.getRemainingFireTicks() <= 0) {
                    continue; // 主人没着火
                }
                // 贴身接触（≤2 格）
                if (maid.position().distanceTo(owner.position()) > 4.0) {
                    continue;
                }
                // 主人自己站在火/岩浆/流体里 → 火是自己的，不干预
                if (selfInFireOrFluid(owner)) {
                    continue;
                }
                owner.clearFire(); // clearFire——火来自贴身的燃烧女仆，直接扑灭
            }
        }
    }

    /** 主人脚下/身体格是否有火焰方块或浸在非空流体（岩浆/水——水会自然灭火，同样不干预） */
    private static boolean selfInFireOrFluid(ServerPlayer p) {
        net.minecraft.world.level.Level lvl = p.level();
        net.minecraft.core.BlockPos base = p.blockPosition();
        for (net.minecraft.core.BlockPos pos : new net.minecraft.core.BlockPos[]{base, base.offset(0, 1, 0)}) {
            var st = lvl.getBlockState(pos);
            if (st.getBlock() instanceof net.minecraft.world.level.block.BaseFireBlock) {
                return true;
            }
            if (!st.getFluidState().isEmpty()) {
                return true; // 非空流体（isEmpty = FluidState.isEmpty，工程内已核实口径）
            }
        }
        // 主人本身是燃烧弹射物的近期受害者等场景无法追溯——只按"当前是否身处火源"判定
        return false;
    }
}
