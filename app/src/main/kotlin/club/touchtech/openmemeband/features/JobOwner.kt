package club.touchtech.openmemeband.features

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * One connection's coroutines and its one user job (a face or app action). The job is registered,
 * and its first state shown, under the same lock the disconnect takes, and only started after that,
 * so a disconnect always sees a job whose state is on screen. A job cancelled before or while it
 * runs (even one that never got to run its body) still gets its end through [onCancelled].
 */
internal class JobOwner(private val scope: CoroutineScope) {
    private val lock = Any()

    @Volatile private var parent: Job = SupervisorJob(scope.coroutineContext[Job])

    @Volatile private var running: Job? = null

    /** Parent for this connection's other work (list reads, timers): it ends with the connection. */
    val session: Job get() = parent

    /** A job is registered and hasn't finished (it may not have started yet). */
    val busy: Boolean get() = running?.isCompleted == false

    /**
     * Starts [block] as the job unless one is still busy; false then. [show] runs under the lock once
     * the job is registered and before it starts. [onCancelled] runs under the lock when this job ends
     * cancelled and is still the registered one, so a late end can't touch a newer job.
     */
    fun start(show: () -> Unit, onCancelled: () -> Unit, block: suspend CoroutineScope.() -> Unit): Boolean {
        val job = synchronized(lock) {
            if (busy) return false
            val job = scope.launch(parent, CoroutineStart.LAZY, block)
            running = job
            show()
            job.invokeOnCompletion { cause ->
                if (cause != null) synchronized(lock) { if (running === job) onCancelled() }
            }
            job
        }
        job.start()
        return true
    }

    /** The connection ended: [whileBusy] runs first (under the lock) if a job is busy, then everything is cancelled. */
    fun end(whileBusy: () -> Unit) = synchronized(lock) {
        if (busy) whileBusy()
        parent.cancel()
        parent = SupervisorJob(scope.coroutineContext[Job])
    }
}
