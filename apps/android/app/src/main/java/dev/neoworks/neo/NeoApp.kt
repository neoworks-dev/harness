package dev.neoworks.neo

import android.app.Application
import dev.neoworks.neo.bus.BusClient
import dev.neoworks.neo.pairing.PairingStore

/** The app's single instances: one bus connection, shared by the screens and (later) the service. */
class NeoApp : Application() {
    lateinit var bus: BusClient
        private set
    lateinit var pairings: PairingStore
        private set

    override fun onCreate() {
        super.onCreate()
        bus = BusClient()
        pairings = PairingStore(this)
        pairings.load()?.let { bus.connect(it) }
    }
}
