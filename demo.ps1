# Marshal demo launcher for Windows (Windows PowerShell 5.1 or PowerShell 7). Same steps as ./demo:
#   1. a Java 21+ already installed   2. a portable Java 21 in .marshal-jdk\ (asks first; checksum verified)
#   3. Docker, if running             4. the browser-only ways in
# usage: .\demo.cmd [demo|ci|chaos|doctor] [--yes] [--docker]
param([string]$Mode = "demo", [Parameter(ValueFromRemainingArguments = $true)][string[]]$Rest = @())
$ErrorActionPreference = "Continue"
Set-Location -LiteralPath $PSScriptRoot
$Yes = $Rest -contains "--yes"; $ForceDocker = $Rest -contains "--docker"
$Repo = "https://github.com/webbervida/marshal"; $Pages = "https://webbervida.github.io/marshal"

function Say($m) { Write-Host $m }
function Step($m) { Write-Host ""; Write-Host "== $m" }
function Ways-In {
  Say "Everything the demo shows is also readable without running anything:"
  Say "  - The recorded runs, as web pages: $Pages/evidence/ (timeline, every attempt, approval and gate, metrics, raw log)"
  Say "  - The repository's README, which starts with a one-picture overview: $Repo"
  Say "  - Or run it in the cloud with nothing installed: on $Repo, Code > Codespaces > Create codespace, then ./demo"
}
function Browser-Only { Say ""; Say "Nothing on this machine can run the demo, and that is fine."; Ways-In; exit 1 }
function Java-Major($exe) {
  try { $out = & $exe -version 2>&1 | Out-String } catch { return 0 }
  if ($out -match 'version "(\d+)') { return [int]$Matches[1] } else { return 0 }
}

if (@("demo", "ci", "chaos", "doctor") -notcontains $Mode) { Say "usage: .\demo.cmd [demo|ci|chaos|doctor] [--yes] [--docker]"; exit 2 }

Step "Looking at this machine"
$arch = $env:PROCESSOR_ARCHITECTURE
Say "  system:      Windows $([Environment]::OSVersion.Version) $arch"
if (-not (Test-Path "dist\marshal.jar")) { Say "  dist\marshal.jar is missing: this folder is not a complete copy of $Repo"; exit 1 }

# ---- Java 21+ ----
$candidates = @()
$candidates += Get-ChildItem ".marshal-jdk\*\bin\java.exe" -ErrorAction SilentlyContinue | ForEach-Object FullName
if ($env:JAVA_HOME) { $candidates += Join-Path $env:JAVA_HOME "bin\java.exe" }
$onPath = Get-Command java.exe -ErrorAction SilentlyContinue; if ($onPath) { $candidates += $onPath.Source }
foreach ($root in @("$env:ProgramFiles\Eclipse Adoptium", "$env:ProgramFiles\Java", "$env:ProgramFiles\Microsoft",
                    "$env:ProgramFiles\Zulu", "$env:ProgramFiles\Amazon Corretto", "$env:ProgramFiles\BellSoft",
                    "$env:LOCALAPPDATA\Programs\Eclipse Adoptium")) {
  $candidates += Get-ChildItem "$root\*\bin\java.exe" -ErrorAction SilentlyContinue | ForEach-Object FullName
}
$java = $null; $seen = @()
foreach ($j in $candidates) {
  if (-not (Test-Path -LiteralPath $j)) { continue }
  $v = Java-Major $j; if ($v -eq 0) { continue }
  $seen += "$j (Java $v)"
  if ($v -ge 21) { $java = $j; break }
}
if ($java) { Say "  java:        $java (Java $(Java-Major $java)): OK" }
elseif ($seen.Count) { Say "  java:        only older versions found: $($seen -join ', '); Marshal needs 21 or newer" }
else { Say "  java:        not found" }

# ---- ssh-keygen (Windows 10 and 11 ship it as the OpenSSH Client feature) ----
$ssh = Get-Command ssh-keygen.exe -ErrorAction SilentlyContinue
if (-not $ssh -and (Test-Path "$env:WINDIR\System32\OpenSSH\ssh-keygen.exe")) {
  $env:PATH = "$env:WINDIR\System32\OpenSSH;$env:PATH"; $ssh = Get-Command ssh-keygen.exe -ErrorAction SilentlyContinue
}
if ($ssh) {
  # Signing needs OpenSSH 8.1 or newer (ssh-keygen -Y); older builds reject -Y as an unknown option.
  $probe = & $ssh.Source -Y 2>&1 | Out-String
  if ($probe -match 'unknown option|illegal option|invalid option') {
    Say "  ssh-keygen:  $($ssh.Source) is older than OpenSSH 8.1 and cannot sign (-Y)"; $ssh = $null
  } else { Say "  ssh-keygen:  $($ssh.Source): OK" }
} else { Say "  ssh-keygen:  not found (the OpenSSH Client feature; the demo signs each approval with it)" }

