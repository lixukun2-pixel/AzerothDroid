#!/usr/bin/env python3
"""Stage the Termux (Bionic, arm64) Python 3 runtime into the APK for mod-llm-chatter.

  * python3.14 goes to jniLibs as libpython3.so, together with every shared library it
    needs and every required lib-dynload/*.so C-extension module (named libpymod_*.so so
    Android extracts them into nativeLibraryDir where dlopen() is permitted under W^X);
  * the pure-Python standard library is packed into assets/python/python314.zip so the
    app copies one archive instead of unpacking 1,000+ small files on first start;
  * Termux's ca-certificates bundle goes to assets/python/cert.pem for HTTPS TLS calls.

Output: native/out/jniLibs/arm64-v8a/ and native/out/assets/python/.
"""
from __future__ import annotations

import argparse
import re
import shutil
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import termux  # noqa: E402

# Unused/test stdlib directories omitted from python314.zip to keep the APK slim.
SKIP_STDLIB_DIRS = {
    "__pycache__",
    "config-3.14-aarch64-linux-android",
    "ensurepip",
    "idlelib",
    "lib-dynload",
    "pydoc_data",
    "site-packages",
    "test",
    "tkinter",
    "turtledemo",
    "venv",
}

# Unused/test lib-dynload C-extensions omitted from jniLibs.
SKIP_DYNLOAD_PREFIXES = (
    "_ctypes_test.",
    "_curses.",
    "_curses_panel.",
    "_dbm.",
    "_gdbm.",
    "_lsprof.",
    "_remote_debugging.",
    "_sqlite3.",
    "_test",
    "_xxtestfuzz.",
    "readline.",
    "xxlimited",
    "xxsubtype.",
)


def _find_python_version_dir(usr: Path) -> tuple[Path, Path, str]:
    """Returns (python_bin, stdlib_dir, majmin_nodot) e.g. (usr/bin/python3.14, usr/lib/python3.14, '314')."""
    candidates = sorted(
        p for p in (usr / "lib").glob("python3.*")
        if p.is_dir() and re.fullmatch(r"python3\.\d+", p.name)
    )
    if not candidates:
        sys.exit(f"no python3.X stdlib directory found under {usr / 'lib'}")
    stdlib = candidates[-1]
    binary = usr / "bin" / stdlib.name
    if not binary.is_file():
        sys.exit(f"python binary not found at {binary}")
    nodot = stdlib.name.removeprefix("python").replace(".", "")
    return binary, stdlib, nodot


def _dynload_apk_name(filename: str) -> str:
    stem = filename.split(".", 1)[0]
    safe = re.sub(r"[^A-Za-z0-9_]+", "_", stem).strip("_")
    return f"libpymod_{safe}.so"


def _pack_stdlib(stdlib: Path, target_zip: Path) -> int:
    count = 0
    partial = target_zip.with_suffix(".part")
    with zipfile.ZipFile(partial, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for path in sorted(stdlib.rglob("*")):
            if not path.is_file():
                continue
            rel = path.relative_to(stdlib)
            if any(part in SKIP_STDLIB_DIRS for part in rel.parts):
                continue
            if path.suffix in (".pyc", ".pyo", ".so", ".a", ".whl"):
                continue
            zf.write(path, rel.as_posix())
            count += 1
    partial.replace(target_zip)
    return count


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--update", action="store_true", help="re-resolve tools/termux.lock.json from the live index")
    args = parser.parse_args()

    lock = termux.load_lock(update=args.update)
    usr = termux.sysroot(lock)

    python_bin, stdlib_dir, nodot = _find_python_version_dir(usr)
    dynload_dir = stdlib_dir / "lib-dynload"
    if not dynload_dir.is_dir():
        sys.exit(f"python lib-dynload not found at {dynload_dir}")

    executables: dict[Path, str] = {python_bin: "libpython3.so"}
    dynload_map: dict[str, str] = {}
    for ext in sorted(dynload_dir.glob("*.so")):
        if ext.name.startswith(SKIP_DYNLOAD_PREFIXES):
            continue
        apk_name = _dynload_apk_name(ext.name)
        executables[ext] = apk_name
        dynload_map[ext.name] = apk_name

    links = termux.stage_closure(executables, usr)

    assets = termux.ASSETS / "python"
    if assets.exists():
        shutil.rmtree(assets)
    assets.mkdir(parents=True)

    stdlib_zip_name = f"python{nodot}.zip"
    stdlib_zip = assets / stdlib_zip_name
    file_count = _pack_stdlib(stdlib_dir, stdlib_zip)

    cert_src = usr / "etc" / "tls" / "cert.pem"
    if not cert_src.is_file():
        sys.exit(f"Termux CA bundle not found at {cert_src}")
    cert_dst = assets / "cert.pem"
    shutil.copyfile(cert_src, cert_dst)

    version = lock["packages"]["python"]["version"]
    termux.write_manifest("python", {
        "version": version,
        "stdlibDir": stdlib_dir.name,
        "stdlibZip": stdlib_zip_name,
        "executable": "libpython3.so",
        "links": links,
        "dynload": dynload_map,
        "stdlibSha256": termux.sha256(stdlib_zip),
        "certSha256": termux.sha256(cert_dst),
    })

    zip_mb = stdlib_zip.stat().st_size / 1e6
    print(
        f"Staged Python {version}: {len(dynload_map)} dynload modules, "
        f"{len(links)} shared libraries, {stdlib_zip_name} ({zip_mb:.1f} MB, {file_count} files)"
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
