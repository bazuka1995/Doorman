package dev.doorman

import android.content.Context
import dev.doorman.hotspot.*
import org.lsposed.hiddenapibypass.HiddenApiBypass

/** The real hotspot, through Shizuku. */
fun parts(context: Context): Pair<Hotspot, LinkSource> {
    HiddenApiBypass.addHiddenApiExemptions("Landroid/net/")
    return SystemHotspot(context, ::throughShizuku) to ShizukuLink(context)
}
