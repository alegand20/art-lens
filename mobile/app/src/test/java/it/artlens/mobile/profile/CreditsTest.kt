package it.artlens.mobile.profile

import it.artlens.mobile.isWebPage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A library added to the app and not to its credits must be noticed. */
class CreditsTest {

    @Test
    fun `every library of the app has its credit`() {
        val used = Regex("""\n    implementation\((?:platform\()?libs\.([\w.]+)""").findAll(File("build.gradle.kts").readText())
            .map { it.groupValues[1].replace('.', '-') }.toList()
        val names = Regex("""\n([\w-]+) = \{ module = "([^"]+)"""").findAll(File("../gradle/libs.versions.toml").readText())
            .associate { it.groupValues[1] to it.groupValues[2] }
        assertTrue("libraries found: $used", used.size > 15)
        val covered = LIBRARY_CREDITS.flatMap { it.packages }
        assertEquals(emptyList<String>(), used.map { names.getValue(it) }.filter { name -> covered.none(name::startsWith) })
    }

    @Test
    fun `every credit opens a page`() {
        val credits = MAP_CREDITS + MODEL_CREDITS + ARTWORK_CREDITS + LIBRARY_CREDITS
        assertEquals(emptyList<Credit>(), credits.filterNot { it.url.startsWith("https://") && isWebPage(it.url) })
    }

    @Test
    fun `the texts of the licenses are in the app`() {
        val apache = File("src/main/res/raw/license_apache.txt").readText()
        assertTrue(apache.startsWith("Apache License") && "END OF TERMS AND CONDITIONS" in apache)
        val others = File("src/main/res/raw/license_others.txt").readText()
        val authors = listOf("MapLibre contributors", "Microsoft Corporation", "LibYuv", "Google Inc.", "Checker Framework")
        assertEquals(emptyList<String>(), authors.filterNot { it in others })
    }
}
