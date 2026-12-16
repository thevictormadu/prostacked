package dev.prostacked.ui

import com.google.gson.JsonParser
import java.nio.file.Path

// Run AppKit outside Rider's modal AWT event loop. No project paths or user input
// are interpolated into the script. JSON keeps even newlines in filenames intact.
internal val macContextPanel = """
    ObjC.import("AppKit")
    const app = $.NSApplication.sharedApplication
    app.setActivationPolicy($.NSApplicationActivationPolicyRegular)
    const panel = $.NSOpenPanel.openPanel
    panel.title = "Upload from Local Machine"
    panel.canChooseFiles = true
    panel.canChooseDirectories = false
    panel.allowsMultipleSelection = true
    app.activateIgnoringOtherApps(true)
    const accepted = Number(panel.runModal) === Number($.NSModalResponseOK)
    JSON.stringify(accepted ? panel.URLs.js.map(url => url.path.js) : [])
""".trimIndent()

internal fun macContextPaths(output: String): List<Path> =
    JsonParser.parseString(output).asJsonArray.map { Path.of(it.asString) }
