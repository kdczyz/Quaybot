package com.dsh.remote.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.ProtocolException

class ModelCatalogEndpointTest {

    @Test
    fun `default preference tries DSH 0_3 models catalog before legacy session endpoint`() {
        assertEquals(
            listOf("models/catalog", "session/modelCatalog"),
            LiveSession.modelCatalogCandidates(LiveSession.MODEL_CATALOG_V3),
        )
    }

    @Test
    fun `legacy preference tries session modelCatalog first then falls back to models catalog`() {
        assertEquals(
            listOf("session/modelCatalog", "models/catalog"),
            LiveSession.modelCatalogCandidates(LiveSession.MODEL_CATALOG_LEGACY),
        )
    }

    @Test
    fun `detects HTTP 404 protocol error accurately`() {
        assertTrue(LiveSession.isHttp404Error(ProtocolException("HTTP 404 from /api/session/modelCatalog: not found")))
        assertTrue(LiveSession.isHttp404Error(ProtocolException("HTTP 404 from /api/models/catalog: not found")))
        assertFalse(LiveSession.isHttp404Error(ProtocolException("HTTP 500 from /api/models/catalog: internal error")))
        assertFalse(LiveSession.isHttp404Error(IllegalStateException("timeout")))
    }
}
