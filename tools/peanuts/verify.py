import hashlib,pathlib,sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    names=set(z.namelist())
    for n in ("libnxhost.so","libnxlaunch.so","libnximport.so","libnxpack.so","libpeanuts_pack.so","libpython3.14.so","libpn_hook_impl.so","libpn_main_hook.so"):
        assert "lib/arm64-v8a/"+n in names,n
    assert "assets/pack/python.zip" in names
    assert "assets/pack/tools.zip" in names
    dex=b"".join(z.read(n) for n in names if n.endswith(".dex") and "/" not in n)
    assert b"Ldev/peanuts/app/MainActivity;" in dex
    assert b"Lcom/tirso/tirsolador/PhoneActivity;" in dex
    assert b"Ldev/peanuts/ui/RetroMigration;" in dex
    assert b"Ldev/peanuts/app/RetroMigrationBridge;" in dex
    assert b"Ldev/peanuts/build/PnkNative;" in dex, "Signed kit JNI missing"
    assert b"Ldev/peanuts/build/PnkFeedClient;" in dex, "Kit feed missing"
    assert b"Ldev/peanuts/ui/KitsPage;" in dex, "Kit manager missing"
    assert b"https://github.com/davdxpx/peanuts-kits/releases/latest/download/" in dex, "Official signed kit feed missing"
    assert b"retrostream_kits" in dex, "RetroStream kit manager entry missing"
    assert b"Ldev/peanuts/app/FrameGenChoice;" in dex, "New frame generation selection missing"
    assert b"applyPhoneDashboardOrientation" in dex and b"pictureBounds" in dex, "Independent dock orientation hooks missing"
    assert b"restoreHdmiAutomatically" in dex and b"mountAutomatic" in dex and b"rsDockSurfaceReady" in dex, "Automatic HDMI reconnect hooks missing"
    if len(sys.argv) > 2:
        assert b"peanuts-native-0.2.3\x00" in dex, "Stable embedded engine version missing"
        assert b"flushShaderCacheBeforeExit" in dex, "Cache-safe exit hook missing"
        assert b"Ldev/peanuts/app/RetroPerformance;" in dex, "Performance profiles missing"
        assert b"rs_switch_profiles" in dex and b"suspendForGame" in dex, "Performance or background memory hooks missing"
        for line in pathlib.Path(sys.argv[2]).read_text().splitlines():
            title, expected = line.split("\t")
            name = f"assets/profiles/{title}.seed"
            assert hashlib.sha256(z.read(name)).hexdigest() == expected, name
        print("0.2.3 runtime, signed kit manager, frame generation, cache-safe exit and official prewarm seeds verified")
    print("Combined Java, native runtime, importer, packer and migration verified")

