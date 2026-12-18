# RetroStream Dock preview

This experimental phone APK uses com.tirso.retrostream.phone.dock and separate app storage. Use a test folder if importing local games. The build has no embedded Telegram secret. Do not uninstall the stable app. Debug certificates can change between runs.

## Hardware checks

1. Start without HDMI. Open Vista previa del panel. Compare battery level with Android. Pair a controller and check its name. Disconnect it and check that the card disappears. Missing controller charge data should leave the percentage hidden.
2. With DeX off, connect HDMI to a trusted monitor. Choose Abrir biblioteca en la TV. If Android only mirrors or rejects the request, use the phone option. Android decides the actual display and audio route.
3. Try the D-pad, both sticks and buttons in the library and a local game. Tap the black phone screen and repeat. Check a separate-process game too. The fallback forwards gamepad events only within the same process. External apps and other processes depend on Android focus.
4. Test 5, 15, 30, 60 seconds and Manual. Unplug HDMI and confirm normal phone brightness. Save before unplugging. Android may move or close the TV task.
5. In Peanuts Native select Settings > Library > Add folder > Frontend. Select the same folder from Nintendo Switch in the preview. Only filenames ending in a bracketed 16-digit hex ID and .nutshell are listed. Launch sends the title ID to the installed app. No game files or saves are copied. Check the empty folder, revoked permission and missing app cases.
6. Check current with direct power and then the hub under the same load. This is net battery current. It neither measures wall power nor confirms bypass. This preview does not change charging settings.

## Scope

Dock automation runs while the dock menu is visible. The session timer counts time since TV launch. Controller images are original drawings. The TV uses RetroStream's existing library. Peanuts Native controls its own rendering, updates and input. No in-process Switch engine, game FPS or physical screen power control yet.
