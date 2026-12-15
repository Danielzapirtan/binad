# Morphix for Android

This is a native Android companion to `projects/morphix`. It uses Android's
document picker and writes converted files directly to a location selected by
the user; it does not upload documents or require storage permissions.

## Supported conversion

- Input: PDF, DRM-free MOBI/PRC, EPUB, TXT, Markdown, HTML
- Output: EPUB, HTML, Markdown, TXT
- MOBI/PRC text is decoded from PalmDOC compression and packaged as an EPUB.
  Encrypted/DRM-protected books are rejected.
- PDF files with extractable text can be converted to any supported output.
  Scanned/image-only PDFs and password-protected PDFs are not supported.

This first native version focuses on local conversion. The Flask app's DOCX
handling, document splitting, and AI-assisted operations are not included.
Conversion preserves text and basic Markdown headings; images, layout,
formatting, and EPUB resources are not preserved.

## Build

Open this `android` directory in Android Studio and build the `app` module, or
run `./gradlew :app:assembleDebug` here. The project uses Android Gradle Plugin
8.7.3, Java 17, and Android SDK 35. The debug APK is written to
`app/build/outputs/apk/debug/app-debug.apk`.
