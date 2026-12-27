package app.pdfreader.ai

import org.junit.Assert.assertEquals
import org.junit.Test

class QuotaClassificationTest {
    private fun body(quotaId: String, extra: String = "") =
        """{"error":{"code":429,"message":"You exceeded your current quota. $extra","status":"RESOURCE_EXHAUSTED","details":[{"violations":[{"quotaId":"$quotaId"}]}]}}"""

    @Test
    fun perMinuteLimitIsARateLimitEvenIfTheWordDailyAppears() {
        val f = classifyError(429, body("GenerateRequestsPerMinutePerProjectPerModel-FreeTier", "See the daily and monthly docs."))
        assertEquals(FailKind.RATE_LIMIT, f.kind)
    }

    @Test
    fun perDayLimitIsADailyQuota() {
        val f = classifyError(429, body("GenerateRequestsPerDayPerProjectPerModel-FreeTier"))
        assertEquals(FailKind.DAILY_QUOTA, f.kind)
    }

    @Test
    fun quotaInfoKeepsTheFactsThatMatter() {
        val b = """{"error":{"code":429,"message":"You exceeded your current quota. * Quota exceeded for metric: x, limit: 0, model: m","details":[{"violations":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier"}]},{"retryDelay":"33s"}]}}"""
        val info = quotaInfo(b)
        assertEquals(true, info.contains("quotaId=GenerateRequestsPerDayPerProjectPerModel-FreeTier"))
        assertEquals(true, info.contains("limit=0"))
        assertEquals(true, info.contains("retry=33s"))
        assertEquals(true, classifyError(429, b).detail.startsWith("[quotaId="))
    }

    @Test
    fun secondRequestOnlyForHeaderProblems() {
        assertEquals(false, shouldRetryWithQueryKey(429, "{}"))
        assertEquals(false, shouldRetryWithQueryKey(503, "{}"))
        assertEquals(false, shouldRetryWithQueryKey(400, "{}"))
        assertEquals(true, shouldRetryWithQueryKey(403, "{}"))
        assertEquals(true, shouldRetryWithQueryKey(200, "<html><body>blocked</body></html>"))
    }
}
