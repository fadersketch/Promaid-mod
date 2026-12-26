package com.maidsmart.angel;

import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

/**
 * 枪弹天使的实体类型注册（R1313）。
 * 刻意不注册 SpawnPlacements：原版的自然刷怪与刷怪笼都要求登记过生成规则，
 * 不登记 = 只能刷怪蛋 / 指令生成（开发者要求）。
 */
public final class AngelRegistry {
    /** 沿用本模组的物品/数据命名空间 */
    public static final String NAMESPACE = "maid_smart";

    public static final DeferredRegister<EntityType<?>> ENTITY_TYPES =
            DeferredRegister.create(Registries.ENTITY_TYPE, NAMESPACE);

    public static final DeferredHolder<EntityType<?>, EntityType<EntityBulletAngel>> BULLET_ANGEL =
            ENTITY_TYPES.register("bullet_angel", () -> EntityType.Builder
                    .of(EntityBulletAngel::new, MobCategory.CREATURE)
                    .sized(0.6F, 1.6F)
                    .clientTrackingRange(10)
                    .build(NAMESPACE + ":bullet_angel"));

    /** R1455：金色闪电（纯视觉、金色、静音）——用独立类型让客户端渲染器按类识别 */
    public static final DeferredHolder<EntityType<?>, EntityType<AngelLightningBolt>> GOLD_LIGHTNING =
            ENTITY_TYPES.register("gold_lightning", () -> EntityType.Builder
                    .of(AngelLightningBolt::new, MobCategory.MISC)
                    .sized(0.0F, 0.0F)
                    .clientTrackingRange(16)
                    .build(NAMESPACE + ":gold_lightning"));

    /** R2052：专武弓射出的自定义箭矢（与普通箭同尺寸伤害，速度 ×2，最多存在 2 秒）。 */
    public static final DeferredHolder<EntityType<?>, EntityType<AngelArrowEntity>> ANGEL_ARROW =
            ENTITY_TYPES.register("angel_arrow", () -> EntityType.Builder
                    .<AngelArrowEntity>of(AngelArrowEntity::new, MobCategory.MISC)
                    .sized(0.5F, 0.5F)
                    .clientTrackingRange(4)
                    .updateInterval(20)
                    .build(NAMESPACE + ":angel_arrow"));

    /** R1672：幻化风灵——切磋第 4 段起的沉睡风灵（独立的贴图模型 + 三段动画）。 */
    public static final DeferredHolder<EntityType<?>, EntityType<WindSpirit>> WIND_SPIRIT =
            ENTITY_TYPES.register("wind_spirit", () -> EntityType.Builder
                    .<WindSpirit>of(WindSpirit::new, MobCategory.MISC)
                    .sized(0.9F, 1.8F)
                    .clientTrackingRange(10)
                    .build(NAMESPACE + ":wind_spirit"));

    /**
     * R1672/R1679：幻化风灵本体。
     *
     * <p>R1679 起不再继承盔甲架：那套东西会带出盔甲架自己的倒地/摇晃/装备包等表现，
     * 玩家一眼就认得出「这是个盔甲架」。现在改成零 AI 的 {@code Mob}：
     * 无重力、静音、免疫伤害、不可推动、不自然消失，外观仍由 GeckoLib 模型接管。
     * 命中只用来计「打醒它还差几下」，由 AttackEntityEvent / ProjectileImpactEvent 计。
     */
    public static final class WindSpirit extends net.minecraft.world.entity.Mob {
        /** 0 = 沉睡，1 = 苏醒（播一段 wake），2 = 追击。 */
        private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> DATA_STATE =
                net.minecraft.network.syncher.SynchedEntityData.defineId(
                        WindSpirit.class, net.minecraft.network.syncher.EntityDataSerializers.INT);

        /** R1715：沉睡风灵的淡出总拍数（= 本轮存活时长），出生时由服务端写入。 */
        private static final net.minecraft.network.syncher.EntityDataAccessor<Integer> DATA_FADE =
                net.minecraft.network.syncher.SynchedEntityData.defineId(
                        WindSpirit.class, net.minecraft.network.syncher.EntityDataSerializers.INT);

        /** R1676：沉睡时的浮动基准高度（出生点的 Y），只服务端用。 */
        private double bobBaseY;
        private boolean bobBaseSet;
        /** R1715：苏醒那一刻的不透明度——之后固定用它（只在客户端算，不参与同步）。 */
        private float awakenAlpha = -1.0F;
        /** R1715：淡出后期是否已经把描边关掉（只在跨过阈值时写一次）。 */
        private boolean glowDimmed;
        /** R1693：1 秒最小受击间隔——高频攻击不能一下把风灵打散。 */
        private int lastPlayerHitTick = -20;

