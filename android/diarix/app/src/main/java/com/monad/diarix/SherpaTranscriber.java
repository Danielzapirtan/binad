package com.monad.diarix;

import com.k2fsa.sherpa.onnx.FeatureConfig;
import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizerResult;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

final class SherpaTranscriber {
    static final int SAMPLE_RATE = 16_000;
    private static final int CHUNK_SECONDS = 30;
    private static final int CHUNK_SAMPLES = SAMPLE_RATE * CHUNK_SECONDS;

    interface ProgressListener {
        void onProgress(int percent, String message);
    }

    static final class Segment {
        final long startSeconds;
        final long endSeconds;
        final String text;

        Segment(long startSeconds, long endSeconds, String text) {
            this.startSeconds = startSeconds;
            this.endSeconds = endSeconds;
            this.text = text;
        }
    }

    private SherpaTranscriber() {
    }

    static List<Segment> transcribe(
            File pcmFile,
            File modelDirectory,
            ModelManager.Variant variant,
            String language,
            ProgressListener listener) throws IOException {
        String prefix = variant.id;
        OfflineWhisperModelConfig whisper = new OfflineWhisperModelConfig();
        whisper.setEncoder(
                new File(modelDirectory, prefix + "-encoder.int8.onnx").getAbsolutePath());
        whisper.setDecoder(
                new File(modelDirectory, prefix + "-decoder.int8.onnx").getAbsolutePath());
        whisper.setLanguage("auto".equals(language) ? "" : language);
        whisper.setTask("transcribe");
        whisper.setTailPaddings(300);
        whisper.setEnableSegmentTimestamps(true);

        OfflineModelConfig model = new OfflineModelConfig();
        model.setWhisper(whisper);
        model.setTokens(new File(modelDirectory, prefix + "-tokens.txt").getAbsolutePath());
        model.setModelType("whisper");
        model.setNumThreads(
                Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1)));
        model.setDebug(false);

        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setFeatConfig(new FeatureConfig(SAMPLE_RATE, 80, 0));
        config.setModelConfig(model);

        long totalSamples = pcmFile.length() / 2;
        long processedSamples = 0;
        long startSeconds = 0;
        List<Segment> segments = new ArrayList<>();
        OfflineRecognizer recognizer = new OfflineRecognizer(null, config);
        try (InputStream input = new BufferedInputStream(new FileInputStream(pcmFile))) {
            boolean done = false;
            while (!done) {
                float[] samples = readChunk(input);
                if (samples.length == 0) {
                    break;
                }
                done = samples.length < CHUNK_SAMPLES;
                long endSeconds = startSeconds
                        + Math.max(1, (samples.length + SAMPLE_RATE - 1) / SAMPLE_RATE);

                OfflineStream stream = recognizer.createStream();
                try {
                    stream.setOption("max_tokens_per_second", "10");
                    stream.acceptWaveform(samples, SAMPLE_RATE);
                    recognizer.decode(stream);
                    OfflineRecognizerResult result = recognizer.getResult(stream);
                    String text = result.getText().trim();
                    if (!text.isEmpty()) {
                        segments.add(new Segment(startSeconds, endSeconds, text));
                    }
                } finally {
                    stream.release();
                }

                processedSamples += samples.length;
                startSeconds = endSeconds;
                int percent = totalSamples == 0 ? 100
                        : (int) Math.min(100, processedSamples * 100 / totalSamples);
                listener.onProgress(percent, "Transcribing audio");
            }
        } finally {
            recognizer.release();
        }
        return segments;
    }

    private static float[] readChunk(InputStream input) throws IOException {
        byte[] bytes = new byte[CHUNK_SAMPLES * 2];
        int byteCount = 0;
        while (byteCount < bytes.length) {
            int count = input.read(bytes, byteCount, bytes.length - byteCount);
            if (count < 0) {
                break;
            }
            byteCount += count;
        }
        if ((byteCount & 1) != 0) {
            throw new IOException("Decoded audio ended in the middle of a sample.");
        }
        int sampleCount = byteCount / 2;
        float[] samples = new float[sampleCount];
        for (int i = 0; i < sampleCount; i++) {
            int low = bytes[i * 2] & 0xff;
            int high = bytes[i * 2 + 1] & 0xff;
            samples[i] = (short) ((high << 8) | low) / 32768.0f;
        }
        if (sampleCount == CHUNK_SAMPLES) {
            return samples;
        }
        return samples;
    }
}
