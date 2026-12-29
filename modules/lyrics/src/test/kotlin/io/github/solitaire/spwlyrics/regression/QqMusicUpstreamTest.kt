package io.github.solitaire.spwlyrics.regression

import io.github.solitaire.spwlyrics.codec.LyricsContentFilter
import io.github.solitaire.spwlyrics.codec.SpwLyricsEncoder
import io.github.solitaire.spwlyrics.domain.LyricLine
import io.github.solitaire.spwlyrics.domain.LyricsCandidate
import io.github.solitaire.spwlyrics.domain.LyricsDocument
import io.github.solitaire.spwlyrics.domain.LyricsFormat
import io.github.solitaire.spwlyrics.domain.LyricsSource
import io.github.solitaire.spwlyrics.domain.TrackQuery
import io.github.solitaire.spwlyrics.provider.ProviderHttp
import io.github.solitaire.spwlyrics.provider.QqMusicProvider
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

class QqMusicUpstreamTest {
    @kotlin.test.Test fun searchPrefersDesktopAndRemembersWorkingVariant() {
        val calls = CopyOnWriteArrayList<String>()
        val http = object : ProviderHttp {
            override fun get(url: String, headers: Map<String, String>): String {
                calls += "GET:$url"
                error("unexpected get")
            }

            override fun postJson(url: String, body: String, headers: Map<String, String>): String {
                calls += url
                if (url.startsWith("https://u6.y.qq.com/")) {
                    return """{"code":0,"req_1":{"code":2001,"data":{}}}"""
                }
                if (url.startsWith("https://shu6.y.qq.com/")) {
                    return """{"code":0,"req_1":{"code":0,"data":{"body":{"song":{"list":[
                        {"id":11223,"mid":"testQqMid","title":"测试样本","singer":[{"name":"测试歌手"}],"album":{"name":"测试专辑","mid":"000MkMni19ClKG"},"interval":269}
                    ]}}}}}"""
                }
                error("unexpected url: $url")
            }

            override fun postForm(url: String, values: Map<String, String>, headers: Map<String, String>): String =
                error("unexpected form")
        }
        QqMusicProvider(http).use { provider ->
            val first = provider.search(TrackQuery("测试样本", listOf("测试歌手"), ""), "测试样本 测试歌手", 5)
            check(first.size == 1 && first.single().remoteId == "testQqMid")
            check(first.single().durationMs == 269_000L)
            check(calls.first().startsWith("https://u6.y.qq.com/"))

            calls.clear()
            val second = provider.search(TrackQuery("七里香", listOf("测试歌手"), ""), "七里香 测试歌手", 5)
            check(second.size == 1)
            check(calls.single().startsWith("https://shu6.y.qq.com/"))
        }
    }

    @kotlin.test.Test fun searchFallsBackToSmartboxWhenMusicuFails() {
        val smartboxHits = AtomicInteger()
        val http = object : ProviderHttp {
            override fun get(url: String, headers: Map<String, String>): String {
                check("smartbox_new.fcg" in url) { "Expected smartbox fallback URL, got $url" }
                smartboxHits.incrementAndGet()
                return """{"code":0,"data":{"song":{"itemlist":[
                    {"docid":"11223","id":"11223","mid":"testQqMid","name":"测试样本","singer":"测试歌手"}
                ]}}}"""
            }

            override fun postJson(url: String, body: String, headers: Map<String, String>): String =
                """{"code":0,"req_1":{"code":2001,"data":{}},"music.search.SearchCgiService.DoSearchForQQMusicMobile":{"code":2001,"data":{}}}"""

            override fun postForm(url: String, values: Map<String, String>, headers: Map<String, String>): String =
                error("unexpected form")
        }
        QqMusicProvider(http).use { provider ->
            val rows = provider.search(TrackQuery("测试样本", listOf("测试歌手"), ""), "测试样本 测试歌手", 5)
            check(smartboxHits.get() == 1)
            check(rows.size == 1)
            check(rows.single().title == "测试样本")
            check(rows.single().artists == listOf("测试歌手"))
            check(rows.single().context["musicId"] == "11223")
        }
    }

