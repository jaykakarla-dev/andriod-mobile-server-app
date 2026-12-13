"""Build Spark's private offline Docker package directory. Python 3.10+, requests, GnuPG.

Run from a connected Windows or Linux development machine. Verify the source
release signatures, the SHA-256 index chain, and the pinned cloud image manifest
before copying any package to work/bundle/debs. No install or root is needed.
"""
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
import hashlib
import json
import lzma
import re
import shutil
import subprocess
import time

import requests

ROOT = Path(__file__).resolve().parents[2]
CACHE = ROOT / "work/offline-debs"
DEST = ROOT / "work/bundle/debs"
CLOUD = "https://cloud-images.ubuntu.com/minimal/releases/noble/release-20261211/"
UBUNTU = "https://ports.ubuntu.com/ubuntu-ports/"
DOCKER = "https://download.docker.com/linux/ubuntu/"
KEYS = {
    "ubuntu": ("F6ECB3762474EDA9D21B7022871920D1991BC93C",
               "https://keyserver.ubuntu.com/pks/lookup?op=get&search=0xF6ECB3762474EDA9D21B7022871920D1991BC93C"),
    "docker": ("9DC858229FC7DD38854AE2D88D81803C0EBFCD88", DOCKER + "gpg"),
}
PINS = {
    "containerd.io": "1.7.29", "docker-ce": "5:28.5.0",
    "docker-ce-cli": "5:28.5.0", "docker-buildx-plugin": "0.29.1",
    "docker-compose-plugin": "2.40.3",
}
SYSTEM = {"iptables", "libip4tc2", "libip6tc2", "libnetfilter-conntrack3",
          "libnfnetlink0", "libnftnl11"}
IMAGE = "7796da5675bf13d2a9b7308b51b655433c4d405b5740994c75bab60ecb72b200"
MANIFEST = "281e7d12e46123c001fccf08186a6991cef58505dfa949437109277c4cafc773"


def require(ok, message):
    if not ok:
        raise ValueError(message)


def digest(data):
    return hashlib.sha256(data).hexdigest()


def fetch(url, name, sha=None):
    target = CACHE / name
    if target.exists():
        cached = target.read_bytes()
        if not sha or digest(cached) == sha:
            return cached
    for attempt in range(4):
        try:
            reply = requests.get(url, timeout=(10, 80))
            reply.raise_for_status()
            require(reply.url.startswith("https://"), "Unexpected insecure redirect")
            require(not sha or digest(reply.content) == sha, f"{name}: SHA-256 mismatch")
            tmp = target.with_suffix(target.suffix + ".tmp")
            tmp.write_bytes(reply.content)
            tmp.replace(target)
            return reply.content
        except (ValueError, requests.RequestException):
            if attempt == 3:
                raise
            time.sleep(attempt + 1)


def gpg(*args):
    exe = shutil.which("gpg") or r"C:\Program Files\Git\usr\bin\gpg.exe"
    return subprocess.run([exe, "--homedir", "gpghome", "--batch", "--no-autostart",
                           "--status-fd", "1", *args], cwd=CACHE,
                          capture_output=True, check=True, text=True).stdout


def index(name, url, path):
    fingerprint, key = KEYS[name]
    fetch(key, name + "-key")
    gpg("--import", name + "-key")
    release = fetch(url + "dists/noble/InRelease", name + "-release")
    status = gpg("--verify", name + "-release")
    require(any(line.startswith("[GNUPG:] VALIDSIG ") and line.split()[-1] == fingerprint
                for line in status.splitlines()), f"{name}: Unexpected release signer")
    match = re.search(r"^ ([0-9a-f]{64})\s+(\d+) " + re.escape(path) + r"$",
                      release.decode(), re.MULTILINE)
    require(match, f"{name}: Missing arm64 index")
    data = fetch(url + "dists/noble/" + path,
                 "ubuntu-release.xz" if name == "ubuntu" else "docker-packages", match[1])
    require(len(data) == int(match[2]), f"{name}: Index size mismatch")
    if path.endswith(".xz"):
        data = lzma.decompress(data)
    for paragraph in data.decode().split("\n\n"):
        pkg = paragraph.split("\n", 1)[0].removeprefix("Package: ")
        if pkg not in (SYSTEM if name == "ubuntu" else PINS):
            continue
        row = dict(re.findall(r"^([\w-]+): (.*)$", paragraph, re.MULTILINE))
        if name == "docker" and row["Version"] != PINS[pkg] + "-1~ubuntu.24.04~noble":
            continue
        require(row["Architecture"] == "arm64", f"{pkg}: Wrong CPU")
        row["url"] = url + row["Filename"]
        yield pkg, row


