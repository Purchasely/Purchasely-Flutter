## 6.4.1

Native SDKs: iOS `Purchasely 6.4.1`, Android `io.purchasely:core 6.4.1`.

Full changelog available at https://docs.purchasely.com/changelog.

**iOS: Swift Package Manager is required.** The last version of the Purchasely
SDK on CocoaPods is 6.3.0, so `pod install` fails with `purchasely_flutter`
6.4.0 and later. Flutter uses Swift Package Manager by default from version 3.44:
do not turn it off. Before Flutter 3.44, run
`flutter config --enable-swift-package-manager`. An app that must stay on
CocoaPods stays on `purchasely_flutter` 6.3.0.

### Changed

- The attribute getters (`userAttribute()`, `userAttributes()`,
  `getBuiltInAttribute()`, `getBuiltInAttributes()`) keep a text of digits such
  as `20250115` as a `String`. Before, it came back as a `DateTime`. If your app
  needs a date, call `DateTime.parse`. `2025-01-15` still gives a `DateTime`.
- iOS: the `close` and `closeAll` interceptors get the `closeReason` `'button'`.
  Before, they got `'programmatic'`.
- iOS: an attribute set with `setUserAttributeWithDouble` is read back as a
  `double`, also for a whole number such as `3.0`. Before, it came back as an
  `int`. An attribute saved by an earlier version keeps its type until your app
  sets it again.
- Android: a flow that the user closes with the system back key gives
  `PLYCloseReason.backSystem`.
- Android: a tap beside a dismissible drawer closes it, as on iOS.
- Android: `IN_APP_PURCHASED` arrives only after the payment, not for a pending
  purchase.
- Android: `backgroundColor()` and `progressColor()` show the color that you
  pass. If your app passed another color to compensate, pass the real one.

### Fixed

- `setUserAttributeWithDate` keeps the instant of a UTC date. Before, the hour
  was read as a local hour. A date saved with a wrong hour stays wrong until
  your app sets it again.
- Android: `setUserAttributeWithDouble` and `setUserAttributeWithDoubleArray`
  keep every digit. Before, `1234567.891` was read back as `1234567.9`.
- Android: `back()` works after a `display()` without a `preload()`.
- Android: purchases work again when Google Play comes back. Before, they failed
  until the app restarted.
- Android: after a restart, the SDK sends no stored event while the user refuses
  the analytics purpose. It applies the other refused purposes from the start.
- Android: buttons in a row of percent widths are no longer cut.
- Android: a refused font weight, a Lottie error or a failed haptic feedback no
  longer crashes a screen.
- iOS: texts and buttons no longer disappear from a row of percent widths, and
  column headers no longer disappear from a comparison table.
- iOS: an infinite carousel opens on its first slide, and links and texts below a
  carousel stay visible.

## 6.4.0

Native SDKs: iOS `Purchasely 6.4.0`, Android `io.purchasely:core 6.4.0`.

Full changelog available at https://docs.purchasely.com/changelog.

### Added

- Added `PLYAttribute.pianoVisitorId`, the Piano Analytics visitor ID (MOB-690).
- Forms: `Purchasely.setFormListener(FormListener)` and `clearFormListener()`
  (MOB-975). `onFormSubmitted(formId, values, presentation)` gives every answer
  of a form in one call when the user submits it. A text field gives a
  `String`. A selected option gives its value: a `bool` when the value is `true`
  or `false` (a switch or a radio button), else a `String`. A question with
  several answers gives a `List<String>`.
  A field that is empty or hidden has no entry. A quiz that the user validates
  also calls the listener.
- Added `PLYEventProperties.component_name`, set on `OPTIONS_VALIDATED`.
- Added `androidGestureRecognizers` to `PLYPresentationView` (MOB-830). On
  Android, an inline paywall claims every gesture that starts on it, so a
  parent scroll view does not scroll from there. Pass a tap and a horizontal
  drag recognizer to let vertical drags scroll the parent. Without the
  parameter, nothing changes. iOS ignores it.
- Custom Screens (BYOS): `Purchasely.setCustomScreenProvider(entrypoint:, libraryUri:)`
  runs a Dart entrypoint in its own engine for the `client` steps of
  Purchasely flows and for a displayed `client` presentation. The entrypoint
  calls `Purchasely.runCustomScreen(args, builder)`; the widget navigates with
  `PLYPresentation.executeConnection([connectionId])`, `back()` and `close()`.
  Also `removeCustomScreenProvider()`, `PLYPresentation.connections`
  (`PLYConnection`) and `PLYPresentation.customScreenId`.
  The Custom Screen engine registers the app's plugins. The entrypoint can
  call the `Purchasely` methods (`userLogin`, ...): the plugin of the app's
  engine runs them. The `Purchasely` listeners stay on the app's engine.
  On Android, a plugin that needs an Activity fails in a Custom Screen.

### Deprecated

- `PLYAttribute.atInternetIdClient`: use `pianoVisitorId`. It still works.

### Changed

- `userLogin()` with another user while one is logged in now logs the first
  user out. The native SDKs send `USER_LOGGED_OUT`, then `USER_LOGGED_IN`, and
  clear the user attributes of the first user. Set the attributes of the new
  user after `userLogin()`.
- The built-in attribute `ply_campaigns` replaces `ply_experiments`,
  `ply_number_of_campaigns_displayed`, `ply_campaigns_first_displayed_at`,
  `ply_campaigns_last_displayed_at` and
  `ply_campaigns_last_display_session_number`. `getBuiltInAttributes()` and
  `getBuiltInAttribute()` no longer return them.
