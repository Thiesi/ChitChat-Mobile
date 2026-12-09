package io.github.thiesi.chitchat.core.licences

import java.io.File
import org.junit.Assert.*
import org.junit.Test

/**
 * The in-app list can't drift from the build: every runtime dependency declared in the version catalog
 * has its own entry with the catalog's version. Transitive artifacts are checked by the Gradle task
 * `:app:checkLicenceCoverage` against the resolved release runtime classpath.
 */
class OssLicencesTest {
    private val module = File(".").canonicalFile.let { if (File(it, "src/main/assets").isDirectory) it else File(it, "app") }
    private val assets = File(module, "src/main/assets/licenses")
    private val licences = OssLicences.parse(File(assets, "oss_licenses.json").readText())

    @Test fun everyEntryIsCompleteAndItsTextsAreBundled() {
        assertTrue(licences.isNotEmpty())
        for (licence in licences) {
            assertTrue(licence.name, licence.name.isNotBlank() && licence.version.isNotBlank() && licence.license.isNotBlank())
            assertTrue("${licence.name}: source must be HTTPS", licence.source.startsWith("https://"))
            assertTrue("${licence.name}: no licence text", licence.texts.isNotEmpty())
            for (text in licence.texts) assertTrue("${licence.name}: missing $text", File(assets, text).isFile)
        }
        val rules = licences.flatMap { it.covers }
        assertEquals("No rule appears twice", rules.size, rules.toSet().size)
    }

    @Test fun licencesThatNeedANoticeCarryIt() {
        fun entry(artifact: String) = licences.single { artifact in it.covers }
        assertEquals("Copyright 2008 Google Inc.", entry("com.google.protobuf:protobuf-java").copyright)
        assertTrue(entry("com.google.code.findbugs:jsr305").texts.containsAll(listOf("apache-2.0.txt", "bsd-3-jsr305.txt")))
        val fcm = entry("org.unifiedpush.android:embedded-fcm-distributor")
        assertEquals(listOf("lgpl-2.1.txt"), fcm.texts)
        assertTrue("Source at the tag", fcm.source.endsWith("/src/tag/3.1.0"))
        assertNotNull(fcm.copyright)
    }

