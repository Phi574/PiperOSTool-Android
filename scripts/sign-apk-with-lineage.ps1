param(
    [Parameter(Mandatory = $true)]
    [string]$ApkPath,
    [string]$OutputPath
)

$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$signingPropertiesFile = Join-Path $env:USERPROFILE '.android\PiperOS\signing.properties'
$lineageFile = Join-Path $repoRoot 'app\signing\piperos-signing-lineage-v31.bin'
$v32ClassicalLineageFile = Join-Path $repoRoot 'app\signing\piperos-signing-lineage-v32-classical.bin'
$v32PqcLineageFile = Join-Path $repoRoot 'app\signing\piperos-signing-lineage-v32-pqc.bin'

if (-not (Test-Path -LiteralPath $signingPropertiesFile -PathType Leaf)) {
    throw "Local signing properties not found: $signingPropertiesFile"
}
if (-not (Test-Path -LiteralPath $lineageFile -PathType Leaf)) {
    throw "Signing lineage not found: $lineageFile"
}
foreach ($requiredLineage in @($v32ClassicalLineageFile, $v32PqcLineageFile)) {
    if (-not (Test-Path -LiteralPath $requiredLineage -PathType Leaf)) {
        throw "V3.2 signing lineage not found: $requiredLineage. Run scripts/provision-v32-signers.ps1 first."
    }
}
$inputApk = (Resolve-Path -LiteralPath $ApkPath).Path
if ([string]::IsNullOrWhiteSpace($OutputPath)) {
    $OutputPath = Join-Path (Split-Path -Parent $inputApk) (([IO.Path]::GetFileNameWithoutExtension($inputApk)) + '-rotated.apk')
}
$outputDirectory = Split-Path -Parent $OutputPath
if (-not [string]::IsNullOrWhiteSpace($outputDirectory)) {
    New-Item -ItemType Directory -Force -Path $outputDirectory | Out-Null
}
$OutputPath = [IO.Path]::GetFullPath($OutputPath)

$signing = @{}
foreach ($line in Get-Content -LiteralPath $signingPropertiesFile) {
    if ($line -match '^\s*([^#=]+)=(.*)$') {
        $signing[$Matches[1].Trim()] = $Matches[2].Trim()
    }
}
$currentKeystore = $signing.storeFile
if (-not [IO.Path]::IsPathRooted($currentKeystore)) {
    $currentKeystore = Join-Path $repoRoot $currentKeystore
}
$rotatedKeystore = $signing.v31StoreFile
if ([string]::IsNullOrWhiteSpace($rotatedKeystore) -or -not (Test-Path -LiteralPath $rotatedKeystore -PathType Leaf)) {
    throw 'V3.1 signing keystore was not found in local signing.properties.'
}
$v32ClassicalKeystore = $signing.v32ClassicalStoreFile
$v32PqcKeystore = $signing.v32PqcStoreFile
if ([string]::IsNullOrWhiteSpace($v32ClassicalKeystore) -or -not (Test-Path -LiteralPath $v32ClassicalKeystore -PathType Leaf)) {
    throw 'V3.2 classical signing keystore was not found in local signing.properties.'
}
if ([string]::IsNullOrWhiteSpace($v32PqcKeystore) -or -not (Test-Path -LiteralPath $v32PqcKeystore -PathType Leaf)) {
    throw 'V3.2 ML-DSA signing keystore was not found in local signing.properties.'
}
$sdkCandidates = @($env:ANDROID_SDK_ROOT, $env:ANDROID_HOME, (Join-Path $env:LOCALAPPDATA 'Android\Sdk')) |
    Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
$sdkRoot = $sdkCandidates | Where-Object { Test-Path (Join-Path $_ 'build-tools') } | Select-Object -First 1
if (-not $sdkRoot) {
    throw 'Android SDK build-tools were not found. Set ANDROID_SDK_ROOT or ANDROID_HOME.'
}
$buildTools = Get-ChildItem -LiteralPath (Join-Path $sdkRoot 'build-tools') -Directory |
    Where-Object { $_.Name -match '^\d+(\.\d+)+$' } |
    Sort-Object { [version]$_.Name } -Descending |
    Select-Object -First 1
$apksigner = Join-Path $buildTools.FullName 'apksigner.bat'
if (-not (Test-Path -LiteralPath $apksigner -PathType Leaf)) {
    throw "apksigner not found: $apksigner"
}
$javaHomeCandidates = @(
    $env:JAVA_HOME,
    $env:ANDROID_STUDIO_JDK,
    (Join-Path $env:ProgramFiles 'Android\Android Studio\jbr')
) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) }
if (-not (Get-Command java.exe -ErrorAction SilentlyContinue)) {
    $javaHome = $javaHomeCandidates | Where-Object { Test-Path (Join-Path $_ 'bin\java.exe') } | Select-Object -First 1
    if (-not $javaHome) {
        throw 'Java was not found. Set JAVA_HOME or ANDROID_STUDIO_JDK.'
    }
    $env:JAVA_HOME = $javaHome
    $env:PATH = "$(Join-Path $javaHome 'bin');$env:PATH"
}

