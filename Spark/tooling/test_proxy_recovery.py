"""Exercise the proxy recovery code in the bundled guest without a live Docker daemon."""
import io
from pathlib import Path
import subprocess
import tempfile
import zipfile
import sys
import yaml
import pycdlib

root = Path(__file__).resolve().parents[2]
with zipfile.ZipFile(root / "outputs/Spark-Offline.apk") as apk:
    iso = pycdlib.PyCdlib()
    iso.open_fp(io.BytesIO(apk.read("assets/seed3.iso")))
    data = io.BytesIO()
    iso.get_file_from_iso_fp(data, rr_path="/user-data")
    iso.close()
setup = next(f["content"] for f in yaml.safe_load(data.getvalue())["write_files"]
             if f["path"] == "/opt/spark/setup")
start = setup.index("recover_proxy_path() {")
code = setup[start:setup.index("\nif (( resume_stack ));", start)]
tests = r"""
known=
mkdir empty
recover_proxy_path empty
[[ -d empty.spark-empty && ! -e empty ]]
mkdir nonempty
echo protected > nonempty/config
if recover_proxy_path nonempty; then exit 11; fi
[[ $(cat nonempty/config) == protected ]]
mkdir duplicate duplicate.spark-empty
if recover_proxy_path duplicate; then exit 12; fi
[[ -d duplicate && -d duplicate.spark-empty ]]
echo settings > valid
recover_proxy_path valid
[[ $(cat valid) == settings ]]
known=dokploy-traefik
docker() {
  case "$1" in
    inspect)
      case "$3" in
        *Mounts*) echo "$mount /etc/traefik/traefik.yml" ;;
        *Image*) echo "$state" ;;
        *) echo exited ;;
      esac ;;
    update) echo "$*" >>calls ;;
    rename) echo "$*" >>calls ;;
    *) return 1 ;;
  esac
}
mkdir bad
state="traefik:v3.8.0 running 0"
if recover_proxy_path bad; then exit 13; fi
[[ ! -e calls && -d bad ]]
state="traefik:v3.8.0 restarting 1"
mount=another
if recover_proxy_path bad; then exit 14; fi
[[ ! -e calls && -d bad ]]
mount=bad
recover_proxy_path bad
[[ -d bad.spark-empty && ! -e bad ]]
grep -qx 'update --restart=no dokploy-traefik' calls
grep -qx 'rename dokploy-traefik dokploy-traefik-spark-previous' calls
echo 'Seven recovery scenarios passed on the bundled script with simulated Docker.'
"""
shell = Path("C:/Program Files/Git/bin/bash.exe")
command = ["wsl.exe", "-d", "Ubuntu", "--exec", "bash"] if "--wsl" in sys.argv else [str(shell) if shell.exists() else "bash"]
with tempfile.TemporaryDirectory() as temp:
    subprocess.run(command + ["--noprofile", "--norc"],
                   input=("set -euo pipefail\ndocker() { return 1; }\n" + code + tests).encode(),
                   cwd=temp, check=True)
