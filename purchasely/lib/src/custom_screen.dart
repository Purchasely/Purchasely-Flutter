// Purchasely SDK — Custom Screens.
//
// A Custom Screen runs in its own Flutter engine, started by the native SDK on
// the entrypoint given to `Purchasely.setCustomScreenProvider`. That engine
// registers the app's plugins. It talks to the native presentation of its step
// through [customScreenChannel].

import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';

import 'presentation.dart';

/// Builds the UI of a Custom Screen from the presentation of its step.
typedef PLYCustomScreenBuilder = Widget Function(
    BuildContext context, PLYPresentation presentation);

/// Channel between a Custom Screen engine and the native presentation of its
/// step.
const MethodChannel customScreenChannel = MethodChannel(
  'purchasely-custom-screen',
);

/// Runs [builder] with the presentation identified by the first entrypoint
/// argument.
void runCustomScreen(List<String> args, PLYCustomScreenBuilder builder) {
  WidgetsFlutterBinding.ensureInitialized();
  final presentation = _loadPresentation(args.isEmpty ? null : args.first);
  runApp(
    FutureBuilder<PLYPresentation?>(
      future: presentation,
      builder: (context, snapshot) => snapshot.data == null
          ? const SizedBox.shrink()
          : builder(context, snapshot.data!),
    ),
  );
}

/// Reports a presentation that fails to load, so the blank screen has a cause
/// in the logs.
Future<PLYPresentation?> _loadPresentation(String? customScreenId) async {
  try {
    final map = customScreenId == null
        ? null
        : await customScreenChannel.invokeMapMethod<dynamic, dynamic>(
            'getPresentation',
            {'customScreenId': customScreenId},
          );
    if (map == null) {
      throw StateError('No presentation for the Custom Screen $customScreenId');
    }
    return PLYPresentation.fromMap(map);
  } catch (error, stack) {
    FlutterError.reportError(FlutterErrorDetails(
      exception: error,
      stack: stack,
      library: 'purchasely_flutter',
      context: ErrorDescription('while loading a Custom Screen presentation'),
    ));
    return null;
  }
}
