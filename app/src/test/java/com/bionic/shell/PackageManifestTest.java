package com.bionic.shell;

import org.junit.Test;

import java.util.Arrays;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public final class PackageManifestTest {
    private static PackageManifest manifest(String abi, int pAlign, String license,
                                            String sha, int minApi, int minGlibc) {
        return new PackageManifest("hello", "1.0", "arm64-v8a", abi,
                "/system/bin/linker64", "/usr/lib", minApi, minGlibc, pAlign, sha,
                license, Arrays.asList("libc.so"), Arrays.asList("hello"),
                Arrays.asList("hello-old"), Arrays.asList("bin/hello"));
    }

    @Test
    public void acceptsBionicManifest() {
        PackageManifest packageManifest = manifest("bionic", 16384, "MIT",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                26, 0);
        assertTrue(packageManifest.isLoadable(36, 36));
        assertTrue(packageManifest.isArm64());
        assertTrue(packageManifest.isAligned());
    }

    @Test
    public void rejectsMissingLicense() {
        PackageManifest packageManifest = manifest("bionic", 16384, "",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                26, 0);
        assertFalse(packageManifest.isLoadable(36, 36));
    }

    @Test
    public void rejectsOldAlignment() {
        PackageManifest packageManifest = manifest("bionic", 4096, "MIT",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                26, 0);
        assertFalse(packageManifest.isLoadable(36, 36));
    }

    @Test
    public void rejectsFutureApi() {
        PackageManifest packageManifest = manifest("bionic", 16384, "MIT",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                40, 0);
        assertFalse(packageManifest.isLoadable(36, 36));
    }

    @Test
    public void rejectsNewGlibc() {
        PackageManifest packageManifest = manifest("glibc", 16384, "LGPL",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                26, 38);
        assertFalse(packageManifest.isLoadable(36, 36));
        assertTrue(packageManifest.isLoadable(36, 38));
    }

    @Test
    public void rejectsUnknownAbi() {
        PackageManifest packageManifest = manifest("mips", 16384, "MIT",
                "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
                26, 0);
        assertFalse(packageManifest.isLoadable(36, 36));
    }
}
