package io.todu.sremote

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.graphics.Color
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import kotlinx.coroutines.flow.map

class MainActivity : ComponentActivity() {
    private val session by viewModels<RdpSession>()
    private var shortcut by mutableStateOf<String?>(null)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shortcut = ComputerShortcuts.target(intent)
    }

    private val permission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) shortcut = ComputerShortcuts.target(intent)
        // 隐藏最近任务中的远程桌面缩略图，保留用户主动截图的能力。
        if (android.os.Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false)
        enableEdgeToEdge()
        val posture =
            WindowInfoTracker.getOrCreate(this).windowLayoutInfo(this).map { info ->
                info.displayFeatures
                    .filterIsInstance<FoldingFeature>()
                    .firstOrNull {
                        it.orientation == FoldingFeature.Orientation.HORIZONTAL &&
                            (it.isSeparating || it.state == FoldingFeature.State.HALF_OPENED)
                    }
                    ?.bounds
            }
        setContent {
            val fold by posture.collectAsState(null)
            MaterialTheme(
                colorScheme =
                    lightColorScheme(
                        primary = blue,
                        onPrimary = Color.White,
                        surface = paper,
                        onSurface = ink,
                        background = paper,
                    )
            ) {
                SRemote(session, fold, shortcut, { shortcut = null }) {
                    if (
                        checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
                            PackageManager.PERMISSION_GRANTED
                    )
                        permission.launch(Manifest.permission.RECORD_AUDIO)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        session.setVisible(true)
    }

    override fun onStop() {
        if (!isChangingConfigurations) session.lan.stop()
        session.setVisible(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        session.foreground(true)
    }

    override fun onPause() {
        session.foreground(false)
        super.onPause()
    }
}
