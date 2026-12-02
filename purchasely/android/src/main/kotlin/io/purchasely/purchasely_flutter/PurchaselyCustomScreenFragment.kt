package io.purchasely.purchasely_flutter

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import io.flutter.FlutterInjector
import io.flutter.embedding.android.FlutterTextureView
import io.flutter.embedding.android.FlutterView
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineGroup
import io.flutter.embedding.engine.dart.DartExecutor
import io.flutter.plugin.common.MethodChannel

/**
 * Renders the app's Custom Screen entrypoint inside a Purchasely flow step. The
 * engine lives as long as the fragment, so the screen keeps its state while
 * the flow shows a later step. It registers the app's plugins. The Purchasely
 * plugin attaches as a forwarder: its statics belong to the app's engine.
 * The engine is not attached to the activity: the host is the SDK's flow
 * activity, which does not forward activity results or permission answers.
 * Attached, a plugin would wait for them forever; detached, it fails at once.
 */
class PurchaselyCustomScreenFragment : Fragment() {
    private var engine: FlutterEngine? = null
    private var flutterView: FlutterView? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        val context = requireContext()
        val engine = engine ?: startEngine(context).also { engine = it }
        return FlutterView(context, FlutterTextureView(context)).also {
            it.attachToFlutterEngine(engine)
            flutterView = it
        }
    }

    private fun startEngine(context: Context): FlutterEngine {
        val args = requireArguments()
        val bundlePath = FlutterInjector.instance().flutterLoader().findAppBundlePath()
        val entrypoint = args.getString(ARG_ENTRYPOINT)!!
        val dartEntrypoint = args.getString(ARG_LIBRARY_URI)
            ?.let { DartExecutor.DartEntrypoint(bundlePath, it, entrypoint) }
            ?: DartExecutor.DartEntrypoint(bundlePath, entrypoint)
        return PurchaselyFlutterPlugin.createCustomScreenEngine {
            engineGroup(context).createAndRunEngine(
                FlutterEngineGroup.Options(context)
                    .setDartEntrypoint(dartEntrypoint)
                    .setDartEntrypointArgs(listOf(args.getString(ARG_CUSTOM_SCREEN_ID)!!))
            )
        }.also {
            MethodChannel(it.dartExecutor.binaryMessenger, PurchaselyFlutterPlugin.CUSTOM_SCREEN_CHANNEL)
                .setMethodCallHandler(PurchaselyFlutterPlugin::handleCustomScreenCall)
        }
    }

    override fun onResume() {
        super.onResume()
        engine?.lifecycleChannel?.appIsResumed()
    }

    override fun onPause() {
        engine?.lifecycleChannel?.appIsInactive()
        super.onPause()
    }

    override fun onStop() {
        engine?.lifecycleChannel?.appIsPaused()
        super.onStop()
    }

    override fun onDestroyView() {
        flutterView?.detachFromFlutterEngine()
        flutterView = null
        super.onDestroyView()
    }

    override fun onDestroy() {
        engine?.destroy()
        engine = null
        // A configuration change recreates this fragment with the same id.
        if (activity?.isChangingConfigurations != true) {
            arguments?.getString(ARG_CUSTOM_SCREEN_ID)?.let(PurchaselyFlutterPlugin::releaseCustomScreen)
        }
        super.onDestroy()
    }

    companion object {
        private const val ARG_CUSTOM_SCREEN_ID = "customScreenId"
        private const val ARG_ENTRYPOINT = "entrypoint"
        private const val ARG_LIBRARY_URI = "libraryUri"

        private var engineGroup: FlutterEngineGroup? = null

        private fun engineGroup(context: Context) =
            engineGroup ?: FlutterEngineGroup(context.applicationContext).also { engineGroup = it }

        fun newInstance(customScreenId: String, entrypoint: String, libraryUri: String?) =
            PurchaselyCustomScreenFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_CUSTOM_SCREEN_ID, customScreenId)
                    putString(ARG_ENTRYPOINT, entrypoint)
                    putString(ARG_LIBRARY_URI, libraryUri)
                }
            }
    }
}
