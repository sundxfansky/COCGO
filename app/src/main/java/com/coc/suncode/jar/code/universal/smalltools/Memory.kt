package com.coc.suncode.jar.code.universal.smalltools

import com.coc.suncode.jar.ui.schema.Schema
import android.os.Environment
import com.coc.suncode.core.util.fileactions.FileHelper
import com.google.gson.JsonObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

private val sdPath = Environment.getExternalStorageDirectory().path
private val memoryPath = "$sdPath/sunFiles/memory.json"

// A single diagnostic coroutine tree can exercise the real feature without persisting
// cooldowns or thresholds, even if Android kills the instrumentation process.
internal class IsolatedProgress : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<IsolatedProgress>
    val values = ConcurrentHashMap<String, String>()
}

suspend fun readMemory(key: String): String {
    coroutineContext[IsolatedProgress]?.let { return it.values[key].orEmpty() }
    val json = FileHelper.readJson(memoryPath)
    return json?.get(key)?.asString ?: ""
}

suspend fun writeMemory(key: String, value: String): Boolean {
    coroutineContext[IsolatedProgress]?.let { it.values[key] = value; return true }
    val json = FileHelper.readJson(memoryPath) ?: JsonObject()
    json.addProperty(key, value)
    return FileHelper.writeJson(memoryPath, json.toString())
}

/**
 * Check if enough time has passed since the last recorded timestamp for the given key.
 * Returns true if the interval has elapsed (or no previous record exists), meaning the caller should proceed.
 */
suspend fun checkMemoryFile(key: String, intervalMinutes: Int): Boolean {
    if (getStaticConfig(Schema.GLOBAL_SETTINGS.DEBUG_MODE.key) == "1") return true
    val lastMinutes = readMemory(key).toLongOrNull() ?: return true
    val currentMinutes = System.currentTimeMillis() / 60_000
    return (currentMinutes - lastMinutes) >= intervalMinutes
}
