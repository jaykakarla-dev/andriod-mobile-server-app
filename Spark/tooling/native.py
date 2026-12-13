from pathlib import Path
import json
import concurrent.futures as cf,requests,io,re,tarfile,hashlib,zstandard as zstd,sys,gzip
from elftools.elf.elffile import ELFFile
base=Path(__file__).resolve().parents[1]
cache=base.parent/'work'/'native'
cache.mkdir(exist_ok=True,parents=True)
url='https://packages.termux.dev/apt/termux-main/'
def setup(abi):
 folder=cache/abi;folder.mkdir(exist_ok=True)
 meta=json.loads((base/"tooling/native-lock.json").read_text(encoding="utf8"))[abi]
 def download(name):
  row=meta[name];f=folder/(name+'.deb')
  if not f.exists() or hashlib.sha256(f.read_bytes()).hexdigest()!=row['SHA256']:
   for prefix in [url,'https://mirror.mwt.me/termux/main/','https://packages-cf.termux.dev/apt/termux-main/']:
    try:
     r=requests.get(prefix+row['Filename'],timeout=40)
     if hashlib.sha256(r.content).hexdigest()==row['SHA256']:f.write_bytes(r.content);break
    except Exception: pass
   else:print('failed',abi,name,flush=True);return []
  b=f.read_bytes();i=8
  while i<len(b):
   fname=b[i:i+16].strip();sz=int(b[i+48:i+58]);i+=60
   if fname.startswith(b'data.tar'):break
   i+=sz+(sz%2)
  stream=io.BytesIO(b[i:i+sz])
  if b'zst' in fname:stream=zstd.ZstdDecompressor().stream_reader(stream)
  if b'xz' in fname:
   import lzma
   stream=lzma.LZMAFile(stream)
  hits=[]
  with tarfile.open(fileobj=stream,mode='r|',bufsize=262144) as t:
   for m in t:
    leaf=m.name.split('/')[-1]
    if not m.isfile():continue
    if leaf in ('qemu-system-aarch64','qemu-system-aarch64-headless','qemu-img','edk2-aarch64-code.fd','edk2-arm-vars.fd') or leaf.startswith('libpulsecommon-') or re.search('/lib/[^/]+[.]so([.][0-9]+)*$',m.name) or '/share/doc/'+name+'/' in m.name and re.search('COPYING|LICENSE|copyright',leaf,re.I):
     data=t.extractfile(m).read()
     if '/share/doc/' in m.name: (folder/(name+'-'+leaf+'.txt')).write_bytes(data);continue
     (folder/leaf).write_bytes(data)
     hits.append(leaf)
  return hits
 with cf.ThreadPoolExecutor(5) as pool:
  results=list(pool.map(download,meta))
  missing_packages=[n for n in meta if not (folder/(n+".deb")).is_file() or hashlib.sha256((folder/(n+".deb")).read_bytes()).hexdigest()!=meta[n]["SHA256"]]
  if missing_packages:raise RuntimeError("Missing or mismatched native packages: "+", ".join(missing_packages))
  print(abi,"verified",len(results))
 needed={'qemu-img','qemu-system-aarch64-headless' if (folder/'qemu-system-aarch64-headless').exists() else 'qemu-system-aarch64'}
 libs=set();missing=set()
 while needed:
  n=needed.pop()
  if n in libs or n in missing:continue
  if not (folder/n).is_file():missing.add(n);continue
  libs.add(n)
  elf=ELFFile(io.BytesIO((folder/n).read_bytes()))
  needed.update(x.needed for x in elf.get_section_by_name('.dynamic').iter_tags('DT_NEEDED'))
 print(abi,missing,sorted(libs),flush=True)
 (folder/'libs.txt').write_text('\n'.join(sorted(libs)))
with cf.ThreadPoolExecutor(2) as executor:list(executor.map(setup,sys.argv[1:] or ["aarch64","x86_64"]))
