package com.example

import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.example.ui.LaunchSplashOverlay
import com.example.ui.SalaryApp
import com.example.ui.theme.MyApplicationTheme
import com.example.viewmodel.SalaryViewModel

class MainActivity : FragmentActivity() {
    private val viewModel: SalaryViewModel by viewModels()

    companion object {
        private const val LAUNCH_PREFS_NAME = "smart_worker_launch_prefs"
        const val KEY_HAS_SEEN_INTRO = "hasSeenIntro"
        // Cold-start guard: ensures splash animation plays ONCE per cold process launch only,
        // never replaying on resume, activity recreation, or screen navigation.
        @Volatile
        private var hasPlayedColdStartSplash: Boolean = false
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(0xFF0E1B17.toInt()),
            navigationBarStyle = SystemBarStyle.dark(0xFF0E1B17.toInt())
        )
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
            val launchPrefs = remember { getSharedPreferences(LAUNCH_PREFS_NAME, Context.MODE_PRIVATE) }
            val playFullIntroThisLaunch = rememberSaveable { !launchPrefs.getBoolean(KEY_HAS_SEEN_INTRO, false) }
            var showSplash by rememberSaveable { mutableStateOf(!hasPlayedColdStartSplash) }
            var mountMainContent by rememberSaveable { mutableStateOf(hasPlayedColdStartSplash) }

            LaunchedEffect(showSplash, isDark) {
                if (!showSplash) {
                    val targetBg = if (isDark) 0xFF0A0F17.toInt() else 0xFFF4F7F5.toInt()
                    window.setBackgroundDrawable(ColorDrawable(targetBg))
                    val barStyle = if (isDark) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                    }
                    enableEdgeToEdge(statusBarStyle = barStyle, navigationBarStyle = barStyle)
                }
            }

            MyApplicationTheme(darkTheme = isDark) {
                Box(modifier = Modifier.fillMaxSize()) {
                    if (mountMainContent) {
                        SalaryApp(
                            viewModel = viewModel,
                            isSplashVisible = showSplash
                        )
                    }
                    if (showSplash) {
                        LaunchSplashOverlay(
                            isDark = isDark,
                            playFullIntro = playFullIntroThisLaunch,
                            onReadyForContent = { mountMainContent = true },
                            onFinished = {
                                if (playFullIntroThisLaunch) {
                                    launchPrefs.edit().putBoolean(KEY_HAS_SEEN_INTRO, true).apply()
                                }
                                hasPlayedColdStartSplash = true
                                mountMainContent = true
                                showSplash = false
                            }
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
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                val name = viewModel.settings.value?.employeeName ?: ""
                val nameToCall = if (name.isBlank()) "العامل" else (name.trim().split(" ").firstOrNull()?.takeIf { it.isNotBlank() } ?: "العامل")
                viewModel.speakOutText("أهلاً بك يا $nameToCall. يرجى تسجيل بيانات يومك من شغل أو غياب أو صرفة الآن لتفادي النسيان.")
            }, 1500)
        }
    }
}
