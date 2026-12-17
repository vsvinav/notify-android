package app.notify.android.controller

import app.notify.android.remote.AnswerDraft
import app.notify.android.remote.RequestInbox
import app.notify.android.remote.ReplyDecision
import app.notify.android.remote.RemoteStatus
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class SnapshotsTest {
    @Test fun immediateSteeringRequiresBothStrictBooleanAdvertisements() {
        val wire = JSONObject("""{"connected":true,"sessions":[{"id":"s","name":"Build","project":"","agent":"copilot","state":"working","connected":true,"ticket":"t","capabilities":{"steering":true,"subagentChat":true,"subagentStop":true}}],"detail":{"sessionID":"s","ticket":"t","activity":[],"controls":[]}}""")
        val capability = wire.getJSONArray("sessions").getJSONObject(0).getJSONObject("capabilities")
        fun state() = WorkspaceState(sessionID = "s").receive(Snapshots.workspace(wire), 100).edit("hello")
        for (native in listOf(null, false, true)) for (helper in listOf(null, false, true)) {
            if (native == null) capability.remove("steeringImmediate") else capability.put("steeringImmediate", native)
            if (helper == null) wire.remove("steeringImmediateControl") else wire.put("steeringImmediateControl", helper)
            assertEquals("native=$native helper=$helper", native == true && helper == true, state().unavailable("send", 101) == null)
            assertEquals("queue", state().prepare("queue", 101).action)
        }
        for (bad in listOf("true", 1, JSONObject.NULL)) {
            capability.put("steeringImmediate", bad)
            assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(wire) }
            capability.put("steeringImmediate", true)
            wire.put("steeringImmediateControl", bad)
            assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(wire) }
            wire.put("steeringImmediateControl", true)
        }
    }

    @Test fun sessionAppearanceRejectsNonIntegerRgbRatherThanCoercingOrIgnoringIt() {
        val wire = JSONObject("""{"connected":true,"sessionActionsControl":true,"sessions":[{"id":"s","name":"Saved","project":"","agent":"claude","state":"idle","connected":false,"ticket":"t","capabilities":{"steering":false,"subagentChat":false,"subagentStop":false},"sessionActions":{"ticket":"m","sourceID":"original","group":"saved","rgb":"123","overridden":true,"colors":[{"name":"Sky","rgb":10930431}],"editable":true,"removable":true,"resumable":true,"resumeStatus":"available","resumeDetail":""}}]}""")
        for (bad in listOf("123", true, -1, 0x1000000, 12.5, JSONObject.NULL)) {
            wire.getJSONArray("sessions").getJSONObject(0).getJSONObject("sessionActions").put("rgb", bad)
            assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(wire) }
        }
        val row = wire.getJSONArray("sessions").getJSONObject(0)
        row.getJSONObject("sessionActions").put("rgb", 123)
        wire.remove("sessionActionsControl")
        val legacyHelper = Snapshots.workspace(wire).sessions.single().sessionActions!!
        assertEquals(123, legacyHelper.rgb)
        assertFalse(legacyHelper.supported)
        wire.put("sessionActionsControl", true)
        assertTrue(Snapshots.workspace(wire).sessions.single().sessionActions!!.supported)
        val actions = row.getJSONObject("sessionActions")
        for (invalid in listOf(1, true, "", "x".repeat(257))) {
            actions.put("resumeAuthority", JSONObject().put("epoch", invalid).put("retired", 0))
            assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(wire) }
        }
        for (invalid in listOf("1", true, -1, 1.5, 9_007_199_254_740_992L, JSONObject.NULL)) {
            actions.put("resumeAuthority", JSONObject().put("epoch", "source-epoch").put("retired", invalid))
            assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(wire) }
        }
        actions.put("resumeAuthority", JSONObject().put("epoch", "source-epoch").put("retired", 9_007_199_254_740_991L))
        assertEquals(ResumeAuthority("source-epoch", 9_007_199_254_740_991L),
            Snapshots.workspace(wire).sessions.single().sessionActions!!.resumeAuthority)
        actions.remove("resumeAuthority")
        assertNull(Snapshots.workspace(wire).sessions.single().sessionActions!!.resumeAuthority)
        row.remove("sessionActions")
        assertNull(Snapshots.workspace(wire).sessions.single().sessionActions)
    }
    @Test fun liveManagementCatalogNeedsBothHelperAndNativeSupport() {
        val wire = JSONObject("""{"connected":true,"sessions":[{"id":"s","name":"Build","project":"","agent":"copilot","state":"working","connected":true,"ticket":"t","managementTicket":"m","subagentTypes":["reviewer"],"subagentModels":[],"capabilities":{"steering":true,"subagentChat":true,"subagentStop":true,"subagentCreate":true,"subagentRemove":true,"subagentCleanup":true}}]}""")
        assertFalse(Snapshots.workspace(wire).sessions.single().capabilities.subagentCreate)
        wire.put("subagentManagementControl", true)
        val parsed = Snapshots.workspace(wire).sessions.single()
        assertTrue(parsed.capabilities.subagentCreate)
        assertTrue(parsed.capabilities.subagentRemove)
        assertTrue(parsed.capabilities.subagentCleanup)
        assertEquals(listOf("reviewer"), parsed.subagentTypes)
        assertEquals(emptyList<String>(), parsed.subagentModels)
        val row = wire.getJSONArray("sessions").getJSONObject(0)
        row.put("subagentTypes", org.json.JSONArray(listOf("reviewer", "reviewer")))
        assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(wire) }
        row.put("subagentTypes", org.json.JSONArray(listOf("reviewer")))
        row.put("subagentModels", org.json.JSONArray(listOf("😀".repeat(101))))
        assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(wire) }
    }
    @Test fun policySnapshotIsOptionalButNeverInventsOffOrAcceptsMalformedSupport() {
        val wire = JSONObject("""{"connected":true,"sessions":[{"id":"s","name":"Build","project":"","agent":"copilot","state":"working","connected":true,"ticket":"t","capabilities":{"steering":false,"subagentChat":false,"subagentStop":false}}]}""")
        assertNull(Snapshots.workspace(wire).sessions.single().dangerousAutoYes)
        val row = wire.getJSONArray("sessions").getJSONObject(0)
        row.getJSONObject("capabilities").put("dangerousAutoYes", true)
        assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(wire) }
        row.put("dangerousAutoYes", JSONObject("""{"ticket":"p","revision":1,"enabled":true,"normalEnabled":false}"""))
        assertTrue(Snapshots.workspace(wire).sessions.single().dangerousAutoYes!!.enabled)
        assertFalse("Old helpers must not advertise a control they cannot dispatch",
            Snapshots.workspace(wire).sessions.single().capabilities.dangerousAutoYes)
        wire.put("dangerousAutoYesControl", true)
        assertFalse(Snapshots.workspace(wire).sessions.single().capabilities.dangerousAutoYes)
        wire.put("dangerousAutoYesOffEpoch", true)
        assertFalse("Legacy native policy cannot enable without bounded Off authority",
            Snapshots.workspace(wire).sessions.single().capabilities.dangerousAutoYes)
        row.getJSONObject("dangerousAutoYes").put("offTicket", "off-epoch-1")
        assertFalse(Snapshots.workspace(wire).sessions.single().capabilities.dangerousAutoYes)
        row.getJSONObject("dangerousAutoYes").put("offTicket", "00000000-0000-8000-8000-000000000001")
        assertTrue(Snapshots.workspace(wire).sessions.single().capabilities.dangerousAutoYes)
        row.getJSONObject("dangerousAutoYes").put("enabled", "false")
        assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(wire) }
    }

    @Test fun workspaceRetainsReportedHierarchyAndCountsButRejectsMalformedParentClaims() {
        val value = JSONObject("""{"connected":true,"sessions":[{"id":"s","name":"Build","project":"Notify","agent":"copilot","state":"working","connected":true,"ticket":"t","runningCount":4,"idleCount":2,"capabilities":{"steering":true,"subagentChat":true,"subagentStop":true}}],"detail":{"sessionID":"s","ticket":"t","team":{"agents":[{"id":"a","name":"Review","status":"running","task":"Check changes","model":"reported-model","parentKnown":true}],"runningCount":4,"idleCount":2,"truncated":true},"activity":[],"controls":[],"truncated":true}}""")
        val snapshot = Snapshots.workspace(value)
        assertEquals(4, snapshot.sessions.single().runningCount)
        assertEquals("Check changes", snapshot.detail!!.agents.single().task)
        assertEquals("reported-model", snapshot.detail!!.agents.single().model)
        assertTrue(snapshot.detail!!.agents.single().parentKnown)
        val agent = value.getJSONObject("detail").getJSONObject("team").getJSONArray("agents").getJSONObject(0)
        agent.put("parentAgentID", "a")
        assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(value) }
        agent.put("parentAgentID", "other").put("parentKnown", false)
        assertThrows(IllegalArgumentException::class.java) { Snapshots.workspace(value) }
    }

    private val wire = """{"connected":true,"requests":[{"ticket":"t","sessionID":"s","sessionName":"Build","fields":[{"label":"Command","value":"echo 'literal'","presentation":"code"}],"request":{"id":"r","kind":"question","title":"Where?","questions":[{"id":"q","text":"Destination","multiple":false,"allowFreeform":true,"options":[{"label":"First"}]}]}}]}"""

    @Test fun productionSnapshotUpdateKeepsFreshInboxLiveBetweenClockTicks() {
        val state = ControllerState(status = RemoteStatus("connected", "Encrypted channel connected."),
            foreground = true, now = 1000)
        val updated = state.receiveRequests(Snapshots.requests(JSONObject(wire)), 1100)
        assertTrue("A new live snapshot must not await the next clock tick", updated.live)
        assertEquals(1100L, updated.now)
        assertTrue(updated.inbox.isLive(updated.now))
        assertEquals(state.status, updated.status)
    }

    @Test fun productionSnapshotUpdateRetainsFutureAndExpiryReplyGuards() {
        val updated = ControllerState(status = RemoteStatus("connected", ""), foreground = true, now = 1000)
            .receiveRequests(Snapshots.requests(JSONObject(wire)), 1100)
        assertTrue(updated.copy(now = 11099).live)
        for (now in listOf(1099L, 11100L)) {
            val unavailable = updated.copy(now = now)
            assertFalse(unavailable.live)
            assertThrows(IllegalStateException::class.java) {
                unavailable.inbox.prepare("t", ReplyDecision.Deny, unavailable.now)
            }
        }
    }

    @Test fun productionSnapshotUpdateDoesNotOverrideDisconnectedOrBackgroundState() {
        val snapshot = Snapshots.requests(JSONObject(wire))
        val connected = ControllerState(status = RemoteStatus("connected", ""), foreground = true, now = 1000)
            .receiveRequests(snapshot, 1100)
        val unavailable = connected.receiveRequests(snapshot.copy(connected = false), 1200)
        assertFalse(unavailable.live)
        assertFalse(unavailable.inbox.connected)
        assertEquals(connected.status, unavailable.status)
        assertThrows(IllegalStateException::class.java) {
            unavailable.inbox.prepare("t", ReplyDecision.Deny, unavailable.now)
        }
        assertFalse(connected.copy(foreground = false).receiveRequests(snapshot, 1300).live)
        assertFalse(connected.copy(status = RemoteStatus("connecting", "")).receiveRequests(snapshot, 1300).live)
    }

    @Test fun productionWorkspaceUpdateKeepsFreshControlsAndReviewBetweenClockTicks() {
        val snapshot = WorkspaceSnapshot(true,
            listOf(Session("s", "Build", "Notify", "copilot", "working", true, "t", Capabilities(true, true, true))),
            SessionDetail("s", "t", emptyList(), emptyList(), emptyList()))
        val review = ControlCommand("control", "s", "t", "stop", "", "")
        val state = ControllerState(now = 1100, workspace = WorkspaceState(sessionID = "s"), controlReview = review)
        val updated = state.receiveWorkspace(snapshot, 1200)
        assertNull("A fresh workspace must not await the next clock tick", updated.workspace.unavailable("stop", updated.now))
        assertEquals(1200L, updated.now)
        assertEquals(review, updated.controlReview)
        for (now in listOf(1199L, 11200L)) {
            assertNotNull(updated.workspace.unavailable("stop", now))
            assertThrows(IllegalStateException::class.java) { updated.workspace.prepare("stop", now) }
        }
        val offline = updated.receiveWorkspace(snapshot.copy(connected = false), 1300)
        assertNotNull(offline.workspace.unavailable("stop", offline.now))
        assertNull(offline.controlReview)
        val replaced = snapshot.copy(sessions = snapshot.sessions.map { it.copy(ticket = "replacement") })
        assertNull(updated.receiveWorkspace(replaced, 1300).controlReview)
        val unsupported = snapshot.copy(sessions = snapshot.sessions.map {
            it.copy(capabilities = Capabilities(false, false, false))
        })
        assertNull(updated.receiveWorkspace(unsupported, 1300).controlReview)
    }

    @Test fun actualRequestWireKeepsExactEvidenceAndRepliesAcrossMemberReordering() {
        val snapshot = Snapshots.requests(JSONObject(wire))
        val inbox = RequestInbox().receive(0, snapshot.connected, snapshot.requests, 100)
            .edit("t", "q", AnswerDraft(custom = "  exact\nreply "))
        val reordered = JSONObject(wire).apply { put("connected", remove("connected")) }
        val parsed = Snapshots.requests(reordered)
        val refreshed = inbox.receive(0, parsed.connected, parsed.requests, 200)
        assertSame(inbox.cards.single(), refreshed.cards.single())
        assertEquals("echo 'literal'", refreshed.cards.single().request.fields.single().value)
        val payload = Snapshots.reply(refreshed.prepare("t", ReplyDecision.Answer, 201).command)
        assertEquals("  exact\nreply ", payload.getJSONObject("answers").getJSONArray("q").getString(0))
        assertFalse(payload.has("id"))
    }
    @Test fun malformedAndAmbiguousAuthorityFieldsFailClosed() {
        val value = JSONObject(wire)
        value.put("connected", "true")
        assertThrows(IllegalArgumentException::class.java) { Snapshots.requests(value) }
        value.put("connected", true)
        val requests = value.getJSONArray("requests")
        requests.put(requests.getJSONObject(0))
        assertThrows(IllegalArgumentException::class.java) { Snapshots.requests(value) }
    }
    @Test fun requestCategoryParsesKnownValuesAndFallsBackToApproval() {
        fun category(raw: String?): String {
            val value = JSONObject(wire)
            raw?.let { value.getJSONArray("requests").getJSONObject(0).put("category", it) }
            return Snapshots.requests(value).requests.single().category
        }
        for (known in listOf("approval", "urgent", "digest", "info")) assertEquals(known, category(known))
        assertEquals("approval", category(null))
        assertEquals("approval", category("newsletter"))
    }
    @Test fun staleReadDisablesNewRepliesWithoutLosingAnInflightAcknowledgment() {
        val snapshot = Snapshots.requests(JSONObject(wire))
        val prepared = RequestInbox().receive(0, true, snapshot.requests, 100).prepare("t", ReplyDecision.Deny, 101)
        val stale = prepared.inbox.copy(connected = false)
        assertFalse(stale.isLive(102))
        assertTrue(stale.acknowledge(0, prepared.command.id).visibleCards.isEmpty())
    }
    @Test fun workspaceDetailForAnotherTicketNeverBecomesSelectedConversation() {
        val snapshot = Snapshots.workspace(JSONObject("""{"connected":true,"sessions":[{"id":"s","name":"Build","project":"Notify","agent":"copilot","state":"working","connected":true,"ticket":"current","capabilities":{"steering":true,"subagentChat":true,"subagentStop":true}}],"detail":{"sessionID":"s","ticket":"old","team":null,"activity":[],"controls":[],"truncated":false}}"""))
        assertNull(WorkspaceState(snapshot, "s", receivedAt = 100).detail)
    }
    private fun panelFeed() = JSONObject("""{"available":true,"panel":{"version":1,"title":"Paragon Autopilot","updatedAt":"2026-11-18T18:40:00.000Z",
        "copilot":{"connected":true,"busy":true},"tabs":[{"id":"tunnel","label":"Tunnel","badge":2,"sections":[{"title":"Needs you","items":[
        {"id":"t-APA-806","title":"APA-806 · Write chat title","subtitle":"Parked","tone":"warn","url":"https://example.atlassian.net/browse/APA-806",
         "actions":[{"id":"approve:APA-806:main","label":"Approve","style":"primary"},{"id":"status:APA-806","label":"Status"}]}]}]}]}}""")
    @Test fun panelFeedParsesKnownFields() {
        val reply = Snapshots.panel(panelFeed())
        assertTrue(reply.available)
        val feed = reply.feed!!
        assertEquals("Paragon Autopilot", feed.title)
        assertEquals(java.time.Instant.parse("2026-11-18T18:40:00Z").toEpochMilli(), feed.updatedAt)
        assertTrue(feed.connected && feed.busy)
        val item = feed.tabs.single().sections.single().items.single()
        assertEquals(PanelTone.Warn, item.tone)
        assertEquals("https://example.atlassian.net/browse/APA-806", item.url)
        assertEquals(listOf(PanelAction("approve:APA-806:main", "Approve", PanelActionStyle.Primary),
            PanelAction("status:APA-806", "Status", PanelActionStyle.Default)), item.actions)
        assertFalse(Snapshots.panel(JSONObject("""{"available":false,"reason":"Provider offline"}""")).available)
        assertEquals("Provider offline", Snapshots.panel(JSONObject("""{"available":false,"reason":"Provider offline"}""")).reason)
    }
    @Test fun panelDropsInvalidEntriesAndEnforcesLimitsWithoutThrowing() {
        val wire = panelFeed()
        val panel = wire.getJSONObject("panel")
        val tabs = panel.getJSONArray("tabs")
        val items = tabs.getJSONObject(0).getJSONArray("sections").getJSONObject(0).getJSONArray("items")
        val good = items.getJSONObject(0)
        good.put("tone", "purple").put("url", "http://insecure.example").put("subtitle", "s".repeat(281))
        good.getJSONArray("actions").put(JSONObject().put("id", "bad id!").put("label", "Bad"))
            .put(JSONObject().put("id", "ok:1").put("label", "x".repeat(25)))
            .put(JSONObject().put("id", "ok:2").put("label", "Two").put("style", "danger"))
            .put(JSONObject().put("id", "ok:3").put("label", "Three"))
        items.put(JSONObject().put("id", "long").put("title", "t".repeat(141)))
        items.put(JSONObject().put("title", "missing id"))
        items.put("not an object")
        repeat(70) { items.put(JSONObject().put("id", "i$it").put("title", "Item $it")) }
        tabs.put(JSONObject().put("id", "Bad").put("label", "Upper").put("sections", JSONArray()))
        tabs.getJSONObject(0).put("badge", 1000)
        repeat(10) { tabs.put(JSONObject().put("id", "t$it").put("label", "T$it").put("sections", JSONArray())) }
        val feed = Snapshots.panel(wire).feed!!
        assertEquals(5, feed.tabs.size)
        assertFalse(feed.tabs.any { it.id == "Bad" })
        assertNull(feed.tabs[0].badge)
        val parsed = feed.tabs[0].sections.single().items
        assertEquals(60 - 3, parsed.size)
        val first = parsed.first()
        assertEquals(PanelTone.Idle, first.tone)
        assertNull(first.url)
        assertNull(first.subtitle)
        assertEquals(listOf("approve:APA-806:main", "status:APA-806"), first.actions.map { it.id })
        for (bad in listOf("""{"available":true}""", """{"available":true,"panel":[]}""", """{"available":"yes"}""",
            """{"available":true,"panel":{"tabs":"nope","copilot":7}}""")) {
            val reply = Snapshots.panel(JSONObject(bad))
            if (reply.available) assertEquals(emptyList<PanelTab>(), reply.feed!!.tabs) else assertTrue(reply.reason.isNotBlank())
        }
        panel.put("padding", "x".repeat(262_145))
        assertFalse(Snapshots.panel(wire).available)
    }
    @Test fun panelActionRepliesKeepPromptVerbatimAndReportDemo() {
        val action = PanelAction("approve:APA-806:main", "Approve")
        val confirm = Snapshots.panelPreview(action, JSONObject().put("ok", true).put("confirm", "  Approve APA-806\n(main) ")
            .put("label", "Approve APA-806").put("confirmationToken", "P".repeat(43)))!!
        assertEquals("  Approve APA-806\n(main) ", confirm.prompt)
        assertEquals("Approve APA-806", confirm.label)
        assertEquals("P".repeat(43), confirm.confirmationToken)
        val send = Snapshots.panelAction(confirm)
        assertEquals(setOf("actionId", "preview", "confirmationToken"), send.keySet())
        assertEquals(action.id, send.getString("actionId"))
        assertFalse(send.getBoolean("preview"))
        assertEquals(confirm.confirmationToken, send.getString("confirmationToken"))
        assertNull(Snapshots.panelPreview(action, JSONObject().put("ok", true).put("demo", true)))
        assertNull(Snapshots.panelPreview(action, JSONObject().put("ok", true).put("demo", true).put("confirm", "demo")))
        assertThrows(IllegalArgumentException::class.java) { Snapshots.panelPreview(action, JSONObject().put("ok", true)) }
        assertThrows(IllegalArgumentException::class.java) {
            Snapshots.panelPreview(action, JSONObject().put("ok", true).put("confirm", "Unbound prompt"))
        }
        assertThrows(IllegalArgumentException::class.java) { Snapshots.panelPreview(action, JSONObject().put("ok", false).put("error", "stale")) }
        val state = PanelState()
        assertEquals("Sent to Copilot", state.result(Snapshots.panelResult(JSONObject().put("ok", true).put("sent", true))).message)
        assertEquals("Demo mode: nothing sent", state.result(Snapshots.panelResult(JSONObject().put("ok", true).put("demo", true))).message)
        assertEquals("stale", state.result(Snapshots.panelResult(JSONObject().put("ok", false).put("error", "stale"))).message)
    }
    @Test fun unavailablePanelIsReprobedAndHidden() {
        assertEquals(60_000L, panelPollDelay(available = false, visible = false))
        assertEquals(60_000L, panelPollDelay(available = false, visible = true))
        assertEquals(15_000L, panelPollDelay(available = true, visible = true))
        assertNull(panelPollDelay(available = true, visible = false))
        val shown = PanelState().receive(Snapshots.panel(panelFeed()))
        assertTrue(shown.available)
        val hidden = shown.copy(confirm = PanelConfirm(PanelAction("a", "A"), "A", "p", "P".repeat(43)))
            .receive(Snapshots.panel(JSONObject("""{"available":false,"reason":"Provider stopped"}""")))
        assertFalse(hidden.available)
        assertNull(hidden.feed)
        assertNull(hidden.confirm)
    }
    @Test fun panelAgeIsCoarse() {
        assertEquals("Updated just now", panelAge(1_000, 30_000))
        assertEquals("Updated 5 min ago", panelAge(0, 5 * 60_000 + 1))
        assertEquals("Updated 3 h ago", panelAge(0, 3 * 3_600_000L))
        assertEquals("Update time unknown", panelAge(null, 0))
    }

    @Test fun emergencyStopAvailabilityIsOnlyTakenFromAStrictBooleanWithOptionalPersona() {
        val wire = JSONObject("""{"connected":true,"sessions":[{"id":"s","name":"Build","project":"","agent":"copilot","state":"working","connected":true,"ticket":"t","capabilities":{"steering":true,"subagentChat":true,"subagentStop":true}}]}""")
        val session = wire.getJSONArray("sessions").getJSONObject(0)
        fun parsed() = Snapshots.workspace(wire).sessions.single()
        assertFalse(parsed().stoppable)
        assertNull(parsed().persona)
        session.put("stoppable", true).put("persona", "digital-vinav")
        assertTrue(parsed().stoppable)
        assertEquals("digital-vinav", parsed().persona)
        for (bad in listOf("true", 1, JSONObject.NULL, false)) {
            session.put("stoppable", bad)
            assertFalse("stoppable=$bad", parsed().stoppable)
        }
        for (bad in listOf("Digital Vinav", "", 7, JSONObject.NULL)) {
            session.put("persona", bad)
            assertNull("persona=$bad", parsed().persona)
        }
    }
}
