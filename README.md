# Sleepbot – Android

Schlanke lokale Schlafaufzeichnung mit Übersicht, Statistik, editierbaren Nächten und rückwirkend anwendbarem Schlafziel.

## Build
Das Projekt verwendet Android Gradle Plugin 8.13.2, Kotlin 2.2.20, Gradle 8.13 und Android SDK 36.
Der Workflow `.github/workflows/build-apk.yml` baut bei jedem Push auf `main` automatisch eine Debug-APK und veröffentlicht sie als GitHub Actions Artefakt.

Die APK liegt nach erfolgreichem Build unter `app/build/outputs/apk/debug/app-debug.apk`.
