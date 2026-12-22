param(
    [ValidateSet("spider", "drone")]
    [string]$Entity = "spider",
    [ValidateSet("ai", "test")]
    [string]$Mode = "ai",
    [ValidateSet("easy", "medium", "hard")]
    [string]$Difficulty = "medium",
    [int]$Frames = 100,
    [double]$Dt = 0.0333333,
    [long]$Seed = 42,
    [double]$FloorY = -1.0,
    [string]$Out = "",
    [switch]$NoDrawlist,
    [switch]$SkipBuild,
    [switch]$SelfTest
)

$ErrorActionPreference = "Stop"

$SimDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$Root = Resolve-Path (Join-Path $SimDir "..\..")
$JbrBin = "C:\Program Files\Android\Android Studio\jbr\bin"
$Javac = Join-Path $JbrBin "javac.exe"
$Java = Join-Path $JbrBin "java.exe"
$ClassesDir = Join-Path $Root "build\sim\classes"

if (-not (Test-Path $Javac)) {
    throw "JBR javac not found at $Javac"
}

if (-not $SkipBuild) {
    if (Test-Path $ClassesDir) {
        Remove-Item -Recurse -Force $ClassesDir
    }
    New-Item -ItemType Directory -Force $ClassesDir | Out-Null

    $AppJavaDir = Join-Path $Root "app\src\main\java\com\goblinking\ar"
    $RealSources = @(
        (Join-Path $AppJavaDir "ArEntity3D.java"),
        (Join-Path $AppJavaDir "ArMonster3D.java"),
        (Join-Path $AppJavaDir "ArDrone3D.java"),
        (Join-Path $AppJavaDir "ArRoomObstacles.java"),
        (Join-Path $AppJavaDir "ArTestMotionPattern.java"),
        (Join-Path $AppJavaDir "ArDebugConfig.java"),
        (Join-Path $AppJavaDir "ArTuning.java"),
        (Join-Path $AppJavaDir "DepthSampler.java"),
        (Join-Path $AppJavaDir "GameState.java")
    )
    $StubSources = @(Get-ChildItem -Recurse -Filter "*.java" (Join-Path $SimDir "java\stubs") | ForEach-Object { $_.FullName })
    $RunnerSource = @(Join-Path $SimDir "java\SimRunner.java")
    $AllSources = $RealSources + $StubSources + $RunnerSource

    Write-Host "[sim] Compiling $($AllSources.Count) Java sources (--release 11)..."
    & $Javac --release 11 -encoding UTF-8 -d $ClassesDir $AllSources
    if ($LASTEXITCODE -ne 0) {
        throw "Sim javac failed (exit $LASTEXITCODE)"
    }
    Write-Host "[sim] Compiled cleanly -> $ClassesDir"
}

function Invoke-Sim([string]$Ent, [string]$Md, [long]$Sd, [int]$Fr, [string]$OutPath, [bool]$DisableDrawlist) {
    $runArgs = @(
        "-cp", $ClassesDir,
        "SimRunner",
        "--entity", $Ent,
        "--mode", $Md,
        "--difficulty", $Difficulty,
        "--frames", "$Fr",
        "--dt", ([string]::Format([System.Globalization.CultureInfo]::InvariantCulture, "{0}", $Dt)),
        "--seed", "$Sd",
        "--floor-y", ([string]::Format([System.Globalization.CultureInfo]::InvariantCulture, "{0}", $FloorY)),
        "--out", $OutPath
    )
    if ($DisableDrawlist) {
        $runArgs += "--no-drawlist"
    }
    & $Java $runArgs
    if ($LASTEXITCODE -ne 0) {
        throw "SimRunner failed (exit $LASTEXITCODE)"
    }
}

if ($SelfTest) {
    $SmokeRoot = Join-Path $Root "ai-sandbox\sim-out\stage2-selftest"
    if (Test-Path $SmokeRoot) {
        Remove-Item -Recurse -Force $SmokeRoot
    }

    foreach ($ent in @("spider", "drone")) {
        foreach ($md in @("ai", "test")) {
            $dirA = Join-Path $SmokeRoot "${ent}_${md}_s42_a"
            $dirB = Join-Path $SmokeRoot "${ent}_${md}_s42_b"
            $dirC = Join-Path $SmokeRoot "${ent}_${md}_s99"

            Invoke-Sim $ent $md 42 $Frames $dirA $false
            Invoke-Sim $ent $md 42 $Frames $dirB $false
            Invoke-Sim $ent $md 99 $Frames $dirC $false

            $traceA = (Get-FileHash -Algorithm SHA256 (Join-Path $dirA "trace.csv")).Hash
            $traceB = (Get-FileHash -Algorithm SHA256 (Join-Path $dirB "trace.csv")).Hash
            $drawA  = (Get-FileHash -Algorithm SHA256 (Join-Path $dirA "drawlist.jsonl")).Hash
            $drawB  = (Get-FileHash -Algorithm SHA256 (Join-Path $dirB "drawlist.jsonl")).Hash
            $traceC = (Get-FileHash -Algorithm SHA256 (Join-Path $dirC "trace.csv")).Hash

            if ($traceA -ne $traceB -or $drawA -ne $drawB) {
                throw "Determinism FAILED for $ent ($md): seed 42 runs differ!"
            }
            if ($traceA -eq $traceC) {
                throw "Seed variance FAILED for $ent ($md): seed 42 and 99 produced identical trace!"
            }

            $traceLines = (Get-Content (Join-Path $dirA "trace.csv")).Count
            $drawLines  = (Get-Content (Join-Path $dirA "drawlist.jsonl")).Count
            $drawBytes  = (Get-Item (Join-Path $dirA "drawlist.jsonl")).Length
            $traceBytes = (Get-Item (Join-Path $dirA "trace.csv")).Length
            Write-Host "[OK] $ent/${md}: deterministic=YES, seedDiff=YES, traceLines=$traceLines ($traceBytes B), drawLines=$drawLines ($drawBytes B)"
        }
    }
    Write-Host "[sim] Stage 2 self-test PASSED."
} else {
    if ([string]::IsNullOrWhiteSpace($Out)) {
        $Out = Join-Path $Root "ai-sandbox\sim-out\${Entity}_${Mode}_s${Seed}"
    }
    Invoke-Sim $Entity $Mode $Seed $Frames $Out ([bool]$NoDrawlist)
}
