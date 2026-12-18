# Dock 8 migration preview

Android cannot read another app's protected files. Export each compiled pack (game > Storage > Export pack) to a common local folder. Add the game files (matching dump/.nup or NSP/XCI with compatible update) in the migration wizard, then choose the export folder. Original game files can stay where they are if shared. Private game data needs a user-accessible copy first. The importer uses the pinned Peanuts PackImport checks; existing packs are skipped. An NSP/XCI may still need the original engine's import stage, and a different engine revision may need compatible shaders. No game files are included.

For saves, place Peanuts-generated save-<title ID>-<stamp>.zip files alongside the exports. One archive per title, only an empty single-user app save is restored. Multiple users, different save locations or duplicate exports are reported and left for manual import. This does not migrate credentials, firmware, driver settings, controls or Android private preferences. Reimport those via engine settings. The original Peanuts app is not changed.

The shelf queries the integrated engine's ready game catalog directly; the old Frontend folder remains optional. Do not uninstall original Peanuts before testing.

This preview installs separately from Dock 7 and preserves the Telegram secret injection.