    @Test fun reflowKeepsEveryWordInOrderAndOnlyChangesLineBreaks() {
        // Shown words are the file's words minus exactly the decoration the reflow drops (#451): whole rule
        // lines, and the two border stars of a box line (or the whole line when its inside is a rule).
        val box = Regex("""^\*\s.*\s\*$|^\*\s*\*$""")
        val rule = Regex("""-{3,}|={3,}|\*{3,}""")
        fun words(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        fun shownWords(text: String) = text.replace("\r\n", "\n").replace('\u000C', '\n').lines().flatMap { source ->
            val inner = if (box.matches(source)) source.removePrefix("*").removeSuffix("*") else source
            if (rule.matches(inner.trim())) emptyList() else words(inner)
        }
        for (file in licences.flatMap { it.texts }.toSet()) {
            val original = File(assets, file).readText()
            val paragraphs = OssLicences.paragraphs(original)
            assertEquals("$file: same words, same order", shownWords(original), words(paragraphs.joinToString(" ")))
            assertTrue("$file: no hard line breaks left", paragraphs.none { '\n' in it })
            assertTrue("$file: no paragraph is only decoration", paragraphs.none { it.matches(Regex("[-=*\\s]+")) })
        }
        val lgpl = OssLicences.paragraphs(File(assets, "lgpl-2.1.txt").readText())
        assertEquals("GNU LESSER GENERAL PUBLIC LICENSE", lgpl.first())
        assertTrue("Centred headings stay on their own", "Preamble" in lgpl)
        assertTrue("A wrapped sentence reads as one line",
            lgpl.any { "Everyone is permitted to copy and distribute verbatim copies of this license document" in it })
        assertEquals("Apache License", OssLicences.paragraphs(File(assets, "apache-2.0.txt").readText()).first())
    }

    @Test fun theMplTextReadsWithoutItsUnderlinesAndBoxes() {
        val mpl = OssLicences.paragraphs(File(assets, "mpl-2.0.txt").readText())
        assertEquals("Mozilla Public License Version 2.0", mpl.first())
        assertTrue("A heading freed by its underline is its own paragraph", "1. Definitions" in mpl)
        assertTrue("Exhibit A - Source Code Form License Notice" in mpl)
        for ((heading, start) in listOf(
            "6. Disclaimer of Warranty" to "Covered Software is provided under this License on an \"as is\" basis, without warranty",
            "7. Limitation of Liability" to "Under no circumstances and under no legal theory, whether tort (including negligence),",
        )) {
            assertTrue("$heading reads on its own", heading in mpl)
            val body = mpl.single { it.startsWith(start) }
            assertFalse("$heading: no box stars left in its text", '*' in body)
            assertEquals("$heading: its text follows the heading", mpl.indexOf(heading) + 1, mpl.indexOf(body))
        }
    }

    @Test fun onlyRulesAndBoxBordersAreDropped() {
        assertEquals("Two dashes and a lone star stay", listOf("a -- b * c"), OssLicences.paragraphs("a\n--\nb\n*\nc"))
        assertEquals("Emphasis isn't a box", listOf("see *foo* here *foo*"), OssLicences.paragraphs("see *foo* here\n*foo*"))
        assertEquals(listOf("Title", "Next"), OssLicences.paragraphs("Title\n=====\nNext"))
        assertEquals("The box is stripped first, then its inside is tested for a rule", listOf("Head", "Body text"),
            OssLicences.paragraphs("******\n*  Head  *\n*  ----  *\n*        *\n*  Body text  *\n******"))
    }

    @Test fun thePublicSuffixListBundledInOkHttpCarriesItsMplNotice() {
        val psl = licences.single { it.name == "Public Suffix List (in OkHttp)" }
        assertEquals("MPL-2.0", psl.license)
        assertEquals("The notice first, then the licence", listOf("mpl-2.0-public-suffix-list-notice.txt", "mpl-2.0.txt"), psl.texts)
        assertEquals("A data file inside OkHttp's AAR, not an artifact", emptyList<String>(), psl.covers)
        val commit = "bf32ba1ae6228a185ebf297d636f1c6541149c45"
        assertEquals("https://github.com/publicsuffix/list/blob/$commit/public_suffix_list.dat", psl.source)
        val notice = File(assets, psl.texts.first()).readText()
        assertTrue("Exhibit A as in the list's own header", notice.startsWith(
            "This Source Code Form is subject to the terms of the Mozilla Public\nLicense, v. 2.0. If a copy of the MPL was not " +
                "distributed with this\nfile, You can obtain one at https://mozilla.org/MPL/2.0/.\n"))
        assertTrue("Where the Source Code Form is", psl.source in notice)
        assertTrue("2024-11-26_09-06-27_UTC (commit $commit)" in notice && psl.version in notice)
        // Another OkHttp can bundle another list: the notice names the catalog's OkHttp, so an update fails here
        // until the shipped asset is decoded and matched again (docs/third-party-licenses.md).
        val okhttp = catalogVersions().getValue("okhttp")
        assertTrue("The notice names OkHttp $okhttp", "Shipped unmodified in the compiled form OkHttp $okhttp generates." in notice)
        assertEquals("Mozilla Public License Version 2.0", File(assets, "mpl-2.0.txt").readLines().first())
    }

    @Test fun theListShowsOnlyTheDeclaredLicence() {
        fun entry(artifact: String) = licences.single { artifact in it.covers }
        assertEquals("LGPL-2.1", entry("org.unifiedpush.android:embedded-fcm-distributor").license)
        assertEquals("BSD-3-Clause", entry("com.google.code.findbugs:jsr305").license)
    }

    @Test fun everyCatalogRuntimeDependencyHasItsOwnEntryAtTheCatalogVersion() {
        val catalog = File(module.parentFile, "gradle/libs.versions.toml").readLines()
        val versions = catalogVersions()
        val libraries = section(catalog, "libraries").associate { line ->
            line.substringBefore('=').trim() to (Regex("""module = "([^"]+)"""").find(line)!!.groupValues[1] to
                Regex("""version\.ref = "([^"]+)"""").find(line)?.groupValues?.get(1)?.let(versions::getValue))
        }
        val build = File(module, "build.gradle.kts").readText()
        val runtime = Regex("""^\s*implementation\((?:platform\()?libs\.([a-z0-9.]+)\)""", RegexOption.MULTILINE)
            .findAll(build).map { it.groupValues[1].replace('.', '-') }.toList()
        assertTrue("Catalog runtime dependencies found", runtime.size >= 10)
        for (alias in runtime) {
            val (artifact, version) = libraries.getValue(alias)
            val entry = licences.singleOrNull { artifact in it.covers }
            assertNotNull("$artifact needs its own entry in oss_licenses.json", entry)
            // BOM-managed Compose entries show the BOM version.
            if (version != null) assertTrue("$artifact version $version, entry says ${entry!!.version}",
                entry.version == version || entry.version == "BOM $version")
        }
    }

    private fun catalogVersions() = section(File(module.parentFile, "gradle/libs.versions.toml").readLines(), "versions")
        .associate { line -> line.substringBefore('=').trim() to value(line) }

    private fun section(lines: List<String>, name: String) = lines.dropWhile { it.trim() != "[$name]" }.drop(1)
        .takeWhile { !it.startsWith("[") }.filter { it.isNotBlank() && !it.trimStart().startsWith("#") && '=' in it }

    private fun value(line: String) = line.substringAfter('=').trim().removeSurrounding("\"")
}
