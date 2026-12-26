#!/usr/bin/env python3
"""Cross-compile AzerothCore (mod-playerbots fork) for Android arm64 and stage it.

Builds with the NDK's clang, using Termux packages (tools/termux.py) as the sysroot for
Boost, OpenSSL, libmariadb and zlib, so none of them need cross-compiling here.
Boost links statically; the rest are shared libraries shipped alongside MariaDB's.

The core (mod-playerbots/azerothcore-wotlk `Playerbot` branch) and its modules are pinned
in tools/azerothcore.lock.json and checked out into native/src/azerothcore. Android/Bionic
source fixes live in native/patches/<repo>/*.patch.

Output:
  native/out/jniLibs/arm64-v8a/lib<app>.so (+ shared library closure)
  native/out/assets/<app>/        manifest.json and the .conf.dist templates
  native/out/assets/azerothcore/  sql.zip: data/sql/{base,updates} and each module's
                                  data/sql, AzerothCore's SourceDirectory for its DB
                                  updater; manifest.json with the client-data release

Client data (Blizzard-derived) is never bundled: the app downloads it in its setup phase,
from the same wowgaming/client-data release AzerothCore's Docker setup uses.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import tempfile
import sys
import zipfile
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import stage_licenses  # noqa: E402
import termux  # noqa: E402

ROOT = termux.ROOT
LOCKFILE = ROOT / "tools" / "azerothcore.lock.json"
SOURCE = ROOT / "native" / "src" / "azerothcore"
PATCHES = ROOT / "native" / "patches"
SQL_UPDATES = ROOT / "tools" / "sql_updates"
SQL_UPDATES_CHARACTERS = ROOT / "tools" / "sql_updates_characters"
BUILD = ROOT / "native" / ".build" / "azerothcore"
SDK = Path(os.environ.get("ANDROID_HOME", Path.home() / "Library/Android/sdk"))
ANDROID_PLATFORM = "android-26"

# app -> config templates to ship, relative to SOURCE
APPS = {
    "authserver": ["src/server/apps/authserver/authserver.conf.dist"],
    "worldserver": [
        "src/server/apps/worldserver/worldserver.conf.dist",
        "modules/mod-playerbots/conf/playerbots.conf.dist",
        "modules/mod-autobalance/conf/AutoBalance.conf.dist",
        "modules/mod-individual-progression/conf/individualProgression.conf.dist",
        "modules/mod-dungeon-clear/conf/mod_dungeon_clear.conf.dist",
        "modules/mod-llm-chatter/conf/mod_llm_chatter.conf.dist",
    ],
}

# Unused files omitted when packing mod-llm-chatter/tools into assets/llm_chatter/bridge.zip.
LLM_CHATTER_SKIP_DIRS = {"tests", "__pycache__"}
LLM_CHATTER_SKIP_FILES = {"requirements.txt"}


def run(*cmd: str | Path, cwd: Path | None = None) -> None:
    print("+", " ".join(str(c) for c in cmd), flush=True)
    subprocess.run([str(c) for c in cmd], cwd=cwd, check=True)


def host_tool(path: Path) -> Path:
    """CMake/Ninja/strip are .exe on a Windows host but extensionless on Unix."""
    if os.name == "nt" and path.suffix == "":
        candidate = path.with_suffix(".exe")
        if candidate.is_file():
            return candidate
    return path


def latest(pattern: str, base: Path) -> Path:
    found = sorted(base.glob(pattern))
    if not found:
        sys.exit(f"not found: {base}/{pattern}")
    return found[-1]


def checkout_repo(path: Path, pin: dict, patches: Path) -> None:
    """Shallow checkout of exactly the pinned commit, then apply our patches."""
    # Offline/slow-network hosts can materialize the pinned commit from a codeload
    # tarball with tools/materialize_source.py. That creates a local git repo and
    # records the upstream commit here; patches still apply against the exact tree.
    marker = path / ".pinned-source-commit"
    if marker.is_file() and marker.read_text().strip() == pin["commit"]:
        apply_patches(path, sorted(patches.glob("*.patch")))
        return
    if not (path / ".git").exists():
        path.parent.mkdir(parents=True, exist_ok=True)
        run("git", "clone", "--depth", "1", "--branch", pin["branch"], pin["repo"], path)
    head = subprocess.check_output(["git", "-C", str(path), "rev-parse", "HEAD"], text=True).strip()
    if head != pin["commit"]:
        # Applied patches would block the checkout. Stash, not reset, so no edit is ever lost.
        run("git", "-C", path, "stash", "push", "--quiet")
        run("git", "-C", path, "fetch", "--depth", "1", "origin", pin["commit"])
        run("git", "-C", path, "checkout", "--detach", pin["commit"])
    apply_patches(path, sorted(patches.glob("*.patch")))


def apply_patches(path: Path, series: list[Path]) -> None:
    """Brings the tracked files to pinned commit + patch series, keeping the checkout as is
    when it already matches (so unchanged sources do not rebuild).

    Patches may stack on the same file, so the series is checked as a whole: applied to a
    scratch index from HEAD, then compared with the working tree. A tree that matches
    neither HEAD nor the series holds edits no patch records; stop rather than lose them.
    """
    if not series:
        return
    git = ["git", "-C", str(path)]
    with tempfile.TemporaryDirectory() as scratch:
        env = {**os.environ, "GIT_INDEX_FILE": str(Path(scratch) / "index")}
        subprocess.run([*git, "read-tree", "HEAD"], env=env, check=True)
        for patch in series:
            subprocess.run([*git, "apply", "--cached", str(patch)], env=env, check=True)
        expected = subprocess.check_output([*git, "write-tree"], env=env, text=True).strip()
    if subprocess.run([*git, "diff", "--quiet", expected], check=False).returncode == 0:
        return
    if subprocess.run([*git, "diff", "--quiet", "HEAD"], check=False).returncode != 0:
        sys.exit(f"{path} has edits that are not in {series[0].parent}; regenerate the patches first")
    for patch in series:
        run(*git, "apply", patch)


def checkout(lock: dict) -> None:
    checkout_repo(SOURCE, lock, PATCHES / "azerothcore")
    for name, pin in lock.get("modules", {}).items():
        checkout_repo(SOURCE / "modules" / name, pin, PATCHES / name)


def mysql_config_shim(usr: Path, version: str) -> Path:
    """AzerothCore's FindMySQL asks mysql_config for the version (>= 8.0), include dir
    and libs. Termux's own script hardcodes Termux paths, so answer for the sysroot."""
    libdir = usr / "lib" / "aarch64-linux-android"
    shim = BUILD / ("mysql_config.exe" if os.name == "nt" else "mysql_config")
    shim.parent.mkdir(parents=True, exist_ok=True)
    if os.name == "nt":
        # Windows CMake cannot execute the shell shim; build a tiny native helper.
        source = BUILD / "mysql_config_shim.rs"
        source.write_text(
            "fn main() {\n"
            "    let arg = std::env::args().nth(1).unwrap_or_default();\n"
            "    match arg.as_str() {\n"
            f"        \"--version\" => println!(\"{version}\"),\n"
            f"        \"--include\" => println!(\"-I{usr.as_posix()}/include/mariadb\"),\n"
            f"        \"--libs\" | \"--libs_r\" | \"--cflags\" => println!(\"-L{libdir.as_posix()} -lmariadb\"),\n"
            "        _ => {}\n"
            "    }\n"
            "}\n"
        )
        run("rustc", "-O", "-o", shim, source)
        return shim
    shim.write_text(
        "#!/bin/sh\n"
        'case "$1" in\n'
        f'  --version) echo "{version}" ;;\n'
        f'  --include) echo "-I{usr}/include/mariadb" ;;\n'
        f'  --libs|--libs_r) echo "-L{libdir} -lmariadb" ;;\n'
        "esac\n"
    )
    shim.chmod(0o755)
    return shim


