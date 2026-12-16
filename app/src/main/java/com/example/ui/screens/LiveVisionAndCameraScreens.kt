package com.example.ui.screens

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.projection.MediaProjectionManager
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Send
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.components.*
import com.example.ui.theme.*
import com.example.viewmodel.GhostViewModel
import com.example.vision.ScreenCaptureService

@Composable
fun LiveVisionScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val visionActive by viewModel.screenCaptureActive.collectAsStateWithLifecycle()
    val latestBitmap by viewModel.latestScreenBitmap.collectAsStateWithLifecycle()
    val visionOutput by viewModel.visionOutput.collectAsStateWithLifecycle()
    val visionBusy by viewModel.visionBusy.collectAsStateWithLifecycle()
    val a11yNodes by viewModel.accessibilityNodes.collectAsStateWithLifecycle()

    var findQuery by remember { mutableStateOf("") }

    val projectionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            ScreenCaptureService.start(context, result.resultCode, result.data!!)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(
            title = "Live Screen Vision",
            subtitle = "Consented MediaProjection & UI Understanding",
            onBack = onBack,
            actions = {
                StatusBadge(
                    label = if (visionActive) "CAPTURING" else "IDLE",
                    active = visionActive,
                    activeColor = GhostCrimsonBright
                )
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            GhostCard(accentBorder = visionActive) {
                Text("Screen Capture Consent Control", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    "GHOST AI never captures or transmits your screen silently. Tap Start Live Vision to grant Android screen-capture consent, and Stop at any time.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = GhostSilver
                )
                Spacer(modifier = Modifier.height(12.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (!visionActive) {
                        GhostPrimaryButton(
                            text = "Start Live Vision",
                            icon = Icons.Outlined.ScreenShare,
                            modifier = Modifier.weight(1f),
                            testTag = "start_live_vision_button",
                            onClick = {
                                val mgr = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                                projectionLauncher.launch(mgr.createScreenCaptureIntent())
                            }
                        )
                    } else {
                        GhostPrimaryButton(
                            text = "Capture Frame",
                            icon = Icons.Outlined.PhotoCamera,
                            modifier = Modifier.weight(1f),
                            onClick = { viewModel.requestScreenFrame() }
                        )
                        GhostOutlinedButton(
                            text = "Stop Vision",
                            icon = Icons.Outlined.StopScreenShare,
                            modifier = Modifier.weight(1f),
                            onClick = { ScreenCaptureService.stop(context) }
                        )
                    }
                }
            }

            if (latestBitmap != null) {
                GhostCard {
                    Text("Captured Screen Frame", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    Spacer(modifier = Modifier.height(8.dp))
                    Image(
                        bitmap = latestBitmap!!.asImageBitmap(),
                        contentDescription = "Captured screen preview",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(210.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .border(1.dp, GhostSurfaceBorder, RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Fit
                    )
                }
            }

            GhostCard {
                Text("Screen Intelligence Prompts", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(8.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    GhostOutlinedButton(
                        "Explain Screen",
                        { viewModel.analyzeCurrentScreen("Explain what is currently on this screen, identify key buttons/labels, and summarize.") },
                        Modifier.weight(1f),
                        enabled = !visionBusy
                    )
                    GhostOutlinedButton(
                        "Extract OCR",
                        { viewModel.analyzeCurrentScreen("Extract all visible text verbatim (OCR) organized clearly.") },
                        Modifier.weight(1f),
                        enabled = !visionBusy
                    )
                }
                Spacer(modifier = Modifier.height(8.dp))
                GhostOutlinedButton(
                    text = "Suggest Next Actions",
                    icon = Icons.Outlined.Lightbulb,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !visionBusy,
                    onClick = {
                        viewModel.analyzeCurrentScreen("Identify interactive buttons and labels and suggest the best next actions the user can take.")
                    }
                )
                Spacer(modifier = Modifier.height(10.dp))
                OutlinedTextField(
                    value = findQuery,
                    onValueChange = { findQuery = it },
                    placeholder = { Text("Find specific info on screen...", color = GhostSilver) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    colors = ghostTextFieldColors(),
                    trailingIcon = {
                        IconButton(
                            enabled = !visionBusy && findQuery.isNotBlank(),
                            onClick = {
                                viewModel.analyzeCurrentScreen("Find this specific information on screen and explain where it appears: $findQuery")
                            }
                        ) {
                            Icon(Icons.Outlined.Search, contentDescription = "Find Info", tint = GhostCrimsonBright)
                        }
                    }
                )
            }

            if (visionBusy) {
                GhostLoadingBanner(message = "Analyzing screen content with Gemini Vision...")
            }

            if (visionOutput.isNotBlank()) {
                GhostCard(accentBorder = true) {
                    Text("Vision Analysis", style = MaterialTheme.typography.titleMedium, color = GhostCrimsonBright)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(visionOutput, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                }
            }

            GhostCard {
                Text("Accessible Elements Snapshot (${a11yNodes.size})", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                Spacer(modifier = Modifier.height(6.dp))
                if (a11yNodes.isEmpty()) {
                    Text(
                        "Enable GHOST AI Accessibility Service to also read structured UI nodes from other apps.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = GhostSilver
                    )
                } else {
                    a11yNodes.take(12).forEach { node ->
                        val prefix = if (node.badgeNumber > 0) "[${node.badgeNumber}] " else "• "
                        Text(
                            text = "$prefix${node.displayLabel}",
                            style = MaterialTheme.typography.labelMedium,
                            color = GhostOffWhite,
                            modifier = Modifier.padding(vertical = 2.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun CameraAssistantScreen(
    viewModel: GhostViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val cameraBusy by viewModel.cameraBusy.collectAsStateWithLifecycle()
    val cameraOutput by viewModel.cameraOutput.collectAsStateWithLifecycle()
    val lastPhoto by viewModel.lastCapturedPhoto.collectAsStateWithLifecycle()

    var hasCameraPerm by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var cameraStarted by remember { mutableStateOf(hasCameraPerm) }
    var useFrontCamera by remember { mutableStateOf(false) }
    var customQuestion by remember { mutableStateOf("") }
    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasCameraPerm = granted
        cameraStarted = granted
        viewModel.refreshPermissions()
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(GhostPureBlack)
            .navigationBarsPadding()
    ) {
        GhostTopBar(
            title = "Camera Intelligence",
            subtitle = "Object, OCR, QR, Document & Visual Q&A",
            onBack = onBack,
            actions = {
                StatusBadge(
                    label = if (cameraStarted && hasCameraPerm) "CAMERA ACTIVE" else "STOPPED",
                    active = cameraStarted && hasCameraPerm,
                    activeColor = GhostCrimsonBright
                )
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!hasCameraPerm) {
                GhostPermissionGateCard(
                    icon = Icons.Outlined.PhotoCamera,
                    title = "Camera Permission",
                    explanation = "GHOST AI activates the camera only when this screen is open and clearly displays a CAMERA ACTIVE indicator.",
                    actionLabel = "Grant Camera Permission",
                    testTag = "grant_camera_button",
                    onGrant = { cameraPermissionLauncher.launch(Manifest.permission.CAMERA) }
                )
            } else {
                GhostCard(accentBorder = cameraStarted) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (useFrontCamera) "Front Camera" else "Rear Camera",
                            style = MaterialTheme.typography.titleMedium,
                            color = GhostWhite
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            IconButton(onClick = { useFrontCamera = !useFrontCamera }) {
                                Icon(Icons.Outlined.Cameraswitch, contentDescription = "Switch Camera", tint = GhostWhite)
                            }
                            IconButton(onClick = { cameraStarted = !cameraStarted }) {
                                Icon(
                                    imageVector = if (cameraStarted) Icons.Outlined.VideocamOff else Icons.Outlined.Videocam,
                                    contentDescription = "Start/Stop Camera Vision",
                                    tint = GhostCrimsonBright
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    if (cameraStarted) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(270.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .border(1.5.dp, GhostCrimson, RoundedCornerShape(14.dp))
                        ) {
                            AndroidView(
                                factory = { ctx ->
                                    PreviewView(ctx).apply {
                                        layoutParams = ViewGroup.LayoutParams(
                                            ViewGroup.LayoutParams.MATCH_PARENT,
                                            ViewGroup.LayoutParams.MATCH_PARENT
                                        )
                                    }
                                },
                                update = { previewView ->
                                    val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
                                    cameraProviderFuture.addListener({
                                        try {
                                            val provider = cameraProviderFuture.get()
                                            val preview = Preview.Builder().build().also {
                                                it.surfaceProvider = previewView.surfaceProvider
                                            }
                                            val capture = ImageCapture.Builder().build()
                                            imageCapture = capture
                                            val selector = if (useFrontCamera) {
                                                CameraSelector.DEFAULT_FRONT_CAMERA
                                            } else {
                                                CameraSelector.DEFAULT_BACK_CAMERA
                                            }
                                            provider.unbindAll()
                                            provider.bindToLifecycle(lifecycleOwner, selector, preview, capture)
                                        } catch (_: Exception) {
                                        }
                                    }, ContextCompat.getMainExecutor(context))
                                },
                                modifier = Modifier.fillMaxSize()
                            )

                            Surface(
                                color = GhostCrimson.copy(alpha = 0.9f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.align(Alignment.TopStart).padding(10.dp)
                            ) {
                                Text(
                                    text = "LIVE CAMERA ACTIVE",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = GhostWhite,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    } else {
                        GhostEmptyState(
                            icon = Icons.Outlined.VideocamOff,
                            title = "Camera Paused",
                            message = "Tap the video toggle above to resume live camera preview."
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    fun captureAndAnalyze(prompt: String) {
                        val cap = imageCapture ?: return
                        cap.takePicture(
                            ContextCompat.getMainExecutor(context),
                            object : ImageCapture.OnImageCapturedCallback() {
                                override fun onCaptureSuccess(image: ImageProxy) {
                                    val bmp = imageProxyToBitmap(image)
                                    image.close()
                                    if (bmp != null) {
                                        viewModel.analyzeCameraBitmap(bmp, prompt)
                                    }
                                }

                                override fun onError(exception: ImageCaptureException) {
                                }
                            }
                        )
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostPrimaryButton(
                            text = "Analyze Object",
                            modifier = Modifier.weight(1f),
                            enabled = cameraStarted && !cameraBusy,
                            onClick = { captureAndAnalyze("Identify all objects in this photo, describe details, and explain context.") }
                        )
                        GhostOutlinedButton(
                            text = "OCR / Text",
                            modifier = Modifier.weight(1f),
                            enabled = cameraStarted && !cameraBusy,
                            onClick = { captureAndAnalyze("Extract all readable text (OCR) accurately.") }
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GhostOutlinedButton(
                            text = "Scan QR / Barcode",
                            modifier = Modifier.weight(1f),
                            enabled = cameraStarted && !cameraBusy,
                            onClick = { captureAndAnalyze("Decode any QR code, barcode, or machine-readable label in this image and state its exact value.") }
                        )
                        GhostOutlinedButton(
                            text = "Scan Document",
                            modifier = Modifier.weight(1f),
                            enabled = cameraStarted && !cameraBusy,
                            onClick = { captureAndAnalyze("Scan this document or product label: extract structured fields, dates, totals, and key warnings.") }
                        )
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    OutlinedTextField(
                        value = customQuestion,
                        onValueChange = { customQuestion = it },
                        placeholder = { Text("Ask Visual Q&A about what camera sees...", color = GhostSilver) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        colors = ghostTextFieldColors(),
                        trailingIcon = {
                            IconButton(
                                enabled = cameraStarted && !cameraBusy && customQuestion.isNotBlank(),
                                onClick = { captureAndAnalyze(customQuestion) }
                            ) {
                                Icon(Icons.AutoMirrored.Outlined.Send, contentDescription = "Ask Visual Q&A", tint = GhostCrimsonBright)
                            }
                        }
                    )
                }
            }

            if (lastPhoto != null) {
                GhostCard {
                    Text("Last Captured Photo", style = MaterialTheme.typography.titleMedium, color = GhostWhite)
                    Spacer(modifier = Modifier.height(8.dp))
                    Image(
                        bitmap = lastPhoto!!.asImageBitmap(),
                        contentDescription = "Captured camera snapshot",
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp)
                            .clip(RoundedCornerShape(12.dp)),
                        contentScale = ContentScale.Crop
                    )
                }
            }

            if (cameraBusy) {
                GhostLoadingBanner(message = "Processing camera frame with Gemini Vision...")
            }

            if (cameraOutput.isNotBlank()) {
                GhostCard(accentBorder = true) {
                    Text("Camera Intelligence Output", style = MaterialTheme.typography.titleMedium, color = GhostCrimsonBright)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(cameraOutput, style = MaterialTheme.typography.bodyLarge, color = GhostWhite)
                }
            }
        }
    }
}

private fun imageProxyToBitmap(image: ImageProxy): Bitmap? {
    val buffer = image.planes[0].buffer
    val bytes = ByteArray(buffer.remaining())
    buffer.get(bytes)
    val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    val rotation = image.imageInfo.rotationDegrees
    if (rotation == 0) return raw
    val matrix = Matrix().apply { postRotate(rotation.toFloat()) }
    return Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
}
