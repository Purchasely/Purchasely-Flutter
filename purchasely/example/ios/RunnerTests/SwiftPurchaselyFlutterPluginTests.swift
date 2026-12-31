import XCTest
import Flutter
import Purchasely
@testable import purchasely_flutter

// Unit tests for the Purchasely Flutter iOS bridge against the 6.0 native SDK.
//
// These are intentionally focused on the v6 native API surface that
// `SwiftPurchaselyFlutterPlugin` depends on: the fluent init builder, the
// `PLYPresentationBuilder` factories, the `PLYPresentationOutcome` shape (incl.
// the v6 `closeReason`), the interceptor result/action enums and the display
// modes. If the native API drifts, this test target fails to COMPILE — which
// surfaces the break before runtime, mirroring the Dart/Android unit suites.
//
// CocoaPods test targets require `XCTestCase` (not Swift Testing).
class SwiftPurchaselyFlutterPluginTests: XCTestCase {

    // MARK: - Plugin type

    func testPluginTypeIsReachable() {
        // The public plugin entry point must exist and be referenceable.
        XCTAssertFalse(String(describing: SwiftPurchaselyFlutterPlugin.self).isEmpty)
    }

    // MARK: - Custom Screen engine

    func testCustomScreenEngineCallsTheSDKThroughTheAppPlugin() {
        // The app's engine registers the plugin; a Custom Screen engine does not.
        // A real FlutterEngine cannot run in this hostless bundle: use a fake registrar.
        let registrar = FakeRegistrar()
        SwiftPurchaselyFlutterPlugin.register(with: registrar)
        XCTAssertNotNil(SwiftPurchaselyFlutterPlugin.shared)

        let answered = expectation(description: "isAnonymous answered")
        CustomScreenViewController.forwardSdkCall(FlutterMethodCall(methodName: "isAnonymous", arguments: nil)) { value in
            XCTAssertTrue(value is Bool, "expected the app plugin's Bool, got \(String(describing: value))")
            answered.fulfill()
        }
        wait(for: [answered], timeout: 5)
        withExtendedLifetime(registrar) {}
    }

    func testCustomScreenEngineRegistrationKeepsTheAppPlugin() {
        let appRegistrar = FakeRegistrar()
        SwiftPurchaselyFlutterPlugin.register(with: appRegistrar)
        let appPlugin = SwiftPurchaselyFlutterPlugin.shared

        let screenRegistrar = FakeRegistrar()
        SwiftPurchaselyFlutterPlugin.registeringCustomScreenEngine = true
        SwiftPurchaselyFlutterPlugin.register(with: screenRegistrar)
        SwiftPurchaselyFlutterPlugin.registeringCustomScreenEngine = false

        XCTAssertTrue(SwiftPurchaselyFlutterPlugin.shared === appPlugin)
        XCTAssertEqual(screenRegistrar.methodCallDelegateCount, 0)
        XCTAssertEqual(screenRegistrar.messengerHandlers, ["purchasely"])
        withExtendedLifetime(appRegistrar) {}
    }

    // MARK: - Initialization builder (v6)

    func testInitBuilderChainCompilesAndReturnsBuilder() {
        // Mirrors the chain used by `SwiftPurchaselyFlutterPlugin.start(...)`.
        let builder = Purchasely.apiKey("test-api-key")
            .appTechnology(.flutter)
            .sdkBridgeVersion("6.4.1")
            .runningMode(.full)
            .logLevel(.debug)
            .storekitSettings(.storeKit2)
        XCTAssertNotNil(builder)
    }

    func testRunningModeCases() {
        // The bridge maps the Dart "full"/"observer" strings onto these.
        XCTAssertNotEqual(PLYRunningMode.full, PLYRunningMode.observer)
    }

    func testInitBuilderAcceptsColdStartDeeplink() {
        // Mirrors the exact call `SwiftPurchaselyFlutterPlugin.start(...)` makes
        // when the Dart builder chained `.handleDeeplink(url)`: the cold-start
        // deeplink is applied on the init builder so the SDK resolves it once
        // started. Compiling this proves the native cold-start API the bridge
        // depends on exists with this signature (URL? -> PurchaselyBuilder).
        let url = URL(string: "app://ply/presentations/onboarding")!
        let builder = Purchasely.apiKey("test-api-key")
            .appTechnology(.flutter)
            .handleDeeplink(url)
        XCTAssertNotNil(builder)
    }

    // MARK: - emit (6.2.0)

    func testNativeEmitSignatureExists() {
        // Not called: the SDK is not started in this target. Compiling this proves the
        // native signature `emit(name:properties:)` the bridge forwards to.
        let emit: (String, [String: Any]) -> Void = { Purchasely.emit(name: $0, properties: $1) }
        XCTAssertNotNil(emit)
    }

    // MARK: - Consent purpose mapping (6.2.0)

    func testConsentMappingKeepsEveryPurposeWhateverTheOrder() {
        let expected: Set<PLYDataProcessingPurpose> = [.allNonEssentials, .refundHandling, .identifiedAnalytics]
        XCTAssertEqual(
            SwiftPurchaselyFlutterPlugin.dataProcessingPurposes(from: ["ALL_NON_ESSENTIALS", "REFUND_HANDLING", "IDENTIFIED_ANALYTICS"]),
            expected)
        XCTAssertEqual(
            SwiftPurchaselyFlutterPlugin.dataProcessingPurposes(from: ["REFUND_HANDLING", "IDENTIFIED_ANALYTICS", "ALL_NON_ESSENTIALS"]),
            expected)
    }

    func testConsentMappingKeepsSupportInvestigation() {
        XCTAssertEqual(
            SwiftPurchaselyFlutterPlugin.dataProcessingPurposes(from: ["SUPPORT_INVESTIGATION"]),
            [.supportInvestigation])
    }

    func testConsentMappingOfAnEmptyListIsEmpty() {
        XCTAssertTrue(SwiftPurchaselyFlutterPlugin.dataProcessingPurposes(from: []).isEmpty)
    }

