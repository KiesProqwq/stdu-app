[CmdletBinding()]
param(
    [string]$Version = "",
    [int]$VersionCode = 0,
    [string]$Notes = "",
    [string]$NotesFile = "",
    [string]$ExtraApk = "",
    [switch]$SkipTests,
    [switch]$SkipUpload,
    [switch]$DryRun
)

Set-StrictMode -Version Latest
$ErrorActionPreference = "Stop"

[Console]::InputEncoding = New-Object System.Text.UTF8Encoding($false)
[Console]::OutputEncoding = New-Object System.Text.UTF8Encoding($false)
$OutputEncoding = New-Object System.Text.UTF8Encoding($false)
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$Utf8NoBom = New-Object System.Text.UTF8Encoding($false)
$RootDir = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$GradleFile = Join-Path $RootDir "app\build.gradle.kts"
$UpdateMdFile = Join-Path $RootDir "UPDATE.md"
$ChangelogAssetFile = Join-Path $RootDir "app\src\main\assets\changelog.json"
$KeystorePropsFile = Join-Path $RootDir "keystore.properties"
$LocalPropsFile = Join-Path $RootDir "local.properties"
$GradlwBat = Join-Path $RootDir "gradlew.bat"
$ApkSource = Join-Path $RootDir "app\build\outputs\apk\release\app-release.apk"
$PrivateReleaseRoot = Join-Path $RootDir ".release-private"

function Write-Step([string]$Msg) {
    Write-Host ""
    Write-Host "==> $Msg" -ForegroundColor Cyan
}

function Write-Ok([string]$Msg) {
    Write-Host "[OK] $Msg" -ForegroundColor Green
}

function Write-Warn([string]$Msg) {
    Write-Host "[WARN] $Msg" -ForegroundColor Yellow
}

function Fail([string]$Msg) {
    Write-Host "[ERROR] $Msg" -ForegroundColor Red
    exit 1
}

function Read-Properties([string]$Path) {
    $map = @{}
    if (-not (Test-Path $Path)) { return $map }
    foreach ($line in [System.IO.File]::ReadAllLines($Path, $Utf8NoBom)) {
        $trimmed = $line.Trim()
        if ($trimmed.Length -eq 0 -or $trimmed.StartsWith("#") -or $trimmed.StartsWith("!")) { continue }
        $idx = $trimmed.IndexOf("=")
        if ($idx -lt 1) { continue }
        $k = $trimmed.Substring(0, $idx).Trim()
        $v = $trimmed.Substring($idx + 1).Trim()
        $map[$k] = $v
    }
    return $map
}

function Find-ApkSigner([string]$Root) {
    $sdkDir = $env:ANDROID_HOME
    if (-not $sdkDir) { $sdkDir = $env:ANDROID_SDK_ROOT }
    if (-not $sdkDir -and (Test-Path $LocalPropsFile)) {
        $lp = Read-Properties $LocalPropsFile
        if ($lp.ContainsKey("sdk.dir")) {
            $sdkDir = $lp["sdk.dir"] -replace "\\:", ":" -replace "\\\\", "\"
        }
    }
    if ($sdkDir -and (Test-Path (Join-Path $sdkDir "build-tools"))) {
        $candidates = Get-ChildItem -Path (Join-Path $sdkDir "build-tools") -Directory |
            Sort-Object Name -Descending
        foreach ($dir in $candidates) {
            $bat = Join-Path $dir.FullName "apksigner.bat"
            if (Test-Path $bat) { return $bat }
        }
    }
    $cmd = Get-Command "apksigner.bat" -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    return $null
}

function Parse-GitHubRepo([string]$RemoteUrl) {
    if ($RemoteUrl -match "github\.com[:/]([^/]+)/([^/\.]+?)(\.git)?$") {
        return @{ Owner = $Matches[1]; Repo = $Matches[2] }
    }
    return @{ Owner = "KiesProqwq"; Repo = "stdu-app" }
}

