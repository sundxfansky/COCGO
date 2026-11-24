package com.coc.suncode.core.data.village

import android.os.Environment
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.util.basic.ServerShell
import com.google.gson.JsonArray
import com.google.gson.JsonObject
import com.google.gson.JsonParseException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/** Reads existing snapshots through the host's root worker, including exports from older JARs. */
internal object CocVillageExports {
    private val filename = Regex("game-(cn|global)-([1-9][0-9]{0,4})\\.json")

    private val listing = Mutex()
    private var summaries = emptyMap<Slot, JsonObject>()

    data class Slot(val region: String, val account: Int) {
        init {
            require(region in setOf("cn", "global") && account in 1..10_000) { "请选择有效的游戏账号和区服" }
        }

        fun summary(updatedAt: Long) = JsonObject().apply {
            addProperty("region", region)
            addProperty("account", account)
            addProperty("updatedAt", updatedAt)
        }
    }

    private val directory get() = "${Environment.getExternalStorageDirectory().path}/sunFiles/exports"

    suspend fun invalidate(slot: Slot) = listing.withLock {
        summaries = summaries - slot
    }

    suspend fun list(): JsonObject = listing.withLock {
        val quoted = "'" + directory.replace("'", "'\\''") + "'"
        // Enumerate only existing files so large account ranges do not require one root call per slot.
        val output = ServerShell.exec(
            "for f in $quoted/game-*.json; do if [ -f \"\$f\" ]; then stat -c '%Y %n' \"\$f\"; fi; done"
        )
        if (!output.isSuccess) throw IOException("无法读取游戏导出目录")
        val slots = buildMap {
            for (line in output.out) {
                val modified = line.substringBefore(' ').toLongOrNull() ?: continue
                val match = filename.matchEntire(line.substringAfter(' ').substringAfterLast('/')) ?: continue
                val account = match.groupValues[2].toInt()
                if (account > 10_000) continue
                val slot = Slot(match.groupValues[1], account)
                val updatedAt = modified * 1000
                // Reuse the work summary for unchanged files across page opens and refreshes.
                val cached = summaries[slot]
                val summary = if (cached?.has("work") == true && cached.get("updatedAt").asLong == updatedAt) cached
                else slot.summary(updatedAt).apply {
                    try {
                        read(slot)?.let(::addVillageSummary)
                    } catch (_: IOException) {
                        // A failed export can still be opened to see its read error.
                    } catch (_: IllegalArgumentException) {
                        // A malformed snapshot must not hide the rest of the list.
                    } catch (_: JsonParseException) {
                        // Other records remain available if an individual snapshot is unreadable.
                    }
                }
                put(slot, summary)
            }
        }
        summaries = slots
        JsonObject().apply {
            add("exports", JsonArray().apply { slots.values.forEach { add(it) } })
        }
    }

    suspend fun read(slot: Slot): JsonObject? {
        val actions = GlobalVars.serverActions ?: throw IOException("本地 Root 功能尚未就绪")
        val result = actions.sendActionSync(mapOf(
            "actionType" to "file_action",
            "subAction" to "read",
            "path" to "$directory/game-${slot.region}-${slot.account}.json"
        )) ?: throw IOException("读取游戏 JSON 超时")
        if (result.get("code")?.asString == "NOT_FOUND") return null
        if (result.get("status")?.asString != "success") throw IOException("无法读取游戏 JSON")
        return CocVillageParser.parse(result.get("data").asString)
    }
}
