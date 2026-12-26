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
import com.medread.ai.core.ResultMessages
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
        viewModel.onPermissionsChanged(cameraGranted, micGranted)
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                cameraGranted = hasPermission(context, Manifest.permission.CAMERA)
                micGranted = hasPermission(context, Manifest.permission.RECORD_AUDIO)
                viewModel.onPermissionsChanged(cameraGranted, micGranted)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(cameraGranted, micGranted) {
        viewModel.onPermissionsChanged(cameraGranted, micGranted)
    }

    val requestCameraAndMic: () -> Unit = {
        permissionLauncher.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }

    val openAppSettingsAction: () -> Unit = { openAppSettings(context) }

    MedReadTheme {
        if (!cameraGranted) {
            PermissionGate(
                uiState = uiState,
                permissionRequested = permissionRequested,
                onRequestPermissions = requestCameraAndMic,
                onOpenAppSettings = openAppSettingsAction,
            )
        } else {
            MainScreen(
                viewModel = viewModel,
                uiState = uiState,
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
                "For hands-free voice commands: Scan, Start scan, Start scanning, Repeat, Torch on, " +
                    "Torch off, and Stop. If you say no, tapping the screen still works.",
            )
            PermissionPoint("Offline", "No internet permission. Nothing is uploaded. No account is needed.")
            Text(
                text = "Android's permission dialog may need TalkBack or help the first time.",
                color = HighContrastWhite,
                fontSize = 18.sp,
                lineHeight = 25.sp,
            )
            if (uiState.ttsSetupMissing) {
                Spacer(Modifier.height(14.dp))
                NoticeCard(
                    text = VoiceSetupMessages.TTS_MISSING,
                    assertive = true,
                )
            }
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

@Composable
private fun MainScreen(
    viewModel: MedReadViewModel,
    uiState: UiState,
) {
    Box(Modifier.fillMaxSize().background(HighContrastBlack)) {
        CameraPreview(viewModel = viewModel, modifier = Modifier.fillMaxSize())

        // Transparent tap target above the preview as a backup control. Avoid command words in the
        // accessibility label so TalkBack speech cannot interfere with voice recognition.
        val previewInteraction = remember { MutableInteractionSource() }
        Box(
            modifier = Modifier
                .matchParentSize()
                .clickable(
                    interactionSource = previewInteraction,
                    indication = null,
                    onClickLabel = "Start or cancel",
                    role = Role.Button,
                    onClick = viewModel::onPreviewTap,
                )
                .semantics {
                    contentDescription = "Camera preview. Tap anywhere to start or cancel."
                },
        )

        Column(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal))
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusBanner(
                text = uiState.displayStatus.label,
                tone = uiState.statusTone,
            )

            if (uiState.microphoneDenied && !uiState.microphonePermissionGranted) {
                NoticeCard(
                    text = ResultMessages.MIC_PERMISSION_NEEDED,
                    assertive = false,
                )
            }
            if (uiState.ttsSetupMissing) {
                NoticeCard(
                    text = VoiceSetupMessages.TTS_MISSING,
                    assertive = true,
                )
            }
            if (uiState.cameraUnavailable) {
                NoticeCard(
                    text = ResultMessages.CAMERA_UNAVAILABLE,
                    assertive = true,
                )
            }
        }
    }
}

@Composable
private fun StatusBanner(text: String, tone: StatusTone) {
    val urgent = tone == StatusTone.URGENT
    val background = if (urgent) HighContrastYellow else HighContrastBlack
    val foreground = if (urgent) HighContrastBlack else HighContrastWhite
    // Deliberately omit liveRegion so TalkBack does not talk over MedRead's own TTS when the status
    // changes between Listening, Scanning, and Speaking. Users can still swipe to focus and hear it.
    Surface(
        color = background,
        contentColor = foreground,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(4.dp, HighContrastYellow),
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                contentDescription = "Status: $text"
            },
    ) {
        Text(
            text = text,
            color = foreground,
            fontSize = 44.sp,
            lineHeight = 52.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 22.dp),
        )
    }
}

@Composable
private fun NoticeCard(text: String, assertive: Boolean) {
    Surface(
        color = HighContrastBlack,
        contentColor = HighContrastYellow,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(2.dp, HighContrastYellow),
        modifier = Modifier
            .fillMaxWidth()
            .clearAndSetSemantics {
                liveRegion = if (assertive) LiveRegionMode.Assertive else LiveRegionMode.Polite
                contentDescription = text
            },
    ) {
        Text(
            text = text,
            color = HighContrastYellow,
            fontSize = 20.sp,
            lineHeight = 26.sp,
            fontWeight = FontWeight.Bold,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
        )
    }
}