    @kotlin.test.Test fun fetchDropsPlaceholderOnlyTranslations() {
        val xml = """
            <lyric>
              <content><![CDATA[
[0,1000]Hello(0,500) world(500,500)
[1000,1000]Second(1000,500) line(1500,500)
[2000,1000]Third(2000,500) line(2500,500)
[3000,1000]Fourth(3000,500) line(3500,500)
              ]]></content>
              <contentts><![CDATA[
[00:00.00]/
[00:01.00]//
[00:02.00]\
[00:03.00]\\
              ]]></contentts>
              <contentroma><![CDATA[
[00:00.00]／
[00:01.00]／／
[00:02.00]＼
[00:03.00]＼＼
              ]]></contentroma>
            </lyric>
        """.trimIndent()
        val http = staticGetHttp(xml)
        val candidate = LyricsCandidate(LyricsSource.QQ, "mid1", "Demo", listOf("Artist"), context = mapOf("musicId" to "1001"))
        val doc = QqMusicProvider(http).use { checkNotNull(it.fetch(candidate)) }
        check(doc.lines.size == 4)
        check(doc.lines.all { it.translation == null && it.romanization == null })
        val encoded = SpwLyricsEncoder.encode(doc)
        check("/" !in encoded && "\\" !in encoded && "／" !in encoded && "＼" !in encoded)
    }

    @kotlin.test.Test fun fetchDropsMixedPlaceholderTranslationsAndKeepsRealOnes() {
        val xml = """
            <lyric>
              <content><![CDATA[
[0,1000]Yeah(0,1000)
[1000,1000]Hello world(1000,1000)
[2000,1000]A or B(2000,1000)
[3000,1000]Outro(3000,1000)
              ]]></content>
              <contentts><![CDATA[
[00:00.00] //
[00:01.00]//
[00:01.10]你好世界
[00:02.00]甲 / 乙
[00:03.00]/ \
              ]]></contentts>
            </lyric>
        """.trimIndent()
        val http = staticGetHttp(xml)
        val candidate = LyricsCandidate(LyricsSource.QQ, "mid2", "Demo", listOf("Artist"), context = mapOf("musicId" to "1002"))
        val doc = QqMusicProvider(http).use { checkNotNull(it.fetch(candidate)) }
        check(doc.lines.map { it.translation } == listOf(null, "你好世界", "甲 / 乙", null))
    }

    @kotlin.test.Test fun contentFilterStripsPlaceholderSecondaryLines() {
        val candidate = LyricsCandidate(LyricsSource.QQ, "mid3", "Demo", listOf("Artist"))
        val doc = LyricsDocument(
            source = LyricsSource.QQ,
            format = LyricsFormat.LRC,
            lines = listOf(
                LyricLine(0L, 1_000L, "Line 1", translation = "//", romanization = "\\\\"),
                LyricLine(1_000L, 2_000L, "Line 2", translation = "//\n真正翻译", romanization = "／\nromaji"),
                LyricLine(2_000L, 3_000L, "Line 3", translation = "/\n\\"),
            ),
        )
        val cleaned = checkNotNull(LyricsContentFilter.clean(doc, candidate))
        check(cleaned.lines[0].translation == null && cleaned.lines[0].romanization == null)
        check(cleaned.lines[1].translation == "真正翻译" && cleaned.lines[1].romanization == "romaji")
        check(cleaned.lines[2].translation == null)
    }

    private fun staticGetHttp(response: String) = object : ProviderHttp {
        override fun get(url: String, headers: Map<String, String>): String = response
        override fun postJson(url: String, body: String, headers: Map<String, String>): String = error("unexpected postJson")
        override fun postForm(url: String, values: Map<String, String>, headers: Map<String, String>): String = error("unexpected postForm")
    }
}
