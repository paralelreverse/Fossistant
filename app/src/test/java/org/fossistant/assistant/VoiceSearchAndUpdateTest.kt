package org.fossistant.assistant

import org.fossistant.assistant.engine.GemmaLiteRtEngine
import org.fossistant.assistant.features.DeepResearch
import org.fossistant.assistant.tools.DeviceAndWebToolExecutor
import org.fossistant.assistant.tools.DeviceAndWebToolExecutor.WebHit
import org.fossistant.assistant.util.AppUpdater
import org.fossistant.assistant.util.UpdateChecker
import org.fossistant.assistant.util.UpdateChecker.ReleaseAsset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The voice-mode tag kept out of replies, web results as Gemma and Deep Research read them, and the app update check. */
class VoiceSearchAndUpdateTest {

    @Test
    fun voiceTagNeverReachesTheReplyOrTheSpeech() {
        assertEquals("Voyage, voyage came out in 1986.", GemmaLiteRtEngine.withoutVoiceTag("[voice]Voyage, voyage came out in 1986."))
        assertEquals("Hi there.", GemmaLiteRtEngine.withoutVoiceTag("[voice] Hi there."))
        assertEquals("Hi.", GemmaLiteRtEngine.withoutVoiceTag("[ Voice ]Hi."))
        assertEquals("Sure. Here it is.", GemmaLiteRtEngine.withoutVoiceTag("Sure. [voice] Here it is."))
        // While streaming, a reply that so far is only the start of the tag shows (and says) nothing yet.
        assertEquals("", GemmaLiteRtEngine.withoutVoiceTag("["))
        assertEquals("", GemmaLiteRtEngine.withoutVoiceTag("[vo"))
        assertEquals("", GemmaLiteRtEngine.withoutVoiceTag("[voice]"))
        // Other brackets stay.
        assertEquals("[1] is the first source.", GemmaLiteRtEngine.withoutVoiceTag("[1] is the first source."))
        assertEquals("[1, ", GemmaLiteRtEngine.withoutVoiceTag("[1, "))
        assertEquals("Use [brackets] here.", GemmaLiteRtEngine.withoutVoiceTag("Use [brackets] here."))
    }

    @Test
    fun webResultsTellGemmaToAnswerFromThemAndFitTheToolLimit() {
        val hits = listOf(
            WebHit(
                "Voyage, voyage - Wikipedia",
                "https://en.wikipedia.org/wiki/Voyage,_voyage",
                "\"Voyage, voyage\" is a song by French singer Desireless, first released as a single in 1986."
            ),
            WebHit("Desireless", "", "French singer."),
            // Brave gives a breadcrumb instead of a URL.
            WebHit("Release date", "https://www.genius.com › Desireless-voyage-voyage-lyrics › q", "In December 1986.")
        )
        val text = DeviceAndWebToolExecutor.webResultsForGemma("  voyage voyage desireless release year ", hits)
        assertTrue(
            text,
            text.startsWith("Web results for \"voyage voyage desireless release year\". Answer from them only, in the language of the user's question.")
        )
        assertTrue(text, text.contains("\n1. Voyage, voyage - Wikipedia (en.wikipedia.org): \"Voyage, voyage\" is a song"))
        assertTrue(text, text.contains("single in 1986."))
        assertTrue(text, text.contains("\n2. Desireless: French singer."))
        assertTrue(text, text.contains("\n3. Release date (genius.com): In December 1986."))

        // At most four results, each cut at a word, so the list fits the tool set's 1500-character limit.
        val many = List(10) { WebHit("Title $it", "site$it.com/page", "word ".repeat(200)) }
        val long = DeviceAndWebToolExecutor.webResultsForGemma("q", many)
        assertEquals(4, long.lines().count { Regex("""^\d+\. """).containsMatchIn(it) })
        assertTrue(long.length <= 1500)

        assertEquals("short", DeviceAndWebToolExecutor.clipAtWord("short", 10))
        assertEquals("Released in…", DeviceAndWebToolExecutor.clipAtWord("Released in 1986 by", 15)) // never "198"
        assertEquals("abcdefghi…", DeviceAndWebToolExecutor.clipAtWord("abcdefghijklmnopqrstuvwxyz", 10))
    }

