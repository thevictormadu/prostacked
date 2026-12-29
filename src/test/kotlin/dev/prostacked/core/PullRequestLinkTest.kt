package dev.prostacked.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PullRequestLinkTest {
    @Test fun parsesGitHubPullLinks() {
        val link = PullRequestLink.parse(" https://github.com/acme/sample-service/pull/42/files?diff=split#L1 ")
        assertEquals(PullRequestLink("acme", "sample-service", 42), link)
        assertEquals("https://github.com/acme/sample-service.git", link?.cloneUrl)
    }

    @Test fun rejectsOtherSearchesAndHosts() {
        listOf("fix login", "https://github.com.evil.test/a/b/pull/1", "https://github.com/a/b/issues/1",
            "https://github.com/a/b/pull/0", "https://github.com/a/b/pull/99999999999999999999",
            "https://user@github.com/a/b/pull/1").forEach { assertNull(PullRequestLink.parse(it)) }
    }

    @Test fun matchesCommonRemoteForms() {
        listOf("https://github.com/Owner/repo.git", "git@github.com:Owner/repo.git",
            "ssh://git@github.com/Owner/repo").forEach { assertEquals("Owner/repo", PullRequestLink.remoteSlug(it)) }
        assertNull(PullRequestLink.remoteSlug("https://example.com/Owner/repo.git"))
    }
}
