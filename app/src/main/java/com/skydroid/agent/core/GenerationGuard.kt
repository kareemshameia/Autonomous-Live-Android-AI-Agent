package com.skydroid.agent.core

import java.util.concurrent.atomic.AtomicLong

/**
 * Atomic generation counter enforcing instant barge-in and physical touch priority.
 *
 * Any in-flight tool call captured at an older generation is immediately dropped before touching
 * the UI when:
 * 1. BrainEvent.Interrupted arrives (user spoke over the agent).
 * 2. Physical user touch is detected on screen.
 * 3. User taps Stop / Pause on the Skydive HUD.
 */
class GenerationGuard {

    private val counter = AtomicLong(1L)

    fun current(): Long = counter.get()

    fun bump(): Long = counter.incrementAndGet()

    fun isStale(capturedGeneration: Long): Boolean = capturedGeneration != counter.get()
}
