package com.skydroid.agent.ui.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AccessibilityNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Contacts
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.skydroid.agent.core.AgentSessionController
import com.skydroid.agent.core.VaultSettings
import com.skydroid.agent.engine.AgentAccessibilityService

data class PermissionReadiness(
    val accessibilityEnabled: Boolean,
    val overlayGranted: Boolean,
    val micGranted: Boolean,
    val notificationsGranted: Boolean,
    val contactsGranted: Boolean,
    val apiKeyConfigured: Boolean
) {
    val coreStepsCompleted: Int
        get() = listOf(accessibilityEnabled, overlayGranted, micGranted, apiKeyConfigured).count { it }
    val allCoreReady: Boolean
        get() = accessibilityEnabled && overlayGranted && micGranted && apiKeyConfigured
}

fun checkPermissionReadiness(context: Context, apiKeyConfigured: Boolean): PermissionReadiness {
    val mic = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED
    val notifications = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    } else {
        true
    }
    val contacts = ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) ==
        PackageManager.PERMISSION_GRANTED
    return PermissionReadiness(
        accessibilityEnabled = AgentAccessibilityService.isConnected.value,
        overlayGranted = Settings.canDrawOverlays(context),
        micGranted = mic,
        notificationsGranted = notifications,
        contactsGranted = contacts,
        apiKeyConfigured = apiKeyConfigured
    )
}

/**
 * Visual step-by-step setup guide for Android 14-17 sideloaded APKs, including
 * "Allow restricted settings" in App Info, Accessibility Service, Overlay HUD,
 * Microphone/Notifications, and optional Contacts permission.
 */
