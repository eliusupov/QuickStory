package server.bot.shop;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PriceTooltipTest {
    @Test
    void shortMesos() {
        assertEquals("950", PriceTooltip.mesos(950));
        assertEquals("1.5k", PriceTooltip.mesos(1_499));
        assertEquals("50k", PriceTooltip.mesos(50_000));
        assertEquals("123k", PriceTooltip.mesos(123_456));
        assertEquals("1m", PriceTooltip.mesos(999_999));
        assertEquals("12.5m", PriceTooltip.mesos(12_480_000));
        assertEquals("1.5b", PriceTooltip.mesos(1_500_000_000L));
    }

    @Test
    void copyKeyMatchesTheClientHash() { // 32-bit FNV-1a, the same in tools/price-tooltip
        assertEquals(1093974683, PriceTooltip.key(1302000, 7, 0, -1, 2, 0, 0, 0, 0, 48, 52, 0, 0, 0, 0, 0, 0, 0));
    }

    @Test
    void bands() {
        assertEquals("50k-100k", PriceTooltip.band(50_000, 100_000));
        assertEquals("1m-1.5m", PriceTooltip.band(1_000_000, 1_500_000));
        assertEquals("1m", PriceTooltip.band(1_000_000, 1_020_000));
    }
}
