package com.skydroid.agent.engine

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.accessibility.AccessibilityNodeInfo
import com.skydroid.agent.core.GenerationGuard
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

data class HighlightTarget(
    val id: Long = System.nanoTime(),
    val rect: Rect? = null,
    val pointX: Float? = null,
    val pointY: Float? = null,
    val label: String = ""
)

/**
 * Executes Accessibility UI tool calls with:
 * - 150 ms pre-tap visual halo notifications for HighlightCanvas.
 * - Arabic-safe text input (ACTION_FOCUS -> ACTION_SET_TEXT with automatic Clipboard + ACTION_PASTE fallback).
 * - Normalized 0..999 coordinate gestures (tap_xy, drag) for WebView/Flutter/canvas controls.
 * - Verified batch_actions (max 3 sequential steps) aborting immediately if window/package changes.
 */
class SafeBatchExecutor(
    private val context: Context,
    private val generationGuard: GenerationGuard,
    private val onHighlightTarget: (HighlightTarget) -> Unit
) {

    suspend fun click(id: Int, snapshot: PrunedTreeSnapshot, generation: Long): JSONObject {
        if (generationGuard.isStale(generation)) return staleResult()
        val service = AgentAccessibilityService.instance ?: return noServiceResult()
        val target = snapshot.nodes[id]
            ?: return errorResult("Element [$id] not found in current Set-of-Mark map.")

        flashHighlight(HighlightTarget(rect = target.rect, label = "#$id"))
        if (generationGuard.isStale(generation)) return staleResult()

        val node = service.findNodeByRectOrId(target)
        var clicked = false
        if (node != null && node.isClickable) {
            service.markAgentActionStart()
            clicked = try {
                node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            } finally {
                service.markAgentActionEnd()
            }
        }
        if (!clicked) {
            clicked = service.dispatchTapGesture(
                target.rect.exactCenterX(),
                target.rect.exactCenterY()
            )
        }
        return JSONObject()
            .put("ok", clicked)
            .put("action", "click($id)")
            .put("label", target.labelForPrompt)
    }

    suspend fun longClick(id: Int, snapshot: PrunedTreeSnapshot, generation: Long): JSONObject {
        if (generationGuard.isStale(generation)) return staleResult()
        val service = AgentAccessibilityService.instance ?: return noServiceResult()
        val target = snapshot.nodes[id]
            ?: return errorResult("Element [$id] not found in current Set-of-Mark map.")

        flashHighlight(HighlightTarget(rect = target.rect, label = "hold #$id"))
        if (generationGuard.isStale(generation)) return staleResult()

        val node = service.findNodeByRectOrId(target)
        var performed = false
        if (node != null && node.isLongClickable) {
            service.markAgentActionStart()
            performed = try {
                node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
            } finally {
                service.markAgentActionEnd()
            }
        }
        if (!performed) {
            performed = service.dispatchTapGesture(
                target.rect.exactCenterX(),
                target.rect.exactCenterY(),
                durationMs = 650L
            )
        }
        return JSONObject().put("ok", performed).put("action", "long_click($id)")
    }

    suspend fun tapXy(xNorm: Int, yNorm: Int, label: String, generation: Long): JSONObject {
        if (generationGuard.isStale(generation)) return staleResult()
        val service = AgentAccessibilityService.instance ?: return noServiceResult()
        val (w, h) = service.getScreenMetrics()
        val px = (xNorm.coerceIn(0, 999) / 999f) * w
        val py = (yNorm.coerceIn(0, 999) / 999f) * h

        flashHighlight(HighlightTarget(pointX = px, pointY = py, label = label))
        if (generationGuard.isStale(generation)) return staleResult()

        val ok = service.dispatchTapGesture(px, py)
        return JSONObject()
            .put("ok", ok)
            .put("action", "tap_xy($xNorm,$yNorm)")
            .put("px", px.toInt())
            .put("py", py.toInt())
    }

    /**
     * Enters text via ACTION_FOCUS -> ACTION_SET_TEXT, verifying the result and falling back
     * seamlessly to ClipboardManager + ACTION_PASTE (essential for Arabic & custom editors).
     */
    suspend fun typeText(
        id: Int,
        text: String,
        submit: Boolean,
        snapshot: PrunedTreeSnapshot,
        generation: Long
    ): JSONObject {
        if (generationGuard.isStale(generation)) return staleResult()
        val service = AgentAccessibilityService.instance ?: return noServiceResult()
        val target = snapshot.nodes[id]
            ?: return errorResult("Editable element [$id] not found.")

        flashHighlight(HighlightTarget(rect = target.rect, label = "type #$id"))
        if (generationGuard.isStale(generation)) return staleResult()

        service.markAgentActionStart()
        return try {
            var node = service.findNodeByRectOrId(target)
            if (node == null) {
                service.dispatchTapGesture(target.rect.exactCenterX(), target.rect.exactCenterY())
                delay(120L)
                node = service.findNodeByRectOrId(target)
            }
            if (node == null) {
                return errorResult("Could not focus input element [$id].")
            }

            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            delay(80L)

            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            val setOk = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)

            delay(60L)
            node.refresh()
            val currentText = node.text?.toString().orEmpty()
            var usedClipboardFallback = false

            // Fallback to Clipboard + ACTION_PASTE when ACTION_SET_TEXT is ignored (e.g. Arabic/Flutter/WebView)
            if (!setOk || (text.isNotEmpty() && !currentText.contains(text.take(4)))) {
                withContext(Dispatchers.Main) {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("SkyDroidInput", text))
                }
                delay(40L)
                val pasted = node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
                usedClipboardFallback = pasted
            }

            if (submit && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }

            JSONObject()
                .put("ok", setOk || usedClipboardFallback)
                .put("action", "type($id)")
                .put("used_paste_fallback", usedClipboardFallback)
                .put("submitted", submit)
        } finally {
            service.markAgentActionEnd()
        }
    }

    suspend fun scroll(direction: String, generation: Long): JSONObject {
        if (generationGuard.isStale(generation)) return staleResult()
        val service = AgentAccessibilityService.instance ?: return noServiceResult()
        val (w, h) = service.getScreenMetrics()
        val cx = w * 0.5f
        val cy = h * 0.5f

        val (x1, y1, x2, y2) = when (direction.lowercase()) {
            "down" -> listOf(cx, h * 0.72f, cx, h * 0.28f)
            "up" -> listOf(cx, h * 0.28f, cx, h * 0.72f)
            "left" -> listOf(w * 0.80f, cy, w * 0.20f, cy)
            "right" -> listOf(w * 0.20f, cy, w * 0.80f, cy)
            else -> return errorResult("Unsupported scroll direction '$direction'.")
        }

        val ok = service.dispatchSwipeGesture(x1, y1, x2, y2, durationMs = 340L)
        return JSONObject().put("ok", ok).put("action", "scroll($direction)")
    }

    suspend fun drag(x1Norm: Int, y1Norm: Int, x2Norm: Int, y2Norm: Int, generation: Long): JSONObject {
        if (generationGuard.isStale(generation)) return staleResult()
        val service = AgentAccessibilityService.instance ?: return noServiceResult()
        val (w, h) = service.getScreenMetrics()
        val sx = (x1Norm.coerceIn(0, 999) / 999f) * w
        val sy = (y1Norm.coerceIn(0, 999) / 999f) * h
        val ex = (x2Norm.coerceIn(0, 999) / 999f) * w
        val ey = (y2Norm.coerceIn(0, 999) / 999f) * h

        flashHighlight(HighlightTarget(pointX = sx, pointY = sy, label = "drag"))
        if (generationGuard.isStale(generation)) return staleResult()

        val ok = service.dispatchSwipeGesture(sx, sy, ex, ey, durationMs = 420L)
        return JSONObject().put("ok", ok).put("action", "drag")
    }

    suspend fun setProgress(id: Int, percent: Int, snapshot: PrunedTreeSnapshot, generation: Long): JSONObject {
        if (generationGuard.isStale(generation)) return staleResult()
        val service = AgentAccessibilityService.instance ?: return noServiceResult()
        val target = snapshot.nodes[id] ?: return errorResult("Slider [$id] not found.")
        val clamped = percent.coerceIn(0, 100)

        flashHighlight(HighlightTarget(rect = target.rect, label = "$clamped%"))
        if (generationGuard.isStale(generation)) return staleResult()

        val node = service.findNodeByRectOrId(target)
        var ok = false
        if (node != null && node.rangeInfo != null) {
            val range = node.rangeInfo
            val value = range.min + (range.max - range.min) * (clamped / 100f)
            val bundle = Bundle().apply {
                putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, value)
            }
            service.markAgentActionStart()
            ok = try {
                node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.id, bundle)
            } finally {
                service.markAgentActionEnd()
            }
        }
        if (!ok) {
            val tapX = target.rect.left + (target.rect.width() * (clamped / 100f))
            ok = service.dispatchTapGesture(tapX, target.rect.exactCenterY())
        }
        return JSONObject().put("ok", ok).put("action", "set_progress($id,$clamped)")
    }

    fun pressKey(key: String, generation: Long): JSONObject {
        if (generationGuard.isStale(generation)) return staleResult()
        val service = AgentAccessibilityService.instance ?: return noServiceResult()
        val globalAction = when (key.lowercase()) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            else -> return errorResult("Unknown system key '$key'.")
        }
        val ok = service.performGlobalAction(globalAction)
        return JSONObject().put("ok", ok).put("action", "press_key($key)")
    }

    /**
     * Executes up to 3 sequential UI actions, re-verifying package/window identity and target node
     * existence before every step after step 1. Aborts immediately on unexpected UI transitions.
     */
    suspend fun executeBatch(
        actionsJson: String,
        initialSnapshot: PrunedTreeSnapshot,
        generation: Long
    ): JSONObject {
        val service = AgentAccessibilityService.instance ?: return noServiceResult()
        val array = try {
            JSONArray(actionsJson)
        } catch (_: Exception) {
            return errorResult("Invalid actions_json array.")
        }

        val count = minOf(array.length(), MAX_BATCH_STEPS)
        val stepResults = JSONArray()
        var currentSnapshot = initialSnapshot
        val expectedPackage = initialSnapshot.packageName

        for (i in 0 until count) {
            if (generationGuard.isStale(generation)) {
                return JSONObject()
                    .put("ok", false)
                    .put("aborted", true)
                    .put("reason", "Interrupted by user")
                    .put("completed_steps", stepResults)
            }

            val stepObj = array.optJSONObject(i) ?: continue
            val tool = stepObj.optString("tool", "")
            val args = stepObj.optJSONObject("args") ?: JSONObject()

            if (i > 0) {
                delay(220L)
                currentSnapshot = service.capturePrunedTree()
                if (expectedPackage.isNotBlank() &&
                    currentSnapshot.packageName.isNotBlank() &&
                    currentSnapshot.packageName != expectedPackage
                ) {
                    return JSONObject()
                        .put("ok", false)
                        .put("aborted", true)
                        .put(
                            "reason",
                            "Batch aborted before step ${i + 1}: package changed from $expectedPackage to ${currentSnapshot.packageName}"
                        )
                        .put("completed_steps", stepResults)
                }
                if (tool in setOf("click", "long_click", "type", "set_progress")) {
                    val targetId = args.optInt("id", -1)
                    if (!currentSnapshot.nodes.containsKey(targetId)) {
                        return JSONObject()
                            .put("ok", false)
                            .put("aborted", true)
                            .put("reason", "Batch aborted before step ${i + 1}: target node [$targetId] no longer exists.")
                            .put("completed_steps", stepResults)
                    }
                }
            }

            val res = when (tool) {
                "click" -> click(args.optInt("id", -1), currentSnapshot, generation)
                "long_click" -> longClick(args.optInt("id", -1), currentSnapshot, generation)
                "tap_xy" -> tapXy(args.optInt("x", 0), args.optInt("y", 0), args.optString("label", ""), generation)
                "type" -> typeText(
                    args.optInt("id", -1),
                    args.optString("text", ""),
                    args.optBoolean("submit", false),
                    currentSnapshot,
                    generation
                )
                "scroll" -> scroll(args.optString("direction", "down"), generation)
                "set_progress" -> setProgress(args.optInt("id", -1), args.optInt("percent", 50), currentSnapshot, generation)
                "press_key" -> pressKey(args.optString("key", "back"), generation)
                else -> errorResult("Unsupported batch sub-action '$tool'.")
            }
            stepResults.put(res)
            if (!res.optBoolean("ok", false)) {
                return JSONObject()
                    .put("ok", false)
                    .put("aborted", true)
                    .put("reason", "Batch stopped at step ${i + 1}")
                    .put("completed_steps", stepResults)
            }
        }

        return JSONObject()
            .put("ok", true)
            .put("completed_steps", stepResults)
    }

    private suspend fun flashHighlight(target: HighlightTarget) {
        onHighlightTarget(target)
        delay(HALO_DURATION_MS)
    }

    private fun staleResult(): JSONObject =
        JSONObject().put("ok", false).put("cancelled", true).put("reason", "Cancelled by user interruption.")

    private fun noServiceResult(): JSONObject =
        errorResult("Accessibility Service is not enabled.")

    private fun errorResult(msg: String): JSONObject =
        JSONObject().put("ok", false).put("error", msg)

    companion object {
        private const val MAX_BATCH_STEPS = 3
        const val HALO_DURATION_MS = 150L
    }
}
