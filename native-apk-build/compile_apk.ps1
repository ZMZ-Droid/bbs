$ErrorActionPreference = "Stop"

$baseDir = "C:\Users\HUAWEI\.gemini\antigravity\scratch\deal-hunter-android\native-apk-build"
$toolsDir = "$baseDir\tools"
$buildDir = "$baseDir\build"

New-Item -ItemType Directory -Force -Path $buildDir | Out-Null
New-Item -ItemType Directory -Force -Path "$buildDir\gen" | Out-Null
New-Item -ItemType Directory -Force -Path "$buildDir\classes" | Out-Null
New-Item -ItemType Directory -Force -Path "$buildDir\dex" | Out-Null

# 自动定位解压出来的 JDK 与 Android 构建工具路径
$javaExe = (Get-ChildItem -Path $toolsDir -Filter "java.exe" -Recurse | Select-Object -First 1).FullName
$javacExe = (Get-ChildItem -Path $toolsDir -Filter "javac.exe" -Recurse | Select-Object -First 1).FullName
$keytoolExe = (Get-ChildItem -Path $toolsDir -Filter "keytool.exe" -Recurse | Select-Object -First 1).FullName

$aapt2Exe = (Get-ChildItem -Path $toolsDir -Filter "aapt2.exe" -Recurse | Select-Object -First 1).FullName
$d8Jar = (Get-ChildItem -Path $toolsDir -Filter "d8.jar" -Recurse | Select-Object -First 1).FullName
$zipalignExe = (Get-ChildItem -Path $toolsDir -Filter "zipalign.exe" -Recurse | Select-Object -First 1).FullName
$apksignerJar = (Get-ChildItem -Path $toolsDir -Filter "apksigner.jar" -Recurse | Select-Object -First 1).FullName
$androidJar = (Get-ChildItem -Path $toolsDir -Filter "android.jar" -Recurse | Select-Object -First 1).FullName

Write-Host "1. 使用 aapt2 编译 res 资源..."
& $aapt2Exe compile --dir "$baseDir\res" -o "$buildDir\compiled_res.zip"
if ($LASTEXITCODE -ne 0) { throw "aapt2 compile 失败" }

Write-Host "2. 使用 aapt2 link 生成基础 APK 与 R.java..."
& $aapt2Exe link `
    -I $androidJar `
    --manifest "$baseDir\AndroidManifest.xml" `
    -A "$baseDir\assets" `
    -o "$buildDir\unsigned.apk" `
    "$buildDir\compiled_res.zip" `
    --java "$buildDir\gen" `
    --auto-add-overlay
if ($LASTEXITCODE -ne 0) { throw "aapt2 link 失败" }

Write-Host "3. 使用 javac 编译原生 Java 源码 (src/**/*.java + R.java)..."
Remove-Item -Path "$buildDir\classes\*" -Recurse -Force -ErrorAction SilentlyContinue
$srcJavaFiles = (Get-ChildItem -Path "$baseDir\src" -Filter "*.java" -Recurse).FullName
$javaFiles = @("$buildDir\gen\com\dealhunter\app\R.java") + $srcJavaFiles
& $javacExe -encoding UTF-8 -source 1.8 -target 1.8 -bootclasspath $androidJar -classpath $androidJar -Xlint:all,-deprecation,-rawtypes,-unchecked,-serial -Werror -d "$buildDir\classes" $javaFiles
if ($LASTEXITCODE -ne 0) { throw "javac 编译失败" }

Write-Host "4. 使用 d8.jar 将 .class 字节码转换为 Android Dalvik classes.dex..."
$classFiles = (Get-ChildItem -Path "$buildDir\classes" -Filter "*.class" -Recurse).FullName
& $javaExe -cp $d8Jar com.android.tools.r8.D8 --lib $androidJar --min-api 23 --output "$buildDir\dex" $classFiles
if ($LASTEXITCODE -ne 0) { throw "d8 转换失败" }

Write-Host "5. 将 classes.dex 注入 APK 包..."
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apkArchive = [System.IO.Compression.ZipFile]::Open("$buildDir\unsigned.apk", [System.IO.Compression.ZipArchiveMode]::Update)
$existingDex = $apkArchive.GetEntry("classes.dex")
if ($existingDex) { $existingDex.Delete() }
[System.IO.Compression.ZipFileExtensions]::CreateEntryFromFile($apkArchive, "$buildDir\dex\classes.dex", "classes.dex") | Out-Null
$apkArchive.Dispose()

Write-Host "6. 使用 zipalign 对齐 APK..."
if (Test-Path "$buildDir\aligned.apk") { Remove-Item "$buildDir\aligned.apk" -Force }
& $zipalignExe -f -p 4 "$buildDir\unsigned.apk" "$buildDir\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "zipalign 失败" }

Write-Host "7. 生成签名证书并使用 apksigner.jar 对 APK 进行 V1+V2 签名..."
$keystorePath = "$buildDir\release.keystore"
if (-not (Test-Path $keystorePath)) {
    & $keytoolExe -genkeypair -v `
        -keystore $keystorePath `
        -alias dealhunter `
        -keyalg RSA `
        -keysize 2048 `
        -validity 10000 `
        -storepass 123456 `
        -keypass 123456 `
        -dname "CN=DealHunter, OU=Dev, O=DealHunter, L=Shanghai, ST=Shanghai, C=CN"
}

$finalApkPath = "C:\Users\HUAWEI\.gemini\antigravity\scratch\deal-hunter-android\bbs.apk"
if (Test-Path $finalApkPath) { Remove-Item $finalApkPath -Force }

& $javaExe -jar $apksignerJar sign `
    --ks $keystorePath `
    --ks-key-alias dealhunter `
    --ks-pass pass:123456 `
    --key-pass pass:123456 `
    --v1-signing-enabled true `
    --v2-signing-enabled true `
    --v3-signing-enabled true `
    --out $finalApkPath `
    "$buildDir\aligned.apk"
if ($LASTEXITCODE -ne 0) { throw "apksigner 签名失败" }

Write-Host "8. 校验 APK 签名完整性..."
& $javaExe -jar $apksignerJar verify --verbose $finalApkPath
if ($LASTEXITCODE -ne 0) { throw "APK 签名校验未通过" }

Write-Host "✅ 编译并签名成功！输出路径: $finalApkPath"
Get-Item $finalApkPath | Select-Object FullName, Length, LastWriteTime
