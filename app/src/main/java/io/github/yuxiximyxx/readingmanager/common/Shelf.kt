package io.github.yuxiximyxx.readingmanager.common

import org.json.JSONArray
import org.json.JSONObject

/**
 * 管理器与模块之间统一的「书目 + 进度」模型（侦察报告第五节的共性结论）：
 * 进度粒度对齐到四家最小公倍数——书名/作者 + 章节序 + 章节名 + 章内偏移
 * + 最后阅读时间。第一期只有 Legado 一家供数，模型先按多来源设计，
 * [BookEntry.source] 标来源，管理器不为未接入的来源造假数据。
 */
data class BookEntry(
    /** 来源标识：legado / qidian / qqreader / fanqie。 */
    val source: String,
    /** 来源内的稳定主键（Legado 为 bookUrl）。 */
    val bookKey: String,
    val name: String,
    val author: String,
    val coverUrl: String,
    /** 当前读到的章节序（0 起）。 */
    val chapterIndex: Int,
    /** 当前章节名。 */
    val chapterTitle: String,
    /** 章内偏移（Legado 为首行字符索引；无此粒度的来源填 0）。 */
    val chapterPos: Int,
    /** 总章数，0 = 未知。 */
    val totalChapters: Int,
    /** 最新连载章名，可空。 */
    val latestChapterTitle: String,
    /** 最后阅读时间（epoch 毫秒），列表按它倒序。 */
    val lastReadTime: Long,
    /** 来源内的出处说明（Legado 为书源名），可空。 */
    val originName: String,
)

/** 书架分组（管理器侧筛选）：全部 / 在读 / 已读 / 未读。 */
enum class ReadGroup(val label: String) {
    ALL("全部"),
    READING("在读"),
    FINISHED("已读"),
    UNREAD("未读"),
}

/**
 * 分组判据（来源无关，只用统一进度字段，任何来源接入后同一套）：
 * - 未读：从未打开——章节序与章内位置均为 0；
 * - 已读：总章数已知（>0）且已读到最后一章（章节序 ≥ 总章数−1）；
 *   总章数缺失时不可判已读，落到在读；
 * - 在读：其余。
 * 未读优先于已读判（全书仅一章且从未打开时算未读）。
 */
fun BookEntry.readGroup(): ReadGroup = when {
    chapterIndex <= 0 && chapterPos <= 0 -> ReadGroup.UNREAD
    totalChapters > 0 && chapterIndex >= totalChapters - 1 -> ReadGroup.FINISHED
    else -> ReadGroup.READING
}

/** 一次书架快照：模块抓取后整份写入通道文件，管理器整份读。 */
data class ShelfSnapshot(
    val source: String,
    val packageName: String,
    val syncedAt: Long,
    val books: List<BookEntry>,
) {
    fun toJson(): JSONObject {
        val arr = JSONArray()
        for (b in books) {
            arr.put(
                JSONObject()
                    .put("source", b.source)
                    .put("bookKey", b.bookKey)
                    .put("name", b.name)
                    .put("author", b.author)
                    .put("coverUrl", b.coverUrl)
                    .put("chapterIndex", b.chapterIndex)
                    .put("chapterTitle", b.chapterTitle)
                    .put("chapterPos", b.chapterPos)
                    .put("totalChapters", b.totalChapters)
                    .put("latestChapterTitle", b.latestChapterTitle)
                    .put("lastReadTime", b.lastReadTime)
                    .put("originName", b.originName),
            )
        }
        return JSONObject()
            .put("version", 1)
            .put("source", source)
            .put("package", packageName)
            .put("syncedAt", syncedAt)
            .put("books", arr)
    }

    companion object {
        fun fromJson(json: JSONObject): ShelfSnapshot {
            val arr = json.optJSONArray("books") ?: JSONArray()
            val books = ArrayList<BookEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                books += BookEntry(
                    source = o.optString("source"),
                    bookKey = o.optString("bookKey"),
                    name = o.optString("name"),
                    author = o.optString("author"),
                    coverUrl = o.optString("coverUrl"),
                    chapterIndex = o.optInt("chapterIndex"),
                    chapterTitle = o.optString("chapterTitle"),
                    chapterPos = o.optInt("chapterPos"),
                    totalChapters = o.optInt("totalChapters"),
                    latestChapterTitle = o.optString("latestChapterTitle"),
                    lastReadTime = o.optLong("lastReadTime"),
                    originName = o.optString("originName"),
                )
            }
            return ShelfSnapshot(
                source = json.optString("source"),
                packageName = json.optString("package"),
                syncedAt = json.optLong("syncedAt"),
                books = books,
            )
        }
    }
}

/**
 * 打开指令：管理器点书后写入通道，模块在宿主进程内消费。
 * 语义是「打开到记录的这一章」——记录来自宿主自己的进度存储
 * （抓取是单向真相源），模块执行时只把该进度落回宿主存储再拉
 * 阅读页，不篡改成别的值。
 */
data class OpenCommand(
    val source: String,
    val bookKey: String,
    val chapterIndex: Int,
    val chapterPos: Int,
    val nonce: String,
    val ts: Long,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("version", 1)
        .put("source", source)
        .put("bookKey", bookKey)
        .put("chapterIndex", chapterIndex)
        .put("chapterPos", chapterPos)
        .put("nonce", nonce)
        .put("ts", ts)

    companion object {
        fun fromJson(json: JSONObject): OpenCommand = OpenCommand(
            source = json.optString("source"),
            bookKey = json.optString("bookKey"),
            chapterIndex = json.optInt("chapterIndex"),
            chapterPos = json.optInt("chapterPos"),
            nonce = json.optString("nonce"),
            ts = json.optLong("ts"),
        )
    }
}
