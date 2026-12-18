# Embedded Peanuts Native preview

Pinned upstream: [v0.2.2-1](https://github.com/igawa6/peanuts-native/tree/7ee9f0c957e9dc88ecb4c696062a41b819a0dc36), GPL-3.0-or-later. RetroStream is GPL-3.0. The workflow and tools/peanuts/prepare.py define the build adaptations. The matching official release APK supplies the precompiled native Python toolchain; its SHA-256 is checked and Peanuts' original source consistency checks still run. The Java UI, generic game host, importer and JNI are compiled from the pinned source. No game data or keys are included. The preview uses a separate application ID, no upstream updater or online identity.

This is the first integration attempt. The Switch shelf opens an internal engine activity, still using its own UI and storage. Set up your own legally obtained game files, then export a Frontend folder from this embedded engine. Existing Peanuts saves are separate. The engine currently owns its own game window; independent HDMI presentation needs device testing and further adaptation. Do not uninstall your existing apps.

For distribution, retain upstream and dependency notices and provide the corresponding source of the combined build, including pinned Peanuts sources and native toolchain sources. Manufacturer picture rights still need review before public release.
