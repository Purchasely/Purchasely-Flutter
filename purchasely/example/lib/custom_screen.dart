import 'package:flutter/material.dart';
import 'package:purchasely_flutter/purchasely_flutter.dart';

/// Rendered by the SDK for every Custom Screen of the app (placement `byos`).
/// It runs in its own engine: see `purchaselyCustomScreen` in main.dart.
/// One entrypoint is registered: it picks the screen from `screenId`.
class CustomScreen extends StatelessWidget {
  const CustomScreen({Key? key, required this.presentation}) : super(key: key);

  final PLYPresentation presentation;

  @override
  Widget build(BuildContext context) {
    final Widget screen;
    switch (presentation.screenId) {
      case 'byos_login':
        screen = _LoginScreen(presentation: presentation);
        break;
      default:
        screen = _GenericScreen(presentation: presentation);
    }
    return MaterialApp(
      home: Scaffold(
        backgroundColor: const Color(0xFFF7F4FF),
        body: SafeArea(
          child: Padding(padding: const EdgeInsets.all(24), child: screen),
        ),
      ),
    );
  }
}

/// Custom Screen `byos_login`: a login form, then the default connection.
/// The Custom Screen engine has no plugins (only the Custom Screen channel),
/// so it cannot call `Purchasely.userLogin`: the app logs the user in from
/// its own engine.
class _LoginScreen extends StatefulWidget {
  const _LoginScreen({required this.presentation});

  final PLYPresentation presentation;

  @override
  State<_LoginScreen> createState() => _LoginScreenState();
}

class _LoginScreenState extends State<_LoginScreen> {
  final _userId = TextEditingController();

  @override
  void dispose() {
    _userId.dispose();
    super.dispose();
  }

  void _login() => widget.presentation.executeConnection();

  @override
  Widget build(BuildContext context) {
    return Column(
      mainAxisAlignment: MainAxisAlignment.center,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const Text('Log in',
            style: TextStyle(fontSize: 24, fontWeight: FontWeight.bold)),
        TextField(
          controller: _userId,
          autocorrect: false,
          decoration: const InputDecoration(labelText: 'User ID'),
          onChanged: (_) => setState(() {}),
        ),
        ElevatedButton(
          onPressed: _userId.text.trim().isEmpty ? null : _login,
          child: const Text('Log in and continue'),
        ),
        ElevatedButton(
          onPressed: widget.presentation.close,
          child: const Text('Close flow'),
        ),
      ],
    );
  }
}

/// Any other Custom Screen: shows the presentation and its connections.
class _GenericScreen extends StatelessWidget {
  const _GenericScreen({required this.presentation});

  final PLYPresentation presentation;

  @override
  Widget build(BuildContext context) {
    return Column(
      mainAxisAlignment: MainAxisAlignment.center,
      crossAxisAlignment: CrossAxisAlignment.stretch,
      children: [
        const Text('Flutter Custom Screen',
            style: TextStyle(fontSize: 24, fontWeight: FontWeight.bold)),
        Text('Screen: ${presentation.screenId}'),
        Text('Flow: ${presentation.flowId ?? '-'}'),
        for (final connection in presentation.connections)
          ElevatedButton(
            onPressed: () => presentation.executeConnection(connection.id),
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
    );
  }
}
