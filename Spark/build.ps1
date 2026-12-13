$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$env:JAVA_HOME="$env:ProgramFiles\Android\Android Studio\jbr"
$env:ANDROID_HOME="$env:LOCALAPPDATA\Android\Sdk"
$gradle=Join-Path $PSScriptRoot 'gradlew.bat'
if (!(Test-Path -LiteralPath $gradle)) { throw 'Missing Gradle wrapper' }
New-Item -ItemType Directory -Path "$PSScriptRoot/../outputs","$PSScriptRoot/../work" -Force | Out-Null
$dir="$HOME\.android\falconova-spark-pilot"
New-Item -ItemType Directory -Path $dir -Force | Out-Null
$env:SPARK_KEY="$dir\spark.p12"
$keytool="$env:JAVA_HOME\bin\keytool.exe"
if (!(Test-Path "$dir\pass.dpapi") -and !(Test-Path $env:SPARK_KEY)) {
    $v=New-Object byte[] 40
    [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($v)
    [Convert]::ToBase64String($v) | ConvertTo-SecureString -AsPlainText -Force | ConvertFrom-SecureString | Set-Content -LiteralPath "$dir\pass.dpapi"
}
$sec=Get-Content -LiteralPath "$dir\pass.dpapi" | ConvertTo-SecureString
$env:SPARK_PASS=[Net.NetworkCredential]::new('spark',$sec).Password
try {
 if (!(Test-Path $env:SPARK_KEY)) {
    & $keytool -genkeypair -keystore $env:SPARK_KEY -storepass:env SPARK_PASS -alias spark -keyalg RSA -keysize 3072 -validity 10000 -storetype PKCS12 -dname 'CN=Jay Kakarla, O=Falconova'
    if($LASTEXITCODE){throw 'Key creation failed'}
 }
 if (!(Test-Path "$dir\spark.der")) {
    & $keytool -exportcert -keystore $env:SPARK_KEY -storepass:env SPARK_PASS -alias spark -file "$dir\spark.der"
    if($LASTEXITCODE){throw 'Cert export failed'}
 }
 $env:SPARK_CERT=(Get-FileHash "$dir\spark.der" -Algorithm SHA256).Hash
 $bundle=($args.Count -eq 1 -and $args[0] -eq 'bundleLocal')
 if ($args.Count -gt 0 -and !$bundle) { & $gradle --offline --console=plain @args }
 else { & $gradle --offline --console=plain :app:assembleRelease }
 if ($LASTEXITCODE) { throw 'Build failed' }
 if ($bundle) {
   $bt="$env:ANDROID_HOME\build-tools\35.0.1"
   python tooling/offline.py
   if ($LASTEXITCODE) { throw 'Offline assets incomplete' }
   & "$bt\zipalign.exe" -f 4096 ..\work\spark-unsigned.apk ..\work\spark-aligned.apk
   if ($LASTEXITCODE) { throw 'Alignment failed' }
   & "$bt\apksigner.bat" sign --alignment-preserved true --ks $env:SPARK_KEY --ks-key-alias spark --ks-pass env:SPARK_PASS --v4-signing-enabled false --out ..\work\Spark-Offline.apk ..\work\spark-aligned.apk
   if ($LASTEXITCODE) { throw 'Signing failed' }
   & "$bt\zipalign.exe" -c 4096 ..\work\Spark-Offline.apk
   if ($LASTEXITCODE) { throw 'Signed payload misaligned' }
   & "$bt\apksigner.bat" verify --verbose --print-certs ..\work\Spark-Offline.apk
   if ($LASTEXITCODE) { throw 'Verification failed' }
   Copy-Item -LiteralPath ..\work\Spark-Offline.apk -Destination ..\outputs\Spark-Offline.apk
 }
} finally { Remove-Item Env:SPARK_PASS -ErrorAction SilentlyContinue }
