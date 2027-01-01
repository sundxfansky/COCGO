package com.coc.suncode.jar.code.universal.smalltools

import com.coc.suncode.jar.ui.schema.Schema

// Disabled tracking leaves the existing checkpoint alone, including during a manual account change.
internal suspend fun progressStart(
    range: IntRange,
    enabled: Boolean = getStaticConfig(Schema.GLOBAL_SETTINGS.RECORD_PROGRESS.key) == "1",
    read: suspend () -> String = { readMemory(StorageKeys.ACCOUNT_NUMBER) }
): Int {
    if (!enabled || range.isEmpty()) return range.first
    return read().toIntOrNull()?.takeIf { it in range } ?: range.first
}

internal suspend fun storeProgress(
    number: Int,
    enabled: Boolean = getStaticConfig(Schema.GLOBAL_SETTINGS.RECORD_PROGRESS.key) == "1",
    write: suspend (String) -> Boolean = { writeMemory(StorageKeys.ACCOUNT_NUMBER, it) }
): Boolean = !enabled || (number > 0 && write(number.toString()))
