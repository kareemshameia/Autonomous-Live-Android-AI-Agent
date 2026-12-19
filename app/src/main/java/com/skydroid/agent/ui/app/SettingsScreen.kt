package com.skydroid.agent.ui.app

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.filled.WifiTethering
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.skydroid.agent.brain.BrainConfig
import com.skydroid.agent.brain.BrainProvider
import com.skydroid.agent.brain.GeminiLiveAdapter
import com.skydroid.agent.core.AgentSessionController
import com.skydroid.agent.core.VaultSettings
import kotlinx.coroutines.launch
import kotlin.math.roundToLong

/**
 * Provider selector (Gemini Live 1 default + Qwen v1.1 preview), Android Keystore AES-256-GCM
 * API key vault, live Google AI Studio connection test, and idle quota protection controls.
 */
@Composable
fun SettingsScreen(
    controller: AgentSessionController,
    modifier: Modifier = Modifier
) {
    val scope = rememberCoroutineScope()
    val settings by controller.keyVault.settingsFlow.collectAsStateWithLifecycle(VaultSettings())

    var apiKeyInput by remember { mutableStateOf("") }
    var showKeyText by remember { mutableStateOf(false) }
    var modelInput by remember { mutableStateOf(settings.modelId) }
    var idleSlider by remember { mutableFloatStateOf(settings.idleDisconnectSeconds.toFloat()) }

    var isTesting by remember { mutableStateOf(false) }
    var statusBanner by remember { mutableStateOf<Pair<Boolean, String>?>(null) }

    LaunchedEffect(settings.modelId) {
        if (modelInput != settings.modelId) {
            modelInput = settings.modelId
        }
    }
    LaunchedEffect(settings.idleDisconnectSeconds) {
        idleSlider = settings.idleDisconnectSeconds.toFloat()
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            ) {
                Text(
                    text = "SINGLE-BRAIN CONFIGURATION",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.settings_title),
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }

        // Provider Selector Card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Memory,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Live Brain Provider", style = MaterialTheme.typography.titleLarge)
                    }

                    BrainProvider.entries.forEach { provider ->
                        val selected = settings.provider == provider
                        Surface(
                            onClick = {
                                scope.launch { controller.keyVault.saveProvider(provider) }
                            },
                            shape = RoundedCornerShape(14.dp),
                            color = if (selected) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("provider_${provider.id}")
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = provider.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = if (selected) {
                                            MaterialTheme.colorScheme.onPrimaryContainer
                                        } else {
                                            MaterialTheme.colorScheme.onSurface
                                        }
                                    )
                                    Text(
                                        text = if (provider.isAvailableInV1) {
                                            "Active v1.0 · WebSocket + outputAudioTranscription + Sliding Window"
                                        } else {
                                            "Documented v1.1 LiveBrainAdapter plugin stub"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (selected) {
                                    Icon(
                                        imageVector = Icons.Default.CheckCircle,
                                        contentDescription = "Selected provider",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Android Keystore AES-GCM Key Vault Card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Default.Key,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Google AI Studio Key Vault", style = MaterialTheme.typography.titleLarge)
                        }
                    }

                    Text(
                        text = if (settings.hasApiKey) {
                            "Encrypted in Android Keystore: ${settings.maskedKeyPreview}"
                        } else {
                            "BYOK mode: paste your Google AI Studio Gemini API key. Encrypted on-device with AES-256-GCM."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (settings.hasApiKey) {
                            MaterialTheme.colorScheme.secondary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )

                    OutlinedTextField(
                        value = apiKeyInput,
                        onValueChange = { apiKeyInput = it },
                        label = { Text("Gemini API Key") },
                        placeholder = { Text("Paste key from aistudio.google.com") },
                        singleLine = true,
                        visualTransformation = if (showKeyText) {
                            VisualTransformation.None
                        } else {
                            PasswordVisualTransformation()
                        },
                        trailingIcon = {
                            IconButton(
                                onClick = { showKeyText = !showKeyText },
                                modifier = Modifier.testTag("settings_toggle_key_visibility")
                            ) {
                                Icon(
                                    imageVector = if (showKeyText) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showKeyText) "Hide API key" else "Show API key"
                                )
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_api_key_input")
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                scope.launch {
                                    if (apiKeyInput.isBlank()) {
                                        statusBanner = false to "Enter an API key before saving."
                                    } else {
                                        controller.keyVault.saveApiKey(apiKeyInput)
                                        apiKeyInput = ""
                                        statusBanner = true to "API key encrypted and stored in Android Keystore."
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_save_key_button")
                        ) {
                            Text(stringResource(R.string.key_save))
                        }

                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    isTesting = true
                                    statusBanner = null
                                    val candidate = apiKeyInput.trim().ifBlank {
                                        controller.keyVault.loadApiKey().orEmpty()
                                    }
                                    val res = GeminiLiveAdapter.testApiKeyConnection(candidate)
                                    isTesting = false
                                    statusBanner = res.fold(
                                        onSuccess = { msg -> true to msg },
                                        onFailure = { err -> false to (err.message ?: "Connection failed") }
                                    )
                                }
                            },
                            enabled = !isTesting,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings_test_connection_button")
                        ) {
                            if (isTesting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                            } else {
                                Icon(Icons.Default.WifiTethering, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                            }
                            Text(stringResource(R.string.key_test))
                        }
                    }

                    if (settings.hasApiKey) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    controller.keyVault.clearApiKey()
                                    statusBanner = true to "Stored API key wiped from vault."
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("settings_clear_key_button")
                        ) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(R.string.key_clear))
                        }
                    }

                    statusBanner?.let { (ok, msg) ->
                        Surface(
                            color = if (ok) {
                                MaterialTheme.colorScheme.secondaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = if (ok) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                                    contentDescription = null,
                                    tint = if (ok) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(18.dp)
                                )
                                Text(
                                    text = msg,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (ok) {
                                        MaterialTheme.colorScheme.onSecondaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onErrorContainer
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }

        // Model & Quota Optimization Card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text("Live Model & Quota Tuning", style = MaterialTheme.typography.titleLarge)

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = modelInput == BrainConfig.DEFAULT_GEMINI_LIVE_MODEL,
                            onClick = {
                                modelInput = BrainConfig.DEFAULT_GEMINI_LIVE_MODEL
                                scope.launch { controller.keyVault.saveModelId(modelInput) }
                            },
                            label = { Text("Gemini 2.5 Live") },
                            modifier = Modifier.testTag("model_chip_25")
                        )
                        FilterChip(
                            selected = modelInput == BrainConfig.FALLBACK_GEMINI_LIVE_MODEL,
                            onClick = {
                                modelInput = BrainConfig.FALLBACK_GEMINI_LIVE_MODEL
                                scope.launch { controller.keyVault.saveModelId(modelInput) }
                            },
                            label = { Text("Gemini 2.0 Live") },
                            modifier = Modifier.testTag("model_chip_20")
                        )
                    }

                    OutlinedTextField(
                        value = modelInput,
                        onValueChange = {
                            modelInput = it
                            scope.launch { controller.keyVault.saveModelId(it) }
                        },
                        label = { Text("WebSocket Model ID") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("settings_model_id_input")
                    )

                    Spacer(modifier = Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Warm Idle Auto-Disconnect", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${idleSlider.roundToLong()}s",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = idleSlider,
                        onValueChange = { idleSlider = it },
                        onValueChangeFinished = {
                            scope.launch { controller.keyVault.saveIdleDisconnectSeconds(idleSlider.roundToLong()) }
                        },
                        valueRange = 45f..60f,
                        steps = 2,
                        modifier = Modifier.testTag("settings_idle_slider")
                    )
                    Text(
                        text = "Keeps the live socket warm for follow-ups, then disconnects automatically to protect free-tier quota.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Security & Privacy Architecture Guarantees Card
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(20.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Security,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Hardcoded Local Safeguards", style = MaterialTheme.typography.titleLarge)
                    }
                    Text(
                        text = "• Strictly zero audio playback (incoming audio chunks dropped locally)\n" +
                            "• Zero screenshots written to persistent storage (RAM buffer pool only)\n" +
                            "• Hardcoded EN/AR Gatekeeper blocks Send, Pay, Buy, Delete, Post, Transfer\n" +
                            "• Automatic Seamless Handoff pauses video on password/OTP screens\n" +
                            "• Instant physical touch & voice barge-in interruption via GenerationGuard",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}
