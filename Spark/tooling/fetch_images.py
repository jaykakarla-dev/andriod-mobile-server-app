"""Download a pinned, public Linux/ARM64 Dokploy set as a Docker/OCI archive.

Run with Python 3.11+ and requests. No local Docker daemon or login required.
The pinned manifest lists are fetched by digest so mutable tags cannot alter a
later build. Refresh pins deliberately together with the reviewed installer.
"""
from concurrent.futures import ThreadPoolExecutor, as_completed
import gzip
import hashlib
import io
import json
from pathlib import Path
import re
import tarfile
import time
from urllib.parse import urljoin, urlparse

import requests
from urllib3.exceptions import HTTPError as TransferError

WORK = Path(__file__).resolve().parents[2] / "work"
CACHE = WORK / "offline-images"
ARCHIVE = WORK / "bundle" / "images.tar"
HUB = "https://registry-1.docker.io"
ACCEPT = ", ".join([
    "application/vnd.docker.distribution.manifest.list.v2+json",
    "application/vnd.oci.image.index.v1+json",
    "application/vnd.docker.distribution.manifest.v2+json",
    "application/vnd.oci.image.manifest.v1+json",
])
PINS = [
    ("library/postgres", "16", "ce81150802644ddfac1db4da9e63be6f2a3818aa6ee98a7a28838aeea65dc37a"),
    ("dokploy/dokploy", "v0.31.12", "1d4836323ae6db0ee0600d58fb097f974cf4e3915edcfd876733b87b56ff6df7"),
    ("library/traefik", "v3.8.0", "00c9734983e74ae35a1fc18eaee9e9da13f3dde95c4e45b3b8c3b60e0dbd2d17"),
]


def check(ok, detail):
    if not ok:
        raise ValueError(detail)


def sha(stream):
    return "sha256:" + hashlib.file_digest(stream, "sha256").hexdigest()


def cache_file(digest):
    check(re.fullmatch("sha256:[a-f0-9]{64}", digest), "Invalid digest")
    return CACHE / digest[7:]


def blob(digest):
    return "blobs/sha256/" + cache_file(digest).name


def token(repo):
    with requests.get("https://auth.docker.io/token", params={
        "service": "registry.docker.io", "scope": f"repository:{repo}:pull",
    }, timeout=(10, 25)) as r:
        r.raise_for_status()
        return r.json()["token"]


def fetch(repo, desc, bearer, kind="blobs", *, span=None):
    digest, size = desc["digest"], desc.get("size")
    dest = cache_file(digest)
    if span is None and dest.exists() and (size is None or dest.stat().st_size == size):
        with dest.open("rb") as src:
            if sha(src) == digest:
                return dest
    temp = dest.with_suffix(".part")
    if span is not None:
        first, last = span
        temp = dest.with_suffix(f".{first}-{last}.chunk")
        length = last - first + 1
    else:
        length = size
    for n in range(6):
        try:
            url = f"{HUB}/v2/{repo}/{kind}/{digest}"
            for _ in range(6):
                check(urlparse(url).scheme == "https", "Non-HTTPS redirect")
                headers = {"Accept-Encoding": "identity"}
                if span is not None:
                    headers["Range"] = f"bytes={first}-{last}"
                if url.startswith(HUB + "/"):
                    if not bearer:
                        bearer = token(repo)
                    headers["Authorization"] = "Bearer " + bearer
                    if kind == "manifests":
                        headers["Accept"] = ACCEPT
                with requests.get(url, headers=headers, stream=True, timeout=(15, 90),
                                  allow_redirects=False) as r:
                    if r.is_redirect:
                        url = urljoin(url, r.headers["Location"])
                        continue
                    if r.status_code == 401:
                        bearer = None
                    check(r.status_code == (206 if span else 200), f"HTTP {r.status_code}")
                    if span is not None:
                        expected = f"bytes {first}-{last}/{size}"
                        check(r.headers.get("Content-Range") == expected, "Unexpected partial content")
                    if "Docker-Content-Digest" in r.headers:
                        check(r.headers["Docker-Content-Digest"] == digest, "Registry digest mismatch")
                    h = hashlib.sha256()
                    count = 0
                    with temp.open("wb") as dst:
                        for buffer in r.raw.stream(262144, decode_content=False):
                            count += len(buffer)
                            check(count <= (length or 4194304), "Unexpected object size")
                            h.update(buffer)
                            dst.write(buffer)
                    check(length is None or length == count, "Incomplete blob")
                    if span is not None:
                        return temp
                    check("sha256:" + h.hexdigest() == digest, "SHA-256 mismatch")
                    temp.replace(dest)
                    print(f"{repo}: {digest[7:19]} verified {count:,}", flush=True)
                    return dest
            raise ValueError("Too many redirects")
        except (requests.RequestException, TransferError, ValueError, OSError) as exc:
            temp.unlink(missing_ok=True)
            # Do not log signed redirect URLs or bearer tokens.
            detail = str(exc) if type(exc) == ValueError else type(exc).__name__
            print(f"{repo}: {digest[7:19]} retry {n+1}, {detail}", flush=True)
            if n < 5:
                time.sleep(min(2 ** n, 16))
    raise RuntimeError(f"Could not verify {repo} {digest}")


