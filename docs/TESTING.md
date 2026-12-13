# Spark 0.3.2 pilot report

[Overview](../README.md) · [Build and reproduce](BUILD.md) · [APK checksum](Spark-Offline.apk.sha256)

**Decision · Test devices only.** The signed APK installed and opened. A full, unattended first launch through a working Dokploy admin page has not been demonstrated. The one-minute setup goal was missed. The numbers below are observations from the December 2026 pilot.

## Separate the test environments

| Environment | Verified | Still open |
|---|---|---|
| Preview emulator · Android 14 | Updating the signed APK took 25.858 s. Android recorded 2.704 s for the cold activity launch. Its installed SHA-256 matched the 907,013,569-byte APK. | The preview emulator lacked storage and thermal headroom for this full profile. |
| Development app on the preview emulator | MPIN creation, leave and return, incorrect and correct PIN, theme switching, review, Back, heat alert and blocked launch without a new crash. | Safe shutdown of a running guest during a heat event. |
| First emulator · earlier pilot | Airplane mode. One virtual CPU, 3 GiB guest RAM and 2 GiB swap. Docker responded after correcting the offline package command in that test session. All 35 image layers loaded. | Services restarted. The panel had no HTTP response in six checks 10 seconds apart during a 60-second sample. After further intervention it returned HTTP 200 for the health and dashboard routes and HTTP 307 to registration from the root. No authenticated login or deployment was tested. |
| Vivo 1909 · Android 12 | A verified in-place upgrade to 0.3.2 took 11 seconds after the 109-block transfer. Android reported 977 ms to open the app. The installed hash matched the release. An isolated test using the same PinVault source stored and reopened a generated test profile with Android Keystore. It rejected a wrong entry, accepted the right entry and enforced cooldown after five wrong attempts. The sequence took 16.291 s. | Interactive re-entry on the signed app, clean guest shutdown and a real restore on the phone. |
| Clean build rehearsal | Re-extracted 174 pinned packages from a local cache into a separate directory. All 142 packaged Android native libraries matched the working files. The debug build succeeded. | A fresh download from all upstream repositories was not tested. |

## Timeline from the earlier full-stack session

All timestamps start at **Start server**. They include retries, manual investigation and software emulation. They are unsuitable as phone performance predictions.

| Elapsed | Milestone |
|---:|---|
| 00:00:01 | Ubuntu boot began |
| 00:10:31 | Ubuntu console online |
| 00:10:37 | Docker package installation began |
| 00:11:39 | Installer paused on the local package path |
| 00:19:38 | Docker verified after a correction to the installer |
| 00:19:46 | Image import began |
| 01:00:17 | Image import finished after 40 minutes 31 seconds |
| 02:01:26 | Waiting for the web panel |
| 02:29:02 | No confirmed HTTP response at the captured checkpoint |

| Timeline | Dashboard |
|:--:|:--:|
| ![Measured emulator timeline](images/timeline.png) | ![Ubuntu and Docker verified while waiting for panel](images/progress.png) |

At 07:17 IST, about 2 hours 50 minutes into this earlier session, an independent HTTP probe confirmed the panel response. This is a checkpoint, not an exact first-response time. The service had lost availability once. Manual changes on this test machine included extending the health grace period, moving an empty proxy configuration directory, releasing a stale port and increasing the Swarm dispatcher heartbeat to 60 seconds. A fresh APK installation should be tested without these interventions.

The emulator also served the complete registration form with HTTP 200. No account was created. Spark displayed all three checks at 02:52:01 elapsed. This was the earlier VM with manual repairs. The signed 0.3.2 phone build has only passed installation and launch.

![Registration page on the earlier test VM](images/registration.png)

[View the dashboard with all three checks](images/online.png)

## What changed after the first test

- The offline installer now verifies package names and hashes and passes absolute archive paths to the package tool. It checks the installed status before moving on.
- Images are split into three local archives. Compatible images that were already loaded can be reused on retry.
- A missing proxy config previously became a directory. Setup waits for a nonempty file. Repair checks the path, mount, container state and previous backup before moving an empty placeholder aside. Nonempty settings are protected.
- The emulator exposed startup timeouts and a stale host port. The new installer gives the service a longer initial grace period. Spark reports a panel delay after three minutes of unsuccessful polling, then keeps checking. That interval begins after the container checks.
- Recovery now checks for a saved disk if the current disk is missing. An unclean shutdown still requires inspection. A healthy disk image does not guarantee every database transaction survived.

## Local regression checks

| Suite | Assertions |
|---|---:|
| Resource policy | 14,633 |
| Restore point | 217 |
| Disk guard | 119 |
| PIN verifier | 69 |
| Panel health | 13 |
| Thermal guard | 10 |
| **Total** | **15,061** |

Disk checks used temporary files and simulated disk utilities. Seven additional shell scenarios tested the proxy repair function extracted from the signed APK with mocked Docker responses. These are separate from the table. All three seeds parsed and passed shell syntax checks. The APK passed Android v2 and v3 signature verification and its embedded payload digests matched the local inputs.

## Before calling this stable

- [ ] Run the exact signed release from empty app storage through an offline panel response, initial administrator setup and a sample deployment.
- [ ] Confirm that the panel remains responsive across backgrounding, lock and unlock, network changes and a reboot.
- [ ] Measure a clean stop, a warm start and the first usable terminal on a physical phone. A disappearing process is insufficient evidence of clean shutdown.
- [ ] Write a known test file and a database record. Stop cleanly, restore the saved copy and verify both values.
- [ ] Exercise an interrupted disk and a bad recovery file on disposable data. Keep the original intact.
- [ ] Confirm uninstall and reinstall with populated guest data on a disposable device. Earlier removal testing covered only the engine.
- [ ] Recheck supported Android versions, memory pressure, battery consumption and thermal handling over extended runs.
