package com.example.llama

import android.app.Application
import android.util.Log
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val TAG = "MainViewModel"
    private val appContext = application

    // Database
    private val db by lazy {
        Room.databaseBuilder(
            appContext,
            AppDatabase::class.java, "vibethinker-db"
        )
            .fallbackToDestructiveMigration()
            .build()
    }

    // UI States
    val messages = mutableStateListOf<String>()
    val reasoningLog = mutableStateOf("")
    val answerLog = mutableStateOf("")
    val isLoading = mutableStateOf(false)
    val currentQuestion = mutableStateOf("")
    val historyRecords = mutableStateListOf<HistoryRecord>()

    // Model 1 Summary States
    val isSummarizing = mutableStateOf(false)
    val summarySteps = mutableStateListOf<String>()
    val summaryAnswer = mutableStateOf("")
    val summaryExplanation = mutableStateOf("")

    // Stats
    val tokenStats = mutableStateOf(mapOf(
        "reasoning_tokens" to 0,
        "answer_tokens" to 0,
        "reasoning_chars" to 0,
        "answer_chars" to 0
    ))

    // LLM Instances
    private var vibeThinkerInstance: LLamaAndroid? = null
    private var model1Instance: LLamaAndroid? = null
    private var model1Summarizer: Model1Summarizer? = null

    init {
        loadHistory()
    }

    private fun findModelPath(fileName: String): String? {
        val file = File(appContext.getExternalFilesDir(null), fileName)
        if (file.exists()) {
            return file.absolutePath
        }
        Log.e(TAG, "Model file not found: $fileName")
        return null
    }

    fun loadHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val list = db.historyDao().getAll()
                withContext(Dispatchers.Main) {
                    historyRecords.clear()
                    historyRecords.addAll(list)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error loading history", e)
            }
        }
    }

    fun clearHistory() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                db.historyDao().deleteAll()
                withContext(Dispatchers.Main) {
                    historyRecords.clear()
                    messages.add("System: History cleared.")
                }
            } catch (e: Exception) {
                Log.e(TAG, "Error clearing history", e)
            }
        }
    }

    fun deleteRecordById(id: Int) {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                db.historyDao().deleteById(id)
                loadHistory()
            } catch (e: Exception) {
                Log.e(TAG, "Error deleting record", e)
            }
        }
    }

    fun updateQuestion(newQuestion: String) {
        currentQuestion.value = newQuestion
    }

    fun solveProblem(question: String) {
        Log.i(TAG, "solveProblem started with: $question")

        if (isLoading.value) return

        if (question.isEmpty()) {
            messages.add("System: Question cannot be empty.")
            return
        }

        isLoading.value = true
        messages.clear()
        messages.add("User: $question")
        reasoningLog.value = ""
        answerLog.value = ""
        currentQuestion.value = question
        summarySteps.clear()

        viewModelScope.launch(Dispatchers.IO) {
            val startTime = System.currentTimeMillis()
            var finalAnswer = ""
            var finalExplanation = ""
            var finalSteps = listOf<String>()
            var summaryTimeMs = 0L

            try {
                // 0. Ensure environment is clean
                vibeThinkerInstance?.unload()
                model1Instance?.unload()
                System.gc()

                // 1. Load VibeThinker
                withContext(Dispatchers.Main) { messages.add("System: Loading VibeThinker...") }

                val vibeThinkerPath = findModelPath("model.gguf")
                    ?: throw Exception("VibeThinker model not found!")

                val vibeThinker = LLamaAndroid.instance
                if (!vibeThinker.load(vibeThinkerPath)) {
                    throw Exception("Failed to load VibeThinker")
                }
                vibeThinkerInstance = vibeThinker

                // 2. Inference
                val solver = VibeThinkerSolver(vibeThinkerInstance!!)
                val result = solver.solveMathProblem(question) { _, content ->
                    reasoningLog.value += content
                }

                if (!result.isSuccess) throw Exception("VibeThinker failed")

                finalAnswer = result.finalAnswer

                withContext(Dispatchers.Main) {
                    tokenStats.value = mapOf(
                        "reasoning_tokens" to result.reasoningTokenCount,
                        "answer_tokens" to result.answerTokenCount,
                        "reasoning_chars" to result.reasoningCharCount,
                        "answer_chars" to result.answerCharCount
                    )
                }

                // 3. Unload VibeThinker
                Log.i(TAG, "Unloading VibeThinker to free memory...")
                vibeThinkerInstance?.unload()
                vibeThinkerInstance = null

                // 4. Force GC & Buffer time
                System.gc()
                System.runFinalization()
                delay(3000)

                // 5. Load Model1 for summary
                val model1Path = findModelPath("model1.gguf")
                if (model1Path != null) {
                    withContext(Dispatchers.Main) {
                        isSummarizing.value = true
                        messages.add("System: Loading Model1...")
                    }

                    try {
                        val model1 = LLamaAndroid.instance
                        if (!model1.load(model1Path)) throw Exception("Failed to load Model1")
                        model1Instance = model1

                        model1Summarizer = Model1Summarizer(model1Instance!!)
                        val summaryResult = model1Summarizer!!.summarizeVibeThinkerOutput(question, result.reasoning)

                        withContext(Dispatchers.Main) {
                            summarySteps.addAll(summaryResult.steps)
                            summaryAnswer.value = summaryResult.finalAnswer
                            summaryExplanation.value = summaryResult.briefExplanation
                            answerLog.value = summaryResult.finalAnswer
                        }

                        finalAnswer = summaryResult.finalAnswer
                        finalExplanation = summaryResult.briefExplanation
                        finalSteps = summaryResult.steps
                        summaryTimeMs = summaryResult.timeMsForSummary

                    } catch (e: Exception) {
                        Log.e(TAG, "Model1 Error", e)
                        withContext(Dispatchers.Main) {
                            messages.add("System: Model1 failed. Using raw result.")
                            answerLog.value = result.finalAnswer
                        }
                    } finally {
                        isSummarizing.value = false
                        // 6. Unload Model1
                        model1Instance?.unload()
                        model1Instance = null
                    }
                }

                // Save History
                val record = HistoryRecord(
                    timestamp = System.currentTimeMillis(),
                    question = question.take(500),
                    reasoningTrace = result.reasoning,
                    briefExplanation = finalExplanation,
                    finalAnswer = finalAnswer,
                    keySteps = finalSteps.take(5).joinToString("|"),
                    timeMs = result.timeMs,
                    summaryTimeMs = summaryTimeMs
                )
                db.historyDao().insert(record)
                loadHistory()

            } catch (e: Exception) {
                Log.e(TAG, "Process Failed", e)
                withContext(Dispatchers.Main) { messages.add("Error: ${e.message}") }
            } finally {
                // Final Cleanup
                vibeThinkerInstance?.unload()
                model1Instance?.unload()
                vibeThinkerInstance = null
                model1Instance = null
                System.gc()
                isLoading.value = false
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        try {
            vibeThinkerInstance?.unload()
            model1Instance?.unload()
        } catch (e: Exception) {
            Log.e(TAG, "onCleared error", e)
        }
    }
}