def fetch_resumable(repo, desc, auth, parts):
    digest, size = desc["digest"], desc["size"]
    target = cache_file(digest)
    partial = target.with_suffix(".part")
    chunk = 16 * 1024 * 1024
    if target.is_file() or (not partial.exists() and size < chunk * 2):
        return fetch(repo, desc, auth)
    pos = partial.stat().st_size if partial.exists() else 0
    if pos > size:
        partial.unlink()
        pos = 0
    jobs = [parts.submit(fetch, repo, desc, auth, span=(start, min(start + chunk, size) - 1))
            for start in range(pos, size, chunk)]
    try:
        with partial.open("ab") as dst:
            for task in jobs:
                piece = task.result()
                with piece.open("rb") as src:
                    while buf := src.read(262144):
                        dst.write(buf)
                piece.unlink()
        with partial.open("rb") as src:
            check(partial.stat().st_size == size and sha(src) == digest, "Resumed SHA-256 mismatch")
        partial.replace(target)
        print(f"{repo}: {digest[7:19]} resumed and verified {size:,}", flush=True)
        return target
    except (ValueError, RuntimeError):
        # A mirror might ignore Range or a previous partial might be corrupt.
        return fetch(repo, desc, auth)
    finally:
        for task in jobs:
            if not task.cancel() and task.exception() is None:
                task.result().unlink(missing_ok=True)


def resolve(pin):
    repo, tag, index_sha = pin
    index = json.loads(fetch(repo, {"digest": "sha256:" + index_sha}, None, "manifests").read_bytes())
    choices = [entry for entry in index["manifests"]
               if entry.get("platform", {}).get("os") == "linux"
               and entry["platform"].get("architecture") == "arm64"
               and entry["platform"].get("variant", "v8") == "v8"]
    check(len(choices) == 1, f"{repo} needs exactly one aarch64 variant")
    desc = choices[0]
    manifest = json.loads(fetch(repo, desc, None, "manifests").read_bytes())
    check(manifest["schemaVersion"] == 2, "Expected schema 2")
    return repo, tag, desc, manifest


def download():
    CACHE.mkdir(parents=True, exist_ok=True)
    with ThreadPoolExecutor(8) as pool, ThreadPoolExecutor(12) as parts:
        records = list(pool.map(resolve, PINS))
        objects = {}
        for repo, _, _, m in records:
            items = [m["config"], *m["layers"]]
            auth = None
            if any(not cache_file(obj["digest"]).exists() for obj in items):
                auth = token(repo)
            for desc in items:
                objects.setdefault(desc["digest"], (repo, desc, auth))
        pending = [pool.submit(fetch_resumable, *args, parts) for args in objects.values()]
        for job in as_completed(pending):
            job.result()
    return records


def add(archive, name, src, length):
    info = tarfile.TarInfo(name)
    info.size = length
    info.mode = 0o644
    info.mtime = 0
    archive.addfile(info, src)


def put_json(archive, name, obj):
    payload = json.dumps(obj, separators=(",", ":"), sort_keys=True).encode()
    add(archive, name, io.BytesIO(payload), len(payload))


def tag_names(repo, tag):
    return repo.removeprefix("library/") + ":" + tag, "docker.io/" + repo + ":" + tag


