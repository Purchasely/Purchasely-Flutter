import 'package:flutter/foundation.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:purchasely_flutter/purchasely_flutter.dart';
import 'package:purchasely_flutter/native_view_widget.dart';
// PurchaselyBridge (ensureInstalled/debugReset) is a test-only entry point —
// removed from the public barrel export (PAR-13) — import src/ directly.
import 'package:purchasely_flutter/src/bridge.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  group('PLYPresentationView', () {
    const methodChannelName = 'purchasely';
    const eventChannelName = 'purchasely-presentation-events';
    late TestDefaultBinaryMessenger messenger;

    setUp(() {
      messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;

      messenger.setMockMethodCallHandler(
        const MethodChannel(methodChannelName),
        (call) async {
          switch (call.method) {
            case 'preload':
              return <String, Object?>{
                'screenId': 'screen_42',
                'placementId': (call.arguments as Map?)?['source']?['id'],
                'height': 600,
                'type': 0,
                'plans': <Map<String, Object?>>[],
              };
            default:
              return null;
          }
        },
      );
      messenger.setMockMessageHandler(
          eventChannelName, (message) async => null);

      PurchaselyBridge.debugReset();
      PurchaselyBridge.ensureInstalled();
    });

    tearDown(() {
      PurchaselyBridge.debugReset();
      messenger.setMockMethodCallHandler(
          const MethodChannel(methodChannelName), null);
      messenger.setMockMessageHandler(eventChannelName, null);
    });

    test('has correct view type', () {
      expect(PLYPresentationView.viewType,
          'io.purchasely.purchasely_flutter/native_view');
    });

    testWidgets('shows a loading indicator before preload resolves',
        (WidgetTester tester) async {
      final request = PLYPresentationBuilder.placement('home').build();
      final view = PLYPresentationView(request: request);

      await tester.pumpWidget(MaterialApp(home: Scaffold(body: view)));

      // First frame: preload future not yet resolved.
      expect(find.byType(CircularProgressIndicator), findsOneWidget);
    });

    testWidgets(
        'renders a hybrid-composition PlatformViewLink after preload (Android)',
        (WidgetTester tester) async {
      final previousPlatform = debugDefaultTargetPlatformOverride;
      debugDefaultTargetPlatformOverride = TargetPlatform.android;
      try {
        final request = PLYPresentationBuilder.placement('home').build();
        final view = PLYPresentationView(request: request);

        await tester.pumpWidget(
          MaterialApp(
            home: Directionality(
              textDirection: TextDirection.ltr,
              child: Scaffold(body: view),
            ),
          ),
        );
        // Let the preload future resolve, then rebuild. Avoid pumpAndSettle:
        // the hybrid-composition platform view never "settles" under test.
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 50));

        // The Android branch uses hybrid composition (PlatformViewLink +
        // initExpensiveAndroidView) so the embedded native paywall receives
        // touch events — a plain virtual-display AndroidView does not.
        final link =
            tester.widget<PlatformViewLink>(find.byType(PlatformViewLink));
        expect(link.viewType, PLYPresentationView.viewType);
      } finally {
        debugDefaultTargetPlatformOverride = previousPlatform;
      }
    });

    group('androidGestureRecognizers', () {
      // Mounts the view on Android until the platform view is created and
      // PlatformViewLink builds its AndroidViewSurface.
      Future<AndroidViewSurface> pumpSurface(
          WidgetTester tester, PLYPresentationView view) async {
        messenger.setMockMethodCallHandler(
            SystemChannels.platform_views, (call) async => null);
        addTearDown(() => messenger.setMockMethodCallHandler(
            SystemChannels.platform_views, null));
        await tester.pumpWidget(MaterialApp(home: Scaffold(body: view)));
        await tester.pump();
        await tester.pump(const Duration(milliseconds: 50));
        return tester
            .widget<AndroidViewSurface>(find.byType(AndroidViewSurface));
      }

      testWidgets('claims every gesture when not set',
          (WidgetTester tester) async {
        debugDefaultTargetPlatformOverride = TargetPlatform.android;
        try {
          final surface = await pumpSurface(
            tester,
            PLYPresentationView(
                request: PLYPresentationBuilder.placement('home').build()),
          );

          final recognizer = surface.gestureRecognizers.single.constructor();
          expect(recognizer, isA<EagerGestureRecognizer>());
          recognizer.dispose();
        } finally {
          debugDefaultTargetPlatformOverride = null;
        }
      });

      testWidgets('hands the app set to the Android surface',
          (WidgetTester tester) async {
        debugDefaultTargetPlatformOverride = TargetPlatform.android;
        try {
          final recognizers = <Factory<OneSequenceGestureRecognizer>>{
            Factory<TapGestureRecognizer>(() => TapGestureRecognizer()),
            Factory<HorizontalDragGestureRecognizer>(
                () => HorizontalDragGestureRecognizer()),
          };
          final surface = await pumpSurface(
            tester,
            PLYPresentationView(
              request: PLYPresentationBuilder.placement('home').build(),
              androidGestureRecognizers: recognizers,
            ),
          );

          expect(surface.gestureRecognizers, same(recognizers));
        } finally {
          debugDefaultTargetPlatformOverride = null;
        }
      });
    });

    testWidgets('renders a UiKitView with the requestId on iOS',
        (WidgetTester tester) async {
      final previousPlatform = debugDefaultTargetPlatformOverride;
      debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
      try {
        final request = PLYPresentationBuilder.placement('home').build();
        final view = PLYPresentationView(request: request);

        await tester.pumpWidget(MaterialApp(home: Scaffold(body: view)));
        await tester.pumpAndSettle();

        final uiKitView = tester.widget<UiKitView>(find.byType(UiKitView));
        expect(uiKitView.viewType, PLYPresentationView.viewType);
        final params = uiKitView.creationParams as Map;
        expect(params['requestId'], request.requestId);
      } finally {
        debugDefaultTargetPlatformOverride = previousPlatform;
      }
    });

    testWidgets('ignores androidGestureRecognizers on iOS',
        (WidgetTester tester) async {
      debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
      try {
        final view = PLYPresentationView(
          request: PLYPresentationBuilder.placement('home').build(),
          androidGestureRecognizers: {
            Factory<TapGestureRecognizer>(() => TapGestureRecognizer()),
          },
        );

        await tester.pumpWidget(MaterialApp(home: Scaffold(body: view)));
        await tester.pumpAndSettle();

        final uiKitView = tester.widget<UiKitView>(find.byType(UiKitView));
        expect(uiKitView.gestureRecognizers, isNull);
      } finally {
        debugDefaultTargetPlatformOverride = null;
      }
    });

    testWidgets('build returns Text for unsupported platform',
        (WidgetTester tester) async {
      debugDefaultTargetPlatformOverride = TargetPlatform.windows;

      final request = PLYPresentationBuilder.placement('home').build();
      final view = PLYPresentationView(request: request);

      await tester.pumpWidget(MaterialApp(home: Scaffold(body: view)));
      await tester.pumpAndSettle();

      expect(find.textContaining('is not supported yet'), findsOneWidget);

      debugDefaultTargetPlatformOverride = null;
    });
  });
}
