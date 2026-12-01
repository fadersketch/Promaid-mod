package com.maidsmart.mixin;

import com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleManager;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * 早期内部：气泡限频与优先级——每只女仆 5 秒内最多 1 个对话气泡：
 * - 不再"一直弹个不停"（思念气泡/状态播报/缺料提示全部受此约束，偶尔弹）
 * - 已有气泡时新气泡被压下去（5 秒窗口内丢弃 = 最低优先级效果）
 * 早期内部：通过限频的气泡内容同步显示到主人聊天框（可细看）；
 * 仅显示，不记录进女仆记忆系统。
 */
@Mixin(ChatBubbleManager.class)
public abstract class ChatBubbleLimitMixin {
    /** 早期内部：读配置面板（misc.bubbleLimitMs）
     *  早期内部：去掉误用的 @Shadow（私有静态方法不需要 shadow，且无 refmap 时
     *  shadow 声明若目标类无对应成员会定位失败） */
    private static long bubbleLimitMs() {
        return com.maidsmart.config.MaidSmartConfig.MISC_BUBBLE_LIMIT_MS.get();
    }


    /** 早期内部：@Shadow 取回目标类 ChatBubbleManager 的 `maid` 字段——旧版声明了
     *  同名实例字段但从未赋值（恒 null）→ "非工头建造女仆气泡静默"与"气泡同步到
     *  主人聊天框"两个功能一直是死代码。目标类字段存在（dev 名 `maid`），直接 shadow。 */
    @Shadow
    private EntityMaid maid;

    /** 每只女仆（ChatBubbleManager 实例）上次气泡时间 */
    private static final java.util.Map<Object, Long> LAST_BUBBLE = new java.util.WeakHashMap<>();

    @Inject(method = "addTextChatBubble", at = @At("HEAD"), cancellable = true)
    private void maidSmartBubbleLimit(String text, CallbackInfoReturnable<Long> cir) {
        // 【R1188】称呼替换只在这一条通道做：气泡、聊天框同步、TTS 三处共用同一个
        // 已替换的文本。系统提示不再全局替换（见 PromaidI18n.tr），所以玩家改称呼
        // 只影响"女仆说的话"，不会把面板/系统提示里的「主人」一起改掉。
        text = com.maidsmart.dialogue.CustomDialogue.applyAddress(text);
        // 【R1109】气泡与系统消息总开关：关掉 = 整条提示链静默（不弹气泡、不同步聊天框、不朗读）
        if (!com.maidsmart.config.MaidSmartConfig.MISC_PROMAID_HINTS.get()) {
            cir.setReturnValue(-1L);
            return;
        }
        // 早期内部四百二十九：睡觉中不弹任何系统气泡（连带不同步聊天框、不朗读语音）
        if (this.maid != null && this.maid.m_5803_()) {
            cir.setReturnValue(-1L);
            return;
        }
        // 早期内部二百七十四（反馈："建造模式屏蔽除了建造以外的其他所有系统信息
        // 系统消息及气泡"）：建造女仆的非建造来源气泡全部静默——调用栈判定来源
        // （com.maidsmart.build 包 = 建造系统）；"建好啦"完成汇报在建造包内，放行。
        if (this.maid != null && com.maidsmart.combat.BuildShieldGuard.shouldMute(this.maid)) {
            cir.setReturnValue(-1L);
            return;
        }
        // 早期内部：完成汇报（"建好啦"）——放行静默与限频（多女仆时第一个完成的女仆
        // 可能是非工头；且完成瞬间工头可能刚发过其他气泡），保证玩家一定收到汇报
        boolean completeReport = text != null && text.startsWith("建好啦");
        // 【R1149】叫醒台词：一次性交互，必须每次都能弹（玩家右击一次就该看到一次），
        // 不能被 5 秒限频吞掉；语音由 MaidWakeHandler 直接发，不再走下面的 speak。
        boolean wakeComplaint = com.maidsmart.task.MaidWakeHandler.COMPLAINT.equals(text);
        if (!completeReport
                && this.maid != null
                && com.maidsmart.build.BlueprintBuildExecutor.isBuildingTask(this.maid)
                && !com.maidsmart.build.BuildPlan.isForeman(this.maid)) {
            cir.setReturnValue(-1L);
            return;
        }
        if (!completeReport && !wakeComplaint) {
            long now = System.currentTimeMillis();
            Long last = LAST_BUBBLE.get(this);
            if (last != null && now - last < bubbleLimitMs()) {
                cir.setReturnValue(-1L); // 5 秒内不重复弹（偶尔弹，不吵闹）
                return;
            }
            LAST_BUBBLE.put(this, now);
        }
        // 早期内部：系统消息朗读——通过限频的真实气泡汇入 TTS
        //（①系统语音包命中 ②语音缓存命中 ③女仆框架 TTS 合成；详细门禁见 SystemTTSManager）
        if (this.maid != null && !wakeComplaint) {
            com.maidsmart.voice.SystemTTSManager.speak(this.maid, text);
        }
        // 早期内部：气泡内容同步到主人聊天框（可细看；不进女仆记忆）
        // 早期内部：敌袭状态特殊颜色——周围 12 格有存活敌对生物时，气泡以
        // 红色 §c + [警示] 前缀同步（"危险提示"该醒目）
        // 早期内部：所有女仆【系统对话】（addTextChatBubble = 感知/工作/自保/投喂/
        // 建好啦等全部规则气泡 + 女仆框架 内建气泡）统一粉色 §d（早期内部六百六十九 玩家要求：
        // "有语音的文本能不用蓝色，而用粉色字来代替吗"——这条通道正是全部会送去 TTS 的文本）
        // ——区别于 LLM 主动对话
        // 的 女仆框架 原生灰色 `<名字> 文本`（addLLMChatText 独立方法，mixin 不拦截）
        if (this.maid != null
                && this.maid.m_269323_() instanceof net.minecraft.server.level.ServerPlayer owner) {
            boolean danger = com.maidsmart.dialogue.PerceptionManager.dangerActive(this.maid)
                    && !isCalmBubble(text);
            // 早期内部 R948：名字单独成段。旧版把「§d[名字] §d台词」拼成一整个字面量，
            // 客户端逐串翻译时会被"名字里有汉字"的硬守卫整句放弃（玩家给女仆起的名字
            // 不在词条表里，且不翻译）→ 台词那半边的英文也一起没了。拆段后只有台词
            // 那段去查词条表（PromaidI18n 已支持逐段翻译）。
            // 早期内部九百九十四【整行粉色】：§ 颜色码只在单个字面量内部生效、不跨组件边界——
            // 拆段后只有开头的「[」被染粉（反馈"只有第1个[是粉色的"）。现在每段各带
            // 一段 ChatFormatting 样式（组件级），整行颜色不再依赖字面量里的 §。
            net.minecraft.ChatFormatting col = danger
                    ? net.minecraft.ChatFormatting.RED : net.minecraft.ChatFormatting.LIGHT_PURPLE;
            net.minecraft.network.chat.MutableComponent line =
                    net.minecraft.network.chat.Component.m_237119_()
                            .m_7220_(net.minecraft.network.chat.Component.m_237113_(
                                    danger ? "[\u8b66\u793a][" : "[").m_130940_(col))
                            .m_7220_(net.minecraft.network.chat.Component.m_237113_(
                                    this.maid.m_5446_().getString()).m_130940_(col))
                            .m_7220_(net.minecraft.network.chat.Component.m_237113_(
                                    "] ").m_130940_(col))
                            .m_7220_(net.minecraft.network.chat.Component.m_237115_(text).m_130940_(col));
            owner.m_213846_(line);
        }
    }

