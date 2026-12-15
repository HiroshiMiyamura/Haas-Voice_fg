"""Build the Android arm64 engine with portable compiler paths and 16 KiB ELF alignment."""

import argparse
import os
from pathlib import Path
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[1]
TARGET = "aarch64-linux-android"
LIB = "libhaas_android.so"


def build(ndk, offline, cli):
    platform = {"win32": "windows-x86_64", "darwin": "darwin-x86_64", "linux": "linux-x86_64"}[sys.platform]
    compiler = TARGET + "26-clang" + (".cmd" if sys.platform == "win32" else "")
    linker = ndk / "toolchains" / "llvm" / "prebuilt" / platform / "bin" / compiler
    if not linker.is_file():
        raise SystemExit(f"NDK compiler not found: {linker}")
    env = dict(os.environ)
    env["CARGO_TARGET_AARCH64_LINUX_ANDROID_LINKER"] = str(linker)
    env.pop("RUSTFLAGS", None)
    cargo = Path(env.get("CARGO_HOME", Path.home() / ".cargo")).resolve()
    flags = ["-C", "link-arg=-Wl,-z,max-page-size=16384"]
    for directory, prefix in [(cargo, "/cargo"), (ROOT, "/app"), (Path.home(), "/home/builder")]:
        for original in dict.fromkeys([str(directory), directory.as_posix()]):
            flags.append(f"--remap-path-prefix={original}={prefix}")
    env["CARGO_ENCODED_RUSTFLAGS"] = "\x1f".join(flags)
    cmd = ["cargo", "build", "--locked", "--release", "--target", TARGET, "-p", "haas-jni"]
    if cli:
        cmd.extend(["-p", "haas-cli"])
    if offline:
        cmd.append("--offline")
    subprocess.run(cmd, cwd=ROOT, env=env, check=True)
    output = ROOT / env.get("CARGO_TARGET_DIR", "target") / TARGET / "release" / LIB
    data = output.read_bytes()
    for source in [ROOT, cargo, Path.home()]:
        if any(n.encode() in data for n in (str(source), source.as_posix())):
            raise SystemExit("Local build path in native library")
    dest = ROOT / "android/app/src/main/jniLibs/arm64-v8a" / LIB
    dest.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(output, dest)
    print(f"{dest.name} ready ({len(data):,} bytes)")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ndk", type=Path, default=os.environ.get("ANDROID_NDK_HOME"))
    parser.add_argument("--offline", action="store_true")
    parser.add_argument("--cli", action="store_true")
    args = parser.parse_args()
    if args.ndk is None:
        parser.error("set ANDROID_NDK_HOME or provide --ndk")
    build(args.ndk.resolve(), args.offline, args.cli)
