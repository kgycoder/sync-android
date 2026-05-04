/* ═══════════════════════════════════════════════
   SYNC Android Bridge
   - window.chrome.webview → Android.postMessage
   - window.__sync() ← Android.receiveMessage()
   ═══════════════════════════════════════════════ */

// Patch the bridge so existing app.js works unchanged
(function () {
    'use strict';

    // Polyfill window.chrome.webview
    if (!window.chrome) window.chrome = {};
    window.chrome.webview = {
        postMessage: function (jsonStr) {
            try {
                if (window.AndroidBridge) {
                    window.AndroidBridge.postMessage(jsonStr);
                }
            } catch (e) {
                console.error('[Bridge] postMessage error:', e);
            }
        }
    };

    // Android calls this to send messages back to JS
    window.__receiveFromAndroid = function (jsonStr) {
        if (typeof window.__sync === 'function') {
            window.__sync(jsonStr);
        }
    };

    // Hide title bar (Windows-only UI)
    document.addEventListener('DOMContentLoaded', function () {
        var tbar = document.getElementById('tbar');
        if (tbar) tbar.style.display = 'none';

        var shell = document.getElementById('shell');
        if (shell) {
            shell.style.paddingTop = '0';
            shell.style.marginTop = '0';
        }

        // Android bottom nav safe area
        document.body.style.paddingBottom = 'env(safe-area-inset-bottom, 0px)';

        // Apply Android-specific class for CSS overrides
        document.body.classList.add('android-mode');
    });

    // Disable drag events (no window dragging on Android)
    document.addEventListener('mousedown', function (e) {
        var tbar = document.getElementById('tbar');
        if (tbar && tbar.contains(e.target)) e.stopPropagation();
    }, true);

    console.log('[SYNC] Android bridge initialized');
})();
