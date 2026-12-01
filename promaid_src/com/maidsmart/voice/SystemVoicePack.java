package com.maidsmart.voice;

import com.maidsmart.memory.AiMemoryModels;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 早期内部：系统语音包——config/maid_smart/system_voice/ 下的 manifest.json + ogg 音频。
 *
 * 把"系统消息文本 → 音频"映射落盘（一次制作，永久使用），系统气泡命中后
 * 免 TTS 直接播放（不每次调用 TTS API）。格式：
 * {"entries":[
 *   {"text":"建好啦！","file":"build_done.ogg"},
 *   {"text":"材料不够","file":"no_material.ogg","mode":"contains"}
 * ]}
 * mode 省略 = exact（文本完全相等）；contains = 文本包含（按 manifest 顺序匹配）。
 * 音频文件相对 manifest 所在目录（可放子目录，file 写相对路径）。
 */
public final class SystemVoicePack {
    private static final String MANIFEST_FILE = "manifest.json";
    private static final Map<String, byte[]> BYTES_CACHE = new ConcurrentHashMap<>();

    /** manifest 条目 */
    public static class Entry {
        public String text;
        public String file;
        public String mode;
    }

    /** manifest 根 */
    public static class ManifestData {
        public List<Entry> entries;
    }

    private static volatile List<Entry> entries = Collections.emptyList();

    private SystemVoicePack() {
    }

    /** 系统语音包目录：config/maid_smart/system_voice/ */
    public static Path rootDir() {
        return net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get()
                .resolve("maid_smart").resolve("system_voice");
    }

    /** 从磁盘（重新）加载 manifest；无 manifest 时清空条目 */
    public static void reload() {
        entries = Collections.emptyList();
        BYTES_CACHE.clear();
        Path manifest = rootDir().resolve(MANIFEST_FILE);
        if (!Files.isRegularFile(manifest)) {
            return;
        }
        try {
            String json = new String(Files.readAllBytes(manifest), StandardCharsets.UTF_8);
            ManifestData data = AiMemoryModels.GSON.fromJson(json, ManifestData.class);
            List<Entry> list = new ArrayList<>();
            if (data != null && data.entries != null) {
                for (Entry e : data.entries) {
                    if (e != null && e.text != null && !e.text.isBlank() && e.file != null && !e.file.isBlank()) {
                        list.add(e);
                    }
                }
            }
            entries = list;
        } catch (Exception e) {
            entries = Collections.emptyList();
        }
    }

    /** 当前已加载映射条数（面板状态显示用） */
    public static int entryCount() {
        return entries.size();
    }

    /**
     * 匹配系统消息文本 → 命中返回 ogg 字节（惰性读取并缓存），未命中返回 null。
     * 门禁：TTS_VOICE_PACK_ENABLED 关闭时直接返回 null（走 TTS 缓存/合成）。
     */
    public static byte[] match(String text) {
        if (!com.maidsmart.config.MaidSmartConfig.TTS_VOICE_PACK_ENABLED.get()) {
            return null;
        }
        if (text == null || entries.isEmpty()) {
            return null;
        }
        String t = text.trim();
        for (Entry e : entries) {
            if (e.text == null || e.file == null) {
                continue;
            }
            boolean hit = "contains".equalsIgnoreCase(e.mode)
                    ? t.contains(e.text)
                    : t.equals(e.text);
            if (hit) {
                return bytesOf(e.file);
            }
        }
        return null;
    }

    /** 读取语音包内音频字节（惰性 + 内存缓存） */
    private static byte[] bytesOf(String file) {
        byte[] cached = BYTES_CACHE.get(file);
        if (cached != null) {
            return cached;
        }
        try {
            Path p = rootDir().resolve(file).normalize();
            if (!p.startsWith(rootDir()) || !Files.isRegularFile(p)) {
                return null;
            }
            byte[] data = Files.readAllBytes(p);
            if (data.length > 0) {
                BYTES_CACHE.put(file, data);
                return data;
            }
        } catch (Exception ignored) { com.maidsmart.diag.Diag.swallow("SystemVoicePack", ignored);
        }
        return null;
    }

