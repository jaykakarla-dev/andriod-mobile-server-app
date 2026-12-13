$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $PSScriptRoot
$env:JAVA_HOME = "$env:ProgramFiles\Android\Android Studio\jbr"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
$classes = Join-Path $root 'work\jvm-tests'
New-Item -ItemType Directory -Force -Path $classes | Out-Null
Push-Location $PSScriptRoot
try {
    & .\gradlew.bat --offline --console=plain :app:compileDebugJavaWithJavac
    if ($LASTEXITCODE) { throw "Compile the debug app online once to populate Gradle's cache." }
    $android = "$env:ANDROID_HOME\platforms\android-35\android.jar"
    $app = "$PSScriptRoot\app\build\intermediates\javac\debug\compileDebugJavaWithJavac\classes"
    $tests = Get-ChildItem -Path 'app\src\test\java\com\falconova\spark\*Test.java' -File
    if ($tests.Count -lt 6) { throw 'Regression suites missing' }
    & "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 -cp "$app;$android" -d $classes $tests.FullName
    if ($LASTEXITCODE) { throw 'Test compilation failed' }
    foreach ($test in $tests) {
        & "$env:JAVA_HOME\bin\java.exe" -cp "$classes;$app;$android" "com.falconova.spark.$($test.BaseName)"
        if ($LASTEXITCODE) { throw $test.BaseName }
    }
} finally {
    Pop-Location
}
