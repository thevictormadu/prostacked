package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CancellationException
import kotlin.test.*

class CoreTest {
    @TempDir lateinit var temp: Path
    private fun draft(kind: DraftKind = DraftKind.INLINE) = ReviewDraft(account = "me", repo = "acme/app", pr = 7, kind = kind,
        anchor = if (kind == DraftKind.INLINE) LineAnchor("head", "a.txt", DiffSide.RIGHT, 2, 3) else null, body = "Please validate input.")
    private val patch = "@@ -1,3 +1,4 @@\n one\n-old\n+new\n+extra\n last"
    @Test fun `draft survives a new store instance and accounts remain isolated`() {
        ReviewStore(temp).save(draft())
        assertEquals("Please validate input.", ReviewStore(temp).list("me", "acme/app", 7).single().body)
        assertTrue(ReviewStore(temp).list("other", "acme/app", 7).isEmpty())
    }
    @Test fun `marking ready remains local and editing resets approval`() {
        val ready = draft().ready(); assertEquals(DraftState.READY, ready.state)
        assertEquals(DraftState.DRAFT, ready.edit("Changed wording").state)
    }
    @Test fun `blank comments cannot become ready`() { assertFailsWith<IllegalArgumentException> { draft().copy(body = " ").ready() } }
    @Test fun `head movement preserves text and requires reanchoring even after editing`() {
        val store = ReviewStore(temp); store.save(draft().ready()); store.invalidate("me", "acme/app", 7, "new-head")
        val stale = store.list("me", "acme/app", 7).single()
        assertEquals(DraftState.NEEDS_RECHECK, stale.state); assertEquals(draft().body, stale.body)
        assertFails { stale.edit("Updated words").ready() }
    }
    @Test fun `published drafts cannot be removed or overwritten`() {
        val store = ReviewStore(temp); val published = draft().copy(state = DraftState.PUBLISHED); store.save(published)
        assertFails { store.remove(published) }; assertFails { store.save(published.edit("Changed")) }
    }
    @Test fun `corrupt draft storage is not silently erased`() {
        val store = ReviewStore(temp); store.save(draft())
        val path = Files.list(temp).use { it.filter { p -> p.toString().endsWith(".json") }.findFirst().get() }
        Files.writeString(path, "invalid JSON")
        assertFails { store.list("me", "acme/app", 7) }; assertEquals("invalid JSON", Files.readString(path))
    }
    @Test fun `multiline added and deleted sides map to their own lines`() {
        val ranges = DiffAnchors.ranges(patch)
        assertEquals(setOf(1,2,3), ranges[DiffSide.LEFT]); assertEquals(setOf(1,2,3,4), ranges[DiffSide.RIGHT])
        DiffAnchors.validate(draft().anchor!!, ChangedFile("a.txt", null, "modified", 2,1,patch))
    }
    @Test fun `new base-side comments are limited to deleted lines`() {
        val file = ChangedFile("a.txt", null, "modified", 1, 1, "@@ -1,3 +1,3 @@\n a\n-b\n+B\n c")
        DiffAnchors.validateNew(LineAnchor("head", "a.txt", DiffSide.LEFT, 2, 2), file)
        DiffAnchors.validateNew(LineAnchor("head", "a.txt", DiffSide.RIGHT, 1, 3), file)
        assertFails { DiffAnchors.validateNew(LineAnchor("head", "a.txt", DiffSide.LEFT, 1, 1), file) }
        assertFails { DiffAnchors.validateNew(LineAnchor("head", "a.txt", DiffSide.LEFT, 2, 3), file) }
        // Threads GitHub already placed on unchanged base lines keep validating.
        DiffAnchors.validate(LineAnchor("head", "a.txt", DiffSide.LEFT, 1, 1), file)
    }
    @Test fun `a multiline range cannot cross separate hunks`() {
        val split = "@@ -1 +1 @@\n-a\n+b\n@@ -2 +2 @@\n-c\n+d"
        assertFails { DiffAnchors.validate(LineAnchor("head", "a.txt", DiffSide.RIGHT,1,2), ChangedFile("a.txt",null,"modified",2,2,split)) }
    }
    @Test fun `comments outside a patch and binary files are refused`() {
        assertFails { DiffAnchors.validate(LineAnchor("head","a.txt",DiffSide.RIGHT,9,10),ChangedFile("a.txt",null,"modified",2,1,patch)) }
        assertFails { DiffAnchors.validate(draft().anchor!!,ChangedFile("a.txt",null,"modified",0,0,null)) }
    }
    @Test fun `jsonl assistant output is parsed without terminal decoration`() {
        val content = "{\"verdict\":\"Needs context\",\"evidence\":[]}"
        val events = "{\"type\":\"session.start\"}\n" + json.toJson(objectOf("type" to "assistant.message", "data" to objectOf("content" to content))).replace("\n", "")
        assertEquals("Needs context", CopilotRunner.parseResult(events).str("verdict"))
    }
    @Test fun `invalid AI output is rejected`() { assertFails { CopilotRunner.parseResult("Sorry, I cannot access the files") } }
    @Test fun `shell characters remain literal subprocess arguments`() {
        val literal = "$(echo unsafe); `whoami` & spaces"
        assertEquals(literal, ProcessRunner().run(temp, listOf("/bin/echo", literal)).checked("echo").trimEnd())
    }
    @Test fun `cancelled operation never launches a process`() {
        val token = Cancellation().apply { cancel() }
        assertFailsWith<CancellationException> { ProcessRunner().run(temp, listOf("nonexistent-program"), cancellation = token) }
    }
}
