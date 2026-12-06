package com.maidsmart.angel;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.maidsmart.tool.PromaidLog;

import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * R1807：殉道坛天使的跨存档记忆。
 *
 * <p>原来的「初见 / 再次见面」标记写在玩家存档数据里，换一个世界就全部归零。
 * 这里把相遇、召唤与切磋结果写到安装目录的 {@code config/promaid_altar_memory.json}，
 * 按玩家 UUID 记录：见面次数、召唤次数、挑战次数、玩家胜、玩家负、逃跑次数、上次见面/召唤时间。
 * 新世界第一次走到坛前、或普通天使第一次被召唤时，天使据此选择「跨世界重逢」台词。
 *
 * <p>R1834：普通天使与坛天使共用同一份玩家记忆——设定上是同一个个体，相遇次数、切磋胜负、
 * 逃跑结果对两种天使都生效。普通天使的召唤会同时计入共享的 {@code meets}（相遇次数），
 * 坛天使因此不会把「已经召唤过她」的玩家当成初见；{@code summons} 只用于普通天使自己的
 * 召唤熟度，不反过来占用坛前的首次见面语义。
 *
 * <p>文件只在初见、召唤、开战、胜负、逃跑这些低频节点写入；读失败按空记忆继续并留日志，
 * 写失败本次会话只提示一次。删除该文件即可清空所有跨存档记忆。
 */
public final class AngelAltarMemory {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final String FILE_NAME = "promaid_altar_memory.json";

    private static Data data;
    private static boolean writeWarned;

    private AngelAltarMemory() {
    }

    /** 记录前的快照——调用方用它决定这一次该说哪套台词。 */
    public static final class Snapshot {
        public static final Snapshot EMPTY = new Snapshot(0, 0, 0, 0, 0, null, 0, 0L);

        public final int meets;
        public final int duels;
        public final int wins;
        public final int losses;
        public final int flees;
        /** 最近一次切磋结果：win / flee / loss；旧记忆或从未切磋为 null。 */
        public final String last;
        /** R1834：普通天使的跨存档召唤次数与上次召唤时间。 */
        public final int summons;
        public final long lastSummon;

        Snapshot(int meets, int duels, int wins, int losses, int flees, String last,
                int summons, long lastSummon) {
            this.meets = meets;
            this.duels = duels;
            this.wins = wins;
            this.losses = losses;
            this.flees = flees;
            this.last = last;
            this.summons = summons;
            this.lastSummon = lastSummon;
        }
    }

    private static final class Entry {
        String name = "";
        int meets;
        int duels;
        int wins;
        int losses;
        int flees;
        /** 最近一次结果：win / flee / loss；旧文件缺省为 null。 */
        String last;
        /** R1834：普通天使召唤计数；与坛天使的 meets 分开。 */
        int summons;
        long lastSummon;
        long lastSeen;
    }

    private static final class Data {
        int version = 1;
        Map<String, Entry> players = new LinkedHashMap<>();
    }

    private static Path file() {
        return net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get().resolve(FILE_NAME);
    }

    private static Data data() {
        if (data != null) {
            return data;
        }
        data = new Data();
        Path path = file();
        if (!Files.isRegularFile(path)) {
            return data;
        }
        try {
            Data loaded = GSON.fromJson(Files.readString(path, StandardCharsets.UTF_8), Data.class);
            if (loaded != null) {
                if (loaded.version <= 0) {
                    loaded.version = 1;
                }
                if (loaded.players == null) {
                    loaded.players = new LinkedHashMap<>();
                }
                data = loaded;
            }
        } catch (Throwable t) {
            PromaidLog.log("殉道坛记忆", "读取 " + FILE_NAME + " 失败，按空记忆继续：" + t);
            try {
                Files.copy(path, path.resolveSibling(FILE_NAME + ".bad"),
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (Throwable copyError) {
                PromaidLog.log("殉道坛记忆", "备份损坏文件失败：" + copyError);
            }
        }
        return data;
    }

    private static Entry entry(UUID id, String name) {
        Entry entry = data().players.computeIfAbsent(id.toString(), key -> new Entry());
        if (name != null && !name.isEmpty()) {
            entry.name = name;
        }
        entry.lastSeen = System.currentTimeMillis();
        return entry;
    }

    private static Snapshot snapshotOf(Entry entry) {
        return new Snapshot(entry.meets, entry.duels, entry.wins, entry.losses,
                entry.flees, entry.last, entry.summons, entry.lastSummon);
    }

    /** 记一次坛前初见，返回记录前的状态——第一次跨世界重逢靠它判断。 */
    public static synchronized Snapshot recordMeet(UUID id, String name) {
        if (id == null) {
            return Snapshot.EMPTY;
        }
        Entry entry = entry(id, name);
        Snapshot before = snapshotOf(entry);
        entry.meets++;
        save();
        return before;
    }

    /**
     * R1834：记一次普通天使的召唤/生成问候，返回记录前状态。
     * <p>召唤同时计入共享的 {@code meets}——同一只天使在坛前也认这份相遇；
     * {@code summons} 单独累计，供普通天使自己的召唤熟度使用。
     */
    public static synchronized Snapshot recordSummon(UUID id, String name) {
        if (id == null) {
            return Snapshot.EMPTY;
        }
        Entry entry = entry(id, name);
        Snapshot before = snapshotOf(entry);
        entry.summons++;
        entry.meets++;
        entry.lastSummon = System.currentTimeMillis();
        save();
        return before;
    }

    /** 记一次玩家发起的切磋。 */
    public static synchronized void recordDuel(UUID id) {
        if (id == null) {
            return;
        }
        entry(id, null).duels++;
        save();
    }

    /** 记一次玩家击败坛天使。 */
    public static synchronized void recordWin(UUID id) {
        if (id == null) {
            return;
        }
        Entry entry = entry(id, null);
        entry.wins++;
        entry.last = "win";
        save();
    }

    /** 记一次玩家在切磋中落败（被打到 1 血、倒下或投降）。 */
    public static synchronized void recordLoss(UUID id) {
        if (id == null) {
            return;
        }
        Entry entry = entry(id, null);
        entry.losses++;
        entry.last = "loss";
        save();
    }

    /** 记一次玩家跑出殉道坛结构。 */
    public static synchronized void recordFlee(UUID id) {
        if (id == null) {
            return;
        }
        Entry entry = entry(id, null);
        entry.flees++;
        entry.last = "flee";
        save();
    }

    private static void save() {
        Path target = file();
        Path temp = target.resolveSibling(FILE_NAME + ".tmp");
        try {
            Files.createDirectories(target.getParent());
            Files.writeString(temp, GSON.toJson(data), StandardCharsets.UTF_8);
            try {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            writeWarned = false;
        } catch (Throwable t) {
            if (!writeWarned) {
                writeWarned = true;
                PromaidLog.log("殉道坛记忆", "写入 " + FILE_NAME + " 失败（本次会话只提示一次）：" + t);
            }
        }
    }
}
