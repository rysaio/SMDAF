package com.smdaf.app.feature.feedback

import com.smdaf.app.testing.MainDispatcherRule
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedbackViewModelTest {
    @get:Rule val mainDispatcherRule = MainDispatcherRule()
    private val auto = FeedbackAutoInfo("1.2.0", "Xiaomi 14", "android", "installation-uuid")

    private fun filled(viewModel: FeedbackViewModel) {
        viewModel.selectType("bug")
        viewModel.selectCategory("general")
        viewModel.selectSubcategory("ui")
        viewModel.updateContent("  点击反馈按钮没有反应  ")
        viewModel.updateContact(" user@example.com ")
    }

    @Test
    fun `success clears form and shows success`() = runTest {
        var draft: FeedbackDraft? = null
        val viewModel = FeedbackViewModel({ d, _ -> draft = d; FeedbackResult.Success(123) }, auto)
        filled(viewModel)
        viewModel.submit()
        advanceUntilIdle()
        val state = viewModel.state.value
        assertEquals(FeedbackDraft("bug", "general", "ui", "点击反馈按钮没有反应", "user@example.com"), draft)
        assertEquals("反馈已提交，感谢你的反馈！", state.message)
        assertTrue(state.succeeded)
        assertFalse(state.submitting)
        assertEquals(FeedbackUiState(message = state.message, succeeded = true), state)
    }

    @Test
    fun `failure keeps input and retry succeeds`() = runTest {
        var calls = 0
        val viewModel = FeedbackViewModel({ _, _ ->
            calls++
            if (calls == 1) FeedbackResult.Failure("网络连接失败，请检查网络后重试") else FeedbackResult.Success(1)
        }, auto)
        filled(viewModel)
        viewModel.submit()
        advanceUntilIdle()
        with(viewModel.state.value) {
            assertEquals("网络连接失败，请检查网络后重试", message)
            assertFalse(succeeded)
            assertFalse(submitting)
            assertEquals("  点击反馈按钮没有反应  ", content)
            assertEquals(" user@example.com ", contact)
            assertEquals("bug", type)
            assertEquals("general", category)
            assertEquals("ui", subcategory)
        }
        viewModel.submit()
        advanceUntilIdle()
        assertEquals(2, calls)
        assertTrue(viewModel.state.value.succeeded)
        assertEquals("", viewModel.state.value.content)
    }

    @Test
    fun `blank content is rejected without calling api`() = runTest {
        var calls = 0
        val viewModel = FeedbackViewModel({ _, _ -> calls++; FeedbackResult.Success(1) }, auto)
        viewModel.updateContent("   \n  ")
        viewModel.submit()
        advanceUntilIdle()
        assertEquals(0, calls)
        assertEquals("请填写反馈内容", viewModel.state.value.message)
        assertFalse(viewModel.state.value.submitting)
    }

    @Test
    fun `submitting blocks duplicate submit and edits`() = runTest {
        val gate = CompletableDeferred<FeedbackResult>()
        var calls = 0
        val viewModel = FeedbackViewModel({ _, _ -> calls++; gate.await() }, auto)
        viewModel.updateContent("原始内容")
        viewModel.submit()
        assertTrue(viewModel.state.value.submitting)
        viewModel.submit()
        viewModel.updateContent("修改内容")
        viewModel.selectType("bug")
        advanceUntilIdle()
        assertEquals(1, calls)
        assertEquals("原始内容", viewModel.state.value.content)
        assertEquals("other", viewModel.state.value.type)
        gate.complete(FeedbackResult.Success(9))
        advanceUntilIdle()
        assertTrue(viewModel.state.value.succeeded)
        assertFalse(viewModel.state.value.submitting)
        assertEquals("", viewModel.state.value.content)
    }

    @Test
    fun `new category clears old subcategory`() = runTest {
        val viewModel = FeedbackViewModel({ _, _ -> FeedbackResult.Success(1) }, auto)
        viewModel.selectCategory("general")
        viewModel.selectSubcategory("ui")
        viewModel.selectCategory("playback")
        assertNull(viewModel.state.value.subcategory)
        assertEquals("playback", viewModel.state.value.category)
    }
}
