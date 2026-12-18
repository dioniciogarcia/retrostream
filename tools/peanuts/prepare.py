#!/usr/bin/env python3
"""Turn the pinned Peanuts Android application into an AAR, without altering its guest
runtime or disabling its packer consistency checks. Reuse the native packer toolchain
from the exact official release; compile the game host, JNI and Android code from source."""
import hashlib, io, pathlib, re, sys, zipfile, xml.etree.ElementTree as ET
root, apk, stage = map(pathlib.Path, sys.argv[1:4])
assert hashlib.sha256(apk.read_bytes()).hexdigest() == "b7d182697136782c591feb3d60549852894e720fc859a2019f5be028411d6300"
stage.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(apk) as src:
    (stage / "lib").mkdir(exist_ok=True)
    for n in src.namelist():
        if n.startswith("lib/arm64-v8a/") and n.endswith(".so"):
            (stage / "lib" / pathlib.PurePosixPath(n).name).write_bytes(src.read(n))
    with zipfile.ZipFile(io.BytesIO(src.read("assets/pack/python.zip"))) as py:
        py.extractall(stage / "python")
app=root/"android/app"
gradle=app/"build.gradle"
t=gradle.read_text()
def replace(old,new):
    global t
    if old not in t: raise RuntimeError("Missing expected Gradle line "+old)
    t=t.replace(old,new,1)
replace("id 'com.android.application' version '8.13.2'", "id 'com.android.library' version '8.13.2'")
replace('        applicationId nxApp ? "dev.nxnative.android.$nxAppId" : \'dev.nxnative.android\'', '        buildConfigField "String", "APPLICATION_ID", \'"com.tirso.retrostream.phone.dock6"\'')
replace('        versionCode nxVersionCode', '        buildConfigField "int", "VERSION_CODE", "$nxVersionCode"')
replace('        versionName nxVersion', '''        buildConfigField 'String', 'VERSION_NAME', '"'+nxVersion+'"' ''')
t=re.sub(r"(?ms)^    signingConfigs \{.*?^    \}\n","",t)
t=re.sub(r"(?m)^            signingConfig nxRelease.*\n","",t)
t=re.sub(r"(?m)^            debuggable !nxRelease.*\n","",t)
t=t.replace("            minifyEnabled false","            minifyEnabled false")
# use the upstream generic host; disable self-updates via nxRelease=false, no Nextendo identity.
gradle.write_text(t)

ns="http://schemas.android.com/apk/res/android"
ET.register_namespace("android",ns)
a=lambda name:"{"+ns+"}"+name
for manifest in (app/"src/main/AndroidManifest.xml",app/"src/ondevice/AndroidManifest.xml"):
    doc=ET.parse(manifest); base=doc.getroot()
    application=base.find("application")
    if manifest.parent.name=="main":
        # Relative Android class names must refer to Peanuts' Java namespace.
        # Single RetroStream launcher, and internal entry points only.
        for k in list(application.attrib):
            application.attrib.pop(k)
        application.set(a("name"),"dev.nxnative.android.NxApp")
        for element in list(application):
            for key in ("name","targetActivity"):
                val=element.get(a(key),"")
                if val.startswith("."):element.set(a(key),"dev.nxnative.android"+val)
            if element.tag=="activity-alias":
                # Same-app launches explicitly target FrontendLaunch.
                application.remove(element);continue
            if element.tag=="activity":
                element.set(a("exported"),"false")
                for item in list(element.findall("intent-filter")):element.remove(item)
        # Explicit same-package entry point keeps the Peanuts home in its own task.
        for element in application.findall("activity"):
            if element.get(a("name"))=="dev.nxnative.android.MainActivity":
                element.set(a("taskAffinity"),"com.tirso.retrostream.phone.dock6.peanuts")
    else:
        for element in application:
            val=element.get(a("name"),"")
            if val.startswith("."):element.set(a("name"),"dev.nxnative.android"+val)
    doc.write(manifest,encoding="utf-8",xml_declaration=True)