    func testConsentMappingIgnoresAnUnknownValue() {
        XCTAssertEqual(
            SwiftPurchaselyFlutterPlugin.dataProcessingPurposes(from: ["NOPE", "ANALYTICS"]),
            [.analytics])
    }

    // MARK: - signPromotionalOfferWithToken (6.2.0)

    func testSignWithTokenRejectsAMalformedToken() {
        XCTAssertThrowsError(try SwiftPurchaselyFlutterPlugin.purchaseContextToken(from: "not-a-uuid"))
    }

    func testSignWithTokenRejectsAnEmptyToken() {
        XCTAssertThrowsError(try SwiftPurchaselyFlutterPlugin.purchaseContextToken(from: ""))
    }

    func testSignWithTokenLeavesAnAbsentTokenToTheSDK() throws {
        XCTAssertNil(try SwiftPurchaselyFlutterPlugin.purchaseContextToken(from: nil))
        XCTAssertNil(try SwiftPurchaselyFlutterPlugin.purchaseContextToken(from: NSNull()))
    }

    func testSignWithTokenAcceptsAUUIDString() throws {
        let raw = "0E984725-C51C-4BF4-9960-E1C80E27ABA0"
        XCTAssertEqual(try SwiftPurchaselyFlutterPlugin.purchaseContextToken(from: raw), UUID(uuidString: raw))
    }

    func testSignWithTokenResultCarriesTheSignatureAndALowercaseToken() throws {
        let json = """
        {"key_identifier":"key-1","plan_vendor_id":"plan-1","offer_identifier":"offer-1",
         "offer_signature":"sig-1","offer_nonce":"6B29FC40-CA47-1067-B31D-00DD010662DA",
         "offer_timestamp":1234567890}
        """
        let signature = try JSONDecoder().decode(PLYOfferSignature.self, from: Data(json.utf8))
        let token = UUID(uuidString: "0E984725-C51C-4BF4-9960-E1C80E27ABA0")!

        let map = signature.toMap(purchaseContextToken: token)

        XCTAssertEqual(map["signature"] as? String, "sig-1")
        XCTAssertEqual(map["keyIdentifier"] as? String, "key-1")
        XCTAssertEqual(map["purchaseContextToken"] as? String, "0e984725-c51c-4bf4-9960-e1c80e27aba0")
    }

    // MARK: - Web2App redemption + anonymous user id (6.1.0)

    func testInitBuilderAcceptsAnonymousUserIdAndOverride() {
        // Mirrors the exact call `SwiftPurchaselyFlutterPlugin.start(...)` makes
        // once it parsed the Dart string into a UUID. Compiling this proves the
        // native signature the bridge depends on (UUID, override: Bool).
        let id = UUID(uuidString: "3f2504e0-4f89-11d3-9a0c-0305e82c3301")!
        let builder = Purchasely.apiKey("test-api-key")
            .appTechnology(.flutter)
            .appAnonymousUserId(id, override: true)
        XCTAssertNotNil(builder)
    }

    func testInitBuilderAcceptsAProxyUrl() {
        // MOB-308 landed in iOS 6.1.0, so `proxy` is not Android-only. Compiling both
        // arities proves the signatures the bridge depends on, including the `URL?` that
        // makes nil a CLEAR rather than an "ignore".
        let builder = Purchasely.apiKey("test-api-key")
            .appTechnology(.flutter)
            .proxy(api: URL(string: "https://svc.purchasely.io")!)
        XCTAssertNotNil(builder)

        let cleared = Purchasely.apiKey("test-api-key")
            .appTechnology(.flutter)
            .proxy(api: nil)
        XCTAssertNotNil(cleared)
    }

    // MARK: - proxy: the three states (6.1.0)

    // `proxy(api: nil)` is a supported CLEAR on the native builder, so the bridge has to
    // keep "never called", "cleared" and "set" apart. Collapsing either pair is silent: an
    // absent key read as nil turns every start into an implicit clear, and a nil read as
    // absent makes an explicit clear do nothing. A Dart null inside a map decodes to
    // `NSNull` here, which is why the decision keys off `keys.contains`, not off a cast.

    func testProxyDecisionUntouchedWhenTheKeyIsAbsent() {
        XCTAssertEqual(
            SwiftPurchaselyFlutterPlugin.proxyDecision(from: ["apiKey": "k"]),
            .untouched)
    }

    func testProxyDecisionClearsOnAnExplicitNSNull() {
        // This is exactly what a Dart `proxy(null)` arrives as.
        XCTAssertEqual(
            SwiftPurchaselyFlutterPlugin.proxyDecision(from: ["proxy": NSNull()]),
            .apply(nil))
    }

    func testProxyDecisionAppliesAUrl() {
        XCTAssertEqual(
            SwiftPurchaselyFlutterPlugin.proxyDecision(from: ["proxy": "https://svc.purchasely.io"]),
            .apply(URL(string: "https://svc.purchasely.io")))
    }

    func testProxyDecisionDoesNotValidateTheSchemeOrTheHost() {
        // The native SDK refuses a non-https value, a value with no host and a value
        // carrying a query/fragment/credentials, logs it and keeps the production host.
        // The bridge must not pre-judge any of that, or the two platforms disagree.
        XCTAssertEqual(
            SwiftPurchaselyFlutterPlugin.proxyDecision(from: ["proxy": "http://insecure.example"]),
            .apply(URL(string: "http://insecure.example")))
    }

    // MARK: - Redemption handler lifecycle (6.1.0)

    func testTheRedemptionHandlerIsProcessWideNotPerEngine() {
        // `PurchaselyImplementation.webRedemptionDelegate` is weak and has NO runtime
        // setter, and `start()` short-circuits on the process-wide `isStarted`. So a
        // second engine's plugin never reaches the registration call. A per-instance
        // handler would then be released with the first engine, nil the SDK's weak
        // delegate, and drop every later redemption while `start()` still returned true.
        //
        // Identity across accesses is what proves the handler survives engine teardown.
        let first = SwiftPurchaselyFlutterPlugin.sharedWebRedemptionHandler
        let second = SwiftPurchaselyFlutterPlugin.sharedWebRedemptionHandler
        XCTAssertTrue(first === second,
                      "the redemption handler must be one process-wide instance")
    }

