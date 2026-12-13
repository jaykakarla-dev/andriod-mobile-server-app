![Spark for Android by Jay Kakarla at Falconova](docs/images/spark.svg)

# Spark · Android mobile server

Run an Ubuntu virtual machine inside an Android app. Choose a Linux console, add Docker, or try the full stack with Dokploy. The offline APK carries its own installation media. Android stays installed and the virtual disk stays in Spark’s private storage.

**[Download test APK · 907 MB](https://github.com/jaykakarla-dev/andriod-mobile-server-app/releases/download/v0.3.2-test.1/Spark-Offline.apk)** · [Release notes](https://github.com/jaykakarla-dev/andriod-mobile-server-app/releases/tag/v0.3.2-test.1) · [Test results](docs/TESTING.md) · [Build from source](docs/BUILD.md)

> [!WARNING]
> **0.3.2 is a test pre-release.** The Android app installs and opens. An earlier offline run reached Ubuntu and Docker after a manual installer correction. After additional manual recovery the Dokploy health and dashboard endpoints responded and the root redirected to first-time registration. The panel was intermittently unavailable. A clean, complete setup of the new build remains unverified. Use a spare device and keep independent copies of important files.

[Choose a profile](#choose-a-profile) · [Install](#install-and-start) · [Architecture](#how-spark-works) · [Troubleshooting](#when-a-step-stops) · [Recovery](#shutdown-and-recovery) · [Code map](#repository-map)

## Why we built Spark

The starting point was a laptop running an Ubuntu server with Docker and Dokploy. We wanted to give a spare Android phone the same basic role for local experiments, without replacing Android or keeping a second computer running. Spark brings the setup steps, resource checks, terminal and shutdown controls into one app.

**A practical example.** Imagine you want to test a small API away from your laptop. Choose Ubuntu + Docker, start the guest, open Terminal and check the container engine. You can run a test workload once its image and dependencies are available. The bundled archives cover Spark’s own stack. Your project images, source code and external services may still need a network connection.

| Your goal | Where to begin | What to expect |
|---|---|---|
| Learn Linux or try a shell script | Ubuntu | Work in a private Linux filesystem inside the app. |
| Test a local service or database | Ubuntu + Docker | Use the guest terminal to manage your own containers and volumes. |
| Explore deployment through a web UI | Full stack | Try the local Dokploy panel after its health check succeeds. This path is experimental. |
| Check an old phone before setting up a server | Engine check | Test the VM engine and inspect available RAM, storage and heat before committing space. |

Spark is designed for **local development, learning and disposable test projects**. A phone can throttle, suspend an app, run out of space or lose power. For customer workloads, validate availability, backups, recovery and network security independently.

[View the device check](docs/images/dashboard.png) · [See the session timeline](docs/images/timeline.png) · [See the running panel](docs/images/online.png) · [Open the architecture diagram](docs/images/architecture.svg)

## Choose a profile

| Profile | What it starts | Minimum guest RAM | Minimum new disk | Example free storage¹ |
|---|---|---:|---:|---:|
| Engine check | A temporary, paused VM for a quick engine check | 256 MiB | Temporary | 1 GiB |
| Ubuntu | ARM64 Ubuntu 24.04 and a local terminal | 512 MiB | 4 GiB | 5 GiB |
| Ubuntu + Docker | Ubuntu with a container engine | 1,536 MiB | 8 GiB | 10 GiB |
| Full stack | Docker, PostgreSQL, Dokploy and Traefik | 2,048 MiB | 16 GiB | 18 GiB |

¹ These are examples for a small device without swap. The dashboard adds a reserve for Android, considers total storage capacity and rechecks **free** resources before launch. An existing disk has different requirements. Space for the APK and installation is separate. A restore point can require another copy of the working disk.

- **Android 8.0 or newer** with a 64-bit ARM or x86 Android userspace. A 64-bit processor with a 32-bit OS cannot load these libraries.
- Spark offers **one to four virtual CPUs** and adjusts recommendations to the phone’s available resources. The selected CPU count applies at launch.
- Optional **2, 4 or 8 GiB swap** uses device storage inside Ubuntu. It is slower than RAM and does not add graphics memory.
- Verify the engine first. A successful engine check only confirms that Spark can start and control its VM process.

## Install and start

1. Download **Spark-Offline.apk** from the test release. Compare its SHA-256 with the [published checksum](docs/Spark-Offline.apk.sha256).
2. Install the APK on a compatible test device. For an update, wait for shutdown and any restore-point copy to finish. Keep the existing installation in place.
3. Open Spark. Enter a local email address and confirm a six-digit MPIN. No activation key is required. The email is not verified and cannot reset the MPIN.
4. Read the dashboard. A red compatibility message explains what the device lacks. **Preview server options** lets you inspect settings even if launch is blocked.
5. Choose **Set up a server**, a profile, RAM, CPU count and optional swap. Use **Next** to review the final checks. Enable notifications, then confirm **Review & start**.
6. Watch the session timeline or open **Terminal**. Setup runs inside Ubuntu. You do not need to type installation commands. An external Termux installation is optional.
7. In Full stack, wait for **Panel online** before opening Dokploy. The panel has its own administrator account. The Spark MPIN only unlocks the app interface.

| Local lock | Compatibility on the first screen | Launch review |
|:--:|:--:|:--:|
| ![Email and MPIN setup](docs/images/mpin.png) | ![Light dashboard showing resource requirements](docs/images/dashboard.png) | ![Dark review identifying storage, memory and heat limits](docs/images/review.png) |

The first screenshot is the signed build. The other two are development examples on a deliberately constrained emulator.

## How Spark works

![System structure from the Android UI to the guest, container services, browser and private storage](docs/images/architecture.svg)

### 1. Android decides whether to start

[Host](Spark/app/src/main/java/com/falconova/spark/Host.java) reads usable RAM, storage, CPU count and the system’s memory threshold. [ThermalGuard](Spark/app/src/main/java/com/falconova/spark/ThermalGuard.java) evaluates Android’s thermal signal and battery readings. The user confirms a start only after the checks pass. Ordinary navigation and resource edits do not require a separate confirmation.

### 2. Spark prepares a private Linux machine

[Engine](Spark/app/src/main/java/com/falconova/spark/Engine.java) owns the foreground service and starts QEMU using software emulation. It prepares an ARM64 guest with UEFI firmware, a writable QCOW2 disk, read-only setup media and an optional swap disk. The databases, container volumes and other files a user creates inside the guest consume real phone storage as the disk grows.

The guest has its own Linux kernel. Docker runs inside that guest. Spark does not require flashing Android, unlocking the bootloader or rooting the phone. Performance depends heavily on the device and the workload.

### 3. Ubuntu provisions the selected services

[The seed generator](Spark/tooling/seed.py) builds a different cloud-init configuration for each profile. Ubuntu starts systemd services for the private control channel, swap and setup. For an offline Docker installation, the guest verifies the local package list and checksums, installs the packages by full path and verifies that the Docker daemon responds.

Full stack checks each required image before loading it. Already imported compatible images can be reused. PostgreSQL stores Dokploy data. Dokploy manages applications. Traefik handles routing once a valid configuration file exists. The installer avoids resetting an existing Docker cluster.

### 4. The app verifies the panel

Spark forwards a device-local port to port 3000 in Ubuntu. The app checks the local HTTP endpoint after guest setup reports completion. A successful response or a supported redirect enables **Open Dokploy**. This check is distinct from signing in and completing a deployment. The default route is local to the phone. Public remote access is outside this pilot.

```mermaid
sequenceDiagram
    actor User
    participant Spark as Android app
    participant VM as Ubuntu guest
    participant Docker
    participant Panel as Dokploy
    User->>Spark: Confirm the reviewed profile
    Spark->>Spark: Check resources, heat and notifications
    Spark->>VM: Boot with private disk and setup media
    VM-->>Spark: Console ready
    opt Docker or Full stack
        VM->>Docker: Verify packages and start engine
        Docker-->>VM: Engine responds
        VM-->>Spark: Docker verified
    end
    opt Full stack
        VM->>Docker: Load missing images and start services
        Docker->>Panel: Start with PostgreSQL
        loop While the server is active
            Spark->>Panel: Check the local HTTP endpoint
            alt Responds
                Panel-->>Spark: HTTP success or redirect
                Spark-->>User: Open Dokploy
            else Still unavailable
                Spark-->>User: Show waiting state and alert on delay
            end
        end
    end
```

### What the status indicators mean

| Indicator | Evidence Spark uses | What still needs checking |
|---|---|---|
| Ubuntu ✓ | Ubuntu startup marker or an available guest shell | The selected container services may still be installing. |
| Docker ✓ | The guest confirms that the daemon answers | An image can still be importing or a task can be restarting. |
| Dokploy ✓ | A local HTTP check returned a supported success or redirect | Check registration, authentication and an actual deployment separately. |

### First-time registration on the test server

The registration form below came from the earlier offline emulator after manual recovery. No credentials were submitted. [Read the timeline and limitations](docs/TESTING.md).

<table>
<tr><th width="34%">Spark Live</th><th width="66%">First administrator setup</th></tr>
<tr><td><img src="docs/images/online.png" alt="Panel online with three verified components on the earlier emulator"></td><td><img src="docs/images/registration.png" alt="Dokploy registration form served by the test guest"></td></tr>
</table>

[View the full Spark screen](docs/images/online.png) · [View the registration form](docs/images/registration.png)

The address in the screenshot is specific to the test VM. Use **Open Dokploy** on your device. Do not copy the example address to another phone.

### Where the data lives

| Object | Purpose | Lifetime |
|---|---|---|
| `assets/offline/ubuntu.img` | Verified Ubuntu base used to create the writable guest | Part of the installed APK |
| `assets/offline/server.iso` | Read-only packages and image archives mapped from the aligned APK | Part of the installed APK |
| `system.qcow2` | Working Linux disk with installed packages, container volumes and user projects | Persists across normal stops and in-place updates |
| `restore.point` and `restore-*.qcow2` | Saved configuration and verified recovery copy | Private to this installation |
| `system.before-restore.qcow2` | Preserved working disk when restoring over an existing server | Kept separately for recovery |
| `mpin.bin` and Android Keystore | Authenticated lock record and its device-bound verification key | Private to the application identity |

The media reader checks alignment, boundaries and the APK location. It maps only the read-only range for the server ISO, avoiding a second complete ISO copy. The writable guest still needs free space.

## When a step stops

| What you see | What it means | What to do |
|---|---|---|
| **No server can start right now** | Available resources or heat checks block startup. | Check the dashboard before choosing a profile. Lower RAM, disable swap if storage is low, or let the phone cool. |
| **Engine verified** | The test VM responded. | Stop the check and select a server profile to install Ubuntu. |
| **Setup paused** | The guest reported an installation issue. | Read the last completed step. Use **Repair setup** if offered. It retries setup on the existing guest. |
| **Waiting for panel** | Spark has no successful HTTP check yet. | Check the timeline and terminal. Version 0.3.2 warns after a three-minute initial wait and keeps polling. A running container alone does not confirm login. |
| **Heat protection** | A Spark thermal threshold was reached. | Let the phone cool. A thermal stop turns off automatic restart. |
| **Waiting for shutdown** | Ubuntu has not finished powering down. | Keep the device powered. Avoid force stop, uninstall and updates while the VM or a copy operation is active. |

| Confirm an action | Heat protection | Earlier full-stack timeline |
|:--:|:--:|:--:|
| ![Engine check confirmation](docs/images/confirm.png) | ![Heat warning](docs/images/heat.png) | ![Earlier run showing a retry, Docker verification and the wait for Dokploy](docs/images/timeline.png) |

## Shutdown and recovery

```mermaid
flowchart TD
    A[Active server] -->|Stop or heat alert| B[Request Ubuntu poweroff]
    B --> C{Clean exit observed?}
    C -->|Yes| D{Cool and enough space?}
    D -->|Yes| E[Verify and save a restore point]
    D -->|No| F[Stop without a new copy]
    C -->|Interrupted exit| G[Check disk before next start]
    G --> H{Repair needed?}
    H -->|No| I[Continue startup]
    H -->|Yes| J[Offer repair on a copy]
    J --> K[Keep original disk]
    E --> L[Restore later after confirmation]
    L --> M[Validate copy and preserve current disk if present]
```

- **Stop** requests a graceful poweroff through a private guest channel and retries if needed. Spark tracks time from the stop request separately. Android can still interrupt a process.
- **Restore server** uses a verified local copy and its saved configuration. If the current disk is missing, Spark checks for a restore point first. Only changes captured in that copy can be recovered.
- **Resume** is limited to a previously initialized server. It depends on device unlock, permissions, Android background policy and current resources. A manual stop clears the resume request.
- **Uninstall** removes Spark’s private server and local recovery data. Export important data independently before removal. A local restore point cannot protect against loss of the device.

## Privacy and controls

Spark uses Android Keystore and a derived MPIN verifier. Five wrong attempts start a one-minute cooldown. The interface locks when you leave it. The browser session, guest console and Docker data have separate security implications. Avoid entering secrets in a recorded console.

Notifications show progress and interruptions. The pilot requests network access, a foreground service, wake lock and boot events. On older Android versions the optional preparation step can ask Android to release selected idle apps. Spark requests no GPS, contacts or shared media permission. The thermal indicator reports Android thermal load. It does not represent a percentage of a Celsius maximum.

## Repository map

| Location | Responsibility |
|---|---|
| [Android sources](Spark/app/src/main/java/com/falconova/spark) | Dashboard, MPIN, VM service, local media, thermal checks and recovery |
| [Manifest](Spark/app/src/main/AndroidManifest.xml) · [Resources](Spark/app/src/main/res) | Components, permissions, branding, colors and backup exclusions |
| [Tooling](Spark/tooling) | Native package lock, image verification, seed generation and offline packaging |
| [JVM checks](Spark/app/src/test/java/com/falconova/spark) | Host policy, disk guard, restore, vault, panel and thermal regression tests |
| [Build guide](docs/BUILD.md) · [Test evidence](docs/TESTING.md) | Rebuild instructions, measured stages, limits and acceptance checklist |

### Source structure

```text
.
├── README.md
├── Spark/
│   ├── app/src/main/
│   │   ├── AndroidManifest.xml
│   │   ├── java/com/falconova/spark/
│   │   │   ├── MainActivity.java · Art.java        Screens and animation
│   │   │   ├── SparkGate.java · PinVault.java       Local identity and lock
│   │   │   ├── Engine.java · Host.java              VM and resource checks
│   │   │   ├── ThermalGuard.java · Resume.java      Heat and restart decisions
│   │   │   ├── DiskGuard.java · RestorePoint.java   Integrity and recovery
│   │   │   ├── LocalMedia.java · SwapDisk.java      Guest storage
│   │   │   └── PanelHealth.java · CrashRecord.java  Service and app alerts
│   │   └── res/                                    Branding and Android resources
│   ├── app/src/test/                               Six JVM regression suites
│   ├── tooling/                                    Package verification and guest setup
│   ├── gradle/wrapper/                             Pinned Gradle bootstrap
│   ├── build.ps1                                   Signed Windows build
│   └── test.ps1                                    Run policy checks
└── docs/
    ├── BUILD.md
    ├── TESTING.md
    ├── Spark-Offline.apk.sha256
    └── images/                                     Diagrams and captured screens
```

### Permissions and operating limits

| Capability | Reason |
|---|---|
| Notifications and foreground service | Keep the active guest visible and report setup, availability and shutdown. |
| Wake lock | Keep the CPU available for the running VM. The heat guard can release it. |
| Internet and network state | Reach the local web panel, pass resolver settings to the guest and support networked workloads. Offline installation does not guarantee offline access to third-party services. |
| Boot completed | Consider resuming an eligible server after unlock. Spark limits attempts to three in a 30-minute window. |
| Optional memory preparation | On supported Android versions before 14, ask Android to reclaim selected idle processes. Other applications may restart. |

The pilot checks a conservative Android thermal signal threshold of 0.30, system heat alerts and a battery reading of 40 °C. These are Spark policy choices. Devices differ in the sensors they expose. An alert stops the server through the shutdown path and disables automatic restart. It cannot physically disconnect a battery.

### Build and verify

Start with the [Windows build guide](docs/BUILD.md). It lists the Android SDK, Java and Python requirements, the preparation order and the difference between a quick UI build and an offline server build. Generated guest disks, credentials, local caches and signing keys stay outside Git.

**Created by [Jay Kakarla](https://github.com/jaykakarla-dev) · Falconova**

Repository name retained from the original project · `andriod-mobile-server-app`
