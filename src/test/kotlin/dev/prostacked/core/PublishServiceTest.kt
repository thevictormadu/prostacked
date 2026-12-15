package dev.prostacked.core

import com.google.gson.JsonObject
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.test.*

class PublishServiceTest {
    @TempDir lateinit var temp: Path
    private fun pr() = PullRequest(7,"Title","","me","feature","main","head","base","open",false,"","NODE","acme/app")
    private fun repo() = Repository(temp,"acme","app")
    private fun draft(kind: DraftKind = DraftKind.INLINE) = ReviewDraft(account="me",repo="acme/app",pr=7,kind=kind,
        anchor=if(kind==DraftKind.INLINE) LineAnchor("head","a.txt",DiffSide.RIGHT,1,2) else null, replyTo=9,body="Review text").ready()
    private inner class Fake : GitHubGateway(temp,ProcessRunner()) {
        var current = pr(); var posts=0; var loseResponse=false; var pending=false; var failReplies=false
        var onPost: () -> Unit = {}
        val comments=mutableListOf<ReviewComment>(); val discussions=mutableListOf<ReviewComment>(); val submitted=mutableListOf<JsonObject>()
        override fun pull(repo:Repository,number:Int)=current
        override fun reviewComments(repo:Repository,number:Int)=comments.toList()
        override fun conversation(repo:Repository,number:Int)=discussions.toList()
        override fun reviews(repo:Repository,number:Int):List<JsonObject> = submitted + if(pending) listOf(objectOf("state" to "PENDING","user" to objectOf("login" to "me"))) else emptyList()
        override fun postComment(repo:Repository,draft:ReviewDraft):String {
            if(failReplies && draft.kind==DraftKind.REPLY) error("Network unavailable")
            posts++; val c=ReviewComment(posts.toLong(),"","me",draft.publishedBody,"","")
            if(draft.kind==DraftKind.GENERAL) discussions.add(c) else comments.add(c)
            return posts.toString()
        }
        override fun postReview(repo:Repository,pr:PullRequest,drafts:List<ReviewDraft>):String {
            onPost()
            posts++
            drafts.forEach { d ->
                if(d.kind==DraftKind.REVIEW) submitted.add(objectOf("id" to posts,"user" to objectOf("login" to "me"),"body" to d.publishedBody,"state" to "COMMENTED"))
                else comments.add(ReviewComment(posts.toLong(),"","me",d.publishedBody,"",""))
            }
            if(loseResponse) { loseResponse=false; error("Response lost after server accepted request") }
            return posts.toString()
        }
    }
    @Test fun `publish only selected ready drafts`() {
        val store=ReviewStore(temp.resolve("drafts")); val a=draft(); val b=draft(); store.save(a);store.save(b)
        val api=Fake(); PublishService(api,store).publish(repo(),pr(),"me",setOf(a.id))
        assertEquals(1,api.posts)
        assertEquals(DraftState.PUBLISHED,store.list("me","acme/app",7).first{it.id==a.id}.state)
        assertEquals(DraftState.READY,store.list("me","acme/app",7).first{it.id==b.id}.state)
    }
    @Test fun `lost response reconciles markers without duplicate posts`() {
        val store=ReviewStore(temp.resolve("drafts")); val a=draft();store.save(a)
        val api=Fake().apply{loseResponse=true}; val publish=PublishService(api,store)
        assertFails { publish.publish(repo(),pr(),"me",setOf(a.id)) }
        assertEquals(DraftState.FAILED,store.list("me","acme/app",7).single().state)
        publish.publish(repo(),pr(),"me",setOf(a.id))
        assertEquals(1,api.posts); assertEquals(DraftState.PUBLISHED,store.list("me","acme/app",7).single().state)
    }
    @Test fun `pending review from another client is never submitted`() {
        val store=ReviewStore(temp.resolve("drafts")); val a=draft();store.save(a)
        val api=Fake().apply{pending=true}
        assertFails { PublishService(api,store).publish(repo(),pr(),"me",setOf(a.id)) };assertEquals(0,api.posts)
    }
    @Test fun `head changes prevent all writes`() {
        val store=ReviewStore(temp.resolve("drafts"));val a=draft();store.save(a)
        val api=Fake().apply{current=pr().copy(headSha="changed")}
        assertFails { PublishService(api,store).publish(repo(),pr(),"me",setOf(a.id)) };assertEquals(0,api.posts)
    }
    @Test fun `partial failure preserves successes and retries only missing items`() {
        val store=ReviewStore(temp.resolve("drafts"));val a=draft(DraftKind.GENERAL);val b=draft(DraftKind.REPLY);store.save(a);store.save(b)
        val api=Fake().apply{failReplies=true};val publish=PublishService(api,store)
        assertFails { publish.publish(repo(),pr(),"me",setOf(a.id,b.id)) }
        assertEquals(DraftState.PUBLISHED,store.list("me","acme/app",7).first{it.id==a.id}.state)
        api.failReplies=false;publish.publish(repo(),pr(),"me",setOf(a.id,b.id));assertEquals(2,api.posts)
    }
    @Test fun `changed or discarded selections stop the whole submission`() {
        val store = ReviewStore(temp.resolve("drafts"))
        val first = draft()
        val changed = draft().copy(aiGenerated = true)
        store.save(first)
        store.save(changed.copy(body = "Edited in another window"))
        val api = Fake()
        val publisher = PublishService(api, store)
        val selected = setOf(first.id, changed.id)
        val preview = listOf(first, changed)
        assertFails { publisher.publish(repo(), pr(), "me", selected, preview) }
        store.remove(changed)
        assertFails { publisher.publish(repo(), pr(), "me", selected, preview) }
        assertEquals(0, api.posts)
    }
    @Test fun `unapproved drafts are refused`() {
        val store=ReviewStore(temp.resolve("drafts"));val a=draft().edit("Not yet reviewed");store.save(a)
        val api=Fake();assertFails { PublishService(api,store).publish(repo(),pr(),"me",setOf(a.id)) };assertEquals(0,api.posts)
    }

