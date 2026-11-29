# Windows version of build_patch.sh.
# Uses System.IO.Compression directly instead of Compress-Archive: Windows
# PowerShell 5.1's Compress-Archive stores paths with '\', and TWRP then cannot
# find META-INF/com/google/android/update-binary.
param(
    [string]$ApkPath = ".\app\build\outputs\apk\release\app-release.apk",
    [string]$OutputZip = ".\overuse-controller-patch.zip",
    [string]$UninstallZip = ".\overuse-controller-uninstall.zip"
)
$ErrorActionPreference = "Stop"
Set-Location $PSScriptRoot
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem

if (-not (Test-Path $ApkPath)) { throw "Missing APK: $ApkPath" }

$version = (Select-String -Path "app\build.gradle" -Pattern "versionName '(.*)'").Matches[0].Groups[1].Value
$functions = [IO.File]::ReadAllText((Resolve-Path "twrp\common\functions.sh"))
$meta = "META-INF/com/google/android"
$utf8 = New-Object System.Text.UTF8Encoding($false)

function Render-Binary([string]$src) {
    $text = [IO.File]::ReadAllText((Resolve-Path $src))
    $text = $text.Replace("__FUNCTIONS__", $functions).Replace("__VERSION__", $version)
    return $text.Replace("`r`n", "`n")   # recovery /sbin/sh needs LF
}

function Add-TextEntry($zip, [string]$name, [string]$text) {
    $entry = $zip.CreateEntry($name)
    $w = New-Object IO.StreamWriter($entry.Open(), $utf8)
    $w.Write($text)
    $w.Dispose()
}

function New-Zip([string]$path, [string]$binarySrc, [string]$apk) {
    $full = Join-Path (Get-Location) $path
    if (Test-Path $full) { Remove-Item $full -Force }
    $zip = [IO.Compression.ZipFile]::Open($full, [IO.Compression.ZipArchiveMode]::Create)
    try {
        Add-TextEntry $zip "$meta/update-binary" (Render-Binary $binarySrc)
        Add-TextEntry $zip "$meta/updater-script" "#dummy - update-binary is a shell script`n"
        if ($apk) {
            [IO.Compression.ZipFileExtensions]::CreateEntryFromFile(
                $zip, (Resolve-Path $apk), "system/priv-app/OveruseController/OveruseController.apk") | Out-Null
        }
    } finally {
        $zip.Dispose()
    }
}

New-Zip $OutputZip "twrp\install\update-binary" $ApkPath
New-Zip $UninstallZip "twrp\uninstall\update-binary" $null
Write-Host "Created: $OutputZip, $UninstallZip (v$version)"
