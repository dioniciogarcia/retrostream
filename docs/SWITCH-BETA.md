# RetroStream private beta

The experimental branch uses a permanent beta application ID: `com.tirso.retrostream.phone.beta`. It intentionally installs alongside Dock 9. Android cannot update the previous experimental APK because those previews used distinct package IDs and short-lived keys. Do not uninstall a working preview until your packs and saves are safely exported/imported.

Future releases use a monotonically increasing Gradle versionCode and the same persistent certificate. The workflow checks prior draft certificates and fails closed on a mismatch. Store the keystore as GitHub Actions secret `RS_BETA_SIGNING_KEY_B64` (or reuse the existing `TIRSO_SIGNING_KEY_B64`). The password and alias are the Android debug-keystore defaults used by this project. A missing key permits validation only, never publishes an incompatible APK. Do not commit signing keys or store them in action caches. Back up the beta keystore privately; losing it means losing in-place update compatibility.

The GitHub release is a draft, not a public prerelease. The public repo cannot serve draft updates anonymously. Download the signed APK from the draft as the repo owner and share only with intended testers, who can install over their existing beta.

## Embedded Switch runtime
The upstream engine is Peanuts Native, pinned at 7ee9f0c957e9dc88ecb4c696062a41b819a0dc36 (0.2.2). It is built into RetroStream, not installed as a separate app. This beta adapts its existing preparation, settings and quick-menu surfaces with a RetroStream dark palette and app mark, and opens per-game settings directly. It preserves the engine's pack validation, mods, saves, and driver warnings. The first beta is not a complete independent rewrite of every upstream screen. Original authorship, credits and licenses remain available within Settings / About; the distributed source includes the pinned upstream code and integration patches. The combined GPL-3.0-or-later work is offered under GPL-3.0-or-later; included third-party components retain their notices. Only share APK and corresponding source, never proprietary game dumps, keys, firmware or game-derived generated packs.

No external games, firmware or keys are included. Use your own legally obtained dumps.