# libadrenotools hook filenames conflict with RetroStream's existing cores. Keep the
# upstream targets but consistently rename the filenames where the loader requests them.
for directory in (root/"android",root/"dm"):
    for p in directory.rglob("*"):
        if not p.is_file() or p.suffix not in (".java",".c",".cc",".cpp",".h",".hpp",".kt",".S"):continue
        try:s=p.read_text()
        except UnicodeError:continue
        new=s.replace("libhook_impl.so","libpn_hook_impl.so").replace("libmain_hook.so","libpn_main_hook.so")
        new=new.replace('"hook_impl"','"pn_hook_impl"').replace('"main_hook"','"pn_main_hook"')
        if new!=s:p.write_text(new)
with (app/"src/main/cpp/CMakeLists.txt").open("a") as out:
    out.write("\nset_target_properties(hook_impl PROPERTIES OUTPUT_NAME pn_hook_impl)\nset_target_properties(main_hook PROPERTIES OUTPUT_NAME pn_main_hook)\n")

# Upstream lifecycle callbacks should never alter RetroStream's own UI windows.
p=app/"src/main/java/dev/peanuts/ui/SystemBars.java"
s=p.read_text()
s=s.replace("watch(a.getWindow());", 'if (a.getClass().getName().startsWith("dev.")) watch(a.getWindow());')
p.write_text(s)
print("Pinned Peanuts module prepared; official native packer checks remain enabled")
, '        buildConfigField "int", "VERSION_CODE", "$nxVersionCode"\n',t)
t=re.sub(r'(?m)^        versionName nxVersion\s*
t=re.sub(r"(?ms)^    signingConfigs \{.*?^    \}\n","",t)
t=re.sub(r"(?m)^            signingConfig nxRelease.*\n","",t)
t=re.sub(r"(?m)^            debuggable !nxRelease.*\n","",t)
t=t.replace("            minifyEnabled false","            minifyEnabled false")
# use the upstream generic host; disable self-updates via nxRelease=false, no Nextendo identity.
gradle.write_text(t)

ns="http://schemas.android.com/apk/res/android"
ET.register_namespace("android",ns)
a=lambda name:"{"+ns+"}"+name
for manifest in (app/"src/main/AndroidManifest.xml",app/"src/ondevice/AndroidManifest.xml"):
    doc=ET.parse(manifest); base=doc.getroot()
    application=base.find("application")
    if manifest.parent.name=="main":
        # Relative Android class names must refer to Peanuts' Java namespace.
        # Single RetroStream launcher, and internal entry points only.
        for k in list(application.attrib):
            application.attrib.pop(k)
        application.set(a("name"),"dev.nxnative.android.NxApp")
        for element in list(application):
            for key in ("name","targetActivity"):
                val=element.get(a(key),"")
                if val.startswith("."):element.set(a(key),"dev.nxnative.android"+val)
            if element.tag=="activity-alias":
                # Same-app launches explicitly target FrontendLaunch.
                application.remove(element);continue
            if element.tag=="activity":
                element.set(a("exported"),"false")
                for item in list(element.findall("intent-filter")):element.remove(item)
        # Explicit same-package entry point keeps the Peanuts home in its own task.
        for element in application.findall("activity"):
            if element.get(a("name"))=="dev.nxnative.android.MainActivity":
                element.set(a("taskAffinity"),"com.tirso.retrostream.phone.dock6.peanuts")
    else:
        for element in application:
            val=element.get(a("name"),"")
            if val.startswith("."):element.set(a("name"),"dev.nxnative.android"+val)
    doc.write(manifest,encoding="utf-8",xml_declaration=True)

# libadrenotools hook filenames conflict with RetroStream's existing cores. Keep the
# upstream targets but consistently rename the filenames where the loader requests them.
for directory in (root/"android",root/"dm"):
    for p in directory.rglob("*"):
        if not p.is_file() or p.suffix not in (".java",".c",".cc",".cpp",".h",".hpp",".kt",".S"):continue
        try:s=p.read_text()
        except UnicodeError:continue
        new=s.replace("libhook_impl.so","libpn_hook_impl.so").replace("libmain_hook.so","libpn_main_hook.so")
        new=new.replace('"hook_impl"','"pn_hook_impl"').replace('"main_hook"','"pn_main_hook"')
        if new!=s:p.write_text(new)
with (app/"src/main/cpp/CMakeLists.txt").open("a") as out:
    out.write("\nset_target_properties(hook_impl PROPERTIES OUTPUT_NAME pn_hook_impl)\nset_target_properties(main_hook PROPERTIES OUTPUT_NAME pn_main_hook)\n")

# Upstream lifecycle callbacks should never alter RetroStream's own UI windows.
p=app/"src/main/java/dev/peanuts/ui/SystemBars.java"
s=p.read_text()
s=s.replace("watch(a.getWindow());", 'if (a.getClass().getName().startsWith("dev.")) watch(a.getWindow());')
p.write_text(s)
print("Pinned Peanuts module prepared; official native packer checks remain enabled")
, '''        buildConfigField 'String', 'VERSION_NAME', '"'+nxVersion+'"'\n''',t)
t=re.sub(r"(?ms)^    signingConfigs \{.*?^    \}\n","",t)
t=re.sub(r"(?m)^            signingConfig nxRelease.*\n","",t)
t=re.sub(r"(?m)^            debuggable !nxRelease.*\n","",t)
t=t.replace("            minifyEnabled false","            minifyEnabled false")
# use the upstream generic host; disable self-updates via nxRelease=false, no Nextendo identity.
gradle.write_text(t)