    @Test fun `another IDE window cannot post or overwrite an in flight draft`() {
        val directory = temp.resolve("drafts")
        val store = ReviewStore(directory)
        val other = ReviewStore(directory)
        val item = draft()
        store.save(item)
        val api = Fake()
        api.onPost = {
            assertEquals(DraftState.PUBLISHING, other.list("me", repo().slug, 7).single().state)
            assertFailsWith<IllegalStateException> { other.save(item.edit("stale edit")) }
            val conflict = assertFailsWith<IllegalStateException> {
                PublishService(api, other).publish(repo(), pr(), "me", setOf(item.id))
            }
            assertContains(conflict.message.orEmpty(), "Another window")
        }
        PublishService(api, store).publish(repo(), pr(), "me", setOf(item.id))
        assertEquals(1, api.posts)
        assertEquals(DraftState.PUBLISHED, other.list("me", repo().slug, 7).single().state)
    }

    @Test fun `changed draft prevents partial transition of a review group`() {
        val store = ReviewStore(temp.resolve("drafts"))
        val first = draft()
        val second = draft()
        val edited = second.edit("New text")
        store.save(first)
        store.save(edited)
        assertFailsWith<IllegalStateException> { store.transition(listOf(first, second), DraftState.PUBLISHING) }
        assertEquals(listOf(first, edited), store.list("me", repo().slug, 7))
    }

    @Test fun `another reviewer quoting a draft marker cannot confirm publication`() {
        val store = ReviewStore(temp.resolve("drafts"))
        val item = draft()
        store.save(item)
        val api = Fake()
        api.comments.add(ReviewComment(42, "", "other", item.publishedBody, "", ""))
        PublishService(api, store).publish(repo(), pr(), "me", setOf(item.id))
        assertEquals(1, api.posts)
        assertEquals("1", store.list("me", repo().slug, 7).single().remoteId)
    }
}
