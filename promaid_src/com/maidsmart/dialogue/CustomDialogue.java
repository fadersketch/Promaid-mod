package com.maidsmart.dialogue;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 【R1179】自定义对话（客户端）：把本模组的系统文本换成玩家自己的说法。
 *
 * <ul>
 *   <li><b>称呼</b>：配置 {@code dialogue.address}（默认「主人」）——显示时把整串里的
 *       「主人」/「Master」/「master」换成它，中英文两个方向都覆盖；</li>
 *   <li><b>深度自定义</b>：{@code config/promaid-dialogue.json} 里逐条重写——键是**原文**
 *       （中文原串，也就是 i18n 表的键），值是玩家写的替换文本。命中就原样显示（不再走
 *       英文翻译），没命中就照旧翻译。</li>
 * </ul>
 *
 * <p>纯客户端：服务端照旧发中文，每个玩家各自替换。应用点在 {@link com.maidsmart.i18n.PromaidI18n}
 * 的两个出口（聊天栏注入 + GUI 绘制/字体度量），所以系统消息、气泡、手册一起生效。
 */
public final class CustomDialogue {

    /** 客户端配置文件（游戏目录/config/）。 */
    private static final String FILE = "promaid-dialogue.json";

    private static final Map<String, String> OVERRIDES = new LinkedHashMap<>();

    /** 女仆气泡台词表（jar 内 voice/manifest.json，和语音包同一份真源）。 */
    private static final List<String> BUBBLES = new ArrayList<>();

    /** manifest 里标了 contains 的整句：允许作为子串出现在更长的动态气泡里。 */
    private static final List<String> CONTAINS = new ArrayList<>();

    private static volatile boolean bubblesLoaded = false;

    /** 运行时见过的原文（给面板"列出全部系统对话"兜底——i18n 表里没有的拼接串也能出现在列表里）。 */
    private static final Set<String> SEEN = Collections.synchronizedSet(new TreeSet<>());

    private static volatile boolean loaded = false;

    private CustomDialogue() {
    }

    /* ---------------- 称呼 ---------------- */

    /** 当前称呼（配置为空 → 主人）。 */
    public static String address() {
        try {
            String a = com.maidsmart.config.MaidSmartConfig.DIALOGUE_ADDRESS.get();
            return a == null || a.isBlank() ? "主人" : a.trim();
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CustomDialogue", ignored);
            return "主人";
        }
    }

    /** 把称呼替换进一条已经（或不需要）翻译的文本。 */
    public static String applyAddress(String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        String a = address();
        if ("主人".equals(a)) {
            return text;
        }
        String out = text.replace("主人", a);
        out = out.replace("Master", a);
        out = out.replace("master", a);
        return out;
    }

    /* ---------------- 逐条重写 ---------------- */

    /** 这条原文有没有玩家自定义？没有 → null。 */
    public static String overrideFor(String original) {
        if (original == null || original.isEmpty()) {
            return null;
        }
        load();
        if (OVERRIDES.isEmpty()) {
            return null;
        }
        String v = OVERRIDES.get(original);
        if (v != null && !v.isEmpty()) {
            return v;
        }
        // manifest 里标了 contains 的整句可能只是动态气泡的一段（例如「好，我这就去」+任务名）。
        // 从长到短匹配，命中就把这一段换成玩家写的版本，动态尾巴保留。
        loadBubbles();
        for (String frag : CONTAINS) {
            String custom = OVERRIDES.get(frag);
            if (custom != null && !custom.isEmpty() && original.contains(frag)) {
                return original.replace(frag, custom);
            }
        }
        return null;
    }

    /** 设置/清除一条（空串 = 恢复原样）。 */
    public static void setOverride(String original, String custom) {
        if (original == null || original.isEmpty()) {
            return;
        }
        load();
        if (custom == null || custom.trim().isEmpty()) {
            OVERRIDES.remove(original);
        } else {
            OVERRIDES.put(original, custom);
        }
    }

    /** 自定义条数（面板显示用）。 */
    public static int overrideCount() {
        load();
        return OVERRIDES.size();
    }