    @Test
    fun searchPagesAreReadWithoutAdsVideosOrDoubledTitles() {
        val brave = """
            <div class="snippet svelte-1" data-type="web">
              <a href="https://gpblog.com/en/lifestyle/where-does-lewis-hamilton-live"><div class="title search-snippet-title">Where does Lewis Hamilton live?</div></a>
              <div class="snippet-url">https://gpblog.com › en › lifestyle</div>
              <div class="generic-snippet"><div class="content">August 12, 2025 - He primarily resides in Monaco.</div></div>
            </div>
            <div class="snippet" data-type="video"><div class="title">Hamilton's house tour</div><div class="snippet-description">A video.</div></div>
            <div class="snippet" data-type="web"><div class="title">No text here</div></div>
        """.trimIndent()
        assertEquals(
            listOf(
                WebHit(
                    "Where does Lewis Hamilton live?", "https://gpblog.com › en › lifestyle", "August 12, 2025 - He primarily resides in Monaco.",
                    url = "https://gpblog.com/en/lifestyle/where-does-lewis-hamilton-live"
                )
            ),
            DeviceAndWebToolExecutor.parseBraveResults(brave)
        )

        val duckDuckGo = """
            <div class="result results_links web-result">
              <h2 class="result__title"><a class="result__a" href="https://www.tuko.co.ke/where">Where does Lewis Hamilton live?</a></h2>
              <a class="result__url" href="https://www.tuko.co.ke/where">www.tuko.co.ke/where</a>
              <a class="result__snippet" href="https://www.tuko.co.ke/where">He primarily resides in Monaco.</a>
            </div>
            <div class="result result--ad"><h2 class="result__title"><a class="result__a">Buy a house in Monaco</a></h2></div>
        """.trimIndent()
        assertEquals(
            listOf(WebHit("Where does Lewis Hamilton live?", "www.tuko.co.ke/where", "He primarily resides in Monaco.", url = "https://www.tuko.co.ke/where")),
            DeviceAndWebToolExecutor.parseDuckDuckGoResults(duckDuckGo)
        )
        // A bot check instead of results.
        assertTrue(DeviceAndWebToolExecutor.parseDuckDuckGoResults("<html><body><form id=\"challenge-form\"></form></body></html>").isEmpty())

        // DuckDuckGo wraps links in its own redirect; links that stay on DuckDuckGo are its ads.
        val wrapped = """
            <div class="result web-result">
              <h2 class="result__title"><a class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2Fhamilton&rut=x">Hamilton</a></h2>
              <a class="result__snippet">He lives in Monaco.</a>
            </div>
            <div class="result web-result">
              <h2 class="result__title"><a class="result__a" href="https://duckduckgo.com/y.js?ad_domain=shop.example">Monaco flats</a></h2>
              <a class="result__snippet">Buy now.</a>
            </div>
        """.trimIndent()
        assertEquals(listOf("https://example.com/hamilton", ""), DeviceAndWebToolExecutor.parseDuckDuckGoResults(wrapped).map { it.url })
    }

    /** Deep Research reads the pages behind the results, so it needs their real addresses from every search site. */
    @Test
    fun searchResultsLeadToThePagesForDeepResearch() {
        // Brave's results link through its own redirect page, which names the page.
        val brave = """
            <div class="snippet svelte-1" data-type="web">
              <a href="/go/v1/AQVBFxey-abc" class="svelte-14r20fy l1"><div class="title">Lewis Hamilton Net Worth - Yahoo Sports</div></a>
              <cite class="snippet-url">https://sports.yahoo.com › articles › lewis-hamilton-net-worth</cite>
              <div class="snippet-description">Estimates put his net worth at about $455 million.</div>
              <a class="thumbnail" href="/go/v1/AQVBFxey-abc"></a>
            </div>
        """.trimIndent()
        val hit = DeviceAndWebToolExecutor.parseBraveResults(brave).single()
        assertEquals("https://search.brave.com/go/v1/AQVBFxey-abc", hit.url)
        assertTrue(DeviceAndWebToolExecutor.isBraveRedirect(hit.url))
        assertFalse(DeviceAndWebToolExecutor.isBraveRedirect("https://sports.yahoo.com/articles/x.html"))

        val redirectPage = """
            <html><body>
              <a href="/" class="logo">Brave Search</a>
              <p>The link you followed is sending you to <strong class="host">sports.yahoo.com</strong>:
                <a class="destination svelte-12edz7s" href="https://sports.yahoo.com/articles/lewis-hamilton-net-worth-f1-071140530.html">https://sports.yahoo.com/…</a></p>
              <p>If you do not want to visit that site, <a href="/">return to Brave Search</a>.</p>
            </body></html>
        """.trimIndent()
        assertEquals(
            "https://sports.yahoo.com/articles/lewis-hamilton-net-worth-f1-071140530.html",
            DeviceAndWebToolExecutor.parseBraveRedirect(redirectPage)
        )
        // Without the destination link, the first link off Brave; a page with none names nothing.
        assertEquals(
            "https://example.com/page",
            DeviceAndWebToolExecutor.parseBraveRedirect("""<a href="https://search.brave.com/help">Help</a><a href="https://example.com/page">Go</a>""")
        )
        assertNull(DeviceAndWebToolExecutor.parseBraveRedirect("""<a href="/">Back</a><a href="javascript:void(0)">x</a>"""))

        // The same Brave result from two searches (different redirect links) is read once; other results by address.
        val again = hit.copy(url = "https://search.brave.com/go/v1/other-token")
        assertEquals(DeepResearch.resultKey(hit), DeepResearch.resultKey(again))
        assertEquals(
            DeepResearch.resultKey(WebHit("A", "", "", url = "https://example.com/a/")),
            DeepResearch.resultKey(WebHit("A again", "", "", url = "https://example.com/a#top"))
        )
    }

