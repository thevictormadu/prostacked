# Opening reviews and publishing comments

Double-clicking a PR immediately switches the tool window to a loading page with its title, branch names, a spinner and the current step. Back returns to the list and cancels navigation; Cancel leaves a Retry action. Review controls are available after validating the published revision pair. The previous PR's editor becomes inactive while another PR opens.

Opening a published review reads GitHub metadata and content at immutable revisions. Up to four independent reads run concurrently: merge base, changed files, review threads, discussion, checks and activity. Before displaying the result, ProStacked verifies both remote refs still match. If either changes, retry loads a fresh snapshot. Cancellation interrupts outstanding loader processes. Activity failure remains nonfatal.

A read-only comparison on December 12, 2026 against demo PR #2 measured **6,497 ms sequential versus 3,405 ms parallel**. Files, threads, discussion and revisions matched. The branch was already checked out; network and checkout times vary. Repeat with:

```sh
JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew benchmarkReviewLoading \
  -PlocalPlatform=/Applications/Rider.app/Contents \
  -PliveRoot=/Users/victorpraiz/Code/prostacked-live-demo -PlivePr=2
```

After publication, a confirmed comment remains visible as a read-only **Published** card until the current snapshot contains its matching GitHub comment. The durable publication marker and account identify that replacement, preventing duplicates. A delayed or failed synchronization does not remove the confirmed card or enable publishing it twice.

Publication synchronizes only that PR's discussion, review threads, activity and PR metadata, concurrently. It does not reload the repository's PR list, stacks, diff files or check logs. GitHub publication preflight and duplicate-publication safeguards remain in place.