function Get-GitHubToken {
    if ($env:GITHUB_TOKEN) { return $env:GITHUB_TOKEN.Trim() }
    if ($env:GH_TOKEN) { return $env:GH_TOKEN.Trim() }

    # Try Git Credential Manager (reuses HTTPS GitHub login if already configured).
    try {
        $psi = New-Object System.Diagnostics.ProcessStartInfo
        $psi.FileName = "git"
        $psi.Arguments = "credential fill"
        $psi.WorkingDirectory = $RootDir
        $psi.UseShellExecute = $false
        $psi.RedirectStandardInput = $true
        $psi.RedirectStandardOutput = $true
        $psi.RedirectStandardError = $true
        $psi.CreateNoWindow = $true
        $proc = [System.Diagnostics.Process]::Start($psi)
        $proc.StandardInput.Write("protocol=https`nhost=github.com`n`n")
        $proc.StandardInput.Close()
        $out = $proc.StandardOutput.ReadToEnd()
        $proc.WaitForExit(5000) | Out-Null
        if ($proc.ExitCode -eq 0) {
            foreach ($line in ($out -split "`r?`n")) {
                if ($line.StartsWith("password=")) {
                    $tok = $line.Substring(9).Trim()
                    if ($tok) { return $tok }
                }
            }
        }
    } catch {
        # Ignore and fall back to interactive prompt.
    }

    return ""
}

function Get-NextPatchVersion([string]$Current) {
    if ($Current -match "^(\d+)\.(\d+)\.(\d+)") {
        $patch = [int]$Matches[3] + 1
        return "$($Matches[1]).$($Matches[2]).$patch"
    }
    return $Current
}

$UpdateMdTemplate = (@(
    "<!-- 待发布更新日志：每次新增功能或用户可见修复后在此补充条目；执行 release.bat 发布时会自动上传为 GitHub Release Notes 并同步写入 latest.json，发布完成后自动重置。 -->",
    "",
    "## 新增",
    "",
    "## 优化与修复",
    ""
) -join [Environment]::NewLine)

function Read-UpdateMdNotes([string]$Path) {
    if (-not (Test-Path $Path)) { return "" }
    $raw = [System.IO.File]::ReadAllText($Path, $Utf8NoBom)
    # Strip HTML comments.
    $noComments = [regex]::Replace($raw, "(?s)<!--.*?-->", "")
    $lines = $noComments -split "`r?`n"

    # Drop empty markdown sections (heading with no content before next heading/EOF).
    $result = New-Object System.Collections.Generic.List[string]
    $pendingHeading = $null
    foreach ($line in $lines) {
        $trimmed = $line.Trim()
        if ($trimmed -match "^#{1,6}\s+") {
            $pendingHeading = $trimmed
            continue
        }
        if ($trimmed.Length -eq 0) {
            if ($result.Count -gt 0 -and $result[$result.Count - 1] -ne "") {
                $result.Add("")
            }
            continue
        }
        if ($null -ne $pendingHeading) {
            if ($result.Count -gt 0 -and $result[$result.Count - 1] -ne "") {
                $result.Add("")
            }
            $result.Add($pendingHeading)
            $pendingHeading = $null
        }
        $result.Add($line.TrimEnd())
    }
    return (($result -join "`n").Trim())
}

function Update-BundledChangelog([string]$Path, [string]$Version, [int]$VersionCode, [string]$Date, [string]$Notes) {
    $existing = New-Object System.Collections.Generic.List[object]
    if (Test-Path $Path) {
        $raw = [System.IO.File]::ReadAllText($Path, $Utf8NoBom).Trim()
        if ($raw.Length -gt 0) {
            $parsed = ConvertFrom-Json -InputObject $raw
            if ($null -ne $parsed) {
                foreach ($item in @($parsed)) {
                    if ($null -eq $item) { continue }
                    $itemVer = if ($item.PSObject.Properties["version"]) { [string]$item.version } else { "" }
                    $itemCode = if ($item.PSObject.Properties["versionCode"]) { [int]$item.versionCode } else { 0 }
                    if ($itemVer -eq $Version -or ($VersionCode -gt 0 -and $itemCode -eq $VersionCode)) { continue }
                    $existing.Add([ordered]@{
                        version     = $itemVer
                        versionCode = $itemCode
                        date        = if ($item.PSObject.Properties["date"]) { [string]$item.date } else { "" }
                        notes       = if ($item.PSObject.Properties["notes"]) { ([string]$item.notes -replace "`r`n", "`n").Trim() } else { "" }
                    })
                }
            }
        }
    }
    $cleanNotes = ($Notes -replace "`r`n", "`n").Trim()
    $all = New-Object System.Collections.Generic.List[object]
    $all.Add([ordered]@{
        version     = $Version
        versionCode = $VersionCode
        date        = $Date
        notes       = $cleanNotes
    })
    foreach ($entry in $existing) { $all.Add($entry) }
    $parentDir = Split-Path -Parent $Path
    if ($parentDir -and -not (Test-Path $parentDir)) {
        New-Item -ItemType Directory -Force -Path $parentDir | Out-Null
    }
    $jsonText = (ConvertTo-Json -InputObject @($all.ToArray()) -Depth 4) + "`n"
    [System.IO.File]::WriteAllText($Path, $jsonText, $Utf8NoBom)
}

