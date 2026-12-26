package com.edith.assistant

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.mutableIntStateOf

class MainActivity : ComponentActivity() {
    private val tick = mutableIntStateOf(0)

    private val permLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        tick.intValue++
        if (Manifest.permission.RECORD_AUDIO.let { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } && pendingListen) {
            pendingListen = false
            Assistant.listenOnce()
        }
    }
    private var pendingListen = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            EdithTheme {
                EdithRoot(
                    tick = tick.intValue,
                    requestPerms = { perms -> permLauncher.launch(perms) },
                    onMic = { startVoice() }
                )
            }
        }
        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        tick.intValue++
    }

    private fun handleIntent(i: Intent?) {
        if (i?.getBooleanExtra("listen", false) == true || i?.action == Intent.ACTION_ASSIST) startVoice()
    }

    private fun startVoice() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingListen = true
            permLauncher.launch(arrayOf(Manifest.permission.RECORD_AUDIO))
            return
        }
        Assistant.listenOnce()
    }

    companion object {
        val runtimePerms: Array<String>
            get() {
                val l = mutableListOf(
                    Manifest.permission.RECORD_AUDIO, Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS,
                    Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS,
                    Manifest.permission.SEND_SMS
                )
                if (Build.VERSION.SDK_INT >= 33) l.add(Manifest.permission.POST_NOTIFICATIONS)
                return l.toTypedArray()
            }
    }
}
