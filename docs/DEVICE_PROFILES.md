# Device-aware Switch performance profiles (Beta 27)

Open a Switch game's **Performance profile** in RetroStream or its Performance tab in Game settings. Choose **Device recommended**, review the phone's detected GPU/SoC and usable physical RAM, and confirm **Use device profile**. Existing profiles (Current, Balanced, Performance, Battery saver) keep their exact behavior. No profile is chosen automatically, including on upgrade.

The device recommendation is a conservative render-scale ceiling, applied on the next ordinary game start. It never increases the engine's configured scale:

| Detected device | Suggested maximum |
| --- | --- |
| Android low-RAM device or usable RAM up to 4.5 GiB | 0.5x |
| Usable RAM below 7 GiB, or Adreno 650/660 | 0.75x |
| Other / Adreno 740 with more memory | 1x |

The Android-reported memory can differ from the marketed capacity. The app uses cached Vulkan facts when available and known SoC/board identifiers otherwise; it never uses a Samsung product name alone to identify its GPU. A non-Qualcomm Vulkan vendor takes precedence. Unknown devices use RAM-based recommendations. These limits are starting points, not measurements of game speed, and custom environment lines can override them.

**Device details** reports the chosen driver (before advanced environment overrides), console mode, frame generation, configured render scale and recommendation. Based on the user's observed S20 FE test, the app mentions TurnipZ v0.3.0 only for identified Snapdragon S20 FE variants. The app never automatically installs/switches a driver. Per-game driver selection remains in the native Game settings; other models have no claimed best driver.

For a conservative device profile, **Lightweight options** offers an additional explicit confirmation to set this game's console mode to Handheld (only if the title allows it) and frame generation off. This saves just those per-title engine settings, not global defaults. You can change them in Game settings; choosing Current removes the profile's resolution ceiling but does not undo separately confirmed engine changes.

Shader preparation uses the engine's original settings, and the existing cache inspection remains read-only. No game, save, shader cache, driver binary, engine version, thermal limit, frame rate cap or HDMI resolution is rewritten. The game may need to prepare new shader variants when its settings change; no cache purge is performed.

Test the S20 FE, Snapdragon S21 Ultra and S23 with the same game/driver/settings before and after applying the profile. Check game startup, controller input, FPS, temperatures, shader reuse, and that Current restores the uncapped engine scale on restart. Exynos and unknown devices must not receive the S20 FE driver suggestion.
