import sys,zipfile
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
    print("Combined Java, native runtime, importer, packer and migration verified")
