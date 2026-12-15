package com.monad.morphix;

import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException;

import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.pdf.PdfDocument;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.util.Xml;

import java.io.ByteArrayOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import java.util.zip.CRC32;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

final class DocumentConverter {
    private static final int MAX_INPUT_BYTES = 150 * 1024 * 1024;
    private static final int MAX_DECOMPRESSED_BYTES = 256 * 1024 * 1024;

    private DocumentConverter() {}

    static void convert(InputStream input, String inputName, String target, OutputStream output) throws IOException {
        String extension = extension(inputName);
        byte[] source = readLimited(input, MAX_INPUT_BYTES);
        String title = baseName(inputName);
        String text;
        List<Block> blocks = null;
        if (extension.equals("mobi") || extension.equals("prc")) {
            MobiReader.Result book = MobiReader.read(source);
            text = book.text;
            if (!book.title.isEmpty()) title = book.title;
        } else if (extension.equals("docx")) {
            blocks = readDocx(source);
            text = null;
        } else if (extension.equals("epub")) {
            text = readEpub(source);
        } else if (extension.equals("pdf")) {
            text = readPdf(source);
        } else if (extension.equals("txt") || extension.equals("md") || extension.equals("markdown")) {
            text = new String(source, StandardCharsets.UTF_8);
        } else if (extension.equals("html") || extension.equals("htm")) {
            text = htmlToText(new String(source, StandardCharsets.UTF_8));
        } else {
            throw new IOException("Unsupported input format: ." + extension);
        }

        if (blocks == null) blocks = parseBlocks(text);
        switch (target) {
            case "pdf":
                writePdf(blocks, output);
                break;
            case "epub":
                writeEpub(blocks, title, output);
                break;
            case "html":
                output.write(renderHtml(blocks, title).getBytes(StandardCharsets.UTF_8));
                break;
            case "md":
                output.write(renderMarkdown(blocks).getBytes(StandardCharsets.UTF_8));
                break;
            case "txt":
                output.write(renderText(blocks).getBytes(StandardCharsets.UTF_8));
                break;
            case "docx":
                writeDocx(blocks, output);
                break;
            default:
                throw new IOException("Unsupported output format: ." + target);
        }
    }

    static String outputName(String source, String target) {
        return baseName(source) + "." + target;
    }

    static boolean supportsSplitting(String inputName) {
        String extension = extension(inputName);
        return extension.equals("pdf") || extension.equals("docx") || extension.equals("txt")
                || extension.equals("md") || extension.equals("markdown")
                || extension.equals("html") || extension.equals("htm") || extension.equals("epub");
    }

    static String mimeType(String format) {
        switch (format) {
            case "pdf": return "application/pdf";
            case "epub": return "application/epub+zip";
            case "html": return "text/html";
            case "md": return "text/markdown";
            case "docx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "zip": return "application/zip";
            default: return "text/plain";
        }
    }

    static void split(InputStream input, String inputName, String rangeSpec, OutputStream output) throws IOException {
        String extension = extension(inputName);
        byte[] source = readLimited(input, MAX_INPUT_BYTES);
        ZipOutputStream archive = new ZipOutputStream(output, StandardCharsets.UTF_8);
        String stem = baseName(inputName);

        if (extension.equals("pdf")) {
            splitPdf(source, rangeSpec, stem, archive);
        } else if (extension.equals("epub")) {
            EpubSplitter.split(source, rangeSpec, stem, archive);
        } else if (extension.equals("docx") || extension.equals("txt") || extension.equals("md")
                || extension.equals("markdown") || extension.equals("html") || extension.equals("htm")) {
            List<Block> blocks;
            if (extension.equals("docx")) {
                blocks = readDocx(source);
            } else {
                String text = extension.equals("html") || extension.equals("htm")
                        ? htmlToText(new String(source, StandardCharsets.UTF_8))
                        : new String(source, StandardCharsets.UTF_8);
                blocks = parseBlocks(text);
            }
            List<List<Block>> sections = groupBlocks(blocks);
            if (sections.size() < 2) {
                throw new IOException("At least two top-level headings are needed to split this document.");
            }
            List<Range> ranges = parseRanges(rangeSpec, sections.size());
            String outputExtension = extension.equals("htm") ? "html"
                    : extension.equals("markdown") ? "md" : extension;
            for (int i = 0; i < ranges.size(); i++) {
                Range range = ranges.get(i);
                List<Block> part = new ArrayList<>();
                for (int section = range.first; section <= range.last; section++) {
                    part.addAll(sections.get(section));
                }
                String filename = partName(stem, i + 1, outputExtension);
                archive.putNextEntry(new ZipEntry(filename));
                writeDocumentPart(part, outputExtension, stem, archive);
                archive.closeEntry();
            }
        } else {
            throw new IOException("Splitting is supported for PDF, EPUB, DOCX, TXT, Markdown and HTML files.");
        }

        archive.finish();
        archive.flush();
    }

