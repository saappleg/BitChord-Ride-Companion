package com.music.bitchord.ui.screens

// Qobuz's desktop player checks both viewport dimensions before showing sign-in.
// Use the available WebView area in dp so landscape and split-screen fit too.
internal fun qobuzViewport(widthDp: Int, heightDp: Int): String {
    val scale = minOf(widthDp / 1280.0, heightDp / 800.0).coerceIn(0.1, 1.0)
    return """
        (() => {
          if (location.origin !== 'https://play.qobuz.com' || !document.head) return;
          let meta = document.querySelector('meta[name="viewport"]');
          if (!meta) {
            meta = document.createElement('meta');
            meta.name = 'viewport';
            document.head.appendChild(meta);
          }
          const size = 'width=1280, initial-scale=$scale, minimum-scale=0.1, maximum-scale=4, user-scalable=yes';
          if (meta.content !== size) meta.content = size;
          document.documentElement.style.minWidth = '1280px';
          if (document.body) document.body.style.minWidth = '1280px';
        })()
    """.trimIndent()
}
