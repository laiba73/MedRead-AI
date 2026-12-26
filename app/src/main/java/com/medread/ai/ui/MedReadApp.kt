package com.medread.ai.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.medread.ai.R
import com.medread.ai.MedReadViewModel
import com.medread.ai.StatusTone
import com.medread.ai.UiState
import com.medread.ai.core.ScanState
import com.medread.ai.core.VoiceSetupMessages

@Composable
fun MedReadApp(viewModel: MedReadViewModel) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    var cameraGranted by remember { mutableStateOf(hasPermission(context, Manifest.permission.CAMERA)) }
    var micGranted by remember { mutableStateOf(hasPermission(context, Manifest.permission.RECORD_AUDIO)) }
    var permissionRequested by rememberSaveable { mutableStateOf(false) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        permissionRequested = true
        cameraGranted = hasPermission(context, Manifest.permission.CAMERA)
        micGranted = hasPermission(context, Manifest.permission.RECORD_AUDIO)
        viewModel.onMicrophonePermissionChanged(micGranted)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                cameraGranted = hasPermission(context, Manifest.permission.CAMERA)
                micGranted = hasPermission(context, Manifest.permission.RECORD_AUDIO)
                viewModel.onMicrophonePermissionChanged(micGranted)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(micGranted) {
        viewModel.onMicrophonePermissionChanged(micGranted)
    }

    val requestCameraAndMic: () -> Unit = {
        permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }
    val requestMicOnly: () -> Unit = {
        permissionLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
    }
    val openAppSettingsAction: () -> Unit = { openAppSettings(context) }
    val openSystemSettingsAction: () -> Unit = { openSystemSettings(context) }

    MedReadTheme {
        if (!cameraGranted) {
            PermissionGate(
                uiState = uiState,
                permissionRequested = permissionRequested,
                onRequestPermissions = requestCameraAndMic,
                onOpenAppSettings = openAppSettingsAction,
                onRetryVoice = viewModel::retryVoiceSetup,
                onOpenSystemSettings = openSystemSettingsAction,
            )
        } else {
            MainScreen(
                viewModel = viewModel,
                uiState = uiState,
                onRequestMicrophone = requestMicOnly,
                onOpenAppSettings = openAppSettingsAction,
                onOpenSystemSettings = openSystemSettingsAction,
            )
        }
    }
}

@Composable
private fun PermissionGate(
    uiState: UiState,
    permissionRequested: Boolean,
    onRequestPermissions: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onRetryVoice: () -> Unit,
    onOpenSystemSettings: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(HighContrastBlack)) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.systemBars)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_medread_logo),
                    contentDescription = "MedRead AI logo: a medicine capsule with reading lines inside scan brackets.",
                    modifier = Modifier.size(88.dp),
                )
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "MedRead AI",
                        color = HighContrastYellow,
                        fontSize = 34.sp,
                        lineHeight = 40.sp,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        text = "Created by Laiba",
                        color = HighContrastWhite,
                        fontSize = 19.sp,
                        lineHeight = 24.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            Spacer(Modifier.height(14.dp))
            Text(
                text = "Reads medicine names and printed expiry dates completely offline.",
                color = HighContrastWhite,
                fontSize = 26.sp,
                lineHeight = 34.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(22.dp))
            PermissionPoint("Camera", "Reads the medicine box. Photos are never saved.")
            PermissionPoint(
                "Microphone",
                "For hands-free voice commands: Scan, Read, Repeat, Torch on, Torch off, and Stop. " +
                    "If you say no, tapping the screen and the buttons still work.",
            )
            PermissionPoint("Offline", "No internet permission. Nothing is uploaded. No account is needed.")
            Spacer(Modifier.height(18.dp))

            if (permissionRequested) {
                Text(
                    text = "Camera permission is required to scan. If Android no longer shows the permission " +
                        "prompt, open app settings and allow Camera.",
                    color = HighContrastYellow,
                    fontSize = 20.sp,
                    lineHeight = 27.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(16.dp))
            }

            Button(
                onClick = onRequestPermissions,
                modifier = Modifier.fillMaxWidth().heightIn(min = 72.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = HighContrastYellow,
                    contentColor = HighContrastBlack,
                ),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            ) {
                Text(
                    text = if (permissionRequested) "Allow camera and microphone" else "Continue",
                    fontSize = 24.sp,
                    lineHeight = 30.sp,
                    fontWeight = FontWeight.ExtraBold,
                    textAlign = TextAlign.Center,
                )
            }

            if (permissionRequested) {
                Spacer(Modifier.height(12.dp))
                OutlinedButton(
                    onClick = onOpenAppSettings,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(3.dp, HighContrastYellow),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = HighContrastYellow),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                ) {
                    Text(text = "Open app settings", fontSize = 22.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (uiState.ttsSetupMissing) {
                val notice = VoiceSetupMessages.notice(ttsMissing = true, speechMissing = false, micDenied = false)
                if (notice != null) {
                    Spacer(Modifier.height(20.dp))
                    VoiceNoticeCard(text = notice, onRetry = onRetryVoice, onOpenSettings = onOpenSystemSettings)
                }
            }
        }
    }
}

@Composable
private fun PermissionPoint(title: String, body: String) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp).semantics(mergeDescendants = true) {},
    ) {
        Text(text = title, color = HighContrastYellow, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold)
        Text(text = body, color = HighContrastWhite, fontSize = 20.sp, lineHeight = 28.sp)
    }
}

