
package com.soswitch.app

import android.Manifest
import android.content.Intent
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

    private fun launchProtectionService() {
        startForegroundService(
            Intent(this, ProtectionService::class.java)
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

            Button(onClick = onStart) {
                Text("Start Test Service")
            }

            OutlinedButton(onClick = onStop) {
                Text("Stop Test Service")
            }

            Spacer(modifier = Modifier.height(24.dp))

            Text("Experimental prototype")
        }
    }
}
