package com.monad.diarix;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int REQUEST_OPEN_MEDIA = 1;
    private static final int REQUEST_SAVE_TRANSCRIPT = 2;
    private static final String PREFERENCES = "diarix";
    private static final String MEDIA_URIS = "media_uris";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final List<MediaItem> mediaItems = new ArrayList<>();

    private LinearLayout mediaList;
    private Spinner modelSpinner;
    private Spinner languageSpinner;
    private Button selectButton;
    private Button modelButton;
    private Button cancelDownloadButton;
    private Button transcribeButton;
    private Button saveButton;
    private ProgressBar progressBar;
    private TextView modelStatus;
    private TextView status;
    private TextView transcriptView;
    private String transcriptText = "";
    private ModelManager.DownloadControl activeDownload;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        buildUi();
        loadSavedMedia();
        updateModelStatus();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        page.setPadding(dp(22), dp(28), dp(22), dp(24));

        TextView title = new TextView(this);
        title.setText("Diarix");
        title.setTextSize(30);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        page.addView(title);

        TextView intro = new TextView(this);
        intro.setText("Transcribe audio and video locally with sherpa-onnx. "
                + "After downloading a model, transcription works offline; selected media stays on this device.");
        intro.setTextSize(15);
        addSpaced(page, intro, 8);

        TextView mediaHeading = heading("Media files");
        addSpaced(page, mediaHeading, 22);
        selectButton = new Button(this);
        selectButton.setText("Choose audio or video");
        selectButton.setOnClickListener(view -> chooseMedia());
        addSpaced(page, selectButton, 8);

        mediaList = new LinearLayout(this);
        mediaList.setOrientation(LinearLayout.VERTICAL);
        addSpaced(page, mediaList, 4);

        Button clearMedia = new Button(this);
        clearMedia.setText("Remove all selected files");
        clearMedia.setOnClickListener(view -> clearMedia());
        addSpaced(page, clearMedia, 4);

        addSpaced(page, heading("Transcription model"), 22);
        modelSpinner = new Spinner(this);
        ArrayAdapter<String> modelAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item,
                new String[]{
                        ModelManager.Variant.TINY.label,
                        ModelManager.Variant.BASE.label,
                        ModelManager.Variant.LARGE_V3.label
                });
        modelAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        modelSpinner.setAdapter(modelAdapter);
        page.addView(modelSpinner);

        modelStatus = new TextView(this);
        modelStatus.setTextSize(13);
        addSpaced(page, modelStatus, 4);

        modelButton = new Button(this);
        modelButton.setOnClickListener(view -> downloadOrRemoveModel());
        addSpaced(page, modelButton, 8);

        cancelDownloadButton = new Button(this);
        cancelDownloadButton.setText("Cancel download");
        cancelDownloadButton.setVisibility(View.GONE);
        cancelDownloadButton.setOnClickListener(view -> cancelModelDownload());
        addSpaced(page, cancelDownloadButton, 0);

        addSpaced(page, heading("Language"), 18);
        languageSpinner = new Spinner(this);
        ArrayAdapter<String> languageAdapter = new ArrayAdapter<>(
                this, android.R.layout.simple_spinner_item,
                new String[]{"Auto detect", "Romanian", "English", "German", "French"});
        languageAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        languageSpinner.setAdapter(languageAdapter);
        languageSpinner.setSelection(1);
        page.addView(languageSpinner);

        transcribeButton = new Button(this);
        transcribeButton.setText("Transcribe selected files");
        transcribeButton.setOnClickListener(view -> transcribe());
        addSpaced(page, transcribeButton, 18);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.GONE);
        addSpaced(page, progressBar, 4);

        status = new TextView(this);
        status.setTextSize(14);
        addSpaced(page, status, 8);

        addSpaced(page, heading("Transcript"), 22);
        transcriptView = new TextView(this);
        transcriptView.setTextSize(15);
        transcriptView.setTextIsSelectable(true);
        transcriptView.setText("Your transcript will appear here.");
        transcriptView.setPadding(dp(12), dp(12), dp(12), dp(12));
        transcriptView.setBackgroundColor(0xfff1f1f1);
        addSpaced(page, transcriptView, 8);

        saveButton = new Button(this);
        saveButton.setText("Save transcript as .txt");
        saveButton.setEnabled(false);
        saveButton.setOnClickListener(view -> saveTranscript());
        addSpaced(page, saveButton, 8);

        TextView note = new TextView(this);
        note.setText("Model files are downloaded from the sherpa-onnx Whisper model repository "
                + "and stored in app-private storage. Approximate timestamps mark 30-second "
                + "transcription windows, not word-level alignment.");
        note.setTextSize(12);
        addSpaced(page, note, 18);

        modelSpinner.setOnItemSelectedListener(new android.widget.AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(
                    android.widget.AdapterView<?> parent, View view, int position, long id) {
                updateModelStatus();
            }

            @Override
            public void onNothingSelected(android.widget.AdapterView<?> parent) {
            }
        });

        scroll.addView(page);
        setContentView(scroll);
    }

    private TextView heading(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(17);
        view.setTypeface(null, android.graphics.Typeface.BOLD);
        return view;
    }

    private void chooseMedia() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        startActivityForResult(intent, REQUEST_OPEN_MEDIA);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) {
            return;
        }
        if (requestCode == REQUEST_OPEN_MEDIA) {
            List<Uri> selected = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) {
                    selected.add(data.getClipData().getItemAt(i).getUri());
                }
            } else if (data.getData() != null) {
                selected.add(data.getData());
            }
            int added = 0;
            for (Uri uri : selected) {
                if (findMedia(uri) != null) {
                    continue;
                }
                try {
                    String name = displayName(uri);
                    getContentResolver().takePersistableUriPermission(
                            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    mediaItems.add(new MediaItem(uri, name));
                    added++;
                } catch (SecurityException error) {
                    status.setText("Could not retain access to " + uri
                            + ". Choose it again from a document provider that supports persistent access.");
                } catch (RuntimeException error) {
                    status.setText("Could not read the selected media: " + error.getMessage());
                }
            }
            persistMedia();
            renderMedia();
            if (added > 0) {
                status.setText(added + " media file(s) added.");
            }
        } else if (requestCode == REQUEST_SAVE_TRANSCRIPT && data.getData() != null) {
            writeTranscript(data.getData());
        }
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) {
                    String name = cursor.getString(column);
                    if (name != null && !name.isEmpty()) {
                        return name;
                    }
                }
            }
        } catch (RuntimeException error) {
            throw new IllegalStateException("Could not read the selected media name.", error);
        }
        String path = uri.getLastPathSegment();
        return path == null ? "Media file" : path;
    }

    private void renderMedia() {
        mediaList.removeAllViews();
        if (mediaItems.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("No media selected.");
            empty.setTextSize(14);
            mediaList.addView(empty);
        }
        for (MediaItem item : mediaItems) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            TextView name = new TextView(this);
            name.setText(item.name);
            name.setTextSize(14);
            name.setMaxLines(2);
            row.addView(name, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            Button remove = new Button(this);
            remove.setText("Remove");
            remove.setOnClickListener(view -> removeMedia(item));
            row.addView(remove);
            addSpaced(mediaList, row, 3);
        }
        updateModelStatus();
    }

    private void removeMedia(MediaItem item) {
        mediaItems.remove(item);
        try {
            getContentResolver().releasePersistableUriPermission(
                    item.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
        } catch (SecurityException ignored) {
        }
        persistMedia();
        renderMedia();
    }

    private void clearMedia() {
        for (MediaItem item : new ArrayList<>(mediaItems)) {
            removeMedia(item);
        }
        status.setText("Selected media cleared.");
    }

    private void persistMedia() {
        Set<String> uris = new HashSet<>();
        for (MediaItem item : mediaItems) {
            uris.add(item.uri.toString());
        }
        preferences().edit().putStringSet(MEDIA_URIS, uris).apply();
    }

    private void loadSavedMedia() {
        Set<String> saved = preferences().getStringSet(MEDIA_URIS, null);
        if (saved == null) {
            renderMedia();
            return;
        }
        for (String value : new HashSet<>(saved)) {
            Uri uri = Uri.parse(value);
            try {
                mediaItems.add(new MediaItem(uri, displayName(uri)));
            } catch (RuntimeException error) {
                status.setText("Some previously selected media is no longer available.");
            }
        }
        renderMedia();
    }

    private SharedPreferences preferences() {
        return getSharedPreferences(PREFERENCES, MODE_PRIVATE);
    }

    private MediaItem findMedia(Uri uri) {
        for (MediaItem item : mediaItems) {
            if (item.uri.equals(uri)) {
                return item;
            }
        }
        return null;
    }

    private ModelManager.Variant selectedVariant() {
        return ModelManager.Variant.values()[modelSpinner.getSelectedItemPosition()];
    }

    private void updateModelStatus() {
        if (modelStatus == null || modelSpinner == null || modelButton == null) {
            return;
        }
        ModelManager.Variant variant = selectedVariant();
        boolean installed = ModelManager.isInstalled(this, variant);
        if (installed) {
            modelStatus.setText("Installed on this device.");
        } else if (variant.hasPartialDownload(this)) {
            modelStatus.setText("Partial download saved. Download again to resume.");
        } else {
            modelStatus.setText("Not installed. Internet is required for the initial model download.");
        }
        modelButton.setText(installed ? "Remove model to free storage" : "Download model");
        transcribeButton.setEnabled(installed && !mediaItems.isEmpty());
    }

    private void downloadOrRemoveModel() {
        ModelManager.Variant variant = selectedVariant();
        if (ModelManager.isInstalled(this, variant)) {
            new AlertDialog.Builder(this)
                    .setTitle("Remove downloaded model?")
                    .setMessage("This frees the model's storage. You can download it again later.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Remove", (dialog, which) -> {
                        File directory = ModelManager.modelDirectory(this, variant);
                        deleteDirectoryContents(directory);
                        updateModelStatus();
                        status.setText("Model removed.");
                    })
                    .show();
            return;
        }

        confirmModelDownload(variant);
    }

    private void confirmModelDownload(ModelManager.Variant variant) {
        long requiredBytes = variant.pendingDownloadBytes(this);
        long availableBytes = getFilesDir().getUsableSpace();
        long minimumFreeBytes = requiredBytes + ModelManager.STORAGE_RESERVE_BYTES;
        if (availableBytes < minimumFreeBytes) {
            new AlertDialog.Builder(this)
                    .setTitle("Not enough storage")
                    .setMessage("This download needs about "
                            + Formatter.formatShortFileSize(this, minimumFreeBytes)
                            + " free in app storage, including a 100 MB reserve. "
                            + Formatter.formatShortFileSize(this, availableBytes)
                            + " is currently available.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }

        String message = "Download about "
                + Formatter.formatShortFileSize(this, requiredBytes)
                + " to app storage? Available now: "
                + Formatter.formatShortFileSize(this, availableBytes)
                + ". This may use mobile data.";
        if (variant == ModelManager.Variant.LARGE_V3) {
            message += "\n\nLarge-v3 is resource-intensive. Transcription may be slow "
                    + "or fail on devices with limited memory.";
        }
        new AlertDialog.Builder(this)
                .setTitle("Download " + variant.label + "?")
                .setMessage(message)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Download", (dialog, which) -> startModelDownload(variant))
                .show();
    }

    private void startModelDownload(ModelManager.Variant variant) {
        long requiredBytes = variant.pendingDownloadBytes(this);
        long minimumFreeBytes = requiredBytes + ModelManager.STORAGE_RESERVE_BYTES;
        if (getFilesDir().getUsableSpace() < minimumFreeBytes) {
            status.setText("Not enough free app storage. Need about "
                    + Formatter.formatShortFileSize(this, minimumFreeBytes)
                    + " including a 100 MB reserve.");
            return;
        }

        ModelManager.DownloadControl downloadControl = new ModelManager.DownloadControl();
        activeDownload = downloadControl;
        setBusy(true);
        cancelDownloadButton.setEnabled(true);
        cancelDownloadButton.setVisibility(View.VISIBLE);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setProgress(0);
        modelButton.setEnabled(false);
        status.setText("Downloading the " + variant.id + " model...");
        executor.execute(() -> {
            try {
                ModelManager.download(this, variant, (percent, message) -> runOnUiThread(() -> {
                    if (!downloadControl.isCancelled()) {
                        progressBar.setProgress(percent);
                        status.setText(message + " (" + percent + "%)");
                    }
                }), downloadControl);
                runOnUiThread(() -> {
                    status.setText("Model downloaded and verified.");
                    finishWork();
                });
            } catch (ModelManager.DownloadCancelledException error) {
                runOnUiThread(() -> {
                    status.setText("Download canceled. Partial data was kept; download again "
                            + "to resume.");
                    finishWork();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    status.setText("Model download failed: " + error.getMessage());
                    finishWork();
                });
            }
        });
    }

    private void cancelModelDownload() {
        if (activeDownload != null) {
            cancelDownloadButton.setEnabled(false);
            status.setText("Canceling download...");
            activeDownload.cancel();
        }
    }

    private void transcribe() {
        if (mediaItems.isEmpty()) {
            status.setText("Choose at least one audio or video file.");
            return;
        }
        ModelManager.Variant variant = selectedVariant();
        if (!ModelManager.isInstalled(this, variant)) {
            status.setText("Download the selected model first.");
            return;
        }
        List<MediaItem> sources = new ArrayList<>(mediaItems);
        String language = selectedLanguage();
        setBusy(true);
        progressBar.setVisibility(View.VISIBLE);
        progressBar.setProgress(0);
        transcriptView.setText("");
        transcriptText = "";

        executor.execute(() -> {
            try {
                StringBuilder allResults = new StringBuilder();
                for (int index = 0; index < sources.size(); index++) {
                    MediaItem item = sources.get(index);
                    int sourceIndex = index;
                    runOnUiThread(() -> status.setText(
                            "Decoding " + (sourceIndex + 1) + "/" + sources.size() + ": " + item.name));
                    File pcmFile = new File(getCacheDir(), "diarix-" + UUID.randomUUID() + ".pcm");
                    try {
                        MediaAudioDecoder.decodeToPcm16(this, item.uri, pcmFile, percent ->
                                runOnUiThread(() -> {
                                    int overall = (sourceIndex * 100) / sources.size()
                                            + percent / sources.size();
                                    progressBar.setProgress(overall);
                                }));
                        List<SherpaTranscriber.Segment> segments = SherpaTranscriber.transcribe(
                                pcmFile,
                                ModelManager.modelDirectory(this, variant),
                                variant,
                                language,
                                (percent, message) -> runOnUiThread(() -> {
                                    status.setText(message + ": " + item.name);
                                    int overall = (sourceIndex * 100) / sources.size()
                                            + percent / sources.size();
                                    progressBar.setProgress(overall);
                                }));
                        if (allResults.length() > 0) {
                            allResults.append("\n\n");
                        }
                        allResults.append("=== ").append(item.name).append(" ===\n");
                        for (SherpaTranscriber.Segment segment : segments) {
                            allResults.append('[')
                                    .append(formatTime(segment.startSeconds))
                                    .append(" - ")
                                    .append(formatTime(segment.endSeconds))
                                    .append("] ")
                                    .append(segment.text)
                                    .append('\n');
                        }
                    } finally {
                        if (pcmFile.exists() && !pcmFile.delete()) {
                            throw new IllegalStateException(
                                    "Could not remove temporary decoded audio: " + pcmFile.getName());
                        }
                    }
                }
                String completed = allResults.toString().trim();
                runOnUiThread(() -> {
                    transcriptText = completed;
                    transcriptView.setText(completed.isEmpty()
                            ? "No speech was recognized." : completed);
                    saveButton.setEnabled(!completed.isEmpty());
                    status.setText("Transcription complete.");
                    finishWork();
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    status.setText("Transcription failed: " + error.getMessage());
                    finishWork();
                });
            }
        });
    }

    private String selectedLanguage() {
        switch (languageSpinner.getSelectedItemPosition()) {
            case 1: return "ro";
            case 2: return "en";
            case 3: return "de";
            case 4: return "fr";
            default: return "auto";
        }
    }

    private void saveTranscript() {
        if (transcriptText.isEmpty()) {
            return;
        }
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("text/plain");
        intent.putExtra(Intent.EXTRA_TITLE, "diarix-transcript.txt");
        startActivityForResult(intent, REQUEST_SAVE_TRANSCRIPT);
    }

    private void writeTranscript(Uri destination) {
        try (OutputStream output = getContentResolver().openOutputStream(destination, "w")) {
            if (output == null) {
                throw new IllegalStateException("Could not open the selected destination.");
            }
            output.write(transcriptText.getBytes(StandardCharsets.UTF_8));
            status.setText("Transcript saved.");
        } catch (Exception error) {
            status.setText("Could not save transcript: " + error.getMessage());
        }
    }

    private void setBusy(boolean busy) {
        selectButton.setEnabled(!busy);
        modelButton.setEnabled(!busy);
        modelSpinner.setEnabled(!busy);
        languageSpinner.setEnabled(!busy);
        transcribeButton.setEnabled(!busy);
        saveButton.setEnabled(!busy && !transcriptText.isEmpty());
    }

    private void finishWork() {
        activeDownload = null;
        cancelDownloadButton.setEnabled(true);
        cancelDownloadButton.setVisibility(View.GONE);
        setBusy(false);
        modelButton.setEnabled(true);
        progressBar.setVisibility(View.GONE);
        updateModelStatus();
    }

    private void deleteDirectoryContents(File directory) {
        File[] children = directory.listFiles();
        if (children != null) {
            for (File child : children) {
                if (child.isDirectory()) {
                    deleteDirectoryContents(child);
                } else if (!child.delete()) {
                    status.setText("Could not delete model file: " + child.getName());
                    return;
                }
            }
        }
        if (directory.exists() && !directory.delete()) {
            status.setText("Could not remove model directory.");
        }
    }

    private String formatTime(long totalSeconds) {
        long hours = totalSeconds / 3600;
        long minutes = (totalSeconds % 3600) / 60;
        long seconds = totalSeconds % 60;
        return String.format(java.util.Locale.ROOT, "%02d:%02d:%02d", hours, minutes, seconds);
    }

    private void addSpaced(LinearLayout parent, View child, int topDp) {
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

    private static final class MediaItem {
        final Uri uri;
        final String name;

        MediaItem(Uri uri, String name) {
            this.uri = uri;
            this.name = name;
        }
    }
}
