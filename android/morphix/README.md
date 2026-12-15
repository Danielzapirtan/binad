# Morphix for Android

This is a native Android companion to `projects/morphix`. It uses Android's
document picker and writes converted files directly to a location selected by
the user; it does not upload documents or require storage permissions.

## Supported conversion

- Input: PDF, DOCX, DRM-free MOBI/PRC, EPUB, TXT, Markdown, HTML
- Output: DOCX, EPUB, HTML, Markdown, TXT
- MOBI/PRC text is decoded from PalmDOC compression and packaged as an EPUB.
  Encrypted/DRM-protected books are rejected.
- PDF files with extractable text can be converted to any supported output.
  Scanned/image-only PDFs and password-protected PDFs are not supported.
- DOCX paragraphs and heading styles can be converted to any supported output.
- DOCX export creates a text-only document with paragraph and heading styles.

This first native version focuses on local conversion. DOCX conversion keeps
paragraph text and heading levels; images, tables, and detailed formatting are
not preserved. The Flask app's document splitting and AI-assisted operations
are not included. Other conversions preserve text and basic Markdown headings;
images, layout, formatting, and EPUB resources are not preserved.

## Build

Open the `android/morphix` directory in Android Studio and build the `app`
module, or run `./gradlew :app:assembleDebug` here. The project uses Android
Gradle Plugin 8.7.3, Java 17, and Android SDK 35. The debug APK is written to
`app/build/outputs/apk/debug/app-debug.apk`.