@Composable
fun OnboardingScreen(
    controller: AgentSessionController,
    onNavigateToSettings: () -> Unit,
    onNavigateToDeck: () -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val vaultSettings by controller.keyVault.settingsFlow.collectAsStateWithLifecycle(VaultSettings())
    val accessibilityConnected by AgentAccessibilityService.isConnected.collectAsStateWithLifecycle()
    var refreshTrigger by remember { mutableIntStateOf(0) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTrigger++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val micAndNotifLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshTrigger++
    }

    val contactsLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        refreshTrigger++
    }

    val readiness = remember(refreshTrigger, accessibilityConnected, vaultSettings.hasApiKey) {
        checkPermissionReadiness(context, vaultSettings.hasApiKey)
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp)
            ) {
                Text(
                    text = "ANDROID 14–17 SETUP",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Prepare SkyDroid for Autonomous Flight",
                    style = MaterialTheme.typography.headlineMedium,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "${readiness.coreStepsCompleted}/4 core permissions ready. No Root, No Shizuku, and zero telemetry.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        // Step 1: Android 14-17 Restricted Settings + Accessibility Service
        item {
            SetupStepCard(
                stepLabel = "STEP 01 · CRITICAL FOR SIDELOADED APKS",
                title = "Unlock Restricted Settings & Accessibility",
                description = if (readiness.accessibilityEnabled) {
                    "SkyDroid Accessibility Service is live and inspecting Set-of-Mark UI trees."
                } else {
                    "On Android 14–17, sideloaded APKs lock Accessibility until unlocked: open App Info -> tap the 3-dot menu (top right) -> \"Allow restricted settings\", then enable SkyDroid in Accessibility."
                },
                icon = if (readiness.accessibilityEnabled) Icons.Default.AccessibilityNew else Icons.Default.LockOpen,
                isDone = readiness.accessibilityEnabled,
                modifier = Modifier.widthIn(max = 600.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val appInfoIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", context.packageName, null)
                            }
                            context.startActivity(appInfoIntent)
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("onboarding_app_info_button")
                    ) {
                        Text("1. App Info")
                    }
                    Button(
                        onClick = {
                            context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                        },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("onboarding_accessibility_button")
                    ) {
                        Text("2. Accessibility")
                    }
                }
            }
        }

        // Step 2: Skydive HUD Overlay
        item {
            SetupStepCard(
                stepLabel = "STEP 02 · FLOATING SKYDIVE HUD & BAL MITIGATION",
                title = "Display Over Other Apps",
                description = "Allows SkyDroid to keep the compact translucent text pill and 150 ms pre-tap highlight halo visible across apps.",
                icon = Icons.Default.Layers,
                isDone = readiness.overlayGranted,
                modifier = Modifier.widthIn(max = 600.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        val intent = Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                        context.startActivity(intent)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_overlay_button")
                ) {
                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(if (readiness.overlayGranted) "Overlay Granted" else "Allow Overlay Permission")
                }
            }
        }

        // Step 3: Microphone & Foreground Notifications
        item {
            val done = readiness.micGranted && readiness.notificationsGranted
            SetupStepCard(
                stepLabel = "STEP 03 · REAL-TIME VOICE STEERING",
                title = "Microphone & Live Status Notification",
                description = "Streams 16 kHz mono PCM for instant voice steering & barge-in. SkyDroid strictly mutes all agent audio output.",
                icon = if (readiness.micGranted) Icons.Default.NotificationsActive else Icons.Default.Mic,
                isDone = done,
                modifier = Modifier.widthIn(max = 600.dp)
            ) {
                FilledTonalButton(
                    onClick = {
                        val perms = buildList {
                            add(Manifest.permission.RECORD_AUDIO)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }.toTypedArray()
                        micAndNotifLauncher.launch(perms)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_mic_button")
                ) {
                    Text(if (done) "Microphone & Notifications Ready" else "Grant Mic & Notification Access")
                }
            }
        }

        // Step 4: BYOK Gemini API Key
        item {
            SetupStepCard(
                stepLabel = "STEP 04 · BRING YOUR OWN KEY (AES-256-GCM)",
                title = "Connect Google AI Studio API Key",
                description = if (readiness.apiKeyConfigured) {
                    "Encrypted key stored in Android Keystore (${vaultSettings.maskedKeyPreview})."
                } else {
                    "SkyDroid v1.0 needs only ONE Google AI Studio / Gemini API key, encrypted locally via Android Keystore."
                },
                icon = Icons.Default.VpnKey,
                isDone = readiness.apiKeyConfigured,
                modifier = Modifier.widthIn(max = 600.dp)
            ) {
                FilledTonalButton(
                    onClick = onNavigateToSettings,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_open_settings_button")
                ) {
                    Text(if (readiness.apiKeyConfigured) "Manage Key Vault" else "Configure Gemini API Key")
                }
            }
        }

        // Step 5 (Optional): Contacts for WhatsApp Fast Path
        item {
            SetupStepCard(
                stepLabel = "OPTIONAL · ZERO-UI WHATSAPP DRAFT FAST PATH",
                title = "Contacts Lookup",
                description = "Lets open_whatsapp(contact_name, message) resolve contact numbers locally via ContactsContract without scrolling WhatsApp.",
                icon = Icons.Default.Contacts,
                isDone = readiness.contactsGranted,
                modifier = Modifier.widthIn(max = 600.dp)
            ) {
                OutlinedButton(
                    onClick = { contactsLauncher.launch(Manifest.permission.READ_CONTACTS) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("onboarding_contacts_button")
                ) {
                    Text(if (readiness.contactsGranted) "Contacts Granted" else "Grant Optional Contacts Access")
                }
            }
        }

        if (readiness.allCoreReady) {
            item {
                Button(
                    onClick = onNavigateToDeck,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp)
                        .testTag("onboarding_launch_deck_button")
                ) {
                    Text("All Core Systems Ready — Open Live Deck")
                }
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun SetupStepCard(
    stepLabel: String,
    title: String,
    description: String,
    icon: ImageVector,
    isDone: Boolean,
    modifier: Modifier = Modifier,
    actions: @Composable () -> Unit
) {
    val borderColor = if (isDone) {
        MaterialTheme.colorScheme.secondary.copy(alpha = 0.55f)
    } else {
        MaterialTheme.colorScheme.outline
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, borderColor),
        tonalElevation = 2.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = if (isDone) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = stepLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (isDone) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary
                    )
                }
                Icon(
                    imageVector = if (isDone) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                    contentDescription = if (isDone) "Completed" else "Pending",
                    tint = if (isDone) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(22.dp)
                )
            }

            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = description,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            actions()
        }
    }
}