    func testEmitDropsTheBodyAfterCancel() {
        // The bug: the delegate captured `eventSink` before a `DispatchQueue.main.async`
        // hop, so a cancel landing in that window could not stop the send. Flutter then
        // buffered the message and handed it to the NEXT listener.
        let handler = WebRedemptionHandler()
        var received: [[String: Any]] = []
        _ = handler.onListen(withArguments: nil) { body in
            if let body = body as? [String: Any] { received.append(body) }
        }

        _ = handler.onCancel(withArguments: nil)
        handler.emit(["isSuccess": true])

        XCTAssertTrue(received.isEmpty,
                      "a settled redemption must not be delivered after cancel")
    }

    func testEmitDeliversWhileListening() {
        let handler = WebRedemptionHandler()
        var received: [[String: Any]] = []
        _ = handler.onListen(withArguments: nil) { body in
            if let body = body as? [String: Any] { received.append(body) }
        }

        handler.emit(["isSuccess": false, "errorCode": "INVALID_REDEMPTION_TOKEN"])

        XCTAssertEqual(received.count, 1)
        XCTAssertEqual(received.first?["errorCode"] as? String, "INVALID_REDEMPTION_TOKEN")
    }

    func testEmitGoesToTheReplacementSinkNotTheOldOne() {
        // The consequence the reviewer reproduced: a stale outcome reaching a later
        // listener. After a re-listen, only the current sink may receive.
        let handler = WebRedemptionHandler()
        var first: [[String: Any]] = []
        var second: [[String: Any]] = []

        _ = handler.onListen(withArguments: nil) { body in
            if let body = body as? [String: Any] { first.append(body) }
        }
        _ = handler.onCancel(withArguments: nil)
        _ = handler.onListen(withArguments: nil) { body in
            if let body = body as? [String: Any] { second.append(body) }
        }

        handler.emit(["isSuccess": true])

        XCTAssertTrue(first.isEmpty, "the replaced sink must receive nothing")
        XCTAssertEqual(second.count, 1, "the current sink must receive exactly once")
    }

    // MARK: - Refused-option diagnostics must not be format strings

    // `NSLog` treats its first argument as a printf format string. Interpolating a
    // caller-supplied value into it made that value the format, so an `anonymousUserId`
    // or `proxy` containing `%@`/`%s`/`%n` crashed inside `__CFStringAppendFormatCore`
    // instead of being skipped — the opposite of the contract, which is that a refused
    // option is logged and `start()` still succeeds.

    /// Format directives that make `NSLog` read arguments that were never passed.
    private static let formatDirectiveInputs = [
        "%@",
        "%@%@%@%@%@%@%@%@",
        "%s%s%s%s",
        "%n",
        "%1$@ %2$@",
        "%x %p %d",
        "3f2504e0-4f89-11d3-9a0c-%@%@",
    ]

    func testRefusedOptionLoggingSurvivesFormatDirectives() {
        // This is the crash reproducer. On the old code — `NSLog(interpolatedString)` —
        // this kills the whole test process, so the run fails rather than reporting a
        // failure. It passing is the proof that the `%@` form is in place.
        for hostile in Self.formatDirectiveInputs {
            SwiftPurchaselyFlutterPlugin.logRefusedOption(
                SwiftPurchaselyFlutterPlugin.refusedAnonymousUserIdMessage(hostile))
            SwiftPurchaselyFlutterPlugin.logRefusedOption(
                SwiftPurchaselyFlutterPlugin.refusedProxyMessage(hostile))
        }
        // Reached only if none of the above crashed.
        XCTAssertTrue(true)
    }

    func testRefusedOptionMessagesCarryTheValueVerbatim() {
        // No expansion while BUILDING the message either: the directives must still be
        // there, unexpanded, so a developer sees exactly what they passed.
        for hostile in Self.formatDirectiveInputs {
            let uuidMessage = SwiftPurchaselyFlutterPlugin.refusedAnonymousUserIdMessage(hostile)
            let proxyMessage = SwiftPurchaselyFlutterPlugin.refusedProxyMessage(hostile)
            XCTAssertTrue(uuidMessage.contains(hostile),
                          "the anonymousUserId diagnostic must quote \(hostile) verbatim")
            XCTAssertTrue(proxyMessage.contains(hostile),
                          "the proxy diagnostic must quote \(hostile) verbatim")
        }
    }

    func testProxyDecisionNeverClearsForAnyStringInput() {
        // THE invariant, and it is deliberately independent of Foundation's URL parser.
        // `URL(string:)` is lenient and got more lenient in iOS 17 — it percent-encodes a
        // bare space and even accepts "://" — so asserting WHICH strings it rejects makes a
        // test hostage to the simulator image. What must hold regardless: a non-nil string
        // never produces `.apply(nil)`, because nil means CLEAR on the native builder and a
        // typo must not silently disable a proxy the app asked for. Either the string
        // converts and is forwarded, or it is refused and skipped — never a clear.
        let inputs = [
            "",
            "https://svc purchasely.io",
            "ht tp://svc.purchasely.io",
            "://",
            "not-a-proxy",
            "http://insecure.example",
            "https://svc.purchasely.io",
        ]
        for input in inputs {
            let decision = SwiftPurchaselyFlutterPlugin.proxyDecision(from: ["proxy": input])
            XCTAssertNotEqual(decision, .apply(nil),
                              "\"\(input)\" must never be turned into a proxy CLEAR")
            switch decision {
            case .apply(let url):
                XCTAssertNotNil(url)
            case .invalid:
                break
            case .untouched:
                XCTFail("a present key must never read as never-called")
            }
        }
    }

