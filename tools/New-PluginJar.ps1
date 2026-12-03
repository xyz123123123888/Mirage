# New-PluginJar - zip packer (replaces JDK jar cfm)
# Purpose:
#   1) Put META-INF/MANIFEST.MF first, then metadata files (plugin.yml /
#      paper-plugin.yml / velocity-plugin.json / LICENSE / NOTICE), then the rest.
#      This makes Modrinth and other platforms scan metadata faster.
#   2) Never use data descriptors (general purpose flag 0x0008).
#   3) Keep the zip structure standard so the Java ClassLoader can load it.
#
# Usage:
#   . "path/to/tools/New-PluginJar.ps1"
#   New-PluginJar -OutJar "out.jar" -StagingDir "staging" -MetaFirst @("plugin.yml","LICENSE","NOTICE")
#   New-PluginJar -OutJar "out.jar" -StagingDir "staging" -MetaFirst @("velocity-plugin.json") -MainClass "mirage.core.FakeMysql"

function New-PluginJar {
    param(
        [Parameter(Mandatory=$true)][string]$OutJar,
        [Parameter(Mandatory=$true)][string]$StagingDir,
        [string[]]$MetaFirst = @(),
        [string]$MainClass = $null
    )
    if (-not (Test-Path $StagingDir)) {
        Write-Host "  [FAIL] staging dir not found: $StagingDir"
        exit 1
    }
    # 关键：统一转成绝对路径（调用方传的可能是相对路径，如 build_tmp）
    $StagingDir = (Resolve-Path $StagingDir).Path.TrimEnd([char]92).TrimEnd([char]47)
    if (Test-Path $OutJar) {
        Remove-Item $OutJar -Force -ErrorAction SilentlyContinue
        # 若文件仍存在（被占用 / 待删除），明确报错而不是让 Create 抛晦涩异常
        if (Test-Path $OutJar) {
            Write-Host ("  [FAIL] 目标 jar 无法删除（可能被占用）: " + $OutJar)
            exit 1
        }
    }

    Add-Type -AssemblyName System.IO.Compression | Out-Null
    Add-Type -AssemblyName System.IO.Compression.FileSystem | Out-Null

    $fs = $null
    try {
        $fs = [System.IO.File]::Create($OutJar)
    } catch {
        Write-Host ("  [FAIL] 无法创建 jar: " + $OutJar + "  (" + $_.Exception.GetType().Name + ": " + $_.Exception.Message + ")")
        exit 1
    }
    try {
        $zip = New-Object System.IO.Compression.ZipArchive($fs, [System.IO.Compression.ZipArchiveMode]::Create, $true)
        try {
            $written = @{}

            # 1) MANIFEST first. Prefer existing file from staging, else generate.
            $mfPath = Join-Path $StagingDir "META-INF/MANIFEST.MF"
            $mfBytes = $null
            if (Test-Path $mfPath) {
                $mfBytes = [System.IO.File]::ReadAllBytes($mfPath)
            } else {
                $sb = "Manifest-Version: 1.0" + [char]13 + [char]10
                if ($MainClass) { $sb = $sb + "Main-Class: " + $MainClass + [char]13 + [char]10 }
                $sb = $sb + [char]13 + [char]10
                $mfBytes = [System.Text.Encoding]::ASCII.GetBytes($sb)
            }
            $entry = $zip.CreateEntry("META-INF/MANIFEST.MF", [System.IO.Compression.CompressionLevel]::Optimal)
            $es = $entry.Open(); $es.Write($mfBytes, 0, $mfBytes.Length); $es.Close()
            $written["meta-inf/manifest.mf"] = $true

            # 2) Metadata files
            foreach ($m in $MetaFirst) {
                $full = Join-Path $StagingDir $m
                if (Test-Path $full) {
                    $bytes = [System.IO.File]::ReadAllBytes($full)
                    $entry = $zip.CreateEntry($m, [System.IO.Compression.CompressionLevel]::Optimal)
                    $es = $entry.Open(); $es.Write($bytes, 0, $bytes.Length); $es.Close()
                    $written[$m.ToLower()] = $true
                }
            }

            # 3) Everything else (sorted for stability)
            $allFiles = Get-ChildItem $StagingDir -Recurse -File | Sort-Object FullName
            foreach ($f in $allFiles) {
                $rel = $f.FullName.Substring($StagingDir.Length + 1).Replace([char]92, [char]47)
                $key = $rel.ToLower()
                # 跳过根目录的 MANIFEST.MF（真正的 manifest 必须位于 META-INF/ 下）
                if ($rel -eq "MANIFEST.MF") { continue }
                if ($written.ContainsKey($key)) { continue }
                $bytes = [System.IO.File]::ReadAllBytes($f.FullName)
                $entry = $zip.CreateEntry($rel, [System.IO.Compression.CompressionLevel]::Optimal)
                $es = $entry.Open(); $es.Write($bytes, 0, $bytes.Length); $es.Close()
                $written[$key] = $true
            }
        } finally { $zip.Dispose() }
    } finally { $fs.Close() }

    Write-Host ("  packaged: " + $OutJar)
}