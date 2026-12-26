param([string]$DependencyClasspath = '')
$ErrorActionPreference = 'Stop'
$taskRepo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$taskSourceDir = Join-Path $taskRepo 'server/src/main/java/cn/edu/nju/legal'
$taskTest = Join-Path $taskRepo 'server/src/test/java/cn/edu/nju/legal/formal/FormalTaskServiceTest.java'
$taskJdk = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin' } else { Split-Path -Parent (Get-Command javac).Source }
$taskTemp = Join-Path ([System.IO.Path]::GetTempPath()) ('formal-stage1-' + [Guid]::NewGuid().ToString('N'))
[void][System.IO.Directory]::CreateDirectory($taskTemp)
try {
    # With no shared Maven dependencies, run the plain-JDK service scenarios.
    $taskSources = @(Get-ChildItem -LiteralPath (Join-Path $taskSourceDir 'formal'),(Join-Path $taskSourceDir 'exchange') -Filter '*.java' -File |
        Where-Object { $_.Name -notlike '*Controller.java' -and $_.Name -notin @('JacksonExchangeJson.java','FormalConfiguration.java','PlatformAdapter.java') -and $_.Name -notlike '*Mapper.java' -and $_.Name -notlike 'MyBatis*.java' } | ForEach-Object FullName)
    $taskClasspath = $taskTemp
    if ($DependencyClasspath) {
        $taskClasspath = "$taskTemp;$DependencyClasspath"
        $taskSources = @(Get-ChildItem -LiteralPath (Join-Path $taskSourceDir 'formal'),(Join-Path $taskSourceDir 'exchange') -Filter '*.java' -File | Where-Object { $_.Name -notin @('FormalConfiguration.java','PlatformAdapter.java') } | ForEach-Object FullName)
        $taskTests = @(Get-ChildItem -LiteralPath (Split-Path -Parent $taskTest) -Filter '*.java' -File | ForEach-Object FullName)
        & (Join-Path $taskJdk 'javac.exe') -encoding UTF-8 -cp $DependencyClasspath -d $taskTemp @taskSources @taskTests
    } else {
        & (Join-Path $taskJdk 'javac.exe') -encoding UTF-8 -d $taskTemp @taskSources $taskTest (Join-Path (Split-Path -Parent $taskTest) 'FormalWorkspaceServiceTest.java') (Join-Path (Split-Path -Parent $taskTest) 'FormalReviewServiceTest.java') (Join-Path (Split-Path -Parent $taskTest) 'FormalIntegrationServiceTest.java')
    }
    if ($LASTEXITCODE -ne 0) { throw 'Formal stage-one compilation failed' }
    & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalTaskServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Formal stage-one tests failed' }
    & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalWorkspaceServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Formal stage-two tests failed' }
    & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalReviewServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Formal stage-three tests failed' }
    & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalIntegrationServiceTest
    if ($LASTEXITCODE -ne 0) { throw 'Formal integration regression tests failed' }
    if ($DependencyClasspath) {
        & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalTaskControllerCheck
        if ($LASTEXITCODE -ne 0) { throw 'Formal HTTP adapter check failed' }
        & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalTaskMapperCheck (Join-Path $taskRepo 'server/src/main/resources/mapper/formal/FormalTaskMapper.xml')
        if ($LASTEXITCODE -ne 0) { throw 'Formal MyBatis mapper check failed' }
        & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalWorkspaceChecks (Join-Path $taskRepo 'server/src/main/resources/mapper/formal/FormalWorkspaceMapper.xml')
        if ($LASTEXITCODE -ne 0) { throw 'Formal workspace HTTP and mapper checks failed' }
        & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalReviewChecks (Join-Path $taskRepo 'server/src/main/resources/mapper/formal/FormalReviewMapper.xml')
        if ($LASTEXITCODE -ne 0) { throw 'Formal review HTTP and mapper checks failed' }
        & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalExchangeChecks (Join-Path $taskRepo 'server/src/main/resources/mapper/exchange/ExchangeMapper.xml') (Join-Path $taskRepo 'docs/examples/formal/exchange-v1.json')
        if ($LASTEXITCODE -ne 0) { throw 'Formal exchange HTTP, archive and import checks failed' }
        & (Join-Path $taskJdk 'java.exe') -cp $taskClasspath cn.edu.nju.legal.formal.FormalIntegrationHttpCheck
        if ($LASTEXITCODE -ne 0) { throw 'Formal integration HTTP regression failed' }
    }
} finally {
    $taskResolved = (Resolve-Path -LiteralPath $taskTemp).Path
    $taskTempRoot = [System.IO.Path]::GetFullPath([System.IO.Path]::GetTempPath())
    if ($taskResolved.StartsWith($taskTempRoot, [System.StringComparison]::OrdinalIgnoreCase) -and
        (Split-Path -Leaf $taskResolved) -match '^formal-stage1-[a-f0-9]{32}$') {
        Remove-Item -LiteralPath $taskResolved -Recurse -Force
    }
}