    /**
     * 导入语音包（设置面板填写路径后由服务端调用）：文件夹或 .zip，拷贝
     * manifest.json + 全部 .ogg（保留相对路径）到 system_voice/ 并重载。
     * 返回给玩家的结果文本。
     */
    public static String importPack(String pathStr) {
        try {
            if (pathStr.contains("..")) {
                return "导入失败：路径不合法（包含 ..）";
            }
            Path src = Path.of(pathStr.trim());
            if (!Files.exists(src)) {
                return "导入失败：路径不存在（" + pathStr + "）";
            }
            Path dir = rootDir();
            Files.createDirectories(dir);
            int copied = 0;
            boolean manifestSeen = false;
            if (Files.isDirectory(src)) {
                // 包内常见多一层目录：以 manifest.json 所在目录为基准整体摊平
                Path baseDir = findManifestDir(src);
                try (java.util.stream.Stream<Path> walk = Files.walk(src)) {
                    for (Path p : (Iterable<Path>) walk::iterator) {
                        if (Files.isRegularFile(p) && isPackFile(p.getFileName().toString())) {
                            Path rel = baseDir != null ? baseDir.relativize(p) : src.relativize(p);
                            Path out = dir.resolve(rel.toString()).normalize();
                            if (out.startsWith(dir) && copyInto(p, out)) {
                                copied++;
                                manifestSeen |= MANIFEST_FILE.equalsIgnoreCase(p.getFileName().toString());
                            }
                        }
                    }
                }
            } else if (pathStr.trim().toLowerCase(Locale.ROOT).endsWith(".zip")) {
                try (java.util.zip.ZipFile zip = new java.util.zip.ZipFile(src.toFile())) {
                    String prefix = zipManifestPrefix(zip);
                    java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zip.entries();
                    while (en.hasMoreElements()) {
                        java.util.zip.ZipEntry ze = en.nextElement();
                        if (ze.isDirectory()) {
                            continue;
                        }
                        String name = ze.getName();
                        if (!name.startsWith(prefix)) {
                            continue; // 只认 manifest 所在那一层
                        }
                        String rel = name.substring(prefix.length());
                        int slash = rel.lastIndexOf('/');
                        String base = slash >= 0 ? rel.substring(slash + 1) : rel;
                        if (rel.isEmpty() || !isPackFile(base)) {
                            continue;
                        }
                        Path out = dir.resolve(rel.replace('/', java.io.File.separatorChar)).normalize();
                        if (!out.startsWith(dir)) {
                            continue; // zip-slip 防护
                        }
                        Files.createDirectories(out.getParent());
                        try (java.io.InputStream in = zip.getInputStream(ze)) {
                            Files.copy(in, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        }
                        copied++;
                        manifestSeen |= MANIFEST_FILE.equalsIgnoreCase(base);
                    }
                }
            } else {
                return "导入失败：路径必须是文件夹或 .zip 文件（" + pathStr + "）";
            }
            reload();
            if (!manifestSeen) {
                return "导入没有找到 manifest.json：复制了 " + copied + " 个文件，但语音包必须带一个"
                        + " manifest.json（文本→ogg 映射）。请确认它是包根目录（或包内那层目录）里的文件。";
            }
            if (entryCount() == 0) {
                return "已复制 " + copied + " 个文件，但 manifest.json 里没有可用条目（需要 text 与 file"
                        + " 都非空）。看看是不是 JSON 格式写错了。";
            }
            return "语音包导入完成：复制 " + copied + " 个文件（manifest + ogg），当前已加载 "
                    + entryCount() + " 条文本映射。";
        } catch (Exception e) {
             com.maidsmart.diag.Diag.swallow("SystemVoicePack", e); return "语音包导入失败：" + e.getClass().getSimpleName() + " " + e.getMessage();
        }
    }

    /** 文件夹导入：找 manifest.json 所在目录（没有就返回 null，按原样复制）。 */
    private static Path findManifestDir(Path src) {
        try (java.util.stream.Stream<Path> walk = Files.walk(src)) {
            return walk.filter(Files::isRegularFile)
                    .filter(p -> MANIFEST_FILE.equalsIgnoreCase(p.getFileName().toString()))
                    .min(java.util.Comparator.comparingInt(p -> src.relativize(p).getNameCount()))
                    .map(Path::getParent)
                    .orElse(null);
        } catch (Exception ignored) {
            com.maidsmart.diag.Diag.swallow("SystemVoicePack", ignored);
            return null;
        }
    }

    /** zip 导入：找最浅的那个 manifest.json，返回它所在条目的前缀（含结尾斜杠）。 */
    private static String zipManifestPrefix(java.util.zip.ZipFile zip) {
        String best = "";
        int bestDepth = Integer.MAX_VALUE;
        java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zip.entries();
        while (en.hasMoreElements()) {
            java.util.zip.ZipEntry ze = en.nextElement();
            if (ze.isDirectory()) {
                continue;
            }
            String name = ze.getName();
            int slash = name.lastIndexOf('/');
            String base = slash >= 0 ? name.substring(slash + 1) : name;
            if (!MANIFEST_FILE.equalsIgnoreCase(base)) {
                continue;
            }
            String prefix = slash >= 0 ? name.substring(0, slash + 1) : "";
            if (prefix.length() < bestDepth) {
                bestDepth = prefix.length();
                best = prefix;
            }
        }
        return best;
    }

    /** 复制一个文件到 out（父目录不存在就建）。 */
    private static boolean copyInto(Path from, Path out) {
        try {
            Files.createDirectories(out.getParent());
            Files.copy(from, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Exception ignored) {
            com.maidsmart.diag.Diag.swallow("SystemVoicePack", ignored);
            return false;
        }
    }

    private static boolean isPackFile(String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return MANIFEST_FILE.equalsIgnoreCase(lower) || lower.endsWith(".ogg");
    }
}
