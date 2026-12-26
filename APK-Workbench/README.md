# APK Workbench

An offline-first Android APK inspection and reverse-engineering workbench.

## Current baseline (0.1)
- Android-native Kotlin + Jetpack Compose application shell.
- SAF file picker; no broad storage permission required.
- Local APK/ZIP entry inventory.
- DEX magic/header metadata inspection.
- JSON object pretty-printing and text/Smali/XML preview.
- No APK upload, account, or network dependency in the analysis path.

## Planned engine modules
1. DEX: baksmali/dexlib2 disassembly, class/method index, searchable Smali.
2. Android resources: binary XML / Manifest decoder, ARSC resources and resource-ID mapping.
3. Code view: optional JADX integration for Java-like pseudocode (license and Android-runtime compatibility review required).
4. Game formats: Unity serialized files/AssetBundles, Unreal PAK/IoStore metadata, generic archive and binary inspectors.
5. Assets: image/audio/font/texture metadata and export.
6. Localization: offline glossary, string-table translation and optional downloadable on-device translation packs.

## Build
The project targets Android API 35, min API 26, JDK 17, Gradle 8.9.
Run gradle :app:assembleDebug from this directory.

## Security
Only analyze files the user is authorized to inspect. The app treats imported files as untrusted input and should never execute APK code.
