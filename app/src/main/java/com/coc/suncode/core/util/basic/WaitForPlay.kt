package com.coc.suncode.core.util.basic

import com.coc.suncode.core.data.database.GlobalVars
import com.coc.suncode.core.util.exit.AppExitHelper
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Allows the host's explicit account switch to finish its game interaction while playback is paused. */
internal object AccountSwitchInteraction : AbstractCoroutineContextElement(Key) {
    object Key : CoroutineContext.Key<AccountSwitchInteraction>
}

/** Suspends until the script is playing.
 * Exits the app if paused for more than 5 minutes.
 */
suspend fun waitForPlay() {
    if (GlobalVars.isPlaying.value ||
        (GlobalVars.isSwitchingAccount && currentCoroutineContext()[AccountSwitchInteraction.Key] != null)) return
    ShowMessage("当前已暂停\n为节省资源占用，暂停5分钟后会自动退出。")
    val startTime = System.currentTimeMillis()

    while (!GlobalVars.isPlaying.value) {
        delay(1000)

        // Exit the app if paused for more than 5 minutes
        if (System.currentTimeMillis() - startTime >= 5 * 60_000L) {
            val ctx = ShowMessage.getContext()
            if (ctx != null) {
                AppExitHelper.exitApplication(ctx)
            }
            return
        }
    }
}
