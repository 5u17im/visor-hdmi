param(
    [switch]$Release,
    [string]$SigningLineage
)

$ErrorActionPreference = 'Stop'
if ($SigningLineage -and -not $Release) { throw 'La transición de firma requiere -Release.' }
$sdk = $env:ANDROID_SDK_ROOT
if (-not $sdk) { $sdk = $env:ANDROID_HOME }
if (-not $sdk) { $sdk = Join-Path $env:LOCALAPPDATA 'Android\Sdk' }
$android = Join-Path $sdk 'platforms\android-36\android.jar'
$tools = Join-Path $sdk 'build-tools\36.0.0'
$keystore = Join-Path $env:USERPROFILE '.android\debug.keystore'
$signer = @('--ks',$keystore,'--ks-key-alias','androiddebugkey','--ks-pass','pass:android','--key-pass','pass:android')
$apkName = 'Visor-HDMI.apk'
$previousSigningPassword = $env:VISOR_SIGNING_PASSWORD
if ($Release) {
    $signingDir = Join-Path $env:LOCALAPPDATA 'Nothing Sense\Visor HDMI\Firma'
    $keystore = if ($env:VISOR_SIGNING_KEYSTORE) { $env:VISOR_SIGNING_KEYSTORE } else { Join-Path $signingDir 'visor-hdmi.p12' }
    if (-not (Test-Path -LiteralPath $keystore -PathType Leaf)) { throw 'Falta el almacén de firma de publicación.' }
    $signer = @('--ks',$keystore,'--ks-key-alias','visor-hdmi','--ks-pass','env:VISOR_SIGNING_PASSWORD')
    $apkName = 'Visor-HDMI-Nothing-Sense.apk'
}
$build = Join-Path ([IO.Path]::GetTempPath()) ('visor-hdmi-' + [guid]::NewGuid().ToString('N'))
$classes = Join-Path $build 'classes'
$dex = Join-Path $build 'dex'
New-Item -ItemType Directory -Path $classes,$dex -Force | Out-Null
function Invoke-BuildTool([string]$tool, [string[]]$parameters) {
    & $tool @parameters
    if ($LASTEXITCODE -ne 0) { throw "Falló la compilación en $tool con código $LASTEXITCODE." }
}
try {
    if ($Release -and -not $env:VISOR_SIGNING_PASSWORD) {
        $passwordFile = Join-Path $signingDir 'password.dpapi'
        $secret = Get-Content -LiteralPath $passwordFile -Raw | ConvertTo-SecureString
        $env:VISOR_SIGNING_PASSWORD = [System.Net.NetworkCredential]::new('', $secret).Password
    }
    $unsigned = Join-Path $build 'unsigned.apk'
    $aligned = Join-Path $build 'aligned.apk'
    $apk = Join-Path $PSScriptRoot $apkName
    $resources = Join-Path $build 'res.zip'
    Invoke-BuildTool (Join-Path $tools 'aapt2.exe') @('compile','--dir',(Join-Path $PSScriptRoot 'res'),'-o',$resources)
    Invoke-BuildTool (Join-Path $tools 'aapt2.exe') @('link','-o',$unsigned,'-I',$android,'--manifest',(Join-Path $PSScriptRoot 'AndroidManifest.xml'),'--version-code','16','--version-name','1.12.0',$resources)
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
    $rust = Join-Path $PSScriptRoot 'rust\Cargo.toml'
    $rustOutput = Join-Path $build 'rust'
    $abis = @(
        @{ Name = 'arm64-v8a'; Rust = 'aarch64-linux-android'; Clang = 'aarch64-linux-android28' },
        @{ Name = 'armeabi-v7a'; Rust = 'armv7-linux-androideabi'; Clang = 'armv7a-linux-androideabi28' },
        @{ Name = 'x86_64'; Rust = 'x86_64-linux-android'; Clang = 'x86_64-linux-android28' }
    )
    $archive = @($unsigned,(Join-Path $dex 'classes.dex'))
    foreach ($abi in $abis) {
        $prefix = 'CARGO_TARGET_' + $abi.Rust.ToUpperInvariant().Replace('-','_')
        $linkerVar = "${prefix}_LINKER"
        $flagsVar = "${prefix}_RUSTFLAGS"
        $oldLinker = [Environment]::GetEnvironmentVariable($linkerVar)
        $oldFlags = [Environment]::GetEnvironmentVariable($flagsVar)
        try {
            [Environment]::SetEnvironmentVariable($linkerVar,$clang)
            [Environment]::SetEnvironmentVariable($flagsVar,"-C link-arg=--target=$($abi.Clang) -C link-arg=-Wl,-z,max-page-size=16384")
            Invoke-BuildTool 'cargo.exe' @('build','--release','--locked','--target',$abi.Rust,'--target-dir',$rustOutput,'--manifest-path',$rust)
        } finally {
            [Environment]::SetEnvironmentVariable($linkerVar,$oldLinker)
            [Environment]::SetEnvironmentVariable($flagsVar,$oldFlags)
        }
        $archive += @($abi.Name,(Join-Path $rustOutput "$($abi.Rust)\release\libvisor_core.so"))
    }
    Invoke-BuildTool 'python.exe' (@('-c','import sys,zipfile; archive=zipfile.ZipFile(sys.argv[1],"a",compression=zipfile.ZIP_DEFLATED); archive.write(sys.argv[2],"classes.dex"); [archive.write(file, f"lib/{abi}/libvisor_core.so") for abi,file in zip(sys.argv[3::2],sys.argv[4::2])]; archive.close()')+$archive)
    Invoke-BuildTool (Join-Path $tools 'zipalign.exe') @('-f','4',$unsigned,$aligned)
    Invoke-BuildTool (Join-Path $tools 'apksigner.bat') (@('sign')+$signer+@('--v4-signing-enabled','false','--out',$apk,$aligned))
    Invoke-BuildTool (Join-Path $tools 'apksigner.bat') @('verify','--print-certs',$apk)
    Get-Item -LiteralPath $apk | Select-Object FullName,Length
    if ($SigningLineage) {
        $migrationApk = Join-Path $PSScriptRoot 'Visor-HDMI-Migracion.apk'
        $lineage = (Resolve-Path -LiteralPath $SigningLineage).Path
        Invoke-BuildTool (Join-Path $tools 'apksigner.bat') (@('sign')+$signer+@('--lineage',$lineage,
            '--min-sdk-version','28','--rotation-min-sdk-version','28','--v1-signing-enabled','false',
            '--v2-signing-enabled','false','--v4-signing-enabled','false','--out',$migrationApk,$aligned))
        Invoke-BuildTool (Join-Path $tools 'apksigner.bat') @('verify','--print-certs',$migrationApk)
        Get-Item -LiteralPath $migrationApk | Select-Object FullName,Length
    }
} finally {
    $env:VISOR_SIGNING_PASSWORD = $previousSigningPassword
    $absolute = (Resolve-Path -LiteralPath $build).Path
    $temp = [IO.Path]::GetFullPath([IO.Path]::GetTempPath()).TrimEnd('\') + '\'
    if ($absolute.StartsWith($temp,[StringComparison]::OrdinalIgnoreCase) -and (Split-Path $absolute -Leaf) -like 'visor-hdmi-*') {
        Remove-Item -LiteralPath $absolute -Recurse -Force
    }
}
