package eu.kanade.tachiyomi.ui.browse.scanner

import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.Test

class TitleScanExtractorTest {

    @Test
    fun `parses standard json titles object`() {
        val raw = """{"titles": ["Omniscient Reader's Viewpoint", "Omniscient Reader"]}"""
        TitleScanExtractor.parseTitlesFromModelOutput(raw) shouldContainExactly listOf(
            "Omniscient Reader's Viewpoint",
            "Omniscient Reader",
        )
    }

    @Test
    fun `parses fenced json and deduplicates case insensitively`() {
        val raw = """
            ```json
            {"titles": ["  Solo Leveling ", "solo leveling", "Only I Level Up", ""]}
            ```
        """.trimIndent()
        TitleScanExtractor.parseTitlesFromModelOutput(raw) shouldContainExactly listOf(
            "Solo Leveling",
            "Only I Level Up",
        )
    }

    @Test
    fun `handles empty and invalid json safely`() {
        TitleScanExtractor.parseTitlesFromModelOutput("") shouldContainExactly emptyList()
        TitleScanExtractor.parseTitlesFromModelOutput("not json at all") shouldContainExactly emptyList()
    }
}