    func testProxyDecisionSkipsANonStringValue() {
        let decision = SwiftPurchaselyFlutterPlugin.proxyDecision(from: ["proxy": 42])
        guard case .invalid = decision else {
            return XCTFail("a non-string proxy must be .invalid, got \(decision)")
        }
        XCTAssertNotEqual(decision, .apply(nil))
    }

    func testProxyDecisionKeepsNeverCalledAndClearedDistinguishable() {
        // Asserted against each other, because that is the pair a collapsing bridge
        // renders identical.
        XCTAssertNotEqual(
            SwiftPurchaselyFlutterPlugin.proxyDecision(from: [:]),
            SwiftPurchaselyFlutterPlugin.proxyDecision(from: ["proxy": NSNull()]))
    }

    func testWebRedemptionHandlerConformsToTheDelegate() {
        // The bridge registers the handler on the start chain
        // (`webRedemptionDelegate(_:appHandlesRedemptionAlert:)`), so it must
        // conform — and the builder must accept it with that label.
        let handler = WebRedemptionHandler()
        let builder = Purchasely.apiKey("test-api-key")
            .appTechnology(.flutter)
            .webRedemptionDelegate(handler, appHandlesRedemptionAlert: true)
        XCTAssertNotNil(builder)
    }

    // MARK: - Subscription source wire contract (6.1.0)

    func testSubscriptionSourceRawValuesMatchTheDartEnumOrder() {
        // `PLYSubscription+ToMap.swift` forwards `subscriptionSource.rawValue` straight to
        // Dart, which maps it by INDEX. So these raw values are the wire contract and a
        // native reorder must break a test here rather than silently cross-wire two stores.
        //
        // `stripe` at 4 is the one that was missing on the Dart side: index 4 used to decode
        // to `none`, so a web-checkout subscription — exactly what a Web2App redemption
        // grants — reported no usable source.
        XCTAssertEqual(PLYSubscriptionSource.appleAppStore.rawValue, 0)
        XCTAssertEqual(PLYSubscriptionSource.googlePlayStore.rawValue, 1)
        XCTAssertEqual(PLYSubscriptionSource.amazonAppstore.rawValue, 2)
        XCTAssertEqual(PLYSubscriptionSource.huaweiAppGallery.rawValue, 3)
        XCTAssertEqual(PLYSubscriptionSource.stripe.rawValue, 4)
        XCTAssertEqual(PLYSubscriptionSource.none.rawValue, 5)
    }

    // MARK: - Web redemption payload policy (6.1.0)

    // `PLYWebRedemptionResult`'s initialiser is internal to the Purchasely module, so no test
    // can construct one and no test can drive `webRedemptionCompleted(result:)` directly.
    // `webRedemptionBody(...)` is extracted precisely so the payload policy IS testable: it
    // takes the destructured fields, with `subscription` already mapped, so these tests need
    // no native type at all. Without it, the iOS encoding step — the one place the two
    // nullability levels could collapse — would be covered only by E2E.

    func testWebRedemptionBodyAlwaysHasTheSameFiveKeys() {
        // The Dart shape must never change between branches, or a caller's null checks
        // become branch-dependent.
        let expected: Set<String> = ["isSuccess", "context", "replay", "errorCode", "errorMessage"]

        let success = WebRedemptionHandler.webRedemptionBody(
            isSuccess: true, hasContext: true, subscription: ["purchaseToken": "t"],
            replay: false, errorCode: nil, errorMessage: nil)
        let failure = WebRedemptionHandler.webRedemptionBody(
            isSuccess: false, hasContext: false, subscription: nil,
            replay: false, errorCode: "INVALID_REDEMPTION_TOKEN", errorMessage: "nope")

        XCTAssertEqual(Set(success.keys), expected)
        XCTAssertEqual(Set(failure.keys), expected)
    }

    func testWebRedemptionBodyKeepsTheTwoNullabilityLevelsDistinct() {
        // The invariant that matters most. "No context at all" and "a context describing no
        // subscription" are different outcomes, and collapsing them loses information the
        // app needs: the second one still validated a receipt.
        let noContext = WebRedemptionHandler.webRedemptionBody(
            isSuccess: true, hasContext: false, subscription: nil,
            replay: false, errorCode: nil, errorMessage: nil)
        let emptyContext = WebRedemptionHandler.webRedemptionBody(
            isSuccess: true, hasContext: true, subscription: nil,
            replay: false, errorCode: nil, errorMessage: nil)

        XCTAssertTrue(noContext["context"] is NSNull)

        let context = emptyContext["context"] as? [String: Any]
        XCTAssertNotNil(context, "a present context must be a dictionary, not NSNull")
        XCTAssertTrue(context?["subscription"] is NSNull,
                      "the nested subscription must be NSNull, and the key must exist")
    }

    func testWebRedemptionBodyForwardsAMappedSubscription() {
        let body = WebRedemptionHandler.webRedemptionBody(
            isSuccess: true, hasContext: true,
            subscription: ["purchaseToken": "token-1", "subscriptionSource": 4],
            replay: false, errorCode: nil, errorMessage: nil)

        let context = body["context"] as? [String: Any]
        let subscription = context?["subscription"] as? [String: Any]
        XCTAssertEqual(subscription?["purchaseToken"] as? String, "token-1")
        // 4 = stripe / WEB_CHECKOUT_STRIPE, the source a Web2App redemption grants.
        XCTAssertEqual(subscription?["subscriptionSource"] as? Int, 4)
    }

    func testWebRedemptionBodyForwardsReplay() {
        // `replay` is a verdict about the token, independent of success.
        for replay in [true, false] {
            let body = WebRedemptionHandler.webRedemptionBody(
                isSuccess: true, hasContext: true, subscription: nil,
                replay: replay, errorCode: nil, errorMessage: nil)
            XCTAssertEqual(body["replay"] as? Bool, replay)
        }
    }

