package dev.doorman.island

import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.createBitmap
import com.sameerasw.island.sdk.HostInfo
import com.sameerasw.island.sdk.IslandHostHandle
import com.sameerasw.island.sdk.IslandSurfaceKey
import com.sameerasw.island.sdk.compose.ComposeIslandProviderService
import com.sameerasw.island.sdk.compose.islandSnapshot
import dev.doorman.R
import dev.doorman.app
import dev.doorman.now
import dev.doorman.ui.DoormanTheme
import dev.doorman.ui.waiting
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/**
 * Doorman's card in the Essentials Island. Essentials connects to this while its Island runs, once the person has
 * allowed it there; the SDK refuses everyone else.
 */
class IslandService : ComposeIslandProviderService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var publishing: Job? = null
    private val pageKey = IslandSurfaceKey.brief(CARD)

    /** Again for each host that connects, on a thread of its own. */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onAttached(host: IslandHostHandle, info: HostInfo) {
        scope.launch {
            publishing?.cancel()
            publishing = launch {
                val icon = mapOf(ICON to icon())
                app.keeper.state.transformLatest { s ->
                    // A question goes away by itself after a while, without anything having happened.
                    do { emit(islandPayload(s, now(this@IslandService))); val asking = s.waiting(now(this@IslandService)).isNotEmpty(); if (asking) delay(30_000) } while (asking)
                }.distinctUntilChanged().collect { host.publish(it, icon) }
            }
        }
    }

    override fun onHostDetached() {
        super.onHostDetached()
        scope.launch { publishing?.cancel() }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun hasExpandedContent(itemKey: String) = itemKey == pageKey && app.keeper.state.value.hasPage

    /** The Island opens the app if a touch gets no answer within about a third of a second. This also keeps the page open. */
    override fun onSurfaceTouch(itemKey: String, event: MotionEvent) {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) host?.keepAlive(itemKey)
        super.onSurfaceTouch(itemKey, event)
    }

    /** Essentials keeps the page's last picture and begins with it the next time, perhaps on a locked phone: so none with names. */
    override fun onReleaseSurface(itemKey: String) {
        super.onReleaseSurface(itemKey)
        scope.launch { host?.snapshot(itemKey, createBitmap(1, 1)) }
    }

    private fun locked() = getSystemService(KeyguardManager::class.java).isDeviceLocked

    @Composable
    override fun ExpandedContent(itemKey: String) {
        val state by app.keeper.state.collectAsState()
        val time by produceState(now(this), state) { while (true) { value = now(this@IslandService); delay(5_000) } }
        val locked by produceState(locked()) { while (true) { value = locked(); delay(1_000) } }
        val info = hostInfoState.value
        val density = LocalDensity.current
        val side = with(density) { (info?.expandedPaddingPx ?: 0).toDp() }.takeIf { it > 0.dp }?.coerceIn(8.dp, 32.dp) ?: 16.dp
        DoormanTheme(info?.darkTheme ?: true, state.prefs.phoneColours) {
            Column(
                Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true)
                    .onSizeChanged { host?.resize(itemKey, it.height) }.islandSnapshot { host?.snapshot(itemKey, it) }
                    .padding(horizontal = side).padding(bottom = 12.dp),
            ) {
                Spacer(Modifier.height(with(density) { (info?.cameraClearancePx ?: 0).toDp() }.coerceAtLeast(12.dp))) // the camera
                IslandPage(state, time, app.makers, locked) { if (!locked()) it(app.keeper) }
            }
        }
    }

    private fun icon(): Bitmap = createBitmap(96, 96).also { bitmap ->
        ContextCompat.getDrawable(this, R.drawable.ic_door)!!.mutate().run { setTint(android.graphics.Color.WHITE); setBounds(0, 0, 96, 96); draw(Canvas(bitmap)) }
    }
}
