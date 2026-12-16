param([ValidateSet('web','email','tuition','timetable','stats')][string]$Role='web',[switch]$Shared)
Set-Location $PSScriptRoot
if(!(Test-Path build/App.class)){ & ./build.ps1 }
$mode=if($Shared){'shared'}else{'normal'}
java --enable-native-access=ALL-UNNAMED -cp 'build;lib/*' App $Role $mode