    /**
     * 早期内部四百四十五：自行动作类气泡不按"敌袭警示"染红——落地水/落地雪是女仆自己的
     * 动作播报（多半发生在战斗中坠落时），染成红色 §c[警示] 会被当成威胁提示
     * （反馈：「触发了 [警示]落地水，是红色的而不是蓝色的」）。
     */
    private static boolean isCalmBubble(String text) {
        return text != null && (text.startsWith("\u843d\u5730\u6c34") || text.startsWith("\u843d\u5730\u96ea"));
    }

    /**
     * 早期内部：世界内气泡也变色——所有系统对话气泡统一粉色（敌袭红色）。
     * addTextChatBubble 内部先 addChatBubble 生成 TextChatBubbleData，这里在
     * RETURN 后取回刚加的气泡，改写文本颜色并 forceUpdateChatBubble 同步客户端。
     * LLM 主动对话（addLLMChatText）走独立方法，不受影响（世界内白/聊天框灰）。
     */
    @Inject(method = "addTextChatBubble", at = @At("RETURN"))
    private void maidSmartBubbleColor(String text, CallbackInfoReturnable<Long> cir) {
        try {
            if (this.maid == null) {
                return;
            }
            long key = cir.getReturnValue();
            if (key < 0) {
                return;
            }
            com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleManager mgr =
                    (com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.ChatBubbleManager) (Object) this;
            com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.IChatBubbleData data = mgr.getChatBubble(key);
            if (data instanceof com.github.tartaricacid.touhoulittlemaid.entity.chatbubble.implement.TextChatBubbleData t) {
                boolean danger = com.maidsmart.dialogue.PerceptionManager.dangerActive(this.maid)
                    && !isCalmBubble(text);
                // 【R1188】世界内气泡同样用替换过称呼的文本（与聊天框同步一致）
                t.setText(net.minecraft.network.chat.Component.m_237115_(
                                com.maidsmart.dialogue.CustomDialogue.applyAddress(text))
                        .m_130940_(danger
                                ? net.minecraft.ChatFormatting.RED
                                : net.minecraft.ChatFormatting.LIGHT_PURPLE));
                mgr.forceUpdateChatBubble();
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("ChatBubbleLimitMixin", ignored);
        }
    }
}
