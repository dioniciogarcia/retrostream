# RetroStream Dock 5

The experimental phone build uses separate storage. The TV library uses MainActivity in a Presentation. Opening the phone app with a monitor already connected or connecting it while the library is visible should start TV mode. DeX can stay off.

## Charging comparison

Use Energía on the active phone dashboard or RetroStream Dock settings. Select the physical charger and connection manually. Use comparable workloads, temperature and charge levels. Keep the screen open for 60 seconds. Positive net battery current indicates charging and negative indicates discharge. This is not input wattage. An AC/USB change cancels the sample. Swapping adapters without a change in Android's source type cannot always be detected. Closing the dialog cancels the measurement. Only the most recent successful reading for each pair is retained locally.

Samsung pass_through is read only when available. A flag, a near-zero current or a stable battery percentage does not prove hardware bypass. No setting is written, no elevated permissions required.

## Switch

Use Switch in the TV header. Select the folder previously created in the Peanuts Native Frontend settings. The system picker runs on the phone. The TV shows entries whose filenames end with a bracketed 16-digit hex title ID and .nutshell. Press A to send that ID to the installed Peanuts Native app. It manages its own saves, display and controller routing. Test Back, refresh and missing permissions. No ROMs are copied.
