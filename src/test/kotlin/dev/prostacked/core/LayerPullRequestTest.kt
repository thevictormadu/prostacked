package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class LayerPullRequestTest {
    @TempDir lateinit var temp: Path
    private val stack = PrStack(95, "main", listOf(StackLayer("one", 1, "merged"), StackLayer("two", 2, "open"),
        StackLayer("three", null), StackLayer("four", null)))
    private fun pull(number: Int, head: String, repository: String = "acme/app") = PullRequest(number, head, "", "me", head, "two", "", "",
        "open", false, "", "", repository)
    private fun target(branch: String, stack: PrStack = this.stack, pulls: List<PullRequest> = emptyList(), details: StackDetails? = null) =
        layerPullRequest(stack, details, branch, pulls, "acme/app")

    @Test fun `layers are published bottom up onto the layer below`() {
        assertNull(target("two")); assertNull(target("main"))
        val three = assertNotNull(target("three"))
        assertNull(three.blocker); assertEquals("two", three.base); assertEquals(listOf(2), three.lowerPulls)
        assertEquals("publish the layer below first", target("four")?.blocker)
        // The stack list can lag behind a PR that was just created; a fork's branch of the same name doesn't count.
        val pulls = listOf(pull(3, "three"))
        assertNull(target("three", pulls = pulls))
        assertEquals(listOf(2, 3), target("four", pulls = pulls)?.lowerPulls); assertNull(target("four", pulls = pulls)?.blocker)
        assertNotNull(target("three", pulls = listOf(pull(3, "three", "someone/app"))))
    }
    @Test fun `the first layer uses the trunk and unsafe states are blocked`() {
        val local = PrStack(null, "main", listOf(StackLayer("a", null), StackLayer("b", null)))
        assertEquals("main", target("a", local)?.base); assertNull(target("a", local)?.blocker)
        assertNotNull(target("three", stack.copy(locallyModified = true))?.blocker)
        fun details(change: (StackLayerDetails) -> StackLayerDetails) = StackDetails(stack, stack.layers.map { change(StackLayerDetails(it)) }, "three")
        assertEquals("rebase first", target("three", details = details { it.copy(needsRebase = true) })?.blocker)
        assertEquals("repair the stack first", target("three", details = details { it.copy(repairReason = "broken") })?.blocker)
        val above = stack.copy(layers = stack.layers.dropLast(1) + StackLayer("four", 4))
        assertNotNull(target("three", above)?.blocker)
    }
    @Test fun `the new PR joins its stack and a failed link is only a warning`() {
        val three = target("three")!!
        assertEquals(listOf("gh", "stack", "link", "95", "2", "3"), stackLinkCommand(three, 3))
        val local = three.copy(stack = stack.copy(number = null))
        assertEquals(listOf("gh", "stack", "link", "--base", "main", "2", "3"), stackLinkCommand(local, 3))
        assertNull(stackLinkCommand(local.copy(lowerPulls = emptyList()), 3))
        fun warning(result: CommandResult): String? {
            val runner = object : ProcessRunner() {
                override fun run(root: Path, arguments: List<String>, input: String?, cancellation: Cancellation, timeout: Duration, onLine: (String) -> Unit) = result
            }
            return StackGateway(Repository(temp, "acme", "app"), runner, GitHubGateway(temp, runner)).linkLayer(three, 3, Cancellation())
        }
        assertNull(warning(CommandResult(0, "Added", "")))
        assertContains(warning(CommandResult(1, "", "not allowed")).orEmpty(), "not allowed")
    }
}
