"""Boot QA only in our disposable SparkQA34 AVD, using the debug APK's actual libraries."""
import subprocess as sp,hashlib,time
from pathlib import Path
base=Path(__file__).resolve().parents[1]
w=base.parent/'work'
folder=w/'native'
img=folder/'qa.img'
adb=['adb','-s','emulator-5582']
def shell(s,**kw):return sp.check_output(adb+['shell',s],**kw).decode().strip()
assert 'SparkQA34' in sp.check_output(adb+['emu','avd','name']).decode()
for _ in range(500):
 if img.is_file():break
 time.sleep(2)
assert hashlib.file_digest(img.open('rb'),'sha256').hexdigest()=='7796da5675bf13d2a9b7308b51b655433c4d405b5740994c75bab60ecb72b200'
app='com.falconova.spark.dev'
lib=shell('pm path '+app)[8:].rsplit('/',1)[0]+'/lib/x86_64'
def run(command):return 'run-as '+app+" sh -c 'export LD_LIBRARY_PATH="+lib+"; "+command+"'"
print(shell(run('mkdir -p no_backup/qa4')))
for name,src in [('uefi.fd',folder/'x86_64/edk2-aarch64-code.fd'),('system.qcow2',img),('seed.iso',base/'app/src/main/assets/seed3.iso')]:
 with src.open('rb') as f:sp.run(adb+['exec-in',run('cat > no_backup/qa4/'+name)],stdin=f,check=True)
 for _ in range(60):
  if int(shell(run('wc -c no_backup/qa4/'+name)).split()[0])==src.stat().st_size:break
  time.sleep(1)
 assert shell(run('sha256sum no_backup/qa4/'+name)).split()[0]==hashlib.file_digest(src.open('rb'),'sha256').hexdigest(), name
 print(name,'verified',flush=True)
print(shell(run('cd no_backup/qa4; '+lib+'/libimg.so resize -f qcow2 system.qcow2 32G')))
cmd=lib+'/libsparkvm.so -machine virt -cpu max -accel tcg,thread=single -icount shift=2,align=off,sleep=on -smp 1 -m 2048 -nodefaults -display none -bios uefi.fd -device virtio-rng-device -drive if=none,id=d0,file=system.qcow2,format=qcow2 -device virtio-blk-device,drive=d0 -drive if=none,id=s0,file=seed.iso,format=raw,readonly=on -device virtio-blk-device,drive=s0 -netdev user,id=n0,hostfwd=tcp:127.0.0.1:46621-:3000 -device virtio-net-device,netdev=n0,mac=52:54:00:12:34:56 -serial stdio -monitor unix:control.sock,server=on,wait=off'
with (w/'boot4.log').open('wb') as f:sp.run(adb+['shell','-T',run('cd no_backup/qa4; '+cmd)],stdout=f,stderr=sp.STDOUT,timeout=4500)
