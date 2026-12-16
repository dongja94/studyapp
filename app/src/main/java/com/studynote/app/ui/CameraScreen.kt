package com.studynote.app.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Matrix
import android.widget.Toast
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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.studynote.app.audio.RecordingController
import com.studynote.app.camera.PersonRemover
import com.studynote.app.data.AppDatabase
import com.studynote.app.data.BoardPhoto
import com.studynote.app.settings.AppSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

enum class CaptureMode(val label: String) {
    SINGLE("사람 지우기"),
    RESTORE("칠판 복원 (여러 장)"),
    PLAIN("그대로 촬영");

    companion object {
        fun from(name: String) = entries.firstOrNull { it.name == name } ?: SINGLE
    }
}

private sealed interface CamState {
    data object Preview : CamState
    data class Capturing(val shot: Int, val total: Int) : CamState
    data object Processing : CamState
    data class Review(val cleaned: Bitmap, val original: Bitmap, val personFound: Boolean, val unrecovered: Float) : CamState
}

/**
 * 칠판 촬영: 여러 장을 연속 촬영 → 사람 제거 → 칠판만 저장
 */
@Composable
fun CameraScreen(sessionId: Long, pageId: Long?, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    val settings = remember { AppSettings(ctx) }
    var hasPerm by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPerm = it }
    LaunchedEffect(Unit) { if (!hasPerm) launcher.launch(Manifest.permission.CAMERA) }

    var state by remember { mutableStateOf<CamState>(CamState.Preview) }
    // 촬영 방식: 기본은 사진 1장 + 사람 지우기. 칠판 복원은 여러 장 연속 촬영.
    var mode by remember { mutableStateOf(CaptureMode.from(settings.captureMode)) }
    fun selectMode(m: CaptureMode) { mode = m; settings.captureMode = m.name }
    val removePeople = mode != CaptureMode.PLAIN
    var shotTimelineMs by remember { mutableStateOf<Long?>(null) }
    val imageCapture = remember {
        ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).build()
    }
    val remover = remember { PersonRemover() }
    DisposableEffect(Unit) { onDispose { remover.close() } }

    fun capture() {
        scope.launch {
            val ms = RecordingController.timelineMs(sessionId)
            shotTimelineMs = ms.takeIf { it >= 0 }
            val n = if (mode == CaptureMode.RESTORE) settings.burstCount else 1
            val frames = mutableListOf<Bitmap>()
            try {
                for (i in 0 until n) {
                    state = CamState.Capturing(i + 1, n)
                    frames += takeBitmap(imageCapture, ctx)
                    if (i < n - 1) delay(700) // 선생님이 움직일 시간
                }
                state = CamState.Processing
                val result = withContext(Dispatchers.Default) {
                    if (removePeople) remover.process(frames)
                    else PersonRemover.Result(frames[0], personFound = false, unrecoveredRatio = 0f)
                }
                state = CamState.Review(result.bitmap, frames[frames.size / 2], result.personFound, result.unrecoveredRatio)
            } catch (t: Throwable) {
                Toast.makeText(ctx, "촬영 실패: ${t.message}", Toast.LENGTH_LONG).show()
                state = CamState.Preview
            }
        }
    }

    fun save(bmp: Bitmap, cleaned: Boolean, original: Bitmap?) {
        scope.launch {
            withContext(Dispatchers.IO) {
                val dir = File(ctx.filesDir, "photos").apply { mkdirs() }
                val f = File(dir, "s${sessionId}_${System.currentTimeMillis()}.jpg")
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 90, it) }
                if (original != null && settings.keepOriginalPhoto) {
                    FileOutputStream(File(dir, f.nameWithoutExtension + "_orig.jpg")).use {
                        original.compress(Bitmap.CompressFormat.JPEG, 85, it)
                    }
                }
                AppDatabase.get(ctx).media().insertPhoto(
                    BoardPhoto(sessionId = sessionId, path = f.absolutePath, audioMs = shotTimelineMs, peopleRemoved = cleaned, pageId = pageId)
                )
            }
            Toast.makeText(ctx, "칠판 사진을 저장했습니다", Toast.LENGTH_SHORT).show()
            state = CamState.Preview
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        if (!hasPerm) {
            Text("카메라 권한이 필요합니다", color = Color.White, modifier = Modifier.align(Alignment.Center))
        } else when (val s = state) {
            is CamState.Review -> {
                Column(Modifier.fillMaxSize().padding(16.dp)) {
                    Text(
                        when {
                            !removePeople -> "촬영 결과"
                            !s.personFound -> "사람이 감지되지 않았습니다"
                            mode == CaptureMode.SINGLE -> "사람을 지웠습니다 · 가려진 부분은 주변 색으로 채웠습니다 (글씨까지 살리려면 '칠판 복원'을 사용하세요)"
                            s.unrecovered > 0.02f -> "사람을 지웠습니다 · 모든 사진에서 가려진 부분(${"%.0f".format(s.unrecovered * 100)}%)은 주변 색으로 채웠습니다"
                            else -> "사람을 지우고 칠판만 남겼습니다"
                        },
                        color = Color.White, style = MaterialTheme.typography.titleMedium,
                    )
                    Spacer(Modifier.padding(4.dp))
                    Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("원본", color = Color.LightGray)
                            Image(s.original.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                        Column(Modifier.weight(1f)) {
                            Text("저장될 사진", color = Color.White)
                            Image(s.cleaned.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                        OutlinedButton(onClick = { state = CamState.Preview }) { Text("다시 찍기", color = Color.White) }
                        Button(onClick = { save(s.cleaned, removePeople && s.personFound, s.original) }) { Text("저장") }
                    }
                }
            }
            else -> {
                AndroidView(
                    factory = { c ->
                        PreviewView(c).also { pv ->
                            val future = ProcessCameraProvider.getInstance(c)
                            future.addListener({
                                val provider = future.get()
                                val preview = Preview.Builder().build().also { it.surfaceProvider = pv.surfaceProvider }
                                provider.unbindAll()
                                provider.bindToLifecycle(lifecycle, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
                            }, ContextCompat.getMainExecutor(c))
                        }
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                IconButton(onClick = onDone, modifier = Modifier.align(Alignment.TopStart)) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "뒤로", tint = Color.White)
                }
                Column(
                    Modifier.align(Alignment.TopCenter).padding(top = 12.dp)
                        .background(Color.Black.copy(alpha = 0.5f), RoundedCornerShape(12.dp)).padding(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CaptureMode.entries.forEach { m ->
                            FilterChip(selected = mode == m, onClick = { selectMode(m) }, label = { Text(m.label, color = Color.White) })
                        }
                    }
                    Text(
                        when (mode) {
                            CaptureMode.SINGLE -> "사진 1장을 찍고 사람을 지웁니다. 사람이 가린 부분은 주변 색으로 채워집니다."
                            CaptureMode.RESTORE -> "태블릿을 고정하고 촬영하세요. ${settings.burstCount}장을 연속으로 찍어 사람이 가린 칠판 글씨까지 복원합니다 (약 ${"%.1f".format((settings.burstCount - 1) * 0.7)}초)."
                            CaptureMode.PLAIN -> "사진 1장을 그대로 저장합니다."
                        },
                        color = Color.White, style = MaterialTheme.typography.bodySmall,
                    )
                }
                Box(Modifier.align(Alignment.CenterEnd).padding(24.dp)) {
                    when (s) {
                        is CamState.Capturing -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Color.White)
                            Text("${s.shot}/${s.total}", color = Color.White)
                        }
                        CamState.Processing -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Color.White)
                            Text("사람 지우는 중…", color = Color.White)
                        }
                        else -> Box(
                            Modifier.size(80.dp).background(Color.White, CircleShape).padding(6.dp)
                                .background(Color(0xFFE53935), CircleShape)
                                .clickable { capture() }
                        )
                    }
                }
            }
        }
    }
}

/** 한 장 촬영 → 회전 보정 + 긴 변 2048px 로 축소한 Bitmap */
private suspend fun takeBitmap(ic: ImageCapture, ctx: android.content.Context): Bitmap =
    suspendCancellableCoroutine { cont ->
        ic.takePicture(ContextCompat.getMainExecutor(ctx), object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    val raw = image.toBitmap()
                    val rot = image.imageInfo.rotationDegrees
                    val scale = minOf(1f, 2048f / maxOf(raw.width, raw.height))
                    val m = Matrix().apply { postScale(scale, scale); postRotate(rot.toFloat()) }
                    val bmp = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
                    cont.resume(bmp.copy(Bitmap.Config.ARGB_8888, false))
                } catch (t: Throwable) {
                    cont.resumeWithException(t)
                } finally {
                    image.close()
                }
            }
            override fun onError(exception: ImageCaptureException) = cont.resumeWithException(exception)
        })
    }
