package io.purchasely.purchasely_flutter

import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.EventChannel
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import io.flutter.plugin.common.MethodChannel.MethodCallHandler
import io.flutter.plugin.common.MethodChannel.Result

import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.NonNull

import io.purchasely.billing.Store
import io.purchasely.ext.*
import io.purchasely.ext.EventListener
import io.purchasely.ext.PLYActionInterceptorCallback
import io.purchasely.ext.PLYInterceptResult
import io.purchasely.ext.PLYInterceptorInfo
import io.purchasely.ext.presentation.PLYPresentationAction
import io.purchasely.ext.presentation.PLYPresentationBase
import io.purchasely.ext.presentation.PLYPresentationMetadata
import io.purchasely.ext.presentation.PLYPresentationOutcome
import io.purchasely.ext.presentation.PLYPresentationType
import io.purchasely.ext.presentation.display
import io.purchasely.ext.presentation.preload
import io.purchasely.models.PLYPlan
import io.purchasely.models.PLYPresentationPlan
import io.purchasely.models.PLYProduct
import io.purchasely.network.PLYJsonProvider
import io.purchasely.models.PLYSubscriptionData
import io.purchasely.models.PLYWebRedemptionContext
import io.purchasely.models.PLYWebRedemptionResult
import kotlinx.coroutines.*
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import io.purchasely.ext.Purchasely
// `Colors` is the (public) type of the public `PLYTransition.backgroundColors`
// field; it lives under `internal.` by package convention only.
import io.purchasely.internal.presentation.models.Colors
import io.purchasely.models.PLYError
import io.purchasely.views.presentation.PLYThemeMode
import io.purchasely.views.presentation.models.PLYDimensionType
import io.purchasely.views.presentation.models.PLYTransition
import io.purchasely.views.presentation.models.PLYTransitionDimension
import io.purchasely.views.presentation.models.PLYTransitionType
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.collections.ArrayList
import kotlin.collections.HashMap
import kotlin.reflect.KClass
import io.purchasely.ext.FormListener
import io.purchasely.ext.UserAttributeListener
import io.purchasely.storage.userData.PLYUserAttributeSource
import io.purchasely.storage.userData.PLYUserAttributeType


/** PurchaselyFlutterPlugin */
class PurchaselyFlutterPlugin: FlutterPlugin, MethodCallHandler, ActivityAware, CoroutineScope {
    /// The MethodChannel that will the communication between Flutter and native Android
    ///
    /// This local reference serves to register the plugin with the Flutter Engine and unregister it
    /// when the Flutter Engine is detached from the Activity
    private lateinit var eventChannel: EventChannel
    private lateinit var purchaseChannel: EventChannel
    private lateinit var userAttributeChannel: EventChannel
    private lateinit var presentationChannel: EventChannel
    private lateinit var webRedemptionChannel: EventChannel
    private lateinit var userSubscriptionStatusChannel: EventChannel
    private lateinit var formChannel: EventChannel

    /** The native form listener while a Dart listener is attached, else null. */
    private var formListener: FormListener? = null

    /** The one native status listener while a Dart listener is attached, else null. */
    private var userSubscriptionStatusListener: UserSubscriptionStatusListener? = null

    /**
     * The Dart-side `purchasely-web-redemption` sink, or null while no Dart listener is
     * attached. Written on the platform thread by the stream handler, read on the main thread
     * by the redemption listener.
     */
    @Volatile
    private var webRedemptionSink: EventChannel.EventSink? = null

    private lateinit var context: Context
    private var activity: Activity? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var presentationSink: EventChannel.EventSink?
        get() = activePresentationSink
        set(value) { activePresentationSink = value }

    override fun onDetachedFromEngine(@NonNull binding: FlutterPlugin.FlutterPluginBinding) {
        customScreenChannel?.let {
            it.setMethodCallHandler(null)
            customScreenChannel = null
            return
        }
        channel.setMethodCallHandler(null)
        if (appPlugin === this) appPlugin = null
        // The native redemption listener is registered on the SDK builder at start() and
        // has no unregister, so it outlives the engine. Clearing the sink here is what
        // stops it posting onto a dead engine: a cached handle that a second teardown path
        // leaves non-null is the shape of the React Native bug where a stale handle got
        // released twice and silenced every event. `setStreamHandler(null)` also releases
        // the anonymous handler that closes over this instance.
        webRedemptionSink = null
        // All four channels, not just the redemption one. Each stream handler closes over
        // this plugin instance and over an EventSink bound to the engine being detached, so
        // leaving them registered keeps a dead engine reachable. Symmetric on purpose: the
        // redemption fix is worthless if the sibling channels keep the same gap.
        //
        // `activePresentationSink` is deliberately NOT cleared here: it is a companion-level
        // static shared with the inline NativeView, which outlives a single attachment.
        if (::webRedemptionChannel.isInitialized) webRedemptionChannel.setStreamHandler(null)
        if (::userSubscriptionStatusChannel.isInitialized) userSubscriptionStatusChannel.setStreamHandler(null)
        removeUserSubscriptionStatusListener()
        if (::formChannel.isInitialized) formChannel.setStreamHandler(null)
        removeFormListener()
        if (::eventChannel.isInitialized) eventChannel.setStreamHandler(null)
        if (::purchaseChannel.isInitialized) purchaseChannel.setStreamHandler(null)
        if (::userAttributeChannel.isInitialized) userAttributeChannel.setStreamHandler(null)
        job.cancel()
    }

    /** Set when this instance is attached to a Custom Screen engine: it only forwards. */
    private var customScreenChannel: MethodChannel? = null

