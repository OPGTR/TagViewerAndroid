package dev.wander.android.opentagviewer.ble;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SmartTagScannerTest {
    @Test
    public void smartTagNamesAreRecognised() {
        assertTrue(SmartTagScanner.isSmartTagName("Smart Tag"));
        assertTrue(SmartTagScanner.isSmartTagName("SmartTag2"));
        assertTrue(SmartTagScanner.isSmartTagName("Galaxy SmartTag+"));
        assertTrue(SmartTagScanner.isSmartTagName("Galaxy Tag"));
        assertFalse(SmartTagScanner.isSmartTagName("Galaxy Buds3 Pro"));
        assertFalse(SmartTagScanner.isSmartTagName("Galaxy Watch7"));
        assertFalse(SmartTagScanner.isSmartTagName(null));
    }
}
