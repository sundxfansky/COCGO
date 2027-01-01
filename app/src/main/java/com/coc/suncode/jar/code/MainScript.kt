package com.coc.suncode.jar.code

import com.coc.suncode.jar.features.FeatureRuntime
import android.os.SystemClock
import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.util.basic.ShowMessage
import com.coc.suncode.core.util.basic.delayWithMultiplier
import com.coc.suncode.core.util.basic.waitForPlay
import com.coc.suncode.jar.code.builderbase.playBuilderBase
import com.coc.suncode.jar.code.mainbase.playMainBase
import com.coc.suncode.jar.code.universal.GameVersion
import com.coc.suncode.jar.code.universal.InGamesVars
import com.coc.suncode.jar.code.universal.smalltools.progressStart
import com.coc.suncode.jar.code.universal.smalltools.storeProgress
import com.coc.suncode.jar.code.universal.smalltools.exportGameJson
import com.coc.suncode.jar.code.universal.smalltools.getConfigOrStop
import com.coc.suncode.core.util.fileactions.LogHelper.logAndRestart
import com.coc.suncode.jar.ui.schema.Schema
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlin.time.Duration.Companion.milliseconds


suspend fun runMainScript() {
    waitForPlay()
    FeatureRuntime.reload()
    // Login is a prerequisite; never rotate accounts or touch the game with it disabled.
    FeatureRuntime.requireLogin()
    ShowMessage("检测到设置已更新\n即将重新运行")
    delay(200.milliseconds)
    // Read hot update preference and emit signal if "OnStart" mode is selected
    val updateOption = getConfigOrStop(Schema.GLOBAL_SETTINGS.AUTO_UPDATE.key).toIntOrNull() ?: 0
    if (updateOption == 1 || updateOption == 2) {
        val deferred = CompletableDeferred<Unit>()
        GlobalVars.updateCheckSignal.tryEmit(deferred)
        deferred.await()
    }
    // 1. Initialize/update local memory state
    val isBatchCreate = getConfigOrStop(Schema.GLOBAL_SETTINGS.BATCH_CREATE_ACCOUNT.key) == "1"

    val accountTotal: Int = if (isBatchCreate) {
        getConfigOrStop(Schema.GLOBAL_SETTINGS.CREATE_END_ID.key).toIntOrNull() ?: logAndRestart("${Schema.GLOBAL_SETTINGS.CREATE_END_ID.displayName} 必须是数字，请检查配置")
    } else {
        getConfigOrStop(Schema.GLOBAL_SETTINGS.ACCOUNT_COUNT.key).toIntOrNull() ?: logAndRestart("${Schema.GLOBAL_SETTINGS.ACCOUNT_COUNT.displayName} 必须是数字，请检查配置")
    }
    // In batch-create mode, the lower bound comes from CREATE_START_ID
    val accountStart: Int = if (isBatchCreate) {
        getConfigOrStop(Schema.GLOBAL_SETTINGS.CREATE_START_ID.key).toIntOrNull() ?: logAndRestart("${Schema.GLOBAL_SETTINGS.CREATE_START_ID.displayName} 必须是数字，请检查配置")
    } else {
        1
    }

    val safeStartAccount = progressStart(accountStart..accountTotal)

    // 2. Find the first enabled account starting from the saved position, wrapping around
    val initialSearchOrder = (safeStartAccount..accountTotal) + (accountStart until safeStartAccount)
    val activeAccount = findAndActivateAccount(initialSearchOrder, isBatchCreate) ?: return
    // 3. Execute main logic loop
    InGamesVars.currentAccountNumber = activeAccount
    // In batch-create mode, force GLOBAL version for all accounts
    InGamesVars.currentGameVersion = if (isBatchCreate) {
        GameVersion.GLOBAL
    } else {
        GameVersion.fromId(
            getConfigOrStop("${Schema.ACCOUNT_SETTINGS.GAME_VERSION.key}${InGamesVars.currentAccountNumber}").toIntOrNull() ?: logAndRestart("${Schema.ACCOUNT_SETTINGS.GAME_VERSION.displayName} 必须是数字，请检查配置")
        )
    }
    InGamesVars.adTime = 10.coerceAtLeast(accountTotal * 8)
    FeatureRuntime.run("account_create", "create")//Create all needed accounts first.
    // Track elapsed time for periodic hot update checks (updateOption 2)
    var lastUpdateCheckTime = System.currentTimeMillis()
    var nextUpdateInterval = (2 * 3600_000L) + (Math.random() * 3600_000L).toLong()
    var exportAfterSwitch = false
    while (currentCoroutineContext().isActive) {
        FeatureRuntime.requireLogin()
//        runTestCode()

        // Use labeled block to skip remaining steps on failure
        run stepBlock@{
            if (!FeatureRuntime.run("login", "prepare")) {
                // Avoid a tight retry loop when the only selected archive is missing.
                if (!isBatchCreate && (accountStart..accountTotal).none { number ->
                        number != InGamesVars.currentAccountNumber &&
                            getConfigOrStop("${Schema.ACCOUNT_SETTINGS.ISOPEN.key}$number") == "1"
                    }) {
                    GlobalVars.isPlaying.value = false
                    ShowMessage("账号${InGamesVars.currentAccountNumber}登录准备失败，已暂停，请检查登录方式或存档", false)
                    waitForPlay()
                } else delayWithMultiplier(2000)
                return@stepBlock
            }

            if (!FeatureRuntime.run("login", "enter")) {
                ShowMessage("进入游戏失败")
                return@stepBlock
            }

            val switched = exportAfterSwitch
            exportAfterSwitch = false
            if (!exportGameJson(afterSwitch = switched)) return@stepBlock

            if (!playBuilderBase()) {
                ShowMessage("夜世界流程中断，已跳过本轮剩余步骤")
                return@stepBlock
            }
            if (!GlobalVars.isPlaying.value) return@stepBlock
            if (!playMainBase()) {
                ShowMessage("主世界流程中断，已跳过本轮剩余步骤")
                return@stepBlock
            }
        }
        // Never rotate accounts after an explicit pause or a battle encountered outside the attack step.
        if (!GlobalVars.isPlaying.value) {
            waitForPlay()
            if (!GlobalVars.isPlaying.value) return
            continue
        }
        // Circularly search for the next enabled account, wrapping back to currentAccountNumber (inclusive)
        // Emit hot update signal at safe point, throttled to once every 2-3 hours randomly
        if (updateOption == 2 && System.currentTimeMillis() - lastUpdateCheckTime >= nextUpdateInterval) {
            val deferred = CompletableDeferred<Unit>()
            GlobalVars.updateCheckSignal.tryEmit(deferred)
            deferred.await()
            lastUpdateCheckTime = System.currentTimeMillis()
            nextUpdateInterval = (2 * 3600_000L) + (Math.random() * 3600_000L).toLong()
        }
        val searchOrder = ((InGamesVars.currentAccountNumber + 1)..accountTotal) + (accountStart..InGamesVars.currentAccountNumber)
        val nextAccount = findAndActivateAccount(searchOrder, isBatchCreate) ?: return

        val previousAccount = InGamesVars.currentGameVersion to InGamesVars.currentAccountNumber
        InGamesVars.currentAccountNumber = nextAccount
        if (!storeProgress(nextAccount)) ShowMessage.record("AccountCheck stage=checkpoint result=failed")
        // In batch-create mode, force GLOBAL version for all accounts
        InGamesVars.currentGameVersion = if (isBatchCreate) {
            GameVersion.GLOBAL
        } else {
            GameVersion.fromId(
                getConfigOrStop("${Schema.ACCOUNT_SETTINGS.GAME_VERSION.key}${InGamesVars.currentAccountNumber}").toIntOrNull()
                    ?: logAndRestart("${Schema.ACCOUNT_SETTINGS.GAME_VERSION.displayName} 必须是数字，请检查配置")
            )
        }
        exportAfterSwitch = exportAfterSwitch || previousAccount != (InGamesVars.currentGameVersion to nextAccount)
    }
}

