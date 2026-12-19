package com.skydroid.agent.core

/**
 * Tracks consecutive (treeHash, actionSignature) pairs to detect stuck UI loops.
 * If the screen TreeHash remains unchanged after 2 identical consecutive actions,
 * returns an explicit recovery warning to inject into sendToolResult().
 */
class LoopBreaker {

    private var lastTreeHash: String? = null
    private var lastActionSignature: String? = null
    private var consecutiveStagnantCount: Int = 0

    @Synchronized
    fun recordAndEvaluate(
        preActionTreeHash: String,
        postActionTreeHash: String,
        actionSignature: String
    ): String? {
        val screenUnchanged = preActionTreeHash == postActionTreeHash
        if (screenUnchanged && actionSignature == lastActionSignature && preActionTreeHash == lastTreeHash) {
            consecutiveStagnantCount++
        } else if (screenUnchanged) {
            lastTreeHash = preActionTreeHash
            lastActionSignature = actionSignature
            consecutiveStagnantCount = 1
        } else {
            reset()
            return null
        }

        return if (consecutiveStagnantCount >= 2) {
            "LOOP_WARNING: Screen UI (hash=$postActionTreeHash) did not change after $consecutiveStagnantCount consecutive '$actionSignature' attempts. Stop repeating this action; try scroll(down/up), tap_xy(x,y), press_key(back), or an alternative path."
        } else {
            null
        }
    }

    @Synchronized
    fun reset() {
        lastTreeHash = null
        lastActionSignature = null
        consecutiveStagnantCount = 0
    }
}