# ---- Docker ----
$dockerOk = $false
if (Get-Command docker.exe -ErrorAction SilentlyContinue) {
  docker info *> $null; if ($LASTEXITCODE -eq 0) { $dockerOk = $true; Say "  docker:      installed and running" }
  else { Say "  docker:      installed but not running" }
} else { Say "  docker:      not installed" }

if ($Mode -eq "doctor") { Say ""; Say "Doctor only: nothing was run."; exit 0 }

switch ($Mode) {
  "demo"  { $jargs = @("demo", "--recording", "recordings/scenario-a") }
  "ci"    { $jargs = @("demo", "--recording", "recordings/scenario-a", "--yes", "--speed", "1000") }
  "chaos" { $jargs = @("chaos") }
}
$needsSsh = $Mode -ne "chaos"

function Run-Docker {
  Step "Running in Docker (the image brings Java 21, ssh-keygen and make; first pull is about 1 GB)"
  docker run --rm -it -v "${PWD}:/workspaces/marshal" -w /workspaces/marshal mcr.microsoft.com/devcontainers/java:21 java -jar dist/marshal.jar @jargs
  $rc = $LASTEXITCODE; if ($rc -eq 0) { exit 0 }
  Say ""; Say "== The demo did not run in Docker either (exit $rc; the lines above say why). The project itself is not affected."
  Ways-In; exit $rc
}

function Portable-Java {
  $a = if ($arch -eq "ARM64") { "aarch64" } else { "x64" }
  if (-not $Yes) {
    if (-not [Environment]::UserInteractive) { Say "  Re-run with --yes to allow the portable Java download."; return $null }
    $ok = Read-Host "  Download a portable Java 21 (about 50 MB, Eclipse Temurin) into $PWD\.marshal-jdk? Nothing is installed system-wide. [Y/n]"
    if ($ok -match '^(n|no)$') { return $null }
  }
  try {
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    $ProgressPreference = "SilentlyContinue"
    $assets = Invoke-RestMethod "https://api.adoptium.net/v3/assets/latest/21/hotspot?os=windows&architecture=$a&image_type=jre&vendor=eclipse"
    $pkg = $assets[0].binary.package
    Say "  downloading $($pkg.link)"
    $zip = Join-Path $env:TEMP "marshal-jre.zip"
    Invoke-WebRequest -UseBasicParsing $pkg.link -OutFile $zip
    $got = (Get-FileHash -Algorithm SHA256 $zip).Hash.ToLower()
    if ($got -ne $pkg.checksum.ToLower()) { Say "  Checksum mismatch: refusing to use the download."; return $null }
    Say "  checksum verified ($got)"
    if (Test-Path ".marshal-jdk") { Remove-Item -Recurse -Force ".marshal-jdk" }
    Expand-Archive -Path $zip -DestinationPath ".marshal-jdk" -Force
    Remove-Item $zip -ErrorAction SilentlyContinue
    return (Get-ChildItem ".marshal-jdk\*\bin\java.exe" | Select-Object -First 1).FullName
  } catch {
    Say "  Could not download a portable Java: $($_.Exception.Message)"; return $null
  }
}

if ($ForceDocker) { if ($dockerOk) { Run-Docker }; Say "Docker is not available here."; Browser-Only }
if ($needsSsh -and -not $ssh) {
  # Java alone cannot run this mode here, so do not download it for nothing.
  if ($dockerOk) { Run-Docker }
  Say ""
  Say "This mode signs each approval with ssh-keygen (OpenSSH 8.1 or newer), which this machine lacks."
  Say "Turn on the 'OpenSSH Client' optional feature (Settings > System > Optional features), or run"
  Say "'.\demo.cmd chaos', which needs only Java and downloads it if needed."
  Say ""; Ways-In; exit 1
}
if (-not $java) { Step "No Java 21 here: trying a portable one"; $java = Portable-Java; if ($java) { Say "  java:        ${java}: OK" } }
if ($java -and ((-not $needsSsh) -or $ssh)) {
  Step "Running with $java"
  if ($Mode -eq "demo") { Say "At each human gate: a to approve, r <reason> to reject, q to quit." }
  & $java -jar dist\marshal.jar @jargs
  $rc = $LASTEXITCODE
  if ($rc -eq 0) { exit 0 }
  Say ""; Say "== The demo stopped with an error on this machine (exit $rc). The project itself is not affected."
  Say "What this launcher found is printed at the top; the lines just above are the error."
  if ($dockerOk) { Say "Docker is running here, so this may work instead: .\demo.cmd $Mode --docker" }
  Ways-In; exit $rc
}
if ($dockerOk) { Run-Docker }
Browser-Only
