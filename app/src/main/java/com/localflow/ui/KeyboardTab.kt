package com.localflow.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.localflow.kb.*
import com.localflow.settings.SettingsRepo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A keyboard host for the in-app preview: typed text goes into a Compose state so the preview works without enabling the IME. */
private class PreviewHost(private val text: MutableState<String>, private val shiftOf: () -> Int) : KeyboardHost {
    override fun onText(text: String) { this.text.value += text }
    override fun onBackspace() { text.value = text.value.dropLast(1) }
    override fun onEnter() { text.value += "\n" }
    override fun onSpace() { text.value += " " }
    override fun onCursorMove(steps: Int) {}
    override fun onGlobe(long: Boolean) {}
    override fun onMic(down: Boolean) {}
    override fun onGlide(path: List<Pt>, centers: Map<Char, Pt>, keyW: Float, shift: Int) {
        val w = DictHolder.decoder?.decode(path, centers, keyW, 1, null)?.firstOrNull() ?: return
        val cased = when (shift) { 2 -> w.uppercase(); 1 -> w.replaceFirstChar { it.uppercaseChar() }; else -> w }
        text.value += cased + " "
    }
    override fun onSuggestion(s: Sug) {}
    override fun onEditAction(a: EditAction) {}
    override fun onSelectMode(on: Boolean) {}
    override fun onOpenSettings() {}
    override fun onStatusClick() {}
    override fun onPasteClip(text: String) { this.text.value += text }
    override fun onClearClips() {}
    override fun onThemeChosen(name: String) {}
    override fun onCycleOneHanded() {}
    override fun onClipChip(chip: ClipChip) {}
    override fun onClipChipDismissed() {}
}

@Composable
fun KeyboardTab() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var loaded by remember { mutableStateOf<KbConfig?>(null) }
    LaunchedEffect(Unit) {
        loaded = SettingsRepo.getKb(ctx)
        withContext(Dispatchers.Default) { try { DictHolder.load(ctx) } catch (_: Exception) {} }
    }
    val cfg = loaded ?: return Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
    val mediaPerm = if (android.os.Build.VERSION.SDK_INT >= 33) android.Manifest.permission.READ_MEDIA_IMAGES else android.Manifest.permission.READ_EXTERNAL_STORAGE
    var granted by remember { mutableStateOf(androidx.core.content.ContextCompat.checkSelfPermission(ctx, mediaPerm) == android.content.pm.PackageManager.PERMISSION_GRANTED) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { granted = it }
    KeyboardSettings(cfg, granted, { launcher.launch(mediaPerm) }) { n -> loaded = n; scope.launch { SettingsRepo.setKb(ctx, n) } }
}

