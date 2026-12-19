package com.skydroid.agent

import android.graphics.Rect
import com.skydroid.agent.brain.ToolRegistry
import com.skydroid.agent.core.GatekeeperDecision
import com.skydroid.agent.core.GenerationGuard
import com.skydroid.agent.core.LocalGatekeeper
import com.skydroid.agent.core.LoopBreaker
import com.skydroid.agent.engine.NodeSnapshot
import com.skydroid.agent.engine.PrunedTreeSnapshot
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class CoreSafetyUnitTest {

    @Test
    fun `generation guard invalidates older generation on bump`() {
        val guard = GenerationGuard()
        val g1 = guard.current()
        assertFalse(guard.isStale(g1))
        val g2 = guard.bump()
        assertTrue(g2 > g1)
        assertTrue(guard.isStale(g1))
        assertFalse(guard.isStale(g2))
    }

    @Test
    fun `loop breaker warns after two stagnant identical actions`() {
        val breaker = LoopBreaker()
        assertNull(breaker.recordAndEvaluate("hashA", "hashA", "click:5"))
        val warning = breaker.recordAndEvaluate("hashA", "hashA", "click:5")
        assertNotNull(warning)
        assertTrue(warning!!.contains("LOOP_WARNING"))
        // Changing hash resets counter
        assertNull(breaker.recordAndEvaluate("hashA", "hashB", "scroll:down"))
    }

    @Test
    fun `local gatekeeper blocks Arabic send text and icon-only viewId`() {
        val arabicSendNode = NodeSnapshot(
            id = 1,
            rect = Rect(0, 0, 100, 100),
            text = "إرسال الرسالة",
            contentDesc = "",
            viewId = "com.app:id/btn_primary",
            className = "android.widget.Button",
            isClickable = true,
            isEditable = false,
            isScrollable = false,
            isPassword = false
        )
        val iconOnlyPayNode = NodeSnapshot(
            id = 2,
            rect = Rect(120, 0, 220, 100),
            text = "",
            contentDesc = "",
            viewId = "com.shop:id/confirm_payment_icon",
            className = "android.widget.ImageButton",
            isClickable = true,
            isEditable = false,
            isScrollable = false,
            isPassword = false
        )
        val safeNextNode = NodeSnapshot(
            id = 3,
            rect = Rect(240, 0, 340, 100),
            text = "Next",
            contentDesc = "Go to next page",
            viewId = "com.app:id/btn_next",
            className = "android.widget.Button",
            isClickable = true,
            isEditable = false,
            isScrollable = false,
            isPassword = false
        )
        val snapshot = PrunedTreeSnapshot(
            packageName = "com.whatsapp",
            nodes = mapOf(1 to arabicSendNode, 2 to iconOnlyPayNode, 3 to safeNextNode),
            treeHash = "abc123",
            hasPasswordField = false,
            hasOtpIndicators = false,
            screenWidth = 1080,
            screenHeight = 2400
        )

        val d1 = LocalGatekeeper.evaluateToolCall("click", JSONObject().put("id", 1), snapshot, false)
        assertTrue(d1 is GatekeeperDecision.RequireConfirmation)

        val d2 = LocalGatekeeper.evaluateToolCall("click", JSONObject().put("id", 2), snapshot, false)
        assertTrue(d2 is GatekeeperDecision.RequireConfirmation)

        val d3 = LocalGatekeeper.evaluateToolCall("click", JSONObject().put("id", 3), snapshot, false)
        assertEquals(GatekeeperDecision.Allow, d3)
    }

    @Test
    fun `local gatekeeper forces seamless handoff on password screen`() {
        val snapshot = PrunedTreeSnapshot(
            packageName = "com.bank.app",
            nodes = emptyMap(),
            treeHash = "sec999",
            hasPasswordField = true,
            hasOtpIndicators = false,
            screenWidth = 1080,
            screenHeight = 2400
        )
        val decision = LocalGatekeeper.evaluateToolCall("click", JSONObject().put("id", 1), snapshot, false)
        assertTrue(decision is GatekeeperDecision.RequireHandoff)
    }

    @Test
    fun `tool registry exposes core v1 tools`() {
        val names = ToolRegistry.allTools().map { it.name }.toSet()
        assertTrue(names.containsAll(listOf("click", "tap_xy", "type", "batch_actions", "open_whatsapp", "read_local_file", "save_memory", "get_memory", "request_handoff")))
    }
}
