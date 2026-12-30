package dev.doorman

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PersistableBundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.sameerasw.island.sdk.IslandSchema
import dev.doorman.island.IslandLink
import dev.doorman.island.islandLink
import dev.doorman.hotspot.openShizuku
import dev.doorman.ui.Around
import dev.doorman.ui.DoormanTheme
import dev.doorman.ui.Drafts
import dev.doorman.ui.Frame
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    private var around by mutableStateOf(Around())
    private val mayNotify = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        look()
        // Android threw away what was shown before.
        if (ok && WatchService.isRunning) app.notices.show(Notices.WATCH_ID, app.notices.watch(app.keeper.state.value))
    }
    private val drafts by viewModels<Drafts>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by app.keeper.state.collectAsStateWithLifecycle()
            DoormanTheme(phoneColours = state.prefs.phoneColours) {
                val now by produceState(now(this), state) {
                    repeatOnLifecycle(Lifecycle.State.STARTED) { while (true) { value = now(this@MainActivity); delay(5_000) } }
                }
                // Asked when it first makes sense: with everyone let in, there's hardly anything to tell. With the Island it isn't asked at all, as questions are there too.
                LaunchedEffect(state.on) { if (state.on && !around.mayNotify && around.island != IslandLink.Connected && savedInstanceState == null) mayNotify.launch(Manifest.permission.POST_NOTIFICATIONS) }
                Frame(state, now, app.makers, { it(app.keeper) }, around, drafts)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        look()
        // Any of these may have been changed in the meantime.
        app.link.look()
        app.keeper.refresh()
    }

    override fun onStart() { super.onStart(); app.visible = true; app.notices.tell(null); app.notices.shizukuIsBack(); app.keeper.wake() }

    override fun onStop() {
        app.visible = false
        // Still true, and from now on the screen doesn't say it.
        app.notices.tell(app.keeper.state.value.problem.takeIf { it == Problem.NeedsRestart || it == Problem.CantControl || it == Problem.NotOnWatch }, quiet = true)
        super.onStop()
    }

    @SuppressLint("BatteryLife") // Not from the Play Store, and keeping limits on time is what it's for.
    private fun look() {
        around = Around(
            askShizuku = { if (!app.link.ask()) openShizuku(this) },
            openShizuku = { if (!openShizuku(this)) web("https://shizuku.rikka.app/") },
            getShizuku = { web("https://shizuku.rikka.app/") },
            shareReport = {
                startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "Doorman report").putExtra(Intent.EXTRA_TEXT, report(this)), "Share report"))
            },
            copy = { label, text ->
                val clip = ClipData.newPlainText(label, text)
                clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
                getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
            },
            stayAwake = { runCatching { startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null))) } },
            notifications = { startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)) },
            awake = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName),
            mayNotify = getSystemService(NotificationManager::class.java).areNotificationsEnabled(),
            watchHidden = getSystemService(NotificationManager::class.java).getNotificationChannel(Notices.WATCH)?.importance == NotificationManager.IMPORTANCE_NONE,
            watchNotice = { startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName).putExtra(Settings.EXTRA_CHANNEL_ID, Notices.WATCH)) },
            island = islandLink(this),
            openIsland = {
                val essentials = IslandSchema.ALLOWED_HOSTS.firstNotNullOfOrNull { packageManager.getLaunchIntentForPackage(it) }
                if (essentials != null) runCatching { startActivity(essentials) } else web("https://github.com/sameerasw/essentials")
            },
        )
    }

    private fun web(address: String) { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(address))) } }
}
