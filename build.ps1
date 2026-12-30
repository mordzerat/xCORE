param(
    [string]$Game = $env:STARSECTOR_HOME,
    [string]$Jdk = $env:JAVA_HOME,
    [switch]$Test,
    [switch]$Package,
    [switch]$FastRendering
)
$ErrorActionPreference = 'Stop'
if (-not $Game -or -not (Test-Path -LiteralPath "$Game\starsector-core\starfarer.api.jar" -PathType Leaf)) {
    throw 'Set STARSECTOR_HOME or pass -Game to the Starsector installation containing starsector-core\starfarer.api.jar.'
}
foreach ($tool in 'java.exe','javac.exe','jar.exe') {
    if (-not $Jdk -or -not (Test-Path -LiteralPath "$Jdk\bin\$tool" -PathType Leaf)) {
        throw "Set JAVA_HOME or pass -Jdk to a JDK containing bin\$tool."
    }
}
$Game = (Resolve-Path -LiteralPath $Game).ProviderPath
$Jdk = (Resolve-Path -LiteralPath $Jdk).ProviderPath
$coreDir = Join-Path $Game 'starsector-core'
if ($FastRendering -and ($Test -or $Package) -and -not (Test-Path -LiteralPath "$coreDir\fr.jar" -PathType Leaf)) {
    throw '-FastRendering requires an installed starsector-core\fr.jar.'
}
$meta = Get-Content -Raw "$PSScriptRoot\mod_info.json" | ConvertFrom-Json
$core = "$coreDir\*"
$asm = "$PSScriptRoot\agent\lib\asm-9.1.jar;$PSScriptRoot\agent\lib\asm-tree-9.1.jar"
$work = "$PSScriptRoot\build\$(New-Guid)"
New-Item -ItemType Directory -Path $work | Out-Null

function Build([string]$Part, [string]$Classpath, [string]$Jar, [string]$Manifest) {
    $files = Get-ChildItem "$PSScriptRoot\src\$Part" -Recurse -Filter *.java
    & "$Jdk\bin\javac.exe" --release 17 -encoding UTF-8 -proc:none -classpath $Classpath -d "$work\$Part" $files.FullName
    if ($LASTEXITCODE) { throw "Compilation of $Part failed" }
    $target = Join-Path $PSScriptRoot $Jar
    New-Item -Type Directory -Force (Split-Path $target) | Out-Null
    if ($Manifest) {
        $Manifest | Set-Content -LiteralPath "$work\manifest.txt" -Encoding ascii
        & "$Jdk\bin\jar.exe" --create --file $target --manifest "$work\manifest.txt" -C "$work\$Part" .
    } else { & "$Jdk\bin\jar.exe" --create --file $target -C "$work\$Part" . }
    if ($LASTEXITCODE) { throw "JAR creation of $Part failed" }
}
Build plugin $core $meta.jars[0]
Build agent $core 'agent\xCORE-agent.jar' "Agent-Class: xcore.agent.Agent`nCan-Retransform-Classes: true"
Build patcher $asm 'agent\lib\patcher.jar'

if ($Test -or $Package) {
    $plugin = Join-Path $PSScriptRoot $meta.jars[0]
    $agent = "$PSScriptRoot\agent\xCORE-agent.jar"
    $testClasspath = "$plugin;$agent;$core"
    $tests = Get-ChildItem "$PSScriptRoot\tests" -Recurse -Filter *.java
    & "$Jdk\bin\javac.exe" --release 17 -proc:none -encoding UTF-8 -classpath $testClasspath -d "$work\tests" $tests.FullName
    if ($LASTEXITCODE) { throw 'Test compilation failed' }
    & "$Jdk\bin\java.exe" -ea -classpath "$work\tests;$plugin" xcore.JobQueueTest
    if ($LASTEXITCODE) { throw 'JobQueueTest failed' }
    & "$Jdk\bin\java.exe" -ea -classpath "$work\tests;$plugin;$core" xcore.JobsLifecycleTest
    if ($LASTEXITCODE) { throw 'JobsLifecycleTest failed' }
    # The game's obfuscated classes only load without bytecode verification, which is how the game starts too.
    $options = @('-ea', '-XX:+UnlockDiagnosticVMOptions', '-XX:-BytecodeVerificationLocal', '-XX:-BytecodeVerificationRemote',
        '-Djava.awt.headless=true', "-Djava.library.path=$coreDir\native\windows")
    foreach ($testName in 'TunerTest','NearbySetTest','PatchTest') {
        $useRenderer = $FastRendering -and $testName -eq 'PatchTest'
        $extra = @()
        if ($useRenderer) {
            $extra = @('-Dlog4j.defaultInitOverride=true', '-javaagent:fr.jar')
            # Fast Rendering reads starfarer_obf.jar relative to the working directory.
            Push-Location -LiteralPath $coreDir
        }
        try {
            & "$Jdk\bin\java.exe" @options @extra -classpath "$work\tests;$testClasspath" "xcore.agent.$testName" $agent
            if ($LASTEXITCODE) { throw "$testName failed" }
        } finally {
            if ($useRenderer) { Pop-Location }
        }
    }
}
if ($Package) {
    # The ZIP carries its complete source, including the build script, as the AGPL requires.
    $stage = "$work\xCORE"
    New-Item -ItemType Directory -Path $stage | Out-Null
    foreach ($name in 'mod_info.json','README.md','LICENSE','NOTICE.md','CONTRIBUTING.md','CONTRIBUTOR-AGREEMENT.md','CONTRIBUTORS.md','build.ps1','docs','src','tests','data','agent','jars') {
        Copy-Item -LiteralPath (Join-Path $PSScriptRoot $name) -Destination $stage -Recurse
    }
    New-Item -Type Directory -Force "$PSScriptRoot\release" | Out-Null
    $zip = "$PSScriptRoot\release\xCORE-$($meta.version).zip"
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    if (Test-Path -LiteralPath $zip) { Remove-Item -LiteralPath $zip }
    [IO.Compression.ZipFile]::CreateFromDirectory($stage, $zip, [IO.Compression.CompressionLevel]::Optimal, $true)
    $archive = [IO.Compression.ZipFile]::OpenRead($zip)
    try {
        foreach ($file in 'mod_info.json','LICENSE','NOTICE.md','data/config/settings.json','agent/xCORE-agent.jar','agent/lib/patcher.jar','agent/lib/asm-9.1.jar','agent/lib/asm-tree-9.1.jar','agent/lib/ASM-LICENSE.txt',$meta.jars[0]) {
            if (!$archive.GetEntry("xCORE/$file")) { throw "Missing $file" }
        }
        $count = $archive.Entries.Count
    } finally { $archive.Dispose() }
    if ($count -ne (Get-ChildItem -LiteralPath $stage -File -Recurse).Count) { throw 'Unexpected package contents' }
    $digest = (Get-FileHash -LiteralPath $zip).Hash.ToLowerInvariant()
    "$digest  $([IO.Path]::GetFileName($zip))`n" | Set-Content -LiteralPath "$zip.sha256" -Encoding ascii -NoNewline
    Write-Output "Verified $count files. SHA-256 $digest"
    Write-Output $zip
}
