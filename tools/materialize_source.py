#!/usr/bin/env python3
"""Materialize a pinned GitHub commit from a codeload tarball.

For hosts where a shallow git clone over the network is unreliable, download the
exact commit archive, unpack it, and make a local git repository with one commit so
the AzerothDroid patch series can still be applied with `git apply`.
"""
from __future__ import annotations

import argparse
import shutil
import subprocess
import sys
import tarfile
import tempfile
from pathlib import Path


def run(*cmd: str | Path) -> None:
    print("+", " ".join(map(str, cmd)), flush=True)
    subprocess.run([str(c) for c in cmd], check=True)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("repo", help="GitHub owner/name")
    parser.add_argument("commit")
    parser.add_argument("destination", type=Path)
    parser.add_argument("--archive", type=Path, help="already downloaded .tar.gz")
    args = parser.parse_args()

    archive = args.archive or Path(tempfile.gettempdir()) / f"{args.repo.split('/')[-1]}-{args.commit}.tar.gz"
    if not archive.is_file():
        url = f"https://codeload.github.com/{args.repo}/tar.gz/{args.commit}"
        archive.parent.mkdir(parents=True, exist_ok=True)
        run("curl", "-L", "--retry", "8", "--retry-delay", "2", "--retry-all-errors", "-o", archive, url)

    with tempfile.TemporaryDirectory() as scratch:
        with tarfile.open(archive, "r:gz") as tar:
            tar.extractall(scratch, filter="data")
        roots = [p for p in Path(scratch).iterdir() if p.is_dir()]
        if len(roots) != 1:
            sys.exit(f"unexpected archive layout: {[p.name for p in roots]}")
        args.destination.parent.mkdir(parents=True, exist_ok=True)
        if args.destination.exists():
            shutil.rmtree(args.destination)
        shutil.move(str(roots[0]), str(args.destination))

    run("git", "-C", args.destination, "init", "-q")
    # Force-add files matched by the upstream .gitignore too: a release tarball is the
    # complete tracked tree, and patch application expects every one of those files.
    run("git", "-C", args.destination, "add", "-A", "-f")
    run(
        "git", "-C", args.destination,
        "-c", "user.name=azerothdroid-build",
        "-c", "user.email=build@localhost",
        "commit", "-q", "-m", f"pinned {args.commit}",
    )
    (args.destination / ".pinned-source-commit").write_text(args.commit + "\n")
    print(f"materialized {args.repo}@{args.commit[:12]} at {args.destination}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
