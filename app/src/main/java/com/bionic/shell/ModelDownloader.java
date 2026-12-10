package com.bionic.shell;

import android.os.StatFs;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;

public final class ModelDownloader {
    public interface ProgressListener {
        void onProgress(long bytesRead, long totalBytes);
    }

    private static final int BUFFER_SIZE = 65536;
    private static final long PROGRESS_STEP = 512L * 1024L;

    private final ModelCatalog.CatalogModel mModel;
    private volatile boolean mCancelled;
    private volatile HttpURLConnection mConnection;

    public ModelDownloader(ModelCatalog.CatalogModel model) {
        mModel = model;
    }

    public ModelCatalog.CatalogModel getModel() {
        return mModel;
    }

    public void cancel() {
        mCancelled = true;
        HttpURLConnection connection = mConnection;
        if (connection != null) {
            connection.disconnect();
        }
    }

    public boolean isCancelled() {
        return mCancelled;
    }

    public File download(File modelsDir, ProgressListener listener) throws IOException {
        if (!modelsDir.isDirectory() && !modelsDir.mkdirs()) {
            throw new IOException("Cannot create models directory: " + modelsDir.getAbsolutePath());
        }
        File target = new File(modelsDir, mModel.getFileName());
        if (target.isFile() && target.length() == mModel.getSizeBytes()) {
            return target;
        }

        long needed = mModel.getSizeBytes() + mModel.getSizeBytes() / 20 + 1024L * 1024L;
        StatFs stat = new StatFs(modelsDir.getAbsolutePath());
        long available = (long) stat.getAvailableBlocks() * (long) stat.getBlockSize();
        if (available < needed) {
            throw new IOException("Not enough free space for " + mModel.getFileName()
                    + " (need about " + (needed / (1024 * 1024)) + " MB)");
        }

        File part = new File(modelsDir, ".download-" + mModel.getId() + ".part");
        part.delete();

        HttpURLConnection connection = null;
        InputStream input = null;
        FileOutputStream output = null;
        boolean installed = false;
        try {
            URL url = new URL(mModel.getDownloadUrl());
            connection = (HttpURLConnection) url.openConnection();
            mConnection = connection;
            connection.setInstanceFollowRedirects(true);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(60000);
            connection.setRequestProperty("User-Agent", "BionicShell/0.9");
            int code = connection.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK) {
                throw new IOException("Download failed: HTTP " + code);
            }

            MessageDigest digest = newDigest();
            input = connection.getInputStream();
            output = new FileOutputStream(part);
            byte[] buffer = new byte[BUFFER_SIZE];
            long total = 0;
            long nextReport = 0;
            while (true) {
                if (mCancelled) {
                    throw new IOException("Download cancelled");
                }
                int count = input.read(buffer);
                if (count < 0) {
                    break;
                }
                if (count > 0) {
                    output.write(buffer, 0, count);
                    digest.update(buffer, 0, count);
                    total += count;
                    if (listener != null && total >= nextReport) {
                        nextReport = total + PROGRESS_STEP;
                        listener.onProgress(total, mModel.getSizeBytes());
                    }
                }
            }
            output.flush();
            output.close();
            output = null;
            input.close();
            input = null;
            connection.disconnect();
            mConnection = null;
            connection = null;

            if (mCancelled) {
                throw new IOException("Download cancelled");
            }
            String actual = toHex(digest.digest());
            if (!actual.equals(mModel.getSha256())) {
                throw new IOException("SHA-256 mismatch for " + mModel.getFileName()
                        + "; nothing was installed");
            }
            if (target.exists() && !target.delete()) {
                throw new IOException("Cannot replace existing file " + target.getName());
            }
            if (!part.renameTo(target)) {
                throw new IOException("Cannot move downloaded file into place");
            }
            installed = true;
            return target;
        } finally {
            mConnection = null;
            if (connection != null) {
                connection.disconnect();
            }
            if (output != null) {
                try {
                    output.close();
                } catch (IOException ignored) {
                }
            }
            if (input != null) {
                try {
                    input.close();
                } catch (IOException ignored) {
                }
            }
            if (!installed) {
                part.delete();
            }
        }
    }

    private static MessageDigest newDigest() throws IOException {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException exception) {
            throw new IOException("SHA-256 not available");
        }
    }

    private static String toHex(byte[] bytes) {
        StringBuilder builder = new StringBuilder(bytes.length * 2);
        for (int i = 0; i < bytes.length; i++) {
            int value = bytes[i] & 0xff;
            if (value < 16) {
                builder.append('0');
            }
            builder.append(Integer.toHexString(value));
        }
        return builder.toString();
    }
}
