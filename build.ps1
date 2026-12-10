param(
    [string]$AndroidSdk = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }),
    [string]$BuildToolsDirectory,
    [string]$PlatformJar,
    [string]$JdkDirectory = $env:JAVA_HOME,
    [string]$OutputDirectory = (Join-Path $PSScriptRoot 'build'),
    [string]$SigningKeyStore,
    [string]$BundletoolJar
)

$ErrorActionPreference = 'Stop'
if (!$AndroidSdk -and (!$BuildToolsDirectory -or !$PlatformJar)) {
    throw 'Set ANDROID_HOME or provide the build tools directory and platform JAR.'
}
if (!$BuildToolsDirectory) { $BuildToolsDirectory = Join-Path $AndroidSdk 'build-tools/36.0.0' }
if (!$PlatformJar) { $PlatformJar = Join-Path $AndroidSdk 'platforms/android-36/android.jar' }
if (!$JdkDirectory) { throw 'Set JAVA_HOME to your JDK installation.' }
$sdk = (Resolve-Path -LiteralPath $BuildToolsDirectory).Path
$platform = (Resolve-Path -LiteralPath $PlatformJar).Path
$java = (Resolve-Path -LiteralPath (Join-Path $JdkDirectory 'bin')).Path
$build = $ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($OutputDirectory)
if ($SigningKeyStore) {
    $SigningKeyStore = (Resolve-Path -LiteralPath $SigningKeyStore).Path
    if (!$env:STUDIO_SIGNING_PASSWORD) { throw 'Set STUDIO_SIGNING_PASSWORD to sign the package.' }
}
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
    & "$java/java.exe" -jar "$sdk/lib/apksigner.jar" sign --v4-signing-enabled false --ks $SigningKeyStore --ks-pass env:STUDIO_SIGNING_PASSWORD --out $package "$build/aligned.apk"
    if ($LASTEXITCODE) { throw 'APK signing failed' }
    & "$java/java.exe" -jar "$sdk/lib/apksigner.jar" verify $package
    if ($LASTEXITCODE) { throw 'APK verification failed' }
} else {
    Copy-Item -LiteralPath "$build/aligned.apk" -Destination $package -Force
}
$permissions = & "$sdk/aapt.exe" dump permissions $package
$usesPermissions = @($permissions | Where-Object { $_ -match '^uses-permission' } | Sort-Object)
$expectedPermissions = @("uses-permission: name='android.permission.INTERNET'",
    "uses-permission: name='android.permission.REQUEST_INSTALL_PACKAGES'")
if ($LASTEXITCODE -or ($usesPermissions -join '|') -ne ($expectedPermissions -join '|')) {
    throw 'APK permissions differ from the in-app update requirements'
}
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

if ($BundletoolJar) {
    $bundletool = (Resolve-Path -LiteralPath $BundletoolJar).Path
    & "$sdk/aapt2.exe" convert --output-format proto -o "$build/proto.apk" "$build/base.apk"
    if ($LASTEXITCODE) { throw 'Protobuf resource conversion failed' }
    $module = "$build/base-module.zip"
    $proto = [IO.Compression.ZipFile]::OpenRead("$build/proto.apk")
    try {
        $zip = [IO.Compression.ZipArchive]::new([IO.File]::Create($module), [IO.Compression.ZipArchiveMode]::Create)
        try {
            foreach ($entry in $proto.Entries) {
                $name = $entry.FullName
                if (!$entry.Name) { continue }
                if ($name -eq 'AndroidManifest.xml') { $name = "manifest/$name" }
                elseif ($name -match '^classes(\d+)?\.dex$') { $name = "dex/$name" }
                elseif ($name -ne 'resources.pb' -and $name -notmatch '^(res|assets)/') { continue }
                $source = $entry.Open()
                try {
                    $destination = $zip.CreateEntry($name).Open()
                    try { $source.CopyTo($destination) } finally { $destination.Dispose() }
                } finally { $source.Dispose() }
            }
        } finally { $zip.Dispose() }
    } finally { $proto.Dispose() }
    $bundle = "$build/studio-lite.aab"
    & "$java/java.exe" -jar $bundletool build-bundle "--modules=$module" "--output=$bundle" --overwrite
    if ($LASTEXITCODE) { throw 'App Bundle assembly failed' }
    & "$java/java.exe" -jar $bundletool validate "--bundle=$bundle"
    if ($LASTEXITCODE) { throw 'App Bundle validation failed' }
    if ($SigningKeyStore) {
        $aliases = & "$java/keytool.exe" '-J-Duser.language=en' -list -keystore $SigningKeyStore -storepass:env STUDIO_SIGNING_PASSWORD
        if ($LASTEXITCODE) { throw 'Cannot read signing alias' }
        $keys = @($aliases | Where-Object { $_ -match ',\s*PrivateKeyEntry,' })
        if ($keys.Count -ne 1) { throw 'The signing store must contain exactly one private key.' }
        $alias = ($keys[0] -split ',', 2)[0].Trim()
        & "$java/jarsigner.exe" -keystore $SigningKeyStore -storepass:env STUDIO_SIGNING_PASSWORD $bundle $alias
        if ($LASTEXITCODE) { throw 'App Bundle signing failed' }
        & "$java/jarsigner.exe" -verify $bundle
        if ($LASTEXITCODE) { throw 'App Bundle signature verification failed' }
    }
    Get-Item -LiteralPath $bundle | Select-Object Name,Length
}
