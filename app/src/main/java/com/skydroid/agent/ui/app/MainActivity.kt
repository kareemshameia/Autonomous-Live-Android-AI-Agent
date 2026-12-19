package com.skydroid.agent.ui.app

import android.app.Activity
import android.media.projection.MediaProjectionManager
import android.os.Bundle
import android.os.Debug
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radar
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shield
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Radar
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.R
import com.example.ui.theme.SkyDroidTheme
import com.skydroid.agent.brain.SessionState
import com.skydroid.agent.core.ActionLogEntry
import com.skydroid.agent.core.AgentSessionController
import com.skydroid.agent.core.AgentUiState
import com.skydroid.agent.core.VaultSettings
import com.skydroid.agent.engine.AgentAccessibilityService
import com.skydroid.agent.ui.overlay.OverlayHostService
import com.skydroid.agent.voice.AgentForegroundService
import kotlinx.coroutines.delay

private const val ROUTE_DECK = "live_deck"
private const val ROUTE_SETUP = "onboarding_setup"
private const val ROUTE_SETTINGS = "settings_vault"

private data class NavTab(
    val route: String,
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector,
    val testTag: String
)

private val NAV_TABS = listOf(
    NavTab(ROUTE_DECK, R.string.nav_deck, Icons.Filled.Radar, Icons.Outlined.Radar, "nav_tab_deck"),
    NavTab(ROUTE_SETUP, R.string.nav_setup, Icons.Filled.Shield, Icons.Outlined.Shield, "nav_tab_setup"),
    NavTab(ROUTE_SETTINGS, R.string.nav_settings, Icons.Filled.Settings, Icons.Outlined.Settings, "nav_tab_settings")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val controller = AgentSessionController.getInstance(applicationContext)
        setContent {
            SkyDroidTheme(darkTheme = true) {
                SkyDroidRootShell(controller = controller)
            }
        }
    }
}