private fun hasPermission(context: Context, permission: String): Boolean =
    ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

private fun openAppSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", context.packageName, null),
    ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        // Settings app unavailable; nothing else can be opened safely.
    }
}

private fun openSystemSettings(context: Context) {
    val intent = Intent(Settings.ACTION_SETTINGS).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
    try {
        context.startActivity(intent)
    } catch (_: Exception) {
        // Settings app unavailable.
    }
}
@Composable
private fun MainScreen(
    viewModel: MedReadViewModel,
    uiState: UiState,
    onRequestMicrophone: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onOpenSystemSettings: () -> Unit,
) {
    Box(Modifier.fillMaxSize().background(HighContrastBlack)) {
        CameraPreview(viewModel = viewModel, modifier = Modifier.fillMaxSize())

        // Transparent tap target above the preview and below the controls. Any tap on the camera view starts
        // a scan, cancels a scan, or silences speech immediately.
        val previewInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable(
                    interactionSource = previewInteraction,
                    indication = null,
                    onClickLabel = "Scan or stop",
                    role = Role.Button,
                    onClick = viewModel::onPreviewTap,
                )
                .semantics {
                    contentDescription = "Camera preview. Tap anywhere to scan. Tap again to stop scanning or speaking."
                },
        )

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            StatusBanner(text = uiState.statusText, tone = uiState.statusTone)

            if (uiState.microphoneDenied && !uiState.microphonePermissionGranted) {
                ActionNoticeCard(
                    text = VoiceSetupMessages.MIC_DENIED,
                    primaryLabel = "Allow microphone",
                    onPrimary = onRequestMicrophone,
                    secondaryLabel = "Open app settings",
                    onSecondary = onOpenAppSettings,
                )
            }

            val offlineNotice = VoiceSetupMessages.notice(
                ttsMissing = uiState.ttsSetupMissing,
                speechMissing = uiState.speechSetupMissing,
                micDenied = false,
            )
            if (offlineNotice != null) {
                VoiceNoticeCard(
                    text = offlineNotice,
                    onRetry = viewModel::retryVoiceSetup,
                    onOpenSettings = onOpenSystemSettings,
                )
            }
        }

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal))
                .padding(horizontal = 10.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ControlButton(
                label = "Scan",
                description = "Scan medicine box now. Starts reading the medicine name and expiry date.",
                enabled = uiState.scanState == ScanState.IDLE,
                onClick = viewModel::onScanButton,
                modifier = Modifier.weight(1f),
            )
            ControlButton(
                label = "Repeat",
                description = "Repeat the last result.",
                enabled = uiState.scanState != ScanState.SCANNING,
                onClick = viewModel::onRepeatButton,
                modifier = Modifier.weight(1f),
            )
            ControlButton(
                label = "Torch",
                description = if (uiState.torchOn) "Torch is on. Turn torch off." else "Torch is off. Turn torch on.",
                enabled = uiState.cameraReady,
                onClick = viewModel::onTorchButton,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun VoiceNoticeCard(text: String, onRetry: () -> Unit, onOpenSettings: () -> Unit) {
    ActionNoticeCard(
        text = text,
        primaryLabel = "Retry voice",
        onPrimary = onRetry,
        secondaryLabel = "Open settings",
        onSecondary = onOpenSettings,
    )
}

@Composable
private fun ActionNoticeCard(
    text: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
) {
    Surface(
        color = MutedDark,
        contentColor = HighContrastWhite,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(2.dp, HighContrastYellow),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(
                text = text,
                color = HighContrastWhite,
                fontSize = 17.sp,
                lineHeight = 23.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 170.dp)
                    .verticalScroll(rememberScrollState()),
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = onPrimary,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(2.dp, HighContrastYellow),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = HighContrastYellow),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    Text(text = primaryLabel, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
                OutlinedButton(
                    onClick = onSecondary,
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(2.dp, HighContrastYellow),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = HighContrastYellow),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp),
                ) {
                    Text(text = secondaryLabel, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }
    }
}
@Composable
private fun StatusBanner(text: String, tone: StatusTone) {
    val urgent = tone == StatusTone.URGENT
    val background = if (urgent) HighContrastYellow else HighContrastBlack
    val foreground = if (urgent) HighContrastBlack else HighContrastWhite
    Surface(
        color = background,
        contentColor = foreground,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(4.dp, HighContrastYellow),
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                liveRegion = if (urgent) LiveRegionMode.Assertive else LiveRegionMode.Polite
                contentDescription = "Status: $text"
            },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_medread_logo),
                contentDescription = null,
                modifier = Modifier.size(40.dp),
            )
            Spacer(Modifier.width(10.dp))
            Text(
                text = text,
                color = foreground,
                fontSize = if (urgent) 28.sp else 25.sp,
                lineHeight = if (urgent) 34.sp else 31.sp,
                fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun ControlButton(
    label: String,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 80.dp)
            .semantics { contentDescription = description },
        shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = HighContrastYellow,
            contentColor = HighContrastBlack,
            disabledContainerColor = DisabledDark,
            disabledContentColor = DisabledLight,
        ),
        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            fontSize = 21.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
            color = Color.Unspecified,
        )
    }
}