    /** 记一条见过的原文（有界，供深度自定义列表兜底）。 */
    public static void note(String text) {
        if (text == null || text.isEmpty() || text.length() > 400) {
            return;
        }
        if (SEEN.size() < 4000) {
            SEEN.add(text);
        }
    }

    /** 可自定义的原文列表：只列本模组女仆气泡台词（voice/manifest.json），加上玩家已存的条目。 */
    public static List<String> catalogue() {
        loadBubbles();
        LinkedHashSet<String> all = new LinkedHashSet<>(BUBBLES);
        all.addAll(OVERRIDES.keySet());
        return new ArrayList<>(all);
    }

    /** 读 voice/manifest.json：和语音包同一份真源，新增气泡必然登记在这里。 */
    private static void loadBubbles() {
        if (bubblesLoaded) {
            return;
        }
        synchronized (CustomDialogue.class) {
            if (bubblesLoaded) {
                return;
            }
            LinkedHashSet<String> texts = new LinkedHashSet<>();
            try (InputStream in = CustomDialogue.class.getResourceAsStream("/assets/promaid/voice/manifest.json")) {
                if (in != null) {
                    String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                    JsonObject root = JsonParser.parseString(json).getAsJsonObject();
                    for (JsonElement el : root.getAsJsonArray("entries")) {
                        if (el == null || !el.isJsonObject()) {
                            continue;
                        }
                        JsonObject o = el.getAsJsonObject();
                        if (!o.has("text")) {
                            continue;
                        }
                        String text = o.get("text").getAsString();
                        if (text == null || text.isBlank()) {
                            continue;
                        }
                        texts.add(text);
                        String mode = o.has("mode") ? o.get("mode").getAsString() : "exact";
                        if ("contains".equalsIgnoreCase(mode)) {
                            CONTAINS.add(text);
                        }
                    }
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CustomDialogue", ignored);
            }
            BUBBLES.addAll(texts);
            CONTAINS.sort((a, b) -> Integer.compare(b.length(), a.length()));
            bubblesLoaded = true;
        }
    }

    /* ---------------- 落盘 ---------------- */

    private static Path file() {
        try {
            return net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get().resolve(FILE);
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CustomDialogue", ignored);
            return null;
        }
    }

    private static void load() {
        if (loaded) {
            return;
        }
        synchronized (CustomDialogue.class) {
            if (loaded) {
                return;
            }
            try {
                Path f = file();
                if (f != null && Files.exists(f)) {
                    try (InputStream in = Files.newInputStream(f)) {
                        String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
                        JsonObject obj = JsonParser.parseString(json).getAsJsonObject();
                        for (Map.Entry<String, JsonElement> e : obj.entrySet()) {
                            if (e.getValue() != null && e.getValue().isJsonPrimitive()) {
                                String v = e.getValue().getAsString();
                                if (v != null && !v.isEmpty()) {
                                    OVERRIDES.put(e.getKey(), v);
                                }
                            }
                        }
                    }
                }
            } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CustomDialogue", ignored);
            }
            loaded = true;
        }
    }

    /** 保存到 config/promaid-dialogue.json。 */
    public static boolean save() {
        try {
            Path f = file();
            if (f == null) {
                return false;
            }
            Files.createDirectories(f.getParent());
            JsonObject obj = new JsonObject();
            for (Map.Entry<String, String> e : OVERRIDES.entrySet()) {
                obj.addProperty(e.getKey(), e.getValue());
            }
            String json = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create().toJson(obj);
            Files.write(f, json.getBytes(StandardCharsets.UTF_8));
            return true;
        } catch (Throwable ignored) { com.maidsmart.diag.Diag.swallow("CustomDialogue", ignored);
            return false;
        }
    }

    /** 列表过滤（不区分大小写；空查询 = 全部）。 */
    public static List<String> filter(List<String> all, String query) {
        if (query == null || query.isBlank()) {
            return all;
        }
        String q = query.trim().toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String s : all) {
            if (s.toLowerCase(Locale.ROOT).contains(q)) {
                out.add(s);
            }
        }
        return out;
    }
}
