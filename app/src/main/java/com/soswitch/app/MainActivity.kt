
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

    // a relaunch has to replace the stored intent, otherwise reopening the app after arming
    // 007 would keep the control settings and a run believed to be 008 would silently be
    // the control arm. the extras are also single use and every session logs its own arm,
    // so the arm can always be checked from the data
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    // there is deliberately no screen for experiment settings because DESIGN.md governs
    // anything the protected person sees. instead they arrive with the launching intent,
    // which lets 007 and 008 run from one apk
    //
    //   adb shell am start -n com.soswitch.app/.MainActivity \
    //       --es session_label exp007-lock_off --ez wake_lock_enabled false
    //
    // x1 adds --ez x1_record true and optionally --es x1_conditions "phone on table"
    //
    // without extras the session is unlabelled and requests the wake lock, which matches
    // every experiment from 004 onward
    private fun launchProtectionService() {
        val config = ExperimentConfig.of(
            rawLabel = intent?.getStringExtra(ProtectionService.EXTRA_SESSION_LABEL),
            rawWakeLockEnabled =
                if (intent?.hasExtra(ProtectionService.EXTRA_WAKE_LOCK_ENABLED) == true) {
                    intent.getBooleanExtra(ProtectionService.EXTRA_WAKE_LOCK_ENABLED, true)
                } else {
                    null
                },
            rawX1Record =
                if (intent?.hasExtra(ProtectionService.EXTRA_X1_RECORD) == true) {
                    intent.getBooleanExtra(ProtectionService.EXTRA_X1_RECORD, false)
                } else {
                    null
                },
            rawX1Conditions = intent?.getStringExtra(ProtectionService.EXTRA_X1_CONDITIONS)
        )

        startForegroundService(
            Intent(this, ProtectionService::class.java).apply {
                putExtra(ProtectionService.EXTRA_SESSION_LABEL, config.label)
                putExtra(
                    ProtectionService.EXTRA_WAKE_LOCK_ENABLED,
                    config.wakeLockEnabled
                )
                putExtra(ProtectionService.EXTRA_X1_RECORD, config.x1Record)
                putExtra(ProtectionService.EXTRA_X1_CONDITIONS, config.x1Conditions)
            }
        )

        // the settings belong to the session just started, so a later start that was not
        // armed again falls back to the defaults and shows up as unlabelled instead of
        // quietly repeating the previous arm
        intent?.removeExtra(ProtectionService.EXTRA_SESSION_LABEL)
        intent?.removeExtra(ProtectionService.EXTRA_WAKE_LOCK_ENABLED)
        intent?.removeExtra(ProtectionService.EXTRA_X1_RECORD)
        intent?.removeExtra(ProtectionService.EXTRA_X1_CONDITIONS)

        Log.d(
            "SOSwitch",
            "Launching session label=${config.label} " +
                    "wakeLockEnabled=${config.wakeLockEnabled} x1Record=${config.x1Record}"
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

                Text("Status: ${snapshot.status.notificationText}")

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