ns="http://schemas.android.com/apk/res/android"
ET.register_namespace("android",ns)
a=lambda name:"{"+ns+"}"+name
for manifest in (app/"src/main/AndroidManifest.xml",app/"src/ondevice/AndroidManifest.xml"):
    doc=ET.parse(manifest); base=doc.getroot()
    application=base.find("application")
    if manifest.parent.name=="main":
        # Relative Android class names must refer to Peanuts' Java namespace.
        # Single RetroStream launcher, and internal entry points only.
        for k in list(application.attrib):
            application.attrib.pop(k)
        application.set(a("name"),"dev.nxnative.android.NxApp")
        for element in list(application):
            for key in ("name","targetActivity"):
                val=element.get(a(key),"")
                if val.startswith("."):element.set(a(key),"dev.nxnative.android"+val)
            if element.tag=="activity-alias":
                # Same-app launches explicitly target FrontendLaunch.
                application.remove(element);continue
            if element.tag=="activity":
                element.set(a("exported"),"false")
                for item in list(element.findall("intent-filter")):element.remove(item)
        # Explicit same-package entry point keeps the Peanuts home in its own task.
        for element in application.findall("activity"):
            if element.get(a("name"))=="dev.nxnative.android.MainActivity":
                element.set(a("taskAffinity"),"com.tirso.retrostream.phone.dock6.peanuts")
    else:
        for element in application:
            val=element.get(a("name"),"")
            if val.startswith("."):element.set(a("name"),"dev.nxnative.android"+val)
    doc.write(manifest,encoding="utf-8",xml_declaration=True)

# libadrenotools hook filenames conflict with RetroStream's existing cores. Keep the
# upstream targets but consistently rename the filenames where the loader requests them.
for directory in (root/"android",root/"dm"):
    for p in directory.rglob("*"):
        if not p.is_file() or p.suffix not in (".java",".c",".cc",".cpp",".h",".hpp",".kt",".S"):continue
        try:s=p.read_text()
        except UnicodeError:continue
        new=s.replace("libhook_impl.so","libpn_hook_impl.so").replace("libmain_hook.so","libpn_main_hook.so")
        new=new.replace('"hook_impl"','"pn_hook_impl"').replace('"main_hook"','"pn_main_hook"')
        if new!=s:p.write_text(new)
with (app/"src/main/cpp/CMakeLists.txt").open("a") as out:
    out.write("\nset_target_properties(hook_impl PROPERTIES OUTPUT_NAME pn_hook_impl)\nset_target_properties(main_hook PROPERTIES OUTPUT_NAME pn_main_hook)\n")

# Upstream lifecycle callbacks should never alter RetroStream's own UI windows.
p=app/"src/main/java/dev/peanuts/ui/SystemBars.java"
s=p.read_text()
s=s.replace("watch(a.getWindow());", 'if (a.getClass().getName().startsWith("dev.")) watch(a.getWindow());')
p.write_text(s)
print("Pinned Peanuts module prepared; official native packer checks remain enabled")
