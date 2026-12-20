package com.copydeep.deepkey.ui.data

import org.junit.Assert.assertEquals
import org.junit.Test

class PersonalDataFormatterTest {

    @Test
    fun formatBytesHandlesRoundingBoundaryAtOneMegabyteWithoutShowing1024Kb() {
        assertEquals("0 B", PersonalDataFormatter.formatBytes(-10L))
        assertEquals("0 B", PersonalDataFormatter.formatBytes(0L))
        assertEquals("1023 B", PersonalDataFormatter.formatBytes(1023L))
        assertEquals("1.0 KB", PersonalDataFormatter.formatBytes(1024L))
        assertEquals("1023.9 KB", PersonalDataFormatter.formatBytes(1_048_524L))
        // 1_048_575 B would round to "1024.0 KB" under naive < 1 MiB formatting.
        assertEquals("1.00 MB", PersonalDataFormatter.formatBytes(1_048_575L))
        assertEquals("1.00 MB", PersonalDataFormatter.formatBytes(1_048_576L))
        assertEquals("2.50 MB", PersonalDataFormatter.formatBytes(2_621_440L))
    }
}