    func testWebRedemptionBodyFailureBranch() {
        // A failure reports replay false and context NSNull, so the shape holds, and it
        // carries the code and message verbatim — the message can hold the masked email
        // hint on BOTH platforms, so it must not be truncated or scrubbed here.
        let hint = "Redemption link has expired. A new link was sent to j***@example.com."
        let body = WebRedemptionHandler.webRedemptionBody(
            isSuccess: false, hasContext: false, subscription: nil,
            replay: false, errorCode: "EXPIRED_REDEMPTION_TOKEN", errorMessage: hint)

        XCTAssertEqual(body["isSuccess"] as? Bool, false)
        XCTAssertTrue(body["context"] is NSNull)
        XCTAssertEqual(body["replay"] as? Bool, false)
        XCTAssertEqual(body["errorCode"] as? String, "EXPIRED_REDEMPTION_TOKEN")
        XCTAssertEqual(body["errorMessage"] as? String, hint)
    }

    func testWebRedemptionBodyNilCodeAndMessageBecomeNSNull() {
        // Never an empty string: a caller's null check must work.
        let body = WebRedemptionHandler.webRedemptionBody(
            isSuccess: true, hasContext: true, subscription: nil,
            replay: false, errorCode: nil, errorMessage: nil)

        XCTAssertTrue(body["errorCode"] is NSNull)
        XCTAssertTrue(body["errorMessage"] is NSNull)
    }

    func testRedemptionEventsExistOnTheNativeSdk() {
        // The two 6.1.0 analytics events the Dart `PLYEventName` enum now declares.
        // A native rename breaks this at compile time, before it reaches Dart as an
        // `UNKNOWN` event.
        XCTAssertEqual(PLYEvent.redemptionConsumed.name, "REDEMPTION_CONSUMED")
        XCTAssertEqual(PLYEvent.redemptionFailed.name, "REDEMPTION_FAILED")
    }

    func testExperimentEventsAndExposedExistOnTheNativeSdk() {
        // The two 6.3.0 analytics events the Dart `PLYEventName` enum declares, and the
        // `exposed()` call behind `PLYPresentation.exposed()`.
        XCTAssertEqual(PLYEvent.experimentAssigned.name, "EXPERIMENT_ASSIGNED")
        XCTAssertEqual(PLYEvent.experimentExposed.name, "EXPERIMENT_EXPOSED")
        let exposed: (any PLYPresentation) -> () -> Void = { $0.exposed }
        XCTAssertNotNil(exposed)
    }

    /// The SDK holds the form delegate strongly, so a handler that it still holds stays alive.
    func testFormHandlerCancelKeepsTheListenerOfAnotherEngine() {
        weak var first: FormHandler?
        weak var second: FormHandler?
        autoreleasepool {
            let firstHandler = FormHandler()
            let secondHandler = FormHandler()
            first = firstHandler
            second = secondHandler
            _ = firstHandler.onListen(withArguments: nil, eventSink: { _ in })
            _ = secondHandler.onListen(withArguments: nil, eventSink: { _ in })
            _ = firstHandler.onCancel(withArguments: nil)
        }
        XCTAssertNil(first)
        XCTAssertNotNil(second, "the first engine must not clear the listener of the second one")

        autoreleasepool { second?.release() }
        XCTAssertNil(second)
    }

    func testDetachFromEngineReleasesTheFormListener() {
        let registrar = FakeRegistrar()
        SwiftPurchaselyFlutterPlugin.register(with: registrar)
        let plugin = SwiftPurchaselyFlutterPlugin.shared!
        XCTAssertTrue(registrar.published === plugin, "Flutter detaches only a published plugin")
        _ = plugin.formHandler.onListen(withArguments: nil, eventSink: { _ in })
        XCTAssertTrue(FormHandler.delegateOwner === plugin.formHandler)

        plugin.detachFromEngine(for: registrar)

        XCTAssertNil(FormHandler.delegateOwner)
        XCTAssertNil(plugin.formHandler.eventSink)
    }

    func testFormHandlerSendsTheSubmissionWhileDartListens() {
        let handler = FormHandler()
        var events: [[String: Any]] = []
        handler.eventSink = { events.append($0 as? [String: Any] ?? [:]) }

        handler.onFormSubmitted(formId: "form_1",
                                values: ["email": "a@b.c", "newsletter": true, "goals": ["run", "swim"]],
                                presentation: nil)

        XCTAssertEqual(events.count, 1)
        XCTAssertEqual(events.first?["formId"] as? String, "form_1")
        let values = events.first?["values"] as? [String: Any]
        XCTAssertEqual(values?["email"] as? String, "a@b.c")
        XCTAssertEqual(values?["newsletter"] as? Bool, true)
        XCTAssertEqual(values?["goals"] as? [String], ["run", "swim"])

        handler.eventSink = nil
        handler.onFormSubmitted(formId: "form_1", values: [:], presentation: nil)
        XCTAssertEqual(events.count, 1)
    }

    func testUserSubscriptionStatusBody() {
        let sub: [String: Any] = ["purchaseToken": "t"]
        let purchased = UserSubscriptionStatusHandler.body(isActive: true, reason: .purchased, subscription: sub)
        XCTAssertEqual(purchased["reason"] as? String, "PURCHASED")
        XCTAssertEqual(purchased["isActive"] as? Bool, true)
        XCTAssertEqual((purchased["subscription"] as? [String: Any])?["purchaseToken"] as? String, "t")

        let status = UserSubscriptionStatusHandler.body(isActive: false, reason: .none, subscription: nil)
        XCTAssertTrue(status["reason"] is NSNull)
        XCTAssertTrue(status["subscription"] is NSNull)

        XCTAssertEqual(UserSubscriptionStatusHandler.body(isActive: true, reason: .webRedeemed, subscription: nil)["reason"] as? String, "WEB_REDEEMED")
        XCTAssertEqual(UserSubscriptionStatusHandler.body(isActive: false, reason: .expired, subscription: nil)["reason"] as? String, "EXPIRED")
        XCTAssertEqual(UserSubscriptionStatusHandler.body(isActive: true, reason: .restored, subscription: nil)["reason"] as? String, "RESTORED")
    }

