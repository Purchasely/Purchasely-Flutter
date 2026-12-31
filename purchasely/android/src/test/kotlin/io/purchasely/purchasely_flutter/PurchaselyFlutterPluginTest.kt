package io.purchasely.purchasely_flutter

import android.app.Activity
import android.content.Context
import android.net.Uri
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.StandardMethodCodec
import io.purchasely.ext.presentation.PLYPresentationBase
import io.purchasely.ext.presentation.PLYPresentationOutcome
import io.purchasely.ext.presentation.PLYPresentationType
import io.purchasely.ext.presentation.display
import io.mockk.Called
import io.mockk.MockKAnnotations
import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.mockk
import io.mockk.just
import io.mockk.coEvery
import io.mockk.mockkObject
import io.mockk.mockkStatic
import io.mockk.runs
import io.mockk.unmockkAll
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import io.purchasely.ext.PLYUserSubscriptionStatus
import io.purchasely.ext.PLYUserSubscriptionStatusReason
import io.purchasely.ext.Purchasely
import io.purchasely.ext.DistributionType
import io.purchasely.ext.PLYSubscriptionStatus
import io.purchasely.ext.StoreType
import io.purchasely.models.PLYPlan
import io.purchasely.models.PLYProduct
import io.purchasely.models.PLYSubscription
import io.purchasely.models.PLYSubscriptionData
import io.purchasely.models.PLYWebRedemptionContext
import io.purchasely.models.PLYWebRedemptionResult
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@OptIn(ExperimentalCoroutinesApi::class)
class PurchaselyFlutterPluginTest {

    private lateinit var plugin: PurchaselyFlutterPlugin

    @MockK(relaxed = true)
    private lateinit var mockFlutterPluginBinding: FlutterPlugin.FlutterPluginBinding

    @MockK(relaxed = true)
    private lateinit var mockBinaryMessenger: BinaryMessenger

    @MockK(relaxed = true)
    private lateinit var mockContext: Context

    @MockK(relaxed = true)
    private lateinit var mockResult: MethodChannel.Result

    @MockK(relaxed = true)
    private lateinit var mockActivity: Activity

    @MockK(relaxed = true)
    private lateinit var mockActivityBinding: ActivityPluginBinding

    @Before
    fun setUp() {
        // The plugin is a CoroutineScope and the native start() path touches
        // Dispatchers.Main; provide a test main dispatcher so JVM unit tests can
        // drive onMethodCall("start", ...) without the missing-main crash.
        Dispatchers.setMain(UnconfinedTestDispatcher())
        MockKAnnotations.init(this, relaxed = true)
        plugin = PurchaselyFlutterPlugin()

        every { mockFlutterPluginBinding.binaryMessenger } returns mockBinaryMessenger
        every { mockFlutterPluginBinding.applicationContext } returns mockContext
        every { mockFlutterPluginBinding.platformViewRegistry } returns mockk(relaxed = true)
        every { mockActivityBinding.activity } returns mockActivity

        // `Purchasely.Builder.build()` reaches NetworkService, which builds an OkHttp cache
        // from `context.cacheDir`. A relaxed mock returns null there and the SDK throws an
        // NPE inside `File(parent, child)`. Only the FIRST build() in the JVM hits it —
        // `setEnvironment` resets the network once — so without this stub the start tests
        // pass or fail depending on JUnit's method order. Give it a real temp dir.
        val cacheDir = Files.createTempDirectory("ply-flutter-test").toFile()
        every { mockContext.cacheDir } returns cacheDir
        every { mockContext.filesDir } returns cacheDir
        every { mockContext.applicationContext } returns mockContext
    }

    @After
    fun tearDown() {
        PurchaselyFlutterPlugin.preparedRequests.clear()
        PurchaselyFlutterPlugin.loadedPresentations.clear()
        PurchaselyFlutterPlugin.displayCallbacks.clear()
        PurchaselyFlutterPlugin.pendingInterceptors.clear()
        Dispatchers.resetMain()
        unmockkAll()
    }

