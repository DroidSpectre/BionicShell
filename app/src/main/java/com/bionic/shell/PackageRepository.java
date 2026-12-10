package com.bionic.shell;

import android.content.Context;
import android.content.res.AssetManager;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;

public final class PackageRepository {
    public static final String CHANNEL = "stable";
    public static final String ARCH = "arm64-v8a";
    public static final String ABI = "bionic";
    public static final String PUBLIC_KEY_ASSET = "repo/bionicshell-2026.pub.pem";

    public static final class Status {
        public final String repository;
        public final String channel;
        public final String arch;
        public final String abi;
        public final String updated;
        public final String signature;
        public final int packageCount;
        public final String error;

        Status(String repository, String channel, String arch, String abi,
               String updated, String signature, int packageCount, String error) {
            this.repository = repository == null ? "" : repository;
            this.channel = channel == null ? "" : channel;
            this.arch = arch == null ? "" : arch;
            this.abi = abi == null ? "" : abi;
            this.updated = updated == null ? "" : updated;
            this.signature = signature == null ? "" : signature;
            this.packageCount = packageCount;
            this.error = error == null ? "" : error;
        }

        public boolean isReady() {
            return error.length() == 0 && packageCount > 0 && "valid".equals(signature);
        }
    }

    private PackageRepository() {
    }

    public static File root(Context context) {
        File bundled = new File(RuntimePaths.prefix(context), "etc/bpm/repo");
        File bundledIndex = new File(new File(new File(bundled, CHANNEL), ARCH),
                ABI + "/index.json");
        if (bundledIndex.isFile()) {
            return bundled;
        }
        if (SharedStorage.isAvailable(context)) {
            return new File(SharedStorage.root(context), "repo");
        }
        return new File(RuntimePaths.home(context), "repo");
    }

    public static File indexFile(Context context) {
        return new File(new File(new File(root(context), CHANNEL), ARCH), ABI + "/index.json");
    }

    public static Status inspect(Context context) {
        File root = root(context);
        String repository = root.toURI().toString();
        File index = indexFile(context);
        if (!index.isFile()) {
            return new Status(repository, CHANNEL, ARCH, ABI, "", "missing", 0,
                    "not configured (no index at " + index.getAbsolutePath() + ")");
        }

        byte[] indexBytes;
        try {
            indexBytes = readFile(index);
        } catch (IOException exception) {
            return new Status(repository, CHANNEL, ARCH, ABI, "", "error", 0,
                    "Cannot read index: " + exception.getMessage());
        }

        String signature = "missing";
        File signatureFile = new File(index.getAbsolutePath() + ".sig");
        if (signatureFile.isFile()) {
            try {
                signature = verify(context, indexBytes, readFile(signatureFile))
                        ? "valid" : "invalid";
            } catch (Exception exception) {
                signature = "error";
            }
        }

        try {
            JSONObject json = new JSONObject(new String(indexBytes, "UTF-8"));
            JSONArray packages = json.optJSONArray("packages");
            int count = packages == null ? 0 : packages.length();
            String updated = json.optString("generated", "");
            String channel = json.optString("channel", CHANNEL);
            String arch = json.optString("arch", ARCH);
            String abi = json.optString("abi", ABI);
            String error = "valid".equals(signature)
                    ? "" : "Index signature is " + signature;
            return new Status(repository, channel, arch, abi, updated, signature, count, error);
        } catch (Exception exception) {
            return new Status(repository, CHANNEL, ARCH, ABI, "", signature, 0,
                    "Invalid index: " + exception.getMessage());
        }
    }

    private static boolean verify(Context context, byte[] data, byte[] signature)
            throws Exception {
        Signature verifier = Signature.getInstance("SHA256withECDSA");
        verifier.initVerify(loadPublicKey(context));
        verifier.update(data);
        return verifier.verify(signature);
    }

    private static PublicKey loadPublicKey(Context context) throws Exception {
        AssetManager assets = context.getAssets();
        InputStream input = assets.open(PUBLIC_KEY_ASSET);
        String pem;
        try {
            pem = new String(readStream(input), "US-ASCII");
        } finally {
            input.close();
        }
        String base64 = pem.replace("-----BEGIN PUBLIC KEY-----", "")
                .replace("-----END PUBLIC KEY-----", "")
                .replaceAll("\\s", "");
        byte[] der = Base64.decode(base64, Base64.DEFAULT);
        return KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(der));
    }

    private static byte[] readFile(File file) throws IOException {
        FileInputStream input = new FileInputStream(file);
        try {
            return readStream(input);
        } finally {
            input.close();
        }
    }

    private static byte[] readStream(InputStream input) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }
}
