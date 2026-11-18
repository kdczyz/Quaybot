package com.dsh.remote.gateway

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionCatalogLocalizationTest {

    @Test
    fun `defaultPermissionOptions provides three Chinese workspace modes`() {
        val defaults = LiveSession.localizePermissionOptions(emptyList())
        assertEquals(listOf("read-only", "workspace-write", "danger-full-access"), defaults.map { it.value })
        assertEquals(listOf("只读访问", "工作区内修改", "完全权限"), defaults.map { it.name })
        assertTrue(defaults.all { it.description.isNotBlank() && it.name.any { ch -> ch.code > 127 } })
    }

    @Test
    fun `localizePermissionOptions translates raw English DSH catalog entries to Chinese`() {
        val rawServer = listOf(
            LiveSession.PermissionOption("read-only", "read-only", "Read files only without edits or commands"),
            LiveSession.PermissionOption("workspace-write", "workspace-write", "Write inside the workspace and run commands"),
            LiveSession.PermissionOption("danger-full-access", "danger-full-access", "Full file and shell access"),
            LiveSession.PermissionOption("team-custom", "Custom Preset", "Custom policy description"),
        )
        val localized = LiveSession.localizePermissionOptions(rawServer)
        assertEquals("只读访问", localized[0].name)
        assertFalse(localized[0].description.contains("Read files"))
        assertEquals("工作区内修改", localized[1].name)
        assertFalse(localized[1].description.contains("Write inside"))
        assertEquals("完全权限", localized[2].name)
        assertFalse(localized[2].description.contains("Full file"))
        assertEquals("Custom Preset", localized[3].name)
        assertEquals("Custom policy description", localized[3].description)
    }
}
