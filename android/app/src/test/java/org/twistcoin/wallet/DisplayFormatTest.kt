package org.twistcoin.wallet

import org.junit.Assert.assertEquals
import org.junit.Test

class DisplayFormatTest {
    @Test fun headlineRoundsDownWithSeparators() {
        assertEquals("3,558.99",formatTwistRounded(355_899_992_916L))
        assertEquals("20",formatTwistRounded(2_000_000_000L))
        assertEquals("0",formatTwistRounded(0L))
        assertEquals("0.99",formatTwistRounded(99_999_999L))
    }
    @Test fun exactKeepsEveryWispAndGroups() {
        assertEquals("1,998.99992916",formatTwistShort(199_899_992_916L))
        assertEquals("18.99999858",formatTwistShort(1_899_999_858L))
        assertEquals("0.00000001",formatTwistShort(1L))
    }
    @Test fun shortAddressKeepsBothEnds() {
        assertEquals("tw1qal8v6t…pgzgq80e",shortAddress("tw1qal8v6t0mj5f542ggsg2ucqmz4343c2pgzgq80e"))
    }
}
