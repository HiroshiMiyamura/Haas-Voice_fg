package com.studioyebisu.haasandroid

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class TechDictionaryTest {
    private fun read(pack: WordPack) = File("src/main/assets", pack.path).readText()
    private fun standard() = WordPack.entries.filter { it.bundled }.flatMap { it.parse(read(it)).toList() }.toMap()

    @Test fun assetsAreUniqueAndWellFormed() {
        val all = mutableSetOf<String>()
        for (pack in WordPack.entries.filter { it.bundled }) {
            val data = read(pack)
            val words = pack.parse(data)
            assertEquals(data.lineSequence().count { it.isNotBlank() }, words.size)
            words.keys.forEach { assertTrue(it, all.add(it)) }
        }
    }

    @Test fun technicalAndEverydaySpeech() {
        val engine = TermMatcher(standard(), emptyMap())
        assertEquals("GitHubでIssueを確認", engine.replace("ギットハブでイシューを確認"))
        assertEquals("GitHubのIssueを確認", engine.replace("ギットハブの一周を確認"))
        assertEquals("公園を一周する。世界一周旅行", engine.replace("公園を一周する。世界一周旅行"))
        assertEquals("GitHub Actions", engine.replace("ギットハブアクションズ"))
        assertEquals("GitHubでIssueを確認します。", engine.replace("ゲットハブで異臭を確認します。"))
        assertEquals("GitHubのIssueを開いてください", engine.replace("ギットハブの異種を開いてください"))
        assertEquals("異臭と異種", engine.replace("異臭と異種"))
        assertEquals("GitHubの一周年", engine.replace("ギットハブの一周年"))
        assertEquals("GitHubのIssueを開いてClaude Codeで修正します", engine.replace("ギットハブの異周を開いてクロードコードで修正します"))
        assertEquals("mygithub github_api GitHub", engine.replace("mygithub github_api github"))
        assertEquals("ChatGPT", engine.replace("チャットジーピーティー"))
        assertEquals("Claude Code", engine.replace("クロードコード"))
        assertEquals("OpenAIのChatGPTを使います。", engine.replace("オープンaiのチャットgptを使います。"))
        assertEquals("ChatGPTとClaude Code", engine.replace("chatgptとクロードコード"))
        assertEquals("Whisper LargeとHaas Voice", engine.replace("ウィスパーラージュとハースボイス"))
        assertEquals("AnthropicのClaude Code", engine.replace("アンソロピックのクロードコード"))
        assertEquals("GoogleのGeminiとDeepSeek", engine.replace("googleのジェミニとディープシーク"))
    }

    @Test fun overridesAreLiteralAndNotReprocessed() {
        val engine = TermMatcher(standard(), mapOf("ギットハブ" to "イシュー"))
        assertEquals("イシューとIssue", engine.replace("ギットハブとイシュー"))
    }

    @Test fun optionalDictionaryIsFiltered() {
        val data = "# test\nてらふぉーむ\tTerraform\t名詞\nごー\tGo\t名詞\nてすとよう\t検証用\t名詞\nあいまいご\tA\t名詞\nあいまいご\tB\t名詞"
        assertEquals(mapOf("テラフォーム" to "Terraform"), WordPack.DEV.parse(data))
        for (pack in WordPack.entries.filterNot { it.bundled }) {
            assertThrows(IllegalArgumentException::class.java) { pack.verified(data.toByteArray()) }
        }
    }
}
