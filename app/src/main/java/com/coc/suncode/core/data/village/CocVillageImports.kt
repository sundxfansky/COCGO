package com.coc.suncode.core.data.village

import android.content.Context
import android.util.AtomicFile
import com.coc.suncode.core.data.cloud.CloudConfigPolicy
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonParseException
import java.io.File
import java.io.IOException

/** Manual imports live in private storage, independent of the account's automatic export. */
internal object CocVillageImports {
    private val idPattern = Regex("(?:tag-[A-Z0-9]{2,16}|data-[a-f0-9]{64})")

    @Synchronized
    fun save(context: Context, raw: String, region: String): JsonObject {
        require(region.isEmpty() || region in setOf("cn", "global")) { "游戏区服无效" }
        val snapshot = CocVillageParser.parse(raw.removePrefix("\uFEFF"))
        val id = snapshot.get("tag")?.asString?.let { "tag-${it.drop(1).uppercase()}" }
            ?: "data-${CloudConfigPolicy.digest(snapshot.toString())}"
        val directory = directory(context)
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建村庄导入目录")
        val previous = try {
            read(context, id)
        } catch (_: JsonParseException) {
            null
        }
        val file = AtomicFile(File(directory, "$id.json"))
        if (previous != null && captureTime(previous, file.baseFile.lastModified()) >
            captureTime(snapshot, System.currentTimeMillis())) {
            return meta(id, file.baseFile, previous)
        }
        val savedRegion = region.ifBlank { previous?.get("region")?.asString.orEmpty() }
        if (savedRegion.isNotBlank()) snapshot.addProperty("region", savedRegion)
        val stream = file.startWrite()
        try {
            stream.write(snapshot.toString().toByteArray(Charsets.UTF_8))
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        return meta(id, file.baseFile, snapshot)
    }

    @Synchronized
    fun list(context: Context): List<JsonObject> = directory(context).listFiles().orEmpty().mapNotNull { file ->
        val id = file.name.removeSuffix(".json")
        if (file.name != "$id.json" || !idPattern.matches(id)) return@mapNotNull null
        val snapshot = try {
            read(context, id)
        } catch (_: IOException) {
            null
        } catch (_: JsonParseException) {
            null
        }
        meta(id, file, snapshot)
    }

    @Synchronized
    fun read(context: Context, id: String): JsonObject? {
        require(idPattern.matches(id)) { "村庄记录标识无效" }
        val file = File(directory(context), "$id.json")
        if (!file.exists()) return null
        return AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use { JsonParser.parseReader(it).asJsonObject }
    }

    private fun directory(context: Context) = File(context.filesDir, "village-imports")

    private fun captureTime(snapshot: JsonObject, fallback: Long) =
        snapshot.get("timestamp")?.asLong?.times(1000) ?: fallback

    private fun meta(id: String, file: File, snapshot: JsonObject?) = JsonObject().apply {
        addProperty("importId", id)
        addProperty("updatedAt", file.lastModified())
        if (id.startsWith("tag-")) addProperty("tag", "#${id.removePrefix("tag-")}")
        snapshot?.let {
            it.get("region")?.let { region -> add("region", region) }
            addVillageSummary(it)
        }
    }
}
