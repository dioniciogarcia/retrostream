# RetroStream Dock 5

The experimental phone build uses separate storage. The TV library uses MainActivity in a Presentation. Opening the phone app with a monitor already connected or connecting it while the library is visible should start TV mode. DeX can stay off.

## Charging comparison

Use Energía on the active phone dashboard or RetroStream Dock settings. Select the physical charger and connection manually. Use comparable workloads, temperature and charge levels. Keep the screen open for 60 seconds. Positive net battery current indicates charging and negative indicates discharge. This is not input wattage. An AC/USB change cancels the sample. Swapping adapters without a change in Android's source type cannot always be detected. Closing the dialog cancels the measurement. Only the most recent successful reading for each pair is retained locally.

Samsung pass_through is read only when available. A flag, a near-zero current or a stable battery percentage does not prove hardware bypass. No setting is written, no elevated permissions required.

## Switch

Use Switch in the TV header. Select the folder previously created in the Peanuts Native Frontend settings. The system picker runs on the phone. The TV shows entries whose filenames end with a bracketed 16-digit hex title ID and .nutshell. Press A to send that ID to the installed Peanuts Native app. It manages its own saves, display and controller routing. Test Back, refresh and missing permissions. No ROMs are copied.


## Switch HDMI beta

Start from the TV library. The frontend carries its presentation display ID through pack, driver and user selection; the game stays in its phone activity and places its original root and Vulkan SurfaceView in an independent HDMI Presentation. The dashboard remains on the phone. The 720p Switch HDMI option (default on) limits only the presentation buffer, not guest resolution, driver, or FPS; turn it off for a 1080p ceiling. The companion is disabled for this dock launch. The existing handheld paths are unchanged.

If the app is backgrounded and resumed, its presentation is shown again; if it was disconnected, the root returns to the phone. For the same still-running dock title, use Restore HDMI output in the game menu (pauses the running host before moving the view), or use the phone's Cast menu / Settings → Send to HDMI display to reopen the TV library without unplugging. Android may suspend a game when another app takes the foreground; no promise of background gameplay. Test same-title resume, controller input, HDMI removal, game exit and phone-only fallback.

Battery dashboard turns amber at 43 °C. While independently docked, the game warns once when battery reaches 43 °C or Android reports severe thermal status; this is a conservative advisory, not a device safety limit or automatic throttling. Pause and cool the phone if it becomes hot. No charging, thermal limits, or GPU driver settings are changed.
