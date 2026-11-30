$ErrorActionPreference = 'Stop'
$repoRoot = Split-Path -Parent $PSScriptRoot
$signingDirectory = Join-Path $env:USERPROFILE '.android\PiperOS'
$propertiesFile = Join-Path $signingDirectory 'signing.properties'
$properties = @{}
foreach ($line in Get-Content -LiteralPath $propertiesFile) {
    if ($line -match '^\s*([^#=]+)=(.*)$') {
        $properties[$Matches[1].Trim()] = $Matches[2].Trim()
    }
}
if ($properties.ContainsKey('v32ClassicalStoreFile') -or $properties.ContainsKey('v32PqcStoreFile')) {
    throw 'V3.2 signing properties already exist; refusing to overwrite key material.'
}

$keytoolDirectory = Join-Path $env:ProgramFiles 'Android\Android Studio\jbr\bin'
$env:JAVA_HOME = Split-Path -Parent $keytoolDirectory
$env:PATH = $keytoolDirectory + ';' + $env:PATH
$keytool = Join-Path $keytoolDirectory 'keytool.exe'
$buildTools = Join-Path $env:LOCALAPPDATA 'Android\Sdk\build-tools\37.0.0'
$apksigner = Join-Path $buildTools 'apksigner.bat'
$lineageInput = Join-Path $repoRoot 'app\signing\piperos-signing-lineage-v31.bin'
$classicalStore = Join-Path $signingDirectory 'PiperOS-release-v32-classical.p12'
$pqcStore = Join-Path $signingDirectory 'PiperOS-release-v32-pqc.p12'
$classicalAlias = 'piperos-v32-classical'
$pqcAlias = 'piperos-v32-pqc'
$classicalLineage = Join-Path $repoRoot 'app\signing\piperos-signing-lineage-v32-classical.bin'
$pqcLineage = Join-Path $repoRoot 'app\signing\piperos-signing-lineage-v32-pqc.bin'
$classicalCertificate = Join-Path $repoRoot 'app\signing\piperos-signing-v32-classical.cer'
$pqcCertificate = Join-Path $repoRoot 'app\signing\piperos-signing-v32-pqc.cer'

foreach ($path in @($classicalStore, $pqcStore, $classicalLineage, $pqcLineage, $classicalCertificate, $pqcCertificate)) {
    if (Test-Path -LiteralPath $path) { throw "Refusing to overwrite existing signing material: $path" }
}

function New-StorePassword {
    $bytes = [byte[]]::new(32)
    [System.Security.Cryptography.RandomNumberGenerator]::Fill($bytes)
    return [Convert]::ToBase64String($bytes).TrimEnd('=').Replace('+', '-').Replace('/', '_')
}

$classicalPassword = New-StorePassword
$pqcPassword = New-StorePassword
$env:PIPEROS_V32_CLASSICAL_PASSWORD = $classicalPassword
$env:PIPEROS_V32_PQC_PASSWORD = $pqcPassword
$env:PIPEROS_V31_STORE_PASSWORD = $properties.v31StorePassword
$env:PIPEROS_V31_KEY_PASSWORD = $properties.v31KeyPassword

& $keytool -genkeypair -alias $classicalAlias -keyalg RSA -keysize 3072 -sigalg SHA384withRSA `
    -dname 'CN=PiperOS Tool V3.2 Classical,O=PiperOS,C=VN' -validity 10950 -storetype PKCS12 `
    -keystore $classicalStore -storepass:env PIPEROS_V32_CLASSICAL_PASSWORD -keypass:env PIPEROS_V32_CLASSICAL_PASSWORD
if ($LASTEXITCODE -ne 0) { throw 'Could not create the new V3.2 classical key.' }

& $keytool -genkeypair -alias $pqcAlias -keyalg ML-DSA-65 `
    -dname 'CN=PiperOS Tool V3.2 ML-DSA-65,O=PiperOS,C=VN' -validity 10950 -storetype PKCS12 `
    -keystore $pqcStore -storepass:env PIPEROS_V32_PQC_PASSWORD -keypass:env PIPEROS_V32_PQC_PASSWORD
if ($LASTEXITCODE -ne 0) { throw 'Could not create the new V3.2 ML-DSA-65 key.' }

& $apksigner rotate --in $lineageInput --out $classicalLineage `
    --old-signer --ks $properties.v31StoreFile --ks-key-alias $properties.v31KeyAlias `
    --ks-pass env:PIPEROS_V31_STORE_PASSWORD --key-pass env:PIPEROS_V31_KEY_PASSWORD `
    --set-rollback true --new-signer --ks $classicalStore --ks-key-alias $classicalAlias `
    --ks-pass env:PIPEROS_V32_CLASSICAL_PASSWORD --key-pass env:PIPEROS_V32_CLASSICAL_PASSWORD
if ($LASTEXITCODE -ne 0) { throw 'Could not create the V3.2 classical signer lineage.' }

& $apksigner rotate --in $lineageInput --out $pqcLineage `
    --old-signer --ks $properties.v31StoreFile --ks-key-alias $properties.v31KeyAlias `
    --ks-pass env:PIPEROS_V31_STORE_PASSWORD --key-pass env:PIPEROS_V31_KEY_PASSWORD `
    --set-rollback true --new-signer --ks $pqcStore --ks-key-alias $pqcAlias `
    --ks-pass env:PIPEROS_V32_PQC_PASSWORD --key-pass env:PIPEROS_V32_PQC_PASSWORD
if ($LASTEXITCODE -ne 0) { throw 'Could not create the V3.2 PQC signer lineage.' }

& $keytool -exportcert -alias $classicalAlias -keystore $classicalStore `
    -storepass:env PIPEROS_V32_CLASSICAL_PASSWORD -file $classicalCertificate
if ($LASTEXITCODE -ne 0) { throw 'Could not export the V3.2 classical certificate.' }
& $keytool -exportcert -alias $pqcAlias -keystore $pqcStore `
    -storepass:env PIPEROS_V32_PQC_PASSWORD -file $pqcCertificate
if ($LASTEXITCODE -ne 0) { throw 'Could not export the V3.2 ML-DSA certificate.' }

$classicalStoreProperty = $classicalStore.Replace('\', '/')
$pqcStoreProperty = $pqcStore.Replace('\', '/')
$propertiesText = @(
    "v32ClassicalStoreFile=$classicalStoreProperty",
    "v32ClassicalKeyAlias=$classicalAlias",
    "v32ClassicalStorePassword=$classicalPassword",
    "v32ClassicalKeyPassword=$classicalPassword",
    "v32PqcStoreFile=$pqcStoreProperty",
    "v32PqcKeyAlias=$pqcAlias",
    "v32PqcStorePassword=$pqcPassword",
    "v32PqcKeyPassword=$pqcPassword"
) -join [Environment]::NewLine
[System.IO.File]::AppendAllText($propertiesFile, [Environment]::NewLine + $propertiesText + [Environment]::NewLine, [System.Text.UTF8Encoding]::new($false))

Write-Output 'V3.2 signer keys and shared-ancestry lineages created. Private keystores remain under the user profile.'
Write-Output 'Public signing certificate SHA-1/SHA-256 fingerprints:'
& $keytool -list -v -alias $classicalAlias -keystore $classicalStore -storepass:env PIPEROS_V32_CLASSICAL_PASSWORD |
    Select-String 'SHA1:|SHA256:'
& $keytool -list -v -alias $pqcAlias -keystore $pqcStore -storepass:env PIPEROS_V32_PQC_PASSWORD |
    Select-String 'SHA1:|SHA256:'
