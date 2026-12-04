# Mirage NMS Plugin - build script
# 产出一个 jar：mirage-nms.jar
# 兼容 Bukkit / Spigot / Paper / Leaf 等所有同源服务端（Leaf 优化已内置）。
$ErrorActionPreference = "Continue"
Set-Location $PSScriptRoot
. (Join-Path $PSScriptRoot "..\..\..\tools\New-PluginJar.ps1")

$JDK  = "C:\Program Files\Java\jdk-25.0.3\bin"
$JAVAC = "$JDK\javac.exe"
$JAR   = "$JDK\jar.exe"
$ROOT  = (Resolve-Path "..\..\..").Path
$CORE  = (Resolve-Path (Join-Path $ROOT "frontier\out11")).Path
$H2JAR = (Resolve-Path (Join-Path $ROOT "frontier\lib\h2-2.5.252.jar")).Path
$API   = "lib\paper-api.jar"
$OUT   = "out"
$TMP   = "build_tmp"
$JAR_NMS = Join-Path $ROOT "mirage-nms.jar"

$SRC = "src\main\java\mirage\mc\nms\MiragePlugin.java"

if (-not (Test-Path $API)) {
    Write-Host "[FAIL] lib/paper-api.jar not found"
    exit 1
}

Write-Host "[1/3] Compile plugin..."
if (Test-Path $OUT) { Remove-Item $OUT -Recurse -Force -ErrorAction SilentlyContinue }
New-Item -ItemType Directory $OUT | Out-Null
& $JAVAC --release 11 -encoding UTF-8 -cp "$CORE;$API" -d $OUT $SRC 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Host "  [FAIL] compile"; exit 1 }

Write-Host "[2/3] Assemble staging..."
if (Test-Path $TMP) { Remove-Item $TMP -Recurse -Force -ErrorAction SilentlyContinue }
New-Item -ItemType Directory $TMP | Out-Null
robocopy $OUT $TMP /E /NFL /NDL /NJH /NJS /NC /NS | Out-Null
robocopy (Join-Path $CORE "mirage") (Join-Path $TMP "mirage") /E /NFL /NDL /NJH /NJS /NC /NS | Out-Null
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($H2JAR)
try {
    foreach ($e in $zip.Entries) {
        if ($e.FullName -like "META-INF/*") { continue }
        if ($e.FullName -eq "module-info.class") { continue }
        $dest = Join-Path $TMP $e.FullName
        if ($e.Name -eq "") { New-Item -ItemType Directory -Force -Path $dest | Out-Null }
        else { New-Item -ItemType Directory -Force -Path (Split-Path $dest) | Out-Null; [System.IO.Compression.ZipFileExtensions]::ExtractToFile($e, $dest, $true) }
    }
} finally { $zip.Dispose() }
Copy-Item "src\main\resources\plugin.yml" (Join-Path $TMP "plugin.yml") -Force

# 从 MirageConfig.DEFAULT_VERSION 读取版本号，替换元数据里的占位符（保证与 jar 版本一致）
            $cfgSrc = Join-Path (Resolve-Path (Join-Path $PSScriptRoot "..\..\..\..")).Path "frontier/src/mirage/core/MirageConfig.java"
$ver = "9.0.0-mirage"
if (Test-Path $cfgSrc) {
  $m = Select-String -Path $cfgSrc -Pattern "DEFAULT_VERSION\s*=\s*""([^""]+)""" | Select-Object -First 1
  if ($m -and $m.Matches.Count -gt 0) { $ver = $m.Matches[0].Groups[1].Value }
}
$metaPath = Join-Path $TMP "plugin.yml"
if (Test-Path $metaPath) {
  $c = [IO.File]::ReadAllText($metaPath, [Text.Encoding]::UTF8)
  $c = $c.Replace("@@MIRAGE_VERSION@@", $ver)
  [IO.File]::WriteAllText($metaPath, $c, (New-Object System.Text.UTF8Encoding($false)))
  Write-Host ("  version injected: " + $ver)
}
# 按 Apache-2.0 要求，jar 内附带 LICENSE 与 NOTICE
Copy-Item "LICENSE" (Join-Path $TMP "LICENSE") -Force
Copy-Item "NOTICE"  (Join-Path $TMP "NOTICE")  -Force
$coreCount = (Get-ChildItem (Join-Path $TMP "mirage\core") -Filter *.class -ErrorAction SilentlyContinue | Measure-Object).Count
Write-Host "  staging core class count = $coreCount"
if ($coreCount -eq 0) { Write-Host "  [FAIL] core classes missing"; exit 1 }

Write-Host "[3/3] Package -> $JAR_NMS"
New-PluginJar -OutJar $JAR_NMS -StagingDir $TMP -MetaFirst @("plugin.yml","LICENSE","NOTICE")
Remove-Item $TMP -Recurse -Force -ErrorAction SilentlyContinue
Write-Host "[OK] done"
