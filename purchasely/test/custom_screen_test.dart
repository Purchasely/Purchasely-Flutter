import 'package:flutter/services.dart';
import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:purchasely_flutter/purchasely_flutter.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final messenger =
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  const main = MethodChannel('purchasely');
  const customScreen = MethodChannel('purchasely-custom-screen');
  final calls = <MethodCall>[];

  const payload = {
    'screenId': 'byos',
    'flowId': 'flow_byos',
    'type': 3,
    'customScreenId': 'ply_cs_1',
    'connections': [
      {'id': 'continue'},
      {'id': null},
    ],
  };

  setUp(() {
    calls.clear();
    Future<Object?> record(MethodCall call) async {
      calls.add(call);
      return call.method == 'getPresentation' ? payload : null;
    }

    messenger.setMockMethodCallHandler(main, record);
    messenger.setMockMethodCallHandler(customScreen, record);
  });

  tearDown(() {
    messenger.setMockMethodCallHandler(main, null);
    messenger.setMockMethodCallHandler(customScreen, null);
  });

  test('setCustomScreenProvider sends the entrypoint and its library',
      () async {
    await Purchasely.setCustomScreenProvider();
    await Purchasely.setCustomScreenProvider(
        entrypoint: 'screens', libraryUri: 'package:app/screens.dart');
    await Purchasely.removeCustomScreenProvider();

    expect(calls.map((c) => c.method), [
      'setCustomScreenProvider',
      'setCustomScreenProvider',
      'removeCustomScreenProvider',
    ]);
    expect(calls[0].arguments,
        {'entrypoint': 'purchaselyCustomScreen', 'libraryUri': null});
    expect(calls[1].arguments,
        {'entrypoint': 'screens', 'libraryUri': 'package:app/screens.dart'});
  });

  test('setCustomScreenProvider rejects a blank entrypoint', () async {
    await expectLater(Purchasely.setCustomScreenProvider(entrypoint: ' '),
        throwsArgumentError);
    expect(calls, isEmpty);
  });

  test('fromMap reads the connections and the customScreenId', () {
    final presentation = PLYPresentation.fromMap(payload);

    expect(presentation.connections.map((c) => c.id), ['continue', null]);
    expect(presentation.customScreenId, 'ply_cs_1');
    expect(PLYPresentation.fromMap(presentation.toMap()).connections.length, 2);
  });

  test('a Custom Screen navigates through its own channel', () async {
    final presentation = PLYPresentation.fromMap(payload);

    await presentation.executeConnection();
    await presentation.executeConnection('continue');
    await presentation.back();
    await presentation.close();

    expect(calls.map((c) => '${c.method} ${c.arguments}'), [
      'executeConnection {customScreenId: ply_cs_1, connectionId: null}',
      'executeConnection {customScreenId: ply_cs_1, connectionId: continue}',
      'back {customScreenId: ply_cs_1, connectionId: null}',
      'close {customScreenId: ply_cs_1, connectionId: null}',
    ]);
  });

  test('executeConnection ignores a presentation that is not a Custom Screen',
      () async {
    await PLYPresentation(requestId: 'req').executeConnection('continue');
    expect(calls, isEmpty);
  });

  testWidgets('runCustomScreen builds the screen of its customScreenId',
      (tester) async {
    Purchasely.runCustomScreen(
        ['ply_cs_1'],
        (context, presentation) => Text(
            '${presentation.screenId} ${presentation.connections.length}',
            textDirection: TextDirection.ltr));
    await tester.pumpAndSettle();

    expect(calls.single.method, 'getPresentation');
    expect(calls.single.arguments, {'customScreenId': 'ply_cs_1'});
    expect(find.text('byos 2'), findsOneWidget);
  });

  for (final (name, reply, error) in [
    (
      'throws',
      () => throw PlatformException(code: 'error'),
      isA<PlatformException>()
    ),
    ('is missing', () => null, isA<StateError>()),
  ]) {
    testWidgets('runCustomScreen reports a presentation that $name',
        (tester) async {
      messenger.setMockMethodCallHandler(customScreen, (_) async => reply());
      Purchasely.runCustomScreen(
          ['ply_cs_1'],
          (context, presentation) =>
              const Text('screen', textDirection: TextDirection.ltr));
      await tester.pumpAndSettle();

      expect(tester.takeException(), error);
      expect(find.text('screen'), findsNothing);
    });
  }
}