    @Test
    fun updateCheckComparesVersionNumbersAndOffersTheSlimApk() {
        assertEquals(listOf(1, 1, 0), UpdateChecker.versionNumbers("v1.1.0"))
        assertEquals(listOf(1, 1, 0), UpdateChecker.versionNumbers("1.1.0-slim"))
        assertTrue(UpdateChecker.isNewer("v1.2.0", "1.1.0-slim"))
        assertTrue(UpdateChecker.isNewer("v1.10.0", "1.9.3")) // numbers, not text
        assertTrue(UpdateChecker.isNewer("v2", "1.9.9"))
        assertFalse(UpdateChecker.isNewer("v1.1.0", "1.1.0-slim")) // the release that is installed
        assertFalse(UpdateChecker.isNewer("v1.1", "1.1.0"))
        assertFalse(UpdateChecker.isNewer("v1.0.0", "1.1.0"))
        assertFalse(UpdateChecker.isNewer("nightly", "1.1.0")) // no version in the tag

        val base = "https://github.com/paralelreverse/Fossistant/releases/download/v1.2.0/"
        val slim = ReleaseAsset("Fossistant-1.2.0-slim.apk", base + "Fossistant-1.2.0-slim.apk", 110_769_590)
        val full = ReleaseAsset("Fossistant-1.2.0.apk", base + "Fossistant-1.2.0.apk", 3_000_000_000)
        val notes = ReleaseAsset("changes.txt", base + "changes.txt", 900)
        val elsewhere = ReleaseAsset("Fossistant-slim.apk", "https://example.com/Fossistant-slim.apk", 1)
        assertEquals(slim, UpdateChecker.pickApk(listOf(notes, full, slim)))
        assertEquals(full, UpdateChecker.pickApk(listOf(notes, full)))
        assertNull(UpdateChecker.pickApk(listOf(notes, elsewhere)))
    }

    @Test
    fun checkingForUpdatesByHandSaysWhatItFound() {
        val release = UpdateChecker.Release("v1.3.0", ReleaseAsset("Fossistant-1.3.0-slim.apk", "https://github.com/x/y.apk", 175L * 1024 * 1024))
        val found = UpdateChecker.resultFor(release, "1.2.0-slim")
        assertEquals("Fossistant 1.3.0 is available", found.title)
        assertTrue(found.message, "(175 MB)" in found.message)
        assertEquals(UpdateChecker.Result.UpToDate, UpdateChecker.resultFor(release, "1.3.0"))
        assertEquals(UpdateChecker.Result.UpToDate, UpdateChecker.resultFor(null, "1.2.0")) // nothing published
    }

    @Test
    fun onlyAGenuineNewerFossistantIsInstalled() {
        val hash = "6ff39044d4cf63dd57c427eef4f84cf328ed618113ba527891bcc70fcda31c2b"
        assertEquals(hash, UpdateChecker.sha256Of("sha256:$hash"))
        assertEquals(hash, UpdateChecker.sha256Of("sha256:${hash.uppercase()}"))
        listOf("", "null", hash, "sha512:$hash", "sha256:abc").forEach { assertNull(it, UpdateChecker.sha256Of(it)) }

        assertNull(AppUpdater.packageProblem(isFossistant = true, newCode = 5, installedCode = 4, sameKey = true))
        listOf(
            AppUpdater.packageProblem(isFossistant = false, newCode = 5, installedCode = 4, sameKey = true),
            AppUpdater.packageProblem(isFossistant = true, newCode = 5, installedCode = 4, sameKey = false)
        ).forEach { assertTrue(it, "isn't a genuine Fossistant update" in it!!) }
        assertTrue("isn't newer" in AppUpdater.packageProblem(isFossistant = true, newCode = 4, installedCode = 4, sameKey = true)!!)
    }

    @Test
    fun noDailyCheckWhileSwitchedOffOrBeforeTheSetup() {
        val app = FossistantApp
        val before = app.updateChecksEnabled to app.isOnboardingCompleted
        try {
            for ((enabled, setUp) in listOf(false to true, true to false, false to false)) {
                app.updateChecksEnabled = enabled
                app.isOnboardingCompleted = setUp
                assertFalse(UpdateChecker.isAllowed())
            }
            app.updateChecksEnabled = true
            app.isOnboardingCompleted = true
            assertTrue(UpdateChecker.isAllowed())
        } finally {
            app.updateChecksEnabled = before.first
            app.isOnboardingCompleted = before.second
        }
    }
}
