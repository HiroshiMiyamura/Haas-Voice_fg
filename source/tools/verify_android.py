"""Check the unminified Android APK(s) against AGP outputs before installing."""

import argparse
import hashlib
import os
import re
import subprocess
import struct
import zipfile
from pathlib import Path

ANDROID = Path(__file__).resolve().parents[1] / "android"
DICTIONARIES = {"assets/dictionaries/ai.tsv", "assets/dictionaries/engineering.tsv"}


def check(condition, message):
    if not condition:
        raise ValueError(message)


def verify_dictionaries(archive):
    packaged = [name for name in archive.namelist() if name.startswith("assets/dictionaries/")]
    check(sorted(packaged) == sorted(DICTIONARIES), "unexpected or missing APK dictionaries")
    for asset in packaged:
        source = ANDROID / "app/src/main" / asset
        check(source.is_file() and source.stat().st_size > 0 and archive.read(asset) == source.read_bytes(),
              f"stale or missing dictionary: {asset}")


def sdk_tool(name):
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    props = ANDROID / "local.properties"
    if not sdk and props.exists():
        match = re.search(r"^sdk\.dir=(.+)$", props.read_text("utf-8"), re.M)
        if match:
            sdk = match[1].replace("\\:", ":").replace("\\\\", "\\")
    check(sdk, "set ANDROID_HOME to verify the packaged Android manifest")
    executable = name + (".exe" if os.name == "nt" else "")
    versions = [p for p in (Path(sdk) / "build-tools").glob("*") if re.fullmatch(r"\d+\.\d+\.\d+", p.name)]
    tools = [p / executable for p in versions if (p / executable).is_file()]
    check(tools, f"missing Android build tool {name}")
    return max(tools, key=lambda p: tuple(map(int, p.parent.name.split("."))))


def verify_permissions(apk):
    aapt = sdk_tool("aapt2")

    def dump(kind, *extra):
        return subprocess.check_output([aapt, "dump", kind, apk, *extra], encoding="utf-8", errors="replace")

    expected = {
        "android.permission." + name for name in (
            "RECORD_AUDIO", "FOREGROUND_SERVICE", "FOREGROUND_SERVICE_MICROPHONE", "SYSTEM_ALERT_WINDOW",
            "POST_NOTIFICATIONS", "INTERNET", "ACCESS_NETWORK_STATE",
        )
    }
    expected.add("com.studioyebisu.haasandroid.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION")
    permissions = set(re.findall(r"^uses-permission[^:]*: name='([^']+)'", dump("permissions"), re.M))
    check(permissions == expected, f"unexpected APK permission changes: {sorted(permissions ^ expected)}")
    manifest = dump("xmltree", "--file", "AndroidManifest.xml")
    for key in ("allowBackup", "fullBackupContent", "usesCleartextTraffic"):
        check(re.search(rf":{key}\(0x[0-9a-f]+\)=false\b", manifest), f"{key} must stay off")
    resources = dump("resources")

    def xml(name):
        entries = re.search(rf"resource (0x\w+) xml/{name}\s+\(\) \(file\) (\S+) type=XML", resources)
        check(entries and "@" + entries[1] in manifest, f"missing XML reference to {name}")
        return dump("xmltree", "--file", entries[2])

    service = xml("accessibility_service_config")
    check(re.search(r":accessibilityFlags\(0x\w+\)=0x0*8000\b", service), "require input method access only")
    check(re.search(r":canRetrieveWindowContent\(0x\w+\)=false\b", service), "window contents enabled")
    check("accessibilityEventTypes" not in service, "unexpected screen event subscription")
    backup = xml("data_extraction_rules")
    for block in ("cloud-backup", "device-transfer"):
        match = re.search(rf"E: {block} .+?(?=\n    E: |\Z)", backup, re.S)
        check(match and "E: include" not in match[0], f"{block} has inclusions")
        excluded = set(re.findall(r'A: domain="(\w+)"[^\n]*\s+A: path="\."', match[0]))
        required = {"root", "file", "database", "sharedpref", "external", "device_root", "device_file",
                    "device_database", "device_sharedpref"}
        check(required <= excluded, f"incomplete {block} exclusions")


def dex_fields(dex, package):
    def integer(offset):
        return struct.unpack_from("<I", dex, offset)[0]

    def string(index):
        start = integer(string_ids + index * 4)
        while dex[start] & 128:
            start += 1
        return dex[start + 1:dex.index(b"\0", start + 1)]

    string_ids = integer(60)
    type_ids = integer(68)
    count, offset = struct.unpack_from("<II", dex, 80)
    prefix = b"Lcom/studioyebisu/" + package.encode() + b"/R$"
    names = set()
    for owner, _, name in struct.iter_unpack("<HHI", dex[offset:offset + count * 8]):
        descriptor = string(integer(type_ids + owner * 4))
        if descriptor.startswith(prefix):
            names.add((descriptor[len(prefix):-1].decode(), string(name).decode()))
    return names


