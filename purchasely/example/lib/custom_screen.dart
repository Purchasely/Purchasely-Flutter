import 'package:flutter/material.dart';
import 'package:purchasely_flutter/purchasely_flutter.dart';

/// Rendered by the SDK for every Custom Screen of a flow (placement `byos`).
/// It runs in its own engine: see `purchaselyCustomScreen` in main.dart.
class CustomScreen extends StatelessWidget {
  const CustomScreen({Key? key, required this.presentation}) : super(key: key);

  final PLYPresentation presentation;

  @override
  Widget build(BuildContext context) {
    return MaterialApp(
      home: Scaffold(
        backgroundColor: const Color(0xFFF7F4FF),
        body: SafeArea(
          child: Padding(
            padding: const EdgeInsets.all(24),
            child: Column(
              mainAxisAlignment: MainAxisAlignment.center,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                const Text('Flutter Custom Screen',
                    style:
                        TextStyle(fontSize: 24, fontWeight: FontWeight.bold)),
                Text('Screen: ${presentation.screenId}'),
                Text('Flow: ${presentation.flowId ?? '-'}'),
                for (final connection in presentation.connections)
                  ElevatedButton(
                    onPressed: () =>
                        presentation.executeConnection(connection.id),
                    child: Text('Connection: ${connection.id}'),
                  ),
                ElevatedButton(
                  onPressed: () => presentation.executeConnection(),
                  child: const Text('Default connection'),
                ),
                ElevatedButton(
                  onPressed: presentation.back,
                  child: const Text('Back'),
                ),
                ElevatedButton(
                  onPressed: presentation.close,
                  child: const Text('Close flow'),
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
