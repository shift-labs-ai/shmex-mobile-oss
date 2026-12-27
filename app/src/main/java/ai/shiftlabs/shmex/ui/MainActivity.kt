package ai.shiftlabs.shmex.ui

import ai.shiftlabs.shmex.R
import ai.shiftlabs.shmex.core.LanguageMode
import ai.shiftlabs.shmex.core.LastRun
import ai.shiftlabs.shmex.core.Settings
import ai.shiftlabs.shmex.service.DictationAccessibilityService
import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import android.provider.Settings as SystemSettings

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Settings.get(this).importSetupFile(this)
        setContent { ShmexTheme { MainScreen() } }
    }
}

// ── State ────────────────────────────────────────────────────────────────

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = Settings.get(app)

    var micAllowed by mutableStateOf(false); private set
    var bubbleOn by mutableStateOf(false); private set
    var openAiSaved by mutableStateOf(false); private set
    var languageMode by mutableStateOf(LanguageMode.AUTO); private set
    var useContext by mutableStateOf(false); private set
    var lastRun by mutableStateOf<LastRun?>(null); private set

    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> readSettings() }

    init {
        settings.onChange(listener)
        readSettings()
        readPermissions()
    }

    override fun onCleared() = settings.removeOnChange(listener)

    private fun readSettings() {
        openAiSaved = settings.openAiConfigured
        languageMode = settings.languageMode
        useContext = settings.useContext
        lastRun = settings.lastRun
    }

    fun refresh() {
        settings.importSetupFile(getApplication())
        readPermissions()
        readSettings()
    }

    private fun readPermissions() {
        val context = getApplication<Application>()
        micAllowed = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        bubbleOn = bubbleServiceEnabled(context)
    }

    fun choose(mode: LanguageMode) { settings.languageMode = mode }
    fun setContextHint(on: Boolean) { settings.useContext = on }
    fun saveOpenAiKey(key: String) { settings.openAiKey = key }

    private fun bubbleServiceEnabled(context: Context): Boolean {
        val enabled = SystemSettings.Secure.getString(
            context.contentResolver, SystemSettings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val mine = ComponentName(context, DictationAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == mine }
    }
}

// ── Screen ───────────────────────────────────────────────────────────────

@Composable
private fun MainScreen(vm: MainViewModel = viewModel()) {
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { vm.refresh() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        // Keeps clear of the status bar and the keyboard; the page scrolls inside it.
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { SetupScreen(vm) }
    }
}

@Composable
private fun SetupScreen(vm: MainViewModel) {
    val context = LocalContext.current

    val askForMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        vm.refresh()
        // Refused twice, Android stops asking: send the person to the app's own settings page.
        if (!granted) context.startActivity(
            Intent(SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
        )
    }
    var editingKey by remember { mutableStateOf(false) }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Header()
        val stepsLeft = listOf(vm.micAllowed, vm.bubbleOn).count { !it }
        StatusCard(stepsLeft, vm.openAiSaved)

        if (stepsLeft > 0) {
            Section("Finish setting up") {
                Step(
                    done = vm.micAllowed,
                    title = "Allow the microphone",
                    detail = "Used only while you dictate.",
                    action = "Allow",
                ) { askForMic.launch(Manifest.permission.RECORD_AUDIO) }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Step(
                    done = vm.bubbleOn,
                    title = "Turn on the bubble",
                    detail = "In Accessibility, open Shmex Mobile and switch it on. That is what lets it " +
                        "read the focused field, insert your words and check they arrived.",
                    action = "Open",
                ) { context.startActivity(Intent(SystemSettings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
        }

        Section("Try it here") {
            var draft by remember { mutableStateOf("") }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                modifier = Modifier.fillMaxWidth(),
                minLines = 3,
                placeholder = { Text("Tap here, then tap the bubble and speak.") },
                shape = RoundedCornerShape(14.dp),
            )
            vm.lastRun?.let { Caption(describe(it)) }
        }

        Section("Where your voice goes") {
            EngineRow(
                dot = if (vm.openAiSaved) Good else MaterialTheme.colorScheme.outline,
                title = "OpenAI",
                detail = if (vm.openAiSaved) "Key saved. Each recording is sent to OpenAI to be transcribed."
                    else "Add your own OpenAI API key. Recordings are sent to OpenAI to be transcribed.",
                action = if (vm.openAiSaved) "Replace" else "Add key",
                onAction = { editingKey = true },
            )
            if (vm.openAiSaved) {
                TextButton(onClick = { vm.saveOpenAiKey("") }) { Text("Remove key") }
            }
        }

        Section("Language") {
            Choice(
                options = listOf(LanguageMode.AUTO to "Auto", LanguageMode.HEBREW_ENGLISH to "Both", LanguageMode.HEBREW to "עברית", LanguageMode.ENGLISH to "English"),
                selected = vm.languageMode,
                onSelect = vm::choose,
            )
            Caption(
                when (vm.languageMode) {
                    LanguageMode.AUTO -> "The language is worked out from your voice, each time."
                    LanguageMode.HEBREW_ENGLISH -> "OpenAI is told to expect Hebrew, English or a mix."
                    else -> "OpenAI is told which language to expect."
                }
            )
        }

        Section("Options") {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Use nearby text as a hint", style = MaterialTheme.typography.bodyLarge)
                    Caption("Send up to 300 characters before the cursor to OpenAI to help with spelling. Skipped when the field requests private input.")
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = vm.useContext, onCheckedChange = vm::setContextHint)
            }
        }
        Spacer(Modifier.height(8.dp))
    }

    if (editingKey) KeyDialog(onDismiss = { editingKey = false }) { key ->
        vm.saveOpenAiKey(key); editingKey = false
    }
}