    override fun onAttachedToEngine(@NonNull flutterPluginBinding: FlutterPlugin.FlutterPluginBinding) {
        if (attachingCustomScreenEngine) {
            // A Custom Screen engine: the statics (channel, sinks) stay on the app's engine.
            customScreenChannel = MethodChannel(flutterPluginBinding.binaryMessenger, "purchasely")
                .also { it.setMethodCallHandler(::forwardCustomScreenSdkCall) }
            return
        }
        channel = MethodChannel(flutterPluginBinding.binaryMessenger, "purchasely")
        channel.setMethodCallHandler(this)
        appPlugin = this
        context = flutterPluginBinding.applicationContext

        eventChannel = EventChannel(flutterPluginBinding.binaryMessenger, "purchasely-events")
        purchaseChannel = EventChannel(flutterPluginBinding.binaryMessenger, "purchasely-purchases")
        userAttributeChannel = EventChannel(flutterPluginBinding.binaryMessenger, "purchasely-user-attributes")

        eventChannel.setStreamHandler(object: EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                Purchasely.eventListener = object: EventListener {
                    override fun onEvent(event: PLYEvent) {
                        val properties = event.properties.toMap() ?: emptyMap()
                        Handler(Looper.getMainLooper()).post {
                            events?.success(mapOf(Pair("name", event.name), Pair("properties", properties)))
                        }
                    }
                }
            }

            override fun onCancel(arguments: Any?) {
                Purchasely.eventListener = null
            }

        })

        purchaseChannel.setStreamHandler(object: EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                Purchasely.purchaseListener =
                    object: PurchaseListener {
                        override fun onPurchaseStateChanged(state: State) {
                            if (state is State.PurchaseComplete || state is State.RestorationComplete) {
                                Handler(Looper.getMainLooper()).post {
                                    events?.success(null)
                                }
                            }
                        }
                    }
            }

            override fun onCancel(arguments: Any?) {
                Purchasely.purchaseListener = null
            }

        })

        userAttributeChannel.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                Purchasely.userAttributeListener = object : UserAttributeListener {
                    override fun onUserAttributeSet(key: String, type: PLYUserAttributeType, value: Any, source: PLYUserAttributeSource) {
                        Handler(Looper.getMainLooper()).post {
                            val formattedValue = when (value) {
                                is Date -> SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.getDefault()).apply {
                                    timeZone = TimeZone.getTimeZone("GMT")
                                }.format(value)
                                is Array<*> -> value.toList()
                                else -> value
                            }
                            events?.success(
                                mapOf(
                                    "event" to "set",
                                    "key" to key,
                                    "type" to type.name,
                                    "value" to formattedValue,
                                    "source" to source.ordinal
                                )
                            )
                        }
                    }

                    override fun onUserAttributeRemoved(key: String, source: PLYUserAttributeSource) {
                        Handler(Looper.getMainLooper()).post {
                            events?.success(
                                mapOf(
                                    "event" to "removed",
                                    "key" to key,
                                    "source" to source.ordinal
                                )
                            )
                        }
                    }
                }
            }

            override fun onCancel(arguments: Any?) {
                Purchasely.userAttributeListener = null
            }
        })

        flutterPluginBinding
            .platformViewRegistry
            .registerViewFactory(NativeViewFactory.VIEW_TYPE_ID, NativeViewFactory())

        // Presentation/interceptor lifecycle events flow over a dedicated stream,
        // discriminated by the `event` key; each carries a `requestId` so Dart can route back.
        presentationChannel = EventChannel(flutterPluginBinding.binaryMessenger, PRESENTATION_EVENTS_CHANNEL)
        presentationChannel.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                presentationSink = events
            }

            override fun onCancel(arguments: Any?) {
                presentationSink = null
            }
        })

        // Web2App redemption outcomes (6.1.0). The native listener is registered on the start
        // chain, not here: a redemption can settle during start(). Dart is documented to add
        // its listener before start(), and a platform channel delivers `listen` before the
        // later `start` invocation on the same messenger, so the sink is attached by then.
        // ponytail: no replay buffer — a listener attached after start() misses an in-flight
        // redemption, which is exactly what the "add it before start()" contract says.
        webRedemptionChannel = EventChannel(flutterPluginBinding.binaryMessenger, WEB_REDEMPTION_CHANNEL)
        webRedemptionChannel.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                webRedemptionSink = events
            }

            override fun onCancel(arguments: Any?) {
                webRedemptionSink = null
            }
        })

        // 6.3.0 user subscription status. Its own native listener, not the single-slot
        // `purchaseListener`: the SDK sends the current status on add, then every change.
        userSubscriptionStatusChannel = EventChannel(flutterPluginBinding.binaryMessenger, USER_SUBSCRIPTION_STATUS_CHANNEL)
        userSubscriptionStatusChannel.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                removeUserSubscriptionStatusListener()
                val listener = UserSubscriptionStatusListener { status ->
                    val body = userSubscriptionStatusToMap(status)
                    Handler(Looper.getMainLooper()).post { events?.success(body) }
                }
                userSubscriptionStatusListener = listener
                Purchasely.addUserSubscriptionStatusListener(listener)
            }

            override fun onCancel(arguments: Any?) {
                removeUserSubscriptionStatusListener()
            }
        })

        formChannel = EventChannel(flutterPluginBinding.binaryMessenger, FORM_CHANNEL)
        formChannel.setStreamHandler(object : EventChannel.StreamHandler {
            override fun onListen(arguments: Any?, events: EventChannel.EventSink?) {
                // The SDK calls it on the main thread.
                formListener = object : FormListener {
                    override fun onFormSubmitted(formId: String, values: Map<String, Any>, presentation: PLYPresentationBase.Loaded?) {
                        events?.success(formSubmissionToMap(formId, values, presentation))
                    }
                }
                Purchasely.formListener = formListener
            }

            override fun onCancel(arguments: Any?) {
                removeFormListener()
            }
        })
    }

    /** Leaves a listener that another engine registered since. */
    private fun removeFormListener() {
        if (formListener != null && Purchasely.formListener === formListener) Purchasely.formListener = null
        formListener = null
    }

    private fun removeUserSubscriptionStatusListener() {
        userSubscriptionStatusListener?.let { Purchasely.removeUserSubscriptionStatusListener(it) }
        userSubscriptionStatusListener = null
    }

    /**
     * Bridges [PLYWebRedemptionListener] to the `purchasely-web-redemption` channel.
     *
     * The native SDK calls this on the main thread, once per settled redemption. The sealed
     * result is flattened to the same 5-field shape the iOS bridge emits, so one Dart listener
     * drives both platforms.
     */
    private val bridgeWebRedemptionListener = PLYWebRedemptionListener { result ->
        webRedemptionSink?.success(webRedemptionResultToMap(result))
    }

    override fun onMethodCall(@NonNull call: MethodCall, @NonNull result: Result) {
        @Suppress("UNCHECKED_CAST")
        val args = (call.arguments as? Map<String, Any?>)

        when(call.method) {
            // --- start ---
            "start" -> start(args, result)
            "debugEmitWebRedemption" -> debugEmitWebRedemption(args, result)

            // --- presentation lifecycle ---
            "preload" -> preload(args, result)
            "display" -> display(args, result)
            "close" -> closePresentation(args, result)
            "closeAllScreens" -> {
                Purchasely.closeAllScreens()
                result.safeSuccess(true)
            }
            "back" -> back(args, result)
            "exposed" -> exposed(args, result)
            "clientPresentationDisplayed" -> {
                clientPresentationDisplayed(args?.get("presentation") as? Map<*, *>)
                result.safeSuccess(true)
            }
            "clientPresentationClosed" -> {
                clientPresentationClosed(args?.get("presentation") as? Map<*, *>)
                result.safeSuccess(true)
            }
            "setCustomScreenProvider" -> setCustomScreenProvider(args, result)
            "removeCustomScreenProvider" -> {
                Purchasely.setCustomScreenProvider(null)
                result.safeSuccess(true)
            }

            // --- action interceptor ---
            "registerInterceptor" -> registerInterceptor(args, result)
            "removeInterceptor" -> removeInterceptor(args, result)
            "removeAllInterceptors" -> removeAllInterceptors(result)
            "interceptorResolve" -> interceptorResolve(args, result)

            // --- kept v5 surface ---
            "synchronize" -> synchronize(result)
            "restoreAllProducts" -> restoreAllProducts(result)
            "silentRestoreAllProducts" -> silentRestoreAllProducts(result)
            "signPromotionalOffer" -> {
                // FLT-W-01 / REC-04: StoreKit promotional-offer signing is
                // iOS-only — there is no Google Play Billing equivalent. Resolve
                // success with an empty signature instead of falling through to
                // `notImplemented()` (MissingPluginException on Android), so a
                // host calling this cross-platform doesn't crash. See the Dart
                // doc comment on `Purchasely.signPromotionalOffer`.
                result.safeSuccess(emptyMap<String, Any?>())
            }
            // iOS-only, like `signPromotionalOffer` above: resolve empty, never reject.
            "signPromotionalOfferWithToken" -> result.safeSuccess(emptyMap<String, Any?>())
            "getAnonymousUserId" -> result.safeSuccess(getAnonymousUserId())
            "isAnonymous" -> result.safeSuccess(isAnonymous())
            "isEligibleForIntroOffer" -> {
                launch {
                    val planVendorId = call.argument<String>("planVendorId")
                    if(planVendorId == null) {
                        result.safeError("-1", "planVendorId must not be null", null)
                        return@launch
                    }

                    result.safeSuccess(isEligibleForIntroOffer(planVendorId))
                }
            }
            "userLogin" -> {
                val userId = call.argument<String>("userId") ?: let {
                    result.safeError("-1", "user id must not be null", null)
                    return
                }
                userLogin(userId, result)
            }
            "userLogout" -> {
                // PAR-30: defaults to true, aligned with the native default.
                userLogout(call.argument<Boolean>("clearUserAttributes") ?: true)
                result.safeSuccess(true)
            }
            "setLogLevel" -> {
                setLogLevel(args?.get("logLevel"))
                result.safeSuccess(true)
            }
            "allowDeeplink" -> {
                allowDeeplink(call.argument<Boolean>("allowDeeplink"))
                result.safeSuccess(true)
            }
            "allowCampaigns" -> {
                allowCampaigns(call.argument<Boolean>("allowCampaigns"))
                result.safeSuccess(true)
            }
            "setDefaultPresentationDismissHandler" -> setDefaultPresentationDismissHandler(result)
            "removeDefaultPresentationDismissHandler" -> removeDefaultPresentationDismissHandler(result)
            "setLanguage" -> {
                setLanguage(call.argument<String>("language"))
                result.safeSuccess(true)
            }
            "userDidConsumeSubscriptionContent" -> {
                Purchasely.userDidConsumeSubscriptionContent()
                result.safeSuccess(true)
            }
            "productWithIdentifier" -> {
                launch {
                    try {
                        val product = productWithIdentifier(call.argument<String>("vendorId"))
                        if(product != null) {
                            result.safeSuccess(offMain { productToMap(product) })
                        } else {
                            result.safeError("-1", "product ${call.argument<String>("vendorId")} not found", null)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        result.safeError("-1", e.message, e)
                    }
                }
            }
            "planWithIdentifier" -> {
                launch {
                    try {
                        val plan = planWithIdentifier(call.argument<String>("vendorId"))
                        if(plan != null) {
                            result.safeSuccess(offMain { transformPlanToMap(plan) })
                        } else {
                            result.safeError("-1", "plan ${call.argument<String>("vendorId")} not found", null)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        result.safeError("-1", e.message, e)
                    }
                }
            }
            "allProducts" -> launch { allProducts(result) }
            "purchaseWithPlanVendorId" -> purchaseWithPlanVendorId(
                call.argument<String>("vendorId"),
                call.argument<String>("offerId"),
                call.argument<String>("contentId"),
                result)
            "handleDeeplink" -> handleDeeplink(call.argument<String>("deeplink"), result)
            "userSubscriptions" -> launch {
                // PAR-29: defaults to false, aligned with the native default.
                userSubscriptions(call.argument<Boolean>("invalidateCache") ?: false, result)
            }
            "userSubscriptionsHistory" -> launch {
                userSubscriptionsHistory(call.argument<Boolean>("invalidateCache") ?: false, result)
            }
            "setThemeMode" -> {
                setThemeMode(call.argument<Int>("mode"))
                result.safeSuccess(true)
            }
            "setAttribute" -> {
                setAttribute(call.argument<Int>("attribute"), call.argument<String>("value"))
                result.safeSuccess(true)
            }
            "emit" -> {
                val name = call.argument<String>("name") ?: return
                Purchasely.emit(name, call.argument<Map<String, Any?>>("properties") ?: emptyMap())
                result.safeSuccess(true)
            }
            "setUserAttributeWithString" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<String>("value") ?: return
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                setUserAttributeWithString(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "setUserAttributeWithInt" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<Int>("value") ?: return
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                setUserAttributeWithInt(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "setUserAttributeWithDouble" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<Double>("value") ?: return
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                setUserAttributeWithDouble(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "setUserAttributeWithBoolean" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<Boolean>("value") ?: return
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                setUserAttributeWithBoolean(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "setUserAttributeWithStringArray" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<List<String>>("value") ?: return
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                setUserAttributeWithStringArray(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "setUserAttributeWithIntArray" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<List<Int>>("value") ?: return
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                setUserAttributeWithIntArray(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "setUserAttributeWithDoubleArray" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<List<Double>>("value") ?: return
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                setUserAttributeWithDoubleArray(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "setUserAttributeWithBooleanArray" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<List<Boolean>>("value") ?: return
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                setUserAttributeWithBooleanArray(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "setUserAttributeWithDate" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<String>("value") ?: return
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                setUserAttributeWithDate(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "incrementUserAttribute" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<Int>("value") ?: 1
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                incrementUserAttribute(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "decrementUserAttribute" -> {
                val key = call.argument<String>("key") ?: return
                val value = call.argument<Int>("value") ?: 1
                val processingLegalBasis = processingLegalBasisFrom(call.argument<String>("processingLegalBasis"))
                decrementUserAttribute(key, value, processingLegalBasis)
                result.safeSuccess(true)
            }
            "userAttribute" -> {
                val key = call.argument<String>("key") ?: return
                userAttribute(key, result)
            }
            "userAttributes" -> userAttributes(result)
            "clearUserAttribute" -> {
                val key = call.argument<String>("key") ?: return
                clearUserAttribute(key)
                result.safeSuccess(true)
            }
            "clearUserAttributes" -> {
                clearUserAttributes()
                result.safeSuccess(true)
            }
            "clearBuiltInAttributes" -> {
                clearBuiltInAttributes()
                result.safeSuccess(true)
            }
            "getBuiltInAttributes" -> getBuiltInAttributes(result)
            "getBuiltInAttribute" -> {
                val key = call.argument<String>("key")
                if (key == null) {
                    result.error("MISSING_PARAMETER", "The 'key' parameter is required.", null)
                    return
                }
                getBuiltInAttribute(key, result)
            }
            "setDynamicOffering" -> {
                setDynamicOffering(
                    call.argument<String>("reference") ?: "",
                    call.argument<String>("planVendorId") ?: "",
                    call.argument<String>("offerVendorId"),
                    result
                )
            }
            "getDynamicOfferings" -> getDynamicOfferings(result)
            "removeDynamicOffering" -> {
                removeDynamicOffering(
                    call.argument<String>("reference") ?: ""
                )
            }
            "clearDynamicOfferings" -> clearDynamicOfferings()
            "revokeDataProcessingConsent" -> {
                val purposes = call.argument<List<String>>("purposes") ?: return
                revokeDataProcessingConsent(purposes)
            }
            "setDebugMode" -> {
                val debugMode = call.argument<Boolean>("debugMode")
                if (debugMode == null) {
                    result.error("MISSING_PARAMETER", "The 'debugMode' parameter is required.", null)
                    return
                }
                Purchasely.debugMode = debugMode
                result.safeSuccess(true)
            }
            else -> {
                result.notImplemented()
            }
        }
    }

    //region start
    private fun logLevelFrom(raw: Any?): LogLevel {
        return when (raw) {
            is Number -> LogLevel.values().getOrElse(raw.toInt()) { LogLevel.ERROR }
            is String -> LogLevel.values().firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: LogLevel.ERROR
            else -> LogLevel.ERROR
        }
    }

    // Dart only ever sends the running mode as a String ("observer"/"full" —
    // `PLYRunningMode.name` in purchasely_builder.dart). There is no Int wire
    // format, and the since-removed Int branch here was dead *and* wrong: it
    // mapped raw.toInt() == 1 to Full, which doesn't correspond to any real
    // contract (FLT-W-10). Unknown/missing input → Observer.
    private fun runningModeFrom(raw: Any?): PLYRunningMode {
        return when (raw) {
            is String -> when (raw.lowercase(Locale.US)) {
                "full" -> PLYRunningMode.Full
                else -> PLYRunningMode.Observer
            }
            else -> PLYRunningMode.Observer
        }
    }

    /**
     * Test-only: pushes a synthetic redemption outcome through the PRODUCTION delivery path.
     *
     * Exists because a *successful* redemption needs a valid backend token, so the happy
     * path of the listener is otherwise unreachable from a test. Deliberately not exposed on
     * the Dart `Purchasely` API — the E2E suite invokes the method channel directly.
     *
     * Fidelity is the point: it builds a real `PLYWebRedemptionResult.Success` from a real
     * `PLYSubscriptionData` and hands it to [bridgeWebRedemptionListener], so
     * `webRedemptionResultToMap` and `transformSubscriptionToMap` both run for real. Only
     * the SDK's own settle logic is bypassed, which is not this bridge's job to test.
     *
     * Debuggable builds only: a synthetic "redemption granted" reaching a release app could
     * unlock content.
     */
    private fun debugEmitWebRedemption(args: Map<String, Any?>?, result: Result) {
        if (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE == 0) {
            result.safeError("-1", "debugEmitWebRedemption is available in debuggable builds only", null)
            return
        }
        val a = args ?: emptyMap()
        try {
            val subscriptionJson = a["subscriptionJson"] as? String
            val subscription = subscriptionJson?.let {
                PLYJsonProvider.json.decodeFromString(PLYSubscriptionData.serializer(), it)
            }
            val outcome = if (a["isSuccess"] as? Boolean != false) {
                PLYWebRedemptionResult.Success(
                    context = if (a["hasContext"] as? Boolean ?: (subscriptionJson != null)) {
                        PLYWebRedemptionContext(subscription = subscription)
                    } else null,
                    replay = a["replay"] as? Boolean ?: false,
                )
            } else {
                PLYWebRedemptionResult.Failure(
                    errorCode = a["errorCode"] as? String,
                    errorMessage = a["errorMessage"] as? String,
                )
            }
            bridgeWebRedemptionListener.onRedemptionCompleted(outcome)
            result.safeSuccess(true)
        } catch (e: Throwable) {
            result.safeError("-1", "debugEmitWebRedemption failed: ${e.message}", null)
        }
    }

    private fun start(args: Map<String, Any?>?, result: Result) {
        val a = args ?: emptyMap()
        val apiKey = a["apiKey"] as? String
        if (apiKey.isNullOrBlank()) {
            result.safeError("-1", "apiKey must not be null", null)
            return
        }
        val userId = (a["appUserId"] as? String) ?: (a["userId"] as? String)
        val logLevel = logLevelFrom(a["logLevel"])
        val runningMode = runningModeFrom(a["runningMode"])
        val stores = (a["stores"] as? List<*>)?.mapNotNull { it as? String } ?: emptyList()
        val allowDeeplink = a["allowDeeplink"] as? Boolean
        val allowCampaigns = a["allowCampaigns"] as? Boolean ?: true
        val deeplink = (a["deeplink"] as? String)?.takeIf { it.isNotBlank() }
        val automaticDeeplinkHandling = a["automaticDeeplinkHandling"] as? Boolean
        val appHandlesRedemptionAlert = a["appHandlesRedemptionAlert"] as? Boolean ?: false

        // Three proxy states, and they are not interchangeable — see [proxyDecisionFrom].
        //
        // Severity for "the value was refused and the modifier was skipped" is a plain
        // `Log.e` line on both platforms (iOS uses `NSLog`). Neither puts UI in front of
        // the host app: a skipped option must not read as a crash, and the two bridges
        // must not differ in how loudly they refuse the same value.
        //
        // These are Kotlin string templates, evaluated BEFORE the call, and `Log.e` does
        // no formatting — so a refused value containing `%s`/`%n` is inert here. Do NOT
        // convert them to `String.format` or a formatted logger: on iOS the equivalent
        // (`NSLog(interpolatedString)`) made the caller's value the format string and
        // crashed inside `__CFStringAppendFormatCore` while reporting that the option had
        // been skipped. iOS now funnels through `logRefusedOption` / `NSLog("%@", …)`.
        val proxyDecision = proxyDecisionFrom(a)
        if (proxyDecision is ProxyDecision.Invalid) {
            Log.e("Purchasely", "`proxy` must be an https base URL string, for example " +
                "\"https://svc.purchasely.io\", or null to clear it. Received " +
                "\"${proxyDecision.raw}\". The proxy is not applied.")
        }

        // Dart has no UUID type, so the id crosses the bridge as a string and is parsed here.
        // The native builder takes a `UUID?`, which is where the guarantee used to live; a
        // string-typed bridge is the only place left to catch a bad value. Reject it loudly and
        // skip the modifier — the SDK still starts, matching how native treats an unusable
        // proxy url.
        val anonymousUserIdString = a["anonymousUserId"] as? String
        val parsedAnonymousUserId = parseCanonicalUuid(anonymousUserIdString)
        if (anonymousUserIdString != null && parsedAnonymousUserId == null) {
            Log.e("Purchasely", "`anonymousUserId` must be a canonical UUID string, for example " +
                "\"3f2504e0-4f89-11d3-9a0c-0305e82c3301\". Received \"$anonymousUserIdString\". " +
                "The anonymous user id is not applied.")
        }
        val anonymousUserIdOverride = a["anonymousUserIdOverride"] as? Boolean ?: false

        Purchasely.Builder(context)
            .apiKey(apiKey)
            .stores(getStoresInstances(stores))
            .logLevel(logLevel)
            .runningMode(runningMode)
            .userId(userId)
            .apply {
                allowDeeplink?.let { this.allowDeeplink(it) }
                this.allowCampaigns(allowCampaigns)
                // Cold-start deeplink: replayed automatically once started, so
                // the host does not need a separate handleDeeplink() call.
                deeplink?.let { this.handleDeeplink(Uri.parse(it)) }
                // v6 auto-intercepts Purchasely deeplinks by default; hosts that
                // route intents themselves can opt out from the Dart builder.
                automaticDeeplinkHandling?.let { this.automaticDeeplinkHandling(it) }
                // Route the API host through a proxy, or clear it. `proxy(null)` is a
                // supported clear, so an absent key must not reach the builder at all —
                // calling it would turn every start into an implicit clear. The native SDK
                // refuses a non-https value, a value with no host and a value carrying a
                // query/fragment/credentials, logs it and keeps the production host, so the
                // bridge does not re-validate any of that.
                (proxyDecision as? ProxyDecision.Apply)?.let { this.proxy(it.api) }
                parsedAnonymousUserId?.let { this.anonymousUserId(it, anonymousUserIdOverride) }
                // Registered unconditionally: the native SDK has no runtime setter on purpose,
                // because a redemption can settle during start() (a cold start that the link
                // itself triggered, or a token left pending by a previous launch). The bridge
                // emits onto `purchasely-web-redemption`, which reaches no one when Dart added
                // no listener, so this is behaviour-neutral by default.
                this.webRedemptionListener(appHandlesRedemptionAlert, bridgeWebRedemptionListener)
            }
            .build()

        Purchasely.sdkBridgeVersion = "6.4.1"
        Purchasely.appTechnology = PLYAppTechnology.FLUTTER

        Purchasely.start { error ->
            if (error == null) {
                result.safeSuccess(true)
            } else {
                result.safeError("0", error.message ?: "Purchasely SDK not configured", error)
            }
        }
    }
    //endregion

    //region Presentation lifecycle
    /**
     * Build a `Prepared` presentation from a Dart-side request map. The map shape mirrors
     * `PresentationRequest.toMap()` in `lib/src/presentation_request.dart`.
     */
    private fun buildPrepared(request: Map<String, Any?>): PLYPresentationBase.Prepared {
        val requestId = request["requestId"] as? String
            ?: error("presentation call missing requestId")
        val source = request["source"] as? Map<*, *>
        val sourceKind = source?.get("kind") as? String ?: "defaultSource"
        val sourceId = source?.get("id") as? String
        val contentId = request["contentId"] as? String
        val backgroundColorHex = request["backgroundColor"] as? String
        val progressColorHex = request["progressColor"] as? String
        val displayCloseButton = request["displayCloseButton"] as? Boolean ?: true
        val displayBackButton = request["displayBackButton"] as? Boolean ?: true

        val builder = PLYPresentationBase.builder().apply {
            when (sourceKind) {
                "placementId" -> sourceId?.let { placementId(it) }
                "screenId" -> sourceId?.let { screenId(it) }
                else -> { /* default source — no id */ }
            }
            contentId(contentId)
            displayCloseButton(displayCloseButton)
            displayBackButton(displayBackButton)
            backgroundColorHex?.let { hex -> tryParseHexColor(hex)?.let { color -> backgroundColor(color) } }
            progressColorHex?.let { hex -> tryParseHexColor(hex)?.let { color -> progressColor(color) } }
            onPresented { presentation, error ->
                emit(eventEnvelope("onPresented", requestId).apply {
                    put("presentation", presentation?.let { presentationToMap(it) })
                    put("error", error?.let { errorToMap(it) })
                })
            }
            onCloseRequested {
                emit(eventEnvelope("onCloseRequested", requestId))
            }
            onDismissed { outcome ->
                displayCallbacks.remove(requestId)
                emit(eventEnvelope("onDismissed", requestId).apply {
                    put("outcome", outcomeToMap(outcome))
                })
            }
        }

        return builder.build().also { preparedRequests[requestId] = it }
    }

    private fun preload(args: Map<String, Any?>?, result: Result) {
        val a = args ?: emptyMap()
        val requestId = a["requestId"] as? String
        if (requestId.isNullOrBlank()) {
            result.safeError("-1", "requestId is required", null)
            return
        }
        val prepared = buildPrepared(a)
        launch {
            try {
                val loaded = prepared.preload()
                loadedPresentations[requestId] = loaded
                emit(eventEnvelope("onLoaded", requestId).apply {
                    put("presentation", presentationToMap(loaded))
                })
                result.safeSuccess(presentationToMap(loaded))
            } catch (t: Throwable) {
                val error = errorToMap(t)
                emit(eventEnvelope("onLoaded", requestId).apply {
                    put("error", error)
                })
                result.safeError("-1", t.message ?: "preload failed", t)
            }
        }
    }

    // Not `loadedPresentations`: there, the next display() of the request would show this handle again.
    private val displayedPresentations = ConcurrentHashMap<String, PLYPresentationBase.Loaded>()

    private fun display(args: Map<String, Any?>?, result: Result) {
        val a = args ?: emptyMap()
        val requestId = a["requestId"] as? String
        if (requestId.isNullOrBlank()) {
            result.safeError("-1", "requestId is required", null)
            return
        }
        val loaded = loadedPresentations[requestId]
        // Reloading a stale NONE handle can display a different presentation.
        if (a["requiresDeactivatedPreload"] == true && loaded?.type != PLYPresentationType.DEACTIVATED) {
            result.safeError("ARG_INVALID", "display: the deactivated presentation handle expired; preload it again", null)
            return
        }
        val transition = parseTransition(a["transition"] as? Map<*, *>)
        val ctx: Context = activity ?: context

        // The Dart-side Future returned from `display()` resolves at DISMISS via the
        // `onDismissed` event. We MUST pass a real dismissal callback to display():
        // the native `dispatchDisplay`/DSL `display(...)` overloads do
        // `onDismissed = callback` for any non-null callback, which would CLOBBER the
        // builder-wired emitter with an empty lambda and silently drop the dismissal.
        // Passing the emitter directly makes the dismissal reach Dart on both the
        // success and error paths regardless of that clobbering.
        val onDismissed: (PLYPresentationOutcome) -> Unit = { outcome ->
            displayedPresentations.remove(requestId)
            displayCallbacks.remove(requestId)
            emit(eventEnvelope("onDismissed", requestId).apply {
                put("outcome", outcomeToMap(outcome))
            })
        }
        displayCallbacks[requestId] = onDismissed

        try {
            // A loaded presentation displays directly; otherwise display from the prepared.
            if (loaded != null) {
                loaded.display(ctx, transition, onDismissed)
            } else {
                val prepared = preparedRequests[requestId] ?: buildPrepared(a)
                // Dart does not await onLoaded here; the handle is for back().
                prepared.display(ctx, transition, { displayedPresentations[requestId] = it }, onDismissed)
            }
            result.safeSuccess(true)
        } catch (t: Throwable) {
            displayCallbacks.remove(requestId)
            result.safeError("-1", t.message ?: "display failed", t)
        }
    }

    private fun closePresentation(args: Map<String, Any?>?, result: Result) {
        // PAR-23: route the close through the per-presentation handle
        // (`PLYPresentationBase.Loaded.close()`) tracked by requestId, mirroring
        // iOS's structure, and fall back to closing everything only when there
        // is no handle to target. NOTE: in the pinned native Android SDK,
        // `Loaded.close()` currently delegates to `Purchasely.closeAllScreens()`
        // — so today this closes ALL screens regardless of the requestId (pinned
        // by a native-side test). It becomes scoped transparently, with no
        // change here, once the native SDK implements per-presentation close.
        val requestId = args?.get("requestId") as? String
        val loaded = requestId?.let { loadedPresentations[it] }
        if (loaded != null) {
            loaded.close()
        } else {
            Purchasely.closeAllScreens()
        }
        result.safeSuccess(true)
    }

    private fun back(args: Map<String, Any?>?, result: Result) {
        val requestId = args?.get("requestId") as? String
        val loaded = requestId?.let { displayedPresentations[it] ?: loadedPresentations[it] }
        loaded?.back()
        result.safeSuccess(true)
    }

    /** Native `Loaded.exposed()` on the handle kept from the preload; a missing handle is an argument error. */
    private fun exposed(args: Map<String, Any?>?, result: Result) {
        val requestId = args?.get("requestId") as? String
        val loaded = requestId?.let { loadedPresentations[it] }
        if (loaded == null) {
            result.safeError("ARG_INVALID", "exposed: no loaded presentation for this requestId, pass a presentation returned by preload()", null)
            return
        }
        loaded.exposed()
        result.safeSuccess(true)
    }

    /**
     * Resolves the native loaded presentation for a client-paywall notification.
     * The Dart map carries the `requestId` of the preload that produced the
     * presentation; the native handle cannot be rebuilt from the map, so we look
     * it up in the registry.
     */
    private fun clientPresentation(presentationMap: Map<*, *>?, method: String): PLYPresentationBase.Loaded? {
        val requestId = presentationMap?.get("requestId") as? String
        val loaded = requestId?.let { loadedPresentations[it] }
        if (loaded == null) {
            Log.w("PurchaselyFlutter", "$method: no loaded presentation found for this handle — pass the PLYPresentation returned by preload()")
        }
        return loaded
    }

    private fun clientPresentationDisplayed(presentationMap: Map<*, *>?) {
        val loaded = clientPresentation(presentationMap, "clientPresentationDisplayed") ?: return
        Purchasely.clientPresentationDisplayed(loaded)
    }

    private fun clientPresentationClosed(presentationMap: Map<*, *>?) {
        val loaded = clientPresentation(presentationMap, "clientPresentationClosed") ?: return
        Purchasely.clientPresentationClosed(loaded)
    }
    //endregion

    //region Default presentation dismiss handler
    private fun setDefaultPresentationDismissHandler(result: Result) {
        Purchasely.setDefaultPresentationDismissHandler { outcome: PLYPresentationOutcome ->
            emit(eventEnvelope("onDefaultPresentationDismissed", "").apply {
                put("outcome", outcomeToMap(outcome))
            })
        }
        result.safeSuccess(true)
    }

    private fun removeDefaultPresentationDismissHandler(result: Result) {
        // FLT-W-03 / PAR-11: the native SDK exposes no public "unregister" API
        // for the global dismiss handler, only `setDefaultPresentationDismissHandler`
        // (which replaces whatever is currently registered). Overwrite it with
        // a no-op so the native listener genuinely stops doing anything —
        // functionally equivalent to unregistering with the pinned API,
        // instead of relying solely on the Dart side discarding its own
        // reference while the native listener keeps firing internally.
        Purchasely.setDefaultPresentationDismissHandler { }
        result.safeSuccess(true)
    }
    //endregion

    //region Action interceptor
    private fun registerInterceptor(args: Map<String, Any?>?, result: Result) {
        val kindWire = args?.get("kind") as? String
        val kindKClass = actionKClassForWire(kindWire)
        if (kindKClass == null) {
            result.safeError("-1", "unknown action kind '$kindWire'", null)
            return
        }
        Purchasely.interceptAction(kindKClass.java, object : PLYActionInterceptorCallback {
            override fun onIntercept(
                info: PLYInterceptorInfo,
                action: PLYPresentationAction,
                completion: (PLYInterceptResult) -> Unit
            ) {
                val id = "ply_ic_${System.nanoTime()}"
                pendingInterceptors[id] = completion
                emit(
                    eventEnvelope("interceptorTriggered", id).apply {
                        put("kind", kindWire)
                        put("info", interceptorInfoToMap(info))
                        put("payload", actionPayloadToMap(action))
                    }
                )
            }
        })
        result.safeSuccess(true)
    }

    private fun removeInterceptor(args: Map<String, Any?>?, result: Result) {
        val kindWire = args?.get("kind") as? String
        val kindKClass = actionKClassForWire(kindWire)
        if (kindKClass != null) {
            Purchasely.removeActionInterceptor(kindKClass.java)
        }
        result.safeSuccess(true)
    }

    private fun removeAllInterceptors(result: Result) {
        Purchasely.removeAllActionInterceptors()
        result.safeSuccess(true)
    }

    private fun interceptorResolve(args: Map<String, Any?>?, result: Result) {
        val id = args?.get("invocationId") as? String
        val value = args?.get("result") as? String
        val ply = when (value) {
            "success" -> PLYInterceptResult.SUCCESS
            "failed" -> PLYInterceptResult.FAILED
            else -> PLYInterceptResult.NOT_HANDLED
        }
        val completion = id?.let { pendingInterceptors.remove(it) }
        activity?.runOnUiThread { completion?.invoke(ply) } ?: completion?.invoke(ply)
        result.safeSuccess(true)
    }

    private fun actionKClassForWire(value: String?): KClass<out PLYPresentationAction>? {
        val backendValue = when (value) {
            "close" -> "close"
            "close_all" -> "close_all"
            "login" -> "login"
            "navigate" -> "navigate"
            "purchase" -> "purchase"
            "restore" -> "restore"
            "open_presentation" -> "open_presentation"
            "open_placement" -> "open_placement"
            "promo_code" -> "promo_code"
            "web_checkout" -> "web_checkout"
            else -> return null
        }
        return PLYPresentationAction.fromValue(backendValue)
    }
    //endregion

    //region Event channel sink
    private fun emit(event: Map<String, Any?>) {
        emitPresentationEvent(event)
    }

    private fun eventEnvelope(event: String, requestId: String): MutableMap<String, Any?> =
        Companion.eventEnvelope(event, requestId)
    //endregion

    //region Presentation serializers
    private fun outcomeToMap(outcome: PLYPresentationOutcome): Map<String, Any?> =
        Companion.outcomeToMap(outcome)

    private fun errorToMap(error: Throwable): Map<String, Any?> {
        return mapOf(
            "code" to error.javaClass.simpleName,
            "message" to error.message,
        )
    }

    private fun interceptorInfoToMap(info: PLYInterceptorInfo): Map<String, Any?> {
        return mapOf(
            "contentId" to info.contentId,
            "presentation" to info.presentation?.let { presentationToMap(it) },
        )
    }

    private fun actionPayloadToMap(action: PLYPresentationAction): Map<String, Any?>? {
        return when (action) {
            is PLYPresentationAction.Navigate -> mapOf(
                "url" to action.url.toString(),
                "title" to action.title,
            )
            is PLYPresentationAction.Purchase -> mapOf(
                "plan" to mapOf(
                    "vendorId" to action.plan.vendorId,
                    "productId" to action.plan.getProductId(),
                    "basePlanId" to action.plan.basePlanId,
                ),
                "subscriptionOffer" to action.subscriptionOffer?.toMap(),
                "offer" to action.offer?.let { offer ->
                    mapOf(
                        "vendorId" to offer.vendorId,
                        "storeOfferId" to offer.storeOfferId,
                        "publicId" to offer.publicId,
                    )
                },
            )
            is PLYPresentationAction.Close -> mapOf("closeReason" to action.closeReason.value)
            is PLYPresentationAction.CloseAll -> mapOf("closeReason" to action.closeReason.value)
            is PLYPresentationAction.OpenPresentation -> mapOf(
                "presentationId" to action.presentationId,
            )
            is PLYPresentationAction.OpenPlacement -> mapOf(
                "placementId" to action.placementId,
            )
            is PLYPresentationAction.WebCheckout -> mapOf(
                "url" to action.url.toString(),
                "clientReferenceId" to action.clientReferenceId,
                "queryParameterKey" to action.queryParameterKey,
                "webCheckoutProvider" to action.webCheckoutProvider.name,
            )
            else -> null
        }
    }

    /**
     * Parses a Dart transition dimension `{ "type": "pixel"|"percentage", "value": <Double> }`
     * into a native [PLYTransitionDimension]. Returns `null` (→ surface default / hug) when
     * absent or malformed.
     */
    private fun parseDimension(raw: Any?): PLYTransitionDimension? {
        val map = raw as? Map<*, *> ?: return null
        val value = (map["value"] as? Number)?.toFloat() ?: return null
        val type = if (map["type"] as? String == "pixel") {
            PLYDimensionType.PIXEL
        } else {
            PLYDimensionType.PERCENTAGE
        }
        return PLYTransitionDimension(type, value)
    }

    private fun parseTransition(map: Map<*, *>?): PLYTransition? {
        if (map == null) return null
        val type = when (map["type"] as? String) {
            "fullScreen" -> PLYTransitionType.FULLSCREEN
            "push" -> PLYTransitionType.PUSH
            "modal" -> PLYTransitionType.MODAL
            "drawer" -> PLYTransitionType.DRAWER
            "popin" -> PLYTransitionType.POPIN
            "inlinePaywall" -> PLYTransitionType.INLINE_PAYWALL
            else -> return null
        }
        val dismissible = map["dismissible"] as? Boolean ?: true
        // v6 models drawer/popin size as PLYTransitionDimension (width is popin-only,
        // height drives drawer + popin). The legacy `heightPercentage` constructor arg
        // is deprecated and intentionally not set.
        val width = parseDimension(map["width"])
        val height = parseDimension(map["height"])
        // drawer/popin background override (`{ light, dark }` hex strings).
        // Only materialize Colors when at least one value is present — an
        // empty map must not override native defaults (mirrors iOS, whose
        // parseColors returns nil when both are absent).
        val backgroundColors = (map["backgroundColors"] as? Map<*, *>)?.let { colors ->
            val light = (colors["light"] as? String)?.takeIf { it.isNotBlank() }
            val dark = (colors["dark"] as? String)?.takeIf { it.isNotBlank() }
            if (light == null && dark == null) null
            else Colors(light = light, dark = dark)
        }
        return PLYTransition(
            type = type,
            width = width,
            height = height,
            backgroundColors = backgroundColors,
            dismissible = dismissible,
        )
    }

    private fun tryParseHexColor(hex: String): Int? {
        return try {
            val cleaned = hex.trim().removePrefix("#")
            val full = if (cleaned.length == 6) "FF$cleaned" else cleaned
            full.toLong(16).toInt()
        } catch (_: Throwable) {
            null
        }
    }
    //endregion

    //region Purchasely
    private fun restoreAllProducts(result: Result) {
        Purchasely.restoreAllProducts(
            onSuccess = {
                result.safeSuccess(true)
            },
            onError = { error ->
                error?.let {
                    result.safeError("-1", it.message, it)
                } ?: let {
                    result.safeError("-1", "Unknown error", null)
                }
            }
        )
    }

    private fun silentRestoreAllProducts(result: Result) {
        Purchasely.silentRestoreAllProducts(
            onSuccess = {
                result.safeSuccess(true)
            },
            onError = { error ->
                error?.let {
                    result.safeError("-1", it.message, it)
                } ?: let {
                    result.safeError("-1", "Unknown error", null)
                }
            }
        )
    }

    private fun purchaseWithPlanVendorId(planVendorId: String?, offerId: String?, contentId: String?, result: Result) {
        launch {
            try {
                val plan = Purchasely.plan(planVendorId ?: "")
                val offer = plan?.promoOffers?.firstOrNull { it.vendorId == offerId }
                if(plan != null && activity != null) {
                    Purchasely.purchase(activity!!, plan, offer, contentId,
                        onSuccess = {
                            result.safeSuccess(it?.toMap())
                        },
                        onError = { error ->
                            error?.let {
                                result.safeError("-1", it.message, it)
                            } ?: let {
                                result.safeError("-1", "Unknown error", null)
                            }
                        }
                    )
                } else {
                    result.safeError("-1","plan $planVendorId not found", null)
                }
            } catch (e: Exception) {
                result.safeError("-1", e.message, e)
            }
        }
    }

    private fun getAnonymousUserId() : String = Purchasely.anonymousUserId

    private fun isAnonymous() : Boolean = Purchasely.isAnonymous()

    private fun userLogin(userId: String, result: Result) {
        Purchasely.userLogin(userId) { refresh -> result.safeSuccess(refresh) }
    }

    private fun userLogout(clearUserAttributes: Boolean) {
        Purchasely.userLogout(clearUserAttributes)
    }

    private fun setLogLevel(raw: Any?) {
        // PAR-27: the wire contract is `.name` (String) everywhere, same as
        // `start()` — reuse the same tolerant parser (`logLevelFrom`) instead
        // of an Int-only cast that would throw ClassCastException on a String
        // payload.
        Purchasely.logLevel = logLevelFrom(raw)
    }

    private fun allowDeeplink(allowDeeplink: Boolean?) {
        Purchasely.allowDeeplink = allowDeeplink ?: true
    }

    private fun allowCampaigns(allowCampaigns: Boolean?) {
        Purchasely.allowCampaigns = allowCampaigns ?: true
    }

    private fun synchronize(result: Result) {
        // v6 exposes onSuccess/onError callbacks on synchronize(). The Dart
        // `Purchasely.synchronize()` Future now resolves once the receipt
        // synchronisation completes (and errors via PlatformException) instead
        // of the old fire-and-forget behaviour.
        Purchasely.synchronize(
            onSuccess = { result.safeSuccess(true) },
            onError = { error ->
                if (error == null) {
                    // A null PLYError means the receipt is still PENDING (deferred
                    // purchase awaiting backend validation) — a normal state, not
                    // a failure. Resolve `false` ("not completed yet") instead of
                    // throwing a PlatformException at the Dart caller.
                    result.safeSuccess(false)
                } else {
                    result.safeError("-1", error.message ?: "Synchronization failed", error)
                }
            }
        )
    }

    private suspend fun productWithIdentifier(vendorId: String?) : PLYProduct? {
        return Purchasely.product(vendorId ?: "")
    }

    private suspend fun planWithIdentifier(vendorId: String?) : PLYPlan? {
        return Purchasely.plan(vendorId ?: "")
    }

    private suspend fun allProducts(result: Result) {
        try {
            val products = Purchasely.allProducts()
            result.safeSuccess(offMain { ArrayList(products.map { productToMap(it) }) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            result.safeError("-1", e.message, e)
        }
    }

    private fun handleDeeplink(deeplink: String?, result: Result) {
        if (deeplink == null) {
            result.safeError("-1", "Deeplink must not be null", null)
            return
        }
        val uri = Uri.parse(deeplink)
        result.safeSuccess(Purchasely.handleDeeplink(uri, activity))
    }

    private suspend fun userSubscriptions(invalidateCache: Boolean, result: Result) {
        try {
            val subscriptions = Purchasely.userSubscriptions(invalidateCache)
            result.safeSuccess(offMain { transformSubscriptionsToList(subscriptions) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            result.safeError("-1", e.message, e)
        }
    }

    private suspend fun userSubscriptionsHistory(invalidateCache: Boolean, result: Result) {
        try {
            val subscriptions = Purchasely.userSubscriptionsHistory(invalidateCache)
            result.safeSuccess(offMain { transformSubscriptionsToList(subscriptions) })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            result.safeError("-1", e.message, e)
        }
    }

    /**
     * Runs a model conversion off Main; the caller then answers on Main. `PLYPlan.toMap()`
     * formats prices and durations (ICU, a Context per call), so a list of plans is too
     * slow for Main.
     */
    private suspend fun <T> offMain(block: () -> T): T = withContext(Dispatchers.Default) { block() }

    private fun transformSubscriptionsToList(subscriptions: List<PLYSubscriptionData>): ArrayList<MutableMap<String, Any?>> {
        return ArrayList(subscriptions.map { transformSubscriptionToMap(it) })
    }

    private fun setThemeMode(mode: Int?) {
        if(mode == null) return

        Purchasely.setThemeMode(PLYThemeMode.values()[mode])
    }

    private fun setAttribute(attribute: Int?, value: String?) {
        if(attribute == null || value == null) return

        val attributeKey = when (attribute) {
            FlutterPLYAttribute.firebase_app_instance_id.ordinal -> Attribute.FIREBASE_APP_INSTANCE_ID
            FlutterPLYAttribute.airship_channel_id.ordinal -> Attribute.AIRSHIP_CHANNEL_ID
            FlutterPLYAttribute.airship_user_id.ordinal -> Attribute.AIRSHIP_USER_ID
            FlutterPLYAttribute.batch_installation_id.ordinal -> Attribute.BATCH_INSTALLATION_ID
            FlutterPLYAttribute.adjust_id.ordinal -> Attribute.ADJUST_ID
            FlutterPLYAttribute.appsflyer_id.ordinal -> Attribute.APPSFLYER_ID
            FlutterPLYAttribute.mixpanel_distinct_id.ordinal -> Attribute.MIXPANEL_DISTINCT_ID
            FlutterPLYAttribute.clever_tap_id.ordinal -> Attribute.CLEVER_TAP_ID
            FlutterPLYAttribute.sendinblueUserEmail.ordinal -> Attribute.SENDINBLUE_USER_EMAIL
            FlutterPLYAttribute.iterableUserEmail.ordinal -> Attribute.ITERABLE_USER_EMAIL
            FlutterPLYAttribute.iterableUserId.ordinal -> Attribute.ITERABLE_USER_ID
            FlutterPLYAttribute.atInternetIdClient.ordinal -> Attribute.AT_INTERNET_ID_CLIENT
            FlutterPLYAttribute.mParticleUserId.ordinal -> Attribute.MPARTICLE_USER_ID
            FlutterPLYAttribute.customerioUserId.ordinal -> Attribute.CUSTOMERIO_USER_ID
            FlutterPLYAttribute.customerioUserEmail.ordinal -> Attribute.CUSTOMERIO_USER_EMAIL
            FlutterPLYAttribute.branchUserDeveloperIdentity.ordinal -> Attribute.BRANCH_USER_DEVELOPER_IDENTITY
            FlutterPLYAttribute.amplitudeUserId.ordinal -> Attribute.AMPLITUDE_USER_ID
            FlutterPLYAttribute.amplitudeDeviceId.ordinal -> Attribute.AMPLITUDE_DEVICE_ID
            FlutterPLYAttribute.moengageUniqueId.ordinal -> Attribute.MOENGAGE_UNIQUE_ID
            FlutterPLYAttribute.oneSignalExternalId.ordinal -> Attribute.ONESIGNAL_EXTERNAL_ID
            FlutterPLYAttribute.batchCustomUserId.ordinal -> Attribute.BATCH_CUSTOM_USER_ID
            FlutterPLYAttribute.oneSignalUserId.ordinal -> Attribute.ONESIGNAL_USER_ID
            FlutterPLYAttribute.pianoVisitorId.ordinal -> Attribute.PIANO_VISITOR_ID
            else -> null
        }

        attributeKey?.let {
            Purchasely.setAttribute(attribute = it, value = value)
        }
    }

    fun setUserAttributeWithString(key: String, value: String, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.setUserAttribute(key, value, processingLegalBasis)
    }

    fun setUserAttributeWithInt(key: String, value: Int, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.setUserAttribute(key, value, processingLegalBasis)
    }

    fun setUserAttributeWithDouble(key: String, value: Double, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.setUserAttribute(key, value, processingLegalBasis)
    }

    fun setUserAttributeWithBoolean(key: String, value: Boolean, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.setUserAttribute(key, value, processingLegalBasis)
    }

    fun setUserAttributeWithStringArray(key: String, value: List<String>, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.setUserAttribute(key, value.toTypedArray(), processingLegalBasis)
    }

    fun setUserAttributeWithIntArray(key: String, value: List<Int>, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.setUserAttribute(key, value.toTypedArray(), processingLegalBasis)
    }

    fun setUserAttributeWithDoubleArray(key: String, value: List<Double>, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.setUserAttribute(key, value.toTypedArray(), processingLegalBasis)
    }

    fun setUserAttributeWithBooleanArray(key: String, value: List<Boolean>, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.setUserAttribute(key, value.toTypedArray(), processingLegalBasis)
    }

    fun setUserAttributeWithDate(key: String, value: String, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Log.d("Attribute", value)
        val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSX", Locale.getDefault())
        } else {
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.getDefault())
        }
        format.timeZone = TimeZone.getTimeZone("GMT")
        val calendar = Calendar.getInstance()
        try {
            format.parse(value)?.let {
                calendar.time = it
            }
            Log.d("Attribute", calendar.time.toString())
            Purchasely.setUserAttribute(key, calendar.time, processingLegalBasis)
        } catch (e: Exception) {
            Log.e("Purchasely", "Cannot save date attribute $key", e)
        }
    }

    private fun incrementUserAttribute(key: String, value: Int, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.incrementUserAttribute(key, value, processingLegalBasis)
    }

    private fun decrementUserAttribute(key: String, value: Int, processingLegalBasis: PLYDataProcessingLegalBasis) {
        Purchasely.decrementUserAttribute(key, value, processingLegalBasis)
    }

    private fun processingLegalBasisFrom(string: String?): PLYDataProcessingLegalBasis {
        return when (string) {
            "ESSENTIAL" -> PLYDataProcessingLegalBasis.ESSENTIAL
            else -> PLYDataProcessingLegalBasis.OPTIONAL
        }
    }

    fun userAttribute(key: String, result: Result) {
        val value = getUserAttributeValueForFlutter(Purchasely.userAttribute(key))
        result.safeSuccess(value)
    }

    fun userAttributes(result: Result) {
        val map = Purchasely.userAttributes()
        result.safeSuccess(
            map.mapValues {
                getUserAttributeValueForFlutter(it.value)
            }
        )
    }

    private fun getUserAttributeValueForFlutter(value: Any?): Any? {
        return when (value) {
            is Date -> {
                val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSX", Locale.getDefault())
                } else {
                    SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.getDefault())
                }
                format.timeZone = TimeZone.getTimeZone("GMT")
                try {
                    format.format(value)
                } catch (e: Exception) {
                    ""
                }
            }
            //awful but to keep same precision so 1.2f = 1.2 double and not 1.20000056
            is Float -> value.toString().toDouble()
            is Array<*> -> {
                when {
                    value.isArrayOf<String>() -> value.toList()
                    value.isArrayOf<Int>() -> value.toList()
                    value.isArrayOf<Double>() -> value.toList()
                    value.isArrayOf<Float>() -> value.map { it.toString().toDouble() }.toList()
                    value.isArrayOf<Boolean>() -> value.toList()
                    else -> value
                }
            }
            // The SDK gives some built-in attributes as JSON, which the Flutter codec cannot encode.
            is JsonNull -> null
            is JsonPrimitive ->
                if (value.isString) value.content
                else value.booleanOrNull ?: value.longOrNull ?: value.doubleOrNull
            is List<*> -> value.map { getUserAttributeValueForFlutter(it) }
            is Map<*, *> -> value.mapValues { getUserAttributeValueForFlutter(it.value) }
            else -> value
        }
    }

    fun clearUserAttribute(key: String) {
        Purchasely.clearUserAttribute(key)
    }

    fun clearUserAttributes() {
        Purchasely.clearUserAttributes()
    }

    fun clearBuiltInAttributes() {
        Purchasely.clearBuiltInAttributes()
    }

    private fun getBuiltInAttributes(result: Result) {
        val map = Purchasely.getBuiltInAttributes()
        result.safeSuccess(
            map.mapValues {
                getUserAttributeValueForFlutter(it.value)
            }
        )
    }

    private fun getBuiltInAttribute(key: String, result: Result) {
        val value = getUserAttributeValueForFlutter(Purchasely.getBuiltInAttribute(key))
        result.safeSuccess(value)
    }

    fun setLanguage(language: String?) {
        Purchasely.language = try {
            if(language != null) Locale(language) else Locale.getDefault()
        } catch (e: Exception) {
            Locale.getDefault()
        }
    }

    private suspend fun isEligibleForIntroOffer(planVendorId: String) : Boolean {
        return try {
            val plan = Purchasely.plan(planVendorId)
            if(plan != null) {
                plan.isEligibleToOffer(null)
            } else {
                Log.e("Purchasely", "plan $planVendorId not found")
                false
            }
        } catch (e: Exception) {
            Log.e("Purchasely", e.message, e)
            false
        }
    }

    fun setDynamicOffering(reference: String, planVendorId: String, offerId: String?, result: Result) {
        Purchasely.setDynamicOffering(reference, planVendorId, offerId) {
            result.safeSuccess(it)
        }
    }

    fun getDynamicOfferings(result: Result) {
        Purchasely.getDynamicOfferings { offerings ->
            val list = ArrayList<Map<String,String>>()
            for (offering in offerings) {
                val map = mutableMapOf<String, String>()
                map["reference"] = offering.reference
                map["planVendorId"] = offering.planId
                if (offering.offerId != null) map["offerVendorId"] = offering.offerId!!
                list.add(map.toMap())
            }
            result.safeSuccess(list)
        }
    }

    fun removeDynamicOffering(reference: String) {
        Purchasely.removeDynamicOffering(reference)
    }

    fun clearDynamicOfferings() {
        Purchasely.clearDynamicOfferings()
    }

    private fun revokeDataProcessingConsent(purposes: List<String>) {
        val mappedPurposes = purposes.mapNotNull {
            when (it) {
                "ANALYTICS" -> PLYDataProcessingPurpose.Analytics
                "IDENTIFIED_ANALYTICS" -> PLYDataProcessingPurpose.IdentifiedAnalytics
                "CAMPAIGNS" -> PLYDataProcessingPurpose.Campaigns
                "PERSONALIZATION" -> PLYDataProcessingPurpose.Personalization
                "THIRD_PARTY_INTEGRATIONS" -> PLYDataProcessingPurpose.ThirdPartyIntegrations
                "ALL_NON_ESSENTIALS" -> PLYDataProcessingPurpose.AllNonEssentials
                "SUPPORT_INVESTIGATION" -> PLYDataProcessingPurpose.SupportInvestigation
                else -> null // Ignore any unrecognized strings
            }
        }.toSet()
        Purchasely.revokeDataProcessingConsent(mappedPurposes)
    }

    //endregion

    private fun getStoresInstances(stores: List<String>?): ArrayList<Store> {
        val result = ArrayList<Store>()
        stores.orEmpty().forEach { store ->
            val className = when (store.lowercase(Locale.US)) {
                "google" -> "io.purchasely.google.GoogleStore"
                "huawei" -> "io.purchasely.huawei.HuaweiStore"
                "amazon" -> "io.purchasely.amazon.AmazonStore"
                else -> null
            }
            if (className != null) {
                try {
                    result.add(Class.forName(className).getDeclaredConstructor().newInstance() as Store)
                } catch (e: Exception) {
                    Log.e("Purchasely", "$store Store not found: ${e.message}", e)
                }
            }
        }
        return result
    }

    override fun onAttachedToActivity(binding: ActivityPluginBinding) {
        activity = binding.activity
    }

    override fun onDetachedFromActivityForConfigChanges() {
        activity = null
    }

    override fun onReattachedToActivityForConfigChanges(binding: ActivityPluginBinding) {
        activity = binding.activity
    }

    override fun onDetachedFromActivity() {
        activity = null
    }

    private val job = SupervisorJob()
    override val coroutineContext = job + Dispatchers.Main

    private fun setCustomScreenProvider(args: Map<String, Any?>?, result: Result) {
        val entrypoint = args?.get("entrypoint") as? String
        if (entrypoint.isNullOrBlank()) {
            result.safeError("ARG_INVALID", "setCustomScreenProvider: entrypoint cannot be blank", null)
            return
        }
        val libraryUri = args["libraryUri"] as? String
        Purchasely.setCustomScreenProvider(object : PLYCustomScreenProvider {
            override fun onCustomScreenRequested(presentation: PLYPresentationBase.Loaded): PLYCustomScreen {
                val customScreenId = "ply_cs_${UUID.randomUUID()}"
                customScreenPresentations[customScreenId] = presentation
                return PLYCustomScreen.Fragment(
                    PurchaselyCustomScreenFragment.newInstance(customScreenId, entrypoint, libraryUri)
                )
            }
        })
        result.safeSuccess(true)
    }

    private fun Result.safeSuccess(map: Map<String, Any?>) {
        try {
            this.success(map)
        } catch (e: Throwable) {
            PLYLogger.e("Callback cannot be called: " + e.message, e)
        }
    }

    private fun Result.safeSuccess(value: Any?) {
        try {
            this.success(value)
        } catch (e: Throwable) {
            PLYLogger.e("Callback cannot be called: " + e.message, e)
        }
    }

    private fun Result.safeSuccess(list: ArrayList<MutableMap<String, Any?>>) {
        try {
            this.success(list)
        } catch (e: Throwable) {
            PLYLogger.e("Callback cannot be called: " + e.message, e)
        }
    }

    private fun Result.safeError(errorCode: String, message: String?, e: Throwable?) {
        try {
            this.error(errorCode, message, e)
        } catch (e: Throwable) {
            PLYLogger.e("Callback cannot be called: " + e.message, e)
        }
    }

    companion object {
        private const val PRESENTATION_EVENTS_CHANNEL = "purchasely-presentation-events"
        private const val WEB_REDEMPTION_CHANNEL = "purchasely-web-redemption"
        private const val FORM_CHANNEL = "purchasely-forms"
        private const val USER_SUBSCRIPTION_STATUS_CHANNEL = "purchasely-user-subscription-status"

        private lateinit var channel : MethodChannel

        // The live presentation-events sink shared by the full-screen path and the
        // inline NativeView, plus a main-thread handler to post onto it. The inline
        // view emits its onDismissed envelope through `emitPresentationEvent` so it
        // is byte-for-byte identical to the full-screen path.
        @Volatile
        private var activePresentationSink: EventChannel.EventSink? = null
        private val presentationHandler = Handler(Looper.getMainLooper())

        // Prepared/loaded presentations keyed by Dart requestId. They are retained after
        // dismissal so a Dart Presentation handle can be displayed again and so the inline
        // platform view can resolve a preloaded requestId. There is no native dispose API,
        // so the prepared registry is FIFO-capped (mirrors iOS): evicting the eldest is
        // safe because a Dart re-display resends the full original source — an evicted
        // request is rebuilt identically from the display args.
        private const val REQUEST_RETENTION_CAP = 64
        val preparedRequests: MutableMap<String, PLYPresentationBase.Prepared> =
            Collections.synchronizedMap(
                object : LinkedHashMap<String, PLYPresentationBase.Prepared>() {
                    override fun removeEldestEntry(
                        eldest: MutableMap.MutableEntry<String, PLYPresentationBase.Prepared>?
                    ) = size > REQUEST_RETENTION_CAP
                }
            )
        val loadedPresentations = ConcurrentHashMap<String, PLYPresentationBase.Loaded>()

        const val CUSTOM_SCREEN_CHANNEL = "purchasely-custom-screen"

        /** The plugin of the app's engine. A Custom Screen engine forwards its `purchasely` calls to it. */
        @Volatile
        private var appPlugin: PurchaselyFlutterPlugin? = null

        /** True while a Custom Screen engine registers its plugins (main thread, synchronous). */
        private var attachingCustomScreenEngine = false

        /**
         * Runs [create], which builds a Custom Screen engine. The engine registers the app's
         * plugins; this plugin attaches to it as a forwarder only.
         */
        fun <T> createCustomScreenEngine(create: () -> T): T {
            attachingCustomScreenEngine = true
            try {
                return create()
            } finally {
                attachingCustomScreenEngine = false
            }
        }

        /**
         * Handles a `purchasely` call of a Custom Screen engine with the app's plugin, so a
         * Custom Screen can call the SDK (`userLogin`, `setUserAttribute`, ...). Event
         * channels (listeners) stay on the app's engine.
         */
        fun forwardCustomScreenSdkCall(call: MethodCall, result: Result) {
            appPlugin?.onMethodCall(call, result) ?: result.notImplemented()
        }

        /** Presentations of the Custom Screens on display, by the id their engine runs with. */
        private val customScreenPresentations = ConcurrentHashMap<String, PLYPresentationBase.Loaded>()

        fun releaseCustomScreen(customScreenId: String) {
            customScreenPresentations.remove(customScreenId)
        }

        /** Handles the calls of a Custom Screen engine, on the main thread. */
        fun handleCustomScreenCall(call: MethodCall, result: Result) {
            val customScreenId = call.argument<String>("customScreenId")
            val presentation = customScreenId?.let { customScreenPresentations[it] }
            if (presentation == null) {
                Log.w("Purchasely", "[Purchasely] ${call.method} ignored: no Custom Screen $customScreenId")
                result.success(null)
                return
            }
            when (call.method) {
                "getPresentation" -> {
                    result.success(presentationToMap(presentation) + ("customScreenId" to customScreenId))
                    return
                }
                "executeConnection" -> {
                    val connectionId = call.argument<String>("connectionId")
                    val connection = connectionId?.let { id -> presentation.connections.firstOrNull { it.id == id } }
                    if (connectionId != null && connection == null) {
                        Log.w("Purchasely", "[Purchasely] executeConnection ignored: no connection $connectionId on ${presentation.screenId}")
                    } else {
                        presentation.execute(connection)
                    }
                }
                "back" -> presentation.back()
                "close" -> presentation.close()
                else -> {
                    result.notImplemented()
                    return
                }
            }
            result.success(null)
        }
        val displayCallbacks = ConcurrentHashMap<String, (PLYPresentationOutcome) -> Unit>()
        private val inlineExposureHandles = LinkedHashMap<String, PLYPresentationBase.Loaded>()

        /** Keeps recent deactivated inline handles eligible for explicit exposure. */
        internal fun retainInlineExposureHandle(requestId: String, presentation: PLYPresentationBase.Loaded) {
            synchronized(inlineExposureHandles) {
                if (loadedPresentations[requestId] !== presentation) return
                inlineExposureHandles.remove(requestId)
                inlineExposureHandles[requestId] = presentation
                if (inlineExposureHandles.size > REQUEST_RETENTION_CAP) {
                    val entries = inlineExposureHandles.entries.iterator()
                    val eldest = entries.next()
                    // Loaded uses identity equality. Leave a newer preload for the same ID alone.
                    loadedPresentations.remove(eldest.key, eldest.value)
                    entries.remove()
                }
            }
        }

        /**
         * Posts a presentation lifecycle envelope onto the shared
         * `purchasely-presentation-events` sink. Used by the inline NativeView so
         * the embedded path surfaces the same `{ event, requestId, outcome }`
         * envelopes as the full-screen path.
         */
        fun emitPresentationEvent(event: Map<String, Any?>) {
            presentationHandler.post {
                activePresentationSink?.success(event)
            }
        }

        /** Builds the base `{ event, requestId }` envelope shared by all callers. */
        fun eventEnvelope(event: String, requestId: String): MutableMap<String, Any?> {
            return mutableMapOf<String, Any?>(
                "event" to event,
                "requestId" to requestId,
            )
        }

        /**
         * Serializes a presentation outcome to the wire shape consumed by the Dart
         * façade. Shared by the full-screen and inline paths so both are identical.
         */
        fun outcomeToMap(outcome: PLYPresentationOutcome): Map<String, Any?> {
            return mapOf(
                "presentation" to outcome.presentation?.let { presentationToMap(it) },
                "purchaseResult" to outcome.purchaseResult?.name?.lowercase(),
                // Serialize the full PLYPlan (same shape as products/plans elsewhere)
                // so the Dart side parses it into a fully-typed PLYPlan via plyPlanFromMap.
                "plan" to outcome.plan?.let { transformPlanToMap(it) },
                "closeReason" to outcome.closeReason?.value,
                "error" to outcome.error?.let { errorToMap(it) },
            )
        }

        internal fun presentationToMap(p: PLYPresentationBase.Loaded): Map<String, Any?> {
            return mapOf(
                "screenId" to p.screenId,
                "placementId" to p.placementId,
                "contentId" to p.contentId,
                "audienceId" to p.audienceId,
                "abTestId" to p.abTestId,
                "abTestVariantId" to p.abTestVariantId,
                "campaignId" to p.campaignId,
                "flowId" to p.flowId,
                "language" to p.language,
                "type" to p.type.ordinal,
                "height" to p.height,
                "plans" to p.plans.map { plan -> presentationPlanToMap(plan) },
                "connections" to p.connections.map { mapOf("id" to it.id) },
            )
        }

        private fun presentationPlanToMap(plan: PLYPresentationPlan): Map<String, Any?> {
            return mapOf(
                "planVendorId" to plan.planVendorId,
                "storeProductId" to plan.storeProductId,
                "basePlanId" to plan.basePlanId,
                "offerId" to plan.storeOfferId,
            )
        }

        private fun errorToMap(error: PLYError): Map<String, Any?> {
            return mapOf(
                "code" to "PLYError",
                "message" to error.message,
            )
        }

        // Pending interceptor invocations awaiting Dart resolution, keyed by the
        // invocation id (`ply_ic_<nanos>`) sent to Dart so `interceptorResolve`
        // can route to the right SDK completion.
        val pendingInterceptors = ConcurrentHashMap<String, (PLYInterceptResult) -> Unit>()

        /** `{formId, values, presentation (or null)}`. */
        internal fun formSubmissionToMap(
            formId: String,
            values: Map<String, Any>,
            presentation: PLYPresentationBase.Loaded?,
        ): Map<String, Any?> = mapOf(
            "formId" to formId,
            "values" to values,
            "presentation" to presentation?.let { presentationToMap(it) },
        )

        /** `{isActive, reason (enum name or null), subscription (same map as userSubscriptions, or null)}`. */
        internal fun userSubscriptionStatusToMap(status: PLYUserSubscriptionStatus): Map<String, Any?> = mapOf(
            "isActive" to status.isActive,
            "reason" to status.reason?.name,
            "subscription" to status.subscription?.let { transformSubscriptionToMap(it) },
        )

        /**
         * Maps one [PLYSubscriptionData] to the Dart `PLYSubscription` shape.
         *
         * Shared by `userSubscriptions`, `userSubscriptionsHistory` and the web redemption
         * listener, whose `context.subscription` is the same type, so the three report one
         * subscription shape. `product.plans` is keyed by plan name because the Dart parser
         * reads it as a map, not as a list.
         */
        internal fun transformSubscriptionToMap(data: PLYSubscriptionData): MutableMap<String, Any?> {
            return data.data.toMap().toMutableMap().apply {
                // Exhaustive on purpose, and `when` on the enum without an `else` is what
                // keeps it that way: a new StoreType then fails to COMPILE here instead of
                // silently falling into a null the Dart side reads as `none`. That is how
                // STRIPE (then WEB_CHECKOUT_STRIPE) was dropped — the very source a Web2App redemption
                // grants. `null` stays only for NONE, which Dart maps to its own `none`.
                //
                // The ordinals are the wire contract and both natives agree on them:
                // APPLE 0, GOOGLE 1, AMAZON 2, HUAWEI 3, STRIPE 4, NONE 5 —
                // same order as Dart's PLYSubscriptionSource.
                this["subscriptionSource"] = when(data.data.storeType) {
                    StoreType.APPLE_APP_STORE -> StoreType.APPLE_APP_STORE.ordinal
                    StoreType.GOOGLE_PLAY_STORE -> StoreType.GOOGLE_PLAY_STORE.ordinal
                    StoreType.AMAZON_APP_STORE -> StoreType.AMAZON_APP_STORE.ordinal
                    StoreType.HUAWEI_APP_GALLERY -> StoreType.HUAWEI_APP_GALLERY.ordinal
                    StoreType.STRIPE -> StoreType.STRIPE.ordinal
                    StoreType.NONE -> StoreType.NONE.ordinal
                    null -> null
                }

                val plans = data.product.plans.map { it to transformPlanToMap(it) }
                // The SDK gives the subscribed plan as one of product.plans: convert it once.
                this["plan"] = plans.firstOrNull { it.first === data.plan }?.second
                    ?: transformPlanToMap(data.plan)
                this["product"] = productToMap(data.product, plans)
                remove("subscription_status") //TODO add in a future version after checking with iOS
            }
        }

        /** The product with its plans keyed by name, because the Dart parser reads a map. */
        private fun productToMap(
            product: PLYProduct,
            plans: List<Pair<PLYPlan, Map<String, Any?>>> = product.plans.map { it to transformPlanToMap(it) },
        ): MutableMap<String, Any?> {
            return product.toMap().toMutableMap().apply {
                val byName = HashMap<String?, Any>()
                plans.forEach { (plan, map) -> byName[plan.name] = map }
                this["plans"] = byName
            }
        }

        private fun transformPlanToMap(plan: PLYPlan?): Map<String, Any?> {
            if(plan == null) return emptyMap()

            return plan.toMap().toMutableMap().apply {
                this["type"] = when(plan.type) {
                    DistributionType.RENEWING_SUBSCRIPTION -> DistributionType.RENEWING_SUBSCRIPTION.ordinal
                    DistributionType.NON_RENEWING_SUBSCRIPTION -> DistributionType.NON_RENEWING_SUBSCRIPTION.ordinal
                    DistributionType.CONSUMABLE -> DistributionType.CONSUMABLE.ordinal
                    DistributionType.NON_CONSUMABLE -> DistributionType.NON_CONSUMABLE.ordinal
                    DistributionType.UNKNOWN -> DistributionType.UNKNOWN.ordinal
                    else -> null
                }
            }
        }

        // WARNING: This enum must be strictly identical (same case names, same
        // order) to purchasely_flutter.PLYAttribute (Dart) and
        // FlutterPLYAttribute (iOS, SwiftPurchaselyFlutterPlugin.swift). All 3
        // bridges map by case *name* to the native `Attribute`/`Purchasely.PLYAttribute`,
        // never by raw ordinal — the two native SDKs' own attribute enums are
        // NOT ordinal-aligned with each other (iOS has `oneSignalPlayerId` at a
        // different position; Android has no such case at all), so an
        // ordinal-based bridge mapping would silently cross-wire attributes.
        // Add new cases here, in purchasely_flutter.dart's PLYAttribute enum,
        // and in SwiftPurchaselyFlutterPlugin.swift's FlutterPLYAttribute in
        // lockstep.
        enum class FlutterPLYAttribute {
            firebase_app_instance_id,
            airship_channel_id,
            airship_user_id,
            batch_installation_id,
            adjust_id,
            appsflyer_id,
            mixpanel_distinct_id,
            clever_tap_id,
            sendinblueUserEmail,
            iterableUserEmail,
            iterableUserId,
            atInternetIdClient,
            mParticleUserId,
            customerioUserId,
            customerioUserEmail,
            branchUserDeveloperIdentity,
            amplitudeUserId,
            amplitudeDeviceId,
            moengageUniqueId,
            oneSignalExternalId,
            batchCustomUserId,
            oneSignalUserId,
            pianoVisitorId,
        }
    }
}

/**
 * `UUID.fromString` is lenient and accepts a short form like `"1-2-3-4-5"` that iOS's
 * `NSUUID` refuses; the round-trip check makes both platforms agree on "canonical".
 * Pure — the caller logs the refusal.
 */
internal fun parseCanonicalUuid(value: String?): UUID? {
    if (value == null) return null
    val parsed = try {
        UUID.fromString(value)
    } catch (e: IllegalArgumentException) {
        return null
    }
    return if (parsed.toString().equals(value, ignoreCase = true)) parsed else null
}

/**
 * The same 5 keys on both branches, so the Dart shape never changes: a `Failure` still
 * reports `replay = false` and `context = null`. `context` and `context.subscription` stay
 * separately nullable.
 */
internal fun webRedemptionResultToMap(result: PLYWebRedemptionResult): Map<String, Any?> = when (result) {
    is PLYWebRedemptionResult.Success -> mapOf(
        "isSuccess" to true,
        "context" to result.context?.let { context ->
            mapOf("subscription" to context.subscription?.let {
                PurchaselyFlutterPlugin.transformSubscriptionToMap(it)
            })
        },
        "replay" to result.replay,
        "errorCode" to null,
        "errorMessage" to null,
    )
    is PLYWebRedemptionResult.Failure -> mapOf(
        "isSuccess" to false,
        "context" to null,
        "replay" to false,
        "errorCode" to result.errorCode,
        "errorMessage" to result.errorMessage,
    )
}

/**
 * What the `proxy` start option asks the native builder to do.
 *
 * Three states, and collapsing any two of them is a defect: treating an absent key as null
 * turns every start into an implicit clear, and treating null as absent makes an explicit
 * clear silently do nothing.
 */
internal sealed class ProxyDecision {
    /** No `proxy` key: `proxy()` was never called, so leave the current setting untouched. */
    object Untouched : ProxyDecision()

    /** `proxy` present: call `proxy(api)`. A null [api] clears it, back to `api.purchasely.io`. */
    data class Apply(val api: String?) : ProxyDecision()

    /**
     * `proxy` present but not a string the bridge can forward. Log and SKIP — never pass null,
     * because null means *clear* on the native builder, so a typo would silently disable a
     * proxy the app explicitly asked for.
     */
    data class Invalid(val raw: Any?) : ProxyDecision()
}

/**
 * Reads the three `proxy` states out of the `start` argument map.
 *
 * `containsKey` is the only thing that separates "never called" from "cleared": the Flutter
 * standard codec preserves a null map value, so both arrive as a null `args["proxy"]`.
 *
 * Pure, so a JVM unit test can drive every state without an Android logger or an SDK builder.
 */
internal fun proxyDecisionFrom(args: Map<String, Any?>): ProxyDecision {
    if (!args.containsKey("proxy")) return ProxyDecision.Untouched
    val raw = args["proxy"]
    if (raw == null) return ProxyDecision.Apply(null)
    if (raw is String) return ProxyDecision.Apply(raw)
    return ProxyDecision.Invalid(raw)
}
