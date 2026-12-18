#Requires -Version 5.1
# Windows build. Explicit paths override ANDROID_SDK_ROOT / ANDROID_HOME / JAVA_HOME.
# Release signing uses an existing local keystore; passwords are passed by environment name only.
param(
    [string]$AndroidSdk = '',
    [string]$JavaDirectory = '',
    [string]$KeyStorePath = '',
    [string]$KeyAlias = '',
    [switch]$Release,
    [ValidateSet('github', 'google-play')][string]$DistributionChannel = 'github',
    [switch]$Bundle,
    # Optional path to the official bundletool jar. Falls back to MONITOR_BUNDLETOOL_JAR / BUNDLETOOL_JAR,
    # then bundletool*.jar next to this script or under ./tools. Without it, a hand-encoded BundleConfig.pb is used.
    [string]$BundletoolJar = '',
    [AllowEmptyString()][string]$XiaomiAppId = '',
    [ValidateSet('Unconfigured', 'Test', 'Production')][string]$XiaomiCertificateMode = 'Unconfigured'
)
$ErrorActionPreference = 'Stop'
$projectDirectory = $PSScriptRoot
$isWindowsHost = ([Environment]::OSVersion.Platform -eq [PlatformID]::Win32NT)
$exeSuffix = if ($isWindowsHost) { '.exe' } else { '' }
$batSuffix = if ($isWindowsHost) { '.bat' } else { '' }
$cpSep = [System.IO.Path]::PathSeparator
if ([string]::IsNullOrWhiteSpace($AndroidSdk)) {
    $AndroidSdk = if (-not [string]::IsNullOrWhiteSpace($env:ANDROID_SDK_ROOT)) { $env:ANDROID_SDK_ROOT } else { $env:ANDROID_HOME }
}
if ([string]::IsNullOrWhiteSpace($JavaDirectory)) { $JavaDirectory = $env:JAVA_HOME }
if ([string]::IsNullOrWhiteSpace($AndroidSdk)) { throw 'Set ANDROID_SDK_ROOT / ANDROID_HOME or pass -AndroidSdk.' }
if ([string]::IsNullOrWhiteSpace($JavaDirectory)) { throw 'Set JAVA_HOME to a JDK or pass -JavaDirectory.' }

function Assert-ReleaseManifest([string]$ManifestPath) {
    try {
        [xml]$releaseManifest = Get-Content -LiteralPath $ManifestPath -Encoding UTF8 -Raw
        $releaseApplication = $releaseManifest.SelectSingleNode('/manifest/application')
        if ($null -eq $releaseApplication -or
            $releaseApplication.GetAttribute('debuggable', 'http://schemas.android.com/apk/res/android') -cne 'false') {
            throw 'Invalid release manifest'
        }
    } catch {
        throw 'Release builds require an explicit android:debuggable="false" application manifest.'
    }
}
if ($Release) { Assert-ReleaseManifest (Join-Path $projectDirectory 'AndroidManifest.xml') }

