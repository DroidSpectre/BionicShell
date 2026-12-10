package com.bionic.shell;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

public final class ModelCatalogTest {

    @Test
    public void hasThreeRecommendedAndOneExperimental() {
        assertEquals(3, ModelCatalog.recommended().size());
        assertEquals(1, ModelCatalog.experimental().size());
        assertEquals(4, ModelCatalog.all().size());
    }

    @Test
    public void idsAreUnique() {
        Set<String> ids = new HashSet<String>();
        for (int i = 0; i < ModelCatalog.all().size(); i++) {
            assertTrue("duplicate id " + ModelCatalog.all().get(i).getId(),
                    ids.add(ModelCatalog.all().get(i).getId()));
        }
    }

    @Test
    public void everyEntryIsPinnedAndVerifiable() {
        for (int i = 0; i < ModelCatalog.all().size(); i++) {
            ModelCatalog.CatalogModel model = ModelCatalog.all().get(i);
            assertTrue(model.getId(), model.getRepoId().indexOf('/') > 0);
            assertTrue(model.getId(), model.getRevision().matches("[0-9a-f]{40}"));
            assertTrue(model.getId(), model.getSha256().matches("[0-9a-f]{64}"));
            assertTrue(model.getId(), model.getFileName().endsWith(".gguf"));
            assertTrue(model.getId(), model.getSizeBytes() > 0);
            assertTrue(model.getId(), model.getLicenseName().length() > 0);
            assertTrue(model.getId(), model.getRecommendedContext() >= 1024);
            assertTrue(model.getId(), model.getDownloadUrl().contains("/resolve/"));
            assertTrue(model.getId(),
                    model.getDownloadUrl().endsWith("/" + model.getRevision() + "/"
                            + model.getFileName()));
            assertTrue(model.getId(), model.getSourceUrl().contains("/tree/"));
        }
    }

    @Test
    public void onlyTheAbliteratedEntryIsMarkedUncensored() {
        int uncensored = 0;
        for (int i = 0; i < ModelCatalog.all().size(); i++) {
            ModelCatalog.CatalogModel model = ModelCatalog.all().get(i);
            if (model.isUncensored()) {
                uncensored++;
                assertTrue(model.getId(), model.getNotes().contains("Uncensored"));
            }
        }
        assertEquals(1, uncensored);
        assertFalse(ModelCatalog.byId("qwen35-08b").isUncensored());
    }

    @Test
    public void byIdFindsKnownEntryAndReturnsNullOtherwise() {
        assertNotNull(ModelCatalog.byId("granite40-350m"));
        assertEquals("granite-4.0-350m-IQ4_XS.gguf",
                ModelCatalog.byId("granite40-350m").getFileName());
        assertEquals(null, ModelCatalog.byId("missing"));
    }

    @Test
    public void criticalPinsStayStable() {
        assertEquals(
                "65eb71797c24990014612b9e9eaf6cdc79e30a7d422d82f8df18290963615b7a",
                ModelCatalog.byId("gemma3-270m").getSha256());
        assertEquals(
                "4707c2e57a7c15bb9fded64bdc4d8a54d2c7162c69b0bb5dd01a356dff41ac19",
                ModelCatalog.byId("huihui-qwen35-08b-abliterated").getSha256());
        assertEquals(492605696L, ModelCatalog.byId("qwen35-08b").getSizeBytes());
        assertEquals(221818656L, ModelCatalog.byId("granite40-350m").getSizeBytes());
    }

    @Test
    public void byFileNameFindsKnownEntryAndReturnsNullOtherwise() {
        assertEquals("qwen35-08b", ModelCatalog.byFileName(
                "/data/models/Qwen3.5-0.8B-IQ4_XS.gguf").getId());
        assertEquals("granite40-350m", ModelCatalog.byFileName(
                "granite-4.0-350m-IQ4_XS.gguf").getId());
        assertEquals(null, ModelCatalog.byFileName("custom-model.gguf"));
        assertEquals(null, ModelCatalog.byFileName(null));
    }

    @Test
    public void qwen35UsesNonThinkingAndThinkingPresets() {
        ModelCatalog.CatalogModel qwen = ModelCatalog.byId("qwen35-08b");
        Sampling off = qwen.getSampling(false);
        assertEquals(0.7, off.getTemperature(), 0.0001);
        assertEquals(0.8, off.getTopP(), 0.0001);
        assertEquals(20, off.getTopK());
        assertEquals(0.0, off.getMinP(), 0.0001);
        assertEquals(1.0, off.getRepeatPenalty(), 0.0001);
        assertEquals(1.5, off.getPresencePenalty(), 0.0001);

        Sampling on = qwen.getSampling(true);
        assertEquals(1.0, on.getTemperature(), 0.0001);
        assertEquals(0.95, on.getTopP(), 0.0001);
        assertEquals(20, on.getTopK());
        assertEquals(1.5, on.getPresencePenalty(), 0.0001);
    }

    @Test
    public void vendorSpecificPresetsArePresent() {
        Sampling gemma = ModelCatalog.byId("gemma3-270m").getSampling(false);
        assertEquals(1.0, gemma.getTemperature(), 0.0001);
        assertEquals(64, gemma.getTopK());

        Sampling granite = ModelCatalog.byId("granite40-350m").getSampling(false);
        assertEquals(0.0, granite.getTemperature(), 0.0001);
        assertEquals(0, granite.getTopK());
    }

    @Test
    public void everyPresetIsInRange() {
        for (int i = 0; i < ModelCatalog.all().size(); i++) {
            ModelCatalog.CatalogModel model = ModelCatalog.all().get(i);
            checkSampling(model.getId() + " (default)", model.getSampling(false));
            checkSampling(model.getId() + " (thinking)", model.getSampling(true));
        }
    }

    private static void checkSampling(String label, Sampling sampling) {
        assertTrue(label, sampling.getTemperature() >= 0.0);
        assertTrue(label, sampling.getTemperature() <= 2.0);
        assertTrue(label, sampling.getTopP() > 0.0);
        assertTrue(label, sampling.getTopP() <= 1.0);
        assertTrue(label, sampling.getTopK() >= 0);
        assertTrue(label, sampling.getMinP() >= 0.0);
        assertTrue(label, sampling.getMinP() <= 1.0);
        assertTrue(label, sampling.getRepeatPenalty() > 0.0);
        assertTrue(label, sampling.getPresencePenalty() >= 0.0);
        assertTrue(label, sampling.getPresencePenalty() <= 2.0);
    }

    @Test
    public void catalogStaysWithinLowMemoryBudget() {
        long limit = 512L * 1024L * 1024L;
        for (int i = 0; i < ModelCatalog.all().size(); i++) {
            ModelCatalog.CatalogModel model = ModelCatalog.all().get(i);
            assertTrue(model.getId() + " is too large for a 4 GB device",
                    model.getSizeBytes() <= limit);
        }
    }

    @Test
    public void experimentalFollowsRecommendedInAll() {
        List<ModelCatalog.CatalogModel> all = ModelCatalog.all();
        List<ModelCatalog.CatalogModel> recommended = ModelCatalog.recommended();
        List<ModelCatalog.CatalogModel> experimental = ModelCatalog.experimental();
        for (int i = 0; i < recommended.size(); i++) {
            assertEquals(recommended.get(i).getId(), all.get(i).getId());
        }
        for (int i = 0; i < experimental.size(); i++) {
            assertEquals(experimental.get(i).getId(),
                    all.get(recommended.size() + i).getId());
        }
    }
}
