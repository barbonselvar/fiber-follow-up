param([string]$Gradle='gradle.bat')
$ErrorActionPreference='Stop'
Set-Location (Join-Path $PSScriptRoot '..')
if(-not $env:JAVA_HOME){throw 'Set JAVA_HOME to JDK 17'}
if(-not $env:FIBER_KEYSTORE_PASSWORD){$keyPasswordFile=Join-Path (Get-Location) 'tools/keystore-password.txt';if(Test-Path -LiteralPath $keyPasswordFile){$env:FIBER_KEYSTORE_PASSWORD=(Get-Content -LiteralPath $keyPasswordFile -Raw).Trim()}else{throw 'Set FIBER_KEYSTORE_PASSWORD'}}
npm.cmd run build
if($LASTEXITCODE -ne 0){throw 'Frontend build failed'}
New-Item -ItemType Directory android/app/src/main/assets/www -Force | Out-Null
Copy-Item dist/* android/app/src/main/assets/www -Recurse -Force
$ErrorActionPreference='Continue'
& $Gradle -p android assembleRelease --no-daemon --console=plain 2>&1 | Out-Host
$ErrorActionPreference='Stop'
if($LASTEXITCODE -ne 0){throw 'Android build failed'}
Copy-Item android/app/build/outputs/apk/release/app-release.apk Release/Fiber-Follow-up-Android.apk -Force
