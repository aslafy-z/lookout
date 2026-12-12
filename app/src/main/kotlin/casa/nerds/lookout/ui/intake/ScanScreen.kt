package casa.nerds.lookout.ui.intake

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import android.util.Size
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import casa.nerds.lookout.LookoutApplication
import casa.nerds.lookout.ImportActivity
import casa.nerds.lookout.R
import casa.nerds.lookout.intake.Incoming
import casa.nerds.lookout.intake.QrFrame
import casa.nerds.lookout.intake.QrRead
import casa.nerds.lookout.intake.ScanRequest
import casa.nerds.lookout.ui.components.CopyButton
import casa.nerds.lookout.ui.components.FilledTonalButton
import casa.nerds.lookout.ui.components.ScreenHeader
import casa.nerds.lookout.ui.components.SectionTitle
import casa.nerds.lookout.ui.components.text
import casa.nerds.lookout.ui.theme.Corners
import casa.nerds.lookout.ui.theme.Mono
import java.util.concurrent.Executors

/**
 * Reads the QR codes of a kubeconfig or a talosconfig with the camera, over whatever screen
 * asked. A file read whole leaves for the sheet that shows it and asks before storing it; a
 * code that holds a part says which parts are still to scan.
 */
@Composable
fun ScanScreen(request: ScanRequest) {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val close: () -> Unit = { app.intake.scan.compareAndSet(request, null) }
  BackHandler { close() }

  var granted by remember { mutableStateOf(ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
  // The permission is asked once per scan; after a refusal the screen says where to allow it.
  var asked by rememberSaveable { mutableStateOf(false) }
  var answered by rememberSaveable { mutableStateOf(false) }
  val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
    granted = it
    answered = true
  }
  val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
  LaunchedEffect(Unit) {
    if (hasCamera && !granted && !asked) {
      asked = true
      ask.launch(Manifest.permission.CAMERA)
    }
  }
  // Coming back from the phone's settings, where it may have been allowed.
  LifecycleResumeEffect(Unit) {
    granted = ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
    onPauseOrDispose {}
  }

  var read by remember(request) { mutableStateOf<QrRead?>(null) }
  var last by remember(request) { mutableStateOf<String?>(null) }
  var cameraFailed by remember { mutableStateOf(false) }
  val haptics = LocalHapticFeedback.current
  val onCode: (String) -> Unit = { code ->
    // The camera sees the same code many times a second: it is read once.
    if (code != last) {
      last = code
      when (val result = request.scan.read(code)) {
        is QrRead.Config -> {
          app.intake.pending.value = Incoming.ofText(result.text, request.cluster)
          close()
        }
        else -> {
          // A part not seen before is felt, so the eyes can stay on the screen being scanned.
          val before = (read as? QrRead.Partial)?.have.orEmpty()
          if (result is QrRead.Partial && result.have.any { it !in before }) haptics.performHapticFeedback(HapticFeedbackType.LongPress)
          read = result
        }
      }
    }
  }

  // A surface: it gives its text the color that reads on it and keeps taps from the screen under it.
  Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
      ScreenHeader(stringResource(R.string.scan_title), null, onBack = { close() }, scoped = false)
      Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when {
          !hasCamera || cameraFailed -> Note(stringResource(R.string.scan_no_camera))
          granted -> {
            Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(Corners.card)) {
              Camera(onCode, onFailed = { cameraFailed = true }, Modifier.fillMaxSize())
              (read as? QrRead.Partial)?.let { Parts(it, Modifier.align(Alignment.BottomCenter).padding(12.dp)) }
            }
            when (val state = read) {
              null -> Note(stringResource(R.string.scan_hint))
              is QrRead.Partial -> Text(stringResource(R.string.scan_parts, state.have.size, state.count), style = MaterialTheme.typography.titleMedium)
              is QrRead.Refused -> Text(state.why.text(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
              is QrRead.Config -> Unit
            }
          }
          answered -> {
            Note(stringResource(R.string.scan_permission))
            FilledTonalButton(
              onClick = {
                // The phone's settings are a trip of the app's own: coming back must not lock it.
                app.lock.ownTrip()
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
              },
              modifier = Modifier.heightIn(min = 48.dp),
            ) {
              Text(stringResource(R.string.scan_permission_settings))
            }
          }
        }
        OnTheComputer()
      }
    }
  }
}

