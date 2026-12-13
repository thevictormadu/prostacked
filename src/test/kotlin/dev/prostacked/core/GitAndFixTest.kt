package dev.prostacked.core

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.test.*

class GitAndFixTest {
    @TempDir lateinit var temp: Path
    private fun repository(): GitWorkspace {
        val git=GitWorkspace(temp,ProcessRunner())
        git.git("init","-b","main");git.git("config","user.email","test@example.invalid");git.git("config","user.name","Test")
        Files.writeString(temp.resolve("a.txt"),"old\n");git.git("add","a.txt");git.git("-c","commit.gpgsign=false","commit","-m","initial")
        return git
    }
    private fun snapshot(git:GitWorkspace):ReviewSnapshot {
        val pr=PullRequest(1,"Title","","me","main","main",git.head(),git.head(),"open",false,"","ID","acme/app")
        return ReviewSnapshot(pr,listOf(ChangedFile("a.txt",null,"modified",1,1,"@@ -1 +1 @@\n-old\n+new")),emptyList(),emptyList(),emptyList(),git.head())
    }
    private val thread=ReviewThread("T","a.txt",1,null,DiffSide.RIGHT,false,false,emptyList())
    private fun ai(output:String)=object:ProcessRunner(){
        override fun run(root:Path,arguments:List<String>,input:String?,cancellation:Cancellation,timeout:Duration,onLine:(String)->Unit):CommandResult {
            if(arguments.first()=="copilot") {
                assertEquals("view,grep,glob,bash",arguments[arguments.indexOf("--available-tools")+1])
                return CommandResult(0,output,"")
            }
            return super.run(root,arguments,input,cancellation,timeout,onLine)
        }
    }
    @Test fun `branch and tag sharing a name do not block published PR checkout`() {
        val git = repository()
        git.git("switch", "-c", "v0.2.1")
        git.git("tag", "v0.2.1")
        assertEquals("heads/v0.2.1", git.git("symbolic-ref", "--quiet", "--short", "HEAD"))
        assertEquals("v0.2.1", git.branch())
        assertTrue("v0.2.1" in git.branches())
        val pr = snapshot(git).pr.copy(head = "v0.2.1", state = "merged")
        git.ensureBranch(pr)
        git.requirePublishedCheckout(pr)
        // Already checked out: this must succeed without invoking GitHub CLI.
        git.checkout(pr, Repository(temp, "acme", "app"), Cancellation())
        assertFails { git.requirePublishedCheckout(pr.copy(headSha = "outdated")) }
        git.git("switch", "--detach", git.head())
        assertFails { git.requirePublishedCheckout(pr) }
    }
    @Test fun `dirty checkout is protected`() { val git=repository();Files.writeString(temp.resolve("a.txt"),"local");assertFails {git.ensureClean()};assertEquals("local",Files.readString(temp.resolve("a.txt"))) }
    @Test fun `only an explicit empty findings array counts as a successful review with no issues`() {
        val git = repository()
        val repo = Repository(temp, "acme", "app")
        fun review(output: String) = CopilotRunner(temp, ai(output), temp.resolve(".git/receipt.json"))
            .review(snapshot(git), "me", repo, Cancellation()) {}
        assertTrue(review("{\"inspectedFiles\":[\"a.txt\"],\"findings\":[]}").isEmpty())
        for (invalid in listOf("{}", "{\"inspectedFiles\":[\"a.txt\"],\"findings\":null}", "{\"inspectedFiles\":[\"a.txt\"],\"findings\":\"none\"}")) assertFails { review(invalid) }
    }
    @Test fun `stack dependency order is validated`() {
        val git=repository();git.git("branch","first");git.git("branch","second")
        git.validateStack("main",listOf("first","second"))
        assertFails {git.validateStack("main",listOf("first","first"))};assertFails {git.validateStack("main",listOf("missing"))}
    }
    @Test fun `clone mutation lock prevents overlapping operations`() {val git=repository();git.exclusive { assertFails {git.exclusive {error("Must not enter")}} } }
    @Test fun `valid AI edit changes working tree and undo restores it`() {
        val git=repository();val runner=ai("{\"edits\":[{\"path\":\"a.txt\",\"before\":\"old\\n\",\"after\":\"new\\n\"}]}")
        val copilot=CopilotRunner(temp,runner,temp.resolve(".git/prostacked-test/receipt.json"))
        copilot.fix(snapshot(git),thread,Cancellation()){}
        assertEquals("new\n",Files.readString(temp.resolve("a.txt")));assertEquals(snapshot(git).pr.headSha,git.head())
        copilot.undo();assertEquals("old\n",Files.readString(temp.resolve("a.txt")));assertFalse(git.dirty())
    }
    @Test fun `undo refuses to erase edits made after AI finished`() {
        val git=repository();val copilot=CopilotRunner(temp,ai("{\"edits\":[{\"path\":\"a.txt\",\"before\":\"old\\n\",\"after\":\"new\\n\"}]}"),temp.resolve(".git/receipt.json"))
        copilot.fix(snapshot(git),thread,Cancellation()){};Files.writeString(temp.resolve("a.txt"),"my subsequent edit")
        assertFails {copilot.undo()};assertEquals("my subsequent edit",Files.readString(temp.resolve("a.txt")))
    }
    @Test fun `AI path traversal and mismatched before content are rejected before writes`() {
        val git=repository()
        for(output in listOf("{\"edits\":[{\"path\":\"../outside.txt\",\"before\":null,\"after\":\"bad\"}]}","{\"edits\":[{\"path\":\"a.txt\",\"before\":\"wrong\",\"after\":\"bad\"}]}")) {
            assertFails {CopilotRunner(temp,ai(output),temp.resolve(".git/receipt.json")).fix(snapshot(git),thread,Cancellation()){}}
            assertEquals("old\n",Files.readString(temp.resolve("a.txt")))
        }
    }
}
