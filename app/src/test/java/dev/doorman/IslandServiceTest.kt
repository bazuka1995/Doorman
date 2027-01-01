package dev.doorman

import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.Signature
import android.content.pm.SigningInfo
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Looper
import android.view.MotionEvent
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.sameerasw.island.sdk.*
import dev.doorman.hotspot.Power
import dev.doorman.island.*
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowBinder
import org.robolectric.shadows.ShadowSigningInfo

/** The connection itself, with a pretend Essentials on the other end and the whole app on this one. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class IslandServiceTest {
    private val context = ApplicationProvider.getApplicationContext<App>()
    private val published = mutableListOf<DecodedPayload>()
    private val requests = mutableListOf<Pair<String, String>>()
    private val pictures = mutableListOf<Pair<String, Int>>()
    private val essentials = object : IIslandHost.Stub() {
        override fun publish(schema: Int, json: String, assets: Bundle) { published += IslandCodec.decode(schema, json, assets)!! }
        override fun request(itemKey: String, type: String, args: Bundle) { requests += itemKey to type }
        override fun snapshot(itemKey: String, bitmap: Bitmap) { pictures += itemKey to bitmap.width }
    }

    private fun install(name: String, uid: Int) {
        val signing = Shadow.newInstanceOf(SigningInfo::class.java)
        Shadow.extract<ShadowSigningInfo>(signing).setSignatures(arrayOf(Signature("abcd")))
        shadowOf(context.packageManager).installPackage(PackageInfo().apply { packageName = name; signingInfo = signing })
        shadowOf(context.packageManager).setPackagesForUid(uid, name)
    }

    private fun connect() = IIslandProvider.Stub.asInterface(Robolectric.buildService(IslandService::class.java).create().get().onBind(Intent()))
    private fun attach(p: IIslandProvider) { p.attach(essentials, HostInfo("com.sameerasw.essentials").toBundle()); shadowOf(Looper.getMainLooper()).idle() }

    @Before fun callers() { install("com.sameerasw.essentials", 20001); install("com.example.other", 20002) }

    @Test fun `Essentials gets the card once it's allowed`() {
        val provider = connect()
        ShadowBinder.setCallingUid(20001)
        assertEquals(IslandLink.NotAllowed, islandLink(context))
        attach(provider); assertTrue(published.isEmpty())
        assertTrue(provider.grantHost()); assertEquals(IslandLink.Connected, islandLink(context))
        attach(provider)
        val card = published.last().payload.briefCards.single()
        assertEquals("Hotspot", card.title); assertNotNull(published.last().assets[card.iconId])
        assertTrue("no pill while the hotspot is off", published.last().payload.items.isEmpty())
        // Every touch is answered, or the Island opens the app instead.
        provider.onSurfaceTouch("brief.doorman", MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, 1f, 1f, 0))
        assertEquals(listOf("brief.doorman" to "keep_alive"), requests)
        // Essentials shows its last picture of the page the next time, perhaps on a locked phone.
        provider.releaseSurface("brief.doorman"); shadowOf(Looper.getMainLooper()).idle()
        assertEquals("brief.doorman" to 1, pictures.last())
    }

    /** Since the end of 2026 the Island is an app of its own, and Essentials only one of the apps in it. */
    @Test fun `the Island app counts once it's installed`() {
        val provider = connect()
        ShadowBinder.setCallingUid(20001); assertTrue(provider.grantHost())
        install("com.sameerasw.island", 20003)
        assertEquals(IslandLink.NotAllowed, islandLink(context)); assertEquals("com.sameerasw.island", islandHost(context))
        ShadowBinder.setCallingUid(20003); assertTrue(provider.grantHost())
        assertEquals(IslandLink.Connected, islandLink(context))
        attach(provider); assertEquals("Hotspot", published.last().payload.briefCards.single().title)
    }

    @Test fun `other apps get nothing`() {
        val provider = connect()
        ShadowBinder.setCallingUid(20002)
        assertFalse(provider.grantHost()); attach(provider); assertTrue(published.isEmpty())
    }

    @Test fun `the tile is called Hotspot, with a door that opens`() {
        val tile = Robolectric.buildService(DoorTile::class.java).create().get()
        fun shown(power: Power): android.service.quicksettings.Tile {
            val state = Keeper::class.java.getDeclaredField("_state").apply { isAccessible = true }.get(context.keeper) as kotlinx.coroutines.flow.MutableStateFlow<DoorState>
            tile.onStopListening(); state.value = DoorState(Link.Ready, power = power); tile.onStartListening(); shadowOf(Looper.getMainLooper()).idle()
            return tile.qsTile
        }
        for ((power, door) in listOf(Power.Off to R.drawable.ic_door_shut, Power.TurningOn to R.drawable.ic_door, Power.On to R.drawable.ic_door, Power.TurningOff to R.drawable.ic_door_shut)) {
            val t = shown(power); assertEquals("Hotspot", t.label); assertEquals("$power", door, t.icon.resId)
        }
    }
}