$env:PIPEROS_CURRENT_STORE_PASSWORD = $signing.storePassword
$env:PIPEROS_CURRENT_KEY_PASSWORD = $signing.keyPassword
$env:PIPEROS_V31_STORE_PASSWORD = $signing.v31StorePassword
$env:PIPEROS_V31_KEY_PASSWORD = $signing.v31KeyPassword
$env:PIPEROS_V32_CLASSICAL_STORE_PASSWORD = $signing.v32ClassicalStorePassword
$env:PIPEROS_V32_CLASSICAL_KEY_PASSWORD = $signing.v32ClassicalKeyPassword
$env:PIPEROS_V32_PQC_STORE_PASSWORD = $signing.v32PqcStorePassword
$env:PIPEROS_V32_PQC_KEY_PASSWORD = $signing.v32PqcKeyPassword
try {
    & $apksigner sign `
        --lineage $lineageFile `
        --rotation-min-sdk-version 33 `
        --v1-signing-enabled true `
        --v2-signing-enabled true `
        --v3-signing-enabled true `
        --v4-signing-enabled true `
        --hybrid-min-sdk-version 37 `
        --ks $currentKeystore `
        --ks-key-alias $signing.keyAlias `
        --ks-pass env:PIPEROS_CURRENT_STORE_PASSWORD `
        --key-pass env:PIPEROS_CURRENT_KEY_PASSWORD `
        --next-signer `
        --ks $rotatedKeystore `
        --ks-key-alias $signing.v31KeyAlias `
        --ks-pass env:PIPEROS_V31_STORE_PASSWORD `
        --key-pass env:PIPEROS_V31_KEY_PASSWORD `
        --next-signer `
        --signer-for-min-sdk-version 37 `
        --signer-lineage $v32ClassicalLineageFile `
        --hybrid-signer-role classical `
        --ks $v32ClassicalKeystore `
        --ks-key-alias $signing.v32ClassicalKeyAlias `
        --ks-pass env:PIPEROS_V32_CLASSICAL_STORE_PASSWORD `
        --key-pass env:PIPEROS_V32_CLASSICAL_KEY_PASSWORD `
        --next-signer `
        --signer-for-min-sdk-version 37 `
        --signer-lineage $v32PqcLineageFile `
        --hybrid-signer-role pqc `
        --ks $v32PqcKeystore `
        --ks-key-alias $signing.v32PqcKeyAlias `
        --ks-pass env:PIPEROS_V32_PQC_STORE_PASSWORD `
        --key-pass env:PIPEROS_V32_PQC_KEY_PASSWORD `
        --out $OutputPath `
        $inputApk
    if ($LASTEXITCODE -ne 0) {
        throw "apksigner failed with exit code $LASTEXITCODE"
    }
} finally {
    Remove-Item Env:PIPEROS_CURRENT_STORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:PIPEROS_CURRENT_KEY_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:PIPEROS_V31_STORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:PIPEROS_V31_KEY_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:PIPEROS_V32_CLASSICAL_STORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:PIPEROS_V32_CLASSICAL_KEY_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:PIPEROS_V32_PQC_STORE_PASSWORD -ErrorAction SilentlyContinue
    Remove-Item Env:PIPEROS_V32_PQC_KEY_PASSWORD -ErrorAction SilentlyContinue
}

if (-not (Test-Path -LiteralPath "$OutputPath.idsig" -PathType Leaf)) {
    throw "V4 sidecar was not created: $OutputPath.idsig"
}
& $apksigner verify --verbose --print-certs --v4-signature-file "$OutputPath.idsig" $OutputPath
if ($LASTEXITCODE -ne 0) {
    throw 'APK and V4 sidecar verification failed.'
}
$v2Check = & $apksigner verify --verbose --min-sdk-version 24 --max-sdk-version 27 $OutputPath 2>&1 | Out-String
if ($LASTEXITCODE -ne 0 -or $v2Check -notmatch 'Verified using v2 scheme \(APK Signature Scheme v2\): true') {
    throw 'V2 compatibility signature verification failed.'
}
Write-Output "Signed APK with V1/V2/V3/V3.1 fallback, V3.2 ML-DSA hybrid, and verified V4 sidecar: $OutputPath"
