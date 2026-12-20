package com.optimint.sandbox.watch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.FragmentActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.optimint.sandbox.MainActivity
import com.optimint.sandbox.ui.OptiMintTheme
import com.optimint.sandbox.ui.toUiSentenceCase
import com.optimint.sandbox.voice.SUPPORTED_LANGUAGES

class WatchAssistActivity : FragmentActivity() {

    private lateinit var voiceManager: WatchVoiceManager
    private var statusText by mutableStateOf("Connecting watch voice...".toUiSentenceCase())
    private var transcriptText by mutableStateOf("")
    private var englishText by mutableStateOf("")
    private var replyText by mutableStateOf("")

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results[Manifest.permission.RECORD_AUDIO] == true) {
            beginVoiceCapture()
        } else {
            statusText = "Microphone permission needed".toUiSentenceCase()
        }
    }

    private val speechFallbackLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { res ->
        val spoken = res.data
            ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            ?.firstOrNull()
            ?.trim()
            .orEmpty()
        if (spoken.isNotBlank()) {
            voiceManager.processTextInLanguage(spoken, SUPPORTED_LANGUAGES.first(), true) { outcome ->
                handleOutcome(outcome)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        voiceManager = WatchVoiceManager(this, lifecycleScope)

        setContent {
            OptiMintTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(20.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Watch voice assistant".toUiSentenceCase(),
                            style = MaterialTheme.typography.titleLarge
                        )
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(16.dp)) {
                                Text(text = statusText.toUiSentenceCase(), style = MaterialTheme.typography.bodyMedium)
                                if (transcriptText.isNotBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = "Spoken: \"$transcriptText\"".toUiSentenceCase(),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (englishText.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        text = "English: \"$englishText\"".toUiSentenceCase(),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (replyText.isNotBlank()) {
                                    Spacer(Modifier.height(8.dp))
                                    Text(
                                        text = replyText.toUiSentenceCase(),
                                        style = MaterialTheme.typography.bodyLarge
                                    )
                                }
                            }
                        }
                        Button(
                            onClick = { beginVoiceCapture() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Speak again".toUiSentenceCase())
                        }
                        Button(
                            onClick = { finish() },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Done".toUiSentenceCase())
                        }
                    }
                }
            }
        }

        beginVoiceCapture()
    }

    private fun beginVoiceCapture() {
        val hasAudio = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        val needsBt = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.BLUETOOTH_CONNECT
            ) != PackageManager.PERMISSION_GRANTED
        if (!hasAudio || needsBt) {
            statusText = "Microphone permission needed".toUiSentenceCase()
            permissionLauncher.launch(voiceManager.requiredVoicePermissions(true))
            return
        }
        voiceManager.startListening(
            language = SUPPORTED_LANGUAGES.first(),
            useWatchSpeaker = true,
            onStatus = { runOnUiThread { statusText = it.toUiSentenceCase() } },
            onPermissionRequired = { perms -> runOnUiThread { permissionLauncher.launch(perms) } },
            onFallbackIntent = { intent -> runOnUiThread { speechFallbackLauncher.launch(intent) } },
            onResult = { outcome -> handleOutcome(outcome) }
        )
    }

    private fun handleOutcome(outcome: VoiceCommandOutcome) {
        runOnUiThread {
            transcriptText = outcome.spokenTranscript
            englishText = outcome.englishTranscript
            replyText = outcome.replyText.toUiSentenceCase()
            statusText = "Completed".toUiSentenceCase()
            if (outcome.actionRoute.startsWith("OPTIBEAM_SEND:")) {
                val amount = outcome.actionRoute.substringAfter(":").toIntOrNull() ?: 1
                startActivity(
                    Intent(this, MainActivity::class.java).apply {
                        putExtra("extra_open_tab", 1)
                        putExtra("extra_optibeam_amount", amount)
                    }
                )
            }
        }
    }

    override fun onDestroy() {
        voiceManager.shutdown()
        super.onDestroy()
    }
}