/** Stateless settings screen: shows [cfg] and reports every change through [onChange]. */
@Composable
fun KeyboardSettings(cfg: KbConfig, mediaGranted: Boolean = true, onRequestMedia: () -> Unit = {}, onChange: (KbConfig) -> Unit) {
    fun update(n: KbConfig) = onChange(n)
    val typed = remember { mutableStateOf("") }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // ---- live preview ------------------------------------------------------------------------------
        Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(10.dp)) {
                Text("Live preview - tap, glide and long-press the keys below", style = MaterialTheme.typography.labelMedium)
                OutlinedTextField(typed.value, { typed.value = it }, Modifier.fillMaxWidth().padding(vertical = 6.dp), minLines = 2, maxLines = 3,
                    placeholder = { Text("Typed text appears here") })
                AndroidView(
                    modifier = Modifier.fillMaxWidth(),
                    factory = { c -> KeyboardRoot(c, PreviewHost(typed) { 0 }) },
                    update = { it.applyConfig(cfg) },
                )
                TextButton(onClick = { typed.value = "" }) { Text("Clear") }
            }
        }

        // ---- theme ---------------------------------------------------------------------------------------
        Section("Theme", initiallyOpen = true) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (Themes.all).forEach { t ->
                    val sel = cfg.themeName == t.name
                    Column(
                        Modifier.clip8().border(if (sel) 2.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(10.dp))
                            .clickable { update(cfg.copy(themeName = t.name)) }.padding(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Row(Modifier.background(Color(t.background), RoundedCornerShape(6.dp)).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            listOf(t.key, t.special, t.accent).forEach { Box(Modifier.size(18.dp).background(Color(it), RoundedCornerShape(4.dp))) }
                        }
                        Text(t.label, style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
            var open by remember { mutableStateOf(false) }
            TextButton(onClick = { open = !open }) { Text(if (open) "Hide custom colours" else "Customise every colour (${cfg.theme.label})") }
            if (open) KbTheme.COLOR_LABELS.forEachIndexed { i, name -> ColorRow(name, cfg.theme.toList()[i]) { update(cfg.withColor(i, it)) } }
        }

        Section("Size & shape") {
            SliderRow("Keyboard height", cfg.heightPct, 60..150, "%") { update(cfg.copy(heightPct = it)) }
            SliderRow("Gap at the bottom (above the gesture bar)", cfg.bottomPadDp, 0..48, " dp") { update(cfg.copy(bottomPadDp = it)) }
            SliderRow("Gap between keys (sideways)", cfg.keyGapDp, 0..12, " dp") { update(cfg.copy(keyGapDp = it)) }
            SliderRow("Gap between rows", cfg.rowGapDp, 0..16, " dp") { update(cfg.copy(rowGapDp = it)) }
            SliderRow("Key corner radius", cfg.cornerDp, 0..28, " dp") { update(cfg.copy(cornerDp = it)) }
            SliderRow("Key border", cfg.borderDp, 0..4, " dp") { update(cfg.copy(borderDp = it)) }
            ChoiceRow("One-handed mode", listOf("off" to "Off", "left" to "Left", "right" to "Right"), cfg.oneHanded) { update(cfg.copy(oneHanded = it)) }
        }

        Section("Look of the keys") {
            ChoiceRow("Font", listOf("sans" to "Sans", "serif" to "Serif", "mono" to "Mono", "bold" to "Bold"), cfg.font) { update(cfg.copy(font = it)) }
            SliderRow("Text size", cfg.fontPct, 70..150, "%") { update(cfg.copy(fontPct = it)) }
            SwitchRow("Number row", "Always show 1-0 above the letters", cfg.numberRow) { update(cfg.copy(numberRow = it)) }
            SwitchRow("Small number hints on letters", "Long-press a letter to type its number", cfg.hints) { update(cfg.copy(hints = it)) }
            SwitchRow("Always show capital letters", null, cfg.uppercaseLabels) { update(cfg.copy(uppercaseLabels = it)) }
            SwitchRow("Key pop-up preview", null, cfg.keyPreview) { update(cfg.copy(keyPreview = it)) }
            SwitchRow("Globe key (switch keyboard)", null, cfg.bottomGlobe) { update(cfg.copy(bottomGlobe = it)) }
            SwitchRow("Mic key (hold to dictate)", null, cfg.bottomMic) { update(cfg.copy(bottomMic = it)) }
            OutlinedTextField(cfg.spaceLabel, { update(cfg.copy(spaceLabel = it.take(24))) }, Modifier.fillMaxWidth(), singleLine = true,
                label = { Text("Text on the space bar (empty = none)") })
        }

        Section("Feel") {
            SwitchRow("Vibrate on key press", null, cfg.haptic) { update(cfg.copy(haptic = it)) }
            if (cfg.haptic) SliderRow("Vibration strength", cfg.hapticMs, 3..60, " ms") { update(cfg.copy(hapticMs = it)) }
            SwitchRow("Key click sound", null, cfg.sound) { update(cfg.copy(sound = it)) }
            if (cfg.sound) SliderRow("Click volume", cfg.soundVol, 5..100, "%") { update(cfg.copy(soundVol = it)) }
            SliderRow("Long-press delay", cfg.longPressMs, 150..800, " ms") { update(cfg.copy(longPressMs = it)) }
        }

        Section("Typing") {
            SwitchRow("Auto-capitalise", "Follows the app's own rules (sentence starts)", cfg.autoCap) { update(cfg.copy(autoCap = it)) }
            SwitchRow("Capital letter on every word when an app asks", "Some name/title fields ask for it. Off = capitals only at the start of sentences", cfg.capEveryWord) { update(cfg.copy(capEveryWord = it)) }
            SwitchRow("Double-space adds a full stop", null, cfg.doubleSpacePeriod) { update(cfg.copy(doubleSpacePeriod = it)) }
            SwitchRow("Suggestions", "Word completions and next-word prediction in the bar above the keys", cfg.suggestions) { update(cfg.copy(suggestions = it)) }
            SwitchRow("Autocorrect", "Fixes typos when you press space. Backspace right after undoes it", cfg.autocorrect) { update(cfg.copy(autocorrect = it)) }
            SwitchRow("Next-word prediction", "Suggests the next word before you type it", cfg.nextWord) { update(cfg.copy(nextWord = it)) }
            SwitchRow("Hide offensive words in suggestions", null, cfg.blockOffensive) { update(cfg.copy(blockOffensive = it)) }
            val ctxLocal = LocalContext.current
            var cleared by remember { mutableStateOf(false) }
            OutlinedButton(onClick = { DictHolder.clearLearned(ctxLocal); cleared = true }) { Text(if (cleared) "Learned words cleared" else "Forget words learned from my typing") }
            Text("Learned words stay on this phone only (never uploaded - the app has no internet access).", style = MaterialTheme.typography.bodySmall)
        }

        Section("Glide typing") {
            SwitchRow("Glide typing", "Slide across letters instead of tapping each one", cfg.glide) { update(cfg.copy(glide = it)) }
            SwitchRow("Show the glide trail", null, cfg.trail) { update(cfg.copy(trail = it)) }
            if (cfg.trail) SliderRow("Trail thickness", cfg.trailDp, 2..14, " dp") { update(cfg.copy(trailDp = it)) }
            SwitchRow("Add a space after a glided word", null, cfg.glideSpace) { update(cfg.copy(glideSpace = it)) }
        }

        Section("Copied text & screenshots") {
            SwitchRow("Show what I just copied in the suggestion bar", "Tap it to paste. It disappears after 3 minutes or when you start typing a word", cfg.clipChip) { update(cfg.copy(clipChip = it)) }
            if (cfg.clipChip) SwitchRow("Include my latest screenshot", "Shows a thumbnail you can tap to send. Needs photo access; pictures never leave the phone", cfg.screenshotChip) { update(cfg.copy(screenshotChip = it)) }
            if (cfg.clipChip && cfg.screenshotChip && !mediaGranted) OutlinedButton(onClick = onRequestMedia) { Text("Allow photo access") }
        }

        Section("Space bar cursor") {
            SwitchRow("Slide on the space bar to move the cursor", null, cfg.spaceCursor) { update(cfg.copy(spaceCursor = it)) }
            if (cfg.spaceCursor) SliderRow("Distance per cursor step (smaller = faster)", cfg.cursorDp, 6..40, " dp") { update(cfg.copy(cursorDp = it)) }
            Text("Tip: open the Text editing pill and turn on Select to select text while you slide.", style = MaterialTheme.typography.bodySmall)
        }

        Section("Toolbar pills") {
            SwitchRow("Text editing pill", "Arrow pad, select, copy, cut, paste, undo", cfg.toolbarEdit) { update(cfg.copy(toolbarEdit = it)) }
            SwitchRow("Voice pill and mic button in the bar", null, cfg.toolbarVoice) { update(cfg.copy(toolbarVoice = it)) }
            SwitchRow("Settings pill", null, cfg.toolbarSettings) { update(cfg.copy(toolbarSettings = it)) }
        }

        OutlinedButton(onClick = { update(KbConfig()) }, Modifier.fillMaxWidth()) { Text("Reset keyboard to defaults") }
        Spacer(Modifier.height(24.dp))
    }
}

private fun Modifier.clip8() = this.then(Modifier.background(Color.Transparent, RoundedCornerShape(10.dp)))

@Composable
private fun Section(title: String, initiallyOpen: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    var open by rememberSaveable(title) { mutableStateOf(initiallyOpen) }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Text(if (open) "▲" else "▼")
            }
            if (open) Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp), content = content)
        }
    }
}

