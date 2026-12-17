package io.github.xnick417x.hatch.feature.tasks

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.xnick417x.hatch.engine.ReplaceAnswer
import io.github.xnick417x.hatch.engine.ReplaceQuestion
import io.github.xnick417x.hatch.engine.TaskPrompt
import io.github.xnick417x.hatch.engine.TaskRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

// What happens to one file that is already where the archive extracts to.
enum class FileChoice { REPLACE, KEEP, BOTH }

// The replace answer; per-file choices start from "all".
data class ReplaceDraft(
    val all: FileChoice = FileChoice.REPLACE,
    val perFile: Boolean = false,
    val choices: Map<String, FileChoice> = emptyMap(),
) {
    fun choiceFor(path: String): FileChoice = if (perFile) choices[path] ?: all else all
}

// Unlisted files are replaced, as the engine does.
fun buildReplaceAnswer(question: ReplaceQuestion, draft: ReplaceDraft): ReplaceAnswer {
    val keep = ArrayList<String>()
    val both = ArrayList<String>()
    for (path in question.existing) {
        when (draft.choiceFor(path)) {
            FileChoice.KEEP -> keep += path
            FileChoice.BOTH -> both += path
            FileChoice.REPLACE -> Unit
        }
    }
    return ReplaceAnswer(keep = keep, both = both)
}

// The question shown, and for a replace question the answer so far.
data class PromptUiState(
    val prompt: TaskPrompt? = null,
    val draft: ReplaceDraft = ReplaceDraft(),
)

// Holds the waiting prompt; passwords never pass through.
class TaskPromptViewModel(private val tasks: TaskRepository) : ViewModel() {
    // Tied to its question, so choices never carry over.
    private val draft = MutableStateFlow<Pair<TaskPrompt.Replace, ReplaceDraft>?>(null)

    val state: StateFlow<PromptUiState> = combine(tasks.prompt, draft) { prompt, d ->
        val current = if (prompt is TaskPrompt.Replace && d?.first === prompt) d.second else ReplaceDraft()
        PromptUiState(prompt, current)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PromptUiState(tasks.prompt.value))

    private fun edit(f: (ReplaceDraft) -> ReplaceDraft) {
        val prompt = tasks.prompt.value as? TaskPrompt.Replace ?: return
        draft.update { d -> prompt to f(if (d?.first === prompt) d.second else ReplaceDraft()) }
    }

    private fun currentDraft(prompt: TaskPrompt.Replace): ReplaceDraft =
        draft.value?.takeIf { it.first === prompt }?.second ?: ReplaceDraft()

    fun chooseAll(choice: FileChoice) = edit { it.copy(all = choice, perFile = false) }

    fun choosePerFile() = edit { it.copy(perFile = true) }

    fun chooseFile(path: String, choice: FileChoice) = edit {
        it.copy(perFile = true, choices = it.choices + (path to choice))
    }

    fun submitPassword(taskId: Long, password: String) {
        // An empty password is never right; don't send it.
        if (password.isEmpty()) return
        // A late tap answers only the prompt still shown for that task.
        if (tasks.prompt.value?.taskId != taskId) return
        tasks.answerPassword(taskId, password)
    }

    fun cancelPassword(taskId: Long) = tasks.answerPassword(taskId, null)

    // Only the prompt still shown is answered, never the one after it.
    fun confirmReplace(shown: TaskPrompt.Replace? = null) {
        val prompt = tasks.prompt.value as? TaskPrompt.Replace ?: return
        if (shown != null && shown !== prompt) return
        val answer = buildReplaceAnswer(prompt.question, currentDraft(prompt))
        draft.value = null
        tasks.answerReplace(prompt.taskId, answer)
    }

    fun cancelReplace(shown: TaskPrompt.Replace? = null) {
        val prompt = tasks.prompt.value as? TaskPrompt.Replace ?: return
        if (shown != null && shown !== prompt) return
        draft.value = null
        tasks.answerReplace(prompt.taskId, null)
    }
}