- The native SDKs no longer save the answers given in a screen as user
  attributes when the user refuses the `personalization` purpose.
- iOS: closing a flow sends one `PRESENTATION_CLOSED`, not one for each step.
- iOS: campaigns that SDK events trigger no longer depend on the `analytics`
  consent. To stop campaigns, withdraw `campaigns`.

### Fixed

- iOS: an inline paywall (`PLYPresentationView`) no longer crashes with
  `UIViewControllerHierarchyInconsistency` when another window is key, such as
  a closing full-screen paywall. The paywall now attaches to the view
  controller that hosts the view, when the view enters a window.
- iOS: `close()` of a dismissed presentation no longer closes the other loaded
  presentations. Before, it could close an inline paywall on screen.
- iOS: an inline paywall no longer closes on the `PRESENTATION_CLOSED` event
  of another presentation. Examples: a full-screen paywall, or a screen opened
  from the inline paywall. It closes only on its own dismissal.
- Android: `getBuiltInAttributes()` and `getBuiltInAttribute()` no longer fail
  when an attribute contains JSON values, for example the subscriptions of the
  user.

## 6.3.0

Native SDKs: iOS `Purchasely 6.3.0`, Android `io.purchasely:core 6.3.0`.

Full changelog available at https://docs.purchasely.com/changelog/63-subscription-status-listener.

### Added

- Added `PLYPresentation.exposed()` (MOB-676). It tells Purchasely the app
  reached the moment it would have shown a `PLYPresentationType.deactivated`
  presentation (a campaign NONE arm) that it renders itself. It needs the
  presentation returned by `preload()`; a missing handle raises a
  `PlatformException` with code `ARG_INVALID`.
- Added `PLYEventName.EXPERIMENT_ASSIGNED` and `PLYEventName.EXPERIMENT_EXPOSED`,
  and `PLYEventProperties.experiment_id` / `experiment_variant_id` (MOB-676).

- Added `Purchasely.addUserSubscriptionStatusListener` and
  `removeUserSubscriptionStatusListener` (MOB-647). The callback receives a
  `PLYUserSubscriptionStatus` with `isActive`, `reason`
  (`purchased`, `restored`, `expired`, `webRedeemed`, or `null` for a status
  call) and `subscription` (the `userSubscriptions()` type, or `null`). The
  native SDK sends the current status first, then every change.
- Added `PLYDataProcessingPurpose.supportInvestigation` (iOS and Android 6.3.0).
  `allNonEssentials` now includes it natively.

### Deprecated

- `Purchasely.listenToPurchases` and `stopListeningToPurchases`. Use
  `addUserSubscriptionStatusListener`.

### Changed