private suspend fun runTestCode() {
    while (true) {
        FeatureRuntime.run("heroes", "upgrade")
//        ShowMessage(findMultiColors(MyColors.ElectroOwl).toString())
        delay(1000000)
    }
}

/**
 * Searches [searchOrder] for the first enabled account.
 * When [skipIsOpenCheck] is true, all accounts are treated as active (used for batch-create mode).
 * If none is found, loops showing a message until the coroutine is canceled,
 * then returns null — the caller should return immediately on null.
 */
private suspend fun findAndActivateAccount(
    searchOrder: Iterable<Int>, skipIsOpenCheck: Boolean = false
): Int? {
    val order = searchOrder.toList()
    while (currentCoroutineContext().isActive) {
        waitForPlay()
        // Re-evaluate eligibility after each countdown tick without changing the circular order.
        val enabled = order.filter { id ->
            skipIsOpenCheck || getConfigOrStop("${Schema.ACCOUNT_SETTINGS.ISOPEN.key}$id") == "1"
        }
        val nowMillis = SystemClock.elapsedRealtime()
        InGamesVars.accountCooldownTracker.findAvailableAccount(enabled, nowMillis)?.let { return it }
        if (enabled.isEmpty()) {
            ShowMessage("当前未开启任何账号\n请勾选要开启的账号。")
            delay(2500)
        } else {
            val waitMillis = InGamesVars.accountCooldownTracker.shortestRemainingMillis(enabled, nowMillis) ?: continue
            val seconds = (waitMillis + 999L) / 1000L
            ShowMessage("所有启用账号均在顶号冷却中，${seconds / 60}分${seconds % 60}秒后继续")
            delay(minOf(1000L, waitMillis))
        }
    }
    return null
}

