package com.gogoyang.plates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ImporterTest {
    @Test fun readsFileNames() {
        assertEquals(Importer.Ticket("MDA3863", "090105"), Importer.fromName("QB098054090105PMDA-3863_1.jpg"))
        assertEquals(Importer.Ticket("EPV7186", "090449"), Importer.fromName("QB0980540904493EPV-7186_1.jpg"))
        assertEquals(Importer.Ticket("137KTB", "090153"), Importer.fromName("QB09/09/QB098054090153P137-KTB_2.jpg"))
        assertEquals(Importer.Ticket("BRE5972", "100245"), Importer.fromName("QB178054D100245BRE-5972_1.jpg"))
        assertEquals(Importer.Ticket("PNO506", "095635"), Importer.fromName("QB098054095635PPNO-506_1.jpg"))
        assertNull(Importer.fromName("IMG_20261209_101010.jpg"))
    }

    @Test fun readsInfoBar() {
        val t = Importer.fromBar("MDA-3863 QB098054090105P 2026/11/09 09:01")!!
        assertEquals("MDA3863", t.plate)
        assertEquals("090105", t.hhmmss)
        assertEquals("2026-11-09", t.date)
    }

    @Test fun barAppliesLetterGroupRule() {
        assertEquals("BIO613", Importer.fromBar("B10-613 QB0980541 2026/11/09 09:01")!!.plate)
        assertEquals("PNO506", Importer.fromBar("PN0-5O6 2026/11/09 09:56")!!.plate)
        assertEquals("0900", Importer.fromBar("PN0-5O6 2026/11/09 09:00")!!.hhmmss!!.substring(0, 4))
    }
}
