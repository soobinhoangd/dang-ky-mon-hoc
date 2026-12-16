$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
& ./build.ps1
javac -encoding UTF-8 -cp 'build;lib/*' -d build src/BusinessTest.java src/IntegrationTest.java
if($LASTEXITCODE -ne 0){throw 'Test compile failed'}
java --enable-native-access=ALL-UNNAMED -cp 'build;lib/*' BusinessTest
if($LASTEXITCODE -ne 0){throw 'Business tests failed'}
if($args -contains '-Integration'){
 java --enable-native-access=ALL-UNNAMED -cp 'build;lib/*' IntegrationTest
 if($LASTEXITCODE -ne 0){throw 'Integration tests failed'}
}