    // MARK: - Presentation builder factories (v6)

    func testPresentationBuilderFactories() {
        XCTAssertNotNil(PLYPresentationBuilder.default())
        XCTAssertNotNil(PLYPresentationBuilder.from(placementId: "placement"))
        // `from(screenId:)` is the v6 replacement for the removed
        // `from(presentationId:)` the bridge used to call.
        XCTAssertNotNil(PLYPresentationBuilder.from(screenId: "screen"))
    }

    // MARK: - Outcome shape (v6)

    func testOutcomeDefaultInitIsEmpty() {
        // The bridge synthesises a "no purchase" outcome with the 0-arg init.
        let outcome = PLYPresentationOutcome()
        XCTAssertEqual(outcome.closeReason, .none)
        XCTAssertNil(outcome.plan)
        XCTAssertEqual(outcome.purchaseResult, .none)
    }

    func testCloseReasonWireStringsMatchAndroid() {
        // The bridge forwards `closeReason.rawDescription` to Dart; these must
        // stay aligned with Android's PLYCloseReason.value wire strings.
        XCTAssertEqual(PLYCloseReason.none.rawDescription, "none")
        XCTAssertEqual(PLYCloseReason.button.rawDescription, "button")
        XCTAssertEqual(PLYCloseReason.interactiveDismiss.rawDescription, "back_system")
        XCTAssertEqual(PLYCloseReason.programmatic.rawDescription, "programmatic")
    }

    // MARK: - Interceptor enums (v6)

    func testInterceptResultCases() {
        let all: [PLYInterceptResult] = [.success, .failed, .notHandled]
        XCTAssertEqual(Set(all).count, 3)
    }

    func testInterceptActionCasesExist() {
        // The bridge's `actionFromWire(_:)` maps these to the wire strings.
        let actions: [PLYPresentationAction] = [
            .close, .closeAll, .login, .navigate, .purchase,
            .restore, .openPresentation, .openPlacement, .promoCode, .webCheckout,
        ]
        XCTAssertEqual(actions.count, 10)
    }

    // MARK: - Interceptor payload

    func testCloseInterceptorPayloadSaysButton() {
        // The native SDK gives no parameters for close and closeAll.
        for action: PLYPresentationAction in [.close, .closeAll] {
            let payload = SwiftPurchaselyFlutterPlugin.actionParamsToMap(nil, action: action)
            XCTAssertEqual(payload as NSDictionary?, ["closeReason": "button"] as NSDictionary,
                           "payload sent to Dart: \(String(describing: payload))")
        }
    }

    func testInterceptorPayloadWithoutParametersStaysEmptyForOtherActions() {
        XCTAssertNil(SwiftPurchaselyFlutterPlugin.actionParamsToMap(nil, action: .login))
    }

    // MARK: - Transition (v6)

    func testTransitionFactories() {
        // Mirrors `parseTransition(_:)`: full screen, modal and the
        // dimension-based drawer/popin.
        XCTAssertNotNil(PLYTransition.fullScreen)
        XCTAssertNotNil(PLYTransition.modal)
        XCTAssertNotNil(PLYTransition.drawer(height: .percentage(0.5), dismissible: true))
        XCTAssertNotNil(PLYTransition.popin(width: nil, height: .percentage(0.5), dismissible: true))
    }

    // MARK: - contentId registry lifecycle (FLT-W-06)

    func testRequestContentIdsRegistryIsClearable() {
        // Issue: the per-request `contentId` registry is written when a
        // presentation carries a contentId and must be removed on dismiss, or it
        // grows unbounded for the session's lifetime. This pins that the registry
        // symbol exists (a rename fails to compile) and that an entry can be
        // added and removed the way every production dismiss path does.
        let key = "req-\(UUID().uuidString)"
        SwiftPurchaselyFlutterPlugin.requestContentIds[key] = "content-1"
        XCTAssertEqual(SwiftPurchaselyFlutterPlugin.requestContentIds[key], "content-1")
        SwiftPurchaselyFlutterPlugin.requestContentIds.removeValue(forKey: key)
        XCTAssertNil(SwiftPurchaselyFlutterPlugin.requestContentIds[key])
    }
}

// iOS SDK 6.3+ sends an inline `onDismissed` only after the controller leaves its parent.
class NativeViewCloseRequestTests: XCTestCase {

    func testCloseRequestRemovesTheShownControllerFromItsParent() {
        let view = NativeView(frame: .zero, viewIdentifier: 0, arguments: nil)
        let root = UIViewController()
        let embedded = UIViewController()
        view.attachController(embedded, to: root)
        XCTAssertTrue(embedded.parent === root, "Precondition: containment declared")

        view.closeRequested(for: embedded)

        XCTAssertNil(embedded.parent, "The SDK completes an inline close only after removeFromParent()")
        XCTAssertNil(embedded.viewIfLoaded?.superview)
    }

    func testCloseRequestHandlerRunsThePreviousHandlerFirstThenRemovesTheController() {
        let view = NativeView(frame: .zero, viewIdentifier: 0, arguments: nil)
        let root = UIViewController()
        let embedded = UIViewController()
        view.attachController(embedded, to: root)
        var attachedDuringPrevious: Bool?

        let handler = view.closeRequestHandler(
            chaining: { attachedDuringPrevious = embedded.parent === root }, controller: embedded)
        handler()

        XCTAssertEqual(attachedDuringPrevious, true, "The Dart onCloseRequested emit runs first, with the paywall still attached")
        XCTAssertTrue(embedded.parent === root, "The removal waits one main-queue hop (SDK 6.2 calls from inside its dismissal)")
        let hop = expectation(description: "main-queue hop")
        DispatchQueue.main.async { hop.fulfill() }
        wait(for: [hop], timeout: 1)
        XCTAssertNil(embedded.parent, "The SDK completes an inline close only after removeFromParent()")
    }

