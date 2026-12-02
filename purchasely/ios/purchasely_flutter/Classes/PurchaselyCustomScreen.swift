import Flutter
import UIKit
import Purchasely

/// Gives the SDK a view controller that runs the app's Custom Screen
/// entrypoint for each Custom Screen step. Each screen gets its own engine,
/// with the app's plugins. The Purchasely plugin registers there as a
/// forwarder only: its statics belong to the app's engine.
final class CustomScreenProvider: NSObject, PLYCustomScreenViewControllerDelegate {
    private static let engineGroup = FlutterEngineGroup(name: "io.purchasely.custom-screens", project: nil)

    private let entrypoint: String
    private let libraryUri: String?

    init(entrypoint: String, libraryUri: String?) {
        self.entrypoint = entrypoint
        self.libraryUri = libraryUri
    }

    func viewController(for presentation: PLYPresentation) -> UIViewController? {
        let customScreenId = "ply_cs_\(UUID().uuidString)"
        CustomScreenViewController.register(presentation, id: customScreenId)
        let options = FlutterEngineGroupOptions()
        options.entrypoint = entrypoint
        options.libraryURI = libraryUri
        options.entrypointArgs = [customScreenId]
        let engine = Self.engineGroup.makeEngine(with: options)
        Self.registerPlugins(with: engine)
        return CustomScreenViewController(engine: engine, customScreenId: customScreenId)
    }

    /// Registers the app's plugins (the app's `GeneratedPluginRegistrant`) on a Custom Screen engine.
    static func registerPlugins(with engine: FlutterPluginRegistry) {
        SwiftPurchaselyFlutterPlugin.registeringCustomScreenEngine = true
        defer { SwiftPurchaselyFlutterPlugin.registeringCustomScreenEngine = false }
        let selector = NSSelectorFromString("registerWithRegistry:")
        if let registrant = NSClassFromString("GeneratedPluginRegistrant") as AnyObject?,
           registrant.responds(to: selector) {
            _ = registrant.perform(selector, with: engine)
        } else if let registrar = engine.registrar(forPlugin: "SwiftPurchaselyFlutterPlugin") {
            NSLog("[Purchasely] No GeneratedPluginRegistrant: the Custom Screen engine only gets the Purchasely plugin")
            SwiftPurchaselyFlutterPlugin.register(with: registrar)
        }
    }
}

final class CustomScreenViewController: FlutterViewController {
    /// customScreenId → the presentation of a Custom Screen on display.
    private static var presentations: [String: PLYPresentation] = [:]
    private static let lock = NSLock()

    private let customScreenId: String
    private let customScreenEngine: FlutterEngine

    init(engine: FlutterEngine, customScreenId: String) {
        self.customScreenId = customScreenId
        self.customScreenEngine = engine
        super.init(engine: engine, nibName: nil, bundle: nil)
        FlutterMethodChannel(name: "purchasely-custom-screen", binaryMessenger: engine.binaryMessenger)
            .setMethodCallHandler(Self.handle)
    }

    /// Runs a `purchasely` call of a Custom Screen engine on the app's plugin.
    static func forwardSdkCall(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
        guard let plugin = SwiftPurchaselyFlutterPlugin.shared else {
            result(FlutterMethodNotImplemented)
            return
        }
        plugin.handle(call, result: result)
    }

    required init(coder: NSCoder) {
        fatalError("init(coder:) is not supported")
    }

    deinit {
        Self.withLock { _ = Self.presentations.removeValue(forKey: customScreenId) }
        customScreenEngine.destroyContext()
    }

    static func register(_ presentation: PLYPresentation, id: String) {
        withLock { presentations[id] = presentation }
    }

    private static func withLock<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }

    /// Handles the calls of a Custom Screen engine, on the main thread.
    static func handle(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
        let args = call.arguments as? [String: Any]
        let customScreenId = args?["customScreenId"] as? String
        guard let customScreenId, let presentation = withLock({ presentations[customScreenId] }) else {
            print("[Purchasely] \(call.method) ignored: no Custom Screen \(customScreenId ?? "nil")")
            result(nil)
            return
        }
        switch call.method {
        case "getPresentation":
            var map = SwiftPurchaselyFlutterPlugin.presentationMap(presentation, requestId: "")
            map["customScreenId"] = customScreenId
            result(map)
            return
        case "executeConnection":
            let connectionId = args?["connectionId"] as? String
            let connection = connectionId.flatMap { id in presentation.connections.first { $0.id == id } }
            if let connectionId, connection == nil {
                print("[Purchasely] executeConnection ignored: no connection \(connectionId) on \(presentation.screenId)")
            } else {
                presentation.executeConnection(connection)
            }
        case "back":
            presentation.back()
        case "close":
            presentation.close()
        default:
            result(FlutterMethodNotImplemented)
            return
        }
        result(nil)
    }
}
