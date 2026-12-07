package com.omniai.app

import org.junit.Assert.assertEquals
import org.junit.Test

class AppAccessTest {
    @Test fun runtimeRequestsAreRetriedOnlyWhenAndroidOffersARationale() {
        assertEquals(AccessAction.REQUEST, accessAction(granted = false, requested = false, rationale = false))
        assertEquals(AccessAction.REQUEST, accessAction(granted = false, requested = true, rationale = true))
        assertEquals(AccessAction.SETTINGS, accessAction(granted = false, requested = true, rationale = false))
        assertEquals(AccessAction.NONE, accessAction(granted = true, requested = true, rationale = false))
    }
}
