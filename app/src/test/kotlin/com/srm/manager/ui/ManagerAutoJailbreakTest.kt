package com.srm.manager.ui

import android.os.Looper
import com.srm.manager.ManagerController
import com.srm.manager.data.CommandResult
import com.srm.manager.data.ManagerRepository
import com.srm.manager.data.SrmGateway
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Jailbreak mode is needed for modules. After a live root session and the
 * manager session are ready, refresh activates it once per session when the
 * automatic option is on, and never when the user turns the option off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class ManagerAutoJailbreakTest {
    private class FakeGateway : SrmGateway {
        override val available = true
        val jailbreakCalls = mutableListOf<String>()
        var jailbreakActive = false
        private var opened = false

        override suspend fun srm(session: Long?, vararg args: String): CommandResult {
            val op = args.firstOrNull().orEmpty()
            if (op == "jailbreak") {
                jailbreakCalls += args.drop(1).joinToString(" ")
                if (args.getOrNull(1) == "activate") {
                    jailbreakActive = true
                    return CommandResult(0, "RESULT jailbreak=active policy=modified", "")
                }
                return if (jailbreakActive) {
                    CommandResult(
                        0,
                        "zygote_pid=926 zygote_ctx=u:r:zygote:s0 zygote_pids=926 " +
                            "zygote_maps=ok zygote_ns=ok overlay=on overlay_modules=1 adb_root=off " +
                            "data_adb=ok jailbreak=active policy=modified policy_saved=yes " +
                            "firmware_match=yes build_hash=da1456c9c414 policy_sha=abc saved_sha=abc",
                        "",
                    )
                } else {
                    CommandResult(
                        0,
                        "zygote_pid=926 zygote_ctx=u:r:zygote:s0 zygote_pids=926 " +
                            "zygote_maps=ok zygote_ns=ok overlay=off overlay_modules=0 adb_root=off " +
                            "data_adb=ok jailbreak=inactive policy=stock policy_saved=no " +
                            "firmware_match=yes build_hash=da1456c9c414 policy_sha=abc saved_sha=-",
                        "",
                    )
                }
            }
            return when (op) {
                "ping" -> CommandResult(0, "pong uid=2000 sessions=0", "")
                "sessions" -> if (opened) {
                    CommandResult(0, "count=1 1:2000:com.phantomsu.app", "")
                } else {
                    CommandResult(0, "count=0", "")
                }
                "open" -> {
                    opened = true
                    CommandResult(0, "OK session=1 uid=2000 pkg=com.phantomsu.app", "")
                }
                "grant", "deny", "revoke", "approve", "reject" -> CommandResult(0, "OK", "")
                "pending" -> CommandResult(0, "count=0", "")
                else -> CommandResult(0, "", "")
            }
        }

        override suspend fun shell(script: String, stdin: String?): CommandResult = when {
            script == "uname -r" -> CommandResult(0, "4.19.113-test", "")
            script.startsWith("sh /data/local/tmp/srm/gateway.sh session") ->
                CommandResult(0, "live=1 pid=123 client_uid=0 srm_uid=2000 reason=defex", "")
            script.contains("cat /data/local/tmp/srm/db/policy.conf") ->
                CommandResult(0, "uid 2000 pkg com.phantomsu.app allow\n", "")
            else -> CommandResult(0, "", "")
        }
    }

    @Test
    fun refreshActivatesJailbreakOnceForALiveRootSession() {
        val gateway = FakeGateway()
        val controller = ManagerController(ManagerRepository(gateway))
        controller.refresh()
        shadowOf(Looper.getMainLooper()).idle()

        assertEquals(listOf("activate", "status"), gateway.jailbreakCalls.takeLast(2))
        assertTrue(gateway.jailbreakActive)
        assertTrue(controller.state.value.snapshot.jailbreak.active)

        val callsAfterFirst = gateway.jailbreakCalls.size
        controller.refresh()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(
            "an active jailbreak is not activated again",
            gateway.jailbreakCalls.drop(callsAfterFirst).any { it == "activate" },
        )
        controller.dispose()
    }

    @Test
    fun refreshSkipsJailbreakWhenAutomaticOptionIsOff() {
        val gateway = FakeGateway()
        val controller = ManagerController(ManagerRepository(gateway), autoJailbreakEnabled = { false })
        controller.refresh()
        shadowOf(Looper.getMainLooper()).idle()

        assertTrue(gateway.jailbreakCalls.none { it == "activate" })
        assertFalse(gateway.jailbreakActive)
        assertFalse(controller.state.value.snapshot.jailbreak.active)
        controller.dispose()
    }
}
