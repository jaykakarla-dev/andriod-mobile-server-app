"""Generate the pilot handoff from local signed-build artifacts and test captures."""
from pathlib import Path
from html import escape
from datetime import datetime
import base64, hashlib, sys, zipfile

root = Path(__file__).resolve().parents[2]
out = root / "outputs"
apk = out / "Spark-Offline.apk"
with apk.open("rb") as f:
    fingerprint = hashlib.file_digest(f, "sha256").hexdigest()
with zipfile.ZipFile(apk) as z:
    size = sum(z.getinfo("assets/offline/"+n).file_size for n in ("server.iso","ubuntu.img"))

def shot(filename, label):
    data = (root / "work" / (filename+".png")).read_bytes()
    img = base64.b64encode(data).decode()
    return f'<figure><img alt="{escape(label)}" src="data:image/png;base64,{img}"><figcaption>{escape(label)}</figcaption></figure>'

def row(name, state, note, kind="ok"):
    return f'<tr><th>{escape(name)}</th><td><b class="{kind}">{escape(state)}</b></td><td>{escape(note)}</td></tr>'

when = datetime.now().strftime("%d %B %Y · %H:%M IST")
panel = sys.argv[1]
vivo = sys.argv[2]
picture = sys.argv[3]
ready = sys.argv[4] == "online"
html = """<!doctype html><html lang="en"><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Spark · Android pilot report</title>
<style>
*{box-sizing:border-box}body{margin:0;background:#eff4f6;color:#163344;font:16px/1.5 "Segoe UI",sans-serif}
main{max-width:1000px;margin:0 auto;padding:25px}header{background:linear-gradient(125deg,#0b2032,#12463e);color:white;border-radius:23px;padding:32px}
header p{color:#d3ebdf;margin:.6em 0 0;max-width:740px}small{font-size:.8rem;font-weight:bold;letter-spacing:1.4px;color:#a8f4bd}
h1{letter-spacing:-.05em;line-height:1.08;margin:16px 0;font-size:clamp(32px,5vw,49px)}
h2{letter-spacing:-.035em;margin:30px 0 12px;font-size:25px;line-height:1.22}
h3{margin:8px 0 4px}p{margin:.4em 0 1em}table{width:100%;border-collapse:collapse;text-align:left;font-size:.94em}
tr{border-bottom:1px solid #dce7eb;break-inside:avoid}td,th{padding:12px 9px;vertical-align:top}tr:last-child{border:0}
th{width:22%}td:nth-child(2){width:20%}.ok{color:#036548}.wait{color:#964315}.no{color:#af1939}
section,.card{margin:14px 0;background:white;padding:16px 21px;border-radius:17px;border:1px solid #d9e4e9}
.numbers, .gallery{display:grid;grid-template-columns:repeat(3,1fr);gap:12px}.card strong{display:block;line-height:1.2;font-size:27px;color:#105546;letter-spacing:-.03em}
figure{margin:0;break-inside:avoid;min-width:0}img{display:block;width:100%;border-radius:15px;border:1px solid #dce7eb}
figcaption{margin:8px 0 12px;font-size:14px}code{overflow-wrap:anywhere;font-size:13px}a{color:#036959}footer{color:#355561;font-size:14px}
@media(max-width:650px){main{padding:12px}header{padding:22px}.numbers{grid-template-columns:1fr;gap:6px;margin:10px 0}.card{margin:0}.gallery{grid-template-columns:1fr 1fr}section{padding:10px}th,td{display:block;width:100%!important;padding:2px 5px}tr{display:block;padding:10px 0}figure{font-size:13px}}
@media print{body{background:white;font-size:11pt}main{padding:0}.gallery{break-inside:avoid}header{print-color-adjust:exact}figure img{max-height:12cm;object-fit:contain}h2{break-after:avoid}section{padding:6pt}}
</style><main>"""
html += f"""<header><small>FALCONOVA &nbsp; / &nbsp; ANDROID PILOT &nbsp; / &nbsp; {when}</small>
<h1>Spark 0.3.2</h1><p>Created by Jay Kakarla · Falconova</p>
<p>A signed test build is available. Hold public distribution until the complete local server starts reliably from a fresh installation and recovery is verified on a physical phone.</p></header>
<div class="numbers"><div class="card"><strong>{apk.stat().st_size/1e6:.1f} MB</strong>Signed offline APK</div><div class="card"><strong>25.9 seconds</strong>Preview update over ADB</div>
<div class="card"><strong>15,061</strong>Local JVM assertions passed</div></div>
<h2>What runs today</h2><section><table>"""
html += row("Signed preview","Installed","Version 0.3.2 opened on the second Android 14 emulator. The update took 25.858 seconds and Android reported 2.704 seconds for the activity launch. These measurements exclude server setup. The installed APK on that emulator matched the delivered file byte for byte by SHA-256.")
html += row("Full server test","Earlier build","The first emulator ran the earlier pilot in airplane mode, with one virtual CPU, 3 GiB RAM and 2 GiB swap. The login screen appeared at about 7½ minutes. The console came online at 10:31. Docker setup ran from 10:37 to 19:38, including a manual correction and retry. All times here start at the first server start.","wait")
html += row("Docker images","Loaded","All 35 layers loaded on the first emulator. Import ran from 00:19:46 to 01:00:17 (40 minutes 31 seconds). Services began starting at 01:00:17. At 02:01:26 Spark began waiting for the panel. The captured timeline shows a further 27 minutes 36 seconds with no confirmed web response. The one-minute setup goal was missed.")
html += row("Dokploy","Web response" if ready else "Not verified",panel,"ok" if ready else "no")
html += row("Vivo 1909","In-place update",vivo,"wait")
html += row("Compatibility","Limited","The smaller emulator had about 1.5 GiB free RAM and 3.1 GiB free storage. Full stack needed 2.4 GiB and 18 GiB with swap off. Android thermal load also crossed the app limit. Preview and Next stay available, while launch is blocked.","wait")
html += """</table></section><h2>What the user sees</h2><p>The first capture is the signed pilot. The dashboard, navigation and protection examples are from the separate development app on the preview emulator.</p><div class="gallery">"""
html += shot("thermal-final032","One-time local email and six-digit MPIN setup")
html += shot("thermal-correct","Light mode with minimum requirements on the dashboard")
html += shot("thermal-nextok","Next opens live device checks before launch")
html += shot("thermal-popdark","Confirmation for important actions")
html += shot("thermal-heatagain","Heat warning on an attempted start")
html += shot("thermal-locked","Lock after leaving Spark and coming back")
html += """</div><h2>Evidence and limits</h2><section><table>"""
html += row("Vivo MPIN","Device checks","The same PinVault source ran on the Vivo in an isolated, disposable Android test package. A generated test code was stored using Android Keystore, reopened, checked against a wrong and correct entry, then blocked after five wrong attempts. The sequence took 16.291 seconds in total. The test package was removed. Returning to the actual app through the lock screen still needs a phone test.","wait")
html += row("MPIN interface","Emulator","In the development app, setup, leaving and returning, rejection of a wrong code and acceptance of the correct code worked. Email is local and unverified. No online reset. The lock protects the Spark interface. Dokploy requires its own admin login. Do not uninstall to reset a PIN if data matters.")
html += row("Panel recovery","Local checks","13 JVM assertions covered HTTP responses, one alert after three minutes without a response, and recovery on a later successful check. Seven separate shell scenarios used the script from the APK with simulated Docker responses. The script protects nonempty settings, checks bind mounts and preserves the old proxy before recovering an empty settings directory. Full recovery on a live phone is still unverified.","wait")
html += row("UI and alerts","Tested","Theme switching, confirmation dialogs, an Android heat notification and CPU, swap, Next and Back navigation worked on the emulator. The horizontal background animation pauses when focus is lost. The heat test blocked launch with no new crash. Shutdown from a running hot guest remains untested.")
html += row("Storage and repair","Local checks","119 disk, 217 restore, 69 MPIN, 10 thermal and 14,633 resource assertions passed. File checks used real temporary files with simulated disk tools. Restore now covers a missing active disk, a corrupt copy and a conflicting rollback. A valid copy and saved configuration must survive. A restore cannot recover newer unsaved changes.")
html += row("Offline installer","Packaged","The APK embeds Ubuntu, 11 Docker packages and three independent container archives. The installer skips images already present, verifies package paths and handles a missing proxy. Packaging, checksums, YAML and shell syntax passed. The new complete first launch has not been validated.","wait")
html += row("Stop and resume","Partial","Spark requests a graceful guest shutdown and retries if no control acknowledgement arrives. It can save a private restore point after clean shutdown when space allows. Android may stop background work. Resume needs an initialized server, device unlock, notifications, available resources and OS permission. A manual stop disables resume.","wait")
html += row("Thermal policy","Pilot settings","The app pauses starts or requests safe stop at 30% Android thermal load, an Android heat warning or a battery reading of 40 °C. These are conservative app choices. The indicator is not a percentage of maximum Celsius. Spark can release its wake lock, but cannot disconnect the battery.","wait")
html += row("Uninstall","Partial","Spark stores the VM, Docker data and recovery copies in app-private storage with backups disabled. Earlier emulator removal checks covered a test engine. Full removal and reinstallation with a populated Dokploy database remain unverified. Do not expect removal of system history or any independent exports.","wait")
html += row("Resources","App limits","Spark allows one to four virtual CPUs according to the device. It leaves RAM for Android. The 2, 4 and 8 GiB options use disk-backed guest swap, which is slower than RAM. The optional preparation step reduces animations and rechecks memory. It can ask Android before version 14 to release selected idle processes. It cannot guarantee that other apps stay closed.","wait")
html += row("Device scope","Pilot","The build targets 64-bit ARM and x86 Android environments. Full stack on a 1 GiB phone, GPU pass-through, external access and continuous background operation are unverified. Spark provides a guest console. The separate Termux app is optional.","wait")
html += '</table></section><h2>First emulator evidence</h2><div class="gallery">'
html += shot("emulator-shownow","Docker responded after the installer correction")
html += shot("emulator-t2","Measured times from Start through the wait for the panel")
html += shot(picture,"First emulator during service checks")
html += f"""</div><section><h3>Release checks still needed</h3>
<p>Run the signed build on a compatible phone, test clean startup through the local admin page, stop during setup, restart without losing data, restore a known file, and repeat uninstall with a populated database on a disposable test device.</p>
<h3>Artifact identity</h3><p>Android APK v2 and v3 signatures verified. Certificate subject Jay Kakarla, Falconova. A modified copy cannot retain this signature without the signing key. A separately signed copy is possible.</p>
<p>APK SHA-256<br><code>{fingerprint}</code></p><p>Embedded Ubuntu and ISO payloads total {size:,} bytes.</p></section>
<footer>Android references · <a href="https://developer.android.com/privacy-and-security/keystore">Keystore</a> · <a href="https://developer.android.com/guide/components/activities/activity-lifecycle">Activity lifecycle</a> · <a href="https://developer.android.com/reference/android/os/PowerManager#getThermalHeadroom(int)">Thermal headroom</a></footer></main></html>"""
(out / "Spark-Pilot-Report.html").write_text(html, encoding="utf-8")
print("Report generated",when)
