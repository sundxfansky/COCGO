package com.coc.suncode.jar.code.universal.buildings

import com.coc.suncode.jar.ui.schema.Schema
import com.coc.suncode.jar.ui.schema.SettingDef

fun wallThresholdKey(base: BaseType): SettingDef = when (base) {
    BaseType.Main -> Schema.MAIN_BASE_SETTINGS.UPGRADE_WALL_THRESHOLD
    BaseType.Builder -> Schema.BUILDER_BASE_SETTINGS.BUILDER_BASE_UPGRADE_WALL_THRESHOLD
}

// Use integer arithmetic and round DOWN. A fractional wall would consume part of the reserve.
fun wallsWithinBudget(resources: Int, percent: Int, threshold: Int, cost: Int): Int {
    if (resources <= 0 || percent !in 1..100 || threshold !in 25..100 || percent <= threshold || cost <= 0) return 0
    val spendable = resources.toLong() * (percent - threshold) / percent
    return (spendable / cost).coerceAtMost(10).toInt()
}

fun workerCanBuild(info: WorkerInfo, keepOne: Boolean, isWall: Boolean): Boolean =
    info.total > 0 && info.available in 1..info.total && (isWall || !keepOne || info.available > 1)
