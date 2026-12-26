package com.maidsmart.combat;

import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.mojang.authlib.GameProfile;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.common.capabilities.Capability;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.common.util.LazyOptional;
import net.minecraftforge.items.IItemHandler;

import java.util.List;
import java.util.function.Predicate;

/**
 * R1964：模组弓/弹射武器的「玩家管线代发」桥。
 *
 * <p>很多模组弓在自己的 {@code use}/{@code releaseUsing} 第一行就 {@code instanceof Player}，
 * 女仆不是 Player，于是手工造箭路径只能把她们当普通弓。这里每次开火临时建一个服务端
 * {@link FakePlayer}：位置对齐女仆眼高、朝向指向目标、主副手与背包槽放的是女仆对应物品栈的
 * 引用（消耗/扣耐久直接落到女仆那份），Forge 能力查询代理回女仆（例如 Curios 饰品）。
 * 先调物品自己的 {@code use} 进入使用态，再以满蓄力 {@code releaseUsing}；武器内部生成的
 * 自定义箭矢/效果全部照常运行。最后把扫描到的新弹体 owner 改回女仆，保证友军免伤、
 * 击杀归属与索敌口径仍认女仆而不是假玩家。
 *
 * <p>只对非 minecraft 命名空间的武器启用（见 {@code MaidFlightRangedTask#isVanillaProjectileWeapon}），
 * 未产出弹体时返回 false 由原有手工造箭兜底；所有异常只走 Diag，不让一发失败拖垮开火任务。
 */
public final class MaidFlightWeaponProxy {

    private static final double OWNER_SCAN_RADIUS = 6.0D;
    private static final int FULL_CHARGE_TICKS = 20;

    private MaidFlightWeaponProxy() {
    }

    /** 尝试让武器自己的玩家管线打出一发；返回 true 表示已生成至少一枚归属代理的弹体并已改归女仆。 */
    public static boolean tryFire(EntityMaid shooter, LivingEntity target, ItemStack weapon) {
        if (shooter == null || target == null || weapon == null || weapon.m_41619_()) {
            return false;
        }
        if (!(shooter.m_9236_() instanceof ServerLevel level)) {
            return false;
        }
        FakePlayer proxy = null;
        try {
            proxy = new ProxyPlayer(level, shooter, weapon);
            aim(proxy, shooter, target);
            Item item = weapon.m_41720_();
            item.m_7203_(level, proxy, InteractionHand.MAIN_HAND);
            if (proxy.m_6117_()) {
                int duration = Math.max(1, item.m_8105_(weapon));
                int elapsed = Math.min(FULL_CHARGE_TICKS, duration);
                item.m_5551_(weapon, level, proxy, Math.max(0, duration - elapsed));
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidFlightWeaponProxy", ignored);
        }
        if (proxy == null) {
            return false;
        }
        final FakePlayer ref = proxy;
        boolean fired = false;
        try {
            double r = OWNER_SCAN_RADIUS;
            double x = shooter.m_20185_();
            double y = shooter.m_20186_();
            double z = shooter.m_20189_();
            AABB box = new AABB(x - r, y - r, z - r, x + r, y + r, z + r);
            List<Entity> spawned = level.m_6249_((Entity) null, box,
                    e -> e instanceof Projectile p && p.m_19749_() == ref);
            for (Entity e : spawned) {
                ((Projectile) e).m_5602_(shooter);
                fired = true;
            }
        } catch (Throwable ignored) {
            com.maidsmart.diag.Diag.swallow("MaidFlightWeaponProxy", ignored);
        }
        return fired;
    }

    private static void aim(FakePlayer proxy, EntityMaid shooter, LivingEntity target) {
        double x = shooter.m_20185_();
        double y = shooter.m_20186_();
        double z = shooter.m_20189_();
        proxy.m_6034_(x, y, z);
        double eyeDy = shooter.m_20188_() - proxy.m_20188_();
        proxy.m_6034_(x, y + eyeDy, z);
        proxy.m_20256_(shooter.m_20184_());
        double dx = target.m_20185_() - x;
        double dz = target.m_20189_() - z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        double aimY = target.m_20186_() + target.m_20206_() * 0.5D
                + Math.min(horiz * 0.03D, target.m_20206_() * 0.8D);
        double dy = aimY - shooter.m_20188_();
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
        float pitch = (float) (-Math.toDegrees(Math.atan2(dy, Math.max(1.0E-4D, horiz))));
        proxy.m_146922_(yaw);
        proxy.m_146926_(pitch);
    }

    private static final class ProxyPlayer extends FakePlayer {
        private final EntityMaid maid;
        private final ItemStack weapon;
        private final ItemStack offhand;

        ProxyPlayer(ServerLevel level, EntityMaid maid, ItemStack weapon) {
            super(level, new GameProfile(maid.m_20148_(), "maid"));
            this.maid = maid;
            this.weapon = weapon;
            this.offhand = maid.m_21206_();
            try {
                Inventory inv = this.m_150109_();
                IItemHandler bag = maid.getAvailableBackpackInv();
                int slots = Math.min(Math.min(36, inv.m_6643_()), bag.getSlots());
                for (int i = 0; i < slots; i++) {
                    inv.m_6836_(i, bag.getStackInSlot(i));
                }
                if (inv.m_6643_() > 40) {
                    inv.m_6836_(40, this.offhand != null ? this.offhand : ItemStack.f_41583_);
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("MaidFlightWeaponProxy", ignored);
            }
        }

        @Override
        public ItemStack m_21205_() {
            return this.weapon != null ? this.weapon : super.m_21205_();
        }

        @Override
        public ItemStack m_21206_() {
            return this.offhand != null ? this.offhand : super.m_21206_();
        }

        @Override
        public ItemStack m_21120_(InteractionHand hand) {
            return hand == InteractionHand.OFF_HAND ? this.m_21206_() : this.m_21205_();
        }

        @Override
        public ItemStack m_6298_(ItemStack stack) {
            try {
                if (stack != null && stack.m_41720_() instanceof ProjectileWeaponItem pwi) {
                    Predicate<ItemStack> pred = pwi.m_6437_();
                    if (pred != null) {
                        ItemStack off = this.m_21206_();
                        if (!off.m_41619_() && pred.test(off)) {
                            return off;
                        }
                        Inventory inv = this.m_150109_();
                        for (int i = 0; i < inv.m_6643_(); i++) {
                            ItemStack s = inv.m_8020_(i);
                            if (!s.m_41619_() && pred.test(s)) {
                                return s;
                            }
                        }
                    }
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("MaidFlightWeaponProxy", ignored);
            }
            return ItemStack.f_41583_;
        }

        @Override
        public <T> LazyOptional<T> getCapability(Capability<T> cap, Direction side) {
            try {
                if (this.maid != null) {
                    LazyOptional<T> delegated = this.maid.getCapability(cap, side);
                    if (delegated != null) {
                        return delegated;
                    }
                }
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("MaidFlightWeaponProxy", ignored);
            }
            return super.getCapability(cap, side);
        }
    }
}
