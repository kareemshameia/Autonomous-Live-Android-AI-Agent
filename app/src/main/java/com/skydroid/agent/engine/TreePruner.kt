package com.skydroid.agent.engine

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import java.security.MessageDigest

/**
 * Immutable snapshot of an interactive UI element extracted from AccessibilityNodeInfo.
 * Holds zero Android framework node references to prevent memory leaks across frames.
 */
data class NodeSnapshot(
    val id: Int,
    val rect: Rect,
    val text: String,
    val contentDesc: String,
    val viewId: String,
    val className: String,
    val isClickable: Boolean,
    val isEditable: Boolean,
    val isScrollable: Boolean,
    val isPassword: Boolean
) {
    val labelForPrompt: String
        get() = when {
            text.isNotBlank() -> text
            contentDesc.isNotBlank() -> contentDesc
            viewId.isNotBlank() -> viewId.substringAfterLast('/')
            else -> className.substringAfterLast('.')
        }
}

data class PrunedTreeSnapshot(
    val packageName: String,
    val nodes: Map<Int, NodeSnapshot>,
    val treeHash: String,
    val hasPasswordField: Boolean,
    val hasOtpIndicators: Boolean,
    val screenWidth: Int,
    val screenHeight: Int,
    val capturedAtMs: Long = System.currentTimeMillis()
) {
    fun toCompactUiHint(maxItems: Int = 25): String {
        if (nodes.isEmpty()) return "pkg=$packageName (no interactive nodes)"
        val sb = StringBuilder("pkg=").append(packageName).append(" | ")
        nodes.values.take(maxItems).forEach { n ->
            val role = when {
                n.isEditable -> "input"
                n.isClickable -> "btn"
                n.isScrollable -> "scroll"
                else -> "el"
            }
            val clean = n.labelForPrompt.replace('\n', ' ').take(28)
            sb.append("[${n.id}:$role:$clean] ")
        }
        return sb.toString().trim()
    }
}

/**
 * Traverses an AccessibilityNodeInfo hierarchy, filters visible interactive/editable/scrollable
 * elements into an indexed [1..N] Set-of-Mark map, and computes a deterministic TreeHash for
 * LoopBreaker and 2 FPS burst change detection.
 */
object TreePruner {

    private const val MAX_NODES = 60
    private const val MIN_NODE_SIZE_PX = 16

    private val OTP_KEYWORDS = listOf(
        "otp", "one-time", "verification code", "security code", "2fa",
        "رمز التحقق", "كود التحقق", "رمز التأكيد", "cvv", "pin code"
    )

    fun prune(
        root: AccessibilityNodeInfo?,
        screenWidth: Int,
        screenHeight: Int,
        ignorePackage: String? = null
    ): PrunedTreeSnapshot {
        if (root == null) {
            return PrunedTreeSnapshot(
                packageName = "",
                nodes = emptyMap(),
                treeHash = "empty",
                hasPasswordField = false,
                hasOtpIndicators = false,
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )
        }

        val pkg = root.packageName?.toString().orEmpty()
        if (ignorePackage != null && pkg == ignorePackage) {
            return PrunedTreeSnapshot(
                packageName = pkg,
                nodes = emptyMap(),
                treeHash = "self:$pkg",
                hasPasswordField = false,
                hasOtpIndicators = false,
                screenWidth = screenWidth,
                screenHeight = screenHeight
            )
        }

        val collected = LinkedHashMap<Int, NodeSnapshot>()
        val seenBounds = HashSet<String>()
        var hasPassword = false
        var hasOtp = false
        var nextId = 1

        fun visit(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 28 || nextId > MAX_NODES) return
            if (!node.isVisibleToUser) return

            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName?.trim().orEmpty()
            val className = node.className?.toString().orEmpty()

            if (node.isPassword) {
                hasPassword = true
            }
            if (!hasOtp) {
                val combinedLower = "$text $desc $viewId".lowercase()
                if (OTP_KEYWORDS.any { combinedLower.contains(it) }) {
                    hasOtp = true
                }
            }

            val rect = Rect()
            node.getBoundsInScreen(rect)
            val validBounds = rect.width() >= MIN_NODE_SIZE_PX &&
                rect.height() >= MIN_NODE_SIZE_PX &&
                rect.left < screenWidth &&
                rect.top < screenHeight &&
                rect.right > 0 &&
                rect.bottom > 0

            val isInteractive = node.isClickable ||
                node.isLongClickable ||
                node.isEditable ||
                node.isCheckable ||
                (node.isScrollable && depth <= 8)

            if (validBounds && isInteractive && node.isEnabled) {
                val clamped = Rect(
                    rect.left.coerceIn(0, screenWidth),
                    rect.top.coerceIn(0, screenHeight),
                    rect.right.coerceIn(0, screenWidth),
                    rect.bottom.coerceIn(0, screenHeight)
                )
                val dedupeKey = "${clamped.left / 8}:${clamped.top / 8}:${clamped.right / 8}:${clamped.bottom / 8}"
                if (seenBounds.add(dedupeKey)) {
                    collected[nextId] = NodeSnapshot(
                        id = nextId,
                        rect = clamped,
                        text = if (node.isPassword) "••••" else text.take(80),
                        contentDesc = desc.take(80),
                        viewId = viewId.take(80),
                        className = className.take(64),
                        isClickable = node.isClickable || node.isLongClickable || node.isCheckable,
                        isEditable = node.isEditable,
                        isScrollable = node.isScrollable,
                        isPassword = node.isPassword
                    )
                    nextId++
                }
            }

            val childCount = node.childCount
            for (i in 0 until childCount) {
                val child = node.getChild(i) ?: continue
                visit(child, depth + 1)
            }
        }

        visit(root, 0)

        val hash = computeTreeHash(pkg, collected.values)
        return PrunedTreeSnapshot(
            packageName = pkg,
            nodes = collected,
            treeHash = hash,
            hasPasswordField = hasPassword,
            hasOtpIndicators = hasOtp,
            screenWidth = screenWidth,
            screenHeight = screenHeight
        )
    }

    fun computeTreeHash(packageName: String, nodes: Collection<NodeSnapshot>): String {
        val signature = StringBuilder(packageName).append('|')
        nodes.forEach { n ->
            signature.append(n.id)
                .append(':')
                .append(n.rect.left / 12).append(',').append(n.rect.top / 12)
                .append(':')
                .append(n.text.take(20))
                .append(':')
                .append(n.viewId.substringAfterLast('/'))
                .append(';')
        }
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(signature.toString().toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
