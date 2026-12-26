# APK Workbench

An offline-first Android APK inspection and reverse-engineering workbench.

## Current modules
- Local SAF import; APK code is never executed.
- DEX extraction and Baksmali disassembly for multidex APKs.
- Binary AndroidManifest.xml decoding through apk-parser.
- Permission audit: Android permissions plus OEM namespace recognition for Huawei/Honor, Xiaomi/MIUI, OPPO/ColorOS/OnePlus, vivo/iQOO, Samsung and Meizu. Unknown vendor permissions remain visible rather than being silently discarded.
- Advertising SDK signature matching for common mediation/ad stacks (Google Mobile Ads, AppLovin, Unity Ads, Meta, LevelPlay/ironSource, Pangle, Mintegral, Huawei Ads, Baidu, Kuaishou and Xiaomi).
- Static domain/IP extraction from DEX and selected APK resources/configuration files.
- User-triggered TCP reachability check to port 443. The endpoint list displays only the address and connection result; it does not invent a purpose declaration.
- JSON pretty printing and text/Smali/XML preview.

## Interpretation limits
- A declared permission is not proof that the app actually exercised it; runtime grants and OS policy also matter.
- OEM permission namespaces are recognized heuristically. A permission name alone cannot establish its exact behavior on every firmware release.
- Ad SDK detection is signature-based and may miss obfuscated, dynamically loaded or custom SDKs; a match is not proof that an ad was displayed.
- Domains/IPs are static strings found in scanned files. They may be dead, unused, encrypted, assembled at runtime or unrelated. A failed TCP probe can reflect firewall, DNS, regional routing or server policy; it does not prove an endpoint is malicious.
- TCP probing is performed only after the user taps the check button. The app itself uses INTERNET solely for this optional check; file parsing remains local.

## Build
Targets Android API 35, min API 26, JDK 17, Gradle 8.9.
Run gradle :app:assembleDebug from this directory.

## Security
Only analyze files the user is authorized to inspect. Treat imported files as untrusted input and never execute APK code.