def configure(usr: Path, lock_termux: dict) -> None:
    ndk = latest("*", SDK / "ndk")
    cmake_bin = latest("*/bin", SDK / "cmake")
    mariadb_version = lock_termux["packages"]["mariadb"]["version"].split(":")[-1]
    boost_version = lock_termux["packages"]["boost"]["version"].split(":")[-1]
    libdir = usr / "lib"
    ccache_args: list[str] = []
    if ccache := shutil.which("ccache"):
        ccache_args = [
            f"-DCMAKE_C_COMPILER_LAUNCHER={ccache}",
            f"-DCMAKE_CXX_COMPILER_LAUNCHER={ccache}",
        ]
    run(
        host_tool(cmake_bin / "cmake"), "-S", SOURCE, "-B", BUILD, "-G", "Ninja",
        f"-DCMAKE_MAKE_PROGRAM={host_tool(cmake_bin / 'ninja')}",
        f"-DCMAKE_TOOLCHAIN_FILE={ndk / 'build/cmake/android.toolchain.cmake'}",
        *ccache_args,
        "-DANDROID_ABI=arm64-v8a",
        f"-DANDROID_PLATFORM={ANDROID_PLATFORM}",
        "-DANDROID_STL=c++_shared",
        "-DCMAKE_BUILD_TYPE=Release",
        # Search the Termux sysroot for packages and libraries.
        f"-DCMAKE_FIND_ROOT_PATH={usr}",
        f"-DCMAKE_EXE_LINKER_FLAGS=-L{libdir}",  # bz2/lzma pulled in by static Boost.Iostreams
        f"-DBoost_DIR={libdir / 'cmake' / f'Boost-{boost_version}'}",
        "-DBoost_USE_STATIC_LIBS=ON",
        f"-DMYSQL_CONFIG={mysql_config_shim(usr, mariadb_version)}",
        f"-DMYSQL_INCLUDE_DIR={usr / 'include' / 'mariadb'}",
        f"-DMYSQL_LIBRARY={libdir / 'aarch64-linux-android' / 'libmariadb.so'}",
        f"-DOPENSSL_ROOT_DIR={usr}",
        f"-DOPENSSL_INCLUDE_DIR={usr / 'include'}",
        f"-DOPENSSL_CRYPTO_LIBRARY={libdir / 'libcrypto.so'}",
        f"-DOPENSSL_SSL_LIBRARY={libdir / 'libssl.so'}",
        # What to build: both servers, scripts and modules linked in statically.
        "-DAPPS_BUILD=all",
        "-DTOOLS_BUILD=none",
        "-DSCRIPTS=static",
        "-DMODULES=static",
        "-DBUILD_TESTING=0",
        "-DWITHOUT_METRICS=1",
        f"-DCMAKE_INSTALL_PREFIX={BUILD / 'install'}",
    )


