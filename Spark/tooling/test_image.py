import hashlib,requests
from pathlib import Path
file=Path(__file__).resolve().parents[2]/'work/native/qa.img'
url='https://cloud-images.ubuntu.com/minimal/releases/noble/release-20261211/ubuntu-24.04-minimal-cloudimg-arm64.img'
file.parent.mkdir(parents=True,exist_ok=True)
if not file.exists():
 with requests.get(url,stream=True,timeout=60) as r:
  r.raise_for_status()
  with file.with_suffix('.part').open('wb') as f:
   for data in r.iter_content(1024*256):f.write(data)
 assert hashlib.file_digest(file.with_suffix('.part').open('rb'),'sha256').hexdigest()=='7796da5675bf13d2a9b7308b51b655433c4d405b5740994c75bab60ecb72b200'
 file.with_suffix('.part').rename(file)
with file.open('rb') as img:
 if hashlib.file_digest(img,'sha256').hexdigest()!='7796da5675bf13d2a9b7308b51b655433c4d405b5740994c75bab60ecb72b200':raise ValueError('Wrong Ubuntu image')
print('Verified Ubuntu base')