/** How to draw the codes: the command to run on the computer that has the kubeconfig, to copy or send there. */
@Composable
private fun OnTheComputer() {
  val context = LocalContext.current
  val app = context.applicationContext as LookoutApplication
  val label = stringResource(R.string.scan_pc_command)
  SectionTitle(stringResource(R.string.scan_pc_title))
  Note(stringResource(R.string.scan_pc_run))
  Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = Corners.card, modifier = Modifier.fillMaxWidth()) {
    Row(verticalAlignment = Alignment.CenterVertically) {
      SelectionContainer(Modifier.weight(1f)) {
        Text(QR_COMMAND, style = MaterialTheme.typography.bodySmall, fontFamily = Mono, modifier = Modifier.padding(start = 12.dp, top = 12.dp, bottom = 12.dp))
      }
      CopyButton(label) { QR_COMMAND }
      IconButton(
      onClick = {
        // The share sheet is a trip of the app's own: coming back must not lock it.
        app.lock.ownTrip()
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, QR_COMMAND)
        // Lookout takes shared text itself; the command is for another app.
        val chooser = Intent.createChooser(send, null).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(ComponentName(context, ImportActivity::class.java)))
        context.startActivity(chooser)
      },
    ) {
        Icon(painterResource(R.drawable.ic_share), contentDescription = stringResource(R.string.scan_pc_send))
      }
    }
  }
  Note(stringResource(R.string.scan_pc_then))
}

/** The script lives in the repository; it draws the codes [casa.nerds.lookout.intake.QrScan] reads. */
private const val QR_COMMAND = "curl -fsSL https://raw.githubusercontent.com/aslafy-z/lookout/main/scripts/lookout-qr.sh | bash"

/** One box per code of the file, over the camera's picture: filled and ticked once read. The line under the picture says it in words. */
@Composable
private fun Parts(state: QrRead.Partial, modifier: Modifier = Modifier) {
  Row(modifier.clearAndSetSemantics {}, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    for (part in 1..state.count) {
      val done = part in state.have
      Box(
        Modifier.size(32.dp)
          .clip(Corners.inset)
          .background(if (done) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.55f))
          .border(2.dp, if (done) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.8f), Corners.inset),
        contentAlignment = Alignment.Center,
      ) {
        if (done) Icon(painterResource(R.drawable.ic_check), contentDescription = null, tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(20.dp))
        else Text("$part", style = MaterialTheme.typography.labelLarge, color = Color.White)
      }
    }
  }
}

@Composable
private fun Note(text: String) {
  Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The camera's picture, each frame of it looked at for a code. Frames stay in memory and are dropped once looked at. */
@Composable
private fun Camera(onCode: (String) -> Unit, onFailed: () -> Unit, modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val owner = LocalLifecycleOwner.current
  val code by rememberUpdatedState(onCode)
  val failed by rememberUpdatedState(onFailed)
  // A texture, so the picture takes the corners of its container.
  val view = remember { PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE } }
  DisposableEffect(owner) {
    val main = ContextCompat.getMainExecutor(context)
    val frames = Executors.newSingleThreadExecutor()
    val cameras = ProcessCameraProvider.getInstance(context)
    var disposed = false
    cameras.addListener(
      {
        if (disposed) return@addListener
        try {
          val provider = cameras.get()
          val preview = Preview.Builder().build().also { it.surfaceProvider = view.surfaceProvider }
          // A code of a certificate kubeconfig has up to 177 modules a side: the default 640 by 480 cannot tell them apart.
          val sharp = ResolutionSelector.Builder().setResolutionStrategy(ResolutionStrategy(Size(1920, 1080), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)).build()
          val analysis = ImageAnalysis.Builder().setResolutionSelector(sharp).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build()
          analysis.setAnalyzer(frames) { image -> image.use { QrFrame.decode(it.gray(), it.width, it.height) }.forEach { text -> main.execute { if (!disposed) code(text) } } }
          val camera = if (provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)) CameraSelector.DEFAULT_BACK_CAMERA else CameraSelector.DEFAULT_FRONT_CAMERA
          provider.unbindAll()
          provider.bindToLifecycle(owner, camera, preview, analysis)
        } catch (_: Exception) {
          failed()
        }
      },
      main,
    )
    onDispose {
      disposed = true
      if (cameras.isDone) {
        val _ = runCatching { cameras.get().unbindAll() }
      }
      frames.shutdown()
    }
  }
  AndroidView({ view }, modifier)
}

/** The gray levels of a camera frame, row after row without the padding its rows may carry. */
private fun ImageProxy.gray(): ByteArray {
  val plane = planes[0]
  val buffer = plane.buffer
  val out = ByteArray(width * height)
  if (plane.rowStride == width) {
    buffer.get(out, 0, minOf(out.size, buffer.remaining()))
  } else {
    for (y in 0 until height) {
      buffer.position(y * plane.rowStride)
      buffer.get(out, y * width, minOf(width, buffer.remaining()))
    }
  }
  return out
}
