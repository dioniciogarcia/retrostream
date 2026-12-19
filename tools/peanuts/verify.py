import hashlib,pathlib,sys,zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    names=set(z.namelist())
    for n in ("libnxhost.so","libnxlaunch.so","libnximport.so","libnxpack.so","libpython3.14.so","libpn_hook_impl.so","libpn_main_hook.so"):
        assert "lib/arm64-v8a/"+n in names,n
    assert "assets/pack/python.zip" in names
    assert "assets/pack/tools.zip" in names
    dex=b"".join(z.read(n) for n in names if n.endswith(".dex") and "/" not in n)
    assert b"Ldev/nxnative/android/MainActivity;" in dex
    assert b"Lcom/tirso/tirsolador/PhoneActivity;" in dex
    assert b"Ldev/peanuts/ui/RetroMigration;" in dex
    assert b"Ldev/nxnative/android/RetroMigrationBridge;" in dex
    if len(sys.argv) > 2:
        assert b"peanuts-native-0.2.2.1\x00" in dex, "Stable embedded engine version missing"
        assert b"flushShaderCacheBeforeExit" in dex, "Cache-safe exit hook missing"
        assert b"Ldev/nxnative/android/RetroPerformance;" in dex, "Performance profiles missing"
        assert b"rs_switch_profiles" in dex and b"suspendForGame" in dex, "Performance or background memory hooks missing"
        for line in pathlib.Path(sys.argv[2]).read_text().splitlines():
            title, expected = line.split("\t")
            name = f"assets/profiles/{title}.seed"
            assert hashlib.sha256(z.read(name)).hexdigest() == expected, name
        print("Stable runtime version, cache-safe exit and official prewarm seeds verified")
    print("Combined Java, native runtime, importer, packer and migration verified")
