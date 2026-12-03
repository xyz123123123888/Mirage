# Mirage Velocity Plugin - build script
$ErrorActionPreference = "Continue"
Set-Location $PSScriptRoot
. (Join-Path $PSScriptRoot "..\..\tools\New-PluginJar.ps1")

$JDK   = "C:\Program Files\Java\jdk-25.0.3\bin"
$JAVAC = "$JDK\javac.exe"
$JAR   = "$JDK\jar.exe"
$CORE  = (Resolve-Path "..\..\frontier\out11").Path
$OUT   = "out"
$TMP   = "build_tmp"
$PLUGIN_JAR = (Join-Path (Resolve-Path "..\..").Path "mirage-velocity.jar")

Write-Host "[1/3] Compile (stub API)..."
if (Test-Path $OUT) { Remove-Item $OUT -Recurse -Force -ErrorAction SilentlyContinue }
New-Item -ItemType Directory $OUT | Out-Null
$LIBAPI = "lib\velocity-api.jar;lib\slf4j-api.jar;lib\guice.jar"
& $JAVAC --release 11 -encoding UTF-8 -cp "$CORE;$LIBAPI" -d $OUT src\main\java\mirage\mc\proxy\MirageVelocityPlugin.java 2>&1 | Out-Null
if ($LASTEXITCODE -ne 0) { Write-Host "  [FAIL] compile"; exit 1 }

Write-Host "[2/3] Assemble staging..."
if (Test-Path $TMP) { Remove-Item $TMP -Recurse -Force -ErrorAction SilentlyContinue }
New-Item -ItemType Directory $TMP | Out-Null
robocopy (Join-Path $OUT "mirage") (Join-Path $TMP "mirage") /E /NFL /NDL /NJH /NJS /NC /NS | Out-Null
robocopy (Join-Path $CORE "mirage") (Join-Path $TMP "mirage") /E /NFL /NDL /NJH /NJS /NC /NS | Out-Null
$H2JAR = (Resolve-Path "..\..\frontier\lib\h2-2.5.252.jar").Path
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
Copy-Item "src\main\resources\velocity-plugin.json" (Join-Path $TMP "velocity-plugin.json") -Force

# 从 MirageConfig.DEFAULT_VERSION 读取版本号，替换元数据里的占位符（保证与 jar 版本一致）
            $cfgSrc = Join-Path (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path "frontier/src/mirage/core/MirageConfig.java"
$ver = "9.0.0-mirage"
if (Test-Path $cfgSrc) {
  $m = Select-String -Path $cfgSrc -Pattern "DEFAULT_VERSION\s*=\s*""([^""]+)""" | Select-Object -First 1
  if ($m -and $m.Matches.Count -gt 0) { $ver = $m.Matches[0].Groups[1].Value }
}
$metaPath = Join-Path $TMP "velocity-plugin.json"
if (Test-Path $metaPath) {
  $c = [IO.File]::ReadAllText($metaPath, [Text.Encoding]::UTF8)
  $c = $c.Replace("@@MIRAGE_VERSION@@", $ver)
  [IO.File]::WriteAllText($metaPath, $c, (New-Object System.Text.UTF8Encoding($false)))
  Write-Host ("  version injected: " + $ver)
}
# 按 Apache-2.0 要求，jar 内附带 LICENSE 与 NOTICE
Copy-Item "LICENSE" (Join-Path $TMP "LICENSE") -Force
Copy-Item "NOTICE"  (Join-Path $TMP "NOTICE")  -Force
Write-Host "  staging core class count = $((Get-ChildItem (Join-Path $TMP "mirage\core") -Filter *.class | Measure-Object).Count)"

Write-Host "[3/3] Package -> $PLUGIN_JAR"
New-PluginJar -OutJar $PLUGIN_JAR -StagingDir $TMP -MetaFirst @("velocity-plugin.json","LICENSE","NOTICE")
Remove-Item $TMP -Recurse -Force -ErrorAction SilentlyContinue
Write-Host "[OK] done"
