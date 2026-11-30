param(
    [string]$SdkRoot=$env:ANDROID_HOME,
    [string]$JdkRoot=$env:JAVA_HOME,
    [string]$PlatformJar,
    [string]$BuildTools,
    [Parameter(Mandatory=$true)][string]$Keystore,
    [string]$KeyAlias='linkwave',
    [string]$PersonalCaptionDirectory
)
$ErrorActionPreference='Stop'
if(!$PlatformJar){$PlatformJar=Join-Path $SdkRoot 'platforms/android-35/android.jar'}
if(!$BuildTools){$BuildTools=Join-Path $SdkRoot 'build-tools/35.0.0'}
if(!$env:LINKWAVE_STORE_PASSWORD){throw 'Set LINKWAVE_STORE_PASSWORD for the signing keystore.'}
$env:JAVA_HOME=$JdkRoot
$jdk=Join-Path $JdkRoot 'bin'
$env:PATH=$jdk+[IO.Path]::PathSeparator+$env:PATH
$out=Join-Path $PSScriptRoot 'build'
if($PersonalCaptionDirectory){$PersonalCaptionDirectory=(Resolve-Path -LiteralPath $PersonalCaptionDirectory).Path}
$temp=Join-Path $out ([Guid]::NewGuid().ToString('N'))
$win=[Environment]::OSVersion.Platform -eq 'Win32NT'
function Run([string]$tool,[string[]]$arguments){
    & $tool @arguments
    if($LASTEXITCODE -ne 0){throw "$tool failed ($LASTEXITCODE)"}
}
foreach($part in 'classes','dex','assets'){[void][IO.Directory]::CreateDirectory((Join-Path $temp $part))}
Push-Location -LiteralPath $temp
try{
    $assets=Join-Path $temp 'assets'
    Get-ChildItem (Join-Path $PSScriptRoot 'assets') -File | Copy-Item -Destination $assets
    Copy-Item (Join-Path $PSScriptRoot '../Player/ui/core.js') -Destination $assets
    $base=Join-Path $temp 'base.apk'
    $aapt=Join-Path $BuildTools $(if($win){'aapt2.exe'}else{'aapt2'})
    # Some Windows SDK executables only accept ASCII command-line paths.
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'res') -Destination . -Recurse
    Copy-Item -LiteralPath (Join-Path $PSScriptRoot 'AndroidManifest.xml') -Destination .
    Copy-Item -LiteralPath $PlatformJar -Destination 'platform.jar'
    Run $aapt @('compile','--dir','res','-o','resources.zip')
    Run $aapt @('link','-o','base.apk','-I','platform.jar','--manifest','AndroidManifest.xml','-A','assets','resources.zip')
    $classes=Join-Path $temp 'classes'
    $sources=@(Get-ChildItem (Join-Path $PSScriptRoot 'src') -Filter '*.java' -Recurse | ForEach-Object FullName)
    $boot=$PlatformJar+[IO.Path]::PathSeparator+(Join-Path $BuildTools 'core-lambda-stubs.jar')
    Run (Join-Path $jdk 'javac') (@('-encoding','UTF-8','-source','8','-target','8','-bootclasspath',$boot,'-d',$classes)+$sources)
    $jar=Join-Path $temp 'classes.jar'
    Run (Join-Path $jdk 'jar') @('cf',$jar,'-C',$classes,'.')
    $dex=Join-Path $temp 'dex'
    Run (Join-Path $jdk 'java') @('-cp',(Join-Path $BuildTools 'lib/d8.jar'),'com.android.tools.r8.D8','--min-api','26','--lib',$PlatformJar,'--output',$dex,$jar)
    $zip=[IO.Compression.ZipFile]::Open($base,[IO.Compression.ZipArchiveMode]::Update)
    try{
        [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,(Join-Path $dex 'classes.dex'),'classes.dex')
        if($PersonalCaptionDirectory){
            foreach($file in (Get-ChildItem -LiteralPath $PersonalCaptionDirectory -File)){
                if($file.Name -cmatch '^[A-Za-z0-9_-]{11}\.srt$'){
                    [void][IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,$file.FullName,('assets/captions/'+$file.Name))
                }
            }
        }
    }finally{$zip.Dispose()}
    $aligned=Join-Path $temp 'aligned.apk'
    Run (Join-Path $BuildTools $(if($win){'zipalign.exe'}else{'zipalign'})) @('-f','4','base.apk','aligned.apk')
    $signed=Join-Path $temp 'Linkwave-Android.apk'
    $signer=Join-Path $BuildTools 'lib/apksigner.jar'
    Run (Join-Path $jdk 'java') @('-jar',$signer,'sign','--ks',$Keystore,'--ks-key-alias',$KeyAlias,'--ks-pass','env:LINKWAVE_STORE_PASSWORD','--out',$signed,$aligned)
    Run (Join-Path $jdk 'java') @('-jar',$signer,'verify','--verbose','--print-certs',$signed)
    Copy-Item -LiteralPath $signed -Destination (Join-Path $out 'Linkwave-Android.apk') -Force
    Get-FileHash (Join-Path $out 'Linkwave-Android.apk')
}finally{
    Pop-Location
    $resolved=(Resolve-Path -LiteralPath $temp).Path
    if([IO.Path]::GetDirectoryName($resolved) -eq (Resolve-Path -LiteralPath $out).Path){Remove-Item -LiteralPath $resolved -Recurse -Force}
}
