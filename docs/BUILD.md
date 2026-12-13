# Build Spark from source

[Overview](../README.md) · [Test results](TESTING.md) · [Tooling](../Spark/tooling)

The repository holds the app source, build recipes, dependency manifests, graphics and tests. Obtain the signed test APK under [GitHub Releases](https://github.com/jaykakarla-dev/andriod-mobile-server-app/releases). Android signing keys, user data, live disks, emulators and generated binary caches are excluded.

## Windows prerequisites

Use PowerShell 7, Git for Windows with GnuPG, Android Studio with its bundled JDK, Android SDK platform 35 and Build Tools 35.0.1. Install Python 3.11 or newer. Allow several gigabytes for the caches, extracted libraries, Gradle build, image archives, temporary signing copies and final package. The supplied wrapper pins Gradle 8.11.1.

Run the commands from the repository root. The scripts use the standard Windows install paths for Android Studio and the Android SDK. If you installed them elsewhere, adjust the paths in the PowerShell scripts first.

```powershell
$env:JAVA_HOME = "$env:ProgramFiles\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
python -m venv .venv
.\.venv\Scripts\Activate.ps1
python -m pip install -r Spark/tooling/requirements.txt
.\Spark\gradlew.bat -p Spark :app:assembleDebug
.\Spark\test.ps1
```

This first build populates the Gradle cache. It can exercise the interface and JVM checks without a complete VM. The debug application ID ends in `.dev` so testers can keep it separate from the signed app. It is optional. The server requires the generated native libraries, firmware and setup media below.

## Prepare the offline build

Use a connected development machine to acquire the inputs. Do not run Python with optimizations that disable assertions. A checksum error means a pinned input is missing or changed. Resolve the source difference instead of disabling verification.

```powershell
python Spark/tooling/native.py aarch64 x86_64
python Spark/tooling/package.py
python Spark/tooling/test_image.py
python Spark/tooling/seed.py
python Spark/tooling/fetch_debs.py
python Spark/tooling/fetch_images.py
python Spark/tooling/offline.py --prepare
.\Spark\build.ps1 bundleLocal
```

Stop if any command exits with an error. The signed file is `outputs/Spark-Offline.apk`. The build script uses offline Gradle mode. A new development machine may need an online Gradle sync for release dependencies before packaging.

| Stage | What to verify |
|---|---|
| [Native inputs](../Spark/tooling/native.py) | [Package lock](../Spark/tooling/native-lock.json) pins filenames and SHA-256 for the Termux packages. Input caches live in `work/native`. |
| [Runtime](../Spark/tooling/package.py) | Maps ELF library names for Android, adjusts libslirp resolver lookup and packs UEFI and component notices. Each architecture has its own library map. |
| [Base image](../Spark/tooling/test_image.py) | Checks the pinned Ubuntu 24.04 minimal ARM64 cloud image. The working copy is `work/native/qa.img`. |
| [Guest seed](../Spark/tooling/seed.py) | Produces three NoCloud seed images. The installer script is checked by hash before inclusion. |
| [Docker packages](../Spark/tooling/fetch_debs.py) | Checks repository signing keys, signed indexes, package checksums and the Ubuntu package manifest. |
| [Container archives](../Spark/tooling/fetch_images.py) | Fetches pinned Linux ARM64 image manifests and verifies compressed layers and expanded digests. |
| [Media packer](../Spark/tooling/offline.py) | Splits images into three archives, prepares a read-only ISO, and adds uncompressed payloads to the APK. |
| [Signing](../Spark/build.ps1) | Aligns, signs and verifies the APK. Fresh local builds generate a separate private key under the current Windows user’s Android directory. |

A local key cannot update a package signed with another key. Use the original signing account for an in-place update. Never commit the signing directory. No activation service or private runtime key is needed to use an installed copy.

The pilot was rebuilt from cached verified dependencies. Upstream package pools and installer URLs can change. If that happens, use verified cached inputs or review a pin change and run the full suite again. Rebuilding with a new signing key or different timestamps will change the APK hash.

## Verify and test

```powershell
Get-FileHash .\outputs\Spark-Offline.apk -Algorithm SHA256
& "$env:ANDROID_HOME\build-tools\35.0.1\apksigner.bat" verify --verbose --print-certs .\outputs\Spark-Offline.apk
.\Spark\test.ps1
python Spark/tooling/test_proxy_recovery.py --wsl
```

The last test uses an Ubuntu WSL distribution and runs a mocked Docker function in a temporary directory. Without `--wsl` it uses local Bash. It reads the setup script from an existing offline APK. The six JVM suites run independently of a VM. The `boot_*.py` files are experiment-specific scripts for a disposable emulator named SparkQA34. Check their serial numbers and scratch paths before use. They are outside the standard build.

For a phone test, use the on-device installer or select one authorized test device explicitly in ADB. Wait for any live VM and disk copy to stop before an update. Compare the installed package version and APK digest, then follow the [acceptance checklist](TESTING.md#before-calling-this-stable).

## Third-party inputs

Spark uses [Termux package sources](https://github.com/termux/termux-packages), [QEMU](https://www.qemu.org/), [EDK II](https://github.com/tianocore/edk2), [Ubuntu cloud images](https://cloud-images.ubuntu.com/minimal/), [Docker](https://download.docker.com/linux/ubuntu/), [PostgreSQL](https://www.postgresql.org/), [Dokploy](https://github.com/Dokploy/dokploy) and [Traefik](https://github.com/traefik/traefik). Each component retains its own license. Review the generated notices, the component versions and applicable source distribution requirements before redistribution.

For optional historical logo experiments, install the packages listed in `Spark/tooling/brand-dependencies.json` in `work/brand-render`, then run `node Spark/tooling/logos.cjs`. The Android UI uses the supplied brand files in its resources. The pilot report generator is a local QA tool that requires the captured session files and signed APK. The portable test report is [TESTING.md](TESTING.md).