        public WindSpirit(net.minecraft.world.entity.EntityType<? extends WindSpirit> type,
                          net.minecraft.world.level.Level level) {
            super(type, level);
            this.setNoGravity(true);
            this.setSilent(true);
            this.setInvulnerable(true);
            this.setNoAi(true);
            this.setPersistenceRequired();
            this.setCustomNameVisible(false);
            // R1695：常驻发光——不管白天黑夜都有一圈轮廓，夜间也一眼能找到。
            this.setGlowingTag(true);
        }

        public WindSpirit(net.minecraft.world.level.Level level, double x, double y, double z) {
            this(AngelRegistry.WIND_SPIRIT.get(), level);
            this.setPos(x, y, z);
            this.bobBaseY = y;
            this.bobBaseSet = true;
        }

        @Override
        protected void defineSynchedData(net.minecraft.network.syncher.SynchedEntityData.Builder builder) {
            super.defineSynchedData(builder);
            builder.define(DATA_STATE, 0);
            builder.define(DATA_FADE, 0);
        }

        public int spiritState() {
            return this.getEntityData().get(DATA_STATE);
        }

        /** 只由服务端写：状态变了客户端动画控制器下一帧就切。 */
        public void setSpiritState(int state) {
            this.getEntityData().set(DATA_STATE, state);
        }

        /** R1715：出生时写入本轮存活时长——沉睡期间按它算不透明度，正好在自然消失时透明。 */
        public void setFadeTicks(int ticks) {
            this.getEntityData().set(DATA_FADE, ticks);
        }

        public int fadeTicks() {
            return this.getEntityData().get(DATA_FADE);
        }

        /**
         * R1715：沉睡风灵的不透明度——出生 1.0，线性降到本轮刷新那一刻的 0。
         * 没拿到时长（老存档 / 没同步）时退回原来的 0.8。
         */
        public float spiritFadeAlpha(float partialTick) {
            int total = this.fadeTicks();
            if (total <= 0) {
                return 0.8F;
            }
            float age = this.tickCount + partialTick;
            float t = Math.min(1.0F, age / (float) total);
            return Math.max(0.0F, 1.0F - t);
        }

        /**
         * R1715：渲染不透明度——沉睡期按存活进度渐隐；一旦苏醒就固定为「苏醒那一刻」的值，
         * 之后不再变化（醒得早更实，醒得晚更淡）。
         */
        public float spiritRenderAlpha(float partialTick) {
            if (this.spiritState() == 0) {
                this.awakenAlpha = -1.0F;
                return this.spiritFadeAlpha(partialTick);
            }
            if (this.awakenAlpha < 0.0F) {
                this.awakenAlpha = this.spiritFadeAlpha(partialTick);
            }
            return this.awakenAlpha;
        }

        /** R1694：未苏醒的风灵飘向玩家时同步浮动基准高度（服务端每拍调用）。 */
        public void setBobBase(double y) {
            this.bobBaseY = y;
            this.bobBaseSet = true;
        }

        @Override
        public boolean hurt(net.minecraft.world.damagesource.DamageSource source, float amount) {
            // R1683：玩家主动打它（近战 / 弓弩 / 枪械子弹都走这里）→ 计入倒戈或驱散；
            // 其它来源（天使、爆炸、外模）仍然完全免疫，也不掉血。
            if (source.getEntity() instanceof net.minecraft.world.entity.player.Player player) {
                // R1693：1 秒最小受击间隔——高频连点/连射只算一次。
                if (this.tickCount - this.lastPlayerHitTick < 20) {
                    return false;
                }
                this.lastPlayerHitTick = this.tickCount;
                AngelRules.playerHitSpirit(this, player);
            }
            return false;
        }

        @Override
        public boolean isPushable() {
            return false;
        }

        @Override
        public void kill() {
            // R1680：kill() 也不许把它带走（部分模组会直接调 kill）
        }

        @Override
        public void die(net.minecraft.world.damagesource.DamageSource source) {
            // R1681：死亡回调也拦掉——爆炸/环境伤害走的最后一道
        }

        @Override
        public void remove(net.minecraft.world.entity.Entity.RemovalReason reason) {
            // R1681：只允许正常丢弃（战斗结束清理），KILLED 一律不认
            if (reason == net.minecraft.world.entity.Entity.RemovalReason.KILLED) {
                return;
            }
            // R1698：消散时留一团烟——换轮收走 / 倒戈 / 战斗结束都要看得出来
            if (this.level() instanceof net.minecraft.server.level.ServerLevel smokeServer) {
                double x = this.getX();
                double y = this.getY() + 0.6D;
                double z = this.getZ();
                smokeServer.sendParticles(
                        net.minecraft.core.particles.ParticleTypes.LARGE_SMOKE,
                        x, y, z, 18, 0.35D, 0.45D, 0.35D, 0.01D);
                smokeServer.sendParticles(
                        net.minecraft.core.particles.ParticleTypes.CAMPFIRE_COSY_SMOKE,
                        x, y - 0.2D, z, 10, 0.25D, 0.3D, 0.25D, 0.006D);
                smokeServer.sendParticles(
                        net.minecraft.core.particles.ParticleTypes.POOF,
                        x, y, z, 6, 0.2D, 0.2D, 0.2D, 0.02D);
            }
            super.remove(reason);
        }