@Composable
private fun SwitchRow(label: String, sub: String?, value: Boolean, onChange: (Boolean) -> Unit) =
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(label); sub?.let { Text(it, style = MaterialTheme.typography.bodySmall) } }
        Switch(checked = value, onCheckedChange = onChange)
    }

@Composable
private fun SliderRow(label: String, value: Int, range: IntRange, unit: String, onChange: (Int) -> Unit) {
    Column {
        Text("$label: $value$unit")
        Slider(value = value.toFloat(), valueRange = range.first.toFloat()..range.last.toFloat(), onValueChange = { onChange(it.toInt()) })
    }
}

@Composable
private fun ChoiceRow(label: String, options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Column {
        Text(label)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            options.forEach { (k, v) -> FilterChip(selected = selected == k, onClick = { onSelect(k) }, label = { Text(v) }) }
        }
    }
}

@Composable
private fun ColorRow(label: String, argb: Int, onChange: (Int) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val r = (argb shr 16) and 0xFF; val g = (argb shr 8) and 0xFF; val b = argb and 0xFF
    fun mk(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    Column {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(28.dp).background(Color(argb), RoundedCornerShape(6.dp)).border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(6.dp)))
            Text(label, Modifier.weight(1f).padding(start = 10.dp))
            Text("#%06X".format(argb and 0xFFFFFF), style = MaterialTheme.typography.bodySmall)
        }
        if (open) {
            Slider(r.toFloat(), { onChange(mk(it.toInt(), g, b)) }, valueRange = 0f..255f); Text("Red $r", style = MaterialTheme.typography.labelSmall)
            Slider(g.toFloat(), { onChange(mk(r, it.toInt(), b)) }, valueRange = 0f..255f); Text("Green $g", style = MaterialTheme.typography.labelSmall)
            Slider(b.toFloat(), { onChange(mk(r, g, it.toInt())) }, valueRange = 0f..255f); Text("Blue $b", style = MaterialTheme.typography.labelSmall)
            var hex by remember(argb) { mutableStateOf("%06X".format(argb and 0xFFFFFF)) }
            OutlinedTextField(hex, { v ->
                hex = v.uppercase().filter { it in "0123456789ABCDEF" }.take(6)
                if (hex.length == 6) onChange((0xFF shl 24) or hex.toInt(16))
            }, label = { Text("Hex colour") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
    }
}
