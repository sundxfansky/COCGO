package com.coc.suncode.jar.code.mainbase.attack

import com.coc.suncode.core.util.basic.ShowMessage
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

// Only a local instrumentation run installs this observer. It may further restrict a
// search, but never bypass a profile, screen, resource or foreground check.
internal class AttackTrace(
    val maxOpponents: Int,
    val exitOnly: Boolean = false,
    val observe: suspend (String) -> Unit
) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<AttackTrace>
}

internal suspend fun attackEvent(message: String) {
    ShowMessage.record("VillageCheck $message")
    coroutineContext[AttackTrace]?.observe?.invoke(message)
}