def build(records):
    """Hybrid archive. Both readers use the same, unmodified registry blobs."""
    manifests, legacy, payload = [], [], {}
    for repo, tag, desc, manifest in records:
        short, name = tag_names(repo, tag)
        manifests.append({
            **desc,
            "annotations": {"io.containerd.image.name": name,
                            "org.opencontainers.image.ref.name": short},
        })
        legacy.append({
            "Config": blob(manifest["config"]["digest"]),
            "RepoTags": [short],
            "Layers": [blob(layer["digest"]) for layer in manifest["layers"]],
        })
        for item in [desc, manifest["config"], *manifest["layers"]]:
            payload[item["digest"]] = item["size"]
    ARCHIVE.parent.mkdir(parents=True, exist_ok=True)
    temp = ARCHIVE.with_suffix(".tar.partial")
    with tarfile.open(temp, "w", format=tarfile.USTAR_FORMAT) as archive:
        put_json(archive, "oci-layout", {"imageLayoutVersion": "1.0.0"})
        put_json(archive, "index.json", {
            "schemaVersion": 2,
            "mediaType": "application/vnd.oci.image.index.v1+json",
            "manifests": manifests,
        })
        put_json(archive, "manifest.json", legacy)
        for digest, size in payload.items():
            with cache_file(digest).open("rb") as src:
                add(archive, blob(digest), src, size)
    verify(temp, records)
    temp.replace(ARCHIVE)
    with ARCHIVE.open("rb") as src:
        print(f"READY {ARCHIVE.name} {ARCHIVE.stat().st_size} bytes {sha(src)}", flush=True)


def verify(path, records):
    """Read back archive metadata, digests, target OS and layer diff_ids."""
    with tarfile.open(path, "r:") as archive:
        def read(name):
            return json.load(archive.extractfile(name))

        check(len(archive.getnames()) == len(set(archive.getnames())), "Duplicate archive name")
        check(all(f.isfile() for f in archive), "Non-file member")
        check(read("oci-layout") == {"imageLayoutVersion": "1.0.0"}, "OCI layout invalid")
        legacy, manifests = read("manifest.json"), read("index.json")["manifests"]
        check(len(legacy) == len(manifests) == len(PINS), "Image count mismatch")
        checked = set()
        for i, (repo, tag, desc, m) in enumerate(records):
            short, name = tag_names(repo, tag)
            check(manifests[i]["annotations"]["io.containerd.image.name"] == name, "Tag mismatch")
            check(manifests[i]["digest"] == desc["digest"], "Descriptor mismatch")
            check(legacy[i]["RepoTags"] == [short], "Incorrect Docker repository tag")
            check(legacy[i]["Config"] == blob(m["config"]["digest"]), "Incorrect config")
            check(read(blob(desc["digest"])) == m, "Manifest mismatch")
            for obj in [desc, m["config"], *m["layers"]]:
                d = obj["digest"]
                member = archive.getmember(blob(d))
                check(member.size == obj["size"], "Size mismatch")
                with archive.extractfile(member) as fp:
                    check(sha(fp) == d, f"Blob verification failed {d}")
            cfg = read(legacy[i]["Config"])
            check((cfg["os"], cfg["architecture"]) == ("linux", "arm64"), "Incompatible config")
            check(cfg["rootfs"]["type"] == "layers", "Unknown image format")
            uncompressed = 0
            for layer, diff, filename in zip(m["layers"], cfg["rootfs"]["diff_ids"],
                                             legacy[i]["Layers"], strict=True):
                check(filename == blob(layer["digest"]), "Layer order mismatch")
                check(layer["mediaType"].endswith("gzip"), "Expected gzipped layer")
                if (filename, diff) not in checked:
                    with archive.extractfile(filename) as fp, gzip.GzipFile(fileobj=fp) as gz:
                        check(sha(gz) == diff, f"{short} layer diff_id mismatch")
                        uncompressed += gz.tell()
                    checked.add((filename, diff))
            print(f"{short}: linux/arm64 verified, {len(m['layers'])} layers, "
                  f"{uncompressed:,} new expanded bytes", flush=True)


if __name__ == "__main__":
    build(download())
