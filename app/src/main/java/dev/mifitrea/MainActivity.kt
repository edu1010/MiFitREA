package dev.mifitrea

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.mifitrea.data.local.RoomWorkoutStore
import dev.mifitrea.ui.flow.WorkoutsRoute
import dev.mifitrea.ui.theme.MiFitReaTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val store = RoomWorkoutStore.open(applicationContext)
        setContent {
            MiFitReaTheme {
                WorkoutsRoute(store)
            }
        }
    }
}