- Android: `restoreAllProducts` and `silentRestoreAllProducts` now throw a `PlatformException` (`BillingUnavailable`) when Google Play billing is unavailable (no Google account, old Play services). 6.2.0 returned `false`. This comes from the native Android 6.3.0 (#1938). Catch the exception before you upgrade.
- `display()` on a `deactivated` or `client` presentation shows nothing and
  resolves once with an outcome that carries the presentation, no error and no
  purchase result. The native SDK sends `EXPERIMENT_EXPOSED` from it (MOB-676).

### Fixed

- Android: mounting a deactivated or client presentation inline leaves the
  view empty and reports the native outcome. Up to 64 recent deactivated
  inline preload handles remain available for `exposed()`. Calling `display()`
  or `exposed()` with an expired handle returns `ARG_INVALID`.

## 6.2.0

Native SDKs: iOS `Purchasely 6.2.0`, Android `io.purchasely:core 6.2.0`.

### Added

- Added `PLYDataProcessingPurpose.refundHandling` for iOS (requires Purchasely
  iOS 6.2.0). It carries the revoked refund-handling consent flag to the
  backend.
- Added `Purchasely.emit(name, properties)` to send a custom analytics event.
  Pass dates as ISO 8601 strings.
- Added `Purchasely.signPromotionalOfferWithToken` for iOS. It signs over a
  purchase context token and returns `purchaseContextToken` with the signature.
  On Android it resolves with an empty map.

### Deprecated

- `Purchasely.signPromotionalOffer` signs over the anonymous user id. Use
  `signPromotionalOfferWithToken`.

### Fixed

- On iOS, combining `allNonEssentials` with other data processing purposes no
  longer collapses the additional purposes.

## 6.1.1

Native SDKs: iOS `Purchasely 6.1.2`, Android `io.purchasely:core 6.1.1`. No
Dart API change.

### Fixed

- iOS: a drawer, popin or modal closed by its close button, a close action or
  a tap on the background now removes the SDK window and sends
  `PRESENTATION_CLOSED` (iOS SDK 6.1.2, Purchasely-iOS#790). With 6.1.0, a
  transparent window stayed over the app and blocked every tap, and the close
  event never fired.

## 6.1.0

Brings the Flutter plugin to Purchasely 6.1.0: the anonymous user id, the API
proxy, the Web2App redemption listener and the two redemption analytics
events. Native SDKs: iOS `Purchasely 6.1.0`, Android
`io.purchasely:core 6.1.0`.

### Added

- `Purchasely.apiKey(key).anonymousUserId(id, override: false)` — sets the
  anonymous user id the SDK reports for this device. `id` must be a canonical
  UUID string; the native bridge parses it and skips the modifier with an error
  log when it is not, and `start()` still succeeds. The SDK stores the id
  uppercase and applies it only when the device holds no anonymous id yet,
  unless `override` is `true`.
- `Purchasely.apiKey(key).proxy(api)` — routes Purchasely API traffic through a
  proxy instead of `api.purchasely.io`, for a region where that host is
  unreachable, such as mainland China. Only the API host changes; the paywall
  host and the tracking host stay on production. `https` only. `api` is
  **nullable**, and the three states are distinct: a url routes, `null` clears
  it back to `api.purchasely.io`, and never calling the modifier leaves the
  current setting untouched. A string that will not convert to a URL is refused
  with an error log and the option is skipped — never passed as `null`, which
  would silently disable a proxy the app asked for.
- `Purchasely.apiKey(key).appHandlesRedemptionAlert(handles)` — decides who
  shows the outcome of a Web2App redemption. `false` (the default) keeps the SDK
  popin; `true` shows nothing so the app renders its own result screen.
- `Purchasely.apiKey(key).webRedemptionListener(cb, [appHandlesRedemptionAlert])`
  — reports the outcome of a Web2App redemption
  (`{scheme}://ply/redeem/{token}`) as a `PLYWebRedemptionResult`. The SDK calls
  the listener on the main thread, exactly once per settled redemption. The
  modifier subscribes **at chain time, before `start()` is called**, because a
  redemption can settle *during* `start()` — from a cold start the
  `ply/redeem` link itself triggered, or from a token a previous launch left
  pending. The optional second argument is a shorthand for
  `appHandlesRedemptionAlert`. A redemption deeplink is not subject to
  `allowDeeplink`. `errorMessage` for an expired link can carry a masked email
  address **on both platforms** — show it to the user, never forward it to an
  analytics stack or a crash reporter, and never gate that rule on a platform
  check. `REDEMPTION_FAILED` drops the hint on both platforms.
- `Purchasely.addWebRedemptionListener(cb)` /
  `Purchasely.removeWebRedemptionListener()` — the same listener, registered at
  runtime. Secondary path, for an app that has to swap the listener while the
  SDK already runs; a redemption settling during `start()` is then missed.
- `PLYEventName.REDEMPTION_CONSUMED` and `PLYEventName.REDEMPTION_FAILED`, with
  their payload on the new `PLYEventProperties.redemption`. Both are new on the
  two native platforms in 6.1.0.
- `PLYSubscriptionSource.webCheckoutStripe` — a subscription bought through
  Purchasely web checkout. A Web2App redemption grants subscriptions from
  exactly this source, so `PLYWebRedemptionContext.subscription` is the payload
  most likely to carry it.

### Breaking

- **`PLYSubscriptionSource` gained a case in the middle, so `none` moved from
  index 4 to index 5.** The declaration order is the wire contract: both native
  SDKs send this as an Int index and both put their web-checkout case at 4
  (Android `StoreType.WEB_CHECKOUT_STRIPE`, iOS `PLYSubscriptionSource.stripe`)
  with `none` at 5, so Dart had to match. Two consequences for integrators:
  - An **exhaustive `switch`** over `PLYSubscriptionSource` without a `default`
    stops compiling until you add a `webCheckoutStripe` arm. This is the good
    kind of break: it is exactly the code that would otherwise have silently
    mishandled a web-checkout subscription.
  - Any value **persisted as `PLYSubscriptionSource.index`** now decodes one
    case off for `none`. Persist `.name`, not `.index`, if you store it.

  Before this change a web-checkout subscription decoded to `none` on both
  platforms — index 4 used to be `none` on the Dart side, and the Android bridge
  mapped that store type to `null`. So the source was silently unusable; it is
  not a behaviour you can have depended on.

### Changed

- `PLYSubscription`, `PLYProduct` and `PLYSubscriptionSource` moved into the
  `src/ply_models.dart` library part, and the Web2App redemption types into
  `src/web_redemption.dart`, so the start builder can register the redemption
  listener without a circular import. The public API is unchanged: every type is
  still exported from `package:purchasely_flutter/purchasely_flutter.dart`.
- `PLYSubscription.purchaseToken`, `nextRenewalDate` and `cancelledDate` are
  documented as nullable. `purchaseToken` is Android-only: the native iOS
  `PLYSubscription` has no purchase token property, so the iOS bridge cannot
  emit the key and never did. This affects `userSubscriptions()` and
  `userSubscriptionsHistory()`, not only a redemption context. The Dart fields
  were already declared nullable, so nothing breaks — the documentation now
  matches the runtime behaviour.
- The subscription mappers are deduplicated across the three layers, since a
  redemption context carries the same subscription type as `userSubscriptions`:
  `plySubscriptionFromMap` in Dart, `transformSubscriptionToMap` in Kotlin, the
  existing `PLYSubscription.toMap` on iOS. `userSubscriptions()` therefore now
  reads the revenue/duration aggregates it previously hard-nulled; Android
  already sent them, since both native calls share one mapper.

Full changelog available at https://docs.purchasely.com/changelog

## 6.0.0

First stable release of Purchasely 6.0.
- Updated iOS Purchasely SDK to 6.0.0.
- Updated Android Purchasely Core SDK to 6.0.1.
- Updated bridge version to 6.0.0.
Full changelog available at https://docs.purchasely.com/changelog/60-12-month-commitment-and-personalized-tags

## 6.0.0-rc.3

- Aligns the Flutter package and native bridge version with 6.0.0-rc.3.
- Keeps the iOS and Android Purchasely SDK dependencies pinned to 6.0.0-rc.3.

## 6.0.0-rc.2

First release candidate for Purchasely 6.0. Adapts the Flutter plugin to the
Purchasely 6.0 native SDKs (iOS `Purchasely 6.0.0-rc.3`, Android
`io.purchasely:core 6.0.0-rc.3`, both published on public repositories).

Breaking changes are limited to the paywall surface — starting the SDK, the
presentation lifecycle (display / preload / close), and the action interceptor.
Highlights:

- **Start** with the fluent builder: `Purchasely.apiKey('…').runningMode(…).start()`.
- **Default running mode is now `observer`** (was `full`) — pass
  `.runningMode(PLYRunningMode.full)` to keep Purchasely handling and validating purchases.
- **Presentations** use `PLYPresentationBuilder.placement(id).build()` then
  `.preload()` / `.display([PLYTransition])`, resolving to a `PLYPresentationOutcome`.
- **Action interceptor** is now per-kind: `Purchasely.interceptAction(kind, handler)`
  returning a `PLYInterceptResult`.
- **Removed** `presentSubscriptions()` and
  `displaySubscriptionCancellationInstruction()`.
- **Kept** `clientPresentationDisplayed(presentation)` /
  `clientPresentationClosed(presentation)` — same names as v5; pass the
  `PLYPresentation` returned by `preload()`.

Full migration guide: https://docs.purchasely.com/docs/migrating-from-v5-to-v6-flutter

## 5.7.3
- Updated iOS Purchasely SDK to 5.7.4.
- Updated Android Purchasely Core SDK to 5.7.4.
- Updated bridge version to 5.7.3.
Full changelog available at https://docs.purchasely.com/changelog/57

## 5.7.2
- Updated iOS Purchasely SDK to 5.7.2.
- Updated Android Purchasely Core SDK to 5.7.3.
- Updated bridge version to 5.7.2.
Full changelog available at https://docs.purchasely.com/changelog/57

## 5.7.1
- Updated iOS Purchasely SDK to 5.7.1.
- Updated Android Purchasely Core SDK to 5.7.1.
- Updated bridge version to 5.7.1.
Full changelog available at https://docs.purchasely.com/changelog/57

## 5.7.0
- Updated iOS Purchasely SDK to 5.7.0.
- Updated Android Purchasely Core SDK to 5.7.0.
- Updated bridge version to 5.7.0.
Full changelog available at https://docs.purchasely.com/changelog/57

## 5.6.2
- Updated iOS Purchasely SDK to 5.6.4

Full changelog available at https://docs.purchasely.com/changelog/56

## 5.6.1
### iOS
- Updated iOS Purchasely SDK to 5.6.2
- Fixed an issue where the presentationViewed event was not triggered multiple times when displaying prefetched screens repeatedly.

## 5.6.0
- Added conditional visibility for paywall components based on user attributes and built-in attributes.
- Debug mode: New method `setDebugMode` to enable debug screen view.
Full changelog available at https://docs.purchasely.com/changelog/56
## 5.5.1
### Android
- Fixed visibility issue of web checkout related parameters in PLYPaywallActionParameters
## 5.5.0
### Event Tracking Enhancements
Improved reliability and consistency across all event tracking, especially for PRESENTATION_VIEWED.
Enhanced purchase event tracking with better context preservation.
Optimized event batching and retry logic to ensure all events are sent, even in cases of network loss or server unavailability.
### iOS
This release introduces significant improvements in paywall rendering, data reliability, and thread safety.
#### Minimum iOS Version
The minimum supported iOS version is now 13.4 (and tvOS 13.4).
This change enhances performance, stability, and testing capabilities.
Our analysis shows that this update affects almost no existing integrations — we have already contacted the only affected client directly.
#### Improvements
- Improved thread safety when updating UI components to prevent background-thread crashes.
- Fixed missing presentation data in receipts and event payloads, improving data accuracy.
### Android
This release delivers major improvements in paywall rendering, network reliability, and build consistency.
#### Kotlin 2.0 Minimum
To compile Purchasely SDK you must use Kotlin 2.0 or higher.
The SDK now uses Kotlin 2.1, and we plan to upgrade to 2.2 in Q1 2026 to stay aligned with Kotlin’s frequent releases and dependency updates.
#### Web Checkout with Stripe Support
Introduced a complete web checkout flow powered by Stripe, including receipt validation and flow tracking.
[Get started with Web Payments for U.S. customers](https://docs.purchasely.com/docs/web-checkout)
## 5.4.0
### GDPR & Privacy Levels
The SDK now offers built-in support for handling privacy levels.
This enables developers to adapt their user experience to different GDPR requirements and to better manage user consent directly within Purchasely.
Documentation and integration details are available in our updated privacy guide.
### Safe Areas Handling
You can now choose whether Purchasely screens should respect the system’s safe areas (e.g. notch, home indicator, or system bars).
This provides greater flexibility for developers who want tighter control over screen layout and presentation.
## 5.3.3
### iOS
- Resolved an issue where the close action did not behave as expected in a Flow.
## 5.3.2
### Android
- Resolved an issue where the open placement action might return an incorrect associated screen
- Improved invalidating presentations cache
### iOS
- PLYPresentationAction integrates now the closeAll action
- Tap handling is debounced to prevent accidental double-taps
- Guards against duplicate campaign launches in edge cases
- The openPlacement action now carries the placementVendorId
## 5.3.1
### Fixes
- Fixed a switch missing case error related to PLYPresentationActionParameters on iOS.
## 5.3.0
### 🚀 Introducing Flows
We’re introducing Flows, a powerful new feature that lets you orchestrate personalized, multi-screen journeys directly from the Purchasely Console.
Whether you're onboarding users, promoting offers, or guiding upgrades, Flows are tailored to user behavior and lifecycle stages.
>  ⚠️ **Important**
>  Flows is currently available in beta and accessible only to selected customers.
> If you're interested in early access, please reach out to the Purchasely team.

### 🖥️ Enhanced Presentation Display API
A new display method has been added to PLYPresentation objects, enabling immediate rendering of pre-fetched presentations.
>  ⚠️ **Important**
> This API is required when using the Flows feature.
> It ensures presentations are displayed according to their designated mode (e.g. push, modal, fullscreen, etc.) and handles the Flow's lifecycle and navigation state seamlessly

### 💳 Web Checkout Action
The Screen Composer’s new Web Checkout Action makes it effortless to turn any button into a purchase flow that suits your business. With a few clicks you can choose between:
a Stripe integration complete with native Purchasely support and built-in A/B-test and conversion tracking
any other web-billing provider you already use without conversion tracking
For customers in the U.S., this update is fully compliant with Apple’s latest policy: they can now subscribe outside the App Store via a web checkout flow.
Simply drag the Web Checkout Action onto your screen, map it to the button of your choice, and configure the SDK to open your chosen URL.
Whether you select “Stripe” for consolidated analytics in your Purchasely dashboard or “Other” to keep using an existing billing solution, setup is literally as simple as pasting in a link.

Behind the scenes, Purchasely’s Stripe Web Checkout integration ensures your web-based transactions feed directly into our A/B-testing dashboard alongside in-app data. Ensuring that you see end-to-end funnel performance without any extra wiring.
If you prefer a different provider, the SDK will hand off users to whatever URL you specify, leaving conversion logging to your own systems.

### 🎨 Asset Prefetching for Seamless UX
To deliver smoother transitions, the SDK now automatically preloads image assets prior to presenting a screen with Purchasely.fetchPresentation(), minimizing perceived latency and visual flickering.

### 🔧 Stability & Performance Improvements
This release includes various stability improvements, internal refinements, and minor bug fixes to enhance overall reliability and developer experience.

## 5.2.0
### 🎯 Introductory, Promotional, and Regular Offers — All on One Paywall

Present the right pricing to the right user, all through a single paywall.
The SDK now automatically selects and displays Introductory, Promotional, or Regular offers based on user eligibility — simplifying configuration and maximizing relevance.

### 🔁 Dynamic Offerings

With [Dynamic Offering](dynamic-offering), you can now define in real-time which Offering a user should see.
This drastically reduces the number of paywalls you need and enables a cleaner, more scalable monetization setup.

### 📱 Support for Google Billing v7

Upgraded to Google Play Billing Library v7, ensuring compatibility with the latest billing features and improvements.

### 🛠 Fixes & Improvements

- Add the ability to compare the offer of plan A to the price of plan B with tags `OFFER_DISCOUNT_PERCENTAGE` and `OFFER_PRICE_COMPARISON`, like `{{OFFER_DISCOUNT_PERCENTAGE(plan_a, plan_b, offer_from_a)}}`

#### iOS

- Enhanced eligibility system for more accurate offer selection
- Improved image loading performance
- Fixed an issue where the subscription view could throw an error in certain cases
- Corrected misleading error logs related to image loading
- Resolved a price rounding inconsistency
- We've also added a fix for a rare issue caused by a bug in iOS 18.4.1, where StoreKit could fail to respond when fetching products. This could prevent the SDK from starting correctly. The SDK now includes a safeguard to handle this situation gracefully.

#### Android

- Smarter and more consistent background color management ensures a polished look across all devices.
- Enhanced handling of deep links to prevent them from being triggered multiple times in certain edge cases, improving navigation reliability and user experience.
- Fix a potential display issue when using a carousel inside a tab layout
## 5.1.2
### Android
- Fix surveys events properties
## iOS
- Fix surveys events properties
- Added check to prevent multi start call
- Added result callback to userLogout method
## 5.1.1
### Android
- Fix image display issue between default and selected state
## iOS
- Improved Event System
- Enhanced Stability & Reliability
## 5.1.0
## 🚀 Campaigns Support
Introducing our powerful new Campaigns feature, enabling you to launch targeted in-app campaigns for specific audiences or all users right at app launch.
- Works just like deep links:
  - Simply call `Purchasely.allowCampaigns(true)` to enable campaigns.
- Gain more control over campaign displays:
  - Use `Purchasely.uiHandler` for custom UI management.
## 📊 Enhanced Built-in Attributes
Get deeper insights into user interactions with new built-in attributes for analytics and event tracking:
- **Display & Dismissal Tracking:**
  - Number of displays and dismissals per screen
  - Number of displays and dismissals per placement
- **Last Display Date Tracking:**
  - Last display timestamp per screen
  - Last display timestamp per placement
- **A/B Testing Insights:**
  - A/B tests viewed with their variant ID
  - Latest A/B test and variant viewed
## 🆕 New Public API Method: `clearBuiltInAttributes`
Now you can reset built-in attributes easily when needed. Purchasely automatically calls this method when `Purchasely.userLogout()` is triggered.
## 5.0.6
### Android
- Removed module's package name from their manifest to avoid conflicts with namespace declarations.
## 5.0.5
### Android
- Restore Google Store by default if no android store are specified in `Purchasely.start()`
### iOS
- Add InAppRenewed event
## 5.0.4
### Android
- Specified explicit namespace declarations for all SDK modules in Gradle.
- App Started Event: Delayed the triggering of AppStartedEvent until the SDK is fully configured.
- Open Placement Action: Resolved an issue where the open placement action was triggered with an incorrect ID.
- Various enhancements and optimizations to boost stability and performance.
### iOS
- Improved GIF handling – Fixed an issue where GIFs sometimes played at incorrect speeds and ensured proper display even when missing the expected file extension.
- Optimized receipt processing
- Default option selection – Fixed an issue where the default option selection for multiple option component wasn't properly set.
## 5.0.3
- User Attributes Listener: Introduced a callback to notify when a user attribute is added or removed.
- General performance enhancements and bug fixes.
## 5.0.2
Improvements and bug fixes.
## 5.0.1
### Fixes
- Placement ID issue that could return the wrong screen in some cases.
- Event count issue for "presentation viewed."
### Improvements
- Optimization for non-subscription and in-app purchase apps.
- General performance enhancements
## 5.0.0
Explore the full details of this release in our [changelog](https://docs.purchasely.com/changelog/500).
## 5.0.0-rc01
Explore the full details of this release in our [changelog](https://docs.purchasely.com/changelog/500-rc01).
## 4.5.1
- Various improvements and bug fixes to enhance performance and stability.
## 4.5.0
- Markdown: Enhanced text formatting capabilities by supporting markdown syntax for bold, italic, strikethrough, and links. Reach out to the Customer Success Team to activate it for your account.
- Amount Tag Pricing: Improved price display on AMOUNT tag by hiding decimals when the price is a whole number.
- Various enhancements and optimizations to boost stability and performance.
## 4.4.1
- Fix method `userSubscriptions` on iOS platform.
## 4.4.0
- **Audience Targeting**: Added capability to segment audiences based on user's country and purchase history.
- **UI Enhancements**:
     - Introduced a customizable header button as an alternative to the default close button.
- **Subscription Management**: New method `userSubscriptionsHistory` allows retrieval of expired subscriptions.
### Android
- **Google Play Billing**: Upgraded to version 6.
- **Paywall Engine**: Improved paywall engine for better performance.
## 4.3.4
### Fixes for Android
- Fixed presentations cache.
### Fixes for iOS
- Resolved a bug that caused the discount percentage to display incorrectly for users using the pay as you go payment method.
- Corrected a text color display issue occurring when switching between dark mode and light mode in the operating system while viewing the paywall.
## 4.3.3
### Fixes
- Invalidate subscriptions cache and built-in attributes when calling Purchasely.userLogin() or Purchasely.userLogout().
- Fix background an progress color when opening a presentation from another one with the action open_presentation or open_placement.
## 4.3.2
Improvements and bug fixes.
## 4.3.1
Improvements and bug fixes.
## 4.3.0
### 🕒 User Centric Countdowns
Countdowns tailored to individual users have been implemented, enabling personalized timers based on user attributes.
Example: users may have 24 hours to subscribe to an offer following their initial subscription.
### Improvements and Optimizations
Numerous enhancements and optimizations are being implemented to elevate the user experience.
## 4.2.5
### Fixes for Android
- Fix possible crash with paywall action interceptor if user tap multiple times on same button
## 4.2.4
### Fixes for iOS
- minor bug fixes
## 4.2.3
### Fixes for Android
- Incorrect offer selected when purchasing a developer determined offer (eligible to all users) but also eligible to introductory offer (eligible to new users only). This impact the Winback/Retention offer feature of Purchasely where the offer chosen may be replaced by an introductory offer when the user never subscribed before
### Fixes for iOS
- minor bug fixes
## 4.2.2
Improvements and bug fixes.
## 4.2.1
Improvements and bug fixes.
## 4.2.0
### 🌙 Native Dark Mode Support for Presentations

Dark mode support has been implemented for screens & paywalls, automatically adapting to the user’s system settings for an improved viewing comfort. In the Console, you can now define 2 color sets (light & dark) for the same paywall.

Developers can override the default setting with `Purchasely.setThemeMode(PLYThemeMode.dark);` or `Purchasely.setThemeMode(PLYThemeMode.light);`, enabling more control over the app’s appearance and accommodating user preferences

### 🔍 Augmented Session User Attributes

Additional attributes have been added to track user session activity.

These attributes provide detailed insights into user engagement with the app, like session frequency, interaction with paywalls, and purchase activities.

This level of detail aids in fine-tuning user engagement strategies and understanding user behavior patterns more accurately

### 🏷 Tags System Extended to All Labels

The tags system has been expanded to include all label types, allowing for dynamic display of pricing, introductory offers or promotional offers for any plan any where in the paywalls (an not only in the buttons). This update gives more flexibility in UI customization and dynamic content presentation.

## Improvements and Optimizations

**🔄 New `batchCustomUserId` Attribute for External Integrations**: Enhances data syncing with external systems.

🔧 **Setting a StoreKit version is now mandatory**
You must know explicitly set a StoreKit setting on SDK initialization
```dart
await Purchasely.start(
          apiKey: 'YOUR_API_KEY', storeKit1: true); // true for StoreKit 1, false for StoreKit 2
```
## 4.1.3
🚨 Important: This SDK version uses StoreKit 2 by default. Read the [documentation](https://docs.purchasely.com/quick-start-1/sdk-configuration/storekit-2) for more information.
If you did not configure StoreKit 2 in Purchasely console, the SDK will fallback to StoreKit 1.

### Fixes for Android:
- Solved attributes for integration like Adjust, CleverTap, etc.
## 4.1.2
🚨 Important: This SDK version uses StoreKit 2 by default. Read the [documentation](https://docs.purchasely.com/quick-start-1/sdk-configuration/storekit-2) for more information.
If you did not configure StoreKit 2 in Purchasely console, the SDK will fallback to StoreKit 1.

### Fixes for iOS:
- Close button always visible even when deactived on Purchasely console
- Infinite loader when cancelling purchase

### Fix for Android:
- Possible crash when saving user attributes if application was compiled with Java 8 due to Kotlinx Serialization [issue](https://github.com/Kotlin/kotlinx.serialization/issues/2326)
## 4.1.1
🚨 Important: This SDK version uses StoreKit 2 by default. Read the [documentation](https://docs.purchasely.com/quick-start-1/sdk-configuration/storekit-2) for more information.
If you did not configure StoreKit 2 in Purchasely console, the SDK will fallback to StoreKit 1.

## Improvements:
- Purchase with promo offer
- `isEligibleForIntroOffer` method
- Metadata handling for 'Use your own paywall'

### iOS only:
- `signPromotionalOffer` method

### Android only:
- Added `subscriptionOffer` to Paywall Action Interceptor parameters
## 4.0.1
🚨 Important: This SDK version uses StoreKit 2 by default. Read the [documentation](https://docs.purchasely.com/quick-start-1/sdk-configuration/storekit-2) for more information.
If you did not configure StoreKit 2 in Purchasely console, the SDK will fallback to StoreKit 1.
### Major fix
In this release, we have addressed a bug affecting the purchase action while using the SDK in Observer mode. Please update to this version if you are in paywall observer mode.
## 4.0.0
🚨 Important: This SDK version uses StoreKit 2 by default unless you have not setup credential for SK2 in Purchasely console.
🚧 Important: Documentation for this release is in progress and will be available in early September. Some methods and properties have undergone changes. Detailed information will follow soon.
### Google Play Billing v5 Integration
Version: Purchasely SDK 4.0.0 now integrates with Google Play Billing v5 (5.2.1). This ensures you have access to the comprehensive features introduced in the latest version of Google's in-app subscriptions.
Action Required: Review your plans on the Purchasely console to confirm the presence of a basePlan identifier.
### StoreKit 2 by default
On iOS devices running with iOS 15+, Purchasely SDK uses StoreKit 2 by default.
Please, follow our documentation to upload your private key and do all necessary steps for StoreKit 2 on Purchasely console.
### Promo Offers (Exclusive for Google and Apple)
New Feature: Excitingly, we're introducing support for promotional offers on AppStore Connect and developer determined offers on Google Play Console.
Action Required: When setting up your developer determined offers in the Google Play Console, make sure to tag them as "ignore-offer". This ensures that the Purchasely SDK doesn't automatically apply them to all your paywalls. Instead, they'll be used exclusively where you've specified.
### iOS Eligibility Management
Streamlined and restructured for products, providing a more coherent and optimized experience.
### Presentation lifecycle handling
- `Purchasely.hidePresentation()` to hide a paywall.
- `Purchasely.showPresenttation()` to display hidden paywall.
- `Purchasely.closePresentation()` to close definitely paywall displayed (needs to call fetchPresentation to display it again).
### Is Anonymous
Add method `Purchasely.isAnonymous()`: Promise<boolean> to know if your user is currently anonymous or not for Purchasely.
### Android Build Configuration Update
Kotlin: Upgraded to 1.7.2.

## 1.7.1
### Fixes on Android
- Improve paywall engine for default selected plan on display
- A/B test data for a flow of paywalls
- - Now, you can override paywall closing **after a purchase** with `PaywallActionInterceptor`
- Performance improvements on  Purchasely.start() method to retrieve application configuration and google products (pricing and offers)

## 1.7.2
### Enhancements on Android
- Update Exoplayer dependency to 2.19.0 in player module
- Update player module to compile with SDK 33
- Use countdown tag for any labels in your paywalls
### Enhancements on iOS
- Improve eligibility check for introductory and promo offers
- Fixes a bug affecting the price display depending on time period
## 1.7.1
### Fixes on Android
- Improve paywall engine for default selected plan on display
- A/B test data for a flow of paywalls
- - Now, you can override paywall closing **after a purchase** with `PaywallActionInterceptor`
- Performance improvements on  Purchasely.start() method to retrieve application configuration and google products (pricing and offers)

## 1.7.0
### Features

- Support of GIF format for enhanced media capabilities.
- 🇳🇱 Dutch (NL) Language Support - The SDK now includes language support for Dutch localization.
- `TRIAL_PRICE` Tag Enhancement - The `TRIAL_PRICE` tag has been updated to consider the introductory price if both a free trial and an introductory price are configured for a subscription on the Google Play Console.
- `QUARTERLY_AMOUNT` Tag - The new `QUARTERLY_AMOUNT` tag has been added to provide the equivalent subscription price in quarter like it is already possible in daily, weekly, monthly and yearly. PLYPlan now contains the method `quarterlyEquivalentPrice()` to retrieve the value
- `AIRSHIP_USER_ID` Attribute - An `AIRSHIP_USER_ID` attribute has been introduced to facilitate integration with Airship.

### Fixes

- Carousel paywall restoration - Paywalls with a carousel are now correctly restored when navigating back within the app.
- Event emission fix - Restoration or Purchase events were not emitted correctly if performed consecutively
- We also fix several issues, the main one is our SDK is now available starting with iOS 11 (the past couple of releases are only available for iOS13+).
## 1.6.2
- Fix paywall display on Android with fetchPresentation
## 1.6.1
- Fix iOS compilation issue
## 1.6.0
- Auto import of your subscriptions at the first launch of the SDK
- Ukrainian language added
## 1.5.2
### Fixes
- `fetchPresentation()` method for Android to open a paywall asynchronously
- `closePaywall()`, which hides the paywall by default on Android, can now take optional boolean argument to close the paywall definitively and prevent it from being open again with `onProcessAction()`
- Remove paywalls from background tasks on Android when closed
- Remove `subscription_status` attribute from Subscription (temporary until available on all platforms)
## 1.5.1
Add optional argument to closePaywall() method to close definitively the paywall
## 1.5.0
### New features
- Fetch presentation before displaying it
- Disable specific placement or audience to not show a paywall
- Display your own paywall with Purchasely placements
## 1.4.2
🇮🇱 Hebrew language supported
🐞 Under the hood, we provide some stability improvements and several bug fixes
## 1.4.0
🔌 We have added the integration of mparticle, Branch and Customer.IO and you can now send user id or device id attributes for Amplitude
👤️ You can now send custom user attributes to our SDK with Purchasely.userAttributes() they will soon be used for a new feature.
## 1.3.2
⚠️ Important Patch fix on android to receive a callback on paywall display for a purchase, restore or cancel result
## 1.3.1
📈 Some new properties have been added to our SDK events, focusing on session and screen durations to help you understand when and how a user converts.
⭐️ A new public method has been added to help us understand your users premium content usage. This method userDidConsumeSubscriptionContent() should be call whenever your user is using a feature or content that is protected behind a paywall.
🐞 Minor fixes, mainly regarding our `contentId` that previously could not be sent in particular contexs.
## 1.3.0
### Previews

If your app already integrates deeplinks from Purchasely, you can now scan our new QR Code available in your Purchasely console to preview your drafted paywalls directly in your app.

### Eligibility for introductory offers

Beforehand, it was not possible to check if your current user is eligible for introductory offers. You can know check directly with a property added to `PLYPlan` called `isEligibleForIntroOffer`. Furthermore, Your paywalls will only display introductory offers automatically to clients eligible to.

### 3rd parties integrated
New 3rd parties have been integrated: `Sendinblue`, `Iterable`, and `AT Internet`

#### `PRESENTATION_CLOSED` SDK Event added

A new event has been added to let you know when your current user has tapped on the close button.

### Stability improvements and bug fixes

Under the hood, we provide some stability improvements and several bug fixes, focusing on Sandbox receipt errors.
## 1.2.5
Fix: Paywall action interceptor for promo code on Android
## 1.2.4
Fix: non Mac M1 support.

## 1.2.3
Fix: add static_framework to the iOS podspec.

## 1.2.2
Fix: add product linked to a subscription for iOS devices

## 1.2.1
### New integrations
This version also adds support for new third party integrations:
- [Mixpanel](https://docs.purchasely.com/integrations/mixpanel)
- CleverTap

## 1.2.0
### A/B Tests
This version brings native A/B tests to Purchasely. No need to use another tool, you can do it all and pilot it from Purchasely.
With our A/B tests you can
1. Easily start new tests without having to republish your app
2. Monitor the performance of it in terms of conversion to trial / trial to paid / renewal
3. Finish a test and chose which variant to apply

This is great to:
- Increase revenues by finding the right price point for your products
- Increase install to trial by finding the right composition / texts / visuals that present best your offers

No need for developer, everything is done from our console.
A/B tests are applied on _Placements_ that we brought to you with SDK 1.1.0. If you app already use them, you have nothing else to do but to upgrade SDK to 2.2.0 that essentially brings internal tracking.

> ⚠️ This feature will be activated in your console very soon.
> If you want it now, please request the support using the chat in the console.

### New integrations
This version also adds support for new third party integrations:
- [Adjust](https://docs.purchasely.com/integrations/adjust), improved support with native integration
- [Appsflyer](https://docs.purchasely.com/integrations/appsflyer)
- [OneSignal](https://docs.purchasely.com/integrations/onesignal)

## 1.1.0
We are introducing a new feature: **Placements**
Placements allows you to override the default paywall at specific locations in your apps (aka placements) instead of calling a paywall by its id (or not and get one default paywall by app).

First you define different placements where your paywalls are called from within your app like Home, Settings, Article, On boarding…
The method is almost exactly the same then the one you already use for a presentationController with an Id:

```dart
await Purchasely.presentPresentationForPlacement('your_placement_id');
```
Then you declare them in the [console](https://console.purchasely.io/) and define which paywall you want for which placement.
## 1.0.1
Display paywalls in fullscreen
## 1.0.0
First version of Purchasely Flutter SDK with integration of Purchasely SDK Android and iOS 3.0.0
Full documentation is available here: https://docs.purchasely.com/
