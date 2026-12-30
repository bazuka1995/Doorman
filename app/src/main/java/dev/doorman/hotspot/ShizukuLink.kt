package dev.doorman.hotspot

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import dev.doorman.Link
import dev.doorman.Log
import dev.doorman.brief
import org.lsposed.hiddenapibypass.HiddenApiBypass
import rikka.shizuku.Shizuku
import rikka.shizuku.ShizukuBinderWrapper
import rikka.shizuku.SystemServiceHelper

const val SHIZUKU = "moe.shizuku.privileged.api"

/** Whether Shizuku is there, running and allows Doorman in. */
interface LinkSource {
    fun start(onLink: (Link) -> Unit)
    fun look()

    /** Has Shizuku show its question. False if it won't any more, as the person said never. */
    fun ask(): Boolean
    fun describe(): String
}

class ShizukuLink(private val context: Context) : LinkSource {
    private var onLink: (Link) -> Unit = {}
    /** Shizuku gets in touch by itself, a moment after the app started. Before that, not having heard of it means nothing. */
    @Volatile private var waited = false

    override fun start(onLink: (Link) -> Unit) {
        this.onLink = onLink
        Shizuku.addBinderReceivedListenerSticky { waited = true; look() }
        Shizuku.addBinderDeadListener { waited = true; look() }
        Shizuku.addRequestPermissionResultListener { _, _ -> look() }
        look()
        Handler(Looper.getMainLooper()).postDelayed({ if (!waited) { waited = true; look() } }, 2_000)
    }

    override fun look() = onLink(now())

    private fun now(): Link = runCatching {
        when {
            !Shizuku.pingBinder() -> if (!installed()) Link.NotInstalled else if (waited) Link.NotRunning else Link.Checking
            Shizuku.isPreV11() -> Link.NotRunning
            Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> Link.NotAllowed
            else -> Link.Ready
        }
    }.getOrElse { Log.add("Shizuku: ${it.brief()}"); Link.NotRunning }

    private fun installed() = runCatching { context.packageManager.getPackageInfo(SHIZUKU, 0) }.isSuccess

    override fun ask(): Boolean = runCatching {
        if (Shizuku.shouldShowRequestPermissionRationale()) return false
        Shizuku.requestPermission(1)
        true
    }.getOrDefault(false)

    override fun describe() = runCatching {
        if (Shizuku.pingBinder()) "version ${Shizuku.getVersion()}, runs as ${Shizuku.getUid()}" else "not running"
    }.getOrElse { it.toString() } + runCatching { ", app " + context.packageManager.getPackageInfo(SHIZUKU, 0).versionName }.getOrDefault("")
}

/** Lets Doorman use the parts of Android's network code that are hidden from apps. If it fails, the first call that needs one says so on screen. */
fun openHidden() {
    runCatching { HiddenApiBypass.addHiddenApiExemptions("Landroid/net/") }
        .onSuccess { if (!it) Log.add("hidden parts: not opened") }.onFailure { Log.add("hidden parts: ${it.brief()}") }
}

/** One of Android's own services, called as Shizuku. */
fun throughShizuku(name: String): IBinder = ShizukuBinderWrapper(SystemServiceHelper.getSystemService(name))

fun openShizuku(context: Context): Boolean {
    val open = context.packageManager.getLaunchIntentForPackage(SHIZUKU) ?: return false
    context.startActivity(open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    return true
}
