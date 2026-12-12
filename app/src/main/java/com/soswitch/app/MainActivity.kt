
package com.soswitch.app

import androidx.compose.runtime.collectAsState
import android.Manifest
import android.content.Intent
import android.util.Log
import com.soswitch.app.instrumentation.ExperimentConfig
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.soswitch.app.ui.theme.SOSwitchTheme
import androidx.compose.foundation.shape.RoundedCornerShape

class MainActivity : ComponentActivity() {

    private val permissionLauncher =
        registerForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) {
            if (requiredPermissions().all {
                    checkSelfPermission(it) ==
                            PackageManager.PERMISSION_GRANTED
                }) {
                launchProtectionService()
            } else {
                Toast.makeText(
                    this,
                    "Please allow monitoring permissions",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

    private fun requiredPermissions(): List<String> {
        val permissions = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= 29) {
            permissions.add(
                Manifest.permission.ACTIVITY_RECOGNITION
            )
        }

        if (Build.VERSION.SDK_INT >= 33) {
            permissions.add(
                Manifest.permission.POST_NOTIFICATIONS
            )
        }

        return permissions
    }

    private fun startProtection() {
        val missingPermissions =
            requiredPermissions().filter {
                checkSelfPermission(it) !=
                        PackageManager.PERMISSION_GRANTED
            }

        if (missingPermissions.isEmpty()) {
            launchProtectionService()
        } else {
            permissionLauncher.launch(
                missingPermissions.toTypedArray()
            )
        }
    }

    /**
     * Starts monitoring, forwarding any experiment configuration that was supplied when
     * this activity was launched.
     *
     * There is NO user interface for this, by design: the Start button is unchanged, and
     * DESIGN.md governs anything a protected person would see. The configuration arrives
     * from the launching intent instead, which is how the paired experiments 007 and 008
     * run from one APK:
     *
     *   adb shell am start -n com.soswitch.app/.MainActivity \
     *       --es session_label exp007-lock_off --ez wake_lock_enabled false
     *
     * With no extras the defaults apply: an unlabelled session WITH the wake lock
     * requested, which reproduces every experiment from 004 onward.
     */
    /**
     * A re-launch must replace the stored intent, or `getIntent()` would keep returning
     * the one that first created this instance.
     *
     * Without this, arming experiment 007 with the wake lock disabled and later reopening
     * the app from the launcher or from recents would resume this same instance still
     * holding the 007 extras, and pressing Start would run the control arm while the
     * operator believed they were running the intervention. That is a silent, invisible
     * failure of a paired experiment, so it is closed in three places: here, by the
     * single-use consumption in [launchProtectionService], and by the label and
     * `lock_requested` written into every session's transition log so the arm can always
     * be verified from the data rather than assumed.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun launchProtectionService() {
        val config = ExperimentConfig.of(
            rawLabel = intent?.getStringExtra(ProtectionService.EXTRA_SESSION_LABEL),
            rawWakeLockEnabled =
                if (intent?.hasExtra(ProtectionService.EXTRA_WAKE_LOCK_ENABLED) == true) {
                    intent.getBooleanExtra(ProtectionService.EXTRA_WAKE_LOCK_ENABLED, true)
                } else {
                    null
                }
        )

        startForegroundService(
            Intent(this, ProtectionService::class.java).apply {
                putExtra(ProtectionService.EXTRA_SESSION_LABEL, config.label)
                putExtra(
                    ProtectionService.EXTRA_WAKE_LOCK_ENABLED,
                    config.wakeLockEnabled
                )
            }
        )

        // SINGLE USE. The configuration belongs to the session that was just started, not
        // to this activity instance. Clearing it means a later Start that was not
        // re-armed falls back to the documented defaults and is labelled "unlabelled",
        // which is visible in the data, instead of quietly repeating the previous arm
        // under its name.
        intent?.removeExtra(ProtectionService.EXTRA_SESSION_LABEL)
        intent?.removeExtra(ProtectionService.EXTRA_WAKE_LOCK_ENABLED)

        Log.d(
            "SOSwitch",
            "Launching session label=${config.label} " +
                    "wakeLockEnabled=${config.wakeLockEnabled}"
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            SOSwitchTheme {
                ProtectionScreen(
                    onStart = { startProtection() },
                    onStop = {
                        stopService(
                            Intent(
                                this,
                                ProtectionService::class.java
                            )
                        )
                    }
                )
            }
        }
    }
}

@Composable
fun ProtectionScreen(
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    val snapshot = MonitoringState.snapshot.collectAsState().value
    Surface(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                "SOSwitch",
                style = MaterialTheme.typography.headlineLarge
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text("Development Build v0.2")

            Spacer(modifier = Modifier.height(32.dp))


            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Developer diagnostics",
                    style = MaterialTheme.typography.titleLarge
                )

                Text(
                    if (snapshot.running)
                        "Service: Running"
                    else
                        "Service: Stopped"
                )

                Text(
                    if (snapshot.accelerometerRegistered)
                        "Accelerometer: Registered"
                    else
                        "Accelerometer: Not registered"
                )

                Text("Uptime: ${snapshot.uptimeSeconds} seconds")

                Text("Heartbeats: ${snapshot.heartbeatCount}")

                Text("Motion samples: ${snapshot.motionSamples}")

                val rate = snapshot.sampleRateHz?.let {
                    String.format(java.util.Locale.US, "%.2f Hz", it)
                } ?: "Not available"

                Text("Sample rate: $rate")
            }

            Spacer(modifier = Modifier.height(24.dp))



            Button(
                onClick = onStart,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
            ) {
                Text("Start Test Service")
            }

            Spacer(modifier = Modifier.height(16.dp))


            OutlinedButton(
                onClick = onStop,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
            ) {
                Text("Stop Test Service")
            }


            Spacer(modifier = Modifier.height(24.dp))

            Text("Experimental prototype")
        }
    }
}