# Missing release credentials must fail before generated files or development keys are created.
if ([string]::IsNullOrWhiteSpace($KeyStorePath)) { $KeyStorePath = $env:MONITOR_KEYSTORE }
if ([string]::IsNullOrWhiteSpace($KeyAlias)) { $KeyAlias = $env:MONITOR_KEY_ALIAS }
$externalSigning = -not [string]::IsNullOrWhiteSpace($KeyStorePath)
if ($Release -and -not $externalSigning) { throw 'Release signing requires -KeyStorePath or MONITOR_KEYSTORE; development signing is never a release fallback.' }
if ($externalSigning) {
    if ([string]::IsNullOrWhiteSpace($KeyAlias)) { throw 'External signing requires -KeyAlias or MONITOR_KEY_ALIAS.' }
    if ([string]::IsNullOrEmpty($env:MONITOR_KEYSTORE_PASSWORD) -or [string]::IsNullOrEmpty($env:MONITOR_KEY_PASSWORD)) {
        throw 'External signing requires MONITOR_KEYSTORE_PASSWORD and MONITOR_KEY_PASSWORD in the process environment.'
    }
    if (-not (Test-Path -LiteralPath $KeyStorePath -PathType Leaf)) { throw 'The supplied signing keystore must already exist.' }
    $signingFile = (Resolve-Path -LiteralPath $KeyStorePath).ProviderPath
    $signingArguments = @('--ks', $signingFile, '--ks-key-alias', $KeyAlias,
                         '--ks-pass', 'env:MONITOR_KEYSTORE_PASSWORD', '--key-pass', 'env:MONITOR_KEY_PASSWORD')
} else {
    if (-not [string]::IsNullOrWhiteSpace($KeyAlias)) { throw 'A signing alias requires an existing -KeyStorePath or MONITOR_KEYSTORE.' }
    $signingFile = Join-Path $projectDirectory '.signing/debug.keystore'
    $signingArguments = @('--ks', $signingFile, '--ks-key-alias', 'androiddebugkey', '--ks-pass', 'pass:android', '--key-pass', 'pass:android')
}
. (Join-Path $projectDirectory 'xiaomi-build-config.ps1')
# Reject incomplete onboarding configuration before changing generated build outputs.
$null = Get-MonitorXiaomiConfiguration -AppId $XiaomiAppId -CertificateMode $XiaomiCertificateMode
$buildDirectory = Join-Path $projectDirectory 'build'
$toolsDirectory = Join-Path $AndroidSdk 'build-tools/36.1.0'
$platformJar = Join-Path $AndroidSdk 'platforms/android-36.1/android.jar'
$javaBin = Join-Path $JavaDirectory 'bin'
$javacExe = Join-Path $javaBin ("javac$exeSuffix")
$javaExe = Join-Path $javaBin ("java$exeSuffix")
$jarExe = Join-Path $javaBin ("jar$exeSuffix")
$keytoolExe = Join-Path $javaBin ("keytool$exeSuffix")
$jarsignerExe = Join-Path $javaBin ("jarsigner$exeSuffix")
foreach ($javaToolPath in @($javacExe, $javaExe, $jarExe, $keytoolExe, $jarsignerExe)) {
    if (-not (Test-Path -LiteralPath $javaToolPath -PathType Leaf)) { throw 'JavaDirectory / JAVA_HOME must point to a complete JDK.' }
}
$qrLibrary = Join-Path $projectDirectory 'vendor/zxing-3.5.3/core-3.5.3.jar'
$qrLibraryHash = '8D8064C1636FDAEF7189DD9055C7D59950A8940A12F2293956446EC3C109FD82'
if (-not (Test-Path -LiteralPath $qrLibrary) -or (Get-FileHash -LiteralPath $qrLibrary -Algorithm SHA256).Hash -ne $qrLibraryHash) { throw 'ZXing 3.5.3 library is missing or its pinned SHA256 differs.' }
if (-not (Test-Path -LiteralPath $platformJar)) { throw 'Android 36.1 platform is required.' }
$aapt2Exe = Join-Path $toolsDirectory ("aapt2$exeSuffix")
$zipalignExe = Join-Path $toolsDirectory ("zipalign$exeSuffix")
$d8Cmd = Join-Path $toolsDirectory ("d8$batSuffix")
$apksignerCmd = Join-Path $toolsDirectory ("apksigner$batSuffix")
if (-not (Test-Path -LiteralPath $aapt2Exe)) { throw 'Android Build Tools 36.1.0 is required.' }
$env:JAVA_HOME = $JavaDirectory
function Run-Checked([string]$Executable, [string[]]$Arguments) {
    & $Executable @Arguments
    if ($LASTEXITCODE -ne 0) { throw "Build step failed: $Executable (exit $LASTEXITCODE)" }
}
# Never package obsolete classes after a screen or anonymous class is removed.
# Clear only these generated directories; retain APK history, signing material and assets.
$generatedBuildRoot = [System.IO.Path]::GetFullPath($buildDirectory).TrimEnd([System.IO.Path]::DirectorySeparatorChar, [System.IO.Path]::AltDirectorySeparatorChar)
if (Test-Path -LiteralPath $generatedBuildRoot) {
    $generatedRootItem = Get-Item -LiteralPath $generatedBuildRoot -Force
    if (($generatedRootItem.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Build directory must not be a reparse point.' }
    $resolvedBuildRoot = (Resolve-Path -LiteralPath $generatedBuildRoot).ProviderPath.TrimEnd([System.IO.Path]::DirectorySeparatorChar, [System.IO.Path]::AltDirectorySeparatorChar)
    if (-not $resolvedBuildRoot.Equals($generatedBuildRoot, [System.StringComparison]::OrdinalIgnoreCase)) { throw 'Unexpected resolved build directory.' }
    foreach ($generatedName in @('classes', 'generated', 'dex')) {
        $generatedTarget = [System.IO.Path]::GetFullPath((Join-Path $generatedBuildRoot $generatedName))
        if (-not $generatedTarget.StartsWith($generatedBuildRoot + [System.IO.Path]::DirectorySeparatorChar, [System.StringComparison]::OrdinalIgnoreCase)) { throw 'Generated cleanup target is outside the build directory.' }
        if (-not (Test-Path -LiteralPath $generatedTarget)) { continue }
        $generatedItem = Get-Item -LiteralPath $generatedTarget -Force
        if (-not $generatedItem.PSIsContainer -or ($generatedItem.Attributes -band [System.IO.FileAttributes]::ReparsePoint) -ne 0) { throw 'Generated cleanup target must be a normal directory.' }
        $resolvedGeneratedTarget = (Resolve-Path -LiteralPath $generatedTarget).ProviderPath
        if (-not $resolvedGeneratedTarget.Equals($generatedTarget, [System.StringComparison]::OrdinalIgnoreCase) -or -not $resolvedGeneratedTarget.StartsWith($resolvedBuildRoot + [System.IO.Path]::DirectorySeparatorChar, [System.StringComparison]::OrdinalIgnoreCase)) { throw 'Unexpected resolved generated cleanup target.' }
        Remove-Item -LiteralPath $resolvedGeneratedTarget -Recurse -Force
    }
}
foreach ($relative in @('build', 'build/compiled', 'build/generated', 'build/classes', 'build/dex', 'build/policy-tests', 'build/notification-tests')) {
    New-Item -ItemType Directory -Force -Path (Join-Path $projectDirectory $relative) | Out-Null
}
Run-Checked $aapt2Exe @('compile', '--dir', (Join-Path $projectDirectory 'res'), '-o', (Join-Path $buildDirectory 'resources.zip'))
$buildInputs = New-MonitorBuildInputs -SourceManifest (Join-Path $projectDirectory 'AndroidManifest.xml') -OutputDirectory (Join-Path $buildDirectory 'generated/xiaomi') -XiaomiAppId $XiaomiAppId -XiaomiCertificateMode $XiaomiCertificateMode -DistributionChannel $DistributionChannel
if ($Release) { Assert-ReleaseManifest $buildInputs.ManifestPath }
if ($DistributionChannel -eq 'google-play') {
    $playManifestText = Get-Content -LiteralPath $buildInputs.ManifestPath -Encoding UTF8 -Raw
    foreach ($forbidden in @('REQUEST_INSTALL_PACKAGES', 'BIND_NOTIFICATION_LISTENER_SERVICE', 'package-archive', 'NativeUpdateActivity', 'UpdateInstallProvider')) {
        if ($playManifestText.Contains($forbidden)) {
            throw "Google Play manifest compliance check failed: forbidden token '$forbidden' remained in manifest."
        }
    }
}
$linkArguments = @('link', '-o', (Join-Path $buildDirectory 'base.apk'), '-I', $platformJar, '--manifest', $buildInputs.ManifestPath, '--java', (Join-Path $buildDirectory 'generated'), '--min-sdk-version', '26', '--target-sdk-version', '36', (Join-Path $buildDirectory 'resources.zip'))
if ($buildInputs.XiaomiConfigured) {
    $xiaomiResources = Join-Path $buildDirectory 'xiaomi-resources.zip'
    Run-Checked $aapt2Exe @('compile', '--dir', $buildInputs.ResourceDirectory, '-o', $xiaomiResources)
    $linkArguments += $xiaomiResources
}
if (Test-Path -LiteralPath (Join-Path $projectDirectory 'assets')) { $linkArguments += @('-A', (Join-Path $projectDirectory 'assets')) }
Run-Checked $aapt2Exe $linkArguments
$playExcludedFiles = @(
    'NativeUpdateActivity.java',
    'UpdateInstallProvider.java',
    'UpdateClient.java',
    'UpdatePackage.java',
    'UpdatePolicy.java',
    'UpdateRecoveryPolicy.java',
    'UpdateRetryPolicy.java',
    'TrackingRemovalListener.java',
    'NotificationListenerBridge.java',
    'NotificationListenerSettings.java'
)
if ($DistributionChannel -eq 'google-play') {
    $genLiveDir = Join-Path $buildDirectory 'generated/com/agentmonitor/live'
    New-Item -ItemType Directory -Force -Path $genLiveDir | Out-Null
    [System.IO.File]::WriteAllText((Join-Path $genLiveDir 'NotificationListenerBridge.java'), @'
package com.agentmonitor.live;
import android.app.NotificationManager;
import android.content.Context;
final class NotificationListenerBridge {
    private NotificationListenerBridge() { }
    static long connectionGeneration() { return 0L; }
    static boolean isReady(Context context, NotificationManager manager) { return false; }
    static boolean isCancelAllReason(int reason) { return false; }
}
'@, (New-Object System.Text.UTF8Encoding($false)))
    [System.IO.File]::WriteAllText((Join-Path $genLiveDir 'NotificationListenerSettings.java'), @'
package com.agentmonitor.live;
import android.app.Activity;
final class NotificationListenerSettings {
    private NotificationListenerSettings() { }
    static void open(Activity activity, Runnable onUnavailable) { }
}
'@, (New-Object System.Text.UTF8Encoding($false)))
}
$sources = @(Get-ChildItem -LiteralPath (Join-Path $projectDirectory 'src'), (Join-Path $buildDirectory 'generated') -Filter '*.java' -Recurse -File | Where-Object {
    $DistributionChannel -ne 'google-play' -or ($_.DirectoryName.StartsWith((Join-Path $buildDirectory 'generated'), [System.StringComparison]::OrdinalIgnoreCase)) -or ($_.Name -notin $playExcludedFiles)
} | ForEach-Object { $_.FullName })
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-classpath', "${platformJar}${cpSep}$qrLibrary", '-d', (Join-Path $buildDirectory 'classes')) + $sources)
Run-Checked $jarExe @('cf', (Join-Path $buildDirectory 'classes.jar'), '-C', (Join-Path $buildDirectory 'classes'), '.')
Run-Checked $d8Cmd @('--lib', $platformJar, '--min-api', '26', '--output', (Join-Path $buildDirectory 'dex'), (Join-Path $buildDirectory 'classes.jar'), $qrLibrary)
if ($DistributionChannel -eq 'google-play') {
    $dexText = [System.Text.Encoding]::ASCII.GetString([System.IO.File]::ReadAllBytes((Join-Path $buildDirectory 'dex/classes.dex')))
    foreach ($forbiddenDex in @(
        'application/vnd.android.package-archive',
        'REQUEST_INSTALL_PACKAGES',
        'ACTION_MANAGE_UNKNOWN_APP_SOURCES',
        'NotificationListenerService',
        'TrackingRemovalListener',
        'ACTION_NOTIFICATION_LISTENER',
        'isNotificationListenerAccessGranted'
    )) {
        if ($dexText.Contains($forbiddenDex)) {
            throw "Google Play DEX compliance check failed: '$forbiddenDex' found in classes.dex."
        }
    }
    Write-Output 'Google Play compliance: zero self-updater or NotificationListener tokens in manifest and DEX'
}
Copy-Item -LiteralPath (Join-Path $buildDirectory 'base.apk') -Destination (Join-Path $buildDirectory 'unsigned.apk') -Force
# Windows aapt2 may write backslashes in asset ZIP entry names. Normalize archive names FIRST
# before jar.exe adds classes.dex so PowerShell 5.1 (.NET Framework) never strips classes.dex's
# data descriptor while leaving GPBF bit 3 set, and leaves resources.arsc ZIP_STORED untouched.
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$archive = [System.IO.Compression.ZipFile]::Open((Join-Path $buildDirectory 'unsigned.apk'), [System.IO.Compression.ZipArchiveMode]::Update)
try {
    foreach ($entry in @($archive.Entries)) {
        if (-not $entry.FullName.Contains('\')) { continue }
        $canonicalName = $entry.FullName.Replace('\', '/')
        if ($null -ne $archive.GetEntry($canonicalName)) { throw "Duplicate archive entry after normalization: $canonicalName" }
        $replacement = $archive.CreateEntry($canonicalName, [System.IO.Compression.CompressionLevel]::Optimal)
        $inputStream = $entry.Open()
        $outputStream = $replacement.Open()
        try { $inputStream.CopyTo($outputStream) }
        finally { $inputStream.Dispose(); $outputStream.Dispose() }
        $entry.Delete()
    }
} finally { $archive.Dispose() }
Run-Checked $jarExe @('uf', (Join-Path $buildDirectory 'unsigned.apk'), '-C', (Join-Path $buildDirectory 'dex'), 'classes.dex')
Run-Checked $zipalignExe @('-f', '4', (Join-Path $buildDirectory 'unsigned.apk'), (Join-Path $buildDirectory 'aligned.apk'))
if (-not $externalSigning -and -not (Test-Path -LiteralPath $signingFile)) {
    New-Item -ItemType Directory -Force -Path (Split-Path -Parent $signingFile) | Out-Null
    Run-Checked $keytoolExe @('-genkeypair', '-keystore', $signingFile, '-storepass', 'android', '-keypass', 'android', '-alias', 'androiddebugkey', '-keyalg', 'RSA', '-keysize', '2048', '-validity', '3650', '-dname', 'CN=Monitor Local Test,O=Agent Monitor,C=CN')
}
$apk = Join-Path $buildDirectory ($(if ($DistributionChannel -eq 'google-play') { 'monitor-google-play.apk' } else { 'monitor-live-test.apk' }))
Run-Checked $apksignerCmd (@('sign') + $signingArguments + @('--out', $apk, (Join-Path $buildDirectory 'aligned.apk')))
Run-Checked $apksignerCmd @('verify', '--verbose', $apk)
if ($Bundle) {
    $protoApk = Join-Path $buildDirectory 'base_proto.apk'
    if (Test-Path -LiteralPath $protoApk) { Remove-Item -LiteralPath $protoApk -Force }
    $protoLinkArgs = @('link', '--proto-format', '-o', $protoApk, '-I', $platformJar, '--manifest', $buildInputs.ManifestPath, '--min-sdk-version', '26', '--target-sdk-version', '36', (Join-Path $buildDirectory 'resources.zip'))
    if ($buildInputs.XiaomiConfigured) { $protoLinkArgs += (Join-Path $buildDirectory 'xiaomi-resources.zip') }
    if (Test-Path -LiteralPath (Join-Path $projectDirectory 'assets')) { $protoLinkArgs += @('-A', (Join-Path $projectDirectory 'assets')) }
    Run-Checked $aapt2Exe $protoLinkArgs

    $aab = Join-Path $buildDirectory ($(if ($DistributionChannel -eq 'google-play') { 'monitor-google-play.aab' } else { 'monitor-bundle.aab' }))
    if (Test-Path -LiteralPath $aab) { Remove-Item -LiteralPath $aab -Force }
    $dexDirectory = Join-Path $buildDirectory 'dex'

    # Copies the aapt2 proto-format APK and the DEX files into bundle-module layout
    # (manifest/, resources.pb, res/, assets/, dex/, root/), prefixed with $Prefix ('' for a module zip, 'base/' inside an AAB).
    function Write-BundleModuleEntries([System.IO.Compression.ZipArchive]$Target, [string]$Prefix, [string]$ProtoApkPath, [string]$DexPath) {
        $protoArchive = [System.IO.Compression.ZipFile]::OpenRead($ProtoApkPath)
        try {
            foreach ($pEntry in $protoArchive.Entries) {
                $normName = $pEntry.FullName.Replace('\', '/')
                if ([string]::IsNullOrEmpty($normName) -or $normName.EndsWith('/')) { continue }
                $destName = if ($normName -eq 'AndroidManifest.xml') { 'manifest/AndroidManifest.xml' }
                            elseif ($normName -eq 'resources.pb') { 'resources.pb' }
                            elseif ($normName.StartsWith('res/') -or $normName.StartsWith('assets/')) { $normName }
                            else { 'root/' + $normName }
                $outEntry = $Target.CreateEntry($Prefix + $destName, [System.IO.Compression.CompressionLevel]::Optimal)
                $inS = $pEntry.Open()
                $outS = $outEntry.Open()
                try { $inS.CopyTo($outS) }
                finally { $inS.Dispose(); $outS.Dispose() }
            }
        } finally {
            $protoArchive.Dispose()
        }
        foreach ($dexFile in @(Get-ChildItem -LiteralPath $DexPath -Filter '*.dex' -File | Sort-Object Name)) {
            $dexEntry = $Target.CreateEntry($Prefix + 'dex/' + $dexFile.Name, [System.IO.Compression.CompressionLevel]::Optimal)
            $dexBytes = [System.IO.File]::ReadAllBytes($dexFile.FullName)
            $dexStream = $dexEntry.Open()
            try { $dexStream.Write($dexBytes, 0, $dexBytes.Length) }
            finally { $dexStream.Dispose() }
        }
    }

    # Prefer the official bundletool: -BundletoolJar, then MONITOR_BUNDLETOOL_JAR / BUNDLETOOL_JAR, then a local bundletool*.jar.
    if ([string]::IsNullOrWhiteSpace($BundletoolJar)) { $BundletoolJar = $env:MONITOR_BUNDLETOOL_JAR }
    if ([string]::IsNullOrWhiteSpace($BundletoolJar)) { $BundletoolJar = $env:BUNDLETOOL_JAR }
    if ([string]::IsNullOrWhiteSpace($BundletoolJar)) {
        $bundletoolCandidates = @(Get-ChildItem -LiteralPath $projectDirectory, (Join-Path $projectDirectory 'tools') -Filter 'bundletool*.jar' -File -ErrorAction SilentlyContinue | Sort-Object Name -Descending)
        if ($bundletoolCandidates.Count -gt 0) { $BundletoolJar = $bundletoolCandidates[0].FullName }
    }
    $useBundletool = -not [string]::IsNullOrWhiteSpace($BundletoolJar)
    if ($useBundletool) {
        if (-not (Test-Path -LiteralPath $BundletoolJar -PathType Leaf)) { throw "bundletool jar not found: $BundletoolJar" }
        $BundletoolJar = (Resolve-Path -LiteralPath $BundletoolJar).ProviderPath
        $moduleZip = Join-Path $buildDirectory 'base-module.zip'
        $bundleConfigJson = Join-Path $buildDirectory 'BundleConfig.json'
        if (Test-Path -LiteralPath $moduleZip) { Remove-Item -LiteralPath $moduleZip -Force }
        $moduleArchive = [System.IO.Compression.ZipFile]::Open($moduleZip, [System.IO.Compression.ZipArchiveMode]::Create)
        try { Write-BundleModuleEntries $moduleArchive '' $protoApk $dexDirectory }
        finally { $moduleArchive.Dispose() }
        # Same splits policy as the fallback: keep all 5 languages in base so in-app language switching works offline.
        $bundleConfigText = '{"optimizations":{"splitsConfig":{"splitDimension":[{"value":"ABI"},{"value":"SCREEN_DENSITY"},{"value":"LANGUAGE","negate":true}]}}}'
        [System.IO.File]::WriteAllText($bundleConfigJson, $bundleConfigText, (New-Object System.Text.UTF8Encoding($false)))
        Run-Checked $javaExe @('-jar', $BundletoolJar, 'build-bundle', "--modules=$moduleZip", "--output=$aab", "--config=$bundleConfigJson")
        Write-Output "AAB packaged with bundletool build-bundle: $BundletoolJar"
    } else {
        Write-Warning 'bundletool not found (-BundletoolJar / MONITOR_BUNDLETOOL_JAR / BUNDLETOOL_JAR); writing the hand-encoded BundleConfig.pb fallback.'
        # Spec-compliant android.bundle.BundleConfig protobuf:
        #   field 1 bundletool (0x0A len 8) -> Bundletool.version is FIELD 2 (tag 0x12; field 1 is reserved) = "1.17.2"
        #   field 2 optimizations (0x12 len 16) -> splits_config (0x0A len 14) -> split_dimension x3:
        #     ABI (value=1), SCREEN_DENSITY (value=2), LANGUAGE (value=3, negate=true) so all 5 languages remain in base.
        # Fix 2026-12-18: the version tag was 0x0A (reserved field 1), so bundletool/Play saw an empty bundletool version.
        [byte[]]$bundleConfigBytes = @(
            0x0A, 0x08, 0x12, 0x06, 0x31, 0x2E, 0x31, 0x37, 0x2E, 0x32,
            0x12, 0x10, 0x0A, 0x0E,
            0x0A, 0x02, 0x08, 0x01,
            0x0A, 0x02, 0x08, 0x02,
            0x0A, 0x04, 0x08, 0x03, 0x10, 0x01
        )
        $aabArchive = [System.IO.Compression.ZipFile]::Open($aab, [System.IO.Compression.ZipArchiveMode]::Create)
        try {
            $cfgEntry = $aabArchive.CreateEntry('BundleConfig.pb', [System.IO.Compression.CompressionLevel]::Optimal)
            $cfgStream = $cfgEntry.Open()
            try { $cfgStream.Write($bundleConfigBytes, 0, $bundleConfigBytes.Length) }
            finally { $cfgStream.Dispose() }
            Write-BundleModuleEntries $aabArchive 'base/' $protoApk $dexDirectory
        } finally {
            $aabArchive.Dispose()
        }
    }

    if ($externalSigning) {
        Run-Checked $jarsignerExe @('-keystore', $signingFile, '-storepass:env', 'MONITOR_KEYSTORE_PASSWORD', '-keypass:env', 'MONITOR_KEY_PASSWORD', '-sigalg', 'SHA256withRSA', '-digestalg', 'SHA-256', $aab, $KeyAlias)
    } else {
        Run-Checked $jarsignerExe @('-keystore', $signingFile, '-storepass', 'android', '-keypass', 'android', '-sigalg', 'SHA256withRSA', '-digestalg', 'SHA-256', $aab, 'androiddebugkey')
    }
    Run-Checked $jarsignerExe @('-verify', $aab)
    if ($useBundletool) { Run-Checked $javaExe @('-jar', $BundletoolJar, 'validate', "--bundle=$aab") }
    $aabCheck = [System.IO.Compression.ZipFile]::OpenRead($aab)
    try {
        foreach ($reqEntry in @('BundleConfig.pb', 'base/manifest/AndroidManifest.xml', 'base/resources.pb', 'base/dex/classes.dex', 'base/assets/fonts/MiSans-Regular.ttf', 'base/res/font/misans_regular.ttf', 'base/res/xml/locales_config.xml')) {
            if ($null -eq $aabCheck.GetEntry($reqEntry)) { throw "AAB is missing required entry: $reqEntry" }
        }
        if (@($aabCheck.Entries | Where-Object { $_.FullName.Contains('\') }).Count -gt 0) { throw 'AAB contains noncanonical backslash paths.' }
    } finally {
        $aabCheck.Dispose()
    }
    Write-Output "AAB: $aab"
}
$archive = [System.IO.Compression.ZipFile]::OpenRead($apk)
try {
    $fontEntry = $archive.GetEntry('assets/fonts/MiSans-Regular.ttf')
    if ($null -eq $fontEntry) { throw 'APK is missing the exact AssetManager font path.' }
    if (@($archive.Entries | Where-Object { $_.FullName.Contains('\') }).Count -gt 0) { throw 'APK contains noncanonical asset entry names.' }
    $fontStream = $fontEntry.Open()
    $fontHasher = [System.Security.Cryptography.SHA256]::Create()
    try { $embeddedFontHash = [BitConverter]::ToString($fontHasher.ComputeHash($fontStream)).Replace('-', '') }
    finally { $fontStream.Dispose(); $fontHasher.Dispose() }
    $originalFontHash = (Get-FileHash -LiteralPath (Join-Path $projectDirectory 'assets/fonts/MiSans-Regular.ttf') -Algorithm SHA256).Hash
    if ($embeddedFontHash -ne $originalFontHash) { throw 'APK font bytes differ from the original font asset.' }
    Write-Output 'APK font: exact slash-separated entry and original bytes verified'
    $wheelFontEntry = $archive.GetEntry('res/font/misans_regular.ttf')
    if ($null -eq $wheelFontEntry) { throw 'APK is missing the native wheel font resource.' }
    $wheelFontStream = $wheelFontEntry.Open()
    $wheelFontHasher = [System.Security.Cryptography.SHA256]::Create()
    try { $wheelFontHash = [BitConverter]::ToString($wheelFontHasher.ComputeHash($wheelFontStream)).Replace('-', '') }
    finally { $wheelFontStream.Dispose(); $wheelFontHasher.Dispose() }
    if ($wheelFontHash -ne $originalFontHash) { throw 'Native wheel font resource differs from the original MiSans asset.' }
    Write-Output 'Native wheel MiSans: original font resource bytes verified'
} finally { $archive.Dispose() }
Run-Checked $javacExe @('-encoding', 'UTF-8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/TrackingPolicy.java'), (Join-Path $projectDirectory 'tests/TrackingPolicyTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.TrackingPolicyTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/PairingGate.java'), (Join-Path $projectDirectory 'tests/PairingGateTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.PairingGateTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/DeviceBrand.java'), (Join-Path $projectDirectory 'tests/DeviceBrandTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.DeviceBrandTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-classpath', $platformJar, '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/XiaomiLiveCapabilities.java'), (Join-Path $projectDirectory 'tests/XiaomiLiveCapabilitiesTest.java'))
Run-Checked $javaExe @('-cp', "$(Join-Path $buildDirectory 'policy-tests')${cpSep}$platformJar", 'com.agentmonitor.live.XiaomiLiveCapabilitiesTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeWebPolicy.java'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativePairingStage.java'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/PairingGate.java'), (Join-Path $projectDirectory 'tests/NativeWebPolicyTest.java'), (Join-Path $projectDirectory 'tests/NativePairingStageTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.NativeWebPolicyTest')
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.NativePairingStageTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeWebPolicy.java'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/WebLoadPolicy.java'), (Join-Path $projectDirectory 'tests/WebLoadPolicyTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.WebLoadPolicyTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeWebPolicy.java'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeNavigationPolicy.java'), (Join-Path $projectDirectory 'tests/NativeNavigationPolicyTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.NativeNavigationPolicyTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NotificationRecoveryPolicy.java'), (Join-Path $projectDirectory 'tests/NotificationRecoveryPolicyTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.NotificationRecoveryPolicyTest')
# Compile the real notification/receiver implementation against offline recording stubs.
# These classes stay outside build/classes and therefore never enter the APK.
$notificationTestSources = @(Get-ChildItem -LiteralPath (Join-Path $projectDirectory 'tests/notification-stubs') -Filter '*.java' -Recurse -File | ForEach-Object { $_.FullName })
foreach ($source in @('TrackingService', 'MonitorWidgetBridge', 'TrackingRequestDiagnostics', 'TrackingRemovalListener', 'NotificationListenerBridge', 'NotificationRecoveryPolicy', 'StopReceiver', 'DismissReceiver', 'ApprovalActionReceiver', 'TrackingPolicy', 'NativeNavigationPolicy', 'NativeWebPolicy', 'NativeScreenPolicy', 'NativeListPresentation', 'NativeSessionControlPolicy', 'LivePresentation', 'LivePresentationPreferences', 'UsageAlertNotification', 'DeviceBrand', 'XiaomiLiveCapabilities', 'XiaomiLiveNotification')) {
    $notificationTestSources += Join-Path $projectDirectory "src/com/agentmonitor/live/$source.java"
}
$notificationTestSources += Join-Path $projectDirectory 'tests/TrackingNotificationTest.java'
$notificationTestSources += Join-Path $projectDirectory 'tests/LivePresentationTest.java'
$notificationTestSources += Join-Path $projectDirectory 'tests/UsageAlertNotificationTest.java'
$notificationTestSources += Join-Path $projectDirectory 'tests/XiaomiLiveNotificationTest.java'
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-d', (Join-Path $buildDirectory 'notification-tests')) + $notificationTestSources)
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'notification-tests'), 'com.agentmonitor.live.TrackingNotificationTest')
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'notification-tests'), 'com.agentmonitor.live.LivePresentationTest')
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'notification-tests'), 'com.agentmonitor.live.UsageAlertNotificationTest')
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'notification-tests'), 'com.agentmonitor.live.XiaomiLiveNotificationTest')
# Private diagnostics use an independent platform double; never package these classes.
$diagnosticsTestsDirectory = Join-Path $buildDirectory 'diagnostics-tests'
New-Item -ItemType Directory -Force -Path $diagnosticsTestsDirectory | Out-Null
$diagnosticsTestSources = @(Get-ChildItem -LiteralPath (Join-Path $projectDirectory 'tests/diagnostics-stubs') -Filter '*.java' -Recurse -File | ForEach-Object { $_.FullName })
foreach ($source in @('NotificationDiagnostics', 'XiaomiOnboarding')) {
    $diagnosticsTestSources += Join-Path $projectDirectory "src/com/agentmonitor/live/$source.java"
    $diagnosticsTestSources += Join-Path $projectDirectory "tests/$($source)Test.java"
}
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-d', $diagnosticsTestsDirectory) + $diagnosticsTestSources)
foreach ($test in @('NotificationDiagnosticsTest', 'XiaomiOnboardingTest')) {
    Run-Checked $javaExe @('-cp', $diagnosticsTestsDirectory, "com.agentmonitor.live.$test")
}
foreach ($policy in @('NativeUsageFormat', 'UsageAlertPolicy', 'NativeUsagePresentation', 'NativeUsageSelectionPolicy', 'LiveSettingsSections')) {
    Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-classpath', (Join-Path $buildDirectory 'policy-tests'), '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory "src/com/agentmonitor/live/$policy.java"), (Join-Path $projectDirectory "tests/$($policy)Test.java"))
    Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), "com.agentmonitor.live.$($policy)Test")
}
Write-Output "APK: $apk"
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-classpath', $qrLibrary, '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeQrDecoder.java'), (Join-Path $projectDirectory 'tests/NativeQrDecoderTest.java'))
Run-Checked $javaExe @('-cp', "$(Join-Path $buildDirectory 'policy-tests')${cpSep}$qrLibrary", 'com.agentmonitor.live.NativeQrDecoderTest')
Get-FileHash -LiteralPath $apk -Algorithm SHA256 | Select-Object Hash



# Native screens and request gates use production code; no test stubs enter the APK.
$apiTestsDirectory = Join-Path $buildDirectory 'native-api-tests'
$connectionTestsDirectory = Join-Path $buildDirectory 'connection-tests'
New-Item -ItemType Directory -Force -Path $apiTestsDirectory, $connectionTestsDirectory | Out-Null
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-classpath', $platformJar, '-d', $apiTestsDirectory, (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeWebPolicy.java'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeApi.java'), (Join-Path $projectDirectory 'tests/NativeApiRequestTest.java'))
Run-Checked $javaExe @('-cp', "${apiTestsDirectory}${cpSep}$platformJar", 'com.agentmonitor.live.NativeApiRequestTest')
# Exercise late result delivery against the production refresh state machine.
$resultTestsDirectory = Join-Path $buildDirectory 'result-tests'
New-Item -ItemType Directory -Force -Path $resultTestsDirectory | Out-Null
$resultTestClasspath = "$(Join-Path $buildDirectory 'classes')${cpSep}$platformJar"
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-classpath', $resultTestClasspath, '-d', $resultTestsDirectory, (Join-Path $projectDirectory 'tests/NativeTaskResultsRefreshTest.java'))
Run-Checked $javaExe @('-cp', "${resultTestsDirectory}${cpSep}$resultTestClasspath", 'com.agentmonitor.live.NativeTaskResultsRefreshTest')
# Reply presentation and bounded result previews are pure policies (RC37 overlay tests).
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeReplyPresentationPolicy.java'), (Join-Path $projectDirectory 'tests/NativeReplyPresentationPolicyTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.NativeReplyPresentationPolicyTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeResultPreview.java'))
# The test source uses String.repeat; production code above still compiles for Java 8.
Run-Checked $javacExe @('-encoding', 'UTF-8', '-classpath', (Join-Path $buildDirectory 'policy-tests'), '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'tests/NativeResultPreviewTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.NativeResultPreviewTest')
# Isolated recording stubs exercise the production JSON transport without any network.
$transportTestsDirectory = Join-Path $buildDirectory 'transport-tests'
New-Item -ItemType Directory -Force -Path $transportTestsDirectory | Out-Null
$transportTestSources = @(Get-ChildItem -LiteralPath (Join-Path $projectDirectory 'tests/transport-stubs') -Filter '*.java' -Recurse -File | ForEach-Object { $_.FullName })
foreach ($source in @('NativeWebPolicy', 'NativeApi')) { $transportTestSources += Join-Path $projectDirectory "src/com/agentmonitor/live/$source.java" }
$transportTestSources += Join-Path $projectDirectory 'tests/NativeApiTransportTest.java'
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-d', $transportTestsDirectory) + $transportTestSources)
Run-Checked $javaExe @('-cp', $transportTestsDirectory, 'com.agentmonitor.live.NativeApiTransportTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/TrackingRequestDiagnostics.java'), (Join-Path $projectDirectory 'tests/TrackingRequestDiagnosticsTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.TrackingRequestDiagnosticsTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeWebPolicy.java'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeScreenPolicy.java'), (Join-Path $projectDirectory 'tests/NativeScreenPolicyTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.NativeScreenPolicyTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', (Join-Path $buildDirectory 'policy-tests'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeWebPolicy.java'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeScreenPolicy.java'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeWorkbenchPolicy.java'), (Join-Path $projectDirectory 'tests/NativeWorkbenchPolicyTest.java'))
Run-Checked $javaExe @('-cp', (Join-Path $buildDirectory 'policy-tests'), 'com.agentmonitor.live.NativeWorkbenchPolicyTest')
# Local task search uses the real policies/model with synthetic JSON only; no Android or sockets.
$taskSearchTestsDirectory = Join-Path $buildDirectory 'task-search-tests'
New-Item -ItemType Directory -Force -Path $taskSearchTestsDirectory | Out-Null
$taskSearchSources = @()
foreach ($jsonSource in @('JSONObject', 'JSONArray')) { $taskSearchSources += Join-Path $projectDirectory "tests/notification-stubs/org/json/$jsonSource.java" }
foreach ($source in @('NativeWebPolicy', 'NativeScreenPolicy', 'NativeWorkbenchPolicy', 'NativeWorkbenchOverview', 'NativeSyncDiagnostics', 'NativeTaskSearchPolicy', 'NativeTaskListModel', 'NativeSearchPresentationPolicy', 'NativeListPresentation', 'NativeErrorPresentation', 'NativeSessionControlPolicy', 'NativeDevPreviewPolicy', 'NativeUsageAdvisorPolicy', 'NativeProjectGroupModel')) { $taskSearchSources += Join-Path $projectDirectory "src/com/agentmonitor/live/$source.java" }
foreach ($test in @('NativeWorkbenchOverviewTest', 'NativeSyncDiagnosticsTest', 'NativeTaskSearchPolicyTest', 'NativeTaskListModelTest', 'NativeSearchPresentationPolicyTest', 'NativePresentationTest', 'NativeSessionControlPolicyTest', 'NativeDevPreviewPolicyTest', 'NativeUsageAdvisorPolicyTest', 'NativeProjectGroupModelTest')) { $taskSearchSources += Join-Path $projectDirectory "tests/$test.java" }
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-d', $taskSearchTestsDirectory) + $taskSearchSources)
foreach ($test in @('NativeWorkbenchOverviewTest', 'NativeSyncDiagnosticsTest', 'NativeTaskSearchPolicyTest', 'NativeTaskListModelTest', 'NativeSearchPresentationPolicyTest', 'NativePresentationTest', 'NativeSessionControlPolicyTest', 'NativeDevPreviewPolicyTest', 'NativeUsageAdvisorPolicyTest', 'NativeProjectGroupModelTest')) { Run-Checked $javaExe @('-cp', $taskSearchTestsDirectory, "com.agentmonitor.live.$test") }
$connectionTestSources = @(Get-ChildItem -LiteralPath (Join-Path $projectDirectory 'tests/connection-stubs') -Filter '*.java' -Recurse -File | ForEach-Object { $_.FullName })
foreach ($source in @('PairingGate', 'NativeConnection')) { $connectionTestSources += Join-Path $projectDirectory "src/com/agentmonitor/live/$source.java" }
$connectionTestSources += Join-Path $projectDirectory 'tests/NativeConnectionTest.java'
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-d', $connectionTestsDirectory) + $connectionTestSources)
Run-Checked $javaExe @('-cp', $connectionTestsDirectory, 'com.agentmonitor.live.NativeConnectionTest')

# Content preview uses only synthetic data. Isolated doubles must never enter the APK.
$previewTestsDirectory = Join-Path $buildDirectory 'live-preview-tests'
New-Item -ItemType Directory -Force -Path $previewTestsDirectory | Out-Null
$previewTestSources = @(Get-ChildItem -LiteralPath (Join-Path $projectDirectory 'tests/live-preview-stubs') -Filter '*.java' -Recurse -File | ForEach-Object { $_.FullName })
foreach ($jsonSource in @('JSONObject', 'JSONArray')) { $previewTestSources += Join-Path $projectDirectory "tests/notification-stubs/org/json/$jsonSource.java" }
foreach ($previewSource in @('LivePresentation', 'LivePresentationPreferences', 'LivePreviewModel')) { $previewTestSources += Join-Path $projectDirectory "src/com/agentmonitor/live/$previewSource.java" }
$previewTestSources += Join-Path $projectDirectory 'tests/LivePreviewModelTest.java'
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-d', $previewTestsDirectory) + $previewTestSources)
Run-Checked $javaExe @('-cp', $previewTestsDirectory, 'com.agentmonitor.live.LivePreviewModelTest')

# Update URL/manifest policy is pure Java; these test classes never enter the APK.
$updateTestsDirectory = Join-Path $buildDirectory 'update-policy-tests'
New-Item -ItemType Directory -Force -Path $updateTestsDirectory | Out-Null
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', $updateTestsDirectory, (Join-Path $projectDirectory 'src/com/agentmonitor/live/UpdatePolicy.java'), (Join-Path $projectDirectory 'tests/UpdatePolicyTest.java'))
Run-Checked $javaExe @('-cp', $updateTestsDirectory, 'com.agentmonitor.live.UpdatePolicyTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', $updateTestsDirectory, (Join-Path $projectDirectory 'src/com/agentmonitor/live/UpdateRetryPolicy.java'), (Join-Path $projectDirectory 'tests/UpdateRetryPolicyTest.java'))
Run-Checked $javaExe @('-cp', $updateTestsDirectory, 'com.agentmonitor.live.UpdateRetryPolicyTest')
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', $updateTestsDirectory, (Join-Path $projectDirectory 'src/com/agentmonitor/live/UpdatePolicy.java'), (Join-Path $projectDirectory 'src/com/agentmonitor/live/UpdateRecoveryPolicy.java'), (Join-Path $projectDirectory 'tests/UpdateRecoveryPolicyTest.java'))
Run-Checked $javaExe @('-cp', $updateTestsDirectory, 'com.agentmonitor.live.UpdateRecoveryPolicyTest', $updateTestsDirectory)

# Origin configuration uses the same pure policy as native navigation.
$originTestsDirectory = Join-Path $buildDirectory 'server-origin-tests'
New-Item -ItemType Directory -Force -Path $originTestsDirectory | Out-Null
Run-Checked $javacExe @('-encoding', 'UTF-8', '--release', '8', '-d', $originTestsDirectory, (Join-Path $projectDirectory 'src/com/agentmonitor/live/NativeWebPolicy.java'), (Join-Path $projectDirectory 'tests/ServerOriginTest.java'))
Run-Checked $javaExe @('-cp', $originTestsDirectory, 'com.agentmonitor.live.ServerOriginTest')

# Production update I/O runs against an isolated cache Context and socket-free HTTPS fixtures.
# Only this test directory precedes android.jar; its platform double never enters the APK.
$updateClientTestsDirectory = Join-Path $buildDirectory 'update-client-tests'
New-Item -ItemType Directory -Force -Path $updateClientTestsDirectory | Out-Null
$updateClientTestSources = @(
    (Join-Path $projectDirectory 'tests/update-stubs/android/content/Context.java'),
    (Join-Path $projectDirectory 'tests/update-client-stubs/android/os/SystemClock.java'),
    (Join-Path $projectDirectory 'src/com/agentmonitor/live/UpdatePolicy.java'),
    (Join-Path $projectDirectory 'src/com/agentmonitor/live/UpdateRetryPolicy.java'),
    (Join-Path $projectDirectory 'src/com/agentmonitor/live/UpdateClient.java'),
    (Join-Path $projectDirectory 'tests/UpdateClientTest.java')
)
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-classpath', $platformJar, '-d', $updateClientTestsDirectory) + $updateClientTestSources)
Run-Checked $javaExe @('-cp', "${updateClientTestsDirectory}${cpSep}$platformJar", 'com.agentmonitor.live.UpdateClientTest', $updateClientTestsDirectory)

# Exercise the real installer-file cleanup against isolated files and read-only grant doubles.
# Test platform classes remain outside build/classes and never enter the application APK.
$updateProviderTestsDirectory = Join-Path $buildDirectory 'update-provider-tests'
New-Item -ItemType Directory -Force -Path $updateProviderTestsDirectory | Out-Null
$updateProviderTestSources = @((Join-Path $projectDirectory 'tests/update-provider-stubs/android/content/Context.java'))
foreach ($source in @('UpdatePolicy', 'UpdateRecoveryPolicy', 'UpdatePackage', 'UpdateRetryPolicy', 'UpdateClient', 'UpdateInstallProvider')) {
    $updateProviderTestSources += Join-Path $projectDirectory "src/com/agentmonitor/live/$source.java"
}
$updateProviderTestSources += Join-Path $projectDirectory 'tests/UpdateInstallProviderTest.java'
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-classpath', $platformJar, '-d', $updateProviderTestsDirectory) + $updateProviderTestSources)
Run-Checked $javaExe @('-cp', "${updateProviderTestsDirectory}${cpSep}$platformJar", 'com.agentmonitor.live.UpdateInstallProviderTest', $updateProviderTestsDirectory)

# Startup origin migration cannot reuse unbound credentials on a new server.
$settingsTestsDirectory = Join-Path $buildDirectory 'server-settings-tests'
New-Item -ItemType Directory -Force -Path $settingsTestsDirectory | Out-Null
$settingsSources = @((Join-Path $projectDirectory 'tests/notification-stubs/org/json/JSONObject.java'), (Join-Path $projectDirectory 'tests/notification-stubs/org/json/JSONArray.java'), (Join-Path $projectDirectory 'tests/ServerSettingsPolicyTest.java'))
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-classpath', "$(Join-Path $buildDirectory 'classes')${cpSep}$platformJar", '-d', $settingsTestsDirectory) + $settingsSources)
Run-Checked $javaExe @('-cp', "${settingsTestsDirectory}${cpSep}$(Join-Path $buildDirectory 'classes')${cpSep}$platformJar", 'com.agentmonitor.live.ServerSettingsPolicyTest')

# Home screen widget auto/fixed policy tests run offline with synthetic JSON fixtures.
$widgetTestsDirectory = Join-Path $buildDirectory 'widget-policy-tests'
New-Item -ItemType Directory -Force -Path $widgetTestsDirectory | Out-Null
$widgetTestSources = @(
    (Join-Path $projectDirectory 'tests/notification-stubs/org/json/JSONObject.java'),
    (Join-Path $projectDirectory 'tests/notification-stubs/org/json/JSONArray.java'),
    (Join-Path $projectDirectory 'tests/MonitorWidgetPolicyTest.java'),
    (Join-Path $projectDirectory 'tests/MonitorI18nAndPlayComplianceTest.java')
)
Run-Checked $javacExe (@('-encoding', 'UTF-8', '--release', '8', '-classpath', "$(Join-Path $buildDirectory 'classes')${cpSep}$platformJar", '-d', $widgetTestsDirectory) + $widgetTestSources)
Run-Checked $javaExe @('-cp', "${widgetTestsDirectory}${cpSep}$(Join-Path $buildDirectory 'classes')${cpSep}$platformJar", 'com.agentmonitor.live.MonitorWidgetPolicyTest')
Run-Checked $javaExe @('-cp', "${widgetTestsDirectory}${cpSep}$(Join-Path $buildDirectory 'classes')${cpSep}$platformJar", 'com.agentmonitor.live.MonitorI18nAndPlayComplianceTest')