    private static void splitPdf(byte[] bytes, String rangeSpec, String stem, ZipOutputStream archive)
            throws IOException {
        try (PDDocument source = PDDocument.load(new java.io.ByteArrayInputStream(bytes))) {
            List<Range> ranges = parseRanges(rangeSpec, source.getNumberOfPages());
            for (int i = 0; i < ranges.size(); i++) {
                Range range = ranges.get(i);
                archive.putNextEntry(new ZipEntry(partName(stem, i + 1, "pdf")));
                try (PDDocument part = new PDDocument()) {
                    for (int page = range.first; page <= range.last; page++) {
                        part.importPage(source.getPage(page));
                    }
                    part.save(new FilterOutputStream(archive) {
                        @Override
                        public void close() throws IOException {
                            flush();
                        }
                    });
                }
                archive.closeEntry();
            }
        } catch (InvalidPasswordException error) {
            throw new IOException("Password-protected PDFs cannot be split.", error);
        }
    }

    private static void writeDocumentPart(List<Block> blocks, String extension, String title, OutputStream output)
            throws IOException {
        switch (extension) {
            case "docx":
                ByteArrayOutputStream docx = new ByteArrayOutputStream();
                writeDocx(blocks, docx);
                docx.writeTo(output);
                break;
            case "html":
                output.write(renderHtml(blocks, title).getBytes(StandardCharsets.UTF_8));
                break;
            case "md":
            case "markdown":
                output.write(renderMarkdown(blocks).getBytes(StandardCharsets.UTF_8));
                break;
            default:
                output.write(renderText(blocks).getBytes(StandardCharsets.UTF_8));
                break;
        }
    }

    static List<Range> parseRanges(String specification, int total) throws IOException {
        if (specification == null || specification.trim().isEmpty()) {
            throw new IOException("Enter ranges such as 1-3,5.");
        }
        List<Range> ranges = new ArrayList<>();
        for (String tokenValue : specification.split(",")) {
            String token = tokenValue.trim();
            String[] bounds = token.split("-", -1);
            if (bounds.length > 2 || bounds[0].trim().isEmpty()
                    || (bounds.length == 2 && bounds[1].trim().isEmpty())) {
                throw new IOException("Invalid range '" + token + "'. Use ranges such as 1-3,5.");
            }
            try {
                int first = Integer.parseInt(bounds[0].trim());
                int last = bounds.length == 1 ? first : Integer.parseInt(bounds[1].trim());
                if (first < 1 || last < first || last > total) {
                    throw new IOException("Range '" + token + "' is outside the document (1-" + total + ").");
                }
                ranges.add(new Range(first - 1, last - 1));
            } catch (NumberFormatException error) {
                throw new IOException("Invalid range '" + token + "'. Use ranges such as 1-3,5.", error);
            }
        }
        if (ranges.isEmpty()) throw new IOException("Enter at least one range.");
        return ranges;
    }

    private static List<List<Block>> groupBlocks(List<Block> blocks) {
        List<List<Block>> sections = new ArrayList<>();
        List<Block> current = new ArrayList<>();
        for (Block block : blocks) {
            if (block.level == 1 && !current.isEmpty()) {
                sections.add(current);
                current = new ArrayList<>();
            }
            current.add(block);
        }
        if (!current.isEmpty()) sections.add(current);
        return sections;
    }

    static String partName(String stem, int number, String extension) {
        return stem + "-part-" + String.format(Locale.ROOT, "%02d", number) + "." + extension;
    }

    private static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static String baseName(String name) {
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        return stem.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
    }

