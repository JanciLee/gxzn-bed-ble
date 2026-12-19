$ErrorActionPreference = 'Stop'
$sdk = if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { $env:ANDROID_SDK_ROOT }
if ($sdk) {
    $tools = Join-Path $sdk 'build-tools\35.0.0'
    $android = Join-Path $sdk 'platforms\android-35\android.jar'
} else {
    $root = "$env:LOCALAPPDATA\LocalOptAndroid"
    $tools = "$root\build\android-15"
    $android = "$root\platform\android-35\android.jar"
    if (!$env:JAVA_HOME -and (Test-Path "$root\jdk")) {
        $env:JAVA_HOME = (Get-ChildItem "$root\jdk" -Directory | Select-Object -First 1).FullName
    }
}
if ($env:JAVA_HOME) { $env:PATH = "$env:JAVA_HOME\bin;$env:PATH" }

function RunTool($program, [string[]]$arguments) {
    & $program @arguments
    if ($LASTEXITCODE -ne 0) { throw "$program exited with $LASTEXITCODE" }
}

Push-Location $PSScriptRoot
try {
    $work = 'build\' + [guid]::NewGuid().ToString('N')
    New-Item -ItemType Directory "$work\classes","$work\dex" | Out-Null
    RunTool "$tools\aapt2.exe" @('link','-I',$android,'--manifest','AndroidManifest.xml','-o',"$work\unsigned.apk")
    RunTool javac @('-source','8','-target','8','-bootclasspath',"$tools\core-lambda-stubs.jar;$android",'-encoding','UTF-8','-d',"$work\classes",'Probe.java')
    RunTool jar @('cf',"$work\classes.jar",'-C',"$work\classes",'.')
    RunTool "$tools\d8.bat" @('--min-api','29','--lib',$android,'--output',"$work\dex","$work\classes.jar")
    RunTool jar @('uf',"$work\unsigned.apk",'-C',"$work\dex",'classes.dex')
    RunTool "$tools\zipalign.exe" @('-f','4',"$work\unsigned.apk","$work\aligned.apk")
    $key = 'build\debug.keystore'
    if (!(Test-Path $key)) {
        RunTool keytool @('-genkeypair','-keystore',$key,'-storepass','android','-keypass','android','-alias','androiddebugkey','-keyalg','RSA','-validity','10000','-dname','CN=Android Debug')
    }
    $apk = 'build\bedframe-probe.apk'
    RunTool "$tools\apksigner.bat" @('sign','--ks',$key,'--ks-pass','pass:android','--out',$apk,"$work\aligned.apk")
    RunTool "$tools\apksigner.bat" @('verify','--verbose',$apk)
    Write-Output (Resolve-Path $apk).Path
} finally { Pop-Location }