def check_dependencies(rows):
    manifest = fetch(CLOUD + "ubuntu-24.04-minimal-cloudimg-arm64.manifest",
                     "base.manifest", MANIFEST).decode().splitlines()
    engine = ROOT / "Spark/app/src/main/java/com/falconova/spark/Engine.java"
    require(IMAGE in engine.read_text(encoding="utf8"), "Update base manifest to match Engine.java")
    base = {line.split()[0].split(":")[0]: line.split()[1] for line in manifest}
    available = {**base, **{k: v["Version"] for k, v in rows.items()}}
    require({"curl", "openssl", "ca-certificates", "iproute2", "kmod", "systemd",
             "bash", "util-linux", "python3"} <= base.keys(), "Missing cloud image utilities")
    for pkg, row in rows.items():
        for field in ("Pre-Depends", "Depends"):
            for dep in filter(None, row.get(field, "").split(",")):
                match = re.fullmatch(r"([\w.+-]+)(?: \((=|>=) ([^)]+)\))?", dep.strip())
                require(match and match[1] in available, f"{pkg}: unsatisfied dependency {dep}")
                installed = available[match[1]]
                if match[2] == "=":
                    require(installed == match[3], f"{pkg}: version mismatch for {dep}")
                elif match[2] == ">=":
                    # For this exact pinned closure, all comparisons differ in the
                    # numeric prefix or use identical versions. Fail closed on ties.
                    def nums(s):
                        return tuple(map(int, re.findall(r"\d+", s)))
                    require(installed == match[3] or nums(installed) > nums(match[3]),
                            f"{pkg}: verify minimum version for {dep}")


def package(item):
    name, row = item
    data = fetch(row["url"], name + ".deb", row["SHA256"])
    require(len(data) == int(row["Size"]) and data.startswith(b"!<arch>\n"),
            f"{name}: Bad Debian archive")
    print(f"{name} {row['Version']} {len(data)} verified", flush=True)


def main():
    CACHE.mkdir(parents=True, exist_ok=True)
    (CACHE / "gpghome").mkdir(mode=0o700, exist_ok=True)
    rows = dict(index("ubuntu", UBUNTU, "main/binary-arm64/Packages.xz"))
    rows.update(index("docker", DOCKER, "stable/binary-arm64/Packages"))
    require(rows.keys() == SYSTEM | PINS.keys(), "Pinned package missing")
    check_dependencies(rows)
    with ThreadPoolExecutor(max_workers=8) as workers:
        list(workers.map(package, rows.items()))
    DEST.mkdir(parents=True, exist_ok=True)
    require({p.name for p in DEST.glob("*.deb")} <= {p + ".deb" for p in rows},
            "Unexpected extra packages in output directory")
    lines = []
    for name in sorted(rows):
        filename = name + ".deb"
        if not (DEST / filename).exists() or digest((DEST / filename).read_bytes()) != rows[name]["SHA256"]:
            shutil.copyfile(CACHE / filename, DEST / filename)
        require(digest((DEST / filename).read_bytes()) == rows[name]["SHA256"], filename)
        lines.append(rows[name]["SHA256"] + "  " + filename + "\n")
    (DEST / "SHA256SUMS").write_bytes("".join(lines).encode("ascii"))
    (CACHE / "verified.json").write_text(json.dumps(rows, indent=2), encoding="utf8")
    print(f"{len(rows)} packages. {sum(int(r['Size']) for r in rows.values()):,} bytes")


if __name__ == "__main__":
    main()
