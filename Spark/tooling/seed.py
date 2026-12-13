from pathlib import Path
import hashlib,requests,io,pycdlib
base=Path(__file__).resolve().parents[1]
assets=base/'app/src/main/assets'
assets.mkdir(exist_ok=True,parents=True)
boot=base.parent/'work/dokploy.sh'
boot.parent.mkdir(exist_ok=True,parents=True)
if not boot.exists():
 response=requests.get('https://dokploy.com/install.sh',timeout=45)
 response.raise_for_status()
 boot.write_bytes(response.content)
if hashlib.sha256(boot.read_bytes()).hexdigest()!='9793e1c3b1d7586064e4e513a092f7c4a6362cf16a6e00503286704fd5672bf1':
 raise ValueError('Dokploy installer changed. Review before updating the pinned hash.')
swap=r"""#!/bin/bash
set -euo pipefail
exec >/dev/console 2>&1
trap 'echo SPARK_SWAP_FAILED' ERR
export PATH=/usr/sbin:/usr/bin:/sbin:/bin LC_ALL=C
disk=
for candidate in /sys/block/vd*; do
  [[ -r "$candidate/serial" ]] || continue
  serial=$(cat "$candidate/serial")
  case "$serial" in
    SPARK-SWAP-V1-2G) gib=2 ;;
    SPARK-SWAP-V1-4G) gib=4 ;;
    SPARK-SWAP-V1-8G) gib=8 ;;
    SPARK-SWAP-*) false ;;
    *) continue ;;
  esac
  [[ -z "$disk" ]]
  disk=$candidate
done
if [[ -z "$disk" ]]; then
  echo SPARK_SWAP_OFF
  exit 0
fi

# Only a whole, writable, unmounted VirtIO disk with our exact identity.
name=${disk##*/}
dev=/dev/$name
[[ $name =~ ^vd[a-z]+$ && -b "$dev" && ! -L "$dev" ]]
[[ $(readlink -f "$disk/device/driver") == /sys/bus/virtio/drivers/virtio_blk ]]
[[ $(cat "$disk/serial") == "SPARK-SWAP-V1-${gib}G" ]]
[[ $(cat "$disk/ro") == 0 && $(cat "$disk/size") == $((gib * 2097152)) ]]
[[ $(blockdev --getsize64 "$dev") == $((gib * 1073741824)) ]]
[[ ! -e "$disk/partition" ]]
shopt -s nullglob
in_use=("$disk"/holders/* "$disk"/"$name"*/partition)
[[ ${#in_use[@]} == 0 ]]
IFS=: read -r major minor < "$disk/dev"
[[ $(stat -c '%t:%T' "$dev") == "$(printf '%x:%x' "$major" "$minor")" ]]
awk -v id="$major:$minor" '$3 == id {exit 1}' /proc/self/mountinfo
active=$(awk -v dev="$dev" '$1 == dev {print $1}' /proc/swaps)
if [[ -z "$active" ]]; then
  signatures=$(wipefs --no-act --noheadings --output TYPE "$dev")
  case "${signatures//[[:space:]]/}" in
    '') # Only the fresh, exclusively created sparse file can reach this branch.
        cmp -n 1048576 "$dev" /dev/zero
        mkswap -L SPARK-SWAP "$dev" ;;
    swap) ;; # An in-guest reboot can retain the previous swap header.
    *) false ;;
  esac
  swapon "$dev"
fi
awk -v dev="$dev" '$1 == dev {found=1} END {exit !found}' /proc/swaps
echo "SPARK_SWAP_OK $gib"
"""
for level in range(1,4):
 iso=pycdlib.PyCdlib()
 iso.new(vol_ident='CIDATA',interchange_level=3,rock_ridge='1.09',joliet=3)
 def put(name,s):
  b=s.encode()
  iso.add_fp(io.BytesIO(b),len(b),iso_path='/'+name.replace('-','_').upper()+'.;1',rr_name=name,joliet_path='/'+name)
 # Refresh the stored full-stack setup script for existing guests. Other
 # profiles still use exactly the same data format and instance identity.
 revision='setup5' if level==3 else 'setup2'
 put('meta-data',f'instance-id: spark-local-{level}-{revision}\nlocal-hostname: spark\n')
 put('network-config','version: 2\nethernets:\n  spark:\n    match:\n      macaddress: "52:54:00:12:34:56"\n    dhcp4: true\n    dhcp6: false\n')
 steps=r"""#!/bin/bash
set -euo pipefail
exec >/dev/console 2>&1
trap 'printf "\nSPARK_STAGE_FAILED\n"' ERR
printf '\nSPARK_UBUNTU_OK\n'
export DEBIAN_FRONTEND=noninteractive
export PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
exec 9>/run/spark-setup.lock
flock -n 9 || exit 0
install -d -m 0700 /var/lib/spark
"""
 if level>=2:
  steps+=r"""
retry() {
  local attempt
  for attempt in 1 2 3; do
    if "$@"; then return 0; fi
    if (( attempt < 3 )); then
      echo "SPARK_RETRY $attempt"
      sleep $((attempt * 10))
    fi
  done
  return 1
}
fail_stage() {
  echo "$1"
  echo SPARK_STAGE_FAILED
  exit 1
}
resolve() {
  # Use only the system resolver configured by the VM's DHCP lease.
  timeout 20 getent ahostsv4 "$1" >/dev/null
}
bundle=/mnt/sparkdata
offline=0
data_dev=$(blkid -L SPARKDATA 2>/dev/null || true)
if [[ -n "$data_dev" ]]; then
  echo SPARK_OFFLINE
  offline=1
  [[ -b "$data_dev" && $(blockdev --getro "$data_dev") == 1 ]] || fail_stage SPARK_DATA_FAILED
  install -d -m 0755 "$bundle"
  mount -t iso9660 -o ro,nodev,nosuid,noexec "$data_dev" "$bundle" || fail_stage SPARK_DATA_FAILED
  trap 'umount "$bundle" || true' EXIT
else
  # Missing or unreadable media must never turn an offline job into a download.
  for serial in /sys/block/vd*/serial; do
    if [[ -r "$serial" && $(cat "$serial") == SPARKDATA ]]; then
      fail_stage SPARK_DATA_FAILED
    fi
  done
fi
export DOCKER_CONFIG=/run/spark-docker
install -d -m 0700 "$DOCKER_CONFIG"
echo SPARK_DOCKER_INSTALL
if ! test -e /var/lib/spark/packages || ! command -v docker >/dev/null; then
  apt_opts=(-o Dir::Etc::sourceparts=- -o DPkg::Lock::Timeout=180)
  if (( offline )); then
    echo SPARK_VERIFY_DEBS
    [[ -s "$bundle/debs/SHA256SUMS" ]] || fail_stage SPARK_DATA_FAILED
    packages=("$bundle"/debs/*.deb)
    # Verify every file, and reject unlisted .deb files as well.
    (cd "$bundle/debs" &&
      sha256sum --quiet --strict -c SHA256SUMS &&
      diff -q <(printf '%s\n' *.deb | LC_ALL=C sort) \
        <(awk '{print substr($0,67)}' SHA256SUMS | LC_ALL=C sort)) || fail_stage SPARK_DATA_FAILED
  else
    echo SPARK_NETWORK
    retry resolve ports.ubuntu.com || fail_stage SPARK_DNS_FAILED
    # Only the signed ARM64 indexes required for provisioning. Leave the
    # system's normal repositories and verification settings intact.
    apt_opts+=(-o Dir::Etc::sourcelist=/etc/apt/spark.sources
      -o APT::Get::List-Cleanup=false -o APT::Update::Error-Mode=any
      -o Acquire::ForceIPv4=true -o Acquire::Retries=1 -o Acquire::https::Timeout=30
      -o Acquire::Languages=none -o Acquire::IndexTargets::deb::DEP-11::DefaultEnabled=false
      -o Acquire::IndexTargets::deb::CNF::DefaultEnabled=false)
    retry apt-get "${apt_opts[@]}" update -q || fail_stage SPARK_APT_FAILED
    packages=(docker.io ca-certificates curl openssl iproute2 iptables)
  fi
  # Recover an interrupted dpkg transaction on this dedicated guest only.
  if (( offline )); then
    # APT --no-download on Noble loses the absolute path to local archives.
    # dpkg accepts the already verified set directly and orders configuration.
    echo SPARK_DOCKER_INSTALL
    dpkg --install "${packages[@]}" || {
      echo SPARK_REPAIR_PACKAGES
      dpkg --configure --pending || fail_stage SPARK_APT_FAILED
    }
    for archive in "${packages[@]}"; do
      pkg=$(dpkg-deb -f "$archive" Package)
      [[ $(dpkg-query -W -f='${Status}' "$pkg") == 'install ok installed' ]] || fail_stage SPARK_APT_FAILED
    done
  else
    if compgen -G '/var/lib/dpkg/updates/[0-9]*' >/dev/null; then
      retry dpkg --configure -a || fail_stage SPARK_APT_FAILED
    fi
    echo SPARK_DOCKER_INSTALL
    retry apt-get "${apt_opts[@]}" install -y --no-install-recommends "${packages[@]}" || fail_stage SPARK_APT_FAILED
  fi
  if ! command -v docker >/dev/null; then
    (( ! offline )) || fail_stage SPARK_DATA_FAILED
    retry apt-get "${apt_opts[@]}" install -y --no-install-recommends docker-cli || fail_stage SPARK_APT_FAILED
  fi
  touch /var/lib/spark/packages
fi
systemctl enable --now docker || fail_stage SPARK_DOCKER_FAILED
retry docker info >/dev/null || fail_stage SPARK_DOCKER_FAILED
echo SPARK_DOCKER_OK
"""
 if level==3:
  steps+=r"""
echo SPARK_PANEL_INSTALL
addr=$(ip -4 -o route get 10.0.2.2 | awk '{for(i=1;i<NF;i++) if ($i=="src") print $(i+1)}')
test -n "$addr"
echo "SPARK_ADDRESS $addr"
has_image() {
  [[ $(docker image inspect --format '{{.Os}}/{{.Architecture}}' "$1" 2>/dev/null) == linux/arm64 ]]
}
resume_stack=1
if ! docker service inspect dokploy >/dev/null 2>&1; then
  resume_stack=0
  fresh_cluster() {
    [ "$(docker info --format '{{.Swarm.LocalNodeState}}')" = inactive ] &&
      ! docker volume inspect dokploy-postgres >/dev/null 2>&1 &&
      ! docker network inspect dokploy-network >/dev/null 2>&1
  }
  if ! fresh_cluster; then
    echo SPARK_SWARM_REVIEW
    exit 1
  fi
  # Stage every required image before creating a cluster. Offline media
  # never falls back to the registry, including on partial downloads.
  legacy_loaded=0
  split_media=0
  if (( offline )) && [[ -e "$bundle/postgres.tar" || -e "$bundle/dokploy.tar" || -e "$bundle/traefik.tar" ]]; then
    split_media=1
  fi
  for image in postgres:16 dokploy/dokploy:v0.31.12 traefik:v3.8.0; do
    if has_image "$image"; then continue; fi
    if (( offline )); then
      if (( split_media )); then
        case "$image" in
          postgres:16) archive=postgres.tar ;;
          dokploy/dokploy:v0.31.12) archive=dokploy.tar ;;
          traefik:v3.8.0) archive=traefik.tar ;;
          *) fail_stage SPARK_DATA_FAILED ;;
        esac
        [[ -s "$bundle/$archive" ]] || fail_stage SPARK_DATA_FAILED
        # Do not replace a pre-existing tag with an incompatible architecture.
        if docker image inspect "$image" >/dev/null 2>&1; then fail_stage SPARK_IMAGE_FAILED; fi
      elif (( ! legacy_loaded )); then
        # Older APKs have a single archive containing all three images.
        archive=images.tar
        [[ -s "$bundle/$archive" ]] || archive=images.tar.gz
        [[ -s "$bundle/$archive" ]] || fail_stage SPARK_DATA_FAILED
        legacy_loaded=1
      else
        fail_stage SPARK_IMAGE_FAILED
      fi
      echo SPARK_LOAD_IMAGES
      docker load -i "$bundle/$archive" || fail_stage SPARK_IMAGE_FAILED
    else
      echo "SPARK_IMAGE $image"
      retry resolve registry-1.docker.io || fail_stage SPARK_DNS_FAILED
      retry docker pull "$image" >/dev/null || fail_stage SPARK_IMAGE_FAILED
    fi
    has_image "$image" || fail_stage SPARK_IMAGE_FAILED
  done
  fresh_cluster || fail_stage SPARK_SWARM_REVIEW
  echo '9793e1c3b1d7586064e4e513a092f7c4a6362cf16a6e00503286704fd5672bf1  /opt/spark/install.sh' | sha256sum -c --quiet - || fail_stage SPARK_PANEL_FAILED
  echo SPARK_START_PANEL
  # Keep the verified installer unchanged. Block its reset commands, even
  # if another process changed Swarm state after the preflight above.
  # Suppress raw installer output (Swarm join tokens can appear on stdout).
  ADVERTISE_ADDR="$addr" DOKPLOY_VERSION=v0.31.12 sh -c '
    curl() { return 1; }
    docker() {
      case "$1:$2" in
        swarm:leave|network:rm) return 0 ;;
        service:create)
          # The pinned script always passes IMAGE last. Swarm workers may
          # still attempt to pull a tag even with manager resolution off.
          shift 2
          local remaining="$#" argument tag iid
          while [ "$remaining" -gt 1 ]; do
            argument="$1"; shift; set -- "$@" "$argument"
            remaining=$((remaining-1))
          done
          tag="$1"; shift
          case "$tag" in postgres:16|dokploy/dokploy:v0.31.12) ;; *) return 1 ;; esac
          iid=$(command docker image inspect --format "{{.Id}}" "$tag") || return 1
          printf "%s\n" "$iid" | grep -Eq "^sha256:[a-f0-9]{64}$" || return 1
          # A first boot under software emulation can exceed the default
          # grace period. A successful real probe still ends it immediately.
          if [ "$tag" = dokploy/dokploy:v0.31.12 ]; then
            echo SPARK_PANEL_WARMUP >/dev/console
            set -- --health-start-period 20m --health-timeout 45s --health-start-interval 45s "$@"
          fi
          command docker service create --no-resolve-image "$@" "$iid" ;;
        run:*)
          # Do not let -v create a directory in place of a missing config file.
          local yml=/etc/dokploy/traefik/traefik.yml n=0
          echo SPARK_PROXY_WAIT >/dev/console
          until [ ! -L "$yml" ] && [ -f "$yml" ] && [ -s "$yml" ]; do
            n=$((n+1)); [ "$n" -lt 120 ] || return 1
            sleep 5
          done
          shift; command docker run --pull=never "$@" ;;
        pull:*) return 1 ;;
        *) command docker "$@" ;;
      esac
    }
    . /opt/spark/install.sh
  ' >/dev/null 2>&1 || fail_stage SPARK_PANEL_FAILED
fi
docker service inspect dokploy-postgres dokploy >/dev/null 2>&1 || fail_stage SPARK_PANEL_FAILED
# An old bind mount could create an empty directory where a file was
# expected. Keep that directory and the exited proxy. Never touch an
# unrelated container, a running proxy, a link or nonempty configuration.
recover_proxy_path() {
  local yml=$1 proxy=dokploy-traefik old=dokploy-traefik-spark-previous meta waited
  [[ ! -L "$yml" ]] || return 1
  [[ -d "$yml" ]] || return 0
  [[ ! -L "$yml.spark-empty" && ! -e "$yml.spark-empty" ]] || return 1
  [[ $(find "$yml" -maxdepth 0 -type d -empty -print) == "$yml" ]] || return 1
  if grep -Fxq "$proxy" <<<"$known"; then
    if grep -Fxq "$old" <<<"$known"; then return 1; fi
    meta=$(docker inspect -f '{{.Config.Image}} {{.State.Status}} {{.State.ExitCode}}' "$proxy") || return 1
    [[ "$meta" == "traefik:v3.8.0 restarting 1" || "$meta" == "traefik:v3.8.0 exited 1" ]] || return 1
    docker inspect -f '{{range .Mounts}}{{println .Source .Destination}}{{end}}' "$proxy" |
      grep -Fxq "$yml /etc/traefik/traefik.yml" || return 1
    echo SPARK_PROXY_REPAIR
    docker update --restart=no "$proxy" >/dev/null || return 1
    for ((waited=0; waited<60; waited++)); do
      [[ $(docker inspect -f '{{.State.Status}}' "$proxy") == exited ]] && break
      sleep 3
    done
    [[ $(docker inspect -f '{{.State.Status}}' "$proxy") == exited ]] || return 1
    docker rename "$proxy" "$old" || return 1
  fi
  [[ $(find "$yml" -maxdepth 0 -type d -empty -print) == "$yml" ]] || return 1
  mv -nT "$yml" "$yml.spark-empty" && [[ ! -e "$yml" ]]
}
if (( resume_stack )); then
  # An interruption can leave both services running before the installer
  # creates its standalone proxy. Preserve stopped containers during repair.
  known=$(docker ps -a --format '{{.Names}}') || fail_stage SPARK_PANEL_FAILED
  yml=/etc/dokploy/traefik/traefik.yml
  if [[ -d "$yml" || -L "$yml" ]]; then
    recover_proxy_path "$yml" || fail_stage SPARK_PROXY_BLOCKED
    known=$(docker ps -a --format '{{.Names}}') || fail_stage SPARK_PANEL_FAILED
  fi
  if ! grep -Fxq dokploy-traefik <<<"$known"; then
    docker network inspect dokploy-network >/dev/null 2>&1 || fail_stage SPARK_PANEL_FAILED
    has_image traefik:v3.8.0 || fail_stage SPARK_IMAGE_FAILED
    echo SPARK_PROXY_WAIT
    yml=/etc/dokploy/traefik/traefik.yml
    for ((n=0; n<120; n++)); do
      [[ ! -L "$yml" && -f "$yml" && -s "$yml" ]] && break
      sleep 5
    done
    [[ ! -L "$yml" && -f "$yml" && -s "$yml" ]] || fail_stage SPARK_PANEL_FAILED
    # Same bindings as the pinned installer. --mount fails safely if the
    # config disappears between the readiness check and the Docker call.
    docker run --pull=never -d --name dokploy-traefik --restart always \
      --network dokploy-network \
      --mount "type=bind,source=$yml,target=/etc/traefik/traefik.yml" \
      -v /etc/dokploy/traefik/dynamic:/etc/dokploy/traefik/dynamic \
      -v /var/run/docker.sock:/var/run/docker.sock:ro \
      -p 80:80/tcp -p 443:443/tcp -p 443:443/udp traefik:v3.8.0 \
      >/dev/null 2>&1 || fail_stage SPARK_PANEL_FAILED
  fi
fi
echo SPARK_CHECK_SERVICES
check_stack() {
  local running
  running=$(docker ps --format '{{.Names}}') || return 1
  grep -Eq '^dokploy-postgres\.' <<<"$running" &&
    grep -Eq '^dokploy\.' <<<"$running" &&
    grep -qx 'dokploy-traefik' <<<"$running"
}
retry check_stack || fail_stage SPARK_PANEL_FAILED
echo SPARK_PANEL_SCRIPT_DONE
"""
 steps+="""
echo SPARK_FINISHED
"""
 def indent(s):return '\n'.join('      '+line for line in s.splitlines())
 cfg="""#cloud-config
disable_root: true
ssh_pwauth: false
ssh_deletekeys: false
ssh_genkeytypes: [ed25519]
ssh:
  emit_keys_to_console: false
no_ssh_fingerprints: true
growpart:
  mode: auto
  devices: ['/']
resize_rootfs: true
write_files:
  - path: /etc/systemd/system/spark-control.service
    content: |
      [Unit]
      Description=Spark private guest controls
      After=local-fs.target
      [Service]
      Type=simple
      ExecStart=/bin/bash /opt/spark/control
      Restart=on-failure
      RestartSec=3
      [Install]
      WantedBy=multi-user.target
  - path: /opt/spark/control
    permissions: '0700'
    content: |
      #!/bin/bash
      # Private VirtIO channel. Only two fixed operations. Never run input as code.
      set -eu
      for attempt in {1..60}; do
        for f in /sys/class/virtio-ports/*/name; do
          [[ -f "$f" && $(cat "$f") == spark.control ]] || continue
          path=${f%/name}
          dev=/dev/${path##*/}
          [[ -c "$dev" ]] || continue
          echo SPARK_CONTROL_READY >/dev/console
          while true; do
            exec 7<>"$dev"
            if IFS= read -r -t 30 -n 32 request <&7; then
              case "$request" in
                shutdown)
                  if systemctl --no-block poweroff; then
                    echo accepted >&7 || true
                    exit 0
                  fi ;;
                repair)
                  if systemctl --no-block restart spark-setup.service; then
                    echo accepted >&7 || true
                  fi ;;
              esac
            fi
            exec 7>&-
            sleep 1
          done
        done
        sleep 1
      done
      exit 0
  - path: /etc/profile.d/spark-terminal.sh
    content: |
      if [ "$(tty 2>/dev/null)" = /dev/ttyAMA0 ]; then
        echo SPARK_TERMINAL_READY
      fi
  - path: /etc/systemd/system/spark-swap.service
    content: |
      [Unit]
      Description=Activate the dedicated Spark guest swap disk
      After=local-fs.target
      [Service]
      Type=oneshot
      ExecStart=/bin/bash /opt/spark/swap
      RemainAfterExit=yes
      TimeoutStartSec=90
      [Install]
      WantedBy=multi-user.target
  - path: /opt/spark/swap
    permissions: '0700'
    content: |
"""+indent(swap)+"""
  - path: /etc/systemd/system/spark-setup.service
    content: |
      [Unit]
      Description=Spark local server setup
      After=network-online.target
      Wants=network-online.target
      StartLimitIntervalSec=0
      [Service]
      Type=oneshot
      ExecStart=/bin/bash /opt/spark/setup
      RemainAfterExit=yes
      TimeoutStartSec=infinity
      [Install]
      WantedBy=multi-user.target
  - path: /etc/systemd/system/serial-getty@ttyAMA0.service.d/override.conf
    content: |
      [Service]
      ExecStart=
      ExecStart=-/sbin/agetty --autologin ubuntu --noclear %I 115200 vt100
  - path: /opt/spark/setup
    permissions: '0700'
    content: |
"""+indent(steps)+'\n'
 if level>=2:cfg+="""  - path: /etc/apt/spark.sources
    permissions: '0644'
    content: |
      Types: deb
      URIs: https://ports.ubuntu.com/ubuntu-ports
      Suites: noble noble-updates noble-security
      Components: main universe
      Architectures: arm64
      Signed-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg
"""
 if level==3:cfg+="""  - path: /opt/spark/install.sh
    permissions: '0700'
    content: |
"""+indent(boot.read_text(encoding='utf-8'))+'\n'
 cfg+="""runcmd:
  - [ systemctl, daemon-reload ]
  - [ systemctl, enable, --now, spark-control.service ]
  - [ systemctl, restart, serial-getty@ttyAMA0.service ]
  - [ systemctl, enable, spark-swap.service ]
  - [ systemctl, --no-block, start, spark-swap.service ]
  - [ systemctl, enable, spark-setup.service ]
  - [ systemctl, --no-block, start, spark-setup.service ]
"""
 put('user-data',cfg)
 iso.write(str(assets/f'seed{level}.iso'))
 iso.close()
