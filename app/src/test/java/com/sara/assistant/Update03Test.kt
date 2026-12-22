package com.sara.assistant

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class Update03Test {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1_800_000_000_000L
    private lateinit var dir: File
    private lateinit var m: MemoryManager

    private fun repo() = SqlMemoryRepo(testDb(File(dir, "m.db")), File(dir, "m.db"))
    private fun open() = MemoryManager(repo(), { now }, dir = dir)

    @Before fun setUp() {
        dir = tmp.newFolder("files")
        m = open()
        assertTrue(m.migrateLegacyMemories() is MemoryResult.Ok)
    }

    private fun save(text: String, category: MemoryCategory = MemoryCategory.PERSONAL_FACTS, project: String = ""): MemoryRecord {
        val r = m.rememberMemory(MemoryRequest(text, category, projectId = project, source = MemorySource.USER_MANUAL))
        assertTrue("save: $r", r is MemoryResult.Ok)
        return (r as MemoryResult.Ok).value
    }
    private fun recall(q: String) = (m.recallMemories(q) as MemoryResult.Ok).value

    @Test fun databaseSurvivesReopenAndIsHealthy() {
        val r = save("User ka sheher Lahore hai")
        assertEquals("User ka sheher Lahore hai", open().get(r.id)?.content)
        assertEquals("", repo().integrity())
    }

    @Test fun urduRomanAndEnglishFindTheSameFact() {
        val tea = save("مجھے گرین ٹی پسند ہے", MemoryCategory.USER_PREFERENCES)
        save("I like black coffee at night", MemoryCategory.USER_PREFERENCES)
        save("Meri gari safed hai")
        for (q in listOf("mujhe kaunsi chai pasand hai?", "Which tea do I like?", "میں کون سی چائے پسند کرتا ہوں؟"))
            assertEquals(q, tea.id, recall(q).firstOrNull()?.id)
    }

    @Test fun unknownNamesMatchAcrossScripts() {
        val r = save("میرا شہر لاہور ہے")
        assertEquals(r.id, recall("lahore").firstOrNull()?.id)
    }

    @Test fun contradictionWaitsForUserAndKeepsHistory() {
        val old = save("My favourite editor is Acode")
        val res = m.rememberMemory(MemoryRequest("My favourite editor is Spck"))
        assertTrue("$res", res is MemoryResult.NeedsConfirmation)
        assertEquals("My favourite editor is Acode", m.get(old.id)!!.content)
        val again = open()
        assertEquals(1, again.pending().size)
        assertTrue(again.confirm(again.pending()[0].id) is MemoryResult.Ok)
        assertEquals("My favourite editor is Spck", again.get(old.id)!!.content)
        assertEquals("My favourite editor is Acode", again.store.history(old.id)[0].second)
        assertTrue(again.pending().isEmpty())
    }

    @Test fun rejectedAndExpiredRequestsNeverRun() {
        val a = save("alpha stays here")
        val b = save("bravo also stays")
        m.deleteMemory(a.id)
        m.deleteMemory(b.id)
        val first = m.pending()[0].id
        assertTrue(m.reject(first))
        assertTrue(open().confirm(first) is MemoryResult.Error)
        val second = m.pending()[0].id
        now += PendingAction.TTL + 1
        assertTrue(open().confirm(second) is MemoryResult.Error)
        assertEquals(2, m.store.count())
    }

    private fun jsonData(): String {
        val json = MemoryManager(MemoryStore(dir), { now })
        json.migrateLegacyMemories()
        json.rememberMemory(MemoryRequest("alpha from update two", source = MemorySource.USER_MANUAL))
        json.rememberMemory(MemoryRequest("bravo from update two", source = MemorySource.USER_MANUAL))
        return File(dir, MemoryStore.FILE).readText()
    }

    @Test fun jsonImportIsVerifiedIdempotentAndKeepsOriginal() {
        dir = tmp.newFolder("old")
        val original = jsonData()
        val r = repo()
        assertEquals(2, r.importJson(dir))
        assertEquals(0, r.importJson(dir))
        assertEquals(2, r.count())
        assertEquals(1, r.migration)
        assertEquals(original, File(dir, PREMIGRATION).readText())
        assertEquals(original, File(dir, "aira_premigration/" + MemoryStore.FILE).readText())
    }

    @Test fun interruptedImportRollsBackAndCanRetry() {
        dir = tmp.newFolder("broken")
        val original = jsonData()
        val r = repo()
        assertTrue(runCatching { r.importJson(dir) { throw java.io.IOException("power cut") } }.isFailure)
        assertEquals(0, r.count())
        assertEquals(original, File(dir, MemoryStore.FILE).readText())
        assertEquals(2, r.importJson(dir))
    }

    @Test fun recordsWrittenDuringDatabaseOutageAreMerged() {
        dir = tmp.newFolder("late")
        val r = repo()
        r.importJson(dir)
        jsonData()
        assertEquals(2, r.importJson(dir))
        assertEquals(2, r.count())
    }

    @Test fun entitiesProjectsAndTimelineLink() {
        val a = save("Mera bhai Hamza Karachi mein rehta hai", MemoryCategory.RELATIONSHIP_CONTEXT)
        val b = save("My brother Hamza likes cricket", MemoryCategory.RELATIONSHIP_CONTEXT)
        assertTrue(m.related(a.id).any { it.id == b.id })
        val c = save("Release is due 2027-03-15", MemoryCategory.IMPORTANT_DATES, "ULTRON")
        assertEquals(c.id, m.timeline(project = "ultron").single().id)
        assertEquals(c.id, m.timeline().first().id)
        assertTrue(MemoryTools(m, clock = { now }).run("memory_project_history", JSONObject().put("project", "ULTRON"), true).contains("Release"))
    }

    @Test fun archiveHidesAndRestoreBrings() {
        val r = save("old parking spot is level two")
        m.archiveMemory(r.id, true)
        assertTrue(recall("parking spot").isEmpty())
        m.archiveMemory(r.id, false)
        assertEquals(r.id, recall("parking spot").first().id)
    }

    @Test fun deleteRemovesIndexAndHistory() {
        val r = save("zebra fact to remove")
        m.deleteMemory(r.id, true)
        assertTrue(m.store.candidates(MemoryText.terms("zebra"), MemoryFilter(), now).isEmpty())
        assertTrue(m.store.history(r.id).isEmpty())
    }

    @Test fun autoCaptureUpdatesOneRecordAndRespectsUserEdit() {
        m.upsertAuto("project:shop", "Project shop: home page", MemoryCategory.PROJECT_CONTEXT, "shop")
        m.upsertAuto("project:shop", "Project shop: cart added", MemoryCategory.PROJECT_CONTEXT, "shop")
        assertEquals(1, m.store.count())
        val r = m.store.all().single()
        assertFalse(r.confirmed)
        m.updateMemory(r.id, MemoryPatch(content = "Project shop is paused"), true)
        m.upsertAuto("project:shop", "Project shop: more", MemoryCategory.PROJECT_CONTEXT, "shop")
        assertEquals("Project shop is paused", m.get(r.id)!!.content)
    }

    private val chat = listOf("u" to "My goal is to finish the memory engine this month", "s" to "You should also buy a laptop",
        "u" to "We decided the database stays on the phone")

    @Test fun aiSummaryStaysUnconfirmedDropsInventionsAndRunsOnce() {
        var calls = 0
        val engine = MemoryIntelligence(m) { _, _ ->
            calls++
            """{"summary":"User wants the memory engine finished and data kept on the phone.","items":[
              {"type":"goal","text":"Finish the memory engine this month","by":"user","certain":true,"importance":4},
              {"type":"fact","text":"Should buy a laptop","by":"assistant","certain":true},
              {"type":"fact","text":"Owns three horses","by":"user","certain":true},
              {"type":"fact","text":"Maybe the database moves","by":"user","certain":false}]}"""
        }
        val out = engine.process("s1", chat)
        assertTrue(out.usedAi)
        assertEquals(1, out.saved)
        assertTrue(engine.process("s1", chat).skipped)
        assertEquals(1, calls)
        val all = m.store.all()
        assertEquals(2, all.size)
        assertTrue(all.none { it.confirmed })
        assertTrue(all.any { it.content.startsWith("User wants") })
    }

    @Test fun localSummaryWhenAiUnavailable() {
        val out = MemoryIntelligence(m) { _, _ -> null }.process("s2", chat)
        assertFalse(out.usedAi)
        assertEquals(MemoryCategory.CONVERSATION_SUMMARIES, m.store.all().single().category)
    }

    @Test fun secretsNeverReachSummarizer() {
        assertFalse(MemoryIntelligence.transcript(listOf("u" to "my password is hunter2222")).contains("hunter"))
    }

    @Test fun exportIsEncryptedAndRestores() {
        save("alpha memory")
        val data = MemoryCrypto.encrypt(m.exportJson(), "correct horse")
        assertFalse(String(data, Charsets.ISO_8859_1).contains("alpha"))
        assertTrue(runCatching { MemoryCrypto.decrypt(data, "wrong horse!") }.isFailure)
        m.clearAllMemories(true)
        assertEquals(1, (m.importBackup(MemoryCrypto.decrypt(data, "correct horse")) as MemoryResult.Ok).value)
    }

    @Test fun toolsReportTruthfully() {
        val t = MemoryTools(m, clock = { now })
        assertTrue(t.run("memory_import", JSONObject(), true).startsWith("NAHI"))
        assertTrue(t.run("memory_export", JSONObject(), true).startsWith("NAHI"))
        assertTrue(t.run("memory_archive", JSONObject().put("id", "nope"), true).startsWith("NAHI"))
        assertTrue(t.run("memory_health", JSONObject(), true).startsWith("total 0"))
        assertTrue(MemoryTools.NAMES.all { t.run(it, JSONObject(), true) != "unknown memory tool" })
    }

    @Test fun tenThousandRecordsStayPagedAndSearchable() {
        val many = (0 until 10_000).map {
            MemoryRecord(id = "bulk$it", category = MemoryCategory.PERSONAL_FACTS, content = "synthetic item$it group${it % 100}",
                createdAt = now - it, updatedAt = now - it, source = MemorySource.LEGACY)
        }
        m.store.apply(many)
        val needle = save("unique pineapple marker")
        val start = System.currentTimeMillis()
        val page = (m.listMemories(page = 3, pageSize = 20) as MemoryResult.Ok).value
        assertEquals(20, page.items.size)
        assertEquals(10_001, page.total)
        assertEquals(needle.id, recall("pineapple").first().id)
        assertTrue(System.currentTimeMillis() - start < 8_000)
    }

    @Test fun moodChangesDecaysAndRespectsMode() {
        var t = 0L
        val e = AiraEmotionEngine(null) { t }
        assertEquals(Emotion.CONCERNED, e.updateFromConversation("aaj main bohat pareshan hoon").emotion)
        t += 24 * 3_600_000L
        assertEquals(Emotion.WARM, e.current().emotion)
        assertEquals(Emotion.PROUD, e.updateFromConversation("میں پاس ہو گیا").emotion)
        e.setCompanionMode(false)
        assertEquals(Emotion.CALM, e.current().emotion)
        assertEquals(Emotion.FOCUSED, e.set(Emotion.AFFECTIONATE, 1.0, "x").emotion)
        assertTrue(e.current().intensity <= 0.6)
    }

    @Test fun moodPersistsAndCannotOverrideConfirmation() {
        val f = File(dir, "mood.json")
        AiraEmotionEngine(f) { 0L }.set(Emotion.PLAYFUL, 0.8, "t")
        assertEquals(Emotion.PLAYFUL, AiraEmotionEngine(f) { 1L }.current().emotion)
        val r = save("keep this")
        assertTrue(m.deleteMemory(r.id) is MemoryResult.NeedsConfirmation)
    }
}
