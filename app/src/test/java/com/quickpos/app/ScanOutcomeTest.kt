package com.quickpos.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ScanOutcomeTest {
    private val ean13 = "6901234567890"
    private val gtin14 = "06901234567890"
    private val otherCodes = listOf("0001", "12345678", "690123456789", "690123456789012", "ABC1234567890")

    @Test
    fun posDefaultsToNoticeWithoutPopupForUnregisteredCodes() {
        for (code in listOf(ean13, gtin14) + otherCodes) {
            assertEquals(
                ScanOutcome.ADD_TO_CART,
                resolveScanOutcome(Page.POS, code, productExists = true, posQuickEntry = false)
            )
            assertEquals(
                ScanOutcome.POS_UNREGISTERED_NOTICE,
                resolveScanOutcome(Page.POS, code, productExists = false, posQuickEntry = false)
            )
        }
    }

    @Test
    fun posQuickEntrySwitchOpensPopupForAllValidUnregisteredCodes() {
        for (code in listOf(ean13, gtin14) + otherCodes) {
            assertEquals(
                ScanOutcome.ADD_TO_CART,
                resolveScanOutcome(Page.POS, code, productExists = true, posQuickEntry = true)
            )
            assertEquals(
                ScanOutcome.OPEN_QUICK_ENTRY,
                resolveScanOutcome(Page.POS, code, productExists = false, posQuickEntry = true)
            )
        }
    }

    @Test
    fun locateAndEntrySupportExistingAndNewBarcodesOfAnyValidFormat() {
        for (page in listOf(Page.LOCATE, Page.ENTRY)) {
            for (code in listOf(ean13, gtin14) + otherCodes) {
                assertEquals(
                    ScanOutcome.OPEN_EDIT_EXISTING,
                    resolveScanOutcome(page, code, productExists = true, posQuickEntry = false)
                )
                assertEquals(
                    ScanOutcome.OPEN_EDIT_NEW,
                    resolveScanOutcome(page, code, productExists = false, posQuickEntry = false)
                )
            }
        }
    }
}
