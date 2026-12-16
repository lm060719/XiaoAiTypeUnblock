package io.mo.xatype.compat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdaptationStatusTest {
    @Test fun repairRequestsAreSingleUseAndCancellable() {
        val first = RepairRequest.create()
        val second = RepairRequest.create()
        assertFalse(RepairRequest.claim(first))
        assertTrue(RepairRequest.claim(second))
        assertFalse(RepairRequest.claim(second))
        val third = RepairRequest.create()
        RepairRequest.cancel()
        assertFalse(RepairRequest.claim(third))
    }

    @Test fun requestsOnlyForAnOutdatedReport() {
        val current = "203:1234:5678"
        for (old in listOf(null, "", "200:0", "200:-1:0", "204:1:1", current)) {
            assertFalse(RepairRequest.outdated(old, current))
        }
        assertTrue(RepairRequest.outdated("199:0:0", current))
        assertTrue(RepairRequest.outdated("203:1234:5600", current))
    }

    @Test fun staleUnavailableApkExplainsBothBuilds() {
        val message = AdaptationStatus.pendingMessage("输入法", "196:0:0", 199)
        assertTrue(message.contains("196") && message.contains("199") && message.contains("LSPosed"))
    }

    @Test fun ordinaryUpdatesDoNotClaimAnInaccessibleApk() {
        for (stamp in listOf(null, "", "196:123:456", "199:123:456", "199:0:0")) {
            val message = AdaptationStatus.pendingMessage("剪贴板", stamp, 199)
            assertTrue(message.contains("剪贴板"))
            assertFalse(message.contains("无法访问"))
        }
    }
}
