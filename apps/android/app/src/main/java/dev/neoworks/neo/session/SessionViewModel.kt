// One session: its resolved view (view.subscribe with a tail, then view.patch), its info from
// session.changed, and what the user does in it: press a button, send a message, stop the turn.
package dev.neoworks.neo.session

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.neoworks.neo.NeoApp
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.bus.BusState
import dev.neoworks.neo.protocol.Incoming
import dev.neoworks.neo.protocol.Outgoing
import dev.neoworks.neo.protocol.SessionInfo
import dev.neoworks.neo.view.SessionView
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement

data class SessionState(
    val id: String,
    val info: SessionInfo? = null,
    /** Null until the first snapshot. */
    val view: SessionView? = null,
    val loadingOlder: Boolean = false,
    /** The last request that failed, for a snackbar; cleared by [SessionViewModel.dismissError]. */
    val error: String? = null,
)

class SessionViewModel(private val bus: BusClient, private val id: String) : ViewModel() {
    private val _state = MutableStateFlow(SessionState(id))
    val state: StateFlow<SessionState> = _state.asStateFlow()

    init {
        viewModelScope.launch {
            bus.state.collect { if (it is BusState.Connected) subscribe() }
        }
        viewModelScope.launch {
            bus.incoming.collect { frame ->
                when (frame) {
                    is Incoming.Patch -> _state.update { s -> s.copy(view = s.view?.apply(frame.patch)) }
                    is Incoming.SessionChanged -> if (frame.session.id == id) {
                        _state.update { it.copy(info = frame.session) }
                    }
                    else -> Unit
                }
            }
        }
    }

    private suspend fun subscribe() {
        val reply = runCatching { bus.request { Outgoing.viewSubscribe(it, id, tail = TAIL) } }
        reply.onSuccess { frame ->
            if (frame is Incoming.Snapshot) _state.update { it.copy(view = SessionView.of(frame.snapshot)) }
        }.onFailure { fail(it) }
    }

    /** Loads the items just ahead of the oldest one held. */
    fun loadOlder() {
        val view = _state.value.view ?: return
        val oldest = view.items.firstOrNull() ?: return
        if (view.before == 0 || _state.value.loadingOlder) return
        _state.update { it.copy(loadingOlder = true) }
        viewModelScope.launch {
            runCatching { bus.request { Outgoing.viewPage(it, id, oldest.ref, TAIL) } }
                .onSuccess { frame ->
                    if (frame is Incoming.Page) _state.update { s -> s.copy(view = s.view?.prepend(frame.page)) }
                }
                .onFailure { fail(it) }
            _state.update { it.copy(loadingOlder = false) }
        }
    }

    /**
     * A button in item [ref] was pressed. For neo.permit / neo.choose, [args] is the button's args,
     * with `note`, `value` or `stay` added when the user gave them. copy: actions are the UI's.
     */
    fun press(ref: String, action: String, args: JsonElement?) {
        viewModelScope.launch {
            runCatching { bus.request { Outgoing.uiAction(it, id, ref, action, args) } }.onFailure { fail(it) }
        }
    }

    fun send(text: String, steer: Boolean = false) {
        if (text.isBlank()) return
        viewModelScope.launch {
            runCatching { bus.request { Outgoing.sessionInput(it, id, text, steer) } }.onFailure { fail(it) }
        }
    }

    fun cancel() {
        viewModelScope.launch {
            runCatching { bus.request { Outgoing.sessionCancel(it, id) } }.onFailure { fail(it) }
        }
    }

    fun dismissError() = _state.update { it.copy(error = null) }

    private fun fail(error: Throwable) = _state.update { it.copy(error = error.message ?: error.toString()) }

    override fun onCleared() {
        bus.send(Outgoing.viewUnsubscribe(bus.nextId(), id))
    }

    companion object {
        /** Items a session opens with; older ones page in. */
        const val TAIL = 40

        fun factory(app: NeoApp, id: String): ViewModelProvider.Factory = viewModelFactory {
            initializer { SessionViewModel(app.bus, id) }
        }
    }
}
