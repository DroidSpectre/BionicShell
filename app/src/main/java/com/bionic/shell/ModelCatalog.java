package com.bionic.shell;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class ModelCatalog {
    public static final String DOWNLOAD_URL_PREFIX = "https://huggingface.co/";
    public static final String RESOLVE_SEGMENT = "/resolve/";
    public static final String SOURCE_SEGMENT = "/tree/";

    private static final Sampling QWEN35 = new Sampling(0.7, 0.8, 20, 0.0, 1.0, 1.5);
    private static final Sampling QWEN35_THINKING = new Sampling(1.0, 0.95, 20, 0.0, 1.0, 1.5);
    private static final Sampling GEMMA3 = new Sampling(1.0, 0.95, 64, 0.0, 1.0, 0.0);
    private static final Sampling GRANITE4 = new Sampling(0.0, 1.0, 0, 0.0, 1.0, 0.0);

    private static final List<CatalogModel> RECOMMENDED;
    private static final List<CatalogModel> EXPERIMENTAL;
    private static final List<CatalogModel> ALL;

    static {
        List<CatalogModel> recommended = new ArrayList<CatalogModel>();
        recommended.add(new CatalogModel(
                "qwen35-08b",
                "Qwen3.5-0.8B IQ4_XS",
                "Tiny general-purpose assistant. Good default for short chats and quick tasks.",
                "general",
                "unsloth/Qwen3.5-0.8B-GGUF",
                "6ab461498e2023f6e3c1baea90a8f0fe38ab64d0",
                "Qwen3.5-0.8B-IQ4_XS.gguf",
                492605696L,
                "619917ae92f61eb6515a7070e944a0a7c2b198a2cf6536386f475485188a36ff",
                "Apache-2.0",
                4096,
                "Under 500 MB. Use 2 threads on 4 GB devices; drop to 2048 context if free RAM is below 1 GB. Text-only (no vision projector).",
                false, QWEN35, QWEN35_THINKING));
        recommended.add(new CatalogModel(
                "gemma3-270m",
                "Gemma-3-270M-it IQ4_XS",
                "The smallest assistant here. Best for testing the server or very light tasks.",
                "general",
                "unsloth/gemma-3-270m-it-GGUF",
                "c90975dbd40c0c7b275fefaae758c3415c906238",
                "gemma-3-270m-it-IQ4_XS.gguf",
                240858144L,
                "65eb71797c24990014612b9e9eaf6cdc79e30a7d422d82f8df18290963615b7a",
                "Gemma Terms of Use",
                4096,
                "Under 250 MB. Smallest low-memory fallback; 2 threads is usually fastest.",
                false, GEMMA3, null));
        recommended.add(new CatalogModel(
                "granite40-350m",
                "Granite-4.0-350M IQ4_XS",
                "IBM Granite 4.0 350M. Very small, useful for quick edits and classification.",
                "general",
                "unsloth/granite-4.0-350m-GGUF",
                "d6a88cd56438020200760fd8bc03670db0e13fa0",
                "granite-4.0-350m-IQ4_XS.gguf",
                221818656L,
                "ae79acd677add0b5acb0d8b250902e72bd9dc329eb21ff1182b9510bdb96825a",
                "Apache-2.0",
                4096,
                "Under 250 MB. Low-memory fallback for quick edits; 2 threads is usually fastest.",
                false, GRANITE4, null));
        RECOMMENDED = Collections.unmodifiableList(recommended);

        List<CatalogModel> experimental = new ArrayList<CatalogModel>();
        experimental.add(new CatalogModel(
                "huihui-qwen35-08b-abliterated",
                "Huihui-Qwen3.5-0.8B-abliterated i1-IQ4_XS",
                "Qwen3.5-0.8B with safety alignment removed (abliterated). Uncensored.",
                "uncensored",
                "mradermacher/Huihui-Qwen3.5-0.8B-abliterated-i1-GGUF",
                "4fade25176da43736bf43f5f81433f1aff0e741f",
                "Huihui-Qwen3.5-0.8B-abliterated.i1-IQ4_XS.gguf",
                486394624L,
                "4707c2e57a7c15bb9fded64bdc4d8a54d2c7162c69b0bb5dd01a356dff41ac19",
                "Apache-2.0 (base model)",
                4096,
                "Under 500 MB. Use 2 threads on 4 GB devices; drop to 2048 context under memory pressure. Uncensored: alignment was removed; outputs are not filtered.",
                true, QWEN35, QWEN35_THINKING));
        EXPERIMENTAL = Collections.unmodifiableList(experimental);

        List<CatalogModel> all = new ArrayList<CatalogModel>();
        all.addAll(RECOMMENDED);
        all.addAll(EXPERIMENTAL);
        ALL = Collections.unmodifiableList(all);
    }

    private ModelCatalog() {
    }

    public static List<CatalogModel> recommended() {
        return RECOMMENDED;
    }

    public static List<CatalogModel> experimental() {
        return EXPERIMENTAL;
    }

    public static List<CatalogModel> all() {
        return ALL;
    }

    public static CatalogModel byId(String id) {
        for (int i = 0; i < ALL.size(); i++) {
            if (ALL.get(i).getId().equals(id)) {
                return ALL.get(i);
            }
        }
        return null;
    }

    public static CatalogModel byFileName(String path) {
        if (path == null) {
            return null;
        }
        int slash = path.lastIndexOf('/');
        String name = slash >= 0 ? path.substring(slash + 1) : path;
        for (int i = 0; i < ALL.size(); i++) {
            if (ALL.get(i).getFileName().equals(name)) {
                return ALL.get(i);
            }
        }
        return null;
    }

    public static final class CatalogModel {
        private final String mId;
        private final String mDisplayName;
        private final String mDescription;
        private final String mTag;
        private final String mRepoId;
        private final String mRevision;
        private final String mFileName;
        private final long mSizeBytes;
        private final String mSha256;
        private final String mLicenseName;
        private final int mRecommendedContext;
        private final String mNotes;
        private final boolean mUncensored;
        private final Sampling mSampling;
        private final Sampling mThinkingSampling;

        CatalogModel(String id, String displayName, String description, String tag,
                     String repoId, String revision, String fileName, long sizeBytes,
                     String sha256, String licenseName, int recommendedContext,
                     String notes, boolean uncensored, Sampling sampling,
                     Sampling thinkingSampling) {
            mId = id;
            mDisplayName = displayName;
            mDescription = description;
            mTag = tag;
            mRepoId = repoId;
            mRevision = revision;
            mFileName = fileName;
            mSizeBytes = sizeBytes;
            mSha256 = sha256;
            mLicenseName = licenseName;
            mRecommendedContext = recommendedContext;
            mNotes = notes;
            mUncensored = uncensored;
            mSampling = sampling;
            mThinkingSampling = thinkingSampling;
        }

        public String getId() {
            return mId;
        }

        public String getDisplayName() {
            return mDisplayName;
        }

        public String getDescription() {
            return mDescription;
        }

        public String getTag() {
            return mTag;
        }

        public String getRepoId() {
            return mRepoId;
        }

        public String getRevision() {
            return mRevision;
        }

        public String getFileName() {
            return mFileName;
        }

        public long getSizeBytes() {
            return mSizeBytes;
        }

        public String getSha256() {
            return mSha256;
        }

        public String getLicenseName() {
            return mLicenseName;
        }

        public int getRecommendedContext() {
            return mRecommendedContext;
        }

        public String getNotes() {
            return mNotes;
        }

        public boolean isUncensored() {
            return mUncensored;
        }

        public Sampling getSampling(boolean reasoning) {
            if (reasoning && mThinkingSampling != null) {
                return mThinkingSampling;
            }
            return mSampling;
        }

        public String getDownloadUrl() {
            return DOWNLOAD_URL_PREFIX + mRepoId + RESOLVE_SEGMENT + mRevision + "/" + mFileName;
        }

        public String getSourceUrl() {
            return DOWNLOAD_URL_PREFIX + mRepoId + SOURCE_SEGMENT + mRevision;
        }
    }
}
