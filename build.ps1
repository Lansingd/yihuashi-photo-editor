param(
    [string]$AndroidSdk = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }),
    [string]$BuildToolsDirectory,
    [string]$PlatformJar,
    [string]$JdkDirectory = $env:JAVA_HOME,
    [string]$OutputDirectory = (Join-Path $PSScriptRoot 'build'),
    [string]$SigningKeyStore
)

$ErrorActionPreference = 'Stop'
if (!$AndroidSdk -and (!$BuildToolsDirectory -or !$PlatformJar)) {
    throw 'Set ANDROID_HOME or provide the build tools directory and platform JAR.'
}
if (!$BuildToolsDirectory) { $BuildToolsDirectory = Join-Path $AndroidSdk 'build-tools/35.0.0' }
if (!$PlatformJar) { $PlatformJar = Join-Path $AndroidSdk 'platforms/android-35/android.jar' }
if (!$JdkDirectory) { throw 'Set JAVA_HOME to your JDK installation.' }
$sdk = (Resolve-Path -LiteralPath $BuildToolsDirectory).Path
$platform = (Resolve-Path -LiteralPath $PlatformJar).Path
$java = (Resolve-Path -LiteralPath (Join-Path $JdkDirectory 'bin')).Path
$build = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDirectory)
New-Item -Force -ItemType Directory "$build/classes","$build/dex","$build/generated" | Out-Null

& "$sdk/aapt2.exe" compile --dir "$PSScriptRoot/res" -o "$build/res.zip"
if ($LASTEXITCODE) { throw 'Resource compilation failed' }
& "$sdk/aapt2.exe" link --manifest "$PSScriptRoot/AndroidManifest.xml" -I $platform --java "$build/generated" -o "$build/base.apk" "$build/res.zip"
if ($LASTEXITCODE) { throw 'Resource linking failed' }
$sources = (Get-ChildItem -LiteralPath "$PSScriptRoot/src" -Filter '*.java' -File).FullName
& "$java/javac.exe" --release 11 -encoding UTF-8 -classpath $platform -d "$build/classes" "$build/generated/com/yihuashi/pic/R.java" @sources
if ($LASTEXITCODE) { throw 'Java compilation failed' }
& "$java/jar.exe" --create --file "$build/classes.jar" -C "$build/classes" .
if ($LASTEXITCODE) { throw 'Unable to package Java classes' }
& "$java/java.exe" -cp "$sdk/lib/d8.jar" com.android.tools.r8.D8 --min-api 29 --lib $platform --output "$build/dex" "$build/classes.jar"
if ($LASTEXITCODE) { throw 'DEX compilation failed' }
& "$java/jar.exe" --update --file "$build/base.apk" -C "$build/dex" classes.dex -C $PSScriptRoot assets
if ($LASTEXITCODE) { throw 'Unable to package DEX' }
& "$sdk/zipalign.exe" -f -P 16 4 "$build/base.apk" "$build/aligned.apk"
if ($LASTEXITCODE) { throw 'APK alignment failed' }
$package = "$build/studio-lite.apk"
if ($SigningKeyStore) {
    if (!$env:STUDIO_SIGNING_PASSWORD) { throw 'Set STUDIO_SIGNING_PASSWORD to sign the APK.' }
    & "$java/java.exe" -jar "$sdk/lib/apksigner.jar" sign --v4-signing-enabled false --ks $SigningKeyStore --ks-pass env:STUDIO_SIGNING_PASSWORD --out $package "$build/aligned.apk"
    if ($LASTEXITCODE) { throw 'APK signing failed' }
    & "$java/java.exe" -jar "$sdk/lib/apksigner.jar" verify $package
    if ($LASTEXITCODE) { throw 'APK verification failed' }
} else {
    Copy-Item -LiteralPath "$build/aligned.apk" -Destination $package -Force
}
$permissions = & "$sdk/aapt.exe" dump permissions $package
if ($LASTEXITCODE -or !$permissions -or $permissions -match 'uses-permission') { throw 'Unexpected APK permissions' }
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apk = [IO.Compression.ZipFile]::OpenRead($package)
try {
    if ($null -eq $apk.GetEntry('assets/COPYRIGHT.txt')) { throw 'Missing copyright notice' }
    foreach ($font in Get-ChildItem -File "$PSScriptRoot/assets/fonts") {
        $entry = $apk.GetEntry("assets/fonts/$($font.Name)")
        if ($null -eq $entry -or $entry.Length -ne $font.Length) { throw "Missing $($font.Name)" }
    }
} finally {
    $apk.Dispose()
}
Get-Item -LiteralPath $package | Select-Object Name,Length