private fun describe(run: LastRun): String = when {
    run.error != null -> "Last try didn't work: ${run.error}"
    else -> "Last dictation took %.1f seconds.".format(run.millis / 1000.0)
}

// ── Pieces ───────────────────────────────────────────────────────────────

@Composable
private fun Header() {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(Eggplant),
            contentAlignment = Alignment.Center,
        ) { Icon(painterResource(R.drawable.ic_mic), contentDescription = null, tint = Color.White) }
        Spacer(Modifier.width(12.dp))
        Column {
            Text("Shmex Mobile", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text("Speak anywhere you can type", style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatusCard(stepsLeft: Int, keySaved: Boolean) {
    val ready = stepsLeft == 0 && keySaved
    val container = if (ready) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.secondaryContainer
    val content = if (ready) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSecondaryContainer
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(24.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                when {
                    stepsLeft == 2 -> "Two steps to go"
                    stepsLeft == 1 -> "One step to go"
                    !keySaved -> "Add an OpenAI key"
                    else -> "Ready"
                },
                style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    stepsLeft > 0 -> "Finish the setup below and the bubble will appear whenever you tap a text field."
                    !keySaved -> "Dictation needs your OpenAI API key. Add it below."
                    else -> "Tap any text field. The bubble appears beside the keyboard: tap it, speak, tap again."
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

@Composable
private fun Step(done: Boolean, title: String, detail: String, action: String, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(28.dp).clip(CircleShape)
                .background(if (done) Good else MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) { if (done) Text("✓", color = Color.White, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Caption(if (done) "Done." else detail)
        }
        if (!done) {
            Spacer(Modifier.width(8.dp))
            Button(onClick = onClick) { Text(action) }
        }
    }
}

@Composable
private fun EngineRow(
    dot: Color,
    title: String,
    detail: String,
    action: String?,
    onAction: () -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
            Caption(detail)
        }
        if (action != null) FilledTonalButton(onClick = onAction) { Text(action) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> Choice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        options.forEachIndexed { index, (value, label) ->
            SegmentedButton(
                selected = value == selected,
                onClick = { onSelect(value) },
                shape = SegmentedButtonDefaults.itemShape(index = index, count = options.size),
                icon = {},
            ) { Text(label, maxLines = 1) }
        }
    }
}

@Composable
private fun KeyDialog(onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var key by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("OpenAI key") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Caption("Stored encrypted on this phone. OpenAI charges your account for transcription.")
                OutlinedTextField(key, { key = it }, label = { Text("Key") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
        },
        confirmButton = { TextButton(onClick = { onSave(key) }, enabled = key.trim().length > 20) { Text("Save") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
