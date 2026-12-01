package com.maidsmart.dialogue;

import com.github.tartaricacid.touhoulittlemaid.ai.manager.entity.ChatClientInfo;
import com.github.tartaricacid.touhoulittlemaid.entity.passive.EntityMaid;
import com.maidsmart.config.MaidSmartConfig;

import java.util.Collections;
import java.util.List;

/**
 * 早期内部：对话语言强制——原版 女仆框架 每次对话把 chatLanguage = 客户端游戏语言
 *（MaidAIChatManager.tryToChat），系统提示词按 ${chat_language} 要求 LLM 输出
 *（"突然全是日语"根因在此：客户端语言/女仆 ChatLanguage 是日语）。
 * 配置 dialogue.outputLanguage 非空时强制该语言；留空/auto = 跟随玩家客户端语言（默认）。
 *
 * 早期内部【专用服务器崩溃修复】：不再调用 女仆框架 的 ChatClientInfo.fromMaid(女仆基类)——
 * 该方法标注 @OnlyIn(Dist.CLIENT)（内部用 Minecraft.getInstance() 读客户端语言、
 * CustomPackLoader.MAID_MODELS 读模型描述），Forge 专用服务器加载 女仆框架 时会被
 * RuntimeDistCleaner 直接剥离 → 服务端调用即 NoSuchMethodError → 服务器 tick 崩溃
 *（反馈服崩报告实证：ChatInfoUtil.fromMaid ← ProactiveDialogueManager.tryScanFire）。
 * 改为服务端安全地自行构造：语言取配置（默认 zh_cn），名字取女仆实体名，描述留空。
 */
public final class ChatInfoUtil {
    /**
     * 内部触发标记：混入看到它就把这条消息按系统消息发送，且不写入主人对话历史。
     * 每次启动随机一个 UUID——固定串可能被主人输入伪造，从而冒充系统消息绕过会话记录。
     */
    private static final String INTERNAL_MARKER =
            "[promaid:internal:" + java.util.UUID.randomUUID() + "]";

    private ChatInfoUtil() {
    }

    public static String internal(String prompt) {
        return INTERNAL_MARKER + prompt;
    }

    public static boolean isInternal(String prompt) {
        return prompt != null && prompt.startsWith(INTERNAL_MARKER);
    }

    public static String stripInternal(String prompt) {
        return prompt != null && prompt.startsWith(INTERNAL_MARKER)
                ? prompt.substring(INTERNAL_MARKER.length()) : prompt;
    }

    /** 取女仆 ChatClientInfo，并按配置强制输出语言（name/description 保持原样） */
    public static ChatClientInfo fromMaid(EntityMaid maid) {
        // 【R1179】留空 / auto = 跟随客户端：用最近一次真实对话报上来的客户端语言；
        // R1636：还没见过客户端语言（纯专用服务器、无人说过话）就走空串——不硬塞中文，
        // 让 女仆框架 自己的 ${chat_language} 说话。
        String lang = com.maidsmart.dialogue.OutputLanguage.current();
        if (lang.isEmpty()) {
            // R1702：还没有客户端语言时，用 女仆框架 自己存的语言（上次真实对话写入；
            // 它自己的缺省是 en_us）——主动对话/自主决策不再落进「空语言 → 模型自由发挥中文」。
            try {
                lang = maid.getAiChatManager().getChatLanguage();
            } catch (Throwable ignored) {
                com.maidsmart.diag.Diag.swallow("ChatInfoUtil.language", ignored);
            }
        }
        String name = maid.m_7755_() != null ? maid.m_7755_().getString() : "";
        List<String> description = Collections.emptyList();
        return new ChatClientInfo(lang, name, description);
    }
}
