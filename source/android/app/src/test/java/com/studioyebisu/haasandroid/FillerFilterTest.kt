package com.studioyebisu.haasandroid

import org.junit.Assert.*
import org.junit.Test

class FillerFilterTest {

    private fun filter(input: String) = FillerFilter.apply(input)

    // --- Sentence-initial fillers ---

    @Test fun removesEetoAtStart() {
        assertEquals("こんにちは", filter("えっとこんにちは"))
    }

    @Test fun removesEtoAtStart() {
        assertEquals("こんにちは", filter("えとこんにちは"))
    }

    @Test fun removesEeAtStart() {
        assertEquals("よろしくお願いします", filter("えーよろしくお願いします"))
    }

    @Test fun removesAnoUAtStart() {
        assertEquals("これを確認して", filter("あのうこれを確認して"))
    }

    @Test fun removesAnoSoAtStart() {
        assertEquals("これを確認して", filter("あのーこれを確認して"))
    }

    @Test fun removesAaAtStart() {
        assertEquals("次どうぞ", filter("あー次どうぞ"))
    }

    @Test fun removesUNAtStart() {
        assertEquals("準備できた？", filter("うんー準備できた？"))
    }

    @Test fun removesNAtStart() {
        assertEquals("準備できた？", filter("んー準備できた？"))
    }

    @Test fun removesMaaAtStart() {
        assertEquals("そうです", filter("まあそうです"))
    }

    @Test fun removesMaSoAtStart() {
        assertEquals("そうです", filter("まぁそうです"))
    }

    // --- Filler after punctuation ---

    @Test fun removesFillerAfterPeriod() {
        assertEquals("最初の部分。次の部分。", filter("最初の部分。えっと次の部分。"))
    }

    @Test fun removesFillerAfterComma() {
        assertEquals("最初の部分、次の部分", filter("最初の部分、うーん次の部分"))
    }

    @Test fun removesFillerAfterFullWidthSpace() {
        assertEquals("こんにちは 次回", filter("こんにちは えーと 次回"))
    }

    // --- Filler followed by punctuation (boundary condition) ---

    @Test fun removesFillerFollowedByPeriod() {
        assertEquals("", filter("えっと。"))
    }

    @Test fun removesFillerFollowedByComma() {
        assertEquals("", filter("あのう、"))
    }

    // --- Filler-only text becomes empty ---

    @Test fun returnsEmptyWhenOnlyFiller() {
        assertEquals("", filter("えっと"))
    }

    @Test fun returnsEmptyWhenOnlyFillerAndPunctuation() {
        assertEquals("", filter("うーん、えーと。"))
    }

    @Test fun returnsEmptyWhenFillerAndWhitespace() {
        assertEquals("", filter(" あのう "))
    }

    // --- Real words that should NOT be removed ---

    @Test fun doesNotRemoveChottoAsRealWord() {
        assertEquals("ちょっと確認して", filter("ちょっと確認して"))
    }

    @Test fun doesNotRemoveNankaAsRealWord() {
        assertEquals("何か変だよ", filter("なんか変だよ"))
    }

    @Test fun doesNotRemoveSonoAsRealWord() {
        assertEquals("その辺を見て", filter("その辺を見て"))
    }

    @Test fun doesNotRemoveAtoAsRealWord() {
        assertEquals("あとで連絡して", filter("あとで連絡して"))
    }

    @Test fun doesNotRemoveIshouAsRealWord() {
        assertEquals("一応確認した", filter("一応確認した"))
    }

    @Test fun doesNotRemoveEetoInMiddleOfSentence() {
        assertEquals("彼はえと答えた", filter("彼はえと答えた"))
    }

    // --- Empty and whitespace handling ---

    @Test fun returnsEmptyForEmptyInput() {
        assertEquals("", filter(""))
    }

    @Test fun returnsEmptyForWhitespaceOnly() {
        assertEquals("", filter("   "))
    }

    @Test fun normalizesContinuousSpaces() {
        assertEquals("こんにちは 世界", filter("こんにちは     世界"))
    }

    // --- Post-processing: leading punctuation trim ---

    @Test fun trimsLeadingPunctuationAfterFillerRemoval() {
        assertEquals("こんにちは", filter("。こんにちは"))
    }

    // --- Preserves content after boundary filler ---

    @Test fun preservesTextAfterFillerAtStart() {
        assertEquals("今日は天気が良い", filter("えーと今日は天気が良い"))
    }

    @Test fun preservesTextAfterFillerAfterPunctuation() {
        assertEquals("第一段。第二段は面白い", filter("第一段。あのう第二段は面白い"))
    }

    @Test fun preservesMixedCaseJapaneseWithFiller() {
        assertEquals("Hello World", filter("えっと Hello World"))
    }

    // --- Various filler variants ---

    @Test fun removesEeToWithLongVowels() {
        assertEquals("結果", filter("えーと結果"))
    }

    @Test fun removesUNSoWithLongVowels() {
        assertEquals("準備", filter("うんー準備"))
    }

    @Test fun removesNSoWithLongVowels() {
        assertEquals("準備", filter("んー準備"))
    }

    // --- Comma-boundary fillers (あの、) ---

    @Test fun removesAnoWithCommaAtStart() {
        assertEquals("確認したい", filter("あの、確認したい"))
    }

    @Test fun removesAnoSoWithCommaAtStart() {
        assertEquals("確認したい", filter("あのー、確認したい"))
    }

    @Test fun doesNotRemoveAnoKenAsRealWord() {
        assertEquals("あの件について", filter("あの件について"))
    }

    // --- Consecutive filler loop removal ---

    @Test fun removesConsecutiveFillersEetoAno() {
        assertEquals("これはテストです。", filter("えーと、あの、これはテストです。"))
    }

    @Test fun removesConsecutiveFillersAnoEeto() {
        assertEquals("これはテストです。", filter("あの、えーと、これはテストです。"))
    }

    @Test fun removesMultipleConsecutiveFillers() {
        assertEquals("結果だけ見て", filter("えーと、あの、うーん、結果だけ見て"))
    }

    // --- Full filler text becomes empty (skipped) ---

    @Test fun returnsEmptyForConsecutiveFillersOnly() {
        assertEquals("", filter("えーと、あの、"))
    }

    @Test fun returnsEmptyForAnoUCommaOnly() {
        assertEquals("", filter("あの、あの、"))
    }

    // --- No change when no filler ---

    @Test fun returnsUnchangedWhenNoFiller() {
        assertEquals("こんにちは世界", filter("こんにちは世界"))
    }

    @Test fun returnsUnchangedForSingleKanji() {
        assertEquals("猫", filter("猫"))
    }
}
