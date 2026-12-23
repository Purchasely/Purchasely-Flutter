// Purchasely SDK — Form listener (6.4.0, MOB-975).
//
// Own module, like `user_subscription_status.dart`, so the entry point can
// re-export it.

import 'dart:async';
import 'dart:developer';

import 'package:flutter/services.dart';

import 'presentation.dart';

/// Receives the values of a form when the user submits it.
abstract class FormListener {
  /// Called once for each tap on a "Submit form" button that passes the checks
  /// of the form, and when the user validates a quiz.
  ///
  /// [formId] is the id of the form, for example `form_1`. Two screens can use
  /// the same id: read [presentation] to know which one sent the form.
  ///
  /// [values] has one entry for each field with an answer. The key is the name
  /// of the field in the Console. A text field gives a `String`. A selected
  /// option gives its value: a `bool` when the value is `true` or `false` (a
  /// switch or a radio button), else a `String`. A question with several
  /// answers gives a `List<String>`. A field that is empty or hidden has no
  /// entry.
  ///
  /// [presentation] describes the screen that sent the form. Do not close the
  /// screen from here: add a close action to the button in the Console.
  void onFormSubmitted(String formId, Map<String, dynamic> values,
      PLYPresentation? presentation);
}

const EventChannel _channel = EventChannel('purchasely-forms');

FormListener? _listener;
StreamSubscription<dynamic>? _subscription;

/// Registers [listener], replacing any listener already registered.
void setFormListener(FormListener listener) {
  _listener = listener;
  _subscription ??= _channel.receiveBroadcastStream().listen(
    (event) => _dispatch(event as Map<dynamic, dynamic>),
    onError: (Object error, StackTrace stack) {
      log('Purchasely: form channel error: $error');
    },
  );
}

/// Removes the listener registered with [setFormListener], natively too.
void clearFormListener() {
  _listener = null;
  _subscription?.cancel();
  _subscription = null;
}

void _dispatch(Map<dynamic, dynamic> event) {
  final presentation = event['presentation'];
  _listener?.onFormSubmitted(
    event['formId'] as String,
    <String, dynamic>{
      // The codec decodes a list as List<Object?>.
      for (final entry in (event['values'] as Map).entries)
        entry.key as String: entry.value is List
            ? List<String>.from(entry.value as List)
            : entry.value,
    },
    presentation is Map ? PLYPresentation.fromMap(presentation) : null,
  );
}
