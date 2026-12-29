package eu.kanade.tachiyomi.ui.browse.scanner

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CameraAlt
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DoneAll
import androidx.compose.material.icons.outlined.FlashOff
import androidx.compose.material.icons.outlined.FlashOn
import androidx.compose.material.icons.outlined.Keyboard
import androidx.compose.material.icons.outlined.PhotoLibrary
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import cafe.adriel.voyager.core.model.rememberScreenModel
import cafe.adriel.voyager.navigator.LocalNavigator
import cafe.adriel.voyager.navigator.currentOrThrow
import eu.kanade.presentation.browse.components.BulkFavoriteDialogs
import eu.kanade.presentation.manga.components.MangaCover
import eu.kanade.presentation.util.Screen
import eu.kanade.tachiyomi.ui.browse.BulkFavoriteScreenModel
import eu.kanade.tachiyomi.ui.browse.source.globalsearch.GlobalSearchScreen
import eu.kanade.tachiyomi.ui.manga.MangaScreen
import eu.kanade.tachiyomi.ui.setting.SettingsScreen
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.ImmutableSet
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tachiyomi.domain.manga.model.Manga
import tachiyomi.i18n.MR
import tachiyomi.i18n.kmk.KMR
import tachiyomi.presentation.core.i18n.stringResource
import java.util.concurrent.TimeUnit
import kotlin.math.min
import kotlin.math.roundToInt

class TitleScanScreen(
    private val initialImageUri: String? = null,
) : Screen() {

    @Composable
    override fun Content() {
        val context = LocalContext.current
        val navigator = LocalNavigator.currentOrThrow
        val haptic = LocalHapticFeedback.current
        val snackbarHostState = remember { SnackbarHostState() }

        val screenModel = rememberScreenModel { TitleScanScreenModel(initialImageUri = initialImageUri) }
        val state by screenModel.state.collectAsState()

        val bulkFavoriteScreenModel = rememberScreenModel { BulkFavoriteScreenModel() }
        val bulkFavoriteState by bulkFavoriteScreenModel.state.collectAsState()

        val pickImageLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.PickVisualMedia(),
        ) { uri ->
            if (uri != null) {
                screenModel.processImageUri(context, uri)
            }
        }

        val launchGalleryPicker = {
            pickImageLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
            )
        }

        LaunchedEffect(Unit) {
            screenModel.consumeInitialImageIfNeeded(context)
        }

        LaunchedEffect(state.errorMessage) {
            val msg = state.errorMessage ?: return@LaunchedEffect
            snackbarHostState.showSnackbar(msg)
            screenModel.clearError()
        }

        BackHandler(enabled = state.stage != TitleScanScreenModel.Stage.Camera) {
            when (state.stage) {
                TitleScanScreenModel.Stage.Results -> screenModel.returnToReview()
                TitleScanScreenModel.Stage.Review -> screenModel.returnToCamera()
                TitleScanScreenModel.Stage.Camera -> navigator.pop()
            }
        }

        val openAiSettings = {
            navigator.push(SettingsScreen(SettingsScreen.Destination.Browse))
        }

        when (state.stage) {
            TitleScanScreenModel.Stage.Camera -> {
                CameraStage(
                    aiEnabled = state.aiEnabled,
                    hasGeminiApiKey = state.hasGeminiApiKey,
                    snackbarHostState = snackbarHostState,
                    onBack = navigator::pop,
                    onToggleAi = {
                        if (!screenModel.toggleAiEnabled()) {
                            openAiSettings()
                        }
                    },
                    onPickImage = launchGalleryPicker,
                    onManualType = screenModel::openManualEntry,
                    onBitmapCaptured = screenModel::onBitmapCaptured,
                    onCaptureError = screenModel::showError,
                )
            }

            TitleScanScreenModel.Stage.Review -> {
                ReviewStage(
                    bitmap = state.capturedBitmap,
                    textLines = state.textLines,
                    selectedLineIds = state.selectedLineIds,
                    aiTitles = state.aiTitles,
                    query = state.query,
                    isReadingOcr = state.isReadingOcr,
                    isExtractingAi = state.isExtractingAi,
                    hasGeminiApiKey = state.hasGeminiApiKey,
                    snackbarHostState = snackbarHostState,
                    onBackToCamera = screenModel::returnToCamera,
                    onPickImage = launchGalleryPicker,
                    onToggleLine = screenModel::toggleLineSelection,
                    onQueryChange = screenModel::updateQuery,
                    onSelectAiTitle = { screenModel.selectSuggestedTitle(it, triggerSearch = true) },
                    onRunAiExtract = {
                        if (state.hasGeminiApiKey) {
                            screenModel.runAiExtraction(autoSearchOnResult = false)
                        } else {
                            openAiSettings()
                        }
                    },
                    onSearch = { screenModel.searchSources() },
                )
            }

            TitleScanScreenModel.Stage.Results -> {
                ResultsStage(
                    query = state.query,
                    aiTitles = state.aiTitles,
                    pinnedSourcesOnly = state.pinnedSourcesOnly,
                    hasPinnedSources = state.hasPinnedSources,
                    isSearching = state.isSearching,
                    searchedSourcesCount = state.searchedSourcesCount,
                    totalSourcesCount = state.totalSourcesCount,
                    results = state.results,
                    failedSources = state.failedSources,
                    hasCapturedBitmap = state.capturedBitmap != null,
                    snackbarHostState = snackbarHostState,
                    getManga = { screenModel.getManga(it) },
                    onBack = {
                        if (state.capturedBitmap != null) {
                            screenModel.returnToReview()
                        } else {
                            screenModel.returnToCamera()
                        }
                    },
                    onScanAgain = screenModel::returnToCamera,
                    onQueryChange = screenModel::updateQuery,
                    onSearch = { screenModel.searchSources() },
                    onSelectAiTitle = { screenModel.selectSuggestedTitle(it, triggerSearch = true) },
                    onSetPinnedOnly = screenModel::setPinnedSourcesOnly,
                    onOpenGlobalSearch = {
                        navigator.push(GlobalSearchScreen(state.query.trim()))
                    },
                    onOpenManga = { manga ->
                        navigator.push(MangaScreen(manga.id, true))
                    },
                    onAddRemoveManga = { manga ->
                        bulkFavoriteScreenModel.addRemoveManga(manga, haptic)
                    },
                )
            }
        }

        BulkFavoriteDialogs(
            bulkFavoriteScreenModel = bulkFavoriteScreenModel,
            dialog = bulkFavoriteState.dialog,
        )
    }
}

