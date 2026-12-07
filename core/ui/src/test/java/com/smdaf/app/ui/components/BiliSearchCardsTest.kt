package com.smdaf.app.ui.components

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BiliSearchCardsTest {
    @Test
    fun `highlights each word ignoring case and whitespace`() {
        val result = highlightSearchKeyword("Kotlin 和 Compose", "  kotlin\t　COMPOSE ", Color.Magenta)

        assertEquals("Kotlin 和 Compose", result.text)
        assertEquals(listOf(0 to 6, 9 to 16), result.spanStyles.map { it.start to it.end })
        assertTrue(result.spanStyles.all { it.item.color == Color.Magenta })
    }

    @Test
    fun `coalesces overlapping matches across words and within one word`() {
        val result = highlightSearchKeyword("ababa abc", "aba bab ab", Color.Magenta)

        assertEquals(listOf(0 to 5, 6 to 8), result.spanStyles.map { it.start to it.end })
    }

    @Test
    fun `blank keywords leave text unstyled`() {
        val result = highlightSearchKeyword("搜索结果", " \t ", Color.Magenta)

        assertEquals("搜索结果", result.text)
        assertTrue(result.spanStyles.isEmpty())
    }
}
