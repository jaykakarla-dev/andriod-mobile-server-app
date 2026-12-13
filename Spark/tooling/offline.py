"""Make a single, aligned APK containing the verified Ubuntu guest and its offline installer."""
from pathlib import Path
import hashlib, io, os, re, sys, zipfile, tarfile, json
from tempfile import TemporaryDirectory
base = Path(__file__).resolve().parents[1]
work = base.parent/'work'
sys.path.insert(0, str(work/'native/py'))
import pycdlib
bundle = work/'bundle'
image = work/'native/qa.img'
def digest(p):
    with p.open('rb') as f:
        return hashlib.file_digest(f,'sha256').hexdigest()
def require(ok, message):
    if not ok: raise ValueError(message)

# The deterministic, verified hybrid archive produced by fetch_images.py.
# Refresh together with its registry pins, installer and guest image list.
IMAGE_SET='7699cb4b8e4d4ac67074851fd6944cdc7e0df56f03b44dc260f0d827047cfb33'
IMAGES={'postgres:16':('postgres.tar','PostgreSQL'),
        'dokploy/dokploy:v0.31.12':('dokploy.tar','Dokploy'),
        'traefik:v3.8.0':('traefik.tar','Traefik')}

def write_json(out, name, obj):
    data=json.dumps(obj,sort_keys=True,separators=(',',':')).encode()
    info=tarfile.TarInfo(name)
    info.size=len(data)
    out.addfile(info, io.BytesIO(data))

def split_images(archive, directory):
    """Make independent Docker/OCI archives without repacking any layer."""
    outputs=[]
    layers={}
    with tarfile.open(archive,'r:') as tar:
        index=json.load(tar.extractfile('index.json'))
        manifests=json.load(tar.extractfile('manifest.json'))
        require([m['RepoTags'] for m in manifests]==[[tag] for tag in IMAGES], 'Unexpected images')
        for m,desc in zip(manifests,index['manifests'],strict=True):
            tag=m['RepoTags'][0]
            require(desc['annotations']['org.opencontainers.image.ref.name']==tag, 'Mismatched OCI tag')
            filename,title=IMAGES[tag]
            ids=json.load(tar.extractfile(m['Config']))['rootfs']['diff_ids']
            for n,digest_id in enumerate(ids,1):
                layers[digest_id.split(':')[1][:12]]=f'{title}  {n} of {len(ids)}'
            output=directory/filename
            manifest_blob='blobs/sha256/'+desc['digest'].removeprefix('sha256:')
            with tarfile.open(output,'w',format=tarfile.USTAR_FORMAT) as out:
                write_json(out,'index.json',{**index,'manifests':[desc]})
                write_json(out,'manifest.json',[m])
                for name in dict.fromkeys(['oci-layout',manifest_blob,m['Config'],*m['Layers']]):
                    with tar.extractfile(name) as data:
                        out.addfile(tar.getmember(name),data)
            outputs.append(output)
    return outputs,layers

def payload():
    debs=bundle/'debs'
    files=sorted(debs.glob('*.deb'))
    sums=debs/'SHA256SUMS'
    require(files and sums.is_file(), 'Missing debs')
    manifest={line.split()[1].removeprefix('./'):line.split()[0] for line in sums.read_text().splitlines() if line.strip()}
    require(manifest=={f.name:digest(f) for f in files}, 'Invalid package checksums')
    require(all(any(f.name==name+'.deb' for f in files) for name in ['docker-ce','docker-ce-cli','containerd.io']), 'Incomplete engine')
    archive=bundle/'images.tar'
    require(digest(archive)==IMAGE_SET,'Unexpected images.tar checksum')
    target=work/'sparkdata.iso'
    with TemporaryDirectory(prefix='split-',dir=work) as scratch:
        archives,layers=split_images(archive,Path(scratch))
        (work/'image-layers.json').write_text(json.dumps(layers),encoding='ascii')
        checks=(''.join(f'{digest(f)}  {f.name}\n' for f in archives)+digest(sums)+'  debs/SHA256SUMS\n').encode()
        if target.is_file() and (work/'offline-stamp').is_file() and (work/'offline-stamp').read_bytes()==checks:
            return target
        write_iso(target,files,sums,archives,checks)
    (work/'offline-stamp').write_bytes(checks)
    return target

def write_iso(target,files,sums,archives,checks):
    disc=pycdlib.PyCdlib()
    disc.new(vol_ident='SPARKDATA',interchange_level=3,rock_ridge='1.09')
    disc.add_directory(iso_path='/DEBS',rr_name='debs')
    for i,f in enumerate(files):
        require(re.fullmatch(r'[A-Za-z0-9._+%:~=-]+',f.name), 'Unexpected filename')
        disc.add_file(str(f),iso_path=f'/DEBS/P{i:04d}.DEB;1',rr_name=f.name)
    disc.add_file(str(sums),iso_path='/DEBS/SHA256SUMS.;1',rr_name=sums.name)
    for archive in archives:
        disc.add_file(str(archive),iso_path='/'+archive.name.upper()+';1',rr_name=archive.name)
    disc.add_fp(io.BytesIO(checks),len(checks),iso_path='/SHA256SUMS.;1',rr_name='SHA256SUMS')
    disc.write(str(target.with_suffix('.part')))
    disc.close()
    target.with_suffix('.part').replace(target)
if __name__=='__main__':
    require(digest(image)=='7796da5675bf13d2a9b7308b51b655433c4d405b5740994c75bab60ecb72b200','Wrong Ubuntu base')
    disk=payload()
    if '--prepare' in sys.argv: print('Verified', disk.stat().st_size); sys.exit()
    with zipfile.ZipFile(base/'app/build/outputs/apk/release/app-release.apk') as source, zipfile.ZipFile(work/'spark-unsigned.apk','w',allowZip64=False) as target:
        for item in source.infolist():
            if re.fullmatch('META-INF/(MANIFEST.MF|[^/]+[.](SF|RSA|DSA|EC))',item.filename): continue
            target.writestr(item,source.read(item))
        target.write(image,'assets/offline/ubuntu.img',compress_type=zipfile.ZIP_STORED)
        target.write(disk,'assets/offline/server.iso',compress_type=zipfile.ZIP_STORED)
        target.write(work/'image-layers.json','assets/offline/layers.json')
        target.writestr('assets/offline/version.txt','1\n')