    func testCloseRequestForAReplacedControllerIsIgnored() {
        let view = NativeView(frame: .zero, viewIdentifier: 0, arguments: nil)
        let root = UIViewController()
        let current = UIViewController()
        view.attachController(current, to: root)

        view.closeRequested(for: UIViewController())

        XCTAssertTrue(current.parent === root, "A late close request of an old paywall must not remove the new one")
        XCTAssertTrue(current.view.superview === view.view())
    }

}

// The inline paywall must survive other presentations closing, and attach to the view
// controller that hosts its container whatever the key window is.
final class InlinePaywallContainmentTests: XCTestCase {

    override func tearDown() {
        SwiftPurchaselyFlutterPlugin.loadedPresentations.removeAll()
        super.tearDown()
    }

    func testTheInlineControllerIsParentedToTheHostOfItsContainerWhileAnotherWindowIsKey() {
        let paywall = PLYPresentationViewController()
        let presentation = CustomScreenFakePresentation()
        presentation.controller = paywall
        SwiftPurchaselyFlutterPlugin.loadedPresentations["req-inline"] = presentation

        // The app window: its root is not the host, as in an app that embeds FlutterViewController.
        let appWindow = UIWindow(frame: CGRect(x: 0, y: 0, width: 320, height: 480))
        let root = UIViewController()
        let host = UIViewController()
        appWindow.rootViewController = root
        root.addChild(host)
        root.view.addSubview(host.view)
        host.didMove(toParent: root)
        appWindow.isHidden = false
        // Another window is key, as the SDK's paywall window is while it fades out.
        let paywallWindow = UIWindow(frame: appWindow.frame)
        paywallWindow.rootViewController = UIViewController()
        paywallWindow.makeKeyAndVisible()

        let view = NativeView(frame: .zero, viewIdentifier: 0, arguments: ["requestId": "req-inline"])
        XCTAssertNil(paywall.parent, "No parent before the container is in a window")

        host.view.addSubview(view.view())
        XCTAssertNotNil(view.view().window, "Precondition: the container is in a window")
        XCTAssertTrue(paywall.parent === host, "UIKit expects the nearest view controller above the container")
        XCTAssertTrue(paywall.view.superview === view.view())

        view.view().removeFromSuperview()
        host.view.addSubview(view.view())
        XCTAssertEqual(host.children.filter { $0 === paywall }.count, 1, "A new window entry attaches once")
        withExtendedLifetime([appWindow, paywallWindow]) {}
    }

    func testCloseOfAnAlreadyDismissedRequestClosesNoOtherPresentation() {
        let registrar = FakeRegistrar()
        SwiftPurchaselyFlutterPlugin.register(with: registrar)
        let plugin = SwiftPurchaselyFlutterPlugin.shared!
        let inline = CustomScreenFakePresentation()
        SwiftPurchaselyFlutterPlugin.loadedPresentations["req-inline"] = inline
        func close(_ args: [String: Any]) -> Any? {
            var answer: Any?
            plugin.handle(FlutterMethodCall(methodName: "close", arguments: args)) { answer = $0 }
            return answer
        }

        XCTAssertEqual(close(["requestId": "req-dismissed"]) as? Bool, true)
        XCTAssertEqual(inline.calls, [], "A dismissed full-screen request must not close the inline paywall")

        XCTAssertEqual(close(["requestId": "req-inline"]) as? Bool, true)
        XCTAssertEqual(inline.calls, ["close"])

        XCTAssertEqual(close([:]) as? Bool, true)
        XCTAssertEqual(inline.calls, ["close", "close"], "Without a requestId, every loaded presentation closes")
        withExtendedLifetime(registrar) {}
    }

    func testTheInlineViewDoesNotTakeTheGlobalEventDelegate() {
        // `.presentationClosed` is global: a full-screen paywall closing sent it and dismissed this view.
        let view = NativeView(frame: .zero, viewIdentifier: 0, arguments: nil)
        XCTAssertFalse((view as AnyObject) is PLYEventDelegate)
    }

    func testOnlyTheInlinePresentationsOwnDismissalDropsItsHandle() {
        let inline = CustomScreenFakePresentation()
        let other = CustomScreenFakePresentation()
        SwiftPurchaselyFlutterPlugin.loadedPresentations["req-inline"] = inline
        SwiftPurchaselyFlutterPlugin.loadedPresentations["req-other"] = other
        let view = NativeView(frame: .zero, viewIdentifier: 0, arguments: ["requestId": "req-inline"])

        inline.onDismissed?(PLYPresentationOutcome())

        XCTAssertNil(SwiftPurchaselyFlutterPlugin.loadedPresentations["req-inline"])
        XCTAssertTrue(SwiftPurchaselyFlutterPlugin.loadedPresentations["req-other"] === other)
        withExtendedLifetime(view) {}
    }

    func testADismissalWithoutCloseRequestStillRemovesThePaywall() {
        // A screen not in `inline_paywall` mode can be dismissed (nested purchase) with no onCloseRequested.
        let paywall = PLYPresentationViewController()
        let inline = CustomScreenFakePresentation()
        inline.controller = paywall
        SwiftPurchaselyFlutterPlugin.loadedPresentations["req-inline"] = inline
        let view = NativeView(frame: .zero, viewIdentifier: 0, arguments: ["requestId": "req-inline"])
        let root = UIViewController()
        view.attachController(paywall, to: root)

        inline.onDismissed?(PLYPresentationOutcome())

        let hop = expectation(description: "main-queue hop")
        DispatchQueue.main.async { hop.fulfill() }
        wait(for: [hop], timeout: 1)
        XCTAssertNil(paywall.parent, "A dismissed paywall must not stay on screen")
        XCTAssertNil(paywall.viewIfLoaded?.superview)
    }
}

// A blank placement fails in the SDK with no network call and before `start`.
final class PresentationFailureTests: XCTestCase {

