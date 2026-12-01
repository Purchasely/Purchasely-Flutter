import 'package:flutter/foundation.dart';
import 'package:flutter/gestures.dart';
import 'package:flutter/material.dart';
import 'package:purchasely_flutter/native_view_widget.dart';
import 'package:purchasely_flutter/purchasely_flutter.dart';

/// An inline paywall inside a scrolling article.
///
/// On Android, the paywall claims every gesture that starts on it by default,
/// so a swipe on the paywall does not scroll the article. The app bar switch
/// passes `androidGestureRecognizers` (tap + horizontal drag): vertical drags
/// then scroll the article. iOS scrolls the article in both modes.
class ArticleScreen extends StatefulWidget {
  const ArticleScreen({Key? key}) : super(key: key);

  @override
  State<ArticleScreen> createState() => _ArticleScreenState();
}

class _ArticleScreenState extends State<ArticleScreen> {
  bool _scrollFriendly = true;
  late PLYPresentationRequest _request = _newRequest();

  PLYPresentationRequest _newRequest() =>
      PLYPresentationBuilder.placement('promo_offers')
          .onCloseRequested(() => Navigator.of(context).maybePop())
          .build();

  @override
  Widget build(BuildContext context) {
    return Scaffold(
      appBar: AppBar(
        title: const Text('Inline paywall in an article'),
        actions: [
          const Center(child: Text('Scroll')),
          Switch(
            value: _scrollFriendly,
            onChanged: (value) => setState(() {
              _scrollFriendly = value;
              // The view reads androidGestureRecognizers once: a new request
              // and a new key create a new native view.
              _request = _newRequest();
            }),
          ),
        ],
      ),
      body: ListView(
        children: [
          for (var i = 0; i < 4; i++) _paragraph(i),
          SizedBox(
            height: 360,
            child: PLYPresentationView(
              key: ValueKey(_scrollFriendly),
              request: _request,
              androidGestureRecognizers: _scrollFriendly
                  ? {
                      Factory<TapGestureRecognizer>(
                          () => TapGestureRecognizer()),
                      Factory<HorizontalDragGestureRecognizer>(
                          () => HorizontalDragGestureRecognizer()),
                    }
                  : null,
            ),
          ),
          for (var i = 4; i < 12; i++) _paragraph(i),
        ],
      ),
    );
  }

  Widget _paragraph(int i) => Padding(
        padding: const EdgeInsets.all(16),
        child: Text('Paragraph $i. ' * 12),
      );
}
