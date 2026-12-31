import Foundation
import Flutter
import UIKit
import Purchasely


class NativeView: NSObject, FlutterPlatformView {
    private var _containerView: NativeContainerView
    private var _controller: UIViewController?
    private let _requestId: String?
    // Guards against double-emitting onDismissed: a re-attached controller can deliver again.
    private var _didEmitDismissed = false
    private var _didEmitPresented = false

    init(
        frame: CGRect,
        viewIdentifier viewId: Int64,
        arguments args: Any?
    ) {
        _containerView = NativeContainerView(frame: frame)
        _requestId = (args as? [String: Any])?["requestId"] as? String
        super.init()

        // No `.presentationClosed` event delegate: that event is global (a full-screen
        // paywall or a screen opened from this one sends it too). For a screen in
        // `inline_paywall` display mode, iOS SDK 6.3 sends this presentation's own
        // `onDismissed` on its close paths, once the controller leaves its parent
        // (see `removeOnCloseRequest`).

        // The inline native view is built from a Presentation that was already
        // loaded (via `preload`) and is keyed by the Dart requestId.
        // Creation-param contract: `{ "requestId": <String> }`.
        self._controller = SwiftPurchaselyFlutterPlugin.presentationController(for: args)

        // Surface the embedded outcome through the SAME presentation-events sink
        // and envelope shape as the full-screen path, keyed by the request's
        // `requestId`, so the Dart `onDismissed` callback (and the pending
        // `display()` future) fire for the inline path too.
        if let requestId = _requestId,
           let presentation = SwiftPurchaselyFlutterPlugin.loadedPresentations[requestId] {
            presentation.onDismissed = { [weak self, weak controller = _controller] outcome in
                self?.emitDismissed(requestId: requestId, outcome: outcome)
                // A dismissal can come without onCloseRequested (a nested purchase on a screen
                // not in `inline_paywall` mode): remove the paywall too. No-op once removed.
                DispatchQueue.main.async { self?.closeRequested(for: controller) }
            }
        }

        if let controller = _controller {
            // UIKit requires the parent to be the view controller that hosts the container,
            // known only once Flutter puts the container in a window.
            _containerView.onMovedToWindow = { [weak self, weak controller] in
                self?.attachToHost(controller)
            }

            if let requestId = _requestId,
               let presentation = SwiftPurchaselyFlutterPlugin.loadedPresentations[requestId] {
                removeOnCloseRequest(presentation, controller: controller)
            }
        }

        UIDevice.current.beginGeneratingDeviceOrientationNotifications()
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(orientationDidChange),
            name: UIDevice.orientationDidChangeNotification,
            object: nil
        )
    }

    @objc private func orientationDidChange() {
        guard let controller = _controller else { return }
        // Give Flutter time to resize the UiKitView, then force the controller to re-layout
        DispatchQueue.main.asyncAfter(deadline: .now() + 0.1) { [weak self] in
            guard let self = self else { return }
            let newSize = self._containerView.bounds.size
            controller.view.frame = self._containerView.bounds
            controller.viewWillTransition(to: newSize, with: NoAnimationTransitionCoordinator(containerView: self._containerView))
            controller.view.setNeedsLayout()
            controller.view.layoutIfNeeded()
            // Also force all subviews deep in the hierarchy to relayout
            self.forceLayoutRecursive(controller.view)
        }
    }

    private func forceLayoutRecursive(_ view: UIView) {
        for subview in view.subviews {
            subview.setNeedsLayout()
            subview.layoutIfNeeded()
            forceLayoutRecursive(subview)
        }
    }

    func view() -> UIView {
        return _containerView
    }

    /// Shows `controller` once the container is in a window, as a child of the view
    /// controller that hosts the container. The key window's root is not that host
    /// while another window is key (a closing full-screen paywall): UIKit then raised
    /// `UIViewControllerHierarchyInconsistency` when Flutter inserted the container.
    func attachToHost(_ controller: UIViewController?) {
        guard let controller = controller, _controller === controller else { return }
        let host = NativeView.hostViewController(of: _containerView)
        if controller.parent !== host || controller.viewIfLoaded?.superview !== _containerView {
            if controller.parent != nil, controller.parent !== host {
                controller.willMove(toParent: nil)
                controller.removeFromParent()
            }
            attachController(controller, to: host)
        }
        emitPresentedOnce()
    }

    /// The nearest view controller up the responder chain: the parent UIKit checks.
    private static func hostViewController(of view: UIView) -> UIViewController? {
        var responder = view.next
        while let current = responder {
            if let controller = current as? UIViewController { return controller }
            responder = current.next
        }
        return nil
    }

    /// Synthesises `onPresented` once, when the view is first mounted in a window, so the
    /// Dart `onPresented` callback fires for the inline path too (parity with full-screen).
    private func emitPresentedOnce() {
        guard !_didEmitPresented, let requestId = _requestId,
              let presentation = SwiftPurchaselyFlutterPlugin.loadedPresentations[requestId] else { return }
        _didEmitPresented = true
        SwiftPurchaselyFlutterPlugin.emitPresentationEvent([
            "event": "onPresented",
            "requestId": requestId,
            "presentation": SwiftPurchaselyFlutterPlugin.presentationMap(
                presentation, requestId: requestId),
        ])
    }

    /// Emits the `onDismissed` envelope once, mirroring the full-screen path.
    /// Only the loaded handle is dropped: the request and its contentId stay
    /// registered so a Dart-side re-display() of the same handle keeps its
    /// original source (placement/screen) — same policy as the full-screen path.
    private func emitDismissed(requestId: String, outcome: PLYPresentationOutcome) {
        guard !_didEmitDismissed else { return }
        _didEmitDismissed = true
        let presentation = SwiftPurchaselyFlutterPlugin.loadedPresentations[requestId]
        SwiftPurchaselyFlutterPlugin.emitPresentationEvent([
            "event": "onDismissed",
            "requestId": requestId,
            "outcome": SwiftPurchaselyFlutterPlugin.outcomeMap(
                outcome, presentation: presentation, error: nil, requestId: requestId
            ) as Any?,
        ])
        SwiftPurchaselyFlutterPlugin.loadedPresentations.removeValue(forKey: requestId)
    }

    /// Shows the controller in the container and declares it a child of `parent` (for its lifecycle).
    func attachController(_ controller: UIViewController, to parent: UIViewController?) {
        _controller = controller
        let childView = controller.view!
        childView.frame = _containerView.bounds
        childView.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        // addChild before addSubview: UIKit checks the parent when the view enters the window.
        parent?.addChild(controller)
        _containerView.addSubview(childView)
        if let parent = parent {
            controller.didMove(toParent: parent)
        }
    }

    /// iOS SDK 6.3+ waits for an inline paywall to leave its parent before it sends
    /// `onDismissed`. Chain the close request so this view removes it; the Dart emit runs first.
    private func removeOnCloseRequest(_ presentation: PLYPresentation, controller: UIViewController) {
        presentation.onCloseRequested = closeRequestHandler(chaining: presentation.onCloseRequested, controller: controller)
    }

    /// Runs `previous` (the Dart emit) first, then removes `controller` one main-queue hop later.
    func closeRequestHandler(chaining previous: (() -> Void)?, controller: UIViewController) -> () -> Void {
        return { [weak self, weak controller] in
            previous?()
            // Async: SDK 6.2 calls this from inside its own dismissal.
            DispatchQueue.main.async { self?.closeRequested(for: controller) }
        }
    }

    /// Removes the paywall only if it is still the one this view shows.
    /// shortcut: without a host view controller there is no containment, so the SDK keeps the outcome; such hosts are not supported for inline close.
    func closeRequested(for controller: UIViewController?) {
        guard let controller = controller, _controller === controller else { return }
        // The view leaves before the parent link is cut: the SDK sends PRESENTATION_CLOSED
        // only for a child that disappears while it moves from its parent.
        controller.willMove(toParent: nil)
        controller.view.removeFromSuperview()
        controller.removeFromParent()
        _controller = nil
    }

    private func cleanupController() {
        guard let controller = _controller else { return }
        if controller.parent != nil {
            controller.willMove(toParent: nil)
            controller.removeFromParent()
        }
        if controller.view.superview != nil {
            controller.view.removeFromSuperview()
        }
        _controller = nil
    }

    deinit {
        NotificationCenter.default.removeObserver(self)
        UIDevice.current.endGeneratingDeviceOrientationNotifications()
        cleanupController()
    }
}

