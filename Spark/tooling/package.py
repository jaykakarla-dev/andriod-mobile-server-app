from pathlib import Path
import shutil,hashlib,io,gzip,re
from elftools.elf.elffile import ELFFile
base=Path(__file__).resolve().parents[1]
src=base/'app/src/main'
cache=base.parent/'work/native'
assets=src/'assets'
assets.mkdir(exist_ok=True)
def android_name(n):
 if n=='qemu-img':return 'libimg.so'
 if n=='qemu-system-aarch64':return 'libsparkvm.so'
 if n.endswith('.so'):return n
 return 'lib'+hashlib.sha256(n.encode()).hexdigest()[:len(n)-6]+'.so'
def package(arch,abi):
 folder=cache/arch
 out=src/'jniLibs'/abi
 out.mkdir(parents=True,exist_ok=True)
 builtins={'libc.so','libm.so','libdl.so','liblog.so','libandroid.so','libOpenSLES.so','libEGL.so','libGLESv2.so','libz.so'}
 libs={}
 todo=['qemu-img','qemu-system-aarch64']
 while todo:
  n=todo.pop()
  if n in libs or n in builtins:continue
  path=folder/n
  if not path.exists():
   opts=sorted(folder.glob(n+'.*')) or sorted(folder.glob(n.split('.so')[0]+'-*.so'))
   if not opts:raise Exception('Missing '+n)
   path=opts[0]
  elf=ELFFile(io.BytesIO(path.read_bytes()))
  section=elf.get_section_by_name('.dynamic')
  libs[n]=path
  todo += [x.needed for x in section.iter_tags('DT_NEEDED')]
 assert len(set(map(android_name,libs)))==len(libs)
 for n,path in libs.items():
  data=path.read_bytes()
  if n=='libslirp.so':
   original=b'/data/data/com.termux/files/usr/etc/resolv.conf\0'
   assert data.count(original)==1
   data=data.replace(original,b'./resolv.conf'.ljust(len(original),b'\0'))
  for dep in libs:
   if dep.endswith('.so') or dep.startswith('qemu'):continue
   data=data.replace(dep.encode()+b'\0', android_name(dep).encode()+b'\0')
  (out/android_name(n)).write_bytes(data)
 print(abi,len(libs),sum(f.stat().st_size for f in out.iterdir()))
 (base/'tooling'/('libraries-'+arch+'.txt')).write_text('\n'.join(sorted(f'{key} => {android_name(key)}' for key in libs)))
package('x86_64','x86_64')
package('aarch64','arm64-v8a')
with gzip.open(assets/'uefi.gz','wb',compresslevel=3) as o:o.write((cache/'x86_64/edk2-aarch64-code.fd').read_bytes())
text='Spark pilot · bundled components\nQEMU · https://www.qemu.org/ · GPL-2.0 and individual file licenses\nEDK II · https://github.com/tianocore/edk2 · BSD-2-Clause-Patent\nTermux package sources · https://github.com/termux/termux-packages\nELF dependency filenames adapted to Android APK packaging. See tooling/package.py.\n'
text+='libslirp reads the Spark guest network configuration from its private working directory.\n'
for f in sorted((cache/'aarch64').glob('*.txt')):
 if f.name!='libs.txt':text+='\n\n'+f.name+'\n'+f.read_text(errors='replace',encoding='utf8')
(assets/'notices.txt').write_text(text,encoding='utf8')
