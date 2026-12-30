package com.agentx.platform.server.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KnowledgeIndexPropertiesTest {

    @Test
    void indexDefaultsStayOnJdbc() {
        KnowledgeProperties.Index index = new KnowledgeProperties().getIndex();

        assertEquals("jdbc", index.getMode());
        assertEquals(0, index.getDimensions());
        assertEquals(16, index.getHnswM());
        assertEquals(64, index.getHnswEfConstruction());
        assertEquals(100, index.getEfSearch());
        assertTrue(index.isIterativeScan());
        assertEquals(20_000, index.getMaxScanTuples());
        assertTrue(index.isExactFallback());
    }

    @Test
    void rejectsUnknownModeAndInvalidTuning() {
        KnowledgeProperties.Index index = new KnowledgeProperties.Index();
        assertThrows(IllegalArgumentException.class, () -> index.setMode("postgres"));
        assertThrows(IllegalArgumentException.class, () -> index.setMode(" "));
        assertThrows(IllegalArgumentException.class, () -> index.setDimensions(5000));
        assertThrows(IllegalArgumentException.class, () -> index.setHnswM(1));
        assertThrows(IllegalArgumentException.class, () -> index.setHnswEfConstruction(3));
        assertThrows(IllegalArgumentException.class, () -> index.setEfSearch(0));
        assertThrows(IllegalArgumentException.class, () -> index.setMaxScanTuples(0));
        index.setMode(" PGVector ");
        assertEquals("pgvector", index.getMode());
        index.setExactFallback(false);
        assertFalse(index.isExactFallback());
    }
}