@Composable
private fun SkyDroidRootShell(controller: AgentSessionController) {
    val navController = rememberNavController()
    val backStack by navController.currentBackStackEntryAsState()
    val currentRoute = backStack?.destination?.route ?: ROUTE_DECK

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            bottomBar = {
                if (!useNavigationRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        windowInsets = WindowInsets.navigationBars
                    ) {
                        NAV_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationBarItem(
                                selected = selected,
                                onClick = {
                                    if (!selected) {
                                        navController.navigate(tab.route) {
                                            popUpTo(ROUTE_DECK) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useNavigationRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        Spacer(modifier = Modifier.height(16.dp))
                        NAV_TABS.forEach { tab ->
                            val selected = currentRoute == tab.route
                            NavigationRailItem(
                                selected = selected,
                                onClick = {
                                    if (!selected) {
                                        navController.navigate(tab.route) {
                                            popUpTo(ROUTE_DECK) { saveState = true }
                                            launchSingleTop = true
                                            restoreState = true
                                        }
                                    }
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                        contentDescription = stringResource(tab.labelRes)
                                    )
                                },
                                label = { Text(stringResource(tab.labelRes)) },
                                modifier = Modifier.testTag(tab.testTag)
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = ROUTE_DECK,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(ROUTE_DECK) {
                        LiveControlDeckScreen(
                            controller = controller,
                            onOpenSetup = {
                                navController.navigate(ROUTE_SETUP) { launchSingleTop = true }
                            },
                            onOpenSettings = {
                                navController.navigate(ROUTE_SETTINGS) { launchSingleTop = true }
                            }
                        )
                    }
                    composable(ROUTE_SETUP) {
                        OnboardingScreen(
                            controller = controller,
                            onNavigateToSettings = {
                                navController.navigate(ROUTE_SETTINGS) { launchSingleTop = true }
                            },
                            onNavigateToDeck = {
                                navController.navigate(ROUTE_DECK) {
                                    popUpTo(ROUTE_DECK) { inclusive = true }
                                }
                            }
                        )
                    }
                    composable(ROUTE_SETTINGS) {
                        SettingsScreen(controller = controller)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LiveControlDeckScreen(
    controller: AgentSessionController,
    onOpenSetup: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by controller.uiState.collectAsStateWithLifecycle()
    val vaultSettings by controller.keyVault.settingsFlow.collectAsStateWithLifecycle(VaultSettings())
    val accessibilityConnected by AgentAccessibilityService.isConnected.collectAsStateWithLifecycle()

    var refreshTick by remember { mutableIntStateOf(0) }
    var ramUsageMb by remember { mutableIntStateOf(sampleAppRamMb()) }
    var quickCommand by remember { mutableStateOf("") }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        while (true) {
            ramUsageMb = sampleAppRamMb()
            delay(2_500L)
        }
    }

    val readiness = remember(refreshTick, accessibilityConnected, vaultSettings.hasApiKey) {
        checkPermissionReadiness(context, vaultSettings.hasApiKey)
    }

    val mediaProjectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (Settings.canDrawOverlays(context)) {
            OverlayHostService.show(context)
        }
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            AgentForegroundService.startWithProjection(context, result.resultCode, result.data!!)
        } else {
            // User declined MediaProjection -> seamless SilentScreenshotter Accessibility fallback
            AgentForegroundService.startFallback(context)
        }
    }

    val documentPickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            controller.setAttachedDocumentUri(uri.toString())
        }
    }

    val isSessionRunning = uiState.sessionState != SessionState.DISCONNECTED &&
        uiState.sessionState != SessionState.ERROR

    val primaryGlow = MaterialTheme.colorScheme.primary
    val activeGlow = MaterialTheme.colorScheme.secondary

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Brand Header + RAM Budget Pill
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "SKYDROID · v1.0 LIVE AGENT",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = "Live Control Deck",
                        style = MaterialTheme.typography.displaySmall,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                }

                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = if (ramUsageMb <= 80) {
                        MaterialTheme.colorScheme.secondaryContainer
                    } else {
                        MaterialTheme.colorScheme.tertiaryContainer
                    },
                    border = BorderStroke(
                        1.dp,
                        if (ramUsageMb <= 80) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary
                    )
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.End
                    ) {
                        Text(
                            text = "${ramUsageMb} MB",
                            style = MaterialTheme.typography.labelLarge,
                            color = if (ramUsageMb <= 80) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            }
                        )
                        Text(
                            text = "RAM / 80MB",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Hero Live Session Console Card with Atmospheric Radial Glow
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(24.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(
                    1.dp,
                    if (isSessionRunning) activeGlow.copy(alpha = 0.65f) else MaterialTheme.colorScheme.outline
                )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            val glowColor = if (isSessionRunning) activeGlow else primaryGlow
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(glowColor.copy(alpha = 0.18f), glowColor.copy(alpha = 0f)),
                                    center = Offset(size.width * 0.85f, size.height * 0.18f),
                                    radius = size.width * 0.72f
                                )
                            )
                        }
                        .padding(18.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                shape = CircleShape,
                                color = if (isSessionRunning) {
                                    MaterialTheme.colorScheme.secondaryContainer
                                } else {
                                    MaterialTheme.colorScheme.primaryContainer
                                }
                            ) {
                                Text(
                                    text = uiState.sessionState.name.replace('_', ' '),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isSessionRunning) {
                                        MaterialTheme.colorScheme.secondary
                                    } else {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                                )
                            }

                            Text(
                                text = "GEN #${uiState.generationId} · AUDIO MUTED",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        Text(
                            text = uiState.liveResponseText.ifBlank { uiState.statusDetail },
                            style = MaterialTheme.typography.bodyLarge.copy(
                                textDirection = TextDirection.Content
                            ),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 4,
                            overflow = TextOverflow.Ellipsis
                        )

                        // Telemetry Metric Strip
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            TelemetryTile(
                                label = "VISION",
                                value = if (uiState.visionTelemetry.isStreaming) {
                                    "${"%.1f".format(uiState.visionTelemetry.currentFps)} FPS"
                                } else {
                                    "IDLE"
                                },
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryTile(
                                label = "FRAME",
                                value = if (uiState.visionTelemetry.lastFrameKb > 0) {
                                    "${uiState.visionTelemetry.lastFrameKb} KB"
                                } else {
                                    "480px"
                                },
                                modifier = Modifier.weight(1f)
                            )
                            TelemetryTile(
                                label = "SOM",
                                value = "${uiState.visionTelemetry.lastBadgeCount} TAGS",
                                modifier = Modifier.weight(1f)
                            )
                        }

                        // Primary Launch / Stop & HUD Buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            if (!isSessionRunning) {
                                Button(
                                    onClick = {
                                        if (!readiness.apiKeyConfigured) {
                                            onOpenSettings()
                                        } else {
                                            val mpm = context.getSystemService(MediaProjectionManager::class.java)
                                            mediaProjectionLauncher.launch(mpm.createScreenCaptureIntent())
                                        }
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("deck_launch_live_button")
                                ) {
                                    Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(
                                        if (readiness.apiKeyConfigured) {
                                            stringResource(R.string.action_start_live)
                                        } else {
                                            "Add Gemini Key"
                                        }
                                    )
                                }
                            } else {
                                Button(
                                    onClick = {
                                        AgentForegroundService.stop(context)
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = MaterialTheme.colorScheme.error,
                                        contentColor = MaterialTheme.colorScheme.onError
                                    ),
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("deck_stop_live_button")
                                ) {
                                    Icon(Icons.Default.Stop, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(stringResource(R.string.action_stop_live))
                                }
                            }

                            FilledTonalButton(
                                onClick = {
                                    if (!Settings.canDrawOverlays(context)) {
                                        onOpenSetup()
                                    } else if (uiState.isHudVisible) {
                                        OverlayHostService.hide(context)
                                    } else {
                                        OverlayHostService.show(context)
                                    }
                                },
                                modifier = Modifier.testTag("deck_toggle_hud_button")
                            ) {
                                Icon(Icons.Default.Layers, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (uiState.isHudVisible) "Hide HUD" else "HUD")
                            }
                        }

                        if (isSessionRunning) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = { controller.toggleMicMute() },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("deck_mic_mute_button")
                                ) {
                                    Icon(
                                        imageVector = if (uiState.isMicMuted) Icons.Default.MicOff else Icons.Default.Mic,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (uiState.isMicMuted) "Mic Muted" else "Mic Live")
                                }
                                OutlinedButton(
                                    onClick = { controller.interruptAndPause("Manual barge-in freeze") },
                                    modifier = Modifier
                                        .weight(1f)
                                        .testTag("deck_interrupt_button")
                                ) {
                                    Text("Barge-In Freeze")
                                }
                            }
                        }
                    }
                }
            }
        }

        // System Readiness Strip
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Preflight Readiness", style = MaterialTheme.typography.titleMedium)
                        Text(
                            text = "${readiness.coreStepsCompleted}/4 READY",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (readiness.allCoreReady) {
                                MaterialTheme.colorScheme.secondary
                            } else {
                                MaterialTheme.colorScheme.tertiary
                            }
                        )
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        ReadinessChip("Gemini Key", readiness.apiKeyConfigured, onOpenSettings)
                        ReadinessChip("Accessibility", readiness.accessibilityEnabled, onOpenSetup)
                        ReadinessChip("Overlay HUD", readiness.overlayGranted, onOpenSetup)
                        ReadinessChip("Mic 16kHz", readiness.micGranted, onOpenSetup)
                    }
                }
            }
        }

        // Quick Text Steering + Local Document Attachment (PDF/TXT/CSV)
        item {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Command & Local Document Fast Path", style = MaterialTheme.typography.titleMedium)
                        IconButton(
                            onClick = {
                                documentPickerLauncher.launch(arrayOf("application/pdf", "text/plain", "text/csv"))
                            },
                            modifier = Modifier.testTag("deck_attach_doc_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.AttachFile,
                                contentDescription = "Attach PDF, TXT, or CSV",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    uiState.attachedDocumentUri?.let { uriStr ->
                        AssistChip(
                            onClick = { controller.setAttachedDocumentUri(null) },
                            label = {
                                Text(
                                    text = "Attached: ${uriStr.substringAfterLast('/').take(28)}",
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            },
                            trailingIcon = {
                                Icon(Icons.Default.Clear, contentDescription = "Remove attachment", modifier = Modifier.size(16.dp))
                            }
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = quickCommand,
                            onValueChange = { quickCommand = it },
                            placeholder = { Text("Type a task in English or العربية…") },
                            singleLine = true,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("deck_command_input")
                        )
                        IconButton(
                            onClick = {
                                if (quickCommand.isNotBlank()) {
                                    controller.sendQuickTextCommand(quickCommand)
                                    quickCommand = ""
                                }
                            },
                            enabled = isSessionRunning && quickCommand.isNotBlank(),
                            modifier = Modifier.testTag("deck_send_command_button")
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send command to live brain",
                                tint = if (isSessionRunning) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                }
                            )
                        }
                    }
                }
            }
        }

        // Cross-App Task Memory Inspector
        if (uiState.taskMemory.isNotEmpty()) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp),
                    shape = RoundedCornerShape(18.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    Icons.Default.Memory,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Cross-App Task Memory", style = MaterialTheme.typography.titleMedium)
                            }
                            OutlinedButton(onClick = { controller.clearTaskMemory() }) {
                                Text("Clear")
                            }
                        }
                        uiState.taskMemory.forEach { (k, v) ->
                            Text(
                                text = "$k: $v",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }

        // Recent Tool Execution Feed
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 600.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Recent Autonomous Actions", style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "${uiState.recentActions.size} logged",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        if (uiState.recentActions.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 600.dp),
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
                ) {
                    Row(
                        modifier = Modifier.padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Tune,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Tool calls (Set-of-Mark clicks, IntentFastPath, LocalFileReader, Gatekeeper checks) will stream here in real time.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(uiState.recentActions, key = { it.id }) { entry ->
                ActionLogRow(
                    entry = entry,
                    modifier = Modifier.widthIn(max = 600.dp)
                )
            }
        }

        item { Spacer(modifier = Modifier.height(16.dp)) }
    }
}

@Composable
private fun TelemetryTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
        }
    }
}

@Composable
private fun ReadinessChip(
    label: String,
    ready: Boolean,
    onClick: () -> Unit
) {
    AssistChip(
        onClick = onClick,
        label = { Text(label) },
        leadingIcon = {
            Icon(
                imageVector = if (ready) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = if (ready) "$label ready" else "$label required",
                tint = if (ready) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.tertiary,
                modifier = Modifier.size(16.dp)
            )
        }
    )
}

@Composable
private fun ActionLogRow(
    entry: ActionLogEntry,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = if (entry.succeeded) Icons.Default.CheckCircle else Icons.Default.ErrorOutline,
                contentDescription = if (entry.succeeded) "Succeeded" else "Blocked or failed",
                tint = if (entry.succeeded) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                modifier = Modifier.size(18.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entry.toolName,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = entry.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

private fun sampleAppRamMb(): Int {
    val memInfo = Debug.MemoryInfo()
    Debug.getMemoryInfo(memInfo)
    return (memInfo.totalPss / 1024).coerceAtLeast(1)
}
