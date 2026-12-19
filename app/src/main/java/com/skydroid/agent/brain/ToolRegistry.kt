package com.skydroid.agent.brain

/**
 * Complete tool catalog for SkyDroid v1.0.
 * Covers Set-of-Mark UI actions, normalized 0..999 gestures, verified batching,
 * zero-UI intent fast paths, local document reading, cross-app task memory, and handoff.
 */
object ToolRegistry {

    fun allTools(): List<ToolDefinition> = listOf(
        ToolDefinition(
            name = "click",
            description = "Tap the interactive UI element labeled with numbered Set-of-Mark badge [id].",
            params = listOf(
                ToolParam("id", "integer", "Set-of-Mark badge number shown on screen."),
                ToolParam(
                    "requires_confirm",
                    "boolean",
                    "Set true if clicking sends a message, pays, buys, posts, transfers, or deletes.",
                    required = false
                )
            )
        ),
        ToolDefinition(
            name = "long_click",
            description = "Long-press the interactive UI element labeled with Set-of-Mark badge [id].",
            params = listOf(
                ToolParam("id", "integer", "Set-of-Mark badge number shown on screen."),
                ToolParam("requires_confirm", "boolean", "Set true if action is destructive or sensitive.", required = false)
            )
        ),
        ToolDefinition(
            name = "tap_xy",
            description = "Tap normalized screen coordinates (0..999, 0..999). Use for Flutter, WebView, maps, or canvas elements without a badge.",
            params = listOf(
                ToolParam("x", "integer", "Horizontal coordinate from 0 (left) to 999 (right)."),
                ToolParam("y", "integer", "Vertical coordinate from 0 (top) to 999 (bottom)."),
                ToolParam("label", "string", "Short description of what is being tapped.", required = false),
                ToolParam("requires_confirm", "boolean", "Set true for Send/Pay/Buy/Delete/Post/Transfer taps.", required = false)
            )
        ),
        ToolDefinition(
            name = "type",
            description = "Focus element [id] and enter text (supports Arabic and English). Uses paste fallback automatically if needed.",
            params = listOf(
                ToolParam("id", "integer", "Set-of-Mark badge number of editable input field."),
                ToolParam("text", "string", "Text to enter into the field."),
                ToolParam("submit", "boolean", "If true, submits/searches after typing.", required = false)
            )
        ),
        ToolDefinition(
            name = "scroll",
            description = "Scroll the active screen in the requested direction.",
            params = listOf(
                ToolParam(
                    "direction",
                    "string",
                    "Scroll direction.",
                    enumValues = listOf("up", "down", "left", "right")
                )
            )
        ),
        ToolDefinition(
            name = "drag",
            description = "Drag from normalized (x1, y1) to (x2, y2) on a 0..999 grid.",
            params = listOf(
                ToolParam("x1", "integer", "Start X (0..999)."),
                ToolParam("y1", "integer", "Start Y (0..999)."),
                ToolParam("x2", "integer", "End X (0..999)."),
                ToolParam("y2", "integer", "End Y (0..999).")
            )
        ),
        ToolDefinition(
            name = "set_progress",
            description = "Set a SeekBar or Slider element [id] to a percentage value (0..100).",
            params = listOf(
                ToolParam("id", "integer", "Set-of-Mark badge number of slider."),
                ToolParam("percent", "integer", "Target percentage from 0 to 100.")
            )
        ),
        ToolDefinition(
            name = "press_key",
            description = "Trigger an Android system navigation key.",
            params = listOf(
                ToolParam(
                    "key",
                    "string",
                    "System key to trigger.",
                    enumValues = listOf("back", "home", "recents")
                )
            )
        ),
        ToolDefinition(
            name = "batch_actions",
            description = "Execute up to 3 sequential UI actions with live tree verification between steps. Aborts immediately if the window changes unexpectedly.",
            params = listOf(
                ToolParam(
                    "actions_json",
                    "string",
                    "JSON array of up to 3 action objects, each with 'tool' and 'args', e.g. [{\"tool\":\"click\",\"args\":{\"id\":4}},{\"tool\":\"type\",\"args\":{\"id\":4,\"text\":\"hello\"}}]."
                ),
                ToolParam("requires_confirm", "boolean", "Set true if any step in the batch is sensitive.", required = false)
            )
        ),
        ToolDefinition(
            name = "launch_app",
            description = "Zero-UI fast path (<500ms) to open an installed Android app by name or package query.",
            params = listOf(
                ToolParam("query", "string", "App name or package keyword (e.g., 'WhatsApp', 'Chrome', 'Calculator').")
            )
        ),
        ToolDefinition(
            name = "open_whatsapp",
            description = "Zero-UI fast path to open a WhatsApp chat pre-filled with a draft message. Never auto-sends.",
            params = listOf(
                ToolParam("contact_name", "string", "Contact name or phone number."),
                ToolParam("message", "string", "Draft message text to pre-fill.")
            )
        ),
        ToolDefinition(
            name = "open_uri",
            description = "Open an https, http, tel, mailto, or geo URI directly via Android Intent.",
            params = listOf(
                ToolParam("uri", "string", "Safe URI to launch.")
            )
        ),
        ToolDefinition(
            name = "set_alarm",
            description = "Zero-UI fast path to create an alarm via system Clock intent.",
            params = listOf(
                ToolParam("hour", "integer", "Hour in 24h format (0..23)."),
                ToolParam("minute", "integer", "Minute (0..59)."),
                ToolParam("label", "string", "Alarm label.", required = false)
            )
        ),
        ToolDefinition(
            name = "read_local_file",
            description = "Read text directly from a local PDF, TXT, or CSV content URI or query without scrolling through a viewer app.",
            params = listOf(
                ToolParam("uri_or_query", "string", "Content URI (content://...) or file name query in Downloads/Documents.")
            )
        ),
        ToolDefinition(
            name = "save_memory",
            description = "Store a key-value fact (price, name, code, summary) in TaskMemory so it persists across long multi-app tasks and context compression.",
            params = listOf(
                ToolParam("key", "string", "Short descriptive memory key."),
                ToolParam("value", "string", "Fact or extracted value to remember.")
            )
        ),
        ToolDefinition(
            name = "get_memory",
            description = "Retrieve all saved key-value facts from TaskMemory.",
            params = emptyList()
        ),
        ToolDefinition(
            name = "request_handoff",
            description = "Pause autonomous execution and ask the user to complete a sensitive step (CAPTCHA, login, OTP, payment).",
            params = listOf(
                ToolParam("reason", "string", "Short explanation shown on the HUD why user input is required.")
            )
        )
    )

    fun buildSystemInstruction(): String = """
        You are SkyDroid, a fast, minimal autonomous Android UI agent inspired by OpenAI Skydive.
        You receive live 1-2 FPS screenshots annotated with high-contrast numbered Set-of-Mark badges [1..N], plus live voice or text steering from the user.
        Rules:
        1. Be ultra-concise (1 short sentence max per status update). Reply in the user's language (Arabic or English).
        2. Prefer zero-UI fast paths (launch_app, open_whatsapp, set_alarm, read_local_file) over manually tapping launcher icons.
        3. Use click(id) and type(id, text) with the exact Set-of-Mark badge number visible on screen. Use tap_xy(x, y) (0..999 grid) only for unlabeled canvas/WebView/Flutter icons.
        4. Never auto-send messages, never finalize purchases/payments/transfers, and never delete items without setting requires_confirm=true.
        5. If you see a password screen, OTP, bank card, or CAPTCHA, immediately call request_handoff(reason).
        6. Save important extracted facts (prices, addresses, names, codes) with save_memory(key, value) so multi-app tasks never lose context.
        7. If a tool result warns of a loop (unchanged screen), immediately change strategy: scroll, press back, or use tap_xy.
    """.trimIndent()
}
