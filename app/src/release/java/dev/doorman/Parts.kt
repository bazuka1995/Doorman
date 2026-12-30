package dev.doorman

import android.content.Context
import dev.doorman.hotspot.*

/** The real hotspot, through Shizuku. */
fun parts(context: Context): Pair<Hotspot, LinkSource> {
    openHidden()
    return SystemHotspot(context, ::throughShizuku) to ShizukuLink(context)
}