/// Container view that forces child layout on bounds changes (e.g. rotation).
private class NativeContainerView: UIView {
    /// Called each time the view enters a window.
    var onMovedToWindow: (() -> Void)?

    override func didMoveToWindow() {
        super.didMoveToWindow()
        if window != nil { onMovedToWindow?() }
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        for child in subviews {
            if child.frame != bounds {
                child.frame = bounds
                child.setNeedsLayout()
                child.layoutIfNeeded()
            }
        }
    }
}

/// Minimal transition coordinator to pass to viewWillTransition(to:with:).
/// Holds a stable container view per `UIViewControllerTransitionCoordinatorContext`'s contract.
private class NoAnimationTransitionCoordinator: NSObject, UIViewControllerTransitionCoordinator {
    private let _containerView: UIView

    init(containerView: UIView) {
        self._containerView = containerView
        super.init()
    }

    var isAnimated: Bool { false }
    var presentationStyle: UIModalPresentationStyle { .none }
    var initiallyInteractive: Bool { false }
    var isInterruptible: Bool { false }
    var isInteractive: Bool { false }
    var isCancelled: Bool { false }
    var transitionDuration: TimeInterval { 0 }
    var percentComplete: CGFloat { 1.0 }
    var completionVelocity: CGFloat { 0 }
    var completionCurve: UIView.AnimationCurve { .linear }
    var targetTransform: CGAffineTransform { .identity }
    var containerView: UIView { _containerView }

    func viewController(forKey key: UITransitionContextViewControllerKey) -> UIViewController? { nil }
    func view(forKey key: UITransitionContextViewKey) -> UIView? { nil }

    func animate(
        alongsideTransition animation: ((any UIViewControllerTransitionCoordinatorContext) -> Void)?,
        completion: ((any UIViewControllerTransitionCoordinatorContext) -> Void)? = nil
    ) -> Bool {
        animation?(self)
        completion?(self)
        return true
    }

    func animateAlongsideTransition(
        in view: UIView?,
        animation: ((any UIViewControllerTransitionCoordinatorContext) -> Void)?,
        completion: ((any UIViewControllerTransitionCoordinatorContext) -> Void)? = nil
    ) -> Bool {
        animation?(self)
        completion?(self)
        return true
    }

    func notifyWhenInteractionEnds(_ handler: @escaping (any UIViewControllerTransitionCoordinatorContext) -> Void) {
        handler(self)
    }

    func notifyWhenInteractionChanges(_ handler: @escaping (any UIViewControllerTransitionCoordinatorContext) -> Void) {
        handler(self)
    }
}
