package app.pdfreader.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The quiz being made (or just made), kept outside its screen so that the screen can be put away. */
object QuizJob {
    data class Request(val key: String, val docUri: String, val page: Int, val config: QuizConfig, val external: Boolean)

    var request by mutableStateOf<Request?>(null)
        private set
    var done by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var screenOpen by mutableStateOf(false)
        private set

    /** Set when the side tab is tapped: the reader opens this quiz again. */
    var restore by mutableStateOf<Request?>(null)

    private val scope = MainScope()
    private var job: Job? = null

    /** Starts [work], or waits for it when the same quiz is already being made. */
    suspend fun run(r: Request, restart: Boolean, succeeded: suspend () -> Boolean, work: suspend CoroutineScope.() -> Unit) {
        val running = job?.takeIf { it.isActive && request?.key == r.key && !restart }
        if (running != null) {
            running.join()
            scope.launch(block = work).join() // shows the stored quiz, or the error
            return
        }
        job?.cancel()
        request = r
        done = false
        failed = false
        val started = scope.launch(block = work)
        job = started
        scope.launch {
            started.join()
            if (job === started) {
                failed = !withContext(Dispatchers.IO) { succeeded() }
                done = true
            }
        }
        started.join()
    }

    fun opened() {
        screenOpen = true
    }

    fun closed() {
        screenOpen = false
        restore = null
        if (done) request = null // already seen
    }
}
