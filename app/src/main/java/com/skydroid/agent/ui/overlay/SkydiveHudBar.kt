package com.skydroid.agent.ui.overlay

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragIndicator
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.skydroid.agent.brain.SessionState
import com.skydroid.agent.core.AgentUiState

/**
 * Skydive-inspired translucent floating HUD bar.
 *
 * Supports Arabic RTL & English LTR text streams seamlessly via TextDirection.Content,
 * subtle LIVE 1-2 FPS telemetry pulse, draggable handle, quick text input toggle,
 * inline [Confirm]/[Cancel] LocalGatekeeper prompts, and [Resume] Seamless Handoff controls.
 */
@Composable
fun SkydiveHudBar(
    uiState: AgentUiState,
    onDragBy: (dx: Float, dy: Float) -> Unit,
    onToggleInputFocus: (Boolean) -> Unit,
    onSendCommand: (String) -> Unit,
    onToggleMic: () -> Unit,
    onStopOrPause: () -> Unit,
    onConfirmAction: () -> Unit,
    onCancelAction: () -> Unit,
    onResumeHandoff: () -> Unit,
    onDismissHud: () -> Unit
) {
    var showTextInput by remember { mutableStateOf(false) }
    var draftCommand by remember { mutableStateOf("") }

    val pulseTransition = rememberInfiniteTransition(label = "live_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "pulse_alpha"
    )

    val isLive = uiState.visionTelemetry.isStreaming && !uiState.visionTelemetry.isPausedForPrivacy
    val isPrivacyPaused = uiState.handoffReason != null || uiState.visionTelemetry.isPausedForPrivacy
    val statusColor = when {
        isPrivacyPaused -> MaterialTheme.colorScheme.tertiary
        uiState.pendingConfirmation != null -> MaterialTheme.colorScheme.tertiary
        uiState.sessionState == SessionState.ERROR -> MaterialTheme.colorScheme.error
        isLive -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.primary
    }

    val fpsText = when {
        isPrivacyPaused -> "PRIVACY PAUSED"
        isLive -> "LIVE ${"%.1f".format(uiState.visionTelemetry.currentFps)} FPS"
        uiState.sessionState == SessionState.CONNECTING -> "CONNECTING"
        uiState.sessionState == SessionState.IDLE_WARM -> "WARM IDLE"
        else -> "STANDBY"
    }

    Surface(
        modifier = Modifier
            .widthIn(min = 280.dp, max = 380.dp)
            .padding(horizontal = 10.dp, vertical = 6.dp)
            .pointerInput(Unit) {
                detectDragGestures { change, dragAmount ->
                    change.consume()
                    onDragBy(dragAmount.x, dragAmount.y)
                }
            },
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        border = BorderStroke(
            width = 1.dp,
            color = statusColor.copy(alpha = 0.55f)
        ),
        shadowElevation = 12.dp
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Top bar: Drag handle + LIVE 1-2 FPS badge + Controls (48.dp touch targets preserved)
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.DragIndicator,
                    contentDescription = "Drag HUD",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))

                // Pulsing LIVE indicator
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(statusColor.copy(alpha = if (isLive) pulseAlpha else 1f))
                )
                Spacer(modifier = Modifier.width(6.dp))

                Text(
                    text = fpsText,
                    style = MaterialTheme.typography.labelSmall,
                    color = statusColor,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )

                IconButton(
                    onClick = onToggleMic,
                    modifier = Modifier.testTag("hud_mic_toggle")
                ) {
                    Icon(
                        imageVector = if (uiState.isMicMuted) Icons.Default.MicOff else Icons.Default.Mic,
                        contentDescription = if (uiState.isMicMuted) "Unmute microphone" else "Mute microphone",
                        tint = if (uiState.isMicMuted) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.primary
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = {
                        showTextInput = !showTextInput
                        onToggleInputFocus(showTextInput)
                    },
                    modifier = Modifier.testTag("hud_keyboard_toggle")
                ) {
                    Icon(
                        imageVector = Icons.Default.Keyboard,
                        contentDescription = "Toggle text command input",
                        tint = if (showTextInput) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onStopOrPause,
                    modifier = Modifier.testTag("hud_stop_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = stringResource(R.string.hud_stop),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }

                IconButton(
                    onClick = onDismissHud,
                    modifier = Modifier.testTag("hud_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Hide HUD",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            // Streaming text-only response line (Arabic RTL & English LTR automatic)
            val displayMessage = uiState.liveResponseText.ifBlank { uiState.statusDetail }
            Text(
                text = displayMessage,
                style = MaterialTheme.typography.bodyMedium.copy(
                    textDirection = TextDirection.Content
                ),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp)
            )

            // Inline LocalGatekeeper [Confirm] / [Cancel] Banner
            AnimatedVisibility(
                visible = uiState.pendingConfirmation != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                uiState.pendingConfirmation?.let { pending ->
                    Surface(
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = Icons.Default.Security,
                                    contentDescription = "Gatekeeper confirmation",
                                    tint = MaterialTheme.colorScheme.tertiary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = pending.summary,
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        textDirection = TextDirection.Content
                                    ),
                                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                                    maxLines = 2
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = onConfirmAction,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.secondary,
                                        contentColor = MaterialTheme.colorScheme.onSecondary
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("hud_confirm_button")
                                ) {
                                    Text(stringResource(R.string.hud_confirm))
                                }
                                OutlinedButton(
                                    onClick = onCancelAction,
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("hud_cancel_button")
                                ) {
                                    Text(stringResource(R.string.hud_cancel))
                                }
                            }
                        }
                    }
                }
            }

            // Inline Seamless Handoff [Resume] Banner
            AnimatedVisibility(
                visible = uiState.handoffReason != null,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                uiState.handoffReason?.let { reason ->
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = reason,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    textDirection = TextDirection.Content
                                ),
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Button(
                                onClick = onResumeHandoff,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("hud_resume_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(stringResource(R.string.hud_resume))
                            }
                        }
                    }
                }
            }

            // Quick Text Command Input
            AnimatedVisibility(
                visible = showTextInput,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedTextField(
                        value = draftCommand,
                        onValueChange = { draftCommand = it },
                        placeholder = {
                            Text(
                                text = stringResource(R.string.hud_input_placeholder),
                                style = MaterialTheme.typography.bodySmall
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (draftCommand.isNotBlank()) {
                                    onSendCommand(draftCommand)
                                    draftCommand = ""
                                    showTextInput = false
                                    onToggleInputFocus(false)
                                }
                            }
                        ),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("hud_command_input")
                    )
                    IconButton(
                        onClick = {
                            if (draftCommand.isNotBlank()) {
                                onSendCommand(draftCommand)
                                draftCommand = ""
                                showTextInput = false
                                onToggleInputFocus(false)
                            }
                        },
                        modifier = Modifier.testTag("hud_send_command_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "Send command",
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}
