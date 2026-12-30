package com.example

import android.content.Intent
import android.os.Bundle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.ui.LaunchSplashOverlay
import com.example.ui.SalaryApp
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.SalaryViewModel

class MainActivity : FragmentActivity() {
    private val viewModel: SalaryViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val appPrefs by viewModel.appPreferences.collectAsState()
            val themeMode = appPrefs.themeMode
            val systemInDark = isSystemInDarkTheme()
            val isDark = when (themeMode) {
                "LIGHT" -> false
                "DARK" -> true
                "SYSTEM" -> systemInDark
                else -> systemInDark
            }
            var showSplash by rememberSaveable { mutableStateOf(true) }
            MyApplicationTheme(darkTheme = isDark) {
                Box(modifier = Modifier.fillMaxSize()) {
                    SalaryApp(viewModel)
                    if (showSplash) {
                        LaunchSplashOverlay(
                            isDark = isDark,
                            onFinished = { showSplash = false }
                        )
                    }
                }
            }
        }
        
        handleReminderIntent(intent)
        handleOAuthIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleReminderIntent(intent)
        handleOAuthIntent(intent)
    }

    private fun handleOAuthIntent(intent: Intent?) {
        val data = intent?.data ?: return
        val path = data.path.orEmpty()
        val isOAuthCallback = data.scheme.equals("smartworker", ignoreCase = true) &&
            data.host.equals("auth", ignoreCase = true) &&
            (path.isBlank() || path.startsWith("/callback"))
        if (isOAuthCallback) {
            intent.data = null
            viewModel.completeGoogleSignIn(data)
        }
    }

    private fun handleReminderIntent(intent: Intent?) {
        if (intent != null && intent.getBooleanExtra("FROM_REMINDER", false)) {
            // Wait slightly for TTS to initialize fully
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                val name = viewModel.settings.value?.employeeName ?: ""
                val nameToCall = if (name.isBlank()) "العامل" else (name.trim().split(" ").firstOrNull()?.takeIf { it.isNotBlank() } ?: "العامل")
                viewModel.speakOutText("أهلاً بك يا $nameToCall. يرجى تسجيل بيانات يومك من شغل أو غياب أو صرفة الآن لتفادي النسيان.")
            }, 1500)
        }
    }
}