def verify(variant):
    probe = variant == "probe"
    module, kind = ("probe", "debug") if probe else ("app", variant)
    package = "haasprobe" if probe else "haasandroid"
    root = ANDROID / module
    build = root / "build"
    release = kind == "release"
    suffix = "-unsigned" if release else ""
    apk = build / "outputs" / "apk" / kind / f"{module}-{kind}{suffix}.apk"
    parts = ["main", kind]
    if not probe and kind in ("debug", "release"):
        parts.append("live")
    sources = [f for part in parts for f in (root / "src" / part).rglob("*.kt")]
    references = set()
    for source in sources:
        references.update(re.findall(r"(?<![\w.])R\.(\w+)\.(\w+)", source.read_text("utf-8")))
    with zipfile.ZipFile(apk) as archive:
        names = archive.namelist()
        check(len(names) == len(set(names)), "duplicate APK entries")
        dex = {hashlib.sha256(data).digest(): data for name in names
               if re.fullmatch(r"classes\d*\.dex", name) for data in [archive.read(name)]}
        merge = "mergeDexRelease" if release else f"mergeProjectDex{kind.title()}"
        project = build / "intermediates" / "dex" / kind / merge
        members = [file.read_bytes() for file in project.rglob("*.dex")]
        check(members, f"missing project dex under {project}")
        for member in members:
            check(hashlib.sha256(member).digest() in dex, "APK has stale DEX, rebuild with --rerun-tasks")
        check(any(f"/{package}/MainActivity;".encode() in member for member in members), "missing MainActivity")
        if release:
            symbols = build / "intermediates/runtime_symbol_list/release/processReleaseResources/R.txt"
            defined = set(re.findall(r"^int (\w+) (\w+) ", symbols.read_text("utf-8"), re.M))
            used = set().union(*(dex_fields(data, package) for data in members))
        else:
            r_files = [data for data in members if f"/{package}/R;".encode() in data]
            code = [data for data in members if data not in r_files]
            check(r_files and code, "expected separate R and code DEX files for an unminified build")
            defined = set().union(*(dex_fields(data, package) for data in r_files))
            used = set().union(*(dex_fields(data, package) for data in code))
        check(not (references - defined), f"unpackaged resource fields {sorted(references - defined)}")
        check(not (references - used), f"stale app code, missing references {sorted(references - used)}")
        check(all(f.stat().st_mtime_ns <= apk.stat().st_mtime_ns for f in sources), "sources newer than APK")
        pcm = {Path(name).name for name in names if name.endswith(".pcm")}
        classes = b"".join(members)
        if probe:
            check(b"ShortVoicePlayer;" in classes, "missing test player")
            check(b"WebProbeActivity;" in classes, "missing WebView probe")
            check(b"DemoActivity;" in classes, "missing demo editor")
            fixtures = ANDROID / "app/build/voice-fixtures"
            samples = [fixtures / s for s in ("short.pcm", "short_label.pcm", "short_curry.pcm")]
            samples.extend(build / "demo-voice" / f"phrase{i}.pcm" for i in range(1, 4))
            check(pcm == {p.name for p in samples if p.is_file()}, "test assets differ from local fixtures")
            for path in samples:
                if path.is_file():
                    check(path.read_bytes() == archive.read("assets/" + path.name), f"stale sound {path.name}")
        else:
            verify_dictionaries(archive)
            for license_name in ("Terms.txt", "model.txt", "android.txt", "rust.txt", "Apache-2.0.txt"):
                source_notice = ANDROID.parent / "notices" / license_name
                asset = "assets/" + license_name
                check(source_notice.is_file() and source_notice.stat().st_size > 0, f"missing {license_name}")
                check(asset in names and archive.read(asset) == source_notice.read_bytes(),
                      f"stale or missing license: {license_name}")
            lib = "arm64-v8a/libhaas_android.so"
            check("lib/" + lib in names, "missing native engine")
            source = root / "src/main/jniLibs" / lib
            merged = build / "intermediates/merged_native_libs" / kind / f"merge{kind.title()}NativeLibs/out/lib" / lib
            stripped = build / "intermediates/stripped_native_libs" / kind / f"strip{kind.title()}DebugSymbols/out/lib" / lib
            check(merged.read_bytes() == source.read_bytes(), "native engine changed, rebuild APK")
            engine = archive.read("lib/" + lib)
            check(engine == stripped.read_bytes(), "packaged native engine is stale")
            exports = set(re.findall(rb"Java_com_studioyebisu_haasandroid_HaasNative_([A-Za-z0-9_]+)", engine))
            check(exports == {b"nativeGetRssMb", b"nativeLoadModel", b"nativeTranscribePcm16"},
                  f"unexpected native entry points: {sorted(exports)}")
            check(not any(p.endswith(".safetensors") for p in names), "embedded weights")
            verify_permissions(apk)
            for prohibited in ("PackageInstaller", "InstallFlow;", "InstallResultReceiver;", "canRequestPackageInstalls",
                               "MANAGE_UNKNOWN_APP_SOURCES", "getRootInActiveWindow", "getExtractedText",
                               "nativeTranscribeWav", "nativeUnloadModel"):
                check(prohibited.encode() not in classes, f"unexpected install or screen access API: {prohibited}")
            for entry in ("UpdateActivity", "UpdateJobService", "FloatingVoiceService",
                          "HaasInputMethodService", "HaasAccessibilityService", "ReleaseClient"):
                check(f"/{package}/{entry};".encode() in classes, f"missing {entry}")
            if kind == "qa":
                check(len(pcm) >= 9 and b"VoiceCheckActivity;" in classes, "missing QA assets")
                check(all("assets/" + s[:-4] + ".txt" in names for s in pcm), "missing QA expectations")
            else:
                check(not pcm and b"VoiceCheckActivity;" not in classes and b"QaAudioFixtures" not in classes,
                      "QA code or data in live APK")
                check(b"Landroid/media/AudioRecord;" in classes, "missing microphone input")
    print(f"{variant} OK  {len(references)} resources  {len(pcm)} PCM  "
          f"sha256={hashlib.sha256(apk.read_bytes()).hexdigest()}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("variants", nargs="*", default=["debug"])
    for item in parser.parse_args().variants:
        if item not in ("debug", "qa", "release", "probe"):
            parser.error("choose debug, qa, release or probe")
        try:
            verify(item)
        except (ValueError, OSError, zipfile.BadZipFile) as exc:
            parser.exit(1, f"{item}: {exc}\n")
