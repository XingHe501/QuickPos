[CmdletBinding()]
param(
    [switch]$Offline,
    [switch]$DeviceTests,
    [switch]$Release
)
$ErrorActionPreference = 'Stop'
Push-Location -LiteralPath $PSScriptRoot
try {
    if ($env:JDK_25_HOME -and -not $env:JAVA_HOME) { $env:JAVA_HOME = $env:JDK_25_HOME }
    if (-not $env:JAVA_HOME -and (Test-Path -LiteralPath '.gradle\config.properties')) {
        $ideJava = Get-Content -LiteralPath '.gradle\config.properties' | Where-Object { $_ -match '^java\.home=' } | Select-Object -First 1
        if ($ideJava) {
            $jdk = ($ideJava -replace '^java\.home=', '').Trim()
            if (Test-Path -LiteralPath (Join-Path $jdk 'bin\javac.exe')) { $env:JAVA_HOME = $jdk }
        }
    }
    $javac = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin\javac.exe' } else { 'javac.exe' }
    $version = (& $javac -version 2>&1) | Out-String
    $version = $version.Trim()
    if ($version -notmatch '^javac (\d+)' -or [int]$Matches[1] -lt 21) {
        throw "Set JAVA_HOME to a JDK 21+ installation. Current: $version"
    }
    Write-Host "Compiler: $version"

    $sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT, "$env:LOCALAPPDATA\Android\Sdk") |
        Where-Object { $_ -and (Test-Path (Join-Path $_ 'platforms\android-35\android.jar')) } |
        Select-Object -First 1
    if (-not $sdk -and -not (Test-Path 'local.properties')) {
        throw 'Install Android SDK Platform 35 and Build-Tools 36.0.0; set ANDROID_HOME or configure sdk.dir in local.properties.'
    }
    if ($sdk) { $env:ANDROID_HOME = $sdk }

    $commonArgs = @('--console=plain')
    if ($Offline) { $commonArgs += '--offline' }

    $qaTasks = @(':app:testQaUnitTest', ':app:assembleQa', ':app:assembleQaAndroidTest')
    if ($DeviceTests) { $qaTasks += ':app:connectedQaAndroidTest' }
    & .\gradlew.bat @($commonArgs + $qaTasks)
    if ($LASTEXITCODE -ne 0) { throw "Gradle QA tasks failed: $LASTEXITCODE" }

    $apkTask = if ($Release) { ':app:assembleRelease' } else { ':app:assembleDebug' }
    & .\gradlew.bat @($commonArgs + @($apkTask))
    if ($LASTEXITCODE -ne 0) { throw "Gradle APK task failed: $LASTEXITCODE" }

    $apkCandidate = if ($Release) {
        if (Test-Path -LiteralPath 'app\build\outputs\apk\release\app-release.apk') {
            'app\build\outputs\apk\release\app-release.apk'
        } else {
            'app\build\outputs\apk\release\app-release-unsigned.apk'
        }
    } else {
        'app\build\outputs\apk\debug\app-debug.apk'
    }
    $apk = (Resolve-Path -LiteralPath $apkCandidate).Path
    if ($sdk) {
        $aapt = Get-ChildItem (Join-Path $sdk 'build-tools\*\aapt.exe') | Sort-Object FullName -Descending | Select-Object -First 1
        if ($aapt) {
            $perms = & $aapt.FullName dump permissions $apk
            if ($LASTEXITCODE -ne 0) { throw 'APK permission check failed.' }
            $perms
            if (-not ($perms -match 'android.permission.INTERNET')) { throw 'Missing INTERNET permission' }
            if (-not ($perms -match 'android.permission.CAMERA')) { throw 'Missing CAMERA permission' }
        }
    }
    Get-FileHash -LiteralPath $apk -Algorithm SHA256 | Format-List
    Write-Host "APK: $apk"
} finally {
    Pop-Location
}
