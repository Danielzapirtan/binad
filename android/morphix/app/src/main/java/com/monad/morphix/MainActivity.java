package com.monad.morphix;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;

import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int REQUEST_OPEN = 1;
    private static final int REQUEST_SAVE = 2;

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private Uri sourceUri;
    private String sourceName;
    private Spinner targetSpinner;
    private TextView sourceLabel;
    private TextView statusLabel;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        PDFBoxResourceLoader.init(getApplicationContext());

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(24), dp(28), dp(24), dp(24));
        page.setGravity(Gravity.TOP);

        TextView title = new TextView(this);
        title.setText("Morphix");
        title.setTextSize(30);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        page.addView(title);

        TextView description = new TextView(this);
        description.setText("Convert documents locally on your device. DRM-protected books cannot be converted.");
        description.setTextSize(16);
        addSpaced(page, description, 8);

        Button chooseButton = new Button(this);
        chooseButton.setText("Choose document");
        chooseButton.setOnClickListener(view -> chooseSource());
        addSpaced(page, chooseButton, 20);

        sourceLabel = new TextView(this);
        sourceLabel.setText("No document selected");
        sourceLabel.setTextSize(14);
        addSpaced(page, sourceLabel, 16);

        TextView formatLabel = new TextView(this);
        formatLabel.setText("Convert to");
        formatLabel.setTextSize(16);
        formatLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        addSpaced(page, formatLabel, 8);

        targetSpinner = new Spinner(this);
        ArrayAdapter<String> formats = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item,
                new String[]{"EPUB", "HTML", "Markdown", "Plain text", "DOCX"});
        formats.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        targetSpinner.setAdapter(formats);
        page.addView(targetSpinner);

        Button convertButton = new Button(this);
        convertButton.setText("Convert and save");
        convertButton.setOnClickListener(view -> chooseDestination());
        addSpaced(page, convertButton, 20);

        statusLabel = new TextView(this);
        statusLabel.setTextSize(14);
        addSpaced(page, statusLabel, 8);

        TextView supported = new TextView(this);
        supported.setText("Supported input: PDF, DOCX, MOBI/PRC, EPUB, TXT, Markdown and HTML. Output: DOCX, EPUB, HTML, Markdown and TXT. Scanned PDFs require OCR and are not supported yet.");
        supported.setTextSize(13);
        addSpaced(page, supported, 24);

        setContentView(page);
    }

    private void chooseSource() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        startActivityForResult(intent, REQUEST_OPEN);
    }

    private void chooseDestination() {
        if (sourceUri == null) {
            statusLabel.setText("Choose a document first.");
            return;
        }

        String format = selectedFormat();
        String filename = DocumentConverter.outputName(sourceName, format);
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(DocumentConverter.mimeType(format));
        intent.putExtra(Intent.EXTRA_TITLE, filename);
        startActivityForResult(intent, REQUEST_SAVE);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;

        if (requestCode == REQUEST_OPEN) {
            sourceUri = data.getData();
            sourceName = displayName(sourceUri);
            sourceLabel.setText(sourceName);
            statusLabel.setText("");
        } else if (requestCode == REQUEST_SAVE) {
            Uri destination = data.getData();
            String format = selectedFormat();
            Uri inputUri = sourceUri;
            String inputName = sourceName;
            statusLabel.setText("Converting...");
            executor.execute(() -> {
                try (InputStream input = getContentResolver().openInputStream(inputUri);
                     OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
                    if (input == null || output == null) {
                        throw new IllegalStateException("Could not open the selected document or destination.");
                    }
                    DocumentConverter.convert(input, inputName, format, output);
                    runOnUiThread(() -> statusLabel.setText("Saved " + DocumentConverter.outputName(inputName, format)));
                } catch (Exception error) {
                    String message = error.getMessage() == null ? error.getClass().getSimpleName() : error.getMessage();
                    runOnUiThread(() -> statusLabel.setText("Conversion failed: " + message));
                }
            });
        }
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    String name = cursor.getString(column);
                    if (name != null && !name.isEmpty()) return name;
                }
            }
        }
        String segment = uri.getLastPathSegment();
        return segment == null ? "document" : segment;
    }

    private String selectedFormat() {
        switch (targetSpinner.getSelectedItemPosition()) {
            case 1: return "html";
            case 2: return "md";
            case 3: return "txt";
            case 4: return "docx";
            default: return "epub";
        }
    }

    private void addSpaced(LinearLayout parent, android.view.View child, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.topMargin = dp(topDp);
        parent.addView(child, params);
    }

    private int dp(int value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    @Override
    protected void onDestroy() {
        executor.shutdown();
        super.onDestroy();
    }
}