    @Test
    fun `onAttachedToEngine sets up channels`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        verify { mockFlutterPluginBinding.binaryMessenger }
        verify { mockFlutterPluginBinding.applicationContext }
    }

    @Test
    fun `onDetachedFromEngine cleans up without throwing`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onDetachedFromEngine(mockFlutterPluginBinding)
    }

    @Test
    fun `onAttachedToActivity stores activity binding`() {
        plugin.onAttachedToActivity(mockActivityBinding)

        verify { mockActivityBinding.activity }
    }

    @Test
    fun `emit forwards the name and the properties to the SDK`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)
        mockkStatic(Purchasely::class)
        every { Purchasely.emit(any(), any()) } just runs

        plugin.onMethodCall(
            MethodCall("emit", mapOf("name" to "x", "properties" to mapOf("a" to 1))),
            mockResult
        )

        verify { Purchasely.emit("x", mapOf("a" to 1)) }
        verify { mockResult.success(true) }
    }

    @Test
    fun `signPromotionalOfferWithToken answers an empty map on Android`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(
            MethodCall("signPromotionalOfferWithToken", mapOf("storeProductId" to "p", "storeOfferId" to "o")),
            mockResult
        )

        verify { mockResult.success(emptyMap<String, Any?>()) }
    }

    @Test
    fun `unknown method is not implemented`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(MethodCall("unknownMethod", null), mockResult)

        verify { mockResult.notImplemented() }
    }

    @Test
    fun `start without apiKey returns argument error`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(MethodCall("start", mapOf<String, Any?>()), mockResult)

        verify { mockResult.error("-1", "apiKey must not be null", null) }
    }

    @Test
    fun `preload without requestId returns argument error`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(MethodCall("preload", mapOf<String, Any?>()), mockResult)

        verify { mockResult.error("-1", "requestId is required", null) }
    }

    @Test
    fun `display without requestId returns argument error`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(MethodCall("display", mapOf<String, Any?>()), mockResult)

        verify { mockResult.error("-1", "requestId is required", null) }
    }

    @Test
    fun `getBuiltInAttributes gives values that the Flutter codec can encode`() {
        val json = kotlinx.serialization.json.Json.parseToJsonElement(
            """[{"plan":{"id":"p"},"trial":false,"count":2,"revenue":1.5,"offer":null}]"""
        )
        mockkObject(Purchasely)
        mockkStatic(Purchasely::class)
        every { Purchasely.getBuiltInAttributes() } returns mapOf("ply_expired_subscriptions" to json)
        val sent = io.mockk.slot<Any>()
        every { mockResult.success(capture(sent)) } returns Unit

        plugin.onMethodCall(MethodCall("getBuiltInAttributes", null), mockResult)

        val codec = io.flutter.plugin.common.StandardMessageCodec.INSTANCE
        val message = codec.encodeMessage(sent.captured)!!
        message.rewind()
        val entry = mapOf("plan" to mapOf("id" to "p"), "trial" to false, "count" to 2L, "revenue" to 1.5, "offer" to null)
        assertEquals(mapOf("ply_expired_subscriptions" to listOf(entry)), codec.decodeMessage(message))
    }

    @Test
    fun `double attributes reach the SDK with every digit`() {
        mockkObject(Purchasely)
        mockkStatic(Purchasely::class)
        val basis = io.purchasely.ext.PLYDataProcessingLegalBasis.ESSENTIAL
        every { Purchasely.setUserAttribute(any(), any<Double>(), any()) } returns mockk()
        every { Purchasely.setUserAttribute(any(), any<Array<Double>>(), any()) } returns mockk()
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(
            MethodCall("setUserAttributeWithDouble", mapOf("key" to "amount", "value" to 1234567.891, "processingLegalBasis" to "ESSENTIAL")),
            mockResult,
        )
        plugin.onMethodCall(
            MethodCall("setUserAttributeWithDoubleArray", mapOf("key" to "amounts", "value" to listOf(1234567.891, 3.0), "processingLegalBasis" to "ESSENTIAL")),
            mockResult,
        )

        verify { Purchasely.setUserAttribute("amount", 1234567.891, basis) }
        verify { Purchasely.setUserAttribute("amounts", match<Array<Double>> { it.toList() == listOf(1234567.891, 3.0) }, basis) }
    }

    @Test
    fun `userAttributes gives doubles and floats that the Flutter codec can encode`() {
        mockkObject(Purchasely)
        mockkStatic(Purchasely::class)
        every { Purchasely.userAttributes() } returns mapOf(
            "double" to 1234567.891,
            "doubles" to arrayOf(1234567.891, 3.0),
            // An attribute that an SDK before 6.4.1 saved stays a Float.
            "float" to 1.2f,
            "floats" to arrayOf(1.2f, 3f),
        )
        val sent = io.mockk.slot<Any>()
        every { mockResult.success(capture(sent)) } returns Unit

        plugin.onMethodCall(MethodCall("userAttributes", null), mockResult)

        val codec = io.flutter.plugin.common.StandardMessageCodec.INSTANCE
        val message = codec.encodeMessage(sent.captured)!!
        message.rewind()
        assertEquals(
            mapOf(
                "double" to 1234567.891,
                "doubles" to listOf(1234567.891, 3.0),
                "float" to 1.2,
                "floats" to listOf(1.2, 3.0),
            ),
            codec.decodeMessage(message),
        )
    }

    @Test
    fun `getBuiltInAttribute without key returns argument error instead of hanging`() {
        // Regression guard: a missing "key" must complete the Dart Future with an
        // error, not `return` silently and leave the awaited call hanging forever.
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(
            MethodCall("getBuiltInAttribute", mapOf<String, Any?>()),
            mockResult,
        )

        verify { mockResult.error("MISSING_PARAMETER", "The 'key' parameter is required.", null) }
    }

    @Test
    fun `registerInterceptor rejects unknown action kind`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(
            MethodCall("registerInterceptor", mapOf("kind" to "unknown_action")),
            mockResult,
        )

        verify { mockResult.error("-1", "unknown action kind 'unknown_action'", null) }
    }

    @Test
    fun `start reads the cold-start deeplink arg and routes it to the native builder`() {
        // Proves the wire contract end-to-end on the native side: the bridge
        // reads the `deeplink` key from the start payload, parses it, and hands
        // the Uri to Purchasely.Builder.handleDeeplink(uri) BEFORE start(). The
        // Uri.parse(...) verify fires only if the cold-start branch executed —
        // i.e. the Dart `.handleDeeplink(...)` instruction was received and
        // taken into account, not silently dropped.
        mockkStatic(Uri::class)
        val uri = mockk<Uri>(relaxed = true)
        every { Uri.parse(any()) } returns uri

        plugin.onAttachedToEngine(mockFlutterPluginBinding)
        plugin.onMethodCall(
            MethodCall(
                "start",
                mapOf(
                    "apiKey" to "test-key",
                    "deeplink" to "app://ply/presentations/onboarding",
                ),
            ),
            mockResult,
        )

        verify { Uri.parse("app://ply/presentations/onboarding") }
    }

    @Test
    fun `start without a deeplink never touches Uri parse`() {
        mockkStatic(Uri::class)

        plugin.onAttachedToEngine(mockFlutterPluginBinding)
        plugin.onMethodCall(
            MethodCall("start", mapOf("apiKey" to "test-key")),
            mockResult,
        )

        verify(exactly = 0) { Uri.parse(any()) }
    }

    @Test
    fun `handleDeeplink without deeplink returns argument error`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(MethodCall("handleDeeplink", mapOf<String, Any?>()), mockResult)

        verify { mockResult.error("-1", "Deeplink must not be null", null) }
    }

    @Test
    fun `synchronize routes to the native callback and surfaces its result`() {
        // The 6.0 native SDK resolves synchronize() through onSuccess/onError
        // callbacks. With no store configured (fresh plugin, no Builder), the
        // SDK invokes onError(PLYError.NoStoreConfigured) synchronously, which
        // the bridge must surface as a result error rather than the old
        // fire-and-forget result.success(true). This proves the callback is
        // wired end-to-end without mocking the @JvmStatic SDK entry point.
        plugin.onMethodCall(MethodCall("synchronize", null), mockResult)

        verify { mockResult.error(eq("-1"), any(), any()) }
    }

    // region Web2App redemption + anonymous user id (6.1.0)

    @Test
    fun `parseCanonicalUuid accepts a canonical uuid, case-insensitively`() {
        val lower = "3f2504e0-4f89-11d3-9a0c-0305e82c3301"
        assertEquals(UUID.fromString(lower), parseCanonicalUuid(lower))
        assertEquals(UUID.fromString(lower), parseCanonicalUuid(lower.uppercase()))
    }

    @Test
    fun `parseCanonicalUuid refuses the short form UUID fromString accepts`() {
        // `UUID.fromString` is lenient and parses this; `NSUUID` on iOS refuses it.
        // The round-trip check makes both bridges agree on what "canonical" means.
        assertNull(parseCanonicalUuid("1-2-3-4-5"))
    }

    @Test
    fun `parseCanonicalUuid refuses junk and null`() {
        assertNull(parseCanonicalUuid("not-a-uuid"))
        assertNull(parseCanonicalUuid(""))
        assertNull(parseCanonicalUuid(null))
    }

    @Test
    fun `webRedemptionResultToMap flattens a success with no context`() {
        val map = webRedemptionResultToMap(
            PLYWebRedemptionResult.Success(context = null, replay = true)
        )

        assertEquals(true, map["isSuccess"])
        assertNull(map["context"])
        assertEquals(true, map["replay"])
        assertNull(map["errorCode"])
        assertNull(map["errorMessage"])
    }

    @Test
    fun `webRedemptionResultToMap keeps a present context with a null subscription`() {
        // A success can carry a context that describes no subscription: the receipt
        // validated but the response carried none. Both levels stay separately nullable.
        val map = webRedemptionResultToMap(
            PLYWebRedemptionResult.Success(
                context = PLYWebRedemptionContext(subscription = null),
                replay = false,
            )
        )

        @Suppress("UNCHECKED_CAST")
        val context = map["context"] as Map<String, Any?>?
        assertNotNull(context)
        assertTrue(context!!.containsKey("subscription"))
        assertNull(context["subscription"])
        assertEquals(false, map["replay"])
    }

    @Test
    fun `webRedemptionResultToMap flattens a failure to the same 5 keys`() {
        val map = webRedemptionResultToMap(
            PLYWebRedemptionResult.Failure(
                errorCode = "EXPIRED_REDEMPTION_TOKEN",
                errorMessage = "A new link was sent to j***@example.com.",
            )
        )

        assertEquals(false, map["isSuccess"])
        assertNull(map["context"])
        // A failure still reports `replay = false`, which keeps the Dart shape stable.
        assertEquals(false, map["replay"])
        assertEquals("EXPIRED_REDEMPTION_TOKEN", map["errorCode"])
        assertEquals("A new link was sent to j***@example.com.", map["errorMessage"])
        assertEquals(
            setOf("isSuccess", "context", "replay", "errorCode", "errorMessage"),
            map.keys,
        )
    }

    // endregion

    // region proxy: the three states (6.1.0)

    // `proxy(null)` is a supported CLEAR on the native builder, so the bridge has to keep
    // "never called", "cleared" and "set" apart. Collapsing either pair is silent: an absent
    // key read as null turns every start into an implicit clear, and a null read as absent
    // makes an explicit clear do nothing. That second one is the bug the React Native bridge
    // shipped with.

    @Test
    fun `proxyDecisionFrom leaves the setting untouched when the key is absent`() {
        assertEquals(ProxyDecision.Untouched, proxyDecisionFrom(mapOf("apiKey" to "k")))
    }

    @Test
    fun `proxyDecisionFrom reads a present null as an explicit clear`() {
        assertEquals(
            ProxyDecision.Apply(null),
            proxyDecisionFrom(mapOf("proxy" to null)),
        )
    }

    @Test
    fun `proxyDecisionFrom forwards a url string verbatim`() {
        assertEquals(
            ProxyDecision.Apply("https://svc.purchasely.io"),
            proxyDecisionFrom(mapOf("proxy" to "https://svc.purchasely.io")),
        )
    }

    @Test
    fun `proxyDecisionFrom does not validate the scheme or the host`() {
        // The native SDK refuses a non-https value, a value with no host and a value
        // carrying a query/fragment/credentials, logs it and keeps the production host.
        // The bridge must not pre-judge any of that, or the two platforms disagree.
        assertEquals(
            ProxyDecision.Apply("http://insecure.example"),
            proxyDecisionFrom(mapOf("proxy" to "http://insecure.example")),
        )
        assertEquals(
            ProxyDecision.Apply(""),
            proxyDecisionFrom(mapOf("proxy" to "")),
        )
    }

    @Test
    fun `proxyDecisionFrom refuses a non-string value instead of clearing`() {
        // Invalid must never become Apply(null): a bad value would then silently disable a
        // proxy the app explicitly asked for.
        val decision = proxyDecisionFrom(mapOf("proxy" to 42))
        assertTrue(decision is ProxyDecision.Invalid)
        assertEquals(42, (decision as ProxyDecision.Invalid).raw)
    }

    @Test
    fun `proxyDecisionFrom keeps never-called and cleared distinguishable`() {
        // Asserted against each other, because that is the pair a collapsing bridge
        // renders identical.
        val never = proxyDecisionFrom(emptyMap())
        val cleared = proxyDecisionFrom(mapOf("proxy" to null))
        assertNotEquals(never, cleared)
    }

    @Test
    fun `start with an explicit proxy clear does not surface an argument error`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(
            MethodCall("start", mapOf("apiKey" to "test-key", "proxy" to null)),
            mockResult,
        )

        // A clear is a supported operation, not a bad argument.
        verify(exactly = 0) { mockResult.error(eq("-1"), any(), any()) }
    }

    // endregion

    // region subscription mapping shared by userSubscriptions and the redemption context

    /**
     * A plan whose `toMap()` is stubbed: the real one formats prices with an Android context.
     * Each call is recorded with its thread, so a test can count the conversions and see
     * where they ran.
     */
    private fun countedPlan(name: String, conversions: MutableList<String>? = null): PLYPlan {
        val plan = mockk<PLYPlan>(relaxed = true)
        every { plan.vendorId } returns "plan_$name"
        every { plan.name } returns name
        every { plan.type } returns DistributionType.RENEWING_SUBSCRIPTION
        every { plan.toMap() } answers {
            conversions?.add(threadName())
            mapOf(
                "vendorId" to "plan_$name",
                "name" to name,
                "localizedAmount" to "9,99 €",
                "currencyCode" to "EUR",
                "offerDuration" to "1 week",
            )
        }
        return plan
    }

    /**
     * A real [PLYSubscriptionData] like the SDK builds it: the subscribed plan is the same
     * instance as one of `product.plans`. Only the plans are mocked.
     */
    private fun subscriptionData(
        storeType: StoreType = StoreType.GOOGLE_PLAY_STORE,
        conversions: MutableList<String>? = null,
        planCount: Int = 1,
    ): PLYSubscriptionData {
        val plans = (1..planCount).map { countedPlan(if (it == 1) "Monthly" else "Plan$it", conversions) }
        val product = PLYProduct(id = "prod_id", vendorId = "product_premium", name = "Premium", plans = plans)
        val subscription = PLYSubscription(
            storeType = storeType,
            purchaseToken = "token-1",
            subscriptionStatus = PLYSubscriptionStatus.AUTO_RENEWING,
            plan = plans.first(),
        )
        return PLYSubscriptionData(data = subscription, plan = plans.first(), product = product)
    }

    private fun stubbedSubscriptionData(storeType: StoreType) = subscriptionData(storeType)

    @Test
    fun `transformSubscriptionToMap maps EVERY store type to its ordinal`() {
        // Exhaustive by construction: iterating StoreType.values() means a new native case
        // fails here as soon as it is added, rather than being quietly dropped. That is
        // exactly how WEB_CHECKOUT_STRIPE went missing — the source a Web2App redemption
        // grants, reachable through PLYWebRedemptionContext.subscription.
        for (storeType in StoreType.values()) {
            val map = PurchaselyFlutterPlugin.transformSubscriptionToMap(
                stubbedSubscriptionData(storeType)
            )
            assertEquals(
                "StoreType.$storeType must forward its ordinal, not null",
                storeType.ordinal,
                map["subscriptionSource"],
            )
        }
    }

    @Test
    fun `the store type ordinals match the Dart PLYSubscriptionSource order`() {
        // The wire contract, pinned as literals. Dart maps this Int by index, so a native
        // reorder must break a test here rather than silently cross-wire two stores.
        assertEquals(0, StoreType.APPLE_APP_STORE.ordinal)
        assertEquals(1, StoreType.GOOGLE_PLAY_STORE.ordinal)
        assertEquals(2, StoreType.AMAZON_APP_STORE.ordinal)
        assertEquals(3, StoreType.HUAWEI_APP_GALLERY.ordinal)
        assertEquals(4, StoreType.STRIPE.ordinal)
        assertEquals(5, StoreType.NONE.ordinal)
    }

    @Test
    fun `transformSubscriptionToMap keys product plans by name for the Dart parser`() {
        // The Dart side reads `product.plans` as a MAP, not a list.
        val map = PurchaselyFlutterPlugin.transformSubscriptionToMap(
            stubbedSubscriptionData(StoreType.GOOGLE_PLAY_STORE)
        )

        @Suppress("UNCHECKED_CAST")
        val product = map["product"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val plans = product["plans"] as Map<String?, Any?>
        assertEquals(setOf("Monthly"), plans.keys)
        assertEquals("product_premium", product["vendorId"])
    }

    @Test
    fun `transformSubscriptionToMap drops subscription_status`() {
        // Deliberately withheld until iOS emits the same key — see the TODO on the mapper.
        val map = PurchaselyFlutterPlugin.transformSubscriptionToMap(
            stubbedSubscriptionData(StoreType.GOOGLE_PLAY_STORE)
        )
        assertFalse(map.containsKey("subscription_status"))
        assertEquals("token-1", map["purchaseToken"])
    }

    @Test
    fun `webRedemptionResultToMap maps a granted subscription through the shared mapper`() {
        // The redemption context and userSubscriptions must report ONE subscription shape.
        val data = stubbedSubscriptionData(StoreType.GOOGLE_PLAY_STORE)
        val map = webRedemptionResultToMap(
            PLYWebRedemptionResult.Success(
                context = PLYWebRedemptionContext(subscription = data),
                replay = false,
            )
        )

        @Suppress("UNCHECKED_CAST")
        val context = map["context"] as Map<String, Any?>
        @Suppress("UNCHECKED_CAST")
        val subscription = context["subscription"] as Map<String, Any?>
        assertEquals("token-1", subscription["purchaseToken"])
        assertEquals(
            PurchaselyFlutterPlugin.transformSubscriptionToMap(data),
            subscription,
        )
    }

    @Test
    fun `transformSubscriptionToMap keeps the Dart subscription shape`() {
        val data = subscriptionData(planCount = 2)
        fun planMap(name: String) = mapOf(
            "vendorId" to "plan_$name",
            "name" to name,
            "localizedAmount" to "9,99 €",
            "currencyCode" to "EUR",
            "offerDuration" to "1 week",
            "type" to DistributionType.RENEWING_SUBSCRIPTION.ordinal,
        )
        val expected = data.data.toMap() - "subscription_status" + mapOf(
            "subscriptionSource" to StoreType.GOOGLE_PLAY_STORE.ordinal,
            "plan" to planMap("Monthly"),
            "product" to mapOf(
                "id" to "prod_id",
                "name" to "Premium",
                "vendorId" to "product_premium",
                "publicId" to null,
                "conditions" to null,
                "plans" to mapOf("Monthly" to planMap("Monthly"), "Plan2" to planMap("Plan2")),
            ),
        )

        val map = PurchaselyFlutterPlugin.transformSubscriptionToMap(data)

        assertEquals(expected, map)
        // The codec writes entries in map order: keep the SDK order, with `product` last.
        assertEquals(
            data.data.toMap().keys.toList() - "subscription_status" + "product",
            map.keys.toList(),
        )
        assertEquals(data.product.toMap().keys.toList(), (map["product"] as Map<*, *>).keys.toList())
    }

    // endregion

    // region plan conversion thread (MOB-731: ANRs with price formatting on Main)

    private var mainExecutor: ExecutorService? = null

    /** A real one-thread Main, so a test can tell Main from the other threads. */
    private fun useRealMain() {
        val executor = Executors.newSingleThreadExecutor { Thread(it, MAIN_THREAD) }
        mainExecutor = executor
        Dispatchers.setMain(executor.asCoroutineDispatcher())
    }

    /** Waits until Main has run everything already queued on it. */
    private fun drainMain() {
        mainExecutor!!.submit {}.get(5, TimeUnit.SECONDS)
    }

    @After
    fun stopRealMain() {
        mainExecutor?.shutdownNow()
    }

    /** Records each answer with the thread that sent it. */
    private class RecordingResult : MethodChannel.Result {
        val answers = CopyOnWriteArrayList<String>()
        val answered = CountDownLatch(1)
        var value: Any? = null

        override fun success(result: Any?) = record("success", result)
        override fun error(errorCode: String, errorMessage: String?, errorDetails: Any?) = record("error", errorMessage)
        override fun notImplemented() = record("notImplemented", null)

        private fun record(kind: String, result: Any?) {
            value = result
            answers += "$kind@${threadName()}"
            answered.countDown()
        }
    }

    private fun callAndAwait(method: String, args: Map<String, Any?>? = null): RecordingResult {
        val result = RecordingResult()
        plugin.onMethodCall(MethodCall(method, args), result)
        assertTrue("$method never answered", result.answered.await(5, TimeUnit.SECONDS))
        drainMain()
        return result
    }

    @Test
    fun `userSubscriptions converts each plan once off Main and answers once on Main`() {
        useRealMain()
        val conversions = CopyOnWriteArrayList<String>()
        // A large list: 50 subscriptions, 3 plans in each product.
        val subscriptions = (1..50).map { subscriptionData(conversions = conversions, planCount = 3) }
        mockkObject(Purchasely)
        coEvery { Purchasely.userSubscriptions(any()) } returns subscriptions

        val first = callAndAwait("userSubscriptions")
        val second = callAndAwait("userSubscriptions")

        for (result in listOf(first, second)) {
            assertEquals(listOf("success@$MAIN_THREAD"), result.answers)
            assertEquals(50, (result.value as List<*>).size)
        }
        assertFalse("a plan was converted on Main", conversions.contains(MAIN_THREAD))
        // Per subscription with 3 product plans: the SDK maps of the subscription (1) and of
        // the product (3), then the product plans (3). The subscribed plan reuses its map.
        assertEquals(2 * 50 * 7, conversions.size)
    }

    @Test
    fun `every plan-converting method converts off Main and answers once on Main`() {
        useRealMain()
        val conversions = CopyOnWriteArrayList<String>()
        val data = subscriptionData(conversions = conversions, planCount = 3)
        mockkObject(Purchasely)
        coEvery { Purchasely.userSubscriptionsHistory(any()) } returns listOf(data)
        coEvery { Purchasely.allProducts() } returns listOf(data.product)
        coEvery { Purchasely.product(any()) } returns data.product
        coEvery { Purchasely.plan(any<String>()) } returns data.plan

        // method to the expected conversions, SDK maps included.
        val cases = linkedMapOf(
            "userSubscriptionsHistory" to 7,
            "allProducts" to 6,
            "productWithIdentifier" to 6,
            "planWithIdentifier" to 1,
        )
        for ((method, expected) in cases) {
            conversions.clear()
            val result = callAndAwait(method, mapOf("vendorId" to "any"))

            assertEquals(method, listOf("success@$MAIN_THREAD"), result.answers)
            assertFalse("$method converted a plan on Main", conversions.contains(MAIN_THREAD))
            assertEquals(method, expected, conversions.size)
        }
    }

    @Test
    fun `userSubscriptions sends no answer after the engine detaches`() {
        useRealMain()
        plugin.onAttachedToEngine(mockFlutterPluginBinding)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val plan = countedPlan("Monthly")
        every { plan.toMap() } answers {
            entered.countDown()
            release.await(5, TimeUnit.SECONDS)
            mapOf("name" to "Monthly")
        }
        val product = PLYProduct(id = "prod_id", vendorId = "product_premium", plans = listOf(plan))
        mockkObject(Purchasely)
        coEvery { Purchasely.userSubscriptions(any()) } returns listOf(
            PLYSubscriptionData(data = PLYSubscription(plan = plan), plan = plan, product = product)
        )
        val result = RecordingResult()

        plugin.onMethodCall(MethodCall("userSubscriptions", null), result)
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        plugin.onDetachedFromEngine(mockFlutterPluginBinding)
        release.countDown()

        // A negative check needs a wait: give the conversion time to finish and resume.
        Thread.sleep(300)
        drainMain()
        assertEquals(emptyList<String>(), result.answers)
    }

    private companion object {
        const val MAIN_THREAD = "test-main"

        /** The thread name without the coroutine suffix that the debug agent appends. */
        fun threadName(): String = Thread.currentThread().name.substringBefore(" @")
    }

    // endregion

    @Test
    fun `display refuses an unavailable deactivated preload before starting a request`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)
        val expired = "expired-none"
        val replaced = "replaced-none"
        val prepared = mockk<PLYPresentationBase.Prepared>(relaxed = true)
        val replacement = mockk<PLYPresentationBase.Loaded>(relaxed = true)
        every { replacement.type } returns PLYPresentationType.NORMAL
        PurchaselyFlutterPlugin.loadedPresentations[replaced] = replacement
        PurchaselyFlutterPlugin.preparedRequests[expired] = prepared

        for (requestId in listOf(expired, replaced)) {
            val result = mockk<MethodChannel.Result>(relaxed = true)
            val displayArgs = mapOf("requestId" to requestId, "requiresDeactivatedPreload" to true)

            plugin.onMethodCall(MethodCall("display", displayArgs), result)

            verify(exactly = 1) { result.error("ARG_INVALID", any(), null) }
            verify(exactly = 0) { result.success(any()) }
            assertFalse(PurchaselyFlutterPlugin.displayCallbacks.containsKey(requestId))
        }
        verify { prepared wasNot Called }
        assertEquals(replacement, PurchaselyFlutterPlugin.loadedPresentations[replaced])
    }

    // region display without a preload

    private val onLoadedCallbacks = mutableListOf<(PLYPresentationBase.Loaded) -> Unit>()
    private val onDismissedCallbacks = mutableListOf<(PLYPresentationOutcome) -> Unit>()

    /** A request that was never preloaded; keeps what the plugin passes to the native display. */
    private fun stubDisplayWithoutPreload(requestId: String): PLYPresentationBase.Prepared {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)
        mockkStatic("io.purchasely.ext.presentation.PLYPresentationDslKt")
        val prepared = mockk<PLYPresentationBase.Prepared>(relaxed = true)
        every { prepared.display(any(), any(), any(), any()) } answers {
            onLoadedCallbacks.add(arg(3))
            onDismissedCallbacks.add(arg(4))
        }
        PurchaselyFlutterPlugin.preparedRequests[requestId] = prepared
        return prepared
    }

    private fun invoke(method: String, requestId: String) =
        plugin.onMethodCall(MethodCall(method, mapOf("requestId" to requestId)), mockResult)

    @Test
    fun `back without a preload reaches the presentation on display until its dismissal`() {
        stubDisplayWithoutPreload("req-back")
        val loaded = mockk<PLYPresentationBase.Loaded>(relaxed = true)

        invoke("display", "req-back")
        onLoadedCallbacks.single()(loaded)
        invoke("back", "req-back")

        verify(exactly = 1) { loaded.back() }
        // `exposed` still asks for a preload.
        invoke("exposed", "req-back")
        verify { mockResult.error("ARG_INVALID", any(), null) }

        onDismissedCallbacks.single()(PLYPresentationOutcome())
        invoke("back", "req-back")

        verify(exactly = 1) { loaded.back() }
    }

    @Test
    fun `display without a preload fetches again after a dismissal`() {
        val prepared = stubDisplayWithoutPreload("req-again")
        val loaded = mockk<PLYPresentationBase.Loaded>(relaxed = true)

        invoke("display", "req-again")
        onLoadedCallbacks.single()(loaded)
        onDismissedCallbacks.single()(PLYPresentationOutcome())
        invoke("display", "req-again")

        verify(exactly = 2) { prepared.display(any(), any(), any(), any()) }
        verify(exactly = 0) { loaded.display(any(), any(), any()) }
    }

    @Test
    fun `a preload made during a display without a preload survives the dismissal`() {
        stubDisplayWithoutPreload("req-preload")
        val preloaded = mockk<PLYPresentationBase.Loaded>(relaxed = true)
        every { preloaded.display(any(), any(), any()) } answers {
            onDismissedCallbacks.add(arg(2))
            mockk(relaxed = true)
        }

        invoke("display", "req-preload")
        onLoadedCallbacks.single()(mockk(relaxed = true))
        PurchaselyFlutterPlugin.loadedPresentations["req-preload"] = preloaded
        onDismissedCallbacks.last()(PLYPresentationOutcome())
        invoke("display", "req-preload")
        onDismissedCallbacks.last()(PLYPresentationOutcome())
        invoke("display", "req-preload")

        verify(exactly = 2) { preloaded.display(any(), any(), any()) }
    }

    @Test
    fun `back without a preload and nothing on display still answers success`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        invoke("back", "never-displayed")

        verify { mockResult.success(true) }
        verify(exactly = 0) { mockResult.error(any(), any(), any()) }
    }

    // endregion

    // region exposed (6.3.0)

    @Test
    fun `exposed without a loaded presentation returns an argument error`() {
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(MethodCall("exposed", mapOf("requestId" to "missing")), mockResult)

        verify { mockResult.error("ARG_INVALID", any(), null) }
    }

    @Test
    fun `exposed calls the native handle kept from the preload`() {
        val loaded = mockk<PLYPresentationBase.Loaded>(relaxed = true)
        PurchaselyFlutterPlugin.loadedPresentations["req-1"] = loaded
        plugin.onAttachedToEngine(mockFlutterPluginBinding)

        plugin.onMethodCall(MethodCall("exposed", mapOf("requestId" to "req-1")), mockResult)

        verify(exactly = 1) { loaded.exposed() }
        verify { mockResult.success(true) }
    }

    // region forms (6.4.0)

    /** One Flutter engine: drives the real `purchasely-forms` channel through its messenger. */
    private class FormEngine(cacheDir: java.io.File) {
        val received = mutableListOf<Any?>()
        private var handler: BinaryMessenger.BinaryMessageHandler? = null
        private val messenger = mockk<BinaryMessenger>(relaxed = true) {
            every { setMessageHandler("purchasely-forms", any()) } answers { handler = secondArg() }
            every { send("purchasely-forms", any()) } answers {
                received += StandardMethodCodec.INSTANCE.decodeEnvelope(secondArg<ByteBuffer>().apply { flip() })
            }
        }
        private val binding = mockk<FlutterPlugin.FlutterPluginBinding>(relaxed = true) {
            every { binaryMessenger } returns messenger
            every { applicationContext } returns mockk(relaxed = true) { every { this@mockk.cacheDir } returns cacheDir }
        }
        private val plugin = PurchaselyFlutterPlugin().apply { onAttachedToEngine(binding) }

        fun listen() = call("listen")
        fun cancel() = call("cancel")
        fun detach() = plugin.onDetachedFromEngine(binding)

        private fun call(method: String) {
            val message = StandardMethodCodec.INSTANCE.encodeMethodCall(MethodCall(method, null))
            handler!!.onMessage(message.apply { flip() }) {}
        }
    }

    private fun formEngine() = FormEngine(Files.createTempDirectory("ply-flutter-form").toFile())

    @Test
    fun `a submitted form reaches Dart until the Dart listener is cancelled`() {
        val engine = formEngine()
        assertNull(Purchasely.formListener)

        engine.listen()
        Purchasely.formListener!!.onFormSubmitted(
            "form_1", mapOf("email" to "a@b.co", "newsletter" to true, "goals" to listOf("run", "swim")), null
        )

        val form = engine.received.single() as Map<*, *>
        assertEquals("form_1", form["formId"])
        assertEquals(
            mapOf("email" to "a@b.co", "newsletter" to true, "goals" to listOf("run", "swim")), form["values"]
        )
        assertNull(form["presentation"])

        engine.cancel()
        assertNull(Purchasely.formListener)
    }

    @Test
    fun `detaching the engine removes its form listener`() {
        val engine = formEngine()
        engine.listen()
        assertNotNull(Purchasely.formListener)

        engine.detach()

        assertNull(Purchasely.formListener)
    }

    @Test
    fun `an older engine that cancels or detaches keeps the form listener of the newer one`() {
        val cancelled = formEngine().apply { listen() }
        val detached = formEngine().apply { listen() }
        val newer = formEngine().apply { listen() }
        val listener = Purchasely.formListener

        cancelled.cancel()
        detached.detach()

        assertNotNull(listener)
        assertTrue(Purchasely.formListener === listener)
        newer.cancel()
        assertNull(Purchasely.formListener)
    }

    @Test
    fun `formSubmissionToMap keeps the type of each value and accepts no presentation`() {
        val values = mapOf("email" to "a@b.c", "newsletter" to true, "goals" to listOf("run", "swim"))

        val map = PurchaselyFlutterPlugin.formSubmissionToMap("form_1", values, null)

        assertEquals("form_1", map["formId"])
        assertEquals(values, map["values"])
        assertTrue(map.containsKey("presentation") && map["presentation"] == null)
    }

    // endregion

    // region user subscription status (6.3.0)

    @Test
    fun `userSubscriptionStatusToMap maps reason by name and reuses the subscription map`() {
        val data = stubbedSubscriptionData(StoreType.GOOGLE_PLAY_STORE)
        val map = PurchaselyFlutterPlugin.userSubscriptionStatusToMap(
            PLYUserSubscriptionStatus(true, PLYUserSubscriptionStatusReason.WEB_REDEEMED, data)
        )

        assertEquals(true, map["isActive"])
        assertEquals("WEB_REDEEMED", map["reason"])
        assertEquals(PurchaselyFlutterPlugin.transformSubscriptionToMap(data), map["subscription"])
    }

    @Test
    fun `userSubscriptionStatusToMap keeps a status call with null reason and subscription`() {
        val map = PurchaselyFlutterPlugin.userSubscriptionStatusToMap(
            PLYUserSubscriptionStatus(false, null, null)
        )

        assertEquals(false, map["isActive"])
        assertTrue(map.containsKey("reason") && map["reason"] == null)
        assertTrue(map.containsKey("subscription") && map["subscription"] == null)
    }

    // endregion

    // region Custom Screens

    @Test
    fun `setCustomScreenProvider rejects a blank entrypoint`() {
        mockkStatic(Purchasely::class)

        plugin.onMethodCall(MethodCall("setCustomScreenProvider", mapOf("entrypoint" to " ")), mockResult)

        verify { mockResult.error("ARG_INVALID", any(), null) }
    }

    @Test
    fun `removeCustomScreenProvider clears the native provider`() {
        mockkStatic(Purchasely::class)
        every { Purchasely.setCustomScreenProvider(any()) } just runs

        plugin.onMethodCall(MethodCall("removeCustomScreenProvider", null), mockResult)

        verify { Purchasely.setCustomScreenProvider(null) }
        verify { mockResult.success(true) }
    }

    // endregion
}
