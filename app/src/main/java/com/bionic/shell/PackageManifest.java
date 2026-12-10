package com.bionic.shell;

import java.util.ArrayList;
import java.util.List;

public final class PackageManifest {
    public static final String ARCH_ARM64 = "arm64-v8a";
    public static final String ABI_BIONIC = "bionic";
    public static final String ABI_GLIBC = "glibc";
    public static final String ABI_MUSL = "musl";
    public static final int MIN_ALIGN = 16384;

    public final String name;
    public final String version;
    public final String arch;
    public final String abi;
    public final String interp;
    public final String rpath;
    public final String license;
    public final String sha256;
    public final int minApi;
    public final int minGlibc;
    public final int pAlign;
    public final List<String> needed;
    public final List<String> provides;
    public final List<String> conflicts;
    public final List<String> files;

    public PackageManifest(String name, String version, String arch, String abi,
                           String interp, String rpath, int minApi, int minGlibc,
                           int pAlign, String sha256, String license,
                           List<String> needed, List<String> provides,
                           List<String> conflicts, List<String> files) {
        this.name = name == null ? "" : name;
        this.version = version == null ? "" : version;
        this.arch = arch == null ? "" : arch;
        this.abi = abi == null ? "" : abi;
        this.interp = interp == null ? "" : interp;
        this.rpath = rpath == null ? "" : rpath;
        this.minApi = minApi;
        this.minGlibc = minGlibc;
        this.pAlign = pAlign;
        this.sha256 = sha256 == null ? "" : sha256;
        this.license = license == null ? "" : license;
        this.needed = copy(needed);
        this.provides = copy(provides);
        this.conflicts = copy(conflicts);
        this.files = copy(files);
    }

    private static List<String> copy(List<String> source) {
        List<String> result = new ArrayList<String>();
        if (source != null) {
            result.addAll(source);
        }
        return result;
    }

    public boolean isArm64() {
        return ARCH_ARM64.equals(arch);
    }

    public boolean hasSupportedAbi() {
        return ABI_BIONIC.equals(abi) || ABI_GLIBC.equals(abi) || ABI_MUSL.equals(abi);
    }

    public boolean isAligned() {
        return pAlign >= MIN_ALIGN && (pAlign & (pAlign - 1)) == 0;
    }

    public boolean hasLicense() {
        return license.length() > 0;
    }

    public boolean isLoadable(int api, int glibcMinor) {
        if (!isArm64() || !hasSupportedAbi() || !hasLicense()
                || !isAligned() || sha256.length() != 64) {
            return false;
        }
        if (minApi > api) {
            return false;
        }
        return !ABI_GLIBC.equals(abi) || minGlibc <= glibcMinor;
    }
}
