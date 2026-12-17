package dev.mifitrea.ui.importflow

import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.mifitrea.R
import dev.mifitrea.data.healthconnect.HcPlatformPermissions
import dev.mifitrea.data.healthconnect.HealthConnectPlatform
import dev.mifitrea.data.healthconnect.MI_FITNESS_PACKAGE
import dev.mifitrea.data.local.RoomWorkoutStore
import dev.mifitrea.ui.band.BandPanel

internal val workoutPermissions = with(HcPlatformPermissions) {
    setOf(READ_EXERCISE, READ_HEART_RATE, READ_STEPS, READ_DISTANCE, READ_SPEED, READ_ACTIVE_CALORIES_BURNED)
}

@Composable
fun ImportRoute(store: RoomWorkoutStore, onExit: () -> Unit) {
    val context = LocalContext.current
    val app = context.applicationContext
    val model = viewModel<ImportFlowViewModel>(
        factory = viewModelFactory {
            initializer { ImportFlowViewModel(HealthConnectPlatform.gatewayOrNull(app), store) }
        },
    )
    // The gateway rechecks the actual grants, including after a partial grant or denial.
    val access = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        model.read()
    }
    fun open(intent: Intent?) {
        if (intent != null) {
            try {
                context.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                // The target may be unavailable in the current profile.
            } catch (_: SecurityException) {
                // The current profile can also restrict launching settings.
            }
        }
        Toast.makeText(context, R.string.sync_open_failed, Toast.LENGTH_LONG).show()
    }
    val launchMiFitness = remember(context) { context.packageManager.getLaunchIntentForPackage(MI_FITNESS_PACKAGE) }
    ImportFlowScreen(
        model, onExit,
        onRead = {
            if (context.checkSelfPermission(HcPlatformPermissions.READ_EXERCISE) == PackageManager.PERMISSION_GRANTED) {
                model.read()
            } else {
                access.launch(workoutPermissions.toTypedArray())
            }
        },
        onOpenMiFitness = launchMiFitness?.let { intent -> { open(intent) } },
        onSettings = { open(Intent("android.health.connect.action.HEALTH_HOME_SETTINGS")) },
        bandPanel = { BandPanel() },
    )
}
