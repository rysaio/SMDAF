package com.smdaf.app.feature.feedback

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FeedbackUiState(
    val type: String = "other",
    val category: String? = null,
    val subcategory: String? = null,
    val content: String = "",
    val contact: String = "",
    val submitting: Boolean = false,
    val message: String? = null,
    val succeeded: Boolean = false,
)

class FeedbackViewModel(
    private val submitFeedback: suspend (FeedbackDraft, FeedbackAutoInfo) -> FeedbackResult,
    private val autoInfo: FeedbackAutoInfo,
) : ViewModel() {
    private val _state = MutableStateFlow(FeedbackUiState())
    val state: StateFlow<FeedbackUiState> = _state.asStateFlow()

    private fun edit(transform: (FeedbackUiState) -> FeedbackUiState) {
        _state.update { if (it.submitting) it else transform(it).copy(message = null, succeeded = false) }
    }

    fun selectType(code: String) = edit { it.copy(type = code) }
    fun selectCategory(code: String?) = edit { it.copy(category = code, subcategory = null) }
    fun selectSubcategory(code: String?) = edit { it.copy(subcategory = code) }
    fun updateContent(value: String) = edit { it.copy(content = value.take(MAX_CONTENT_CHARS)) }
    fun updateContact(value: String) = edit { it.copy(contact = value.take(MAX_CONTACT_CHARS)) }

    fun submit() {
        val current = _state.value
        if (current.submitting) return
        val content = current.content.trim()
        if (content.isEmpty()) {
            _state.update { it.copy(message = "请填写反馈内容", succeeded = false) }
            return
        }
        _state.update { it.copy(submitting = true, message = null, succeeded = false) }
        viewModelScope.launch {
            val result = try {
                submitFeedback(
                    FeedbackDraft(
                        type = current.type,
                        category = current.category,
                        subcategory = current.subcategory,
                        content = content,
                        contact = current.contact.trim().ifEmpty { null },
                    ),
                    autoInfo,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                FeedbackResult.Failure("提交失败，请检查网络后重试")
            }
            _state.value = when (result) {
                is FeedbackResult.Success -> FeedbackUiState(message = "反馈已提交，感谢你的反馈！", succeeded = true)
                is FeedbackResult.Failure -> current.copy(submitting = false, message = result.message, succeeded = false)
            }
        }
    }
}
