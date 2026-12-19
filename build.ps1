param(
    [string]$SdkRoot = $env:ANDROID_HOME,
    [string]$JdkRoot = $env:JAVA_HOME
)

$ErrorActionPreference = 'Stop'
if (-not $SdkRoot) { $SdkRoot = $env:ANDROID_SDK_ROOT }
if (-not $SdkRoot) { $SdkRoot = Join-Path $env:LOCALAPPDATA 'Android/Sdk' }
if (-not $JdkRoot) {
    $javac = Get-Command javac.exe -ErrorAction SilentlyContinue
    if ($javac) { $JdkRoot = Split-Path (Split-Path $javac.Source -Parent) -Parent }
}
if (-not $JdkRoot -or -not (Test-Path -LiteralPath (Join-Path $JdkRoot 'bin/javac.exe'))) {
    throw 'A JDK is required. Pass -JdkRoot with the path to a JDK 17 installation.'
}

$androidJar = Join-Path $SdkRoot 'platforms/android-34/android.jar'
$tools = Join-Path $SdkRoot 'build-tools/34.0.0'
if (-not (Test-Path -LiteralPath $androidJar) -or -not (Test-Path -LiteralPath (Join-Path $tools 'aapt2.exe'))) {
    throw 'Install Android SDK Platform 34 and Build-Tools 34.0.0, then pass -SdkRoot if needed.'
}

function Invoke-BuildTool([string]$Tool, [string[]]$Arguments) {
    & $Tool @Arguments
    if ($LASTEXITCODE -ne 0) { throw "$(Split-Path $Tool -Leaf) failed with exit code $LASTEXITCODE." }
}

$env:JAVA_HOME = $JdkRoot
$app = Join-Path $PSScriptRoot 'app/src/main'
$build = Join-Path $PSScriptRoot 'build'
$dependencies = Join-Path $build 'dependencies'
$zxing = Join-Path $dependencies 'zxing-core-3.5.3.jar'
$zxingHash = '8D8064C1636FDAEF7189DD9055C7D59950A8940A12F2293956446EC3C109FD82'
if (-not (Test-Path -LiteralPath $zxing)) {
    New-Item -ItemType Directory -Path $dependencies -Force | Out-Null
    Invoke-WebRequest -UseBasicParsing -Uri 'https://repo.maven.apache.org/maven2/com/google/zxing/core/3.5.3/core-3.5.3.jar' -OutFile $zxing
}
if ((Get-FileHash -LiteralPath $zxing -Algorithm SHA256).Hash -ne $zxingHash) {
    throw "ZXing checksum mismatch. Delete $zxing and retry the build."
}
$work = Join-Path $build ('work-' + [Guid]::NewGuid().ToString('N'))
$classes = Join-Path $work 'classes'
$generated = Join-Path $work 'generated'
$dex = Join-Path $work 'dex'
$resources = Join-Path $work 'resources.zip'
$manifest = Join-Path $app 'AndroidManifest.xml'
$unsigned = Join-Path $work 'unsigned.apk'
$aligned = Join-Path $work 'aligned.apk'
$classesJar = Join-Path $work 'classes.jar'
$localAndroidJar = Join-Path $work 'android.jar'
$signed = Join-Path $work 'signed.apk'
$keystore = Join-Path $build 'hotspot-cast-debug.keystore'
$apk = Join-Path $build 'hotspot-cast.apk'
New-Item -ItemType Directory -Path $classes, $dex -Force | Out-Null

try {
    Copy-Item -LiteralPath $androidJar -Destination $localAndroidJar
    $javaSources = @(Get-ChildItem -LiteralPath (Join-Path $app 'java') -Filter '*.java' -Recurse | ForEach-Object FullName)
    Invoke-BuildTool (Join-Path $tools 'aapt2.exe') @('compile', '--dir', (Join-Path $app 'res'), '-o', $resources)
    Invoke-BuildTool (Join-Path $tools 'aapt2.exe') @('link', '--manifest', $manifest, '-I', $androidJar, '--java', $generated, '-A', (Join-Path $app 'assets'), '-o', $unsigned, $resources)
    $javaSources += @(Get-ChildItem -LiteralPath $generated -Filter '*.java' -Recurse | ForEach-Object FullName)
    Invoke-BuildTool (Join-Path $JdkRoot 'bin/javac.exe') (@('-encoding', 'UTF-8', '--release', '8', '-classpath', "$localAndroidJar;$zxing", '-d', $classes) + $javaSources)
    Invoke-BuildTool (Join-Path $JdkRoot 'bin/jar.exe') @('cf', $classesJar, '-C', $classes, '.')
    Invoke-BuildTool (Join-Path $tools 'd8.bat') @('--min-api', '23', '--lib', $localAndroidJar, '--output', $dex, $classesJar, $zxing)
    Invoke-BuildTool (Join-Path $JdkRoot 'bin/jar.exe') @('uf', $unsigned, '-C', $dex, 'classes.dex')
    Invoke-BuildTool (Join-Path $tools 'zipalign.exe') @('-f', '4', $unsigned, $aligned)

    if (-not (Test-Path -LiteralPath $keystore)) {
        Invoke-BuildTool (Join-Path $JdkRoot 'bin/keytool.exe') @('-genkeypair', '-keystore', $keystore,
            '-storepass', 'android', '-keypass', 'android', '-alias', 'androiddebugkey',
            '-dname', 'CN=Hotspot Cast Debug', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000')
    }
    Invoke-BuildTool (Join-Path $tools 'apksigner.bat') @('sign', '--ks', $keystore, '--ks-pass', 'pass:android',
        '--key-pass', 'pass:android', '--v4-signing-enabled', 'false', '--out', $signed, $aligned)
    Invoke-BuildTool (Join-Path $tools 'apksigner.bat') @('verify', $signed)
    Copy-Item -LiteralPath $signed -Destination $apk -Force
    Write-Output $apk
} finally {
    $workPath = (Resolve-Path -LiteralPath $work).ProviderPath
    $buildPath = (Resolve-Path -LiteralPath $build).ProviderPath
    if ([IO.Path]::GetDirectoryName($workPath) -eq $buildPath -and (Split-Path $workPath -Leaf) -match '^work-[a-f0-9]{32}$') {
        Remove-Item -LiteralPath $workPath -Recurse -Force
    }
}