    private static byte[] readLimited(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[16 * 1024];
        int total = 0;
        int count;
        while ((count = input.read(buffer)) != -1) {
            total += count;
            if (total > limit) {
                String message = limit == MAX_INPUT_BYTES
                        ? "Input is larger than the 150 MB limit."
                        : "Expanded document exceeds the 256 MB limit.";
                throw new IOException(message);
            }
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }

    private static String readPdf(byte[] bytes) throws IOException {
        return PdfOcrReader.read(bytes);
    }

    private static List<Block> readDocx(byte[] bytes) throws IOException {
        byte[] documentXml = null;
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!entry.isDirectory() && entry.getName().equals("word/document.xml")) {
                    documentXml = readLimited(zip, MAX_DECOMPRESSED_BYTES);
                    break;
                }
                zip.closeEntry();
            }
        } catch (IllegalArgumentException error) {
            throw new IOException("Invalid DOCX archive.", error);
        }
        if (documentXml == null) throw new IOException("Invalid DOCX: document content was not found.");

        DocxContentHandler handler = new DocxContentHandler();
        try {
            XmlPullParser parser = Xml.newPullParser();
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_DOCDECL, false);
            parser.setInput(new java.io.ByteArrayInputStream(documentXml), null);
            int event;
            while ((event = parser.next()) != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.TEXT) {
                    handler.characters(parser.getText());
                    continue;
                }
                String name = parser.getName();
                if (name == null) continue;
                if (event == XmlPullParser.START_TAG) {
                    String value = parser.getAttributeValue(
                            "http://schemas.openxmlformats.org/wordprocessingml/2006/main", "val");
                    handler.startElement(name, value);
                } else if (event == XmlPullParser.END_TAG) {
                    handler.endElement(name);
                }
            }
        } catch (XmlPullParserException error) {
            throw new IOException("Could not read the DOCX document content: " + error.getMessage(), error);
        }
        if (handler.blocks.isEmpty()) throw new IOException("No readable text was found in the DOCX.");
        return handler.blocks;
    }

    private static String readEpub(byte[] bytes) throws IOException {
        StringBuilder text = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new java.io.ByteArrayInputStream(bytes))) {
            ZipEntry entry;
            int total = 0;
            while ((entry = zip.getNextEntry()) != null) {
                String name = entry.getName().toLowerCase(Locale.ROOT);
                if (!entry.isDirectory() && (name.endsWith(".xhtml") || name.endsWith(".html") || name.endsWith(".htm"))) {
                    byte[] content = readLimited(zip, MAX_DECOMPRESSED_BYTES - total);
                    total += content.length;
                    text.append(htmlToText(new String(content, StandardCharsets.UTF_8))).append("\n\n");
                    if (total >= MAX_DECOMPRESSED_BYTES) throw new IOException("EPUB expands beyond the 256 MB limit.");
                }
                zip.closeEntry();
            }
        } catch (IllegalArgumentException error) {
            throw new IOException("Invalid EPUB archive.", error);
        }
        if (text.length() == 0) throw new IOException("No readable XHTML content was found in the EPUB.");
        return text.toString();
    }

    static String htmlToText(String html) {
        String withHeadings = html;
        for (int level = 1; level <= 6; level++) {
            String hashes = new String(new char[level]).replace("\0", "#");
            withHeadings = withHeadings.replaceAll(
                    "(?is)<h" + level + "\\b[^>]*>(.*?)</h" + level + "\\s*>",
                    "\n" + hashes + " $1\n");
        }
        String withBreaks = withHeadings.replaceAll("(?is)<(br|/p|/div|/h[1-6]|/li|/tr|/section|/article)\\b[^>]*>", "\n");
        withBreaks = withBreaks.replaceAll("(?is)<(p|div|h[1-6]|li|tr|section|article)\\b[^>]*>", "\n");
        String plain = withBreaks.replaceAll("(?is)<script\\b[^>]*>.*?</script>", "")
                .replaceAll("(?is)<style\\b[^>]*>.*?</style>", "")
                .replaceAll("(?s)<[^>]*>", "");
        return decodeEntities(plain).replaceAll("[ \\t\\x0B\\f]+", " ")
                .replaceAll(" *\\n *", "\n").replaceAll("\\n{3,}", "\n\n").trim();
    }

    private static String decodeEntities(String text) {
        return text.replace("&nbsp;", " ").replace("&#160;", " ")
                .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'");
    }

    private static List<Block> parseBlocks(String text) {
        List<Block> blocks = new ArrayList<>();
        StringBuilder paragraph = new StringBuilder();
        for (String line : text.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty()) {
                flushParagraph(blocks, paragraph);
                continue;
            }
            int headingLevel = markdownHeadingLevel(trimmed);
            if (headingLevel > 0) {
                flushParagraph(blocks, paragraph);
                blocks.add(new Block(headingLevel, trimmed.substring(headingLevel).trim()));
            } else {
                if (paragraph.length() > 0) paragraph.append(' ');
                paragraph.append(trimmed);
            }
        }
        flushParagraph(blocks, paragraph);
        return blocks;
    }

    private static int markdownHeadingLevel(String line) {
        int count = 0;
        while (count < line.length() && count < 6 && line.charAt(count) == '#') count++;
        return count > 0 && count < line.length() && Character.isWhitespace(line.charAt(count)) ? count : 0;
    }

    private static void flushParagraph(List<Block> blocks, StringBuilder paragraph) {
        if (paragraph.length() > 0) {
            blocks.add(new Block(0, paragraph.toString()));
            paragraph.setLength(0);
        }
    }

    static final class Range {
        final int first;
        final int last;

        Range(int first, int last) {
            this.first = first;
            this.last = last;
        }
    }

    private static final class DocxContentHandler {
        final List<Block> blocks = new ArrayList<>();
        private StringBuilder paragraph;
        private boolean inText;
        private int headingLevel;

        void startElement(String name, String value) {
            if (name.equals("p")) {
                paragraph = new StringBuilder();
                headingLevel = 0;
            } else if (paragraph != null && name.equals("pStyle")) {
                headingLevel = Math.max(headingLevel, headingLevel(value));
            } else if (paragraph != null && name.equals("outlineLvl") && value != null) {
                try {
                    int outlineLevel = Integer.parseInt(value) + 1;
                    if (outlineLevel >= 1 && outlineLevel <= 6) {
                        headingLevel = Math.max(headingLevel, outlineLevel);
                    }
                } catch (NumberFormatException ignored) {
                }
            } else if (paragraph != null && name.equals("t")) {
                inText = true;
            } else if (paragraph != null && (name.equals("tab"))) {
                paragraph.append('\t');
            } else if (paragraph != null && (name.equals("br") || name.equals("cr"))) {
                paragraph.append('\n');
            }
        }

        void characters(String text) {
            if (inText && paragraph != null) paragraph.append(text);
        }

        void endElement(String name) {
            if (name.equals("t")) {
                inText = false;
            } else if (name.equals("p") && paragraph != null) {
                String value = paragraph.toString().trim();
                if (!value.isEmpty()) blocks.add(new Block(headingLevel, value));
                paragraph = null;
                inText = false;
            }
        }

        private static int headingLevel(String style) {
            if (style == null || !style.toLowerCase(Locale.ROOT).startsWith("heading")) return 0;
            String suffix = style.substring("heading".length()).trim();
            try {
                int level = Integer.parseInt(suffix);
                return level >= 1 && level <= 6 ? level : 0;
            } catch (NumberFormatException ignored) {
                return 0;
            }
        }
    }

    private static String renderText(List<Block> blocks) {
        StringBuilder result = new StringBuilder();
        for (Block block : blocks) {
            if (block.level > 0) result.append(block.text).append('\n');
            else result.append(block.text).append("\n\n");
        }
        return result.length() == 0 ? "(empty document)\n" : result.toString().trim() + "\n";
    }

    private static void writePdf(List<Block> blocks, OutputStream output) throws IOException {
        PdfDocument document = new PdfDocument();
        PdfPageWriter writer = new PdfPageWriter(document);
        try {
            writer.write(blocks);
            document.writeTo(output);
        } finally {
            document.close();
        }
    }

    private static final class PdfPageWriter {
        private static final int PAGE_WIDTH = 612;
        private static final int PAGE_HEIGHT = 792;
        private static final int MARGIN = 58;
        private static final int CONTENT_WIDTH = PAGE_WIDTH - MARGIN * 2;
        private static final int CONTENT_BOTTOM = PAGE_HEIGHT - MARGIN;

        private final PdfDocument document;
        private PdfDocument.Page page;
        private android.graphics.Canvas canvas;
        private int y;
        private int pageNumber;

        PdfPageWriter(PdfDocument document) {
            this.document = document;
        }

        void write(List<Block> blocks) {
            startPage();
            List<Block> content = blocks.isEmpty()
                    ? java.util.Collections.singletonList(new Block(0, "(empty document)"))
                    : blocks;
            for (Block block : content) {
                boolean heading = block.level > 0;
                TextPaint paint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
                paint.setColor(android.graphics.Color.BLACK);
                paint.setTypeface(heading
                        ? Typeface.create("sans-serif", Typeface.BOLD)
                        : Typeface.create("sans-serif", Typeface.NORMAL));
                paint.setTextSize(textSize(block.level));
                StaticLayout layout = StaticLayout.Builder
                        .obtain(block.text, 0, block.text.length(), paint, CONTENT_WIDTH)
                        .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                        .setIncludePad(false)
                        .build();

                int before = heading ? headingSpace(block.level) : 0;
                int firstLineHeight = layout.getLineBottom(0) - layout.getLineTop(0);
                if (y + before + firstLineHeight > CONTENT_BOTTOM && y > MARGIN) {
                    finishPage();
                    startPage();
                }
                y += before;
                for (int line = 0; line < layout.getLineCount(); line++) {
                    int top = layout.getLineTop(line);
                    int bottom = layout.getLineBottom(line);
                    int lineHeight = Math.max(1, bottom - top);
                    if (y + lineHeight > CONTENT_BOTTOM) {
                        finishPage();
                        startPage();
                    }
                    canvas.save();
                    canvas.translate(MARGIN, y - top);
                    canvas.clipRect(0, top, CONTENT_WIDTH, bottom);
                    layout.draw(canvas);
                    canvas.restore();
                    y += lineHeight;
                }
                y += heading ? 6 : 8;
            }
            finishPage();
        }

        private void startPage() {
            PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(
                    PAGE_WIDTH, PAGE_HEIGHT, ++pageNumber).create();
            page = document.startPage(info);
            canvas = page.getCanvas();
            y = MARGIN;
        }

        private void finishPage() {
            if (page != null) {
                document.finishPage(page);
                page = null;
                canvas = null;
            }
        }

        private static float textSize(int level) {
            switch (level) {
                case 1: return 22;
                case 2: return 18;
                case 3: return 16;
                case 4: return 14;
                case 5:
                case 6: return 13;
                default: return 12;
            }
        }

        private static int headingSpace(int level) {
            return level == 1 ? 16 : level == 2 ? 12 : 8;
        }
    }

    private static String renderMarkdown(List<Block> blocks) {
        StringBuilder result = new StringBuilder();
        for (Block block : blocks) {
            if (block.level > 0) {
                for (int i = 0; i < block.level; i++) result.append('#');
                result.append(' ');
            }
            result.append(block.text).append("\n\n");
        }
        return result.length() == 0 ? "*(empty document)*\n" : result.toString().trim() + "\n";
    }

    private static String renderHtml(List<Block> blocks, String title) {
        StringBuilder result = new StringBuilder("<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>")
                .append(escapeHtml(title)).append("</title></head><body>");
        for (Block block : blocks) {
            if (block.level > 0) result.append("<h").append(block.level).append('>')
                    .append(escapeHtml(block.text)).append("</h").append(block.level).append('>');
            else result.append("<p>").append(escapeHtml(block.text)).append("</p>");
        }
        return result.append("</body></html>").toString();
    }

    private static void writeDocx(List<Block> blocks, OutputStream output) throws IOException {
        ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8);
        put(zip, "[Content_Types].xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                        + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                        + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                        + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                        + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                        + "</Types>");
        put(zip, "_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                        + "</Relationships>");
        put(zip, "word/_rels/document.xml.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                        + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                        + "</Relationships>");
        put(zip, "word/styles.xml", renderDocxStyles());
        put(zip, "word/document.xml", renderDocxDocument(blocks));
        zip.finish();
        zip.flush();
    }

    private static String renderDocxDocument(List<Block> blocks) {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>");
        for (Block block : blocks) {
            xml.append("<w:p>");
            if (block.level > 0) {
                xml.append("<w:pPr><w:pStyle w:val=\"Heading").append(block.level)
                        .append("\"/></w:pPr>");
            }
            xml.append("<w:r><w:t xml:space=\"preserve\">")
                    .append(escapeXml(block.text)).append("</w:t></w:r></w:p>");
        }
        return xml.append("<w:sectPr><w:pgSz w:w=\"12240\" w:h=\"15840\"/>")
                .append("<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" ")
                .append("w:header=\"720\" w:footer=\"720\" w:gutter=\"0\"/></w:sectPr>")
                .append("</w:body></w:document>").toString();
    }

    private static String renderDocxStyles() {
        StringBuilder xml = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>")
                .append("<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">")
                .append("<w:style w:type=\"paragraph\" w:default=\"1\" w:styleId=\"Normal\">")
                .append("<w:name w:val=\"Normal\"/></w:style>");
        for (int level = 1; level <= 6; level++) {
            int size = Math.max(22, 32 - (level - 1) * 2);
            xml.append("<w:style w:type=\"paragraph\" w:styleId=\"Heading").append(level).append("\">")
                    .append("<w:name w:val=\"heading ").append(level).append("\"/>")
                    .append("<w:basedOn w:val=\"Normal\"/><w:next w:val=\"Normal\"/><w:qFormat/>")
                    .append("<w:pPr><w:keepNext/><w:spacing w:before=\"240\" w:after=\"120\"/></w:pPr>")
                    .append("<w:rPr><w:b/><w:sz w:val=\"").append(size).append("\"/></w:rPr>")
                    .append("</w:style>");
        }
        return xml.append("</w:styles>").toString();
    }

    private static void writeEpub(List<Block> blocks, String title, OutputStream output) throws IOException {
        ZipOutputStream zip = new ZipOutputStream(output, StandardCharsets.UTF_8);
        byte[] mimetype = "application/epub+zip".getBytes(StandardCharsets.US_ASCII);
        ZipEntry typeEntry = new ZipEntry("mimetype");
        typeEntry.setMethod(ZipEntry.STORED);
        typeEntry.setSize(mimetype.length);
        typeEntry.setCompressedSize(mimetype.length);
        CRC32 crc = new CRC32();
        crc.update(mimetype);
        typeEntry.setCrc(crc.getValue());
        zip.putNextEntry(typeEntry);
        zip.write(mimetype);
        zip.closeEntry();

        put(zip, "META-INF/container.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\">"
                        + "<rootfiles><rootfile full-path=\"OEBPS/book.opf\" media-type=\"application/oebps-package+xml\"/>"
                        + "</rootfiles></container>");
        put(zip, "OEBPS/content.xhtml", renderXhtml(blocks, title));
        put(zip, "OEBPS/nav.xhtml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\"><head><title>Contents</title></head>"
                        + "<body><nav epub:type=\"toc\" id=\"toc\"><h1>Contents</h1><ol><li><a href=\"content.xhtml\">"
                        + escapeHtml(title) + "</a></li></ol></nav></body></html>");
        put(zip, "OEBPS/book.opf",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                        + "<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"bookid\">"
                        + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\">"
                        + "<dc:identifier id=\"bookid\">urn:uuid:"
                        + java.util.UUID.randomUUID() + "</dc:identifier><dc:title>" + escapeXml(title)
                        + "</dc:title><dc:language>en</dc:language><meta property=\"dcterms:modified\">"
                        + java.time.format.DateTimeFormatter.ISO_INSTANT.format(java.time.Instant.now())
                        + "</meta></metadata><manifest>"
                        + "<item id=\"content\" href=\"content.xhtml\" media-type=\"application/xhtml+xml\"/>"
                        + "<item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
                        + "</manifest><spine><itemref idref=\"content\"/></spine></package>");
        zip.finish();
        zip.flush();
    }

    private static void put(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String renderXhtml(List<Block> blocks, String title) {
        StringBuilder result = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
                .append("<html xmlns=\"http://www.w3.org/1999/xhtml\" lang=\"en\"><head><meta charset=\"utf-8\"/><title>")
                .append(escapeHtml(title)).append("</title></head><body>");
        for (Block block : blocks) {
            if (block.level > 0) result.append("<h").append(block.level).append('>')
                    .append(escapeHtml(block.text)).append("</h").append(block.level).append('>');
            else result.append("<p>").append(escapeHtml(block.text)).append("</p>");
        }
        return result.append("</body></html>").toString();
    }

    private static String escapeHtml(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&#39;");
    }

    private static String escapeXml(String text) {
        return escapeHtml(text);
    }

    private static final class Block {
        final int level;
        final String text;

        Block(int level, String text) {
            this.level = level;
            this.text = text;
        }
    }
}
