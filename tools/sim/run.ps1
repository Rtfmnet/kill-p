param(
    [string]$Scene = "room_test",
    [string]$Paths = "room_walk,room_pan",
    [string]$Rec = "",
    [string]$Entities = "spider,drone",
    [ValidateSet("ai", "test")]
    [string]$Mode = "ai",
    [ValidateSet("easy", "medium", "hard")]
    [string]$Difficulty = "medium",
    [long]$Seed = 42,
    [int]$NoiseSeed = 101,
    [int]$MaxConfigs = 36,
    [string]$OutTag = "",
    [string]$Video = "",
    [string]$VideoFeed = "",
    [int]$VideoMaxFrames = 0,
    [string]$VideoEntities = "",
    [switch]$ForceDepth,
    [switch]$SkipBuild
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

    Write-Host "[run] Compiling $($AllSources.Count) Java sources (--release 11)..."
    & $Javac --release 11 -encoding UTF-8 -d $ClassesDir $AllSources
    if ($LASTEXITCODE -ne 0) {
        throw "Sim javac failed (exit $LASTEXITCODE)"
    }
}

$UseRec = -not [string]::IsNullOrWhiteSpace($Rec)
if ([string]::IsNullOrWhiteSpace($OutTag)) {
    if ($UseRec) {
        $OutTag = "sweep_rec_" + (Get-Date -Format "yyyyMMdd_HHmmss")
    } else {
        $OutTag = "sweep_${Scene}_" + (Get-Date -Format "yyyyMMdd_HHmmss")
    }
}
$OutDir = Join-Path $Root "ai-sandbox\sim-out\$OutTag"

$PyArgs = @(
    (Join-Path $SimDir "sweep.py"),
    "--entities", $Entities,
    "--mode", $Mode,
    "--difficulty", $Difficulty,
    "--seed", "$Seed",
    "--max-configs", "$MaxConfigs",
    "--classes-dir", $ClassesDir,
    "--java-bin", $Java,
    "--out-dir", $OutDir
)

if ($UseRec) {
    $PyArgs += @(
        "--rec", $Rec,
        "--sim-in", (Join-Path $Root "ai-sandbox\sim-in")
    )
} else {
    $ScenePath = if (Test-Path $Scene) { $Scene } else { Join-Path $SimDir "scenes\$Scene.json" }
    $PathFiles = @()
    foreach ($p in ($Paths -split ",")) {
        $pt = $p.Trim()
        if ([string]::IsNullOrWhiteSpace($pt)) { continue }
        if (Test-Path $pt) {
            $PathFiles += (Resolve-Path $pt).Path
        } else {
            $PathFiles += (Join-Path $SimDir "paths\$pt.json")
        }
    }
    $PathsArg = $PathFiles -join ","
    $PyArgs += @(
        "--scene", $ScenePath,
        "--paths", $PathsArg,
        "--noise-seed", "$NoiseSeed",
        "--cache-dir", (Join-Path $Root "ai-sandbox\sim-cache")
    )
    if ($ForceDepth) {
        $PyArgs += "--force-depth"
    }
}

Write-Host "[run] Executing sweep ($MaxConfigs configs) -> $OutDir"
& python @PyArgs
if ($LASTEXITCODE -ne 0) {
    throw "sweep.py failed (exit $LASTEXITCODE)"
}

Write-Host ""
Get-Content (Join-Path $OutDir "top3.md")

if (-not [string]::IsNullOrWhiteSpace($Video)) {
    $RenderArgs = @(
        (Join-Path $SimDir "render.py"),
        "--out-dir", $OutDir,
        "--video", $Video,
        "--classes-dir", $ClassesDir,
        "--java-bin", $Java,
        "--cache-dir", (Join-Path $Root "ai-sandbox\sim-cache"),
        "--sim-in", (Join-Path $Root "ai-sandbox\sim-in"),
        "--max-frames", "$VideoMaxFrames"
    )
    if (-not [string]::IsNullOrWhiteSpace($VideoFeed)) {
        $RenderArgs += @("--video-feed", $VideoFeed)
    }
    if (-not [string]::IsNullOrWhiteSpace($VideoEntities)) {
        $RenderArgs += @("--entities", $VideoEntities)
    }
    if (-not $UseRec -and (Test-Path $ScenePath)) {
        $RenderArgs += @("--scene", $ScenePath)
    }
    Write-Host ""
    Write-Host "[run] Rendering video ($Video) -> $(Join-Path $OutDir 'videos')"
    & python @RenderArgs
    if ($LASTEXITCODE -ne 0) {
        throw "render.py failed (exit $LASTEXITCODE)"
    }
}
