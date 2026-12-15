# Morphix for Android

This is a native Android companion to `projects/morphix`. It uses Android's
document picker and writes converted files directly to a location selected by
the user; it does not upload documents or require storage permissions.

## Supported conversion

- Input: PDF, DOCX, DRM-free MOBI/PRC, EPUB, TXT, Markdown, HTML
- Output: PDF, DOCX, EPUB, HTML, Markdown, TXT
- MOBI/PRC text is decoded from PalmDOC compression and packaged as an EPUB.
  Encrypted/DRM-protected books are rejected.
- PDF files can be converted using selectable text; pages without extractable
  text are OCR'd on-device with the bundled Latin text-recognition model.
  Password-protected PDFs are not supported.
- DOCX paragraphs and heading styles can be converted to any supported output.
- DOCX export creates a text-only document with paragraph and heading styles.
- PDF export creates a text-only document with wrapped paragraphs and headings;
  original images, layout, and formatting are not preserved.
- Split PDF files using 1-based page ranges, EPUBs using chapter ranges in
  reading order, or DOCX, TXT, Markdown and HTML at top-level headings.
  Selected parts are saved together in one ZIP. MOBI/PRC splitting is not
  supported.

This first native version focuses on local conversion. DOCX conversion keeps
paragraph text and heading levels; images, tables, and detailed formatting are
not preserved. Splitting heading-based documents re-renders the text and
headings, so images and other formatting are not preserved. The Flask app's
AI-assisted operations are not included. Other conversions preserve text and
basic Markdown headings; images, layout, formatting, and EPUB resources are
not preserved.

## Build

Open the `android/morphix` directory in Android Studio and build the `app`
module, or run `./gradlew :app:assembleDebug` here. The project uses Android
Gradle Plugin 8.7.3, Java 17, and Android SDK 35. The debug APK is written to
`app/build/outputs/apk/debug/app-debug.apk`.
