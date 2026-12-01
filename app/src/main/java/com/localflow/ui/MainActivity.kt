package com.localflow.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.localflow.BuildConfig
import com.localflow.DictationResult
import com.localflow.Pipeline
import com.localflow.audio.Recorder
import com.localflow.audio.RecorderException
import com.localflow.models.ModelInfo
import com.localflow.models.ModelManager
import com.localflow.settings.K
import com.localflow.settings.Prefs
import com.localflow.settings.SettingsRepo
import com.localflow.stt.EngineHost
import com.localflow.stt.WhisperEngine
import com.localflow.stt.WhisperJni
import kotlinx.coroutines.launch
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { MaterialTheme { Surface(Modifier.fillMaxSize()) { App() } } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun App() {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val tabs = listOf("Setup", "Keyboard", "Voice", "Models", "Try it")
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        TopAppBar(title = { Text("LocalFlow") })
        ScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            tabs.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            when (tab) {
                0 -> SetupTab()
                1 -> KeyboardTab()
                2 -> SettingsTab()
                3 -> ModelsTab()
                else -> TryTab()
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Setup / onboarding
// ------------------------------------------------------------------------------------------------

@Composable
private fun SetupTab() {
    val ctx = LocalContext.current
    val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
    var micOk by remember { mutableStateOf(false) }
    var enabled by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(false) }
    var modelOk by remember { mutableStateOf(false) }
    var photoOk by remember { mutableStateOf(false) }
    val mediaPerm = if (android.os.Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE

    fun refresh() {
        micOk = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        enabled = imm.enabledInputMethodList.any { it.packageName == ctx.packageName }
        val cur = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD) ?: ""
        selected = cur.startsWith(ctx.packageName + "/")
        modelOk = ModelManager.list(ctx).any { it.valid }
        photoOk = ContextCompat.checkSelfPermission(ctx, mediaPerm) == PackageManager.PERMISSION_GRANTED
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    val scope = rememberCoroutineScope()
    var importMsg by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            importMsg = "Importing..."
            ModelManager.import(ctx, uri).fold(
                { importMsg = "Imported ${it.name}"; refresh() },
                { importMsg = it.message },
            )
        }
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Offline voice dictation. Nothing leaves your phone - this app has no internet permission.",
            style = MaterialTheme.typography.bodyMedium)
        StepCard(1, "Allow microphone", micOk, "Grant permission") { permLauncher.launch(Manifest.permission.RECORD_AUDIO) }
        StepCard(2, "Enable the LocalFlow keyboard (typing + voice)", enabled, "Open keyboard settings") {
            ctx.startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        StepCard(3, "Select LocalFlow as the active keyboard", selected, "Choose keyboard") { imm.showInputMethodPicker() }
        StepCard(4, "Import a Whisper model (ggml-base.en-q5_1.bin)", modelOk, "Pick model file") {
            picker.launch(arrayOf("*/*"))
        }
        StepCard(5, "Optional: show my latest screenshot in the keyboard", photoOk, "Allow photo access") { photoLauncher.launch(mediaPerm) }
        importMsg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        Text("Tip: you can also copy the model with  adb push ggml-base.en-q5_1.bin /sdcard/Android/data/com.localflow/files/models/",
            style = MaterialTheme.typography.bodySmall)
        Text("Typing: use it like any keyboard - glide across letters, slide on the space bar to move the cursor, tap the pencil for copy/paste. Voice: hold the mic key, speak, release. Customise everything in the Keyboard tab.",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun StepCard(n: Int, title: String, done: Boolean, action: String, onClick: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("$n. $title", style = MaterialTheme.typography.titleSmall)
                Text(if (done) "Done" else "Not done yet",
                    color = if (done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
            }
            if (!done) Button(onClick = onClick) { Text(action) }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Models
// ------------------------------------------------------------------------------------------------

@Composable
private fun ModelsTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by SettingsRepo.flow(ctx).collectAsState(initial = Prefs())
    var models by remember { mutableStateOf<List<ModelInfo>>(emptyList()) }
    var msg by remember { mutableStateOf<String?>(null) }
    fun refresh() { models = ModelManager.list(ctx) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            msg = "Importing (this can take a few seconds)..."
            ModelManager.import(ctx, uri).fold({ msg = "Imported ${it.name}"; refresh() }, { msg = it.message })
        }
    }
    val active = ModelManager.resolve(ctx, prefs.activeModel)?.name

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Models folder:\n${ModelManager.dir(ctx).absolutePath}", style = MaterialTheme.typography.bodySmall)
        Button(onClick = { picker.launch(arrayOf("*/*")) }) { Text("Import model file") }
        msg?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        if (models.isEmpty()) Text("No models yet. Import ggml-base.en-q5_1.bin (or ggml-small.en-q5_1.bin).")
        models.forEach { m ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = m.valid && m.name == active, enabled = m.valid, onClick = {
                            scope.launch { SettingsRepo.set(ctx, K.activeModel, m.name); EngineHost.unloadNow() }
                        })
                        Column(Modifier.weight(1f)) {
                            Text(m.name, style = MaterialTheme.typography.titleSmall)
                            Text("%.1f MB".format(m.sizeBytes / 1048576.0), style = MaterialTheme.typography.bodySmall)
                            Text(m.file.absolutePath, style = MaterialTheme.typography.bodySmall)
                            m.error?.let { Text("Invalid: $it", color = MaterialTheme.colorScheme.error) }
                        }
                        TextButton(onClick = { ModelManager.delete(m); EngineHost.unloadNow(); refresh() }) { Text("Delete") }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------
// Settings
// ------------------------------------------------------------------------------------------------

@Composable
private fun SettingsTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by SettingsRepo.flow(ctx).collectAsState(initial = Prefs())
    var dict by remember(prefs.dictionary) { mutableStateOf(prefs.dictionary) }

    @Composable fun SwitchRow(label: String, sub: String? = null, value: Boolean, onChange: (Boolean) -> Unit) =
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(label); sub?.let { Text(it, style = MaterialTheme.typography.bodySmall) } }
            Switch(checked = value, onCheckedChange = onChange)
        }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Recording", style = MaterialTheme.typography.titleMedium)
        SwitchRow("Tap-to-start / tap-to-stop", "Off = hold the mic while speaking", prefs.toggleMode) {
            scope.launch { SettingsRepo.set(ctx, K.toggleMode, it) }
        }
        SwitchRow("Auto-stop after 2 s of silence", "Toggle mode only", prefs.autoStop) {
            scope.launch { SettingsRepo.set(ctx, K.autoStop, it) }
        }
        Text("Unload model after ${prefs.idleUnloadSec} s idle")
        Slider(value = prefs.idleUnloadSec.toFloat(), valueRange = 15f..300f, onValueChange = {
            scope.launch { SettingsRepo.set(ctx, K.idleUnloadSec, it.toInt()) }
        })
        Text("Maximum recording length: ${prefs.maxRecordSec} s")
        Slider(value = prefs.maxRecordSec.toFloat(), valueRange = 10f..120f, onValueChange = {
            scope.launch { SettingsRepo.set(ctx, K.maxRecordSec, it.toInt()) }
        })
        HorizontalDivider()
        Text("Text cleanup", style = MaterialTheme.typography.titleMedium)
        SwitchRow("Remove filler words", "um, uh, erm, hmm", prefs.removeFillers) { scope.launch { SettingsRepo.set(ctx, K.removeFillers, it) } }
        SwitchRow("Also remove \"you know\"", null, prefs.removeYouKnow) { scope.launch { SettingsRepo.set(ctx, K.removeYouKnow, it) } }
        SwitchRow("Spoken commands", "\"new line\", \"new paragraph\", \"period\", \"comma\", \"question mark\"", prefs.spokenCommands) {
            scope.launch { SettingsRepo.set(ctx, K.spokenCommands, it) }
        }
        Text("Custom dictionary (one per line:  spoken=>written)")
        OutlinedTextField(value = dict, onValueChange = { dict = it }, modifier = Modifier.fillMaxWidth(), minLines = 3)
        Button(onClick = { scope.launch { SettingsRepo.set(ctx, K.dictionary, dict) } }, enabled = dict != prefs.dictionary) { Text("Save dictionary") }
    }
}

// ------------------------------------------------------------------------------------------------
// Try it: in-app record + transcribe (M1/M3 debug screen)
// ------------------------------------------------------------------------------------------------

@Composable
private fun TryTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var recorder by remember { mutableStateOf<Recorder?>(null) }
    var output by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("whisper: " + runCatching { WhisperJni.version() + " [" + WhisperJni.libVariant + "]" }.getOrElse { "native lib failed: ${it.message}" }) }
    var busy by remember { mutableStateOf(false) }
    val hasAsset = remember { runCatching { ctx.assets.open("jfk.wav").close(); true }.getOrDefault(false) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}

    fun show(r: DictationResult) {
        when (r) {
            is DictationResult.Text -> {
                output = r.text
                val s = r.stats
                info = if (s != null) "audio %.1fs, inference %d ms, RTF %.2f, native heap %d MB"
                    .format(s.audioSec, s.inferenceMs, s.rtf, WhisperEngine.nativeHeapMb()) else ""
            }
            DictationResult.NoSpeech -> output = "(no speech detected)"
            is DictationResult.Failure -> output = "Error: ${r.message}"
        }
        busy = false
    }

    Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(info, style = MaterialTheme.typography.bodySmall)
        Button(enabled = !busy, onClick = {
            if (recorder == null) {
                if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
                    permLauncher.launch(Manifest.permission.RECORD_AUDIO); return@Button
                }
                val r = Recorder(60)
                try { r.start(scope); recorder = r; output = "Listening..." } catch (e: RecorderException) { output = e.message ?: "Mic error" }
            } else {
                val r = recorder!!; recorder = null; busy = true; output = "Transcribing..."
                scope.launch { val pcm = r.stop(); show(Pipeline.run(ctx.applicationContext, pcm) { null }) }
            }
        }) { Text(if (recorder == null) "Start recording" else "Stop and transcribe") }

        if (hasAsset) Button(enabled = !busy && recorder == null, onClick = {
            busy = true; output = "Transcribing jfk.wav..."
            scope.launch {
                val pcm = ctx.assets.open("jfk.wav").use { readWav(it.readBytes()) }
                show(Pipeline.run(ctx.applicationContext, pcm) { null })
            }
        }) { Text("Transcribe bundled jfk.wav (debug)") }

        Card(Modifier.fillMaxWidth()) { Text(output.ifEmpty { "Transcript appears here." }, Modifier.padding(16.dp)) }
        Text("Build: ${BuildConfig.VERSION_NAME} (${if (BuildConfig.DEBUG) "debug" else "release"})", style = MaterialTheme.typography.bodySmall)
    }
}

/** Minimal 16-bit PCM mono 16 kHz WAV reader (44-byte header, as in whisper.cpp samples). */
private fun readWav(bytes: ByteArray): ShortArray {
    val n = (bytes.size - 44) / 2
    val bb = ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(ByteOrder.LITTLE_ENDIAN)
    return ShortArray(n) { bb.short }
}
