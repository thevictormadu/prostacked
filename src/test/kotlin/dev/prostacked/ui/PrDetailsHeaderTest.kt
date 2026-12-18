package dev.prostacked.ui

import dev.prostacked.core.PullRequest
import org.junit.jupiter.api.Test
import java.awt.Container
import java.awt.image.BufferedImage
import java.nio.file.Files
import java.nio.file.Path
import javax.imageio.ImageIO
import javax.swing.*
import kotlin.test.*

class PrDetailsHeaderTest {
    @Test fun `header keeps branches inside narrow panels and separates identity from changed files`() {
        SwingUtilities.invokeAndWait {
            val pr = PullRequest(142, "Add authentication API", "", "alex", "feature/auth-api", "feature/database",
                "head", "base", "open", false, "https://github.com/acme/app/pull/142", "", "acme/app")
            val header = PrDetailsHeader({}, {})
            for (width in listOf(480, 280)) {
                header.update(if (width == 480) pr else pr.copy(head = "feature/long-authentication-api-branch", base = "feature/long-database-migration-branch"))
                header.setSize(width, header.preferredSize.height)
                fun layout(c: Container) { c.doLayout(); c.components.filterIsInstance<Container>().forEach(::layout) }
                fun labels(c: Container): List<JLabel> = c.components.flatMap { (if (it is JLabel) listOf(it) else emptyList()) + if (it is Container) labels(it) else emptyList() }
                layout(header)
                val all = labels(header)
                val title = all.single { it.text == pr.title }
                assertFalse(all.any { it.text == "Changed files" })
                fun position(component: java.awt.Component) = SwingUtilities.convertRectangle(component.parent, component.bounds, header)
                assertTrue(position(title).y < position(header.base).y)
                assertTrue(header.base.width > 0)
                assertTrue(position(header.base).maxX <= width - header.insets.right)
                assertTrue(header.base.font.size2D < title.font.size2D)
                fun buttons(c: Container): List<AbstractButton> = c.components.flatMap { (if (it is AbstractButton) listOf(it) else emptyList()) + if (it is Container) buttons(it) else emptyList() }
                val number = buttons(header).single { it.text == "#142" }
                assertNull(number.icon); assertTrue(number.font.size2D < title.font.size2D && !number.font.isBold, "number=${number.font} title=${title.font} ui=${number.ui?.javaClass}")
                val image = BufferedImage(width, header.height, BufferedImage.TYPE_INT_RGB)
                val graphics = image.createGraphics(); header.paint(graphics); graphics.dispose()
                val output = Path.of("build/reports/ui/pr-header-$width.png")
                Files.createDirectories(output.parent); ImageIO.write(image, "png", output.toFile())
            }
        }
    }
}
