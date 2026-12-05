package com.zhiti.roleplay;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;

import com.k2fsa.sherpa.onnx.GeneratedAudio;
import com.k2fsa.sherpa.onnx.OfflineTts;
import com.k2fsa.sherpa.onnx.OfflineTtsConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig;
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * 本地朗读（sherpa-onnx + VITS）。
 *
 * <p>模型放在 App 目录 {@code files/tts/}：{@code model.onnx}、{@code lexicon.txt}、{@code tokens.txt}。
 * 第一次开口时才加载，之后一直留在内存里——一台 2 核机器上重载一次要好几秒，不值当。
 */
final class Tts {

    static final String MODEL = "model.onnx";
    static final String LEXICON = "lexicon.txt";
    static final String TOKENS = "tokens.txt";

    private static OfflineTts engine;
    private static String failed;

    private Tts() {
    }

    static File dir() {
        // 注意：App.baseDir() 是 files/store，语音模型放 files/tts
        return App.dir("tts");
    }

    static boolean hasModel() {
        return new File(dir(), MODEL).isFile()
                && new File(dir(), LEXICON).isFile()
                && new File(dir(), TOKENS).isFile();
    }

    static boolean ready() {
        return engine != null;
    }

    static String lastError() {
        return failed == null ? "" : failed;
    }

    /**
     * 从手机的下载目录里找一个完整的模型文件夹，复制进 files/tts。
     *
     * <p>认的是三个文件名（model.onnx / lexicon.txt / tokens.txt），可以放在 Download 下任意子目录里，
     * 深度最多找三层，免得把整个相册都扫一遍。
     *
     * @return 成功返回 null，失败返回给人看的原因
     */
    static String importFromDownloads() {
        File download = new File(android.os.Environment.getExternalStorageDirectory(), "Download");
        if (!download.isDirectory()) {
            return "没找到下载目录";
        }
        File found = findModelDir(download, 0);
        if (found == null) {
            return "下载目录里没有找到 model.onnx / lexicon.txt / tokens.txt";
        }
        try {
            File home = dir();
            for (String name : new String[]{MODEL, LEXICON, TOKENS}) {
                copy(new File(found, name), new File(home, name));
            }
            engine = null;
            failed = null;
            Logs.add("tts: imported model from " + found.getAbsolutePath());
            return null;
        } catch (Throwable error) {
            failed = error.getMessage();
            Logs.add("tts: import failed " + error);
            return "复制失败：" + error.getMessage();
        }
    }

