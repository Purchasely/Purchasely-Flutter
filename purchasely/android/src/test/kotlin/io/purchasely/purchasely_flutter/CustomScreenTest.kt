package io.purchasely.purchasely_flutter

import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.slot
import io.mockk.unmockkAll
import io.mockk.verify
import io.purchasely.ext.PLYConnection
import io.purchasely.ext.PLYCustomScreen
import io.purchasely.ext.PLYCustomScreenProvider
import io.purchasely.ext.Purchasely
import io.purchasely.ext.presentation.PLYPresentationBase
import io.purchasely.ext.presentation.PLYPresentationType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CustomScreenTest {

    @After
    fun tearDown() = unmockkAll()

    @Test
    fun `a Custom Screen engine calls the SDK through the app's plugin`() {
        mockkStatic(Purchasely::class)
        every { Purchasely.isAnonymous() } returns true
        val result = mockk<MethodChannel.Result>(relaxed = true)
        val binding = mockk<io.flutter.embedding.engine.plugins.FlutterPlugin.FlutterPluginBinding>(relaxed = true)
        val plugin = PurchaselyFlutterPlugin()

        // No app plugin attached: the call is not implemented.
        PurchaselyFlutterPlugin.forwardCustomScreenSdkCall(MethodCall("isAnonymous", null), result)
        verify { result.notImplemented() }

        plugin.onAttachedToEngine(binding)
        PurchaselyFlutterPlugin.forwardCustomScreenSdkCall(MethodCall("isAnonymous", null), result)
        verify { result.success(true) }

        plugin.onDetachedFromEngine(binding)
        PurchaselyFlutterPlugin.forwardCustomScreenSdkCall(MethodCall("isAnonymous", null), result)
        verify(exactly = 2) { result.notImplemented() }
    }

    @Test
    fun `the plugin of a Custom Screen engine forwards and keeps the app's plugin`() {
        mockkStatic(Purchasely::class)
        every { Purchasely.isAnonymous() } returns true
        val result = mockk<MethodChannel.Result>(relaxed = true)
        val appBinding = mockk<io.flutter.embedding.engine.plugins.FlutterPlugin.FlutterPluginBinding>(relaxed = true)
        val screenBinding = mockk<io.flutter.embedding.engine.plugins.FlutterPlugin.FlutterPluginBinding>(relaxed = true)
        val appPlugin = PurchaselyFlutterPlugin()
        val screenPlugin = PurchaselyFlutterPlugin()
        appPlugin.onAttachedToEngine(appBinding)

        // The Custom Screen engine registers its plugins, then goes away.
        PurchaselyFlutterPlugin.createCustomScreenEngine { screenPlugin.onAttachedToEngine(screenBinding) }
        verify(exactly = 0) { screenBinding.applicationContext }
        screenPlugin.onDetachedFromEngine(screenBinding)

        // The app's plugin still answers the forwarded calls.
        PurchaselyFlutterPlugin.forwardCustomScreenSdkCall(MethodCall("isAnonymous", null), result)
        verify { result.success(true) }
        appPlugin.onDetachedFromEngine(appBinding)
    }

    @Test
    fun `the provider hands a Fragment and the channel drives its presentation`() {
        mockkStatic(Purchasely::class)
        val provider = slot<PLYCustomScreenProvider>()
        every { Purchasely.setCustomScreenProvider(capture(provider)) } just runs
        val connection = PLYConnection(id = "continue")
        val presentation = mockk<PLYPresentationBase.Loaded>(relaxed = true)
        every { presentation.screenId } returns "byos"
        every { presentation.type } returns PLYPresentationType.CLIENT
        every { presentation.connections } returns listOf(connection)
        val result = mockk<MethodChannel.Result>(relaxed = true)

        PurchaselyFlutterPlugin().onMethodCall(
            MethodCall("setCustomScreenProvider", mapOf("entrypoint" to "purchaselyCustomScreen")), result
        )
        val screen = provider.captured.onCustomScreenRequested(presentation) as PLYCustomScreen.Fragment
        val customScreenId = screen.fragment.requireArguments().getString("customScreenId")!!
        fun call(method: String, vararg args: Pair<String, Any?>) = PurchaselyFlutterPlugin.handleCustomScreenCall(
            MethodCall(method, mapOf("customScreenId" to customScreenId, *args)), result
        )

        val answers = mutableListOf<Any?>()
        every { result.success(captureNullable(answers)) } just runs
        call("getPresentation")
        call("executeConnection", "connectionId" to "continue")
        call("executeConnection", "connectionId" to "unknown")
        call("back")
        PurchaselyFlutterPlugin.releaseCustomScreen(customScreenId)
        call("close")

        verify { presentation.execute(connection) }
        verify(exactly = 1) { presentation.execute(any()) }
        verify { presentation.back() }
        verify(exactly = 0) { presentation.close() }
        val map = answers.first() as Map<*, *>
        assertEquals("byos", map["screenId"])
        assertEquals(customScreenId, map["customScreenId"])
        assertEquals(listOf(mapOf("id" to "continue")), map["connections"])
    }
}
