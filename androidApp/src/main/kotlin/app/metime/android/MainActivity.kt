package app.metime.android

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import app.metime.android.lookup.LookupScheduler
import app.metime.android.shell.MeTimeRoot
import app.metime.android.theme.MeTimeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(savedInstanceState)
        val app = application as MeTimeApplication
        // Lookups that came due while MeTime wasn't open (feature 003, research.md R7).
        LookupScheduler.now(this)
        // Keep the splash screen up until startup finishes, and a little longer (SplashHold), or a
        // repair starts showing progress.
        splash.setKeepOnScreenCondition { app.splashHold.keeps(app.session.value.splashStage) }
        enableEdgeToEdge()
        setContent {
            MeTimeTheme {
                MeTimeRoot(app)
            }
        }
    }
}
