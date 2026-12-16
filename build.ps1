$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$deps=@{
 'amqp-client-5.25.0.jar'='com/rabbitmq/amqp-client/5.25.0/amqp-client-5.25.0.jar'
 'gson-2.13.2.jar'='com/google/code/gson/gson/2.13.2/gson-2.13.2.jar'
 'sqlite-jdbc-3.50.3.0.jar'='org/xerial/sqlite-jdbc/3.50.3.0/sqlite-jdbc-3.50.3.0.jar'
 'slf4j-api-2.0.17.jar'='org/slf4j/slf4j-api/2.0.17/slf4j-api-2.0.17.jar'
 'slf4j-simple-2.0.17.jar'='org/slf4j/slf4j-simple/2.0.17/slf4j-simple-2.0.17.jar'
}
New-Item -ItemType Directory -Force lib,build,data,logs | Out-Null
foreach($name in $deps.Keys){if(!(Test-Path "lib/$name")){Invoke-WebRequest "https://repo.maven.apache.org/maven2/$($deps[$name])" -OutFile "lib/$name"}}
javac -encoding UTF-8 -cp 'lib/*' -d build src/App.java
if($LASTEXITCODE -ne 0){throw 'Compile failed'}
