#Requires -Version 7.0
<#
Build with PowerShell 7 and JDK 25: pwsh -File .\build.ps1
Set JAVA_HOME to the JDK directory or pass -JdkHome. Dependencies are checked
against pinned digests. With a populated cache the build works offline.
#>
[CmdletBinding()]
param(
    [string]$JdkHome = $env:JAVA_HOME,
    [string]$Cache = (Join-Path $env:LOCALAPPDATA 'InvestTracker-build'),
    [switch]$SkipTests
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'
$Cache = [IO.Path]::GetFullPath($Cache)
$outputName = 'InvestTracker-0.3.0-beta.1+mc26.3.jar'

function Get-InvestTrackerJdk {
    $pathJavac = Get-Command javac.exe -CommandType Application -ErrorAction SilentlyContinue |
        Select-Object -First 1
    $candidates = @($JdkHome, (Join-Path $Cache 'jdk-25.0.5.1+2'))
    if ($pathJavac) { $candidates += (Get-Item -LiteralPath $pathJavac.Path).Directory.Parent.FullName }
    foreach ($candidate in $candidates) {
        if (!$candidate) { continue }
        $bin = Join-Path $candidate 'bin'
        if (!(Test-Path -LiteralPath "$bin/javac.exe" -PathType Leaf) -or
            !(Test-Path -LiteralPath "$bin/java.exe" -PathType Leaf) -or
            !(Test-Path -LiteralPath "$bin/jar.exe" -PathType Leaf)) { continue }
        $version = & "$bin/javac.exe" -version
        if ($LASTEXITCODE -eq 0 -and $version -match '^javac 25(\.|$)') { return $bin }
    }
    throw 'JDK 25 is required. Set JAVA_HOME or specify -JdkHome pointing to JDK 25.'
}

function Get-InvestTrackerDependency {
    param([string]$Name, [string]$Uri, [string]$Hash, [string]$Algorithm = 'SHA256')
    $destination = Join-Path $Cache $Name
    if ((Test-Path -LiteralPath $destination -PathType Leaf) -and
        (Get-FileHash -LiteralPath $destination -Algorithm $Algorithm).Hash -eq $Hash) {
        return $destination
    }
    Write-Host "Fetching $Name"
    $download = Join-Path $work 'artifact.download'
    Invoke-WebRequest -Uri $Uri -OutFile $download -MaximumRetryCount 2 -RetryIntervalSec 3 -TimeoutSec 180
    if ((Get-FileHash -LiteralPath $download -Algorithm $Algorithm).Hash -ne $Hash) {
        throw "Digest mismatch for $Name from $Uri."
    }
    [IO.File]::Copy($download, $destination, $true)
    return $destination
}

function Get-InvestTrackerFabricModules {
    param([string]$Bundle)
    $modules = Join-Path $Cache 'META-INF/jars'
    [void][IO.Directory]::CreateDirectory($modules)
    $api = [IO.Compression.ZipFile]::OpenRead($Bundle)
    try {
        foreach ($entry in $api.Entries) {
            if ($entry.FullName -notmatch '^META-INF/jars/[^/\\]+\.jar$') { continue }
            $file = Join-Path $modules $entry.Name
            $stream = $entry.Open()
            try { $expected = (Get-FileHash -InputStream $stream -Algorithm SHA256).Hash }
            finally { $stream.Dispose() }
            if (!(Test-Path -LiteralPath $file -PathType Leaf) -or
                (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash -ne $expected) {
                [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $file, $true)
            }
            $file
        }
    } finally { $api.Dispose() }
}

$bin = Get-InvestTrackerJdk
$tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
$workName = 'InvestTracker-' + [guid]::NewGuid().ToString('N')
$work = Join-Path $tempRoot $workName
[void][IO.Directory]::CreateDirectory($work)
try {
    [void][IO.Directory]::CreateDirectory((Join-Path $Cache 'libs'))
    # The release manifest pins the Minecraft client and all compile-time library URLs and SHA-1s.
    $manifest = Get-InvestTrackerDependency 'version.json' `
        'https://piston-meta.mojang.com/v1/packages/8a56e718e635b6285e362744be29149f3402cc6c/26.3.json' `
        '3D134EE4B2FCF6D85EB5703C1C896774CC3D5F8EE8DF42F9597911F1D32AEAF4'
    $version = Get-Content -Raw -LiteralPath $manifest -Encoding UTF8 | ConvertFrom-Json
    $deps = @(
        Get-InvestTrackerDependency 'client.jar' $version.downloads.client.url $version.downloads.client.sha1 'SHA1'
        Get-InvestTrackerDependency 'libs/loader.jar' `
            'https://maven.fabricmc.net/net/fabricmc/fabric-loader/0.20.1/fabric-loader-0.20.1.jar' `
            'D0C5A082E07410AAFF9DE7AB196AA6B4236002870F9BA3AD5C1260FCCE5110AD'
    )
    $compileLibs = 'authlib', 'brigadier', 'datafixerupper', 'fastutil', 'gson', 'guava',
        'jna', 'jna-platform', 'joml', 'jspecify', 'lwjgl', 'slf4j-api'
    foreach ($lib in $version.libraries) {
        $parts = $lib.name.Split(':')
        if ($parts.Length -ne 3 -or $parts[1] -notin $compileLibs) { continue }
        $artifact = $lib.downloads.artifact
        $deps += Get-InvestTrackerDependency "libs/$($parts[1]).jar" $artifact.url $artifact.sha1 'SHA1'
    }
    $apiBundle = Get-InvestTrackerDependency 'fabric.jar' `
        'https://cdn.modrinth.com/data/P7dR8mSH/versions/uim1dISX/fabric-api-0.170.0%2B26.3.jar' `
        'B09D2387498D66F1ABAF68A88AD7D26E9F59D2A3EB75E6F7C4CD25B4972CE63B'
    $deps += @(Get-InvestTrackerFabricModules $apiBundle)
    # Fabric loads only mod jars from jars[]. Add metadata to a private copy and
    # keep the upstream JDBC code, native libraries and license files intact.
    $sqlite = Get-InvestTrackerDependency 'libs/sqlite-jdbc.jar' `
        'https://repo.maven.apache.org/maven2/org/xerial/sqlite-jdbc/3.55.0.0/sqlite-jdbc-3.55.0.0.jar' `
        'E3C658125A6FAF6399BAA84BB4418C739F4EAB8266BE9648C0C1A0DF97EC2C0F'
    $nested = Join-Path $work 'nested'
    [void][IO.Directory]::CreateDirectory((Join-Path $nested 'META-INF/jars'))
    $driver = Join-Path $nested 'META-INF/jars/sqlite-jdbc.jar'
    [IO.File]::Copy($sqlite, $driver)
    $archive = [IO.Compression.ZipFile]::Open($driver, [IO.Compression.ZipArchiveMode]::Update)
    try {
        $meta = $archive.CreateEntry('fabric.mod.json')
        $meta.LastWriteTime = [DateTimeOffset]'2026-01-01T00:00:00Z'
        $writer = [IO.StreamWriter]::new($meta.Open(), [Text.UTF8Encoding]::new($false))
        try {
            $writer.Write('{"schemaVersion":1,"id":"org_xerial_sqlite-jdbc","version":"3.55.0.0","name":"SQLite JDBC","environment":"client","license":["Apache-2.0","BSD-2-Clause"]}')
        } finally { $writer.Dispose() }
    } finally { $archive.Dispose() }
    $deps += $driver
    $cp = $deps -join [IO.Path]::PathSeparator
    $resources = Join-Path $PSScriptRoot 'src/main/resources'
    $classes = Join-Path $work 'main'
    $sources = @(Get-ChildItem -LiteralPath "$PSScriptRoot/src/main/java" -Filter '*.java' -File -Recurse |
        Sort-Object FullName | Select-Object -ExpandProperty FullName)
    $options = '--release', '25', '-encoding', 'UTF-8', '-proc:none'
    Write-Host "Compiling $($sources.Count) source files for Minecraft $($version.id)"
    & "$bin/javac.exe" @options -classpath $cp -d $classes @sources
    if ($LASTEXITCODE) { throw 'Mod compilation failed.' }

    if (!$SkipTests) {
        $testRoot = Join-Path $PSScriptRoot 'src/test/java'
        $tests = @(Get-ChildItem -LiteralPath $testRoot -Filter '*.java' -File -Recurse |
            Sort-Object FullName | Select-Object -ExpandProperty FullName)
        $testClasses = Join-Path $work 'tests'
        $testCp = "$classes;$resources;$cp"
        & "$bin/javac.exe" @options -classpath $testCp -d $testClasses @tests
        if ($LASTEXITCODE) { throw 'Test compilation failed.' }
        foreach ($test in $tests) {
            if (!$test.EndsWith('Test.java')) { continue }
            $relative = [IO.Path]::GetRelativePath($testRoot, $test)
            $testClass = ($relative -replace '\.java$', '') -replace '[/\\]', '.'
            & "$bin/java.exe" -ea -classpath "$testClasses;$testCp" $testClass
            if ($LASTEXITCODE) { throw "Failed test: $testClass" }
        }
    }

    if (!(Test-Path -LiteralPath "$resources/fabric.mod.json" -PathType Leaf)) {
        throw 'Missing fabric.mod.json.'
    }
    # Fixed timestamps and no generated manifest. Only the JDBC dependency is bundled.
    $jar = Join-Path $work $outputName
    & "$bin/jar.exe" --create --no-manifest --date=2026-01-01T00:00:00Z --file $jar -C $classes . -C $resources . -C $PSScriptRoot LICENSE -C $nested .
    if ($LASTEXITCODE) { throw 'Packaging failed.' }
    $dist = Join-Path $PSScriptRoot 'dist'
    [void][IO.Directory]::CreateDirectory($dist)
    $target = Join-Path $dist $outputName
    [IO.File]::Copy($jar, $target, $true)
    Write-Host "Built $target"
    Write-Host "SHA256 $((Get-FileHash -LiteralPath $target).Hash)"
} finally {
    $resolved = (Resolve-Path -LiteralPath $work).ProviderPath
    if ([IO.Path]::GetRelativePath($tempRoot, $resolved) -ceq $workName -and
        !(Get-Item -LiteralPath $resolved).LinkType) {
        Remove-Item -Recurse -Force -LiteralPath $resolved
    }
}
