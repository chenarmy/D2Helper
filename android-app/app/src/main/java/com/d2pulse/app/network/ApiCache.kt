package com.d2pulse.app.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * OpenDota 接口响应的本地缓存：内存 + 磁盘两级。
 *
 * - 磁盘缓存放在应用 cache 目录，进程被杀后再次打开页面可以直接读缓存，不必重新等网络。
 * - 每条记录带"新鲜截止时间"；过期后仍可读取，用于"先显示旧数据、后台刷新"以及断网兜底。
 * - 超过容量上限时按写入时间淘汰最旧的文件。
 *
 * 文件格式：首行是元信息 JSON（key / 写入时间 / 新鲜截止时间），换行之后是接口返回的原文。
 */
class ApiCache(
    private val dir: File?,
    private val json: Json,
    private val maxBytes: Long = DEFAULT_MAX_BYTES
) {
    class Entry(val key: String, val value: JsonElement, val savedAt: Long, val freshUntil: Long) {
        fun isFresh(now: Long = System.currentTimeMillis()): Boolean = now < freshUntil
    }

    private class DiskRow(val key: String, val savedAt: Long, val freshUntil: Long, val body: String)

    // 内存层只保留体积较小的热门条目（LRU）；对局详情这类大 JSON 每次从磁盘解析，避免占内存
    private val lock = Any()
    private val memory = object : LinkedHashMap<String, Entry>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Entry>?): Boolean = size > MAX_MEMORY_ENTRIES
    }
    private val bigKeys = ConcurrentHashMap.newKeySet<String>()

    suspend fun get(key: String): Entry? = withContext(Dispatchers.IO) {
        synchronized(lock) { memory[key] } ?: readFromDisk(key)?.also { remember(it) }
    }

    /** 写入缓存并返回解析后的 JSON；解析失败会抛异常，此时不写磁盘 */
    suspend fun put(key: String, body: String, freshForMs: Long, now: Long = System.currentTimeMillis()): JsonElement =
        withContext(Dispatchers.IO) {
            val value = json.parseToJsonElement(body)
            val entry = Entry(key, value, now, now + freshForMs)
            if (dir == null) {
                // 没有磁盘时内存层就是唯一存储，不再限制体积
                synchronized(lock) { memory[key] = entry }
            } else {
                writeToFile(entry, body)
            }
            value
        }

    /** 把 key 以 prefix 开头的条目标记为过期（文件保留，网络失败时仍可兜底） */
    suspend fun markStale(prefix: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        synchronized(lock) {
            memory.keys.filter { it.startsWith(prefix) }.toList().forEach { k ->
                memory[k]?.let { memory[k] = Entry(k, it.value, it.savedAt, now - 1) }
            }
        }
        val d = dir ?: return@withContext
        listCacheFiles(d).forEach { file ->
            read(file)?.let { row ->
                if (row.key.startsWith(prefix)) write(file, row.key, row.savedAt, now - 1, row.body)
            }
        }
    }

    private fun remember(entry: Entry) {
        if (dir != null && entry.key !in bigKeys) {
            synchronized(lock) { memory[entry.key] = entry }
        }
    }

    private fun fileFor(key: String): File? = dir?.let { File(it, sha256(key) + SUFFIX) }

    private fun listCacheFiles(d: File): List<File> =
        d.listFiles { f -> f.isFile && f.name.endsWith(SUFFIX) }?.toList() ?: emptyList()

    /** 读取磁盘记录；文件损坏时删除并返回 null */
    private fun read(file: File): DiskRow? = try {
        val text = file.readText()
        val nl = text.indexOf('\n')
        if (nl <= 0) {
            null
        } else {
            val header = json.parseToJsonElement(text.substring(0, nl)).jsonObject
            val key = (header["k"] as? JsonPrimitive)?.content
            if (key.isNullOrBlank()) null
            else DiskRow(
                key = key,
                savedAt = header["s"]?.jsonPrimitive?.long ?: 0L,
                freshUntil = header["f"]?.jsonPrimitive?.long ?: 0L,
                body = text.substring(nl + 1)
            )
        }
    } catch (_: Exception) {
        file.delete()
        null
    }

    private fun write(file: File, key: String, savedAt: Long, freshUntil: Long, body: String) {
        val header = buildJsonObject {
            put("k", key)
            put("s", savedAt)
            put("f", freshUntil)
        }
        // 先写临时文件再改名，避免写到一半被杀进程留下残缺文件
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(header.toString() + "\n" + body)
        if (!tmp.renameTo(file)) {
            file.delete()
            if (!tmp.renameTo(file)) tmp.delete()
        }
    }

    private fun readFromDisk(key: String): Entry? {
        val file = fileFor(key) ?: return null
        if (!file.isFile) return null
        val row = read(file) ?: return null
        if (row.key != key) {
            file.delete()
            return null
        }
        return try {
            Entry(key, json.parseToJsonElement(row.body), row.savedAt, row.freshUntil)
        } catch (_: Exception) {
            file.delete()
            null
        }
    }

    private fun writeToFile(entry: Entry, body: String) {
        val d = dir ?: return
        try {
            if (!d.exists()) d.mkdirs()
            val file = fileFor(entry.key) ?: return
            if (body.length > MAX_MEMORY_BODY_CHARS) {
                bigKeys.add(entry.key)
                synchronized(lock) { memory.remove(entry.key) }
            } else {
                synchronized(lock) { memory[entry.key] = entry }
            }
            write(file, entry.key, entry.savedAt, entry.freshUntil, body)
            trim(d)
        } catch (_: Exception) {
            // 磁盘写入失败不影响本次请求的返回
        }
    }

    private fun trim(d: File) {
        val files = listCacheFiles(d)
        var total = 0L
        files.forEach { total += it.length() }
        if (total <= maxBytes) return
        files.sortedBy { it.lastModified() }.forEach { file ->
            if (total <= maxBytes * 4 / 5) return
            val len = file.length()
            val key = read(file)?.key
            if (file.delete()) {
                total -= len
                if (key != null) synchronized(lock) { memory.remove(key) }
            }
        }
    }

    companion object {
        private const val SUFFIX = ".json"
        private const val DEFAULT_MAX_BYTES = 32L * 1024 * 1024
        private const val MAX_MEMORY_ENTRIES = 40
        private const val MAX_MEMORY_BODY_CHARS = 48 * 1024

        private fun sha256(key: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(key.toByteArray(Charsets.UTF_8))
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format("%02x", b))
            }
            return sb.toString()
        }
    }
}