        @Override
        public boolean isInvulnerableTo(net.minecraft.world.damagesource.DamageSource source) {
            return true; // 对任何伤害源都免疫
        }

        @Override
        public void setHealth(float health) {
            // R1680：外部直接写血（setHealth）也不许把它写死
            if (health < this.getHealth()) {
                return;
            }
            super.setHealth(health);
        }

        @Override
        public boolean isDeadOrDying() {
            // R1682：客户端血条被写 0 时也不进死亡分支（否则死亡姿势/动画会留在原地）
            return false;
        }

        @Override
        public void tick() {
            super.tick();
            // R1682：有模组会绕过 hurt / setHealth 直接写 dead、deathTime 或 0 血——
            // 风灵不会消失（移除被拦着），就会躺在原地一直播死亡动画。每拍抹回活人状态。
            if (this.deathTime > 0) {
                this.deathTime = 0;
            }
            if (this.dead || this.getHealth() <= 0.0F) {
                this.dead = false;
                if (!this.level().isClientSide()) {
                    this.setHealth(this.getMaxHealth());
                }
                if (this.getPose() == net.minecraft.world.entity.Pose.DYING) {
                    this.setPose(net.minecraft.world.entity.Pose.STANDING);
                }
            }
            if (this.level().isClientSide()) {
                return;
            }
            this.setDeltaMovement(0.0D, 0.0D, 0.0D);
            // R1694：夜间亮度改由 AngelBrightnessMixin 给整亮（模型自身发亮），不再打描边。
            // R1693：追击时留蓝色轨迹（魂火）。
            if (this.spiritState() == 2 && this.tickCount % 2 == 0) {
                try {
                    net.minecraft.core.particles.ParticleOptions soul = (net.minecraft.core.particles.ParticleOptions) net.minecraft.core.registries.BuiltInRegistries.PARTICLE_TYPE.get(net.minecraft.resources.ResourceLocation.parse("minecraft:soul_fire_flame"));
                    if (soul != null) {
                        AngelVfx.send((net.minecraft.server.level.ServerLevel) this.level(),
                                soul, this.getX(), this.getY() + 0.55D, this.getZ(),
                                2, 0.12D, 0.12D, 0.12D, 0.01D);
                    }
                } catch (Throwable ignored) {
                    com.maidsmart.diag.Diag.swallow("WindSpirit.trail", ignored);
                }
            }
            // R1676：沉睡时上下轻微浮动；被唤醒后交给追击链路，不再自己动
            if (this.spiritState() == 0) {
                // R1715：快看不见了就把描边一起关掉，免得只剩一圈白框
                boolean dim = this.fadeTicks() > 0
                        && this.tickCount > this.fadeTicks() * 7 / 10;
                if (dim != this.glowDimmed) {
                    this.glowDimmed = dim;
                    this.setGlowingTag(!dim);
                }
                if (!this.bobBaseSet) {
                    this.bobBaseY = this.getY();
                    this.bobBaseSet = true;
                }
                double bob = Math.sin(this.level().getGameTime() * 0.09D) * 0.16D;
                this.setPos(this.getX(), this.bobBaseY + bob, this.getZ());
            } else {
                this.bobBaseSet = false;
                // R1715：苏醒后描边要回来（沉睡末期为了渐隐关过）
                if (this.glowDimmed) {
                    this.glowDimmed = false;
                    this.setGlowingTag(true);
                }
            }
        }
    }

    private AngelRegistry() {
    }

    public static void register(IEventBus bus) {
        ENTITY_TYPES.register(bus);
        bus.addListener((EntityAttributeCreationEvent event) -> {
            event.put(BULLET_ANGEL.get(), EntityBulletAngel.createAttributes().build());
            // R1672 修复：盔甲架子类必须有属性表，否则 LivingEntity 构造时 supplier 为 null → 崩服。
            // R1675 修复：属性表必须给全（含 generic.scale）——只塞 MAX_HEALTH 时 LivingEntity.tick
            // 里 getScale() 查不到 scale 会抛 IllegalArgumentException，同样崩服。
            event.put(WIND_SPIRIT.get(),
                    net.minecraft.world.entity.Mob.createMobAttributes().build());
        });
    }
}
