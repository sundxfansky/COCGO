package com.coc.suncode.jar.code.universal

import com.coc.suncode.jar.code.universal.smalltools.ConnectionAction
import com.coc.suncode.jar.code.universal.smalltools.ConnectionPrompt
import com.coc.suncode.jar.code.universal.smalltools.classifyConnection
import com.coc.suncode.jar.code.universal.smalltools.connectionAction
import com.coc.suncode.jar.code.universal.smalltools.sendConnectionAction
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class ConnectionActionTest {
    @Test fun idleAndNetworkNeverSelectAnotherAccount() {
        val idle = classifyConnection("还在吗？", "因为太久没有进行操作，您已断开连接。", "重新载入游戏")
        assertEquals(ConnectionPrompt.IDLE, idle)
        for (value in listOf("0", "1", "2", "invalid")) {
            assertEquals(ConnectionAction.RELOAD_IDLE, connectionAction(idle, value))
            assertEquals(ConnectionAction.RETRY, connectionAction(classifyConnection("", "", " 重试 "), value))
        }
        assertEquals(ConnectionPrompt.UNCONFIRMED, classifyConnection("还在吗？", "", "重新载入游戏"))
        assertEquals(ConnectionPrompt.UNCONFIRMED, classifyConnection("", "", "确定"))
    }

    @Test fun takeoverUsesConfiguredPolicy() {
        val prompt = classifyConnection("断开连接", "您的村庄已在另一台设备上登录", "重新载入游戏")
        assertEquals(ConnectionPrompt.TAKEOVER, prompt)
        assertEquals(ConnectionAction.RELOAD_ACCOUNT, connectionAction(prompt, "0"))
        assertEquals(ConnectionAction.COOLDOWN, connectionAction(prompt, "1"))
        assertEquals(ConnectionAction.WAIT, connectionAction(prompt, "2"))
        assertEquals(ConnectionAction.WAIT, connectionAction(prompt, "unknown"))
        assertEquals(ConnectionAction.WAIT, connectionAction(ConnectionPrompt.UNCONFIRMED, "0"))
    }

    @Test fun staleOrBackgroundPromptNeverReceivesTouches() = runBlocking {
        val taps = mutableListOf<Pair<Int, Int>>()
        for (prompt in ConnectionPrompt.entries) for (option in listOf("0", "1", "2")) {
            val action = connectionAction(prompt, option)
            assertFalse(sendConnectionAction(prompt, action, { false }, { true }) { x, y -> taps += x to y })
            assertFalse(sendConnectionAction(prompt, action, { true }, { false }) { x, y -> taps += x to y })
        }
        assertEquals(0, taps.size)
        for (prompt in listOf(ConnectionPrompt.IDLE, ConnectionPrompt.RETRY, ConnectionPrompt.TAKEOVER,
            ConnectionPrompt.UNCONFIRMED, ConnectionPrompt.NONE)) {
            sendConnectionAction(prompt, connectionAction(prompt, "0"), { true }, { true }) { x, y -> taps += x to y }
        }
        assertEquals(listOf(380 to 464, 336 to 458, 379 to 458), taps)
    }
}