def stage(usr: Path, app: str, lock: dict) -> None:
    binary = BUILD / "src" / "server" / "apps" / app
    # Windows does not implement the execute bit for os.access; the Android/Ninja
    # output is still an ELF and will be validated by llvm-strip/readelf below.
    executable = binary.is_file() and (os.name == "nt" or os.access(binary, os.X_OK))
    if not executable:
        sys.exit(f"built {app} binary not found at {binary}")
    # OpenSSL 3 keeps RC4 (world socket header encryption) in its legacy provider, a module
    # it loads by file name from OPENSSL_MODULES; the app points that at its library links.
    legacy = usr / "lib" / "ossl-modules" / "legacy.so"
    links = termux.stage_closure({binary: f"lib{app}.so", legacy: "libossl_legacy.so"}, usr)
    links["legacy.so"] = "libossl_legacy.so"
    # The NDK toolchain always compiles with -g. Ship without symbols (19 MB on the world
    # server); the unstripped binary stays in the build dir for symbolizing crashes.
    strip = host_tool(latest("*/toolchains/llvm/prebuilt/*/bin/llvm-strip*", SDK / "ndk"))
    run(strip, "--strip-all", termux.JNI / f"lib{app}.so")

    assets = termux.ASSETS / app
    if assets.exists():
        shutil.rmtree(assets)
    assets.mkdir(parents=True)
    for conf in APPS[app]:
        shutil.copyfile(SOURCE / conf, assets / Path(conf).name)
    if app == "worldserver":
        shutil.copytree(ROOT / "tools" / "lua_scripts", assets / "lua_scripts")
        stage_llm_chatter(lock)

    modules = {name: pin["commit"] for name, pin in lock.get("modules", {}).items()}
    termux.write_manifest(app, {
        "commit": lock["commit"],
        "modules": modules,
        "executable": f"lib{app}.so",
        "links": links,
    })
    size = (termux.JNI / f"lib{app}.so").stat().st_size / 1e6
    print(f"Staged {app} ({size:.1f} MB) with {len(links)} libraries, AzerothCore {lock['commit'][:10]}")


