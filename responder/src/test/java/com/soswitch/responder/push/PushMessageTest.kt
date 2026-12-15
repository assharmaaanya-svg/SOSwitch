package com.soswitch.responder.push

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// synthetic payloads only
class PushMessageTest {
    private fun alert(over: Map<String, String> = emptyMap()) = mapOf(
        "schema" to "push/1", "kind" to "incident_alert", "hid" to "h_abc", "iid" to "i_0123",
        "title" to "[TEST] SOSwitch alert", "body" to "[TEST] Synthetic Person may need help.",
        "sentAtMs" to "1797321600000", "reason" to "opened",
    ) + over

    @Test fun incidentAlertParses() {
        val m = PushMessage.parse(alert())
        assertEquals(PushMessage.IncidentAlert("h_abc", "i_0123", "opened", "[TEST] SOSwitch alert",
            "[TEST] Synthetic Person may need help.", 1797321600000L), m)
    }

    @Test fun everyMalformedFieldIsUnreadableNotGuessed() {
        val bad = listOf(
            alert(mapOf("schema" to "push/2")), alert() - "kind", alert(mapOf("kind" to "fall_detected")),
            alert(mapOf("hid" to "../other")), alert() - "iid", alert(mapOf("iid" to "a b")),
            alert(mapOf("title" to "")), alert(mapOf("body" to "x".repeat(301))),
            alert(mapOf("sentAtMs" to "soon")), alert(mapOf("sentAtMs" to "-5")),
            alert(mapOf("kind" to "e3_trial")),
        )
        for (b in bad) assertTrue("$b", PushMessage.parse(b) is PushMessage.Unreadable)
    }

    @Test fun messageIdIsCarriedWhenPresentAndCheckedWhenMalformed() {
        val m = PushMessage.parse(alert(mapOf("mid" to "m_0123abcd"))) as PushMessage.IncidentAlert
        assertEquals("m_0123abcd", m.messageId)
        assertEquals(null, (PushMessage.parse(alert()) as PushMessage.IncidentAlert).messageId)
        assertTrue(PushMessage.parse(alert(mapOf("mid" to "m 1"))) is PushMessage.Unreadable)
    }

    @Test fun otherKindsParse() {
        assertTrue(PushMessage.parse(alert(mapOf("kind" to "incident_update"))) is PushMessage.IncidentUpdate)
        assertTrue(PushMessage.parse(alert(mapOf("kind" to "coverage")) - "iid") is PushMessage.Info)
        val t = PushMessage.parse(alert(mapOf("kind" to "e3_trial", "trialId" to "e3r1-001")) - "iid")
        assertEquals("e3r1-001", (t as PushMessage.DeliveryTest).trialId)
    }

    @Test fun everyMessageProducesAVisibleNotificationIncludingUnreadableOnes() {
        val unreadable = NotificationPlan.forMessage(PushMessage.parse(mapOf("schema" to "push/9")))
        assertEquals(NotificationPlan.CHANNEL_ALERTS, unreadable.channel)
        assertTrue(unreadable.isAlert)
        assertTrue(unreadable.body.isNotBlank())
    }

    @Test fun alertsAndTestsUseTheAlertChannelUpdatesDoNot() {
        assertEquals(NotificationPlan.CHANNEL_ALERTS, NotificationPlan.forMessage(PushMessage.parse(alert())).channel)
        val trial = PushMessage.parse(alert(mapOf("kind" to "e3_trial", "trialId" to "t-1")) - "iid")
        assertEquals("a delivery test must look like a real alert", NotificationPlan.CHANNEL_ALERTS, NotificationPlan.forMessage(trial).channel)
        val upd = NotificationPlan.forMessage(PushMessage.parse(alert(mapOf("kind" to "incident_update"))))
        assertEquals(NotificationPlan.CHANNEL_UPDATES, upd.channel)
        assertFalse(upd.isAlert)
    }

    @Test fun anUpdateReplacesItsAlertRatherThanStacking() {
        val a = NotificationPlan.forMessage(PushMessage.parse(alert()))
        val u = NotificationPlan.forMessage(PushMessage.parse(alert(mapOf("kind" to "incident_update"))))
        assertEquals(a.notificationId, u.notificationId)
        assertNotEquals(a.notificationId, NotificationPlan.forMessage(PushMessage.parse(alert(mapOf("iid" to "i_other")))).notificationId)
        assertTrue(NotificationPlan.idFor("anything") >= 0)
    }
}
