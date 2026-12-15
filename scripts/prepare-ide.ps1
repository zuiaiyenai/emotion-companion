param(
    [ValidateRange(1,65535)][int]$PostgresPort=55432,
    [ValidateRange(1,65535)][int]$RedisPort=56379,
    [ValidateRange(1,65535)][int]$BackendPort=8085,
    [ValidateRange(1,65535)][int]$AgentPort=8010,
    [ValidateRange(1,65535)][int]$WebPort=5173,
    [ValidatePattern('^[a-z][a-z0-9_]+$')][string]$Database='emotion_companion',
    [ValidateSet('deepseek','mock','qwen')][string]$Provider='deepseek',
    [switch]$Rag
)
$ErrorActionPreference='Stop'
$projectDir=Split-Path $PSScriptRoot -Parent
. "$PSScriptRoot/setup.ps1"
$ports=@($PostgresPort,$RedisPort,$BackendPort,$AgentPort,$WebPort)
if (($ports | Sort-Object -Unique).Count -ne $ports.Count) {throw 'Each component needs a distinct port.'}
$target=New-Item -ItemType Directory -Path "$projectDir/.artifacts/ide" -Force
$utf8=[Text.UTF8Encoding]::new($false)
# Spring imports the local .env for credentials, scoped overrides bind all services to loopback.
$settings=@(
    'spring.config.import=file:../.env[.properties]'
    "spring.datasource.url=jdbc:postgresql://127.0.0.1:$PostgresPort/$Database"
    'spring.datasource.username=companion'
    'spring.datasource.password=${POSTGRES_PASSWORD}'
    'spring.data.redis.host=127.0.0.1'
    "spring.data.redis.port=$RedisPort"
    'spring.data.redis.password=${REDIS_PASSWORD}'
    "companion.agent.url=http://127.0.0.1:$AgentPort"
    'companion.agent.token=${AGENT_TOKEN}'
    'server.address=127.0.0.1'
    "companion.ide.port=$BackendPort"
    "server.port=$BackendPort"
    "management.server.port=$BackendPort"
)
[IO.File]::WriteAllLines("$target/backend.properties",$settings,$utf8)
$config=@{provider=$Provider; rag=$Rag.IsPresent; database=$Database; postgresPort=$PostgresPort; redisPort=$RedisPort;
          agentPort=$AgentPort; backendPort=$BackendPort; webPort=$WebPort}
[IO.File]::WriteAllText("$target/dev.json",($config | ConvertTo-Json),$utf8)
Write-Host "IDE configuration ready. Model=$Provider RAG=$($Rag.IsPresent) Web=http://127.0.0.1:$WebPort"