def stage_llm_chatter(lock: dict) -> None:
    """Packs mod-llm-chatter's Python bridge and pure-Python shims into bridge.zip."""
    pin = lock.get("modules", {}).get("mod-llm-chatter")
    if not pin:
        return
    tools_src = SOURCE / "modules" / "mod-llm-chatter" / "tools"
    pylibs_src = ROOT / "tools" / "llm_chatter_pylibs"
    if not tools_src.is_dir():
        sys.exit(f"mod-llm-chatter tools dir not found at {tools_src}")
    assets = termux.ASSETS / "llm_chatter"
    if assets.exists():
        shutil.rmtree(assets)
    assets.mkdir(parents=True)
    archive = assets / "bridge.zip"
    partial = archive.with_suffix(".part")
    count = 0
    with zipfile.ZipFile(partial, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for path in sorted(tools_src.rglob("*")):
            if not path.is_file():
                continue
            rel = path.relative_to(tools_src)
            if any(part in LLM_CHATTER_SKIP_DIRS for part in rel.parts):
                continue
            if rel.name in LLM_CHATTER_SKIP_FILES or path.suffix in (".pyc", ".pyo"):
                continue
            zf.write(path, f"tools/{rel.as_posix()}")
            count += 1
        for path in sorted(pylibs_src.rglob("*")):
            if not path.is_file():
                continue
            rel = path.relative_to(pylibs_src)
            if "__pycache__" in rel.parts or path.suffix in (".pyc", ".pyo"):
                continue
            zf.write(path, f"pylibs/{rel.as_posix()}")
            count += 1
    partial.replace(archive)
    termux.write_manifest("llm_chatter", {
        "commit": pin["commit"],
        "bridgeZip": "bridge.zip",
        "bridgeSha256": termux.sha256(archive),
    })
    print(f"Staged llm_chatter bridge.zip ({archive.stat().st_size / 1e6:.1f} MB, {count} files)")


CLIENT_DATA_MIRRORS = {
    "v20.0": "https://www.modelscope.cn/datasets/durruo/azerothdroid-client-data/resolve/master/client-data-v20.0.zip",
}


def client_data_release() -> dict:
    """The client-data version AzerothCore's installer pins, so data matches the core."""
    script = (SOURCE / "apps/installer/includes/functions.sh").read_text()
    version = re.search(r"local VERSION=(v[\d.]+)", script)
    url = re.search(r"(https://github\.com/wowgaming/client-data/releases/download/)\$VERSION(/\S+)", script)
    if not version or not url:
        sys.exit("client-data release not found in apps/installer/includes/functions.sh")
    ver = version.group(1)
    official_url = url.group(1) + ver + url.group(2)
    return {"version": ver, "url": CLIENT_DATA_MIRRORS.get(ver, official_url)}


def stage_sql(lock: dict) -> None:
    """Zips the SQL AzerothCore's updater reads, laid out as its SourceDirectory.
    data/sql/archive is left out: it only holds already-merged history, and missing
    files are cleaned from the updates table (Updates.CleanDeadRefMaxCount = -1)."""
    custom_world_sql = sorted(SQL_UPDATES.glob("*.sql")) if SQL_UPDATES.is_dir() else []
    custom_char_sql = sorted(SQL_UPDATES_CHARACTERS.glob("*.sql")) if SQL_UPDATES_CHARACTERS.is_dir() else []
    custom_hash = hashlib.sha256(
        b"".join(path.read_bytes() for path in (custom_world_sql + custom_char_sql))
    ).hexdigest()
    identity = hashlib.sha256(
        (json.dumps(lock, sort_keys=True) + custom_hash).encode()
    ).hexdigest()[:16]
    assets = termux.ASSETS / "azerothcore"
    manifest = {"sqlIdentity": identity, "clientData": client_data_release()}
    archive = assets / "sql.zip"
    current = assets / "manifest.json"
    if archive.is_file() and current.is_file() and json.loads(current.read_text()) == manifest:
        return
    roots = ["data/sql/base", "data/sql/updates"]
    for name in lock.get("modules", {}):
        path = f"modules/{name}/data/sql"
        if (SOURCE / path).is_dir():
            roots.append(path)
        else:
            print(f"Module {name} has no data/sql; skipping SQL packaging for it", flush=True)
    assets.mkdir(parents=True, exist_ok=True)
    partial = archive.with_suffix(".part")
    with zipfile.ZipFile(partial, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for root in roots:
            root_path = SOURCE / root
            for path in sorted(root_path.rglob("*")):
                if not path.is_file():
                    continue
                # Never auto-apply module optional/ maintenance SQL (e.g. mod-llm-chatter memory_cleanup.sql).
                if root.startswith("modules/") and "optional" in path.relative_to(root_path).parts:
                    continue
                zf.write(path, path.relative_to(SOURCE).as_posix())
        for path in custom_world_sql:
            zf.write(path, f"data/sql/updates/pending_db_world/{path.name}")
        for path in custom_char_sql:
            zf.write(path, f"data/sql/updates/pending_db_characters/{path.name}")
    partial.replace(archive)
    termux.write_manifest("azerothcore", manifest)
    print(f"Staged sql.zip ({archive.stat().st_size / 1e6:.0f} MB), client data {manifest['clientData']['version']}")


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("apps", nargs="*", default=sorted(APPS), choices=sorted(APPS))
    parser.add_argument("--reconfigure", action="store_true", help="wipe the CMake build directory first")
    parser.add_argument("--jobs", "-j", type=int, help="parallel compile jobs (default: ninja's)")
    args = parser.parse_args()

    lock_termux = termux.load_lock()
    usr = termux.sysroot(lock_termux)
    lock = json.loads(LOCKFILE.read_text())
    checkout(lock)
    if args.reconfigure and BUILD.exists():
        shutil.rmtree(BUILD)
    configure(usr, lock_termux)
    jobs = ["-j", str(args.jobs)] if args.jobs else []
    run(host_tool(latest("*/bin", SDK / "cmake") / "cmake"), "--build", BUILD, *jobs, "--target", *args.apps)
    for app in args.apps:
        stage(usr, app, lock)
    stage_sql(lock)
    stage_licenses.stage(usr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
