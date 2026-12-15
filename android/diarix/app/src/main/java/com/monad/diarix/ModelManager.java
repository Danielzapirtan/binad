package com.monad.diarix;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;

final class ModelManager {
    private static final String HUGGING_FACE =
            "https://huggingface.co/csukuangfj/sherpa-onnx-whisper-";

    enum Variant {
        TINY("tiny", "Tiny (about 103 MB)", new ModelFile[]{
                new ModelFile("tiny-encoder.int8.onnx", 12_937_772L,
                        "d24fb083ae3b1041fc24e97971d60e280c9342201fbb67b0ab428a8b4a51a434"),
                new ModelFile("tiny-decoder.int8.onnx", 89_855_401L,
                        "d2fece8dd42771f1df975c6c0445770d0c292bf7547c2cae04a6c0cc57540925"),
                new ModelFile("tiny-tokens.txt", 816_730L,
                        "a4edf0b719c10d28cd83f8c294449f99ff5d5dc0")
        }),
        BASE("base", "Base (about 161 MB)", new ModelFile[]{
                new ModelFile("base-encoder.int8.onnx", 29_120_534L,
                        "0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11"),
                new ModelFile("base-decoder.int8.onnx", 130_672_026L,
                        "9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d"),
                new ModelFile("base-tokens.txt", 816_730L,
                        "a4edf0b719c10d28cd83f8c294449f99ff5d5dc0")
        }),
        LARGE_V3("large-v3", "Large-v3 int8 (about 1.78 GB)", new ModelFile[]{
                new ModelFile("large-v3-encoder.int8.onnx", 766_671_985L,
                        "d531cf17248acc43e8c09b472a0877055e770877857a5332fc1304b36534ec85"),
                new ModelFile("large-v3-decoder.int8.onnx", 1_008_265_203L,
                        "ebc6bfd88e162a46cb3edee8a7e727e1dcbc65cabecb19e2573695e4d495e1af"),
                new ModelFile("large-v3-tokens.txt", 816_730L,
                        "a4edf0b719c10d28cd83f8c294449f99ff5d5dc0")
        });

        final String id;
        final String label;
        final ModelFile[] files;

        Variant(String id, String label, ModelFile[] files) {
            this.id = id;
            this.label = label;
            this.files = files;
        }

        long pendingDownloadBytes(Context context) {
            long bytes = 0;
            File directory = modelDirectory(context, this);
            for (ModelFile modelFile : files) {
                File file = new File(directory, modelFile.name);
                if (!file.isFile() || file.length() != modelFile.size) {
                    bytes += modelFile.size;
                }
            }
            return bytes;
        }
    }

    static final long STORAGE_RESERVE_BYTES = 100L * 1024 * 1024;

    interface ProgressListener {
        void onProgress(int percent, String message);
    }

    private static final class ModelFile {
        final String name;
        final long size;
        final String digest;

        ModelFile(String name, long size, String digest) {
            this.name = name;
            this.size = size;
            this.digest = digest;
        }

        boolean usesGitSha1() {
            return digest.length() == 40;
        }
    }

    private ModelManager() {
    }

    static File modelDirectory(Context context, Variant variant) {
        return new File(new File(context.getFilesDir(), "models"), variant.id);
    }

    static boolean isInstalled(Context context, Variant variant) {
        File directory = modelDirectory(context, variant);
        for (ModelFile modelFile : variant.files) {
            File file = new File(directory, modelFile.name);
            if (!file.isFile() || file.length() != modelFile.size) {
                return false;
            }
        }
        return true;
    }

    static void download(
            Context context, Variant variant, ProgressListener listener) throws IOException {
        File directory = modelDirectory(context, variant);
        if (!directory.isDirectory() && !directory.mkdirs()) {
            throw new IOException("Could not create model directory.");
        }

        long totalBytes = 0;
        for (ModelFile modelFile : variant.files) {
            totalBytes += modelFile.size;
        }
        long completedBytes = 0;

        for (ModelFile modelFile : variant.files) {
            File destination = new File(directory, modelFile.name);
            if (destination.isFile() && destination.length() == modelFile.size
                    && hasExpectedDigest(destination, modelFile)) {
                completedBytes += modelFile.size;
                continue;
            }

            File temporary = new File(directory, modelFile.name + ".part");
            HttpURLConnection connection = null;
            try {
                URL url = new URL(HUGGING_FACE + variant.id + "/resolve/main/"
                        + modelFile.name + "?download=true");
                connection = (HttpURLConnection) url.openConnection();
                connection.setConnectTimeout(20_000);
                connection.setReadTimeout(60_000);
                connection.setInstanceFollowRedirects(true);
                connection.connect();
                int responseCode = connection.getResponseCode();
                if (responseCode < 200 || responseCode >= 300) {
                    throw new IOException("Model download failed (HTTP " + responseCode + ").");
                }

                try (InputStream input = new BufferedInputStream(connection.getInputStream());
                     BufferedOutputStream output =
                             new BufferedOutputStream(new FileOutputStream(temporary))) {
                    byte[] buffer = new byte[64 * 1024];
                    long downloadedBytes = 0;
                    int count;
                    while ((count = input.read(buffer)) != -1) {
                        output.write(buffer, 0, count);
                        downloadedBytes += count;
                        int percent = (int) Math.min(100,
                                ((completedBytes + downloadedBytes) * 100) / totalBytes);
                        listener.onProgress(percent, "Downloading " + modelFile.name);
                    }
                }

                if (temporary.length() != modelFile.size
                        || !hasExpectedDigest(temporary, modelFile)) {
                    throw new IOException("Downloaded model file failed its integrity check: "
                            + modelFile.name);
                }
                if (destination.exists() && !destination.delete()) {
                    throw new IOException("Could not replace the existing model file.");
                }
                if (!temporary.renameTo(destination)) {
                    throw new IOException("Could not save downloaded model file: "
                            + modelFile.name);
                }
                completedBytes += modelFile.size;
            } finally {
                if (connection != null) {
                    connection.disconnect();
                }
                if (temporary.exists()) {
                    temporary.delete();
                }
            }
        }
        listener.onProgress(100, "Model ready.");
    }

    private static boolean hasExpectedDigest(File file, ModelFile modelFile) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance(
                    modelFile.usesGitSha1() ? "SHA-1" : "SHA-256");
            if (modelFile.usesGitSha1()) {
                digest.update(("blob " + modelFile.size + "\0").getBytes(StandardCharsets.UTF_8));
            }
            try (InputStream input = new BufferedInputStream(new FileInputStream(file))) {
                byte[] buffer = new byte[64 * 1024];
                int count;
                while ((count = input.read(buffer)) != -1) {
                    digest.update(buffer, 0, count);
                }
            }
            String actual = toHex(digest.digest());
            return actual.equals(modelFile.digest);
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("Required digest algorithm is unavailable.", error);
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder output = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            output.append(String.format(Locale.ROOT, "%02x", value & 0xff));
        }
        return output.toString();
    }
}
