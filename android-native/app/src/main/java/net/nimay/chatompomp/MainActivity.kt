package net.nimay.chatompomp

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {

    private val vm: AppViewModel by viewModels()
    private val notifications = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }
    private var pendingLink by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        installCrashLog()
        // Testinngang for tale: hvis denne filen er lagt inn, leser mikrofonen
        // den i stedet for ekte lyd. Filen finnes ikke i en vanlig installasjon.
        AssistantAudio.testWav = java.io.File(getExternalFilesDir(null), "test-utterance.wav")
            .takeIf { it.exists() }
        handleIntent(intent)
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent {
            ChatOmpTheme(spec = vm.theme) {
            androidx.compose.runtime.CompositionLocalProvider(LocalLang provides vm.lang) {
                pendingLink?.let { link ->
                    AlertDialog(
                        onDismissRequest = { pendingLink = null },
                        title = { Text("Koble til OMP Desktop?") },
                        text = { Text("Bruk engangskoden hvis du åpnet koblingen fra din egen PC.") },
                        confirmButton = {
                            TextButton(onClick = {
                                pendingLink = null
                                lifecycleScope.launch {
                                    vm.pair(link).onFailure { vm.reportError(it.message ?: "Paring feilet.") }
                                }
                            }) { Text("Koble til") }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingLink = null }) { Text("Avbryt") }
                        },
                    )
                }
                if (vm.pairing == null) PairingScreen(vm) else {
                    androidx.compose.foundation.layout.Box {
                        MainApp(vm)
                        if (vm.assistantOverlay) VoiceOverlay(vm)
                    }
                }
                }
            }
        }
    }

    /** Write uncaught exceptions to a file we can pull with adb, then rethrow. */
    private fun installCrashLog() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            runCatching {
                val dir = getExternalFilesDir(null) ?: filesDir
                val file = java.io.File(dir, "crash.txt")
                file.appendText(
                    "\n=== " + java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US).format(java.util.Date()) +
                        " (" + thread.name + ") ===\n" + android.util.Log.getStackTraceString(error) + "\n",
                )
            }
            previous?.uncaughtException(thread, error)
        }
    }
    override fun onResume() {
        super.onResume()
        // Coming back from background: refresh sessions and the current turn so
        // the app never keeps a dead stream's state.
        vm.onAppResumed()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(Notifications.EXTRA_STOP_ROUTINE, false) == true) {
            vm.stopRoutine()
            intent.removeExtra(Notifications.EXTRA_STOP_ROUTINE)
        }
        if (intent?.getBooleanExtra(Notifications.EXTRA_STOP_RECORDING, false) == true) {
            vm.stopRecording()
            intent.removeExtra(Notifications.EXTRA_STOP_RECORDING)
        }
        intent?.getStringExtra(Notifications.EXTRA_RUN_ROUTINE)?.let { id ->
            vm.startRoutineById(id)
            intent.removeExtra(Notifications.EXTRA_RUN_ROUTINE)
        }
        val data = intent?.data?.toString() ?: return
        if (data.startsWith("chatomp://pair/")) pendingLink = data
    }
}