@SuppressLint("ClickableViewAccessibility")
@Composable
private fun CameraStage(
    aiEnabled: Boolean,
    hasGeminiApiKey: Boolean,
    snackbarHostState: SnackbarHostState,
    onBack: () -> Unit,
    onToggleAi: () -> Unit,
    onPickImage: () -> Unit,
    onManualType: () -> Unit,
    onBitmapCaptured: (Bitmap) -> Unit,
    onCaptureError: (String) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasCameraPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED,
        )
    }
    var isTorchOn by remember { mutableStateOf(false) }
    var isCapturing by remember { mutableStateOf(false) }
    var boundCamera by remember { mutableStateOf<Camera?>(null) }
    var boundCameraProvider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var isDisposed by remember { mutableStateOf(false) }
    var focusIndicatorOffset by remember { mutableStateOf<Offset?>(null) }

    LaunchedEffect(focusIndicatorOffset) {
        if (focusIndicatorOffset != null) {
            delay(900)
            focusIndicatorOffset = null
        }
    }

    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasCameraPermission = granted
    }

    LaunchedEffect(Unit) {
        if (!hasCameraPermission) {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    DisposableEffect(Unit) {
        isDisposed = false
        onDispose {
            isDisposed = true
            boundCamera?.cameraControl?.enableTorch(false)
            runCatching { boundCameraProvider?.unbindAll() }
            boundCamera = null
            boundCameraProvider = null
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        containerColor = Color.Black,
    ) { _ ->
        Box(modifier = Modifier.fillMaxSize()) {
            if (hasCameraPermission) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val previewView = PreviewView(ctx).apply {
                            scaleType = PreviewView.ScaleType.FILL_CENTER
                            implementationMode = PreviewView.ImplementationMode.PERFORMANCE
                        }
                        var wasScaling = false
                        val scaleDetector = ScaleGestureDetector(
                            ctx,
                            object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                                override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                                    wasScaling = true
                                    return true
                                }

                                override fun onScale(detector: ScaleGestureDetector): Boolean {
                                    val camera = boundCamera ?: return false
                                    val zoomState = camera.cameraInfo.zoomState.value ?: return false
                                    val targetZoom = (zoomState.zoomRatio * detector.scaleFactor)
                                        .coerceIn(zoomState.minZoomRatio, zoomState.maxZoomRatio)
                                    camera.cameraControl.setZoomRatio(targetZoom)
                                    return true
                                }
                            },
                        )
                        previewView.setOnTouchListener { _, event ->
                            scaleDetector.onTouchEvent(event)
                            when (event.actionMasked) {
                                MotionEvent.ACTION_DOWN -> {
                                    wasScaling = false
                                    true
                                }
                                MotionEvent.ACTION_UP -> {
                                    if (!wasScaling && !scaleDetector.isInProgress) {
                                        val camera = boundCamera
                                        if (camera != null) {
                                            val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                                            val action = FocusMeteringAction.Builder(point)
                                                .setAutoCancelDuration(3, TimeUnit.SECONDS)
                                                .build()
                                            camera.cameraControl.startFocusAndMetering(action)
                                            focusIndicatorOffset = Offset(event.x, event.y)
                                        }
                                    }
                                    true
                                }
                                else -> true
                            }
                        }
                        val cameraProviderFuture = ProcessCameraProvider.getInstance(ctx)
                        cameraProviderFuture.addListener(
                            {
                                if (isDisposed) return@addListener
                                runCatching {
                                    val cameraProvider = cameraProviderFuture.get()
                                    if (isDisposed) return@runCatching
                                    val preview = Preview.Builder().build().also {
                                        it.surfaceProvider = previewView.surfaceProvider
                                    }
                                    cameraProvider.unbindAll()
                                    boundCameraProvider = cameraProvider
                                    boundCamera = cameraProvider.bindToLifecycle(
                                        lifecycleOwner,
                                        CameraSelector.DEFAULT_BACK_CAMERA,
                                        preview,
                                        imageCapture,
                                    )
                                }.onFailure { error ->
                                    onCaptureError(error.message ?: "Failed to start camera")
                                }
                            },
                            ContextCompat.getMainExecutor(ctx),
                        )
                        previewView
                    },
                )

                // Subtle framing reticle to help align monitor titles
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val frameW = size.width * 0.86f
                    val frameH = size.height * 0.28f
                    val left = (size.width - frameW) / 2f
                    val top = (size.height - frameH) / 2f - 40.dp.toPx()
                    drawRoundRect(
                        color = Color.White.copy(alpha = 0.65f),
                        topLeft = Offset(left, top),
                        size = Size(frameW, frameH),
                        cornerRadius = CornerRadius(16.dp.toPx(), 16.dp.toPx()),
                        style = Stroke(width = 2.dp.toPx()),
                    )
                    focusIndicatorOffset?.let { center ->
                        drawCircle(
                            color = Color.White.copy(alpha = 0.9f),
                            radius = 28.dp.toPx(),
                            center = center,
                            style = Stroke(width = 2.dp.toPx()),
                        )
                    }
                }

                // Top overlay controls
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .align(Alignment.TopCenter),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f)),
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = null,
                            tint = Color.White,
                        )
                    }

                    Surface(
                        onClick = onToggleAi,
                        shape = RoundedCornerShape(50),
                        color = if (aiEnabled && hasGeminiApiKey) {
                            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.92f)
                        } else {
                            Color.Black.copy(alpha = 0.55f)
                        },
                        border = BorderStroke(1.dp, Color.White.copy(alpha = 0.25f)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = if (aiEnabled && hasGeminiApiKey) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    Color.White
                                },
                            )
                            Text(
                                text = stringResource(
                                    if (aiEnabled && hasGeminiApiKey) {
                                        KMR.strings.title_scan_ai_mode_on
                                    } else {
                                        KMR.strings.title_scan_ai_mode_off
                                    },
                                ),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (aiEnabled && hasGeminiApiKey) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    Color.White
                                },
                            )
                        }
                    }

                    IconButton(
                        onClick = {
                            isTorchOn = !isTorchOn
                            boundCamera?.cameraControl?.enableTorch(isTorchOn)
                        },
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(Color.Black.copy(alpha = 0.55f)),
                    ) {
                        Icon(
                            imageVector = if (isTorchOn) Icons.Outlined.FlashOn else Icons.Outlined.FlashOff,
                            contentDescription = null,
                            tint = Color.White,
                        )
                    }
                }

                // Bottom capture controls
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.BottomCenter)
                        .background(Color.Black.copy(alpha = 0.58f))
                        .navigationBarsPadding()
                        .padding(horizontal = 24.dp, vertical = 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Text(
                        text = stringResource(KMR.strings.title_scan_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.9f),
                        textAlign = TextAlign.Center,
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        FilledTonalIconButton(
                            onClick = onPickImage,
                            modifier = Modifier.size(52.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.PhotoLibrary,
                                contentDescription = stringResource(KMR.strings.title_scan_pick_image),
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(76.dp)
                                .clip(CircleShape)
                                .border(4.dp, Color.White, CircleShape)
                                .padding(6.dp)
                                .clip(CircleShape)
                                .background(if (isCapturing) Color.Gray else Color.White)
                                .clickable(enabled = !isCapturing) {
                                    isCapturing = true
                                    imageCapture.takePicture(
                                        ContextCompat.getMainExecutor(context),
                                        object : ImageCapture.OnImageCapturedCallback() {
                                            override fun onCaptureSuccess(image: ImageProxy) {
                                                scope.launch {
                                                    try {
                                                        val bitmap = withContext(Dispatchers.Default) {
                                                            TitleScanExtractor.imageProxyToBitmap(image)
                                                        }
                                                        onBitmapCaptured(bitmap)
                                                    } catch (e: Exception) {
                                                        onCaptureError(e.message ?: "Failed to process captured photo")
                                                    } finally {
                                                        image.close()
                                                        isCapturing = false
                                                    }
                                                }
                                            }

                                            override fun onError(exception: ImageCaptureException) {
                                                isCapturing = false
                                                onCaptureError(exception.message ?: "Failed to capture photo")
                                            }
                                        },
                                    )
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isCapturing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    strokeWidth = 3.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.CameraAlt,
                                    contentDescription = stringResource(KMR.strings.action_scan_title),
                                    tint = Color.Black,
                                    modifier = Modifier.size(30.dp),
                                )
                            }
                        }

                        FilledTonalIconButton(
                            onClick = onManualType,
                            modifier = Modifier.size(52.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Keyboard,
                                contentDescription = stringResource(KMR.strings.title_scan_edit_title),
                            )
                        }
                    }
                }
            } else {
                // Permission fallback card
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.surface)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Icon(
                        imageVector = Icons.Outlined.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(48.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = stringResource(KMR.strings.title_scan_camera_permission_title),
                        style = MaterialTheme.typography.titleLarge,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(KMR.strings.title_scan_camera_permission_body),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Spacer(modifier = Modifier.height(24.dp))
                    Button(
                        onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(KMR.strings.title_scan_grant_camera))
                    }
                    Spacer(modifier = Modifier.height(12.dp))
                    OutlinedButton(
                        onClick = onPickImage,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.PhotoLibrary, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(stringResource(KMR.strings.title_scan_pick_image))
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = onBack,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(stringResource(MR.strings.action_cancel))
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewStage(
    bitmap: Bitmap?,
    textLines: ImmutableList<ScannedTextLine>,
    selectedLineIds: ImmutableSet<Int>,
    aiTitles: ImmutableList<String>,
    query: String,
    isReadingOcr: Boolean,
    isExtractingAi: Boolean,
    hasGeminiApiKey: Boolean,
    snackbarHostState: SnackbarHostState,
    onBackToCamera: () -> Unit,
    onPickImage: () -> Unit,
    onToggleLine: (Int) -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectAiTitle: (String) -> Unit,
    onRunAiExtract: () -> Unit,
    onSearch: () -> Unit,
) {
    val density = LocalDensity.current

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(KMR.strings.action_scan_title)) },
                navigationIcon = {
                    IconButton(onClick = onBackToCamera) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null)
                    }
                },
                actions = {
                    IconButton(onClick = onPickImage) {
                        Icon(
                            imageVector = Icons.Outlined.PhotoLibrary,
                            contentDescription = stringResource(KMR.strings.title_scan_pick_image),
                        )
                    }
                    AssistChip(
                        onClick = onRunAiExtract,
                        enabled = !isExtractingAi,
                        modifier = Modifier.padding(end = 8.dp),
                        leadingIcon = {
                            if (isExtractingAi) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Outlined.AutoAwesome,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        },
                        label = {
                            Text(
                                text = stringResource(KMR.strings.title_scan_ai_extract),
                                maxLines = 1,
                            )
                        },
                    )
                },
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            if (isReadingOcr || isExtractingAi) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            // Frozen image with interactive selectable OCR bounding boxes
            BoxWithConstraints(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .background(Color.Black),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    val containerW = constraints.maxWidth.toFloat().coerceAtLeast(1f)
                    val containerH = constraints.maxHeight.toFloat().coerceAtLeast(1f)
                    val bmpW = bitmap.width.toFloat().coerceAtLeast(1f)
                    val bmpH = bitmap.height.toFloat().coerceAtLeast(1f)

                    val scale = min(containerW / bmpW, containerH / bmpH)
                    val renderedW = bmpW * scale
                    val renderedH = bmpH * scale
                    val offsetX = (containerW - renderedW) / 2f
                    val offsetY = (containerH - renderedH) / 2f

                    val imageBitmap = remember(bitmap) { bitmap.asImageBitmap() }

                    Image(
                        bitmap = imageBitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxSize(),
                    )

                    textLines.forEach { line ->
                        val isSelected = line.id in selectedLineIds
                        val leftPx = offsetX + line.left * renderedW
                        val topPx = offsetY + line.top * renderedH
                        val widthPx = ((line.right - line.left) * renderedW).coerceAtLeast(24f)
                        val heightPx = ((line.bottom - line.top) * renderedH).coerceAtLeast(20f)

                        val boxW = with(density) { widthPx.toDp() }
                        val boxH = with(density) { heightPx.toDp() }

                        Box(
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .offset { IntOffset(leftPx.roundToInt(), topPx.roundToInt()) }
                                .size(width = boxW, height = boxH)
                                .clip(RoundedCornerShape(4.dp))
                                .background(
                                    if (isSelected) {
                                        MaterialTheme.colorScheme.primary.copy(alpha = 0.42f)
                                    } else {
                                        Color.White.copy(alpha = 0.16f)
                                    },
                                )
                                .border(
                                    width = if (isSelected) 2.dp else 1.dp,
                                    color = if (isSelected) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        Color.White.copy(alpha = 0.78f)
                                    },
                                    shape = RoundedCornerShape(4.dp),
                                )
                                .clickable { onToggleLine(line.id) },
                        )
                    }
                }
            }

            // Bottom selection + query editor card
            Surface(
                tonalElevation = 4.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val statusHint = when {
                        isExtractingAi -> stringResource(KMR.strings.title_scan_ai_extracting)
                        isReadingOcr -> stringResource(KMR.strings.title_scan_ocr_reading)
                        textLines.isEmpty() -> stringResource(KMR.strings.title_scan_no_text_found)
                        else -> stringResource(KMR.strings.title_scan_tap_text_hint)
                    }
                    Text(
                        text = statusHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (aiTitles.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            aiTitles.forEach { title ->
                                AssistChip(
                                    onClick = { onSelectAiTitle(title) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = Icons.Outlined.AutoAwesome,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                    },
                                    label = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                )
                            }
                        }
                    }

                    OutlinedTextField(
                        value = query,
                        onValueChange = onQueryChange,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        placeholder = { Text(stringResource(KMR.strings.title_scan_query_placeholder)) },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { onQueryChange("") }) {
                                    Icon(Icons.Outlined.Close, contentDescription = null)
                                }
                            }
                        },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        OutlinedButton(
                            onClick = onBackToCamera,
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(stringResource(KMR.strings.title_scan_scan_again))
                        }
                        Button(
                            onClick = onSearch,
                            enabled = query.isNotBlank(),
                            modifier = Modifier.weight(1.4f),
                        ) {
                            Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(stringResource(KMR.strings.title_scan_search_sources))
                        }
                    }

                    if (!hasGeminiApiKey && textLines.isEmpty() && !isReadingOcr) {
                        Text(
                            text = stringResource(KMR.strings.title_scan_ai_no_key),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ResultsStage(
    query: String,
    aiTitles: ImmutableList<String>,
    pinnedSourcesOnly: Boolean,
    hasPinnedSources: Boolean,
    isSearching: Boolean,
    searchedSourcesCount: Int,
    totalSourcesCount: Int,
    results: ImmutableList<TitleScanScreenModel.ScanMatch>,
    failedSources: ImmutableList<String>,
    hasCapturedBitmap: Boolean,
    snackbarHostState: SnackbarHostState,
    getManga: @Composable (Manga) -> androidx.compose.runtime.State<Manga>,
    onBack: () -> Unit,
    onScanAgain: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    onSelectAiTitle: (String) -> Unit,
    onSetPinnedOnly: (Boolean) -> Unit,
    onOpenGlobalSearch: () -> Unit,
    onOpenManga: (Manga) -> Unit,
    onAddRemoveManga: (Manga) -> Unit,
) {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(KMR.strings.action_scan_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = null)
                    }
                },
                actions = {
                    if (hasCapturedBitmap) {
                        IconButton(onClick = onScanAgain) {
                            Icon(
                                imageVector = Icons.Outlined.CameraAlt,
                                contentDescription = stringResource(KMR.strings.title_scan_scan_again),
                            )
                        }
                    }
                    IconButton(
                        onClick = onOpenGlobalSearch,
                        enabled = query.isNotBlank(),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.TravelExplore,
                            contentDescription = stringResource(KMR.strings.title_scan_open_global_search),
                        )
                    }
                },
            )
        },
    ) { paddingValues ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
        ) {
            // Query bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text(stringResource(KMR.strings.title_scan_query_placeholder)) },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Outlined.Close, contentDescription = null)
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { onSearch() }),
                )
                FilledTonalIconButton(
                    onClick = onSearch,
                    enabled = query.isNotBlank(),
                ) {
                    Icon(Icons.Outlined.Search, contentDescription = stringResource(MR.strings.action_search))
                }
            }

            // Alternate AI titles (if AI returned multiple candidates)
            if (aiTitles.size > 1) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    aiTitles.forEach { altTitle ->
                        FilterChip(
                            selected = altTitle.equals(query.trim(), ignoreCase = true),
                            onClick = { onSelectAiTitle(altTitle) },
                            label = { Text(altTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        )
                    }
                }
            }

            // Pinned vs All Sources filter chips
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (hasPinnedSources) {
                    FilterChip(
                        selected = pinnedSourcesOnly,
                        onClick = { onSetPinnedOnly(true) },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Outlined.PushPin,
                                contentDescription = null,
                                modifier = Modifier.size(FilterChipDefaults.IconSize),
                            )
                        },
                        label = { Text(stringResource(MR.strings.pinned_sources)) },
                    )
                }
                FilterChip(
                    selected = !pinnedSourcesOnly || !hasPinnedSources,
                    onClick = { onSetPinnedOnly(false) },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.DoneAll,
                            contentDescription = null,
                            modifier = Modifier.size(FilterChipDefaults.IconSize),
                        )
                    },
                    label = { Text(stringResource(MR.strings.all)) },
                )
                AssistChip(
                    onClick = onOpenGlobalSearch,
                    enabled = query.isNotBlank(),
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Outlined.TravelExplore,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(stringResource(KMR.strings.title_scan_open_global_search)) },
                )
            }

            if (isSearching && totalSourcesCount > 0) {
                LinearProgressIndicator(
                    progress = { (searchedSourcesCount.toFloat() / totalSourcesCount.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(
                        KMR.strings.title_scan_searching_progress,
                        searchedSourcesCount,
                        totalSourcesCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }

            if (failedSources.isNotEmpty()) {
                Text(
                    text = stringResource(
                        KMR.strings.title_scan_failed_sources,
                        failedSources.size,
                        failedSources.joinToString(", "),
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                )
            }

            HorizontalDivider()

            when {
                !isSearching && totalSourcesCount == 0 && query.isNotBlank() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(KMR.strings.title_scan_no_sources),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }

                !isSearching && results.isEmpty() && query.isNotBlank() -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = stringResource(KMR.strings.title_scan_no_matches),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                        if (pinnedSourcesOnly && hasPinnedSources) {
                            Spacer(modifier = Modifier.height(12.dp))
                            FilledTonalButton(onClick = { onSetPinnedOnly(false) }) {
                                Text(stringResource(MR.strings.all))
                            }
                        }
                    }
                }

                else -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(
                            items = results,
                            key = { "${it.manga.source}:${it.manga.url}" },
                        ) { match ->
                            val liveManga by getManga(match.manga)
                            ScanMatchCard(
                                match = match,
                                manga = liveManga,
                                onOpenManga = { onOpenManga(liveManga) },
                                onToggleAdd = { onAddRemoveManga(liveManga) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScanMatchCard(
    match: TitleScanScreenModel.ScanMatch,
    manga: Manga,
    onOpenManga: () -> Unit,
    onToggleAdd: () -> Unit,
) {
    Surface(
        onClick = onOpenManga,
        shape = RoundedCornerShape(12.dp),
        tonalElevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MangaCover.Book(
                modifier = Modifier.height(76.dp),
                data = manga,
            )

            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = manga.title,
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "${match.sourceName} (${match.sourceLang.uppercase()})",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            if (manga.favorite) {
                OutlinedButton(
                    onClick = onToggleAdd,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Check,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(KMR.strings.title_scan_in_library),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            } else {
                FilledTonalButton(
                    onClick = onToggleAdd,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = stringResource(KMR.strings.title_scan_add),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
        }
    }
}