function Invoke-Git([string[]]$GitArgs, [switch]$AllowFailure) {
    $prevEap = $ErrorActionPreference
    $ErrorActionPreference = "Continue"
    try {
        $raw = & git -C $RootDir @GitArgs 2>&1
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $prevEap
    }
    $text = (($raw | ForEach-Object { $_.ToString() }) -join "`n").Trim()
    if (-not $AllowFailure -and $code -ne 0) {
        Fail "git $($GitArgs -join ' ') 失败:`n$text"
    }
    return @{ Code = $code; Output = $text }
}

Push-Location $RootDir
$OriginalGradleText = $null
$GradleModified = $false
$OriginalUpdateMdText = $null
$UpdateMdModified = $false
$OriginalChangelogText = $null
$ChangelogExisted = $false
$ChangelogModified = $false

try {
    Write-Step "1/6 环境与签名配置检查"

    if (-not (Test-Path $GradleFile) -or -not (Test-Path $GradlwBat)) {
        Fail "请在项目根目录运行 release.bat"
    }
    if (-not (Get-Command git -ErrorAction SilentlyContinue)) {
        Fail "未找到 git 命令，请先安装 Git 并加入 PATH"
    }
    if (-not (Test-Path $KeystorePropsFile)) {
        Fail "未找到 keystore.properties，请参考 config\keystore.properties.example 配置正式签名后再发布"
    }

    $ks = Read-Properties $KeystorePropsFile
    foreach ($reqKey in @("storeFile", "storePassword", "keyAlias", "keyPassword")) {
        if (-not $ks.ContainsKey($reqKey) -or [string]::IsNullOrWhiteSpace($ks[$reqKey])) {
            Fail "keystore.properties 缺少有效字段: $reqKey"
        }
    }
    $storePath = $ks["storeFile"]
    if (-not [System.IO.Path]::IsPathRooted($storePath)) {
        $storePath = Join-Path $RootDir $storePath
    }
    if (-not (Test-Path $storePath)) {
        Fail "签名密钥库文件不存在: $storePath"
    }
    Write-Ok "正式签名配置就绪 ($(Split-Path $storePath -Leaf))"

    $apkSigner = Find-ApkSigner $RootDir
    if ($apkSigner) {
        Write-Ok "检测到 apksigner: $apkSigner"
    } else {
        Write-Warn "未检测到 apksigner，将回退使用 jarsigner 校验签名"
    }

    $extraApkSource = $null
    if (-not [string]::IsNullOrWhiteSpace($ExtraApk)) {
        $candidate = if ([System.IO.Path]::IsPathRooted($ExtraApk)) { $ExtraApk } else { Join-Path $RootDir $ExtraApk }
        if (-not (Test-Path $candidate)) { Fail "指定的附带 APK 不存在: $candidate" }
        $extraApkSource = (Resolve-Path $candidate).Path
    } else {
        # 优先使用本地附件目录，同时兼容旧版根目录布局。
        foreach ($dir in @((Join-Path $RootDir ".local\apks"), $RootDir)) {
            if (-not (Test-Path -LiteralPath $dir -PathType Container)) { continue }
            $matchedExtra = Get-ChildItem -LiteralPath $dir -Filter "tmcampus*lspatched*.apk" -File |
                Sort-Object LastWriteTime -Descending |
                Select-Object -First 1
            if ($matchedExtra) {
                $extraApkSource = $matchedExtra.FullName
                break
            }
        }
    }
    $extraApkFileName = if ($extraApkSource) { Split-Path $extraApkSource -Leaf } else { "" }
    if ($extraApkSource) {
        $extraMb = [Math]::Round((Get-Item $extraApkSource).Length / 1MB, 2)
        Write-Ok "检测到附带安装包: $extraApkFileName ($extraMb MB)"
    } else {
        Write-Warn "在 .local\apks 和根目录中未找到附带安装包，本次将仅上传主包"
    }

    $remoteRes = Invoke-Git @("remote", "get-url", "origin") -AllowFailure
    $repoInfo = Parse-GitHubRepo $remoteRes.Output
    $owner = $repoInfo.Owner
    $repo = $repoInfo.Repo
    Write-Ok "目标仓库: $owner/$repo"

    $branchRes = Invoke-Git @("rev-parse", "--abbrev-ref", "HEAD")
    $branch = $branchRes.Output
    $statusRes = Invoke-Git @("status", "--porcelain")
    if ($statusRes.Output) {
        Write-Warn "工作区存在未提交改动（脚本仅提交 app/build.gradle.kts，不会自动提交其他文件）:"
        Write-Host $statusRes.Output -ForegroundColor DarkGray
    }

    # Read current versionCode and versionName.
    $OriginalGradleText = [System.IO.File]::ReadAllText($GradleFile, $Utf8NoBom)
    $vcMatch = [regex]::Match($OriginalGradleText, "(?m)^(\s*versionCode\s*=\s*)(\d+)\s*$")
    $vnMatch = [regex]::Match($OriginalGradleText, '(?m)^(\s*versionName\s*=\s*")([^"]+)("\s*)$')
    if (-not $vcMatch.Success -or -not $vnMatch.Success) {
        Fail "无法从 app/build.gradle.kts 解析 versionCode 或 versionName"
    }
    $curCode = [int]$vcMatch.Groups[2].Value
    $curName = $vnMatch.Groups[2].Value
    $suggestedName = Get-NextPatchVersion $curName
    $suggestedCode = $curCode + 1

    Write-Step "2/6 输入新版本号与更新日志"
    Write-Host "当前版本: $curName (versionCode = $curCode)"

    if ([string]::IsNullOrWhiteSpace($Version)) {
        $inputVer = Read-Host "请输入新版本号 [直接回车默认 $suggestedName]"
        if ([string]::IsNullOrWhiteSpace($inputVer)) { $Version = $suggestedName } else { $Version = $inputVer.Trim() }
    }
    $Version = $Version.Trim().TrimStart("v", "V")
    if ($Version -notmatch "^\d+\.\d+\.\d+([-.][0-9A-Za-z.]+)?$") {
        Fail "版本号格式无效: $Version（示例: 1.0.1）"
    }

    if ($VersionCode -le 0) {
        $inputCode = Read-Host "请输入新 versionCode [直接回车默认 $suggestedCode]"
        if ([string]::IsNullOrWhiteSpace($inputCode)) {
            $VersionCode = $suggestedCode
        } elseif ($inputCode -match "^\d+$" -and [int]$inputCode -gt 0) {
            $VersionCode = [int]$inputCode
        } else {
            Fail "versionCode 必须为正整数: $inputCode"
        }
    }
    if ($VersionCode -le $curCode) {
        Write-Warn "新 versionCode ($VersionCode) 未大于当前值 ($curCode)，Android 覆盖安装需要递增 versionCode"
        if (-not $DryRun) {
            $contCode = Read-Host "仍要继续吗？[y/N]"
            if ($contCode -notin @("y", "Y")) { exit 1 }
        }
    }

    $tagName = "v$Version"
    $localTagCheck = Invoke-Git @("tag", "-l", $tagName)
    if ($localTagCheck.Output -eq $tagName) {
        Fail "本地已存在 tag $tagName，请更换版本号或先删除旧 tag"
    }
    if (-not $SkipUpload) {
        $remoteTagCheck = Invoke-Git @("ls-remote", "--tags", "origin", "refs/tags/$tagName") -AllowFailure
        if ($remoteTagCheck.Code -eq 0 -and $remoteTagCheck.Output) {
            Fail "远端 origin 已存在 tag $tagName，请更换版本号"
        }
    }

    $UsedUpdateMd = $false
    $NotesSource = "默认说明"
    if ($NotesFile) {
        if (-not (Test-Path $NotesFile)) { Fail "更新日志文件不存在: $NotesFile" }
        $Notes = [System.IO.File]::ReadAllText($NotesFile, $Utf8NoBom).Trim()
        $NotesSource = $NotesFile
    } elseif (-not [string]::IsNullOrWhiteSpace($Notes)) {
        $Notes = $Notes.Trim()
        $NotesSource = "命令行参数"
    } else {
        $updateMdNotes = Read-UpdateMdNotes $UpdateMdFile
        if (-not [string]::IsNullOrWhiteSpace($updateMdNotes)) {
            $Notes = $updateMdNotes
            $UsedUpdateMd = $true
            $NotesSource = "UPDATE.md"
            Write-Ok "已自动读取 UPDATE.md 作为 Release Notes"
        } elseif (-not $DryRun) {
            Write-Warn "UPDATE.md 暂无待发布条目，请手动输入更新日志（多行，空行结束；直接回车使用默认说明）："
            $lines = New-Object System.Collections.Generic.List[string]
            while ($true) {
                $line = Read-Host
                if ([string]::IsNullOrEmpty($line)) { break }
                $lines.Add($line)
            }
            $Notes = ($lines -join "`n").Trim()
            if (-not [string]::IsNullOrWhiteSpace($Notes)) { $NotesSource = "手动输入" }
        }
    }
    if ([string]::IsNullOrWhiteSpace($Notes)) {
        $Notes = "日常优化与问题修复"
    }

    $releaseTitle = "铁大通 $Version"
    $apkFileName = "tiedatong-v$Version-arm64.apk"
    $versionDir = Join-Path $PrivateReleaseRoot $tagName
    $latestDir = Join-Path $PrivateReleaseRoot "latest"
    $githubTagUrl = "https://github.com/$owner/$repo/releases/tag/$tagName"
    $githubApkUrl = "https://github.com/$owner/$repo/releases/download/$tagName/$apkFileName"

    Write-Host ""
    Write-Host "---------------- 发布确认 ----------------" -ForegroundColor White
    Write-Host "分支:       $branch"
    Write-Host "版本变更:   $curName ($curCode) -> $Version ($VersionCode)"
    Write-Host "Git Tag:    $tagName"
    Write-Host "发布标题:   $releaseTitle"
    Write-Host "APK 文件:   $apkFileName"
    if ($extraApkSource) {
        Write-Host "附带附件:   $extraApkFileName"
    }
    Write-Host "镜像目录:   .release-private\latest\"
    Write-Host "上传目标:   $(if ($SkipUpload) { '跳过（仅本地构建）' } else { "https://github.com/$owner/$repo/releases" })"
    Write-Host "日志来源:   $NotesSource"
    Write-Host "更新日志:"
    Write-Host $Notes -ForegroundColor Gray
    Write-Host "------------------------------------------" -ForegroundColor White

    if ($DryRun) {
        Write-Ok "DryRun 检查全部通过（未修改文件、未构建、未推送）。"
        exit 0
    }

    $confirm = Read-Host "确认开始构建并发布？[Y/n]"
    if ($confirm -and $confirm -notin @("y", "Y", "yes", "YES")) {
        Write-Host "已取消发布。"
        exit 0
    }

    Write-Step "3/6 更新 app/build.gradle.kts 版本号"
    $updatedGradle = [regex]::Replace($OriginalGradleText, "(?m)^(\s*versionCode\s*=\s*)\d+(\s*)$", "`${1}$VersionCode`${2}", 1)
    $updatedGradle = [regex]::Replace($updatedGradle, '(?m)^(\s*versionName\s*=\s*")[^"]+("\s*)$', "`${1}$Version`${2}", 1)
    [System.IO.File]::WriteAllText($GradleFile, $updatedGradle, $Utf8NoBom)
    $GradleModified = $true
    Write-Ok "已更新为 $Version (versionCode = $VersionCode)"

    $ChangelogExisted = Test-Path $ChangelogAssetFile
    if ($ChangelogExisted) {
        $OriginalChangelogText = [System.IO.File]::ReadAllText($ChangelogAssetFile, $Utf8NoBom)
    }
    Update-BundledChangelog `
        -Path $ChangelogAssetFile `
        -Version $Version `
        -VersionCode $VersionCode `
        -Date ([DateTimeOffset]::Now.ToString("yyyy-MM-dd")) `
        -Notes $Notes
    $ChangelogModified = $true
    Write-Ok "已同步更新内置更新日志 (app/src/main/assets/changelog.json)"

    Write-Step "4/6 执行测试与正式签名打包"
    $gradleTasks = @()
    if (-not $SkipTests) { $gradleTasks += ":app:testDebugUnitTest" }
    $gradleTasks += ":app:assembleRelease"
    & $GradlwBat @gradleTasks
    if ($LASTEXITCODE -ne 0) {
        Fail "Gradle 构建失败（exit code: $LASTEXITCODE）"
    }
    if (-not (Test-Path $ApkSource)) {
        Fail "未找到已签名 APK: $ApkSource（请确认 keystore.properties 已生效）"
    }

    # Verify APK signature before publishing.
    if ($apkSigner) {
        & $apkSigner verify --print-certs $ApkSource
        if ($LASTEXITCODE -ne 0) { Fail "apksigner 签名校验失败，已终止发布" }
        Write-Ok "APK 签名校验通过 (apksigner)"
    } elseif (Get-Command jarsigner -ErrorAction SilentlyContinue) {
        & jarsigner -verify $ApkSource | Out-Null
        if ($LASTEXITCODE -ne 0) { Fail "jarsigner 签名校验失败，已终止发布" }
        Write-Ok "APK 签名校验通过 (jarsigner)"
    } else {
        Write-Warn "未找到 apksigner/jarsigner，跳过签名二次校验"
    }

    Write-Step "5/6 生成本地发布包与镜像站 latest.json"
    New-Item -ItemType Directory -Force -Path $versionDir | Out-Null
    New-Item -ItemType Directory -Force -Path $latestDir | Out-Null

    $versionApkPath = Join-Path $versionDir $apkFileName
    $latestApkPath = Join-Path $latestDir $apkFileName
    Copy-Item -Path $ApkSource -Destination $versionApkPath -Force

    # Keep only current release APKs in .release-private\latest\ so mirror sync stays clean.
    Get-ChildItem -Path $latestDir -Filter "*.apk" -ErrorAction SilentlyContinue | Remove-Item -Force
    Copy-Item -Path $ApkSource -Destination $latestApkPath -Force

    $versionExtraApkPath = $null
    if ($extraApkSource) {
        $versionExtraApkPath = Join-Path $versionDir $extraApkFileName
        Copy-Item -Path $extraApkSource -Destination $versionExtraApkPath -Force
        Copy-Item -Path $extraApkSource -Destination (Join-Path $latestDir $extraApkFileName) -Force
    }

    $apkInfo = Get-Item $versionApkPath
    $sha256 = (Get-FileHash -Path $versionApkPath -Algorithm SHA256).Hash.ToLowerInvariant()
    $shaFileName = "SHA256SUMS.txt"
    $shaLines = New-Object System.Collections.Generic.List[string]
    $shaLines.Add("$sha256  $apkFileName")
    if ($versionExtraApkPath) {
        $extraSha256 = (Get-FileHash -Path $versionExtraApkPath -Algorithm SHA256).Hash.ToLowerInvariant()
        $shaLines.Add("$extraSha256  $extraApkFileName")
    }
    $shaContent = ($shaLines -join "`n") + "`n"
    $versionShaPath = Join-Path $versionDir $shaFileName
    [System.IO.File]::WriteAllText($versionShaPath, $shaContent, $Utf8NoBom)
    [System.IO.File]::WriteAllText((Join-Path $latestDir $shaFileName), $shaContent, $Utf8NoBom)

    $manifestObj = [ordered]@{
        version      = $Version
        versionName  = $Version
        versionCode  = $VersionCode
        title        = $releaseTitle
        notes        = $Notes
        apkUrl       = $apkFileName
        githubUrl    = $githubTagUrl
        githubApkUrl = $githubApkUrl
        sha256       = $sha256
        size         = $apkInfo.Length
        publishedAt  = [DateTimeOffset]::Now.ToString("yyyy-MM-ddTHH:mm:sszzz")
    }
    $manifestJson = ($manifestObj | ConvertTo-Json -Depth 4) + "`n"
    [System.IO.File]::WriteAllText((Join-Path $versionDir "latest.json"), $manifestJson, $Utf8NoBom)
    [System.IO.File]::WriteAllText((Join-Path $latestDir "latest.json"), $manifestJson, $Utf8NoBom)

    $notesTempFile = Join-Path $versionDir "RELEASE_NOTES.md"
    [System.IO.File]::WriteAllText($notesTempFile, $Notes + "`n", $Utf8NoBom)
    [System.IO.File]::WriteAllText((Join-Path $latestDir "RELEASE_NOTES.md"), $Notes + "`n", $Utf8NoBom)

    $sizeMb = [Math]::Round($apkInfo.Length / 1MB, 2)
    Write-Ok "已生成签名包 ($sizeMb MB) 与 latest.json"
    Write-Host "  版本归档: $versionDir"
    Write-Host "  镜像目录: $latestDir"
    Write-Host "  SHA-256:  $sha256"

    if ($SkipUpload) {
        Write-Step "6/6 已跳过 Git 推送与 GitHub Release 上传 (-SkipUpload)"
        $GradleModified = $false
        $ChangelogModified = $false
        exit 0
    }

    Write-Step "6/6 提交版本、推送 Tag 并发布 GitHub Release"
    Invoke-Git @("add", "app/build.gradle.kts", "app/src/main/assets/changelog.json") | Out-Null
    if ($UsedUpdateMd) {
        $OriginalUpdateMdText = [System.IO.File]::ReadAllText($UpdateMdFile, $Utf8NoBom)
        [System.IO.File]::WriteAllText($UpdateMdFile, $UpdateMdTemplate, $Utf8NoBom)
        $UpdateMdModified = $true
        Invoke-Git @("add", "UPDATE.md") | Out-Null
        Write-Ok "已重置 UPDATE.md 为下个版本模板"
    }
    $stagedDiff = Invoke-Git @("diff", "--cached", "--name-only")
    if ($stagedDiff.Output) {
        Invoke-Git @("commit", "-m", "release: $tagName") | Out-Null
        $GradleModified = $false
        $ChangelogModified = $false
        $UpdateMdModified = $false
        Write-Ok "已提交版本变更 (release: $tagName)"
    } else {
        $GradleModified = $false
        $ChangelogModified = $false
        $UpdateMdModified = $false
    }

    Invoke-Git @("tag", "-a", $tagName, "-m", $releaseTitle) | Out-Null
    Write-Ok "已创建标签 $tagName"

    Invoke-Git @("push", "origin", "HEAD") | Out-Null
    Invoke-Git @("push", "origin", $tagName) | Out-Null
    Write-Ok "已推送代码与标签到 origin"

    $ghCmd = Get-Command gh -ErrorAction SilentlyContinue
    $usedGh = $false
    if ($ghCmd) {
        $prevEap = $ErrorActionPreference
        $ErrorActionPreference = "Continue"
        try {
            & gh auth status 2>&1 | Out-Null
            $ghAuthCode = $LASTEXITCODE
        } finally {
            $ErrorActionPreference = $prevEap
        }
        if ($ghAuthCode -eq 0) {
            $ghAssets = @($versionApkPath)
            if ($versionExtraApkPath) { $ghAssets += $versionExtraApkPath }
            $ghAssets += $versionShaPath
            & gh release create $tagName @ghAssets `
                --repo "$owner/$repo" `
                --title $releaseTitle `
                --notes-file $notesTempFile
            if ($LASTEXITCODE -ne 0) { Fail "gh release create 失败" }
            $usedGh = $true
            Write-Ok "已通过 gh CLI 发布 GitHub Release: $githubTagUrl"
        }
    }

    if (-not $usedGh) {
        $token = Get-GitHubToken
        if (-not $token) {
            Write-Warn "未检测到 gh CLI、GITHUB_TOKEN 或 Git 凭据中的 GitHub Token。"
            Write-Host "可输入 GitHub Personal Access Token (需 repo 权限)，或直接回车跳过线上创建 Release："
            $sec = Read-Host "GitHub Token" -AsSecureString
            if ($sec.Length -gt 0) {
                $bstr = [Runtime.InteropServices.Marshal]::SecureStringToBSTR($sec)
                try { $token = [Runtime.InteropServices.Marshal]::PtrToStringAuto($bstr).Trim() }
                finally { [Runtime.InteropServices.Marshal]::ZeroFreeBSTR($bstr) }
            }
        }
        if (-not $token) {
            Write-Warn "已跳过 GitHub Release API 上传（Tag 已推送，本地 APK 与 latest.json 已生成）。"
            Write-Host "手动发布地址: https://github.com/$owner/$repo/releases/new?tag=$tagName"
            exit 0
        }

        $headers = @{
            Authorization          = "Bearer $token"
            Accept                 = "application/vnd.github+json"
            "X-GitHub-Api-Version" = "2022-11-28"
            "User-Agent"           = "stdu-app-release-script"
        }

        $payload = @{
            tag_name               = $tagName
            name                   = $releaseTitle
            body                   = $Notes
            draft                  = $false
            prerelease             = $false
            generate_release_notes = $false
        } | ConvertTo-Json -Depth 4
        $payloadBytes = $Utf8NoBom.GetBytes($payload)

        $releaseResp = Invoke-RestMethod `
            -Method Post `
            -Uri "https://api.github.com/repos/$owner/$repo/releases" `
            -Headers $headers `
            -ContentType "application/json; charset=utf-8" `
            -Body $payloadBytes

        $uploadBase = ($releaseResp.upload_url -replace "\{\?.*\}$", "")
        $uploadAssets = New-Object System.Collections.Generic.List[hashtable]
        $uploadAssets.Add(@{ Path = $versionApkPath; Name = $apkFileName; ContentType = "application/vnd.android.package-archive" })
        if ($versionExtraApkPath) {
            $uploadAssets.Add(@{ Path = $versionExtraApkPath; Name = $extraApkFileName; ContentType = "application/vnd.android.package-archive" })
        }
        $uploadAssets.Add(@{ Path = $versionShaPath; Name = $shaFileName; ContentType = "text/plain; charset=utf-8" })
        foreach ($asset in $uploadAssets) {
            Write-Host "正在上传附件: $($asset.Name) ..."
            $uploadUri = "${uploadBase}?name=$([Uri]::EscapeDataString($asset.Name))"
            Invoke-RestMethod `
                -Method Post `
                -Uri $uploadUri `
                -Headers $headers `
                -ContentType $asset.ContentType `
                -TimeoutSec 600 `
                -InFile $asset.Path | Out-Null
        }

        Write-Ok "已发布 GitHub Release: $($releaseResp.html_url)"
    }

    Write-Host ""
    Write-Ok "发布全部完成！请将以下目录中的文件同步上传到镜像站 /update/ 目录："
    Write-Host "  $latestDir" -ForegroundColor Yellow
    Write-Host "  - latest.json"
    Write-Host "  - $apkFileName"
    if ($versionExtraApkPath) {
        Write-Host "  - $extraApkFileName"
    }
} catch {
    Write-Host "[ERROR] $($_.Exception.Message)" -ForegroundColor Red
    exit 1
} finally {
    if ($GradleModified -and $null -ne $OriginalGradleText) {
        Write-Warn "构建/发布未完成，已自动还原 app/build.gradle.kts"
        [System.IO.File]::WriteAllText($GradleFile, $OriginalGradleText, $Utf8NoBom)
        Invoke-Git @("reset", "-q", "HEAD", "--", "app/build.gradle.kts") -AllowFailure | Out-Null
    }
    if ($ChangelogModified) {
        Write-Warn "已自动还原 app/src/main/assets/changelog.json"
        if ($ChangelogExisted -and $null -ne $OriginalChangelogText) {
            [System.IO.File]::WriteAllText($ChangelogAssetFile, $OriginalChangelogText, $Utf8NoBom)
        } elseif (Test-Path $ChangelogAssetFile) {
            Remove-Item -Force $ChangelogAssetFile
        }
        Invoke-Git @("reset", "-q", "HEAD", "--", "app/src/main/assets/changelog.json") -AllowFailure | Out-Null
    }
    if ($UpdateMdModified -and $null -ne $OriginalUpdateMdText) {
        Write-Warn "已自动还原 UPDATE.md"
        [System.IO.File]::WriteAllText($UpdateMdFile, $OriginalUpdateMdText, $Utf8NoBom)
        Invoke-Git @("reset", "-q", "HEAD", "--", "UPDATE.md") -AllowFailure | Out-Null
    }
    Pop-Location
}
