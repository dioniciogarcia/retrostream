# Embedded Switch runtime — Peanuts Native 0.2.3

RetroStream includes [Peanuts Native 0.2.3, corrected December 25 release](https://github.com/igawa6/peanuts-native/releases/tag/v0.2.3-1), pinned to tag commit cd676cc6d68df43675f784ad2942ad8f6ce42a57 (GPL-3.0-or-later). RetroStream uses the exact official APK's SHA-256-verified native packer stage and prewarm seeds; the host, JNI, Java, and Rust signed-kit library compile from the pinned source. Upstream packer source consistency checks remain enabled. RetroStream's package, signing key, per-game preferences, storage and existing saves remain unchanged.

## Build kits

Open RetroStream → Switch settings → Build kits. The upstream signed .pnk manager connects to [davdxpx/peanuts-kits](https://github.com/davdxpx/peanuts-kits/releases), whose latest release when integrating this update was kits-2026.12.24. Users must permit downloads; the official feed's signature and kit verification remain intact. Kits are fetched per title rather than bundled. Import of a locally supplied .pnk or older ZIP and kit version management use the upstream UI. No games, ROMs, console keys, or firmware are included.

Existing builds are not automatically rebuilt; the engine may offer a rebuild or shader update when compatibility requires it. Code-modified builds may require rebuilding. Back up important saves, and install over the previous beta without uninstalling. Runtime testing is still needed on physical devices.

## Independent dock orientation

While an HDMI presentation is active, the phone dashboard follows Android's user rotation setting (portrait or landscape). The game surface and its aspect ratio remain based on the external display, and the original handheld orientation request is restored on disconnect. Rotation while docked updates only the phone panel, not the native game session. Test on physical hardware with auto-rotate enabled and with portrait rotation locked; verify the TV keeps its picture and gamepad input, then disconnect and confirm handheld orientation is restored.

## HDMI hot-plug

A Switch session that was previously mounted on HDMI listens for display reconnects while the game is open. Unplugging falls back to its existing phone view; reconnecting automatically transfers that same surface into an independent presentation. The sender waits for the display to settle, retries a bounded number of times, and pauses a running guest until a valid surface is attached on the target display. A game that was already paused remains paused. Background activities and local multiplayer do not initiate a surface transfer. If the monitor refuses a presentation, the game remains on the phone and the manual Restore HDMI output action is still available. The dashboard timer follows the original session rather than resetting on every cable reconnect.

## RetroStream adaptations

The Java namespace changed to dev.peanuts.app in 0.2.3; internal navigation, migration, performance profile, and independent HDMI hooks are ported to it. Legacy internal activity aliases are kept for continuity; RetroStream remains the only launcher. Device profile ceilings remain opt-in; the explicit Lightweight options action now writes the new frame-generation choice (Off), so it also disables ZeroFG when desired. Upstream frame-generation settings migration remains enabled. The upstream updater, Nextendo account and linked-site features are not enabled here; updates continue through RetroStream's signed beta process.

For distribution, retain upstream and dependency notices and provide the corresponding source of the combined build, including the pinned Peanuts sources and toolchain sources. Manufacturer picture rights still need review before public release.
