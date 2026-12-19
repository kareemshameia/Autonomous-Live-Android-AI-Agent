package com.skydroid.agent.core

import com.skydroid.agent.engine.NodeSnapshot
import com.skydroid.agent.engine.PrunedTreeSnapshot
import org.json.JSONArray
import org.json.JSONObject

sealed class GatekeeperDecision {
    data object Allow : GatekeeperDecision()
    data class RequireConfirmation(
        val actionSummary: String,
        val matchedSignals: List<String>
    ) : GatekeeperDecision()
    data class RequireHandoff(
        val reason: String
    ) : GatekeeperDecision()
}

/**
 * Hardcoded Kotlin local safety gatekeeper — completely independent of LLM compliance.
 *
 * Inspects every click, long_click, tap_xy, batch_actions, or intent using three signals:
 * 1. Visible node text (English + Arabic sensitive action verbs).
 * 2. viewIdResourceName + contentDescription (catches icon-only Send/Pay/Delete buttons).
 * 3. Model-declared `requires_confirm` boolean flag.
 *
 * Also enforces Seamless Handoff whenever password fields, OTP screens, or explicit handoffs occur.
 */
object LocalGatekeeper {

    private val SENSITIVE_TEXT_KEYWORDS = listOf(
        // English
        "send", "pay", "buy", "purchase", "delete", "remove", "post", "publish",
        "transfer", "checkout", "place order", "confirm order", "submit payment",
        "wire", "authorize", "uninstall", "erase", "wipe",
        // Arabic
        "إرسال", "ارسال", "دفع", "شراء", "حذف", "مسح", "نشر", "تحويل",
        "تأكيد الطلب", "إتمام الشراء", "اتمام الشراء", "تأكيد الدفع", "إزالة"
    )

    private val SENSITIVE_VIEW_ID_TOKENS = listOf(
        "send", "pay", "checkout", "purchase", "buy", "delete", "trash", "remove",
        "post", "publish", "transfer", "submit_order", "confirm_payment", "btn_send"
    )

    fun evaluateToolCall(
        toolName: String,
        args: JSONObject,
        snapshot: PrunedTreeSnapshot?,
        isSecureWindowDetected: Boolean
    ): GatekeeperDecision {
        if (toolName == "request_handoff") {
            val reason = args.optString("reason", "User input needed for sensitive screen")
            return GatekeeperDecision.RequireHandoff(reason)
        }

        if (isSecureWindowDetected || snapshot?.hasPasswordField == true || snapshot?.hasOtpIndicators == true) {
            val nonUiSafeTools = setOf("save_memory", "get_memory", "read_local_file")
            if (toolName !in nonUiSafeTools) {
                return GatekeeperDecision.RequireHandoff(
                    "Sensitive/password or OTP screen detected. Screen streaming paused for privacy."
                )
            }
        }

        val matchedSignals = mutableListOf<String>()

        // Signal 3: Model-declared requires_confirm
        if (args.optBoolean("requires_confirm", false)) {
            matchedSignals.add("model_requires_confirm")
        }

        when (toolName) {
            "click", "long_click" -> {
                val id = args.optInt("id", -1)
                val node = snapshot?.nodes?.get(id)
                inspectNode(node, matchedSignals)
                if (matchedSignals.isNotEmpty()) {
                    val label = node?.labelForPrompt?.ifBlank { "element #$id" } ?: "element #$id"
                    return GatekeeperDecision.RequireConfirmation(
                        actionSummary = "Tap \"$label\"?",
                        matchedSignals = matchedSignals
                    )
                }
            }
            "tap_xy" -> {
                val label = args.optString("label", "")
                val lowerLabel = label.lowercase()
                SENSITIVE_TEXT_KEYWORDS.firstOrNull { lowerLabel.contains(it) }?.let {
                    matchedSignals.add("label:$it")
                }
                if (snapshot != null && snapshot.screenWidth > 0 && snapshot.screenHeight > 0) {
                    val px = (args.optInt("x", 0).coerceIn(0, 999) / 999f * snapshot.screenWidth).toInt()
                    val py = (args.optInt("y", 0).coerceIn(0, 999) / 999f * snapshot.screenHeight).toInt()
                    val matchingNode = snapshot.nodes.values.firstOrNull { it.rect.contains(px, py) }
                    inspectNode(matchingNode, matchedSignals)
                }
                if (matchedSignals.isNotEmpty()) {
                    val desc = label.ifBlank { "(${args.optInt("x")}, ${args.optInt("y")})" }
                    return GatekeeperDecision.RequireConfirmation(
                        actionSummary = "Confirm tap on $desc?",
                        matchedSignals = matchedSignals
                    )
                }
            }
            "batch_actions" -> {
                val rawArray = args.optString("actions_json", "[]")
                try {
                    val arr = JSONArray(rawArray)
                    for (i in 0 until arr.length()) {
                        val step = arr.optJSONObject(i) ?: continue
                        val stepTool = step.optString("tool", "")
                        val stepArgs = step.optJSONObject("args") ?: JSONObject()
                        val decision = evaluateToolCall(stepTool, stepArgs, snapshot, false)
                        if (decision is GatekeeperDecision.RequireConfirmation) {
                            return GatekeeperDecision.RequireConfirmation(
                                actionSummary = "Batch includes sensitive step: ${decision.actionSummary}",
                                matchedSignals = decision.matchedSignals + matchedSignals
                            )
                        }
                    }
                } catch (_: Exception) {
                    // Malformed JSON handled by executor
                }
                if (matchedSignals.isNotEmpty()) {
                    return GatekeeperDecision.RequireConfirmation(
                        actionSummary = "Confirm queued batch actions?",
                        matchedSignals = matchedSignals
                    )
                }
            }
            "open_uri" -> {
                val uri = args.optString("uri", "")
                if (uri.startsWith("tel:", ignoreCase = true) || matchedSignals.isNotEmpty()) {
                    return GatekeeperDecision.RequireConfirmation(
                        actionSummary = "Open link: ${uri.take(48)}?",
                        matchedSignals = matchedSignals + listOf("intent_uri")
                    )
                }
            }
        }

        return GatekeeperDecision.Allow
    }

    private fun inspectNode(node: NodeSnapshot?, outSignals: MutableList<String>) {
        if (node == null) return
        val visibleText = node.text.lowercase()
        val contentDesc = node.contentDesc.lowercase()
        val viewId = node.viewId.lowercase()

        // Signal 1: Visible text keywords (EN + AR)
        SENSITIVE_TEXT_KEYWORDS.firstOrNull { kw ->
            containsKeyword(visibleText, kw)
        }?.let { kw ->
            outSignals.add("text:$kw")
        }

        // Signal 2: viewIdResourceName + contentDescription (icon-only buttons)
        SENSITIVE_TEXT_KEYWORDS.firstOrNull { kw ->
            containsKeyword(contentDesc, kw)
        }?.let { kw ->
            outSignals.add("contentDesc:$kw")
        }

        SENSITIVE_VIEW_ID_TOKENS.firstOrNull { token ->
            viewId.contains(token)
        }?.let { token ->
            outSignals.add("viewId:$token")
        }
    }

    private fun containsKeyword(haystack: String, keyword: String): Boolean {
        if (haystack.isBlank()) return false
        val isAscii = keyword.all { it.code < 128 }
        return if (isAscii) {
            Regex("(^|\\b|[_-])${Regex.escape(keyword)}($|\\b|[_-])").containsMatchIn(haystack)
        } else {
            haystack.contains(keyword)
        }
    }
}
