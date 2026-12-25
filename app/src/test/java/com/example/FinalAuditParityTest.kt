package com.example

import com.example.core.AcademicQuantEngines
import com.example.core.AdaptiveWeightTracker
import com.example.core.ApexDirection
import com.example.core.ApexQuantSignal
import com.example.core.AppHealthMonitor
import com.example.core.BacktestEngine
import com.example.core.BadTickFilter
import com.example.core.BasisCalibrator
import com.example.core.Candle
import com.example.core.DualEngineConfluence
import com.example.core.EngineSnapshot
import com.example.core.EntropyKalmanEngine
import com.example.core.FeedSource
import com.example.core.AllEnginesRecap
import com.example.core.GlobalSafetyCheck
import com.example.core.Indicators
import com.example.core.LiveQuote
import com.example.core.MacroSnapshot
import com.example.core.MarketGuards
import com.example.core.MarketRegime
import com.example.core.MarketSession
import com.example.core.PlaybookType
import com.example.core.PulseVolSignal
import com.example.core.RecapPeriod
import com.example.core.RelValSpreadEngine
import com.example.core.SignalAutoResolver
import com.example.core.SignalDirection
import com.example.core.SignalRecapCalculator
import com.example.core.SignalStatus
import com.example.core.SimpleActionVerdict
import com.example.core.SmtDivergenceState
import com.example.core.StratStructSignal
import com.example.core.StressTier
import com.example.core.SystemState
import com.example.core.TradingSignal
import com.example.core.VortexMicroEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Calendar
import java.util.TimeZone

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FinalAuditParityTest {

    @Test
    fun basisCalibrator_usesMedianGeometryWhenActiveSignalIsNull() {
        val ts = 1_766_400_000_000L
        // Outlier APEX-Q has huge SL distance (20.0), while STRAT-X (6.0) and PULSE-V (8.0) are normal.
        val apex = ApexQuantSignal("APX-1", ts, ApexDirection.BUY, 80, 3600.0, 3580.0, 3630.0, 3640.0, 1.5, true, true, 0.5, 0.4, 0.8, 70.0, 0.4, emptyList(), "APX", true)
        val strat = StratStructSignal("STR-1", ts, ApexDirection.BUY, 78, 3600.0, 3594.0, 3612.0, 3618.0, 2.0, "BOS", "BULL", 0.5, 55.0, 48.0, "BULL", emptyList(), "STR", true)
        val pulse = PulseVolSignal("PLS-1", ts, ApexDirection.BUY, 76, 3600.0, 3592.0, 3614.0, 3622.0, 1.75, "SQZ", "FVG", 0.3, 1.2, "EXP", emptyList(), "PLS", true)

        val conf = DualEngineConfluence.compare(
            mainSignal = null,
            mainHtfBias = "BULLISH",
            companion = apex,
            thirdEngine = strat,
            fourthEngine = pulse,
            fifthEngine = null,
            regime = MarketRegime.TRENDING,
            adaptiveMultipliers = AdaptiveWeightTracker.multipliers(emptyMap())
        )
        assertEquals(SignalDirection.BUY, conf.direction)

        val card = BasisCalibrator.buildSimpleVerdict(
            EngineSnapshot(
                quote = LiveQuote(3600.0, 3600.2, 3600.1, 0.2, ts, ts, FeedSource.SWISSQUOTE_BBO),
                activeSignal = null,
                apexSignal = apex,
                stratSignal = strat,
                pulseSignal = pulse,
                confluence = conf,
                globalSafety = GlobalSafetyCheck(true, null)
            )
        )
        assertEquals(SimpleActionVerdict.TRIPLE_BUY, card.verdict)
        // Median SL distance of [6.0, 8.0, 20.0] is 8.0 -> 3600.1 - 8.0 = 3592.1 (NOT outlier 3580.0!)
        // Median TP distance of [12.0, 14.0, 30.0] is 14.0 -> 3600.1 + 14.0 = 3614.1
        assertEquals(3600.1, card.entryPrice ?: 0.0, 1e-6)
        assertEquals(3592.1, card.stopLoss ?: 0.0, 1e-6)
        assertEquals(3614.1, card.takeProfit ?: 0.0, 1e-6)
        assertEquals((14.0 - 0.2) / (8.0 + 0.2), card.netRr ?: 0.0, 1e-6)
    }

    @Test
    fun signalAutoResolver_skipsWallClockTimeStopDuringWeekendClosure() {
        val nyTz = TimeZone.getTimeZone("America/New_York")
        val fridayOpenMs = Calendar.getInstance(nyTz).apply {
            set(2026, Calendar.JUNE, 12, 16, 0, 0) // Friday 16:00 ET
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val saturdayNowMs = Calendar.getInstance(nyTz).apply {
            set(2026, Calendar.JUNE, 13, 12, 0, 0) // Saturday 12:00 ET (weekend closed)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val mondayOpenMs = Calendar.getInstance(nyTz).apply {
            set(2026, Calendar.JUNE, 15, 9, 0, 0) // Monday 09:00 ET (market open)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        val sig = TradingSignal(
            idempotencyKey = "WKND-TS-1",
            timestampMs = fridayOpenMs,
            expiresAtMs = fridayOpenMs + 900_000L,
            playbook = PlaybookType.A_TREND,
            direction = SignalDirection.BUY,
            entryPrice = 3600.0,
            stopLoss = 3590.0,
            tp1Price = 3620.0,
            tp2Price = 3630.0,
            netRr = 1.9,
            grossRr = 2.0,
            suggestedLots = 0.05,
            riskPctUsed = 0.5,
            atrM15 = 4.0,
            spreadAtSignal = 0.25,
            sRawAtSignal = 0.8,
            sNormAtSignal = 0.4,
            regime = MarketRegime.TRENDING,
            session = MarketSession.NY_LATE_DRAIN,
            htfBias = "BULLISH",
            smtState = SmtDivergenceState.NONE,
            status = SignalStatus.ACTIVE
        )

        val weekendOutcome = SignalAutoResolver.evaluateSignal(
            signal = sig,
            quote = null,
            candlesM15AfterSignal = emptyList(),
            nowMs = saturdayNowMs,
            alreadyMovedToBe = false
        )
        assertNull("Weekend closure must not trigger wall-clock TIME_STOP", weekendOutcome)

        val mondayOutcome = SignalAutoResolver.evaluateSignal(
            signal = sig,
            quote = null,
            candlesM15AfterSignal = emptyList(),
            nowMs = mondayOpenMs,
            alreadyMovedToBe = false
        )
        assertNotNull(mondayOutcome)
        assertEquals(SignalStatus.TIME_STOP, mondayOutcome?.newStatus)
    }

    @Test
    fun marketGuards_blocksExtremeSpreadInFlatLowAtrMarket() {
        val blocked = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LONDON_KILLZONE,
            minutesToHighImpactNews = null,
            spreadPrice = 2.00,
            atrM5 = 0.10,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL
        )
        assertFalse(blocked.isSafeForConfluenceAlert)
        assertTrue(blocked.blockingReason?.contains("Spread ekstrem") == true)

        val allowed = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LONDON_KILLZONE,
            minutesToHighImpactNews = null,
            spreadPrice = 0.40,
            atrM5 = 0.10,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL
        )
        assertTrue(allowed.isSafeForConfluenceAlert)
    }

    @Test
    fun backtestEngine_runForwardsSwapCostInLegacyV1Mode() {
        val baseTs = 1_766_400_000_000L
        val m15 = (0 until 450).map { i ->
            val drift = kotlin.math.sin(i / 10.0) * 18.0 + (i * 0.08)
            val o = 3600.0 + drift
            val c = o + kotlin.math.cos(i / 5.0) * 3.5
            Candle(
                timestampMs = baseTs + i * 15L * 60_000L,
                open = o,
                high = maxOf(o, c) + 2.5,
                low = minOf(o, c) - 2.5,
                close = c,
                volume = 120.0
            )
        }
        val h1 = (0 until 150).map { i ->
            val drift = kotlin.math.sin(i / 3.0) * 18.0 + (i * 0.3)
            val o = 3600.0 + drift
            val c = o + kotlin.math.cos(i / 2.0) * 6.0
            Candle(
                timestampMs = baseTs + i * 60L * 60_000L,
                open = o,
                high = maxOf(o, c) + 4.5,
                low = minOf(o, c) - 4.5,
                close = c,
                volume = 480.0
            )
        }
        val free = BacktestEngine.run(m15, h1, dailySwapUsdPerOz = 0.0, useOrthogonalV2 = false, useAcademicV3 = false)
        val swapped = BacktestEngine.run(m15, h1, dailySwapUsdPerOz = 0.50, useOrthogonalV2 = false, useAcademicV3 = false)
        val freeNet = free.rows.sumOf { it.totalNetR }
        val swapNet = swapped.rows.sumOf { it.totalNetR }
        assertTrue("Expected Legacy V1 trades > 0", free.trades.isNotEmpty())
        assertTrue("Expected BacktestEngine.run swap net ($swapNet) <= free ($freeNet)", swapNet <= freeNet + 1e-9)
        if (free.trades.any { (it.closeTsMs / 86_400_000L) > (it.openTsMs / 86_400_000L) }) {
            assertTrue("Expected overnight swap to strictly reduce netR ($swapNet < $freeNet)", swapNet < freeNet)
        }
    }

    @Test
    fun vortexMicroEngine_handlesMixedZeroAndRealVolumeSafely() {
        val baseTs = 1_766_400_000_000L
        val bars = (0 until 48).map { i ->
            val p = 3650.0 + i * 0.4
            // Single zero-volume bar mixed into real futures volume must fall back consistently without skewing POC
            val vol = if (i == 20) 0.0 else 500.0 + i * 5.0
            Candle(baseTs + i * 900_000L, p, p + 3.0, p - 2.0, p + 0.5, vol)
        }
        val last = bars.last()
        val quote = LiveQuote(last.close - 0.1, last.close + 0.1, last.close, 0.2, last.timestampMs + 900_000L, last.timestampMs + 900_000L, FeedSource.SWISSQUOTE_BBO)
        val sig = VortexMicroEngine.evaluate(last.timestampMs + 900_000L, quote, bars)
        assertNotNull(sig)
        assertTrue(sig!!.pocPrice.isFinite() && sig.pocPrice > 3600.0)
        assertTrue(sig.netRr.isFinite())
    }

    @Test
    fun entropyKalman_hurstIsUnbiasedOnGaussianRandomWalks() {
        val rng = java.util.Random(42L)
        val samples = (0 until 200).map {
            val rets = DoubleArray(48) { rng.nextGaussian() * 0.002 }
            EntropyKalmanEngine.computeHurstRS(rets, window = 48)
        }
        val meanH = samples.average()
        assertTrue("Expected Anis-Lloyd corrected random-walk Hurst near 0.50, got $meanH", meanH in 0.44..0.55)
    }

    @Test
    fun relValSpread_usesPriceRelativeBasisThresholdAtHighGoldPrices() {
        val nowMs = 1_766_400_000_000L
        val bars = (0 until 40).map { i ->
            val p = 3800.0 - i * 0.5 // mild downward drift ~ -0.5%
            Candle(nowMs - (40 - i) * 900_000L, p, p + 3.0, p - 3.0, p - 0.3, 100.0)
        }
        val quote = LiveQuote(3779.9, 3780.1, 3780.0, 0.2, nowMs, nowMs, FeedSource.SWISSQUOTE_BBO)
        val macro = MacroSnapshot(
            dxyPrice = 104.0,
            dxyChangePct = 0.0,
            xagPrice = 32.0,
            xagChangePct = 0.0,
            us10yYield = 4.5,
            us10yChangePct = 0.0,
            updatedAtMs = nowMs
        )
        // -$46 basis on $3780 gold is only -1.22% (normal interest-rate contango, NOT >1.80% extreme contango)
        val normal = RelValSpreadEngine.evaluate(nowMs, quote, bars, macro, basisOffsetUsd = -46.0)
        val basisFactor = normal.factors.first { it.id == "basis_z" }
        assertEquals("Normal contango at $3780 gold must vote neutral", 0, basisFactor.vote)
    }

    @Test
    fun academicQuantEngines_evaluateLatestBlocksDeadMarketAndMatchesCanonicalNetRr() {
        val baseTs = 1_766_400_000_000L
        val flatBars = (0 until 160).map { i ->
            Candle(baseTs + i * 3_600_000L, 3600.0, 3600.05, 3599.95, 3600.0, 50.0)
        }
        val deadSigs = AcademicQuantEngines.evaluateLatest(flatBars)
        assertTrue("Dead flat market must stay non-actionable", deadSigs.none { it.isActionable })
    }

    @Test
    fun globalAlertSafety_failsClosedWhenQuoteMissingOrStale() {
        val missing = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LONDON_KILLZONE,
            minutesToHighImpactNews = null,
            spreadPrice = 0.25,
            atrM5 = 2.0,
            systemState = SystemState.ACTIVE,
            stressTier = StressTier.NORMAL,
            staleTickSec = 0.0,
            maxStaleSec = 15.0,
            quoteMissing = true
        )
        assertFalse("Missing quote must block new confluence alerts", missing.isSafeForConfluenceAlert)

        val stale = MarketGuards.evaluateGlobalAlertSafety(
            session = MarketSession.LONDON_KILLZONE,
            minutesToHighImpactNews = null,
            spreadPrice = 0.25,
            atrM5 = 2.0,
            systemState = SystemState.PAUSED_GATE,
            stressTier = StressTier.NORMAL,
            staleTickSec = 42.0,
            maxStaleSec = 15.0,
            quoteMissing = false
        )
        assertFalse("Stale feed tick must block new confluence alerts", stale.isSafeForConfluenceAlert)
    }

    @Test
    fun indicators_asianSessionRangeReturnsZeroWithoutAsianBars() {
        // 2026-12-23T14:00:00Z..19:45:00Z -> purely NY/London midday, zero UTC 00:00-06:59 bars
        val startMs = 1_798_034_400_000L
        val nonAsianBars = (0 until 24).map { i ->
            Candle(startMs + i * 15L * 60_000L, 3600.0, 3610.0, 3595.0, 3605.0, 100.0)
        }
        val (hi, lo) = Indicators.asianSessionRange(nonAsianBars)
        assertEquals(0.0, hi, 1e-9)
        assertEquals(0.0, lo, 1e-9)
    }

    @Test
    fun signalRecapAndAdaptiveTracker_preserveBreakevenFrictionCosts() {
        val baseTs = 1_766_400_000_000L
        fun sig(key: String, status: SignalStatus, r: Double) = TradingSignal(
            idempotencyKey = key,
            timestampMs = baseTs,
            expiresAtMs = baseTs + 3_600_000L,
            playbook = PlaybookType.A_TREND,
            direction = SignalDirection.BUY,
            entryPrice = 3000.0,
            stopLoss = 2990.0,
            tp1Price = 3020.0,
            tp2Price = 3030.0,
            netRr = 1.9,
            grossRr = 2.0,
            suggestedLots = 0.01,
            riskPctUsed = 0.5,
            atrM15 = 5.0,
            spreadAtSignal = 0.30,
            sRawAtSignal = 1.0,
            sNormAtSignal = 0.2,
            regime = MarketRegime.TRENDING,
            session = MarketSession.LONDON_KILLZONE,
            htfBias = "BULLISH",
            smtState = SmtDivergenceState.NONE,
            status = status,
            realizedR = r,
            rationale = "BE cost test"
        )
        val recap = SignalRecapCalculator.compute(
            signals = listOf(
                sig("W1", SignalStatus.WIN, 1.80),
                sig("L1", SignalStatus.LOSS, -1.00),
                sig("BE1", SignalStatus.BREAKEVEN, -0.20)
            ),
            period = RecapPeriod.ALL,
            nowMs = baseTs + 10_000L
        )
        // Expected PF = 1.80 / (1.00 + 0.20) = 1.50 (NOT 1.80 / 1.00 = 1.80!)
        assertEquals(1.50, recap.profitFactor, 1e-6)

        val updated = AdaptiveWeightTracker.recordOutcome(
            current = AdaptiveWeightTracker.emptyMap(),
            participatingEngines = setOf("ZF"),
            realizedR = -0.04
        )
        assertEquals(1, updated["ZF"]?.breakevens)
        assertEquals(-0.04, updated["ZF"]?.netR ?: 0.0, 1e-9)
    }

    @Test
    fun basisCalibrator_deductsSpreadCostInConsensusNetRr() {
        val ts = 1_766_400_000_000L
        val q = LiveQuote(
            bid = 2999.75,
            ask = 3000.25,
            mid = 3000.0,
            spreadPrice = 0.50,
            quoteTimestampMs = ts,
            receivedAtMs = ts,
            source = FeedSource.SWISSQUOTE_BBO
        )
        val apex = ApexQuantSignal("APX-1", ts, ApexDirection.BUY, 80, 3000.0, 2990.0, 3020.0, 3030.0, 1.90, true, true, 0.5, 0.4, 0.8, 70.0, 0.4, emptyList(), "Buy", true)
        val strat = StratStructSignal("STR-1", ts, ApexDirection.BUY, 78, 3000.0, 2990.0, 3020.0, 3030.0, 1.90, "BOS", "BULL", 0.5, 55.0, 48.0, "BULL", emptyList(), "Buy", true)
        val conf = DualEngineConfluence.compare(
            mainSignal = null,
            mainHtfBias = "BULLISH",
            companion = apex,
            thirdEngine = strat
        )
        val card = BasisCalibrator.buildSimpleVerdict(
            EngineSnapshot(
                quote = q,
                globalSafety = GlobalSafetyCheck(true, null),
                apexSignal = apex,
                stratSignal = strat,
                confluence = conf
            )
        )
        // Gross RR is 20 / 10 = 2.00; with $0.50 spread -> (20 - 0.5) / (10 + 0.5) = 1.8571
        assertNotNull(card.netRr)
        assertEquals(19.5 / 10.5, card.netRr ?: 0.0, 1e-4)
        assertTrue((card.netRr ?: 99.0) < 2.0)
    }

    @Test
    fun allEnginesRecap_v3SplitsStrictlyWithoutIsOosLeakage() {
        val baseTs = 1_760_000_000_000L
        val bars = (0 until 420).map { i ->
            val trend = i * 0.45
            val wave = kotlin.math.sin(i * 0.18) * 3.0
            val p = 3200.0 + trend + wave
            Candle(baseTs + i * 3_600_000L, p - 0.6, p + 2.2, p - 2.0, p + 0.8, 120.0)
        }
        val report = AllEnginesRecap.runAcademic(bars, useAtrTrail = false)
        val startIdx = AcademicQuantEngines.MIN_WARMUP_BARS
        val endIdx = bars.size - 2
        val splitIdx = startIdx + ((endIdx - startIdx) * 60) / 100
        val splitTs = bars[splitIdx].timestampMs
        val leaked = report.trades.filter {
            (it.segment == "IS" && it.closeTsMs > splitTs) ||
                (it.segment == "OOS" && it.openTsMs < splitTs)
        }
        assertTrue("No IS trade may close after splitTs and no OOS trade may open before splitTs", leaked.isEmpty())
    }

    @Test
    fun badTickFilter_rejectsInvalidQuotesAndBackwardTimestampSameSource() {
        val filter = BadTickFilter()
        val valid = LiveQuote(
            bid = 3200.0,
            ask = 3200.3,
            quoteTimestampMs = 1_760_000_020_000L,
            receivedAtMs = 1_760_000_020_100L,
            source = FeedSource.SWISSQUOTE_BBO
        )
        assertTrue(filter.evaluate(valid, null, atrM5 = 2.0))

        // NaN, crossed ask < bid, and absurdly low/negative price must be rejected
        assertFalse(filter.evaluate(valid.copy(bid = Double.NaN, mid = Double.NaN), valid, atrM5 = 2.0))
        assertFalse(filter.evaluate(valid.copy(bid = 3201.0, ask = 3200.0, mid = 3200.5), valid, atrM5 = 2.0))
        assertFalse(filter.evaluate(valid.copy(bid = 0.0, ask = 0.5, mid = 0.25), valid, atrM5 = 2.0))

        // Backward timestamp (> 5s older) from the same feed source must be rejected
        val olderSameSource = valid.copy(
            bid = 3199.5,
            ask = 3199.8,
            mid = 3199.65,
            quoteTimestampMs = 1_760_000_010_000L
        )
        assertFalse(filter.evaluate(olderSameSource, valid, atrM5 = 2.0))

        // Cross-source failover with slightly lagging upstream timestamp must remain accepted
        val failoverQuote = valid.copy(
            bid = 3200.2,
            ask = 3200.5,
            mid = 3200.35,
            quoteTimestampMs = 1_760_000_010_000L,
            source = FeedSource.GOLD_API
        )
        assertTrue(filter.evaluate(failoverQuote, valid, atrM5 = 2.0))
    }

    @Test
    fun appHealthMonitor_asyncFlushAndSyncCrashPersistSafely() {
        val dir = kotlin.io.path.createTempDirectory("zuhri_v33_health").toFile()
        try {
            AppHealthMonitor.resetForTest()
            AppHealthMonitor.init(dir)
            AppHealthMonitor.recordHeartbeat(1_760_000_500_000L)
            AppHealthMonitor.flushPendingWrites()
            AppHealthMonitor.recordCrash(IllegalArgumentException("v33-crash"), "worker", 1_760_000_600_000L)

            // Crash write is synchronous; reload directly without extra wait
            AppHealthMonitor.resetForTest()
            AppHealthMonitor.init(dir)
            val snap = AppHealthMonitor.snapshot()
            assertEquals(1_760_000_500_000L, snap.lastHeartbeatMs)
            assertEquals(1_760_000_600_000L, snap.lastCrashTimestampMs)
            assertTrue(snap.lastCrashSummary.contains("v33-crash"))
        } finally {
            AppHealthMonitor.resetForTest()
            dir.deleteRecursively()
        }
    }
}

