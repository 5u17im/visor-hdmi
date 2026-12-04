$ErrorActionPreference = 'Stop'
$sdk = $env:ANDROID_SDK_ROOT
if (-not $sdk) { $sdk = $env:ANDROID_HOME }
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$android = Join-Path $sdk 'platforms\android-36\android.jar'
$tools = Join-Path $sdk 'build-tools\36.0.0'
$keystore = Join-Path $env:USERPROFILE '.android\debug.keystore'
$build = Join-Path ([IO.Path]::GetTempPath()) ('visor-hdmi-' + [guid]::NewGuid().ToString('N'))
$classes = Join-Path $build 'classes'
$dex = Join-Path $build 'dex'
New-Item -ItemType Directory -Path $classes,$dex -Force | Out-Null
function Invoke-BuildTool([string]$tool, [string[]]$parameters) {
    & $tool @parameters
    if ($LASTEXITCODE -ne 0) { throw "Falló la compilación en $tool con código $LASTEXITCODE." }
}
try {
    $unsigned = Join-Path $build 'unsigned.apk'
    $aligned = Join-Path $build 'aligned.apk'
    $apk = Join-Path $PSScriptRoot 'Visor-HDMI.apk'
    $resources = Join-Path $build 'res.zip'
    Invoke-BuildTool (Join-Path $tools 'aapt2.exe') @('compile','--dir',(Join-Path $PSScriptRoot 'res'),'-o',$resources)
    Invoke-BuildTool (Join-Path $tools 'aapt2.exe') @('link','-o',$unsigned,'-I',$android,'--manifest',(Join-Path $PSScriptRoot 'AndroidManifest.xml'),'--version-code','15','--version-name','1.11.0',$resources)
    $shizuku = [ordered]@{
        api = '4DEF9BDE498EF8626614C2FC5DB9AF4749C86F16F6C33E3F5658D35E70BAB59B'
        provider = 'B0F18CD9812464EC171C53CAC93A819FE411718A3965C311F01EB4DE265381B3'
        aidl = '33FE7191CDD69FCB66D649264F3B0C47ACB2F3D6343AFC05B98DBBFF6F221963'
        shared = '4659642C9339BE0A26E9C65BB8648F7AD6D8F4A465F557993CCBC78802381635'
    }
    $libraries = @(foreach ($name in $shizuku.Keys) {
        $version = '13.1.5'
        $aar = Join-Path $build "$name.aar"
        $jar = Join-Path $build "$name.jar"
        Invoke-WebRequest -UseBasicParsing -Uri "https://repo.maven.apache.org/maven2/dev/rikka/shizuku/$name/$version/$name-$version.aar" -OutFile $aar
        if ((Get-FileHash -LiteralPath $aar).Hash -ne $shizuku[$name]) {
            throw "La descarga de Shizuku $name no coincide con su SHA-256."
        }
        Invoke-BuildTool 'python.exe' @('-c','import sys,zipfile,pathlib; pathlib.Path(sys.argv[2]).write_bytes(zipfile.ZipFile(sys.argv[1]).read("classes.jar"))',$aar,$jar) | Out-Null
        $jar
    })
    $sources = @(Get-ChildItem -LiteralPath $PSScriptRoot -Filter '*.java' -File | Select-Object -ExpandProperty FullName)
    $annotations = Join-Path $build 'androidx-annotation-1.3.0.jar'
    Invoke-WebRequest -UseBasicParsing -Uri 'https://dl.google.com/dl/android/maven2/androidx/annotation/annotation/1.3.0/annotation-1.3.0.jar' -OutFile $annotations
    if ((Get-FileHash -LiteralPath $annotations).Hash -ne '97DC45AFEFE3A1E421DA42B8B6E9F90491477C45FC6178203E3A5E8A05EE8553') {
        throw 'La descarga de AndroidX Annotation no coincide con su SHA-256.'
    }
    $classpath = (@($android,$annotations) + $libraries) -join [IO.Path]::PathSeparator
    Invoke-BuildTool 'javac.exe' (@('--release','11','-encoding','UTF-8','-classpath',$classpath,'-d',$classes)+$sources)
    $files = @(Get-ChildItem -LiteralPath $classes -Recurse -Filter '*.class' | Select-Object -ExpandProperty FullName)
    Invoke-BuildTool (Join-Path $tools 'd8.bat') (@('--min-api','28','--lib',$android,'--output',$dex)+$files+$libraries)
    $clang = Join-Path $sdk 'ndk\28.2.13676358\toolchains\llvm\prebuilt\windows-x86_64\bin\clang.exe'
    $native = Join-Path $build 'libvisor_taskbar.so'
    $rust = Join-Path $PSScriptRoot 'rust\taskbar.rs'
    Invoke-BuildTool 'rustc.exe' @('--edition=2021','--crate-type','cdylib','--target','aarch64-linux-android',
        '-C',"linker=$clang",'-C','link-arg=--target=aarch64-linux-android28','-C','opt-level=s','-C','strip=symbols',
        '-C','panic=abort','-C','link-arg=-Wl,-z,max-page-size=16384',$rust,'-o',$native)
    Invoke-BuildTool 'python.exe' @('-c','import sys,zipfile; archive=zipfile.ZipFile(sys.argv[1],"a",compression=zipfile.ZIP_DEFLATED); archive.write(sys.argv[2],"classes.dex"); archive.write(sys.argv[3],"lib/arm64-v8a/libvisor_taskbar.so"); archive.close()',$unsigned,(Join-Path $dex 'classes.dex'),$native)
    Invoke-BuildTool (Join-Path $tools 'zipalign.exe') @('-f','4',$unsigned,$aligned)
    Invoke-BuildTool (Join-Path $tools 'apksigner.bat') @('sign','--ks',$keystore,'--ks-key-alias','androiddebugkey','--ks-pass','pass:android','--key-pass','pass:android','--v4-signing-enabled','false','--out',$apk,$aligned)
    Invoke-BuildTool (Join-Path $tools 'apksigner.bat') @('verify','--verbose',$apk)
    Get-Item -LiteralPath $apk | Select-Object FullName,Length
} finally {
    $absolute = (Resolve-Path -LiteralPath $build).Path
    $temp = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\') + '\'
    if ($absolute.StartsWith($temp,[StringComparison]::OrdinalIgnoreCase) -and (Split-Path $absolute -Leaf) -like 'visor-hdmi-*') {
        Remove-Item -LiteralPath $absolute -Recurse -Force
    }
}