    private func events(of method: String) -> [String] {
        let registrar = FakeRegistrar()
        SwiftPurchaselyFlutterPlugin.register(with: registrar)
        let plugin = SwiftPurchaselyFlutterPlugin.shared!
        var received: [String] = []
        _ = plugin.presentationEventHandler.onListen(withArguments: nil) { body in
            if let event = (body as? [String: Any])?["event"] as? String { received.append(event) }
        }
        let answered = expectation(description: "\(method) answers")
        plugin.handle(FlutterMethodCall(methodName: method, arguments: [
            "requestId": "req-fails", "source": ["kind": "placementId", "id": " "],
        ])) { _ in DispatchQueue.main.async { answered.fulfill() } }
        wait(for: [answered], timeout: 5)
        withExtendedLifetime(registrar) {}
        return received
    }

    func testAFailedDisplayGivesOnePresentedErrorAndOneResult() {
        XCTAssertEqual(events(of: "display"), ["onPresented", "onDismissed"])
    }

    func testAFailedPreloadGivesOneError() {
        XCTAssertEqual(events(of: "preload"), ["onLoaded"], "Dart gives this error to onPresented")
    }
}

final class CustomScreenTests: XCTestCase {
    func testCustomScreenCallsReachTheirPresentation() {
        let presentation = CustomScreenFakePresentation()
        CustomScreenViewController.register(presentation, id: "ply_cs_test")
        func call(_ method: String, _ args: [String: Any] = [:]) -> Any? {
            var answer: Any? = "unanswered"
            CustomScreenViewController.handle(
                FlutterMethodCall(methodName: method, arguments: args.merging(["customScreenId": "ply_cs_test"]) { $1 })
            ) { answer = $0 }
            return answer
        }

        let map = call("getPresentation") as? [String: Any]
        XCTAssertNil(call("executeConnection"))
        XCTAssertNil(call("executeConnection", ["connectionId": "unknown"]))
        XCTAssertNil(call("back"))
        XCTAssertNil(call("close"))

        XCTAssertEqual(map?["customScreenId"] as? String, "ply_cs_test")
        XCTAssertEqual(presentation.calls, ["executeConnection(nil)", "back", "close"],
                       "An unknown connection id runs nothing")
    }

    func testCustomScreenCallForAnUnknownIdAnswersNil() {
        var answer: Any? = "unanswered"
        CustomScreenViewController.handle(
            FlutterMethodCall(methodName: "close", arguments: ["customScreenId": "ply_cs_gone"])
        ) { answer = $0 }
        XCTAssertNil(answer)
    }
}

private final class CustomScreenFakePresentation: NSObject, PLYPresentation {
    var calls: [String] = []
    var screenId: String = "byos"
    var language: String = "en"
    var placementId: String?
    var audienceId: String?
    var abTestId: String?
    var abTestVariantId: String?
    var campaignId: String?
    var flowId: String?
    var type: PLYPresentationType = .client
    var controller: PLYPresentationViewController?
    var plans: [PLYPresentationPlan] = []
    var metadata: PLYPresentationMetadata? { nil }
    var backgroundColor: UIColor? { nil }
    var height: Int = 0
    var transition: PLYTransition { .fullScreen }
    var connections: Set<PLYConnection> = []
    var isFlow: Bool = false
    var onPresented: (((any PLYPresentation)?, Error?) -> Void)?
    var onCloseRequested: (() -> Void)?
    var onDismissed: ((PLYPresentationOutcome) -> Void)?

    func display(from sourceViewController: UIViewController?) {}
    func display(from sourceViewController: UIViewController?, transitionType: PLYTransition?) {}
    func close() { calls.append("close") }
    func back() { calls.append("back") }
    func exposed() {}
    func executeConnection(_ connection: PLYConnection?) { calls.append("executeConnection(\(connection?.id ?? "nil"))") }
    func preload(completion: @escaping ((any PLYPresentation)?, Error?) -> Void) {}
}

/// Registrar of a test "app engine": keeps the plugin alive, ignores the channels.
private final class FakeRegistrar: NSObject, FlutterPluginRegistrar {
    private let fakeMessenger = FakeMessenger()
    var methodCallDelegateCount: Int { delegates.count }
    var messengerHandlers: [String] { fakeMessenger.channels }
    private let fakeTextures = FakeTextures()
    private var delegates: [FlutterPlugin] = []

    var viewController: UIViewController? { nil }
    func messenger() -> FlutterBinaryMessenger { fakeMessenger }
    func textures() -> FlutterTextureRegistry { fakeTextures }
    func register(_ factory: FlutterPlatformViewFactory, withId factoryId: String) {}
    func register(_ factory: FlutterPlatformViewFactory, withId factoryId: String,
                  gestureRecognizersBlockingPolicy: FlutterPlatformViewGestureRecognizersBlockingPolicy) {}
    private(set) var published: NSObject?
    func publish(_ value: NSObject) { published = value }
    func addMethodCallDelegate(_ delegate: FlutterPlugin, channel: FlutterMethodChannel) {
        delegates.append(delegate)
    }
    func addApplicationDelegate(_ delegate: FlutterPlugin) {}
    func addSceneDelegate(_ delegate: FlutterSceneLifeCycleDelegate) {}
    func lookupKey(forAsset asset: String) -> String { asset }
    func lookupKey(forAsset asset: String, fromPackage package: String) -> String { asset }
}

private final class FakeMessenger: NSObject, FlutterBinaryMessenger {
    private(set) var channels: [String] = []
    func send(onChannel channel: String, message: Data?) {}
    func send(onChannel channel: String, message: Data?, binaryReply callback: FlutterBinaryReply? = nil) {}
    func setMessageHandlerOnChannel(_ channel: String,
                                    binaryMessageHandler handler: FlutterBinaryMessageHandler? = nil) -> FlutterBinaryMessengerConnection {
        if handler != nil { channels.append(channel) }
        return 0
    }
    func cleanUpConnection(_ connection: FlutterBinaryMessengerConnection) {}
}

private final class FakeTextures: NSObject, FlutterTextureRegistry {
    func register(_ texture: FlutterTexture) -> Int64 { 0 }
    func textureFrameAvailable(_ textureId: Int64) {}
    func unregisterTexture(_ textureId: Int64) {}
}
