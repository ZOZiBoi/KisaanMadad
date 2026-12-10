package com.kisaanmadad.app

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.kisaanmadad.app.data.AlertWorker
import com.kisaanmadad.app.data.AppState
import com.kisaanmadad.app.data.remote.KisaanApi
import com.kisaanmadad.app.data.remote.Session
import com.kisaanmadad.app.navigation.KisaanApp
import com.kisaanmadad.app.ui.theme.KisaanMadadTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Session.init(applicationContext)
        KisaanApi.init(applicationContext)
        AppState.lastSyncMillis = Session.lastSyncMillis
        AppState.pushEnabled = Session.notificationsEnabled
        AppState.refreshInterval = AlertWorker.label(Session.alertIntervalHours)
        AlertWorker.schedule(applicationContext)
        // Android 13+ asks before an app may post notifications (price alerts).
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        setContent {
            KisaanMadadTheme {
                KisaanApp()
            }
        }
    }
}
