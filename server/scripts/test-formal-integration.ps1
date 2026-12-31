param(
    [string]$MysqlHome = 'C:/Program Files/MySQL/MySQL Server 8.0',
    [string]$DependencyClasspath = '',
    [string]$MavenRepository = '',
    [string]$ReportPath = '',
    [switch]$PlatformOnly,
    [switch]$MeasureHandoff
)
$ErrorActionPreference = 'Stop'
if ($MeasureHandoff) { $PlatformOnly = $true }
$repo = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot '../..')).Path
$testDir = Join-Path ([IO.Path]::GetTempPath()) ('formal-mysql-test-' + [Guid]::NewGuid().ToString('N'))
$jdk = if ($env:JAVA_HOME) { Join-Path $env:JAVA_HOME 'bin' } else { Split-Path -Parent (Get-Command javac).Source }
$mysql = Join-Path $MysqlHome 'bin/mysqld.exe'
$mysqlAdmin = Join-Path $MysqlHome 'bin/mysqladmin.exe'
$mysqlClient = Join-Path $MysqlHome 'bin/mysql.exe'
if (!(Test-Path -LiteralPath $mysql) -or !(Test-Path -LiteralPath $mysqlAdmin) -or !(Test-Path -LiteralPath $mysqlClient)) {
    throw 'MySQL 8.0 executable was not found. Provide -MysqlHome for a local server installation.'
}
[void][IO.Directory]::CreateDirectory($testDir)
$mysqlProcess = $null
$ready = $false
$transcriptStarted = $false
try {
    if ($ReportPath) {
        Start-Transcript -LiteralPath $ReportPath -Force | Out-Null
        $transcriptStarted = $true
    }
    & node (Join-Path $repo 'server/test-support/formal/verify-contract.mjs') | ForEach-Object { Write-Host $_ }
    if ($LASTEXITCODE -ne 0) { throw 'Formal API contract verification failed' }
    if (!$PlatformOnly) {
        if (!$DependencyClasspath) {
            $classpathFile = Join-Path $testDir 'classpath.txt'
            $mavenArgs = @('-q','-B','-f',(Join-Path $repo 'server/test-support/formal/pom.xml'),
                'org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath', "-Dmdep.outputFile=$classpathFile")
            if ($MavenRepository) { $mavenArgs += "-Dmaven.repo.local=$MavenRepository" }
            & mvn @mavenArgs
            if ($LASTEXITCODE -ne 0) { throw 'Unable to resolve formal test dependencies' }
            $DependencyClasspath = (Get-Content -Raw -LiteralPath $classpathFile).Trim()
        }

        & (Join-Path $PSScriptRoot 'test-formal-stage1.ps1') -DependencyClasspath $DependencyClasspath 2>&1 | ForEach-Object { Write-Host $_ }
        if ($LASTEXITCODE -ne 0) { throw 'Existing formal regression failed' }

        $classes = Join-Path $testDir 'classes'
        [void][IO.Directory]::CreateDirectory($classes)
        $source = Join-Path $repo 'server/src/main/java/cn/edu/nju/legal'
        $sources = @(Get-ChildItem -LiteralPath (Join-Path $source 'formal'),(Join-Path $source 'exchange') -Filter '*.java' -File | ForEach-Object FullName)
        $tests = @(Get-ChildItem -LiteralPath (Join-Path $repo 'server/src/test/java/cn/edu/nju/legal/formal') -Filter '*.java' -File | ForEach-Object FullName)
        $tests += Join-Path $repo 'server/test-support/formal/FormalMysqlIntegrationCheck.java'
        $tests += Join-Path $repo 'server/test-support/formal/FormalArchiveCapacityCheck.java'
        & (Join-Path $jdk 'javac.exe') -encoding UTF-8 -cp $DependencyClasspath -d $classes @sources @tests
        if ($LASTEXITCODE -ne 0) { throw 'MySQL integration test compilation failed' }
        & (Join-Path $jdk 'java.exe') -cp "$classes;$DependencyClasspath" cn.edu.nju.legal.exchange.FormalArchiveCapacityCheck 2>&1 | ForEach-Object { Write-Host $_ }
        if ($LASTEXITCODE -ne 0) { throw 'Archive capacity check failed' }
    }

    # Initialize a separate data directory; never connect to or modify the installed service.
    $data = Join-Path $testDir 'data'
    & $mysql --no-defaults --initialize-insecure "--basedir=$MysqlHome" "--datadir=$data" --console
    if ($LASTEXITCODE -ne 0) { throw 'Isolated MySQL initialization failed' }
    $listener = [Net.Sockets.TcpListener]::new([Net.IPAddress]::Loopback,0)
    $listener.Start()
    $port = ([Net.IPEndPoint]$listener.LocalEndpoint).Port
    $listener.Stop()
    $log = Join-Path $testDir 'mysql-error.log'
    $pidPath = Join-Path $testDir 'mysql.pid'
    $mysqlArgs = @('--no-defaults', "--basedir=`"$MysqlHome`"", "--datadir=`"$data`"",
        "--port=$port", '--bind-address=127.0.0.1', '--mysqlx=OFF', '--skip-log-bin',
        "--pid-file=`"$pidPath`"", "--log-error=`"$log`"")
    $mysqlProcess = Start-Process -FilePath $mysql -ArgumentList $mysqlArgs -WindowStyle Hidden -PassThru
    for ($attempt = 0; $attempt -lt 40; $attempt++) {
        $mysqlProcess.Refresh()
        if ($mysqlProcess.HasExited) { break }
        # Windows MySQL may run a child server process. Verify its actual data directory.
        if (Test-Path -LiteralPath $pidPath) {
            $actualData = & $mysqlClient --no-defaults --protocol=tcp --host=127.0.0.1 "--port=$port" --user=root --connect-timeout=1 --batch --skip-column-names -e 'SELECT @@datadir' 2>$null
            if ($LASTEXITCODE -eq 0 -and $actualData -and
                [IO.Path]::GetFullPath($actualData).TrimEnd('\','/') -eq [IO.Path]::GetFullPath($data).TrimEnd('\','/')) {
                $ready = $true; break
            }
        }
        Start-Sleep -Milliseconds 500
    }
    if (!$ready) {
        if (Test-Path -LiteralPath $log) { Get-Content -LiteralPath $log -Tail 20 }
        throw 'Temporary MySQL failed to start'
    }
    if ($PlatformOnly) {
        $connection = @('--no-defaults', '--protocol=tcp', '--host=127.0.0.1', "--port=$port", '--user=root', '--default-character-set=utf8mb4')
        $fixtures = @(
            @{ Database = 'platform_test'; Variable = 'LEGAL_TEST_DB_URL'; Scripts = @('01-platform.sql','02-annotation.sql','03-formal.sql','04-teaching.sql') },
            @{ Database = 'formal_platform_test'; Variable = 'LEGAL_FORMAL_TEST_DB_URL'; Scripts = @('01-platform.sql','02-annotation.sql','03-formal.sql','04-teaching.sql') }
        )
        if ($env:LEGAL_TEST_HTTP -eq 'true') {
            $fixtures += @{ Database = 'http_test'; Variable = 'LEGAL_HTTP_TEST_DB_URL'; Scripts = $fixtures[0].Scripts }
        }
        if ($MeasureHandoff) { $fixtures = @($fixtures[1]) }
        $savedEnvironment = @{}
        foreach ($name in 'LEGAL_TEST_DB_URL','LEGAL_FORMAL_TEST_DB_URL','LEGAL_HTTP_TEST_DB_URL','LEGAL_TEST_DB_USERNAME','LEGAL_TEST_DB_PASSWORD','LEGAL_MEASURE_HANDOFF') {
            $savedEnvironment[$name] = [Environment]::GetEnvironmentVariable($name, 'Process')
        }
        try {
            $env:LEGAL_TEST_DB_USERNAME = 'root'
            $env:LEGAL_TEST_DB_PASSWORD = ''
            $env:LEGAL_MEASURE_HANDOFF = if ($MeasureHandoff) { 'true' } else { 'false' }
            foreach ($fixture in $fixtures) {
                $database = $fixture.Database
                & $mysqlClient @connection -e "CREATE DATABASE $database CHARACTER SET utf8mb4 COLLATE utf8mb4_bin"
                if ($LASTEXITCODE -ne 0) { throw "Cannot create $database" }
                foreach ($file in $fixture.Scripts) {
                    Get-Content -Raw -Encoding UTF8 -LiteralPath (Join-Path $repo "server/sql/$file") |
                        & $mysqlClient @connection "--database=$database"
                    if ($LASTEXITCODE -ne 0) { throw "Cannot apply $file to $database" }
                }
                [Environment]::SetEnvironmentVariable($fixture.Variable,
                    "jdbc:mysql://127.0.0.1:${port}/${database}?connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true", 'Process')
            }
            $mavenArgs = @('-B','-ntp','-f',(Join-Path $repo 'server/pom.xml'),'test')
            if ($MeasureHandoff) { $mavenArgs += '-Dtest=FormalHandoffMeasurementsTests' }
            if ($MavenRepository) { $mavenArgs += "-Dmaven.repo.local=$MavenRepository" }
            & mvn @mavenArgs 2>&1 | ForEach-Object { Write-Host $_ }
            if ($LASTEXITCODE -ne 0) { throw 'Platform and formal integration tests failed' }
            if ($MeasureHandoff) {
                Write-Output 'PASS: handoff query and lock-wait measurements on real MySQL'
            } else {
                Write-Output 'PASS: platform and formal acceptance on real MySQL'
            }
        } finally {
            foreach ($name in $savedEnvironment.Keys) {
                [Environment]::SetEnvironmentVariable($name, $savedEnvironment[$name], 'Process')
            }
        }
    } else {
        & (Join-Path $jdk 'java.exe') -cp "$classes;$DependencyClasspath" cn.edu.nju.legal.formal.FormalMysqlIntegrationCheck $port $data $repo 2>&1 | ForEach-Object { Write-Host $_ }
        if ($LASTEXITCODE -ne 0) { throw 'Real MySQL integration check failed' }
        Write-Output 'PASS: formal regression and real MySQL integration checks'
    }
} finally {
    if ($null -ne $mysqlProcess) {
        # Recheck ownership before shutdown, also when readiness failed or the Windows launcher exited.
        $actualData = & $mysqlClient --no-defaults --protocol=tcp --host=127.0.0.1 "--port=$port" --user=root --connect-timeout=1 --batch --skip-column-names -e 'SELECT @@datadir' 2>$null
        if ($LASTEXITCODE -eq 0 -and $actualData -and
            [IO.Path]::GetFullPath($actualData).TrimEnd('\','/') -eq [IO.Path]::GetFullPath($data).TrimEnd('\','/')) {
            & $mysqlAdmin --no-defaults --protocol=tcp --host=127.0.0.1 "--port=$port" --user=root shutdown
        }
        $mysqlProcess.Refresh()
        if (!$mysqlProcess.HasExited) {
            # Stop only the process started by this script; its data is disposable.
            Stop-Process -InputObject $mysqlProcess -ErrorAction Stop
            $mysqlProcess.WaitForExit(10000) | Out-Null
        }
    }
    if ($transcriptStarted) { Stop-Transcript | Out-Null }
    $resolved = (Resolve-Path -LiteralPath $testDir).Path
    $tempRoot = [IO.Path]::GetFullPath([IO.Path]::GetTempPath())
    if ($resolved.StartsWith($tempRoot,[StringComparison]::OrdinalIgnoreCase) -and
        (Split-Path -Leaf $resolved) -match '^formal-mysql-test-[a-f0-9]{32}$') {
        for ($attempt = 0; $attempt -lt 10; $attempt++) {
            try { Remove-Item -LiteralPath $resolved -Recurse -Force; break }
            catch { if ($attempt -eq 9) { throw }; Start-Sleep -Milliseconds 500 }
        }
    }
}