    private static File findModelDir(File folder, int depth) {
        if (folder == null || depth > 3) {
            return null;
        }
        if (new File(folder, MODEL).isFile() && new File(folder, LEXICON).isFile()
                && new File(folder, TOKENS).isFile()) {
            return folder;
        }
        File[] children = folder.listFiles();
        if (children == null) {
            return null;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                File hit = findModelDir(child, depth + 1);
                if (hit != null) {
                    return hit;
                }
            }
        }
        return null;
    }

    private static void copy(File from, File to) throws IOException {
        java.io.InputStream in = new java.io.FileInputStream(from);
        try {
            java.io.OutputStream out = new java.io.FileOutputStream(to);
            try {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }
    static final int PICK_DIR = 4110;

    /**
     * 用户挑了一个文件夹：在里面找 model.onnx / lexicon.txt / tokens.txt 并复制进 files/tts。
     *
     * <p>走 SAF（ACTION_OPEN_DOCUMENT_TREE），不需要「所有文件访问」权限。
     *
     * @return 成功返回 null，失败返回原因
     */
    static String importFromTree(android.content.Context context, android.net.Uri tree) {
        try {
            android.content.ContentResolver resolver = context.getContentResolver();
            android.net.Uri children = android.provider.DocumentsContract
                    .buildChildDocumentsUriUsingTree(tree,
                            android.provider.DocumentsContract.getTreeDocumentId(tree));
            File found = null;
            File copy = null;
            String[] names = {MODEL, LEXICON, TOKENS};
            int[] hit = new int[3];
            java.util.ArrayList<android.net.Uri> queue = new java.util.ArrayList<>();
            queue.add(children);
            for (int depth = 0; depth < 4 && queue.size() > 0; depth++) {
                java.util.ArrayList<android.net.Uri> next = new java.util.ArrayList<>();
                for (android.net.Uri parent : queue) {
                    android.database.Cursor cursor = resolver.query(parent, new String[]{
                            android.provider.DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                            android.provider.DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                            android.provider.DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null);
                    if (cursor == null) {
                        continue;
                    }
                    java.util.HashMap<String, android.net.Uri> here = new java.util.HashMap<>();
                    try {
                        while (cursor.moveToNext()) {
                            String id = cursor.getString(0);
                            String name = cursor.getString(1);
                            String mime = cursor.getString(2);
                            if (android.provider.DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                                next.add(android.provider.DocumentsContract
                                        .buildDocumentUriUsingTree(tree, id));
                            } else {
                                here.put(name, android.provider.DocumentsContract
                                        .buildDocumentUriUsingTree(tree, id));
                            }
                        }
                    } finally {
                        cursor.close();
                    }
                    boolean all = here.containsKey(MODEL) && here.containsKey(LEXICON)
                            && here.containsKey(TOKENS);
                    if (all) {
                        java.io.File home = dir();
                        for (String name : names) {
                            copyFrom(resolver, here.get(name), new java.io.File(home, name));
                        }
                        engine = null;
                        failed = null;
                        Logs.add("tts: imported model from picked folder");
                        return null;
                    }
                }
                queue = next;
            }
            return "这个文件夹里没有 model.onnx / lexicon.txt / tokens.txt";
        } catch (Throwable error) {
            failed = error.getMessage();
            Logs.add("tts: import from tree failed " + error);
            return "导入失败：" + error.getMessage();
        }
    }

    private static void copyFrom(android.content.ContentResolver resolver,
                                 android.net.Uri from, File to) throws IOException {
        java.io.InputStream in = resolver.openInputStream(from);
        if (in == null) {
            throw new IOException("打不开 " + from);
        }
        try {
            java.io.OutputStream out = new java.io.FileOutputStream(to);
            try {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                }
                out.flush();
            } finally {
                out.close();
            }
        } finally {
            in.close();
        }
    }
    /** 载入（或复用）引擎。失败时把原因记在 {@link #lastError()}，返回 null。 */
    static synchronized OfflineTts engine() {
        if (engine != null) {
            return engine;
        }
        if (!hasModel()) {
            failed = "还没有语音模型（files/tts/ 下要 model.onnx、lexicon.txt、tokens.txt）";
            return null;
        }
        long start = System.currentTimeMillis();
        try {
            File home = dir();
            OfflineTtsVitsModelConfig vits = new OfflineTtsVitsModelConfig(
                    new File(home, MODEL).getAbsolutePath(),
                    new File(home, LEXICON).getAbsolutePath(),
                    new File(home, TOKENS).getAbsolutePath(),
                    "",
                    "",
                    0.667f,
                    0.8f,
                    1.0f);
            OfflineTtsModelConfig model = new OfflineTtsModelConfig();
            model.setVits(vits);
            model.setNumThreads(Math.max(1, Math.min(4, Runtime.getRuntime().availableProcessors() - 1)));
            model.setDebug(false);
            model.setProvider("cpu");

            OfflineTtsConfig config = new OfflineTtsConfig();
            config.setModel(model);
            config.setMaxNumSentences(1);
            config.setSilenceScale(0.2f);

            // 模型在 App 私有目录（不是 assets），必须传 null 的 AssetManager，
            // 否则 sherpa 会在读到绝对路径时直接 abort（issues/2562）
            engine = new OfflineTts(null, config);
            failed = null;
            Logs.add("tts: loaded in " + (System.currentTimeMillis() - start) + " ms, sampleRate="
                    + engine.sampleRate());
            return engine;
        } catch (Throwable error) {
            failed = error.getClass().getSimpleName() + ": " + error.getMessage();
            Logs.add("tts: load failed " + failed);
            engine = null;
            return null;
        }
    }

    /** 合成一句话，返回 PCM 浮点采样（-1..1）与采样率。 */
    static float[] speak(String text, int speaker, float speed, int[] sampleRate) {
        OfflineTts tts = engine();
        if (tts == null) {
            return null;
        }
        long start = System.currentTimeMillis();
        try {
            GeneratedAudio audio = tts.generate(text, speaker, speed);
            if (audio == null) {
                failed = "generate 返回空";
                return null;
            }
            float[] samples = audio.getSamples();
            if (sampleRate != null && sampleRate.length > 0) {
                sampleRate[0] = audio.getSampleRate();
            }
            long cost = System.currentTimeMillis() - start;
            double seconds = samples.length / (double) Math.max(1, audio.getSampleRate());
            Logs.add("tts: " + samples.length + " samples (" + String.format(java.util.Locale.ROOT, "%.2f", seconds)
                    + " s audio) in " + cost + " ms, " + text.length() + " chars");
            return samples;
        } catch (Throwable error) {
            failed = error.getClass().getSimpleName() + ": " + error.getMessage();
            Logs.add("tts: speak failed " + failed);
            return null;
        }
    }

    /** 播放时每隔一小段问一次「还要不要继续」，好让新的一句话或点停止能立刻打断。 */
    interface Stop {
        boolean stopped();
    }

    /** 同步播完（调用方自己开线程，别在主线程里等）。 */
    static long play(float[] samples, int sampleRate) {
        return play(samples, sampleRate, null);
    }

    static long play(float[] samples, int sampleRate, Stop stop) {
        if (samples == null || samples.length == 0) {
            return 0;
        }
        int bytes = samples.length * 2;
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(Math.max(bytes, AudioTrack.getMinBufferSize(sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        short[] pcm = new short[samples.length];
        for (int i = 0; i < samples.length; i++) {
            float value = Math.max(-1f, Math.min(1f, samples[i]));
            pcm[i] = (short) (value * 32767);
        }
        long start = System.currentTimeMillis();
        track.play();
        // 分小段写，边写边看要不要停——一段 200 ms，够细了
        int chunk = Math.max(1600, sampleRate / 5);
        for (int offset = 0; offset < pcm.length; offset += chunk) {
            if (stop != null && stop.stopped()) {
                break;
            }
            int size = Math.min(chunk, pcm.length - offset);
            track.write(pcm, offset, size);
        }
        // 等它真的放完，否则停止播放会把尾巴切掉
        long expected = (long) (pcm.length * 1000L / Math.max(1, sampleRate));
        while (System.currentTimeMillis() - start < expected) {
            if (stop != null && stop.stopped()) {
                break;
            }
            try {
                Thread.sleep(40);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        try {
            track.stop();
        } catch (Throwable ignored) {
        }
        track.release();
        return System.currentTimeMillis() - start;
    }

    /** 存成 16 位单声道 wav，方便用 adb 拉回来听。 */
    static String saveWav(float[] samples, int sampleRate, File file) throws IOException {
        if (samples == null || samples.length == 0) {
            throw new IOException("没有采样");
        }
        RandomAccessFile out = new RandomAccessFile(file, "rw");
        try {
            out.setLength(0);
            int data = samples.length * 2;
            writeAscii(out, "RIFF");
            writeInt(out, 36 + data);
            writeAscii(out, "WAVEfmt ");
            writeInt(out, 16);
            writeShort(out, 1);
            writeShort(out, 1);
            writeInt(out, sampleRate);
            writeInt(out, sampleRate * 2);
            writeShort(out, 2);
            writeShort(out, 16);
            writeAscii(out, "data");
            writeInt(out, data);
            byte[] buffer = new byte[data];
            for (int i = 0; i < samples.length; i++) {
                short value = (short) (Math.max(-1f, Math.min(1f, samples[i])) * 32767);
                buffer[i * 2] = (byte) (value & 0xff);
                buffer[i * 2 + 1] = (byte) ((value >> 8) & 0xff);
            }
            out.write(buffer);
        } finally {
            out.close();
        }
        return file.getAbsolutePath();
    }

    private static void writeAscii(RandomAccessFile out, String text) throws IOException {
        out.write(text.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    private static void writeInt(RandomAccessFile out, int value) throws IOException {
        out.write(value & 0xff);
        out.write((value >> 8) & 0xff);
        out.write((value >> 16) & 0xff);
        out.write((value >> 24) & 0xff);
    }

    private static void writeShort(RandomAccessFile out, int value) throws IOException {
        out.write(value & 0xff);
        out.write((value >> 8) & 0xff);
    }
}
